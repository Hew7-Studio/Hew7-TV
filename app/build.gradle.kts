import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// The release key and its passwords stay OUTSIDE this folder (which syncs to Google Drive) and out
// of git. Point to them from your personal ~/.gradle/gradle.properties:
//   hew7.keystoreProperties=C:/Users/<you>/hew7-keys/keystore.properties
// Hew7 TV is signed with the same key as Hew7, so only the two of them can share settings.
// Numbered as the Windows app is: major.minor and, third, the number of commits (which only grows), so
// the phone/TV app and the PC app of one build share a version (2.0.170). Without git, the app's own.
val appVersion: String = run {
    // + 203: the commits before the history was restarted under GPL-3.0 on 2026-12-13, so versions keep growing.
    val commits = runCatching {
        providers.exec { commandLine("git", "rev-list", "--count", "HEAD") }.standardOutput.asText.get().trim().toInt() + 203
    }.getOrNull()?.takeIf { it in 1..65535 }
    "2.0.${commits ?: 0}"
}

val keystoreProps = Properties().apply {
    val path = providers.gradleProperty("hew7.keystoreProperties").orNull
    val f = path?.let { File(it) }
    if (f != null && f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "dev.hew7.tv"
    compileSdk = 37

    defaultConfig {
        applicationId = "dev.hew7.tv"
        minSdk = 26
        targetSdk = 36
        versionCode = 5
        versionName = appVersion
        // The format test (src/androidTest) plays test media through the app's own player on a device.
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (keystoreProps.isNotEmpty()) {
            create("upload") {
                storeFile = File(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Without keystore.properties the release is signed with the debug key: fine on your own
            // TV for testing, refused by Google Play.
            signingConfig = signingConfigs.findByName("upload") ?: signingConfigs.getByName("debug")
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

dependencies {
    constraints {
        // Media3 brings an older Guava with a known flaw (GHSA-xxph-c9ww-hj94); the fixed one is used instead.
        implementation("com.google.guava:guava:33.7.2-android")
    }
    implementation(project(":core"))
    implementation(project(":shared"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    // (Google's TV components replaced by Hew7 TV's own in ui/Surfaces.kt, so screens can run on other systems.)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.exoplayer.dash)
    implementation(libs.media3.decoder)
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.media3.ui.compose)
    implementation(libs.media3.session)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)

    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
