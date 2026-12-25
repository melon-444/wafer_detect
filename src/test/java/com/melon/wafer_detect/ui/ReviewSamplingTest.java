package com.melon.wafer_detect.ui;

import com.melon.wafer_detect.algorithm.Detector.*;
import com.melon.wafer_detect.algorithm.ReviewStats;
import com.melon.wafer_detect.model.Library;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.*;
import java.awt.Rectangle;
import java.awt.event.KeyEvent;
import java.util.concurrent.atomic.AtomicInteger;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;
import static org.junit.jupiter.api.Assertions.*;

class ReviewSamplingTest {
    private static KeyEvent space(JComponent source,int id,int modifiers) {
        return new KeyEvent(source,id,1,modifiers,KeyEvent.VK_SPACE,' ');
    }

    @Test void spaceSamplesOnceOnReleaseOnlyInWorkbench(@TempDir Path dir) throws Exception {
        var library=new Library(dir);
        SwingUtilities.invokeAndWait(()->{
            var app=new Workbench(library);
            var clicks=new AtomicInteger();
            for (var listener:app.sample.getActionListeners()) app.sample.removeActionListener(listener);
            app.sample.addActionListener(e->clicks.incrementAndGet());
            assertFalse(app.handleSampleKey(space(app.queue,KeyEvent.KEY_PRESSED,0)));
            app.sample.setEnabled(true);
            assertFalse(app.handleSampleKey(space(app.queue,KeyEvent.KEY_PRESSED,KeyEvent.CTRL_DOWN_MASK)));
            assertFalse(app.handleSampleKey(space(new JButton(),KeyEvent.KEY_PRESSED,0)));
            var field=new JTextField();
            app.add(field,java.awt.BorderLayout.WEST);
            assertFalse(app.handleSampleKey(space(field,KeyEvent.KEY_PRESSED,0)));
            assertTrue(app.handleSampleKey(space(app.queue,KeyEvent.KEY_PRESSED,0)));
            assertTrue(app.handleSampleKey(space(app.queue,KeyEvent.KEY_PRESSED,0)));
            assertEquals(0,clicks.get());
            assertTrue(app.handleSampleKey(space(app.queue,KeyEvent.KEY_RELEASED,0)));
            assertEquals(1,clicks.get());
            app.showPage(1);
            assertFalse(app.handleSampleKey(space(app.queue,KeyEvent.KEY_PRESSED,0)));
        });
    }

    private Hit hit(int x,Kind kind) {
        Rectangle box=new Rectangle(x,40,20,40);
        return new Hit(box,box,"",kind,0,0,.152716,Double.NaN,-1);
    }

    @Test void samplingAndManualAdditionsAreSeparate() {
        var rng=new Random(26);
        var result=Result.classified(List.of(hit(10,Kind.NORMAL),hit(70,Kind.BROKEN)),false,List.of(),200,160,3);
        var first=result.sample(rng);
        assertTrue(first==0 || first==1);
        assertEquals(ReviewStats.EMPTY,ReviewStats.of(result,false));
        var next=result.confirmed(first,true).append(List.of(hit(130,Kind.NORMAL)),null);
        assertEquals(1-first,next.sample(rng));
        var done=next.confirmed(1-first,false);
        assertEquals(-1,done.sample(rng));
        assertEquals(-1,Result.failed("test").sample(rng));
        assertThrows(IndexOutOfBoundsException.class,()->done.confirmed(2,false));
        assertEquals(new ReviewStats(2,1,0,0,2,0,0),ReviewStats.of(done,false));
        assertEquals(new ReviewStats(1,1,0,0,1,0,0),ReviewStats.of(done,true));
    }

    @Test void compareToInitialPredictionEvenAfterMultipleSaves(@TempDir Path dir) throws Exception {
        var lib=new Library(dir);
        var img=new BufferedImage(200,160,BufferedImage.TYPE_INT_RGB);
        var file=dir.resolve("dies.png");
        var original=Result.classified(List.of(hit(10,Kind.NORMAL),hit(70,Kind.BROKEN),hit(130,Kind.DARK)),
                true,List.of(),200,160,3);
        SwingUtilities.invokeAndWait(()->{
            try {
                var app=new Workbench(lib);
                app.files=List.of(file);
                app.current=file;
                app.view.setSize(480,320);
                app.view.display(img,"");
                app.refresh();
                assertFalse(app.sample.isEnabled());
                app.results.put(file,original);
                app.refresh();
                assertTrue(app.sample.isEnabled());
                app.view.focusHit(original.hits().get(0));
                assertTrue(app.view.zoom>1);
                var panel=new ReviewPanel(img,original.hits().get(0),1,true);
                var confirmed=panel.confirm(original,0,true);
                assertTrue(lib.templates.isEmpty());
                panel.type.setSelectedItem(Library.Type.BACKGROUND);
                assertThrows(IllegalArgumentException.class,()->panel.confirm(original,0,true));
                var changed=panel.save(lib,file,confirmed,0);
                var fp=new ReviewPanel(img,changed.hits().get(1),1,true);
                fp.type.setSelectedItem(Library.Type.NORMAL);
                changed=fp.save(lib,file,changed,1);
                var dark=new ReviewPanel(img,changed.hits().get(2),1,true);
                dark.dark.doClick();
                changed=dark.save(lib,file,changed,2,true);
                assertEquals(new ReviewStats(3,2,1,1,1,0,3),ReviewStats.of(changed,false));
                assertEquals(new ReviewStats(2,2,0,1,1,0,2),ReviewStats.of(changed,true));
                app.results.put(file,changed);
                app.refresh();
                assertFalse(app.sample.isEnabled());
                var detail=new ReviewDetails();
                detail.update(app,false);
                assertEquals("33.33%  (1/3)",detail.getValueAt(0,5));
                detail.update(app,true);
                assertEquals("50.00%  (1/2)",detail.getValueAt(1,6));
                assertEquals("0.00%  (0/2)",detail.getValueAt(1,7));
                var redo=new ReviewPanel(img,changed.hits().get(0),1,true);
                redo.type.setSelectedItem(Library.Type.NORMAL);
                var restored=redo.save(lib,file,changed,0);
                assertEquals(new ReviewStats(3,2,1,0,2,1,3),ReviewStats.of(restored,false));
                app.invalidateResults();
                detail.update(app,false);
                assertEquals("--",detail.getValueAt(0,5));
                assertFalse(app.sample.isEnabled());
            } catch (Exception ex) { throw new AssertionError(ex); }
        });
    }
}
