package com.melon.wafer_detect.ui;
import com.melon.wafer_detect.algorithm.Detector;
import com.melon.wafer_detect.algorithm.BatchDetector;
import com.melon.wafer_detect.model.Library;
import com.melon.wafer_detect.model.LibraryStore;

import javax.swing.*;
import javax.swing.border.MatteBorder;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.melon.wafer_detect.ui.Ui.*;

public final class Workbench extends JPanel {
    Library library;
    final LibraryStore store;
    final Map<Path,Detector.Result> results = new HashMap<>();
    List<Path> files = List.of();
    final JList<Path> queue = new JList<>() {
        @Override public String getToolTipText(java.awt.event.MouseEvent event) {
            int index=locationToIndex(event.getPoint());
            if (index<0 || !getCellBounds(index,index).contains(event.getPoint())) return null;
            var result=results.get(getModel().getElementAt(index));
            return result!=null && !result.ok() ? result.error() : null;
        }
    };
    final WaferView wafer;
    final ImageView view = new ImageView();
    TemplatePanel templates;
    MappingPanel mapping;
    final StatsPanel stats;
    private final JPanel body = panel(new BorderLayout(14,0), null);
    private final JPanel viewer = card(), summary = card(), rail = card(), overview = card();
    private final JLabel folder = title("未选择数据"), count = hint("0 张"), state = hint("就绪"),
            filename = title("图像预览"), dimensions = hint(""), scaleLabel = hint(""),
            hintText = hint(""), position = title("—"), method = hint(""),
            defectCount = label("—",30,RED,true), normalCount = title("—"), movedCount = title("—"),
            completed = hint(""), detail = hint(""), missing=title("—"), broken=title("—");
    private final JProgressBar progress = new JProgressBar();
    private final JLabel activeProfile=label("",12,BLUE,true);
    private final JButton[] nav = new JButton[4];
    private final JButton start = primary("开始检测", this::run);
    private final JButton concurrency=flat("并行设置",this::configureThreads);
    private final JButton images = button("选择图片", () -> choose(false));
    private final JButton directory = button("打开文件夹", () -> choose(true));
    private final JComboBox<String> scope = new JComboBox<>(new String[]{"全部图片","选中图片"});
    private final JCheckBox marks = new JCheckBox("分类标记",true);
    private final JButton nextMotion=flat("下一颗偏移 / 旋转",()->{
        marks.setSelected(true);
        view.marks=true;
        view.nextMotion();
    });
    private final AtomicBoolean stop = new AtomicBoolean();
    private final ExecutorService reader = Executors.newSingleThreadExecutor(r -> {
        var thread = new Thread(r,"preview");
        thread.setDaemon(true);
        return thread;
    });
    private volatile long generation;
    private boolean busy;
    boolean detecting() { return busy; }
    int page;
    Path current;

    public Workbench(LibraryStore store) { this(store.current(),store); }
    public Workbench(Library lib) { this(lib,null); }
    private Workbench(Library lib,LibraryStore store) {
        super(new BorderLayout());
        this.store=store;
        library = lib;
        wafer = new WaferView(lib.map, results);
        wafer.select = cell -> {
            var paths = wafer.files.get(cell);
            if (paths != null) select(paths.get(0));
        };
        templates = new TemplatePanel(this);
        mapping = new MappingPanel(this);
        stats = new StatsPanel(this);
        setBackground(BG);
        JPanel top = panel(new BorderLayout(), null);
        top.add(navigation(), BorderLayout.NORTH);
        top.add(toolbar());
        add(top, BorderLayout.NORTH);
        body.setBorder(pad(0,18));
        add(body);
        JPanel footer = between(state, row(completed,progress));
        footer.setBorder(pad(10,20));
        progress.setPreferredSize(new Dimension(155,7));
        add(footer,BorderLayout.SOUTH);
        initQueue();
        initViewer();
        initSummary();
        showPage(0);
        refresh();
    }

    void reloadProfile() {
        library=store.current();
        results.clear();
        wafer.map=stats.wafer.map=library.map;
        mapping=new MappingPanel(this);
        view.selection=null;
        view.selectionAngle=0;
        view.rotatable=false;
        templates=new TemplatePanel(this);
        showLimits();
        remap();
        showPage(1);
        status("已激活 "+store.active()+"   ·   "+library.settings.algorithm());
    }

    private boolean useGroups() {
        if (library.settings.positioning().active()) return true;
        return library.settings.algorithm()==Library.Algorithm.HMT ? library.useGroups :
                !library.map.projects() && library.settings.shape().groupSites() && !library.groups.isEmpty();
    }

    private JPanel navigation() {
        JLabel brand = label("WaferLab",21,INK,true);
        brand.setIcon(new Glyph("logo",34));
        brand.setIconTextGap(9);
        brand.setBorder(new javax.swing.border.EmptyBorder(0,0,0,24));
        JPanel items = row(brand);
        String[] pages = {"检测工作台","模板管理","位置映射","匹配统计"};
        String[] icons = {"scan","grid","map","stats"};
        for (int i=0;i<4;i++) {
            int idx=i;
            JButton b = nav[i] = button(pages[i], () -> showPage(idx));
            b.setMargin(new Insets(8,14,8,14));
            b.setFont(BASE.deriveFont(Font.BOLD));
            icon(b,icons[i]);
            items.add(b);
        }
        activeProfile.setPreferredSize(new Dimension(204,24));
        activeProfile.setHorizontalAlignment(JLabel.RIGHT);
        JPanel p = between(items,row(activeProfile,Box.createHorizontalStrut(4),label("●  OpenCV  4.9",12,GREEN,true)));
        p.setOpaque(true);
        p.setBackground(PAPER);
        p.setBorder(BorderFactory.createCompoundBorder(new MatteBorder(0,0,1,0,LINE),pad(12,16)));
        return p;
    }

    private JPanel toolbar() {
        icon(images,"image");
        icon(directory,"folder");
        icon(start,"play");
        folder.setIcon(new Glyph("folder",20));
        folder.setIconTextGap(9);
        showLimits();
        JPanel p = between(folder, row(images,directory,concurrency,scope,start));
        p.setBorder(pad(14,22));
        return p;
    }

    private void showLimits() {
        var limits=library.parallelism;
        concurrency.setText("并行 "+limits.images()+" × "+limits.perImage());
        concurrency.setToolTipText("设置同时处理的图片数和每张图的线程上限");
    }

    private void configureThreads() {
        var previous=library.parallelism;
        int cores=Runtime.getRuntime().availableProcessors();
        var parallel=new JSpinner(new SpinnerNumberModel(previous.images(),1,Math.max(cores,previous.images()),1));
        var perImage=new JSpinner(new SpinnerNumberModel(previous.perImage(),1,Math.max(cores,previous.perImage()),1));
        parallel.setPreferredSize(new Dimension(86,30));
        perImage.setPreferredSize(new Dimension(86,30));
        var total=title("");
        var note=hint("");
        Runnable update=()->{
            int images=(int)parallel.getValue(),threads=(int)perImage.getValue();
            total.setText("最多 "+images*threads+" 个匹配线程   ·   本机 "+cores+" 个逻辑处理器");
            note.setText(images*threads>cores?"线程数超过逻辑处理器数量，可能降低速度。":"单图试检只使用一组匹配线程。");
            note.setForeground(images*threads>cores?RED:MUTED);
        };
        parallel.addChangeListener(e->update.run());
        perImage.addChangeListener(e->update.run());
        update.run();
        var form=stack(total,between(hint("同时处理的图片数"),parallel),
                between(hint("每张图的匹配线程上限"),perImage),note,
                hint("并行图片越多，占用内存越多。大图建议先用 1–2 张。"));
        if (JOptionPane.showConfirmDialog(this,form,"并行检测设置",JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE)!=JOptionPane.OK_OPTION) return;
        try {
            parallel.commitEdit();
            perImage.commitEdit();
            library.parallelism=new Library.Parallelism((int)parallel.getValue(),(int)perImage.getValue());
            library.save();
            showLimits();
        } catch (Exception ex) {
            library.parallelism=previous;
            error("无法保存并行设置，"+ex.getMessage());
        }
    }

    private void initQueue() {
        rail.setPreferredSize(new Dimension(224,400));
        rail.add(heading("图像队列",count), BorderLayout.NORTH);
        queue.setFixedCellHeight(49);
        ToolTipManager.sharedInstance().registerComponent(queue);
        queue.setFixedCellWidth(196);
        queue.setBackground(PAPER);
        queue.setCellRenderer((list,path,index,selected,focus) -> {
            var r = results.get(path);
            JLabel name = label(path.getFileName().toString(),13,selected ? BLUE : INK,selected);
            name.setIcon(new Glyph("image",16));
            name.setIconTextGap(7);
            JLabel value = r == null ? hint("待检") : !r.ok() ? label("失败",12,RED,false) :
                    label(r.defects()==0 ? "正常" : ""+r.defects(),12,
                            r.defects()==0 ? GREEN : RED,true);
            JPanel item = between(name,value);
            item.setBorder(BorderFactory.createCompoundBorder(new MatteBorder(0,3,0,0,selected?BLUE:PAPER),pad(0,10)));
            item.setOpaque(true);
            item.setBackground(selected?TINT:PAPER);
            return item;
        });
        queue.addListSelectionListener(e -> {
            if (e.getValueIsAdjusting()) return;
            int index = queue.getLeadSelectionIndex();
            if (index < 0 || !queue.isSelectedIndex(index)) index = queue.getSelectedIndex();
            Path path = index < 0 ? null : queue.getModel().getElementAt(index);
            if (!Objects.equals(path,current)) load(path);
            count.setText(queue.getSelectedIndices().length > 1 ?
                    queue.getSelectedIndices().length + " / " + files.size() : files.size()+" 张");
        });
        rail.add(scroll(queue));
        JLabel help = hint("Ctrl / Shift  多选图片");
        help.setBorder(pad(12,14));
        rail.add(help,BorderLayout.SOUTH);
    }

    private void initViewer() {
        view.review=index->{
            if (page!=0 && (page!=1 || view.draw)) return;
            if (busy) { status("检测正在进行，请在检测结束或停止后复查"); return; }
            ReviewPanel.open(this,index);
        };
        marks.addActionListener(e -> { view.marks=marks.isSelected(); view.repaint(); });
        marks.setOpaque(false);
        JCheckBox groups=new JCheckBox("晶粒组",true);
        groups.setOpaque(false);
        groups.addActionListener(e->{ view.showGroups=groups.isSelected(); view.repaint(); });
        JPanel head = between(filename,row(groups,marks));
        groupToggle=groups;
        head.setBorder(pad(9,14));
        viewer.add(head,BorderLayout.NORTH);
        viewer.add(view);
        JButton minus = flat("－", () -> view.scaleBy(.8));
        JButton plus = flat("＋", () -> view.scaleBy(1.25));
        scaleLabel.setPreferredSize(new Dimension(50,20));
        scaleLabel.setHorizontalAlignment(JLabel.CENTER);
        JPanel tools = between(dimensions,row(nextMotion,minus,scaleLabel,plus,flat("适应窗口",view::fit)));
        tools.setBorder(pad(6,10));
        JPanel bottom = panel(new BorderLayout(),null);
        bottom.add(tools);
        hintText.setBorder(new javax.swing.border.EmptyBorder(0,12,9,8));
        bottom.add(hintText,BorderLayout.SOUTH);
        viewer.add(bottom,BorderLayout.SOUTH);
        view.changed = () -> {
            dimensions.setText(view.image == null ? "" : view.image.getWidth()+" × "+view.image.getHeight()+" px");
            scaleLabel.setText(view.image == null ? "—" : Math.round(view.scale()*100)+"%");
            templates.selectionChanged();
        };
    }

    private void initSummary() {
        overview.setPreferredSize(new Dimension(282,400));
        overview.setOpaque(false);
        overview.setBorder(null);
        summary.add(heading("当前图像",flat("匹配统计",() -> showPage(3))),BorderLayout.NORTH);
        JPanel values = stack(between(hint("缺陷总数"),defectCount),
                between(label("●  正常",13,GREEN,false),normalCount),
                between(label("●  偏移 / 旋转",13,new Color(0xBC6800),false),movedCount),
                between(label("●  缺晶",13,new Color(0x8856CE),false),missing),
                between(label("●  断裂",13,RED,false),broken),detail);
        values.setBorder(pad(12,16));
        summary.add(values);
        overview.add(summary,BorderLayout.NORTH);
        JPanel location = card();
        location.add(heading("晶圆位置",flat("校正",() -> showPage(2))),BorderLayout.NORTH);
        location.add(wafer);
        JPanel info = stack(between(position,method),WaferView.legend());
        info.setBorder(pad(10,10));
        location.add(info,BorderLayout.SOUTH);
        JPanel outer = panel(new BorderLayout(),null);
        outer.setBorder(new javax.swing.border.EmptyBorder(12,0,0,0));
        outer.add(location);
        overview.add(outer);
    }

    void showPage(int next) {
        page=next;
        String profile=(store==null?"":store.active()+"   ·   ")+library.settings.algorithm();
        activeProfile.setText(profile);
        activeProfile.setToolTipText(profile);
        body.removeAll();
        for (int i=0;i<4;i++) {
            nav[i].setForeground(i==page?BLUE:MUTED);
            nav[i].setBackground(i==page?TINT:PAPER);
            nav[i].putClientProperty("JButton.buttonType",i==page?"roundRect":"borderless");
        }
        if (page!=3) body.add(rail,BorderLayout.WEST);
        view.draw = page==1;
        view.supplement=page==0?box->{
            if (busy) { status("请在检测结束后补标"); return; }
            MissedPanel.open(this,box);
        }:null;
        if (page==0) { view.selection=null; view.selectionAngle=0; }
        view.setCursor(Cursor.getPredefinedCursor(view.draw ? Cursor.CROSSHAIR_CURSOR : Cursor.MOVE_CURSOR));
        marks.setVisible(!view.draw);
        groupToggle.setVisible(!view.draw && useGroups());
        hintText.setText(view.draw ? "左键框选   ·   拖框移动   ·   拖边角缩放   ·   右键平移" :
                "单击复查   ·   左键框选补标   ·   右键平移   ·   滚轮缩放");
        if (page<2) {
            body.add(viewer);
            body.add(page==0 ? overview : templates,BorderLayout.EAST);
            templates.selectionChanged();
        } else body.add(page==2 ? mapping : stats);
        refresh();
        body.revalidate();
        body.repaint();
    }

    void select(Path file) {
        int index = files.indexOf(file);
        if (index>=0) { queue.setSelectedIndex(index); queue.ensureIndexIsVisible(index); }
    }

    private void load(Path path) {
        current=path;
        long request=++generation;
        filename.setText(path==null ? "图像预览" : path.getFileName().toString());
        view.display(null,path==null ? "打开图片或文件夹开始检测" : "正在载入原图…");
        refresh();
        if (path==null) return;
        reader.execute(() -> {
            if (generation!=request) return;
            try {
                BufferedImage img=Detector.read(path);
                SwingUtilities.invokeLater(() -> {
                    if (request==generation) view.display(img,"");
                });
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> {
                    if (request==generation) {
                        view.display(null,"无法预览图像");
                        status(ex.getMessage());
                    }
                });
            }
        });
    }

    void refresh() {
        Detector.Result r = results.get(current);
        boolean ok=r!=null && r.ok();
        defectCount.setText(ok ? ""+r.defects() : "—");
        normalCount.setText(ok ? ""+r.normal() : "—");
        movedCount.setText(ok ? ""+r.moved() : "—");
        nextMotion.setVisible(page==0 && ok && r.moved()>0);
        missing.setText(ok ? ""+r.missing() : "—");
        broken.setText(ok ? ""+r.broken() : "—");
        long sites=library.templates.stream().mapToLong(t->t.sites().size()).sum();
        detail.setText(!ok && r!=null ? "检测失败  "+r.error() :
                library.settings.algorithm()!=Library.Algorithm.HMT ? library.settings.algorithm()+
                        (ok?"    晶粒 "+r.hits().size():useGroups()?"    晶粒组定位":"    自动定位") : library.useGroups ?
                (ok?"组 "+r.groups().size()+"   异常 "+r.abnormalGroups()+"   晶粒 "+r.hits().size():
                "自动定位    "+library.groups.size()+" 个组模板") : sites==0 ?
                "请在模板管理中配置 HMT 和晶粒位置" : "预期晶粒  "+sites+"    模板  "+library.templates.size());
        detail.setToolTipText(detail.getText());
        view.hits=ok ? r.hits() : List.of();
        view.groups=ok ? r.groups() : List.of();
        groupToggle.setVisible(!view.draw && (useGroups() || !view.groups.isEmpty()));
        view.repaint();
        wafer.selected=current;
        var cell = library.map.locate(current);
        position.setText(cell==null?"未定位":cell.toString());
        method.setText(cell==null?"请设置行列":wafer.files.getOrDefault(cell,List.of()).size()>1 ?
                "位置重叠":library.map.method(current));
        wafer.repaint();
        queue.repaint();
        completed.setText("已处理  "+results.size()+" / "+files.size());
        if (!busy) {
            progress.setMaximum(Math.max(files.size(),1));
            progress.setValue(results.size());
        }
        if (page==2) mapping.refresh();
        if (page==3) stats.refresh();
        start.setEnabled(busy ? !stop.get() : !files.isEmpty());
    }

    void remap() {
        library.map.prepare(files);
        wafer.update(files);
        mapping.wafer.update(files);
        stats.wafer.update(files);
        refresh();
    }

    void invalidateResults() {
        results.clear();
        refresh();
        status("模板已保存，检测结果已重置");
    }

    void status(String s) { state.setText(s); state.setToolTipText(s); }
    void error(String s) { JOptionPane.showMessageDialog(this,s,"WaferLab",JOptionPane.WARNING_MESSAGE); }

    private static final String[] TYPES = {"jpg","jpeg","png","bmp","tif","tiff","gif"};
    private void choose(boolean folderMode) {
        JFileChooser chooser = new JFileChooser(current==null ? Path.of("data").toFile() : current.getParent().toFile());
        chooser.setFileSelectionMode(folderMode ? JFileChooser.DIRECTORIES_ONLY : JFileChooser.FILES_ONLY);
        if (!folderMode) {
            chooser.setMultiSelectionEnabled(true);
            chooser.setFileFilter(new FileNameExtensionFilter("图像文件",TYPES));
        }
        if (chooser.showOpenDialog(this)!=JFileChooser.APPROVE_OPTION) return;
        if (folderMode) open(chooser.getSelectedFile().toPath());
        else replace(Arrays.stream(chooser.getSelectedFiles()).map(f->f.toPath().toAbsolutePath().normalize()).distinct().sorted().toList());
    }

    public void open(Path path) {
        path=path.toAbsolutePath().normalize();
        if (!Files.isDirectory(path)) { replace(List.of(path)); return; }
        try (var stream = Files.list(path)) {
            replace(stream.filter(Files::isRegularFile).filter(p -> {
                String name=p.getFileName().toString().toLowerCase(Locale.ROOT);
                return Arrays.asList(TYPES).contains(name.substring(name.lastIndexOf('.')+1));
            }).sorted().toList());
        } catch (IOException ex) { error(ex.getMessage()); }
    }

    private void replace(List<Path> data) {
        if (data.isEmpty()) { error("没有找到支持的图片"); return; }
        results.clear();
        files=data;
        Path dir=files.get(0).getParent();
        folder.setText(dir.getFileName()==null?dir.toString():dir.getFileName().toString());
        folder.setToolTipText(dir.toString());
        count.setText(files.size()+" 张");
        queue.clearSelection();
        queue.setListData(files.toArray(Path[]::new));
        remap();
        queue.setSelectedIndex(0);
        scope.setSelectedIndex(0);
        status("已载入 "+files.size()+" 张图像");
    }

    private JCheckBox groupToggle;
    private record Update(Path path, Detector.Result result) {}
    void tryCurrent() { run(true); }
    private void run() { run(false); }
    private void run(boolean preview) {
        if (busy) {
            stop.set(true);
            start.setEnabled(false);
            status("正在停止…");
            return;
        }
        if (!templates.apply()) return;
        boolean hmt=library.settings.algorithm()==Library.Algorithm.HMT;
        if (useGroups() && library.groups.isEmpty()) { error("请先标定晶粒组"); return; }
        if (hmt && !useGroups() && library.templates.stream().noneMatch(t -> t.normal() && !t.sites().isEmpty())) {
            showPage(1);
            templates.newHmt();
            status("请截取正常 HMT 模板并标定晶粒组");
            return;
        }
        if (hmt && library.templates.stream().noneMatch(Library.Template::background)) {
            showPage(1);
            templates.newBackground();
            status("四分类需要背景模板，请框选一处缺晶背景并保存");
            return;
        }
        List<Path> tasks=preview?List.of(current):scope.getSelectedIndex()==0?files:queue.getSelectedValuesList();
        if (tasks.isEmpty()) { error("请先选择图片"); return; }
        List<Library.Template> patterns=hmt?List.copyOf(library.templates):List.of();
        List<Library.Group> groups=useGroups()?List.copyOf(library.groups):List.of();
        showPage(0);
        stop.set(false);
        busy=true;
        images.setEnabled(false);
        directory.setEnabled(false);
        scope.setEnabled(false);
        concurrency.setEnabled(false);
        nav[1].setEnabled(false);
        start.setText("停止检测");
        icon(start,"stop");
        progress.setMaximum(tasks.size());
        progress.setValue(0);
        tasks.forEach(results::remove);
        status("正在检测  0 / "+tasks.size());
        refresh();
        var settings=library.settings;
        var limits=library.parallelism;
        long started=System.nanoTime();
        new SwingWorker<Void,Update>() {
            int processed,errors;
            @Override protected Void doInBackground() {
                BatchDetector.run(tasks,patterns,groups,settings,limits,stop::get,
                        (path,result)->publish(new Update(path,result)),library.map);
                return null;
            }
            @Override protected void process(List<Update> updates) {
                for (Update item : updates) {
                    results.put(item.path,item.result);
                    processed++;
                    if (!item.result.ok()) errors++;
                }
                progress.setValue(processed);
                status("正在检测  "+processed+" / "+tasks.size()+"      失败  "+errors);
                refresh();
                if (stop.get()) start.setEnabled(false);
            }
            @Override protected void done() {
                busy=false;
                images.setEnabled(true);
                directory.setEnabled(true);
                scope.setEnabled(true);
                concurrency.setEnabled(true);
                nav[1].setEnabled(true);
                start.setText("开始检测");
                icon(start,"play");
                refresh();
                try {
                    get();
                    status((stop.get()?"检测已停止":"检测完成")+"    处理 "+processed+" 张    失败 "+errors+" 张"
                            +String.format("    耗时 %.1f 秒",(System.nanoTime()-started)/1e9));
                } catch (Exception e) {
                    status("检测中断");
                    error(e.toString());
                }
            }
        }.execute();
    }
}
