package com.melon.wafer_detect.ui;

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

final class ReviewPanel extends JPanel {
    final ImageView canvas=new ImageView();
    final JComboBox<Type> type=new JComboBox<>(Type.values());
    private final JSpinner x,y,w,h,angle;
    private final Detector.Hit hit;
    private final JLabel info=hint(" ");
    private boolean syncing;

    ReviewPanel(BufferedImage image,Detector.Hit hit,double tolerance) {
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
                    case NORMAL -> "正常";
                    case BACKGROUND -> "缺晶";
                    case BROKEN -> "断裂";
                    case ROTATED -> "旋转";
                    case SHIFTED -> "移位";
                };
                return super.getListCellRendererComponent(list,text,index,selected,focus);
            }
        });
        Type initial=hit.reviewedAs()!=null?hit.reviewedAs():switch(hit.kind()) {
            case NORMAL -> Type.NORMAL;
            case MISSING -> Type.BACKGROUND;
            case BROKEN -> Type.BROKEN;
            case MOVED -> !hit.votes().isEmpty() && (hit.votes().get(0).type()==Type.ROTATED
                    || hit.votes().get(0).type()==Type.SHIFTED) ? hit.votes().get(0).type()
                    : Math.abs(hit.angle())>tolerance?Type.ROTATED:Type.SHIFTED;
        };
        type.setSelectedItem(initial);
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
        JPanel tools=stack(between(title("人工复查"),flat("重置",()->{
                    type.setSelectedItem(initial);
                    reset(hit.box(),hit.boxAngle());
                })),type,new JSeparator(),
                between(hint("左上角 X  / px"),x),between(hint("左上角 Y  / px"),y),
                between(hint("宽度  / px"),w),between(hint("高度  / px"),h),
                between(hint("角度  / °"),angle),info,
                between(flat("回到预期框",()->reset(hit.expected(),0)),flat("居中放大",canvas::centerSelection)),
                new JSeparator(),hint("保存时同步更新复查模板"),hint("初始权重 1.0   ·   匹配阈值 0.95"));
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

    private void reset(Rectangle box,double degrees) {
        canvas.selection=new Rectangle(box);
        canvas.selectionAngle=degrees;
        syncFields();
        canvas.centerSelection();
    }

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
        info.setText(ok?String.format("中心  (%.1f, %.1f)",box.getCenterX(),box.getCenterY()):"请在原图内框选至少 4 × 4 px");
    }

    void commitFields() throws ParseException {
        for (var field:List.of(x,y,w,h,angle)) field.commitEdit();
    }

    Detector.Result save(Library library,Path file,Detector.Result result,int index) throws IOException,ParseException {
        if (result.hits().get(index)!=hit) throw new IOException("当前检测结果已更改，请重新打开复查");
        commitFields();
        if (canvas.selection==null) throw new IOException("请框选晶粒");
        var sample=library.addReview((Type)type.getSelectedItem(),file,canvas.image,hit.expected(),
                canvas.selection,canvas.selectionAngle);
        return result.reviewed(index,sample);
    }

    static void open(Workbench app,int index) {
        var file=app.current;
        var result=app.results.get(file);
        var settings=app.library.settings;
        var panel=new ReviewPanel(app.view.image,result.hits().get(index),
                settings.algorithm()==Library.Algorithm.HMT?settings.tolerance():settings.shape().tolerance());
        var dialog=new JDialog(SwingUtilities.getWindowAncestor(app),"复查晶粒  ·  "+file.getFileName()+"  ·  #"+(index+1),
                Dialog.ModalityType.APPLICATION_MODAL);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        var root=panel(new BorderLayout(0,12),PAPER);
        root.setBorder(pad(14,16));
        root.add(panel);
        JButton save=primary("保存复查与模板",()->{
            try {
                var updated=panel.save(app.library,file,result,index);
                app.results.put(file,updated);
                app.templates.groupsChanged();
                app.refresh();
                app.status("已复查第 "+(index+1)+" 颗晶粒，模板已保存，重新检测时参与匹配");
                dialog.dispose();
            } catch (IOException | IllegalArgumentException | ParseException ex) {
                JOptionPane.showMessageDialog(dialog,ex.getMessage(),"保存失败",JOptionPane.WARNING_MESSAGE);
            }
        });
        root.add(between(hint("拖框移动   ·   拖边角缩放   ·   顶部圆点旋转   ·   右键平移"),
                row(button("取消",dialog::dispose),save)),BorderLayout.SOUTH);
        root.registerKeyboardAction(e->dialog.dispose(),KeyStroke.getKeyStroke("ESCAPE"),WHEN_IN_FOCUSED_WINDOW);
        dialog.setContentPane(root);
        dialog.pack();
        dialog.setLocationRelativeTo(app);
        SwingUtilities.invokeLater(panel.canvas::centerSelection);
        dialog.setVisible(true);
    }
}
