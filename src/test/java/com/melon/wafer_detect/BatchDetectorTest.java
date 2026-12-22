package com.melon.wafer_detect;

import com.melon.wafer_detect.algorithm.BatchDetector;
import com.melon.wafer_detect.algorithm.Detector;
import com.melon.wafer_detect.algorithm.InspectionEngine;
import com.melon.wafer_detect.model.Library;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class BatchDetectorTest {
    @TempDir Path dir;

    @Test void customEngineReceivesOriginalColorAndFailuresStayLocal() throws Exception {
        var image=new BufferedImage(12,9,BufferedImage.TYPE_INT_RGB);
        image.setRGB(4,3,0xff3388dd);
        var first=dir.resolve("first.png");
        var second=dir.resolve("second.png");
        for (var path:List.of(first,second)) ImageIO.write(image,"png",path.toFile());
        var results=new ConcurrentHashMap<Path,Detector.Result>();
        InspectionEngine engine=(path,original,execution)->{
            assertEquals(0xff3388dd,original.getRGB(4,3));
            assertEquals(1,execution.threads());
            assertNull(execution.pool());
            if (path.equals(first)) throw new java.io.IOException("backend failure");
            return new Detector.Result(List.of(),0,0,0,0,null,List.of(),12,9,3);
        };
        BatchDetector.run(List.of(first,second),engine,new Library.Parallelism(1,1),()->false,results::put);
        assertEquals("backend failure",results.get(first).error());
        assertTrue(results.get(second).ok());
        assertEquals(12,results.get(second).width());
    }

    @Test void parallelMatchesSerialPreservesOrderAndIsolatesFailedImages() throws Exception {
        var lib=new Library(dir);
        var image=new BufferedImage(200,100,BufferedImage.TYPE_INT_RGB);
        var random=new java.util.Random(23);
        for(int y=0;y<100;y++)for(int x=0;x<200;x++)image.setRGB(x,y,random.nextInt());
        var first=dir.resolve("a.png");
        var second=dir.resolve("b.png");
        var bad=dir.resolve("missing.png");
        ImageIO.write(image,"png",first.toFile());
        ImageIO.write(image,"png",second.toFile());
        lib.add("normal",false,.65,first,image,new Rectangle(2,2,15,15));
        lib.add("crack",Library.Type.BROKEN,.9,1,20,first,image,new Rectangle(42,22,15,15));
        for(int i=1;i<50;i++)lib.templates.get(0).sites().add(new Rectangle(2+i%10*20,2+i/10*20,15,15));
        lib.parallelism=new Library.Parallelism(2,3);
        lib.save();
        assertEquals(lib.parallelism,new Library(dir).parallelism);
        var baseline=Detector.detect(Detector.read(first),lib.templates,lib.settings,()->false);
        var results=new ConcurrentHashMap<Path,Detector.Result>();
        BatchDetector.run(List.of(first,bad,second),lib.templates,List.of(),lib.settings,lib.parallelism,
                ()->false,(path,r)->assertNull(results.put(path,r)));
        assertEquals(3,results.size());
        assertFalse(results.get(bad).ok());
        assertEquals(baseline,results.get(first));
        assertEquals(baseline,results.get(second));
        var polls=new AtomicInteger();
        BatchDetector.run(List.of(first,second),lib.templates,List.of(),lib.settings,new Library.Parallelism(1,3),
                ()->polls.incrementAndGet()>10,(p,r)->fail("cancelled image was published"));
        assertTrue(polls.get()>10);
        assertThrows(IllegalArgumentException.class,()->new Library.Parallelism(0,2));
    }
}
