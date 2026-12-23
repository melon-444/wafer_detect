package com.melon.wafer_detect.algorithm;

import com.melon.wafer_detect.model.GroupPlan;
import com.melon.wafer_detect.model.Library.Group;
import org.opencv.core.Mat;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * 组定位器从只读灰度图生成带组归属的预期框。
 * HMT 与几何检测使用相同的组坐标约定，避免各自重复补位。
 */
@FunctionalInterface
public interface GroupLocator {
    /**
     * 只读访问共享图像并返回原图坐标系的组。
     * 按组查找时，组内矩形必须与关联 HMT 的尺寸兼容。
     */
    List<GroupMatcher.Match> locate(Mat image,List<Group> groups,int tolerance,BooleanSupplier stop);

    /**
     * 将定位策略绑定到当前批次的配置快照。
     * 学习和人工模式共享位点展开，人工模式可选择整体平移校正。
     */
    static GroupLocator forPlan(GroupPlan plan) {
        return switch (plan.mode()) {
            case LOCAL -> GroupMatcher::locate;
            case GLOBAL -> (image,groups,tolerance,stop)->GlobalGrid.fit(
                    GroupMatcher.match(image,groups,tolerance,stop,true),groups,image.cols(),image.rows(),plan.rectangle());
            case MANUAL, LEARNED -> (image,groups,tolerance,stop)->
                    GroupPositioning.fromFrame(image,groups,tolerance,stop,plan);
        };
    }
}
