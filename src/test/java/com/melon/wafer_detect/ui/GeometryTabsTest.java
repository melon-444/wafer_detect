package com.melon.wafer_detect.ui;

import com.melon.wafer_detect.model.Library;
import javax.swing.*;
import java.awt.*;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class GeometryTabsTest {
    @Test void allPagesOpenBeforeLoadingImages(@TempDir Path dir) throws Exception {
        var library=new Library(dir);
        SwingUtilities.invokeAndWait(()->{
            var app=new Workbench(library);
            for (int page : new int[]{1,2,3,0}) {
                app.showPage(page);
                assertEquals(page,app.page);
            }
        });
    }

    private JTabbedPane tabs(Container container) {
        for(Component child:container.getComponents()) {
            if (child instanceof JTabbedPane pane) return pane;
            if (child instanceof Container sub) {
                var nested=tabs(sub);
                if (nested!=null) return nested;
            }
        }
        return null;
    }
    @Test void geometryAllowsGroupCalibration(@TempDir Path dir) throws Exception {
        var library=new Library(dir);
        library.settings=new Library.Settings(10,3,1,10,1,.03,Library.Algorithm.DUAL,new Library.ShapeSettings());
        SwingUtilities.invokeAndWait(()->{
            var app=new Workbench(library);
            app.showPage(1);
            var pane=tabs(app.templates);
            assertEquals(3,pane.getSelectedIndex());
            app.templates.newHmt();
            assertTrue(app.view.draw && app.view.rotatable);
            app.templates.showGroups();
            assertTrue(app.view.draw && !app.view.rotatable);
            assertEquals(Library.Algorithm.DUAL,library.settings.algorithm());
        });
    }
}
