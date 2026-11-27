package dev.gabeparra.shieldfin.playback

import android.content.Context
import android.hardware.display.DisplayManager
import android.media.AudioFormat
import android.media.MediaCodecInfo
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.view.Display
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioCapabilities

/** One decoder's limits for a video MIME type. */
data class VideoDecoder(
    val name: String,
    val mime: String,
    val hardware: Boolean,
    val maxWidth: Int,
    val maxHeight: Int,
    /** CodecProfileLevel profile constant -> highest level supported for it. */
    val profileLevels: Map<Int, Int>,
    val caps: MediaCodecInfo.VideoCapabilities,
) {
    fun supportsSize(width: Int, height: Int, fps: Double?): Boolean =
        if (fps != null && fps > 0) caps.areSizeAndRateSupported(width, height, fps)
        else caps.isSizeSupported(width, height)
}

/**
 * What this box can actually play, read from the platform at startup: video
 * decoders and their profiles, HDR types the display accepts, and the audio
 * formats the HDMI sink can take as bitstream.
 */
@OptIn(UnstableApi::class)
class DeviceCapabilities(private val context: Context) {
    val videoDecoders: List<VideoDecoder> by lazy { readVideoDecoders() }

    private fun readVideoDecoders(): List<VideoDecoder> =
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { !it.isEncoder }
            .flatMap { info ->
                info.supportedTypes.filter { it.startsWith("video/") }.mapNotNull { mime ->
                    val caps = runCatching { info.getCapabilitiesForType(mime) }.getOrNull() ?: return@mapNotNull null
                    val video = caps.videoCapabilities ?: return@mapNotNull null
                    VideoDecoder(
                        name = info.name,
                        mime = mime,
                        hardware = isHardware(info),
                        maxWidth = video.supportedWidths.upper,
                        maxHeight = video.supportedHeights.upper,
                        profileLevels = caps.profileLevels.groupBy { it.profile }
                            .mapValues { (_, levels) -> levels.maxOf { it.level } },
                        caps = video,
                    )
                }
            }

    private fun isHardware(info: MediaCodecInfo): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) info.isHardwareAccelerated
        else !info.name.startsWith("OMX.google.") && !info.name.startsWith("c2.android.")

    fun decodersFor(mime: String): List<VideoDecoder> = videoDecoders.filter { it.mime.equals(mime, ignoreCase = true) }

    fun hasDecoder(mime: String) = decodersFor(mime).isNotEmpty()

    /** True if some decoder for [mime] supports [profile] (a CodecProfileLevel constant). */
    fun supportsProfile(mime: String, profile: Int): Boolean =
        decodersFor(mime).any { profile in it.profileLevels }

    /** Highest level any decoder supports for [profile], or null if none do. */
    fun maxLevel(mime: String, profile: Int): Int? =
        decodersFor(mime).mapNotNull { it.profileLevels[profile] }.maxOrNull()

    fun maxResolution(mime: String): Pair<Int, Int>? =
        decodersFor(mime).maxByOrNull { it.maxWidth * it.maxHeight }?.let { it.maxWidth to it.maxHeight }

    val display: Display?
        get() = context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)

    /** HDR formats the connected display accepts right now (Display.HdrCapabilities constants). */
    @Suppress("DEPRECATION")
    val displayHdrTypes: Set<Int>
        get() = display?.hdrCapabilities?.supportedHdrTypes?.toSet().orEmpty()

    val displaySupportsHdr10 get() = Display.HdrCapabilities.HDR_TYPE_HDR10 in displayHdrTypes
    val displaySupportsHlg get() = Display.HdrCapabilities.HDR_TYPE_HLG in displayHdrTypes
    val displaySupportsDolbyVision get() = Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION in displayHdrTypes

    val hasDolbyVisionDecoder get() = hasDecoder(MediaFormat.MIMETYPE_VIDEO_DOLBY_VISION)

    /** Formats the HDMI sink (TV or receiver) reports it can decode, fetched fresh each call. */
    fun audioCapabilities(): AudioCapabilities =
        AudioCapabilities.getCapabilities(context, movieAudio, null, emptyList())

    private val movieAudio = AudioAttributes.Builder()
        .setUsage(androidx.media3.common.C.USAGE_MEDIA)
        .setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_MOVIE)
        .build()

    fun canPassthrough(encoding: Int): Boolean = audioCapabilities().supportsEncoding(encoding)

    /** Maximum PCM channels the sink takes (8 for 7.1 over HDMI, 2 on a stereo TV). */
    fun maxPcmChannels(): Int = audioCapabilities().maxChannelCount

    /** A readable report for the settings screen and logs. */
    fun summary(): List<Pair<String, String>> = buildList {
        val decoders = videoDecoders.filter { it.hardware }.groupBy { it.mime }
        add("Video decoders" to decoders.keys.sorted().joinToString { it.removePrefix("video/") })
        val maxHevc = maxResolution(MediaFormat.MIMETYPE_VIDEO_HEVC)
        if (maxHevc != null) add("HEVC max" to "${maxHevc.first}x${maxHevc.second}")
        add(
            "HEVC Main10" to if (supportsProfile(MediaFormat.MIMETYPE_VIDEO_HEVC, CodecProfileLevel.HEVCProfileMain10)) "yes" else "no",
        )
        add("Dolby Vision decoder" to if (hasDolbyVisionDecoder) "yes" else "no")
        add(
            "Display HDR" to displayHdrTypes.map {
                when (it) {
                    Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION -> "Dolby Vision"
                    Display.HdrCapabilities.HDR_TYPE_HDR10 -> "HDR10"
                    Display.HdrCapabilities.HDR_TYPE_HLG -> "HLG"
                    Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS -> "HDR10+"
                    else -> "type $it"
                }
            }.ifEmpty { listOf("none (HDR is off on the Shield or the TV input)") }.joinToString(),
        )
        val audio = audioCapabilities()
        val passthrough = listOf(
            AudioFormat.ENCODING_AC3 to "Dolby Digital",
            AudioFormat.ENCODING_E_AC3 to "Dolby Digital+",
            AudioFormat.ENCODING_E_AC3_JOC to "DD+ Atmos",
            AudioFormat.ENCODING_DOLBY_TRUEHD to "TrueHD",
            AudioFormat.ENCODING_DTS to "DTS",
            AudioFormat.ENCODING_DTS_HD to "DTS-HD",
        ).filter { audio.supportsEncoding(it.first) }.map { it.second }
        add("Audio passthrough" to passthrough.ifEmpty { listOf("none") }.joinToString())
        add("PCM channels" to audio.maxChannelCount.toString())
        display?.mode?.let { add("Display mode" to "${it.physicalWidth}x${it.physicalHeight} @ %.3f Hz".format(it.refreshRate)) }
    }
}
