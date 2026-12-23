package com.melon.wafer_detect.ui;
import static com.melon.wafer_detect.i18n.Messages.tr;


import com.melon.wafer_detect.model.Library;
import com.melon.wafer_detect.model.Library.*;
import javax.swing.*;
import java.awt.*;
import java.text.ParseException;
import java.util.List;
import static com.melon.wafer_detect.ui.Ui.*;

/**
 * 三种几何算法共享分割、完整性和暗晶参数。
 * 只在使用双亮区估角时显示第二个亮度阈值。
 */
class ShapePanel extends JPanel {
    private final JSpinner gray,kernel,area,low,high,bright,offset,tolerance;
    final JCheckBox groups=new JCheckBox(tr("GroupPanel.use_hmt_groups"));
    private final JLabel description=hint(" ");
    private final JPanel brightRow,edgeRow;
    private final JCheckBox checkEdges=new JCheckBox(tr("ShapePanel.check_edges"));
    private final JSpinner edgeTolerance;
    private final JCheckBox dark=new JCheckBox(tr("ShapePanel.check_dark_dies")),compare=new JCheckBox(tr("ShapePanel.compare_background_above_and_below"));
    private final JSpinner rowStd,lap,sigma,inset;

    ShapePanel(Library lib) {
        super(new BorderLayout());
        var s=lib.settings;
        var p=s.shape();
        var d=p.dark();
        dark.setSelected(d.enabled());
        compare.setSelected(d.compare());
        dark.setOpaque(false);
        compare.setOpaque(false);
        rowStd=decimal(d.rowStd(),255);
        lap=decimal(d.lapVariance(),2000000);
        sigma=decimal(d.sigma(),5);
        inset=number(d.inset(),0,100,1);
        dark.addActionListener(e->enableDark());
        enableDark();
        gray=number(p.threshold(),0,254,1);
        kernel=number(p.kernel(),1,15,2);
        area=number(p.minArea(),1,Integer.MAX_VALUE,10);
        low=number(p.minPercent(),1,100,1);
        high=number(p.maxPercent(),100,Integer.MAX_VALUE,1);
        bright=number(p.brightThreshold(),1,255,1);
        checkEdges.setSelected(p.edges().enabled());
        checkEdges.setOpaque(false);
        edgeTolerance=new JSpinner(new SpinnerNumberModel(p.edges().tolerance(),0.,90.,.5));
        edgeTolerance.setPreferredSize(new Dimension(92,30));
        edgeTolerance.setEnabled(checkEdges.isSelected());
        checkEdges.addActionListener(e->edgeTolerance.setEnabled(checkEdges.isSelected()));
        checkEdges.setToolTipText(tr("ShapePanel.edge_tip"));
        edgeTolerance.setToolTipText(tr("ShapePanel.edge_tip"));
        edgeRow=between(hint(tr("ShapePanel.edge_tolerance")),edgeTolerance);
        offset=number(p.offset(),0,1000,1);
        tolerance=new JSpinner(new SpinnerNumberModel(p.tolerance(),0.,90.,.1));
        tolerance.setPreferredSize(new Dimension(92,30));
        groups.setEnabled(!lib.groups.isEmpty());
        groups.setSelected(groups.isEnabled() && p.groupSites());
        groups.setOpaque(false);
        brightRow=between(hint(tr("ShapePanel.bright_threshold_1_255")),bright);
        var content=stack(title(tr("ShapePanel.segmentation")),description,between(hint(tr("ShapePanel.gray_threshold_0_254")),gray),
                brightRow,checkEdges,edgeRow,between(hint(tr("ShapePanel.kernel_odd_px")),kernel),
                between(hint(tr("ShapePanel.minimum_area_px")),area),new JSeparator(),
                title(tr("ShapePanel.integrity_and_pose")),between(hint(tr("ShapePanel.minimum_area")),low),between(hint(tr("ShapePanel.maximum_area")),high),
                hint(tr("ShapePanel.relative_to_a_typical_die_in_this_")),
                between(hint(tr("ShapePanel.shift_per_axis_px")),offset),between(hint(tr("ShapePanel.angle_tolerance")),tolerance),
                new JSeparator(),dark,hint(tr("ShapePanel.no_contour_and_either_threshold_me")),
                between(hint(tr("ShapePanel.row_mean_std_dev")),rowStd),between(hint(tr("ShapePanel.laplacian_variance")),lap),
                between(hint(tr("ShapePanel.gaussian_px")),sigma),between(hint(tr("ShapePanel.inset_px")),inset),compare,
                hint(tr("ShapePanel.if_enabled_score_must_also_exceed_")),
                new JSeparator(),title(tr("ShapePanel.expected_sites")),groups,hint(tr("ShapePanel.auto_grid_may_skip_missing_edge_di")),
                hint(tr("ShapePanel.calibrate_groups_here_and_classify")));
        content.setBorder(pad(14,14));
        add(content,BorderLayout.NORTH);
        setBackground(PAPER);
    }

    /**
     * 没有标定组时禁用组定位，以免使用空模板集合启动检测。
     */
    void updateGroups(boolean available) {
        if (!available) groups.setSelected(false);
        groups.setEnabled(available);
    }

    /**
     * 按所选角度算法更新提示和可用参数。
     * 切换算法不丢弃其他方法的设置。
     */
    void display(Algorithm method) {
        brightRow.setVisible(method==Algorithm.DUAL);
        checkEdges.setVisible(method==Algorithm.DUAL);
        edgeRow.setVisible(method==Algorithm.DUAL);
        description.setText(switch(method) {
            case RECTANGLE -> tr("ShapePanel.angle_from_the_long_side_of_the_mi");
            case PCA -> tr("ShapePanel.angle_from_the_principal_axis_of_f");
            case DUAL -> tr("ShapePanel.axis_joins_bright_ends_a_missing_e");
            default -> "";
        });
    }

    private JSpinner number(int value,int min,int max,int step) {
        var field=new JSpinner(new SpinnerNumberModel(value,min,max,step));
        field.setPreferredSize(new Dimension(92,30));
        return field;
    }

    /**
     * 暗晶复判关闭时保留参数，便于复查前后做对比。
     */
    private void enableDark() {
        for (var field:List.of(rowStd,lap,sigma,inset,compare)) field.setEnabled(dark.isSelected());
    }

    private JSpinner decimal(double value,double max) {
        var field=new JSpinner(new SpinnerNumberModel(value,.1,max,.1));
        field.setEditor(new JSpinner.NumberEditor(field,"0.0##"));
        field.setPreferredSize(new Dimension(92,30));
        return field;
    }

    /**
     * 将分散在各输入框的数值组合成一次检测的几何配置。
     * 参数间的约束由模型统一检查。
     */
    ShapeSettings read() throws ParseException {
        for (var field:List.of(gray,kernel,area,low,high,bright,edgeTolerance,offset,tolerance,rowStd,lap,sigma,inset)) field.commitEdit();
        return new ShapeSettings((int)gray.getValue(),(int)kernel.getValue(),(int)area.getValue(),
                (int)low.getValue(),(int)high.getValue(),(int)bright.getValue(),groups.isSelected(),
                (int)offset.getValue(),(double)tolerance.getValue(),
                new DarkSettings(dark.isSelected(),(double)rowStd.getValue(),(double)lap.getValue(),
                        (double)sigma.getValue(),(int)inset.getValue(),compare.isSelected()),
                new EdgeSettings(checkEdges.isSelected(),(double)edgeTolerance.getValue()));
    }
}
