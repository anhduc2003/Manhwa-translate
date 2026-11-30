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

tasks.register<JavaExec>("proposals") {
    group = "application"
    description = "Prints and draws the detector's line proposals for a page: -Pargs=\"image.png outDir\""
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.manhwatranslate.demo.ProposalsMainKt")
    workingDir = rootProject.projectDir
    jvmArgs = listOf("-Xmx3g")
    (project.findProperty("detector") as String?)?.let { systemProperty("model", it) }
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
    (project.findProperty("proposals") as String?)?.let { systemProperty("proposals", it) }
    (project.findProperty("font") as String?)?.let { systemProperty("fontmode", it) }
    args = ((project.findProperty("args") as String?) ?: "")
        .split(" ")
        .filter { it.isNotBlank() }
}
