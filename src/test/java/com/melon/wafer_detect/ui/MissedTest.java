package com.melon.wafer_detect.ui;
import com.melon.wafer_detect.algorithm.Detector.*;
import java.awt.Rectangle;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MissedTest {
    @Test void additionsPreserveCountsAndRejectDuplicates() {
        var boxes=MissedPanel.split(new Rectangle(0,0,101,40),3,null);
        assertEquals(101,boxes.stream().mapToInt(b->b.width).sum());
        var result=new Result(List.of(),0,0,0,0,null,List.of(),120,50,3);
        var hits=boxes.stream().map(b->new Hit(b,b,"",Kind.BROKEN,0,0,0,0,0)).toList();
        var updated=result.append(hits,null);
        assertEquals(3,updated.defects());
        assertThrows(IllegalArgumentException.class,()->updated.append(hits,null));
        assertTrue(result.hits().isEmpty());
    }
}
