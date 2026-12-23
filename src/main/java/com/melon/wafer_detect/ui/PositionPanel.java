package com.melon.wafer_detect.ui;
import static com.melon.wafer_detect.i18n.Messages.tr;


import com.melon.wafer_detect.algorithm.*;
import com.melon.wafer_detect.model.GroupPlan;
import com.melon.wafer_detect.model.GroupPlan.*;
import com.melon.wafer_detect.model.GroupPlan.Frame;
import com.melon.wafer_detect.model.Library.Group;
import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.util.ArrayList;
import java.util.List;
import static com.melon.wafer_detect.ui.Ui.*;

/**
 * 维护当前存档的组定位策略。
 * 人工布局和良品学习分别保留上次确认的参考帧。
 */
class PositionPanel extends JPanel {
    private final Workbench app;
    private final JComboBox<Mode> mode=new JComboBox<>(Mode.values());
    private final JCheckBox full=new JCheckBox(tr("PositionPanel.full_array"));
    private final JCheckBox align=new JCheckBox(tr("PositionPanel.align_manual"));
    private final JButton edit=flat(tr("PositionPanel.edit"),this::edit);
    private Frame manual,learned;

    PositionPanel(Workbench app) {
        super(new BorderLayout());
        this.app=app;
        var p=app.library.settings.positioning();
        manual=p.manual(); learned=p.learned();
        setOpaque(false);
        full.setOpaque(false);
        full.setSelected(p.rectangle());
        align.setOpaque(false);
        align.setSelected(p.alignManual());
        align.setToolTipText(tr("PositionPanel.align_hint"));
        mode.setSelectedItem(p.mode());
        add(between(title(tr("PositionPanel.positioning")),row(mode,full,edit)));
        add(align,BorderLayout.SOUTH);
        mode.addActionListener(e->refresh());
        refresh();
    }

    /**
     * 保存两份布局，即使当前只选用了其中一种。
     */
    GroupPlan read() { return new GroupPlan((Mode)mode.getSelectedItem(),full.isSelected(),manual,learned,align.isSelected()); }

    /**
     * 只在全局拟合模式展示矩形补全开关。
     * 人工和学习模式显示已保存的组数。
     */
    private void refresh() {
        var p=read();
        full.setVisible(p.mode()==Mode.GLOBAL);
        align.setVisible(p.mode()==Mode.MANUAL);
        edit.setVisible(p.mode()==Mode.MANUAL || p.mode()==Mode.LEARNED);
        edit.setText((p.mode()==Mode.MANUAL?tr("PositionPanel.edit"):tr("PositionPanel.learn"))+(p.current()==null?"":" · "+p.current().slots().size()));
        // Ui.stack 会缓存初始高度，切到人工布局后需要为第二行留出空间。
        setMaximumSize(new Dimension(Integer.MAX_VALUE,getPreferredSize().height));
        revalidate();
    }

    /**
     * 选择同一视场的良品参考图并设定最低出现频率。
     * 启动后台任务前固定组模板列表，学习过程中允许取消。
     */
    private void edit() {
        if (app.library.groups.isEmpty()) { app.error(tr("PositionPanel.calibrate_a_group_first")); return; }
        if (mode.getSelectedItem()==Mode.MANUAL) { manual(); return; }
        JFileChooser chooser=new JFileChooser(app.current==null?null:app.current.getParent().toFile());
        chooser.setMultiSelectionEnabled(true);
        chooser.setDialogTitle(tr("PositionPanel.select_good_frames_of_the_same_"));
        if (chooser.showOpenDialog(this)!=JFileChooser.APPROVE_OPTION) return;
        var files=chooser.getSelectedFiles();
        if (files.length==0) return;
        var percent=new JSpinner(new SpinnerNumberModel(90,51,100,1));
        if (JOptionPane.showConfirmDialog(this,between(hint(tr("PositionPanel.minimum_frequency")),percent),tr("GroupPlan.learn_from_good_dies"),
                JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION) return;
        var groups=List.copyOf(app.library.groups);
        double rate=(int)percent.getValue()/100.;
        var dialog=new JDialog(SwingUtilities.getWindowAncestor(this),tr("GroupPlan.learn_from_good_dies"),Dialog.ModalityType.APPLICATION_MODAL);
        var progress=new JProgressBar(0,files.length);
        progress.setStringPainted(true);
        var task=new SwingWorker<Frame,Integer>() {
            /**
             * 每次只解码一张参考图，提取坐标后即可释放图像。
             * 最终按出现频率合并各帧的实测位置。
             */
            protected Frame doInBackground() throws Exception {
                var frames=new ArrayList<Frame>();
                for (var f:files) {
                    if (isCancelled()) return null;
                    frames.add(GroupPositioning.observe(Detector.read(f.toPath()),groups,this::isCancelled));
                    publish(frames.size());
                }
                return GroupPositioning.learn(frames,groups,rate);
            }
            protected void process(List<Integer> n) { progress.setValue(n.get(n.size()-1)); }
            /**
             * 仅在用户确认后替换已学习的布局，取消时保留之前的标定。
             */
            protected void done() {
                dialog.dispose();
                if (isCancelled()) return;
                try {
                    var frame=get();
                    if (JOptionPane.showConfirmDialog(PositionPanel.this,tr("PositionPanel.save_stable_groups")+frame.slots().size()+" ？",
                            tr("GroupPlan.learn_from_good_dies"),JOptionPane.OK_CANCEL_OPTION)==JOptionPane.OK_OPTION) {
                        learned=frame; refresh(); app.templates.apply();
                    }
                } catch(Exception e) { app.error((e.getCause()==null?e:e.getCause()).getMessage()); }
            }
        };
        dialog.add(between(progress,button(tr("LayoutEditor.cancel"),()->task.cancel(true))));
        dialog.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        dialog.pack(); dialog.setLocationRelativeTo(this);
        task.execute(); dialog.setVisible(true);
    }

    /**
     * 在原图上编辑一份临时组位置列表。
     * 支持从当前检测结果导入，再逐组修正不规则边缘。
     * 只复用相同分辨率且模板仍存在的标定。
     */
    private void manual() {
        var image=app.view.image;
        if (image==null) { app.error(tr("LayoutEditor.load_an_image_first")); return; }
        int w=image.getWidth(),h=image.getHeight();
        var groups=app.library.groups;
        var choice=new JComboBox<>(groups.toArray(Group[]::new));
        var slots=new ArrayList<Slot>();
        if (manual!=null && manual.width()==w && manual.height()==h)
            manual.slots().stream().filter(s->groups.stream().anyMatch(g->g.id().equals(s.group()))).forEach(slots::add);
        var zoom=new JSlider(10,300,Math.min(100,Math.max(10,80000/w)));
        var count=hint("");
        var canvas=new JComponent(){
            double scale() { return zoom.getValue()/100.; }
            @Override public Dimension getPreferredSize(){ return new Dimension((int)(w*scale()),(int)(h*scale())); }
            /**
             * 在图像坐标系绘制所有组的内部晶位，按倍率补偿线宽。
             */
            @Override protected void paintComponent(Graphics g) {
                var d=(Graphics2D)g.create();
                d.scale(scale(),scale()); d.drawImage(image,0,0,null);
                d.setColor(Color.GREEN); d.setStroke(new BasicStroke((float)(1.6/scale())));
                for (var s:slots) for (var r:GroupPositioning.group(groups,s.group()).slots())
                    d.drawRect(s.x()+r.x,s.y()+r.y,r.width,r.height);
                d.dispose();
            }
        };
        Runnable update=()->{count.setText(tr("PositionPanel.groups")+slots.size()); canvas.revalidate(); canvas.repaint();};
        zoom.addChangeListener(e->update.run());
        canvas.addMouseListener(new MouseAdapter(){
            /**
             * 左键以点击位置为组中心，替换相交的已有组。
             * 右键按包含关系移除整组，避免留下部分槽位。
             */
            @Override public void mousePressed(MouseEvent e) {
                int x=(int)(e.getX()/canvas.scale()),y=(int)(e.getY()/canvas.scale());
                var group=(Group)choice.getSelectedItem();
                boolean remove=SwingUtilities.isRightMouseButton(e);
                var box=new Rectangle(x-group.image().getWidth()/2,y-group.image().getHeight()/2,
                        group.image().getWidth(),group.image().getHeight());
                if (!remove && !new Rectangle(w,h).contains(box)) return;
                slots.removeIf(s->{
                    var t=GroupPositioning.group(groups,s.group()).image();
                    var old=new Rectangle(s.x(),s.y(),t.getWidth(),t.getHeight());
                    return remove?old.contains(x,y):old.intersects(box);
                });
                if (!remove) slots.add(new Slot(group.id(),box.x,box.y));
                update.run();
            }
        });
        var form=new JPanel(new BorderLayout());
        form.add(row(choice,count,button(tr("PositionPanel.import_current_groups"),()->{
            var r=app.results.get(app.current);
            if (r==null || r.groups().isEmpty()) { app.error(tr("PositionPanel.no_groups_in_current_result")); return; }
            var imported=GroupPositioning.slots(r.groups(),groups,w,h);
            if (imported.isEmpty()) { app.error(tr("PositionPanel.no_groups_in_current_result")); return; }
            slots.clear(); slots.addAll(imported); update.run();
        }),button(tr("PositionPanel.clear"),()->{slots.clear(); update.run();})),BorderLayout.NORTH);
        form.add(new JScrollPane(canvas));
        form.add(between(hint(tr("PositionPanel.left_click_to_place_right_click")),zoom),BorderLayout.SOUTH);
        form.setPreferredSize(new Dimension(900,540));
        update.run();
        if (JOptionPane.showConfirmDialog(this,form,tr("GroupPlan.manual_layout"),JOptionPane.OK_CANCEL_OPTION,JOptionPane.PLAIN_MESSAGE)
                !=JOptionPane.OK_OPTION) return;
        if (slots.isEmpty()) { app.error(tr("PositionPanel.place_at_least_one_group")); return; }
        manual=new Frame(w,h,slots);
        refresh(); app.templates.apply();
    }
}
