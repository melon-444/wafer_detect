package com.melon.wafer_detect.ui;
import static com.melon.wafer_detect.i18n.Messages.tr;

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

/**
 * 工作台、位置映射和统计页共用的物理晶圆视图。
 * 所有页面通过同一映射查询图片位置和覆盖状态。
 */
class WaferView extends JComponent {
    static final Color READY = new Color(0x91ACFF), OK = new Color(0x28B297), WARN = new Color(0xEC9A21);
    LayoutMap map;
    final Map<LayoutMap.Cell,List<Path>> files = new LinkedHashMap<>();
    final Map<Path,Detector.Result> results;
    Path selected;
    Consumer<LayoutMap.Cell> select = cell -> {};
    private double step;

    WaferView(LayoutMap map, Map<Path,Detector.Result> results) {
        this.map = map;
        if (map.layout()==null) map.prepare(List.of());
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

    /**
     * 重新按视场归集文件，重复映射的图片一起保留。
     * 这样可以向用户提示位置冲突。
     */
    void update(List<Path> data) {
        files.clear();
        for (Path p : data) {
            var cell = map.locate(p);
            if (cell != null) files.computeIfAbsent(cell, c -> new ArrayList<>()).add(p);
        }
        repaint();
    }
    /**
     * 将鼠标坐标换算到晶圆平面，再定位相应视场。
     * 画布尚未完成布局时跳过点击，避免使用无效比例。
     */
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
        return null;
    }
    /**
     * 显示该视场对应的队列项，便于核对文件名和位置冲突。
     */
    @Override public String getToolTipText(MouseEvent e) {
        var cell = at(e);
        if (cell == null) return null;
        var paths = files.get(cell);
        if (paths == null) return cell.toString();
        Path path = paths.get(0);
        var r = results.get(path);
        String state = r == null ? tr("WaferView.pending") : r.ok() ? tr("WaferView.defects") + r.defects() : tr("WaferView.read_or_inspection_failed");
        return cell + "   " + path.getFileName() + "   " + (paths.size()>1 ? tr("WaferView.overlap") + paths.size() + tr("ExportDialog.images") : state);
    }

    /**
     * 位置冲突和读取失败都需要人工核实。
     * 待检状态单独显示，避免把尚无结果的视场计作合格。
     */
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
        drawLayout(d,side);
        d.dispose();
    }

    /**
     * 绘制物理轮廓和有效晶粒区。
     * 编辑器与结果页可以在相同底图上叠加不同信息。
     */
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

    /**
     * 从视场中心及物理宽高构造矩形。
     * 相邻视场可以重叠，宽高不一定等于扫描步距。
     */
    static Rectangle2D field(WaferLayout layout,WaferLayout.Point p) {
        double w=layout.plan.fieldX(),h=layout.plan.fieldY();
        return new Rectangle2D.Double(p.x()-w/2,p.y()-h/2,w,h);
    }

    /**
     * 按晶圆直径建立统一比例，叠加各图覆盖范围和选中位置。
     * 自动预览只用于组织队列，不能作为真实晶位标定。
     */
    private void drawLayout(Graphics2D d,double side) {
        var layout=map.layout();
        step=side/layout.plan.diameter();
        d.translate(getWidth()/2.,getHeight()/2.);
        d.scale(step,step);
        base(d,layout,step);
        if (map.automatic()) {
            d.setColor(MUTED);
            d.setFont(BASE.deriveFont((float)(11/step)));
            d.drawString(tr("WaferView.uncalibrated"),(float)((8-getWidth()/2.)/step),(float)((getHeight()/2.-8)/step));
        }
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
        return row(label(tr("WaferView.new"),12,BLUE,false), label(tr("WaferView.ok"),12,GREEN,false),
                label(tr("WaferView.defect"),12,RED,false), label(tr("WaferView.error"),12,WARN.darker(),false));
    }
}
