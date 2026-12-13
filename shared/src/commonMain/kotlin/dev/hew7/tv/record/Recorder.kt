package dev.hew7.tv.record

import dev.hew7.tv.data.LiveChannel

/**
 * Recording live TV to files on this device. Only systems that can record set [Recordings.recorder]
 * (the PC); everywhere else it's null and no screen offers recording.
 */
interface Recorder {
    /** Every recording: scheduled, under way, finished or failed, newest first. Screens redraw when it changes. */
    val items: List<Recording>

    /** Starts recording [channel] now, until [stopAt] (seconds since 1970). False if it can't (too many, no space). */
    fun recordNow(channel: LiveChannel, title: String?, stopAt: Long): Boolean

    /** Records [channel] from [start] to [stop] (seconds since 1970, exactly; a start already past records from now). */
    fun schedule(channel: LiveChannel, title: String, start: Long, stop: Long): Boolean

    /** Moves the end of a recording under way to [stop]. */
    fun extend(id: String, stop: Long): Boolean

    /** Ends a recording under way early (what's recorded so far is kept). */
    fun stop(id: String)

    /** Cancels a scheduled recording, or deletes a finished one and its file. */
    fun delete(id: String)

    /** Saves a film or episode to this device to watch without the provider; false if it can't. */
    fun download(item: dev.hew7.tv.player.PlayItem): Boolean = false

    /** Where recordings are saved, as the viewer would find it. */
    val folderName: String

    /** Whether [openFolder] can show the folder (a PC can; a TV has no file manager to show it in). */
    val canOpenFolder: Boolean get() = false

    /** Shows that folder in the system's file manager, where there is one. */
    fun openFolder() {}
}

/** One recording. Times are seconds since 1970. */
data class Recording(
    val id: String,
    val channelId: String,
    val channelName: String,
    val title: String,
    val start: Long,
    val stop: Long,
    val state: State,
    /** Size of the file so far, in bytes. */
    val bytes: Long = 0,
    /** A film or episode saved to this device ([channelId] is then its play key); not a recording. */
    val download: Boolean = false,
    /** A download's full size when the provider says it, for its progress; 0 when unknown. */
    val total: Long = 0,
) {
    enum class State { SCHEDULED, RECORDING, DONE, FAILED }

    val canPlay get() = state == State.DONE && bytes > 0
}

object Recordings {
    /** The download of a film or episode ([key]: its play key) that's waiting, under way or done, if any. */
    fun downloadOf(key: String): Recording? = recorder?.items?.firstOrNull { it.download && it.channelId == key && it.state != Recording.State.FAILED }

    /** This system's recorder, or null when it can't record. */
    var recorder: Recorder? = null

    /** True while a private provider is in use: recording and downloads aren't offered then, so nothing private shows in the list or the folder. */
    @Volatile var paused = false

    /** The recorder the screens offer: none while [paused]. */
    val offered: Recorder? get() = if (paused) null else recorder

    /** The recording of [channelId] under way, if any. */
    fun recordingOf(channelId: String): Recording? =
        recorder?.items?.firstOrNull { it.channelId == channelId && it.state == Recording.State.RECORDING }

    /** A scheduled or running recording that covers the programme at [start] on [channelId]. */
    fun scheduledFor(channelId: String, start: Long): Recording? = recorder?.items?.firstOrNull {
        it.channelId == channelId && (it.state == Recording.State.SCHEDULED || it.state == Recording.State.RECORDING) &&
            start >= it.start - 60 && start < it.stop
    }
}
