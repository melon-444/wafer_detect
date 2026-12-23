package com.melon.wafer_detect;

import com.melon.wafer_detect.algorithm.*;
import com.melon.wafer_detect.model.*;
import com.melon.wafer_detect.model.LayoutMap.Cell;
import com.melon.wafer_detect.model.WaferLayout.*;
import com.melon.wafer_detect.model.Library.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.*;

class PhysicalLayoutTest {
    @Test void previewUsesDistinctPhysicalFieldsEvenWithSparseFileNames() {
        LayoutMap m=new LayoutMap();
        for (int n:new int[]{1,109,600,24}) {
            var files=java.util.stream.IntStream.range(0,n).mapToObj(i->Path.of("image-"+i+".bmp")).toList();
            m.prepare(files);
            assertTrue(m.automatic());
            assertFalse(m.projects());
            assertEquals(n,files.stream().map(m::locate).filter(Objects::nonNull).distinct().count());
            assertTrue(files.stream().map(m::center).allMatch(p->Math.hypot(p.x(),p.y())<=50.81));
        }
    }
    @TempDir Path dir;

    @Test void compactPathAndLegacySettingsSurviveReload() throws Exception {
        var lib=new Library(dir);
        var m=lib.map;
        var p=new Plan();
        assertEquals(101.6,p.diameter(),1e-9);
        m.first=151;
        m.snake=true;
        m.configure(new WaferLayout(p));
        assertTrue(m.path().size()<m.layout().rows*m.layout().cols);
        assertEquals(m.path().get(2),m.locate(Path.of("00153.bmp")));
        assertTrue(m.path().stream().allMatch(c->m.layout().count(c)>0));
        assertTrue(m.path().stream().filter(c->c.row()==2).findFirst().orElseThrow().col()>1);
        int previousSize=m.path().size();
        m.overrides.put(Path.of("a.bmp"),new Cell(2,2));
        var dark=new DarkSettings(false,4.3,5.6,.8,2,true);
        lib.settings=new Settings(10,3,1,10,1,.03,Algorithm.PCA,new ShapeSettings(85,3,100,70,130,155,false,3,3,dark));
        lib.save();
        var loaded=new Library(dir);
        assertEquals(dark,loaded.settings.shape().dark());
        assertEquals(previousSize,loaded.map.path().size());
        assertEquals(new Cell(2,2),loaded.map.locate(Path.of("a.bmp")));
        loaded.map.configure(null);
        loaded.save();
        var inactive=new Library(dir);
        assertNull(inactive.map.layout());
        assertEquals(p,inactive.map.savedPlan);
        assertEquals(new Cell(1,1),inactive.map.locate(Path.of("151.bmp")));
    }

    @Test void stageCoordinatesAndAffineFit() throws Exception {
        Path csv=dir.resolve("coords.csv");
        Files.writeString(csv,"file,x,y,X,Y\na,10,10,0,0\nb,10,11,1,0\nc,11,10,0,-1\nd,13,14\n");
        var imported=StageImport.read(csv);
        assertEquals(3,imported.anchors());
        assertEquals(0,imported.rms(),1e-8);
        assertEquals(4,imported.centers().get("d").x(),1e-8);
        assertEquals(-3,imported.centers().get("d").y(),1e-8);
        Files.writeString(csv,"a,1,1,1,2\nb,2,2,2,3\nc,3,3,3,4");
        assertThrows(java.io.IOException.class,()->StageImport.read(csv));
    }

    @Test void fitRecoversTripletsAndTheirImageCoordinates() {
        var groups=new ArrayList<GroupMatcher.Match>();
        for (int y=50;y<300;y+=100) for (int x=50;x<300;x+=100) {
            var boxes=new ArrayList<java.awt.Rectangle>();
            for (int dx:new int[]{-25,0,25}) boxes.add(new java.awt.Rectangle(x+dx-5,y-10,10,20));
            groups.add(new GroupMatcher.Match("triplet","hmt",new java.awt.Rectangle(x-30,y-10,60,20),
                    boxes,1,x,y,null,null,false,false));
        }
        var result=new Detector.Result(List.of(),0,0,0,0,null,groups,300,300,1);
        var p=new Plan(20,0,3,3,3,.75,.3,.6,0,0,0,9,9,9,9,true,true,List.of(),Map.of());
        var fit=LatticeFit.estimate(result,new Point(0,0),p);
        assertEquals(3,fit.count());
        assertEquals(.75,fit.spacing(),1e-8);
        assertEquals(3,fit.pitchX(),1e-8);
        assertEquals(3,fit.pitchY(),1e-8);
        assertEquals(0,fit.offsetX(),1e-8);
        var targets=new WaferLayout(p).targets(new Point(0,0),300,300);
        assertEquals(groups.stream().flatMap(g->g.sites().stream()).toList(),targets.stream().map(Target::box).toList());
    }

    @Test void brushRestoresSitesWithoutExtendingTheWafer() {
        var empty=new Zone(false,3,List.of(new Point(-9,0),new Point(9,0)));
        var restore=new Zone(true,1,List.of(new Point(0,0)));
        var p=new Plan(10,1,3,10,1,1,1,2,0,0,0,10,10,10,10,true,false,List.of(empty,restore),Map.of());
        var layout=new WaferLayout(p);
        assertEquals(1,layout.total);
        assertEquals(1,layout.count(new Cell(1,1)));
    }

    @Test void maskAndProjectionWithOverlap() throws Exception {
        var zone=new Zone(false,0,List.of(new Point(-1,-1),new Point(-1,1),new Point(1,1),new Point(1,-1)));
        var stage=Map.of("one.png",new Point(-1,0),"two.png",new Point(1,0));
        var p=new Plan(10,0,3,10,1,1,1,2,0,0,0,10,10,8,8,false,true,List.of(zone),stage);
        var lib=new Library(dir);
        lib.map.configure(new WaferLayout(p));
        lib.save();
        var map=new Library(dir).map;
        assertEquals(p,map.layout().plan);
        assertEquals(2,map.layout().total);
        assertEquals(1,map.layout().targets(new Point(2,0),200,200).size());
        assertEquals(new Point(-1,0),map.center(Path.of("one.png")));
        var files=List.of(dir.resolve("one.png"),dir.resolve("two.png"),dir.resolve("unknown.png"));
        for (var file:files) ImageIO.write(new BufferedImage(200,200,BufferedImage.TYPE_INT_RGB),"png",file.toFile());
        var results=new ConcurrentHashMap<Path,Detector.Result>();
        BatchDetector.run(files,List.of(),List.of(),new Settings(10,3,1,10,1,.03,Algorithm.PCA,new ShapeSettings()),
                new Parallelism(2,1),()->false,results::put,map);
        assertEquals(2,results.get(files.get(0)).missing());
        assertEquals(2,results.get(files.get(1)).missing());
        assertFalse(results.get(files.get(2)).ok());
        var summary=WaferTotals.compute(map,files,results);
        assertEquals(2,summary.missing());
        assertEquals(2,summary.duplicates());
        assertEquals(0,summary.unseen());
        // 同一晶位在两个视场出现，人工复查优先，两个断裂子类各计一次。
        var first=results.get(files.get(0));
        var image=Detector.read(files.get(0));
        for (int i=0;i<2;i++) {
            var box=first.hits().get(i).expected();
            var sample=lib.addReview(Library.Type.BROKEN,files.get(0),image,box,box,0);
            first=first.reviewed(i,sample,i==0);
        }
        results.put(files.get(0),first);
        summary=WaferTotals.compute(map,files,results);
        assertEquals(1,summary.directBroken());
        assertEquals(1,summary.dark());
        assertEquals(2,summary.broken());
        assertEquals(0,summary.missing());
    }
}
