package dev.hew7.tv.core.provider.stalker

import okio.ByteString.Companion.encodeUtf8

/**
 * The MAC address a Stalker portal knows the subscription by. It is never the TV's own network
 * address (Android doesn't let apps read that): either the provider gives one, or Hew7 TV makes one
 * in the range MAG boxes use, for the viewer to register with the provider.
 */
object StalkerMac {
    /** Put in place of the MAC in anything saved with the catalog, and swapped back at play time. */
    const val PLACEHOLDER = "{hew7-mac}"

    /** The range MAG set-top boxes use; portals expect it. */
    const val MAG_PREFIX = "00:1A:79"

    /** "00:1a:79:ab:cd:ef", "00-1A-79-AB-CD-EF" or "001A79ABCDEF" → "00:1A:79:AB:CD:EF"; null if it isn't one. */
    fun normalize(input: String): String? {
        val hex = input.filterNot { it.isWhitespace() || it == ':' || it == '-' || it == '.' }.uppercase()
        if (hex.length != 12 || !hex.all { it in '0'..'9' || it in 'A'..'F' }) return null
        return hex.chunked(2).joinToString(":")
    }

    /** A new MAC in the MAG range; [random] must come from a secure random source. */
    fun generate(random: ByteArray): String {
        require(random.size >= 3)
        return MAG_PREFIX + random.take(3).joinToString("") { ":" + (it.toInt() and 0xFF).toString(16).padStart(2, '0').uppercase() }
    }

    /** [text] with every form of [mac] (with ":" or "%3A", any case) replaced by [PLACEHOLDER]. */
    fun hide(text: String, mac: String): String =
        forms(mac).fold(text) { acc, form -> acc.replace(form, PLACEHOLDER, ignoreCase = true) }

    fun restore(text: String, mac: String): String = text.replace(PLACEHOLDER, mac)

    private fun forms(mac: String) = listOf(mac, mac.replace(":", "%3A"), mac.replace(":", "%3a"))
}

/**
 * What a MAG box would also send: a serial number, device ids and a signature. Each is the value the
 * provider registered when one is given, otherwise derived from the MAC (so it stays the same for a
 * provider without being stored anywhere).
 */
class StalkerIdentity(mac: String, serial: String? = null, deviceId: String? = null, deviceId2: String? = null, signature: String? = null) {
    val serial: String = clean(serial) ?: mac.encodeUtf8().md5().hex().uppercase().take(13)
    val deviceId: String = clean(deviceId) ?: mac.encodeUtf8().sha256().hex().uppercase()
    val deviceId2: String = clean(deviceId2) ?: this.deviceId
    val signature: String = clean(signature) ?: (this.serial + mac).encodeUtf8().sha256().hex().uppercase()

    companion object {
        /** Longest value accepted; real ones are at most 64 characters. */
        const val MAX = 128

        /** A value as typed, without spaces; null when empty or not just letters and digits (it goes into a request). */
        fun clean(value: String?): String? = value?.filterNot { it.isWhitespace() }
            ?.takeIf { it.isNotEmpty() && it.length <= MAX && it.all { c -> c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' } }
    }
}
