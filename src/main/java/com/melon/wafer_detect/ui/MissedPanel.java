package com.melon.wafer_detect.ui;
import static com.melon.wafer_detect.i18n.Messages.tr;


import com.melon.wafer_detect.algorithm.*;
import com.melon.wafer_detect.algorithm.Detector.*;
import com.melon.wafer_detect.model.Library;
import com.melon.wafer_detect.model.TemplateCrop;
import javax.swing.*;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.List;

import static com.melon.wafer_detect.ui.Ui.*;

/**
 * 将工作台拖出的区域转换成一个目标或一组待复查晶粒。
 * 使用已有复查面板逐粒确认类型和姿态。
 */
class MissedPanel {
    /**
     * 先验证所有晶粒的范围，再逐一写入复查样本。
     * 补标目标追加到结果末尾，保持原有投影晶位索引。
     * 补标组描述本图的标注，不改变其他图片的布局。
     */
    static void open(Workbench app,Rectangle region) {
        var result=app.results.get(app.current);
        if (result==null || !result.ok()) { app.error(tr("MissedPanel.inspect_the_image_first")); return; }
        var choice=new JComboBox<Object>();
        choice.addItem(tr("MissedPanel.add_missed_die"));
        choice.addItem(tr("MissedPanel.add_group_horizontal_split"));
        app.library.groups.forEach(choice::addItem);
        var count=new JSpinner(new SpinnerNumberModel(3,1,64,1));
        count.setEnabled(false);
        choice.addActionListener(e->count.setEnabled(choice.getSelectedIndex()==1));
        var options=stack(title(tr("MissedPanel.annotation")),choice,between(hint(tr("MissedPanel.die_count")),count),
                hint(tr("MissedPanel.a_group_template_scales_with_the_")));
        if (JOptionPane.showConfirmDialog(app,options,tr("MissedPanel.add_annotation"),JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION) return;
        try {
            count.commitEdit();
            var template=choice.getSelectedItem() instanceof Library.Group g?g:null;
            boolean grouped=choice.getSelectedIndex()!=0;
            var boxes=split(region,grouped?(int)count.getValue():1,template);
            var tabs=new JTabbedPane(JTabbedPane.TOP,JTabbedPane.SCROLL_TAB_LAYOUT);
            var editors=new ArrayList<ReviewPanel>();
            for (var box:boxes) {
                var hit=new Hit(box,box,"",Kind.NORMAL,0,0,0,Double.NaN,-1);
                var editor=new ReviewPanel(app.view.image,hit,app.library.settings.shape().tolerance(),result.darkEnabled());
                editors.add(editor);
                tabs.addTab("#"+editors.size(),editor);
            }
            tabs.addChangeListener(e->editors.get(tabs.getSelectedIndex()).canvas.centerSelection());
            while (JOptionPane.showConfirmDialog(app,tabs,tr("MissedPanel.confirm_each_die"),JOptionPane.OK_CANCEL_OPTION,
                    JOptionPane.PLAIN_MESSAGE)==JOptionPane.OK_OPTION) {
                try {
                    var hits=new ArrayList<Hit>();
                    for (int i=0;i<editors.size();i++) {
                        var editor=editors.get(i);
                        editor.commitFields();
                        var b=editor.canvas.selection;
                        var site=boxes.get(i);
                        double angle=editor.canvas.selectionAngle;
                        if (b==null || b.width<4 || b.height<4 || !TemplateCrop.fits(app.view.image,b,angle))
                            throw new IllegalArgumentException(tr("MissedPanel.invalid_annotation"));
                        var type=(Library.Type)editor.type.getSelectedItem();
                        var kind=switch(type) {
                            case NORMAL -> Kind.NORMAL;
                            case BACKGROUND -> Kind.MISSING;
                            case BROKEN -> editor.dark.isSelected()?Kind.DARK:Kind.BROKEN;
                            case SHIFTED, ROTATED -> Kind.MOVED;
                        };
                        hits.add(new Hit(site,new Rectangle(b),tr("MissedPanel.manual_annotation"),kind,
                                (int)Math.round(b.getCenterX()-site.getCenterX()),
                                (int)Math.round(b.getCenterY()-site.getCenterY()),angle,Double.NaN,-1,List.of(),type));
                    }
                    var axis=new GroupMatcher.Axis(0,0,0);
                    var group=grouped?new GroupMatcher.Match(tr("MissedPanel.manual_annotation"),template==null?"":template.hmtId(),region,
                            boxes,1,region.getCenterX(),region.getCenterY(),axis,axis,false,false):null;
                    var updated=result.append(hits,group);
                    for (var hit:hits) app.library.addReview(hit.reviewedAs(),app.current,app.view.image,
                            hit.expected(),hit.box(),hit.angle());
                    app.results.put(app.current,updated);
                    app.templates.groupsChanged();
                    app.refresh();
                    app.status(tr("MissedPanel.added")+hits.size()+tr("MissedPanel.dies_review_templates_saved"));
                    return;
                } catch (IllegalArgumentException | java.text.ParseException ex) { app.error(ex.getMessage()); }
            }
        } catch (Exception ex) { app.error(ex.getMessage()); }
    }

    /**
     * 有组模板时分别按框选宽高缩放各槽位。
     * 无模板时根据相邻分界点做差，避免整数除法丢失末端像素。
     * 最小粒框与模板保存限制一致。
     */
    static List<Rectangle> split(Rectangle region,int count,Library.Group template) {
        List<Rectangle> boxes=new ArrayList<>();
        if (template!=null) {
            double sx=region.getWidth()/template.image().getWidth(),sy=region.getHeight()/template.image().getHeight();
            for (var r:template.slots()) boxes.add(new Rectangle(
                    region.x+(int)Math.round(sx*r.x),region.y+(int)Math.round(sy*r.y),
                    (int)Math.round(sx*r.width),(int)Math.round(sy*r.height)));
        } else for (int i=0;i<count;i++) {
            int left=region.width*i/count;
            boxes.add(new Rectangle(region.x+left,region.y,region.width*(i+1)/count-left,region.height));
        }
        if (boxes.stream().anyMatch(r->r.width<4 || r.height<4)) throw new IllegalArgumentException(tr("MissedPanel.select_a_larger_region"));
        return List.copyOf(boxes);
    }
}
