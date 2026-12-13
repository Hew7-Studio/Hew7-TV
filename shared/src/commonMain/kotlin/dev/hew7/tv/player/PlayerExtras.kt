package dev.hew7.tv.player

import dev.hew7.tv.i18n.tr
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.delay

/*
 * The player's extra choices, the same on every system: playback speed for films and episodes, a
 * sleep timer, and (where the player can) moving the sound or the subtitles earlier or later. All of
 * them last only while the player is open.
 */

/** Playback speeds offered for films and episodes (live TV always plays at its own pace). */
enum class PlaySpeed(private val labelEn: String, val rate: Float) {
    S050("0.5×", 0.5f), S075("0.75×", 0.75f), NORMAL("Normal", 1f), S125("1.25×", 1.25f), S150("1.5×", 1.5f), S200("2×", 2f),;

    val label: String get() = tr(labelEn)
}

/** The sleep timer: how long until the player stops by itself. */
enum class SleepTimer(private val labelEn: String, val minutes: Int) {
    OFF("Off", 0), M15("15 minutes", 15), M30("30 minutes", 30), M45("45 minutes", 45), M60("1 hour", 60), M90("1½ hours", 90), M120("2 hours", 120),;

    val label: String get() = tr(labelEn)
}

/** How far the sound or subtitles are moved: earlier (−) or later (+). */
enum class AvDelay(private val labelEn: String, val ms: Long) {
    E2000("2 s earlier", -2000), E1000("1 s earlier", -1000), E500("0.5 s earlier", -500), E250("0.25 s earlier", -250),
    NONE("In sync", 0),
    L250("0.25 s later", 250), L500("0.5 s later", 500), L1000("1 s later", 1000), L2000("2 s later", 2000),;

    val label: String get() = tr(labelEn)

    /** As Audio Sync: how far ahead of the sound the picture is drawn (sound later = picture ahead), in µs. */
    val pictureLeadUs: Long get() = ms * 1000

    /** As Subtitle Sync: how far ahead of the sound subtitles are drawn (subtitles later = behind), in µs. */
    val subtitleLeadUs: Long get() = -ms * 1000
}

/**
 * Runs the sleep timer: [onSleep] once [timer] has run out. Choosing another time starts it again;
 * Off stops it. It counts only while the player is open.
 */
@Composable
fun SleepTimerEffect(timer: SleepTimer, onSleep: () -> Unit) {
    val sleep = rememberUpdatedState(onSleep)
    LaunchedEffect(timer) {
        if (timer.minutes <= 0) return@LaunchedEffect
        delay(timer.minutes * 60_000L)
        sleep.value()
    }
}
