@file:OptIn(androidx.media3.common.util.UnstableApi::class) // Media3 parts marked unstable, used knowingly.

package dev.hew7.tv.player

import dev.hew7.tv.i18n.tr
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi

/** What the stream actually carries, read from Media3's selected tracks (not guessed from its name). */
@OptIn(UnstableApi::class)
fun StreamQuality.Companion.of(tracks: Tracks, playing: Format? = null, playingVideo: Format? = null): StreamQuality {
    var video: Format? = null
    var audio: Format? = null
    for (group in tracks.groups) {
        for (i in 0 until group.length) {
            if (!group.isTrackSelected(i)) continue
            when (group.type) {
                C.TRACK_TYPE_VIDEO -> video = video ?: group.getTrackFormat(i)
                C.TRACK_TYPE_AUDIO -> audio = audio ?: group.getTrackFormat(i)
            }
        }
    }
    // The sound actually reaching the decoder knows its channels; a stream's description (HLS) often doesn't.
    if (playing != null && audio != null) audio = playing.buildUpon().setLanguage(playing.language ?: audio.language).build()
    // Likewise the picture: its real size, frame rate and colour (HDR) come with the frames themselves.
    if (playingVideo != null && video != null) video = playingVideo
    return StreamQuality(
        video?.let(::describeVideo).orEmpty(),
        audio?.let(::audioBadges).orEmpty(),
        language = audio?.language?.let(StreamQuality::languageName),
        // Every audio track, playable here or not, so a multi-language file shows as one.
        audioTracks = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }.sumOf { it.length },
        subtitleTracks = tracks.groups.count { it.type == C.TRACK_TYPE_TEXT && it.isSupported },
        languageCode = audio?.language?.takeIf { it.length in 2..3 && !it.equals("und", true) }?.uppercase(),
        nerd = nerdLines(video, audio),
    )
}

/** What the picture and sound formats are, in full, for Stats for Nerds. */
private fun nerdLines(video: Format?, audio: Format?): List<NerdLine> = buildList {
    fun mbps(bps: Int) = String.format(java.util.Locale.ROOT, "%.1f Mb/s", bps / 1e6)
    if (video != null) {
        add(NerdLine("Picture", "Video", listOfNotNull(codecName(video.sampleMimeType), video.codecs).joinToString(" · ")))
        if (video.width > 0) add(NerdLine("Picture", "Resolution", "${video.width} × ${video.height}"))
        if (video.frameRate > 0) add(NerdLine("Picture", "Frame rate", String.format(java.util.Locale.ROOT, "%.3g fps", video.frameRate)))
        video.colorInfo?.let { c ->
            val transfer = when (c.colorTransfer) { C.COLOR_TRANSFER_ST2084 -> "PQ (HDR10)"; C.COLOR_TRANSFER_HLG -> "HLG"; C.COLOR_TRANSFER_SDR -> "SDR"; else -> null }
            val space = when (c.colorSpace) { C.COLOR_SPACE_BT2020 -> "BT.2020"; C.COLOR_SPACE_BT709 -> "BT.709"; C.COLOR_SPACE_BT601 -> "BT.601"; else -> null }
            listOfNotNull(transfer, space).takeIf { it.isNotEmpty() }?.let { add(NerdLine("Picture", "Colour", it.joinToString(" · "))) }
        }
        val rate = maxOf(video.averageBitrate, video.peakBitrate, video.bitrate)
        if (rate > 0) add(NerdLine("Picture", "Bitrate", mbps(rate)))
    }
    if (audio != null) {
        add(NerdLine("Sound", "Audio", listOfNotNull(codecName(audio.sampleMimeType), audio.codecs).joinToString(" · ")))
        if (audio.channelCount > 0) add(NerdLine("Sound", "Channels", audio.channelCount.toString()))
        if (audio.sampleRate > 0) add(NerdLine("Sound", "Sample rate", "${audio.sampleRate / 1000.0} kHz"))
        val rate = maxOf(audio.averageBitrate, audio.peakBitrate, audio.bitrate)
        if (rate > 0) add(NerdLine("Sound", "Bitrate", mbps(rate)))
        audio.language?.let { add(NerdLine("Sound", "Language", it)) }
    }
}

/** "HEVC", "H.264", "E-AC-3 JOC"… from a format's MIME type. */
private fun codecName(mime: String?): String? = when (mime) {
    null -> null
    MimeTypes.VIDEO_H265 -> "HEVC"
    MimeTypes.VIDEO_H264 -> "H.264"
    MimeTypes.VIDEO_AV1 -> "AV1"
    MimeTypes.VIDEO_VP9 -> "VP9"
    MimeTypes.VIDEO_MPEG2 -> "MPEG-2"
    MimeTypes.VIDEO_DOLBY_VISION -> "Dolby Vision"
    MimeTypes.AUDIO_AAC -> "AAC"
    MimeTypes.AUDIO_AC3 -> "AC-3"
    MimeTypes.AUDIO_E_AC3 -> "E-AC-3"
    MimeTypes.AUDIO_E_AC3_JOC -> "E-AC-3 JOC"
    MimeTypes.AUDIO_AC4 -> "AC-4"
    MimeTypes.AUDIO_TRUEHD -> "TrueHD"
    MimeTypes.AUDIO_DTS -> "DTS"
    MimeTypes.AUDIO_DTS_HD -> "DTS-HD"
    MimeTypes.AUDIO_DTS_X -> "DTS:X"
    MimeTypes.AUDIO_MPEG -> "MP3"
    MimeTypes.AUDIO_MPEG_L2 -> "MP2"
    MimeTypes.AUDIO_OPUS -> "Opus"
    else -> mime.substringAfter('/')
}

@OptIn(UnstableApi::class)
private fun describeVideo(f: Format): List<String> = buildList {
    // Judged on either side, so widescreen films (e.g. 1920×818) count by their width.
    val w = maxOf(f.width, f.height)
    val h = minOf(f.width, f.height).takeIf { it > 0 } ?: f.height
    when {
        w >= 3800 || h >= 2000 -> add("4K")
        w >= 1900 || h >= 1000 -> add("Full HD")
        w >= 1200 || h >= 700 -> add("HD")
        h > 0 -> add("SD")
    }
    when {
        f.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION -> add("Dolby Vision")
        f.colorInfo?.colorTransfer == C.COLOR_TRANSFER_ST2084 -> add("HDR10")
        f.colorInfo?.colorTransfer == C.COLOR_TRANSFER_HLG -> add("HLG")
    }
    if (f.frameRate >= 49f) add("${f.frameRate.toInt()} fps")
}

/** Dolby, DTS and channel badges for a sound track. */
@OptIn(UnstableApi::class)
fun StreamQuality.Companion.describeAudio(f: Format): List<String> = audioBadges(f)

@OptIn(UnstableApi::class)
private fun audioBadges(f: Format): List<String> = buildList {
    when (f.sampleMimeType) {
        MimeTypes.AUDIO_E_AC3_JOC -> add("Dolby Atmos")
        MimeTypes.AUDIO_E_AC3 -> add("Dolby Digital Plus")
        MimeTypes.AUDIO_AC3 -> add("Dolby Digital")
        MimeTypes.AUDIO_AC4 -> add("Dolby AC-4")
        MimeTypes.AUDIO_TRUEHD -> add("Dolby TrueHD")
        MimeTypes.AUDIO_DTS_X -> add("DTS:X")
        MimeTypes.AUDIO_DTS_HD -> add("DTS-HD")
        MimeTypes.AUDIO_DTS -> add("DTS")
    }
    when (f.channelCount) {
        8 -> add("7.1")
        7 -> add("6.1")
        6 -> add("5.1")
        5 -> add("5.0")
        4 -> add("4.0")
        3 -> add("2.1")
        2 -> add("Stereo")
        1 -> add("Mono")
    }
    // Plain sound whose channels the stream doesn't say: at least its format, so the bar never shows no sound.
    if (isEmpty()) codecName(f.sampleMimeType)?.let(::add)
}
