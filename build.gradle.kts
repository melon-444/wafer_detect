import java.io.ByteArrayOutputStream
import javax.inject.Inject

plugins {
    id("java")
    application
}

group = "com.melon"
version = "0.0.1"

repositories {
    mavenCentral()
}

dependencies {
    implementation("com.google.code.gson:gson:2.11.0")
    implementation("com.formdev:flatlaf:3.6.1")
    testImplementation(platform("org.junit:junit-bom:5.10.0"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    implementation("org.openpnp:opencv:4.9.0-0")
    implementation("com.twelvemonkeys.imageio:imageio-tiff:3.12.0")
}

application {
    mainClass = "com.melon.wafer_detect.DetectMain"
}

val fatJar = tasks.register<Jar>("fatJar") {
    group = "build"
    description = "Packages WaferLab and its runtime dependencies into one executable JAR."
    archiveClassifier.set("all")
    manifest {
        attributes("Main-Class" to application.mainClass.get(), "Multi-Release" to "true")
    }

    from(sourceSets.main.get().output)
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    from(configurations.runtimeClasspath.get().map { if (it.isDirectory) it else zipTree(it) }) {
        // 重新打包后原签名和模块描述符不再适用。保留 ImageIO 服务和 OpenCV 原生库。
        exclude("META-INF/MANIFEST.MF", "META-INF/INDEX.LIST", "META-INF/*.SF",
                "META-INF/*.RSA", "META-INF/*.DSA", "META-INF/*.EC", "**/module-info.class")
    }
}

interface RuntimeTools {
    @get:Inject val processes: ExecOperations
    @get:Inject val files: FileSystemOperations
}

tasks.register("runtimeImage") {
    group = "build"
    description = "Builds the portable WaferLab app and a trimmed Java runtime for this platform."
    val tools = objects.newInstance<RuntimeTools>()
    val jdk = File(System.getProperty("java.home"))
    val feature = Runtime.version().feature()
    val windows = File.separatorChar == '\\'
    val suffix = if (windows) ".exe" else ""
    val archive = fatJar.flatMap { it.archiveFile }
    val output = layout.buildDirectory.dir("lib")
    val runtime = output.map { it.dir("runtime") }
    val app = output.map { it.file("WaferLab.jar") }
    val launcher = output.map { it.file(if (windows) "WaferLab.bat" else "WaferLab") }
    inputs.file(archive)
    inputs.file(jdk.resolve("release"))
    outputs.dir(runtime)
    outputs.files(app, launcher)

    doLast {
        val jar = archive.get().asFile
        val deps = ByteArrayOutputStream()
        tools.processes.exec {
            commandLine(jdk.resolve("bin/jdeps$suffix"), "--multi-release", feature, "--list-deps", jar)
            standardOutput = deps
        }
        // --list-deps 保留 java.logging 等间接依赖。编译期注解和可选 SQL 日期转换不参与检测。
        val modules = deps.toString().lineSequence().map { it.trim().substringBefore('/') }
            .filter { it.isNotEmpty() && it !in setOf("java.compiler", "java.sql") }.toMutableSet()
        modules += "jdk.localedata"
        logger.lifecycle("WaferLab runtime: ${modules.sorted().joinToString()}")

        // 先在任务临时目录生成，避免链接失败破坏上一份可用的运行时。
        val image = temporaryDir.resolve("image")
        tools.files.delete { delete(image) }
        tools.processes.exec {
            commandLine(jdk.resolve("bin/jlink$suffix"), "--add-modules", modules.joinToString(","),
                "--include-locales=en,zh", "--strip-debug", "--no-header-files", "--no-man-pages",
                if (feature >= 21) "--compress=zip-6" else "--compress=2", "--output", image)
        }
        tools.files.sync {
            from(image)
            into(runtime)
            if (!windows) filesMatching("bin/*") { permissions { unix("755") } }
        }
        jar.copyTo(app.get().asFile, overwrite = true)
        val script = launcher.get().asFile
        if (windows) {
            script.writeText("@echo off\r\n\"%~dp0runtime\\bin\\java.exe\" -jar \"%~dp0WaferLab.jar\" %*\r\n")
        } else {
            script.writeText("#!/bin/sh\nbase=\$(dirname \"\$0\")\nexec \"\$base/runtime/bin/java\" -jar \"\$base/WaferLab.jar\" \"\$@\"\n")
            check(script.setExecutable(true, false))
        }
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(17)
}

tasks.test {
    useJUnitPlatform()
}
