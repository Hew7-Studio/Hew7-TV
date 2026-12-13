package dev.hew7.tv.core.sun

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SunTimesTest {
    private val london = Place(51.5083, -0.1253)

    /** Minutes after midnight UTC on [epochDay]. */
    private fun minutes(millis: Long, epochDay: Long) = (millis - epochDay * 86_400_000) / 60_000

    @Test
    fun londonMidsummerAndMidwinter() {
        // 2024-06-21: sunrise 03:43, sunset 20:21 (UTC). 2024-12-21: 08:04 and 15:54.
        val june = 19_895L
        val summer = SunTimes.of(london, june) as SunDay.Times
        assertTrue(abs(minutes(summer.sunrise, june) - (3 * 60 + 43)) <= 4, "sunrise ${minutes(summer.sunrise, june)}")
        assertTrue(abs(minutes(summer.sunset, june) - (20 * 60 + 21)) <= 4, "sunset ${minutes(summer.sunset, june)}")
        val december = 20_078L
        val winter = SunTimes.of(london, december) as SunDay.Times
        assertTrue(abs(minutes(winter.sunrise, december) - (8 * 60 + 4)) <= 4)
        assertTrue(abs(minutes(winter.sunset, december) - (15 * 60 + 54)) <= 4)
    }

    @Test
    fun nightAndDay() {
        val june = 19_895L * 86_400_000
        assertTrue(SunTimes.isNight(london, june + 2 * 3_600_000))
        assertTrue(!SunTimes.isNight(london, june + 12 * 3_600_000))
        assertTrue(SunTimes.isNight(london, june + 22 * 3_600_000))
        // Tromsø in midsummer: no sunset.
        assertEquals(SunDay.AlwaysUp, SunTimes.of(Place(69.65, 18.96), 19_895L))
    }

    @Test
    fun zonesFromTheTable() {
        val table = ZonePlaces.parse("# c\nGB,GG\t+513030\t-0000731\tEurope/London\nIN\t+2232\t+08822\tAsia/Kolkata\n")
        val l = table.find("Europe/London", null, 0)
        assertTrue(abs(l.latitude - 51.508) < 0.01 && abs(l.longitude + 0.125) < 0.01)
        // An old name not in the table falls back to its country, then to the zone's meridian.
        assertEquals(table.find("Asia/Kolkata", null, 0), table.find("Asia/Calcutta", "in", 330))
        assertEquals(Place(40.0, 82.5), table.find("Etc/Unknown", null, 330))
    }
}
