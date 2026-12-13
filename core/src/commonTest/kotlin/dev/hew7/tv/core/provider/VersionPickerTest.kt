package dev.hew7.tv.core.provider

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Smart Auto: the version of a title played first, then next. */
class VersionPickerTest {
    private val uhd = TitleVersion("1", "4K HEVC")
    private val fhd = TitleVersion("2", "FHD 1080p")
    private val hd = TitleVersion("3", "HD 720p")
    private val tv4k = DeviceAbility(screenHeight = 2160, hevc = true, hdr = true)
    private val tv1080 = DeviceAbility(screenHeight = 1080, hevc = true, hdr = false)

    private fun ids(list: List<TitleVersion>) = list.map { it.id }

    @Test
    fun namesAreRead() {
        assertEquals(2160, VersionPicker.hints("4K UHD").height)
        assertEquals(1080, VersionPicker.hints("Full HD [EN]").height)
        assertEquals("en", VersionPicker.hints("Full HD [EN]").language)
        assertEquals(true, VersionPicker.hints("2160p HEVC HDR").hevc)
        assertNull(VersionPicker.hints("Version 2").height)
    }

    @Test
    fun aFastConnectionOnA4kTvGetsTheBest() =
        assertEquals(listOf("1", "2", "3"), ids(VersionPicker.order(listOf(hd, fhd, uhd), tv4k, speedMbps = 60.0, language = null)))

    @Test
    fun aBigScreenIsTheCeiling() =
        // 4K on a 1080p screen only costs bandwidth: 1080p first.
        assertEquals("2", VersionPicker.order(listOf(uhd, fhd, hd), tv1080, speedMbps = 60.0, language = null).first().id)

    @Test
    fun theConnectionDecides() =
        // 5 Mb/s, used with headroom, carries 720p (3) but not 1080p (6), let alone 4K (20).
        assertEquals("3", VersionPicker.order(listOf(uhd, fhd, hd), tv4k, speedMbps = 5.0, language = null).first().id)

    @Test
    fun firstTimeStartsAtFullHd() =
        assertEquals("2", VersionPicker.order(listOf(uhd, fhd, hd), tv4k, speedMbps = null, language = null).first().id)

    @Test
    fun whatTheDeviceCantDecodeGoesLast() {
        val noHevc = DeviceAbility(screenHeight = 2160, hevc = false, hdr = false)
        assertEquals("1", VersionPicker.order(listOf(uhd, fhd, hd), noHevc, speedMbps = 60.0, language = null).last().id)
    }

    @Test
    fun theViewersLanguageComesFirst() {
        val en = TitleVersion("e", "HD EN")
        val fr = TitleVersion("f", "FHD FR")
        assertEquals("e", VersionPicker.order(listOf(fr, en), tv4k, speedMbps = 60.0, language = "en").first().id)
    }

    @Test
    fun whatHappenedBeforeCounts() {
        // 1080p failed here twice before; 720p was picked by hand.
        val scores = mapOf(VersionPicker.kind(fhd.label) to -2, VersionPicker.kind(hd.label) to 1)
        assertEquals("3", VersionPicker.order(listOf(fhd, hd), tv1080, speedMbps = 60.0, language = null, scores = scores).first().id)
    }

    @Test
    fun oneVersionIsLeftAlone() = assertEquals(listOf(fhd), VersionPicker.order(listOf(fhd), tv4k, null, null))
}
