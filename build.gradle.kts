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

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(17)
}

tasks.test {
    useJUnitPlatform()
}

sourceSets.main { resources.srcDir("src/resource") }

val catalogIndex = tasks.register("catalogIndex") {
    val catalogs = fileTree("src/resource/i18n") { include("*.json") }
    val index = layout.buildDirectory.file("generated/i18n/catalogs.txt")
    inputs.files(catalogs)
    outputs.file(index)
    doLast {
        index.get().asFile.apply {
            parentFile.mkdirs()
            writeText(catalogs.files.map { it.nameWithoutExtension }.sorted().joinToString("\n"))
        }
    }
}
tasks.processResources { from(catalogIndex) { into("i18n") } }
