package com.melon.wafer_detect.algorithm;
import static com.melon.wafer_detect.i18n.Messages.tr;


import com.melon.wafer_detect.model.Library.Group;
import com.melon.wafer_detect.model.Library.Template;
import nu.pattern.OpenCV;
import org.opencv.core.*;
import org.opencv.imgproc.Imgproc;

import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.function.ToDoubleFunction;

/**
 * 在整张图上定位已标定的候选晶粒组。
 * 模板相关度用于判断组的存在，组内每颗晶粒仍独立分类。
 */
public final class GroupMatcher {
    private GroupMatcher() {}

    /**
     * 单个轴的稳健统计结果。
     * 方差使用像素平方，samples 只包含通过离群过滤的直接观测。
     */
    public record Axis(double mean, double variance, int samples) {
        /**
         * 至少需要两个参考点。
         * 同时越过绝对容差和三倍标准差才认为偏移。
         */
        public boolean outside(double value, int tolerance) {
            return samples>=2 && Math.abs(value-mean)>Math.max(tolerance,3*Math.sqrt(variance));
        }
    }

    /**
     * 记录组框、各晶位和定位依据。
     * 推算组的分数不代表模板相关度，展示时应单独标识。
     */
    public record Match(String name, String hmtId, Rectangle box, List<Rectangle> sites,
                        double score, double x, double y, Axis column, Axis row, boolean inferred,
                        boolean abnormal) {
        /**
         * 将晶粒相对位移叠加到实测组中心，复查行列一致性。
         */
        boolean displaced(int dx,int dy,int tolerance) {
            return column.outside(x+dx,tolerance) || row.outside(y+dy,tolerance);
        }
    }

    /**
     * 区分模板外框和所有晶粒的最小覆盖框。
     * 组间比较以覆盖框为准，避免背景边距影响重叠判断。
     */
    private record Candidate(Group group, Rectangle box, Rectangle footprint, double score, boolean inferred) {
        /**
         * 以实际晶位覆盖范围的中心进行横向聚类。
         */
        double x() { return footprint.getCenterX(); }
        /**
         * 纵向聚类忽略模板上下留白。
         */
        double y() { return footprint.getCenterY(); }
        /**
         * 组内颗数用于抑制完整组内部的单晶候选。
         */
        int size() { return group.slots().size(); }
        /**
         * 从参考组平移产生缺口候选。
         * 清除原相关分数，推算不能伪装成直接匹配。
         */
        Candidate shift(int dx,int dy) {
            return new Candidate(group,translated(box,dx,dy),translated(footprint,dx,dy),0,true);
        }
    }

    /**
     * 平移矩形副本，避免修改存档内可复用的相对位置。
     */
    private static Rectangle translated(Rectangle r,int x,int y) {
        Rectangle result=new Rectangle(r);
        result.translate(x,y);
        return result;
    }

    /** Auto-label just the example patch. Positions are stored in group coordinates. */
    public static List<Rectangle> label(BufferedImage crop, Template hmt) {
        OpenCV.loadLocally();
        int w=hmt.image().getWidth(),h=hmt.image().getHeight();
        if (crop.getWidth()<w || crop.getHeight()<h)
            throw new IllegalArgumentException(tr("GroupMatcher.include_one_complete_hmt_die_in_"));
        Mat src=Detector.gray(crop), pat=Detector.gray(hmt.image()), scores=new Mat();
        try {
            Imgproc.matchTemplate(src,pat,scores,Imgproc.TM_CCOEFF_NORMED);
            List<Rectangle> slots=new ArrayList<>();
            while (true) {
                var peak=Core.minMaxLoc(scores);
                if (peak.maxVal<.72) break;
                int x=(int)peak.maxLoc.x,y=(int)peak.maxLoc.y;
                slots.add(new Rectangle(x,y,w,h));
                Imgproc.rectangle(scores,new Point(x-w+1,y-h+1),new Point(x+w-1,y+h-1),new Scalar(-1),-1);
            }
            slots.sort(Comparator.comparingInt(s->s.x));
            return slots;
        } finally { src.release(); pat.release(); scores.release(); }
    }

    /**
     * 局部定位保留相邻行列投票和缺口补位。
     */
    static List<Match> locate(Mat src,List<Group> groups,int tolerance,BooleanSupplier stop) {
        return match(src,groups,tolerance,stop,false);
    }

    /**
     * 按相关度和组大小抑制重复峰。
     * 直接模式到此结束，让全局拟合和良品学习只看到实测组。
     * 局部模式再通过共同的行列估计缺失位置。
     */
    static List<Match> match(Mat src,List<Group> groups,int tolerance,BooleanSupplier stop,boolean direct) {
        var candidates=new ArrayList<Candidate>();
        for (Group group:groups) {
            if (stop.getAsBoolean()) throw new CancellationException();
            propose(src,group,candidates,stop);
        }
        // A matching single die inside an intact group is not a separate group.
        candidates.sort(Comparator.comparingDouble((Candidate c)->c.score*Math.sqrt(c.size())).reversed());
        List<Candidate> found=new ArrayList<>();
        for (Candidate c:candidates) {
            if (stop.getAsBoolean()) throw new CancellationException();
            if (found.stream().noneMatch(a->overlap(a,c))) found.add(c);
        }
        if (direct) return found.stream().map(c->describe(c,new Axis(c.x(),0,1),new Axis(c.y(),0,1),tolerance)).toList();
        if (found.isEmpty()) throw new IllegalArgumentException(tr("GroupMatcher.no_groups_found_check_the_crop_a"));
        int w=found.get(0).group.slots().get(0).width;
        int h=found.get(0).group.slots().get(0).height;
        double tx=Math.max(3,w*.65),ty=Math.max(3,h*.45);
        List<Band> columns=bands(found,Candidate::x,tx,tolerance);
        List<Band> rows=bands(found,Candidate::y,ty,tolerance);
        Map<Candidate,Band> membership=new IdentityHashMap<>();
        for (var column:columns) column.items.forEach(c->membership.put(c,column));
        int minSupport=Math.max(2,(int)Math.ceil(rows.size()*.35));
        var reference=columns.stream().map(GroupMatcher::reference).filter(Objects::nonNull)
                .filter(ref->ref.count>=minSupport)
                .sorted(Comparator.comparingInt((Reference r)->r.sample.size()).reversed()).toList();
        boolean mixed=reference.stream().anyMatch(ref->ref.sample.size()>1);
        double first=reference.stream().mapToDouble(ref->ref.column.center).min().orElse(0);
        double last=reference.stream().mapToDouble(ref->ref.column.center).max().orElse(first);
        // Both indexes contain direct observations only. A filled gap must never vote
        // for another gap, or a handful of peaks can generate an entire extra line.
        var byRow=new Neighbors(Candidate::y,tolerance);
        var byColumn=new Neighbors(Candidate::x,tolerance);
        Map<Band,Group> types=new IdentityHashMap<>();
        for (var ref:reference) types.put(ref.column,ref.sample.group);
        for (Band row:rows) {
            for (Candidate c:row.items) {
                Band col=membership.get(c);
                if (types.get(col)!=c.group) continue;
                byRow.observe(row,col,c);
                byColumn.observe(col,row,c);
            }
        }
        List<Match> result=new ArrayList<>();
        for (Band row:rows) {
            if (stop.getAsBoolean()) throw new CancellationException();
            List<Candidate> cells=new ArrayList<>(row.items);
            // Ignore isolated single-die peaks between well supported columns of a repeating array.
            if (mixed && reference.size()>=3) cells.removeIf(c->c.size()==1 && c.x()>first && c.x()<last
                    && membership.get(c).items.size()<minSupport);
            double left=row.items.stream().mapToDouble(Candidate::x).min().orElseThrow();
            double right=row.items.stream().mapToDouble(Candidate::x).max().orElseThrow();
            for (Reference ref:reference) {
                Band col=ref.column;
                Candidate sample=ref.sample;
                boolean internal=col.center>left && col.center<right;
                if (row.items.size()<2 || (!internal && ref.count<Math.max(3,rows.size()*.65))) continue;
                if (byRow.has(row,col)) continue;
                double y=byRow.predict(row,col);
                if (!Double.isFinite(y)) continue;
                double x=byColumn.predict(col,row);
                if (!Double.isFinite(x)) continue;
                Candidate gap=sample.shift((int)Math.round(x-sample.x()),(int)Math.round(y-sample.y()));
                if (!new Rectangle(src.cols(),src.rows()).contains(gap.box)) continue;
                // A surviving die of a damaged triple can look like a perfect edge singleton.
                if (cells.stream().anyMatch(c->overlap(c,gap) && (c.size()>gap.size()
                        || c.size()==gap.size() && (membership.get(c)==col || membership.get(c).items.size()>=minSupport)))) continue;
                cells.removeIf(c->overlap(c,gap));
                cells.add(gap);
                membership.put(gap,col);
            }
            for (Candidate c:cells) {
                Band col=membership.get(c);
                result.add(describe(c,col.stats,row.stats,tolerance));
            }
        }
        // A displaced die may have formed a separate weak row before its triple was
        // restored. Do not count it again as an independent single-die group.
        var restored=result.stream().filter(m->m.inferred && m.sites.size()>1).toList();
        if (!restored.isEmpty()) result.removeIf(m->!m.inferred && m.sites.size()==1 &&
                restored.stream().anyMatch(g->g.hmtId.equals(m.hmtId)
                        && g.sites.stream().anyMatch(s->s.intersects(m.sites.get(0)))));
        result.sort(Comparator.comparingDouble((Match m)->m.row.mean).thenComparingDouble(Match::x));
        return result;
    }

    /** Register two rows using their common columns, or two columns using their common rows. */
    private static final class Neighbors {
        private final ToDoubleFunction<Candidate> coordinate;
        private final int tolerance;
        private final Map<Band,Map<Band,Candidate>> observations=new IdentityHashMap<>();

        /**
         * 同一邻接结构分别用于横向和纵向推算。
         * 坐标函数选择轴，投票窗口最小为一个像素。
         */
        Neighbors(ToDoubleFunction<Candidate> coordinate,int tolerance) {
            this.coordinate=coordinate;
            this.tolerance=Math.max(1,tolerance);
        }

        /**
         * 每个行列交点只记录分数最高的直接观测。
         */
        void observe(Band line,Band cross,Candidate candidate) {
            var values=observations.computeIfAbsent(line,k->new IdentityHashMap<>());
            values.merge(cross,candidate,(a,b)->a.score>=b.score?a:b);
        }

        /**
         * 已有可靠观测的交点无需补位。
         */
        boolean has(Band line,Band cross) {
            return observations.containsKey(line) && observations.get(line).containsKey(cross);
        }

        /**
         * 使用最近且具有目标交点的相邻线预测坐标。
         * 距离相同但预测冲突时返回 NaN，禁止用更远参考强行覆盖。
         */
        double predict(Band line,Band cross) {
            var target=observations.get(line);
            if (target==null || target.size()<2) return Double.NaN;
            double nearest=Double.POSITIVE_INFINITY,estimate=Double.NaN;
            // Choose by distance first, not by which line happens to pass the vote.
            // A tie on the nearest line must not trigger a search farther out.
            for (var entry:observations.entrySet()) {
                Band other=entry.getKey();
                Candidate anchor=entry.getValue().get(cross);
                if (anchor==null || other.stats.outside(coordinate.applyAsDouble(anchor),tolerance)) continue;
                nearest=Math.min(nearest,Math.abs(line.center-other.center));
            }
            for (var entry:observations.entrySet()) {
                Band other=entry.getKey();
                if (Math.abs(line.center-other.center)!=nearest) continue;
                var source=entry.getValue();
                Candidate anchor=source.get(cross);
                if (anchor==null || other.stats.outside(coordinate.applyAsDouble(anchor),tolerance)) continue;
                var offsets=new double[Math.min(target.size(),source.size())];
                int n=0;
                for (var pair:target.entrySet()) {
                    var from=source.get(pair.getKey());
                    if (from!=null) offsets[n++]=coordinate.applyAsDouble(pair.getValue())-coordinate.applyAsDouble(from);
                }
                double shift=dominantOffset(offsets,n,Math.max(target.size(),source.size()),tolerance);
                if (!Double.isFinite(shift)) continue;
                double value=coordinate.applyAsDouble(anchor)+shift;
                if (!Double.isFinite(estimate)) estimate=value;
                else if (Math.abs(estimate-value)<=tolerance) estimate=(estimate+value)/2;
                else return Double.NaN;
            }
            return estimate;
        }
    }

    // One vote per shared position. Only a unique largest cluster of similar signed
    // distances may supply the shift. A sparse line cannot seed a full neighboring line.
    /**
     * 在有符号间距上寻找唯一的最大支持窗口。
     * 相同支持数的竞争窗口表示间距不确定。
     * 同时检查共同样本中的多数和整行覆盖率。
     */
    static double dominantOffset(double[] offsets,int count,int lineSize,int tolerance) {
        if (count<2) return Double.NaN;
        Arrays.sort(offsets,0,count);
        int best=0;
        double mean=Double.NaN;
        for (int start=0,end=0;start<count;start++) {
            while (end<count && offsets[end]-offsets[start]<=2.0*tolerance) end++;
            int votes=end-start;
            if (votes>best) {
                best=votes;
                mean=Arrays.stream(offsets,start,end).average().orElseThrow();
            } else if (votes==best) mean=Double.NaN;
        }
        return best>=2 && best*2>count && best*2>=lineSize ? mean : Double.NaN;
    }

    /**
     * 某列中获得过半支持的组模板及其出现次数。
     */
    private record Reference(Band column,Candidate sample,int count) {}
    /**
     * 至少两次同类型观测才能成为推算参照。
     * 多数规则防止单颗幸存晶粒将三晶组改成单晶组。
     */
    private static Reference reference(Band column) {
        Map<String,Integer> votes=new HashMap<>();
        Reference best=null;
        for (var c:column.items) {
            int n=votes.merge(c.group.id(),1,Integer::sum);
            if (n>=2 && n>column.items.size()/2) best=new Reference(column,c,n);
        }
        return best;
    }

    /**
     * 将模板相对坐标转换为原图坐标，附加位置异常信息。
     */
    private static Match describe(Candidate c,Axis column,Axis row,int tolerance) {
        List<Rectangle> sites=c.group.slots().stream().map(s->translated(s,c.box.x,c.box.y)).toList();
        return new Match(c.group.name(),c.group.hmtId(),c.box,sites,c.score,c.x(),c.y(),column,row,c.inferred,
                c.inferred || column.outside(c.x(),tolerance) || row.outside(c.y(),tolerance));
    }

    /**
     * 使用较小覆盖框作为重叠分母。
     * 这样能识别三晶组内部几乎完全被包含的单颗候选。
     */
    private static boolean overlap(Candidate a,Candidate b) {
        Rectangle r=a.footprint,s=b.footprint;
        if (!r.intersects(s)) return false;
        Rectangle common=r.intersection(s);
        return (double)common.width*common.height>.2*Math.min((double)r.width*r.height,(double)s.width*s.height);
    }

    /**
     * 聚类中心用于寻找邻线，过滤后的统计量用于复查。
     */
    private record Band(double center,List<Candidate> items,Axis stats) {}
    /**
     * 按坐标排序后聚合近邻，使用中位绝对偏差排除异常值。
     * 保留原始成员，便于后续追踪离群组。
     */
    private static List<Band> bands(List<Candidate> found,ToDoubleFunction<Candidate> axis,double distance,int tolerance) {
        var sorted=found.stream().sorted(Comparator.comparingDouble(axis)).toList();
        List<Band> result=new ArrayList<>();
        for (int start=0;start<sorted.size();) {
            int end=start+1;
            double sum=axis.applyAsDouble(sorted.get(start));
            while(end<sorted.size() && axis.applyAsDouble(sorted.get(end))-sum/(end-start)<=distance) {
                sum+=axis.applyAsDouble(sorted.get(end++));
            }
            var items=sorted.subList(start,end);
            double[] values=items.stream().mapToDouble(axis).toArray();
            double median=values[values.length/2];
            double[] deviations=Arrays.stream(values).map(v->Math.abs(v-median)).sorted().toArray();
            double limit=Math.max(Math.max(1,tolerance),4.45*deviations[values.length/2]);
            // A shifted group must not inflate its own reference variance.
            var inliers=Arrays.stream(values).filter(v->Math.abs(v-median)<=limit).toArray();
            double mean=Arrays.stream(inliers).average().orElseThrow();
            double variance=Arrays.stream(inliers).map(v->(v-mean)*(v-mean)).average().orElseThrow();
            result.add(new Band(sum/values.length,items,new Axis(mean,variance,inliers.length)));
            start=end;
        }
        return result;
    }

    /**
     * 先在缩小图上找相关峰，再回到原分辨率精确定位。
     * 粗筛阈值放宽以容忍缩放误差，最终仍使用用户设置的阈值。
     */
    private static void propose(Mat src,Group group,List<Candidate> out,BooleanSupplier stop) {
        int w=group.image().getWidth(),h=group.image().getHeight();
        if (src.cols()<w || src.rows()<h) return;
        Rectangle bounds=group.slots().stream().reduce(Rectangle::union).orElseThrow();
        var slot=group.slots().get(0);
        int scale=Math.min(4,Math.max(1,Math.min(slot.width,slot.height)/10));
        Mat pattern=Detector.gray(group.image()), small=new Mat(), kernel=new Mat(), scores=new Mat(), local=new Mat();
        try {
            var range=Core.minMaxLoc(pattern);
            if (range.minVal==range.maxVal) throw new IllegalArgumentException(tr("GroupMatcher.group_lacks_texture")+group.name());
            Imgproc.resize(src,small,new Size(),1./scale,1./scale,Imgproc.INTER_AREA);
            Imgproc.resize(pattern,kernel,new Size(),1./scale,1./scale,Imgproc.INTER_AREA);
            Imgproc.matchTemplate(small,kernel,scores,Imgproc.TM_CCOEFF_NORMED);
            int cols=scores.cols(),rows=scores.rows();
            float[] pixels=new float[cols*rows];
            scores.get(0,0,pixels);
            double cutoff=Math.max(.35,group.threshold()-.12);
            for (int y=0;y<rows;y++) {
                if (stop.getAsBoolean()) throw new CancellationException();
                for (int x=0;x<cols;x++) {
                    int p=y*cols+x;
                    if (pixels[p]<cutoff || !peak(pixels,x,y,cols,rows)) continue;
                    int l=Math.max(0,x*scale-scale),t=Math.max(0,y*scale-scale);
                    int r=Math.min(src.cols(),x*scale+w+scale),b=Math.min(src.rows(),y*scale+h+scale);
                    Mat roi=src.submat(t,b,l,r);
                    try {
                        Imgproc.matchTemplate(roi,pattern,local,Imgproc.TM_CCOEFF_NORMED);
                        var best=Core.minMaxLoc(local);
                        if (best.maxVal<group.threshold()) continue;
                        int px=l+(int)best.maxLoc.x,py=t+(int)best.maxLoc.y;
                        out.add(new Candidate(group,new Rectangle(px,py,w,h),translated(bounds,px,py),best.maxVal,false));
                    } finally { roi.release(); }
                }
            }
        } finally { pattern.release(); small.release(); kernel.release(); scores.release(); local.release(); }
    }

    /**
     * 相邻像素同分时只保留扫描顺序靠前的点。
     */
    private static boolean peak(float[] v,int x,int y,int w,int h) {
        int index=y*w+x;
        for (int j=Math.max(0,y-1);j<=Math.min(y+1,h-1);j++)
            for (int i=Math.max(0,x-1);i<=Math.min(x+1,w-1);i++) {
                int p=j*w+i;
                if (v[p]>v[index] || (p<index && v[p]==v[index])) return false;
            }
        return true;
    }
}
