package com.melon.wafer_detect.ui;
import com.melon.wafer_detect.algorithm.Detector;
import com.melon.wafer_detect.algorithm.GroupMatcher;

import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.util.List;

import static com.melon.wafer_detect.ui.Ui.*;

final class ImageView extends JComponent {
    private static final Color NORMAL=new Color(0x22BA91), MOVED=new Color(0xFF9D21),
            MISSING=new Color(0xBD79FF), BROKEN=new Color(0xFF4A58);
    BufferedImage image;
    Rectangle selection;
    List<Rectangle> sites = List.of();
    List<Detector.Hit> hits = List.of();
    List<GroupMatcher.Match> groups=List.of();
    boolean showGroups=true;
    boolean draw, marks = true;
    String empty = "打开图片或文件夹开始检测";
    Runnable changed = () -> {};
    double zoom = 1, panX, panY;

    ImageView() {
        setToolTipText("");
        setPreferredSize(new Dimension(420, 360));
        MouseAdapter mouse = new MouseAdapter() {
            Point anchor, drag;
            @Override public void mousePressed(MouseEvent e) {
                if (image == null) return;
                if (draw && SwingUtilities.isLeftMouseButton(e)) {
                    anchor = pixel(e);
                    selection = null;
                    changed.run();
                    repaint();
                } else drag = e.getPoint();
            }
            @Override public void mouseDragged(MouseEvent e) {
                if (image == null) return;
                if (drag != null) {
                    panX += e.getX() - drag.x;
                    panY += e.getY() - drag.y;
                    drag = e.getPoint();
                    clamp();
                } else if (anchor != null) {
                    selection = new Rectangle(anchor);
                    selection.add(pixel(e));
                    changed.run();
                }
                repaint();
            }
            @Override public void mouseReleased(MouseEvent e) { drag = anchor = null; }
            @Override public void mouseWheelMoved(MouseWheelEvent e) {
                scaleBy(Math.pow(1.2, -e.getPreciseWheelRotation()), e.getX(), e.getY());
            }
            @Override public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && !draw) fit();
            }
        };
        addMouseListener(mouse);
        addMouseMotionListener(mouse);
        addMouseWheelListener(mouse);
        addComponentListener(new ComponentAdapter() {
            @Override public void componentResized(ComponentEvent e) { clamp(); changed.run(); }
        });
    }

    void display(BufferedImage img, String message) {
        image = img;
        empty = message;
        selection = null;
        fit();
    }

    double scale() {
        return image == null ? 1 : zoom * Math.max(.0001, Math.min((getWidth() - 24.) / image.getWidth(),
                (getHeight() - 24.) / image.getHeight()));
    }

    private int x0() { return (int)Math.round((getWidth() - image.getWidth() * scale()) / 2 + panX); }
    private int y0() { return (int)Math.round((getHeight() - image.getHeight() * scale()) / 2 + panY); }
    private Point pixel(MouseEvent e) {
        return new Point(Math.max(0, Math.min(image.getWidth(), (int)Math.round((e.getX()-x0()) / scale()))),
                Math.max(0, Math.min(image.getHeight(), (int)Math.round((e.getY()-y0()) / scale()))));
    }
    void fit() {
        zoom = 1;
        panX = panY = 0;
        changed.run();
        repaint();
    }
    private void clamp() {
        if (image == null) return;
        double mx = Math.max(0, (image.getWidth()*scale() - getWidth()) / 2 + 12);
        double my = Math.max(0, (image.getHeight()*scale() - getHeight()) / 2 + 12);
        panX = Math.max(-mx, Math.min(mx, panX));
        panY = Math.max(-my, Math.min(my, panY));
    }
    void scaleBy(double factor) { scaleBy(factor, getWidth()/2, getHeight()/2); }
    private void scaleBy(double factor, int x, int y) {
        if (image == null) return;
        double next = Math.min(128, Math.max(1, zoom * factor));
        panX = panX * next/zoom + (x-getWidth()/2.)*(1-next/zoom);
        panY = panY * next/zoom + (y-getHeight()/2.)*(1-next/zoom);
        zoom = next;
        clamp();
        changed.run();
        repaint();
    }

    @Override protected void paintComponent(Graphics g) {
        Graphics2D d = (Graphics2D) g.create();
        d.setColor(DARK);
        d.fillRect(0,0,getWidth(),getHeight());
        if (image == null) {
            d.setColor(new Color(0xBDCCE4));
            d.setFont(BASE);
            d.drawString(empty, (getWidth() - d.getFontMetrics().stringWidth(empty))/2, getHeight()/2);
        } else {
            double s = scale();
            d.translate(x0(),y0());
            d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, s < 1 ?
                    RenderingHints.VALUE_INTERPOLATION_BILINEAR : RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            d.drawImage(image, 0,0, (int)Math.round(image.getWidth()*s), (int)Math.round(image.getHeight()*s), null);
            d.setStroke(new BasicStroke(2));
            if (showGroups && !draw) {
                for (var group:groups) {
                    d.setColor(group.abnormal()?Color.YELLOW:new Color(0x70D8FF));
                    d.setStroke(new BasicStroke(group.abnormal()?2f:1f));
                    box(d,group.box(),s);
                }
                d.setStroke(new BasicStroke(2));
            }
            if (marks && !draw) {
                for (var hit : hits) {
                    d.setColor(switch (hit.kind()) {
                        case NORMAL -> NORMAL;
                        case MOVED -> MOVED;
                        case MISSING -> MISSING;
                        case BROKEN -> BROKEN;
                    });
                    box(d, hit.box(), s);
                }
            }
            d.setColor(new Color(0x35F2C4));
            for (Rectangle area : sites) box(d, area, s);
            if (selection != null) {
                d.setColor(new Color(0xFFDD55));
                box(d, selection, s);
            }
        }
        d.dispose();
    }

    private void box(Graphics2D g, Rectangle r, double s) {
        g.drawRect((int)Math.round(r.x*s), (int)Math.round(r.y*s),
                Math.max(3, (int)Math.round(r.width*s)), Math.max(3, (int)Math.round(r.height*s)));
    }

    @Override public String getToolTipText(MouseEvent e) {
        if (image==null || draw) return null;
        Point p=pixel(e);
        String groupText="";
        if (showGroups) for(var group:groups) if (group.box().contains(p)) {
            groupText=group.name()+"  "+(group.inferred()?"推算补位":group.abnormal()?"位置异常":"已定位")
                    +String.format("   X 均值 %.1f 方差 %.2f   Y 均值 %.1f 方差 %.2f",
                    group.column().mean(),group.column().variance(),group.row().mean(),group.row().variance());
            break;
        }
        if (marks) for (var hit:hits) if (hit.box().contains(p) || hit.expected().contains(p)) {
            String offset=hit.kind()==Detector.Kind.NORMAL || hit.kind()==Detector.Kind.MOVED ?
                    String.format("   Δ (%d, %d) px   %.1f°",hit.dx(),hit.dy(),hit.angle()) : "";
            return hit.template()+"   "+hit.kind().label+offset+String.format("   HMT %.3f",hit.score())
                    +(hit.background()<0?"":String.format("   背景 %.3f",hit.background()))+"     "+groupText;
        }
        return groupText.isEmpty()?null:groupText;
    }
}
