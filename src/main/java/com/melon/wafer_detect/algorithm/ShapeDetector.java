package com.melon.wafer_detect.algorithm;
import static com.melon.wafer_detect.i18n.Messages.tr;


import com.melon.wafer_detect.algorithm.Detector.*;
import com.melon.wafer_detect.model.Library.*;
import com.melon.wafer_detect.model.WaferLayout.Target;
import org.opencv.core.*;
import org.opencv.imgproc.Imgproc;
import org.opencv.imgproc.Moments;

import java.awt.Rectangle;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.function.ToDoubleFunction;

/** Detect connected foreground regions once, then measure and assign them to die positions. */
final class ShapeDetector {
    private ShapeDetector() {}
    /**
     * 轮廓测量值以原图像素表示，角度按长轴计算。
     * 面积来自轮廓矩，与旋转外接框的面积不同。
     */
    private record Spot(double x,double y,double w,double h,double area,double angle) {}
    /**
     * expected 始终表示设计位置，spot 为空时仍保留这个晶位。
     * 有组归属时还要检查整体位移。
     */
    private record Site(Rectangle expected,Spot spot,GroupMatcher.Match owner) {}
    /**
     * 单图聚类后的行列编号，仅用于合并同格轮廓。
     */
    private record Grid(int row,int col) {}

    /**
     * 没有物理投影时，使用组布局或由轮廓恢复晶位。
     */
    static Result detect(Mat gray,int channels,List<Group> groups,Settings settings,BooleanSupplier stop,
                         Executor inner,int threads) {
        return detect(gray,channels,groups,settings,stop,inner,threads,null);
    }

    /**
     * 先确定预期位置，再为其分配实测轮廓。
     * 空投影表示该视场没有设计晶位，null 表示未启用投影。
     * 无轮廓的位置才做暗晶复判，避免改变正常晶粒的姿态。
     * 面积不足或无法估角时优先标为断裂。
     */
    static Result detect(Mat gray,int channels,List<Group> groups,Settings settings,BooleanSupplier stop,
                         Executor inner,int threads,List<Target> targets) {
        if (targets!=null && targets.isEmpty())
            return new Result(List.of(),0,0,0,0,null,List.of(),gray.cols(),gray.rows(),channels);
        var params=settings.shape();
        var located=(params.groupSites() || settings.positioning().active()) && !groups.isEmpty()
                ?GroupPositioning.locate(gray,groups,params.offset(),stop,settings.positioning())
                :List.<GroupMatcher.Match>of();
        List<Spot> spots=segment(gray,settings,stop,inner,threads);
        if (targets==null && spots.isEmpty() && located.isEmpty()) throw new IllegalArgumentException(tr("ShapeDetector.no_contours_check_threshold_and"));
        double area=spots.isEmpty()?1:median(spots,Spot::area);
        List<Site> sites=targets==null && located.isEmpty()?grid(spots,gray.cols(),gray.rows(),stop)
                :assign(located,spots,stop,targets);
        List<Hit> hits=new ArrayList<>();
        int[] counts=new int[Kind.values().length];
        for (Site site:sites) {
            check(stop);
            Rectangle expected=site.expected,box=new Rectangle(expected);
            Spot p=site.spot;
            Kind kind;
            double angle=0;
            int dx=0,dy=0;
            String source=settings.algorithm().toString();
            if (p==null) {
                kind=Kind.MISSING;
                if (params.dark().enabled()) {
                    var decision=DarkCheck.evaluate(gray,expected,params.dark(),params.threshold());
                    if (decision.broken()) kind=Kind.BROKEN;
                    source+=" · "+decision.summary();
                }
            }
            else {
                double percent=p.area*100/area;
                boolean intact=percent>=params.minPercent() && percent<=params.maxPercent() && Double.isFinite(p.angle);
                if (intact || site.owner==null) {
                    box=box(p.x,p.y,p.w,p.h);
                    dx=(int)Math.round(box.getCenterX()-expected.getCenterX());
                    dy=(int)Math.round(box.getCenterY()-expected.getCenterY());
                }
                if (!intact) kind=Kind.BROKEN;
                else {
                    angle=p.angle;
                    kind=Math.abs(angle)>params.tolerance() || Math.abs(dx)>params.offset() || Math.abs(dy)>params.offset()
                            || site.owner!=null && site.owner.displaced(dx,dy,params.offset()) ? Kind.MOVED : Kind.NORMAL;
                }
            }
            counts[kind.ordinal()]++;
            hits.add(new Hit(expected,box,source,kind,dx,dy,angle,Double.NaN,-1));
        }
        return new Result(List.copyOf(hits),counts[0],counts[1],counts[2],counts[3],null,located,gray.cols(),gray.rows(),channels);
    }

    /**
     * 在消耗较大的步骤和逐粒循环中响应用户停止。
     * 取消信号由批处理区分于单图错误。
     */
    private static void check(BooleanSupplier stop) {
        if (stop.getAsBoolean()) throw new CancellationException();
    }

    /**
     * 全图只做一次二值分割和外轮廓提取。
     * 轮廓按区间并行测量，每个任务写回自己的数组位置。
     * 等待任务结束后再统一释放原生轮廓和临时矩阵。
     */
    private static List<Spot> segment(Mat gray,Settings settings,BooleanSupplier stop,Executor inner,int threads) {
        var p=settings.shape();
        var estimator=AngleEstimator.forSettings(settings);
        Mat mask=new Mat(),hierarchy=new Mat();
        Mat kernel=Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE,new Size(p.kernel(),p.kernel()));
        List<MatOfPoint> contours=new ArrayList<>();
        try {
            check(stop);
            Imgproc.threshold(gray,mask,p.threshold(),255,Imgproc.THRESH_BINARY);
            if (p.kernel()>1) {
                Imgproc.morphologyEx(mask,mask,Imgproc.MORPH_OPEN,kernel);
                Imgproc.morphologyEx(mask,mask,Imgproc.MORPH_CLOSE,kernel);
            }
            check(stop);
            Imgproc.findContours(mask,contours,hierarchy,Imgproc.RETR_EXTERNAL,Imgproc.CHAIN_APPROX_SIMPLE);
            Spot[] spots=new Spot[contours.size()];
            Detector.forChunks(contours.size(),inner,threads,(first,end)->{
                for (int i=first;i<end;i++) {
                    check(stop);
                    spots[i]=measure(gray,contours.get(i),settings,estimator);
                }
            });
            return Arrays.stream(spots).filter(Objects::nonNull).toList();
        } finally {
            for (var contour:contours) contour.release();
            mask.release(); kernel.release(); hierarchy.release();
        }
    }

    /**
     * 用同一个外接矩形确定中心和长短轴，角度交给策略估算。
     * 像素中心坐标加半个像素转换成框边界坐标。
     * 尺寸补一个像素以包含两端采样点。
     */
    private static Spot measure(Mat gray,MatOfPoint contour,Settings settings,AngleEstimator estimator) {
        var p=settings.shape();
        Moments m=Imgproc.moments(contour);
        if (m.m00<p.minArea()) return null;
        MatOfPoint2f points=new MatOfPoint2f(contour.toArray());
        RotatedRect rect;
        try { rect=Imgproc.minAreaRect(points); } finally { points.release(); }
        double width=Math.min(rect.size.width,rect.size.height),height=Math.max(rect.size.width,rect.size.height);
        if (width<3) return null;
        double axis=wrap((rect.size.width>rect.size.height?90:0)-rect.angle);
        double angle=estimator.angle(gray,rect,m,axis,width,height);
        // Use the same geometric center for registration so changing the angle method preserves site IDs.
        return new Spot(rect.center.x+.5,rect.center.y+.5,width+1,height+1,m.m00,angle);
    }

    // Split the two end regions along the coarse axis. Only bright pixels determine the final angle.
    /**
     * 沿粗略长轴将亮点分到两端，排除中央连接区域。
     * 用两端质心连线相对竖直方向的夹角估计姿态。
     * 任一端亮点不足时返回 NaN，交由完整性检查处理。
     */
    static double brightAxis(Mat gray,RotatedRect rect,double axis,double w,double h,int threshold) {
        Rect bounds=rect.boundingRect();
        int x0=Math.max(0,bounds.x),y0=Math.max(0,bounds.y);
        int right=Math.min(gray.cols(),bounds.x+bounds.width),bottom=Math.min(gray.rows(),bounds.y+bounds.height);
        double s=Math.sin(Math.toRadians(axis)),c=Math.cos(Math.toRadians(axis));
        double ax=0,ay=0,bx=0,by=0;
        int top=0,base=0;
        byte[] row=new byte[right-x0];
        for (int y=y0;y<bottom;y++) {
            gray.get(y,x0,row);
            for (int x=x0;x<right;x++) {
                if ((row[x-x0]&255)<threshold) continue;
                double dx=x-rect.center.x,dy=y-rect.center.y;
                double v=dx*s+dy*c;
                if (Math.abs(dx*c-dy*s)>w/2 || Math.abs(v)>h/2 || Math.abs(v)<h*.15) continue;
                if (v<0) { ax+=x; ay+=y; top++; }
                else { bx+=x; by+=y; base++; }
            }
        }
        if (Math.min(top,base)<Math.max(3,w*h*.005)) return Double.NaN;
        return wrap(Math.toDegrees(Math.atan2(bx/base-ax/top,by/base-ay/top)));
    }

    /**
     * 晶粒长轴具有半周对称性，将角度折回负九十度到正九十度之间。
     */
    static double wrap(double angle) { return angle-180*Math.floor((angle+90)/180); }

    /**
     * 先确定整数尺寸再还原左上角，使奇数宽高的中心偏差可控。
     */
    private static Rectangle box(double x,double y,double width,double height) {
        int w=(int)Math.round(width),h=(int)Math.round(height);
        return new Rectangle((int)Math.round(x-w/2.),(int)Math.round(y-h/2.),w,h);
    }

    /**
     * 以样本中位面积作为完整性基准，降低大块粘连轮廓的影响。
     */
    private static double median(List<Spot> spots,ToDoubleFunction<Spot> value) {
        double[] sorted=spots.stream().mapToDouble(value).sorted().toArray();
        return sorted[sorted.length/2];
    }

    /**
     * 在按横坐标排序的轮廓中二分查找候选区间。
     * 按晶位宽高归一化距离，使不同尺寸的候选可比较。
     * 距离近的配对优先，每个轮廓和每个晶位最多使用一次。
     */
    private static List<Site> assign(List<GroupMatcher.Match> groups,List<Spot> spots,BooleanSupplier stop,List<Target> targets) {
        record Pair(int site,int spot,double distance) {}
        List<Site> sites=new ArrayList<>();
        List<Pair> pairs=new ArrayList<>();
        if (targets!=null) for (var t:targets) sites.add(new Site(t.box(),null,null));
        else for (var group:groups) for (var r:group.sites()) sites.add(new Site(r,null,group));
        // Binary search a vertical slice instead of scanning all contours per projected site.
        var ordered=new ArrayList<>(spots);
        ordered.sort(Comparator.comparingDouble(Spot::x));
        for (int n=0;n<sites.size();n++) {
            check(stop);
            Rectangle r=sites.get(n).expected;
            int lo=0,hi=ordered.size();
            while (lo<hi) {
                int mid=(lo+hi)>>>1;
                if (ordered.get(mid).x<r.getCenterX()-r.width) lo=mid+1;
                else hi=mid;
            }
            for (int i=lo;i<ordered.size();i++) {
                Spot p=ordered.get(i);
                if (p.x>r.getCenterX()+r.width) break;
                double dx=(p.x-r.getCenterX())/r.width,dy=(p.y-r.getCenterY())/r.height;
                if (Math.abs(dx)<=.85 && Math.abs(dy)<=.8) pairs.add(new Pair(n,i,dx*dx+dy*dy));
            }
        }
        pairs.sort(Comparator.comparingDouble(Pair::distance));
        boolean[] used=new boolean[spots.size()];
        for (var pair:pairs) {
            Site site=sites.get(pair.site);
            if (site.spot==null && !used[pair.spot]) {
                sites.set(pair.site,new Site(site.expected,ordered.get(pair.spot),site.owner));
                used[pair.spot]=true;
            }
        }
        return sites;
    }

    /**
     * 保留每条轴线的中心、轮廓归属和支持数量。
     * 支持数量决定能否推断该轴上的偏移。
     */
    private record Bands(List<Double> centers,Map<Spot,Integer> index,int[] counts) {}

    /**
     * 相对于分段起点限制整段跨度，防止近邻串联成过宽的行。
     * 用对象身份记录归属，几何值相同的轮廓仍能分别查询。
     */
    private static Bands bands(List<Spot> spots,ToDoubleFunction<Spot> coord,double tolerance) {
        var sorted=new ArrayList<>(spots);
        sorted.sort(Comparator.comparingDouble(coord));
        List<Double> centers=new ArrayList<>();
        Map<Spot,Integer> ids=new IdentityHashMap<>();
        int[] counts=new int[spots.size()];
        for (int i=0;i<sorted.size();) {
            int end=i+1;
            while (end<sorted.size() && coord.applyAsDouble(sorted.get(end))-coord.applyAsDouble(sorted.get(i))<=tolerance) end++;
            int id=centers.size();
            centers.add(coord.applyAsDouble(sorted.get((i+end)/2)));
            counts[id]=end-i;
            while (i<end) ids.put(sorted.get(i++),id);
        }
        return new Bands(centers,ids,counts);
    }

    /**
     * 未指定组或物理布局时，由轮廓建立局部行列。
     * 仅在左右有邻居且其他行也有该列时补一个内部空位。
     * 少于三次观测的轴无法判断哪颗偏移，保留实测坐标。
     */
    private static List<Site> grid(List<Spot> spots,int width,int height,BooleanSupplier stop) {
        double w=median(spots,Spot::w),h=median(spots,Spot::h);
        Bands rows=bands(spots,Spot::y,h*.95),cols=bands(spots,Spot::x,w*.95);
        Map<Grid,Spot> cells=new HashMap<>();
        for (Spot spot:spots) {
            Grid key=new Grid(rows.index.get(spot),cols.index.get(spot));
            cells.merge(key,spot,(a,b)->a.area>=b.area?a:b);
        }
        List<Site> result=new ArrayList<>();
        var keys=new ArrayList<>(cells.keySet());
        keys.sort(Comparator.comparingInt(Grid::row).thenComparingInt(Grid::col));
        Grid previous=null;
        for (Grid key:keys) {
            check(stop);
            int col=key.col;
            double x=cols.centers.get(col),y=rows.centers.get(key.row);
            // Only fill one interior gap bracketed by detections and supported by other rows.
            if (previous!=null && previous.row==key.row && previous.col==col-2 && cols.counts[col-1]>=2
                    && x-cols.centers.get(previous.col)<=w*8) {
                Rectangle missing=box(cols.centers.get(col-1),y,w,h);
                if (new Rectangle(width,height).contains(missing)) result.add(new Site(missing,null,null));
            }
            Spot spot=cells.get(key);
            // With fewer than three observations there is no majority to identify the displaced die.
            double expectedX=cols.counts[col]>=3?x:spot.x;
            double expectedY=rows.counts[key.row]>=3?y:spot.y;
            result.add(new Site(box(expectedX,expectedY,w,h),spot,null));
            previous=key;
        }
        return result;
    }
}
