package dev.gabeparra.shieldfin.data

import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.MediaStream
import org.jellyfin.sdk.model.api.MediaStreamType
import org.jellyfin.sdk.model.api.VideoRangeType

/** "4K", "Dolby Vision", "TrueHD Atmos 7.1": what's in the file, at a glance. */
fun BaseItemDto.mediaBadges(): List<String> {
    val source = mediaSources?.firstOrNull() ?: return emptyList()
    val streams = source.mediaStreams.orEmpty()
    val video = streams.firstOrNull { it.type == MediaStreamType.VIDEO }
    val audio = streams.firstOrNull { it.type == MediaStreamType.AUDIO && it.index == source.defaultAudioStreamIndex }
        ?: streams.firstOrNull { it.type == MediaStreamType.AUDIO }
    return buildList {
        video?.let { v ->
            resolutionLabel(v)?.let(::add)
            rangeLabel(v.videoRangeType)?.let(::add)
        }
        audio?.let { add(audioLabel(it)) }
        if (streams.any { it.type == MediaStreamType.SUBTITLE }) add("CC")
    }
}

private fun resolutionLabel(v: MediaStream): String? {
    val w = v.width ?: return null
    val h = v.height ?: 0
    return when {
        w >= 3800 || h >= 2100 -> "4K"
        w >= 1900 || h >= 1060 -> "1080p"
        w >= 1260 || h >= 700 -> "720p"
        else -> "SD"
    }
}

fun rangeLabel(type: VideoRangeType?): String? = when (type) {
    VideoRangeType.DOVI, VideoRangeType.DOVI_WITH_HDR10, VideoRangeType.DOVI_WITH_HLG, VideoRangeType.DOVI_WITH_SDR,
    VideoRangeType.DOVI_WITH_EL, VideoRangeType.DOVI_WITH_HDR10_PLUS, VideoRangeType.DOVI_WITH_ELHDR10_PLUS -> "Dolby Vision"
    VideoRangeType.HDR10 -> "HDR10"
    VideoRangeType.HDR10_PLUS -> "HDR10+"
    VideoRangeType.HLG -> "HLG"
    else -> null
}

/** "TrueHD Atmos 7.1", "DTS-HD MA 5.1", "DD+ Atmos", "AAC 2.0". */
fun audioLabel(a: MediaStream): String {
    val profile = a.profile.orEmpty()
    val atmos = "atmos" in profile.lowercase() || "atmos" in a.displayTitle.orEmpty().lowercase()
    val codec = when (a.codec?.lowercase()) {
        "truehd" -> "TrueHD"
        "eac3" -> "DD+"
        "ac3" -> "Dolby Digital"
        "dts" -> when {
            "MA" in profile -> "DTS-HD MA"
            "HRA" in profile || "HR" in profile -> "DTS-HD HR"
            "X" in profile -> "DTS:X"
            else -> "DTS"
        }
        "aac" -> "AAC"
        "flac" -> "FLAC"
        "opus" -> "Opus"
        "mp3" -> "MP3"
        null -> "Audio"
        else -> a.codec!!.uppercase()
    }
    val channels = when (a.channels) {
        null -> null
        1 -> "Mono"
        2 -> "2.0"
        6 -> "5.1"
        8 -> "7.1"
        else -> "${a.channels}ch"
    }
    return listOfNotNull(codec, if (atmos) "Atmos" else null, channels).joinToString(" ")
}
