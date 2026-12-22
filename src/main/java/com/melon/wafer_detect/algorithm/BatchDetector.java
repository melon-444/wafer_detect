package com.melon.wafer_detect.algorithm;


import com.melon.wafer_detect.model.Library.*;
import com.melon.wafer_detect.model.LayoutMap;
import nu.pattern.OpenCV;
import org.opencv.core.Core;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;

/**
 * 协调外层图片并行和内层匹配并行。
 * 每个图片线程独占一组内层线程，避免同池嵌套等待。
 * 单图失败转成结果，用户取消则停止领取任务。
 */
public final class BatchDetector {
    private BatchDetector() {}

    /**
     * 创建按用途命名的固定大小工作池。
     * 使用守护线程，窗口关闭后不会被空闲线程阻止退出。
     */
    private static ExecutorService pool(int size,String name) {
        var sequence=new AtomicInteger();
        return Executors.newFixedThreadPool(size,task->{
            Thread thread=new Thread(task,name+"-"+sequence.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
    }

    // OpenCV's thread count is process-wide. Configure it before starting any image workers.
    static {
        OpenCV.loadLocally();
        Core.setNumThreads(1);
    }

    /** The callback can run on different workers. The caller publishes results to the UI thread. */
    public static void run(List<Path> files,List<Template> templates,List<Group> groups,Settings settings,
                           Parallelism limits,BooleanSupplier stop,BiConsumer<Path,Detector.Result> completed) {
        run(files,templates,groups,settings,limits,stop,completed,null);
    }

    /**
     * 在启动任务前按配置选择检测后端。
     * 保留不传物理映射的入口，供独立算法试验使用。
     */
    public static void run(List<Path> files,List<Template> templates,List<Group> groups,Settings settings,
                           Parallelism limits,BooleanSupplier stop,BiConsumer<Path,Detector.Result> completed,
                           LayoutMap map) {
        run(files,InspectionEngine.create(templates,groups,settings,map),limits,stop,completed);
    }

    /**
     * 用指定后端运行队列。
     * 原子游标保证每个队列位置最多由一个线程领取。
     * 完成顺序与文件顺序无关，回调应通过路径关联原图。
     * 释放外层线程之前必须等待所有图片任务结束。
     */
    public static void run(List<Path> files,InspectionEngine engine,Parallelism limits,BooleanSupplier stop,
                           BiConsumer<Path,Detector.Result> completed) {
        if (files.isEmpty() || stop.getAsBoolean()) return;
        int workers=Math.min(files.size(),limits.images());
        var next=new AtomicInteger();
        var images=pool(workers,"wafer-image");
        var tasks=new CompletableFuture<?>[workers];
        try {
            for (int i=0;i<workers;i++) {
                int worker=i;
                tasks[i]=CompletableFuture.runAsync(()->{
                    // A worker processes one file at a time and reuses its own bounded inner pool.
                    var inner=limits.perImage()==1?null:pool(limits.perImage(),"wafer-match-"+worker);
                    try {
                        while (!stop.getAsBoolean()) {
                            int index=next.getAndIncrement();
                            if (index>=files.size()) break;
                            Path path=files.get(index);
                            Detector.Result result;
                            try {
                                var image=Detector.read(path);
                                if (stop.getAsBoolean()) break;
                                result=engine.inspect(path,image,new InspectionEngine.Execution(inner,limits.perImage(),stop));
                            } catch (CancellationException cancelled) {
                                break;
                            } catch (Exception ex) {
                                result=Detector.Result.failed(ex.getMessage()==null?ex.toString():ex.getMessage());
                            }
                            completed.accept(path,result);
                        }
                    } finally {
                        if (inner!=null) inner.shutdown();
                    }
                },images);
            }
            CompletableFuture.allOf(tasks).join();
        } finally { images.shutdown(); }
    }
}
