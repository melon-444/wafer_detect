package com.melon.wafer_detect.ui;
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

final class StatsPanel extends JPanel {
    private final Workbench app;
    final WaferView wafer;
    private final JLabel[] metrics = new JLabel[7];
    private final JLabel info = hint("");
    private final JLabel note=hint("");
    private final Data model = new Data();
    private final JTable table;
    private boolean syncing;

    StatsPanel(Workbench workbench) {
        super(new BorderLayout(0,14));
        app=workbench;
        JPanel values=panel(new GridLayout(1,7,10,0),null);
        String[] names={"成功 / 总图数","正常","偏移 / 旋转","缺晶","断裂","缺陷总数","失败图像"};
        for (int i=0;i<names.length;i++) {
            JPanel p=card();
            metrics[i]=label("0",21,i==5?RED:INK,true);
            JPanel content=stack(hint(names[i]),metrics[i]);
            content.setBorder(pad(10,16));
            p.add(content);
            values.add(p);
        }
        add(values,BorderLayout.NORTH);
        wafer=new WaferView(app.library.map,app.results);
        wafer.select=cell->{
            var paths=wafer.files.get(cell);
            if (paths!=null) app.select(paths.get(0));
        };
        var plot=card();
        plot.add(heading("晶圆分布",info),BorderLayout.NORTH);
        plot.add(wafer);
        JPanel legend=WaferView.legend();
        legend.setBorder(pad(12,8));
        plot.add(legend,BorderLayout.SOUTH);
        var detail=card();
        detail.add(heading("逐图统计",row(flat("组明细",this::groups),flat("查看原图",()->app.showPage(0)),
                flat("统计 CSV",this::export),primary("导出标注与框图",()->ExportDialog.open(app)))),BorderLayout.NORTH);
        table=new JTable(model);
        table.setRowHeight(36);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setAutoCreateRowSorter(true);
        int[] widths={145,45,45,60,86,60,60,80,90,62,66,75,74};
        for(int i=0;i<widths.length;i++) table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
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
            @Override public void mouseClicked(MouseEvent e) {
                if (e.getClickCount()==2 && table.getSelectedRow()>=0) app.showPage(0);
            }
        });
        detail.add(scroll(table));
        note.setBorder(pad(10,12));
        detail.add(note,BorderLayout.SOUTH);
        JSplitPane split=new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,plot,detail);
        split.setBorder(null);
        split.setResizeWeight(.42);
        split.setDividerSize(14);
        plot.setMinimumSize(new Dimension(250,200));
        detail.setMinimumSize(new Dimension(520,200));
        add(split);
    }

    void refresh() {
        long done=0,normal=0,moved=0,missing=0,broken=0;
        for (var r:app.results.values()) if (r.ok()) {
            done++;
            normal+=r.normal(); moved+=r.moved(); missing+=r.missing(); broken+=r.broken();
        }
        if (app.library.map.projects() && !app.library.settings.positioning().active() && app.library.settings.algorithm()!=Library.Algorithm.HMT) {
            var summary=WaferTotals.compute(app.library.map,app.files,app.results);
            normal=summary.normal(); moved=summary.moved(); missing=summary.missing(); broken=summary.broken();
            note.setText("顶部按晶位去重 "+summary.duplicates()+" 颗，未覆盖 "+summary.unseen()+" 颗   ·   表格与导出保留逐图结果");
        } else note.setText("双击查看原图   ·   橙色表示位置重叠或检测失败   ·   行列从 1 开始");
        metrics[0].setText(done+" / "+app.files.size());
        metrics[1].setText(""+normal);
        metrics[2].setText(""+moved);
        metrics[3].setText(""+missing);
        metrics[4].setText(""+broken);
        metrics[5].setText(""+(moved+missing+broken));
        metrics[6].setText(""+(app.results.size()-done));
        wafer.selected=app.current;
        wafer.repaint();
        info.setText("未定位  "+app.files.stream().filter(p->app.library.map.locate(p)==null).count());
        syncing=true;
        try {
            model.fireTableDataChanged();
            int idx=app.files.indexOf(app.current);
            if (idx>=0) {
                int row=table.convertRowIndexToView(idx);
                table.setRowSelectionInterval(row,row);
                table.scrollRectToVisible(table.getCellRect(row,0,true));
            }
        } finally { syncing=false; }
    }

    private void groups() {
        var result=app.results.get(app.current);
        if (result==null || result.groups().isEmpty()) {
            app.error("请先启用晶粒组并检测当前图片"); return;
        }
        var list=result.groups();
        String[] names={"组模板","颗数","状态","相关分数","中心 X","列均值","列方差","中心 Y","行均值","行方差"};
        JTable detail=new JTable(new AbstractTableModel() {
            public int getRowCount() { return list.size(); }
            public int getColumnCount() { return names.length; }
            public String getColumnName(int i) { return names[i]; }
            public Class<?> getColumnClass(int i) { return i==0||i==2?String.class:i==1?Integer.class:Double.class; }
            public Object getValueAt(int i,int j) {
                var m=list.get(i);
                return switch(j) {
                    case 0 -> m.name();
                    case 1 -> m.sites().size();
                    case 2 -> m.inferred()?"推算补位":m.abnormal()?"位置异常":"已定位";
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
        JOptionPane.showMessageDialog(this,pane,app.current.getFileName()+"   ·   晶粒组明细（px / px²）",
                JOptionPane.PLAIN_MESSAGE);
    }

    private final class Data extends AbstractTableModel {
        final String[] titles={"文件名","行","列","正常","偏移/旋转","缺晶","断裂","缺陷总数","位置来源","状态","组总数","异常组","补位组"};
        public int getRowCount() { return app.files.size(); }
        public int getColumnCount() { return titles.length; }
        public String getColumnName(int i) { return titles[i]; }
        public Class<?> getColumnClass(int i) { return i>=1 && i<=7 || i>=10?Integer.class:String.class; }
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
                case 8 -> c==null?"未定位":wafer.files.containsKey(c) && wafer.files.get(c).size()>1 ?
                        "位置重叠":app.library.map.method(path);
                case 10 -> ok && !r.groups().isEmpty()?r.groups().size():null;
                case 11 -> ok && !r.groups().isEmpty()?(int)r.abnormalGroups():null;
                case 12 -> ok && !r.groups().isEmpty()?(int)r.groups().stream().filter(m->m.inferred()).count():null;
                default -> r==null?"待检":ok?"完成":"失败";
            };
        }
    }

    private static String csv(Object v) {
        String s=v==null?"":v.toString();
        if (!s.isEmpty() && "=+-@\t\r".indexOf(s.charAt(0))>=0) s="'"+s;
        return "\""+s.replace("\"","\"\"")+"\"";
    }

    void writeCsv(Path path) throws IOException {
        try (var out=Files.newBufferedWriter(path)) {
            out.write("\uFEFF"+String.join(",",model.titles)+",错误详情,模板库,检测算法\r\n");
            for (int i=0;i<model.getRowCount();i++) {
                for (int j=0;j<model.getColumnCount();j++) out.write(csv(model.getValueAt(i,j))+",");
                var result=app.results.get(app.files.get(i));
                out.write(csv(result==null?"":result.error())+","+csv(app.store==null?"":app.store.active())
                        +","+csv(app.library.settings.algorithm())+"\r\n");
            }
        }
    }

    private void export() {
        JFileChooser chooser=new JFileChooser();
        chooser.setSelectedFile(new java.io.File("晶圆匹配统计-"+(app.store==null?"":app.store.active()+"-")
                +app.library.settings.algorithm()+".csv"));
        if (chooser.showSaveDialog(this)!=JFileChooser.APPROVE_OPTION) return;
        Path path=chooser.getSelectedFile().toPath();
        if (!path.toString().toLowerCase(java.util.Locale.ROOT).endsWith(".csv")) path=Path.of(path+".csv");
        if (Files.exists(path) && JOptionPane.showConfirmDialog(this,"覆盖已有统计文件？",
                "导出",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION) return;
        try { writeCsv(path); app.status("已导出 "+path); }
        catch(IOException e) { app.error(e.getMessage()); }
    }
}
