package com.melon.wafer_detect.export;
import static com.melon.wafer_detect.i18n.Messages.tr;


import com.melon.wafer_detect.algorithm.Detector;
import com.melon.wafer_detect.algorithm.Detector.Hit;
import com.melon.wafer_detect.algorithm.Detector.Kind;
import com.melon.wafer_detect.model.TemplateCrop;
import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * 在原图分辨率下绘制复查后的类别和位置。
 * 渲染独立于工作台当前缩放倍率和可视区域。
 */
public final class BoxRenderer {
    private BoxRenderer() {}

    /**
     * 类别与颜色一一对应，方便将渲染图和工作台结果对照。
     */
    public static Color color(Kind kind) {
        return switch (kind) {
            case NORMAL -> new Color(0x22BA91);
            case MOVED -> new Color(0xFF9D21);
            case MISSING -> new Color(0xBD79FF);
            case BROKEN -> new Color(0xFF4A58);
            case DARK -> new Color(0x28B9FF);
        };
    }

    /**
     * 围绕检测框自身中心旋转，避免远离原点的目标发生额外平移。
     */
    public static Shape outline(Hit hit) {
        return TemplateCrop.outline(hit.box(),hit.boxAngle());
    }

    /** 工作台和渲染图共用超差标记。仅发生位移时不把测量角度当成告警。 */
    public static String motionLabel(Hit hit) {
        String shift=switch (hit.motion()) {
            case SHIFT, BOTH -> String.format(Locale.ROOT,"Δ(%+d,%+d) px",hit.dx(),hit.dy());
            case GROUP, GROUP_ROTATION -> tr("BoxRenderer.group_shift");
            case NONE -> hit.kind().label();
            case ROTATION -> "";
        };
        if (!hit.motion().rotated()) return shift;
        return (shift.isEmpty()?"":shift+"  ")+String.format(Locale.ROOT,"%+.2f°",hit.angle());
    }

    /**
     * 组轮廓是可选的辅助层，逐粒标记按本次导出选择绘制。
     * 输出使用单独文件以保留原始图像。
     */
    static void write(AnnotationExporter.Source source,List<Hit> hits,boolean showGroups,Path path) throws IOException {
        var image=Detector.read(source.file());
        var result=source.result();
        int width=image.getWidth(),height=image.getHeight();
        if (width!=result.width() || height!=result.height()) throw new IOException(tr("BoxRenderer.source_size_changed")+source.file());
        var output=new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB);
        Graphics2D g=output.createGraphics();
        try {
            g.drawImage(image,0,0,null);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
            if (showGroups) for (var group:result.groups()) {
                g.setColor(group.abnormal()?Color.YELLOW:new Color(0x70D8FF));
                g.draw(group.box());
            }
            g.setStroke(new BasicStroke(2));
            for (Hit hit:hits) {
                g.setColor(color(hit.kind()));
                Shape frame=outline(hit);
                g.draw(frame);
                if (hit.kind()!=Kind.MOVED) continue;
                int x=(int)Math.round(hit.centerX()),y=(int)Math.round(hit.centerY());
                int r=Math.min(6,Math.max(2,hit.box().width/5));
                g.setColor(Color.WHITE);
                g.drawLine(x-r,y,x+r,y);
                g.drawLine(x,y-r,x,y+r);
                String text=motionLabel(hit);
                int w=g.getFontMetrics().stringWidth(text)+6;
                int left=Math.max(0,Math.min(width-w,x-w/2));
                Rectangle bounds=frame.getBounds();
                int top=bounds.y-19;
                if (top<0) top=Math.max(0,Math.min(height-17,bounds.y+bounds.height+2));
                g.setColor(new Color(0xD0111B2D,true));
                g.fillRoundRect(left,top,w,17,5,5);
                g.setColor(color(hit.kind()));
                g.drawString(text,left+3,top+13);
            }
        } finally { g.dispose(); }
        if (!ImageIO.write(output,"png",path.toFile())) throw new IOException(tr("BoxRenderer.cannot_save_rendering")+path);
    }
}
