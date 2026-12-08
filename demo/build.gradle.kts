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
    implementation(libs.llama)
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
    args = ((project.findProperty("args") as String?) ?: "")
        .split(" ")
        .filter { it.isNotBlank() }
}

tasks.register<JavaExec>("translateBench") {
    group = "application"
    description = "Scores a GGUF translator on the Korean→Vietnamese fixture: -Pargs=\"model.gguf [fixture] [--variants=base,gate,quality]\""
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.manhwatranslate.demo.TranslateBenchMainKt")
    workingDir = rootProject.projectDir
    jvmArgs = listOf("-Xmx4g")
    args = ((project.findProperty("args") as String?) ?: "")
        .split(" ")
        .filter { it.isNotBlank() }
}

tasks.register<JavaExec>("translatePage") {
    group = "application"
    description = "Translates an OCR page with the offline GGUF prompt: -Pargs=\"ocr-auto.json pairs.json model.gguf [threads]\""
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.manhwatranslate.demo.TranslatePageMainKt")
    workingDir = rootProject.projectDir
    jvmArgs = listOf("-Xmx4g")
    args = ((project.findProperty("args") as String?) ?: "")
        .split(" ")
        .filter { it.isNotBlank() }
}
