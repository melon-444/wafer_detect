package com.melon.wafer_detect.algorithm;

import com.melon.wafer_detect.model.Library.ShapeSettings;
import org.opencv.core.*;
import org.opencv.imgproc.Imgproc;
import org.opencv.imgproc.Moments;

/** 从同一批亮像素测量整颗方向和两段相对转角。每个轮廓的临时数据由当前线程独占。 */
class BrightPairEstimator implements AngleEstimator {
    private final int threshold;
    private final boolean compareEdges;

    BrightPairEstimator(ShapeSettings settings) {
        threshold=settings.brightThreshold();
        compareEdges=settings.edges().enabled();
    }

    @Override public double angle(Mat gray,RotatedRect rect,Moments m,double axis,double w,double h) {
        return measure(gray,rect,m,axis,w,h).angle();
    }

    @Override public Measurement measure(Mat gray,RotatedRect rect,Moments m,double axis,double w,double h) {
        Rect bounds=rect.boundingRect();
        int x0=Math.max(0,bounds.x),y0=Math.max(0,bounds.y);
        int right=Math.min(gray.cols(),bounds.x+bounds.width),bottom=Math.min(gray.rows(),bounds.y+bounds.height);
        double s=Math.sin(Math.toRadians(axis)),c=Math.cos(Math.toRadians(axis));
        End top=new End(compareEdges?bottom-y0:0),base=new End(compareEdges?bottom-y0:0);
        byte[] row=new byte[right-x0];
        // 沿粗略长轴分端，跳过中间 30% 的连接带，避免蓝色主体参与估角。
        for (int y=y0;y<bottom;y++) {
            gray.get(y,x0,row);
            for (int x=x0;x<right;x++) {
                if ((row[x-x0]&255)<threshold) continue;
                double dx=x-rect.center.x,dy=y-rect.center.y;
                double v=dx*s+dy*c;
                if (Math.abs(dx*c-dy*s)>w/2 || Math.abs(v)>h/2 || Math.abs(v)<h*.15) continue;
                (v<0?top:base).add(x,y);
            }
        }
        if (Math.min(top.count,base.count)<Math.max(3,w*h*.005)) return new Measurement(Double.NaN);
        double angle=ShapeDetector.wrap(Math.toDegrees(Math.atan2(
                base.x/base.count-top.x/top.count,base.y/base.count-top.y/top.count)));
        if (!compareEdges) return new Measurement(angle);
        double a=top.longEdge(),b=base.longEdge();
        // 边没有箭头。折回半周等价于 acos(|u·v|)，179° 与 1° 仅相差 2°。
        return new Measurement(angle,Math.abs(ShapeDetector.wrap(a-b)));
    }

    private static class End {
        double x,y;
        int count;
        private final float[] extremes;
        private int used;

        End(int rows) {
            extremes=rows==0?null:new float[4*rows];
        }

        /** 质心用全部像素。求外接矩形仅需每行左右端点，行内其余点都在凸包内。 */
        void add(int px,int py) {
            x+=px;
            y+=py;
            count++;
            if (extremes==null) return;
            if (used==0 || extremes[used-1]!=py) {
                extremes[used++]=px;
                extremes[used++]=py;
                used+=2;
            }
            extremes[used-2]=px;
            extremes[used-1]=py;
        }

        /** 接近正方形时长短边容易互换。细线、散点也不提供可靠的局部方向。 */
        double longEdge() {
            if (count<12 || used<8) return Double.NaN;
            MatOfPoint2f points=new MatOfPoint2f();
            try {
                points.alloc(used/2);
                points.put(0,0,java.util.Arrays.copyOf(extremes,used));
                RotatedRect r=Imgproc.minAreaRect(points);
                double w=r.size.width,h=r.size.height;
                double shortSide=Math.min(w,h);
                if (shortSide<3 || Math.max(w,h)<1.25*shortSide || count<.25*w*h) return Double.NaN;
                return r.angle+(w<h?90:0);
            } finally {
                points.release();
            }
        }
    }
}
