package com.melon.wafer_detect.ui;
import static com.melon.wafer_detect.i18n.Messages.tr;

import com.melon.wafer_detect.algorithm.Detector;
import com.melon.wafer_detect.algorithm.GroupMatcher;
import com.melon.wafer_detect.model.TemplateCrop;
import com.melon.wafer_detect.export.BoxRenderer;

import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.util.List;

import static com.melon.wafer_detect.ui.Ui.*;

/**
 * 模板框选、检测浏览和人工复查共用的原图画布。
 * 框和检测点始终使用原图坐标，平移量以屏幕像素表示。
 * 每个页面通过回调决定一次操作的用途。
 */
class ImageView extends JComponent {
    private static final Color MOVED=BoxRenderer.color(Detector.Kind.MOVED), BROKEN=BoxRenderer.color(Detector.Kind.BROKEN);
    BufferedImage image;
    Rectangle selection;
    boolean rotatable;
    double selectionAngle;
    java.util.function.DoubleConsumer rotateTo=value->{};
    java.util.function.IntConsumer review=index->{};
    java.util.function.Consumer<Rectangle> supplement;
    private Detector.Hit focused;
    List<Detector.Hit> hits = List.of();
    List<GroupMatcher.Match> groups=List.of();
    boolean showGroups=true;
    boolean draw, marks = true;
    String empty = tr("ImageView.open_images_or_a_folder_to_begin");
    Runnable changed = () -> {};
    double zoom = 1, panX, panY;

    /**
     * 将缩放、框选和复查绑定到同一套鼠标状态。
     * 拖动开始时记录原框，后续每次移动都相对该框计算。
     */
    ImageView() {
        setToolTipText("");
        setPreferredSize(new Dimension(420, 360));
        MouseAdapter mouse = new MouseAdapter() {
            Point anchor, drag;
            Point start;
            Rectangle original;
            BoxHandles editing;
            boolean rotating;
            /**
             * 旋转柄优先于尺寸控制点，最后才开始新选区。
             * 工作台左拖补标，模板页左拖编辑，右键保留给平移。
             */
            @Override public void mousePressed(MouseEvent e) {
                if (image == null) return;
                if (draw && SwingUtilities.isLeftMouseButton(e)) {
                    if (canRotate() && handle().distance(e.getPoint())<=10) {
                        rotating=true;
                        return;
                    }
                    editing=controlAt(e.getPoint());
                    if (editing!=null) {
                        start=e.getPoint();
                        original=new Rectangle(selection);
                        return;
                    }
                    anchor = pixel(e);
                    selection = null;
                    changed.run();
                    repaint();
                } else if (supplement!=null && SwingUtilities.isLeftMouseButton(e)) {
                    anchor=pixel(e);
                    selection=null;
                } else drag = e.getPoint();
            }
            /**
             * 在一次拖动内只执行一种变换。
             * 将屏幕位移除以当前倍率后再修改原图选区。
             * 旋转角以选区中心到鼠标的向量计算。
             */
            @Override public void mouseDragged(MouseEvent e) {
                if (image == null) return;
                if (rotating && canRotate()) {
                    double dx=e.getX()-x0()-selection.getCenterX()*scale();
                    double dy=e.getY()-y0()-selection.getCenterY()*scale();
                    rotateTo.accept(Math.round(Math.toDegrees(Math.atan2(-dx,-dy))*10)/10.);
                } else if (editing!=null) {
                    selection=editing.drag(original,selectionAngle,(e.getX()-start.x)/scale(),
                            (e.getY()-start.y)/scale(),image.getWidth(),image.getHeight());
                    changed.run();
                } else if (drag != null) {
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
            /**
             * 打开补标对话框前先清除拖动状态。
             * 过滤极小的选区，让普通单击仍能进入原有复查。
             */
            @Override public void mouseReleased(MouseEvent e) {
                Rectangle added=!draw && anchor!=null ? selection:null;
                drag=anchor=start=null;
                original=null;
                editing=null;
                rotating=false;
                if (added!=null) {
                    selection=null;
                    repaint();
                    if (supplement!=null && added.width>=4 && added.height>=4) supplement.accept(added);
                }
            }
            @Override public void mouseMoved(MouseEvent e) {
                if (!draw) return;
                BoxHandles control=controlAt(e.getPoint());
                setCursor(Cursor.getPredefinedCursor(canRotate() && handle().distance(e.getPoint())<=10
                        ? Cursor.HAND_CURSOR : control==null?Cursor.CROSSHAIR_CURSOR:control.cursor(selectionAngle)));
            }
            @Override public void mouseWheelMoved(MouseWheelEvent e) {
                scaleBy(Math.pow(1.2, -e.getPreciseWheelRotation()), e.getX(), e.getY());
            }
            /**
             * 优先命中已有晶粒，双击空白才复位视图。
             * 进入复查时传递结果索引，避免重叠框造成对象混淆。
             */
            @Override public void mouseClicked(MouseEvent e) {
                if (image==null || draw || !SwingUtilities.isLeftMouseButton(e)) return;
                int index=hitAt(e);
                if (index>=0) {
                    focused=hits.get(index).kind()==Detector.Kind.MOVED?hits.get(index):null;
                    repaint();
                    review.accept(index);
                    return;
                }
                if (e.getClickCount()==2) { fit(); return; }
                focused=null;
                repaint();
            }
        };
        addMouseListener(mouse);
        addMouseMotionListener(mouse);
        addMouseWheelListener(mouse);
        addComponentListener(new ComponentAdapter() {
            @Override public void componentResized(ComponentEvent e) { clamp(); changed.run(); }
        });
    }

    /**
     * 根据原图坐标检查目标，重叠时选择靠近鼠标的晶粒。
     * 关闭标记后不允许点中隐藏框。
     */
    private int hitAt(MouseEvent e) {
        if (!marks || image==null) return -1;
        double s=scale(),x=(e.getX()-x0())/s,y=(e.getY()-y0())/s;
        int selected=-1;
        double nearest=Double.POSITIVE_INFINITY;
        for (int i=0;i<hits.size();i++) {
            var h=hits.get(i);
            double dx=x-h.centerX(),dy=y-h.centerY(),dist=dx*dx+dy*dy;
            if (dist>=nearest || dist>Math.pow(Math.hypot(h.box().width,h.box().height)/2+2/s,2)) continue;
            if (BoxRenderer.outline(h).intersects(x-1/s,y-1/s,2/s,2/s)) { selected=i; nearest=dist; }
        }
        return selected;
    }

    private boolean editable() {
        return draw && image!=null && selection!=null && selection.width>=4 && selection.height>=4;
    }

    private boolean canRotate() { return editable() && rotatable; }

    /**
     * 控制点命中半径使用屏幕像素，并随小选区缩小。
     * 优先处理控制点，再检测是否拖动整个选区。
     */
    private BoxHandles controlAt(Point p) {
        if (!editable()) return null;
        double s=scale(),x=p.x-x0(),y=p.y-y0();
        BoxHandles nearest=null;
        double distance=Math.min(8,Math.max(2,Math.min(selection.width,selection.height)*s*.32));
        for (var control:BoxHandles.values()) if (control.visible(selection,s)) {
            double d=control.point(selection,selectionAngle,s).distance(x,y);
            if (d<distance) { nearest=control; distance=d; }
        }
        if (nearest!=null) return nearest;
        return TemplateCrop.outline(selection,selectionAngle).contains(x/s,y/s)?BoxHandles.MOVE:null;
    }

    /**
     * 旋转柄固定在局部上边之外，屏幕间距不随放大倍率增加。
     */
    private Point handle() {
        double a=Math.toRadians(selectionAngle),s=scale(),distance=selection.height*s/2+24;
        return new Point(x0()+(int)Math.round(selection.getCenterX()*s-Math.sin(a)*distance),
                y0()+(int)Math.round(selection.getCenterY()*s-Math.cos(a)*distance));
    }

    /**
     * 切换原图时同步更新画布状态，避免沿用上一张图的选区。
     */
    void display(BufferedImage img, String message) {
        image = img;
        empty = message;
        selection = null;
        fit();
    }

    /**
     * 以适应窗口的倍率作为缩放基准。
     * 所有图像图层和点击测试均使用这个最终倍率。
     */
    double scale() {
        return image == null ? 1 : zoom * Math.max(.0001, Math.min((getWidth() - 24.) / image.getWidth(),
                (getHeight() - 24.) / image.getHeight()));
    }

    private int x0() { return (int)Math.round((getWidth() - image.getWidth() * scale()) / 2 + panX); }
    private int y0() { return (int)Math.round((getHeight() - image.getHeight() * scale()) / 2 + panY); }
    /**
     * 反向应用居中偏移、平移和缩放，把鼠标位置还原到图片。
     */
    private Point pixel(MouseEvent e) {
        return new Point(Math.max(0, Math.min(image.getWidth(), (int)Math.round((e.getX()-x0()) / scale()))),
                Math.max(0, Math.min(image.getHeight(), (int)Math.round((e.getY()-y0()) / scale()))));
    }
    /**
     * 恢复适应窗口的比例和平移位置，供换图与双击复位共用。
     */
    void fit() {
        focused=null;
        zoom = 1;
        panX = panY = 0;
        changed.run();
        repaint();
    }
    /**
     * 轮流定位偏移或旋转目标。
     * 在密集结果中突出当前姿态，方便逐颗核对。
     */
    void nextMotion() {
        if (image==null || draw) return;
        int start=focused==null?0:hits.indexOf(focused)+1;
        for (int i=0;i<hits.size();i++) {
            var hit=hits.get((start+i)%hits.size());
            if (hit.kind()!=Detector.Kind.MOVED) continue;
            focusHit(hit);
            return;
        }
    }

    /** 抽样和逐个查找偏移共用同一视口，关闭复查窗口后仍可查看周围晶粒。 */
    void focusHit(Detector.Hit hit) {
        focused=hit.kind()==Detector.Kind.MOVED?hit:null;
        zoom=1;
        zoom=Math.max(1,Math.min(128,120./(scale()*Math.max(hit.box().width,hit.box().height))));
        panX=(image.getWidth()/2.-hit.centerX())*scale();
        panY=(image.getHeight()/2.-hit.centerY())*scale();
        clamp();
        changed.run();
        repaint();
    }

    /**
     * 将正在复查的晶粒移到视口中心，避免在整图尺度上编辑小框。
     */
    void centerSelection() {
        if (!editable()) return;
        zoom=1;
        zoom=Math.max(1,Math.min(128,Math.min(getWidth(),getHeight())*.52/
                (scale()*Math.max(selection.width,selection.height))));
        panX=(image.getWidth()/2.-selection.getCenterX())*scale();
        panY=(image.getHeight()/2.-selection.getCenterY())*scale();
        clamp();
        repaint();
    }

    /**
     * 按当前倍率约束平移，保留少量边距以方便操作边缘晶粒。
     */
    private void clamp() {
        if (image == null) return;
        double mx = Math.max(0, (image.getWidth()*scale() - getWidth()) / 2 + 12);
        double my = Math.max(0, (image.getHeight()*scale() - getHeight()) / 2 + 12);
        panX = Math.max(-mx, Math.min(mx, panX));
        panY = Math.max(-my, Math.min(my, panY));
    }
    void scaleBy(double factor) { scaleBy(factor, getWidth()/2, getHeight()/2); }
    /**
     * 以鼠标所在的图像点为缩放锚点。
     * 计算新倍率后补偿平移，避免连续滚轮缩放时目标漂移。
     */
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

    /**
     * 使用同一图像原点绘制原图、组和单粒标注。
     * 控制点和文字采用屏幕尺寸，避免高倍率时盖住目标。
     */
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
                var labels=new java.util.ArrayList<Rectangle>();
                for (var hit : hits) {
                    if (hit.kind()==Detector.Kind.MOVED) continue;
                    d.setColor(BoxRenderer.color(hit.kind()));
                    if (hit.boxAngle()==0) box(d,hit.box(),s);
                    else d.draw(java.awt.geom.AffineTransform.getScaleInstance(s,s).createTransformedShape(BoxRenderer.outline(hit)));
                }
                if (focused!=null && hits.contains(focused)) motion(d,focused,s,labels,true);
                for (var hit:hits) if (hit.kind()==Detector.Kind.MOVED && hit!=focused)
                    motion(d,hit,s,labels,false);
            }
            if ((draw || supplement!=null) && selection != null) {
                d.setColor(new Color(0xFFDD55));
                if (canRotate()) {
                    if (!TemplateCrop.fits(image,selection,selectionAngle)) d.setColor(BROKEN);
                    d.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
                    Point p=handle();
                    p.translate(-x0(),-y0());
                    d.drawLine(p.x,p.y,p.x+(int)Math.round(24*Math.sin(Math.toRadians(selectionAngle))),
                            p.y+(int)Math.round(24*Math.cos(Math.toRadians(selectionAngle))));
                    d.fillOval(p.x-6,p.y-6,12,12);
                    d.draw(java.awt.geom.AffineTransform.getScaleInstance(s,s)
                            .createTransformedShape(TemplateCrop.outline(selection,selectionAngle)));
                } else box(d,selection,s);
                if (editable()) {
                    Color edge=d.getColor();
                    d.setStroke(new BasicStroke(1));
                    int r=Math.min(4,Math.max(1,(int)(Math.min(selection.width,selection.height)*s/6)));
                    for (var control:BoxHandles.values()) if (control.visible(selection,s)) {
                        var pt=control.point(selection,selectionAngle,s);
                        int x=(int)Math.round(pt.getX())-r,y=(int)Math.round(pt.getY())-r;
                        d.setColor(edge);
                        d.fillRect(x,y,2*r,2*r);
                        d.setColor(DARK);
                        d.drawRect(x,y,2*r,2*r);
                    }
                }
            }
        }
        d.dispose();
    }

    private String pose(Detector.Hit h) {
        return String.format(java.util.Locale.ROOT,"%+.2f°   (%.1f, %.1f)",h.angle(),h.centerX(),h.centerY());
    }

    /**
     * 标出移动后的中心与角度，只为视口内的目标排版。
     * 普通标签避让已有文字，当前选中的目标优先显示。
     */
    private void motion(Graphics2D d,Detector.Hit h,double s,List<Rectangle> labels,boolean active) {
        int x=(int)Math.round(h.centerX()*s),y=(int)Math.round(h.centerY()*s);
        var viewport=new Rectangle(-x0(),-y0(),getWidth(),getHeight());
        if (!viewport.contains(x,y)) return;
        Graphics2D g=(Graphics2D)d.create();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(MOVED);
        double[] points=h.corners();
        var path=new java.awt.geom.Path2D.Double();
        path.moveTo(points[0]*s,points[1]*s);
        for (int i=2;i<8;i+=2) path.lineTo(points[i]*s,points[i+1]*s);
        path.closePath();
        g.draw(path);
        int r=(int)Math.max(2,Math.min(7,h.box().width*s*.22));
        if (r>=4 || active) {
            g.setColor(Color.WHITE);
            g.drawLine((int)Math.round(h.expected().getCenterX()*s),
                    (int)Math.round(h.expected().getCenterY()*s),x,y);
            if (h.motion().rotated()) {
                g.setColor(MOVED);
                g.drawLine(x,y,(int)Math.round((points[0]+points[2])*s/2),
                        (int)Math.round((points[1]+points[3])*s/2));
            }
        }
        g.setStroke(new BasicStroke(3));
        g.setColor(DARK);
        g.drawLine(x-r,y,x+r,y); g.drawLine(x,y-r,x,y+r);
        g.setStroke(new BasicStroke(1.5f));
        g.setColor(Color.WHITE);
        g.drawLine(x-r,y,x+r,y); g.drawLine(x,y-r,x,y+r);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setFont(BASE.deriveFont(Font.BOLD,12f));
        String text=BoxRenderer.motionLabel(h);
        if (active || h.box().width*s>=45)
            text+=String.format(java.util.Locale.ROOT,"   (%.1f, %.1f)",h.centerX(),h.centerY());
        int w=g.getFontMetrics().stringWidth(text)+14;
        int dy=(int)Math.ceil(h.box().height*s/2)+6;
        int top=y-dy-21<viewport.y?y+dy:y-dy-21;
        Rectangle label=new Rectangle(Math.max(viewport.x,Math.min(x-w/2,viewport.x+viewport.width-w)),
                Math.min(top,viewport.y+viewport.height-21),w,21);
        if ((active || labels.stream().noneMatch(label::intersects))
                && (active || h.box().height*s>16 || labels.size()<12)) {
            labels.add(label);
            g.setColor(active?MOVED:new Color(0xEE102036,true));
            g.fillRoundRect(label.x,label.y,w,21,8,8);
            g.setColor(active?DARK:MOVED);
            g.drawString(text,label.x+7,label.y+15);
        }
        g.dispose();
    }

    private void box(Graphics2D g, Rectangle r, double s) {
        g.drawRect((int)Math.round(r.x*s), (int)Math.round(r.y*s),
                Math.max(3, (int)Math.round(r.width*s)), Math.max(3, (int)Math.round(r.height*s)));
    }

    /**
     * 根据指针所在组和晶粒提供局部测量信息。
     * 框选模式下隐藏提示，避免遮挡操作点。
     */
    @Override public String getToolTipText(MouseEvent e) {
        if (image==null || draw) return null;
        Point p=pixel(e);
        String groupText="";
        if (showGroups) for(var group:groups) if (group.box().contains(p)) {
            groupText=group.name()+"  "+(group.inferred()?tr("ImageView.inferred"):group.abnormal()?tr("ImageView.off_grid"):tr("ImageView.located"))
                    +String.format(tr("ImageView.x_mean_1f_var_2f_y_mean_1f_var_2f"),
                    group.column().mean(),group.column().variance(),group.row().mean(),group.row().variance());
            break;
        }
        int index=hitAt(e);
        if (index>=0) {
            var hit=hits.get(index);
            if (hit.reviewedAs()!=null) return String.format(tr("ImageView.reviewed_s_d_d_px_s"),
                    hit.kind()==Detector.Kind.DARK?hit.kind().label():hit.reviewedAs().label(),
                    hit.box().width,hit.box().height,pose(hit));
            String offset=hit.kind()==Detector.Kind.NORMAL || hit.kind()==Detector.Kind.MOVED ?
                    String.format(tr("ImageView.d_d_px_angle_2f_center_1f_1f"),
                            hit.dx(),hit.dy(),hit.angle(),hit.centerX(),hit.centerY()) : "";
            String reasonLabel=switch (hit.motion()) {
                case SHIFT -> tr("Library.shifted");
                case ROTATION -> tr("Library.rotated");
                case BOTH -> tr("ImageView.shift_and_rotation");
                case GROUP -> tr("BoxRenderer.group_shift");
                case GROUP_ROTATION -> tr("BoxRenderer.group_shift")+" + "+tr("Library.rotated");
                case NONE -> hit.kind().label();
            };
            if (Double.isNaN(hit.score())) return hit.template()+"   "+reasonLabel+offset+"   "+groupText;
            String votes=hit.votes().stream().map(v->String.format(tr("ImageView.s_best_3f_weight_2f_priority_d"),
                    v.type().label(),v.score(),v.weight(),v.priority())).collect(java.util.stream.Collectors.joining("<br>"));
            String reason="";
            if (!hit.votes().isEmpty() && hit.votes().get(0).override()) {
                double next=hit.votes().stream().skip(1).mapToDouble(Detector.Vote::score).max().orElseThrow();
                reason=String.format(tr("ImageView.br_b_priority_override_lead_3f_b"),hit.votes().get(0).score()-next);
            }
            String name=hit.template().replace("&","&amp;").replace("<","&lt;").replace(">","&gt;");
            return "<html>"+reasonLabel+"   "+(votes.isEmpty()?tr("ImageView.no_qualifying_template"):name)+offset
                    +(votes.isEmpty()?String.format("   HMT %.3f",hit.score()):reason+"<br>"+votes)
                    +(groupText.isEmpty()?"":"<br>"+groupText.replace("&","&amp;").replace("<","&lt;"))+"</html>";
        }
        return groupText.isEmpty()?null:groupText;
    }
}
