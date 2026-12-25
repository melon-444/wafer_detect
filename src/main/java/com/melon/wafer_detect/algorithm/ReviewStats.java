package com.melon.wafer_detect.algorithm;

import com.melon.wafer_detect.algorithm.Detector.Kind;
import com.melon.wafer_detect.algorithm.Detector.Result;

/** 只比较人工确认过的分类，重复复核以最后一次确认的类别为准。 */
public record ReviewStats(int count, int sampled, int falsePositives, int falseNegatives,
                          int fourCorrect, int fiveCorrect, int fiveCount) {
    public static final ReviewStats EMPTY=new ReviewStats(0,0,0,0,0,0,0);

    public static ReviewStats of(Result result, boolean samplesOnly) {
        if (result==null || !result.ok()) return EMPTY;
        int n=0, sampled=0, fp=0, fn=0, four=0, five=0;
        for (var entry:result.reviews().entrySet()) {
            var review=entry.getValue();
            if (review.sampled()) sampled++;
            else if (samplesOnly) continue;
            Kind predicted=review.prediction(), actual=result.hits().get(entry.getKey()).kind();
            n++;
            if (actual==Kind.NORMAL && predicted!=Kind.NORMAL) fp++;
            if (actual!=Kind.NORMAL && predicted==Kind.NORMAL) fn++;
            if (mergeDark(actual)==mergeDark(predicted)) four++;
            if (result.darkEnabled() && actual==predicted) five++;
        }
        // 未开启暗晶细分的图片不进入五分类分母，混合批次同样适用。
        return new ReviewStats(n,sampled,fp,fn,four,five,result.darkEnabled()?n:0);
    }

    private static Kind mergeDark(Kind kind) { return kind==Kind.DARK?Kind.BROKEN:kind; }

    public int binaryCorrect() { return count-falsePositives-falseNegatives; }

    public ReviewStats plus(ReviewStats other) {
        return new ReviewStats(count+other.count,sampled+other.sampled,falsePositives+other.falsePositives,
                falseNegatives+other.falseNegatives,fourCorrect+other.fourCorrect,
                fiveCorrect+other.fiveCorrect,fiveCount+other.fiveCount);
    }
}
