package com.melon.wafer_detect.model;
import static com.melon.wafer_detect.i18n.Messages.tr;


import java.util.List;

/** Snapshot shared by all workers in a batch. Coordinates refer to a single camera frame. */
public record GroupPlan(Mode mode, boolean rectangle, Frame manual, Frame learned) {
    public enum Mode {
        LOCAL("GroupPlan.local_neighbors"), GLOBAL("GroupPlan.global_lattice"), MANUAL("GroupPlan.manual_layout"), LEARNED("GroupPlan.learn_from_good_dies");
        private final String title;
        Mode(String title) { this.title=title; }
        public String toString() { return tr(title); }
    }

    public record Slot(String group,int x,int y) {}
    public record Frame(int width,int height,List<Slot> slots) {
        public Frame { slots=List.copyOf(slots); }
    }

    public GroupPlan() { this(Mode.LOCAL,false,null,null); }
    public Frame current() { return mode==Mode.MANUAL?manual:mode==Mode.LEARNED?learned:null; }
    public boolean active() { return mode!=Mode.LOCAL; }
}
