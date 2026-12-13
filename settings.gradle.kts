pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    // Only the repositories listed here may supply code; modules can't add their own.
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "Hew7TV"

// Shared, platform-neutral logic (providers, parsing, storage rules), written once for every TV system.
include(":core")
// The screens, view models and data layer, shared by the Android and desktop apps.
include(":shared")
// The Android TV and Google TV app: activity, Media3 player and Android-only security.
include(":app")
// The Windows app: window, player and Windows-only security.
include(":desktop")
