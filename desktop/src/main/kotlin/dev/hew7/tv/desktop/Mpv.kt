package dev.hew7.tv.desktop

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import java.io.File

/**
 * The few libmpv calls Hew7 TV makes (libmpv's C API, through JNA). libmpv-2.dll is Hew7 TV's own
 * LGPL build (see THIRD_PARTY.txt), shipped in the app's "mpv" folder and loaded only from there.
 */
internal interface MpvLib : Library {
    fun mpv_create(): Pointer?
    fun mpv_initialize(ctx: Pointer): Int
    fun mpv_set_option_string(ctx: Pointer, name: String, value: String): Int
    fun mpv_set_property_string(ctx: Pointer, name: String, value: String): Int
    fun mpv_get_property_string(ctx: Pointer, name: String): Pointer?
    fun mpv_command(ctx: Pointer, args: Array<String?>): Int
    fun mpv_wait_event(ctx: Pointer, timeout: Double): Pointer
    fun mpv_wakeup(ctx: Pointer)
    fun mpv_terminate_destroy(ctx: Pointer)
    fun mpv_free(data: Pointer)
}

internal object Mpv {
    /** libmpv, or null when it isn't there (the FFmpeg player is used instead). */
    val lib: MpvLib? by lazy {
        runCatching {
            val dir = folder() ?: return@runCatching null
            // Only this folder: never a libmpv found on the PATH or in the working directory.
            System.setProperty("jna.library.path", dir.absolutePath)
            Native.load(File(dir, "libmpv-2.dll").absolutePath, MpvLib::class.java)
        }.getOrNull()
    }

    /** The installed app's mpv folder; in development, the one given by the build. */
    private fun folder(): File? {
        val packaged = System.getProperty("compose.application.resources.dir")?.let { File(it, "mpv") }
        val dev = System.getProperty("hew7tv.mpvDir")?.let(::File)
        return listOfNotNull(packaged, dev).firstOrNull { File(it, "libmpv-2.dll").isFile }
    }

    // mpv_event_id values used here.
    const val EVENT_NONE = 0
    const val EVENT_SHUTDOWN = 1
    const val EVENT_END_FILE = 7
    const val EVENT_FILE_LOADED = 8
    const val EVENT_VIDEO_RECONFIG = 17
    const val EVENT_PLAYBACK_RESTART = 21

    // mpv_end_file_reason
    const val END_EOF = 0
    const val END_ERROR = 4
}
