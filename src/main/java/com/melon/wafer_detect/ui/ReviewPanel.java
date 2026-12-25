package com.melon.wafer_detect.ui;
import static com.melon.wafer_detect.i18n.Messages.tr;


import com.melon.wafer_detect.algorithm.Detector;
import com.melon.wafer_detect.model.Library;
import com.melon.wafer_detect.model.Library.Type;
import com.melon.wafer_detect.model.TemplateCrop;

import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.text.ParseException;
import java.util.List;

import static com.melon.wafer_detect.ui.Ui.*;

/**
 * 对单个晶粒同时编辑类别、位置、大小和姿态。
 * 原始设计框用于计算偏移，实际框用于截取复查模板。
 */
class ReviewPanel extends JPanel {
    final ImageView canvas=new ImageView();
    final JComboBox<Type> type=new JComboBox<>(Type.values());
    final JCheckBox dark=new JCheckBox(tr("ReviewPanel.mark_dark"));
    private final JSpinner x,y,w,h,angle;
    private final Detector.Hit hit;
    private final Type initial;
    private final JLabel info=hint(" ");
    private boolean syncing;

    ReviewPanel(BufferedImage image,Detector.Hit hit,double tolerance) {
        this(image,hit,tolerance,hit.kind()==Detector.Kind.DARK);
    }

    ReviewPanel(BufferedImage image,Detector.Hit hit,double tolerance,boolean darkEnabled) {
        super(new BorderLayout(14,0));
        this.hit=hit;
        setBackground(PAPER);
        canvas.setPreferredSize(new Dimension(530,450));
        canvas.draw=canvas.rotatable=true;
        canvas.display(image,"");
        canvas.changed=this::syncFields;
        canvas.rotateTo=a->{ canvas.selectionAngle=a; syncFields(); };
        add(canvas);
        type.setRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> list,Object value,int index,
                                                                    boolean selected,boolean focus) {
                String text=switch ((Type)value) {
                    case NORMAL -> tr("Detector.normal");
                    case BACKGROUND -> tr("Detector.missing");
                    case BROKEN -> tr("Detector.broken");
                    case ROTATED -> tr("Library.rotated");
                    case SHIFTED -> tr("Library.shifted");
                };
                return super.getListCellRendererComponent(list,text,index,selected,focus);
            }
        });
        initial=hit.reviewedAs()!=null?hit.reviewedAs():switch(hit.kind()) {
            case NORMAL -> Type.NORMAL;
            case MISSING -> Type.BACKGROUND;
            case BROKEN,DARK -> Type.BROKEN;
            case MOVED -> hit.motion().rotated() ||
                    (hit.motion()==Detector.Motion.NONE && Math.abs(hit.angle())>tolerance)
                    ? Type.ROTATED:Type.SHIFTED;
        };
        type.setSelectedItem(initial);
        dark.setOpaque(false);
        dark.setVisible(darkEnabled);
        dark.setSelected(hit.kind()==Detector.Kind.DARK);
        dark.setEnabled(initial==Type.BROKEN);
        type.addActionListener(e->dark.setEnabled(type.getSelectedItem()==Type.BROKEN));
        x=number(0,image.getWidth());
        y=number(0,image.getHeight());
        w=number(4,image.getWidth());
        h=number(4,image.getHeight());
        angle=new JSpinner(new SpinnerNumberModel(0.,-180.,180.,.1));
        angle.setEditor(new JSpinner.NumberEditor(angle,"0.0#"));
        angle.setPreferredSize(new Dimension(100,30));
        for (var field:List.of(x,y,w,h,angle)) field.addChangeListener(e->{
            if (syncing) return;
            canvas.selection=new Rectangle((int)x.getValue(),(int)y.getValue(),(int)w.getValue(),(int)h.getValue());
            canvas.selectionAngle=(double)angle.getValue();
            updateInfo();
            canvas.repaint();
        });
        JPanel tools=stack(between(title(tr("ReviewPanel.manual_review")),flat(tr("ReviewPanel.reset"),()->{
                    type.setSelectedItem(initial);
                    dark.setSelected(hit.kind()==Detector.Kind.DARK);
                    reset(hit.box(),hit.boxAngle());
                })),type,dark,new JSeparator(),
                between(hint(tr("ReviewPanel.left_x_px")),x),between(hint(tr("ReviewPanel.top_y_px")),y),
                between(hint(tr("ReviewPanel.width_px")),w),between(hint(tr("ReviewPanel.height_px")),h),
                between(hint(tr("ReviewPanel.angle")),angle),info,
                between(flat(tr("ReviewPanel.expected_box"),()->reset(hit.expected(),0)),flat(tr("ReviewPanel.center"),canvas::centerSelection)),
                new JSeparator(),hint(tr("ReviewPanel.updates_review_template")),hint(tr("ReviewPanel.weight_1_0_threshold_0_95")));
        tools.setPreferredSize(new Dimension(228,tools.getPreferredSize().height));
        add(tools,BorderLayout.EAST);
        reset(hit.box(),hit.boxAngle());
    }

    private static JSpinner number(int min,int max) {
        var s=new JSpinner(new SpinnerNumberModel(min,min,max,1));
        s.setEditor(new JSpinner.NumberEditor(s,"0"));
        s.setPreferredSize(new Dimension(100,30));
        return s;
    }

    /**
     * 恢复给定框和角度，允许放弃尚未保存的手工调整。
     */
    private void reset(Rectangle box,double degrees) {
        canvas.selection=new Rectangle(box);
        canvas.selectionAngle=degrees;
        syncFields();
        canvas.centerSelection();
    }

    /**
     * 将画布变动映射到数字输入框。
     * 更新期间暂停反向监听，避免角度或尺寸反复舍入。
     */
    private void syncFields() {
        Rectangle box=canvas.selection;
        if (box!=null && box.width>=4 && box.height>=4) {
            syncing=true;
            try {
                x.setValue(box.x); y.setValue(box.y);
                w.setValue(box.width); h.setValue(box.height);
                angle.setValue(canvas.selectionAngle);
            } finally { syncing=false; }
        }
        updateInfo();
    }

    private void updateInfo() {
        Rectangle box=canvas.selection;
        boolean ok=box!=null && box.width>=4 && box.height>=4 && TemplateCrop.fits(canvas.image,box,canvas.selectionAngle);
        info.setForeground(ok?MUTED:RED);
        info.setText(ok?String.format(tr("ReviewPanel.center_1f_1f"),box.getCenterX(),box.getCenterY()):tr("ReviewPanel.select_at_least_4_4_px_inside_ima"));
    }

    /**
     * 保存前提交尚未失焦的输入框，确保最后键入的数值生效。
     */
    void commitFields() throws ParseException {
        for (var field:List.of(x,y,w,h,angle)) {
            // 未编辑时保留检测角度的完整精度，避免显示两位小数造成假修改。
            var text=((JSpinner.DefaultEditor)field.getEditor()).getTextField();
            if (!text.getText().equals(text.getFormatter().valueToString(field.getValue()))) field.commitEdit();
        }
    }

    /**
     * 在写模板前检查该索引仍指向打开时的晶粒。
     * 保存复查样本后生成新结果，让统计与导出采用同一份修正。
     */
    Detector.Result save(Library library,Path file,Detector.Result result,int index) throws IOException,ParseException {
        return save(library,file,result,index,false);
    }

    Detector.Result save(Library library,Path file,Detector.Result result,int index,boolean sampled) throws IOException,ParseException {
        if (result.hits().get(index)!=hit) throw new IOException(tr("ReviewPanel.result_changed_reopen_review"));
        commitFields();
        if (canvas.selection==null) throw new IOException(tr("ReviewPanel.select_a_die"));
        var sample=library.addReview((Type)type.getSelectedItem(),file,canvas.image,hit.expected(),
                canvas.selection,canvas.selectionAngle);
        return result.reviewed(index,sample,dark.isSelected(),sampled);
    }

    /** 不允许通过“确认无误”静默丢弃编辑，修改后需走原有保存流程。 */
    Detector.Result confirm(Detector.Result result,int index,boolean sampled) throws ParseException {
        commitFields();
        if (result.hits().get(index)!=hit || type.getSelectedItem()!=initial ||
                dark.isSelected()!=(hit.kind()==Detector.Kind.DARK) ||
                !hit.box().equals(canvas.selection) || hit.boxAngle()!=canvas.selectionAngle)
            throw new IllegalArgumentException(tr("Audit.edited"));
        return result.confirmed(index,sampled);
    }

    /**
     * 打开当前图的指定标注，提交成功后刷新相关视图。
     */
    static void open(Workbench app,int index) {
        open(app,index,false);
    }

    static void open(Workbench app,int index,boolean sampled) {
        var file=app.current;
        var result=app.results.get(file);
        var settings=app.library.settings;
        var panel=new ReviewPanel(app.view.image,result.hits().get(index),
                settings.algorithm()==Library.Algorithm.HMT?settings.tolerance():settings.shape().tolerance(),result.darkEnabled());
        String title=sampled?tr("Audit.sample")+"  ·  ":tr("ReviewPanel.review");
        var dialog=new JDialog(SwingUtilities.getWindowAncestor(app),title+file.getFileName()+"  ·  #"+(index+1),
                Dialog.ModalityType.APPLICATION_MODAL);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        var root=panel(new BorderLayout(0,12),PAPER);
        root.setBorder(pad(14,16));
        root.add(panel);
        JButton save=primary(tr("ReviewPanel.save_review"),()->{
            try {
                var updated=panel.save(app.library,file,result,index,sampled);
                app.results.put(file,updated);
                app.templates.groupsChanged();
                app.refresh();
                app.status(tr("ReviewPanel.reviewed_die")+(index+1)+tr("ReviewPanel.template_saved_for_next_run"));
                dialog.dispose();
            } catch (IOException | IllegalArgumentException | ParseException ex) {
                JOptionPane.showMessageDialog(dialog,ex.getMessage(),tr("ReviewPanel.save_failed"),JOptionPane.WARNING_MESSAGE);
            }
        });
        JButton confirm=button(tr("Audit.correct"),()->{
            try {
                app.results.put(file,panel.confirm(result,index,sampled));
                app.refresh();
                app.status(String.format(tr("Audit.confirmed"),index+1));
                dialog.dispose();
            } catch (IllegalArgumentException | ParseException ex) {
                JOptionPane.showMessageDialog(dialog,ex.getMessage(),tr("ReviewPanel.manual_review"),JOptionPane.WARNING_MESSAGE);
            }
        });
        confirm.setToolTipText(tr("Audit.no_template"));
        confirm.setVisible(index<result.automaticCount() && !result.reviews().containsKey(index));
        var actions=row(button(tr("LayoutEditor.cancel"),dialog::dispose),confirm,save);
        root.add(between(hint(tr("ReviewPanel.drag_to_move_resize_at_edges_rota")),actions),BorderLayout.SOUTH);
        root.registerKeyboardAction(e->dialog.dispose(),KeyStroke.getKeyStroke("ESCAPE"),WHEN_IN_FOCUSED_WINDOW);
        dialog.setContentPane(root);
        dialog.pack();
        dialog.setLocationRelativeTo(app);
        SwingUtilities.invokeLater(panel.canvas::centerSelection);
        dialog.setVisible(true);
    }
}
