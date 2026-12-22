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
    public static List<Match> locate(Mat gray,List<Group> groups,int tolerance,BooleanSupplier stop,GroupPlan plan) {
        if (!plan.active()) return GroupMatcher.locate(gray,groups,tolerance,stop);
        var frame=plan.current();
        int w=gray.cols(),h=gray.rows();
        if (plan.mode()==Mode.GLOBAL) {
            var peaks=GroupMatcher.match(gray,groups,tolerance,stop,true);
            return GlobalGrid.fit(peaks,groups,w,h,plan.rectangle());
        }
        if (frame==null || frame.slots().isEmpty()) throw new IllegalArgumentException(tr("GroupPositioning.configure_the_selected_layou"));
        if (w!=frame.width() || h!=frame.height()) throw new IllegalArgumentException(tr("GroupPositioning.layout_resolution_differs_fr"));
        // A manual frame stays fixed. A learned frame may follow small camera translations.
        var peaks=plan.mode()==Mode.LEARNED?GroupMatcher.match(gray,groups,tolerance,stop,true):List.<Match>of();
        var actual=slots(peaks,groups);
        var shift=register(frame.slots(),actual,groups);
        List<Match> result=new ArrayList<>();
        for (Slot slot:frame.slots()) {
            Group g=group(groups,slot.group());
            var m=at(g,slot.x()+shift[0],slot.y()+shift[1],w,h);
            if (m!=null) result.add(m);
        }
        if (result.isEmpty()) throw new IllegalArgumentException(tr("GroupPositioning.no_complete_sites_in_layout"));
        return List.copyOf(result);
    }

    public static Group group(List<Group> groups,String id) {
        return groups.stream().filter(g->g.id().equals(id)).findFirst()
                .orElseThrow(()->new IllegalArgumentException(tr("GroupPositioning.referenced_group_was_removed")));
    }

    // Clip by individual dies. A group crossing the camera boundary can still contribute one valid die.
    static Match at(Group group,int x,int y,int w,int h) {
        var bounds=new Rectangle(w,h);
        var sites=group.slots().stream().map(r->new Rectangle(r.x+x,r.y+y,r.width,r.height))
                .filter(bounds::contains).toList();
        if (sites.isEmpty()) return null;
        var box=sites.stream().reduce(Rectangle::union).orElseThrow();
        double cx=box.getCenterX(),cy=box.getCenterY();
        return new Match(group.name(),group.hmtId(),box,sites,0,cx,cy,new Axis(cx,0,0),new Axis(cy,0,0),true,false);
    }

    public static List<Slot> slots(List<Match> matches,List<Group> groups) {
        List<Slot> result=new ArrayList<>();
        for (var m:matches) for (var g:groups) if (g.name().equals(m.name()) && g.hmtId().equals(m.hmtId())) {
            var a=m.sites().get(0);
            var b=g.slots().get(0);
            result.add(new Slot(g.id(),a.x-b.x,a.y-b.y));
            break;
        }
        return result;
    }

    public static Frame observe(BufferedImage image,List<Group> groups,BooleanSupplier stop) {
        OpenCV.loadLocally();
        var gray=Detector.gray(image);
        try {
            var slots=slots(GroupMatcher.match(gray,groups,3,stop,true),groups);
            if (slots.isEmpty()) throw new IllegalArgumentException(tr("GroupPositioning.no_groups_found_in_reference"));
            return new Frame(gray.cols(),gray.rows(),slots);
        } finally { gray.release(); }
    }

    private static boolean near(Slot a,Slot b,int radius) {
        return a.group().equals(b.group()) && Math.abs(a.x()-b.x())<=radius && Math.abs(a.y()-b.y())<=radius;
    }

    // Restrict registration to less than half a die to prevent a one-period slip.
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
