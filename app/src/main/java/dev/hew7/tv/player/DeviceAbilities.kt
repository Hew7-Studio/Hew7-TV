package dev.hew7.tv.player

import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaCodecList
import android.view.Display
import dev.hew7.tv.core.provider.DeviceAbility

/**
 * What this TV or phone can show, as Smart Auto needs it: its screen's tallest picture, the tallest
 * picture its video decoders take, and whether it decodes HEVC and shows HDR. Asked of the system once.
 */
object DeviceAbilities {
    @Volatile private var known: DeviceAbility? = null

    fun of(context: Context): DeviceAbility = known ?: read(context.applicationContext).also { known = it }

    private fun read(context: Context): DeviceAbility {
        val decoders = runCatching { MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder } }.getOrDefault(emptyList())
        fun handles(type: String) = decoders.filter { info -> info.supportedTypes.any { it.equals(type, ignoreCase = true) } }
        val video = handles("video/avc") + handles("video/hevc")
        val decodeHeight = video.maxOfOrNull { info ->
            info.supportedTypes.filter { it.startsWith("video/") }.maxOfOrNull { t ->
                runCatching { info.getCapabilitiesForType(t).videoCapabilities?.supportedHeights?.upper ?: 0 }.getOrDefault(0)
            } ?: 0
        }?.takeIf { it > 0 } ?: 1080
        val display = (context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager)?.getDisplay(Display.DEFAULT_DISPLAY)
        // The screen's own size: a TV's largest mode (a phone in landscape counts by its short side).
        val screen = display?.supportedModes?.maxOfOrNull { minOf(it.physicalWidth, it.physicalHeight) }?.takeIf { it > 0 } ?: 1080
        @Suppress("DEPRECATION")
        val hdr = display?.hdrCapabilities?.supportedHdrTypes?.isNotEmpty() == true
        return DeviceAbility(screenHeight = screen, hevc = handles("video/hevc").isNotEmpty(), hdr = hdr, maxDecodeHeight = decodeHeight)
    }
}
