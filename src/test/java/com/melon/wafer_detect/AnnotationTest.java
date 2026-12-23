package com.melon.wafer_detect;

import com.google.gson.JsonParser;
import com.melon.wafer_detect.algorithm.Detector.*;
import com.melon.wafer_detect.export.AnnotationExporter;
import com.melon.wafer_detect.export.AnnotationExporter.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.xml.parsers.DocumentBuilderFactory;
import java.awt.Rectangle;
import java.nio.file.*;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class AnnotationTest {
    @TempDir Path temp;
    private final Hit moved=new Hit(new Rectangle(10,20,20,10),new Rectangle(16,23,20,10),
            "晶粒,一",Kind.MOVED,6,3,90,.97,-1);
    private final Hit normal=new Hit(new Rectangle(70,30,10,10),new Rectangle(70,30,10,10),
            "晶粒",Kind.NORMAL,0,0,0,.99,-1);
    private final Hit missing=new Hit(new Rectangle(5,3,10,10),new Rectangle(5,3,10,10),
            "晶粒",Kind.MISSING,7,1,-10,.3,.99);
    private final Source source=new Source(Path.of("样本&1.bmp"),new Result(List.of(moved,normal,missing),
            1,1,1,0,null,List.of(),100,80,3));

    private Path write(Format format) throws Exception {
        var summary=AnnotationExporter.write(temp,List.of(source,new Source(Path.of("bad"),Result.failed("bad"))),
                new Options(format,true,false),n->assertEquals(1,n));
        assertEquals(3,summary.annotations());
        assertEquals(1,summary.images());
        var csv=Files.readAllLines(summary.directory().resolve("measurements.csv"));
        assertTrue(csv.get(1).contains("26.0,28.0,20.0,25.0,6,3,90.0"));
        assertTrue(csv.get(3).endsWith("8.0,,,,0.3"));
        return summary.directory();
    }

    @Test void yoloAndRotation() throws Exception {
        Path label=Path.of("labels/样本&1.txt");
        var row=Files.readAllLines(write(Format.YOLO).resolve(label)).get(0);
        assertEquals("1 0.260000000 0.350000000 0.100000000 0.250000000",row);
        String[] pts=Files.readAllLines(write(Format.OBB).resolve(label)).get(0).split(" ");
        assertEquals(9,pts.length);
        assertEquals(.21,Double.parseDouble(pts[1]),1e-8);
        assertEquals(.475,Double.parseDouble(pts[2]),1e-8);
        assertEquals(.225,Double.parseDouble(pts[4]),1e-8);
        assertArrayEquals(new double[]{5,3,15,3,15,13,5,13},missing.corners());
    }

    @Test void darkLabelsAreAppendedAndConsistentAcrossFormats() throws Exception {
        var broken=new Hit(moved.box(),moved.box(),"a",Kind.BROKEN,0,0,0,Double.NaN,-1);
        var dark=new Hit(normal.box(),normal.box(),"b",Kind.DARK,0,0,0,Double.NaN,-1);
        var split=new Source(Path.of("sample.bmp"),Result.classified(List.of(broken,dark),true,List.of(),100,80,3));
        for (var format:List.of(Format.YOLO,Format.OBB,Format.COCO,Format.VOC)) {
            var dir=AnnotationExporter.write(temp,List.of(source,split),new Options(format,false,false),n->{}).directory();
            assertEquals(List.of("shifted_or_rotated","missing","broken","dark_die"),Files.readAllLines(dir.resolve("classes.txt")));
            var csv=Files.readAllLines(dir.resolve("measurements.csv"));
            assertTrue(csv.get(3).contains(",broken,"));
            assertTrue(csv.get(4).contains(",dark_die,"));
            switch (format) {
                case YOLO,OBB -> {
                    var rows=Files.readAllLines(dir.resolve("labels/sample.txt"));
                    assertTrue(rows.get(0).startsWith("2 "));
                    assertTrue(rows.get(1).startsWith("3 "));
                }
                case COCO -> {
                    var doc=JsonParser.parseString(Files.readString(dir.resolve("annotations/instances.json"))).getAsJsonObject();
                    var categories=doc.getAsJsonArray("categories");
                    var annotations=doc.getAsJsonArray("annotations");
                    for (int i=2;i<4;i++) {
                        assertEquals(i==2?"broken":"dark_die",categories.get(i).getAsJsonObject().get("name").getAsString());
                        assertEquals(i+1,annotations.get(i).getAsJsonObject().get("category_id").getAsInt());
                    }
                }
                case VOC -> {
                    var xml=DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(dir.resolve("Annotations/sample.xml").toFile());
                    var names=xml.getElementsByTagName("name");
                    assertEquals("broken",names.item(0).getTextContent());
                    assertEquals("dark_die",names.item(1).getTextContent());
                }
            }
        }
    }

    @Test void zeroDarkHitsStillUseTheClassListOfTheCapturedSettings() throws Exception {
        for (boolean enabled:List.of(false,true)) {
            var r=Result.classified(List.of(normal),enabled,List.of(),100,80,3);
            var dir=AnnotationExporter.write(temp,List.of(new Source(source.file(),r)),new Options(Format.YOLO,true,false),n->{}).directory();
            var names=Files.readAllLines(dir.resolve("classes.txt"));
            assertEquals(enabled?5:4,names.size());
            assertEquals("broken",names.get(3));
            if (enabled) assertEquals("dark_die",names.get(4));
        }
    }

    @Test void cocoAndVocCoordinates() throws Exception {
        var root=JsonParser.parseString(Files.readString(write(Format.COCO).resolve("annotations/instances.json"))).getAsJsonObject();
        var anno=root.getAsJsonArray("annotations").get(0).getAsJsonObject();
        assertEquals(2,anno.get("category_id").getAsInt());
        assertEquals("[21.0,18.0,10.0,20.0]",anno.get("bbox").toString());
        assertEquals(200,anno.get("area").getAsInt());
        var doc=DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(write(Format.VOC).resolve("Annotations/样本&1.xml").toFile());
        assertEquals("样本&1.bmp",doc.getElementsByTagName("filename").item(0).getTextContent());
        assertEquals("22",doc.getElementsByTagName("xmin").item(0).getTextContent());
        assertEquals("38",doc.getElementsByTagName("ymax").item(0).getTextContent());
    }

    @Test void emptyNegativesSameStemAndCopies() throws Exception {
        var file=Files.writeString(temp.resolve("样本&1.png"),"test bytes");
        var other=Files.writeString(temp.resolve("样本&1.bmp"),"more bytes");
        var output=AnnotationExporter.write(temp,List.of(
                new Source(file,new Result(List.of(normal),1,0,0,0,null,List.of(),100,80,3)),
                new Source(other,source.result())),new Options(Format.YOLO,false,true),i->{});
        assertEquals(2,output.annotations());
        assertEquals("",Files.readString(output.directory().resolve("labels/样本&1.txt")));
        assertTrue(Files.readString(output.directory().resolve("labels/样本&1_2.txt")).startsWith("0 "));
        assertEquals(-1,Files.mismatch(other,output.directory().resolve("images/样本&1_2.bmp")));
    }
}
