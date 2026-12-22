package com.melon.wafer_detect.ui;
import com.melon.wafer_detect.algorithm.Detector;
import com.melon.wafer_detect.model.LayoutMap;
import com.melon.wafer_detect.model.WaferLayout;

import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.*;
import java.nio.file.Path;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;

import static com.melon.wafer_detect.ui.Ui.*;

final class WaferView extends JComponent {
    static final Color READY = new Color(0x91ACFF), OK = new Color(0x28B297), WARN = new Color(0xEC9A21);
    LayoutMap map;
    final Map<LayoutMap.Cell,List<Path>> files = new LinkedHashMap<>();
    final Map<Path,Detector.Result> results;
    Path selected;
    Consumer<LayoutMap.Cell> select = cell -> {};
    private double step, left, top;

    WaferView(LayoutMap map, Map<Path,Detector.Result> results) {
        this.map = map;
        this.results = results;
        setPreferredSize(new Dimension(220,210));
        setToolTipText("");
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                var cell = at(e);
                if (cell != null) select.accept(cell);
            }
        });
    }

    void update(List<Path> data) {
        files.clear();
        for (Path p : data) {
            var cell = map.locate(p);
            if (cell != null) files.computeIfAbsent(cell, c -> new ArrayList<>()).add(p);
        }
        repaint();
    }
    private LayoutMap.Cell at(MouseEvent e) {
        if (step <= 0) return null;
        if (map.layout()!=null) {
            var layout=map.layout();
            double x=(e.getX()-getWidth()/2.)/step,y=(e.getY()-getHeight()/2.)/step;
            if (Math.hypot(x,y)>layout.plan.diameter()/2) return null;
            var near=layout.nearest(new WaferLayout.Point(x,y));
            double best=Double.POSITIVE_INFINITY;
            for (var paths:files.values()) for (var file:paths) {
                var p=map.center(file);
                if (Math.abs(x-p.x())>layout.plan.fieldX()/2 || Math.abs(y-p.y())>layout.plan.fieldY()/2) continue;
                double distance=Math.hypot(x-p.x(),y-p.y());
                if (distance<best) { best=distance; near=map.locate(file); }
            }
            return near;
        }
        var cell = new LayoutMap.Cell(1+(int)Math.floor((e.getY()-top)/step),
                1+(int)Math.floor((e.getX()-left)/step));
        return map.contains(cell) ? cell : null;
    }
    @Override public String getToolTipText(MouseEvent e) {
        var cell = at(e);
        if (cell == null) return null;
        var paths = files.get(cell);
        if (paths == null) return cell.toString();
        Path path = paths.get(0);
        var r = results.get(path);
        String state = r == null ? "待检测" : r.ok() ? "缺陷 " + r.defects() : "读取或检测失败";
        return cell + "   " + path.getFileName() + "   " + (paths.size()>1 ? "重叠 " + paths.size() + " 张" : state);
    }

    private Color color(List<Path> paths) {
        if (paths.size() > 1) return WARN;
        var r = results.get(paths.get(0));
        if (r == null) return READY;
        if (!r.ok()) return WARN;
        return r.defects()==0 ? OK : RED;
    }

    @Override protected void paintComponent(Graphics g) {
        Graphics2D d = (Graphics2D)g.create();
        d.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
        double side = Math.min(getWidth(),getHeight()) - 18.;
        if (side < 1) { d.dispose(); return; }
        if (map.layout()!=null) {
            drawLayout(d,side);
            d.dispose();
            return;
        }
        step = side / Math.max(map.rows, map.cols);
        left = (getWidth()-step*map.cols)/2;
        top = (getHeight()-step*map.rows)/2;
        double cx = getWidth()/2., cy = getHeight()/2.;
        var disc = new Ellipse2D.Double(cx-side/2-3,cy-side/2-3,side+6,side+6);
        d.setColor(new Color(0xF6F9FF));
        d.fill(disc);
        d.setColor(new Color(0xB5C7E0));
        d.draw(disc);
        double gap = Math.min(1.5,step*.16);
        d.setColor(new Color(0xE0E8F4));
        for(int i=0;i<map.rows;i++) for(int j=0;j<map.cols;j++) {
            double x=left+j*step, y=top+i*step;
            if (Point2D.distance(x+step/2,y+step/2,cx,cy) < side/2)
                d.fill(new Rectangle2D.Double(x,y,step-gap,step-gap));
        }
        for (var entry : files.entrySet()) {
            var cell=entry.getKey();
            d.setColor(color(entry.getValue()));
            d.fill(new Rectangle2D.Double(left+(cell.col()-1)*step,top+(cell.row()-1)*step,
                    Math.max(1,step-gap), Math.max(1,step-gap)));
        }
        var focus = map.locate(selected);
        if (focus != null) {
            double x = left + (focus.col()-.5)*step, y = top + (focus.row()-.5)*step;
            double size = Math.max(step+3,10);
            d.setStroke(new BasicStroke(2));
            d.setColor(BLUE.darker());
            d.draw(new Rectangle2D.Double(x-size/2,y-size/2,size,size));
            d.draw(new Line2D.Double(x-size/2-6,y,x-size/2,y));
            d.draw(new Line2D.Double(x+size/2,y,x+size/2+6,y));
        }
        d.dispose();
    }

    static void base(Graphics2D d,WaferLayout layout,double scale) {
        double diameter=layout.plan.diameter();
        var disc=new Ellipse2D.Double(-diameter/2,-diameter/2,diameter,diameter);
        d.setColor(new Color(0xE1E7F1));
        d.fill(disc);
        d.setColor(new Color(0xF0FAF8));
        d.fill(layout.area());
        d.setStroke(new BasicStroke((float)(1/scale)));
        d.setColor(new Color(0xA9BADA));
        d.draw(disc);
    }

    static Rectangle2D field(WaferLayout layout,WaferLayout.Point p) {
        double w=layout.plan.fieldX(),h=layout.plan.fieldY();
        return new Rectangle2D.Double(p.x()-w/2,p.y()-h/2,w,h);
    }

    private void drawLayout(Graphics2D d,double side) {
        var layout=map.layout();
        step=side/layout.plan.diameter();
        d.translate(getWidth()/2.,getHeight()/2.);
        d.scale(step,step);
        base(d,layout,step);
        var clip=d.getClip();
        d.clip(layout.area());
        d.setColor(new Color(0xC4D6E6));
        d.setStroke(new BasicStroke((float)(.6/step)));
        for (var cell:map.path()) d.draw(field(layout,layout.center(cell)));
        for (var paths:files.values()) for (var file:paths) {
            var box=field(layout,map.center(file));
            d.setColor(color(paths));
            d.fill(box);
            d.setColor(PAPER);
            d.draw(box);
        }
        d.setClip(clip);
        var focus=map.center(selected);
        if (focus!=null) {
            d.setStroke(new BasicStroke((float)(2/step)));
            d.setColor(BLUE.darker());
            d.draw(field(layout,focus));
        }
    }

    static JPanel legend() {
        return row(label("● 待检",12,BLUE,false), label("● 正常",12,GREEN,false),
                label("● 缺陷",12,RED,false), label("● 异常",12,WARN.darker(),false));
    }
}
