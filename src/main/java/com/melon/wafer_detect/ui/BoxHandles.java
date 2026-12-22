package com.melon.wafer_detect.ui;

import java.awt.*;
import java.awt.geom.Point2D;

/** Local axes of a counterclockwise image-space selection. */
enum BoxHandles {
    NW(-1,-1), N(0,-1), NE(1,-1), E(1,0), SE(1,1), S(0,1), SW(-1,1), W(-1,0), MOVE(0,0);

    private final int x,y;
    BoxHandles(int x,int y) { this.x=x; this.y=y; }

    /**
     * 将框局部轴上的控制点旋转到图像坐标，再按显示倍率换算。
     * 返回值尚未加画布平移量。
     */
    Point2D point(Rectangle r,double angle,double scale) {
        double a=Math.toRadians(angle),c=Math.cos(a),s=Math.sin(a);
        return new Point2D.Double(scale*(r.getCenterX()+(x*r.width*c+y*r.height*s)/2),
                scale*(r.getCenterY()+(-x*r.width*s+y*r.height*c)/2));
    }

    /**
     * 尺寸太小时隐藏边中点，避免它们与角点的点击区域重叠。
     */
    boolean visible(Rectangle r,double scale) {
        return this!=MOVE && (x!=0 || r.width*scale>=30) && (y!=0 || r.height*scale>=30);
    }

    /**
     * 将鼠标位移投影到选区自身的长短轴。
     * 缩放时中心跟随尺寸变化的一半，使对侧控制点保持固定。
     * 返回框受图像边界限制，旋转后的边界由保存逻辑再验证。
     */
    Rectangle drag(Rectangle r,double angle,double dx,double dy,int width,int height) {
        double a=Math.toRadians(angle),c=Math.cos(a),s=Math.sin(a);
        int w=r.width,h=r.height;
        if (this!=MOVE) {
            w=Math.max(4,Math.min(width,(int)Math.round(w+x*(dx*c-dy*s))));
            h=Math.max(4,Math.min(height,(int)Math.round(h+y*(dx*s+dy*c))));
            // Half the local size change moves the center, leaving the opposite handle fixed.
            dx=(x*(w-r.width)*c+y*(h-r.height)*s)/2;
            dy=(-x*(w-r.width)*s+y*(h-r.height)*c)/2;
        }
        int left=(int)Math.round(r.getCenterX()+dx-w/2.);
        int top=(int)Math.round(r.getCenterY()+dy-h/2.);
        return new Rectangle(Math.max(0,Math.min(width-w,left)),Math.max(0,Math.min(height-h,top)),w,h);
    }

    /**
     * 根据旋转后的方向选择八向缩放光标，反向控制点共用同种指针。
     */
    int cursor(double angle) {
        if (this==MOVE) return Cursor.MOVE_CURSOR;
        int direction=Math.floorMod((int)Math.round((Math.toDegrees(Math.atan2(y,x))-angle)/45),4);
        return switch(direction) {
            case 0 -> Cursor.E_RESIZE_CURSOR;
            case 1 -> Cursor.SE_RESIZE_CURSOR;
            case 2 -> Cursor.S_RESIZE_CURSOR;
            default -> Cursor.NE_RESIZE_CURSOR;
        };
    }
}
