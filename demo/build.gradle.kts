import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    application
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

application {
    mainClass.set("com.manhwatranslate.demo.MainKt")
}

dependencies {
    implementation(project(":core"))
    implementation(libs.onnxruntime.desktop)
    implementation(libs.kotlinx.serialization.json)
}

tasks.named<JavaExec>("run") {
    workingDir = rootProject.projectDir
}

tasks.register<JavaExec>("migan") {
    group = "application"
    description = "Scores SOLID, DIFFUSION, MODEL and AUTO erase on the synthetic page with the real MI-GAN graph"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.manhwatranslate.demo.MiganMainKt")
    workingDir = rootProject.projectDir
    (project.findProperty("debug") as String?)?.let { systemProperty("glyph.debug", it) }
    jvmArgs = listOf("-Xmx3g")
    args = ((project.findProperty("args") as String?) ?: "")
        .split(" ")
        .filter { it.isNotBlank() }
}

tasks.register<JavaExec>("colorize") {
    group = "application"
    description = "Colorizes a greyscale page with a manga colorization graph and writes the render"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.manhwatranslate.demo.ColorizeMainKt")
    workingDir = rootProject.projectDir
    jvmArgs = listOf("-Xmx3g")
    args = ((project.findProperty("args") as String?) ?: "")
        .split(" ")
        .filter { it.isNotBlank() }
}

tasks.register<JavaExec>("palette") {
    group = "application"
    description = "Draws one bubble per kind of paper (white, grey, dark, coloured, shaded) and writes the palette's answer"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.manhwatranslate.demo.PaletteGalleryMainKt")
    workingDir = rootProject.projectDir
    jvmArgs = listOf("-Xmx2g")
    args = ((project.findProperty("args") as String?) ?: "")
        .split(" ")
        .filter { it.isNotBlank() }
}

tasks.register<JavaExec>("inpaintProbe") {
    group = "application"
    description = "Run one filler over a page region: -Pargs=\"image.jpg outDir <model.onnx|patch>\""
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.manhwatranslate.demo.InpaintProbeKt")
    workingDir = rootProject.projectDir
    jvmArgs = listOf("-Xmx3g")
    args = ((project.findProperty("args") as String?) ?: "")
        .split(" ")
        .filter { it.isNotBlank() }
}

tasks.register<JavaExec>("comicProbe") {
    group = "application"
    description = "Print mode, panels and plates for an image: -Pargs=\"image.jpg [x,y,x,y ...]\""
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.manhwatranslate.demo.ComicProbeKt")
    workingDir = rootProject.projectDir
    jvmArgs = listOf("-Xmx2g")
    args = ((project.findProperty("args") as String?) ?: "")
        .split(" ")
        .filter { it.isNotBlank() }
}

tasks.register<JavaExec>("realPage") {
    group = "application"
    description = "Run the pipeline on a real page: -Pargs=\"image.jpg [ocr.json] outDir\" (-Ptruth=ocr.json scores the reading)"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.manhwatranslate.demo.RealPageMainKt")
    workingDir = rootProject.projectDir
    jvmArgs = listOf("-Xmx3g")
    (project.findProperty("translations") as String?)?.let { systemProperty("translations", it) }
    (project.findProperty("truth") as String?)?.let { systemProperty("truth", it) }
    (project.findProperty("regiondebug") as String?)?.let { systemProperty("regiondebug", it) }
    (project.findProperty("glyphdebug") as String?)?.let { systemProperty("glyph.debug", it) }
    (project.findProperty("maskprof") as String?)?.let { systemProperty("mask.prof", it) }
    (project.findProperty("fillmodel") as String?)?.let { systemProperty("fillmodel", it) }
    (project.findProperty("lamamodel") as String?)?.let { systemProperty("lamamodel", it) }
    (project.findProperty("modelside") as String?)?.let { systemProperty("modelside", it) }
    (project.findProperty("erasedebug") as String?)?.let { systemProperty("erase.debug", it) }
    (project.findProperty("erasemode") as String?)?.let { systemProperty("erase.mode", it) }
    (project.findProperty("font") as String?)?.let { systemProperty("fontmode", it) }
    (project.findProperty("comic") as String?)?.let { systemProperty("comicmode", it) }
    (project.findProperty("comicauto") as String?)?.let { systemProperty("comicauto", it) }
    args = ((project.findProperty("args") as String?) ?: "")
        .split(" ")
        .filter { it.isNotBlank() }
}

tasks.register<JavaExec>("corpus") {
    group = "application"
    description = "Draws the synthetic page corpus with truth OCR: -Pargs=\"outDir\""
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.manhwatranslate.demo.CorpusMainKt")
    workingDir = rootProject.projectDir
    jvmArgs = listOf("-Xmx2g")
    args = ((project.findProperty("args") as String?) ?: "")
        .split(" ")
        .filter { it.isNotBlank() }
}

tasks.register<JavaExec>("frameProbe") {
    group = "application"
    description = "Draws one block in a wide and a narrow hand-drawn frame: -Pargs=\"outDir\""
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.manhwatranslate.demo.FrameProbeKt")
    workingDir = rootProject.projectDir
    jvmArgs = listOf("-Xmx1g")
    args = ((project.findProperty("args") as String?) ?: "build/frame-probe")
        .split(" ")
        .filter { it.isNotBlank() }
}

tasks.register<JavaExec>("stageDump") {
    group = "application"
    description = "Dumps detect/regions/mask/erase/fill/compose stages: -Pargs=\"image|pagesDir [ocr.json] outDir\""
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.manhwatranslate.demo.StageDumpMainKt")
    workingDir = rootProject.projectDir
    jvmArgs = listOf("-Xmx3g")
    (project.findProperty("truth") as String?)?.let { systemProperty("truth", it) }
    (project.findProperty("translations") as String?)?.let { systemProperty("translations", it) }
    (project.findProperty("regiondebug") as String?)?.let { systemProperty("regiondebug", it) }
    (project.findProperty("glyphdebug") as String?)?.let { systemProperty("glyph.debug", it) }
    (project.findProperty("maskprof") as String?)?.let { systemProperty("mask.prof", it) }
    (project.findProperty("fillmodel") as String?)?.let { systemProperty("fillmodel", it) }
    (project.findProperty("miganmodel") as String?)?.let { systemProperty("migan", it) }
    (project.findProperty("lamamodel") as String?)?.let { systemProperty("lamamodel", it) }
    (project.findProperty("modelside") as String?)?.let { systemProperty("modelside", it) }
    (project.findProperty("erasedebug") as String?)?.let { systemProperty("erase.debug", it) }
    (project.findProperty("erasemode") as String?)?.let { systemProperty("erase.mode", it) }
    (project.findProperty("font") as String?)?.let { systemProperty("fontmode", it) }
    (project.findProperty("comic") as String?)?.let { systemProperty("comicmode", it) }
    (project.findProperty("comicauto") as String?)?.let { systemProperty("comicauto", it) }
    (project.findProperty("rotations") as String?)?.let { systemProperty("rotations", it) }
    (project.findProperty("crops") as String?)?.let { systemProperty("crops", it) }
    args = ((project.findProperty("args") as String?) ?: "")
        .split(" ")
        .filter { it.isNotBlank() }
}
