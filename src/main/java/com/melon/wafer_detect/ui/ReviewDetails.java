package com.melon.wafer_detect.ui;

import com.melon.wafer_detect.algorithm.ReviewStats;
import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static com.melon.wafer_detect.i18n.Messages.tr;
import static com.melon.wafer_detect.ui.Ui.*;

/** 通过统计页的独立明细窗口查看抽样质量，不挤占晶圆图和检测表格。 */
class ReviewDetails extends AbstractTableModel {
    private record Row(String file, ReviewStats stats) {}
    private final List<Row> rows=new ArrayList<>();
    private final String[] titles={tr("StatsPanel.file"),tr("Audit.count"),tr("Audit.random_count"),
            tr("Audit.fp"),tr("Audit.fn"),tr("Audit.binary"),tr("Audit.four"),tr("Audit.five")};

    static String percent(int correct,int total) {
        return total==0?"--":String.format(Locale.ROOT,"%.2f%%",100.0*correct/total);
    }

    private static String rate(int correct,int total) {
        return total==0?"--":percent(correct,total)+"  ("+correct+"/"+total+")";
    }

    /** 汇总按晶位加权。不同图片可能复核数量不同，逐图显示实际分母。 */
    void update(Workbench app,boolean samplesOnly) {
        rows.clear();
        var total=ReviewStats.EMPTY;
        for (var file:app.files) {
            var stats=ReviewStats.of(app.results.get(file),samplesOnly);
            if (stats.count()==0) continue;
            rows.add(new Row(file.getFileName().toString(),stats));
            total=total.plus(stats);
        }
        rows.add(0,new Row(tr("Audit.total"),total));
        fireTableDataChanged();
    }

    public int getRowCount() { return rows.size(); }
    public int getColumnCount() { return titles.length; }
    public String getColumnName(int i) { return titles[i]; }
    public Object getValueAt(int row,int col) {
        var item=rows.get(row);
        var s=item.stats();
        return switch(col) {
            case 0 -> item.file();
            case 1 -> s.count();
            case 2 -> s.sampled();
            case 3 -> s.falsePositives();
            case 4 -> s.falseNegatives();
            case 5 -> rate(s.binaryCorrect(),s.count());
            case 6 -> rate(s.fourCorrect(),s.count());
            case 7 -> rate(s.fiveCorrect(),s.fiveCount());
            default -> throw new IndexOutOfBoundsException(col);
        };
    }

    static void open(Workbench app) {
        var data=new ReviewDetails();
        data.update(app,false);
        var table=new JTable(data);
        table.setRowHeight(32);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        int[] widths={170,80,80,80,80,168,168,168};
        for (int i=0;i<widths.length;i++) table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        var samples=new JCheckBox(tr("Audit.only_samples"));
        samples.addActionListener(e->data.update(app,samples.isSelected()));
        var panel=panel(new BorderLayout(0,10),null);
        panel.add(samples,BorderLayout.NORTH);
        var pane=scroll(table);
        pane.setPreferredSize(new Dimension(Math.min(1020,Math.max(650,app.getWidth()-110)),340));
        panel.add(pane);
        panel.add(stack(hint(tr("Audit.scope")),hint(tr("Audit.explain"))),BorderLayout.SOUTH);
        JOptionPane.showMessageDialog(app,panel,tr("Audit.details"),JOptionPane.PLAIN_MESSAGE);
    }
}
