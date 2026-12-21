package com.melon.wafer_detect.algorithm;
import com.melon.wafer_detect.model.Library.Settings;
import com.melon.wafer_detect.model.Library.Template;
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
import java.util.function.BooleanSupplier;



public final class Detector {
    public enum Kind {
        NORMAL("正常"), MOVED("偏移 / 旋转"), MISSING("缺晶"), BROKEN("断裂");
        public final String label;
        Kind(String label) { this.label=label; }
    }
    public record Hit(Rectangle expected, Rectangle box, String template, Kind kind,
               int dx, int dy, double angle, double score, double background) {
        public boolean matched() { return kind==Kind.MOVED || kind==Kind.NORMAL; }
        public double centerX() { return box.getCenterX(); }
        public double centerY() { return box.getCenterY(); }

        /** Pixel-edge coordinates. OpenCV positive angles turn counterclockwise on a Y-down image. */
        public double[] corners() {
            double[] points={box.x,box.y,box.getMaxX(),box.y,box.getMaxX(),box.getMaxY(),box.x,box.getMaxY()};
            if (matched() && angle!=0) {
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
    }

    public static BufferedImage read(Path path) throws IOException {
        BufferedImage image=ImageIO.read(path.toFile());
        if (image==null) throw new IOException("无法解码图像 "+path.getFileName());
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

    public static Result detect(BufferedImage image,List<Template> templates,Settings settings,BooleanSupplier stop) {
        return detect(image,templates,List.of(),settings,stop);
    }

    public static Result detect(BufferedImage image,List<Template> templates,List<Group> groups,
                                Settings settings,BooleanSupplier stop) {
        OpenCV.loadLocally();
        List<Hit> hits=new ArrayList<>();
        Mat src=gray(image);
        int[] counts=new int[Kind.values().length];
        Set<Rectangle> visited=new HashSet<>();
        List<GroupMatcher.Match> located=List.of();
        Map<Rectangle,GroupMatcher.Match> owners=new IdentityHashMap<>();
        Map<String,List<Rectangle>> slots=new HashMap<>();
        try {
            if (!groups.isEmpty()) {
                located=GroupMatcher.locate(src,groups,settings.offset(),stop);
                for (var group:located) {
                    slots.computeIfAbsent(group.hmtId(),key->new ArrayList<>()).addAll(group.sites());
                    group.sites().forEach(r->owners.put(r,group));
                }
            }
            for (Template hmt:templates) {
                var sites=groups.isEmpty()?hmt.sites():slots.getOrDefault(hmt.id(),List.of());
                if (hmt.background() || sites.isEmpty()) continue;
                for (Rectangle site:sites) {
                    if (!visited.add(site)) throw new IllegalArgumentException("晶粒位置重复，请检查 "+hmt.name());
                    if (!new Rectangle(src.cols(),src.rows()).contains(site))
                        throw new IllegalArgumentException(hmt.name()+" 的 Mapping 超出图像");
                }
                Best[] best=match(src,hmt,sites,settings,stop);
                double[] bg=new double[sites.size()];
                Arrays.fill(bg,-1);
                for (Template background:templates) {
                    if (!background.background()) continue;
                    Best[] matches=match(src,background,sites,settings,stop);
                    for (int i=0;i<bg.length;i++) {
                        double score=matches[i].score;
                        if (score>=background.threshold()) bg[i]=Math.max(bg[i],score);
                    }
                }
                for (int i=0;i<sites.size();i++) {
                    Best b=best[i];
                    var owner=owners.get(sites.get(i));
                    Kind kind;
                    if (bg[i]>b.score) kind=Kind.MISSING;
                    else if (b.score<hmt.threshold()) kind=Kind.BROKEN;
                    else if (Math.abs(b.dx)>settings.offset() || Math.abs(b.dy)>settings.offset()
                            || Math.abs(b.angle)>settings.tolerance()
                            || (owner!=null && owner.displaced(b.dx,b.dy,settings.offset()))) kind=Kind.MOVED;
                    else kind=Kind.NORMAL;
                    counts[kind.ordinal()]++;
                    Rectangle expected=sites.get(i), box=new Rectangle(expected);
                    if (kind==Kind.NORMAL || kind==Kind.MOVED) box.translate(b.dx,b.dy);
                    hits.add(new Hit(expected,box,hmt.name(),kind,b.dx,b.dy,b.angle,b.score,bg[i]));
                }
            }
        } finally { src.release(); }
        if (hits.isEmpty()) throw new IllegalArgumentException("请先配置 HMT 晶粒位置");
        return new Result(List.copyOf(hits),counts[0],counts[1],counts[2],counts[3],null,located,
                image.getWidth(),image.getHeight(),image.getColorModel().getNumComponents());
    }

    // Generate each angle once for all sites. Peak memory is independent of angle count.
    private static Best[] match(Mat src,Template t,List<Rectangle> sites,Settings settings,BooleanSupplier stop) {
        Best[] best=new Best[sites.size()];
        Arrays.setAll(best,i->new Best());
        Mat base=gray(t.image()), rotated=new Mat(), response=new Mat();
        try {
            int w=base.cols(),h=base.rows();
            if (!t.background() && (w>src.cols() || h>src.rows()))
                throw new IllegalArgumentException(t.name()+" 大于原图");
            Point center=new Point((w-1)/2.,(h-1)/2.);
            int steps=t.background()?0:(int)Math.ceil(settings.range()/settings.step());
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
                        try {
                            double squaredError=Core.norm(visible,reference,Core.NORM_L2SQR);
                            best[i].score=1-Math.sqrt(squaredError/visible.total())/255;
                        } finally {
                            visible.release();
                            reference.release();
                        }
                        continue;
                    }
                    if (right-left<w || bottom-top<h)
                        throw new IllegalArgumentException(t.name()+" 晶粒搜索范围小于模板尺寸");
                    Mat roi=src.submat(top,bottom,left,right);
                    try {
                        // Normalized RMSE keeps uniform background templates comparable with textured dies.
                        Imgproc.matchTemplate(roi,index==0?base:rotated,response,Imgproc.TM_SQDIFF);
                        Core.MinMaxLocResult min=Core.minMaxLoc(response);
                        double score=1-Math.sqrt(Math.max(0,min.minVal)/w/h)/255;
                        int dx=left+(int)min.minLoc.x-x,dy=top+(int)min.minLoc.y-y;
                        if (index==0 && r>0) {
                            double aligned=1-Math.sqrt(Math.max(0,response.get(y-top,x-left)[0])/w/h)/255;
                            if (aligned>=score-1e-6) { score=aligned; dx=dy=0; }
                        }
                        if (score>best[i].score+1e-6) {
                            best[i].score=score;
                            best[i].angle=angle;
                            best[i].dx=dx;
                            best[i].dy=dy;
                        }
                    } finally { roi.release(); }
                }
            }
            return best;
        } finally { base.release(); rotated.release(); response.release(); }
    }
}
