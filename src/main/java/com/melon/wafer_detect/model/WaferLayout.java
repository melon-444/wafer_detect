package com.melon.wafer_detect.model;
import static com.melon.wafer_detect.i18n.Messages.tr;


import com.melon.wafer_detect.model.LayoutMap.Cell;
import java.awt.Rectangle;
import java.awt.geom.*;
import java.util.*;

/** All distances in mm, origin at wafer centre, X right and Y down. */
public final class WaferLayout {
    /**
     * 晶圆圆心为物理坐标原点，模型层长度统一使用毫米。
     */
    public record Point(double x,double y) {
        public Point {
            if (!Double.isFinite(x) || !Double.isFinite(y)) throw new IllegalArgumentException(tr("WaferLayout.invalid_coordinates"));
        }
    }

    /** Ordered add/subtract operations in wafer coordinates survive pitch changes. */
    public record Zone(boolean fill,double brush,List<Point> points) {
        /**
         * 保存区域顶点的副本，防止下一次绘制改变已完成的笔画。
         */
        public Zone {
            points=List.copyOf(points);
            if (points.isEmpty() || brush<0 || !Double.isFinite(brush)) throw new IllegalArgumentException(tr("WaferLayout.invalid_region"));
        }
        /**
         * 非零笔宽生成带圆端的轨迹，闭合区域按多边形处理。
         * 加减区域共享这一几何表示。
         */
        public java.awt.Shape shape() {
            Point first=points.get(0);
            var path=new Path2D.Double();
            path.moveTo(first.x,first.y);
            for (Point p:points) path.lineTo(p.x,p.y);
            if (brush>0) return new java.awt.BasicStroke((float)brush,java.awt.BasicStroke.CAP_ROUND,
                    java.awt.BasicStroke.JOIN_ROUND).createStrokedShape(path);
            path.closePath();
            return path;
        }
    }
    /**
     * 描述晶圆、组周期、视场步距和扫描覆盖区域。
     * 组内间距与组间周期分开配置，支持一组三粒及单粒阵列。
     * 投影开关决定布局是否参与检测。
     */
    public record Plan(double diameter,double edge,double pitchX,double pitchY,int count,double spacing,
                       double width,double height,double angle,double offsetX,double offsetY,
                       double fieldX,double fieldY,double stepX,double stepY,boolean compact,boolean project,
                       List<Zone> zones,Map<String,Point> stage) {
        public Plan() {
            this(4*25.4,4,5,5,3,1.25,.75,1.4,0,0,0,16,13,16,13,true,false,List.of(),Map.of());
        }
        /**
         * 要求组内晶粒不重叠，整组宽高不超过晶格周期。
         * 拒绝无效边缘保留量，保证仍存在有效区域。
         */
        public Plan {
            zones=List.copyOf(zones);
            stage=Map.copyOf(stage);
            if (!(diameter>0 && edge>=0 && diameter>edge*2 && pitchX>0 && pitchY>0 && count>0 && count<=100
                    && width>0 && height>0 && spacing>0 && fieldX>0 && fieldY>0 && stepX>0 && stepY>0)
                    || !Double.isFinite(diameter+edge+pitchX+pitchY+spacing+width+height+angle+offsetX+offsetY
                    +fieldX+fieldY+stepX+stepY))
                throw new IllegalArgumentException(tr("WaferLayout.check_diameter_margin_and_pitch"));
            if ((count>1 && spacing<width) || (count-1)*spacing+width>pitchX+1e-9 || height>pitchY+1e-9)
                throw new IllegalArgumentException(tr("WaferLayout.overlapping_dies_or_groups_check_"));
            if (Math.abs(offsetX)>diameter || Math.abs(offsetY)>diameter)
                throw new IllegalArgumentException(tr("WaferLayout.offset_exceeds_diameter"));
        }
    }
    /**
     * 用晶格行列和组内序号唯一标识物理晶粒。
     * 同一颗晶粒跨视场时保持相同标识。
     */
    public record Site(int col,int row,int slot) {}
    /**
     * 将物理晶位和当前图像中的预期框绑定，供检测和去重共用。
     */
    public record Target(Site site,Rectangle box) {}
    /**
     * 遍历有效晶粒中心的回调，绘图无需额外持有全部点集。
     */
    public interface Plot { void die(double x,double y); }
    public final Plan plan;
    public final int rows,cols,total;
    private final int[] counts;
    private final Area active;
    private final double cos,sin;
    private final int x0,x1,y0,y1;

    /**
     * 按绘制顺序应用区域的并集与差集。
     * 预计算晶格范围、视场数量和覆盖统计。
     * 在遍历前检查规模，避免错误单位导致极大的循环。
     */
    public WaferLayout(Plan p) {
        plan=p;
        cols=length(p.diameter,p.fieldX,p.stepX);
        rows=length(p.diameter,p.fieldY,p.stepY);
        double radius=p.diameter/2-p.edge;
        var circle=new Area(new Ellipse2D.Double(-radius,-radius,2*radius,2*radius));
        active=new Area(circle);
        for (Zone z:p.zones) {
            var a=new Area(z.shape());
            if (z.fill) active.add(a);
            else active.subtract(a);
        }
        active.intersect(circle);
        cos=Math.cos(Math.toRadians(p.angle));
        sin=Math.sin(Math.toRadians(p.angle));
        if ((3+p.diameter/p.pitchX)*(3+p.diameter/p.pitchY)*p.count*
                Math.ceil(p.fieldX/p.stepX)*Math.ceil(p.fieldY/p.stepY)>15000000)
            throw new IllegalArgumentException(tr("WaferLayout.grid_too_dense_check_units_and_pi"));
        x0=(int)Math.floor((-radius-p.offsetX)/p.pitchX)-1;
        x1=(int)Math.ceil((radius-p.offsetX)/p.pitchX)+1;
        y0=(int)Math.floor((-radius-p.offsetY)/p.pitchY);
        y1=(int)Math.ceil((radius-p.offsetY)/p.pitchY);
        counts=new int[cols*rows];
        total=plot((x,y)->{
            // Test every overlapping view. A die on a shared border belongs to the next view.
            int left=(int)Math.floor((x-p.fieldX/2-centerX(1))/p.stepX+1e-9)+1;
            int top=(int)Math.floor((y-p.fieldY/2-centerY(1))/p.stepY+1e-9)+1;
            for (int j=Math.max(0,top);j<rows && centerY(j+1)<=y+p.fieldY/2+1e-9;j++)
                for (int i=Math.max(0,left);i<cols && centerX(i+1)<=x+p.fieldX/2+1e-9;i++)
                    counts[j*cols+i]++;
        });
    }
    /**
     * 从直径中扣除首个视场已覆盖的宽度，再按步距向上取整。
     */
    private static int length(double d,double field,double step) {
        double n=1+Math.ceil(Math.max(0,d-field)/step-1e-9);
        if (n>500) throw new IllegalArgumentException(tr("WaferLayout.maximum_500_fields_per_axis_check"));
        return (int)n;
    }
    /**
     * 返回几何区域副本，防止绘制过程中的变换污染后续投影。
     */
    public Area area() { return new Area(active); }
    /**
     * 视场列围绕晶圆中心对称排列，偶数列时圆心位于两列之间。
     */
    public double centerX(int col) { return (col-(cols+1)*.5)*plan.stepX; }
    public double centerY(int row) { return (row-(rows+1)*.5)*plan.stepY; }
    public Point center(Cell c) { return new Point(centerX(c.col()),centerY(c.row())); }
    /**
     * 将绝对坐标映射到最近视场，用于界面选中。
     * 靠近边界时限制到有效行列。
     */
    public Cell nearest(Point point) {
        int i=(int)Math.round((point.x-centerX(1))/plan.stepX);
        int j=(int)Math.round((point.y-centerY(1))/plan.stepY);
        return new Cell(1+Math.max(0,Math.min(rows-1,j)),1+Math.max(0,Math.min(cols-1,i)));
    }
    /**
     * 以一维数组缓存每个视场覆盖的晶粒数，供跳空路径查询。
     */
    public int count(Cell c) { return counts[(c.row()-1)*cols+c.col()-1]; }
    /**
     * 旋转晶格后逐一检查晶粒中心是否处于有效区域。
     * 绘图与晶粒总数采用同一个区域判断。
     */
    public int plot(Plot plot) {
        int n=0;
        for (int j=y0;j<=y1;j++) for (int i=x0;i<=x1;i++) for (int k=0;k<plan.count;k++) {
            double u=plan.offsetX+i*plan.pitchX+(k-(plan.count-1)*.5)*plan.spacing;
            double v=plan.offsetY+j*plan.pitchY;
            double x=cos*u-sin*v,y=sin*u+cos*v;
            if (active.contains(x,y)) { plot.die(x,y); n++; }
        }
        return n;
    }

    /** Project only fully imaged sites. Restrict iteration to this view's bounds in lattice coordinates. */
    public List<Target> targets(Point center,int w,int h) {
        var targets=new ArrayList<Target>();
        double u=cos*center.x+sin*center.y-plan.offsetX,v=cos*center.y-sin*center.x-plan.offsetY;
        double a=(Math.abs(cos)*plan.fieldX+Math.abs(sin)*plan.fieldY)/2;
        double b=(Math.abs(sin)*plan.fieldX+Math.abs(cos)*plan.fieldY)/2;
        int loX=Math.max(x0,(int)Math.floor((u-a)/plan.pitchX)-1),hiX=Math.min(x1,(int)Math.ceil((u+a)/plan.pitchX)+1);
        int loY=Math.max(y0,(int)Math.floor((v-b)/plan.pitchY)),hiY=Math.min(y1,(int)Math.ceil((v+b)/plan.pitchY));
        int dw=(int)Math.round(plan.width*w/plan.fieldX),dh=(int)Math.round(plan.height*h/plan.fieldY);
        if (dw<4 || dh<4) throw new IllegalArgumentException(tr("WaferLayout.projected_dies_below_4_px_check_s"));
        var image=new Rectangle(w,h);
        for (int j=loY;j<=hiY;j++) for (int i=loX;i<=hiX;i++) for (int k=0;k<plan.count;k++) {
            double gx=plan.offsetX+i*plan.pitchX+(k-(plan.count-1)*.5)*plan.spacing;
            double gy=plan.offsetY+j*plan.pitchY;
            double x=cos*gx-sin*gy,y=sin*gx+cos*gy;
            if (!active.contains(x,y)) continue;
            double cx=w*(.5+(x-center.x)/plan.fieldX),cy=h*(.5+(y-center.y)/plan.fieldY);
            var box=new Rectangle((int)Math.round(cx-dw/2.),(int)Math.round(cy-dh/2.),dw,dh);
            if (image.contains(box)) targets.add(new Target(new Site(i,j,k),box));
        }
        return List.copyOf(targets);
    }
}
