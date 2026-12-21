package com.melon.wafer_detect;

import com.melon.wafer_detect.model.LayoutMap.Cell;
import com.melon.wafer_detect.model.Library;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class LayoutTest {
    @Test void gapsDirectionAndManualLocation(@TempDir Path root) throws Exception {
        var library=new Library(root);
        var m=library.map;
        m.first=151;
        m.cols=5;
        m.rows=3;
        Path first=root.resolve("00151_0_0.bmp"), second=root.resolve("00156_0_0.bmp");
        assertEquals(new Cell(1,1),m.locate(first));
        assertEquals(new Cell(1,3),m.locate(root.resolve("00153_0_0.bmp")));
        assertEquals(new Cell(2,1),m.locate(second));
        assertNull(m.locate(root.resolve("00150.bmp")));
        assertNull(m.locate(root.resolve("00166.bmp")));
        assertNull(m.locate(root.resolve("未知.bmp")));
        m.snake=true;
        assertEquals(new Cell(2,5),m.locate(second));
        m.reverseX=m.reverseY=true;
        assertEquals(new Cell(3,5),m.locate(first));
        assertEquals(new Cell(2,1),m.locate(second));
        m.overrides.put(first,new Cell(2,3));
        library.save();
        var restored=new Library(root);
        assertEquals(new Cell(2,3),restored.map.locate(first));
        restored.map.overrides.clear();
        assertEquals(new Cell(3,5),restored.map.locate(first));
    }
}
