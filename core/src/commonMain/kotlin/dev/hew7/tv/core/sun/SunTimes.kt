package dev.hew7.tv.core.sun

import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/** A place on Earth, in degrees (north and east positive). */
data class Place(val latitude: Double, val longitude: Double)

/** What the sun does on one day at one place. */
sealed interface SunDay {
    /** Sunrise and sunset, in milliseconds since 1970 (UTC). */
    data class Times(val sunrise: Long, val sunset: Long) : SunDay
    /** The sun doesn't set (summer near the poles). */
    data object AlwaysUp : SunDay
    /** The sun doesn't rise (winter near the poles). */
    data object AlwaysDown : SunDay
}

/**
 * Sunrise and sunset worked out on the TV, with no location permission and nothing sent anywhere:
 * the "sunrise equation" (as on Wikipedia, after NOAA), good to a minute or two, which is far finer
 * than the time zone's city stands in for the viewer's own place.
 */
object SunTimes {

    /** The sun on [epochDay] (days since 1970-01-01, UTC) at [place]. */
    fun of(place: Place, epochDay: Long): SunDay {
        val julianDate = epochDay + 2_440_587.5
        val n = ceil(julianDate - 2_451_545.0 + 0.0008)
        val meanSolarNoon = n - place.longitude / 360.0
        val anomaly = norm(357.5291 + 0.98560028 * meanSolarNoon)
        val m = rad(anomaly)
        val centre = 1.9148 * sin(m) + 0.0200 * sin(2 * m) + 0.0003 * sin(3 * m)
        val lambda = rad(norm(anomaly + centre + 180.0 + 102.9372))
        val transit = 2_451_545.0 + meanSolarNoon + 0.0053 * sin(m) - 0.0069 * sin(2 * lambda)
        val declination = asin(sin(lambda) * sin(rad(23.4397)))
        val phi = rad(place.latitude)
        val cosHourAngle = (sin(rad(-0.833)) - sin(phi) * sin(declination)) / (cos(phi) * cos(declination))
        if (cosHourAngle > 1) return SunDay.AlwaysDown
        if (cosHourAngle < -1) return SunDay.AlwaysUp
        val half = deg(acos(cosHourAngle)) / 360.0
        return SunDay.Times(toMillis(transit - half), toMillis(transit + half))
    }

    /** True when it's night at [place] at [now] (milliseconds since 1970, UTC). */
    fun isNight(place: Place, now: Long): Boolean = when (val d = of(place, floor(now / 86_400_000.0).toLong())) {
        SunDay.AlwaysUp -> false
        SunDay.AlwaysDown -> true
        // Today's (UTC) times are close enough to the local day's for a light/dark switch.
        is SunDay.Times -> now < d.sunrise || now >= d.sunset
    }

    private fun toMillis(julian: Double): Long = ((julian - 2_440_587.5) * 86_400_000.0).toLong()
    private fun norm(degrees: Double) = ((degrees % 360.0) + 360.0) % 360.0
    private fun rad(d: Double) = d * PI / 180.0
    private fun deg(r: Double) = r * 180.0 / PI
}

/**
 * Where a time zone is: its main city, from the tz database's own table (bundled with the app). A
 * zone that isn't in the table (an old name, or one merged into another) falls back to its country,
 * then to a place on the zone's own meridian.
 */
class ZonePlaces(private val zones: List<Entry>) {
    class Entry(val countries: List<String>, val place: Place, val zoneId: String)

    fun find(zoneId: String, country: String?, utcOffsetMinutes: Int): Place =
        zones.firstOrNull { it.zoneId == zoneId }?.place
            ?: country?.let { c -> zones.firstOrNull { c.uppercase() in it.countries }?.place }
            ?: Place(FALLBACK_LATITUDE, utcOffsetMinutes / 4.0)

    companion object {
        /** A middle latitude, for a zone known only by its offset. */
        private const val FALLBACK_LATITUDE = 40.0

        /** Reads the bundled table: countries, latitude, longitude (as ±DDMM[SS] / ±DDDMM[SS]), zone id. */
        fun parse(text: String): ZonePlaces = ZonePlaces(
            text.lineSequence().filter { it.isNotBlank() && !it.startsWith("#") }.mapNotNull { line ->
                val cols = line.split('\t')
                if (cols.size < 4) return@mapNotNull null
                val lat = angle(cols[1], 2) ?: return@mapNotNull null
                val lon = angle(cols[2], 3) ?: return@mapNotNull null
                Entry(cols[0].split(','), Place(lat, lon), cols[3])
            }.toList(),
        )

        /** "+513030" (2 degree digits) or "-0000731" (3) → degrees. */
        internal fun angle(s: String, degreeDigits: Int): Double? {
            if (s.length < 1 + degreeDigits + 2 || s[0] !in "+-" || !s.drop(1).all(Char::isDigit)) return null
            val digits = s.drop(1)
            val d = digits.take(degreeDigits).toInt()
            val m = digits.drop(degreeDigits).take(2).toInt()
            val sec = digits.drop(degreeDigits + 2).take(2).toIntOrNull() ?: 0
            val value = d + m / 60.0 + sec / 3600.0
            return if (s[0] == '-') -value else value
        }
    }
}
