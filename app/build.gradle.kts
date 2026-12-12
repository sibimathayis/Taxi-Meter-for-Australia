import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "au.taximeter.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "au.taximeter.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Free Transport for NSW Open Data API key for automatic tolls. Set tfnswApiKey in
        // local.properties (not committed) or as the TFNSW_API_KEY environment variable. Without
        // it the app still builds, and tolls are added by hand.
        buildConfigField("String", "TFNSW_API_KEY", "\"${tfnswApiKey()}\"")

        // Short commit shown next to the version on the meter screen. Empty outside a git checkout.
        buildConfigField("String", "GIT_COMMIT", "\"${gitCommit()}\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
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
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":fare-engine"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    // OpenStreetMap map of each trip's route (KAN-35). No API key needed.
    implementation(libs.osmdroid)

    testImplementation(libs.junit)

    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.ui.test.junit4)

    debugImplementation(libs.androidx.ui.tooling)
    debugImplementation(libs.androidx.ui.test.manifest)
}

fun tfnswApiKey(): String {
    val local = Properties()
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { local.load(it) }
    val key = local.getProperty("tfnswApiKey") ?: System.getenv("TFNSW_API_KEY") ?: ""
    return key.replace("\\", "").replace("\"", "")
}

fun gitCommit(): String = try {
    providers.exec {
        commandLine("git", "rev-parse", "--short=7", "HEAD")
        isIgnoreExitValue = true
    }.standardOutput.asText.get().trim().filter { it.isLetterOrDigit() }
} catch (e: Exception) {
    ""
}
