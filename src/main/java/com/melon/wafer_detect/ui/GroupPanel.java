package com.melon.wafer_detect.ui;
import static com.melon.wafer_detect.i18n.Messages.tr;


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

/**
 * 管理组模板的标定和预览，供 HMT 与几何算法共用。
 * 保存的是每颗晶粒在组截图中的相对矩形。
 * 同一组结构可以用于不同的角度估计方法。
 */
class GroupPanel extends JPanel {
    private final Workbench app;
    private final Library library;
    private final JComboBox<Template> hmt=new JComboBox<>();
    private final JComboBox<Group> saved=new JComboBox<>();
    private final JCheckBox enabled=new JCheckBox(tr("GroupPanel.locate_groups_automatically"));
    private ShapePanel geometry;
    private boolean hmtMode=true;

    /**
     * 关联几何参数面板，使两处的组定位开关使用相同设置。
     */
    void bindGeometry(ShapePanel panel) {
        geometry=panel;
        geometry.groups.addActionListener(e->displayMode(false));
    }

    /**
     * 更换算法时切换开关来源，保留已标定的组。
     */
    void displayMode(boolean hmt) {
        hmtMode=hmt;
        enabled.setSelected(hmt?library.useGroups:geometry.groups.isSelected());
        enabled.setText(hmt?tr("GroupPanel.locate_groups_automatically"):tr("GroupPanel.use_hmt_groups"));
    }
    private final JButton create=primary(tr("GroupPanel.find_dies_in_group"),this::capture);
    private final JButton remove=flat(tr("GroupPanel.delete"),this::remove);
    private final JLabel info=hint(""), details=hint("");
    private final Patch preview=new Patch(246,102);

    GroupPanel(Workbench app) {
        super(new BorderLayout());
        this.app=app;
        library=app.library;
        enabled.setOpaque(false);
        enabled.addActionListener(e->{
            if (!hmtMode) {
                geometry.groups.setSelected(enabled.isSelected());
                app.templates.apply();
                return;
            }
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
        JPanel content=stack(title(tr("GroupPanel.calibrate_group")),hmt,hint(tr("GroupPanel.select_a_whole_group_with_a_small_")),
                hint(tr("GroupPanel.save_triples_and_single_edge_dies_")),info,create,new JSeparator(),
                between(title(tr("GroupPanel.group_templates")),remove),saved,preview,details,enabled);
        add(content,BorderLayout.NORTH);
        setOpaque(false);
        reload();
    }

    /**
     * 重新填充正常样本与组选择器。
     * 复查样本只用于分类，不能充当组结构的锚点。
     */
    void reload() {
        hmt.setModel(new DefaultComboBoxModel<>(library.templates.stream().filter(t->t.normal() && t.reviewSite()==null)
                .toArray(Template[]::new)));
        if (hmt.getItemCount()>1) hmt.setSelectedIndex(hmt.getItemCount()-1);
        saved.setModel(new DefaultComboBoxModel<>(library.groups.toArray(Group[]::new)));
        if (!library.groups.isEmpty()) saved.setSelectedIndex(library.groups.size()-1);
        displayMode(hmtMode);
        enabled.setEnabled(!library.groups.isEmpty());
        showSaved();
        changed();
    }

    /**
     * 从当前框选和模板状态判断是否可开始标定。
     */
    void changed() {
        Rectangle r=app.view.selection;
        boolean valid=r!=null && r.width>=4 && r.height>=4 && app.view.image!=null;
        create.setEnabled(valid && hmt.getItemCount()>0);
        info.setText(hmt.getItemCount()==0?tr("GroupPanel.capture_a_normal_hmt_first"):valid?
                tr("GroupPanel.selection")+r.width+" × "+r.height+" px":tr("GroupPanel.select_a_group"));
    }

    /**
     * 同步显示组图和组内晶位，便于识别同名但结构不同的组。
     */
    private void showSaved() {
        Group g=(Group)saved.getSelectedItem();
        preview.set(g==null?null:g.image(),g==null?List.of():g.slots());
        remove.setEnabled(g!=null);
        String name=g==null?"":library.templates.stream().filter(t->t.id().equals(g.hmtId()))
                .map(Template::name).findFirst().orElse(tr("GroupPanel.unlinked"));
        details.setText(g==null?tr("GroupPanel.fixed_sites_used_if_no_group_saved"):name+tr("GroupPanel.threshold")+g.threshold());
    }

    /**
     * 先在框选范围内搜索单粒样本，再允许人工修正候选。
     * 标定只处理局部区域，限制误选整幅大图造成的搜索开销。
     * 确认后按组图的局部坐标写入存档。
     */
    private void capture() {
        Template t=(Template)hmt.getSelectedItem();
        Rectangle r=app.view.selection;
        if (t==null || r==null) return;
        BufferedImage image=app.view.image.getSubimage(r.x,r.y,r.width,r.height);
        if ((long)r.width*r.height>Math.max(1_000_000L,100L*t.crop().width*t.crop().height)) {
            app.error(tr("GroupPanel.zoom_in_and_select_one_group"));
            return;
        }
        List<Rectangle> slots;
        try { slots=GroupMatcher.label(image,t); }
        catch(IllegalArgumentException ex) { app.error(ex.getMessage()); return; }
        Patch editor=new Patch(512,235);
        editor.set(image,slots);
        JTextField name=new JTextField(tr("GroupPanel.group")+(library.groups.size()+1));
        JSpinner score=new JSpinner(new SpinnerNumberModel(slots.size()==1?.82:.68,.35,1.,.01));
        JLabel count=title("");
        Runnable update=()->{
            count.setText(tr("GroupPanel.group_2")+editor.slots.size()+tr("GroupPanel.dies")+t.name());
            editor.repaint();
        };
        editor.addMouseListener(new MouseAdapter() {
            /**
             * 点击位置从缩略图还原到组图坐标，按原图尺寸编辑晶位。
             */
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
        JPanel form=stack(count,editor,hint(tr("GroupPanel.left_click_to_add_or_adjust_right_")),
                between(name,row(hint(tr("GroupPanel.threshold_2")),score)),hint(tr("GroupPanel.search_all_group_templates_instead")));
        while (JOptionPane.showConfirmDialog(this,form,tr("GroupPanel.confirm_group_sites"),JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE)==JOptionPane.OK_OPTION) {
            String key=name.getText().strip();
            if (key.isEmpty() || library.groups.stream().anyMatch(g->g.name().equals(key))) {
                app.error(tr("GroupPanel.enter_a_unique_group_name")); continue;
            }
            try {
                score.commitEdit();
                library.addGroup(key,t,image,editor.slots,((Number)score.getValue()).doubleValue());
                app.view.selection=null;
                app.view.repaint();
                app.templates.groupsChanged();
                if (!hmtMode) {
                    geometry.groups.setSelected(true);
                    displayMode(false);
                    app.templates.apply();
                }
                app.invalidateResults();
                app.status(tr("GroupPanel.group_mode_on")+library.groups.size()+tr("GroupPanel.templates"));
                return;
            } catch(Exception ex) { app.error(ex.getMessage()); }
        }
    }

    /**
     * 只移除所选组的标定，保留引用的单粒样本。
     */
    private void remove() {
        Group g=(Group)saved.getSelectedItem();
        if (g==null || JOptionPane.showConfirmDialog(this,tr("GroupPanel.delete_group")+g.name()+tr("GroupPanel.the_die_hmt_will_be_kept"),
                tr("GroupPanel.delete_group_2"),JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION) return;
        try { library.removeGroup(g); app.templates.groupsChanged(); app.invalidateResults(); }
        catch(IOException ex) { app.error(ex.getMessage()); }
    }

    /**
     * 通过稳定标识同步常用参数栏和组管理页的当前选择。
     */
    void select(String id) {
        app.templates.showGroups();
        for (int i=0;i<saved.getItemCount();i++)
            if (saved.getItemAt(i).id().equals(id)) saved.setSelectedIndex(i);
    }

    /**
     * 组图与局部晶位的等比例预览。
     * 点击测试和绘制共享同一套坐标转换。
     */
    private static final class Patch extends JComponent {
        BufferedImage image;
        List<Rectangle> slots=new ArrayList<>();
        Patch(int width,int height) { setPreferredSize(new Dimension(width,height)); }
        void set(BufferedImage image,List<Rectangle> slots) {
            this.image=image;
            this.slots=new ArrayList<>(slots);
            repaint();
        }
        /**
         * 按预览区可用宽高的较小倍率缩放，给边框留出余量。
         */
        double scale() { return Math.min((getWidth()-8.)/image.getWidth(),(getHeight()-8.)/image.getHeight()); }
        /**
         * 扣除居中留白后逆变换，返回模板局部的像素位置。
         */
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
