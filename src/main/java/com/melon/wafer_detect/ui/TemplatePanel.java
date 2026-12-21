package com.melon.wafer_detect.ui;

import com.melon.wafer_detect.model.Library;
import com.melon.wafer_detect.model.Library.Group;
import com.melon.wafer_detect.model.Library.Template;

import javax.swing.*;
import java.awt.*;
import java.io.IOException;
import java.util.*;
import java.util.List;

import static com.melon.wafer_detect.ui.Ui.*;

final class TemplatePanel extends JPanel {
    private final Workbench app;
    private final ImageView view;
    private final Library lib;
    private final GroupPanel groups;
    private final JTabbedPane tabs=new JTabbedPane();
    private final JPanel tuning=panel(new BorderLayout(),PAPER);
    private final Map<String,JSpinner> thresholds=new HashMap<>();
    private final JSpinner radius,offset,tolerance,range,step;
    private final JComboBox<String> kind=new JComboBox<>(new String[]{"HMT  正常晶粒","背景模板  ·  缺晶"});
    private final JTextField name=new JTextField();
    private final JSpinner threshold=decimal(.95,.01,1,.01);
    private final JLabel size=hint("请在原图上拖动框选"), preview=hint("选区预览");
    private final JButton capture=primary("保存模板",this::capture);
    private final JButton trial;

    TemplatePanel(Workbench workbench) {
        super(new BorderLayout());
        app=workbench;
        lib=app.library;
        view=app.view;
        groups=new GroupPanel(app);
        trial=primary("试检当前图",app::tryCurrent);
        setPreferredSize(new Dimension(354,440));
        setBackground(PAPER);
        var s=lib.settings;
        radius=integer(s.radius());
        offset=integer(s.offset());
        tolerance=decimal(s.tolerance(),0,180,.1);
        range=decimal(s.range(),0,180,.1);
        step=decimal(s.step(),.01,180,.1);
        name.putClientProperty("JTextField.placeholderText","模板名称（可选）");
        name.setPreferredSize(new Dimension(180,34));
        preview.setHorizontalAlignment(JLabel.CENTER);
        preview.setOpaque(true);
        preview.setBackground(BG);
        preview.setPreferredSize(new Dimension(240,128));
        JPanel create=stack(title("从原图截取"),kind,name,between(hint("初始阈值"),threshold),
                preview,size,capture,hint("先截取单颗正常晶粒，再标定整组。"));
        tabs.addTab("常用参数",tuning);
        tabs.addTab("截取模板",wrap(create));
        tabs.addTab("晶粒组",wrap(groups));
        tabs.addChangeListener(e->{ view.selection=null; selectionChanged(); view.repaint(); });
        add(tabs);
        JPanel actions=panel(new GridLayout(1,2,10,0),PAPER);
        actions.setBorder(pad(12,14));
        actions.add(button("保存参数",this::apply));
        actions.add(trial);
        add(actions,BorderLayout.SOUTH);
        rebuild();
        if (lib.templates.isEmpty()) tabs.setSelectedIndex(1);
    }

    private JScrollPane wrap(JPanel content) {
        content.setBorder(pad(14,14));
        JPanel p=panel(new BorderLayout(),PAPER);
        p.add(content,BorderLayout.NORTH);
        return scroll(p);
    }

    private static JSpinner integer(int value) {
        var f=new JSpinner(new SpinnerNumberModel(value,0,1000,1));
        f.setPreferredSize(new Dimension(86,30));
        return f;
    }

    private static JSpinner decimal(double value,double min,double max,double step) {
        var f=new JSpinner(new SpinnerNumberModel(value,min,max,step));
        f.setEditor(new JSpinner.NumberEditor(f,step==.01?"0.00":"0.0#"));
        f.setPreferredSize(new Dimension(86,30));
        return f;
    }

    private void rebuild() {
        var rows=new ArrayList<Component>();
        rows.add(between(title("匹配阈值"),flat("＋ 截取",()->tabs.setSelectedIndex(1))));
        if (lib.templates.isEmpty()) rows.add(hint("请先截取正常晶粒与背景。"));
        for (Template t:lib.templates) {
            rows.add(thresholdRow(t.id(),t.background()?"背景":"HMT",t.name(),t.image(),
                    t.threshold(),.01,()->delete(t)));
        }
        for (Group g:lib.groups) {
            rows.add(thresholdRow(g.id(),"组",g.name(),g.image(),g.threshold(),.35,null));
        }
        rows.add(new JSeparator());
        rows.add(title("位置与角度"));
        rows.add(between(hint("单轴偏移容差  / px"),offset));
        rows.add(between(hint("旋转容差  / °"),tolerance));
        rows.add(between(hint("搜索半径  / px"),radius));
        rows.add(between(hint("旋转范围  / ±°"),range));
        rows.add(between(hint("角度步长  / °"),step));
        rows.add(hint("修改后保存或直接试检，将重置旧结果。"));
        tuning.removeAll();
        tuning.add(wrap(stack(rows.toArray(Component[]::new))));
        tuning.revalidate();
        tuning.repaint();
        groups.reload();
    }

    private JPanel thresholdRow(String id,String type,String text,Image image,double value,double min,Runnable remove) {
        JSpinner f=thresholds.computeIfAbsent(id,k->decimal(value,min,1,.01));
        JLabel item=label(text.startsWith(type)?text:type+"   "+text,13,INK,false);
        item.setToolTipText(text+"   "+image.getWidth(null)+" × "+image.getHeight(null)+" px");
        double s=Math.min(42./image.getWidth(null),30./image.getHeight(null));
        item.setIcon(new ImageIcon(image.getScaledInstance(Math.max(1,(int)(s*image.getWidth(null))),
                Math.max(1,(int)(s*image.getHeight(null))),Image.SCALE_SMOOTH)));
        item.setIconTextGap(8);
        JButton action=flat(remove==null?"管理":"删除",remove==null?()->groups.select(id):remove);
        if (remove!=null) action.setForeground(RED);
        return between(item,row(f,action));
    }

    private double score(String id) { return ((Number)thresholds.get(id).getValue()).doubleValue(); }

    boolean apply() {
        var oldTemplates=new ArrayList<>(lib.templates);
        var oldGroups=new ArrayList<>(lib.groups);
        var previous=lib.settings;
        try {
            for (var f:thresholds.values()) f.commitEdit();
            for (var f:List.of(radius,offset,tolerance,range,step)) f.commitEdit();
            lib.settings=new Library.Settings((int)radius.getValue(),(int)offset.getValue(),
                    (double)tolerance.getValue(),(double)range.getValue(),(double)step.getValue());
            lib.templates.replaceAll(t->t.threshold()==score(t.id())?t:new Template(t.id(),t.name(),t.background(),
                    score(t.id()),t.source(),t.crop(),t.image(),t.sites()));
            lib.groups.replaceAll(g->g.threshold()==score(g.id())?g:new Group(g.id(),g.name(),g.hmtId(),
                    g.image(),g.slots(),score(g.id())));
            if (previous.equals(lib.settings) && oldTemplates.equals(lib.templates) && oldGroups.equals(lib.groups))
                return true;
            lib.save();
        } catch(Exception ex) {
            lib.settings=previous;
            lib.templates.clear(); lib.templates.addAll(oldTemplates);
            lib.groups.clear(); lib.groups.addAll(oldGroups);
            app.error("请检查参数，"+ex.getMessage());
            return false;
        }
        groups.reload();
        app.invalidateResults();
        app.status("参数已保存，请重新检测");
        return true;
    }

    void newHmt() { tabs.setSelectedIndex(1); kind.setSelectedIndex(0); }
    void newBackground() { tabs.setSelectedIndex(1); kind.setSelectedIndex(1); }
    void showGroups() { tabs.setSelectedIndex(2); }
    void groupsChanged() {
        thresholds.keySet().removeIf(id->lib.templates.stream().noneMatch(t->t.id().equals(id))
                && lib.groups.stream().noneMatch(g->g.id().equals(id)));
        rebuild();
    }

    void selectionChanged() {
        groups.changed();
        trial.setEnabled(view.image!=null);
        Rectangle r=view.selection;
        boolean valid=r!=null && r.width>=4 && r.height>=4 && view.image!=null;
        capture.setEnabled(valid);
        if (app.page!=1 || tabs.getSelectedIndex()!=1) return;
        size.setText(valid?"("+r.x+", "+r.y+")    "+r.width+" × "+r.height+" px":"请在原图上拖动框选");
        preview.setText(valid?"":"选区预览");
        if (!valid) { preview.setIcon(null); return; }
        double s=Math.min(280./r.width,118./r.height);
        Image img=view.image.getSubimage(r.x,r.y,r.width,r.height);
        preview.setIcon(new ImageIcon(img.getScaledInstance(Math.max(1,(int)(r.width*s)),
                Math.max(1,(int)(r.height*s)),Image.SCALE_FAST)));
    }

    private void capture() {
        boolean background=kind.getSelectedIndex()==1;
        String text=name.getText().strip();
        var used=new HashSet<String>();
        lib.templates.forEach(t->used.add(t.name()));
        for (int i=1;text.isEmpty();i++) {
            String key=(background?"背景":"HMT")+"-"+i;
            if (!used.contains(key)) text=key;
        }
        if (used.contains(text)) { app.error("请使用不同的模板名"); return; }
        try {
            threshold.commitEdit();
            lib.add(text,background,((Number)threshold.getValue()).doubleValue(),app.current,view.image,view.selection);
            view.selection=null;
            name.setText("");
            rebuild();
            app.invalidateResults();
            tabs.setSelectedIndex(background?0:2);
            view.repaint();
        } catch (Exception e) { app.error(e.getMessage()); }
    }

    private void delete(Template t) {
        Template current=lib.templates.stream().filter(v->v.id().equals(t.id())).findFirst().orElseThrow();
        if (JOptionPane.showConfirmDialog(this,"删除模板 “"+t.name()+"”？","确认删除",
                JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION) return;
        try { lib.remove(current); groupsChanged(); app.invalidateResults(); }
        catch(IOException ex) { app.error(ex.getMessage()); }
    }
}
