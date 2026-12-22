package com.melon.wafer_detect.model;

import java.util.List;

/** Snapshot shared by all workers in a batch. Coordinates refer to a single camera frame. */
public record GroupPlan(Mode mode, boolean rectangle, Frame manual, Frame learned) {
    public enum Mode {
        LOCAL("局部相邻组推算"), GLOBAL("全局晶格拟合"), MANUAL("人工布局"), LEARNED("良品布局学习");
        private final String title;
        Mode(String title) { this.title=title; }
        public String toString() { return title; }
    }

    public record Slot(String group,int x,int y) {}
    public record Frame(int width,int height,List<Slot> slots) {
        public Frame { slots=List.copyOf(slots); }
    }

    public GroupPlan() { this(Mode.LOCAL,false,null,null); }
    public Frame current() { return mode==Mode.MANUAL?manual:mode==Mode.LEARNED?learned:null; }
    public boolean active() { return mode!=Mode.LOCAL; }
}
