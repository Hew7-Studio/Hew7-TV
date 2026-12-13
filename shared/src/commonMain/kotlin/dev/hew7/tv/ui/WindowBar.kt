package dev.hew7.tv.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.hew7.tv.data.LiveChannel
import dev.hew7.tv.data.VodItem

/**
 * What a PC window's own bar (its search box) asks of the app. The app fills these in; a TV or phone
 * has no such bar, so there they're never used and nothing changes.
 */
object WindowBar {
    /** True on a PC whose window bar holds the search box: the app's own top bar then leaves its search button out. */
    var hasSearch by mutableStateOf(false)

    /** True once a provider is set up (there's something to search). */
    var ready by mutableStateOf(false)
        internal set

    /** Opens a film or series. */
    var open: (VodItem) -> Unit = {}
        internal set

    /** Plays [channels]`[index]`, as picking it on Home does (Live TV opened at its group behind it). */
    var watch: (List<LiveChannel>, Int) -> Unit = { _, _ -> }
        internal set

    /** What a private space's code or word typed in the search box does (as in the Search panel). */
    var code: (String) -> Unit = {}
        internal set
    var newSpace: () -> Unit = {}
        internal set
}
