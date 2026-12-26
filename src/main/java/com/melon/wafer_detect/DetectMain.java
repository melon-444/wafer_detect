package com.melon.wafer_detect;
import static com.melon.wafer_detect.i18n.Messages.tr;


import com.melon.wafer_detect.model.LibraryStore;
import com.melon.wafer_detect.ui.Ui;
import com.melon.wafer_detect.ui.Workbench;

import javax.imageio.ImageIO;
import javax.swing.*;
import java.awt.*;
import java.nio.file.Path;
import java.util.Objects;

/**
 * 桌面应用入口，界面的初始化与检测调度分开。
 */
public class DetectMain {
    /**
     * 将窗口创建交给 Swing 事件线程，统一初始化组件外观。
     */
    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            Ui.setup();
            com.melon.wafer_detect.i18n.Messages.restore();
            try {
                var library = new LibraryStore(Path.of(System.getProperty("user.home"), ".wafer-detect"));
                var app = new Workbench(library);
                JFrame window = new JFrame(tr("DetectMain.waferlab_wafer_inspection"));
                window.setIconImage(ImageIO.read(Objects.requireNonNull(DetectMain.class.getResourceAsStream("/icon/warferlab_logo.png"))));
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
                JOptionPane.showMessageDialog(null, ex.getMessage(), tr("DetectMain.startup_failed"), JOptionPane.ERROR_MESSAGE);
            }
        });
    }
}
