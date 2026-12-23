package com.melon.wafer_detect.algorithm;

import com.melon.wafer_detect.algorithm.Detector.*;
import com.melon.wafer_detect.export.BoxRenderer;
import org.junit.jupiter.api.Test;
import java.awt.Rectangle;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MotionTest {
    @Test void angleAndPositionHaveIndependentInclusiveTolerances() {
        assertEquals(Motion.NONE,Motion.assess(5,-5,.15,5,5,null));
        assertEquals(Motion.NONE,Motion.assess(-5,5,-5,5,5,null));
        assertEquals(Motion.ROTATION,Motion.assess(0,1,5.01,5,5,null));
        assertEquals(Motion.BOTH,Motion.assess(-6,1,-5.01,5,5,null));
        var box=new Rectangle(2919,1405,38,65);
        var hit=new Hit(new Rectangle(2911,1398,41,67),box,"",Kind.MOVED,7,6,.494646,
                Double.NaN,-1,List.of(),null,Motion.assess(7,6,.494646,5,5,null));
        assertEquals(Motion.SHIFT,hit.motion());
        assertEquals("Δ(+7,+6) px",BoxRenderer.motionLabel(hit));
        assertEquals(.494646,hit.boxAngle());
    }

    @Test void groupEvidenceIsDistinctFromIndividualDisplacement() {
        var axis=new GroupMatcher.Axis(10,0,6);
        var owner=new GroupMatcher.Match("g","h",new Rectangle(),List.of(),1,18,10,axis,axis,false,true);
        assertEquals(Motion.GROUP,Motion.assess(0,0,.15,5,5,owner));
        assertEquals(Motion.GROUP_ROTATION,Motion.assess(0,0,-6,5,5,owner));
    }
}
