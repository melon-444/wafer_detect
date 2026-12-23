package com.melon.wafer_detect.model;
import static com.melon.wafer_detect.i18n.Messages.tr;


import javax.imageio.ImageIO;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.List;

/**
 * 当前存档的模板、晶粒组、定位设置和物理布局。
 * 图片与参数索引分别保存，用稳定标识建立引用。
 * 界面修改可变集合，批处理从这里取得本次输入。
 */
public final class Library {
    /**
     * 样本类型决定默认优先级和投票类别。
     * 模板分类与最终四种检测结果分开，允许多种姿态样本共同投票。
     */
    public enum Type {
        NORMAL("HMT","Library.normal_die",1), BACKGROUND("Library.background","Detector.missing",1), BROKEN("Detector.broken","Library.labeled",3),
        ROTATED("Library.rotated","Library.labeled",2), SHIFTED("Library.shifted","Library.labeled",2);
        private final String label;
        public String label() { return tr(label); }
        public final int defaultPriority;
        private final String description;
        Type(String label,String description,int priority) {
            this.label=label;
            this.description=description;
            defaultPriority=priority;
        }
        @Override public String toString() { return label()+"  ·  "+tr(description); }
    }

    /**
     * 单粒模板同时记录原始框和样本姿态。
     * 阈值筛选有效匹配，权重参与同类累加，优先级影响分差内的覆盖。
     * 人工复查另存设计位置以便下次更新同一处样本。
     */
    public record Template(String id, String name, Type type, double threshold, double weight, int priority,
                    double angle, Path source, Rectangle crop, BufferedImage image, List<Rectangle> sites,
                    Rectangle reviewSite) {
        /**
         * 在模板进入匹配器前检查票重、优先级和角度范围。
         * 非法值会影响整张图片的投票结果。
         */
        public Template {
            Objects.requireNonNull(type);
            if (priority<1 || priority>9) throw new IllegalArgumentException(tr("Library.priority_must_be_1_9"));
            if (!(threshold>0 && threshold<=1 && weight>0 && Double.isFinite(weight)))
                throw new IllegalArgumentException(tr("Library.threshold_must_be_in_0_1_and_weight_p"));
            if (!(Math.abs(angle)<=180)) throw new IllegalArgumentException(tr("Library.angle_must_be_within_180"));
        }
        public boolean normal() { return type==Type.NORMAL; }
        public boolean background() { return type==Type.BACKGROUND; }
        /**
         * 只调整分数和票重时沿用当前优先级。
         */
        public Template tuned(double score,double votes) {
            return tuned(score,votes,priority);
        }
        /**
         * 用新记录替换参数，保留已有标识及样本图像。
         * 这样组对正常模板的引用保持有效。
         */
        public Template tuned(double score,double votes,int level) {
            return new Template(id,name,type,score,votes,level,angle,source,crop,image,sites,reviewSite);
        }
        @Override public String toString() { return type.label()+"  "+name; }
    }

    public final List<Template> templates = new ArrayList<>();
    /**
     * 组框使用独立的整组匹配阈值。
     * 各晶粒框相对于组图左上角，用于生成待检位置。
     * 单粒分类的阈值仍由被引用的模板控制。
     */
    public record Group(String id, String name, String hmtId, BufferedImage image,
                        List<Rectangle> slots, double threshold) {
        /**
         * 所有晶位都必须完整落在模板内且互不相交。
         * 允许只有一个晶位的边界组。
         */
        public Group {
            slots=slots.stream().map(Rectangle::new).toList();
            if (slots.isEmpty() || !(threshold>0 && threshold<=1))
                throw new IllegalArgumentException(tr("Library.mark_a_die_and_check_the_group_thresh"));
            Rectangle bounds=new Rectangle(image.getWidth(),image.getHeight());
            for (int i=0;i<slots.size();i++) {
                Rectangle slot=slots.get(i);
                if (!bounds.contains(slot)) throw new IllegalArgumentException(tr("Library.die_outside_group"));
                for (int j=0;j<i;j++) if (slots.get(j).intersects(slot))
                    throw new IllegalArgumentException(tr("Library.overlapping_dies"));
            }
        }
        @Override public String toString() { return name+"  ·  "+slots.size()+tr("Library.dies"); }
    }
    public final List<Group> groups=new ArrayList<>();
    public boolean useGroups;
    public final LayoutMap map = new LayoutMap();
    /**
     * 存档中的算法名决定单粒检测引擎。
     * 选择几何算法时仍可复用模板提供的组位置。
     */
    public enum Algorithm {
        HMT("Library.hmt_matching"), RECTANGLE("Library.min_area_rectangle"), PCA("Library.pca_axis"), DUAL("Library.bright_pair_axis");
        private final String label;
        Algorithm(String label) { this.label=label; }
        @Override public String toString() { return tr(label); }
    }
    /**
     * 仅在没有有效轮廓的晶位上检验暗晶。
     * 行均值波动和高斯平滑后的拉普拉斯方差分别衡量条纹与局部纹理。
     */
    public record DarkSettings(boolean enabled,double rowStd,double lapVariance,double sigma,int inset,boolean compare) {
        /**
         * 默认阈值来自已人工核对的暗晶和背景样本。
         * 背景对照需要额外采样，默认关闭。
         */
        public DarkSettings() { this(true,5.9,7,1,5,false); }
        public DarkSettings {
            if (!(rowStd>0 && rowStd<=255 && lapVariance>0 && lapVariance<=2000000
                    && sigma>=.1 && sigma<=5 && inset>=0 && inset<=100))
                throw new IllegalArgumentException(tr("Library.check_dark_die_settings"));
        }
    }
    /** 两端相对转角与整颗晶粒的姿态容差相互独立。 */
    public record EdgeSettings(boolean enabled,double tolerance) {
        public EdgeSettings() { this(true,15); }
        public EdgeSettings {
            if (!(tolerance>=0 && tolerance<=90))
                throw new IllegalArgumentException(tr("Library.invalid_edge_tolerance"));
        }
    }
    /**
     * 几何分割和姿态估计的共享配置。
     * 面积百分比相对于当前图的轮廓中位数，位移容差使用像素。
     */
    public record ShapeSettings(int threshold,int kernel,int minArea,int minPercent,int maxPercent,
                                int brightThreshold,boolean groupSites,int offset,double tolerance,DarkSettings dark,EdgeSettings edges) {
        public ShapeSettings(int threshold,int kernel,int minArea,int minPercent,int maxPercent,
                             int brightThreshold,boolean groupSites,int offset,double tolerance,DarkSettings dark) {
            this(threshold,kernel,minArea,minPercent,maxPercent,brightThreshold,groupSites,offset,tolerance,dark,new EdgeSettings());
        }
        /**
         * 兼容没有单独暗晶复判设置的调用方。
         */
        public ShapeSettings(int threshold,int kernel,int minArea,int minPercent,int maxPercent,
                             int brightThreshold,boolean groupSites,int offset,double tolerance) {
            this(threshold,kernel,minArea,minPercent,maxPercent,brightThreshold,groupSites,offset,tolerance,new DarkSettings());
        }
        public ShapeSettings() { this(85,3,100,70,130,155,false,3,3); }
        /**
         * 先校验面积区间和姿态容差，避免启动整批任务后才发现参数错误。
         */
        public ShapeSettings {
            Objects.requireNonNull(dark);
            Objects.requireNonNull(edges);
            if (offset<0 || offset>1000 || !(tolerance>=0 && tolerance<=90)
                    || threshold<0 || threshold>254 || kernel<1 || kernel>15 || kernel%2==0 || minArea<1
                    || minPercent<1 || minPercent>100 || maxPercent<100 || brightThreshold<1 || brightThreshold>255)
                throw new IllegalArgumentException(tr("Library.use_an_odd_kernel_from_1_to_15"));
        }
    }
    /**
     * 固定一次检测使用的搜索范围、分类算法和组定位策略。
     * 搜索半径限制候选位置，位移容差决定分类。
     * 覆盖分差约束优先级能改变结果的范围。
     */
    public record Settings(int radius, int offset, double tolerance, double range, double step, double overrideMargin,
                           Algorithm algorithm,ShapeSettings shape,GroupPlan positioning) {
        /**
         * 兼容缺少组定位参数的存档，使用局部匹配作为起点。
         */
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
        /**
         * 双亮区分割要求亮点阈值高于前景阈值。
         * 搜索范围必须覆盖容差范围，避免搜索不到原本可接受的姿态。
         */
        public Settings {
            Objects.requireNonNull(algorithm);
            Objects.requireNonNull(shape);
            if (algorithm==Algorithm.DUAL && shape.brightThreshold<=shape.threshold)
                throw new IllegalArgumentException(tr("Library.bright_threshold_must_exceed_segmenta"));
            if (!(overrideMargin>=0 && overrideMargin<=1))
                throw new IllegalArgumentException(tr("Library.override_margin_must_be_0_1"));
            if (radius < 0 || offset < 0 || radius < offset || tolerance < 0 || range < tolerance
                    || range > 180 || step <= 0 || range/step > 180 || (range > 0 && step > range))
                throw new IllegalArgumentException(tr("Library.search_limits_must_cover_tolerances_a"));
        }
    }
    public Settings settings = new Settings(10,3,1,10,1);
    /**
     * 外层限制同时解码的图片数，内层限制每张图的并行任务。
     * 两层预算相乘决定高负载时的并发规模。
     */
    public record Parallelism(int images,int perImage) {
        public Parallelism {
            if (images<1 || perImage<1) throw new IllegalArgumentException(tr("Library.at_least_one_thread_required"));
        }
        /**
         * 根据可用处理器分摊内层预算，限制默认同时处理的大图数。
         */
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

    /**
     * 按索引恢复模板参数、样本图、组引用和校正位置。
     * 缺失的可选配置使用兼容默认值。
     * 模板图损坏时中止加载，避免在不完整的样本库上继续检测。
     */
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
                                : new DarkSettings(),
                        p.containsKey("brightEdges") ? new com.google.gson.Gson().fromJson(p.getProperty("brightEdges"),EdgeSettings.class)
                                : new EdgeSettings()),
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
            if (image == null) throw new IOException(tr("Library.damaged_template") + id);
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

    /**
     * 按左上角、宽度、高度的固定顺序读取像素矩形。
     */
    private static Rectangle parse(String value) {
        int[] xywh = Arrays.stream(value.split(",")).mapToInt(Integer::parseInt).toArray();
        return new Rectangle(xywh[0], xywh[1], xywh[2], xywh[3]);
    }

    /**
     * 与读取端保持同样的字段顺序，避免把宽高误作右下角。
     */
    private static String encode(Rectangle r) {
        return r.x + "," + r.y + "," + r.width + "," + r.height;
    }

    public void add(String name, boolean background, double threshold, Path source,
             BufferedImage image, Rectangle crop) throws IOException {
        add(name,background?Type.BACKGROUND:Type.NORMAL,threshold,1,0,source,image,crop);
    }

    /**
     * 省略优先级时使用对应样本类型的默认值。
     */
    public void add(String name, Type type, double threshold, double weight, double angle,
                    Path source, BufferedImage image, Rectangle crop) throws IOException {
        add(name,type,threshold,weight,type.defaultPriority,angle,source,image,crop);
    }

    public void add(String name, Type type, double threshold, double weight, int priority, double angle,
                    Path source, BufferedImage image, Rectangle crop) throws IOException {
        store(name,type,threshold,weight,priority,angle,source,image,crop,null,null);
    }

    /**
     * 以原始文件和预期晶位识别重复复查。
     * 同类更新保留用户调过的参数，类别改变时应用新类别的默认值。
     */
    public Template addReview(Type type,Path source,BufferedImage image,Rectangle site,Rectangle box,double angle)
            throws IOException {
        Path file=source.toAbsolutePath().normalize();
        Template old=templates.stream().filter(t->file.equals(t.source) && site.equals(t.reviewSite))
                .findFirst().orElse(null);
        boolean same=old!=null && old.type==type;
        String name=type.label()+tr("Library.review")+(int)site.getCenterX()+"-"+(int)site.getCenterY()+" · "+file.getFileName();
        return store(name,type,same?old.threshold:.95,same?old.weight:1,same?old.priority:type.defaultPriority,
                angle,file,image,box,new Rectangle(site),old);
    }

    /**
     * 校验旋转边界后截取样本并更新索引。
     * 写入失败时恢复原列表，保留已有模板。
     * 成功替换后才清理旧样本文件。
     */
    private Template store(String name,Type type,double threshold,double weight,int priority,double angle,
                           Path source,BufferedImage image,Rectangle crop,Rectangle reviewSite,Template old) throws IOException {
        if (crop.width < 4 || crop.height < 4) throw new IllegalArgumentException(tr("Library.select_at_least_4_4_px"));
        if (reviewSite==null && type==Type.NORMAL && templates.stream().anyMatch(t->t.sites.contains(crop)))
            throw new IllegalArgumentException(tr("Library.a_normal_die_already_exists_here"));
        if (!TemplateCrop.fits(image,crop,angle)) throw new IllegalArgumentException(tr("Library.box_outside_image_adjust_crop_or_rota"));
        Files.createDirectories(folder);
        String id = UUID.randomUUID().toString();
        Path png = folder.resolve(id + ".png");
        BufferedImage sample=TemplateCrop.extract(image,crop,angle,type==Type.NORMAL);
        Template t = new Template(id,name,type,threshold,weight,priority,angle,source,new Rectangle(crop),
                sample,new ArrayList<>(),reviewSite);
        if (t.normal() && reviewSite==null) t.sites.add(new Rectangle(crop));
        int index=old==null?templates.size():templates.indexOf(old);
        try {
            if (!ImageIO.write(sample,"png",png.toFile())) throw new IOException(tr("Library.cannot_save_template"));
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
            catch (IOException ex) { System.getLogger(Library.class.getName()).log(System.Logger.Level.WARNING,tr("Library.old_review_sample_retained"),ex); }
        }
        return t;
    }

    /**
     * 先检查是否有组引用该模板，避免删除后组内晶粒无法分类。
     */
    public void remove(Template t) throws IOException {
        if (groups.stream().anyMatch(g->g.hmtId.equals(t.id)))
            throw new IOException(tr("Library.remove_associated_groups_first"));
        int i = templates.indexOf(t);
        templates.remove(i);
        try { save(); } catch (IOException ex) {
            templates.add(i, t);
            throw ex;
        }
        Files.deleteIfExists(folder.resolve(t.id + ".png"));
    }

    /**
     * 组必须关联当前库中的正常晶粒模板。
     * 复查样本描述特定位置，不用于建立通用组结构。
     */
    public void addGroup(String name,Template hmt,BufferedImage crop,List<Rectangle> slots,double threshold) throws IOException {
        if (!hmt.normal() || hmt.reviewSite!=null || !templates.contains(hmt) || slots.stream().anyMatch(s ->
                s.width!=hmt.image.getWidth() || s.height!=hmt.image.getHeight()))
            throw new IllegalArgumentException(tr("Library.die_and_hmt_sizes_differ"));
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

    /**
     * 删除最后一个组后关闭组开关。
     * 保存失败时恢复原有配置，避免磁盘和界面出现两套结果。
     */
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

    /**
     * 保存可复用的检测配置和原图校正信息。
     * 自动生成的预览视场不写成真实标定。
     * 使用内部标识保存引用，显示语言变化不影响读取。
     */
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
        p.setProperty("brightEdges",new com.google.gson.Gson().toJson(shape.edges));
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
