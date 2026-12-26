package com.melon.wafer_detect;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.Ellipse2D;

import static com.melon.wafer_detect.i18n.Messages.tr;
import static java.awt.Color.BLUE;

public class DrawLogo {

    private static final Color PAPER  = Color.WHITE;

    private static void draw(Graphics g) {

        Graphics2D d = (Graphics2D) g.create();
        d.setColor(BLUE);
        d.fillOval(1,1,220,220);
        d.clip(new Ellipse2D.Double(1,1,220,220));
        d.rotate(-.38,120,120);
        d.setColor(PAPER);
        d.setStroke(new BasicStroke(9.5f));
        for (int i = 4; i <= 220; i += 50) {
            d.drawLine(i,0,i,240); d.drawLine(0,i,240,i);
        }
        d.fillRect(100,100,40,40);
    }
    static class Demo extends JFrame {

        private static final Color BLUE  = Color.BLUE;
        private static final Color PAPER = Color.WHITE;

        public Demo() {
            setTitle("draw demo");
            setSize(300, 300);
            setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
            setLocationRelativeTo(null);

            JPanel panel = new JPanel() {
                @Override
                protected void paintComponent(Graphics g) {
                    super.paintComponent(g);
                    draw(g);   // 直接调用你的 draw
                }
            };
            panel.setBackground(Color.WHITE); // 方便看效果
            add(panel);
        }
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> new Demo().setVisible(true));
    }
}
