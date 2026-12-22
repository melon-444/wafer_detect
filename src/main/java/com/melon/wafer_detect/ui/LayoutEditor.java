package com.melon.wafer_detect.ui;
import static com.melon.wafer_detect.i18n.Messages.tr;


import com.melon.wafer_detect.model.LayoutMap;
import com.melon.wafer_detect.algorithm.LatticeFit;
import com.melon.wafer_detect.model.StageImport;
import com.melon.wafer_detect.model.WaferLayout;
import com.melon.wafer_detect.model.WaferLayout.*;
import com.melon.wafer_detect.model.WaferLayout.Point;

import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.*;
import java.nio.file.Path;
import java.util.*;
import java.util.List;
import static com.melon.wafer_detect.ui.Ui.*;

/** Draft editor. Closing without applying never changes the active library. */
class LayoutEditor extends JPanel {
    private final LayoutMap draft=new LayoutMap();
    private final List<Zone> zones=new ArrayList<>();
    private final Deque<Zone> redo=new ArrayDeque<>();
    private Map<String,Point> stage;
    private final List<JSpinner> fields=new ArrayList<>();
    private final JSpinner inches,mm,edge,px,py,count,spacing,width,height,angle,ox,oy,fw,fh,sx,sy,first,brush,file;
    private final JCheckBox compact=new JCheckBox(tr("LayoutEditor.skip_empty_fields")),snake=new JCheckBox(tr("LayoutEditor.serpentine")),
            rx=new JCheckBox(tr("LayoutEditor.start_right")),ry=new JCheckBox(tr("LayoutEditor.start_bottom")),project=new JCheckBox(tr("LayoutEditor.project_sites_for_geometry")),
            dies=new JCheckBox(tr("LayoutEditor.dies"),true),grid=new JCheckBox(tr("LayoutEditor.fields"),true),route=new JCheckBox(tr("LayoutEditor.path"),true);
    private final JComboBox<String> tool=new JComboBox<>(new String[]{tr("LayoutEditor.inspect"),tr("LayoutEditor.brush"),tr("LayoutEditor.rectangle"),tr("LayoutEditor.polygon")});
    private final JComboBox<String> paint=new JComboBox<>(new String[]{tr("LayoutEditor.blank"),tr("LayoutEditor.restore")});
    private final JLabel status=hint(" "),info=hint(" "),where=hint("<html>　<br>　</html>"),csv=hint(" ");
    private final Canvas canvas=new Canvas();
    private final Path current;
    private final Workbench app;
    private final JCheckBox overlay=new JCheckBox(tr("LayoutEditor.overlay"));
    private boolean sync,accepted;
    private final javax.swing.Timer update=new javax.swing.Timer(180,e->refresh());
    private final List<Path> files;

    /**
     * 在独立草稿中编辑物理尺寸、晶粒区、视场路径和平台坐标。
     * 参数连续变化时延迟合并重绘，避免反复生成整个晶圆。
     */
    LayoutEditor(Workbench app) {
        super(new BorderLayout(12,10));
        setBorder(pad(14,14));
        setBackground(new Color(0xF2F5FB));
        this.app=app;
        current=app.current;
        files=app.files;
        var map=app.library.map;
        var p=map.savedPlan==null?map.layout().plan:map.savedPlan;
        zones.addAll(p.zones());
        stage=p.stage();
        draft.overrides.putAll(map.overrides);
        update.setRepeats(false);
        inches=num(p.diameter()/25.4,.01,100,1);
        mm=num(p.diameter(),.254,2540,1);
        inches.addChangeListener(e->convert(inches,mm,25.4));
        mm.addChangeListener(e->convert(mm,inches,1/25.4));
        edge=num(p.edge(),0,1200,.1);
        px=distance(p.pitchX()); py=distance(p.pitchY());
        count=num(p.count(),1,100,1);
        spacing=distance(p.spacing()); width=distance(p.width()); height=distance(p.height());
        angle=num(p.angle(),-180,180,.1);
        ox=num(p.offsetX(),-2540,2540,.01); oy=num(p.offsetY(),-2540,2540,.01);
        fw=distance(p.fieldX()); fh=distance(p.fieldY()); sx=distance(p.stepX()); sy=distance(p.stepY());
        brush=distance(p.pitchX());
        first=num(map.first,0,Integer.MAX_VALUE,1);
        file=num(index(current,map.first),0,Integer.MAX_VALUE,1);
        compact.setSelected(p.compact()); snake.setSelected(map.snake);
        rx.setSelected(map.reverseX); ry.setSelected(map.reverseY); project.setSelected(p.project());
        for (var c:List.of(compact,snake,rx,ry,project,dies,grid,route)) {
            c.setOpaque(false);
            c.addActionListener(e->refresh());
        }
        for (var s:fields) s.addChangeListener(e->{ if (!sync) update.restart(); });
        overlay.setOpaque(false);
        overlay.setEnabled(current!=null);
        overlay.addActionListener(e->{
            canvas.cancel();
            canvas.reset();
            tool.setEnabled(!overlay.isSelected());
            paint.setEnabled(!overlay.isSelected());
            file.setEnabled(!overlay.isSelected());
            if (overlay.isSelected()) file.setValue((double)index(current,(int)value(first)));
            refresh();
        });
        var left=stack(title(tr("LayoutEditor.wafer_size")),between(hint(tr("LayoutEditor.diameter_in")),inches),between(hint(tr("LayoutEditor.diameter_mm")),mm),
                hint(tr("LayoutEditor.1_in_25_4_mm")),between(hint(tr("LayoutEditor.margin_mm")),edge),
                new JSeparator(),title(tr("LayoutEditor.die_array_mm")),button(tr("LayoutEditor.estimate_from_detected_groups"),this::fit),
                between(hint(tr("LayoutEditor.pitch_x")),px),between(hint(tr("LayoutEditor.pitch_y")),py),
                between(hint(tr("LayoutEditor.dies_group")),count),between(hint(tr("LayoutEditor.spacing")),spacing),between(hint(tr("LayoutEditor.die_width")),width),
                between(hint(tr("LayoutEditor.die_height")),height),between(hint(tr("LayoutEditor.rotation")),angle),
                between(hint(tr("LayoutEditor.offset_x")),ox),between(hint(tr("LayoutEditor.offset_y")),oy),
                new JSeparator(),title(tr("LayoutEditor.field_of_view_mm")),between(hint(tr("LayoutEditor.width")),fw),between(hint(tr("LayoutEditor.height")),fh),
                button(tr("LayoutEditor.use_pixel_size"),this::calibrate),
                between(hint(tr("LayoutEditor.step_x")),sx),between(hint(tr("LayoutEditor.step_y")),sy),button(tr("LayoutEditor.use_field_size_as_step"),()->{
                    sx.setValue(fw.getValue()); sy.setValue(fh.getValue());
                }));
        add(side(left,250),BorderLayout.WEST);
        var right=stack(title(tr("LayoutEditor.scan_settings")),between(hint(tr("LayoutEditor.first_id")),first),compact,snake,rx,ry,
                between(hint(tr("LayoutEditor.preview_id")),file),where,button(tr("LayoutEditor.locate_current_image"),()->{
                    file.setValue((double)index(current,(int)value(first))); refresh();
                }),new JSeparator(),title(tr("LayoutEditor.stage_mm")),csv,
                row(button(tr("LayoutEditor.import_csv"),this::loadStage),flat(tr("LayoutEditor.clear"),()->{stage=Map.of();refresh();})),
                hint(tr("LayoutEditor.html_utf_8_file_x_y_x_y_br_origi")),
                new JSeparator(),title(tr("LayoutEditor.regions")),between(hint(tr("LayoutEditor.brush_mm")),brush),
                row(button(tr("LayoutEditor.undo"),this::undo),button(tr("LayoutEditor.redo"),this::redo)),
                hint(tr("LayoutEditor.html_mask_by_die_center_double_c")),
                new JSeparator(),project,hint(tr("LayoutEditor.html_check_calibration_first_pro")));
        add(side(right,274),BorderLayout.EAST);
        JPanel plot=card();
        plot.add(heading(tr("LayoutEditor.layout"),row(tool,paint,flat(tr("LayoutEditor.reset"),canvas::reset))),BorderLayout.NORTH);
        plot.add(canvas);
        var foot=stack(row(dies,grid,route,overlay),info);
        foot.setBorder(pad(8,12));
        plot.add(foot,BorderLayout.SOUTH);
        add(plot);
        tool.addActionListener(e->canvas.cancel());
        paint.addActionListener(e->canvas.cancel());
        add(between(status,row(button(tr("LayoutEditor.cancel"),this::close),primary(tr("LayoutEditor.apply_layout"),()->{
            if (!canvas.stroke.isEmpty()) { status.setText(tr("LayoutEditor.finish_drawing_or_press_esc")); return; }
            if (refresh()) { accepted=true; close(); }
        }))),BorderLayout.SOUTH);
        registerKeyboardAction(e->canvas.cancel(),KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE,0),WHEN_IN_FOCUSED_WINDOW);
        refresh();
    }

    /**
     * 仅在用户确认有效布局后返回草稿。
     * 关闭或取消不改变工作台当前的投影配置。
     */
    static LayoutMap edit(Workbench app) {
        var editor=new LayoutEditor(app);
        var dialog=new JDialog(SwingUtilities.getWindowAncestor(app),tr("LayoutEditor.wafer_layout_calibrate_the_examp"),Dialog.ModalityType.APPLICATION_MODAL);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        dialog.setContentPane(editor);
        var size=GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        dialog.setSize(Math.min(1320,size.width-30),Math.min(880,size.height-40));
        dialog.setLocationRelativeTo(app);
        dialog.setVisible(true);
        editor.update.stop();
        return editor.accepted?editor.draft:null;
    }
    private void close() { SwingUtilities.getWindowAncestor(this).dispose(); }

    /**
     * 用当前图已测到的完整组拟合周期和相位。
     * 先校验视场参数，使像素到毫米的换算与预览保持一致。
     */
    private void fit() {
        if (!refresh()) return;
        try {
            var center=draft.center(current);
            var result=app.results.get(current);
            var fit=LatticeFit.estimate(result,center,draft.layout().plan);
            px.setValue(fit.pitchX()); py.setValue(fit.pitchY());
            width.setValue(fit.width()); height.setValue(fit.height());
            count.setValue((double)fit.count()); spacing.setValue(fit.spacing());
            ox.setValue(fit.offsetX()); oy.setValue(fit.offsetY());
            overlay.setSelected(false);
            overlay.doClick();
            // Compact numbering can change when a wafer edge gains or loses its last site.
            if (!Objects.equals(center,draft.center(current))) {
                var adjusted=LatticeFit.estimate(result,draft.center(current),draft.layout().plan);
                ox.setValue(adjusted.offsetX()); oy.setValue(adjusted.offsetY());
                refresh();
            }
            status.setText(tr("LayoutEditor.fit_uses_current_field_size_veri"));
        } catch (IllegalArgumentException ex) { JOptionPane.showMessageDialog(this,ex.getMessage()); }
    }

    /**
     * 根据原图像素尺寸和标定比例更新物理视场。
     * 标定后需要刷新覆盖范围和晶位投影。
     */
    private void calibrate() {
        var image=app.view.image;
        if (image==null) { JOptionPane.showMessageDialog(this,tr("LayoutEditor.load_an_image_first")); return; }
        var x=num(value(fw)*1000/image.getWidth(),.00001,100000,.01);
        var y=num(value(fh)*1000/image.getHeight(),.00001,100000,.01);
        fields.remove(x); fields.remove(y);
        var form=stack(hint(image.getWidth()+" × "+image.getHeight()+" px"),
                between(hint("X  / μm/px"),x),between(hint("Y  / μm/px"),y));
        if (JOptionPane.showConfirmDialog(this,form,tr("LayoutEditor.pixel_size"),JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION) return;
        try {
            x.commitEdit(); y.commitEdit();
            fw.setValue(value(x)*image.getWidth()/1000);
            fh.setValue(value(y)*image.getHeight()/1000);
            refresh();
        } catch (java.text.ParseException ex) { JOptionPane.showMessageDialog(this,tr("LayoutEditor.check_pixel_size")); }
    }

    private JPanel side(JPanel content,int width) {
        content.setBorder(pad(12,12));
        var wrapper=panel(new BorderLayout(),PAPER);
        wrapper.add(content,BorderLayout.NORTH);
        var box=card();
        box.add(scroll(wrapper));
        box.setPreferredSize(new Dimension(width,400));
        return box;
    }

    /**
     * 从文件名前缀推测起始编号，无数字时沿用指定的默认值。
     */
    private static int index(Path path,int fallback) {
        if (path!=null) try { return Integer.parseInt(path.getFileName().toString().split("\\D",2)[0]); }
        catch (NumberFormatException ignored) {}
        return fallback;
    }
    private JSpinner distance(double initial) { return num(initial,.00001,2540,.01); }
    private JSpinner num(double initial,double min,double max,double step) {
        var s=new JSpinner(new SpinnerNumberModel(initial,min,max,step));
        s.setEditor(new JSpinner.NumberEditor(s,step==1 && max>=Integer.MAX_VALUE || max==100 && min==1?"0":"0.######"));
        s.setPreferredSize(new Dimension(108,29));
        fields.add(s);
        return s;
    }
    private double value(JSpinner s) { return ((Number)s.getValue()).doubleValue(); }
    /**
     * 英寸与毫米双向同步时屏蔽嵌套事件。
     * 只在编辑器做单位转换，模型始终存毫米。
     */
    private void convert(JSpinner from,JSpinner to,double factor) {
        if (sync) return;
        sync=true;
        try { to.setValue(value(from)*factor); } finally { sync=false; }
    }
    /**
     * 解析平台坐标文件并展示标定信息。
     * 导入的数据属于编辑草稿，确认后才应用到检测。
     */
    private void loadStage() {
        var chooser=new JFileChooser();
        if (chooser.showOpenDialog(this)!=JFileChooser.APPROVE_OPTION) return;
        try {
            var imported=StageImport.read(chooser.getSelectedFile().toPath());
            stage=imported.centers();
            refresh();
            if (imported.anchors()>0) JOptionPane.showMessageDialog(this,String.format(tr("LayoutEditor.d_anchors_rms_5f_mm"),
                    imported.anchors(),imported.rms()));
        } catch (Exception ex) { JOptionPane.showMessageDialog(this,ex.getMessage()); }
    }
    /**
     * 按绘制顺序撤回最后一个区域，保留可重做的操作。
     */
    private void undo() {
        canvas.cancel();
        if (!zones.isEmpty()) { redo.push(zones.remove(zones.size()-1)); refresh(); }
    }
    /**
     * 恢复区域时维持原有覆盖次序，避免改变空白区的几何含义。
     */
    private void redo() {
        canvas.cancel();
        if (!redo.isEmpty()) { zones.add(redo.pop()); refresh(); }
    }
    /**
     * 从当前输入重建物理布局和扫描路径。
     * 校验失败时向用户报告原因，阻止提交无效的投影。
     * 编辑与预览共用同一组参数。
     */
    private boolean refresh() {
        update.stop();
        try {
            for (var s:fields) {
                var text=((JSpinner.DefaultEditor)s.getEditor()).getTextField();
                if (!text.hasFocus() && !text.getText().equals(text.getFormatter().valueToString(s.getValue()))) s.commitEdit();
            }
            if (value(count)!=Math.rint(value(count)) || value(first)!=Math.rint(value(first)) || value(file)!=Math.rint(value(file)))
                throw new IllegalArgumentException(tr("LayoutEditor.counts_and_ids_must_be_integers"));
            var plan=new Plan(value(mm),value(edge),value(px),value(py),(int)value(count),value(spacing),
                    value(width),value(height),value(angle),value(ox),value(oy),value(fw),value(fh),value(sx),value(sy),
                    compact.isSelected(),project.isSelected(),zones,stage);
            var layout=draft.layout()!=null && plan.equals(draft.layout().plan)?draft.layout():new WaferLayout(plan);
            draft.first=(int)value(first); draft.reverseX=rx.isSelected(); draft.reverseY=ry.isSelected();
            draft.snake=snake.isSelected();
            draft.configure(layout);
            int id=(int)value(file);
            Path selected=files.stream().filter(f->index(f,-1)==id).findFirst().orElse(Path.of(id+".bmp"));
            if (current!=null && (overlay.isSelected() || index(current,-1)==id || index(current,-1)<0 && id==draft.first)) selected=current;
            canvas.focus=draft.center(selected);
            canvas.preview=List.of();
            var c=draft.locate(selected);
            where.setText(c==null?tr("LayoutEditor.unlocated"):String.format(tr("LayoutEditor.html_s_s_br_center_3f_3f_mm_html"),c,draft.method(selected),
                    canvas.focus.x(),canvas.focus.y()));
            csv.setText(stage.size()+tr("LayoutEditor.stage_positions_loaded"));
            info.setText(layout.rows+tr("LayoutEditor.rows")+layout.cols+tr("LayoutEditor.cols_ids")+draft.path().size()+tr("LayoutEditor.dies_2")+layout.total+tr("Library.dies"));
            if (overlay.isSelected()) {
                var image=app.view.image;
                if (image!=null && canvas.focus!=null) {
                    canvas.preview=layout.targets(canvas.focus,image.getWidth(),image.getHeight());
                    info.setText(tr("LayoutEditor.full_sites")+canvas.preview.size()+tr("LayoutEditor.drag_grid_right_drag_to_pan_whee"));
                } else info.setText(tr("LayoutEditor.overlay_2")+current.getFileName());
            }
            status.setForeground(MUTED);
            status.setText(String.format(tr("LayoutEditor.4f_in_4f_mm_d_regions_d_unlocate"),
                    value(inches),plan.diameter(),zones.size(),files.stream().filter(f->draft.locate(f)==null).count()));
            canvas.repaint();
            return true;
        } catch (Exception ex) {
            status.setForeground(RED);
            status.setText(tr("LayoutEditor.preview_unchanged_check_input")+ex.getMessage());
            return false;
        }
    }

    /**
     * 编辑画布同时支持晶圆平面与原图投影预览。
     * 区域顶点使用毫米保存，调整视口不会改变其真实尺寸。
     */
    private final class Canvas extends JComponent {
        private final List<Point> stroke=new ArrayList<>();
        private Point focus;
        private double scale=1,zoom=1,panX,panY;
        private java.awt.Point pan;
        private java.awt.Point shift;
        private List<Target> preview=List.of();
        private double dragX,dragY;
        private double photoScale;
        Canvas() {
            setToolTipText("");
            var mouse=new MouseAdapter() {
                /**
                 * 根据当前工具选择平移、定位、投影校准或区域绘制。
                 */
                @Override public void mousePressed(MouseEvent e) {
                    if (!SwingUtilities.isLeftMouseButton(e)) { pan=e.getPoint(); return; }
                    if (draft.layout()==null) return;
                    if (overlay.isSelected()) {
                        if (photoScale>0 && focus!=null) shift=e.getPoint();
                        return;
                    }
                    var p=point(e);
                    switch (tool.getSelectedIndex()) {
                        case 0 -> {
                            var cell=draft.layout().nearest(p);
                            int i=draft.path().indexOf(cell);
                            if (i>=0 && (long)draft.first+i<=Integer.MAX_VALUE) {
                                file.setValue((double)draft.first+i);
                                refresh();
                            } else { focus=null; where.setText(tr("LayoutEditor.unnumbered_field")); }
                        }
                        case 1,2 -> { stroke.clear(); stroke.add(p); }
                        case 3 -> {
                            if (e.getClickCount()>1 && stroke.size()>=3) finish();
                            else stroke.add(p);
                        }
                    }
                    repaint();
                }
                @Override public void mouseDragged(MouseEvent e) {
                    if (pan!=null) {
                        panX+=e.getX()-pan.x; panY+=e.getY()-pan.y; pan=e.getPoint();
                    } else if (shift!=null) {
                        dragX=e.getX()-shift.x;
                        dragY=e.getY()-shift.y;
                    } else if (!stroke.isEmpty() && tool.getSelectedIndex()!=3) {
                        if (tool.getSelectedIndex()==2 && stroke.size()>1) stroke.remove(1);
                        stroke.add(point(e));
                    }
                    repaint();
                }
                /**
                 * 鼠标释放时提交一次拖动结果，多边形由后续点击继续定义。
                 */
                @Override public void mouseReleased(MouseEvent e) {
                    if (shift!=null) {
                        double dx=dragX*draft.layout().plan.fieldX()/(photoScale*app.view.image.getWidth());
                        double dy=dragY*draft.layout().plan.fieldY()/(photoScale*app.view.image.getHeight());
                        double a=Math.toRadians(value(angle));
                        ox.setValue(value(ox)+Math.cos(a)*dx+Math.sin(a)*dy);
                        oy.setValue(value(oy)-Math.sin(a)*dx+Math.cos(a)*dy);
                        cancel();
                        refresh();
                        return;
                    }
                    if (pan!=null) { pan=null; return; }
                    if (stroke.isEmpty() || tool.getSelectedIndex()==3) return;
                    stroke.add(point(e));
                    finish();
                }
                @Override public void mouseWheelMoved(MouseWheelEvent e) {
                    double z=Math.max(1,Math.min(128,zoom*Math.pow(1.2,-e.getPreciseWheelRotation())));
                    panX+=(1-z/zoom)*(e.getX()-getWidth()/2.-panX);
                    panY+=(1-z/zoom)*(e.getY()-getHeight()/2.-panY);
                    zoom=z;
                    repaint();
                }
            };
            addMouseListener(mouse); addMouseMotionListener(mouse); addMouseWheelListener(mouse);
        }
        private void reset() { zoom=1; panX=panY=0; repaint(); }
        /**
         * 丢弃尚未提交的笔画和拖动量，不影响已有区域。
         */
        private void cancel() { shift=null; dragX=dragY=0; stroke.clear(); repaint(); }
        /**
         * 将屏幕坐标换算为相对晶圆圆心的毫米坐标。
         */
        private Point point(MouseEvent e) {
            return new Point((e.getX()-getWidth()/2.-panX)/scale,(e.getY()-getHeight()/2.-panY)/scale);
        }
        @Override public String getToolTipText(MouseEvent e) {
            if (overlay.isSelected()) return null;
            var p=point(e);
            if (draft.layout()==null) return null;
            var c=draft.layout().nearest(p);
            int i=draft.path().indexOf(c);
            return String.format(tr("LayoutEditor.4f_4f_mm_s_s_d_dies"),p.x(),p.y(),c,
                    i<0?tr("LayoutEditor.no_id"):"#"+((long)draft.first+i),draft.layout().count(c));
        }
        /**
         * 根据工具把临时笔画转换为矩形、多边形或带宽度的路径。
         * 填充标记决定该区域恢复晶粒还是留空。
         */
        private Zone zone() {
            List<Point> points=stroke;
            if (tool.getSelectedIndex()==2) {
                var a=stroke.get(0); var b=stroke.get(stroke.size()-1);
                points=List.of(a,new Point(a.x(),b.y()),b,new Point(b.x(),a.y()));
            }
            return new Zone(paint.getSelectedIndex()==1,tool.getSelectedIndex()==1?value(brush):0,points);
        }
        /**
         * 提交新区域后清除旧的重做分支，重新计算受影响的覆盖结果。
         */
        private void finish() {
            zones.add(zone());
            redo.clear();
            cancel();
            refresh();
        }
        /**
         * 在当前照片上叠加预期晶位，便于检查物理参数与成像偏差。
         * 拖动预览和实际投影使用相同的比例。
         */
        private void photo(Graphics2D d) {
            var image=app.view.image;
            photoScale=0;
            d.setColor(MUTED);
            if (image==null || focus==null) {
                d.drawString(image==null?tr("LayoutEditor.try_again_once_the_image_loads"):tr("LayoutEditor.check_image_id_or_stage_coordina"),16,32);
                return;
            }
            int w=image.getWidth(),h=image.getHeight();
            double s=zoom*Math.min(getWidth()/(double)w,getHeight()/(double)h);
            photoScale=s;
            d.translate((getWidth()-w*s)/2+panX,(getHeight()-h*s)/2+panY);
            d.scale(s,s);
            d.drawImage(image,0,0,null);
            d.translate(dragX/s,dragY/s);
            d.setStroke(new BasicStroke((float)(1.25/s)));
            d.setColor(new Color(0x53FFCC));
            if (dies.isSelected()) for (var t:preview) d.draw(t.box());
        }

        @Override protected void paintComponent(Graphics graphics) {
            var layout=draft.layout();
            if (layout==null) return;
            var p=layout.plan;
            scale=Math.max(1,Math.min(getWidth(),getHeight())-36)*zoom/p.diameter();
            Graphics2D d=(Graphics2D)graphics.create();
            d.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
            if (overlay.isSelected()) {
                photo(d);
                d.dispose();
                return;
            }
            d.translate(getWidth()/2.+panX,getHeight()/2.+panY);
            d.scale(scale,scale);
            WaferView.base(d,layout,scale);
            if (dies.isSelected()) {
                d.setColor(GREEN);
                double w=Math.max(1/scale,p.width()),h=Math.max(1/scale,p.height());
                var box=new Rectangle2D.Double();
                if (layout.total<150000 || p.pitchX()*scale>2) {
                    var clip=d.getClipBounds();
                    layout.plot((x,y)->{
                        box.setRect(x-w/2,y-h/2,w,h);
                        if (clip==null || box.intersects(clip)) d.fill(box);
                    });
                }
            }
            if (grid.isSelected()) {
                d.setColor(new Color(0x70A4B6D3,true));
                for (int j=1;j<=layout.rows;j++) for (int i=1;i<=layout.cols;i++)
                    d.draw(WaferView.field(layout,new Point(layout.centerX(i),layout.centerY(j))));
            }
            if (route.isSelected()) {
                var path=new Path2D.Double();
                int n=0;
                for (var cell:draft.path()) {
                    var center=layout.center(cell);
                    if (n++==0) path.moveTo(center.x(),center.y());
                    else path.lineTo(center.x(),center.y());
                }
                float unit=(float)(1/scale);
                d.setColor(new Color(0x803352DF,true));
                d.setStroke(new BasicStroke(unit,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND,1,new float[]{4*unit,3*unit},0));
                d.draw(path);
                d.setColor(new Color(0xCF8420));
                for (var pt:stage.values()) d.fill(new Ellipse2D.Double(pt.x()-2*unit,pt.y()-2*unit,4*unit,4*unit));
            }
            d.setStroke(new BasicStroke((float)(2/scale)));
            if (focus!=null) {
                var rect=WaferView.field(layout,focus);
                d.setColor(new Color(0x243959ED,true)); d.fill(rect);
                d.setColor(BLUE); d.draw(rect);
            }
            if (!stroke.isEmpty()) {
                d.setColor(paint.getSelectedIndex()==0?new Color(0x99EF6556,true):new Color(0x9938BAA4,true));
                var shape=zone().shape();
                d.fill(shape);
                d.draw(shape);
                for (Point v:stroke) d.fill(new Ellipse2D.Double(v.x()-2/scale,v.y()-2/scale,4/scale,4/scale));
            }
            d.dispose();
        }
    }
}
