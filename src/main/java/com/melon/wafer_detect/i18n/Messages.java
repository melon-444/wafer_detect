package com.melon.wafer_detect.i18n;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.prefs.Preferences;

/** UTF-8 catalogs are discovered from the build manifest. Missing keys use the base catalog. */
public class Messages {
    private static final String BASE="zh_cn";
    private static final Map<String,Map<String,String>> languages=load();
    private static volatile String active=BASE;

    /**
     * 按构建时生成的索引读取语言包。
     * 资源在目录和打包后的归档中使用相同寻址方式。
     * 加载完成后保留只读目录，供检测线程共享。
     */
    private static Map<String,Map<String,String>> load() {
        var catalogs=new LinkedHashMap<String,Map<String,String>>();
        try (var manifest=resource("catalogs.txt")) {
            for (String id:manifest.lines().toList()) {
                if (id.isBlank()) continue;
                try (var json=resource(id+".json")) {
                    Map<String,String> entries=new Gson().fromJson(json,new TypeToken<Map<String,String>>(){}.getType());
                    catalogs.put(id,Map.copyOf(entries));
                }
            }
        } catch (IOException ex) { throw new UncheckedIOException(ex); }
        return Collections.unmodifiableMap(catalogs);
    }

    /**
     * 强制按 UTF-8 读取，避免系统代码页破坏中文和旗帜字符。
     */
    private static BufferedReader resource(String file) {
        var stream=Messages.class.getResourceAsStream("/i18n/"+file);
        return new BufferedReader(new InputStreamReader(Objects.requireNonNull(stream,file),StandardCharsets.UTF_8));
    }

    /**
     * 缺少译文时先回退到中文，再显示键名以便发现遗漏。
     * 界面代码只保存键名，在需要显示时查询当前语言。
     */
    public static String tr(String key) {
        return languages.get(active).getOrDefault(key,languages.get(BASE).getOrDefault(key,key));
    }

    /**
     * 返回构建时发现的语言，增加语言包无需扩展枚举。
     */
    public static Set<String> codes() { return languages.keySet(); }
    /**
     * 菜单名称使用语言包自身的母语标题，缺失时保留语言代码。
     */
    public static String name(String id) { return languages.get(id).getOrDefault("_name",id); }
    public static String active() { return active; }
    /**
     * 只接受已加载的语言代码。
     * 现有 Swing 组件的文字由工作台重建时刷新。
     */
    public static void select(String id) {
        if (!languages.containsKey(id)) throw new IllegalArgumentException(id);
        active=id;
    }

    /** Tests use the default catalog without touching desktop preferences. */
    public static void restore() {
        var code=Preferences.userNodeForPackage(Messages.class).get("language",BASE);
        select(languages.containsKey(code)?code:BASE);
    }
    /**
     * 将用户的语言选择与检测模板存档分开保存。
     */
    public static void remember() {
        Preferences.userNodeForPackage(Messages.class).put("language",active);
    }
}
