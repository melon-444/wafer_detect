package com.melon.wafer_detect.algorithm;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SpacingTest {
    @Test void onlyTheDominantDistanceVotes() {
        assertEquals(247,GroupMatcher.dominantOffset(new double[]{206,246,245,248,204,249},6,7,3));
        assertEquals(-247,GroupMatcher.dominantOffset(new double[]{-246,-247,-248,-207},4,5,3));
    }

    @Test void tiesAndWeakSupportDoNotProduceAnOffset() {
        assertTrue(Double.isNaN(GroupMatcher.dominantOffset(new double[]{206,207,246,248},4,4,3)));
        assertTrue(Double.isNaN(GroupMatcher.dominantOffset(new double[]{246,247},2,12,3)));
        assertTrue(Double.isNaN(GroupMatcher.dominantOffset(new double[]{247},1,1,3)));
    }
}
