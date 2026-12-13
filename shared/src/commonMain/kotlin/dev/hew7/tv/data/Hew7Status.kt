package dev.hew7.tv.data

/** The Hew7 launcher's look (light or dark, and its font), as it shares it on a TV. */
data class Hew7Look(val dark: Boolean, val font: String)

/** Whether the Hew7 launcher is there to follow. Only Android TVs have it; elsewhere it's [Unavailable]. */
sealed interface Hew7Status {
    data class Ok(val appearance: Hew7Look) : Hew7Status
    /** Hew7 isn't installed (or can't be, on this system), or is too old to share its look. */
    data object Unavailable : Hew7Status
    /** Something claims to be Hew7 but isn't signed by Hew7: ignored. */
    data object NotTrusted : Hew7Status
}
