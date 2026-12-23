package com.melon.wafer_detect.algorithm;
import static com.melon.wafer_detect.i18n.Messages.tr;


import com.melon.wafer_detect.algorithm.GroupMatcher.*;
import com.melon.wafer_detect.model.*;
import com.melon.wafer_detect.model.GroupPlan.*;
import com.melon.wafer_detect.model.Library.Group;
import nu.pattern.OpenCV;
import org.opencv.core.Mat;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.util.*;
import java.util.function.BooleanSupplier;

/** Group localization is independent of the classifier operating on each resulting slot. */
public class GroupPositioning {
    /**
     * 按存档中的策略定位组。
     * 后续分类器只依赖组内的预期晶粒框。
     */
    public static List<Match> locate(Mat gray,List<Group> groups,int tolerance,BooleanSupplier stop,GroupPlan plan) {
        return GroupLocator.forPlan(plan).locate(gray,groups,tolerance,stop);
    }

    /**
     * 良品布局和勾选平移校正的人工布局按实测组配准。
     * 分辨率改变后旧像素位置失效，必须重新标定。
     * 个别组缺失时仍按已保存的位置检测。
     */
    static List<Match> fromFrame(Mat gray,List<Group> groups,int tolerance,BooleanSupplier stop,GroupPlan plan) {
        var frame=plan.current();
        int w=gray.cols(),h=gray.rows();
        if (frame==null || frame.slots().isEmpty()) throw new IllegalArgumentException(tr("GroupPositioning.configure_the_selected_layou"));
        if (w!=frame.width() || h!=frame.height()) throw new IllegalArgumentException(tr("GroupPositioning.layout_resolution_differs_fr"));
        // 只使用直接匹配的锚点，防止推算位置反过来影响整图基准。
        var peaks=plan.registerFrame()?GroupMatcher.match(gray,groups,tolerance,stop,true):List.<Match>of();
        var actual=slots(peaks,groups,w,h);
        var shift=plan.mode()==Mode.MANUAL && frame.slots().size()<3
                ?new int[2]:register(frame.slots(),actual,groups);
        List<Match> result=new ArrayList<>();
        for (Slot slot:frame.slots()) {
            Group g=group(groups,slot.group());
            var m=at(g,slot.x()+shift[0],slot.y()+shift[1],w,h);
            if (m!=null) result.add(m);
        }
        if (result.isEmpty()) throw new IllegalArgumentException(tr("GroupPositioning.no_complete_sites_in_layout"));
        return List.copyOf(result);
    }

    /**
     * 使用模板标识解析布局引用。
     * 组被删后提示重建布局，避免按列表下标绑定到其他模板。
     */
    public static Group group(List<Group> groups,String id) {
        return groups.stream().filter(g->g.id().equals(id)).findFirst()
                .orElseThrow(()->new IllegalArgumentException(tr("GroupPositioning.referenced_group_was_removed")));
    }

    // Clip by individual dies. A group crossing the camera boundary can still contribute one valid die.
    /**
     * 组原点加上晶粒的相对位置得到原图矩形。
     * 仅保留完整落入图像的晶粒，边界上允许出现单粒组。
     * 由布局生成的组没有实测匹配分数。
     */
    static Match at(Group group,int x,int y,int w,int h) {
        var bounds=new Rectangle(w,h);
        var sites=group.slots().stream().map(r->new Rectangle(r.x+x,r.y+y,r.width,r.height))
                .filter(bounds::contains).toList();
        if (sites.isEmpty()) return null;
        var box=sites.stream().reduce(Rectangle::union).orElseThrow();
        double cx=box.getCenterX(),cy=box.getCenterY();
        return new Match(group.name(),group.hmtId(),box,sites,0,cx,cy,new Axis(cx,0,0),new Axis(cy,0,0),true,false);
    }

    /**
     * 用第一颗可见晶粒逆推模板原点。左边缘处模板的首颗可能已在画面外。
     * 对截断组重新展开候选原点，只有全部可见框一致才允许导入。
     */
    public static List<Slot> slots(List<Match> matches,List<Group> groups,int w,int h) {
        List<Slot> result=new ArrayList<>();
        for (var m:matches) for (var g:groups) if (g.name().equals(m.name()) && g.hmtId().equals(m.hmtId())) {
            var a=m.sites().get(0);
            for (var b:g.slots()) {
                int x=a.x-b.x,y=a.y-b.y;
                if (m.sites().size()!=g.slots().size()) {
                    var candidate=at(g,x,y,w,h);
                    if (candidate==null || !candidate.sites().equals(m.sites())) continue;
                }
                result.add(new Slot(g.id(),x,y));
                break;
            }
            break;
        }
        return result;
    }

    /**
     * 从一张良品图提取实测组，插值点不参与学习。
     * 这里只保留坐标，灰度矩阵在返回前释放。
     */
    public static Frame observe(BufferedImage image,List<Group> groups,BooleanSupplier stop) {
        OpenCV.loadLocally();
        var gray=Detector.gray(image);
        try {
            var slots=slots(GroupMatcher.match(gray,groups,3,stop,true),groups,gray.cols(),gray.rows());
            if (slots.isEmpty()) throw new IllegalArgumentException(tr("GroupPositioning.no_groups_found_in_reference"));
            return new Frame(gray.cols(),gray.rows(),slots);
        } finally { gray.release(); }
    }

    /**
     * 只合并同一种组模板的观测。
     * 两轴分别限制偏差，防止边缘单粒组混入完整组。
     */
    private static boolean near(Slot a,Slot b,int radius) {
        return a.group().equals(b.group()) && Math.abs(a.x()-b.x())<=radius && Math.abs(a.y()-b.y())<=radius;
    }

    // Restrict registration to less than half a die to prevent a one-period slip.
    /**
     * 以各轴位移的中位数估计相机平移。
     * 配对窗口受晶粒宽度限制，避免错配到相邻周期。
     * 支持点过少时保持参考位置。
     */
    static int[] register(List<Slot> ref,List<Slot> samples,List<Group> groups) {
        if (samples.isEmpty()) return new int[2];
        List<Integer> xs=new ArrayList<>(),ys=new ArrayList<>();
        for (var p:ref) {
            int radius=Math.max(2,group(groups,p.group()).slots().get(0).width/2);
            for (var q:samples) if (near(p,q,radius)) {
                xs.add(q.x()-p.x()); ys.add(q.y()-p.y()); break;
            }
        }
        if (xs.size()<Math.min(3,ref.size())) return new int[2];
        Collections.sort(xs); Collections.sort(ys);
        return new int[]{xs.get(xs.size()/2),ys.get(ys.size()/2)};
    }

    /**
     * 第一张图片定义学习坐标系，其余各帧先消除平移。
     * 同一帧内的相邻重复峰最多贡献一票。
     * 稳定率的分母包含所有参考帧，偶发杂点不会变成固定晶位。
     */
    public static Frame learn(List<Frame> frames,List<Group> groups,double fraction) {
        if (frames.isEmpty() || !(fraction>.5 && fraction<=1)) throw new IllegalArgumentException(tr("GroupPositioning.check_reference_images_and_m"));
        Frame base=frames.get(0);
        var votes=new LinkedHashMap<Slot,Integer>();
        for (Frame f:frames) {
            if (f.width()!=base.width() || f.height()!=base.height()) throw new IllegalArgumentException(tr("GroupPositioning.reference_resolutions_differ"));
            int[] delta=register(base.slots(),f.slots(),groups);
            Set<Slot> seen=new HashSet<>();
            for (var s:f.slots()) {
                Slot aligned=new Slot(s.group(),s.x()-delta[0],s.y()-delta[1]);
                int radius=Math.max(2,group(groups,s.group()).slots().get(0).width/3);
                var key=votes.keySet().stream().filter(k->near(k,aligned,radius)).findFirst().orElse(aligned);
                // At most one vote from a given frame per site.
                if (seen.add(key)) votes.merge(key,1,Integer::sum);
            }
        }
        var stable=votes.keySet().stream().filter(k->votes.get(k)>=fraction*frames.size()).toList();
        if (stable.isEmpty()) throw new IllegalArgumentException(tr("GroupPositioning.no_stable_sites_use_good_ima"));
        return new Frame(base.width(),base.height(),stable);
    }
}
