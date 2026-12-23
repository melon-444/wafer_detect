package com.melon.wafer_detect;

import com.melon.wafer_detect.algorithm.Detector;
import com.melon.wafer_detect.algorithm.Detector.Kind;
import com.melon.wafer_detect.model.Library.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.concurrent.CancellationException;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ShapeTest {
    private static Detector.Hit checkPair(int width,int height,double turn,EdgeSettings edges,Algorithm algorithm) {
        var image=new BufferedImage(140,140,BufferedImage.TYPE_INT_RGB);
        var g=image.createGraphics();
        g.setColor(Color.GRAY);
        g.fillRect(44,20,53,101);
        g.setColor(Color.WHITE);
        g.fillRect(55,31,31,15);
        // 保持两端中心不动，只转动下半段的亮区。
        g.translate(70.5,102.5);
        g.rotate(Math.toRadians(turn));
        g.translate(-.5,-.5);
        g.fillRect(-width/2,-height/2,width,height);
        g.dispose();
        var shape=new ShapeSettings(85,3,100,70,130,155,false,3,5,new DarkSettings(),edges);
        var settings=new Settings(10,3,1,10,1,.03,algorithm,shape);
        return Detector.detect(image,List.of(),settings,()->false).hits().get(0);
    }

    @Test void parallelEndsAndRotatedFragmentsAreDifferentDespiteIdenticalCenters() {
        var edges=new EdgeSettings();
        assertEquals(Kind.NORMAL,checkPair(31,15,0,edges,Algorithm.DUAL).kind());
        var split=checkPair(31,15,90,edges,Algorithm.DUAL);
        assertEquals(Kind.BROKEN,split.kind());
        assertEquals(Detector.Motion.NONE,split.motion());
        assertTrue(split.template().contains("90"));
        assertEquals(Kind.NORMAL,checkPair(31,15,90,new EdgeSettings(false,15),Algorithm.DUAL).kind());
        assertEquals(Kind.NORMAL,checkPair(31,15,90,new EdgeSettings(true,90),Algorithm.DUAL).kind());
        assertEquals(Kind.NORMAL,checkPair(31,15,90,edges,Algorithm.PCA).kind());
        assertEquals(Kind.NORMAL,checkPair(31,15,90,edges,Algorithm.RECTANGLE).kind());
    }

    @Test void edgeToleranceIsIndependentOfPoseAndIgnoresUnreliableEdges() {
        assertEquals(Kind.BROKEN,checkPair(31,15,28,new EdgeSettings(true,15),Algorithm.DUAL).kind());
        assertEquals(Kind.NORMAL,checkPair(31,15,28,new EdgeSettings(true,40),Algorithm.DUAL).kind());
        assertEquals(Kind.NORMAL,checkPair(19,19,45,new EdgeSettings(),Algorithm.DUAL).kind());
        assertEquals(Kind.NORMAL,checkPair(31,15,178,new EdgeSettings(),Algorithm.DUAL).kind());
        assertThrows(IllegalArgumentException.class,()->new EdgeSettings(true,91));
        assertThrows(IllegalArgumentException.class,()->new EdgeSettings(true,Double.NaN));
    }

    static BufferedImage sample() {
        var image=new BufferedImage(320,330,BufferedImage.TYPE_INT_RGB);
        for (int row=0;row<3;row++) for (int col=0;col<3;col++) {
            int i=3*row+col;
            if (i==4) continue;
            var g=image.createGraphics();
            g.translate(60+100*col+(i==8?9:0),60+100*row);
            g.rotate(Math.toRadians(i==2?-34:i==3?15:0));
            g.setColor(Color.GRAY);
            g.fillRect(-17,-30,34,i==6?27:60);
            g.setColor(Color.WHITE);
            g.fillRect(-9,-25,18,10);
            if (i!=6) g.fillRect(-9,15,18,10);
            g.dispose();
        }
        return image;
    }

    @Test void geometryNeedsNoReferencesAndFindsBothAngleSigns() {
        for (var a:List.of(Algorithm.RECTANGLE,Algorithm.PCA,Algorithm.DUAL)) {
            var settings=new Settings(10,3,1,10,1,.03,a,new ShapeSettings());
            var image=sample();
            var result=Detector.detect(image,List.of(),settings,()->false);
            assertEquals(9,result.hits().size(),a.toString());
            assertEquals(Kind.BROKEN,result.hits().get(6).kind());
            assertEquals(Kind.MISSING,result.hits().get(4).kind());
            assertEquals(Kind.MOVED,result.hits().get(8).kind());
            assertEquals(Detector.Motion.SHIFT,result.hits().get(8).motion());
            assertTrue(result.hits().get(2).motion().rotated());
            assertEquals(34,result.hits().get(2).angle(),2);
            assertEquals(-15,result.hits().get(3).angle(),2);
            assertEquals(4,result.normal());
            assertEquals(3,result.moved());
            assertThrows(CancellationException.class,()->Detector.detect(image,List.of(),settings,()->true));
        }
    }

    @Test void dualRequiresTwoBrightEnds() {
        var image=sample();
        var g=image.createGraphics();
        g.setColor(Color.GRAY);g.fillRect(51,75,18,10);g.dispose();
        var s=new Settings(10,3,1,10,1,.03,Algorithm.DUAL,new ShapeSettings());
        assertEquals(Kind.BROKEN,Detector.detect(image,List.of(),s,()->false).hits().get(0).kind());
        assertThrows(IllegalArgumentException.class,()->new ShapeSettings(60,4,20,70,130,120,false,3,3));
    }
}
