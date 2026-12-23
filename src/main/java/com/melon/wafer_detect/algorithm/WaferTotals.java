package com.melon.wafer_detect.algorithm;

import com.melon.wafer_detect.model.LayoutMap;
import com.melon.wafer_detect.model.WaferLayout.Site;
import java.nio.file.Path;
import java.util.*;

/** Per-image annotations remain intact. Count each design site once in the wafer summary. */
public record WaferTotals(int normal,int moved,int missing,int directBroken,int dark,int duplicates,int unseen) {
    public int broken() { return directBroken+dark; }
    /**
     * 同一物理晶位可能在相邻视场重复出现。
     * 距离按图像宽高归一，便于比较不同分辨率的观测。
     */
    private record Observation(Detector.Hit hit,double distance) {
        /**
         * 优先使用人工复查结果，其次采用靠近视场中心的观测。
         */
        boolean preferred(Observation other) {
            if ((hit.reviewedAs()!=null)!=(other.hit.reviewedAs()!=null)) return hit.reviewedAs()!=null;
            return distance<other.distance;
        }
    }

    /**
     * 按设计晶位合并重叠视场，不修改各图的标注。
     * 投影晶位与检测结果按索引对应，补标项追加在其后。
     * 未覆盖晶位单独计数，不能直接认定为缺晶。
     */
    public static WaferTotals compute(LayoutMap map,List<Path> files,Map<Path,Detector.Result> results) {
        var unique=new HashMap<Site,Observation>();
        int total=0;
        int[] counts=new int[Detector.Kind.values().length];
        for (Path file:files) {
            var r=results.get(file);
            if (r==null || !r.ok() || r.hits().isEmpty()) continue;
            var sites=map.layout().targets(map.center(file),r.width(),r.height());
            // Supplementary annotations have no projected ID. Keep them in the image totals.
            for (int i=sites.size();i<r.hits().size();i++) counts[r.hits().get(i).kind().ordinal()]++;
            for (int i=0;i<sites.size();i++) {
                var hit=r.hits().get(i);
                double distance=Math.hypot(hit.expected().getCenterX()/r.width()-.5,hit.expected().getCenterY()/r.height()-.5);
                unique.merge(sites.get(i).site(),new Observation(hit,distance),(a,b)->b.preferred(a)?b:a);
                total++;
            }
        }
        for (var value:unique.values()) counts[value.hit.kind().ordinal()]++;
        return new WaferTotals(counts[0],counts[1],counts[2],counts[Detector.Kind.BROKEN.ordinal()],
                counts[Detector.Kind.DARK.ordinal()],total-unique.size(),map.layout().total-unique.size());
    }
}
