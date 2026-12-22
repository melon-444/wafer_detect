package com.melon.wafer_detect;

import com.melon.wafer_detect.model.LibraryStore;
import com.melon.wafer_detect.ui.Ui;
import com.melon.wafer_detect.ui.Workbench;
import javax.swing.*;
import java.awt.*;
import java.nio.file.Path;

public class DetectMain {
    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            Ui.setup();
            try {
                var library = new LibraryStore(Path.of(System.getProperty("user.home"), ".wafer-detect"));
                var app = new Workbench(library);
                JFrame window = new JFrame("WaferLab   ·   晶圆模式匹配检测");
                window.setDefaultCloseOperation(WindowConstants.EXIT_ON_CLOSE);
                window.setContentPane(app);
                Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
                window.setMinimumSize(new Dimension(Math.min(1080, screen.width), Math.min(680, screen.height)));
                window.setSize(Math.min(1480, screen.width), Math.min(940, screen.height));
                window.setLocationRelativeTo(null);
                window.setVisible(true);
                Path initial = Path.of(args.length > 0 ? args[0] : "data/正面成像原始图");
                if (java.nio.file.Files.exists(initial)) app.open(initial);
            } catch (Exception ex) {
                JOptionPane.showMessageDialog(null, ex.getMessage(), "初始化失败", JOptionPane.ERROR_MESSAGE);
            }
        });
    }
}
