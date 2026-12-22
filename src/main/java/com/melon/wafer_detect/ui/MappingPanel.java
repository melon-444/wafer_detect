package com.melon.wafer_detect.ui;
import com.melon.wafer_detect.model.WaferLayout;
import com.melon.wafer_detect.model.LayoutMap;

import javax.swing.*;
import java.awt.*;
import java.nio.file.Path;

import static com.melon.wafer_detect.ui.Ui.*;

final class MappingPanel extends JPanel {
    private final Workbench app;
    private final LayoutMap map;
    final WaferView wafer;
    private final JSpinner rows, cols, first, row=number(1,1,500), col=number(1,1,500);
    private final JCheckBox snake=new JCheckBox("蛇形扫描");
    private final JComboBox<String> x=new JComboBox<>(new String[]{"从左向右","从右向左"});
    private final JComboBox<String> y=new JComboBox<>(new String[]{"从上向下","从下向上"});
    private final JLabel info=hint(""), current=title("当前图片"), location=hint("");
    private Path last;
    private final JLabel mode=hint(" "),details=hint(" ");
    private final JButton legacy=button("切回编号网格",()->change(null));

    MappingPanel(Workbench workbench) {
        super(new BorderLayout(14,0));
        app=workbench;
        map=app.library.map;
        wafer=new WaferView(map,app.results);
        wafer.select=cell->{row.setValue(cell.row()); col.setValue(cell.col());};
        rows=number(map.rows,1,500);
        cols=number(map.cols,1,500);
        first=number(map.first,0,Integer.MAX_VALUE);
        x.setSelectedIndex(map.reverseX?1:0);
        y.setSelectedIndex(map.reverseY?1:0);
        snake.setSelected(map.snake);
        snake.setOpaque(false);
        JPanel plot=card();
        plot.add(heading("晶圆位置映射",info),BorderLayout.NORTH);
        plot.add(wafer);
        JLabel help=hint("示意图   ·   选择左侧图片，再点击网格填入目标行列");
        help.setBorder(pad(14,16));
        plot.add(help,BorderLayout.SOUTH);
        add(plot);
        JPanel controls=stack(title("晶圆布局"),mode,details,primary("设计晶圆布局",this::edit),legacy,
                new JSeparator(),title("编号与方向"),hint("物理布局的行列根据拍摄步距生成。"),
                between(hint("起始编号"),first),between(hint("晶圆行数"),rows),
                between(hint("每行列数"),cols),between(x,y),snake,button("应用扫描规则",this::apply),
                new JSeparator(),title("人工校正"),current,location,
                between(hint("行  R"),row),between(hint("列  C"),col),
                primary("保存当前位置",()->pin(true)),button("恢复编号推算",()->pin(false)));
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

    void refresh() {
        var l=map.layout();
        mode.setText(l==null?"编号网格 · 跳号保留空位":String.format("%.4f 英寸  /  %.4f mm",l.plan.diameter()/25.4,l.plan.diameter()));
        details.setText(l==null?"设计物理布局可指定晶粒区和留白":l.rows+" 行 × "+l.cols+" 列   "+l.total+" 颗   "+(map.projects()?"几何投影":"仅映射"));
        legacy.setEnabled(l!=null);
        rows.setEnabled(l==null);
        cols.setEnabled(l==null);
        if (l!=null) { rows.setValue(l.rows); cols.setValue(l.cols); }
        wafer.selected=app.current;
        wafer.repaint();
        long missing=app.files.stream().filter(p -> map.locate(p)==null).count();
        long conflicts=wafer.files.values().stream().filter(paths->paths.size()>1).count();
        info.setText("未定位 "+missing+" 张    重叠 "+conflicts+" 格");
        current.setText(app.current==null?"未选择图片":app.current.getFileName().toString());
        var cell=map.locate(app.current);
        location.setText(cell==null?"未定位":map.method(app.current)+"   "+cell);
        if (app.current!=last) {
            row.setValue(cell==null?1:cell.row());
            col.setValue(cell==null?1:cell.col());
            last=app.current;
        }
    }

    private boolean blocked() {
        if (!app.detecting()) return false;
        app.status("请在检测结束后更改映射");
        return true;
    }

    private void edit() {
        if (blocked()) return;
        var draft=LayoutEditor.edit(app);
        if (draft!=null) change(draft);
    }

    private void change(LayoutMap draft) {
        if (blocked()) return;
        first.setValue(draft==null?map.first:draft.first);
        x.setSelectedIndex((draft==null?map.reverseX:draft.reverseX)?1:0);
        y.setSelectedIndex((draft==null?map.reverseY:draft.reverseY)?1:0);
        snake.setSelected(draft==null?map.snake:draft.snake);
        save(draft==null?null:draft.layout(),map.rows,map.cols);
    }

    private void apply() {
        if (blocked()) return;
        try {
            rows.commitEdit(); cols.commitEdit(); first.commitEdit();
            save(map.layout(),map.layout()==null?(int)rows.getValue():map.rows,
                    map.layout()==null?(int)cols.getValue():map.cols);
        } catch (Exception ex) { app.error(ex.getMessage()); }
    }

    private void save(WaferLayout layout,int nr,int nc) {
        int r=map.rows,c=map.cols,f=map.first;
        boolean s=map.snake,rx=map.reverseX,ry=map.reverseY,reset=map.projects();
        var old=map.layout();
        var saved=map.savedPlan;
        try {
            map.rows=nr;
            map.cols=nc;
            map.first=(int)first.getValue();
            map.reverseX=x.getSelectedIndex()==1;
            map.reverseY=y.getSelectedIndex()==1;
            map.snake=snake.isSelected();
            map.configure(layout);
            app.library.save();
        } catch(Exception ex) {
            map.rows=r; map.cols=c; map.first=f;
            map.snake=s; map.reverseX=rx; map.reverseY=ry;
            map.configure(old);
            map.savedPlan=saved;
            app.error(ex.getMessage());
            return;
        }
        boolean changed=old!=layout || f!=map.first || s!=map.snake || rx!=map.reverseX || ry!=map.reverseY;
        reset=changed && (reset || map.projects()) &&
                app.library.settings.algorithm()!=com.melon.wafer_detect.model.Library.Algorithm.HMT;
        if (reset) app.invalidateResults();
        rows.setValue(map.rows);
        cols.setValue(map.cols);
        last=null;
        app.remap();
        app.status("已保存位置映射，保留人工标定"+(reset?"，已重置检测结果":""));
    }

    private void pin(boolean manual) {
        if (blocked()) return;
        Path path=app.current;
        if (path==null) return;
        var previous=map.overrides.get(path);
        try {
            if (manual) {
                row.commitEdit(); col.commitEdit();
                var cell=new LayoutMap.Cell((int)row.getValue(),(int)col.getValue());
                if (!map.contains(cell)) { app.error("行列超出当前网格，请先应用扫描规则"); return; }
                map.overrides.put(path,cell);
            } else map.overrides.remove(path);
            app.library.save();
            if (map.projects() && app.library.settings.algorithm()!=com.melon.wafer_detect.model.Library.Algorithm.HMT)
                app.results.remove(path);
            last=null;
            app.remap();
            app.status("图像位置已保存");
        } catch(Exception ex) {
            if (previous==null) map.overrides.remove(path); else map.overrides.put(path,previous);
            app.error(ex.getMessage());
        }
    }
}
