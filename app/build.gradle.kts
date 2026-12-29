import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("androidx.baselineprofile")
}

android {
    namespace = "org.openyconnect"
    compileSdk = 36
    defaultConfig {
        ndk { abiFilters += "arm64-v8a" }
        applicationId = "org.openyconnect"
        minSdk = 31
        targetSdk = 36
        versionCode = 11
        versionName = "0.11"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true // Navigation SDK uses java.time / nio APIs
    }
    buildFeatures { compose = true }
    testOptions { unitTests.isIncludeAndroidResources = true }
    // The app itself is English only; this drops ~80 translations of Google library strings from resources.arsc.
    androidResources { localeFilters += "en" }
    // Compressed dex (the default is stored uncompressed): ~10 MB smaller APK, same install-time AOT compile.
    packaging { dex { useLegacyPackaging = true } }
    // Release key from local.properties (never committed) or env vars for CI. Without one, release builds
    // fall back to the debug key so anyone can still build.
    val local = Properties().apply { rootProject.file("local.properties").takeIf { it.exists() }?.reader()?.use { load(it) } }
    fun secret(prop: String, env: String): String? = local.getProperty(prop) ?: System.getenv(env)
    val keystore = secret("keystore.path", "KEYSTORE_FILE")?.let(::file)?.takeIf { it.exists() }
    signingConfigs {
        if (keystore != null) create("release") {
            storeFile = keystore
            storePassword = secret("keystore.password", "KEYSTORE_PASSWORD")
            keyAlias = secret("key.alias", "KEY_ALIAS")
            keyPassword = secret("key.password", "KEY_PASSWORD")
        }
    }
    buildTypes {
        release {
            // R8: shrinks and optimizes (Compose is much faster minified).
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
}

dependencies {
    // 2026.06.01 = Compose 1.11.x, the last line on compileSdk 36; 1.12 (2026.08+) needs SDK 37 + newer AGP.
    implementation(platform("androidx.compose:compose-bom:2026.06.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.13.0")
    // Installs the baseline profile (precompiled hot paths) at install time: smoother first runs.
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    // Liquid glass (refraction, dispersion, highlights). 1.0.x: 2.x needs Kotlin 2.4 + compileSdk 37; AGP 9.1 has Kotlin 2.2 / SDK 36.
    implementation("io.github.kyant0:backdrop:1.0.6")
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
    // OpenStreetMap view for ride tracks and parking (no API key, unlike Google Maps).
    implementation("org.osmdroid:osmdroid-android:6.1.20")
    // Play services pulls fragment 1.0.0; Activity Result APIs need >= 1.3 (lint InvalidFragmentVersionForActivityResult).
    implementation("androidx.fragment:fragment:1.5.7")
    // Google turn-by-turn (key entered in Settings at runtime). 7.9.x: 8.0 needs Kotlin 2.3 + compileSdk 37.
    implementation("com.google.android.libraries.navigation:navigation:7.9.0")
    implementation("org.maplibre.gl:android-sdk:13.6.1")
    implementation("androidx.glance:glance-appwidget:1.1.1")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")
    baselineProfile(project(":baselineprofile"))
    // Android Auto: the dashboard on the car's screen (see car/CarDash.kt).
    implementation("androidx.car.app:app:1.7.0")
    implementation("androidx.car.app:app-projected:1.7.0")
    testImplementation("androidx.car.app:app-testing:1.7.0")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1") // real SQLite in unit tests
    testImplementation("org.json:json:20240303") // real org.json; the android.jar stub throws in unit tests
}
