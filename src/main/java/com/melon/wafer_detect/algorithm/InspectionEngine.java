package com.melon.wafer_detect.algorithm;

import com.melon.wafer_detect.model.LayoutMap;
import com.melon.wafer_detect.model.Library.*;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;

/**
 * 单图检测扩展点。批处理调度器只负责读取图片、调度和归并错误。
 * 实现可以直接使用彩色图，例如未来的神经网络后端。
 * 多个工作线程可同时调用同一实例，模型推理状态需隔离。
 */
@FunctionalInterface
public interface InspectionEngine {
    /**
     * 图像及线程池由调用方持有，只在本次调用期间有效。
     * 返回的坐标以原图左上角为原点，单位为像素。
     * 取消时抛出 CancellationException，其他异常按单图失败处理。
     */
    Detector.Result inspect(Path file,BufferedImage image,Execution execution) throws Exception;

    /**
     * 内层线程池的并发额度独立于同时检测的图片数。
     * 单线程时 pool 为 null，执行器应直接在调用线程内计算。
     */
    record Execution(Executor pool,int threads,BooleanSupplier stop) {}

    /** 复制模板列表，避免面板替换列表元素时改变已启动批次的输入。 */
    static InspectionEngine create(List<Template> templates,List<Group> groups,Settings settings,LayoutMap map) {
        if (settings.algorithm()==Algorithm.HMT)
            return new TemplateEngine(List.copyOf(templates),List.copyOf(groups),settings);
        return new GeometryEngine(List.copyOf(groups),settings,map==null?null:map.snapshot());
    }
}
