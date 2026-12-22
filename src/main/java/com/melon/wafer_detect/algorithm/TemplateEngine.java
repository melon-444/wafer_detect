package com.melon.wafer_detect.algorithm;

import com.melon.wafer_detect.model.Library.*;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.List;

/**
 * HMT 模板后端。使用模板库中的正常样本作为位置基准。
 * 缺陷样本只参加分类投票，不产生额外晶位。
 */
record TemplateEngine(List<Template> templates,List<Group> groups,Settings settings) implements InspectionEngine {
    /**
     * 模板检测只借用本次执行的并发额度。
     * 无论成功、出错还是取消，都要释放本图的灰度副本。
     */
    @Override public Detector.Result inspect(Path file,BufferedImage image,Execution execution) {
        return Detector.matchTemplates(image,templates,groups,settings,execution.stop(),execution.pool(),execution.threads());
    }
}
