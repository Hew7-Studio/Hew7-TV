package dev.hew7.tv.ui

/**
 * What the screens say about the device Hew7 TV runs on: a TV with a remote, or a PC with a keyboard.
 * Each system's app sets these once at start; the defaults are the TV's.
 */
/** A file the viewer picked: its name, and a way to read it (once). */
class PickedFile(val name: String, val open: () -> okio.Source)

object Device {
    /**
     * Opens the system's file picker for a playlist (.m3u); null when this system has none (many
     * TVs have no file browser), so the option isn't offered. Returns null when nothing was picked.
     */
    var pickPlaylistFile: (suspend () -> PickedFile?)? = null

    /** Saves a backup file where the viewer chooses (the system's Save window); false if not saved. Null: no way to. */
    var saveBackupFile: (suspend (name: String, data: ByteArray) -> Boolean)? = null

    /** Picks a backup file to restore (the system's Open window). Null: no way to. */
    var pickBackupFile: (suspend () -> PickedFile?)? = null

    /**
     * Asks the system's own voice input for a few words (the remote's or phone's microphone); null where
     * the system has none. Returns what was said, or null. Hew7 TV itself records and sends nothing.
     */
    var listen: (suspend () -> String?)? = null

    /** "TV" or "PC", as in "encrypted on this TV". */
    var noun = "TV"

    /** The system's name, as in "Off in Android's settings". */
    var system = "Android"

    /** True on a TV: the settings for a TV's sound and picture hardware exist only there. */
    var isTv = true

    /**
     * True where the system has its own Back (a TV remote, a phone): the app then shows no back button
     * of its own. A PC has none, so there the app adds one for the mouse.
     */
    var hasSystemBack = true

    /** Remote keys under this device's names, e.g. "Back" is "Esc" on a PC. */
    var keyNames: Map<String, String> = emptyMap()

    /** How a login is kept safe here, for Settings › About. */
    var loginProtection = "Your login is encrypted with this TV's secure key store and never leaves the TV, not even in backups."

    /** Which decoder is used and under what licence, for Settings › About. */
    var decoderNotice = "DTS and TrueHD sound the TV can't play is decoded with FFmpeg (ffmpeg.org), licensed under the LGPL 2.1; its source and licence are in the Hew7 TV project's third_party/ffmpeg folder."

    /**
     * Keeps the screen on and the device awake (true), or lets it sleep again (false): while a phone
     * fills in the setup form, a sleeping TV would drop off the network before the details arrive.
     */
    var stayAwake: (Boolean) -> Unit = {}

    /** Closes the app fully (Settings › Exit); null where the system closes it itself (a PC's window). */
    var exitApp: (() -> Unit)? = null

    /** [key] as this device's keyboard or remote names it. */
    fun key(key: String): String = keyNames[key] ?: key
}
