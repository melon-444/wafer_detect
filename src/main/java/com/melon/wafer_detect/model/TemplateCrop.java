package com.melon.wafer_detect.model;

import java.awt.*;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;

/** Pixel-edge coordinates, positive angles counterclockwise as in OpenCV. */
public final class TemplateCrop {
    private TemplateCrop() {}

    /**
     * 以选区中心旋转，屏幕纵轴朝下，绘图时须反转角度符号。
     */
    public static Shape outline(Rectangle r,double angle) {
        return AffineTransform.getRotateInstance(-Math.toRadians(angle),r.getCenterX(),r.getCenterY())
                .createTransformedShape(r);
    }

    /**
     * 同时检查原始选区和旋转后轮廓。
     * 边界不足时由用户调整选区，避免引入虚构像素。
     */
    public static boolean fits(BufferedImage image,Rectangle r,double angle) {
        return Math.abs(angle)<=180 && new Rectangle(image.getWidth(),image.getHeight()).contains(r)
                && new Rectangle(image.getWidth(),image.getHeight()).contains(outline(r,angle).getBounds2D());
    }

    /**
     * 预览使用与样本相同的旋转中心，目标尺寸仅影响显示比例。
     */
    public static BufferedImage preview(BufferedImage image,Rectangle r,double angle,int width,int height) {
        BufferedImage result=new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB);
        Graphics2D g=result.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.scale((double)width/r.width,(double)height/r.height);
            g.translate(-r.x,-r.y);
            g.rotate(Math.toRadians(angle),r.getCenterX(),r.getCenterY());
            g.drawImage(image,0,0,null);
        } finally { g.dispose(); }
        return result;
    }

    static BufferedImage extract(BufferedImage image,Rectangle r,double angle,boolean normal) {
        // Normal dies provide an upright reference for the angle sweep. For explicitly
        // labeled samples preserve the observed pixels and mask out the unselected corners.
        if (normal || angle==0) return preview(image,r,angle,r.width,r.height);
        Shape outline=outline(r,angle);
        Rectangle bounds=outline.getBounds();
        BufferedImage result=new BufferedImage(bounds.width,bounds.height,BufferedImage.TYPE_INT_ARGB);
        Graphics2D g=result.createGraphics();
        try {
            g.translate(-bounds.x,-bounds.y);
            g.clip(outline);
            g.drawImage(image,0,0,null);
        } finally { g.dispose(); }
        return result;
    }
}
