package com.melon.wafer_detect;

import com.melon.wafer_detect.model.Library;
import com.melon.wafer_detect.model.Library.*;
import com.melon.wafer_detect.model.LibraryStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.*;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ProfileTest {
    @TempDir Path dir;

    @Test void brightEdgesDefaultForLegacyLibrariesAndSurviveReload() throws Exception {
        new Library(dir).save();
        var path=dir.resolve("library.properties");
        var legacy=new java.util.Properties();
        try (var in=Files.newInputStream(path)) { legacy.load(in); }
        legacy.remove("brightEdges");
        legacy.setProperty("algorithm","DUAL");
        try (var out=Files.newOutputStream(path)) { legacy.store(out,null); }
        var library=new Library(dir);
        assertEquals(new EdgeSettings(true,15),library.settings.shape().edges());
        var shape=new ShapeSettings(85,3,100,70,130,155,false,3,5,new DarkSettings(),new EdgeSettings(false,24.5));
        library.settings=new Settings(10,3,1,10,1,.03,Algorithm.DUAL,shape);
        library.save();
        assertEquals(shape,new Library(dir).settings.shape());
    }

    @Test void migrationCopyDeleteAndRestartKeepLibrariesIndependent() throws Exception {
        var legacy=new Library(dir);
        var image=new BufferedImage(80,100,BufferedImage.TYPE_INT_RGB);
        var site=new Rectangle(20,20,30,40);
        legacy.add("晶粒",false,.8,dir.resolve("source.bmp"),image,site);
        legacy.addGroup("group",legacy.templates.get(0),image,List.of(site),.8);
        legacy.addReview(Type.BROKEN,dir.resolve("source.bmp"),image,site,site,0);
        Files.writeString(dir.resolve("unrelated.png"),"leave this alone");
        var store=new LibraryStore(dir);
        String name=store.active();
        assertEquals(2,store.current().templates.size());
        assertEquals(1,store.current().groups.size());
        assertEquals(Algorithm.HMT,store.current().settings.algorithm());
        assertEquals("leave this alone",Files.readString(dir.resolve("unrelated.png")));
        assertFalse(Files.exists(dir.resolve("library.properties")));
        try (var paths=Files.list(dir)) {
            assertTrue(paths.anyMatch(p->p.getFileName().toString().startsWith("legacy-") &&
                    Files.isRegularFile(p.resolve("library.properties"))));
        }
        store.create("几何对照",true);
        var copy=store.current();
        copy.remove(copy.templates.get(1));
        copy.settings=new Settings(10,3,1,10,1,.03,Algorithm.PCA,new ShapeSettings(75,5,60,60,140,160,true,5,2.5));
        copy.save();
        var restarted=new LibraryStore(dir);
        assertEquals("几何对照",restarted.active());
        assertEquals(copy.settings,restarted.current().settings);
        restarted.activate(name);
        assertEquals(2,restarted.current().templates.size());
        assertEquals(Algorithm.HMT,restarted.current().settings.algorithm());
        restarted.create("空库",false);
        assertTrue(restarted.current().templates.isEmpty());
        assertTrue(restarted.current().groups.isEmpty());
        restarted.deleteCurrent();
        assertFalse(restarted.names().contains("空库"));
        assertEquals(restarted.active(),new LibraryStore(dir).active());
        assertThrows(IOException.class,()->restarted.create("../out",false));
        assertThrows(IOException.class,()->restarted.create(name,true));
        restarted.deleteCurrent();
        assertThrows(IOException.class,restarted::deleteCurrent);
    }
}
