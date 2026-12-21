package com.melon.wafer_detect.ui;

import com.melon.wafer_detect.algorithm.GroupMatcher;
import com.melon.wafer_detect.model.Library;
import com.melon.wafer_detect.model.Library.Group;
import com.melon.wafer_detect.model.Library.Template;
import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.List;
import java.util.ArrayList;

import static com.melon.wafer_detect.ui.Ui.*;

final class GroupPanel extends JPanel {
    private final Workbench app;
    private final Library library;
    private final JComboBox<Template> hmt=new JComboBox<>();
    private final JComboBox<Group> saved=new JComboBox<>();
    private final JCheckBox enabled=new JCheckBox("按组自动定位");
    private final JButton create=primary("识别组内晶粒",this::capture);
    private final JButton remove=flat("删除组",this::remove);
    private final JButton test;
    private final JLabel info=hint(""), details=hint("");
    private final Patch preview=new Patch(246,102);

    GroupPanel(Workbench app) {
        super(new BorderLayout());
        this.app=app;
        library=app.library;
        test=button("试检当前图片",app::tryCurrent);
        enabled.setOpaque(false);
        enabled.addActionListener(e->{
            boolean old=library.useGroups;
            library.useGroups=enabled.isSelected();
            try { library.save(); app.invalidateResults(); changed(); }
            catch(IOException ex) {
                enabled.setSelected(old);
                library.useGroups=old;
                app.error(ex.getMessage());
            }
        });
        hmt.setPreferredSize(new Dimension(232,32));
        saved.setPreferredSize(new Dimension(232,32));
        saved.addActionListener(e->showSaved());
        remove.setForeground(RED);
        JPanel content=stack(title("标定一组"),hmt,hint("在原图框住完整的一组，四周留少量背景。"),
                hint("三颗组和边缘单颗组可分别保存。"),info,create,new JSeparator(),
                between(title("候选组模板"),row(flat("组阈值",this::edit),remove)),saved,preview,details,enabled,test);
        add(content,BorderLayout.NORTH);
        setOpaque(false);
        reload();
    }

    void reload() {
        hmt.setModel(new DefaultComboBoxModel<>(library.templates.stream().filter(t->!t.background()).toArray(Template[]::new)));
        if (hmt.getItemCount()>1) hmt.setSelectedIndex(hmt.getItemCount()-1);
        saved.setModel(new DefaultComboBoxModel<>(library.groups.toArray(Group[]::new)));
        if (!library.groups.isEmpty()) saved.setSelectedIndex(library.groups.size()-1);
        enabled.setSelected(library.useGroups);
        enabled.setEnabled(!library.groups.isEmpty());
        showSaved();
        changed();
    }

    void changed() {
        Rectangle r=app.view.selection;
        boolean valid=r!=null && r.width>=4 && r.height>=4 && app.view.image!=null;
        create.setEnabled(valid && hmt.getItemCount()>0);
        test.setEnabled(app.view.image!=null && library.useGroups);
        info.setText(hmt.getItemCount()==0?"请先截取正常 HMT":valid?
                "选区  "+r.width+" × "+r.height+" px":"等待框选晶粒组");
    }

    private void showSaved() {
        Group g=(Group)saved.getSelectedItem();
        preview.set(g==null?null:g.image(),g==null?List.of():g.slots());
        remove.setEnabled(g!=null);
        String name=g==null?"":library.templates.stream().filter(t->t.id().equals(g.hmtId()))
                .map(Template::name).findFirst().orElse("未关联");
        details.setText(g==null?"未保存组时沿用固定点位":name+"   ·   组阈值 "+g.threshold());
    }

    private void capture() {
        Template t=(Template)hmt.getSelectedItem();
        Rectangle r=app.view.selection;
        if (t==null || r==null) return;
        BufferedImage image=app.view.image.getSubimage(r.x,r.y,r.width,r.height);
        if ((long)r.width*r.height>Math.max(1_000_000L,100L*t.crop().width*t.crop().height)) {
            app.error("请放大原图，只框选一个晶粒组");
            return;
        }
        List<Rectangle> slots;
        try { slots=GroupMatcher.label(image,t); }
        catch(IllegalArgumentException ex) { app.error(ex.getMessage()); return; }
        Patch editor=new Patch(512,235);
        editor.set(image,slots);
        JTextField name=new JTextField("晶粒组 "+(library.groups.size()+1));
        JSpinner score=new JSpinner(new SpinnerNumberModel(slots.size()==1?.82:.68,.35,1.,.01));
        JLabel count=title("");
        Runnable update=()->{
            count.setText("组内 "+editor.slots.size()+" 颗    ·    "+t.name());
            editor.repaint();
        };
        editor.addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) {
                Point p=editor.pixel(e);
                if (SwingUtilities.isRightMouseButton(e)) editor.slots.removeIf(slot->slot.contains(p));
                else {
                    int w=t.image().getWidth(),h=t.image().getHeight();
                    Rectangle box=new Rectangle(p.x-w/2,p.y-h/2,w,h);
                    if (!new Rectangle(image.getWidth(),image.getHeight()).contains(box)) return;
                    editor.slots.removeIf(slot->slot.intersects(box));
                    editor.slots.add(box);
                }
                update.run();
            }
        });
        update.run();
        JPanel form=stack(count,editor,hint("左键点击晶粒中心添加或调整，右键点击已有框移除。"),
                between(name,row(hint("组相关阈值"),score)),hint("保存后在每张图中搜索全部组模板，固定点位暂停使用。"));
        while (JOptionPane.showConfirmDialog(this,form,"确认组内相对位置",JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE)==JOptionPane.OK_OPTION) {
            String key=name.getText().strip();
            if (key.isEmpty() || library.groups.stream().anyMatch(g->g.name().equals(key))) {
                app.error("请填写不重复的组名称"); continue;
            }
            try {
                score.commitEdit();
                library.addGroup(key,t,image,editor.slots,((Number)score.getValue()).doubleValue());
                app.view.selection=null;
                app.view.repaint();
                reload();
                app.invalidateResults();
                app.status("已启用组检测，共 "+library.groups.size()+" 个候选模板");
                return;
            } catch(Exception ex) { app.error(ex.getMessage()); }
        }
    }

    private void remove() {
        Group g=(Group)saved.getSelectedItem();
        if (g==null || JOptionPane.showConfirmDialog(this,"删除组模板 “"+g.name()+"”？单晶 HMT 将保留。",
                "删除组模板",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION) return;
        try { library.removeGroup(g); reload(); app.invalidateResults(); }
        catch(IOException ex) { app.error(ex.getMessage()); }
    }

    private void edit() {
        int index=saved.getSelectedIndex();
        if (index<0) return;
        Group group=library.groups.get(index);
        JSpinner score=new JSpinner(new SpinnerNumberModel(group.threshold(),.35,1.,.01));
        if (JOptionPane.showConfirmDialog(this,stack(hint("只影响整组定位，单颗判定阈值在模板库修改。"),score),
                "调整组相关阈值",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION) return;
        try {
            score.commitEdit();
            library.groups.set(index,new Group(group.id(),group.name(),group.hmtId(),group.image(),
                    group.slots(),((Number)score.getValue()).doubleValue()));
            library.save();
            reload();
            saved.setSelectedIndex(index);
            app.invalidateResults();
        } catch(Exception ex) {
            library.groups.set(index,group);
            app.error(ex.getMessage());
        }
    }

    private static final class Patch extends JComponent {
        BufferedImage image;
        List<Rectangle> slots=new ArrayList<>();
        Patch(int width,int height) { setPreferredSize(new Dimension(width,height)); }
        void set(BufferedImage image,List<Rectangle> slots) {
            this.image=image;
            this.slots=new ArrayList<>(slots);
            repaint();
        }
        double scale() { return Math.min((getWidth()-8.)/image.getWidth(),(getHeight()-8.)/image.getHeight()); }
        Point pixel(MouseEvent e) {
            return new Point((int)Math.round((e.getX()-getWidth()/2.)/scale()+image.getWidth()/2.),
                    (int)Math.round((e.getY()-getHeight()/2.)/scale()+image.getHeight()/2.));
        }
        @Override protected void paintComponent(Graphics g) {
            g.setColor(image==null?BG:DARK);
            g.fillRect(0,0,getWidth(),getHeight());
            if (image==null) return;
            Graphics2D d=(Graphics2D)g.create();
            double s=scale();
            d.translate((getWidth()-image.getWidth()*s)/2,(getHeight()-image.getHeight()*s)/2);
            d.scale(s,s);
            d.drawImage(image,0,0,null);
            d.setColor(new Color(0x42F6B2));
            d.setStroke(new BasicStroke((float)(2/s)));
            for(var slot:slots) d.draw(slot);
            d.dispose();
        }
    }
}
