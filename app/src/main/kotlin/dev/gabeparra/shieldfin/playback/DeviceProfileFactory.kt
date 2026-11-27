package dev.gabeparra.shieldfin.playback

import android.media.AudioFormat
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaFormat
import android.os.Build
import dev.gabeparra.shieldfin.data.Settings
import org.jellyfin.sdk.model.api.CodecType
import org.jellyfin.sdk.model.api.DeviceProfile
import org.jellyfin.sdk.model.api.DlnaProfileType
import org.jellyfin.sdk.model.api.EncodingContext
import org.jellyfin.sdk.model.api.MediaStreamProtocol
import org.jellyfin.sdk.model.api.ProfileConditionValue
import org.jellyfin.sdk.model.api.SubtitleDeliveryMethod
import org.jellyfin.sdk.model.api.VideoRangeType
import org.jellyfin.sdk.model.deviceprofile.DeviceProfileBuilder
import org.jellyfin.sdk.model.deviceprofile.buildDeviceProfile

/** The facts about the device that decide the profile; separate from Android so it can be unit tested. */
data class PlaybackCapabilities(
    val h264: Boolean = true,
    val h264High10: Boolean = false,
    val h264Level: Int = 51,
    val hevc: Boolean = false,
    val hevcMain10: Boolean = false,
    val hevcLevel: Int = 153,
    val hevcHdr10: Boolean = false,
    val hevcHdr10Plus: Boolean = false,
    val dolbyVision: Boolean = false,
    /** Dual-layer DV (profile 7). The Shield 2019 plays it but doesn't report it. */
    val dolbyVisionProfile7: Boolean = false,
    val vp9: Boolean = false,
    val av1: Boolean = false,
    val vc1: Boolean = false,
    val mpeg2: Boolean = false,
    val maxWidth: Int = 1920,
    val maxHeight: Int = 1080,
    val passthroughAc3: Boolean = false,
    val passthroughEac3: Boolean = false,
    val passthroughDts: Boolean = false,
    val passthroughTrueHd: Boolean = false,
    val maxAudioChannels: Int = 2,
)

/**
 * Builds the DeviceProfile sent with every playback request. The goal is
 * that the server only transcodes what the Shield truly can't play:
 *  - every container ExoPlayer reads, every video codec with a hardware decoder;
 *  - every audio codec, because what the TV can't take as bitstream is decoded
 *    on the Shield by FFmpeg (unless the user turned that off);
 *  - embedded PGS, DVD and ASS subtitles, rendered on the Shield instead of
 *    being burned into a transcode.
 */
object DeviceProfileFactory {
    private const val UNLIMITED_BITRATE = 1_000_000_000

    fun capabilitiesOf(device: DeviceCapabilities): PlaybackCapabilities {
        val hevc = MediaFormat.MIMETYPE_VIDEO_HEVC
        val avc = MediaFormat.MIMETYPE_VIDEO_AVC
        val (w, h) = device.maxResolution(hevc) ?: device.maxResolution(avc) ?: (1920 to 1080)
        val hevcMain10 = device.supportsProfile(hevc, CodecProfileLevel.HEVCProfileMain10)
        val dv = device.hasDolbyVisionDecoder
        val hdr10 = device.supportsProfile(hevc, CodecProfileLevel.HEVCProfileMain10HDR10) || (hevcMain10 && dv)
        return PlaybackCapabilities(
            h264 = device.hasDecoder(avc),
            h264High10 = device.supportsProfile(avc, CodecProfileLevel.AVCProfileHigh10),
            h264Level = avcLevel(device.maxLevel(avc, CodecProfileLevel.AVCProfileHigh)) ?: 51,
            hevc = device.hasDecoder(hevc),
            hevcMain10 = hevcMain10,
            hevcLevel = hevcLevel(device.maxLevel(hevc, CodecProfileLevel.HEVCProfileMain)) ?: 153,
            hevcHdr10 = hdr10,
            hevcHdr10Plus = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                device.supportsProfile(hevc, CodecProfileLevel.HEVCProfileMain10HDR10Plus),
            dolbyVision = dv,
            dolbyVisionProfile7 = dv && hevcMain10 && hdr10 && (
                device.supportsProfile(MediaFormat.MIMETYPE_VIDEO_DOLBY_VISION, CodecProfileLevel.DolbyVisionProfileDvheDtb) ||
                    Build.MODEL == "SHIELD Android TV"
                ),
            vp9 = device.hasDecoder(MediaFormat.MIMETYPE_VIDEO_VP9),
            av1 = device.hasDecoder(MediaFormat.MIMETYPE_VIDEO_AV1),
            vc1 = device.hasDecoder("video/wvc1") || device.hasDecoder("video/vc1"),
            mpeg2 = device.hasDecoder(MediaFormat.MIMETYPE_VIDEO_MPEG2),
            maxWidth = w,
            maxHeight = h,
            passthroughAc3 = device.canPassthrough(AudioFormat.ENCODING_AC3),
            passthroughEac3 = device.canPassthrough(AudioFormat.ENCODING_E_AC3),
            passthroughDts = device.canPassthrough(AudioFormat.ENCODING_DTS),
            passthroughTrueHd = device.canPassthrough(AudioFormat.ENCODING_DOLBY_TRUEHD),
            maxAudioChannels = device.maxPcmChannels().coerceAtLeast(2),
        )
    }

    fun build(caps: PlaybackCapabilities, settings: Settings): DeviceProfile = buildDeviceProfile {
        name = "Shieldfin"
        val bitrate = if (settings.maxBitrateMbps <= 0) UNLIMITED_BITRATE else settings.maxBitrateMbps * 1_000_000
        maxStaticBitrate = bitrate
        maxStreamingBitrate = bitrate

        val audio = audioCodecs(caps, settings)

        // Transcodes: HLS, HEVC when the server is allowed to encode it, else H.264.
        val hlsVideo = listOfNotNull(if (caps.hevc) "hevc" else null, "h264").toTypedArray()
        transcodingProfile {
            type = DlnaProfileType.VIDEO
            context = EncodingContext.STREAMING
            container = "ts"
            protocol = MediaStreamProtocol.HLS
            videoCodec(*hlsVideo)
            audioCodec(*listOf("aac", "ac3", "eac3", "mp3").filter { it in audio }.toTypedArray())
            copyTimestamps = false
            enableSubtitlesInManifest = true
        }
        transcodingProfile {
            type = DlnaProfileType.VIDEO
            context = EncodingContext.STREAMING
            container = "mp4"
            protocol = MediaStreamProtocol.HLS
            videoCodec(*hlsVideo)
            audioCodec(*listOf("aac", "ac3", "eac3", "mp3", "flac", "opus", "alac").filter { it in audio }.toTypedArray())
            copyTimestamps = false
            enableSubtitlesInManifest = true
        }

        directPlayProfile {
            type = DlnaProfileType.VIDEO
            container("mkv", "mp4", "m4v", "mov", "webm", "ts", "m2ts", "mpegts", "avi", "asf", "wmv", "ogv", "ogm", "vob", "hls")
            videoCodec(
                *listOfNotNull(
                    if (caps.h264) "h264" else null,
                    if (caps.hevc) "hevc" else null,
                    if (caps.vp9) "vp9" else null,
                    "vp8",
                    if (caps.av1) "av1" else null,
                    if (caps.vc1) "vc1" else null,
                    if (caps.mpeg2) "mpeg2video" else null,
                    "mpeg4",
                ).toTypedArray(),
            )
            audioCodec(*audio.toTypedArray())
        }

        videoCodecProfiles(caps)

        codecProfile {
            type = CodecType.VIDEO_AUDIO
            conditions { ProfileConditionValue.AUDIO_CHANNELS lowerThanOrEquals 8 }
        }

        subtitles(settings)
    }

    /**
     * Audio the Shield can play without the server: bitstream formats the TV
     * accepts, everything Android decodes, and with FFmpeg, DTS and TrueHD too.
     */
    private fun audioCodecs(caps: PlaybackCapabilities, settings: Settings): List<String> = buildList {
        addAll(listOf("aac", "mp3", "mp2", "flac", "alac", "opus", "vorbis", "pcm_s16le", "pcm_s24le", "pcm_s20le", "pcm_alaw", "pcm_mulaw"))
        // Android decodes Dolby Digital(+) itself when the TV can't take the bitstream.
        add("ac3")
        add("eac3")
        val ffmpeg = settings.decodeAudioOnDevice
        if (ffmpeg || caps.passthroughDts) addAll(listOf("dts", "dca"))
        if (ffmpeg || caps.passthroughTrueHd) addAll(listOf("truehd", "mlp"))
    }

    private fun DeviceProfileBuilder.videoCodecProfiles(caps: PlaybackCapabilities) {
        codecProfile {
            type = CodecType.VIDEO
            codec = "h264"
            conditions {
                ProfileConditionValue.VIDEO_PROFILE inCollection listOfNotNull(
                    "high", "main", "baseline", "constrained baseline", if (caps.h264High10) "high 10" else null,
                )
                ProfileConditionValue.VIDEO_LEVEL lowerThanOrEquals caps.h264Level
                ProfileConditionValue.WIDTH lowerThanOrEquals caps.maxWidth
                ProfileConditionValue.HEIGHT lowerThanOrEquals caps.maxHeight
            }
        }
        if (caps.hevc) {
            codecProfile {
                type = CodecType.VIDEO
                codec = "hevc"
                conditions {
                    ProfileConditionValue.VIDEO_PROFILE inCollection listOfNotNull("main", if (caps.hevcMain10) "main 10" else null)
                    ProfileConditionValue.VIDEO_LEVEL lowerThanOrEquals caps.hevcLevel
                    ProfileConditionValue.WIDTH lowerThanOrEquals caps.maxWidth
                    ProfileConditionValue.HEIGHT lowerThanOrEquals caps.maxHeight
                }
            }
            val unsupported = unsupportedHevcRanges(caps)
            if (unsupported.isNotEmpty()) {
                // A notEquals of the joined list always fails, so applyConditions
                // narrows this profile to exactly the unsupported range types:
                // the server transcodes (or strips DV from) only those.
                codecProfile {
                    type = CodecType.VIDEO
                    codec = "hevc"
                    conditions { ProfileConditionValue.VIDEO_RANGE_TYPE notEquals unsupported.joinToString("|") { it.serialName } }
                    applyConditions { ProfileConditionValue.VIDEO_RANGE_TYPE inCollection unsupported.map { it.serialName } }
                }
            }
        }
        if (caps.av1) {
            codecProfile {
                type = CodecType.VIDEO
                codec = "av1"
                conditions {
                    ProfileConditionValue.WIDTH lowerThanOrEquals caps.maxWidth
                    ProfileConditionValue.HEIGHT lowerThanOrEquals caps.maxHeight
                }
            }
        }
    }

    /**
     * HEVC range types the server must convert. HDR10+ needs no HDR10+ decoder:
     * its dynamic metadata is ignored and it plays as HDR10, the same way DV
     * profile 8 falls back to its HDR10 base layer without a DV decoder.
     */
    fun unsupportedHevcRanges(caps: PlaybackCapabilities): Set<VideoRangeType> = buildSet {
        add(VideoRangeType.DOVI_INVALID)
        if (!caps.dolbyVisionProfile7) {
            add(VideoRangeType.DOVI_WITH_EL)
            add(VideoRangeType.DOVI_WITH_ELHDR10_PLUS)
        }
        if (!caps.dolbyVision) {
            // Profile 5 has no fallback layer to play instead.
            add(VideoRangeType.DOVI)
            if (!caps.hevcHdr10) {
                add(VideoRangeType.DOVI_WITH_HDR10)
                add(VideoRangeType.DOVI_WITH_HDR10_PLUS)
            }
        }
        if (!caps.hevcHdr10) {
            add(VideoRangeType.HDR10)
            add(VideoRangeType.HDR10_PLUS)
        }
    }

    private fun DeviceProfileBuilder.subtitles(settings: Settings) {
        fun sub(format: String, vararg methods: SubtitleDeliveryMethod) = methods.forEach { subtitleProfile(format, it) }
        val e = SubtitleDeliveryMethod.EMBED
        val x = SubtitleDeliveryMethod.EXTERNAL
        val h = SubtitleDeliveryMethod.HLS
        val burn = SubtitleDeliveryMethod.ENCODE
        sub("srt", e, x)
        sub("subrip", e, x)
        sub("vtt", e, x, h)
        sub("webvtt", e, x, h)
        sub("ttml", e, x)
        // Image subtitles: ExoPlayer draws PGS, DVD and DVB bitmaps itself.
        sub("pgssub", e, burn)
        sub("pgs", e, burn)
        sub("dvdsub", e, burn)
        sub("dvbsub", e, burn)
        if (settings.styledSubtitles) {
            sub("ass", e, x, burn)
            sub("ssa", e, x, burn)
        } else {
            // Without libass, ASS still plays, as plain text.
            sub("ass", e, x)
            sub("ssa", e, x)
        }
    }

    /** MediaCodec AVC level constant -> ffprobe level (x10): AVCLevel51 -> 51. */
    private fun avcLevel(level: Int?): Int? = level?.let { l ->
        avcLevels.entries.lastOrNull { l >= it.key }?.value
    }

    /** MediaCodec HEVC main-tier level constant -> ffprobe level (x30): HEVCMainTierLevel51 -> 153. */
    private fun hevcLevel(level: Int?): Int? = level?.let { l ->
        hevcLevels.entries.lastOrNull { l >= it.key }?.value
    }

    private val avcLevels = sortedMapOf(
        CodecProfileLevel.AVCLevel1 to 10, CodecProfileLevel.AVCLevel11 to 11, CodecProfileLevel.AVCLevel12 to 12,
        CodecProfileLevel.AVCLevel13 to 13, CodecProfileLevel.AVCLevel2 to 20, CodecProfileLevel.AVCLevel21 to 21,
        CodecProfileLevel.AVCLevel22 to 22, CodecProfileLevel.AVCLevel3 to 30, CodecProfileLevel.AVCLevel31 to 31,
        CodecProfileLevel.AVCLevel32 to 32, CodecProfileLevel.AVCLevel4 to 40, CodecProfileLevel.AVCLevel41 to 41,
        CodecProfileLevel.AVCLevel42 to 42, CodecProfileLevel.AVCLevel5 to 50, CodecProfileLevel.AVCLevel51 to 51,
        CodecProfileLevel.AVCLevel52 to 52, CodecProfileLevel.AVCLevel6 to 60, CodecProfileLevel.AVCLevel61 to 61,
        CodecProfileLevel.AVCLevel62 to 62,
    )

    private val hevcLevels = sortedMapOf(
        CodecProfileLevel.HEVCMainTierLevel1 to 30, CodecProfileLevel.HEVCMainTierLevel2 to 60,
        CodecProfileLevel.HEVCMainTierLevel21 to 63, CodecProfileLevel.HEVCMainTierLevel3 to 90,
        CodecProfileLevel.HEVCMainTierLevel31 to 93, CodecProfileLevel.HEVCMainTierLevel4 to 120,
        CodecProfileLevel.HEVCMainTierLevel41 to 123, CodecProfileLevel.HEVCMainTierLevel5 to 150,
        CodecProfileLevel.HEVCMainTierLevel51 to 153, CodecProfileLevel.HEVCMainTierLevel52 to 156,
        CodecProfileLevel.HEVCMainTierLevel6 to 180, CodecProfileLevel.HEVCMainTierLevel61 to 183,
        CodecProfileLevel.HEVCMainTierLevel62 to 186,
    )
}
