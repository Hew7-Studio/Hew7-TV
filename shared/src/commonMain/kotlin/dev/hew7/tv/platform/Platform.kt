package dev.hew7.tv.platform

/** What each system gives the shared app: its database files, settings, secret sealing and own files. */
class Platform(val sql: SqlFiles, val prefs: PrefsFiles, val sealer: Sealer, val files: LocalFiles)

/** Facts about this build, set once by each system's app as it starts. */
object AppInfo {
    /** Shown to providers in the User-Agent, e.g. "1.0.0". */
    @Volatile var versionName: String = "dev"
    /** Development build: a few test-only features, and [log] writes. Never true in a release. */
    @Volatile var debug: Boolean = false
    /** Where debug messages go (Android's log on a TV); nothing is ever logged in a release. */
    @Volatile var logger: (tag: String, message: String) -> Unit = { _, _ -> }

    fun log(tag: String, message: String) { if (debug) logger(tag, message) }
}
