package com.melon.wafer_detect.model;

import javax.imageio.ImageIO;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.List;

public final class Library {
    public record Template(String id, String name, boolean background, double threshold,
                    Path source, Rectangle crop, BufferedImage image, List<Rectangle> sites) {
        @Override public String toString() { return (background ? "背景  " : "HMT  ") + name; }
    }

    public final List<Template> templates = new ArrayList<>();
    public final LayoutMap map = new LayoutMap();
    public record Settings(int radius, int offset, double tolerance, double range, double step) {
        public Settings {
            if (radius < 0 || offset < 0 || radius < offset || tolerance < 0 || range < tolerance
                    || range > 180 || step <= 0 || range/step > 180 || (range > 0 && step > range))
                throw new IllegalArgumentException("搜索半径和角度范围须覆盖容差，每侧最多 180 步，步长不能大于范围");
        }
    }
    public Settings settings = new Settings(10,3,1,10,1);
    private final Path folder;
    private final Path index;

    public Library(Path folder) throws IOException {
        this.folder = folder;
        index = folder.resolve("library.properties");
        if (!Files.exists(index)) return;
        Properties p = new Properties();
        try (var in = Files.newInputStream(index)) { p.load(in); }
        map.rows = Integer.parseInt(p.getProperty("rows"));
        map.cols = Integer.parseInt(p.getProperty("cols"));
        map.first = Integer.parseInt(p.getProperty("first"));
        map.snake = Boolean.parseBoolean(p.getProperty("snake"));
        settings = new Settings(Integer.parseInt(p.getProperty("radius","10")),
                Integer.parseInt(p.getProperty("offset","3")),
                Double.parseDouble(p.getProperty("tolerance","1")),
                Double.parseDouble(p.getProperty("range","10")),
                Double.parseDouble(p.getProperty("step","1")));
        map.reverseX = Boolean.parseBoolean(p.getProperty("reverseX"));
        map.reverseY = Boolean.parseBoolean(p.getProperty("reverseY"));
        for (String key : p.stringPropertyNames()) {
            if (key.startsWith("file.")) {
                String[] rc = p.getProperty(key).split(",");
                map.overrides.put(Path.of(key.substring(5)),
                        new LayoutMap.Cell(Integer.parseInt(rc[0]), Integer.parseInt(rc[1])));
            }
        }
        for (String id : p.getProperty("templates", "").split(",")) {
            if (id.isEmpty()) continue;
            BufferedImage image = ImageIO.read(folder.resolve(id + ".png").toFile());
            if (image == null) throw new IOException("模板图片损坏 " + id);
            List<Rectangle> sites = new ArrayList<>();
            for (String area : p.getProperty(id + ".sites", "").split(";")) {
                if (!area.isEmpty()) sites.add(parse(area));
            }
            templates.add(new Template(id, p.getProperty(id + ".name"),
                    Boolean.parseBoolean(p.getProperty(id + ".background")),
                    Double.parseDouble(p.getProperty(id + ".threshold")),
                    Path.of(p.getProperty(id + ".source")), parse(p.getProperty(id + ".crop")),
                    image, sites));
        }
    }

    private static Rectangle parse(String value) {
        int[] xywh = Arrays.stream(value.split(",")).mapToInt(Integer::parseInt).toArray();
        return new Rectangle(xywh[0], xywh[1], xywh[2], xywh[3]);
    }

    private static String encode(Rectangle r) {
        return r.x + "," + r.y + "," + r.width + "," + r.height;
    }

    public void add(String name, boolean background, double threshold, Path source,
             BufferedImage image, Rectangle crop) throws IOException {
        if (crop.width < 4 || crop.height < 4) throw new IllegalArgumentException("选区至少为 4 × 4 像素");
        if (!background && templates.stream().anyMatch(t->t.sites.contains(crop)))
            throw new IllegalArgumentException("此位置已有晶粒，请先在模板与阵列中移除对应点");
        Files.createDirectories(folder);
        String id = UUID.randomUUID().toString();
        Path png = folder.resolve(id + ".png");
        ImageIO.write(image.getSubimage(crop.x, crop.y, crop.width, crop.height), "png", png.toFile());
        Template t = new Template(id, name, background, threshold, source, new Rectangle(crop),
                ImageIO.read(png.toFile()), new ArrayList<>());
        if (!background) t.sites.add(new Rectangle(crop));
        templates.add(t);
        try { save(); } catch (IOException ex) {
            templates.remove(t);
            Files.deleteIfExists(png);
            throw ex;
        }
    }

    public void remove(Template t) throws IOException {
        int i = templates.indexOf(t);
        templates.remove(i);
        try { save(); } catch (IOException ex) {
            templates.add(i, t);
            throw ex;
        }
        Files.deleteIfExists(folder.resolve(t.id + ".png"));
    }

    public void save() throws IOException {
        Files.createDirectories(folder);
        Properties p = new Properties();
        p.setProperty("rows", "" + map.rows);
        p.setProperty("cols", "" + map.cols);
        p.setProperty("first", "" + map.first);
        p.setProperty("snake", "" + map.snake);
        p.setProperty("radius", "" + settings.radius);
        p.setProperty("offset", "" + settings.offset);
        p.setProperty("tolerance", "" + settings.tolerance);
        p.setProperty("range", "" + settings.range);
        p.setProperty("step", "" + settings.step);
        p.setProperty("reverseX", "" + map.reverseX);
        p.setProperty("reverseY", "" + map.reverseY);
        map.overrides.forEach((path, cell) -> p.setProperty("file." + path, cell.row() + "," + cell.col()));
        StringJoiner ids = new StringJoiner(",");
        for (Template t : templates) {
            String key = t.id + ".";
            ids.add(t.id);
            p.setProperty(key + "name", t.name);
            p.setProperty(key + "background", "" + t.background);
            p.setProperty(key + "threshold", "" + t.threshold);
            p.setProperty(key + "source", t.source.toString());
            p.setProperty(key + "crop", encode(t.crop));
            StringJoiner sites = new StringJoiner(";");
            t.sites.forEach(area -> sites.add(encode(area)));
            p.setProperty(key + "sites", sites.toString());
        }
        p.setProperty("templates", ids.toString());
        Path tmp = Files.createTempFile(folder, "index-", ".tmp");
        try {
            try (var out = Files.newOutputStream(tmp)) { p.store(out, "Wafer Detect"); }
            Files.move(tmp, index, StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(tmp); }
    }
}
