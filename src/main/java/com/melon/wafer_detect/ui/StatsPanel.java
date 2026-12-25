package com.melon.wafer_detect.ui;
import static com.melon.wafer_detect.i18n.Messages.tr;

import com.melon.wafer_detect.algorithm.Detector;
import com.melon.wafer_detect.algorithm.WaferTotals;
import com.melon.wafer_detect.model.Library;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import java.awt.*;
import java.awt.event.*;
import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Files;

import static com.melon.wafer_detect.ui.Ui.*;

/**
 * 展示图片明细以及整片晶圆的汇总。
 * 物理投影结果可按设计晶位去重，普通定位按各图累计。
 */
class StatsPanel extends JPanel {
    private final Workbench app;
    final WaferView wafer;
    private final JLabel[] metrics = new JLabel[8];
    private final JPanel values=panel(new GridLayout(1,0,10,0),null);
    private final JLabel brokenTitle=hint(tr("Detector.broken"));
    private final JPanel darkCard=card();
    private final JLabel info = hint("");
    private final JLabel note=hint("");
    private final JButton reviews;
    private final Data model = new Data();
    private final JTable table;
    private boolean syncing;

    StatsPanel(Workbench workbench) {
        super(new BorderLayout(0,14));
        app=workbench;
        String[] names={tr("StatsPanel.done_total"),tr("Detector.normal"),tr("Detector.shift_rotation"),tr("Detector.missing"),tr("Detector.broken"),tr("StatsPanel.total_defects"),tr("StatsPanel.failed"),tr("Detector.dark")};
        for (int i=0;i<names.length;i++) {
            JPanel p=i==7?darkCard:card();
            metrics[i]=label("0",21,i==5?RED:INK,true);
            JPanel content=stack(i==4?brokenTitle:hint(names[i]),metrics[i]);
            content.setBorder(pad(10,10));
            p.add(content);
            if (i!=7) values.add(p);
        }
        add(values,BorderLayout.NORTH);
        wafer=new WaferView(app.library.map,app.results);
        wafer.select=cell->{
            var paths=wafer.files.get(cell);
            if (paths!=null) app.select(paths.get(0));
        };
        var plot=card();
        plot.add(heading(tr("StatsPanel.wafer_map"),info),BorderLayout.NORTH);
        plot.add(wafer);
        JPanel legend=WaferView.legend();
        legend.setBorder(pad(12,8));
        plot.add(legend,BorderLayout.SOUTH);
        var detail=card();
        detail.add(heading(tr("StatsPanel.images"),row(flat(tr("StatsPanel.groups"),this::groups),flat(tr("StatsPanel.original"),()->app.showPage(0)),
                flat(tr("StatsPanel.csv"),this::export),primary(tr("ExportDialog.export_labels"),()->ExportDialog.open(app)))),BorderLayout.NORTH);
        table=new JTable(model);
        table.setRowHeight(36);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setAutoCreateRowSorter(true);
        sizeColumns();
        var numbers=new javax.swing.table.DefaultTableCellRenderer();
        numbers.setHorizontalAlignment(JLabel.CENTER);
        table.setDefaultRenderer(Integer.class,numbers);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        table.getSelectionModel().addListSelectionListener(e->{
            int i=table.getSelectedRow();
            if (!syncing && !e.getValueIsAdjusting() && i>=0) {
                Path p=app.files.get(table.convertRowIndexToModel(i));
                if (!p.equals(app.current)) app.select(p);
            }
        });
        table.addMouseListener(new MouseAdapter() {
            /**
             * 从表格跳回工作台时先还原模型行号。
             * 按列排序后视图顺序与原文件队列可能不同。
             */
            @Override public void mouseClicked(MouseEvent e) {
                if (e.getClickCount()==2 && table.getSelectedRow()>=0) app.showPage(0);
            }
        });
        detail.add(scroll(table));
        note.setBorder(pad(10,12));
        reviews=flat(tr("Audit.details"),()->ReviewDetails.open(app));
        var footer=between(note,reviews);
        footer.setBorder(pad(0,6));
        detail.add(footer,BorderLayout.SOUTH);
        JSplitPane split=new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,plot,detail);
        split.setBorder(null);
        split.setResizeWeight(.42);
        split.setDividerSize(14);
        plot.setMinimumSize(new Dimension(250,200));
        detail.setMinimumSize(new Dimension(520,200));
        add(split);
    }

    private void sizeColumns() {
        int[] widths={145,45,45,60,86,70,96,80,90,62,66,75,74,98,76};
        for(int i=0;i<model.getColumnCount();i++) table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        // 视图中将细分列放在断裂合计旁，CSV 中则追加在原有列后。
        if (model.split) {
            table.moveColumn(13,7);
            table.moveColumn(14,8);
        }
    }

    private boolean splitBroken() {
        return app.results.values().stream().anyMatch(r->r.ok() && r.darkEnabled());
    }

    /**
     * 在投影模式下检查是否具有可跨图关联的晶位。
     * 独立组布局与 HMT 结果没有这种保证，按图片汇总。
     * 刷新选择时避免表格和队列相互触发。
     */
    void refresh() {
        reviews.setVisible(app.results.values().stream().anyMatch(r->!r.reviews().isEmpty()));
        long done=0,normal=0,moved=0,missing=0,broken=0,dark=0;
        for (var r:app.results.values()) if (r.ok()) {
            done++;
            normal+=r.normal(); moved+=r.moved(); missing+=r.missing(); broken+=r.broken();
            dark+=r.dark();
        }
        if (app.library.map.projects() && !app.library.settings.positioning().active() && app.library.settings.algorithm()!=Library.Algorithm.HMT) {
            var summary=WaferTotals.compute(app.library.map,app.files,app.results);
            normal=summary.normal(); moved=summary.moved(); missing=summary.missing(); broken=summary.broken();
            dark=summary.dark();
            note.setText(tr("StatsPanel.deduplicated")+summary.duplicates()+tr("StatsPanel.dies_uncovered")+summary.unseen()+tr("StatsPanel.dies_table_and_export_retain_indiv"));
        } else note.setText(tr("StatsPanel.double_click_to_view_orange_indica"));
        metrics[0].setText(done+" / "+app.files.size());
        metrics[1].setText(""+normal);
        metrics[2].setText(""+moved);
        metrics[3].setText(""+missing);
        metrics[4].setText(""+(broken-dark));
        metrics[7].setText(""+dark);
        metrics[5].setText(""+(moved+missing+broken));
        metrics[6].setText(""+(app.results.size()-done));
        wafer.selected=app.current;
        wafer.repaint();
        info.setText(tr("StatsPanel.unlocated")+app.files.stream().filter(p->app.library.map.locate(p)==null).count());
        syncing=true;
        try {
            boolean split=splitBroken();
            if (model.split!=split) {
                model.split=split;
                brokenTitle.setText(tr(split?"Detector.direct_broken":"Detector.broken"));
                if (split) values.add(darkCard,5);
                else values.remove(darkCard);
                values.revalidate();
                values.repaint();
                model.fireTableStructureChanged();
                sizeColumns();
            }
            model.fireTableDataChanged();
            int idx=app.current==null?-1:app.files.indexOf(app.current);
            if (idx>=0) {
                int row=table.convertRowIndexToView(idx);
                table.setRowSelectionInterval(row,row);
                table.scrollRectToVisible(table.getCellRect(row,0,true));
            }
        } finally { syncing=false; }
    }

    /**
     * 仅展开当前图片的组定位明细。
     * 将组异常和组内缺陷分开，便于排查定位造成的误判。
     */
    private void groups() {
        var result=app.results.get(app.current);
        if (result==null || result.groups().isEmpty()) {
            app.error(tr("StatsPanel.enable_groups_and_inspect_this_ima")); return;
        }
        var list=result.groups();
        String[] names={tr("StatsPanel.group_template"),tr("StatsPanel.dies"),tr("StatsPanel.status"),tr("StatsPanel.correlation"),tr("StatsPanel.center_x"),tr("StatsPanel.column_mean"),tr("StatsPanel.column_variance"),tr("StatsPanel.center_y"),tr("StatsPanel.row_mean"),tr("StatsPanel.row_variance")};
        JTable detail=new JTable(new AbstractTableModel() {
            public int getRowCount() { return list.size(); }
            public int getColumnCount() { return names.length; }
            public String getColumnName(int i) { return names[i]; }
            /**
             * 数值列保留数值类型，避免表格按字符串的字典序排序。
             */
            public Class<?> getColumnClass(int i) { return i==0||i==2?String.class:i==1?Integer.class:Double.class; }
            public Object getValueAt(int i,int j) {
                var m=list.get(i);
                return switch(j) {
                    case 0 -> m.name();
                    case 1 -> m.sites().size();
                    case 2 -> m.inferred()?tr("ImageView.inferred"):m.abnormal()?tr("ImageView.off_grid"):tr("ImageView.located");
                    case 3 -> m.inferred()?null:round(m.score());
                    case 4 -> m.x();
                    case 5 -> round(m.column().mean());
                    case 6 -> round(m.column().variance());
                    case 7 -> m.y();
                    case 8 -> round(m.row().mean());
                    default -> round(m.row().variance());
                };
            }
            private double round(double x) { return Math.round(x*1000)/1000.; }
        });
        detail.setRowHeight(30);
        detail.setAutoCreateRowSorter(true);
        var pane=scroll(detail);
        pane.setPreferredSize(new Dimension(890,420));
        JOptionPane.showMessageDialog(this,pane,app.current.getFileName()+tr("StatsPanel.group_details_px_px"),
                JOptionPane.PLAIN_MESSAGE);
    }

    /**
     * 以文件队列为数据源，尚未完成的图片也占据固定的模型行。
     * 结果按路径查询，不依赖并行任务的完成顺序。
     */
    private final class Data extends AbstractTableModel {
        boolean split;
        final String[] titles={tr("StatsPanel.file"),tr("StatsPanel.row"),tr("StatsPanel.column"),tr("Detector.normal"),tr("StatsPanel.shift_rotation"),tr("Detector.missing"),tr("Detector.broken"),tr("StatsPanel.total_defects"),tr("StatsPanel.location_source"),tr("StatsPanel.status"),tr("StatsPanel.groups_2"),tr("StatsPanel.abnormal"),tr("StatsPanel.inferred")};
        public int getRowCount() { return app.files.size(); }
        public int getColumnCount() { return titles.length+(split?2:0); }
        public String getColumnName(int i) {
            return switch(i) {
                case 6 -> split?tr("StatsPanel.broken_total"):titles[i];
                case 13 -> tr("Detector.direct_broken");
                case 14 -> tr("Detector.dark");
                default -> titles[i];
            };
        }
        /**
         * 为数值列指定整数比较，空结果不需要用零占位。
         */
        public Class<?> getColumnClass(int i) { return i>=1 && i<=7 || i>=10?Integer.class:String.class; }
        /**
         * 将单图计数、视场位置和检测状态映射到表格。
         * 尚未检测与已检测但没有缺陷是不同状态。
         */
        public Object getValueAt(int row,int col) {
            Path path=app.files.get(row);
            var c=app.library.map.locate(path);
            var r=app.results.get(path);
            boolean ok=r!=null && r.ok();
            return switch(col) {
                case 0 -> path.getFileName().toString();
                case 1 -> c==null?null:c.row();
                case 2 -> c==null?null:c.col();
                case 3 -> ok?r.normal():null;
                case 4 -> ok?r.moved():null;
                case 5 -> ok?r.missing():null;
                case 6 -> ok?r.broken():null;
                case 7 -> ok?r.defects():null;
                case 8 -> c==null?tr("LayoutEditor.unlocated"):wafer.files.containsKey(c) && wafer.files.get(c).size()>1 ?
                        tr("StatsPanel.overlap"):app.library.map.method(path);
                case 10 -> ok && !r.groups().isEmpty()?r.groups().size():null;
                case 11 -> ok && !r.groups().isEmpty()?(int)r.abnormalGroups():null;
                case 12 -> ok && !r.groups().isEmpty()?(int)r.groups().stream().filter(m->m.inferred()).count():null;
                case 13 -> ok?r.directBroken():null;
                case 14 -> ok?r.dark():null;
                default -> r==null?tr("StatsPanel.pending"):ok?tr("StatsPanel.done"):tr("StatsPanel.failed_2");
            };
        }
    }

    /**
     * 保护分隔符、双引号与公式前缀，使文件名能够安全地作为文本打开。
     */
    private static String csv(Object v) {
        String s=v==null?"":v.toString();
        if (!s.isEmpty() && "=+-@\t\r".indexOf(s.charAt(0))>=0) s="'"+s;
        return "\""+s.replace("\"","\"\"")+"\"";
    }

    /**
     * 从统计模型输出列名与明细，避免另行维护一套分类计算规则。
     */
    void writeCsv(Path path) throws IOException {
        var data=new Data();
        data.split=splitBroken();
        try (var out=Files.newBufferedWriter(path)) {
            var titles=new java.util.StringJoiner(",");
            for (int j=0;j<data.getColumnCount();j++) titles.add(data.getColumnName(j));
            out.write("\uFEFF"+titles+tr("StatsPanel.error_profile_algorithm"));
            for (int i=0;i<data.getRowCount();i++) {
                for (int j=0;j<data.getColumnCount();j++) out.write(csv(data.getValueAt(i,j))+",");
                var result=app.results.get(app.files.get(i));
                out.write(csv(result==null?"":result.error())+","+csv(app.store==null?"":app.store.active())
                        +","+csv(app.library.settings.algorithm())+"\r\n");
            }
        }
    }

    /**
     * 补充文件扩展名后再确认覆盖，确保提示指向真正写入的路径。
     */
    private void export() {
        JFileChooser chooser=new JFileChooser();
        chooser.setSelectedFile(new java.io.File(tr("StatsPanel.wafer_results")+(app.store==null?"":app.store.active()+"-")
                +app.library.settings.algorithm()+".csv"));
        if (chooser.showSaveDialog(this)!=JFileChooser.APPROVE_OPTION) return;
        Path path=chooser.getSelectedFile().toPath();
        if (!path.toString().toLowerCase(java.util.Locale.ROOT).endsWith(".csv")) path=Path.of(path+".csv");
        if (Files.exists(path) && JOptionPane.showConfirmDialog(this,tr("StatsPanel.overwrite_statistics_file"),
                tr("StatsPanel.export"),JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION) return;
        try { writeCsv(path); app.status(tr("ExportDialog.exported")+path); }
        catch(IOException e) { app.error(e.getMessage()); }
    }
}
