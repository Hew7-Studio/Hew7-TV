import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

// Hew7 TV for Windows: the shared screens in a desktop window. Windows does its own storage, secret
// sealing (DPAPI) and video here; everything else comes from :shared.
val appVersion = "2.0.0"
// Windows only installs an MSI over the one in place when its version is higher, so each build gets its
// own: the app's major.minor and, third, the number of commits (which only grows). 2.0.0 at commit 96
// is MSI 2.0.96; 2.1.0 later is 2.1.<count>, higher again. Without git it falls back to the app's own.
val msiVersion: String = run {
    val (major, minor, patch) = appVersion.split(".")
    // + 203: the commits before the history was restarted under GPL-3.0 on 2026-12-13, so versions keep growing.
    val commits = runCatching {
        providers.exec { commandLine("git", "rev-list", "--count", "HEAD") }.standardOutput.asText.get().trim().toInt() + 203
    }.getOrNull()?.takeIf { it in 1..65535 }
    "$major.$minor.${commits ?: patch}"
}
// Development builds (./gradlew :desktop:run -Phew7tv.dev=true) get test shortcuts and their own data
// folder; anything else, the installer included, is a release build without them.
val devBuild = providers.gradleProperty("hew7tv.dev").orNull == "true"

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(17)
}

dependencies {
    implementation(project(":shared"))
    implementation(libs.compose.desktop.windows)
    // Dispatchers.Main for the view models, on the window's thread.
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.androidx.sqlite.bundled)
    implementation(libs.jna.platform)
    // Video: FFmpeg (LGPL build) through JavaCV. Only the FFmpeg part is used, so JavaCV's other
    // native libraries (OpenCV, camera drivers and so on) are left out.
    implementation(libs.javacv) {
        listOf("opencv", "openblas", "flycapture", "libdc1394", "libfreenect", "libfreenect2", "librealsense",
            "librealsense2", "videoinput", "artoolkitplus", "leptonica", "tesseract", "flandmark").forEach {
            exclude(group = "org.bytedeco", module = it)
        }
    }
    implementation(libs.ffmpeg)
    implementation(variantOf(libs.ffmpeg) { classifier("windows-x86_64") })
    implementation(variantOf(libs.javacpp) { classifier("windows-x86_64") })
    testImplementation(kotlin("test"))
}

// Playback checks: -Phew7tv.testMedia=http://127.0.0.1:<port> (local test streams) or
// -Phew7tv.testStreams=<link>,<link> (public test streams). Portal check: -Phew7tv.testPortal="<address> <MAC>"
// of a local test portal.
tasks.test {
    systemProperty("hew7tv.mpvDir", project.file("packaging/mpv").absolutePath)
    listOf("testMedia", "testStreams", "testSeconds", "testEngine", "testLog", "testPortal").forEach { name ->
        providers.gradleProperty("hew7tv.$name").orNull?.let { systemProperty("hew7tv.$name", it) }
    }
    testLogging { showStandardStreams = true }
}

// The fonts and time zone table the Android app bundles, so both apps look and behave the same.
val sharedResources = tasks.register<Sync>("sharedResources") {
    from(rootProject.file("app/src/main/res/font")) { into("fonts") }
    from(rootProject.file("app/src/main/assets/timezones.tsv"))
    into(layout.buildDirectory.dir("generated/sharedResources"))
}

// The version, as a constant the app reads (like Android's BuildConfig).
val buildInfo = tasks.register("buildInfo") {
    val out = layout.buildDirectory.dir("generated/buildInfo")
    val version = appVersion
    val dev = devBuild
    inputs.property("version", version)
    inputs.property("dev", dev)
    outputs.dir(out)
    doLast {
        val file = out.get().file("dev/hew7/tv/desktop/BuildInfo.kt").asFile
        file.parentFile.mkdirs()
        file.writeText("package dev.hew7.tv.desktop\n\ninternal object BuildInfo {\n    const val VERSION = \"$version\"\n    const val DEBUG = $dev\n}\n")
    }
}

sourceSets.main {
    resources.srcDir(sharedResources)
    kotlin.srcDir(buildInfo)
}

// Installed beside the app (in its "licences" folder): Hew7 TV's licence, additional terms and notice, and the
// third-party notices, including FFmpeg's LGPL.
val packagingResources = tasks.register<Sync>("packagingResources") {
    into(layout.buildDirectory.dir("packagingResources"))
    into("common/licences") {
        from("packaging/licences")
        from(rootProject.file("LICENSE"), rootProject.file("ADDITIONAL-TERMS.md"), rootProject.file("NOTICE"))
    }
    // libmpv and its libraries, built by third_party/mpv (not kept in git).
    into("windows/mpv") { from("packaging/mpv") }
}

tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(packagingResources) }

// Development runs load libmpv from where the build put it. Only the run task: the installed app has
// its own copy, and must never carry a path from the computer it was built on.
tasks.matching { it.name == "run" }.configureEach {
    (this as JavaExec).systemProperty("hew7tv.mpvDir", project.file("packaging/mpv").absolutePath)
}

compose.desktop {
    application {
        mainClass = "dev.hew7.tv.desktop.MainKt"
        // Test sources for development runs only: -Phew7tv.testPlaylist=<link> or
        // -Phew7tv.testXtream="<server> <username> <password>" of a local test server.
        if (devBuild) listOf("testPlaylist", "testXtream").forEach { name ->
            providers.gradleProperty("hew7tv.$name").orNull?.let { jvmArgs("-Dhew7tv.$name=$it") }
        }
        nativeDistributions {
            targetFormats(TargetFormat.Msi)
            packageName = "Hew7 TV"
            packageVersion = appVersion
            vendor = "Hew7 Studio"
            description = "Hew7 TV, an IPTV player"
            copyright = "© 2026 Hew7 Studio. GPL-3.0-only with additional terms"
            licenseFile.set(rootProject.file("LICENSE"))
            appResourcesRootDir.set(layout.buildDirectory.dir("packagingResources"))
            // Only the Java modules the app uses, so the bundled runtime stays small.
            modules("java.sql", "jdk.unsupported")
            windows {
                iconFile.set(project.file("packaging/hew7tv.ico"))
                // Installs for the current user only: no administrator rights needed or asked for.
                perUserInstall = true
                menu = true
                menuGroup = "Hew7 TV"
                shortcut = true
                // Fixed for good, so new versions replace the old one instead of installing beside it.
                upgradeUuid = "6c1f0a52-5f39-4c3e-9a49-2f6a8e1d7b30"
                msiPackageVersion = msiVersion
            }
        }
        buildTypes.release.proguard {
            // Not shrunk: size matters little on a PC, and the shared code then needs no keep rules.
            isEnabled.set(false)
        }
    }
}
