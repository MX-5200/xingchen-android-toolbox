import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val liteBuild = providers.gradleProperty("xingchen.lite").orNull == "true"

android {
    namespace = "app.xingchen.toolbox"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "app.xingchen.toolbox"
        minSdk = 33
        targetSdk = 37
        versionCode = 8
        versionName = if (liteBuild) "0.6.1-preview-lite" else "0.6.1-preview"
        buildConfigField("boolean", "BUNDLED_MEDIA_ENGINE", (!liteBuild).toString())
        // A phone installs only its own ABI; opt in to x86_64 for emulator builds.
        ndk { abiFilters += providers.gradleProperty("xingchen.abis").orNull?.split(',')?.map(String::trim)
            ?.filter(String::isNotEmpty) ?: listOf("arm64-v8a") }
        androidResources.localeFilters += arrayOf("zh", "en")
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        create("preview") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }
    packaging {
        jniLibs.useLegacyPackaging = true
        if (liteBuild) {
            // Keep on-device OCR. Direct/API parsing and HTTP downloads need no native runtime.
            jniLibs.excludes += setOf("**/libpython.so", "**/libpython.zip.so", "**/libqjs.so",
                "**/libffmpeg.so", "**/libffprobe.so", "**/libffmpeg.zip.so")
        }
        resources.excludes += arrayOf("META-INF/AL2.0", "META-INF/LGPL2.1")
    }
    testOptions { unitTests.isReturnDefaultValues = true }
}

kotlin { compilerOptions { jvmTarget = JvmTarget.JVM_17 } }

dependencies {
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("org.jetbrains.compose.foundation:foundation:1.13.0")
    implementation("org.jetbrains.compose.ui:ui:1.13.0")
    implementation("org.jetbrains.compose.ui:ui-tooling-preview:1.13.0")
    implementation("androidx.compose.material3:material3:1.5.0")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("io.github.kyant0:backdrop:2.0.2")
    implementation("io.github.kyant0:shapes:1.2.1")
    implementation("io.github.junkfood02.youtubedl-android:library:0.18.1")
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1")
    implementation("androidx.media3:media3-exoplayer:1.11.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.11.1")
    implementation("androidx.media3:media3-exoplayer-dash:1.11.1")
    implementation("androidx.media3:media3-ui:1.11.1")
    implementation("androidx.media3:media3-session:1.11.1")
    implementation("org.jsoup:jsoup:1.24.1")
    implementation("org.commonmark:commonmark:0.24.0")
    implementation("androidx.exifinterface:exifinterface:1.4.1")
    implementation("com.google.zxing:core:3.5.4")
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    // Bundled OCR models work without an initial Google Play Services model download.
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.google.mlkit:text-recognition-chinese:16.0.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
}
