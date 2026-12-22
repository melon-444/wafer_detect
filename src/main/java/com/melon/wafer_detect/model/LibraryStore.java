package com.melon.wafer_detect.model;
import static com.melon.wafer_detect.i18n.Messages.tr;


import java.io.IOException;
import java.nio.file.*;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Each profile is a self-contained library. Only the active name is shared. */
public final class LibraryStore {
    private final Path root,profiles,marker;
    private String active;
    private Library current;

    /**
     * 启动时查找可用存档并恢复上次激活项。
     * 首次发现旧版根目录索引时将它迁入存档结构。
     */
    public LibraryStore(Path folder) throws IOException {
        root=folder.toAbsolutePath().normalize();
        profiles=Files.createDirectories(root.resolve("profiles"));
        marker=root.resolve("active.txt");
        List<String> existing=names();
        if (existing.isEmpty()) {
            String first=tr("LibraryStore.default");
            if (Files.isRegularFile(root.resolve("library.properties"))) {
                var legacy=new Library(root);
                install(first,legacy);
                activate(first);
                // Only retire files listed in the old index after the new copy loads successfully.
                Path backup=Files.createTempDirectory(root,"legacy-");
                for (String file:files(legacy)) Files.move(root.resolve(file),backup.resolve(file));
            } else create(first,false);
        } else {
            String name=Files.isRegularFile(marker)?Files.readString(marker).strip():"";
            activate(existing.contains(name)?name:existing.get(0));
        }
    }

    public String active() { return active; }
    public Library current() { return current; }

    /**
     * 只列出有索引的常规存档目录，忽略符号链接。
     */
    public List<String> names() throws IOException {
        try (var paths=Files.list(profiles)) {
            return paths.filter(p->Files.isDirectory(p,LinkOption.NOFOLLOW_LINKS)
                    && Files.isRegularFile(p.resolve("library.properties"),LinkOption.NOFOLLOW_LINKS))
                    .map(p->p.getFileName().toString()).sorted(String.CASE_INSENSITIVE_ORDER).toList();
        }
    }

    /**
     * 将名称限制为存档目录的直接子项。
     * 创建、复制和删除均通过同一处验证路径。
     */
    private Path profile(String name) throws IOException {
        if (name==null || name.isBlank() || !name.equals(name.strip()) || name.length()>64
                || name.endsWith(".") || name.matches(".*[\\\\/:*?\"<>|\\p{Cntrl}].*")
                || name.matches("(?i)(con|prn|aux|nul|com[1-9]|lpt[1-9])(\\..*)?"))
            throw new IOException(tr("LibraryStore.enter_a_valid_profile_name_up_to"));
        Path path=profiles.resolve(name).normalize();
        if (!profiles.equals(path.getParent()) || Files.isSymbolicLink(path))
            throw new IOException(tr("LibraryStore.invalid_profile_path"));
        return path;
    }

    /**
     * 从索引收集实际引用的模板文件。
     * 复制前检查归属和文件类型，避免带入无关数据。
     */
    private List<String> files(Library source) throws IOException {
        var names=new ArrayList<String>();
        names.add("library.properties");
        for (var t:source.templates) names.add(t.id()+".png");
        for (var g:source.groups) names.add(g.id()+".png");
        for (String file:names) {
            Path p=source.directory().resolve(file);
            if (!source.directory().equals(p.getParent()) || !Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS))
                throw new IOException(tr("LibraryStore.invalid_template_file")+file);
        }
        return names;
    }

    /**
     * 在临时目录准备新库，文件完整后才发布到正式位置。
     * 名称比较忽略大小写，兼容 Windows 文件系统。
     */
    private void install(String name,Library source) throws IOException {
        Path destination=profile(name);
        if (Files.exists(destination) || names().stream().anyMatch(name::equalsIgnoreCase))
            throw new IOException(tr("LibraryStore.profile_name_in_use"));
        Path stage=Files.createTempDirectory(root,"staging-");
        try {
            if (source==null) new Library(stage).save();
            else for (String file:files(source)) Files.copy(source.directory().resolve(file),stage.resolve(file));
            new Library(stage);
            Files.move(stage,destination);
        } finally {
            if (Files.isDirectory(stage)) {
                try (var entries=Files.list(stage)) {
                    for (var p:entries.toList()) Files.deleteIfExists(p);
                }
                Files.deleteIfExists(stage);
            }
        }
    }

    /**
     * 空白新建与复制当前库共用安装流程，完成后激活新库。
     */
    public void create(String name,boolean copy) throws IOException {
        install(name,copy?current:null);
        activate(name);
    }

    /**
     * 验证并读取目标库后再更新当前存档标识。
     * 切换失败时原有工作台仍可使用。
     */
    public void activate(String name) throws IOException {
        Path path=profile(name);
        if (!names().contains(name)) throw new IOException(tr("LibraryStore.profile_not_found"));
        Library next=new Library(path);
        Path tmp=Files.createTempFile(root,"active-",".tmp");
        try {
            Files.writeString(tmp,name);
            Files.move(tmp,marker,StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(tmp); }
        current=next;
        active=name;
    }

    /**
     * 删除当前库前先切换至替代库。
     * 若目录操作失败则尝试恢复原先的激活项。
     */
    public void deleteCurrent() throws IOException {
        String old=active;
        String next=names().stream().filter(n->!n.equals(old)).findFirst()
                .orElseThrow(()->new IOException(tr("LibraryStore.keep_at_least_one_profile")));
        Path trash=Files.createDirectories(root.resolve("trash"));
        activate(next);
        try { Files.move(profile(old),trash.resolve(old+"-"+UUID.randomUUID())); }
        catch (IOException ex) { activate(old); throw ex; }
    }
}
