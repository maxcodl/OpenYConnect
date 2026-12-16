// Generates app/src/release/generated/baselineProfiles/baseline-prof.txt by driving the app on a
// connected phone/emulator: ./gradlew :app:generateReleaseBaselineProfile
plugins {
    id("com.android.test")
    id("androidx.baselineprofile")
}

android {
    namespace = "org.openyconnect.baselineprofile"
    compileSdk = 36
    defaultConfig {
        minSdk = 31
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    targetProjectPath = ":app"
}

baselineProfile { useConnectedDevices = true }

dependencies {
    implementation("androidx.test.ext:junit:1.3.0")
    implementation("androidx.test.uiautomator:uiautomator:2.4.0")
    implementation("androidx.benchmark:benchmark-macro-junit4:1.5.0")
}
