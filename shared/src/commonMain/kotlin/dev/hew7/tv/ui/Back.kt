package dev.hew7.tv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue

/**
 * Hew7 TV's own Back handling, the same on every system: the remote's Back on a TV, Esc on a PC.
 * As with Android's own, the most recently added handler that is enabled gets the press.
 */
object BackPresses {
    private class Entry(var enabled: Boolean, var onBack: () -> Unit)

    private val entries = ArrayList<Entry>()

    /** Bumped when handlers come, go or change, so the platform can tell whether Back is wanted. */
    var version by mutableIntStateOf(0)
        private set

    /** True when some screen wants Back now. */
    val wanted: Boolean get() = entries.any { it.enabled }

    /** Gives Back to the newest enabled handler; false when none wants it. */
    fun press(): Boolean {
        val top = entries.lastOrNull { it.enabled } ?: return false
        top.onBack()
        return true
    }

    @Composable
    internal fun Register(enabled: Boolean, onBack: () -> Unit) {
        val current by rememberUpdatedState(onBack)
        val entry = remember { Entry(enabled) { current() } }
        SideEffect {
            if (entry.enabled != enabled) {
                entry.enabled = enabled
                version++
            }
        }
        DisposableEffect(entry) {
            entries += entry
            version++
            onDispose {
                entries -= entry
                version++
            }
        }
    }
}

/** Handles Back while [enabled]; the newest enabled one wins (see [BackPresses]). */
@Composable
fun BackHandler(enabled: Boolean = true, onBack: () -> Unit) = BackPresses.Register(enabled, onBack)
