package com.melon.wafer_detect.model;

import java.nio.file.Path;
import java.util.*;
import java.util.regex.Pattern;

/** The first acquisition number is anchored at row 1, column 1. */
public final class LayoutMap {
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
    public WaferLayout layout() { return layout; }
    public boolean projects() { return layout!=null && layout.plan.project(); }
    public List<Cell> path() { return path; }

    public void configure(WaferLayout value) {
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

    public boolean staged(Path file) {
        return layout!=null && file!=null && !overrides.containsKey(file)
                && layout.plan.stage().containsKey(file.getFileName().toString());
    }
    public String method(Path file) {
        return overrides.containsKey(file)?"人工标定":staged(file)?"机台坐标":layout!=null?"扫描路径":"编号推算";
    }
    public WaferLayout.Point center(Path file) {
        if (layout==null) return null;
        if (staged(file)) return layout.plan.stage().get(file.getFileName().toString());
        Cell c=locate(file);
        return c==null?null:layout.center(c);
    }

    public Cell locate(Path file) {
        if (file == null) return null;
        Cell manual = overrides.get(file);
        if (manual != null) return contains(manual) ? manual : null;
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

    public boolean contains(Cell cell) {
        return cell.row>0 && cell.col>0 && cell.row<=(layout==null?rows:layout.rows)
                && cell.col<=(layout==null?cols:layout.cols);
    }
}
