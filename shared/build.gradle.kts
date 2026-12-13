import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.kotlin.compose)
}

// The screens, view models and app logic shared by the Android TV app and the desktop app. Both are
// JVM systems, so this code may use Java's standard library and OkHttp. Anything a system does its own
// way (video player, storage, encryption) comes in through dev.hew7.tv.platform.
kotlin {
    androidLibrary {
        namespace = "dev.hew7.tv.shared"
        compileSdk = 37
        minSdk = 26
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }
    jvm("desktop") {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":core"))
            api(libs.compose.mp.runtime)
            api(libs.compose.mp.foundation)
            api(libs.compose.mp.ui)
            api(libs.androidx.lifecycle.viewmodel)
            api(libs.kotlinx.coroutines.core)
            api(libs.kotlinx.serialization.json)
            api(libs.okhttp)
            api(libs.coil.compose)
            api(libs.coil.network.okhttp)
        }
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(17)
}
