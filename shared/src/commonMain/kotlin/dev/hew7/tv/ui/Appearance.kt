package dev.hew7.tv.ui

import dev.hew7.tv.i18n.tr
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontFamily
import dev.hew7.tv.core.sun.Place
import dev.hew7.tv.core.sun.SunDay
import dev.hew7.tv.core.sun.SunTimes
import dev.hew7.tv.core.sun.ZonePlaces
import dev.hew7.tv.data.Hew7Status

/** Theme choices in Settings. */
enum class ThemeChoice(private val labelEn: String) { AUTO("Automatic"), LIGHT("Light"), DARK("Dark"), HEW7("Match Hew7");

    val label: String get() = tr(labelEn)
}

/**
 * The look currently in use. The font always follows Hew7 when Hew7 is there (it's the TV-wide
 * choice); the theme follows Hew7 only when the viewer picks "Match Hew7".
 */
object Appearance {
    // Declared first: the properties below use them while the object is being created.
    private const val DEFAULT_FONT = "MANROPE"
    private val cache = HashMap<String, FontFamily>()

    /** What Hew7 said last time it was asked (null: not asked yet). */
    var hew7 by mutableStateOf<Hew7Status?>(null)
        private set

    var fontFamily by mutableStateOf<FontFamily>(FontFamily.Default) // the real one once [fonts] is set
        private set

    /** The fonts offered in Settings when there's no Hew7 to follow: the same set Hew7 offers. */
    val FONTS = listOf("MANROPE", "INTER", "POPPINS", "NUNITO", "OUTFIT", "QUICKSAND", "LEXEND", "DM_SANS", "SYSTEM")

    fun fontLabel(name: String) = when (name) {
        "DM_SANS" -> "DM Sans"
        "SYSTEM" -> tr("System")
        else -> name.lowercase().replaceFirstChar { it.uppercase() }
    }

    /** The font chosen in Settings (null: Manrope); Hew7's font wins while Hew7 is there. */
    var chosenFont: String? = null
        set(value) {
            field = value?.takeIf { it in FONTS }
            fontFamily = family((hew7 as? Hew7Status.Ok)?.appearance?.font ?: field ?: DEFAULT_FONT)
        }

    fun apply(choice: ThemeChoice, link: Hew7Status) {
        hew7 = link
        val shared = (link as? Hew7Status.Ok)?.appearance
        Tokens.dark = when (choice) {
            // Without Hew7 (removed since it was chosen), Match Hew7 behaves like Automatic.
            ThemeChoice.HEW7 -> shared?.dark ?: isNight()
            ThemeChoice.AUTO -> isNight()
            ThemeChoice.LIGHT -> false
            ThemeChoice.DARK -> true
        }
        fontFamily = family(shared?.font ?: chosenFont ?: DEFAULT_FONT)
    }

    /**
     * Where the TV is, roughly, for Automatic: the main city of its time zone (the TV's own setting),
     * from the tz database's table bundled with the app. No location permission, nothing looked up.
     */
    var place: Place? = null
        private set

    /** [table] is the bundled timezones.tsv; [country] the time zone's country code, when the system knows it. */
    fun locate(table: String, country: String?) {
        place = runCatching {
            val zone = java.util.TimeZone.getDefault()
            ZonePlaces.parse(table).find(zone.id, country, zone.getOffset(System.currentTimeMillis()) / 60_000)
        }.getOrNull()
    }

    /** True between sunset and sunrise where the TV is (false if that isn't known). */
    fun isNight(now: Long = System.currentTimeMillis()): Boolean = place?.let { SunTimes.isNight(it, now) } ?: false

    /** Today's sunrise and sunset where the TV is, for Settings; null when unknown. */
    fun today(): SunDay? = place?.let { SunTimes.of(it, System.currentTimeMillis() / 86_400_000) }

    /**
     * Turns one of Hew7's font names into the bundled font files; each system's app sets it before
     * the first screen (the default is the system font).
     */
    var fonts: (String) -> FontFamily = { FontFamily.Default }
        set(value) {
            field = value
            cache.clear()
            fontFamily = family((hew7 as? Hew7Status.Ok)?.appearance?.font ?: chosenFont ?: DEFAULT_FONT)
        }

    /** Hew7's font names, mapped to the same bundled font files Hew7 uses. */
    fun family(name: String): FontFamily = cache.getOrPut(name) { fonts(name) }
}
