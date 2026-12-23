package com.melon.wafer_detect.ui;

import com.melon.wafer_detect.algorithm.Detector.*;
import com.melon.wafer_detect.model.Library;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.SwingUtilities;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static com.melon.wafer_detect.i18n.Messages.tr;
import static org.junit.jupiter.api.Assertions.*;

class DarkStatsTest {
    @Test void reviewAndCsvFollowTheResultSnapshot(@TempDir Path dir) throws Exception {
        var library=new Library(dir);
        var file=dir.resolve("image.png");
        var image=new BufferedImage(200,150,BufferedImage.TYPE_INT_RGB);
        var box=new Rectangle(30,30,20,40);
        var other=new Rectangle(100,30,20,40);
        var hit=new Hit(box,box,"",Kind.DARK,0,0,0,Double.NaN,-1);
        var broken=new Hit(other,other,"",Kind.BROKEN,0,0,0,Double.NaN,-1);
        var result=Result.classified(List.of(hit),true,List.of(),200,150,3).append(List.of(broken),null);
        SwingUtilities.invokeAndWait(()->{
            try {
                var app=new Workbench(library);
                app.files=List.of(file);
                var editor=new ReviewPanel(image,hit,5,true);
                assertTrue(editor.dark.isSelected());
                var kept=editor.save(library,file,result,0);
                assertEquals(1,kept.dark());
                assertEquals(2,kept.defects());
                app.results.put(file,kept);
                app.stats.refresh();
                var csv=dir.resolve("stats.csv");
                app.stats.writeCsv(csv);
                var rows=Files.readAllLines(csv);
                var names=List.of(rows.get(0).split(","));
                var values=rows.get(1).replace("\"","").split(",");
                assertEquals("1",values[names.indexOf(tr("Detector.direct_broken"))]);
                assertEquals("1",values[names.indexOf(tr("Detector.dark"))]);
                assertEquals("2",values[names.indexOf(tr("StatsPanel.broken_total"))]);
                assertEquals("2",values[names.indexOf(tr("StatsPanel.total_defects"))]);
                var edit=new ReviewPanel(image,kept.hits().get(0),5,true);
                edit.dark.doClick();
                var changed=edit.save(library,file,kept,0);
                assertEquals(0,changed.dark());
                assertEquals(2,changed.directBroken());
                assertEquals(2,changed.defects());
                app.results.put(file,Result.classified(List.of(broken),false,List.of(),200,150,3));
                app.stats.refresh();
                app.stats.writeCsv(csv);
                assertFalse(Files.readAllLines(csv).get(0).contains(tr("Detector.dark")));
            } catch (Exception ex) { throw new AssertionError(ex); }
        });
    }
}
