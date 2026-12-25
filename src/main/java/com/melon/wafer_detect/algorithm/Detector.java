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



/**
 * 检测入口及按原图坐标表达的通用结果。
 * 图像后端通过 InspectionEngine 接入。
 * 模板投票和旋转搜索仅由模板后端调用。
 */
public final class Detector {
    /**
     * 暗晶是断裂的细分类，追加在末尾以保留旧标签编号。
     * 顺序和计数数组、导出类别相关，翻译只能修改显示名。
     */
    public enum Kind {
        NORMAL("Detector.normal"), MOVED("Detector.shift_rotation"), MISSING("Detector.missing"),
        BROKEN("Detector.broken"), DARK("Detector.dark");
        private final String label;
        /**
         * 在显示时读取语言，允许已生成的结果随界面切换。
         */
        public String label() { return tr(label); }
        Kind(String label) { this.label=label; }
    }
    /** 保留判定时的原因，显示和导出无需按当前面板参数重新解释历史测量值。 */
    public enum Motion {
        NONE, SHIFT, ROTATION, BOTH, GROUP, GROUP_ROTATION;

        static Motion assess(int dx,int dy,double angle,int offset,double tolerance,GroupMatcher.Match owner) {
            boolean rotated=Math.abs(angle)>tolerance;
            if (Math.abs(dx)>offset || Math.abs(dy)>offset) return rotated?BOTH:SHIFT;
            if (owner!=null && owner.displaced(dx,dy,offset)) return rotated?GROUP_ROTATION:GROUP;
            return rotated?ROTATION:NONE;
        }

        public boolean rotated() { return this==ROTATION || this==BOTH || this==GROUP_ROTATION; }
    }

    /**
     * 一类样本的一次合并投票。
     * 权重为达标样本之和，优先级与分数来自本类最高分样本。
     */
    public record Vote(Type type, double weight, double score, String template, int priority, boolean override) {}
    /**
     * 单个晶位的测量记录。
     * expected 为布局预测，box 为实际标注框，单位均为原图像素。
     * angle 以度表示，几何检测没有模板分数时使用 NaN。
     * 人工改框保留原始预期位置，便于复查追溯。
     */
    public record Hit(Rectangle expected, Rectangle box, String template, Kind kind,
               int dx, int dy, double angle, double score, double background, List<Vote> votes, Type reviewedAs,
               Motion motion) {
        public Hit(Rectangle expected,Rectangle box,String template,Kind kind,int dx,int dy,
                   double angle,double score,double background,List<Vote> votes,Type reviewedAs) {
            this(expected,box,template,kind,dx,dy,angle,score,background,votes,reviewedAs,
                    reviewedAs==Type.ROTATED?Motion.ROTATION:reviewedAs==Type.SHIFTED?Motion.SHIFT:Motion.NONE);
        }
        /**
         * 为没有模板投票记录的几何后端构建结果。
         */
        public Hit(Rectangle expected,Rectangle box,String template,Kind kind,int dx,int dy,
                   double angle,double score,double background) {
            this(expected,box,template,kind,dx,dy,angle,score,background,List.of(),null);
        }
        /**
         * 只有完整的晶粒才默认带有可解释的姿态。
         */
        public boolean matched() { return kind==Kind.MOVED || kind==Kind.NORMAL; }
        /**
         * 自动断裂和缺晶的角度缺乏物理意义。
         * 人工标注过的框使用复查时指定的角度。
         */
        public double boxAngle() { return matched() || reviewedAs!=null ? angle : 0; }
        /**
         * 使用矩形边界中点，奇数宽度保留半像素。
         */
        public double centerX() { return box.getCenterX(); }
        /**
         * 与导出角点使用相同的纵向旋转中心。
         */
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
    /** 首次复核时固定原始预测和抽样来源，后续修订只更新人工结论。 */
    public record Review(Kind prediction, boolean sampled) {}

    /**
     * 一张图片的结果快照。
     * hits 的顺序用于表格、复查和物理晶位去重。
     * 修改标注时生成新快照，避免导出过程中集合被改变。
     */
    public record Result(List<Hit> hits, int normal, int moved, int missing, int directBroken, int dark,
                         boolean darkEnabled, String error,
                         List<GroupMatcher.Match> groups, int width, int height, int channels,
                         int automaticCount, Map<Integer,Review> reviews) {
        public Result {
            reviews=Map.copyOf(reviews);
        }

        public Result(List<Hit> hits,int normal,int moved,int missing,int directBroken,int dark,
                      boolean darkEnabled,String error,List<GroupMatcher.Match> groups,int width,int height,int channels) {
            this(hits,normal,moved,missing,directBroken,dark,darkEnabled,error,groups,width,height,channels,hits.size(),Map.of());
        }
        /** 兼容未使用暗晶细分的后端。 */
        public Result(List<Hit> hits,int normal,int moved,int missing,int broken,String error,
                      List<GroupMatcher.Match> groups,int width,int height,int channels) {
            this(hits,normal,moved,missing,broken,0,false,error,groups,width,height,channels);
        }

        /** 复判开关随检测快照保存。即使暗晶为零，导出时也能保留正确的类别表。 */
        public static Result classified(List<Hit> hits,boolean darkEnabled,List<GroupMatcher.Match> groups,
                                        int width,int height,int channels) {
            return classified(hits,darkEnabled,groups,width,height,channels,hits.size(),Map.of());
        }

        private static Result classified(List<Hit> hits,boolean darkEnabled,List<GroupMatcher.Match> groups,
                                         int width,int height,int channels,int automaticCount,Map<Integer,Review> reviews) {
            int[] counts=new int[Kind.values().length];
            for (Hit hit:hits) counts[hit.kind.ordinal()]++;
            int dark=counts[Kind.DARK.ordinal()];
            return new Result(List.copyOf(hits),counts[Kind.NORMAL.ordinal()],counts[Kind.MOVED.ordinal()],
                    counts[Kind.MISSING.ordinal()],counts[Kind.BROKEN.ordinal()],dark,darkEnabled || dark>0,
                    null,List.copyOf(groups),width,height,channels,automaticCount,reviews);
        }

        /** 原有统计接口保留断裂合计，缺陷总数只累加一次。 */
        public int broken() { return directBroken+dark; }
        /**
         * 失败仍作为队列完成项返回，统计时通过错误字段排除。
         */
        public static Result failed(String message) { return new Result(List.of(),0,0,0,0,message,List.of(),0,0,0); }
        /**
         * 组异常单独统计，避免和组内缺陷重复累加。
         */
        public long abnormalGroups() { return groups.stream().filter(GroupMatcher.Match::abnormal).count(); }
        /**
         * 合法的空白视野也可能没有任何命中，不能用命中数判断成功。
         */
        public boolean ok() { return error==null; }
        /**
         * 偏移并伴随旋转的晶粒只计一次。
         */
        public int defects() { return moved+missing+broken(); }

        /** Appending preserves automatic hit indices, including physical site assignments. */
        public Result append(List<Hit> additions,GroupMatcher.Match group) {
            var all=new ArrayList<>(hits);
            for (var h:additions) {
                for (var old:all) {
                    var a=old.box;
                    var b=h.box;
                    var common=a.intersection(b);
                    if (!common.isEmpty() && common.getWidth()*common.height>.6*Math.min(
                            a.getWidth()*a.height,b.getWidth()*b.height))
                        throw new IllegalArgumentException(tr("Detector.overlapping_annotation_review_the_ex"));
                }
                all.add(h);
            }
            var located=new ArrayList<>(groups);
            if (group!=null) located.add(group);
            return classified(all,darkEnabled,located,width,height,channels,automaticCount,reviews);
        }

        // 补标只追加在自动结果末尾，没有原始分类可供比较。
        public int remaining() { return automaticCount-reviews.size(); }

        /** 在未确认的晶位中等概率选取，不因某类缺陷较少而增加其抽中概率。 */
        public int sample(java.util.random.RandomGenerator random) {
            if (!ok() || remaining()==0) return -1;
            int skip=random.nextInt(remaining());
            for (int i=0;i<automaticCount;i++) {
                if (!reviews.containsKey(i) && skip--==0) return i;
            }
            return -1;
        }

        private Map<Integer,Review> recordReview(int index,boolean sampled) {
            if (index>=automaticCount || reviews.containsKey(index)) return reviews;
            var copy=new HashMap<>(reviews);
            copy.put(index,new Review(hits.get(index).kind(),sampled));
            return copy;
        }

        /** 确认已有分类无需生成模板，也不覆盖测量值和原始姿态。 */
        public Result confirmed(int index,boolean sampled) {
            Objects.checkIndex(index,automaticCount);
            return new Result(hits,normal,moved,missing,directBroken,dark,darkEnabled,error,groups,
                    width,height,channels,automaticCount,recordReview(index,sampled));
        }

        /**
         * 将已保存的复查样本应用到原结果。
         * 验证预期框以防队列刷新后索引对应了另一颗晶粒。
         * 修改原暗晶框的位置或角度时保留其子类。
         */
        public Result reviewed(int index,Template sample) {
            return reviewed(index,sample,hits.get(index).kind()==Kind.DARK);
        }

        /** 暗晶复查样本仍属于 HMT 断裂模板，单粒结果保留单独的训练标签。 */
        public Result reviewed(int index,Template sample,boolean asDark) {
            return reviewed(index,sample,asDark,false);
        }

        public Result reviewed(int index,Template sample,boolean asDark,boolean sampled) {
            Hit original=hits.get(index);
            if (!original.expected.equals(sample.reviewSite())) throw new IllegalArgumentException(tr("Detector.review_site_mismatch"));
            Kind kind=switch (sample.type()) {
                case NORMAL -> Kind.NORMAL;
                case BACKGROUND -> Kind.MISSING;
                case BROKEN -> asDark?Kind.DARK:Kind.BROKEN;
                case ROTATED,SHIFTED -> Kind.MOVED;
            };
            Rectangle box=new Rectangle(sample.crop()), target=original.expected;
            var updated=new ArrayList<>(hits);
            updated.set(index,new Hit(target,box,sample.name(),kind,
                    (int)Math.round(box.getCenterX()-target.getCenterX()),
                    (int)Math.round(box.getCenterY()-target.getCenterY()),sample.angle(),
                    original.score,original.background,List.of(),sample.type()));
            return classified(updated,darkEnabled,groups,width,height,channels,automaticCount,recordReview(index,sampled));
        }
    }

    /**
     * 统一使用 ImageIO 读取路径，支持已注册的图像解码器。
     * 把无法识别格式的空返回值转换为明确的读取异常。
     */
    public static BufferedImage read(Path path) throws IOException {
        BufferedImage image=ImageIO.read(path.toFile());
        if (image==null) throw new IOException(tr("Detector.cannot_decode_image")+path.getFileName());
        return image;
    }

    /**
     * 按固定整数权重转换为单通道灰度。
     * 逐行读取可以兼容带偏移的子图和不同的颜色模型。
     * 返回的 OpenCV 矩阵由调用者释放。
     */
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

    /**
     * 每颗晶粒对一个模板的最佳姿态。
     * 位移以预期中心为原点，旋转搜索更新同一条记录。
     */
    private static final class Best {
        double score=-1, angle;
        int dx,dy;
    }

    /**
     * 同类模板的累加器。
     * 十进制权重可避免同权投票因浮点累积误差改变次序。
     */
    private static final class Tally {
        java.math.BigDecimal total=java.math.BigDecimal.ZERO;
        Template leader;
        Best best;

        /**
         * 累加每个达标模板的权重。
         * 保留最高分样本用于后续优先级判断。
         */
        void add(Template t,Best match) {
            total=total.add(java.math.BigDecimal.valueOf(t.weight()));
            if (best==null || match.score>best.score || (match.score==best.score && t.priority()>leader.priority())) {
                leader=t;
                best=match;
            }
        }

        /**
         * 固化当前类别的代表样本，供界面解释覆盖原因。
         */
        Vote vote(boolean override) {
            return new Vote(leader.type(),total.doubleValue(),best.score,leader.name(),leader.priority(),override);
        }
    }

    /**
     * 单个预期晶位的投票状态。
     * 正常参考样本即使未过阈值也保留姿态和分数供诊断。
     */
    private static final class SiteVotes {
        final EnumMap<Type,Tally> byType=new EnumMap<>(Type.class);
        Best reference;

        /**
         * 每个模板只贡献一次投票，旋转遍历次数不改变权重。
         */
        void consider(Template t,Best match,boolean anchor) {
            if (anchor) reference=match;
            if (match.score>=t.threshold()) byType.computeIfAbsent(t.type(),key->new Tally()).add(t,match);
        }

        /**
         * 先按总权重排序，再检查能否由高优先级类别覆盖。
         * 覆盖者必须同时领先所有其他达标类别。
         * 完全相同的权重与分数按枚举次序稳定排序。
         */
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

        /**
         * 将获胜模板转换为四类状态。
         * 正常模板还需通过位移、角度及组位置复查。
         * 缺晶保留预期框，以免背景搜索结果被当成实测中心。
         */
        Hit finish(Rectangle expected,Template hmt,GroupMatcher.Match owner,Settings settings) {
            List<Vote> votes=rank(settings.overrideMargin());
            Type winner=votes.isEmpty()?Type.BROKEN:votes.get(0).type();
            Best normal=byType.containsKey(Type.NORMAL)?byType.get(Type.NORMAL).best:reference;
            double background=byType.containsKey(Type.BACKGROUND)?byType.get(Type.BACKGROUND).best.score:-1;
            Best pose=switch (winner) {
                case ROTATED, SHIFTED -> byType.get(winner).best;
                default -> normal;
            };
            // 主动标记的缺陷模板仍按投票分类。只有正常样本需要由容差决定是否异常。
            Motion motion=switch (winner) {
                case NORMAL -> Motion.assess(pose.dx,pose.dy,pose.angle,settings.offset(),settings.tolerance(),owner);
                case SHIFTED -> Motion.SHIFT;
                case ROTATED -> Motion.ROTATION;
                default -> Motion.NONE;
            };
            Kind kind=switch (winner) {
                case BACKGROUND -> Kind.MISSING;
                case BROKEN -> Kind.BROKEN;
                default -> motion==Motion.NONE?Kind.NORMAL:Kind.MOVED;
            };
            Rectangle box=new Rectangle(expected);
            if (kind==Kind.NORMAL || kind==Kind.MOVED) box.translate(pose.dx,pose.dy);
            double angle=pose.angle;
            if (kind==Kind.MOVED && winner!=Type.NORMAL && angle==0 && byType.containsKey(Type.NORMAL))
                angle=normal.angle;
            return new Hit(expected,box,votes.isEmpty()?hmt.name():votes.get(0).template(),kind,
                    pose.dx,pose.dy,angle,normal.score,background,votes,null,motion);
        }
    }

    /**
     * 使用固定模板位置或无组几何定位的便捷入口。
     */
    public static Result detect(BufferedImage image,List<Template> templates,Settings settings,BooleanSupplier stop) {
        return detect(image,templates,List.of(),settings,stop);
    }

    /**
     * 直接处理内存图像，在当前线程串行计算。
     * 批量检测使用相同结果结构并由 BatchDetector 调度。
     */
    public static Result detect(BufferedImage image,List<Template> templates,List<Group> groups,
                                Settings settings,BooleanSupplier stop) {
        return detect(image,templates,groups,settings,stop,null,1);
    }

    /**
     * 按设置创建后端并传递当前图片可用的线程预算。
     * 内存图没有文件路径，因此不能依赖机台坐标。
     */
    static Result detect(BufferedImage image,List<Template> templates,List<Group> groups,
                         Settings settings,BooleanSupplier stop,Executor inner,int threads) {
        OpenCV.loadLocally();
        var engine=InspectionEngine.create(templates,groups,settings,null);
        try { return engine.inspect(null,image,new InspectionEngine.Execution(inner,threads,stop)); }
        catch (RuntimeException ex) { throw ex; }
        catch (Exception ex) { throw new IllegalStateException(ex); }
    }

    /**
     * 将组内晶位按正常模板标识归类，然后分块匹配。
     * 同一预期框只能出现一次，重复位置会造成统计偏大。
     * 各块按原索引写回，保证并行度不影响导出次序。
     */
    static Result matchTemplates(BufferedImage image,List<Template> templates,List<Group> groups,
                                 Settings settings,BooleanSupplier stop,Executor inner,int threads) {
        List<Hit> hits=new ArrayList<>();
        Mat src=gray(image);
        Set<Rectangle> visited=new HashSet<>();
        List<GroupMatcher.Match> located=List.of();
        Map<Rectangle,GroupMatcher.Match> owners=new IdentityHashMap<>();
        Map<String,List<Rectangle>> slots=new HashMap<>();
        try {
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
                Collections.addAll(hits,ordered);
            }
        } finally { src.release(); }
        if (hits.isEmpty()) throw new IllegalArgumentException(tr("Detector.set_hmt_positions_first"));
        return Result.classified(hits,false,located,
                image.getWidth(),image.getHeight(),image.getColorModel().getNumComponents());
    }

    /**
     * 把连续索引拆成多个独立任务。
     * 即使部分任务失败，也要等其他线程退出才可释放共享 Mat。
     * 解包异步异常，保留取消与检测错误之间的区别。
     */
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

    /**
     * 根据旋转裁图的透明通道生成有效区域掩码。
     * 无需掩码时用空矩阵表示，调用者统一释放。
     */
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
    /**
     * 对一组晶位共享每个角度的旋转模板。
     * 交替搜索正负角并优先保留零角，减少对称图案引入的偏差。
     * 边缘背景只比较可见部分，按实际有效像素数归一化。
     * 所有子矩阵均在原图释放前结束使用。
     */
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
