package dev.hew7.tv.player

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommands
import coil3.ImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import dev.hew7.tv.ui.Tokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/**
 * What's on, as other apps may see it (a launcher's "Playing on Hew7 TV", the system's media controls).
 * Only a title, a line under it and a picture: never an address, a list or history.
 */
class NowPlaying(
    val title: String, val subtitle: String?, val art: String?, val live: Boolean,
    /** Whose initials make the picture when there's no [art] or it won't load, as the app's own tiles do. */
    val tileName: String = title,
)

/**
 * Publishes [player] as an Android media session while the app is in sight. Leaving the app ends it,
 * so a play key pressed on the home screen can't start sound behind it. [info] null (adult, locked or
 * private viewing) publishes only the app's name.
 */
@OptIn(UnstableApi::class)
@Composable
fun NowPlayingSession(player: Player, info: NowPlaying?, images: ImageLoader) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val shown = remember(player) { Shown(player) }
    DisposableEffect(player, lifecycle) {
        var session: MediaSession? = null
        fun close() { session?.release(); session = null }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> if (session == null) session = runCatching { MediaSession.Builder(context, shown).setCallback(OnlyPlayPause).build() }.getOrNull()
                Lifecycle.Event.ON_STOP -> close()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); close() }
    }
    LaunchedEffect(shown, info?.title, info?.subtitle, info?.art, info?.tileName) {
        val base = MediaMetadata.Builder()
            .setTitle(info?.title ?: APP).setDisplayTitle(info?.title ?: APP)
            .setSubtitle(info?.subtitle).setArtist(info?.subtitle)
        shown.update(base.build(), info?.live ?: true)
        // The picture is loaded here and handed over as an image, so no address leaves the app.
        if (info == null) return@LaunchedEffect
        val art = info.art?.let { artwork(context, images, it) } ?: tile(info.tileName)
        shown.update(base.setArtworkData(art, MediaMetadata.PICTURE_TYPE_FRONT_COVER).build(), info.live)
    }
}

/** Adult, PIN-locked or private-space viewing may be under way: publish nothing about it. */
fun privateViewing(repo: dev.hew7.tv.data.ProviderRepository): Boolean =
    repo.adultUnlocked() || repo.openSpace != null || repo.unlocked || repo.lockUnlocked

private const val APP = "Hew7 TV"
private const val ART_PX = 256

/** The picture at [url], small (a launcher shrinks it anyway), as PNG bytes; null when it can't be had. */
private suspend fun artwork(context: android.content.Context, images: ImageLoader, url: String): ByteArray? = runCatching {
    val request = ImageRequest.Builder(context).data(url).size(ART_PX).allowHardware(false).build()
    val bitmap = (images.execute(request) as? SuccessResult)?.image?.toBitmap() ?: return null
    withContext(Dispatchers.Default) { png(bitmap) }
}.getOrNull()

/** Other apps may pause, play, stop and read what's on: never load, skip or seek. */
@OptIn(UnstableApi::class)
private object OnlyPlayPause : MediaSession.Callback {
    override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult =
        MediaSession.ConnectionResult.AcceptedResultBuilder(session)
            .setAvailablePlayerCommands(
                Player.Commands.Builder().addAll(
                    Player.COMMAND_PLAY_PAUSE, Player.COMMAND_STOP,
                    Player.COMMAND_GET_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_METADATA,
                ).build(),
            )
            .setAvailableSessionCommands(SessionCommands.EMPTY)
            .build()
}

/** The app's initials tile (its colours and letters for [name]), as PNG bytes. */
private suspend fun tile(name: String): ByteArray = withContext(Dispatchers.Default) {
    val (bg, fg) = Tokens.tint(name)
    val bitmap = Bitmap.createBitmap(ART_PX, ART_PX, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.drawColor(bg.toArgb())
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = fg.toArgb()
        textSize = ART_PX / 3.2f
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    canvas.drawText(Tokens.monogram(name), ART_PX / 2f, ART_PX / 2f - (paint.descent() + paint.ascent()) / 2, paint)
    png(bitmap)
}

private fun png(bitmap: Bitmap): ByteArray =
    ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()

/** [player] as the session sees it: our title and picture, and no length for live channels (no progress bar). */
@OptIn(UnstableApi::class)
private class Shown(player: Player) : ForwardingSimpleBasePlayer(player) {
    private var metadata: MediaMetadata = MediaMetadata.EMPTY
    private var live = true

    fun update(metadata: MediaMetadata, live: Boolean) {
        this.metadata = metadata
        this.live = live
        invalidateState()
    }

    override fun getState(): State {
        val state = super.getState()
        if (state.playlist.isEmpty()) return state
        return state.buildUpon().setPlaylist(state.playlist.map { item ->
            val withOurs = item.buildUpon().setMediaMetadata(metadata)
            runCatching { (if (live) withOurs.setDurationUs(C.TIME_UNSET) else withOurs).build() }
                .getOrElse { item.buildUpon().setMediaMetadata(metadata).build() }
        }).build()
    }
}
