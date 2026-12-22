package com.melon.wafer_detect.model;
import static com.melon.wafer_detect.i18n.Messages.tr;


import java.nio.file.Path;
import java.util.*;
import java.util.regex.Pattern;

/** The first acquisition number is anchored at row 1, column 1. */
public final class LayoutMap {
    /**
     * 视场行列从一开始，与操作员看到的编号一致。
     * 晶格内部索引另由物理布局维护。
     */
    public record Cell(int row, int col) {
        @Override public String toString() { return "R" + row + "  C" + col; }
    }

    private static final Pattern NUMBER = Pattern.compile("^(\\d+)");
    public final Map<Path, Cell> overrides = new HashMap<>();
    public int rows = 30, cols = 25, first = 0;
    public boolean snake, reverseX, reverseY;
    private WaferLayout layout;
    public WaferLayout.Plan savedPlan;
    private List<Cell> path=List.of();
    private Map<Path,Cell> preview=Map.of();
    private boolean automatic;

    /**
     * 自动预览只用于安放队列图片，不代表已完成尺寸标定。
     */
    public boolean automatic() { return automatic; }

    /** Uncalibrated files get distinct visible fields even for duplicate or missing numeric prefixes. */
    public void prepare(List<Path> files) {
        if (layout!=null && !automatic) return;
        var previous=savedPlan;
        int n=Math.max(1,files.size());
        int side=Math.max(3,(int)Math.ceil(Math.sqrt(4.*n/Math.PI)));
        WaferLayout generated;
        do {
            double pitch=101.6/side++;
            // Even field counts straddle the origin, so the preview die centres must do the same.
            double shift=(side-1)%2==0?pitch/2:0;
            generated=new WaferLayout(new WaferLayout.Plan(101.6,0,pitch,pitch,1,pitch,pitch*.4,pitch*.6,
                    0,shift,shift,pitch,pitch,pitch,pitch,true,false,List.of(),Map.of()));
            configure(generated);
        } while (path.size()<n && side<=500);
        automatic=true;
        savedPlan=previous;
        var assigned=new LinkedHashMap<Path,Cell>();
        var remaining=new LinkedHashSet<>(path);
        for (Path file:files) remaining.remove(overrides.get(file));
        var available=remaining.iterator();
        for (Path file:files) if ((!overrides.containsKey(file) || !contains(overrides.get(file))) && available.hasNext()) assigned.put(file,available.next());
        preview=Map.copyOf(assigned);
    }

    /**
     * 在检测批次开始时隔离可变的人工校正表。
     * 预览位置和扫描路径是只读集合，可共享给工作线程。
     */
    public LayoutMap snapshot() {
        var copy=new LayoutMap();
        copy.adopt(this);
        copy.overrides.putAll(overrides);
        copy.rows=rows;
        copy.cols=cols;
        return copy;
    }

    /**
     * 接受布局编辑器的扫描参数与路径。
     * 单图校正独立保存，调用者决定是否一起复制。
     */
    public void adopt(LayoutMap source) {
        first=source.first; snake=source.snake;
        reverseX=source.reverseX; reverseY=source.reverseY;
        layout=source.layout; path=source.path; savedPlan=source.savedPlan;
        automatic=source.automatic; preview=source.preview;
    }
    public WaferLayout layout() { return layout; }
    /**
     * 仅显式启用晶位投影后才使用物理布局约束检测。
     */
    public boolean projects() { return layout!=null && layout.plan.project(); }
    /**
     * 扫描顺序已经包含翻转、蛇形与跳空规则，可直接按序号索引。
     */
    public List<Cell> path() { return path; }

    /**
     * 从物理视场重建扫描路径，并结束自动预览。
     * 蛇形反转按采集行计数，再换算为显示坐标。
     * 紧凑模式跳过没有设计晶粒的视场。
     */
    public void configure(WaferLayout value) {
        automatic=false;
        preview=Map.of();
        layout=value;
        if (layout==null) { path=List.of(); return; }
        savedPlan=layout.plan;
        List<Cell> order=new ArrayList<>();
        for (int i=0;i<layout.rows;i++) for (int j=0;j<layout.cols;j++) {
            boolean backwards=reverseX ^ (snake && i%2!=0);
            Cell c=new Cell(reverseY?layout.rows-i:i+1,backwards?layout.cols-j:j+1);
            if (!layout.plan.compact() || layout.count(c)>0) order.add(c);
        }
        path=List.copyOf(order);
    }

    /**
     * 手工校正优先于平台坐标，平台数据按文件名索引。
     */
    public boolean staged(Path file) {
        return layout!=null && file!=null && !overrides.containsKey(file)
                && layout.plan.stage().containsKey(file.getFileName().toString());
    }
    /**
     * 显示定位来源，方便核对当前视场是否来自标定数据。
     */
    public String method(Path file) {
        return overrides.containsKey(file)?tr("LayoutMap.manual"):automatic?tr("LayoutMap.auto_layout"):staged(file)?tr("LayoutMap.stage"):tr("LayoutMap.scan_path");
    }
    /**
     * 返回视场中心的物理坐标。
     * 平台坐标保留亚视场精度，不能先舍入为行列再用于投影。
     */
    public WaferLayout.Point center(Path file) {
        if (layout==null) return null;
        if (staged(file)) return layout.plan.stage().get(file.getFileName().toString());
        Cell c=locate(file);
        return c==null?null:layout.center(c);
    }

    /**
     * 优先使用人工位置，其次查询自动分配或导入的坐标。
     * 扫描路径使用文件名前缀与起始编号的差值。
     * 无法映射时返回空值，避免越界编号落入错误的视场。
     */
    public Cell locate(Path file) {
        if (file == null) return null;
        Cell manual = overrides.get(file);
        if (manual != null && contains(manual)) return manual;
        if (automatic) return preview.get(file);
        if (manual!=null) return null;
        if (staged(file)) return layout.nearest(layout.plan.stage().get(file.getFileName().toString()));
        var matcher = NUMBER.matcher(file.getFileName().toString());
        if (!matcher.find()) return null;
        int index;
        try {
            index = Integer.parseInt(matcher.group(1)) - first;
        } catch (NumberFormatException e) {
            return null;
        }
        if (layout!=null) return index>=0 && index<path.size()?path.get(index):null;
        if (index < 0 || index >= rows * cols) return null;
        int r = index / cols;
        int c = index % cols;
        boolean backwards = reverseX ^ (snake && r % 2 != 0);
        return new Cell(reverseY ? rows-r : r+1, backwards ? cols-c : c+1);
    }

    /**
     * 校正记录可能来自其他布局，复用前检查当前视场边界。
     */
    public boolean contains(Cell cell) {
        return cell.row>0 && cell.col>0 && cell.row<=(layout==null?rows:layout.rows)
                && cell.col<=(layout==null?cols:layout.cols);
    }
}
