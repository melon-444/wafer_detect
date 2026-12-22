package com.melon.wafer_detect.ui;

import com.melon.wafer_detect.export.AnnotationExporter;
import com.melon.wafer_detect.export.AnnotationExporter.*;
import javax.swing.*;
import java.awt.*;
import java.util.List;
import static com.melon.wafer_detect.ui.Ui.*;

final class ExportDialog {
    private ExportDialog() {}

    static void open(Workbench app) {
        var sources=app.files.stream().map(p->new Source(p,app.results.get(p)))
                .filter(s->s.result()!=null && s.result().ok()).toList();
        if (sources.isEmpty()) { app.error("请先完成至少一张图片的检测"); return; }
        var format=new JComboBox<>(Format.values());
        var scope=new JComboBox<String>();
        scope.addItem("全部已成功检测的图片   ·   "+sources.size()+" 张");
        var current=sources.stream().filter(s->s.file().equals(app.current)).findFirst();
        current.ifPresent(s->scope.addItem("仅当前图片   ·   "+s.file().getFileName()));
        var normal=new JCheckBox("包含正常晶粒",true);
        var copy=new JCheckBox("同时复制原图");
        var groups=new JCheckBox("渲染晶粒组框",app.view.showGroups);
        var summary=hint(" ");
        Runnable update=()->{
            boolean render=format.getSelectedItem()==Format.RENDER;
            groups.setEnabled(render);
            var items=scope.getSelectedIndex()==0?sources:List.of(current.orElseThrow());
            long n=items.stream().mapToLong(s->normal.isSelected()?s.result().hits().size():s.result().defects()).sum();
            summary.setText("共 "+n+" 个标注    ·    "+(render?"原分辨率 PNG，保存在 rendered 目录":"每颗晶粒的角度和中心另存为 CSV"));
        };
        scope.addActionListener(e->update.run());
        format.addActionListener(e->update.run());
        normal.addActionListener(e->update.run());
        update.run();
        var panel=stack(title("导出格式"),format,scope,normal,groups,copy,summary,
                hint("自动检测结果需复核。未检测或失败的图片将跳过。"));
        if (JOptionPane.showConfirmDialog(app,panel,"导出标注与框图",JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE)!=JOptionPane.OK_OPTION) return;
        var chooser=new JFileChooser();
        chooser.setDialogTitle("选择保存位置，将新建独立子目录");
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if (chooser.showSaveDialog(app)!=JFileChooser.APPROVE_OPTION) return;
        var parent=chooser.getSelectedFile().toPath();
        var options=new Options((Format)format.getSelectedItem(),normal.isSelected(),copy.isSelected(),groups.isSelected());
        var selected=scope.getSelectedIndex()==0?sources:List.of(current.orElseThrow());
        var dialog=new JDialog(SwingUtilities.getWindowAncestor(app),"正在导出",Dialog.ModalityType.APPLICATION_MODAL);
        dialog.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        var bar=new JProgressBar(0,selected.size());
        bar.setPreferredSize(new Dimension(320,12));
        var content=stack(title(options.format().toString()),bar);
        content.setBorder(pad(20,24));
        dialog.setContentPane(content);
        dialog.pack();
        dialog.setLocationRelativeTo(app);
        new SwingWorker<Summary,Integer>() {
            @Override protected Summary doInBackground() throws Exception {
                return AnnotationExporter.write(parent,selected,options,this::publish);
            }
            @Override protected void process(List<Integer> values) {
                bar.setValue(values.get(values.size()-1));
            }
            @Override protected void done() {
                dialog.dispose();
                try {
                    var result=get();
                    app.status("已导出 "+result.directory());
                    var location=new JTextField(result.directory().toString(),45);
                    location.setEditable(false);
                    JOptionPane.showMessageDialog(app,stack(title("已导出 "+result.images()+" 张图片的 "
                            +result.annotations()+" 个标注"),location),"导出完成",JOptionPane.PLAIN_MESSAGE);
                } catch(Exception ex) {
                    app.error("导出失败，含 INCOMPLETE 的目录不完整。\n"+
                            (ex.getCause()==null?ex.getMessage():ex.getCause().getMessage()));
                }
            }
        }.execute();
        dialog.setVisible(true);
    }
}
