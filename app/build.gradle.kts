import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.roborazzi)
}

// The CI runner sets MT_DEBUG_KEYSTORE to one cached key, which is what lets an APK install
// over the last one; a local build without the variable keeps Gradle's own debug key.
val sharedDebugKeystore: File? = System.getenv("MT_DEBUG_KEYSTORE")
    ?.takeIf { it.isNotBlank() }
    ?.let { file(it) }
    ?.also {
        // A stale path used to fall back to this machine's debug key without a word, and the APK
        // that came out could not install over any published build. Stop at configuration time.
        require(it.isFile) { "MT_DEBUG_KEYSTORE points at ${it.path}, which does not exist" }
    }

// A real distribution key, when one is supplied, outranks the shared CI key.
val releaseKeystore = System.getenv("KEYSTORE_PATH")
val releaseStorePassword = System.getenv("KEYSTORE_PASSWORD")
val releaseKeyAlias = System.getenv("KEY_ALIAS")
val releaseKeyPassword = System.getenv("KEY_PASSWORD")
val hasReleaseKeystore = !releaseKeystore.isNullOrBlank() &&
    !releaseStorePassword.isNullOrBlank() &&
    !releaseKeyAlias.isNullOrBlank()

android {
    namespace = "com.manhwatranslate"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.manhwatranslate"
        minSdk = 24
        targetSdk = 35
        versionCode = 102
        versionName = "2.6.25"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }

    // AGP leaves v1 (JAR) signing off once minSdk reaches 24, and the certificate then lives only
    // inside the v2 signing block. Installers that read META-INF/*.RSA — Vivo/Funtouch among them —
    // refuse such an APK as missing the developer certificate, and apksigner itself rejects it below
    // minSdk 24, so every config that ships an APK signs v1 as well as v2.
    signingConfigs {
        if (hasReleaseKeystore) {
            create("release") {
                storeFile = file(releaseKeystore!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword ?: releaseStorePassword
                enableV1Signing = true
                enableV3Signing = true
            }
        }
        if (sharedDebugKeystore != null) {
            create("sharedDebug") {
                storeFile = sharedDebugKeystore
                storePassword = System.getenv("MT_DEBUG_KEYSTORE_PASSWORD") ?: "android"
                keyAlias = System.getenv("MT_DEBUG_KEY_ALIAS") ?: "androiddebugkey"
                keyPassword = System.getenv("MT_DEBUG_KEYSTORE_PASSWORD") ?: "android"
                enableV1Signing = true
                enableV3Signing = true
            }
        }
    }

    signingConfigs.getByName("debug").enableV1Signing = true

    buildTypes {
        debug {
            if (sharedDebugKeystore != null) {
                signingConfig = signingConfigs.getByName("sharedDebug")
            }
        }
        release {
            signingConfig = when {
                hasReleaseKeystore -> signingConfigs.getByName("release")
                sharedDebugKeystore != null -> signingConfigs.getByName("sharedDebug")
                System.getenv("CI") != null -> error(
                    "release APK would be signed with this runner's own debug key, and no published APK can " +
                        "install over that. Set MT_DEBUG_KEYSTORE to the shared keystore.",
                )
                else -> {
                    // A machine's own debug key is not the key the published APKs use, so the
                    // build cannot install over them; say so instead of failing on the phone.
                    logger.warn(
                        "release APK is signed with this machine's debug key: it will NOT install over a published APK. " +
                            "Set MT_DEBUG_KEYSTORE to the shared keystore to build an updatable APK.",
                    )
                    signingConfigs.getByName("debug")
                }
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.systemProperty("robolectric.graphicsMode", "NATIVE")
                it.systemProperty("robolectric.pixelCopyRenderMode", "hardware")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    androidResources {
        // The graphs are read into memory (`assets.open(...).readBytes()`) rather than mapped from
        // the APK, so they compress: 136 MB of weights land in the archive as 110 MB. A build that
        // stops reading them that way has to put this back.
        noCompress += listOf("ttf", "otf")
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":core"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.navigation.compose)
    implementation(libs.coil.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.security.crypto)
    implementation(libs.androidx.exifinterface)

    implementation(libs.mlkit.text.recognition)
    implementation(libs.mlkit.text.recognition.korean)
    implementation(libs.mlkit.text.recognition.chinese)
    implementation(libs.mlkit.text.recognition.japanese)
    implementation(libs.mlkit.translate)

    implementation(libs.onnxruntime.android)

    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit.jupiter)
    testImplementation(libs.junit4)
    testImplementation(libs.junit.vintage)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(platform(libs.androidx.compose.bom))
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    testImplementation(libs.okhttp.mockwebserver)
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    // The off-device Compose renderer pulls a whole Android runtime; it only runs when asked.
    if (!project.hasProperty("captureScreenshots")) {
        filter { excludeTestsMatching("*ScreenshotTest*") }
    }
}
