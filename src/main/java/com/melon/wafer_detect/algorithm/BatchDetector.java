package com.melon.wafer_detect.algorithm;
import static com.melon.wafer_detect.i18n.Messages.tr;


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

public final class BatchDetector {
    private BatchDetector() {}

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

    public static void run(List<Path> files,List<Template> templates,List<Group> groups,Settings settings,
                           Parallelism limits,BooleanSupplier stop,BiConsumer<Path,Detector.Result> completed,
                           LayoutMap map) {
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
                                if (map!=null && map.projects() && !settings.positioning().active() && settings.algorithm()!=Algorithm.HMT) {
                                    var center=map.center(path);
                                    if (center==null) throw new IllegalArgumentException(tr("BatchDetector.field_not_located_check_the_waf"));
                                    var targets=map.layout().targets(center,image.getWidth(),image.getHeight());
                                    var gray=Detector.gray(image);
                                    try {
                                        result=ShapeDetector.detect(gray,image.getColorModel().getNumComponents(),List.of(),
                                                settings,stop,inner,limits.perImage(),targets);
                                    } finally { gray.release(); }
                                } else result=Detector.detect(image,templates,groups,settings,stop,inner,limits.perImage());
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
