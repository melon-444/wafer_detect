package com.melon.wafer_detect.algorithm;
import static com.melon.wafer_detect.i18n.Messages.tr;


import com.melon.wafer_detect.model.Library.DarkSettings;
import org.opencv.core.*;
import org.opencv.imgproc.Imgproc;

import java.awt.Rectangle;
import java.util.Locale;

/** Only called for an expected die with no assigned foreground contour. */
final class DarkCheck {
    /**
     * 将暗晶分类和判据摘要一起返回。
     * 摘要用于复查提示，不能作为下一次分类的输入。
     */
    record Decision(boolean broken,String summary) {}
    /**
     * 行指标使用灰度标准差，拉普拉斯指标使用方差。
     * 这两个量的量纲不同，各自应用独立阈值。
     */
    private record Features(double rows,double lap) {}

    /**
     * 仅在有预期晶位且未分配到轮廓时评估暗晶。
     * 可选背景参考取自上下相邻区域，排除含前景的样本。
     * 对照不可用时仍执行绝对阈值，避免边缘晶位全部漏检。
     * 仅方差过高可能受噪声影响，给复查员单独提示。
     */
    static Decision evaluate(Mat image,Rectangle box,DarkSettings p,int foreground) {
        Rectangle bounds=new Rectangle(image.cols(),image.rows());
        if (!bounds.contains(box) || box.width<4 || box.height<4)
            return new Decision(false,tr("DarkCheck.partial_site_review_recommended"));
        Features value=measure(image,box,p);
        Features ref=null;
        if (p.compare()) {
            for (int sign:new int[]{-1,1}) {
                var other=new Rectangle(box);
                other.translate(0,sign*(box.height+Math.max(2,box.height/4)));
                if (!bounds.contains(other)) continue;
                Mat sample=region(image,other);
                try {
                    if (Core.minMaxLoc(sample).maxVal>foreground) continue;
                    var candidate=measure(image,other,p);
                    if (ref==null || candidate.lap<ref.lap) ref=candidate;
                } finally { sample.release(); }
            }
        }
        boolean row=value.rows>=p.rowStd() && (ref==null || value.rows>2*ref.rows);
        boolean lap=value.lap>p.lapVariance() && (ref==null || value.lap>2*ref.lap);
        String note=String.format(Locale.ROOT,tr("DarkCheck.dark_check_row_2f_variance_2f"),value.rows,value.lap);
        if (p.compare()) note+=ref==null?tr("DarkCheck.no_reference"):String.format(Locale.ROOT,tr("DarkCheck.background_2f_2f"),ref.rows,ref.lap);
        if (lap && !row) note+=tr("DarkCheck.variance_only_check_manually");
        return new Decision(row || lap,note);
    }

    /**
     * 从原图建立共享内存的局部视图。
     * OpenCV 的行坐标在前，区间右端不包含在内。
     * 调用者负责释放返回的矩阵头。
     */
    private static Mat region(Mat image,Rectangle box) {
        return image.submat(box.y,box.y+box.height,box.x,box.x+box.width);
    }

    /**
     * 先转浮点并独立平滑，避免相邻亮晶粒影响边界卷积。
     * 行投影在更窄的中心带计算，以保留水平残留条纹。
     * 内缩量受实际框尺寸限制，至少为统计保留三个采样点。
     */
    private static Features measure(Mat image,Rectangle box,DarkSettings p) {
        int x=Math.min(p.inset(),(box.width-3)/2),y=Math.min(p.inset(),(box.height-3)/2);
        int band=Math.min(Math.max(x,box.width/5),(box.width-3)/2);
        Mat source=region(image,box),smooth=new Mat(),lap=new Mat(),rows=new Mat();
        try {
            // Independent float image avoids sampling neighbouring bright dies across the ROI boundary.
            source.convertTo(smooth,CvType.CV_32F);
            int k=2*(int)Math.ceil(3*p.sigma())+1;
            Imgproc.GaussianBlur(smooth,smooth,new Size(k,k),p.sigma());
            Imgproc.Laplacian(smooth,lap,CvType.CV_32F,1);
            Mat center=lap.submat(y,box.height-y,x,box.width-x);
            Mat strip=smooth.submat(y,box.height-y,band,box.width-band);
            try {
                Core.reduce(strip,rows,1,Core.REDUCE_AVG,CvType.CV_32F);
                double std=stdDev(center);
                return new Features(stdDev(rows),std*std);
            } finally { strip.release(); center.release(); }
        } finally { source.release(); smooth.release(); lap.release(); rows.release(); }
    }

    /**
     * 对单通道矩阵求总体标准差。
     * 只带回标量，临时原生矩阵在当前调用内释放。
     */
    private static double stdDev(Mat m) {
        var mean=new MatOfDouble();
        var sd=new MatOfDouble();
        try {
            Core.meanStdDev(m,mean,sd);
            return sd.toArray()[0];
        } finally { mean.release(); sd.release(); }
    }
}
