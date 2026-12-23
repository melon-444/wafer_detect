package com.melon.wafer_detect.algorithm;

import com.melon.wafer_detect.model.Library.Settings;
import org.opencv.core.*;
import org.opencv.imgproc.Moments;
import static com.melon.wafer_detect.i18n.Messages.tr;

/**
 * 估角和轮廓分割解耦。所有测量共用同一外接框中心。
 * 长轴竖直时返回零度，逆时针为正，证据不足时返回 NaN。
 */
@FunctionalInterface
public interface AngleEstimator {
    /** edgeGap 只用于两端完整性判断。没有可靠边方向时留空，不影响整颗估角。 */
    record Measurement(double angle,double edgeGap) {
        Measurement(double angle) { this(angle,Double.NaN); }
    }

    /**
     * 在同一轮廓上估计姿态。
     * axis 是粗略长轴角度，宽高已经按短边、长边排序。
     * 实现仅借用 gray，不能释放或修改它。
     */
    double angle(Mat gray,RotatedRect rect,Moments moments,double axis,double width,double height);

    default Measurement measure(Mat gray,RotatedRect rect,Moments moments,double axis,double width,double height) {
        return new Measurement(angle(gray,rect,moments,axis,width,height));
    }

    /** 每张图只选择一次，避免在每个轮廓上重新判断算法。 */
    static AngleEstimator forSettings(Settings settings) {
        return switch (settings.algorithm()) {
            case PCA -> (gray,rect,m,axis,w,h)->ShapeDetector.wrap(90-.5*Math.toDegrees(Math.atan2(2*m.mu11,m.mu20-m.mu02)));
            case DUAL -> new BrightPairEstimator(settings.shape());
            case RECTANGLE -> (gray,rect,m,axis,w,h)->axis;
            default -> throw new IllegalArgumentException(tr("ShapeDetector.unsupported_shape_method"));
        };
    }
}
