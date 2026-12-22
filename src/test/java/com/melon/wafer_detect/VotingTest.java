package com.melon.wafer_detect;

import com.melon.wafer_detect.algorithm.Detector;
import com.melon.wafer_detect.model.Library;
import com.melon.wafer_detect.model.TemplateCrop;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;

import static com.melon.wafer_detect.model.Library.Type.*;
import static org.junit.jupiter.api.Assertions.*;

class VotingTest {
    @TempDir Path dir;
    final Rectangle site=new Rectangle(25,21,20,28);

    private BufferedImage sample(int value) {
        var image=new BufferedImage(72,72,BufferedImage.TYPE_INT_RGB);
        for (int y=0;y<72;y++) for (int x=0;x<72;x++) image.setRGB(x,y,value*0x010101);
        return image;
    }

    private Detector.Hit detect(Library lib,BufferedImage image) {
        var result=Detector.detect(image,lib.templates,lib.groups,lib.settings,()->false);
        assertEquals(1,result.hits().size());
        return result.hits().get(0);
    }

    @Test void onlyQualifyingTemplatesVoteOnceAndWeightsAreSummedByType() throws Exception {
        var lib=new Library(dir);
        var image=sample(100);
        lib.add("reference",NORMAL,.8,1,0,dir,image,site);
        lib.add("crack A",BROKEN,.8,.65,0,dir,sample(120),site);
        lib.add("crack B",BROKEN,.8,.55,0,dir,sample(110),site);
        lib.add("below threshold",BACKGROUND,.99,50,0,dir,sample(130),site);
        lib.add("turn",ROTATED,.9,.7,0,dir,image,site);
        lib.add("shift",SHIFTED,.9,.7,0,dir,image,site);
        var saved=new Library(dir);
        assertEquals(1,saved.templates.stream().mapToInt(t->t.sites().size()).sum());
        assertThrows(IllegalArgumentException.class,()->saved.addGroup("bad",saved.templates.get(1),image,List.of(site),.7));
        var hit=detect(saved,image);
        assertEquals(Detector.Kind.BROKEN,hit.kind());
        assertEquals("crack B",hit.template());
        assertEquals(List.of(BROKEN,NORMAL,ROTATED,SHIFTED),hit.votes().stream().map(Detector.Vote::type).toList());
        assertEquals(1.2,hit.votes().get(0).weight());
        assertEquals(1,hit.votes().get(1).weight());
        saved.templates.set(3,saved.templates.get(3).tuned(.8,2));
        assertEquals(Detector.Kind.MISSING,detect(saved,image).kind());
        assertThrows(IllegalArgumentException.class,()->saved.templates.get(0).tuned(.9,0));
    }

    @Test void tiedDecimalWeightsUsePeakSimilarityThenStableTypeOrder() throws Exception {
        var lib=new Library(dir);
        var image=sample(100);
        lib.add("a",BROKEN,.8,.1,0,dir,sample(110),site);
        lib.add("b",BROKEN,.8,.2,0,dir,sample(110),site);
        lib.add("normal",NORMAL,.8,.3,0,dir,image,site);
        assertEquals(Detector.Kind.NORMAL,detect(lib,image).kind());
        assertEquals(Detector.Kind.BROKEN,detect(lib,sample(110)).kind());
        lib.add("shift",SHIFTED,.9,.3,0,dir,image,site);
        assertEquals(Detector.Kind.NORMAL,detect(lib,image).kind());
    }

    @Test void rotatedLabelKeepsOnlySelectedPixelsAndReportsPose() throws Exception {
        var lib=new Library(dir);
        var image=sample(10);
        var texture=new java.util.Random(1729);
        for (int y=7;y<62;y++) for(int x=7;x<62;x++)
            image.setRGB(x,y,texture.nextInt(256)*0x010101);
        lib.add("normal",false,.65,dir,image,site);
        lib.add("angled",ROTATED,.999,2,32.5,dir,image,site);
        var saved=new Library(dir);
        var rotated=saved.templates.get(1);
        assertEquals(32.5,rotated.angle());
        assertEquals(0,rotated.image().getRGB(0,0)>>>24);
        var bounds=TemplateCrop.outline(site,32.5).getBounds();
        image.setRGB(bounds.x,bounds.y,0);
        var shifted=sample(0);
        var g=shifted.createGraphics();
        g.drawImage(image,4,-2,null);
        g.dispose();
        var hit=detect(saved,shifted);
        assertEquals(Detector.Kind.MOVED,hit.kind());
        assertEquals(32.5,hit.angle());
        assertEquals(4,hit.dx());
        assertEquals(-2,hit.dy());
        assertEquals("angled",hit.template());
        assertEquals(1,hit.votes().get(0).score(),.001);
        assertThrows(IllegalArgumentException.class,()->saved.add("outside",ROTATED,.8,2,45,dir,image,new Rectangle(0,0,10,10)));
    }

    @Test void shiftCanWinWithinToleranceAndOtherHmtsCanVoteAtTheSameSite() throws Exception {
        var lib=new Library(dir);
        var image=sample(100);
        lib.add("A",NORMAL,.8,.6,0,dir,image,site);
        lib.add("B",NORMAL,.8,.6,0,dir,image,new Rectangle(2,2,20,28));
        lib.add("shift",SHIFTED,.8,1,0,dir,image,site);
        lib.templates.get(1).sites().clear();
        assertEquals(Detector.Kind.NORMAL,detect(lib,image).kind());
        lib.templates.set(2,lib.templates.get(2).tuned(.8,2));
        var hit=detect(lib,image);
        assertEquals(Detector.Kind.MOVED,hit.kind());
        assertEquals(0,hit.dx());
        assertEquals(SHIFTED,hit.votes().get(0).type());
    }

    @Test void legacyFlagsSupplyTypeAndUnitWeight() throws Exception {
        var lib=new Library(dir);
        lib.add("normal",false,.9,dir,sample(120),site);
        lib.add("blank",true,.9,dir,sample(0),site);
        Properties p=new Properties();
        var index=dir.resolve("library.properties");
        try (var stream=Files.newInputStream(index)) { p.load(stream); }
        p.keySet().removeIf(k->k.toString().matches(".*[.](angle|type|weight)"));
        try (var stream=Files.newOutputStream(index)) { p.store(stream,"legacy"); }
        var loaded=new Library(dir);
        assertEquals(List.of(NORMAL,BACKGROUND),loaded.templates.stream().map(Library.Template::type).toList());
        assertTrue(loaded.templates.stream().allMatch(t->t.angle()==0 && t.weight()==1));
        assertEquals(Detector.Kind.MISSING,detect(loaded,sample(0)).kind());
    }
}
