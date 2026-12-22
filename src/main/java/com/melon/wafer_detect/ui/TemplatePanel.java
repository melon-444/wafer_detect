package com.melon.wafer_detect.ui;
import static com.melon.wafer_detect.i18n.Messages.tr;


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

/**
 * 当前模板存档与检测参数的编辑入口。
 * 晶粒分类、组结构和定位策略各自保留配置。
 * 切换后端时可继续使用已标定的组模板。
 */
class TemplatePanel extends JPanel {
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
    private final JLabel size=hint(tr("TemplatePanel.drag_to_select_on_the_image")), preview=hint(tr("TemplatePanel.preview"));
    private final JButton capture=primary(tr("TemplatePanel.save_template"),this::capture);
    private final JButton trial;

    TemplatePanel(Workbench workbench) {
        super(new BorderLayout());
        app=workbench;
        lib=app.library;
        view=app.view;
        groups=new GroupPanel(app);
        trial=primary(tr("TemplatePanel.test_image"),app::tryCurrent);
        setPreferredSize(new Dimension(432,440));
        setBackground(PAPER);
        JButton folder=flat(tr("TemplatePanel.open_folder"),this::openFolder);
        icon(folder,"folder");
        folder.setToolTipText(lib.directory().toString());
        shape=new ShapePanel(lib);
        algorithm.setSelectedItem(lib.settings.algorithm());
        var header=panel(new BorderLayout(),PAPER);
        header.add(heading(tr("TemplatePanel.profile"),folder),BorderLayout.NORTH);
        positions=new PositionPanel(app);
        var options=stack(profileSelector(),between(title(tr("TemplatePanel.algorithm")),algorithm),positions);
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
        overrideMargin.setToolTipText(tr("TemplatePanel.minimum_lead_over_the_strongest"));
        kind.addActionListener(e->priority.setValue(((Type)kind.getSelectedItem()).defaultPriority));
        name.putClientProperty("JTextField.placeholderText",tr("TemplatePanel.template_name_optional"));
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
        JPanel create=stack(title(tr("TemplatePanel.capture_from_image")),kind,name,
                between(hint(tr("TemplatePanel.threshold")),threshold),between(hint(tr("TemplatePanel.weight")),weight),
                between(hint(tr("TemplatePanel.priority_1_9_higher_wins")),priority),
                between(hint(tr("TemplatePanel.angle")),row(flat(tr("TemplatePanel.zero"),()->angle.setValue(0.0)),angle)),
                hint(tr("TemplatePanel.drag_the_top_handle_positive_is")),preview,size,capture,
                hint(tr("TemplatePanel.only_normal_hmt_dies_can_anchor")));
        tabs.addTab(tr("TemplatePanel.settings"),tuning);
        tabs.addTab(tr("TemplatePanel.capture"),wrap(create));
        tabs.addTab(tr("TemplatePanel.groups"),wrap(groups));
        tabs.addTab(tr("TemplatePanel.geometry"),scroll(shape));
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
        actions.add(button(tr("TemplatePanel.save_settings"),this::apply));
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

    /**
     * 根据单粒分类算法切换参数页。
     * 几何模式仍保留正常 HMT 截图和组标定入口。
     */
    private void displayAlgorithm() {
        boolean hmt=lib.settings.algorithm()==Algorithm.HMT;
        if (!hmt) shape.display(lib.settings.algorithm());
        tabs.setEnabledAt(3,!hmt);
        tabs.setTitleAt(0,hmt?tr("TemplatePanel.settings"):tr("TemplatePanel.thresholds"));
        if (!hmt) tabs.setSelectedIndex(3);
        else if (tabs.getSelectedIndex()==3) tabs.setSelectedIndex(lib.templates.isEmpty()?1:0);
        groups.displayMode(hmt);
        view.selection=null;
        view.rotatable=tabs.getSelectedIndex()==1;
        selectionChanged();
    }

    /**
     * 管理新建、复制和切换操作。
     * 未提供存档管理器时只显示当前目录，支持独立嵌入。
     */
    private JPanel profileSelector() {
        var store=app.store;
        if (store==null) return row(hint(lib.directory().getFileName().toString()));
        var list=new JComboBox<String>();
        try { for (String n:store.names()) list.addItem(n); }
        catch (IOException ex) { app.error(ex.getMessage()); }
        list.setSelectedItem(store.active());
        list.setToolTipText(tr("TemplatePanel.switching_profiles_clears_resul"));
        list.addActionListener(e->{
            String name=(String)list.getSelectedItem();
            if (store.active().equals(name)) return;
            try {
                if (apply()) { store.activate(name); app.reloadProfile(); return; }
            } catch (IOException | IllegalArgumentException ex) { app.error(ex.getMessage()); }
            list.setSelectedItem(store.active());
        });
        JButton delete=flat(tr("TemplatePanel.delete"),()->{
            if (JOptionPane.showConfirmDialog(this,tr("TemplatePanel.move")+store.active()+tr("TemplatePanel.to_trash_current_results_will_b"),
                    tr("TemplatePanel.delete_profile"),JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION) return;
            try { store.deleteCurrent(); app.reloadProfile(); }
            catch (IOException | IllegalArgumentException ex) { app.error(ex.getMessage()); }
        });
        delete.setForeground(RED);
        delete.setEnabled(list.getItemCount()>1);
        return between(list,row(flat(tr("TemplatePanel.new"),()->create(false)),flat(tr("TemplatePanel.copy"),()->create(true)),delete));
    }

    /**
     * 创建之前先提交当前参数，复制时包含刚修改的设置。
     */
    private void create(boolean copy) {
        String name=JOptionPane.showInputDialog(this,copy?tr("TemplatePanel.copy_profile_as"):tr("TemplatePanel.new_blank_profile"),
                copy?app.store.active()+tr("TemplatePanel.copy_2"):"");
        if (name==null || !apply()) return;
        try { app.store.create(name.strip(),copy); app.reloadProfile(); }
        catch (IOException | IllegalArgumentException ex) { app.error(ex.getMessage()); }
    }

    /**
     * 通过系统桌面服务打开模板目录，将不支持该操作的错误反馈给用户。
     */
    private void openFolder() {
        try {
            Files.createDirectories(lib.directory());
            Desktop.getDesktop().open(lib.directory().toFile());
        } catch (IOException | UnsupportedOperationException | SecurityException | IllegalArgumentException ex) {
            app.error(tr("TemplatePanel.cannot_open_profile_folder")+lib.directory()+"\n"+ex.getMessage());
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

    /**
     * 投票权重供同类模板累加，允许小数以调整不同样本的影响。
     */
    private static JSpinner weightField(double value) {
        var f=decimal(value,.01,999.99,.1);
        f.setToolTipText(tr("TemplatePanel.each_qualifying_template_votes_"));
        return f;
    }

    /**
     * 优先级使用离散等级，和用于累加的权重分开编辑。
     */
    private static JSpinner priorityField(int value) {
        var f=new JSpinner(new SpinnerNumberModel(value,1,9,1));
        f.setPreferredSize(new Dimension(56,30));
        f.setToolTipText(tr("TemplatePanel.priority_1_9_the_highest_score_"));
        return f;
    }

    private static JLabel column(String text,int width) {
        JLabel label=hint(text);
        label.setHorizontalAlignment(JLabel.CENTER);
        label.setPreferredSize(new Dimension(width,18));
        return label;
    }

    /**
     * 重新建立模板标识到参数控件的索引。
     * 晶粒样本支持投票和优先级，组模板只参与定位阈值判断。
     */
    private void rebuild() {
        var rows=new ArrayList<Component>();
        rows.add(between(title(tr("TemplatePanel.die_classes")),flat(tr("TemplatePanel.capture_2"),()->tabs.setSelectedIndex(1))));
        rows.add(between(hint(tr("TemplatePanel.override_margin")),overrideMargin));
        rows.add(hint(tr("TemplatePanel.priority_overrides_only_with_su")));
        rows.add(between(hint(tr("TemplatePanel.template")),row(column(tr("TemplatePanel.cutoff"),76),column(tr("TemplatePanel.weight"),80),column(tr("TemplatePanel.priority"),56),column("",46))));
        if (lib.templates.isEmpty()) rows.add(hint(tr("TemplatePanel.capture_a_normal_die_and_backgr")));
        for (Template t:lib.templates) {
            weights.computeIfAbsent(t.id(),k->weightField(t.weight()));
            priorities.computeIfAbsent(t.id(),k->priorityField(t.priority()));
            rows.add(thresholdRow(t.id(),t.type().label(),t.name(),t.image(),
                    t.threshold(),.01,()->delete(t)));
        }
        if (!lib.groups.isEmpty()) {
            rows.add(new JSeparator());
            rows.add(between(title(tr("TemplatePanel.locate_groups")),row(column(tr("TemplatePanel.cutoff"),86),column("",46))));
        }
        for (Group g:lib.groups) {
            rows.add(thresholdRow(g.id(),tr("TemplatePanel.group"),g.name(),g.image(),g.threshold(),.35,null));
        }
        rows.add(new JSeparator());
        rows.add(title(tr("TemplatePanel.position_and_angle")));
        rows.add(between(hint(tr("ShapePanel.shift_per_axis_px")),offset));
        rows.add(between(hint(tr("ShapePanel.angle_tolerance")),tolerance));
        rows.add(between(hint(tr("TemplatePanel.radius_px")),radius));
        rows.add(between(hint(tr("TemplatePanel.angle_range")),range));
        rows.add(between(hint(tr("TemplatePanel.angle_step")),step));
        rows.add(hint(tr("TemplatePanel.saving_or_testing_new_settings_")));
        tuning.removeAll();
        tuning.add(wrap(stack(rows.toArray(Component[]::new))));
        tuning.revalidate();
        tuning.repaint();
        groups.reload();
    }

    /**
     * 用相同的缩略图比例展示单粒与整组模板。
     * 组的操作按钮跳到组管理，单粒模板可直接删除。
     */
    private JPanel thresholdRow(String id,String type,String text,Image image,double value,double min,Runnable remove) {
        JSpinner f=thresholds.computeIfAbsent(id,k->decimal(value,min,1,.01));
        JLabel item=label(text.startsWith(type)?text:type+"   "+text,13,INK,false);
        item.setToolTipText(type+"   "+text+"   "+image.getWidth(null)+" × "+image.getHeight(null)+" px");
        item.setPreferredSize(new Dimension(92,30));
        double s=Math.min(42./image.getWidth(null),30./image.getHeight(null));
        item.setIcon(new ImageIcon(image.getScaledInstance(Math.max(1,(int)(s*image.getWidth(null))),
                Math.max(1,(int)(s*image.getHeight(null))),Image.SCALE_SMOOTH)));
        item.setIconTextGap(8);
        JButton action=flat(remove==null?tr("TemplatePanel.edit"):tr("TemplatePanel.delete"),remove==null?()->groups.select(id):remove);
        action.setMargin(new Insets(2,0,2,0));
        action.setPreferredSize(new Dimension(46,30));
        if (remove==null) return between(item,row(f,action));
        action.setForeground(RED);
        f.setPreferredSize(new Dimension(76,30));
        weights.get(id).setPreferredSize(new Dimension(80,30));
        return between(item,row(f,weights.get(id),priorities.get(id),action));
    }

    private double score(String id) { return ((Number)thresholds.get(id).getValue()).doubleValue(); }

    /**
     * 先提交输入框中尚未生效的编辑，再组装完整参数。
     * 调参时保留样本标识和图像，组引用无需重建。
     * 保存成功后按配置变化决定旧结果能否继续使用。
     */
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
            app.error(tr("TemplatePanel.check_settings")+ex.getMessage());
            return false;
        }
        groups.reload();
        app.invalidateResults();
        app.status(tr("TemplatePanel.saved_inspect_again"));
        return true;
    }

    void newHmt() { tabs.setSelectedIndex(1); kind.setSelectedIndex(0); }
    void newBackground() { tabs.setSelectedIndex(1); kind.setSelectedIndex(1); }
    void showGroups() { tabs.setSelectedIndex(2); }
    /**
     * 同步存档变化后的分组选择、几何开关和常用阈值。
     * 复查新增的样本也通过此入口进入参数列表。
     */
    void groupsChanged() {
        shape.updateGroups(!lib.groups.isEmpty());
        thresholds.keySet().removeIf(id->lib.templates.stream().noneMatch(t->t.id().equals(id))
                && lib.groups.stream().noneMatch(g->g.id().equals(id)));
        weights.keySet().retainAll(thresholds.keySet());
        priorities.keySet().retainAll(thresholds.keySet());
        rebuild();
        groups.displayMode(lib.settings.algorithm()==Algorithm.HMT);
    }

    /**
     * 新框选开始时清除上一次旋转角，避免无意中旋转下一份样本。
     */
    void selectionChanged() {
        groups.changed();
        trial.setEnabled(view.image!=null);
        if (view.selection==null && view.selectionAngle!=0) angle.setValue(0.0);
        updatePreview();
    }

    /**
     * 只在截取页生成预览，拖动其他页面时不做图像缩放。
     * 边界校验使用原图坐标，与写入模板时一致。
     */
    private void updatePreview() {
        if (app.page!=1 || tabs.getSelectedIndex()!=1) return;
        Rectangle r=view.selection;
        boolean valid=r!=null && r.width>=4 && r.height>=4 && view.image!=null;
        boolean fits=valid && TemplateCrop.fits(view.image,r,view.selectionAngle);
        capture.setEnabled(fits);
        angle.setEnabled(valid);
        size.setForeground(valid && !fits?RED:MUTED);
        size.setText(valid?"("+r.x+", "+r.y+")    "+r.width+" × "+r.height+" px":tr("TemplatePanel.drag_to_select_on_the_image"));
        if (valid && !fits) size.setText(tr("Library.box_outside_image_adjust_crop_or_rota"));
        preview.setText(fits?"":valid?tr("TemplatePanel.box_out_of_bounds"):tr("TemplatePanel.preview"));
        if (!fits) { preview.setIcon(null); return; }
        double s=Math.min(280./r.width,118./r.height);
        preview.setIcon(new ImageIcon(TemplateCrop.preview(view.image,r,view.selectionAngle,
                Math.max(1,(int)(r.width*s)),Math.max(1,(int)(r.height*s)))));
    }

    /**
     * 从选中的模板类型取得样本参数并截取原始像素。
     * 用户自定义名称必须唯一，以免复查时混淆各样本的投票。
     */
    private void capture() {
        Type type=(Type)kind.getSelectedItem();
        String text=name.getText().strip();
        var used=new HashSet<String>();
        lib.templates.forEach(t->used.add(t.name()));
        for (int i=1;text.isEmpty();i++) {
            String key=type.label()+"-"+i;
            if (!used.contains(key)) text=key;
        }
        if (used.contains(text)) { app.error(tr("TemplatePanel.use_a_unique_template_name")); return; }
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

    /**
     * 确认删除后交由模板库检查组引用。
     * 删除成功时同步参数栏和受影响的结果。
     */
    private void delete(Template t) {
        Template current=lib.templates.stream().filter(v->v.id().equals(t.id())).findFirst().orElseThrow();
        if (JOptionPane.showConfirmDialog(this,tr("TemplatePanel.delete_template")+t.name()+"”？",tr("TemplatePanel.confirm_deletion"),
                JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION) return;
        try { lib.remove(current); groupsChanged(); app.invalidateResults(); }
        catch(IOException ex) { app.error(ex.getMessage()); }
    }
}
