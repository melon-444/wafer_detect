package com.melon.wafer_detect.model;
import static com.melon.wafer_detect.i18n.Messages.tr;


import com.melon.wafer_detect.model.WaferLayout.Point;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** CSV in mm. Optional ground-truth centres on at least three rows fit stage -> wafer. */
public record StageImport(Map<String,Point> centers,int anchors,double rms) {
    /**
     * 三列输入直接提供物理坐标，五列可额外给出标定锚点。
     * 有锚点时用最小二乘拟合仿射变换，拒绝共线或退化的标定。
     * 返回均方根残差供用户判断标定质量。
     */
    public static StageImport read(Path source) throws IOException {
        var points=new LinkedHashMap<String,Point>();
        var anchors=new LinkedHashMap<Point,Point>();
        int line=0;
        for (String s:Files.readAllLines(source)) {
            line++;
            if (s.isBlank()) continue;
            var cols=s.replace("\uFEFF","").split(",",-1);
            String name=cols[0].strip();
            if (points.isEmpty() && name.equalsIgnoreCase("file")) continue;
            try {
                if (name.isEmpty() || (cols.length!=3 && cols.length!=5) || points.containsKey(name))
                    throw new IllegalArgumentException();
                var raw=new Point(Double.parseDouble(cols[1]),Double.parseDouble(cols[2]));
                points.put(name,raw);
                if (cols.length==5 && !(cols[3].isBlank() && cols[4].isBlank())) {
                    if (anchors.put(raw,new Point(Double.parseDouble(cols[3]),Double.parseDouble(cols[4])))!=null)
                        throw new IllegalArgumentException();
                }
            } catch (IllegalArgumentException e) { throw new IOException(tr("StageImport.coordinate_csv_line")+line+tr("StageImport.has_invalid_or_duplicate_data")); }
        }
        if (points.isEmpty()) throw new IOException(tr("StageImport.no_coordinates_found"));
        if (anchors.isEmpty()) return new StageImport(Map.copyOf(points),0,0);
        int n=anchors.size();
        double x=0,y=0,u=0,v=0;
        for (var entry:anchors.entrySet()) {
            x+=entry.getKey().x()/n; y+=entry.getKey().y()/n;
            u+=entry.getValue().x()/n; v+=entry.getValue().y()/n;
        }
        double xx=0,yy=0,xy=0,xu=0,yu=0,xv=0,yv=0;
        for (var e:anchors.entrySet()) {
            double dx=e.getKey().x()-x,dy=e.getKey().y()-y;
            double du=e.getValue().x()-u,dv=e.getValue().y()-v;
            xx+=dx*dx; yy+=dy*dy; xy+=dx*dy;
            xu+=dx*du; yu+=dy*du; xv+=dx*dv; yv+=dy*dv;
        }
        double det=xx*yy-xy*xy;
        if (n<3 || !(det>1e-10*xx*yy)) throw new IOException(tr("StageImport.provide_three_non_collinear_ancho"));
        double a=(xu*yy-yu*xy)/det,b=(yu*xx-xu*xy)/det,c=(xv*yy-yv*xy)/det,d=(yv*xx-xv*xy)/det;
        if (Math.abs(a*d-b*c)<1e-12) throw new IOException(tr("StageImport.invalid_anchor_transform"));
        double residual=0;
        for (var e:points.entrySet()) {
            var p=e.getValue();
            Point q=new Point(u+a*(p.x()-x)+b*(p.y()-y),v+c*(p.x()-x)+d*(p.y()-y));
            var actual=anchors.get(p);
            if (actual!=null) residual+=Math.pow(q.x()-actual.x(),2)+Math.pow(q.y()-actual.y(),2);
            e.setValue(q);
        }
        return new StageImport(Map.copyOf(points),n,Math.sqrt(residual/n));
    }
}
