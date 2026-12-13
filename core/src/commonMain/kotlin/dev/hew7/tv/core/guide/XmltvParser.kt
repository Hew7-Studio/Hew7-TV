package dev.hew7.tv.core.guide

import dev.hew7.tv.core.provider.ProviderError
import dev.hew7.tv.core.provider.ProviderException
import dev.hew7.tv.core.security.Limits
import dev.hew7.tv.core.security.cleanText
import okio.BufferedSource

/**
 * Reads an XMLTV guide. Only channel ids and names, and each programme's channel, times, title and
 * description are taken; everything else (images, credits, ratings, links) is ignored.
 * Programmes outside [keepFrom]..[keepUntil] (Unix seconds) are dropped while reading, so a guide
 * covering weeks doesn't fill the TV's storage.
 */
class XmltvParser(
    private val sink: GuideSink,
    private val keepFrom: Long,
    private val keepUntil: Long,
    private val onProgress: (Int) -> Unit = {},
) {
    private val channels = HashSet<String>()
    var programmes = 0
        private set
    var skipped = 0
        private set

    val channelCount: Int get() = channels.size

    fun parse(source: BufferedSource): GuideSummary {
        val xml = XmlReader(source)
        var sawRoot = false

        // Current <channel>
        var channelId: String? = null
        var names = 0
        // Current <programme>
        var inProgramme = false
        var pChannel: String? = null
        var pStart: Long? = null
        var pStop: Long? = null
        var title: StringBuilder? = null
        var desc: StringBuilder? = null
        // Which text we're collecting: 1 display-name, 2 title, 3 desc.
        var collecting = 0
        val name = StringBuilder()

        while (true) {
            val keep = when (collecting) {
                1, 2 -> Limits.MAX_NAME_LENGTH * 4
                3 -> Limits.MAX_DESCRIPTION_LENGTH * 4
                else -> 0
            }
            when (xml.next(keep)) {
                XmlReader.Event.EOF -> break
                XmlReader.Event.TEXT -> when (collecting) {
                    1 -> name.append(xml.text)
                    2 -> title?.append(xml.text)
                    3 -> desc?.append(xml.text)
                }
                XmlReader.Event.START -> when (xml.name) {
                    "tv" -> sawRoot = true
                    "channel" -> if (!inProgramme) {
                        channelId = cleanText(xml.attributes["id"], Limits.MAX_ID_LENGTH)?.let(::guideKey)
                        names = 0
                    }
                    "display-name" -> if (channelId != null && names < MAX_NAMES) { name.clear(); collecting = 1 }
                    "programme" -> {
                        inProgramme = true
                        pChannel = cleanText(xml.attributes["channel"], Limits.MAX_ID_LENGTH)?.let(::guideKey)
                        pStart = xml.attributes["start"]?.let(::parseXmltvTime)
                        pStop = xml.attributes["stop"]?.let(::parseXmltvTime)
                        title = null
                        desc = null
                    }
                    "title" -> if (inProgramme && title == null) { title = StringBuilder(); collecting = 2 }
                    "desc" -> if (inProgramme && desc == null) { desc = StringBuilder(); collecting = 3 }
                }
                XmlReader.Event.END -> when (xml.name) {
                    "display-name" -> if (collecting == 1) {
                        collecting = 0
                        val id = channelId
                        val text = cleanText(name.toString())
                        if (id != null && text != null) {
                            if (id !in channels) {
                                if (channels.size >= Limits.MAX_GUIDE_CHANNELS) throw ProviderException(ProviderError.TOO_MANY_ITEMS)
                                channels += id
                            }
                            sink.channelName(id, text)
                            names++
                        }
                    }
                    "channel" -> if (!inProgramme) channelId = null
                    "title" -> if (collecting == 2) collecting = 0
                    "desc" -> if (collecting == 3) collecting = 0
                    "programme" -> {
                        inProgramme = false
                        collecting = 0
                        emit(pChannel, pStart, pStop, title, desc)
                    }
                }
            }
        }
        if (!sawRoot) throw ProviderException(ProviderError.BAD_RESPONSE)
        onProgress(programmes)
        return GuideSummary(channels.size, programmes, skipped)
    }

    private fun emit(channel: String?, start: Long?, stop: Long?, title: StringBuilder?, desc: StringBuilder?) {
        val name = title?.let { cleanText(it.toString()) }
        if (channel == null || start == null || stop == null || name == null || stop <= start || stop - start > MAX_LENGTH_SECONDS) {
            skipped++
            return
        }
        if (stop <= keepFrom || start >= keepUntil) return
        if (programmes >= Limits.MAX_PROGRAMMES) throw ProviderException(ProviderError.TOO_MANY_ITEMS)
        sink.programme(Programme(channel, start, stop, name, desc?.let { cleanText(it.toString(), Limits.MAX_DESCRIPTION_LENGTH) }))
        programmes++
        if (programmes % PROGRESS_EVERY == 0) onProgress(programmes)
    }

    companion object {
        private const val MAX_NAMES = 3
        private const val MAX_LENGTH_SECONDS = 24 * 3600L
        private const val PROGRESS_EVERY = 5000

        /**
         * Parses XMLTV's `YYYYMMDDhhmmss +hhmm` (seconds, offset and the space are each optional;
         * no offset means UTC). Returns Unix seconds, or null if anything is out of range.
         */
        fun parseXmltvTime(raw: String): Long? {
            val s = raw.trim()
            if (s.length < 12) return null
            val digits = s.takeWhile { it.isDigit() }
            if (digits.length != 12 && digits.length != 14) return null
            val year = digits.substring(0, 4).toInt()
            val month = digits.substring(4, 6).toInt()
            val day = digits.substring(6, 8).toInt()
            val hour = digits.substring(8, 10).toInt()
            val minute = digits.substring(10, 12).toInt()
            val second = if (digits.length == 14) digits.substring(12, 14).toInt() else 0
            if (year !in 1970..2200 || month !in 1..12 || day !in 1..daysIn(year, month) ||
                hour > 23 || minute > 59 || second > 60
            ) return null
            val rest = s.substring(digits.length).trim()
            val offset = when {
                rest.isEmpty() || rest.equals("Z", ignoreCase = true) || rest.equals("UTC", ignoreCase = true) || rest.equals("GMT", ignoreCase = true) -> 0
                rest.length == 5 && (rest[0] == '+' || rest[0] == '-') && rest.substring(1).all { it.isDigit() } -> {
                    val h = rest.substring(1, 3).toInt()
                    val m = rest.substring(3, 5).toInt()
                    if (h > 14 || m > 59) return null
                    (h * 3600 + m * 60) * (if (rest[0] == '-') -1 else 1)
                }
                else -> return null
            }
            return daysFromCivil(year, month, day) * 86_400L + hour * 3600L + minute * 60L + second - offset
        }

        private fun isLeap(y: Int) = (y % 4 == 0 && y % 100 != 0) || y % 400 == 0

        private fun daysIn(y: Int, m: Int) = when (m) {
            2 -> if (isLeap(y)) 29 else 28
            4, 6, 9, 11 -> 30
            else -> 31
        }

        /** Days since 1970-01-01 for a proleptic Gregorian date (Howard Hinnant's algorithm). */
        private fun daysFromCivil(year: Int, month: Int, day: Int): Long {
            val y = (if (month <= 2) year - 1 else year).toLong()
            val era = (if (y >= 0) y else y - 399) / 400
            val yoe = y - era * 400
            val mp = (month + 9) % 12
            val doy = (153 * mp + 2) / 5 + day - 1
            val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
            return era * 146_097 + doe - 719_468
        }
    }
}
