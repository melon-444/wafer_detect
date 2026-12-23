package com.melon.wafer_detect;

import com.melon.wafer_detect.algorithm.Detector;
import com.melon.wafer_detect.model.Library.*;
import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class DarkTest {
    @Test void faintHorizontalRemnantsNeedNoBrightContour() {
        var image=ShapeTest.sample();
        var g=image.createGraphics();
        g.setColor(new Color(48,48,48));
        g.fillRect(149,158,22,6);
        g.dispose();
        for (Algorithm method:List.of(Algorithm.RECTANGLE,Algorithm.PCA,Algorithm.DUAL)) {
            for (boolean enabled:List.of(true,false)) {
                var dark=new DarkSettings(enabled,5.9,10000,1,5,true);
                var s=new Settings(10,3,1,10,1,.03,method,new ShapeSettings(85,3,100,70,130,155,false,3,3,dark));
                var r=Detector.detect(image,List.of(),s,()->false);
                assertEquals(enabled?Detector.Kind.DARK:Detector.Kind.MISSING,r.hits().get(4).kind());
                assertEquals(enabled,r.darkEnabled());
                assertEquals(enabled?1:0,r.dark());
                assertEquals(1,r.directBroken());
                assertEquals(r.directBroken()+r.dark(),r.broken());
                assertEquals(5,r.defects());
            }
        }
    }
}
