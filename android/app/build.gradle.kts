plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Hand-over build: -PopencaptureHandOverFrom=<previous application ID> builds
// this source under that ID, one build number below the normal build, as the
// last update of the previous app. It installs the app below and then offers
// to remove itself. See README.md, "Moving testers to a new application ID".
val newApplicationId = "io.github.aron7awol.opencapture"
val handOverFrom = providers.gradleProperty("opencaptureHandOverFrom").orNull?.trim().orEmpty()
require(handOverFrom != newApplicationId) { "opencaptureHandOverFrom must be the previous application ID" }
val buildNumber = 42

android {
    namespace = "io.github.aron7awol.opencapture"
    compileSdk = 36
    defaultConfig {
        applicationId = if (handOverFrom.isEmpty()) newApplicationId else handOverFrom
        minSdk = 28
        targetSdk = 36
        versionCode = if (handOverFrom.isEmpty()) buildNumber else buildNumber - 1
        versionName = "0.4.33"
        buildConfigField("String", "SUCCESSOR_PACKAGE", if (handOverFrom.isEmpty()) "\"\"" else "\"$newApplicationId\"")
    }
    if (handOverFrom.isNotEmpty()) {
        // Only this build may ask Android whether the new app is installed
        // and start its own removal.
        sourceSets {
            getByName("debug") { manifest.srcFile("src/handover/AndroidManifest.xml") }
            getByName("release") { manifest.srcFile("src/handover/AndroidManifest.xml") }
        }
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    testImplementation("junit:junit:4.13.2")
}
