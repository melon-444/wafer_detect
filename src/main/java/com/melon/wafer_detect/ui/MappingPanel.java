package com.melon.wafer_detect.ui;
import static com.melon.wafer_detect.i18n.Messages.tr;

import com.melon.wafer_detect.model.WaferLayout;
import com.melon.wafer_detect.model.LayoutMap;

import javax.swing.*;
import java.awt.*;
import java.nio.file.Path;

import static com.melon.wafer_detect.ui.Ui.*;

/**
 * 管理整片晶圆的物理布局与单张图片的位置校正。
 * 与模板侧栏的单图组定位独立。
 */
class MappingPanel extends JPanel {
    private final Workbench app;
    private final LayoutMap map;
    final WaferView wafer;
    private final JSpinner row=number(1,1,500), col=number(1,1,500);
    private final JLabel info=hint(""), current=title(tr("MappingPanel.current_image")), location=hint("");
    private Path last;
    private final JLabel mode=hint(" "),details=hint(" ");

    private void restoreAutomatic() {
        if (blocked()) return;

        var draft = map.snapshot();
        draft.configure(null);
        change(draft);
    }

    MappingPanel(Workbench workbench) {
        super(new BorderLayout(14,0));
        app=workbench;
        map=app.library.map;
        wafer=new WaferView(map,app.results);
        wafer.select=cell->{row.setValue(cell.row()); col.setValue(cell.col());};
        JPanel plot=card();
        plot.add(heading(tr("MappingPanel.wafer_map"),info),BorderLayout.NORTH);
        plot.add(wafer);
        JLabel help=hint(tr("MappingPanel.select_an_image_and_click_a_dest"));
        help.setBorder(pad(14,16));
        plot.add(help,BorderLayout.SOUTH);
        add(plot);
        JPanel controls=stack(title(tr("MappingPanel.wafer_layout")),mode,details,primary(tr("MappingPanel.design_wafer_layout"),this::edit),button(tr("MappingPanel.restore_autolayout"),this::restoreAutomatic),
                hint(tr("MappingPanel.preview_only_until_calibrated")),
                new JSeparator(),title(tr("MappingPanel.manual_correction")),current,location,
                between(hint(tr("MappingPanel.row")),row),between(hint(tr("MappingPanel.column")),col),
                primary(tr("MappingPanel.save_position"),()->pin(true)),button(tr("MappingPanel.clear_correction"),()->pin(false)));
        controls.setBorder(pad(14,16));
        JPanel wrapper=panel(new BorderLayout(),PAPER);
        wrapper.add(controls,BorderLayout.NORTH);
        var settings=card();
        settings.setPreferredSize(new Dimension(300,420));
        settings.add(scroll(wrapper));
        add(settings,BorderLayout.EAST);
    }

    private static JSpinner number(int value,int min,int max) {
        JSpinner spinner=new JSpinner(new SpinnerNumberModel(value,min,max,1));
        spinner.setEditor(new JSpinner.NumberEditor(spinner,"0"));
        spinner.setPreferredSize(new Dimension(126,30));
        return spinner;
    }

    /**
     * 同步当前图片的视场、定位来源和覆盖情况。
     * 只在选中图片变化时重新填入位置，保留用户正在编辑的数字。
     */
    void refresh() {
        var l=map.layout();
        mode.setText(map.automatic()?tr("MappingPanel.auto_uncalibrated"):String.format(tr("MappingPanel.4f_in_4f_mm"),l.plan.diameter()/25.4,l.plan.diameter()));
        details.setText(map.automatic()?map.path().size()+tr("MappingPanel.fields"):l.rows+tr("LayoutEditor.rows")+l.cols+tr("MappingPanel.cols")+l.total+tr("MappingPanel.dies")+(map.projects()?tr("MappingPanel.projection"):tr("MappingPanel.map_only")));
        wafer.selected=app.current;
        wafer.repaint();
        long missing=app.files.stream().filter(p -> map.locate(p)==null).count();
        long conflicts=wafer.files.values().stream().filter(paths->paths.size()>1).count();
        info.setText(tr("MappingPanel.unlocated")+missing+tr("MappingPanel.conflicts")+conflicts+tr("MappingPanel.fields_2"));
        current.setText(app.current==null?tr("MappingPanel.no_image_selected"):app.current.getFileName().toString());
        var cell=map.locate(app.current);
        location.setText(cell==null?tr("LayoutEditor.unlocated"):map.method(app.current)+"   "+cell);
        if (app.current!=last) {
            row.setValue(cell==null?1:cell.row());
            col.setValue(cell==null?1:cell.col());
            last=app.current;
        }
    }

    /**
     * 检测期间禁止修改映射，确保结果与投影索引始终对应。
     */
    private boolean blocked() {
        if (!app.detecting()) return false;
        app.status(tr("MappingPanel.wait_for_inspection_to_finish"));
        return true;
    }

    private void edit() {
        if (blocked()) return;
        var draft=LayoutEditor.edit(app);
        if (draft!=null) change(draft);
    }

    /**
     * 确认布局并保存到当前存档。
     * 影响投影晶位时需要清空旧结果，避免统计使用失效的位置。
     */
    private void change(LayoutMap draft) {
        if (blocked()) return;
        var old=map.snapshot();
        boolean reset=(map.projects() || draft.projects()) && !app.library.settings.positioning().active()
                && app.library.settings.algorithm()!=com.melon.wafer_detect.model.Library.Algorithm.HMT;
        try {
            map.adopt(draft);
            app.library.save();
        } catch (Exception ex) {
            map.adopt(old);
            app.error(ex.getMessage());
            return;
        }
        if (reset) app.results.clear();
        last=null;
        app.remap();
        app.status(tr("MappingPanel.layout_saved_manual_positions_re")+(reset?tr("MappingPanel.results_cleared"):""));
    }

    /**
     * 对当前图片设置或撤销手工视场。
     * 手工记录使用文件路径作为键，不影响同队列的其他图片。
     */
    private void pin(boolean manual) {
        if (blocked()) return;
        Path path=app.current;
        if (path==null) return;
        var previous=map.overrides.get(path);
        try {
            if (manual) {
                row.commitEdit(); col.commitEdit();
                var cell=new LayoutMap.Cell((int)row.getValue(),(int)col.getValue());
                if (!map.contains(cell)) { app.error(tr("MappingPanel.position_outside_layout_check_sc")); return; }
                map.overrides.put(path,cell);
            } else map.overrides.remove(path);
            app.library.save();
            if (map.projects() && app.library.settings.algorithm()!=com.melon.wafer_detect.model.Library.Algorithm.HMT)
                app.results.remove(path);
            last=null;
            app.remap();
            app.status(tr("MappingPanel.position_saved"));
        } catch(Exception ex) {
            if (previous==null) map.overrides.remove(path); else map.overrides.put(path,previous);
            app.error(ex.getMessage());
        }
    }
}
