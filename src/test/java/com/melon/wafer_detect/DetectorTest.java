package com.melon.wafer_detect;

import com.melon.wafer_detect.algorithm.Detector;
import com.melon.wafer_detect.model.Library;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CancellationException;
import static org.junit.jupiter.api.Assertions.*;
import static com.melon.wafer_detect.algorithm.Detector.Kind.*;

class DetectorTest {
    @TempDir Path dir;

    @Test void classifiesEverySiteOnce() throws Exception {
        var lib=new Library(dir);
        var image=new BufferedImage(505,90,BufferedImage.TYPE_INT_RGB);
        var die=new BufferedImage(45,45,BufferedImage.TYPE_INT_RGB);
        Graphics2D g=die.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(5,4,10,36);
        g.fillRect(14,30,26,10);
        g.fillRect(23,6,13,9);
        g.dispose();
        g=image.createGraphics();
        g.drawImage(die,10,20,null);
        g.drawImage(die,86,20,null);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.rotate(Math.toRadians(-8),172.5,42.5);
        g.drawImage(die,150,20,null);
        g.rotate(Math.toRadians(8),172.5,42.5);
        g.setColor(Color.WHITE);
        g.fillRect(290,20,45,45);
        g.drawImage(die,363,20,null);
        g.rotate(Math.toRadians(6),447.5,46.5);
        g.drawImage(die,425,24,null);
        g.dispose();
        var file=dir.resolve("源图.bmp");
        lib.add("标准",false,.95,file,image,new Rectangle(10,20,45,45));
        lib.add("背景",true,.95,file,image,new Rectangle(220,20,45,45));
        for(int x:new int[]{80,150,220,290,360,430}) lib.templates.get(0).sites().add(new Rectangle(x,20,45,45));
        lib.save();
        var loaded=new Library(dir);
        var r=Detector.detect(image,loaded.templates,loaded.settings,()->false);
        assertEquals(List.of(NORMAL,MOVED,MOVED,MISSING,BROKEN,NORMAL,MOVED),
                r.hits().stream().map(Detector.Hit::kind).toList());
        assertEquals(5,r.defects());
        assertEquals(6,r.hits().get(1).dx());
        assertEquals(8,r.hits().get(2).angle(),1);
        assertEquals(2,r.normal());
        assertEquals(3,r.moved());
        var both=r.hits().get(6);
        assertEquals(-6,both.angle(),1);
        assertEquals(-5,both.dx());
        assertEquals(4,both.dy());
        assertEquals(447.5,both.centerX());
        assertEquals(46.5,both.centerY());
        assertEquals(1,r.missing());
        assertEquals(1,r.broken());
        assertThrows(CancellationException.class,()->Detector.detect(image,lib.templates,lib.settings,()->true));
        assertThrows(IllegalArgumentException.class,()->Detector.detect(die,lib.templates,lib.settings,()->false));
    }

    @Test void rejectsImpossibleSearchParameters() {
        assertThrows(IllegalArgumentException.class,()->new Library.Settings(2,3,1,10,1));
        assertThrows(IllegalArgumentException.class,()->new Library.Settings(10,3,1,10,0));
    }
}
