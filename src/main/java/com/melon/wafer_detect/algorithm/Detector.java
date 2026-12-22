package com.melon.wafer_detect.algorithm;
import static com.melon.wafer_detect.i18n.Messages.tr;

import com.melon.wafer_detect.model.Library.Settings;
import com.melon.wafer_detect.model.Library.Algorithm;
import com.melon.wafer_detect.model.Library.Template;
import com.melon.wafer_detect.model.Library.Type;
import com.melon.wafer_detect.model.Library.Group;

import nu.pattern.OpenCV;
import org.opencv.core.*;
import org.opencv.imgproc.Imgproc;
import javax.imageio.ImageIO;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;



public final class Detector {
    public enum Kind {
        NORMAL("Detector.normal"), MOVED("Detector.shift_rotation"), MISSING("Detector.missing"), BROKEN("Detector.broken");
        private final String label;
        public String label() { return tr(label); }
        Kind(String label) { this.label=label; }
    }
    public record Vote(Type type, double weight, double score, String template, int priority, boolean override) {}
    public record Hit(Rectangle expected, Rectangle box, String template, Kind kind,
               int dx, int dy, double angle, double score, double background, List<Vote> votes, Type reviewedAs) {
        public Hit(Rectangle expected,Rectangle box,String template,Kind kind,int dx,int dy,
                   double angle,double score,double background) {
            this(expected,box,template,kind,dx,dy,angle,score,background,List.of(),null);
        }
        public boolean matched() { return kind==Kind.MOVED || kind==Kind.NORMAL; }
        public double boxAngle() { return matched() || reviewedAs!=null ? angle : 0; }
        public double centerX() { return box.getCenterX(); }
        public double centerY() { return box.getCenterY(); }

        /** Pixel-edge coordinates. OpenCV positive angles turn counterclockwise on a Y-down image. */
        public double[] corners() {
            double[] points={box.x,box.y,box.getMaxX(),box.y,box.getMaxX(),box.getMaxY(),box.x,box.getMaxY()};
            if (boxAngle()!=0) {
                var transform=java.awt.geom.AffineTransform.getRotateInstance(-Math.toRadians(angle),centerX(),centerY());
                transform.transform(points,0,points,0,4);
            }
            return points;
        }
    }
    public record Result(List<Hit> hits, int normal, int moved, int missing, int broken, String error,
                         List<GroupMatcher.Match> groups, int width, int height, int channels) {
        public static Result failed(String message) { return new Result(List.of(),0,0,0,0,message,List.of(),0,0,0); }
        public long abnormalGroups() { return groups.stream().filter(GroupMatcher.Match::abnormal).count(); }
        public boolean ok() { return error==null; }
        public int defects() { return moved+missing+broken; }

        /** Appending preserves automatic hit indices, including physical site assignments. */
        public Result append(List<Hit> additions,GroupMatcher.Match group) {
            var all=new ArrayList<>(hits);
            int[] counts={normal,moved,missing,broken};
            for (var h:additions) {
                for (var old:all) {
                    var a=old.box;
                    var b=h.box;
                    var common=a.intersection(b);
                    if (!common.isEmpty() && common.getWidth()*common.height>.6*Math.min(
                            a.getWidth()*a.height,b.getWidth()*b.height))
                        throw new IllegalArgumentException(tr("Detector.overlapping_annotation_review_the_ex"));
                }
                counts[h.kind.ordinal()]++;
                all.add(h);
            }
            var located=new ArrayList<>(groups);
            if (group!=null) located.add(group);
            return new Result(List.copyOf(all),counts[0],counts[1],counts[2],counts[3],null,
                    List.copyOf(located),width,height,channels);
        }

        public Result reviewed(int index,Template sample) {
            Hit original=hits.get(index);
            if (!original.expected.equals(sample.reviewSite())) throw new IllegalArgumentException(tr("Detector.review_site_mismatch"));
            Kind kind=switch (sample.type()) {
                case NORMAL -> Kind.NORMAL;
                case BACKGROUND -> Kind.MISSING;
                case BROKEN -> Kind.BROKEN;
                case ROTATED,SHIFTED -> Kind.MOVED;
            };
            Rectangle box=new Rectangle(sample.crop()), target=original.expected;
            var updated=new ArrayList<>(hits);
            updated.set(index,new Hit(target,box,sample.name(),kind,
                    (int)Math.round(box.getCenterX()-target.getCenterX()),
                    (int)Math.round(box.getCenterY()-target.getCenterY()),sample.angle(),
                    original.score,original.background,List.of(),sample.type()));
            int[] counts={normal,moved,missing,broken};
            counts[original.kind.ordinal()]--;
            counts[kind.ordinal()]++;
            return new Result(List.copyOf(updated),counts[0],counts[1],counts[2],counts[3],error,groups,width,height,channels);
        }
    }

    public static BufferedImage read(Path path) throws IOException {
        BufferedImage image=ImageIO.read(path.toFile());
        if (image==null) throw new IOException(tr("Detector.cannot_decode_image")+path.getFileName());
        return image;
    }

    static Mat gray(BufferedImage image) {
        int width=image.getWidth();
        Mat mat=new Mat(image.getHeight(),width,CvType.CV_8UC1);
        int[] rgb=new int[width];
        byte[] row=new byte[width];
        for (int y=0;y<image.getHeight();y++) {
            image.getRGB(0,y,width,1,rgb,0,width);
            for (int x=0;x<width;x++) {
                int p=rgb[x];
                row[x]=(byte)((77*((p>>16)&255)+150*((p>>8)&255)+29*(p&255))>>8);
            }
            mat.put(y,0,row);
        }
        return mat;
    }

    private static final class Best {
        double score=-1, angle;
        int dx,dy;
    }

    private static final class Tally {
        java.math.BigDecimal total=java.math.BigDecimal.ZERO;
        Template leader;
        Best best;

        void add(Template t,Best match) {
            total=total.add(java.math.BigDecimal.valueOf(t.weight()));
            if (best==null || match.score>best.score || (match.score==best.score && t.priority()>leader.priority())) {
                leader=t;
                best=match;
            }
        }

        Vote vote(boolean override) {
            return new Vote(leader.type(),total.doubleValue(),best.score,leader.name(),leader.priority(),override);
        }
    }

    private static final class SiteVotes {
        final EnumMap<Type,Tally> byType=new EnumMap<>(Type.class);
        Best reference;

        void consider(Template t,Best match,boolean anchor) {
            if (anchor) reference=match;
            if (match.score>=t.threshold()) byType.computeIfAbsent(t.type(),key->new Tally()).add(t,match);
        }

        private List<Vote> rank(double margin) {
            // Stable sort preserves Type declaration order when both weight and score tie.
            var ranked=new ArrayList<>(byType.values());
            ranked.sort(Comparator.comparing((Tally t)->t.total).thenComparingDouble(t->t.best.score).reversed());
            if (ranked.isEmpty()) return List.of();
            Tally weighted=ranked.get(0), winner=weighted;
            // Compare the actual leading sample of each type against every other qualifying type.
            // A low-scoring high-priority sample cannot lend its priority to another template.
            for (Tally candidate:ranked) {
                if (candidate.leader.priority()<=winner.leader.priority()) continue;
                boolean clearLead=true;
                for (Tally other:ranked) {
                    if (other!=candidate && candidate.best.score-other.best.score+1e-12<margin) {
                        clearLead=false;
                        break;
                    }
                }
                if (clearLead) winner=candidate;
            }
            List<Vote> votes=new ArrayList<>(ranked.size());
            votes.add(winner.vote(winner!=weighted));
            for (Tally t:ranked) if (t!=winner) votes.add(t.vote(false));
            return List.copyOf(votes);
        }

        Hit finish(Rectangle expected,Template hmt,GroupMatcher.Match owner,Settings settings) {
            List<Vote> votes=rank(settings.overrideMargin());
            Type winner=votes.isEmpty()?Type.BROKEN:votes.get(0).type();
            Best normal=byType.containsKey(Type.NORMAL)?byType.get(Type.NORMAL).best:reference;
            double background=byType.containsKey(Type.BACKGROUND)?byType.get(Type.BACKGROUND).best.score:-1;
            Best pose=switch (winner) {
                case ROTATED, SHIFTED -> byType.get(winner).best;
                default -> normal;
            };
            Kind kind=switch (winner) {
                case BACKGROUND -> Kind.MISSING;
                case BROKEN -> Kind.BROKEN;
                case ROTATED, SHIFTED -> Kind.MOVED;
                case NORMAL -> Math.abs(pose.dx)>settings.offset() || Math.abs(pose.dy)>settings.offset()
                        || Math.abs(pose.angle)>settings.tolerance()
                        || (owner!=null && owner.displaced(pose.dx,pose.dy,settings.offset())) ? Kind.MOVED : Kind.NORMAL;
            };
            Rectangle box=new Rectangle(expected);
            if (kind==Kind.NORMAL || kind==Kind.MOVED) box.translate(pose.dx,pose.dy);
            double angle=pose.angle;
            if (kind==Kind.MOVED && winner!=Type.NORMAL && angle==0 && byType.containsKey(Type.NORMAL))
                angle=normal.angle;
            return new Hit(expected,box,votes.isEmpty()?hmt.name():votes.get(0).template(),kind,
                    pose.dx,pose.dy,angle,normal.score,background,votes,null);
        }
    }

    public static Result detect(BufferedImage image,List<Template> templates,Settings settings,BooleanSupplier stop) {
        return detect(image,templates,List.of(),settings,stop);
    }

    public static Result detect(BufferedImage image,List<Template> templates,List<Group> groups,
                                Settings settings,BooleanSupplier stop) {
        return detect(image,templates,groups,settings,stop,null,1);
    }

    static Result detect(BufferedImage image,List<Template> templates,List<Group> groups,
                         Settings settings,BooleanSupplier stop,Executor inner,int threads) {
        OpenCV.loadLocally();
        List<Hit> hits=new ArrayList<>();
        Mat src=gray(image);
        int[] counts=new int[Kind.values().length];
        Set<Rectangle> visited=new HashSet<>();
        List<GroupMatcher.Match> located=List.of();
        Map<Rectangle,GroupMatcher.Match> owners=new IdentityHashMap<>();
        Map<String,List<Rectangle>> slots=new HashMap<>();
        try {
            if (settings.algorithm()!=Algorithm.HMT)
                return ShapeDetector.detect(src,image.getColorModel().getNumComponents(),groups,settings,stop,inner,threads);
            if (!groups.isEmpty()) {
                located=GroupPositioning.locate(src,groups,settings.offset(),stop,settings.positioning());
                for (var group:located) {
                    slots.computeIfAbsent(group.hmtId(),key->new ArrayList<>()).addAll(group.sites());
                    group.sites().forEach(r->owners.put(r,group));
                }
            }
            for (Template hmt:templates) {
                var sites=groups.isEmpty()?hmt.sites():slots.getOrDefault(hmt.id(),List.of());
                if (!hmt.normal() || sites.isEmpty()) continue;
                for (Rectangle site:sites) {
                    if (!visited.add(site)) throw new IllegalArgumentException(tr("Detector.duplicate_die_position_check")+hmt.name());
                    if (!new Rectangle(src.cols(),src.rows()).contains(site))
                        throw new IllegalArgumentException(hmt.name()+tr("Detector.mapping_exceeds_image_bounds"));
                }
                Hit[] ordered=new Hit[sites.size()];
                forChunks(sites.size(),inner,threads,(first,end)->{
                    List<Rectangle> slice=sites.subList(first,end);
                    SiteVotes[] votes=new SiteVotes[slice.size()];
                    Arrays.setAll(votes,i->new SiteVotes());
                    for (Template t:templates) {
                        if (stop.getAsBoolean()) throw new CancellationException();
                        Best[] matches=match(src,t,slice,settings,stop);
                        for (int i=0;i<slice.size();i++) votes[i].consider(t,matches[i],t==hmt);
                    }
                    for (int i=0;i<slice.size();i++) {
                        Rectangle site=slice.get(i);
                        ordered[first+i]=votes[i].finish(site,hmt,owners.get(site),settings);
                    }
                });
                for (Hit hit:ordered) {
                    counts[hit.kind().ordinal()]++;
                    hits.add(hit);
                }
            }
        } finally { src.release(); }
        if (hits.isEmpty()) throw new IllegalArgumentException(tr("Detector.set_hmt_positions_first"));
        return new Result(List.copyOf(hits),counts[0],counts[1],counts[2],counts[3],null,located,
                image.getWidth(),image.getHeight(),image.getColorModel().getNumComponents());
    }

    static void forChunks(int size,Executor pool,int threads,java.util.function.BiConsumer<Integer,Integer> task) {
        if (size==0) return;
        if (pool==null || size==1) { task.accept(0,size); return; }
        int batch=Math.max(1,(size+threads*2-1)/(threads*2));
        var futures=new ArrayList<CompletableFuture<Void>>();
        try {
            for (int start=0;start<size;start+=batch) {
                int first=start;
                futures.add(CompletableFuture.runAsync(()->task.accept(first,Math.min(size,first+batch)),pool));
            }
        } finally {
            // No worker may outlive the shared OpenCV matrices, even on failure or cancellation.
            try { CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).join(); }
            catch (CompletionException ex) {
                if (ex.getCause() instanceof RuntimeException cause) throw cause;
                throw ex;
            }
        }
    }

    private static Mat selectionMask(Template t) {
        if (t.normal() || t.angle()==0) return new Mat();
        BufferedImage image=t.image();
        int width=image.getWidth(),height=image.getHeight();
        byte[] alpha=new byte[width*height];
        for (int y=0;y<height;y++) for (int x=0;x<width;x++)
            alpha[y*width+x]=(byte)(image.getRGB(x,y)>>>24);
        Mat mask=new Mat(height,width,CvType.CV_8UC1);
        mask.put(0,0,alpha);
        return mask;
    }

    // Generate each angle once for all sites. Peak memory is independent of angle count.
    private static Best[] match(Mat src,Template t,List<Rectangle> sites,Settings settings,BooleanSupplier stop) {
        Best[] best=new Best[sites.size()];
        Arrays.setAll(best,i->new Best());
        // The search region at a site is identical across angles. Reuse its native header.
        Mat[] regions=new Mat[sites.size()];
        Mat base=gray(t.image()), rotated=new Mat(), response=new Mat(), mask=selectionMask(t);
        try {
            int w=base.cols(),h=base.rows();
            int area=mask.empty()?w*h:Core.countNonZero(mask);
            if (area==0) return best;
            Point center=new Point((w-1)/2.,(h-1)/2.);
            int steps=t.normal()?(int)Math.ceil(settings.range()/settings.step()):0;
            for (int index=0;index<=steps*2;index++) {
                double angle=Math.min(settings.range(),((index+1)/2)*settings.step())*(index%2==1?-1:1);
                if (index!=0) {
                    Mat transform=Imgproc.getRotationMatrix2D(center,angle,1);
                    try {
                        Imgproc.warpAffine(base,rotated,transform,base.size(),Imgproc.INTER_LINEAR,
                                Core.BORDER_REPLICATE,new Scalar(0));
                    } finally { transform.release(); }
                }
                for (int i=0;i<sites.size();i++) {
                    if (stop.getAsBoolean()) throw new CancellationException();
                    Rectangle site=sites.get(i);
                    int x=site.x+(site.width-w)/2,y=site.y+(site.height-h)/2;
                    int r=t.background()?0:settings.radius();
                    int left=Math.max(0,x-r),top=Math.max(0,y-r);
                    int right=Math.min(src.cols(),x+w+r),bottom=Math.min(src.rows(),y+h+r);
                    if (t.background() && (right-left<w || bottom-top<h)) {
                        // Keep the die center fixed. Compare the visible part with the
                        // corresponding pixels in the background, normalizing by their area.
                        Mat visible=src.submat(top,bottom,left,right);
                        Mat reference=base.submat(top-y,bottom-y,left-x,right-x);
                        Mat part=mask.empty()?null:mask.submat(top-y,bottom-y,left-x,right-x);
                        try {
                            long pixels=part==null?visible.total():Core.countNonZero(part);
                            double squaredError=part==null?Core.norm(visible,reference,Core.NORM_L2SQR):
                                    Core.norm(visible,reference,Core.NORM_L2SQR,part);
                            if (pixels>0) best[i].score=1-Math.sqrt(squaredError/pixels)/255;
                        } finally {
                            if (part!=null) part.release();
                            visible.release();
                            reference.release();
                        }
                        continue;
                    }
                    if (right-left<w || bottom-top<h) continue;
                    if (regions[i]==null) regions[i]=src.submat(top,bottom,left,right);
                    // Normalized RMSE keeps uniform background templates comparable with textured dies.
                    if (mask.empty()) Imgproc.matchTemplate(regions[i],index==0?base:rotated,response,Imgproc.TM_SQDIFF);
                    else Imgproc.matchTemplate(regions[i],base,response,Imgproc.TM_SQDIFF,mask);
                    Core.MinMaxLocResult min=Core.minMaxLoc(response);
                    double score=1-Math.sqrt(Math.max(0,min.minVal)/area)/255;
                    int dx=left+(int)min.minLoc.x-x,dy=top+(int)min.minLoc.y-y;
                    if (index==0 && r>0 && x>=left && y>=top && x+w<=right && y+h<=bottom) {
                        double aligned=1-Math.sqrt(Math.max(0,response.get(y-top,x-left)[0])/area)/255;
                        if (aligned>=score-1e-6) { score=aligned; dx=dy=0; }
                    }
                    if (score>best[i].score+1e-6) {
                        best[i].score=score;
                        best[i].angle=t.normal()?angle:t.angle();
                        best[i].dx=dx;
                        best[i].dy=dy;
                    }
                }
            }
            return best;
        } finally {
            for (Mat region:regions) if (region!=null) region.release();
            base.release(); rotated.release(); response.release(); mask.release();
        }
    }
}
