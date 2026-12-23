package com.melon.wafer_detect.model;
import static com.melon.wafer_detect.i18n.Messages.tr;


import java.util.List;

/** Snapshot shared by all workers in a batch. Coordinates refer to a single camera frame. */
public record GroupPlan(Mode mode, boolean rectangle, Frame manual, Frame learned, boolean alignManual) {
    /** 旧版人工布局以固定像素位置为准。只有显式勾选才消除整图平移。 */
    public GroupPlan(Mode mode,boolean rectangle,Frame manual,Frame learned) {
        this(mode,rectangle,manual,learned,false);
    }
    public boolean registerFrame() { return mode==Mode.LEARNED || (mode==Mode.MANUAL && alignManual); }

    /**
     * 定位策略独立于晶粒分类算法。
     * 序列化保留枚举常量，界面使用本地化名称。
     */
    public enum Mode {
        LOCAL("GroupPlan.local_neighbors"), GLOBAL("GroupPlan.global_lattice"), MANUAL("GroupPlan.manual_layout"), LEARNED("GroupPlan.learn_from_good_dies");
        private final String title;
        Mode(String title) { this.title=title; }
        public String toString() { return tr(title); }
    }

    /**
     * 一个组实例由组模板标识和原图中的模板左上角确定。
     * 内部每颗晶粒的相对位置仍由组模板提供。
     */
    public record Slot(String group,int x,int y) {}
    /**
     * 参考分辨率与组坐标一起保存。
     * 像素布局只适用于同尺寸视场。
     */
    public record Frame(int width,int height,List<Slot> slots) {
        /**
         * 固定槽位列表，防止后续编辑改变已提交的布局。
         */
        public Frame { slots=List.copyOf(slots); }
    }

    /**
     * 旧存档没有定位策略时沿用局部匹配，不自动外推矩形区域。
     */
    public GroupPlan() { this(Mode.LOCAL,false,null,null); }
    /**
     * 人工与学习布局分别保存，切换模式无需清空另一份标定。
     * 局部匹配与全局拟合均由当前图片产生位置。
     */
    public Frame current() { return mode==Mode.MANUAL?manual:mode==Mode.LEARNED?learned:null; }
    /**
     * 显式选择的定位策略也会启用几何分类器的组定位流程。
     */
    public boolean active() { return mode!=Mode.LOCAL; }
}
