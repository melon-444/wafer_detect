package com.melon.wafer_detect.algorithm;

import com.melon.wafer_detect.model.LayoutMap;
import com.melon.wafer_detect.model.WaferLayout.Site;
import java.nio.file.Path;
import java.util.*;

/** Per-image annotations remain intact. Count each design site once in the wafer summary. */
public record WaferTotals(int normal,int moved,int missing,int broken,int duplicates,int unseen) {
    private record Observation(Detector.Hit hit,double distance) {
        boolean preferred(Observation other) {
            if ((hit.reviewedAs()!=null)!=(other.hit.reviewedAs()!=null)) return hit.reviewedAs()!=null;
            return distance<other.distance;
        }
    }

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
        return new WaferTotals(counts[0],counts[1],counts[2],counts[3],total-unique.size(),map.layout().total-unique.size());
    }
}
