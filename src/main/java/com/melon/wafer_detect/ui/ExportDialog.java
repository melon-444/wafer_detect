package com.melon.wafer_detect.ui;
import static com.melon.wafer_detect.i18n.Messages.tr;


import com.melon.wafer_detect.export.AnnotationExporter;
import com.melon.wafer_detect.export.AnnotationExporter.*;
import javax.swing.*;
import java.awt.*;
import java.util.List;
import static com.melon.wafer_detect.ui.Ui.*;

/**
 * 汇总导出选项并在后台写入图像和训练标注。
 * 任务只读取启动时选定的结果。
 */
final class ExportDialog {
    private ExportDialog() {}

    /**
     * 在事件线程收集格式、范围和输出位置。
     * 导出进度与检测队列相互独立。
     */
    static void open(Workbench app) {
        var sources=app.files.stream().map(p->new Source(p,app.results.get(p)))
                .filter(s->s.result()!=null && s.result().ok()).toList();
        if (sources.isEmpty()) { app.error(tr("ExportDialog.inspect_at_least_one_image_first")); return; }
        var format=new JComboBox<>(Format.values());
        var scope=new JComboBox<String>();
        scope.addItem(tr("ExportDialog.all_successful_images")+sources.size()+tr("ExportDialog.images"));
        var current=sources.stream().filter(s->s.file().equals(app.current)).findFirst();
        current.ifPresent(s->scope.addItem(tr("ExportDialog.current_image")+s.file().getFileName()));
        var normal=new JCheckBox(tr("ExportDialog.include_normal_dies"),true);
        var copy=new JCheckBox(tr("ExportDialog.copy_images"));
        var groups=new JCheckBox(tr("ExportDialog.draw_group_boxes"),app.view.showGroups);
        var summary=hint(" ");
        Runnable update=()->{
            boolean render=format.getSelectedItem()==Format.RENDER;
            groups.setEnabled(render);
            var items=scope.getSelectedIndex()==0?sources:List.of(current.orElseThrow());
            long n=items.stream().mapToLong(s->normal.isSelected()?s.result().hits().size():s.result().defects()).sum();
            summary.setText(tr("ExportDialog.total")+n+tr("ExportDialog.labels")+(render?tr("ExportDialog.full_size_png_in_rendered"):tr("ExportDialog.angle_and_center_saved_as_csv")));
        };
        scope.addActionListener(e->update.run());
        format.addActionListener(e->update.run());
        normal.addActionListener(e->update.run());
        update.run();
        var panel=stack(title(tr("ExportDialog.format")),format,scope,normal,groups,copy,summary,
                hint(tr("ExportDialog.review_automatic_results_failed_")));
        if (JOptionPane.showConfirmDialog(app,panel,tr("ExportDialog.export_labels"),JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE)!=JOptionPane.OK_OPTION) return;
        var chooser=new JFileChooser();
        chooser.setDialogTitle(tr("ExportDialog.select_destination_for_a_new_fol"));
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if (chooser.showSaveDialog(app)!=JFileChooser.APPROVE_OPTION) return;
        var parent=chooser.getSelectedFile().toPath();
        var options=new Options((Format)format.getSelectedItem(),normal.isSelected(),copy.isSelected(),groups.isSelected());
        var selected=scope.getSelectedIndex()==0?sources:List.of(current.orElseThrow());
        var dialog=new JDialog(SwingUtilities.getWindowAncestor(app),tr("ExportDialog.exporting"),Dialog.ModalityType.APPLICATION_MODAL);
        dialog.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        var bar=new JProgressBar(0,selected.size());
        bar.setPreferredSize(new Dimension(320,12));
        var content=stack(title(options.format().toString()),bar);
        content.setBorder(pad(20,24));
        dialog.setContentPane(content);
        dialog.pack();
        dialog.setLocationRelativeTo(app);
        new SwingWorker<Summary,Integer>() {
            /**
             * 将文件操作交给后台线程，用进度回调向界面发布完成数量。
             */
            @Override protected Summary doInBackground() throws Exception {
                return AnnotationExporter.write(parent,selected,options,this::publish);
            }
            /**
             * Swing 可能合并多次进度通知，只需展示最新值。
             */
            @Override protected void process(List<Integer> values) {
                bar.setValue(values.get(values.size()-1));
            }
            /**
             * 在事件线程恢复界面并显示实际导出数量或失败原因。
             */
            @Override protected void done() {
                dialog.dispose();
                try {
                    var result=get();
                    app.status(tr("ExportDialog.exported")+result.directory());
                    var location=new JTextField(result.directory().toString(),45);
                    location.setEditable(false);
                    JOptionPane.showMessageDialog(app,stack(title(tr("ExportDialog.exported")+result.images()+tr("ExportDialog.images_2")
                            +result.annotations()+tr("ExportDialog.labels_2")),location),tr("ExportDialog.export_complete"),JOptionPane.PLAIN_MESSAGE);
                } catch(Exception ex) {
                    app.error(tr("ExportDialog.export_failed_folders_marked_inc")+
                            (ex.getCause()==null?ex.getMessage():ex.getCause().getMessage()));
                }
            }
        }.execute();
        dialog.setVisible(true);
    }
}
