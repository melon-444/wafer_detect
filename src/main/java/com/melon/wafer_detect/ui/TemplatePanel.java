package com.melon.wafer_detect.ui;

import com.melon.wafer_detect.model.Library;
import com.melon.wafer_detect.model.Library.Group;
import com.melon.wafer_detect.model.Library.Template;
import com.melon.wafer_detect.model.Library.Type;
import com.melon.wafer_detect.model.Library.Algorithm;
import com.melon.wafer_detect.model.TemplateCrop;

import javax.swing.*;
import java.awt.*;
import java.io.IOException;
import java.nio.file.Files;
import java.util.*;
import java.util.List;

import static com.melon.wafer_detect.ui.Ui.*;

final class TemplatePanel extends JPanel {
    private final Workbench app;
    private final ImageView view;
    private final Library lib;
    private final GroupPanel groups;
    private final JTabbedPane tabs=new JTabbedPane();
    private final JComboBox<Algorithm> algorithm=new JComboBox<>(Algorithm.values());
    private final ShapePanel shape;
    private final PositionPanel positions;
    private final JPanel tuning=panel(new BorderLayout(),PAPER);
    private final Map<String,JSpinner> thresholds=new HashMap<>();
    private final Map<String,JSpinner> weights=new HashMap<>();
    private final Map<String,JSpinner> priorities=new HashMap<>();
    private final JSpinner radius,offset,tolerance,range,step,overrideMargin;
    private final JComboBox<Type> kind=new JComboBox<>(Type.values());
    private final JTextField name=new JTextField();
    private final JSpinner threshold=decimal(.95,.01,1,.01);
    private final JSpinner weight=weightField(1), angle=decimal(0,-180,180,.1);
    private final JSpinner priority=priorityField(Type.NORMAL.defaultPriority);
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
        setPreferredSize(new Dimension(432,440));
        setBackground(PAPER);
        JButton folder=flat("打开模板目录",this::openFolder);
        icon(folder,"folder");
        folder.setToolTipText(lib.directory().toString());
        shape=new ShapePanel(lib);
        algorithm.setSelectedItem(lib.settings.algorithm());
        var header=panel(new BorderLayout(),PAPER);
        header.add(heading("模板库",folder),BorderLayout.NORTH);
        positions=new PositionPanel(app);
        var options=stack(profileSelector(),between(title("检测算法"),algorithm),positions);
        options.setBorder(pad(8,12));
        header.add(options);
        add(header,BorderLayout.NORTH);
        var s=lib.settings;
        radius=integer(s.radius());
        offset=integer(s.offset());
        tolerance=decimal(s.tolerance(),0,180,.1);
        range=decimal(s.range(),0,180,.1);
        step=decimal(s.step(),.01,180,.1);
        overrideMargin=decimal(s.overrideMargin(),0,1,.01);
        overrideMargin.setToolTipText("高优先级模板的得分至少要比其他达标类型的最高分高出这个值");
        kind.addActionListener(e->priority.setValue(((Type)kind.getSelectedItem()).defaultPriority));
        name.putClientProperty("JTextField.placeholderText","模板名称（可选）");
        name.setPreferredSize(new Dimension(180,34));
        preview.setHorizontalAlignment(JLabel.CENTER);
        preview.setOpaque(true);
        preview.setBackground(BG);
        preview.setPreferredSize(new Dimension(240,128));
        angle.addChangeListener(e->{
            view.selectionAngle=(double)angle.getValue();
            updatePreview();
            view.repaint();
        });
        view.rotateTo=value->angle.setValue(value);
        JPanel create=stack(title("从原图截取"),kind,name,
                between(hint("匹配阈值"),threshold),between(hint("匹配权重"),weight),
                between(hint("优先级  / 1–9，数值越大越优先"),priority),
                between(hint("选框角度  / °"),row(flat("归零",()->angle.setValue(0.0)),angle)),
                hint("拖动框顶圆点旋转，逆时针为正。"),preview,size,capture,
                hint("仅正常 HMT 用于标定晶粒组。"));
        tabs.addTab("常用参数",tuning);
        tabs.addTab("截取模板",wrap(create));
        tabs.addTab("晶粒组",wrap(groups));
        tabs.addTab("几何参数",scroll(shape));
        groups.bindGeometry(shape);
        tabs.addChangeListener(e->{
            view.selection=null;
            view.rotatable=tabs.getSelectedIndex()==1;
            selectionChanged();
            view.repaint();
        });
        add(tabs);
        JPanel actions=panel(new GridLayout(1,2,10,0),PAPER);
        actions.setBorder(pad(12,14));
        actions.add(button("保存参数",this::apply));
        actions.add(trial);
        add(actions,BorderLayout.SOUTH);
        rebuild();
        if (lib.templates.isEmpty()) tabs.setSelectedIndex(1);
        displayAlgorithm();
        algorithm.addActionListener(e->{
            if (algorithm.getSelectedItem()==lib.settings.algorithm()) return;
            if (!apply()) { algorithm.setSelectedItem(lib.settings.algorithm()); return; }
            displayAlgorithm();
            app.showPage(1);
        });
    }

    private void displayAlgorithm() {
        boolean hmt=lib.settings.algorithm()==Algorithm.HMT;
        if (!hmt) shape.display(lib.settings.algorithm());
        tabs.setEnabledAt(3,!hmt);
        tabs.setTitleAt(0,hmt?"常用参数":"模板阈值");
        if (!hmt) tabs.setSelectedIndex(3);
        else if (tabs.getSelectedIndex()==3) tabs.setSelectedIndex(lib.templates.isEmpty()?1:0);
        groups.displayMode(hmt);
        view.selection=null;
        view.rotatable=tabs.getSelectedIndex()==1;
        selectionChanged();
    }

    private JPanel profileSelector() {
        var store=app.store;
        if (store==null) return row(hint(lib.directory().getFileName().toString()));
        var list=new JComboBox<String>();
        try { for (String n:store.names()) list.addItem(n); }
        catch (IOException ex) { app.error(ex.getMessage()); }
        list.setSelectedItem(store.active());
        list.setToolTipText("当前激活的模板库，切换后清空原检测结果");
        list.addActionListener(e->{
            String name=(String)list.getSelectedItem();
            if (store.active().equals(name)) return;
            try {
                if (apply()) { store.activate(name); app.reloadProfile(); return; }
            } catch (IOException | IllegalArgumentException ex) { app.error(ex.getMessage()); }
            list.setSelectedItem(store.active());
        });
        JButton delete=flat("删除",()->{
            if (JOptionPane.showConfirmDialog(this,"将当前库「"+store.active()+"」移至回收目录？\n当前检测结果将清空。",
                    "删除模板库",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION) return;
            try { store.deleteCurrent(); app.reloadProfile(); }
            catch (IOException | IllegalArgumentException ex) { app.error(ex.getMessage()); }
        });
        delete.setForeground(RED);
        delete.setEnabled(list.getItemCount()>1);
        return between(list,row(flat("新建",()->create(false)),flat("复制",()->create(true)),delete));
    }

    private void create(boolean copy) {
        String name=JOptionPane.showInputDialog(this,copy?"复制当前模板库为":"新建空白模板库",
                copy?app.store.active()+" 副本":"");
        if (name==null || !apply()) return;
        try { app.store.create(name.strip(),copy); app.reloadProfile(); }
        catch (IOException | IllegalArgumentException ex) { app.error(ex.getMessage()); }
    }

    private void openFolder() {
        try {
            Files.createDirectories(lib.directory());
            Desktop.getDesktop().open(lib.directory().toFile());
        } catch (IOException | UnsupportedOperationException | SecurityException | IllegalArgumentException ex) {
            app.error("无法打开模板目录\n"+lib.directory()+"\n"+ex.getMessage());
        }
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

    private static JSpinner weightField(double value) {
        var f=decimal(value,.01,999.99,.1);
        f.setToolTipText("达到阈值后，每个模板只投一次，按类别累加权重");
        return f;
    }

    private static JSpinner priorityField(int value) {
        var f=new JSpinner(new SpinnerNumberModel(value,1,9,1));
        f.setPreferredSize(new Dimension(56,30));
        f.setToolTipText("1–9，数值越大越优先。同类取最高分模板的优先级");
        return f;
    }

    private static JLabel column(String text,int width) {
        JLabel label=hint(text);
        label.setHorizontalAlignment(JLabel.CENTER);
        label.setPreferredSize(new Dimension(width,18));
        return label;
    }

    private void rebuild() {
        var rows=new ArrayList<Component>();
        rows.add(between(title("晶粒分类"),flat("＋ 截取模板",()->tabs.setSelectedIndex(1))));
        rows.add(between(hint("覆盖分差  / 全部晶粒模板"),overrideMargin));
        rows.add(hint("优先级越高越优先，领先不足时按总权重判定。"));
        rows.add(between(hint("模板"),row(column("阈值",76),column("匹配权重",80),column("优先级",56),column("",46))));
        if (lib.templates.isEmpty()) rows.add(hint("请先截取正常晶粒与背景。"));
        for (Template t:lib.templates) {
            weights.computeIfAbsent(t.id(),k->weightField(t.weight()));
            priorities.computeIfAbsent(t.id(),k->priorityField(t.priority()));
            rows.add(thresholdRow(t.id(),t.type().label,t.name(),t.image(),
                    t.threshold(),.01,()->delete(t)));
        }
        if (!lib.groups.isEmpty()) {
            rows.add(new JSeparator());
            rows.add(between(title("晶粒组定位"),row(column("阈值",86),column("",46))));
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
        item.setToolTipText(type+"   "+text+"   "+image.getWidth(null)+" × "+image.getHeight(null)+" px");
        item.setPreferredSize(new Dimension(92,30));
        double s=Math.min(42./image.getWidth(null),30./image.getHeight(null));
        item.setIcon(new ImageIcon(image.getScaledInstance(Math.max(1,(int)(s*image.getWidth(null))),
                Math.max(1,(int)(s*image.getHeight(null))),Image.SCALE_SMOOTH)));
        item.setIconTextGap(8);
        JButton action=flat(remove==null?"管理":"删除",remove==null?()->groups.select(id):remove);
        action.setMargin(new Insets(2,0,2,0));
        action.setPreferredSize(new Dimension(46,30));
        if (remove==null) return between(item,row(f,action));
        action.setForeground(RED);
        f.setPreferredSize(new Dimension(76,30));
        weights.get(id).setPreferredSize(new Dimension(80,30));
        return between(item,row(f,weights.get(id),priorities.get(id),action));
    }

    private double score(String id) { return ((Number)thresholds.get(id).getValue()).doubleValue(); }

    boolean apply() {
        var oldTemplates=new ArrayList<>(lib.templates);
        var oldGroups=new ArrayList<>(lib.groups);
        var previous=lib.settings;
        try {
            for (var f:thresholds.values()) f.commitEdit();
            for (var f:weights.values()) f.commitEdit();
            for (var f:priorities.values()) f.commitEdit();
            for (var f:List.of(radius,offset,tolerance,range,step,overrideMargin)) f.commitEdit();
            lib.settings=new Library.Settings((int)radius.getValue(),(int)offset.getValue(),
                    (double)tolerance.getValue(),(double)range.getValue(),(double)step.getValue(),
                    (double)overrideMargin.getValue(),(Algorithm)algorithm.getSelectedItem(),shape.read(),positions.read());
            lib.templates.replaceAll(t->t.tuned(score(t.id()),(double)weights.get(t.id()).getValue(),
                    (int)priorities.get(t.id()).getValue()));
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
        shape.updateGroups(!lib.groups.isEmpty());
        thresholds.keySet().removeIf(id->lib.templates.stream().noneMatch(t->t.id().equals(id))
                && lib.groups.stream().noneMatch(g->g.id().equals(id)));
        weights.keySet().retainAll(thresholds.keySet());
        priorities.keySet().retainAll(thresholds.keySet());
        rebuild();
        groups.displayMode(lib.settings.algorithm()==Algorithm.HMT);
    }

    void selectionChanged() {
        groups.changed();
        trial.setEnabled(view.image!=null);
        if (view.selection==null && view.selectionAngle!=0) angle.setValue(0.0);
        updatePreview();
    }

    private void updatePreview() {
        if (app.page!=1 || tabs.getSelectedIndex()!=1) return;
        Rectangle r=view.selection;
        boolean valid=r!=null && r.width>=4 && r.height>=4 && view.image!=null;
        boolean fits=valid && TemplateCrop.fits(view.image,r,view.selectionAngle);
        capture.setEnabled(fits);
        angle.setEnabled(valid);
        size.setForeground(valid && !fits?RED:MUTED);
        size.setText(valid?"("+r.x+", "+r.y+")    "+r.width+" × "+r.height+" px":"请在原图上拖动框选");
        if (valid && !fits) size.setText("选框超出原图，请调整角度或重新框选");
        preview.setText(fits?"":valid?"选框越界":"选区预览");
        if (!fits) { preview.setIcon(null); return; }
        double s=Math.min(280./r.width,118./r.height);
        preview.setIcon(new ImageIcon(TemplateCrop.preview(view.image,r,view.selectionAngle,
                Math.max(1,(int)(r.width*s)),Math.max(1,(int)(r.height*s)))));
    }

    private void capture() {
        Type type=(Type)kind.getSelectedItem();
        String text=name.getText().strip();
        var used=new HashSet<String>();
        lib.templates.forEach(t->used.add(t.name()));
        for (int i=1;text.isEmpty();i++) {
            String key=type.label+"-"+i;
            if (!used.contains(key)) text=key;
        }
        if (used.contains(text)) { app.error("请使用不同的模板名"); return; }
        try {
            threshold.commitEdit();
            weight.commitEdit();
            priority.commitEdit();
            angle.commitEdit();
            lib.add(text,type,(double)threshold.getValue(),(double)weight.getValue(),(int)priority.getValue(),view.selectionAngle,
                    app.current,view.image,view.selection);
            view.selection=null;
            name.setText("");
            rebuild();
            app.invalidateResults();
            tabs.setSelectedIndex(type==Type.NORMAL?2:0);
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
