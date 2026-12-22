package com.melon.wafer_detect.algorithm;
import static com.melon.wafer_detect.i18n.Messages.tr;


import com.melon.wafer_detect.algorithm.GroupMatcher.Match;
import com.melon.wafer_detect.model.Library.Group;
import com.melon.wafer_detect.model.WaferLayout.*;
import java.awt.Rectangle;
import java.util.*;

/** Infer a pixel lattice from real peaks only. Synthetic positions never vote for other positions. */
class GlobalGrid {
    /**
     * 以拟合相位为原点的整数索引。
     * 不同图片的相位可能不同，这个索引不能跨图去重。
     */
    private record Cell(int x,int y) {}

    /**
     * 先以完整组估计主周期，再按残差筛选可投票的锚点。
     * 每个格点只保留一个最可信观测，避免重复峰支配统计。
     * 行列坐标分别取中位数，局部支持不足时只在完整模式补位。
     * 两侧额外检查一个周期，只允许图像边缘的部分组。
     */
    static List<Match> fit(List<Match> peaks,List<Group> groups,int w,int h,boolean rectangle) {
        // Use pixel units on both axes. Edge singletons cannot determine the phase of the main lattice.
        var result=new Detector.Result(List.of(),0,0,0,0,null,peaks,w,h,1);
        var camera=new Plan(2.*Math.max(w,h),0,1,1,1,1,1,1,0,0,0,w,h,w,h,true,false,List.of(),Map.of());
        var fit=LatticeFit.estimate(result,new Point(w/2.,h/2.),camera);
        var full=peaks.stream().filter(m->m.sites().size()==fit.count()).toList();
        Group pattern=groups.stream().filter(g->g.slots().size()==fit.count()).max(Comparator.comparingLong(
                g->full.stream().filter(m->m.name().equals(g.name())).count())).orElseThrow();
        Rectangle footprint=pattern.slots().stream().reduce(Rectangle::union).orElseThrow();
        double dx=fit.pitchX(),dy=fit.pitchY(),ox=fit.offsetX(),oy=fit.offsetY();
        Map<Cell,Match> anchors=new HashMap<>();
        Map<Integer,List<Double>> rows=new HashMap<>(),cols=new HashMap<>();
        for (var m:full) {
            int i=(int)Math.round((m.x()-ox)/dx),j=(int)Math.round((m.y()-oy)/dy);
            double ex=m.x()-ox-i*dx,ey=m.y()-oy-j*dy;
            if (Math.abs(ex)>fit.width()*.35 || Math.abs(ey)>fit.height()*.3) continue;
            anchors.merge(new Cell(i,j),m,(a,b)->a.score()>b.score()?a:b);
        }
        if (anchors.size()*2<=full.size()) throw new IllegalArgumentException(tr("GlobalGrid.grid_fit_failed_try_manual_or_lear"));
        anchors.forEach((c,m)->{
            rows.computeIfAbsent(c.y,k->new ArrayList<>()).add(m.y());
            cols.computeIfAbsent(c.x,k->new ArrayList<>()).add(m.x());
        });
        var xs=range(cols); var ys=range(rows);
        var output=new ArrayList<Match>();
        for (int j=ys.getMin();j<=ys.getMax();j++) for (int i=xs.getMin()-1;i<=xs.getMax()+1;i++) {
            boolean boundary=i<xs.getMin() || i>xs.getMax();
            double x=median(cols.get(i),ox+i*dx),y=median(rows.get(j),oy+j*dy);
            var m=GroupPositioning.at(pattern,(int)Math.round(x-footprint.getCenterX()),
                    (int)Math.round(y-footprint.getCenterY()),w,h);
            if (m==null) continue;
            // Extend one column only for a partial group at a camera edge, never across blank fields.
            if (boundary && m.sites().size()==fit.count()) continue;
            var anchor=anchors.get(new Cell(i,j));
            if (anchor!=null) { output.add(anchor); continue; }
            int local=0;
            for (int a=-2;a<=2;a++) for (int b=-2;b<=2;b++)
                if (anchors.containsKey(new Cell(i+a,j+b))) local++;
            if (!rectangle && (local<3 || !rows.containsKey(j) ||
                    (!boundary && !cols.containsKey(i)))) continue;
            output.add(new Match(m.name(),m.hmtId(),m.box(),m.sites(),0,m.x(),m.y(),m.column(),m.row(),true,true));
        }
        if (output.isEmpty()) throw new IllegalArgumentException(tr("GlobalGrid.unable_to_fit_lattice"));
        return output;
    }

    /**
     * 用至少有两个锚点的行列确定外边界。
     * 孤立的错位组不能把整个矩形向外扩大一列。
     */
    private static IntSummaryStatistics range(Map<Integer,List<Double>> lines) {
        var stats=lines.entrySet().stream().filter(e->e.getValue().size()>=2).mapToInt(Map.Entry::getKey).summaryStatistics();
        if (stats.getCount()<3) throw new IllegalArgumentException(tr("GlobalGrid.insufficient_grid_support"));
        return stats;
    }

    /**
     * 样本不足时采用拟合值，避免孤点直接拖动整行。
     */
    private static double median(List<Double> values,double fallback) {
        if (values==null || values.size()<2) return fallback;
        values.sort(Double::compare);
        return values.get(values.size()/2);
    }
}
