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

    public Cell locate(Path file) {
        if (file == null) return null;
        Cell manual = overrides.get(file);
        if (manual != null) return contains(manual) ? manual : null;
        var matcher = NUMBER.matcher(file.getFileName().toString());
        if (!matcher.find()) return null;
        int index;
        try {
            index = Integer.parseInt(matcher.group(1)) - first;
        } catch (NumberFormatException e) {
            return null;
        }
        if (index < 0 || index >= rows * cols) return null;
        int r = index / cols;
        int c = index % cols;
        boolean backwards = reverseX ^ (snake && r % 2 != 0);
        return new Cell(reverseY ? rows-r : r+1, backwards ? cols-c : c+1);
    }

    public boolean contains(Cell cell) {
        return cell.row > 0 && cell.row <= rows && cell.col > 0 && cell.col <= cols;
    }
}
