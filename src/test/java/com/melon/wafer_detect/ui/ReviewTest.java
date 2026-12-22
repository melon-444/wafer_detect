package com.melon.wafer_detect.ui;

import com.melon.wafer_detect.algorithm.Detector.*;
import com.melon.wafer_detect.export.AnnotationExporter;
import com.melon.wafer_detect.export.AnnotationExporter.*;
import com.melon.wafer_detect.model.Library;
import com.melon.wafer_detect.model.Library.Type;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import javax.swing.*;
import java.awt.Rectangle;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class ReviewTest {
    @TempDir Path dir;

    @Test void reviewUpdatesTheHitAndReplacesItsSampleAcrossReloads() throws Exception {
        var lib=new Library(dir);
        Path file=dir.resolve("sample.png");
        var img=new BufferedImage(200,160,BufferedImage.TYPE_INT_RGB);
        ImageIO.write(img,"png",file.toFile());
        Rectangle site=new Rectangle(80,60,40,40);
        lib.add("HMT",false,.9,file,img,site);
        var hit=new Hit(site,site,"HMT",Kind.NORMAL,0,0,0,.92,-1);
        var result=new Result(List.of(hit),1,0,0,0,null,List.of(),200,160,3);
        var box=new Rectangle(74,58,50,26);
        var sample=lib.addReview(Type.BROKEN,file,img,site,box,90);
        var corrected=result.reviewed(0,sample);
        assertEquals(1,corrected.broken());
        assertEquals(0,corrected.normal());
        assertEquals(1,result.normal());
        assertEquals(1,sample.weight());
        assertEquals(3,sample.priority());
        assertArrayEquals(new double[]{86,96,86,46,112,46,112,96},corrected.hits().get(0).corners(),1e-8);
        var source=new Source(file,corrected);
        var render=AnnotationExporter.write(dir,List.of(source,source),new Options(Format.RENDER,false,false),n->{});
        var out=ImageIO.read(render.directory().resolve("rendered/sample_2.png").toFile());
        assertEquals(200,out.getWidth());
        assertEquals(160,out.getHeight());
        assertEquals(0xff4a58,out.getRGB(86,70)&0xffffff);
        assertEquals(0,ImageIO.read(file.toFile()).getRGB(86,70)&0xffffff);
        assertTrue(Files.readString(render.directory().resolve("measurements.csv")).contains("-1.0,-9.0,90.0"));
        var obb=AnnotationExporter.write(dir,List.of(source),new Options(Format.OBB,true,false),n->{});
        assertTrue(Files.readString(obb.directory().resolve("labels/sample.txt")).startsWith("3 0.430000000 0.600000000"));
        var restored=new Library(dir);
        var revised=restored.addReview(Type.NORMAL,file,img,site,site,0);
        assertTrue(revised.sites().isEmpty());
        assertEquals(2,new Library(dir).templates.size());
        assertFalse(Files.exists(dir.resolve(sample.id()+".png")));
        assertEquals(0,corrected.reviewed(0,revised).defects());
        assertThrows(IllegalArgumentException.class,()->restored.addReview(Type.ROTATED,file,img,site,new Rectangle(0,0,20,20),45));
        assertEquals(Type.NORMAL,new Library(dir).templates.get(1).type());
    }

    @Test void handlesResizeAlongLocalAxes() {
        var box=new Rectangle(40,30,80,40);
        for (var handle:BoxHandles.values()) {
            if (handle==BoxHandles.MOVE) continue;
            var point=handle.point(box,30,1);
            var changed=handle.drag(box,30,(point.getX()-80)/2,(point.getY()-50)/2,200,200);
            assertTrue(changed.width>80 || changed.height>40);
            var opposite=BoxHandles.values()[(handle.ordinal()+4)%8];
            assertTrue(opposite.point(box,30,1).distance(opposite.point(changed,30,1))<1);
        }
    }

    @Test void rotatedHitCanBeClickedMovedAndSaved() throws Exception {
        var lib=new Library(dir);
        SwingUtilities.invokeAndWait(()->{
            try {
                var img=new BufferedImage(200,160,BufferedImage.TYPE_INT_RGB);
                var site=new Rectangle(75,70,50,20);
                var hit=new Hit(site,site,"angle",Kind.MOVED,0,0,90,.95,-1);
                var result=new Result(List.of(hit),0,1,0,0,null,List.of(),200,160,3);
                var view=new ImageView();
                view.setSize(224,184);
                view.display(img,"");
                view.hits=result.hits();
                AtomicInteger clicked=new AtomicInteger(-1);
                view.review=clicked::set;
                send(view,MouseEvent.MOUSE_CLICKED,112,72);
                assertEquals(0,clicked.get());
                var panel=new ReviewPanel(img,hit,1);
                panel.canvas.setSize(224,184);
                panel.canvas.fit();
                send(panel.canvas,MouseEvent.MOUSE_PRESSED,112,92);
                send(panel.canvas,MouseEvent.MOUSE_DRAGGED,119,99);
                send(panel.canvas,MouseEvent.MOUSE_RELEASED,119,99);
                panel.type.setSelectedItem(Type.BACKGROUND);
                var changed=panel.save(lib,dir.resolve("review.png"),result,0);
                assertEquals(1,changed.missing());
                assertEquals(0,changed.moved());
                assertEquals(107,changed.hits().get(0).centerX());
                assertEquals(90,changed.hits().get(0).boxAngle());
            } catch (Exception ex) { throw new AssertionError(ex); }
        });
    }

    private static void send(ImageView v,int id,int x,int y) {
        v.dispatchEvent(new MouseEvent(v,id,1,0,x,y,1,false,MouseEvent.BUTTON1));
    }
}
