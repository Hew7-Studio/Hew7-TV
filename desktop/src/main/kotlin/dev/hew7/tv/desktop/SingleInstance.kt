package dev.hew7.tv.desktop

import com.sun.jna.Native
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.WString
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

/**
 * One Hew7 TV at a time. Two copies would share the same lists and settings files, and the second
 * one to start failed ("Failed to launch JVM") — easy to cause by clicking the icon again while the
 * first copy is still opening. Now the second copy brings the open window to the front and leaves.
 */
internal object SingleInstance {
    // Held for as long as the app runs; the lock goes with the process.
    private var lock: FileLock? = null

    /** True when this is the only Hew7 TV running (the lock is taken in [folder]). */
    fun claim(folder: Path): Boolean = runCatching {
        Files.createDirectories(folder)
        val channel = FileChannel.open(folder.resolve("running.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE)
        val taken = channel.tryLock()
        if (taken == null) channel.close() else lock = taken
        taken != null
    }.getOrDefault(true) // If the lock can't be made at all, start anyway rather than not at all.

    /** Brings the Hew7 TV that's already open to the front (restoring it if it was minimised). */
    fun showOther() {
        runCatching {
            val u = Native.load("user32", U32::class.java)
            val window = u.FindWindowW(null, WString("Hew7 TV")) ?: return
            if (u.IsIconic(window)) u.ShowWindow(window, SW_RESTORE)
            u.SetForegroundWindow(window)
        }
    }

    @Suppress("FunctionName")
    private interface U32 : StdCallLibrary {
        fun FindWindowW(className: WString?, windowName: WString): HWND?
        fun IsIconic(hwnd: HWND): Boolean
        fun ShowWindow(hwnd: HWND, cmd: Int): Boolean
        fun SetForegroundWindow(hwnd: HWND): Boolean
    }

    private const val SW_RESTORE = 9
}
