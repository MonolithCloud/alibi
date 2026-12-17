plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "io.github.monolithcloud.alibi"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "io.github.monolithcloud.alibi"
        // Android 11: the first with "All files access", which lets Alibi
        // read and write the Syncthing folder as plain files.
        minSdk = 30
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // The desktop's editor font (IBM Plex Mono, OFL) from the repo's fonts/,
    // so both apps ship the same files.
    sourceSets {
        getByName("main") { assets.directories.add("../../fonts") }
    }

    buildFeatures {
        compose = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(composeBom)
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    testImplementation("junit:junit:4.13.2")
    // On the phone: drives the app from inside its own process (bin/device-test).
    androidTestImplementation(composeBom)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test:runner:1.7.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    // A real org.json for the shared test cases (Android's own is a stub in unit tests).
    testImplementation("org.json:json:20250107")
}
