package com.melon.wafer_detect.algorithm;

import com.melon.wafer_detect.model.*;
import com.melon.wafer_detect.model.GroupPlan.*;
import org.junit.jupiter.api.Test;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class GroupPositionTest {
    private final Library.Group g=new Library.Group("a","a","h",new BufferedImage(40,20,1),
            List.of(new Rectangle(0,0,10,20),new Rectangle(15,0,10,20),new Rectangle(30,0,10,20)),.7);

    @Test void rectangleRestoresWholeMissingRowAndColumn() {
        var peaks=new ArrayList<GroupMatcher.Match>();
        for(int y=10;y<500;y+=100) for(int x=10;x<500;x+=100) {
            if(x==210 || y==210) continue;
            var m=GroupPositioning.at(g,x,y,500,500);
            peaks.add(new GroupMatcher.Match("a","h",m.box(),m.sites(),1,m.x(),m.y(),m.column(),m.row(),false,false));
        }
        assertEquals(25,GlobalGrid.fit(peaks,List.of(g),500,500,true).size());
    }

    @Test void importingClippedGroupsDoesNotCreateExtraDies() {
        var left=GroupPositioning.at(g,-30,15,100,80);
        var right=GroupPositioning.at(g,75,35,100,80);
        var slots=GroupPositioning.slots(List.of(left,right),List.of(g),100,80);
        assertEquals(List.of(new Slot("a",-30,15),new Slot("a",75,35)),slots);
    }

    @Test void learnRejectsTransientPeaksAndAlignsTranslations() {
        var a=new Frame(160,80,List.of(new Slot("a",10,20),new Slot("a",70,20),new Slot("a",120,20)));
        var b=new Frame(160,80,List.of(new Slot("a",14,22),new Slot("a",74,22),new Slot("a",124,22),new Slot("a",2,55)));
        assertEquals(a,GroupPositioning.learn(List.of(a,b),List.of(g),.9));
    }

    @Test void manualAlignmentIsOptionalAndUsesCommonShiftOnly() {
        var slots=List.of(new Slot("a",10,20),new Slot("a",70,20),new Slot("a",120,20));
        var frame=new Frame(170,80,slots);
        var plan=new GroupPlan(Mode.MANUAL,false,frame,null,true);
        var gson=new com.google.gson.Gson();
        var saved=gson.toJsonTree(plan).getAsJsonObject();
        assertTrue(gson.fromJson(saved,GroupPlan.class).registerFrame());
        saved.remove("alignManual");
        assertFalse(gson.fromJson(saved,GroupPlan.class).registerFrame());
        var measured=List.of(new Slot("a",13,22),new Slot("a",73,22),new Slot("a",116,16));
        assertArrayEquals(new int[]{3,2},GroupPositioning.register(slots,measured,List.of(g)));
        assertArrayEquals(new int[2],GroupPositioning.register(slots,measured.subList(0,2),List.of(g)));
    }
}
