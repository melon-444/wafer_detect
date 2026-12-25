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

tasks.register<Jar>("fatJar") {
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

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(17)
}

tasks.test {
    useJUnitPlatform()
}
