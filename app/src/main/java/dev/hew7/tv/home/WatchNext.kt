package dev.hew7.tv.home

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.tv.TvContract
import dev.hew7.tv.MainActivity
import dev.hew7.tv.core.provider.ContentKind
import dev.hew7.tv.data.ProviderRepository

/**
 * Android TV's "Play Next" row on the home screen: the films and episodes being watched in Hew7 TV,
 * newest first, each opening its page in the app. Written when Hew7 TV leaves the screen; only
 * what the app itself would show (nothing hidden or behind the parental lock), posters only from
 * https addresses. A TV without the row (or a phone) simply has nothing written.
 */
object WatchNext {
    const val ACTION_OPEN = "dev.hew7.tv.OPEN_ITEM"
    const val EXTRA_KIND = "kind"
    const val EXTRA_ITEM = "item"
    private const val MOST = 10

    suspend fun publish(context: Context, repo: ProviderRepository) {
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)) return
        // Nothing from a private or locked provider: the row keeps what it showed before.
        if (repo.privateInUse || repo.isProviderLocked(repo.currentProfile())) return
        val progress = (repo.continueWatching(ContentKind.MOVIE) + repo.continueWatching(ContentKind.SERIES)).sortedByDescending { it.updatedAt }
        val rows = ArrayList<ContentValues>()
        val seen = HashSet<String>()
        for (p in progress) {
            if (rows.size >= MOST) break
            if (!seen.add(p.kind.name + ":" + p.itemId)) continue
            val item = repo.vodItem(p.kind, p.itemId) ?: continue
            if (!repo.isVisible(p.kind, item.groupId) || repo.settings.hasPin || repo.isAdultGroup(p.kind, item.groupId)) continue
            val open = Intent(context, MainActivity::class.java).setAction(ACTION_OPEN)
                .putExtra(EXTRA_KIND, p.kind.name).putExtra(EXTRA_ITEM, p.itemId)
            rows += ContentValues().apply {
                put(TvContract.WatchNextPrograms.COLUMN_TYPE,
                    if (p.kind == ContentKind.SERIES) TvContract.WatchNextPrograms.TYPE_TV_EPISODE else TvContract.WatchNextPrograms.TYPE_MOVIE)
                put(TvContract.WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE, TvContract.WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE)
                put(TvContract.WatchNextPrograms.COLUMN_TITLE, item.name.take(200))
                item.image?.takeIf { it.startsWith("https://") && it.length < 2000 }?.let { put(TvContract.WatchNextPrograms.COLUMN_POSTER_ART_URI, it) }
                put(TvContract.WatchNextPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS, p.positionMs.toInt())
                if (p.durationMs > 0) put(TvContract.WatchNextPrograms.COLUMN_DURATION_MILLIS, p.durationMs.toInt())
                put(TvContract.WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS, p.updatedAt)
                put(TvContract.WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID, p.key.take(200))
                put(TvContract.WatchNextPrograms.COLUMN_INTENT_URI, open.toUri(Intent.URI_INTENT_SCHEME))
            }
        }
        runCatching {
            val resolver = context.contentResolver
            // The provider only lets an app change its own rows: these are all Hew7 TV's.
            resolver.delete(TvContract.WatchNextPrograms.CONTENT_URI, null, null)
            rows.forEach { resolver.insert(TvContract.WatchNextPrograms.CONTENT_URI, it) }
        }
    }

    /** The film or series a Play Next card opens, checked: a known kind and a plain id; anything else is ignored. */
    fun opened(intent: Intent?): Pair<ContentKind, String>? {
        if (intent?.action != ACTION_OPEN) return null
        val kind = intent.getStringExtra(EXTRA_KIND)?.let { k -> ContentKind.entries.firstOrNull { it.name == k } } ?: return null
        if (kind == ContentKind.LIVE) return null
        val id = intent.getStringExtra(EXTRA_ITEM)?.takeIf { it.length in 1..100 && it.all { c -> c.isLetterOrDigit() || c in "-_.:" } } ?: return null
        return kind to id
    }
}
