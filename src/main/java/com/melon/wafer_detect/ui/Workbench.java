package com.melon.wafer_detect.ui;
import static com.melon.wafer_detect.i18n.Messages.tr;
import com.melon.wafer_detect.i18n.Messages;

import com.melon.wafer_detect.algorithm.Detector;
import com.melon.wafer_detect.algorithm.BatchDetector;
import com.melon.wafer_detect.algorithm.ReviewStats;
import com.melon.wafer_detect.model.Library;
import com.melon.wafer_detect.model.LibraryStore;

import javax.swing.*;
import javax.swing.border.MatteBorder;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.melon.wafer_detect.ui.Ui.*;

/**
 * 管理检测队列、活动模板库和四个页面的共享状态。
 * 图片加载与批量检测分别在后台执行，界面更新回到事件线程。
 * 结果以路径为键，允许队列顺序与任务完成顺序不同。
 */
public class Workbench extends JPanel {
    Library library;
    final LibraryStore store;
    final Map<Path,Detector.Result> results = new HashMap<>();
    List<Path> files = List.of();
    final JList<Path> queue = new JList<>() {
        /**
         * 在队列行上显示单图详细状态，便于定位批量处理中的错误。
         */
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
    private final JLabel folder = title(tr("Workbench.no_data")), count = hint(tr("Workbench.0_images")), state = hint(tr("Workbench.ready")),
            filename = title(tr("Workbench.preview")), dimensions = hint(""), scaleLabel = hint(""),
            hintText = hint(""), position = title("—"), method = hint(""),
            defectCount = label("—",30,RED,true), normalCount = title("—"), movedCount = title("—"),
            completed = hint(""), detail = hint(""), missing=title("—"), broken=title("—");
    private final JProgressBar progress = new JProgressBar();
    private final JLabel activeProfile=label("",12,BLUE,true);
    private final JLabel directCount=label(" ",12,RED,true),darkCount=label(" ",12,new Color(0x007EB4),true);
    private final JPanel brokenDetails=between(directCount,darkCount);
    private final JButton[] nav = new JButton[4];
    private final JButton start = primary(tr("Workbench.inspect"), this::run);
    final JButton sample=button(tr("Audit.sample"),this::sampleCurrent);
    private final KeyEventDispatcher sampleShortcut=this::handleSampleKey;
    private boolean sampleArmed;
    private final JLabel reviewed=label(" ",12,BLUE,true);
    private final JLabel[] rates={title("--"),title("--"),title("--")};
    private final JPanel accuracy=panel(new BorderLayout(0,4),null);
    private final JButton concurrency=flat(tr("Workbench.parallelism"),this::configureThreads);
    private final JButton images = button(tr("Workbench.open_images"), () -> choose(false));
    private final JButton directory = button(tr("Workbench.open_folder"), () -> choose(true));
    private final JComboBox<String> scope = new JComboBox<>(new String[]{tr("Workbench.all_images"),tr("Workbench.selected")});
    private final JCheckBox marks = new JCheckBox(tr("Workbench.labels"),true);
    private final JButton nextMotion=flat(tr("Workbench.next_motion"),()->{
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
    /**
     * 检测期间阻止修改影响本批结果的参数和布局。
     */
    boolean detecting() { return busy; }
    int page;
    Path current;

    public Workbench(LibraryStore store) { this(store.current(),store); }
    /**
     * 独立模板库入口，测试或嵌入时无需建立多存档目录。
     */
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

    /**
     * 切换存档后重新绑定模板与布局面板。
     * 同一批原图可继续使用，上一套配置的检测结果失效。
     */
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
        status(tr("Workbench.active")+store.active()+"   ·   "+library.settings.algorithm());
    }

    /**
     * 显式组定位策略优先于分类器自己的可选组开关。
     * 启动验证与检测后端需要对组依赖做出相同判断。
     */
    private boolean useGroups() {
        if (library.settings.positioning().active()) return true;
        return library.settings.algorithm()==Library.Algorithm.HMT ? library.useGroups :
                !library.map.projects() && library.settings.shape().groupSites() && !library.groups.isEmpty();
    }

    /**
     * 从启动时发现的语言包生成菜单。
     * 页面切换只替换内容区，图片队列保留在工作台。
     */
    private JPanel navigation() {
        JLabel brand = label("WaferLab",21,INK,true);
        brand.setIcon(new Glyph("logo",34));
        brand.setIconTextGap(9);
        brand.setBorder(new javax.swing.border.EmptyBorder(0,0,0,24));
        JPanel items = row(brand);
        String[] pages = {tr("Workbench.inspect_2"),tr("Workbench.templates"),tr("Workbench.wafer_map"),tr("Workbench.statistics")};
        String[] icons = {"scan","grid","map","stats"};
        for (int i=0;i<4;i++) {
            int idx=i;
            JButton b = nav[i] = button(pages[i], () -> showPage(idx));
            b.setMargin(new Insets(8,14,8,14));
            b.setFont(BASE.deriveFont(Font.BOLD));
            icon(b,icons[i]);
            items.add(b);
        }
        JButton globe=flat("",()->{});
        globe.setIcon(new Glyph("globe",21));
        globe.setToolTipText(tr("language"));
        globe.getAccessibleContext().setAccessibleName(tr("language"));
        globe.addActionListener(e->{
            JPopupMenu languages=new JPopupMenu();
            for (String id:Messages.codes()) {
                var entry=new JRadioButtonMenuItem(Messages.name(id),Messages.active().equals(id));
                entry.addActionListener(event->switchLanguage(id));
                languages.add(entry);
            }
            languages.show(globe,0,globe.getHeight());
        });
        items.add(globe);
        activeProfile.setPreferredSize(new Dimension(168,24));
        activeProfile.setHorizontalAlignment(JLabel.RIGHT);
        JPanel p = between(items,row(activeProfile,Box.createHorizontalStrut(4),label("●  OpenCV  4.9",12,GREEN,true)));
        p.setOpaque(true);
        p.setBackground(PAPER);
        p.setBorder(BorderFactory.createCompoundBorder(new MatteBorder(0,0,1,0,LINE),pad(12,16)));
        return p;
    }

    /**
     * 保存当前配置并用目标语言重建组件。
     * 复用原队列和检测结果，避免为了更新标签重新检测。
     * 检测过程中不重建窗口，防止后台回调指向旧组件。
     */
    private void switchLanguage(String code) {
        if (busy || Messages.active().equals(code)) return;
        if (!(SwingUtilities.getWindowAncestor(this) instanceof JFrame window) || !templates.apply()) return;
        Messages.select(code);
        Messages.remember();
        var next=new Workbench(library,store);
        if (!files.isEmpty()) {
            next.replace(files);
            next.queue.setSelectedIndices(queue.getSelectedIndices());
            next.scope.setSelectedIndex(scope.getSelectedIndex());
            next.results.putAll(results);
        }
        next.showPage(page);
        window.setTitle(tr("DetectMain.waferlab_wafer_inspection"));
        window.setContentPane(next);
        window.revalidate();
        window.repaint();
        generation++;
        reader.shutdownNow();
    }

    private JPanel toolbar() {
        icon(images,"image");
        icon(directory,"folder");
        icon(start,"play");
        folder.setIcon(new Glyph("folder",20));
        folder.setIconTextGap(9);
        showLimits();
        JPanel p = between(folder, row(images,directory,concurrency,scope,sample,start));
        p.setBorder(pad(14,22));
        return p;
    }

    @Override public void addNotify() {
        super.addNotify();
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(sampleShortcut);
    }

    @Override public void removeNotify() {
        KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(sampleShortcut);
        sampleArmed=false;
        super.removeNotify();
    }

    // 列表和按钮会优先消费空格。仅在工作台拦截，保留弹窗和编辑控件的默认按键。
    boolean handleSampleKey(KeyEvent event) {
        if (event.getKeyCode()!=KeyEvent.VK_SPACE) return false;
        var source=event.getComponent();
        if (page!=0 || (!sample.isEnabled() && source!=start) || event.getModifiersEx()!=0 || event.isConsumed() ||
                !SwingUtilities.isDescendingFrom(source,this) || source instanceof javax.swing.text.JTextComponent ||
                source instanceof JComboBox<?> || source instanceof JToggleButton ||
                MenuSelectionManager.defaultManager().getSelectedPath().length!=0) {
            sampleArmed=false;
            return false;
        }
        // 松开后再打开复核窗口，长按时不会连抽或触发弹窗中的按钮。
        if (event.getID()==KeyEvent.KEY_PRESSED) sampleArmed=sample.isEnabled();
        else if (event.getID()==KeyEvent.KEY_RELEASED && sampleArmed) {
            sampleArmed=false;
            if (sample.isEnabled()) sample.doClick(0);
        }
        return true;
    }

    private void sampleCurrent() {
        if (!sample.isEnabled()) return;
        var result=results.get(current);
        int index=result.sample(ThreadLocalRandom.current());
        if (index<0) return;
        view.marks=true;
        marks.setSelected(true);
        view.focusHit(result.hits().get(index));
        ReviewPanel.open(this,index,true);
    }

    // 预览与检测独立完成，二者就绪后才能安全地放大并复核。
    private void updateSampling() {
        var result=results.get(current);
        boolean ready=!busy && view.image!=null && result!=null && result.ok();
        sample.setVisible(page==0);
        sample.setEnabled(page==0 && ready && result.remaining()>0);
        sample.setToolTipText(!ready?tr("Audit.wait"):result.remaining()==0?tr("Audit.none"):
                String.format(tr("Audit.remaining"),result.remaining()));
    }

    private void showLimits() {
        var limits=library.parallelism;
        concurrency.setText(tr("Workbench.threads")+limits.images()+" × "+limits.perImage());
        concurrency.setToolTipText(tr("Workbench.set_concurrent_images_and_workers_p"));
    }

    /**
     * 分别设置同时检测的图片数和每张图的计算额度。
     * 界面显示预计并发规模，让用户按机器资源选择。
     */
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
            total.setText(tr("Workbench.up_to")+images*threads+tr("Workbench.workers")+cores+tr("Workbench.logical_processors"));
            note.setText(images*threads>cores?tr("Workbench.more_workers_than_processors_may_sl"):tr("Workbench.single_image_tests_use_one_worker_p"));
            note.setForeground(images*threads>cores?RED:MUTED);
        };
        parallel.addChangeListener(e->update.run());
        perImage.addChangeListener(e->update.run());
        update.run();
        var form=stack(total,between(hint(tr("Workbench.concurrent_images")),parallel),
                between(hint(tr("Workbench.threads_per_image")),perImage),note,
                hint(tr("Workbench.more_images_use_more_ram_start_with")));
        if (JOptionPane.showConfirmDialog(this,form,tr("Workbench.parallel_inspection"),JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE)!=JOptionPane.OK_OPTION) return;
        try {
            parallel.commitEdit();
            perImage.commitEdit();
            library.parallelism=new Library.Parallelism((int)parallel.getValue(),(int)perImage.getValue());
            library.save();
            showLimits();
        } catch (Exception ex) {
            library.parallelism=previous;
            error(tr("Workbench.cannot_save_parallelism")+ex.getMessage());
        }
    }

    /**
     * 队列选择既决定当前预览文件，也可用于指定批量检测范围。
     * 模型数据使用文件路径，渲染时才查找检测状态。
     */
    private void initQueue() {
        rail.setPreferredSize(new Dimension(224,400));
        rail.add(heading(tr("Workbench.images"),count), BorderLayout.NORTH);
        queue.setFixedCellHeight(49);
        ToolTipManager.sharedInstance().registerComponent(queue);
        queue.setFixedCellWidth(196);
        queue.setBackground(PAPER);
        queue.setCellRenderer((list,path,index,selected,focus) -> {
            var r = results.get(path);
            JLabel name = label(path.getFileName().toString(),13,selected ? BLUE : INK,selected);
            name.setIcon(new Glyph("image",16));
            name.setIconTextGap(7);
            JLabel value = r == null ? hint(tr("StatsPanel.pending")) : !r.ok() ? label(tr("StatsPanel.failed_2"),12,RED,false) :
                    label(r.defects()==0 ? tr("Detector.normal") : ""+r.defects(),12,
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
                    queue.getSelectedIndices().length + " / " + files.size() : files.size()+tr("ExportDialog.images"));
        });
        rail.add(scroll(queue));
        JLabel help = hint(tr("Workbench.ctrl_shift_to_select"));
        help.setBorder(pad(12,14));
        rail.add(help,BorderLayout.SOUTH);
    }

    /**
     * 连接画布与模板框选、已有目标复查和漏检补标。
     * 实际操作取决于当前页面与检测状态。
     */
    private void initViewer() {
        view.review=index->{
            if (page!=0 && (page!=1 || view.draw)) return;
            if (busy) { status(tr("Workbench.wait_for_inspection_to_finish_befor")); return; }
            ReviewPanel.open(this,index);
        };
        marks.addActionListener(e -> { view.marks=marks.isSelected(); view.repaint(); });
        marks.setOpaque(false);
        JCheckBox groups=new JCheckBox(tr("TemplatePanel.groups"),true);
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
        JPanel tools = between(dimensions,row(nextMotion,minus,scaleLabel,plus,flat(tr("Workbench.fit"),view::fit)));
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
        summary.add(heading(tr("Workbench.current_image"),flat(tr("Workbench.statistics"),() -> showPage(3))),BorderLayout.NORTH);
        JPanel values = stack(between(hint(tr("StatsPanel.total_defects")),defectCount),
                between(label(tr("Workbench.normal"),13,GREEN,false),normalCount),
                between(label(tr("Workbench.shift_rotation"),13,new Color(0xBC6800),false),movedCount),
                between(label(tr("Workbench.missing"),13,new Color(0x8856CE),false),missing),
                between(label(tr("Workbench.broken"),13,RED,false),broken),brokenDetails,detail);
        values.setBorder(pad(12,16));
        summary.add(values);
        accuracy.setBorder(BorderFactory.createCompoundBorder(new MatteBorder(1,0,0,0,LINE),pad(8,12)));
        accuracy.add(reviewed,BorderLayout.NORTH);
        var grid=panel(new GridLayout(2,3,4,0),null);
        for (String key:List.of("Audit.binary","Audit.four","Audit.five")) grid.add(hint(tr(key)));
        for (var rate:rates) grid.add(rate);
        accuracy.add(grid);
        summary.add(accuracy,BorderLayout.SOUTH);
        overview.add(summary,BorderLayout.NORTH);
        JPanel location = card();
        location.add(heading(tr("Workbench.wafer_position"),flat(tr("Workbench.edit"),() -> showPage(2))),BorderLayout.NORTH);
        location.add(wafer);
        JPanel info = stack(between(position,method),WaferView.legend());
        info.setBorder(pad(10,10));
        location.add(info,BorderLayout.SOUTH);
        JPanel outer = panel(new BorderLayout(),null);
        outer.setBorder(new javax.swing.border.EmptyBorder(12,0,0,0));
        outer.add(location);
        overview.add(outer);
    }

    /**
     * 共享原图画布，按当前页面重设拖动行为和侧栏。
     * 离开模板编辑时清除选区，避免被误作漏检标记。
     */
    void showPage(int next) {
        page=next;
        String profile=(store==null?"":store.active()+"   ·   ")+library.settings.algorithm();
        activeProfile.setText(profile);
        activeProfile.setToolTipText(profile);
        body.removeAll();
        for (int i=0;i<4;i++) {
            nav[i].setForeground(i==page?BLUE:MUTED);
            nav[i].setBackground(i==page?TINT:PAPER);
            nav[i].putClientProperty("JButton.buttonType",i==page?null:"borderless");
        }
        if (page!=3) body.add(rail,BorderLayout.WEST);
        view.draw = page==1;
        view.supplement=page==0?box->{
            if (busy) { status(tr("Workbench.wait_before_adding_annotations")); return; }
            MissedPanel.open(this,box);
        }:null;
        if (page==0) { view.selection=null; view.selectionAngle=0; }
        view.setCursor(Cursor.getPredefinedCursor(view.draw ? Cursor.CROSSHAIR_CURSOR : Cursor.MOVE_CURSOR));
        marks.setVisible(!view.draw);
        groupToggle.setVisible(!view.draw && useGroups());
        hintText.setText(view.draw ? tr("Workbench.drag_to_select_resize_at_edges_righ") :
                tr("Workbench.click_to_review_drag_to_add_right_d"));
        if (page<2) {
            body.add(viewer);
            body.add(page==0 ? overview : templates,BorderLayout.EAST);
            templates.selectionChanged();
        } else body.add(page==2 ? mapping : stats);
        refresh();
        body.revalidate();
        body.repaint();
    }

    /**
     * 将晶圆视图或统计表的选择同步到队列并滚动至可见区域。
     */
    void select(Path file) {
        int index = files.indexOf(file);
        if (index>=0) { queue.setSelectedIndex(index); queue.ensureIndexIsVisible(index); }
    }

    /**
     * 用递增版本号识别异步加载请求。
     * 用户快速切图时，过期读取结果不能覆盖新选择。
     */
    private void load(Path path) {
        current=path;
        long request=++generation;
        filename.setText(path==null ? tr("Workbench.preview") : path.getFileName().toString());
        view.display(null,path==null ? tr("ImageView.open_images_or_a_folder_to_begin") : tr("Workbench.loading_image"));
        refresh();
        if (path==null) return;
        reader.execute(() -> {
            if (generation!=request) return;
            try {
                BufferedImage img=Detector.read(path);
                SwingUtilities.invokeLater(() -> {
                    if (request==generation) {
                        view.display(img,"");
                        updateSampling();
                    }
                });
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> {
                    if (request==generation) {
                        view.display(null,tr("Workbench.preview_failed"));
                        status(ex.getMessage());
                    }
                });
            }
        });
    }

    /**
     * 从当前图片结果更新标记、摘要和晶圆位置。
     * 只刷新可见的详细页面，减少批处理期间的界面开销。
     */
    void refresh() {
        Detector.Result r = results.get(current);
        boolean ok=r!=null && r.ok();
        updateSampling();
        var audit=ReviewStats.of(r,false);
        accuracy.setVisible(audit.count()>0);
        reviewed.setText(String.format(tr("Audit.summary"),audit.count(),audit.sampled()));
        rates[0].setText(ReviewDetails.percent(audit.binaryCorrect(),audit.count()));
        rates[1].setText(ReviewDetails.percent(audit.fourCorrect(),audit.count()));
        rates[2].setText(ReviewDetails.percent(audit.fiveCorrect(),audit.fiveCount()));
        defectCount.setText(ok ? ""+r.defects() : "—");
        normalCount.setText(ok ? ""+r.normal() : "—");
        movedCount.setText(ok ? ""+r.moved() : "—");
        nextMotion.setVisible(page==0 && ok && r.moved()>0);
        missing.setText(ok ? ""+r.missing() : "—");
        broken.setText(ok ? ""+r.broken() : "—");
        brokenDetails.setVisible(ok && r.darkEnabled());
        if (ok && r.darkEnabled()) {
            directCount.setText("●  "+tr("Detector.direct_broken")+"  "+r.directBroken());
            darkCount.setText("●  "+tr("Detector.dark")+"  "+r.dark());
        }
        long sites=library.templates.stream().mapToLong(t->t.sites().size()).sum();
        detail.setText(!ok && r!=null ? tr("Workbench.inspection_failed")+r.error() :
                library.settings.algorithm()!=Library.Algorithm.HMT ? library.settings.algorithm()+
                        (ok?tr("Workbench.dies")+r.hits().size():useGroups()?tr("Workbench.groups"):tr("Workbench.auto")) : library.useGroups ?
                (ok?tr("Workbench.groups_2")+r.groups().size()+tr("Workbench.flags")+r.abnormalGroups()+tr("Workbench.dies_2")+r.hits().size():
                tr("Workbench.auto_2")+library.groups.size()+tr("Workbench.group_templates")) : sites==0 ?
                tr("Workbench.set_up_hmt_and_die_sites") : tr("Workbench.sites")+sites+tr("Workbench.templates_2")+library.templates.size());
        detail.setToolTipText(detail.getText());
        view.hits=ok ? r.hits() : List.of();
        view.groups=ok ? r.groups() : List.of();
        groupToggle.setVisible(!view.draw && (useGroups() || !view.groups.isEmpty()));
        view.repaint();
        wafer.selected=current;
        var cell = library.map.locate(current);
        position.setText(cell==null?tr("LayoutEditor.unlocated"):cell.toString());
        method.setText(cell==null?tr("Workbench.set_layout"):wafer.files.getOrDefault(cell,List.of()).size()>1 ?
                tr("StatsPanel.overlap"):library.map.method(current));
        wafer.repaint();
        queue.repaint();
        completed.setText(tr("Workbench.processed")+results.size()+" / "+files.size());
        if (!busy) {
            progress.setMaximum(Math.max(files.size(),1));
            progress.setValue(results.size());
        }
        if (page==2) mapping.refresh();
        if (page==3) stats.refresh();
        start.setEnabled(busy ? !stop.get() : !files.isEmpty());
    }

    /**
     * 将更改后的映射同步到各个晶圆视图，保持当前选择一致。
     */
    void remap() {
        library.map.prepare(files);
        wafer.update(files);
        mapping.wafer.update(files);
        stats.wafer.update(files);
        refresh();
    }

    /**
     * 参数变化后清除旧的分类与计数，保留图片队列供重新检测。
     */
    void invalidateResults() {
        results.clear();
        refresh();
        status(tr("Workbench.saved_results_cleared"));
    }

    void status(String s) { state.setText(s); state.setToolTipText(s); }
    void error(String s) { JOptionPane.showMessageDialog(this,s,"WaferLab",JOptionPane.WARNING_MESSAGE); }

    private static final String[] TYPES = {"jpg","jpeg","png","bmp","tif","tiff","gif"};
    private void choose(boolean folderMode) {
        JFileChooser chooser = new JFileChooser(current==null ? Path.of("data").toFile() : current.getParent().toFile());
        chooser.setFileSelectionMode(folderMode ? JFileChooser.DIRECTORIES_ONLY : JFileChooser.FILES_ONLY);
        if (!folderMode) {
            chooser.setMultiSelectionEnabled(true);
            chooser.setFileFilter(new FileNameExtensionFilter(tr("Workbench.images_2"),TYPES));
        }
        if (chooser.showOpenDialog(this)!=JFileChooser.APPROVE_OPTION) return;
        if (folderMode) open(chooser.getSelectedFile().toPath());
        else replace(Arrays.stream(chooser.getSelectedFiles()).map(f->f.toPath().toAbsolutePath().normalize()).distinct().sorted().toList());
    }

    /**
     * 对目录筛选支持的图像格式，按稳定顺序建立队列。
     * 直接打开文件时沿用同一套队列初始化流程。
     */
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

    /**
     * 用新文件列表替换工作集，同时更新自动布局容量。
     * 空选择保留原队列，避免误清空已完成的结果。
     */
    private void replace(List<Path> data) {
        if (data.isEmpty()) { error(tr("Workbench.no_supported_images")); return; }
        results.clear();
        files=data;
        Path dir=files.get(0).getParent();
        folder.setText(dir.getFileName()==null?dir.toString():dir.getFileName().toString());
        folder.setToolTipText(dir.toString());
        count.setText(files.size()+tr("ExportDialog.images"));
        queue.clearSelection();
        queue.setListData(files.toArray(Path[]::new));
        remap();
        queue.setSelectedIndex(0);
        scope.setSelectedIndex(0);
        status(tr("Workbench.loaded")+files.size()+tr("Workbench.images_3"));
    }

    private JCheckBox groupToggle;
    /**
     * 将文件路径与结果一起传回事件线程，允许并发任务乱序结束。
     */
    private record Update(Path path, Detector.Result result) {}
    /**
     * 试检限定为当前图，仍使用完整的参数校验和批处理流程。
     */
    void tryCurrent() { run(true); }
    private void run() { run(false); }
    /**
     * 根据当前图、选中项或整个队列确定本次任务。
     * 启动前确认存档和组标定可用，运行中再次点击则请求停止。
     * 后台线程通过发布结果更新工作台，不直接操作组件。
     */
    private void run(boolean preview) {
        if (busy) {
            stop.set(true);
            start.setEnabled(false);
            status(tr("Workbench.stopping"));
            return;
        }
        if (!templates.apply()) return;
        boolean hmt=library.settings.algorithm()==Library.Algorithm.HMT;
        if (useGroups() && library.groups.isEmpty()) { error(tr("PositionPanel.calibrate_a_group_first")); return; }
        if (hmt && !useGroups() && library.templates.stream().noneMatch(t -> t.normal() && !t.sites().isEmpty())) {
            showPage(1);
            templates.newHmt();
            status(tr("Workbench.capture_hmt_and_calibrate_groups"));
            return;
        }
        if (hmt && library.templates.stream().noneMatch(Library.Template::background)) {
            showPage(1);
            templates.newBackground();
            status(tr("Workbench.capture_a_missing_die_background_fi"));
            return;
        }
        List<Path> tasks=preview?List.of(current):scope.getSelectedIndex()==0?files:queue.getSelectedValuesList();
        if (tasks.isEmpty()) { error(tr("Workbench.select_images_first")); return; }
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
        start.setText(tr("Workbench.stop"));
        icon(start,"stop");
        progress.setMaximum(tasks.size());
        progress.setValue(0);
        tasks.forEach(results::remove);
        status(tr("Workbench.inspecting_0")+tasks.size());
        refresh();
        var settings=library.settings;
        var limits=library.parallelism;
        long started=System.nanoTime();
        new SwingWorker<Void,Update>() {
            int processed,errors;
            /**
             * 把图片解码与计算交给批处理调度器。
             * 回调可能来自多个线程，只发布结果和对应的路径。
             */
            @Override protected Void doInBackground() {
                BatchDetector.run(tasks,patterns,groups,settings,limits,stop::get,
                        (path,result)->publish(new Update(path,result)),library.map);
                return null;
            }
            /**
             * 在事件线程批量归并单图结果，按实际完成量更新进度。
             * 检测失败的图片保留错误信息，方便逐图复核。
             */
            @Override protected void process(List<Update> updates) {
                for (Update item : updates) {
                    results.put(item.path,item.result);
                    processed++;
                    if (!item.result.ok()) errors++;
                }
                progress.setValue(processed);
                status(tr("Workbench.inspecting")+processed+" / "+tasks.size()+tr("Workbench.failed")+errors);
                refresh();
                if (stop.get()) start.setEnabled(false);
            }
            /**
             * 获取后台异常并恢复交互状态。
             * 停止时保留已完成结果，未领取的图片不计入完成数。
             */
            @Override protected void done() {
                busy=false;
                images.setEnabled(true);
                directory.setEnabled(true);
                scope.setEnabled(true);
                concurrency.setEnabled(true);
                nav[1].setEnabled(true);
                start.setText(tr("Workbench.inspect"));
                icon(start,"play");
                refresh();
                try {
                    get();
                    status((stop.get()?tr("Workbench.stopped"):tr("Workbench.done"))+tr("Workbench.processed_2")+processed+tr("Workbench.images_failed")+errors+tr("ExportDialog.images")
                            +String.format(tr("Workbench.time_1f_s"),(System.nanoTime()-started)/1e9));
                } catch (Exception e) {
                    status(tr("Workbench.interrupted"));
                    error(e.toString());
                }
            }
        }.execute();
    }
}
