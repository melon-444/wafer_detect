package com.melon.wafer_detect;

import com.melon.wafer_detect.algorithm.Detector;
import com.melon.wafer_detect.algorithm.GroupMatcher;
import com.melon.wafer_detect.model.Library;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CancellationException;

import static org.junit.jupiter.api.Assertions.*;

class GroupTest {
    @TempDir Path root;
    private BufferedImage dies() {
        var img=new BufferedImage(450,320,BufferedImage.TYPE_INT_RGB);
        var g=img.createGraphics();
        for (int row=0;row<5;row++) {
            int y=18+row*60;
            die(g,8,y);
            for (int col=0;col<3;col++) {
                int x=65+col*125;
                if (row==2 && col==1) continue;
                if (row==1 && col==1) x+=6;
                for (int i=0;i<3;i++) {
                    if (row==3 && col==1 && i>0) continue;
                    if (row==4 && col==0 && i==1) continue;
                    die(g,x+i*32+(row==2 && col==0 && i==2?5:0),y);
                }
            }
        }
        g.dispose();
        return img;
    }

    private void die(Graphics2D g,int x,int y) {
        g.setColor(Color.WHITE);
        g.fillRect(x+2,y+1,6,22);
        g.fillRect(x+4,y+15,14,7);
        g.setColor(Color.GRAY);
        g.fillRect(x+10,y+3,7,9);
    }

    @Test void matchesRepeatedGroupsRestoresHolesAndChecksAxes() throws Exception {
        var image=dies();
        var lib=new Library(root);
        lib.add("标准",false,.94,root.resolve("a.bmp"),image,new Rectangle(65,18,20,25));
        lib.add("背景",true,.94,root.resolve("a.bmp"),image,new Rectangle(200,138,20,25));
        var t=lib.templates.get(0);
        var triple=image.getSubimage(60,12,94,36);
        var single=image.getSubimage(3,12,30,36);
        var slots=GroupMatcher.label(triple,t);
        assertEquals(List.of(new Rectangle(5,6,20,25),new Rectangle(37,6,20,25),
                new Rectangle(69,6,20,25)),slots);
        lib.addGroup("三颗",t,triple,slots,.67);
        lib.addGroup("单颗",t,single,GroupMatcher.label(single,t),.83);
        var saved=new Library(root);
        assertTrue(saved.useGroups);
        assertEquals(slots,saved.groups.get(0).slots());
        assertThrows(IOException.class,()->saved.remove(saved.templates.get(0)));
        var result=Detector.detect(image,saved.templates,saved.groups,saved.settings,()->false);
        assertEquals(20,result.groups().size());
        assertEquals(50,result.hits().size());
        for (var method:Library.Algorithm.values()) {
            if (method==Library.Algorithm.HMT) continue;
            var config=new Library.Settings(10,3,1,10,1,.03,method,
                    new Library.ShapeSettings(85,3,80,70,130,155,true,3,3));
            var measured=Detector.detect(image,List.of(),saved.groups,config,()->false);
            assertEquals(result.groups(),measured.groups());
            assertEquals(result.hits().size(),measured.hits().size());
            assertTrue(measured.hits().stream().allMatch(h->h.votes().isEmpty() && Double.isNaN(h.score())));
            assertEquals(measured,Detector.detect(image,saved.templates,saved.groups,config,()->false));
        }
        assertEquals(5,result.groups().stream().filter(g->g.sites().size()==1).count());
        assertEquals(6,result.missing());
        assertEquals(4,result.moved());
        assertEquals(0,result.broken());
        assertTrue(result.abnormalGroups()>=3);
        var shifted=result.groups().stream().filter(m->m.x()==238 && m.y()==90.5).findFirst().orElseThrow();
        assertEquals(232,shifted.column().mean());
        assertEquals(0,shifted.column().variance());
        assertTrue(shifted.abnormal());
        assertThrows(CancellationException.class,()->Detector.detect(image,saved.templates,saved.groups,saved.settings,()->true));
        assertThrows(IllegalArgumentException.class,()->Detector.detect(new BufferedImage(450,320,1),
                saved.templates,saved.groups,saved.settings,()->false));
        saved.removeGroup(saved.groups.get(1));
        saved.removeGroup(saved.groups.get(0));
        assertFalse(new Library(root).useGroups);
    }

    @Test void usesObservedMeansAndVarianceWithoutAddingFixedSites() throws Exception {
        var image=new BufferedImage(230,240,BufferedImage.TYPE_INT_RGB);
        var g=image.createGraphics();
        for (int row=0;row<4;row++) {
            for (int col=0;col<3;col++) die(g,20+col*65+row%2*2,15+row*55+col);
        }
        g.dispose();
        var lib=new Library(root);
        lib.add("单晶",false,.94,root.resolve("a.bmp"),image,new Rectangle(20,15,20,25));
        var t=lib.templates.get(0);
        var single=image.getSubimage(15,9,30,36);
        var slots=GroupMatcher.label(single,t);
        lib.addGroup("单晶一",t,single,slots,.9);
        lib.addGroup("单晶二",t,single,slots,.91);
        var result=Detector.detect(image,lib.templates,lib.groups,lib.settings,()->false);
        assertEquals(12,result.groups().size());
        assertEquals(12,result.normal());
        var first=result.groups().get(0);
        assertEquals(31,first.column().mean(),.001);
        assertEquals(1,first.column().variance(),.001);
        assertEquals(28.5,first.row().mean(),.001);
        assertEquals(2./3,first.row().variance(),.001);
    }

    @Test void sparseExtraRowAndColumnCannotGenerateMoreDies() throws Exception {
        var image=new BufferedImage(560,520,BufferedImage.TYPE_INT_RGB);
        var g=image.createGraphics();
        // Six regular rows and columns, plus two isolated hits between rows and two between columns.
        for (int row=0;row<6;row++) for (int col=0;col<6;col++)
            die(g,20+col*95,20+row*90);
        die(g,20,245);
        die(g,115,245);
        die(g,255,20);
        die(g,255,110);
        g.dispose();
        var result=singleTemplate(image);
        assertEquals(40,result.groups().size());
        assertTrue(result.groups().stream().noneMatch(GroupMatcher.Match::inferred));
        assertEquals(40,result.normal());
    }

    @Test void localPitchFollowsTheNearestRowAndColumnAcrossDrift() throws Exception {
        var image=new BufferedImage(560,520,BufferedImage.TYPE_INT_RGB);
        var g=image.createGraphics();
        // Non-uniform pitch and gradual shear. The hole is off the global mean in both axes.
        int[] xs={20,130,240,350,420};
        int[] ys={20,120,220,320,385};
        for (int row=0;row<5;row++) for (int col=0;col<5;col++) {
            if (row==4 && col==4) continue;
            die(g,xs[col]+row*2,ys[row]+col*2);
        }
        g.dispose();
        var result=singleTemplate(image);
        assertEquals(25,result.groups().size());
        var inferred=result.groups().stream().filter(GroupMatcher.Match::inferred).toList();
        assertEquals(1,inferred.size());
        assertEquals(new Rectangle(428,393,20,25),inferred.get(0).sites().get(0));
    }

    private Detector.Result singleTemplate(BufferedImage image) throws Exception {
        var lib=new Library(root);
        lib.add("单晶",false,.94,root.resolve("a.bmp"),image,new Rectangle(20,20,20,25));
        var t=lib.templates.get(0);
        var single=image.getSubimage(15,14,30,36);
        lib.addGroup("单晶组",t,single,GroupMatcher.label(single,t),.9);
        return Detector.detect(image,lib.templates,lib.groups,lib.settings,()->false);
    }
}
