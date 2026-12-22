package com.melon.wafer_detect.ui;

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

class PositionPanel extends JPanel {
    private final Workbench app;
    private final JComboBox<Mode> mode=new JComboBox<>(Mode.values());
    private final JCheckBox full=new JCheckBox("完整矩形阵列");
    private final JButton edit=flat("编辑",this::edit);
    private Frame manual,learned;

    PositionPanel(Workbench app) {
        super(new BorderLayout());
        this.app=app;
        var p=app.library.settings.positioning();
        manual=p.manual(); learned=p.learned();
        setOpaque(false);
        full.setOpaque(false);
        full.setSelected(p.rectangle());
        mode.setSelectedItem(p.mode());
        add(between(title("定位策略"),row(mode,full,edit)));
        mode.addActionListener(e->refresh());
        refresh();
    }

    GroupPlan read() { return new GroupPlan((Mode)mode.getSelectedItem(),full.isSelected(),manual,learned); }

    private void refresh() {
        var p=read();
        full.setVisible(p.mode()==Mode.GLOBAL);
        edit.setVisible(p.mode()==Mode.MANUAL || p.mode()==Mode.LEARNED);
        edit.setText((p.mode()==Mode.MANUAL?"编辑":"学习")+(p.current()==null?"":" · "+p.current().slots().size()));
        revalidate();
    }

    private void edit() {
        if (app.library.groups.isEmpty()) { app.error("请先标定晶粒组"); return; }
        if (mode.getSelectedItem()==Mode.MANUAL) { manual(); return; }
        JFileChooser chooser=new JFileChooser(app.current==null?null:app.current.getParent().toFile());
        chooser.setMultiSelectionEnabled(true);
        chooser.setDialogTitle("选择相同视野的良品图");
        if (chooser.showOpenDialog(this)!=JFileChooser.APPROVE_OPTION) return;
        var files=chooser.getSelectedFiles();
        if (files.length==0) return;
        var percent=new JSpinner(new SpinnerNumberModel(90,51,100,1));
        if (JOptionPane.showConfirmDialog(this,between(hint("最低出现率 / %"),percent),"良品布局学习",
                JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION) return;
        var groups=List.copyOf(app.library.groups);
        double rate=(int)percent.getValue()/100.;
        var dialog=new JDialog(SwingUtilities.getWindowAncestor(this),"良品布局学习",Dialog.ModalityType.APPLICATION_MODAL);
        var progress=new JProgressBar(0,files.length);
        progress.setStringPainted(true);
        var task=new SwingWorker<Frame,Integer>() {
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
            protected void done() {
                dialog.dispose();
                if (isCancelled()) return;
                try {
                    var frame=get();
                    if (JOptionPane.showConfirmDialog(PositionPanel.this,"保存稳定组数 "+frame.slots().size()+" ？",
                            "良品布局学习",JOptionPane.OK_CANCEL_OPTION)==JOptionPane.OK_OPTION) {
                        learned=frame; refresh(); app.templates.apply();
                    }
                } catch(Exception e) { app.error((e.getCause()==null?e:e.getCause()).getMessage()); }
            }
        };
        dialog.add(between(progress,button("取消",()->task.cancel(true))));
        dialog.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        dialog.pack(); dialog.setLocationRelativeTo(this);
        task.execute(); dialog.setVisible(true);
    }

    private void manual() {
        var image=app.view.image;
        if (image==null) { app.error("请先载入原图"); return; }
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
            @Override protected void paintComponent(Graphics g) {
                var d=(Graphics2D)g.create();
                d.scale(scale(),scale()); d.drawImage(image,0,0,null);
                d.setColor(Color.GREEN); d.setStroke(new BasicStroke((float)(1.6/scale())));
                for (var s:slots) for (var r:GroupPositioning.group(groups,s.group()).slots())
                    d.drawRect(s.x()+r.x,s.y()+r.y,r.width,r.height);
                d.dispose();
            }
        };
        Runnable update=()->{count.setText("组数 "+slots.size()); canvas.revalidate(); canvas.repaint();};
        zoom.addChangeListener(e->update.run());
        canvas.addMouseListener(new MouseAdapter(){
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
        form.add(row(choice,count,button("导入当前检测组",()->{
            var r=app.results.get(app.current);
            if (r==null || r.groups().isEmpty()) { app.error("当前图片没有组结果"); return; }
            slots.clear(); slots.addAll(GroupPositioning.slots(r.groups(),groups)); update.run();
        }),button("清空",()->{slots.clear(); update.run();})),BorderLayout.NORTH);
        form.add(new JScrollPane(canvas));
        form.add(between(hint("左键放置组，右键删除，滑块缩放"),zoom),BorderLayout.SOUTH);
        form.setPreferredSize(new Dimension(900,540));
        update.run();
        if (JOptionPane.showConfirmDialog(this,form,"人工布局",JOptionPane.OK_CANCEL_OPTION,JOptionPane.PLAIN_MESSAGE)
                !=JOptionPane.OK_OPTION) return;
        if (slots.isEmpty()) { app.error("请至少放置一组"); return; }
        manual=new Frame(w,h,slots);
        refresh(); app.templates.apply();
    }
}
