package com.melon.wafer_detect.algorithm;

import com.melon.wafer_detect.model.LayoutMap;
import com.melon.wafer_detect.model.Library.*;
import com.melon.wafer_detect.model.WaferLayout.Target;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.List;
import static com.melon.wafer_detect.i18n.Messages.tr;

/**
 * 几何后端拥有当前图的灰度矩阵，所有子任务退出后统一释放。
 * 在预期位置已知时，空背景也参与缺晶判定。
 */
record GeometryEngine(List<Group> groups,Settings settings,LayoutMap map) implements InspectionEngine {
    /**
     * 将机台坐标转换为完整可见的晶位。
     * 空目标列表表示已知空白，null 表示让检测器自行定位。
     */
    @Override public Detector.Result inspect(Path file,BufferedImage image,Execution execution) {
        List<Target> targets=null;
        if (map!=null && map.projects() && !settings.positioning().active()) {
            var center=map.center(file);
            if (center==null) throw new IllegalArgumentException(tr("BatchDetector.field_not_located_check_the_waf"));
            targets=map.layout().targets(center,image.getWidth(),image.getHeight());
        }
        var gray=Detector.gray(image);
        try {
            return ShapeDetector.detect(gray,image.getColorModel().getNumComponents(),targets==null?groups:List.of(),
                    settings,execution.stop(),execution.pool(),execution.threads(),targets);
        } finally { gray.release(); }
    }
}
