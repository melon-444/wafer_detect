package com.melon.wafer_detect.i18n;

import java.net.URL;
import java.nio.file.*;
import java.util.List;
import java.util.jar.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class CatalogDiscoveryTest {
    @Test void discoversNewLanguageInDirectoryAndJar(@TempDir Path temp) throws Exception {
        Path directory=Files.createDirectory(temp.resolve("语言 包"));
        Path archive=temp.resolve("languages.jar");
        try (var jar=new JarOutputStream(Files.newOutputStream(archive))) {
            for (String name:List.of("zh_cn.json","de_de.json","notes.txt","nested/fr_fr.json")) {
                Files.createDirectories(directory.resolve(name).getParent());
                Files.createFile(directory.resolve(name));
                jar.putNextEntry(new JarEntry("i18n/"+name));
                jar.closeEntry();
            }
        }
        var expected=List.of("de_de.json","zh_cn.json");
        assertEquals(expected,List.copyOf(Messages.files(directory.resolve("zh_cn.json").toUri().toURL())));
        assertEquals(expected,List.copyOf(Messages.files(new URL("jar:"+archive.toUri()+"!/i18n/zh_cn.json"))));
    }
}
