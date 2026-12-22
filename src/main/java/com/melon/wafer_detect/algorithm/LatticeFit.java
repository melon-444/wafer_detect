package com.melon.wafer_detect.algorithm;
import static com.melon.wafer_detect.i18n.Messages.tr;


import com.melon.wafer_detect.model.WaferLayout.*;
import java.awt.Rectangle;
import java.util.*;
import java.util.function.ToDoubleFunction;

/** Estimate a regular horizontal group array from complete, measured groups on one calibrated frame. */
public record LatticeFit(int count,double width,double height,double spacing,double pitchX,double pitchY,
                         double offsetX,double offsetY) {
    /**
     * 单轴周期和相位，二者与输入布局使用同一长度单位。
     */
    private record Axis(double pitch,double phase) {}

    /**
     * 只用实测的最大粒数组估计周期，避免截断组拉低间距。
     * 先按视场宽高换算坐标，再旋回晶格轴系。
     * 当组包络超过周期时拒绝这组标定。
     */
    public static LatticeFit estimate(Detector.Result result,Point center,Plan p) {
        if (result==null || !result.ok() || result.groups().isEmpty())
            throw new IllegalArgumentException(tr("LatticeFit.run_group_detection_on_this_image_"));
        if (center==null) throw new IllegalArgumentException(tr("LatticeFit.locate_this_field_first"));
        var groups=result.groups().stream().filter(g->!g.inferred() && !g.sites().isEmpty()).toList();
        int n=groups.stream().mapToInt(g->g.sites().size()).max().orElse(0);
        var full=groups.stream().filter(g->g.sites().size()==n).toList();
        if (full.size()<6) throw new IllegalArgumentException(tr("LatticeFit.choose_an_image_with_more_complete"));
        double sx=p.fieldX()/result.width(),sy=p.fieldY()/result.height();
        double width=median(full,g->g.sites().get(0).width)*sx,height=median(full,g->g.sites().get(0).height)*sy;
        List<Point> centers=new ArrayList<>();
        List<Double> gaps=new ArrayList<>();
        double cos=Math.cos(Math.toRadians(p.angle())),sin=Math.sin(Math.toRadians(p.angle()));
        for (var g:full) {
            var sites=g.sites().stream().sorted(Comparator.comparingDouble(Rectangle::getCenterX)).toList();
            for (int i=1;i<n;i++)
                gaps.add((sites.get(i).getCenterX()-sites.get(i-1).getCenterX())*sx);
            double x=center.x()-p.fieldX()/2+sx*sites.stream().mapToDouble(Rectangle::getCenterX).average().orElseThrow();
            double y=center.y()-p.fieldY()/2+sy*sites.stream().mapToDouble(Rectangle::getCenterY).average().orElseThrow();
            centers.add(new Point(x*cos+y*sin,-x*sin+y*cos));
        }
        double spacing=n==1?width:median(gaps,d->d);
        var x=axis(centers,Point::x,width);
        var y=axis(centers,Point::y,height);
        if (spacing<width || width+(n-1)*spacing>x.pitch || height>y.pitch)
            throw new IllegalArgumentException(tr("LatticeFit.groups_overlap_check_calibration_a"));
        return new LatticeFit(n,width,height,spacing,x.pitch,y.pitch,x.phase,y.phase);
    }

    /**
     * 行列各自聚类，至少两个观测点才能支撑一条轴线。
     * 用相邻间距的中位数估计周期，再用跨多格的距离修正。
     * 最终将相位折回离零最近的周期，减小对所选基准行的依赖。
     */
    private static Axis axis(List<Point> points,ToDoubleFunction<Point> coord,double size) {
        var values=points.stream().mapToDouble(coord).sorted().toArray();
        List<Double> bands=new ArrayList<>(),gaps=new ArrayList<>();
        for (int i=0;i<values.length;) {
            int end=i+1;
            while (end<values.length && values[end]-values[i]<size) end++;
            if (end-i>=2) {
                double pos=values[(i+end)/2];
                if (!bands.isEmpty()) gaps.add(pos-bands.get(bands.size()-1));
                bands.add(pos);
            }
            i=end;
        }
        if (gaps.size()<2) throw new IllegalArgumentException(tr("LatticeFit.at_least_three_stable_rows_and_col"));
        double rough=median(gaps,v->v);
        double base=bands.get(bands.size()/2);
        var slopes=new ArrayList<Double>();
        for (double v:bands) {
            double steps=Math.rint((v-base)/rough);
            if (steps!=0) slopes.add((v-base)/steps);
        }
        double pitch=median(slopes,v->v);
        double phase=median(bands,v->v-Math.rint((v-base)/pitch)*pitch);
        return new Axis(pitch,Math.IEEEremainder(phase,pitch));
    }

    /**
     * 样本数为偶数时取两个中间值的平均，避免向某一边偏移。
     */
    private static <T> double median(List<T> values,ToDoubleFunction<T> fn) {
        double[] sorted=values.stream().mapToDouble(fn).sorted().toArray();
        return (sorted[(sorted.length-1)/2]+sorted[sorted.length/2])/2;
    }
}
