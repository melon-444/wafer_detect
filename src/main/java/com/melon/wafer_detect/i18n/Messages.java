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

    private static BufferedReader resource(String file) {
        var stream=Messages.class.getResourceAsStream("/i18n/"+file);
        return new BufferedReader(new InputStreamReader(Objects.requireNonNull(stream,file),StandardCharsets.UTF_8));
    }

    public static String tr(String key) {
        return languages.get(active).getOrDefault(key,languages.get(BASE).getOrDefault(key,key));
    }

    public static Set<String> codes() { return languages.keySet(); }
    public static String name(String id) { return languages.get(id).getOrDefault("_name",id); }
    public static String active() { return active; }
    public static void select(String id) {
        if (!languages.containsKey(id)) throw new IllegalArgumentException(id);
        active=id;
    }

    /** Tests use the default catalog without touching desktop preferences. */
    public static void restore() {
        var code=Preferences.userNodeForPackage(Messages.class).get("language",BASE);
        select(languages.containsKey(code)?code:BASE);
    }
    public static void remember() {
        Preferences.userNodeForPackage(Messages.class).put("language",active);
    }
}
