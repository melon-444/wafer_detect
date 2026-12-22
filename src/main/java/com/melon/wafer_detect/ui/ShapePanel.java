package com.melon.wafer_detect.ui;

import com.melon.wafer_detect.model.Library;
import com.melon.wafer_detect.model.Library.*;
import javax.swing.*;
import java.awt.*;
import java.text.ParseException;
import java.util.List;
import static com.melon.wafer_detect.ui.Ui.*;

final class ShapePanel extends JPanel {
    private final JSpinner gray,kernel,area,low,high,bright,offset,tolerance;
    private final JCheckBox groups=new JCheckBox("沿用本库存档的晶粒组定位");
    private final JLabel description=hint(" ");
    private final JPanel brightRow;
    private final JCheckBox dark=new JCheckBox("启用暗晶复判"),compare=new JCheckBox("对照上下背景，抑制噪声");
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
        offset=number(p.offset(),0,1000,1);
        tolerance=new JSpinner(new SpinnerNumberModel(p.tolerance(),0.,90.,.1));
        tolerance.setPreferredSize(new Dimension(92,30));
        groups.setEnabled(!lib.groups.isEmpty());
        groups.setSelected(groups.isEnabled() && p.groupSites());
        groups.setOpaque(false);
        brightRow=between(hint("亮区阈值  / 1–255"),bright);
        var content=stack(title("轮廓分割"),description,between(hint("灰度阈值  / 0–254"),gray),
                brightRow,between(hint("开闭运算核  / 奇数 px"),kernel),
                between(hint("最小有效面积  / px²"),area),new JSeparator(),
                title("完整度与姿态"),between(hint("面积下限  / %"),low),between(hint("面积上限  / %"),high),
                hint("面积以当前图的典型晶粒为基准。"),
                between(hint("单轴偏移容差  / px"),offset),between(hint("旋转容差  / °"),tolerance),
                new JSeparator(),dark,hint("无轮廓时，任一指标达标判为断裂。"),
                between(hint("行均值标准差  ≥"),rowStd),between(hint("拉普拉斯方差  >"),lap),
                between(hint("高斯 σ  / px"),sigma),between(hint("边缘忽略  / px"),inset),compare,
                hint("开启对照后，达标项还需超过背景的两倍。"),
                new JSeparator(),title("预期位置"),groups,hint("自动定位按行列推算内部空位，边缘缺晶可能漏检。"),
                hint("需要相同点位对比时，可复制 HMT 库并勾选组定位。"));
        content.setBorder(pad(14,14));
        add(content,BorderLayout.NORTH);
        setBackground(PAPER);
    }

    void updateGroups(boolean available) {
        if (!available) groups.setSelected(false);
        groups.setEnabled(available);
    }

    void display(Algorithm method) {
        brightRow.setVisible(method==Algorithm.DUAL);
        description.setText(switch(method) {
            case RECTANGLE -> "以最小面积外接矩形的长边测角。";
            case PCA -> "按轮廓内部像素的主轴测角。";
            case DUAL -> "按两端亮区的质心连线测角，缺少一端时判断裂。";
            default -> "";
        });
    }

    private JSpinner number(int value,int min,int max,int step) {
        var field=new JSpinner(new SpinnerNumberModel(value,min,max,step));
        field.setPreferredSize(new Dimension(92,30));
        return field;
    }

    private void enableDark() {
        for (var field:List.of(rowStd,lap,sigma,inset,compare)) field.setEnabled(dark.isSelected());
    }

    private JSpinner decimal(double value,double max) {
        var field=new JSpinner(new SpinnerNumberModel(value,.1,max,.1));
        field.setEditor(new JSpinner.NumberEditor(field,"0.0##"));
        field.setPreferredSize(new Dimension(92,30));
        return field;
    }

    ShapeSettings read() throws ParseException {
        for (var field:List.of(gray,kernel,area,low,high,bright,offset,tolerance,rowStd,lap,sigma,inset)) field.commitEdit();
        return new ShapeSettings((int)gray.getValue(),(int)kernel.getValue(),(int)area.getValue(),
                (int)low.getValue(),(int)high.getValue(),(int)bright.getValue(),groups.isSelected(),
                (int)offset.getValue(),(double)tolerance.getValue(),
                new DarkSettings(dark.isSelected(),(double)rowStd.getValue(),(double)lap.getValue(),
                        (double)sigma.getValue(),(int)inset.getValue(),compare.isSelected()));
    }
}
