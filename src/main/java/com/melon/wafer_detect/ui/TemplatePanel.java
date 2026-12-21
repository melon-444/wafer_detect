package com.melon.wafer_detect.ui;
import com.melon.wafer_detect.model.Library;

import javax.swing.*;
import java.awt.*;
import java.io.IOException;
import java.util.List;

import static com.melon.wafer_detect.ui.Ui.*;

final class TemplatePanel extends JPanel {
    private final Workbench app;
    private final ImageView view;
    private final Library lib;
    private final GroupPanel groupPanel;
    private final JTabbedPane tabs = new JTabbedPane();
    private final JComboBox<String> kind = new JComboBox<>(new String[]{"HMT  正常晶粒","背景模板  ·  缺晶"});
    private final JTextField name = new JTextField();
    private final JSpinner threshold = new JSpinner(new SpinnerNumberModel(.95,.01,1.,.01));
    private final JLabel size = hint("请在原图上拖动框选");
    private final JLabel preview = previewBox(), saved = previewBox(), source = hint("未添加模板");
    private final JComboBox<Library.Template> choice = new JComboBox<>();
    private final DefaultListModel<String> model = new DefaultListModel<>();
    private final JList<String> regions = new JList<>(model);
    private final JButton save = primary("保存模板",this::capture);
    private final JButton add = button("添加单点",() -> modify(true));
    private final JButton array = primary("生成晶粒阵列",this::array);
    private final JLabel regionInfo = hint("");

    TemplatePanel(Workbench workbench) {
        super(new BorderLayout());
        app=workbench;
        lib=app.library;
        view=app.view;
        groupPanel=new GroupPanel(app);
        setPreferredSize(new Dimension(344,440));
        setBackground(PAPER);
        name.putClientProperty("JTextField.placeholderText","输入模板名称");
        name.setPreferredSize(new Dimension(180,34));
        threshold.setEditor(new JSpinner.NumberEditor(threshold,"0.00"));
        JPanel create=stack(title("从原图截取"),kind,name,between(hint("匹配阈值"),threshold),
                preview,size,save,hint("保存 HMT 后，可在「晶粒组」标定一组。"));
        JButton remove = button("删除模板",this::delete);
        remove.setForeground(RED);
        choice.addActionListener(e->showTemplate());
        choice.setPreferredSize(new Dimension(240,32));
        regions.setFixedCellHeight(26);
        regions.setFont(BASE.deriveFont(12f));
        var regionList=scroll(regions);
        regionList.setPreferredSize(new Dimension(200,76));
        JPanel manage=stack(choice,saved,source,between(button("修改阈值",this::editThreshold),remove),
                new JSeparator(),title("固定点位  ·  组检测启用时忽略"),
                hint("框选中心添加单点，或用原始框生成阵列。"),array,regionInfo,regionList,
                between(add,button("移除选中点",() -> modify(false))));
        tabs.addTab("截取",wrap(create));
        tabs.addTab("晶粒组",wrap(groupPanel));
        tabs.addTab("模板库",wrap(manage));
        tabs.addTab("参数",wrap(parameters()));
        tabs.addChangeListener(e->{ view.selection=null; showTemplate(); selectionChanged(); });
        add(tabs);
        reload();
    }

    private JScrollPane wrap(JPanel content) {
        content.setBorder(pad(14,14));
        JPanel p=panel(new BorderLayout(),PAPER);
        p.add(content,BorderLayout.NORTH);
        return scroll(p);
    }

    private JLabel previewBox() {
        JLabel p=hint("选区预览");
        p.setHorizontalAlignment(JLabel.CENTER);
        p.setOpaque(true);
        p.setBackground(BG);
        p.setPreferredSize(new Dimension(235,108));
        return p;
    }

    private void picture(JLabel label, Image img) {
        label.setText(img==null?"暂无预览":"");
        if (img==null) { label.setIcon(null); return; }
        double scale=Math.min(236./img.getWidth(null),100./img.getHeight(null));
        label.setIcon(new ImageIcon(img.getScaledInstance(Math.max(1,(int)(img.getWidth(null)*scale)),
                Math.max(1,(int)(img.getHeight(null)*scale)),Image.SCALE_FAST)));
    }

    void newHmt() { tabs.setSelectedIndex(0); kind.setSelectedIndex(0); }
    void newBackground() { tabs.setSelectedIndex(0); kind.setSelectedIndex(1); }

    void selectionChanged() {
        groupPanel.changed();
        Rectangle r=view.selection;
        boolean valid=r!=null && r.width>=4 && r.height>=4 && view.image!=null;
        save.setEnabled(valid);
        add.setEnabled(valid && array.isEnabled());
        view.sites=app.page==1 && tabs.getSelectedIndex()==2 && choice.getSelectedItem() instanceof Library.Template t
                ? t.sites() : List.of();
        if (app.page!=1) return;
        size.setText(valid?format(r):"请在原图上拖动框选");
        picture(preview,valid?view.image.getSubimage(r.x,r.y,r.width,r.height):null);
    }

    private String format(Rectangle r) {
        return "("+r.x+", "+r.y+")    "+r.width+" × "+r.height+" px";
    }

    private void reload() {
        groupPanel.reload();
        choice.setModel(new DefaultComboBoxModel<>(lib.templates.toArray(Library.Template[]::new)));
        if (!lib.templates.isEmpty()) choice.setSelectedIndex(lib.templates.size()-1);
        showTemplate();
    }

    private void showTemplate() {
        model.clear();
        var t=(Library.Template)choice.getSelectedItem();
        picture(saved,t==null?null:t.image());
        source.setText(t==null?"未添加模板":"阈值 "+t.threshold()+"    "+format(t.crop()));
        source.setToolTipText(t==null?null:t.source().toString());
        if (t!=null) t.sites().forEach(r->model.addElement(format(r)));
        array.setEnabled(t!=null && !t.background());
        regionInfo.setText(t!=null && t.background()?"背景模板自动用于全部晶粒":"共 "+model.size()+" 个位置，绿色框显示");
        selectionChanged();
        view.repaint();
    }

    private void capture() {
        String text=name.getText().strip();
        if (text.isEmpty()) text=(kind.getSelectedIndex()==0?"HMT":"背景")+"-"+(lib.templates.size()+1);
        String key=text;
        if (lib.templates.stream().anyMatch(t->t.name().equals(key))) { app.error("请使用不同的模板名"); return; }
        try {
            threshold.commitEdit();
            lib.add(text,kind.getSelectedIndex()==1,((Number)threshold.getValue()).doubleValue(),
                    app.current,view.image,view.selection);
            view.selection=null;
            name.setText("");
            reload();
            app.invalidateResults();
            tabs.setSelectedIndex(kind.getSelectedIndex()==0?1:2);
        } catch (Exception e) { app.error(e.getMessage()); }
    }

    private void editThreshold() {
        int index=choice.getSelectedIndex();
        if (index<0) return;
        var t=lib.templates.get(index);
        var value=new JSpinner(new SpinnerNumberModel(t.threshold(),.01,1.,.01));
        value.setEditor(new JSpinner.NumberEditor(value,"0.00"));
        if (JOptionPane.showConfirmDialog(this,value,"修改匹配阈值",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION) return;
        try {
            value.commitEdit();
            lib.templates.set(index,new Library.Template(t.id(),t.name(),t.background(),
                    ((Number)value.getValue()).doubleValue(),t.source(),t.crop(),t.image(),t.sites()));
            lib.save();
            reload();
            choice.setSelectedIndex(index);
            app.invalidateResults();
        } catch(Exception ex) { lib.templates.set(index,t); app.error(ex.getMessage()); }
    }

    private void delete() {
        var t=(Library.Template)choice.getSelectedItem();
        if (t==null || JOptionPane.showConfirmDialog(this,"删除模板 “"+t.name()+"” 及其晶粒位置？",
                "确认删除",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION) return;
        try { lib.remove(t); reload(); app.invalidateResults(); }
        catch (IOException ex) { app.error(ex.getMessage()); }
    }

    private void modify(boolean adding) {
        var t=(Library.Template)choice.getSelectedItem();
        if (t==null) return;
        var before=List.copyOf(t.sites());
        if (adding) {
            Rectangle r=new Rectangle(t.crop());
            r.setLocation(view.selection.x+(view.selection.width-r.width)/2,view.selection.y+(view.selection.height-r.height)/2);
            if (!inside(r) || duplicate(t,r) || t.sites().contains(r)) { app.error("位置重复或超出图像"); return; }
            t.sites().add(new Rectangle(r));
        } else {
            if (regions.getSelectedIndex()<0) { app.error("请选择要移除的晶粒位置"); return; }
            t.sites().remove(regions.getSelectedIndex());
        }
        try {
            lib.save();
            view.selection=null;
            showTemplate();
            app.invalidateResults();
        } catch (IOException ex) {
            t.sites().clear();
            t.sites().addAll(before);
            app.error(ex.getMessage());
        }
    }

    private boolean inside(Rectangle r) {
        return new Rectangle(view.image.getWidth(),view.image.getHeight()).contains(r);
    }

    private boolean duplicate(Library.Template t, Rectangle r) {
        return lib.templates.stream().filter(other->other!=t).anyMatch(other->other.sites().contains(r));
    }

    private JSpinner number(int initial,int min,int max) {
        JSpinner field=new JSpinner(new SpinnerNumberModel(initial,min,max,1));
        field.setPreferredSize(new Dimension(112,32));
        return field;
    }
    private JSpinner degrees(double initial) {
        JSpinner field=new JSpinner(new SpinnerNumberModel(initial,0.,180.,.1));
        field.setPreferredSize(new Dimension(112,32));
        return field;
    }

    private void array() {
        var t=(Library.Template)choice.getSelectedItem();
        if (view.image==null || t==null || t.background()) { app.error("请打开原图并选择正常模板"); return; }
        var rows=number(1,1,10000);
        var cols=number(1,1,10000);
        var dx=number(t.crop().width,1,100000);
        var dy=number(t.crop().height,1,100000);
        JPanel form=stack(hint("从模板原始坐标向右、向下排列，将替换当前模板的全部位置。"),
                between(title("行数"),rows),between(title("列数"),cols),
                between(title("X 间距 / px"),dx),between(title("Y 间距 / px"),dy));
        if (JOptionPane.showConfirmDialog(this,form,"生成晶粒阵列",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION) return;
        var old=List.copyOf(t.sites());
        try {
            for(var f:List.of(rows,cols,dx,dy)) f.commitEdit();
            int nr=(int)rows.getValue(),nc=(int)cols.getValue();
            if ((long)nr*nc>200000) { app.error("单个阵列最多 20 万个位置"); return; }
            var generated=new java.util.ArrayList<Rectangle>();
            for(int i=0;i<nr;i++) for(int j=0;j<nc;j++) {
                Rectangle r=new Rectangle(t.crop());
                r.translate(j*(int)dx.getValue(),i*(int)dy.getValue());
                if (!inside(r) || duplicate(t,r)) { app.error("阵列超出图像或与其他模板位置重复"); return; }
                generated.add(r);
            }
            t.sites().clear();
            t.sites().addAll(generated);
            lib.save();
            view.selection=null;
            showTemplate();
            app.invalidateResults();
        } catch(Exception ex) {
            t.sites().clear(); t.sites().addAll(old);
            app.error(ex.getMessage());
        }
    }

    private JPanel parameters() {
        var settings=lib.settings;
        var radius=number(settings.radius(),0,1000);
        var offset=number(settings.offset(),0,1000);
        var tolerance=degrees(settings.tolerance());
        var range=degrees(settings.range());
        var step=degrees(settings.step());
        return stack(title("位置与旋转"),between(hint("搜索半径 / px"),radius),
                between(hint("单轴容差 / px"),offset),between(hint("角度容差 / °"),tolerance),
                between(hint("旋转范围 ± °"),range),between(hint("角度步长 / °"),step),
                hint("搜索半径建议小于晶粒间距的一半。"),
                primary("应用参数",()->{
                    var previous=lib.settings;
                    try {
                        for (var f:List.of(radius,offset,tolerance,range,step)) f.commitEdit();
                        lib.settings=new Library.Settings((int)radius.getValue(),(int)offset.getValue(),
                                (double)tolerance.getValue(),(double)range.getValue(),(double)step.getValue());
                        lib.save();
                        app.invalidateResults();
                    } catch(Exception ex) { lib.settings=previous; app.error(ex.getMessage()); }
                }));
    }
}
