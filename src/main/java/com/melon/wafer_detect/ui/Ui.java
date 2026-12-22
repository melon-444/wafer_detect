package com.melon.wafer_detect.ui;

import javax.swing.*;
import javax.swing.border.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.*;

/**
 * 集中定义 FlatLaf 组件的颜色、间距和图标。
 * 业务面板通过统一的组件工厂保持交互一致。
 */
public final class Ui {
    static final Color BG = new Color(0xF2F5FA), PAPER = Color.WHITE, INK = new Color(0x16243E),
            MUTED = new Color(0x61718B), LINE = new Color(0xE1E7F0), BLUE = new Color(0x345BE7),
            TINT = new Color(0xEAF0FF), GREEN = new Color(0x07836C), RED = new Color(0xDF4946),
            DARK = new Color(0x111B2D);
    static final Font BASE = new Font("Microsoft YaHei UI", Font.PLAIN, 14);

    /**
     * 在窗口创建前配置外观，避免部分组件仍使用系统默认样式。
     */
    public static void setup() {
        com.formdev.flatlaf.FlatLightLaf.setup();
        UIManager.put("defaultFont", BASE);
        UIManager.put("Panel.background", BG);
        UIManager.put("Label.foreground", INK);
        UIManager.put("Component.arc", 10);
        UIManager.put("Button.arc", 10);
        UIManager.put("TextComponent.arc", 10);
        UIManager.put("Button.margin", new Insets(6, 12, 6, 12));
        UIManager.put("Component.focusWidth", 1);
        UIManager.put("Component.borderColor", LINE.darker());
        UIManager.put("Table.showHorizontalLines", true);
        UIManager.put("Table.gridColor", LINE);
        UIManager.put("Table.selectionBackground", TINT);
        UIManager.put("Table.selectionForeground", BLUE);
        UIManager.put("TableHeader.height", 40);
        UIManager.put("ScrollBar.width", 10);
        UIManager.put("ScrollBar.thumbArc", 10);
    }

    static Border pad(int v, int h) { return new EmptyBorder(v, h, v, h); }
    static JPanel panel(LayoutManager layout, Color bg) {
        JPanel p = new JPanel(layout);
        p.setOpaque(bg != null);
        if (bg != null) p.setBackground(bg);
        return p;
    }
    static JPanel row(Component... parts) {
        JPanel p = panel(new FlowLayout(FlowLayout.LEFT, 6, 0), null);
        for (Component part : parts) p.add(part);
        return p;
    }
    static JPanel between(Component left, Component right) {
        JPanel p = panel(new BorderLayout(6, 0), null);
        p.add(left); p.add(right, BorderLayout.EAST);
        return p;
    }
    static JPanel card() {
        JPanel p = panel(new BorderLayout(), PAPER);
        p.setBorder(new com.formdev.flatlaf.ui.FlatLineBorder(new Insets(1, 1, 1, 1), LINE, 1f, 14));
        return p;
    }
    static JPanel stack(Component... parts) {
        JPanel p = panel(null, null);
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        for (Component part : parts) {
            if (p.getComponentCount() > 0) p.add(Box.createVerticalStrut(10));
            ((JComponent) part).setAlignmentX(0);
            part.setMaximumSize(new Dimension(Integer.MAX_VALUE, Math.max(part instanceof JLabel ? 18 : 1, part.getPreferredSize().height)));
            p.add(part);
        }
        return p;
    }
    static JLabel label(String s, int size, Color c, boolean bold) {
        JLabel l = new JLabel(s);
        l.setForeground(c);
        l.setFont(BASE.deriveFont(bold ? Font.BOLD : Font.PLAIN, (float) size));
        return l;
    }
    static JLabel title(String s) { return label(s, 15, INK, true); }
    static JLabel hint(String s) { return label(s, 12, MUTED, false); }
    static JPanel heading(String s, JComponent right) {
        JPanel p = between(title(s), right);
        p.setBorder(BorderFactory.createCompoundBorder(new MatteBorder(0, 0, 1, 0, LINE), pad(12, 14)));
        return p;
    }
    /**
     * 将长表单包进滚动区域，适应不同屏幕高度。
     */
    static JScrollPane scroll(Component c) {
        JScrollPane s = new JScrollPane(c);
        s.setBorder(null);
        s.getViewport().setBackground(PAPER);
        s.getVerticalScrollBar().setUnitIncrement(16);
        return s;
    }
    static JButton button(String text, Runnable action) {
        JButton b = new JButton(text);
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        b.addActionListener(e -> action.run());
        return b;
    }
    static JButton flat(String text, Runnable action) {
        JButton b = button(text, action);
        b.putClientProperty("JButton.buttonType", "borderless");
        b.setForeground(BLUE);
        b.setMargin(new Insets(3, 6, 3, 6));
        return b;
    }
    static JButton primary(String text, Runnable action) {
        JButton b = button(text, action);
        b.setBackground(BLUE);
        b.setForeground(PAPER);
        b.setFont(BASE.deriveFont(Font.BOLD));
        return b;
    }
    static void icon(AbstractButton b, String type) {
        b.setIcon(new Glyph(type, 18));
        b.setIconTextGap(7);
    }

    /**
     * 使用矢量路径绘制导航和工具图标。
     * 地球按钮由路径绘制，语言名称由资源包提供。
     */
    record Glyph(String type, int size) implements Icon {
        public int getIconWidth() { return size; }
        public int getIconHeight() { return size; }
        /**
         * 在局部绘图上下文中应用颜色和抗锯齿，避免影响同一按钮中的文字。
         */
        @Override public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D d = (Graphics2D) g.create();
            d.translate(x, y);
            d.scale(size / 24., size / 24.);
            d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            d.setColor(c.getForeground());
            d.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            switch (type) {
                case "globe" -> {
                    d.drawOval(2,2,20,20);
                    d.drawOval(8,2,8,20);
                    d.drawLine(2,12,22,12);
                    d.drawLine(5,6,19,6);
                    d.drawLine(5,18,19,18);
                }
                case "logo" -> {
                    d.setColor(BLUE);
                    d.fillOval(1,1,22,22);
                    d.clip(new Ellipse2D.Double(1,1,22,22));
                    d.rotate(-.38,12,12);
                    d.setColor(PAPER);
                    d.setStroke(new BasicStroke(.95f));
                    for (int i = 4; i <= 22; i += 5) {
                        d.drawLine(i,0,i,24); d.drawLine(0,i,24,i);
                    }
                    d.fillRect(10,10,4,4);
                }
                case "scan" -> {
                    for (int i=0;i<4;i++) {
                        d.drawPolyline(new int[]{3,3,8}, new int[]{8,3,3},3);
                        d.rotate(Math.PI/2,12,12);
                    }
                    d.drawLine(3,12,21,12);
                }
                case "grid" -> {
                    for (int i=0;i<4;i++) {
                        d.drawRoundRect(3,3,7,7,2,2); d.rotate(Math.PI/2,12,12);
                    }
                }
                case "map" -> {
                    d.drawOval(3,3,18,18); d.drawOval(9,9,6,6);
                    for(int i=0;i<4;i++) {d.drawLine(12,1,12,5); d.rotate(Math.PI/2,12,12);}
                }
                case "stats" -> {
                    d.drawLine(3,21,21,21);
                    d.fillRoundRect(4,10,4,8,2,2); d.fillRoundRect(10,3,4,15,2,2); d.fillRoundRect(16,7,4,11,2,2);
                }
                case "folder" -> d.drawPolygon(new int[]{2,9,12,22,22,2},new int[]{5,5,8,8,20,20},6);
                case "play" -> d.fillPolygon(new int[]{6,20,6}, new int[]{3,12,21},3);
                case "stop" -> d.fillRoundRect(5,5,14,14,3,3);
                case "image" -> {
                    d.drawRoundRect(2,4,20,16,4,4); d.fillOval(6,7,4,4);
                    d.drawPolyline(new int[]{3,9,12,16,21},new int[]{18,13,15,10,16},5);
                }
            }
            d.dispose();
        }
    }
}
