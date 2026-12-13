import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

kotlin {
    // The JVM target serves the Android app today and runs the tests on any computer.
    // Apple TV (tvOS) and web targets (Samsung Tizen, LG webOS) are added here when those apps start.
    jvm {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    sourceSets {
        commonMain.dependencies {
            // All multiplatform, so the same parsers run on every TV system.
            api(libs.okio)
            api(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.serialization.json.okio)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}

// Same bytecode level as the Android app, whichever JDK runs the build.
tasks.withType<JavaCompile>().configureEach {
    options.release.set(17)
}
