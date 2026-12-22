package com.melon.wafer_detect.model;

import javax.imageio.ImageIO;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.List;

public final class Library {
    public enum Type {
        NORMAL("HMT","正常晶粒",1), BACKGROUND("背景","缺晶",1), BROKEN("断裂","主动标记",3),
        ROTATED("旋转","主动标记",2), SHIFTED("移位","主动标记",2);
        public final String label;
        public final int defaultPriority;
        private final String description;
        Type(String label,String description,int priority) {
            this.label=label;
            this.description=description;
            defaultPriority=priority;
        }
        @Override public String toString() { return label+"  ·  "+description; }
    }

    public record Template(String id, String name, Type type, double threshold, double weight, int priority,
                    double angle, Path source, Rectangle crop, BufferedImage image, List<Rectangle> sites,
                    Rectangle reviewSite) {
        public Template {
            Objects.requireNonNull(type);
            if (priority<1 || priority>9) throw new IllegalArgumentException("优先级须在 1 到 9 之间");
            if (!(threshold>0 && threshold<=1 && weight>0 && Double.isFinite(weight)))
                throw new IllegalArgumentException("阈值应在 (0, 1] 内，匹配权重必须大于零");
            if (!(Math.abs(angle)<=180)) throw new IllegalArgumentException("选框角度须在 ±180° 内");
        }
        public boolean normal() { return type==Type.NORMAL; }
        public boolean background() { return type==Type.BACKGROUND; }
        public Template tuned(double score,double votes) {
            return tuned(score,votes,priority);
        }
        public Template tuned(double score,double votes,int level) {
            return new Template(id,name,type,score,votes,level,angle,source,crop,image,sites,reviewSite);
        }
        @Override public String toString() { return type.label+"  "+name; }
    }

    public final List<Template> templates = new ArrayList<>();
    public record Group(String id, String name, String hmtId, BufferedImage image,
                        List<Rectangle> slots, double threshold) {
        public Group {
            slots=slots.stream().map(Rectangle::new).toList();
            if (slots.isEmpty() || !(threshold>0 && threshold<=1))
                throw new IllegalArgumentException("请至少标定一颗晶粒并检查组阈值");
            Rectangle bounds=new Rectangle(image.getWidth(),image.getHeight());
            for (int i=0;i<slots.size();i++) {
                Rectangle slot=slots.get(i);
                if (!bounds.contains(slot)) throw new IllegalArgumentException("晶粒越出组框");
                for (int j=0;j<i;j++) if (slots.get(j).intersects(slot))
                    throw new IllegalArgumentException("组内晶粒框重叠");
            }
        }
        @Override public String toString() { return name+"  ·  "+slots.size()+" 颗"; }
    }
    public final List<Group> groups=new ArrayList<>();
    public boolean useGroups;
    public final LayoutMap map = new LayoutMap();
    public enum Algorithm {
        HMT("HMT 模板匹配"), RECTANGLE("最小外接旋转矩形"), PCA("PCA 主轴"), DUAL("双亮区质心连线");
        private final String label;
        Algorithm(String label) { this.label=label; }
        @Override public String toString() { return label; }
    }
    public record DarkSettings(boolean enabled,double rowStd,double lapVariance,double sigma,int inset,boolean compare) {
        public DarkSettings() { this(true,5.9,7,1,5,false); }
        public DarkSettings {
            if (!(rowStd>0 && rowStd<=255 && lapVariance>0 && lapVariance<=2000000
                    && sigma>=.1 && sigma<=5 && inset>=0 && inset<=100))
                throw new IllegalArgumentException("请检查暗晶复判参数");
        }
    }
    public record ShapeSettings(int threshold,int kernel,int minArea,int minPercent,int maxPercent,
                                int brightThreshold,boolean groupSites,int offset,double tolerance,DarkSettings dark) {
        public ShapeSettings(int threshold,int kernel,int minArea,int minPercent,int maxPercent,
                             int brightThreshold,boolean groupSites,int offset,double tolerance) {
            this(threshold,kernel,minArea,minPercent,maxPercent,brightThreshold,groupSites,offset,tolerance,new DarkSettings());
        }
        public ShapeSettings() { this(85,3,100,70,130,155,false,3,3); }
        public ShapeSettings {
            Objects.requireNonNull(dark);
            if (offset<0 || offset>1000 || !(tolerance>=0 && tolerance<=90)
                    || threshold<0 || threshold>254 || kernel<1 || kernel>15 || kernel%2==0 || minArea<1
                    || minPercent<1 || minPercent>100 || maxPercent<100 || brightThreshold<1 || brightThreshold>255)
                throw new IllegalArgumentException("请检查分割参数，核尺寸应为 1 到 15 的奇数");
        }
    }
    public record Settings(int radius, int offset, double tolerance, double range, double step, double overrideMargin,
                           Algorithm algorithm,ShapeSettings shape,GroupPlan positioning) {
        public Settings(int radius,int offset,double tolerance,double range,double step,double overrideMargin,
                        Algorithm algorithm,ShapeSettings shape) {
            this(radius,offset,tolerance,range,step,overrideMargin,algorithm,shape,new GroupPlan());
        }
        public static final double DEFAULT_MARGIN=.03;
        public Settings(int radius,int offset,double tolerance,double range,double step,double margin) {
            this(radius,offset,tolerance,range,step,margin,Algorithm.HMT,new ShapeSettings());
        }
        public Settings(int radius,int offset,double tolerance,double range,double step) {
            this(radius,offset,tolerance,range,step,DEFAULT_MARGIN);
        }
        public Settings {
            Objects.requireNonNull(algorithm);
            Objects.requireNonNull(shape);
            if (algorithm==Algorithm.DUAL && shape.brightThreshold<=shape.threshold)
                throw new IllegalArgumentException("亮区阈值须高于分割阈值");
            if (!(overrideMargin>=0 && overrideMargin<=1))
                throw new IllegalArgumentException("覆盖分差须在 0 到 1 之间");
            if (radius < 0 || offset < 0 || radius < offset || tolerance < 0 || range < tolerance
                    || range > 180 || step <= 0 || range/step > 180 || (range > 0 && step > range))
                throw new IllegalArgumentException("搜索半径和角度范围须覆盖容差，每侧最多 180 步，步长不能大于范围");
        }
    }
    public Settings settings = new Settings(10,3,1,10,1);
    public record Parallelism(int images,int perImage) {
        public Parallelism {
            if (images<1 || perImage<1) throw new IllegalArgumentException("线程数至少为 1");
        }
        public static Parallelism defaults() {
            int cores=Runtime.getRuntime().availableProcessors();
            int images=cores>=4?2:1;
            return new Parallelism(images,Math.max(1,Math.min(8,(cores-1)/images)));
        }
    }
    public Parallelism parallelism=Parallelism.defaults();
    private final Path folder;
    private final Path index;
    public Path directory() { return folder.toAbsolutePath().normalize(); }

    public Library(Path folder) throws IOException {
        this.folder = folder;
        index = folder.resolve("library.properties");
        if (!Files.exists(index)) return;
        Properties p = new Properties();
        try (var in = Files.newInputStream(index)) { p.load(in); }
        parallelism=new Parallelism(Integer.parseInt(p.getProperty("parallelImages",""+parallelism.images)),
                Integer.parseInt(p.getProperty("threadsPerImage",""+parallelism.perImage)));
        map.rows = Integer.parseInt(p.getProperty("rows"));
        map.cols = Integer.parseInt(p.getProperty("cols"));
        map.first = Integer.parseInt(p.getProperty("first"));
        map.snake = Boolean.parseBoolean(p.getProperty("snake"));
        settings = new Settings(Integer.parseInt(p.getProperty("radius","10")),
                Integer.parseInt(p.getProperty("offset","3")),
                Double.parseDouble(p.getProperty("tolerance","1")),
                Double.parseDouble(p.getProperty("range","10")),
                Double.parseDouble(p.getProperty("step","1")),
                Double.parseDouble(p.getProperty("overrideMargin",Double.toString(Settings.DEFAULT_MARGIN))),
                Algorithm.valueOf(p.getProperty("algorithm","HMT")),
                new ShapeSettings(Integer.parseInt(p.getProperty("grayThreshold","85")),
                        Integer.parseInt(p.getProperty("kernel","3")),Integer.parseInt(p.getProperty("minArea","100")),
                        Integer.parseInt(p.getProperty("minPercent","70")),Integer.parseInt(p.getProperty("maxPercent","130")),
                        Integer.parseInt(p.getProperty("brightThreshold","155")),Boolean.parseBoolean(p.getProperty("groupSites")),
                        Integer.parseInt(p.getProperty("shapeOffset","3")),Double.parseDouble(p.getProperty("shapeTolerance","3")),
                        p.containsKey("dark") ? new com.google.gson.Gson().fromJson(p.getProperty("dark"),DarkSettings.class)
                                : new DarkSettings()),
                p.containsKey("positioning")?new com.google.gson.Gson().fromJson(p.getProperty("positioning"),GroupPlan.class):new GroupPlan());
        map.reverseX = Boolean.parseBoolean(p.getProperty("reverseX"));
        map.reverseY = Boolean.parseBoolean(p.getProperty("reverseY"));
        if (p.containsKey("waferLayout")) {
            map.savedPlan=new com.google.gson.Gson().fromJson(p.getProperty("waferLayout"),WaferLayout.Plan.class);
            if (Boolean.parseBoolean(p.getProperty("layoutEnabled","true"))) map.configure(new WaferLayout(map.savedPlan));
        }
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
            String legacy=Boolean.parseBoolean(p.getProperty(id+".background"))?"BACKGROUND":"NORMAL";
            Type type=Type.valueOf(p.getProperty(id+".type",legacy));
            templates.add(new Template(id, p.getProperty(id + ".name"),type,
                    Double.parseDouble(p.getProperty(id + ".threshold")),
                    Double.parseDouble(p.getProperty(id+".weight","1")),
                    Integer.parseInt(p.getProperty(id+".priority",Integer.toString(type.defaultPriority))),
                    Double.parseDouble(p.getProperty(id+".angle","0")),
                    Path.of(p.getProperty(id + ".source")), parse(p.getProperty(id + ".crop")),
                    image, sites,p.containsKey(id+".reviewSite")?parse(p.getProperty(id+".reviewSite")):null));
        }
        for (String id:p.getProperty("groups","").split(",")) {
            if (id.isEmpty()) continue;
            String key=id+".";
            groups.add(new Group(id,p.getProperty(key+"name"),p.getProperty(key+"hmt"),
                    ImageIO.read(folder.resolve(id+".png").toFile()),
                    Arrays.stream(p.getProperty(key+"slots").split(";")).map(Library::parse).toList(),
                    Double.parseDouble(p.getProperty(key+"score"))));
        }
        useGroups=Boolean.parseBoolean(p.getProperty("useGroups","false")) && !groups.isEmpty();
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
        add(name,background?Type.BACKGROUND:Type.NORMAL,threshold,1,0,source,image,crop);
    }

    public void add(String name, Type type, double threshold, double weight, double angle,
                    Path source, BufferedImage image, Rectangle crop) throws IOException {
        add(name,type,threshold,weight,type.defaultPriority,angle,source,image,crop);
    }

    public void add(String name, Type type, double threshold, double weight, int priority, double angle,
                    Path source, BufferedImage image, Rectangle crop) throws IOException {
        store(name,type,threshold,weight,priority,angle,source,image,crop,null,null);
    }

    public Template addReview(Type type,Path source,BufferedImage image,Rectangle site,Rectangle box,double angle)
            throws IOException {
        Path file=source.toAbsolutePath().normalize();
        Template old=templates.stream().filter(t->file.equals(t.source) && site.equals(t.reviewSite))
                .findFirst().orElse(null);
        boolean same=old!=null && old.type==type;
        String name=type.label+"复查-"+(int)site.getCenterX()+"-"+(int)site.getCenterY()+" · "+file.getFileName();
        return store(name,type,same?old.threshold:.95,same?old.weight:1,same?old.priority:type.defaultPriority,
                angle,file,image,box,new Rectangle(site),old);
    }

    private Template store(String name,Type type,double threshold,double weight,int priority,double angle,
                           Path source,BufferedImage image,Rectangle crop,Rectangle reviewSite,Template old) throws IOException {
        if (crop.width < 4 || crop.height < 4) throw new IllegalArgumentException("选区至少为 4 × 4 像素");
        if (reviewSite==null && type==Type.NORMAL && templates.stream().anyMatch(t->t.sites.contains(crop)))
            throw new IllegalArgumentException("此位置已有正常晶粒，请选择另一处");
        if (!TemplateCrop.fits(image,crop,angle)) throw new IllegalArgumentException("选框超出原图，请调整角度或重新框选");
        Files.createDirectories(folder);
        String id = UUID.randomUUID().toString();
        Path png = folder.resolve(id + ".png");
        BufferedImage sample=TemplateCrop.extract(image,crop,angle,type==Type.NORMAL);
        Template t = new Template(id,name,type,threshold,weight,priority,angle,source,new Rectangle(crop),
                sample,new ArrayList<>(),reviewSite);
        if (t.normal() && reviewSite==null) t.sites.add(new Rectangle(crop));
        int index=old==null?templates.size():templates.indexOf(old);
        try {
            if (!ImageIO.write(sample,"png",png.toFile())) throw new IOException("无法保存模板图片");
            if (old==null) templates.add(t);
            else templates.set(index,t);
            save();
        } catch (IOException ex) {
            if (old==null) templates.remove(t);
            else templates.set(index,old);
            Files.deleteIfExists(png);
            throw ex;
        }
        if (old!=null) {
            // The index already points at the new sample. Cleanup must not undo a committed review.
            try { Files.deleteIfExists(folder.resolve(old.id+".png")); }
            catch (IOException ex) { System.getLogger(Library.class.getName()).log(System.Logger.Level.WARNING,"旧复查模板未清理",ex); }
        }
        return t;
    }

    public void remove(Template t) throws IOException {
        if (groups.stream().anyMatch(g->g.hmtId.equals(t.id)))
            throw new IOException("晶粒组正在使用该 HMT，请先删除关联组");
        int i = templates.indexOf(t);
        templates.remove(i);
        try { save(); } catch (IOException ex) {
            templates.add(i, t);
            throw ex;
        }
        Files.deleteIfExists(folder.resolve(t.id + ".png"));
    }

    public void addGroup(String name,Template hmt,BufferedImage crop,List<Rectangle> slots,double threshold) throws IOException {
        if (!hmt.normal() || hmt.reviewSite!=null || !templates.contains(hmt) || slots.stream().anyMatch(s ->
                s.width!=hmt.image.getWidth() || s.height!=hmt.image.getHeight()))
            throw new IllegalArgumentException("组内晶粒尺寸与选定 HMT 不一致");
        String id=UUID.randomUUID().toString();
        // Keep the small crop independent of the full wafer image.
        BufferedImage copy=new BufferedImage(crop.getWidth(),crop.getHeight(),BufferedImage.TYPE_INT_RGB);
        var g=copy.createGraphics();
        g.drawImage(crop,0,0,null);
        g.dispose();
        Group group=new Group(id,name,hmt.id,copy,slots,threshold);
        Files.createDirectories(folder);
        Path file=folder.resolve(id+".png");
        ImageIO.write(copy,"png",file.toFile());
        boolean previous=useGroups;
        groups.add(group);
        useGroups=true;
        try { save(); } catch(IOException ex) {
            groups.remove(group);
            useGroups=previous;
            Files.deleteIfExists(file);
            throw ex;
        }
    }

    public void removeGroup(Group group) throws IOException {
        int index=groups.indexOf(group);
        boolean previous=useGroups;
        groups.remove(index);
        if (groups.isEmpty()) useGroups=false;
        try { save(); } catch(IOException ex) {
            groups.add(index,group);
            useGroups=previous;
            throw ex;
        }
        Files.deleteIfExists(folder.resolve(group.id+".png"));
    }

    public void save() throws IOException {
        Files.createDirectories(folder);
        Properties p = new Properties();
        p.setProperty("rows", "" + map.rows);
        p.setProperty("parallelImages", "" + parallelism.images);
        p.setProperty("threadsPerImage", "" + parallelism.perImage);
        p.setProperty("cols", "" + map.cols);
        p.setProperty("first", "" + map.first);
        p.setProperty("snake", "" + map.snake);
        p.setProperty("radius", "" + settings.radius);
        p.setProperty("offset", "" + settings.offset);
        p.setProperty("tolerance", "" + settings.tolerance);
        p.setProperty("range", "" + settings.range);
        p.setProperty("step", "" + settings.step);
        p.setProperty("overrideMargin", "" + settings.overrideMargin);
        p.setProperty("algorithm",settings.algorithm.name());
        p.setProperty("positioning",new com.google.gson.Gson().toJson(settings.positioning));
        var shape=settings.shape;
        p.setProperty("grayThreshold",""+shape.threshold);
        p.setProperty("kernel",""+shape.kernel);
        p.setProperty("minArea",""+shape.minArea);
        p.setProperty("minPercent",""+shape.minPercent);
        p.setProperty("maxPercent",""+shape.maxPercent);
        p.setProperty("brightThreshold",""+shape.brightThreshold);
        p.setProperty("groupSites",""+shape.groupSites);
        p.setProperty("shapeOffset",""+shape.offset);
        p.setProperty("shapeTolerance",""+shape.tolerance);
        p.setProperty("dark",new com.google.gson.Gson().toJson(shape.dark));
        p.setProperty("reverseX", "" + map.reverseX);
        p.setProperty("reverseY", "" + map.reverseY);
        if (map.savedPlan!=null) p.setProperty("waferLayout",new com.google.gson.Gson().toJson(map.savedPlan));
        p.setProperty("layoutEnabled",""+(map.layout()!=null && !map.automatic()));
        map.overrides.forEach((path, cell) -> p.setProperty("file." + path, cell.row() + "," + cell.col()));
        StringJoiner ids = new StringJoiner(",");
        for (Template t : templates) {
            String key = t.id + ".";
            ids.add(t.id);
            p.setProperty(key + "name", t.name);
            p.setProperty(key + "background", "" + t.background());
            p.setProperty(key + "type", t.type.name());
            p.setProperty(key + "weight", "" + t.weight);
            p.setProperty(key + "priority", "" + t.priority);
            p.setProperty(key + "angle", "" + t.angle);
            p.setProperty(key + "threshold", "" + t.threshold);
            p.setProperty(key + "source", t.source.toString());
            p.setProperty(key + "crop", encode(t.crop));
            if (t.reviewSite!=null) p.setProperty(key+"reviewSite",encode(t.reviewSite));
            StringJoiner sites = new StringJoiner(";");
            t.sites.forEach(area -> sites.add(encode(area)));
            p.setProperty(key + "sites", sites.toString());
        }
        p.setProperty("templates", ids.toString());
        p.setProperty("useGroups",""+useGroups);
        StringJoiner groupIds=new StringJoiner(",");
        for (Group group:groups) {
            String key=group.id+".";
            groupIds.add(group.id);
            p.setProperty(key+"name",group.name);
            p.setProperty(key+"hmt",group.hmtId);
            p.setProperty(key+"score",""+group.threshold);
            StringJoiner slots=new StringJoiner(";");
            group.slots.forEach(s->slots.add(encode(s)));
            p.setProperty(key+"slots",slots.toString());
        }
        p.setProperty("groups",groupIds.toString());
        Path tmp = Files.createTempFile(folder, "index-", ".tmp");
        try {
            try (var out = Files.newOutputStream(tmp)) { p.store(out, "Wafer Detect"); }
            Files.move(tmp, index, StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(tmp); }
    }
}
