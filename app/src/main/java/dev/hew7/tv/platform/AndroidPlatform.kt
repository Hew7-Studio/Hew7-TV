package dev.hew7.tv.platform

import android.content.Context
import android.util.Log
import dev.hew7.tv.BuildConfig
import dev.hew7.tv.data.ProviderRepository

/** The repository with Android's database, settings and Keystore; the first call also sets [AppInfo]. */
fun ProviderRepository.Companion.get(context: Context): ProviderRepository {
    ProviderRepository.existing?.let { return it }
    AppInfo.versionName = BuildConfig.VERSION_NAME
    AppInfo.debug = BuildConfig.DEBUG
    AppInfo.logger = { tag, message -> Log.d(tag, message) }
    val app = context.applicationContext
    // Picked playlists' copies live in the app's private storage (never backed up, gone on uninstall).
    return ProviderRepository.start(Platform(AndroidSqlFiles(app), AndroidPrefsFiles(app), AndroidKeystoreSealer(), FolderFiles(java.io.File(app.filesDir, "files").toPath())))
}
