package dev.gabeparra.shieldfin

import dev.gabeparra.shieldfin.data.FrameRateMatching
import dev.gabeparra.shieldfin.data.SegmentAction
import dev.gabeparra.shieldfin.data.Settings
import dev.gabeparra.shieldfin.data.formatClock
import dev.gabeparra.shieldfin.data.formatDuration
import dev.gabeparra.shieldfin.data.toDashedUuid
import dev.gabeparra.shieldfin.playback.DeviceProfileFactory
import dev.gabeparra.shieldfin.playback.DisplayModeSwitcher
import dev.gabeparra.shieldfin.playback.ModeInfo
import dev.gabeparra.shieldfin.playback.PlaybackCapabilities
import dev.gabeparra.shieldfin.playback.Segment
import dev.gabeparra.shieldfin.playback.Segments
import dev.gabeparra.shieldfin.playback.TrackIds
import dev.gabeparra.shieldfin.ui.components.BlurHash
import org.jellyfin.sdk.model.api.CodecType
import org.jellyfin.sdk.model.api.DeviceProfile
import org.jellyfin.sdk.model.api.MediaSegmentType
import org.jellyfin.sdk.model.api.ProfileConditionValue
import org.jellyfin.sdk.model.api.SubtitleDeliveryMethod
import org.jellyfin.sdk.model.api.VideoRangeType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackLogicTest {
    /** The Shield TV Pro 2019 on an LG OLED with HDR off and no AVR, as measured over adb. */
    private val shield = PlaybackCapabilities(
        h264 = true, h264High10 = true, h264Level = 51,
        hevc = true, hevcMain10 = true, hevcLevel = 153,
        hevcHdr10 = true, hevcHdr10Plus = false,
        dolbyVision = true, dolbyVisionProfile7 = true,
        vp9 = true, av1 = false, vc1 = true, mpeg2 = true,
        maxWidth = 3840, maxHeight = 2176,
        passthroughAc3 = true, passthroughEac3 = true, passthroughDts = false, passthroughTrueHd = false,
        maxAudioChannels = 8,
    )

    private fun DeviceProfile.directAudio(): List<String> =
        directPlayProfiles.first().audioCodec.orEmpty().split(',')

    private fun DeviceProfile.directVideo(): List<String> =
        directPlayProfiles.first().videoCodec.orEmpty().split(',')

    @Test
    fun `shield direct plays DTS and TrueHD by decoding them locally`() {
        val profile = DeviceProfileFactory.build(shield, Settings(decodeAudioOnDevice = true))
        val audio = profile.directAudio()
        assertTrue("dts" in audio && "truehd" in audio && "eac3" in audio && "ac3" in audio)
    }

    @Test
    fun `without on-device decoding or passthrough, DTS and TrueHD are left to the server`() {
        val profile = DeviceProfileFactory.build(shield, Settings(decodeAudioOnDevice = false))
        val audio = profile.directAudio()
        assertFalse("dts" in audio)
        assertFalse("truehd" in audio)
        assertTrue("eac3" in audio)
    }

    @Test
    fun `passthrough capable receiver keeps DTS even without FFmpeg`() {
        val profile = DeviceProfileFactory.build(shield.copy(passthroughDts = true), Settings(decodeAudioOnDevice = false))
        assertTrue("dts" in profile.directAudio())
    }

    @Test
    fun `hardware codecs are direct played, AV1 without a decoder is not`() {
        val video = DeviceProfileFactory.build(shield, Settings()).directVideo()
        assertTrue("hevc" in video && "h264" in video && "vp9" in video)
        assertFalse("av1" in video)
    }

    @Test
    fun `shield plays every HDR flavour itself, including Dolby Vision profile 7`() {
        val unsupported = DeviceProfileFactory.unsupportedHevcRanges(shield)
        assertEquals(setOf(VideoRangeType.DOVI_INVALID), unsupported)
    }

    @Test
    fun `without a Dolby Vision decoder, profile 5 needs the server but profile 8 plays as HDR10`() {
        val unsupported = DeviceProfileFactory.unsupportedHevcRanges(shield.copy(dolbyVision = false, dolbyVisionProfile7 = false))
        assertTrue(VideoRangeType.DOVI in unsupported)
        assertTrue(VideoRangeType.DOVI_WITH_EL in unsupported)
        assertFalse(VideoRangeType.DOVI_WITH_HDR10 in unsupported)
        assertFalse(VideoRangeType.HDR10_PLUS in unsupported)
    }

    @Test
    fun `range restrictions become an HEVC codec profile scoped by applyConditions`() {
        val profile = DeviceProfileFactory.build(shield.copy(dolbyVision = false, dolbyVisionProfile7 = false), Settings())
        val rangeProfile = profile.codecProfiles.single { cp ->
            cp.type == CodecType.VIDEO && cp.codec == "hevc" && cp.conditions.any { it.property == ProfileConditionValue.VIDEO_RANGE_TYPE }
        }
        assertTrue(rangeProfile.applyConditions.single().value!!.split('|').contains("DOVI"))
    }

    @Test
    fun `no bitrate limit by default, a limit when set`() {
        assertEquals(1_000_000_000, DeviceProfileFactory.build(shield, Settings()).maxStreamingBitrate)
        assertEquals(20_000_000, DeviceProfileFactory.build(shield, Settings(maxBitrateMbps = 20)).maxStreamingBitrate)
    }

    @Test
    fun `PGS and ASS subtitles are rendered on device instead of burned in`() {
        val subs = DeviceProfileFactory.build(shield, Settings()).subtitleProfiles
        assertTrue(subs.any { it.format == "pgssub" && it.method == SubtitleDeliveryMethod.EMBED })
        assertTrue(subs.any { it.format == "ass" && it.method == SubtitleDeliveryMethod.EMBED })
        assertTrue(subs.any { it.format == "srt" && it.method == SubtitleDeliveryMethod.EXTERNAL })
    }

    // The Shield's real mode list over HDMI to the LG (subset).
    private val modes = listOf(
        ModeInfo(22, 3840, 2160, 29.97003f), ModeInfo(23, 3840, 2160, 23.976025f), ModeInfo(24, 1920, 1080, 29.97003f),
        ModeInfo(25, 1920, 1080, 23.976025f), ModeInfo(29, 3840, 2160, 30.000002f), ModeInfo(30, 3840, 2160, 25.0f),
        ModeInfo(31, 3840, 2160, 24.000002f), ModeInfo(41, 3840, 2160, 59.94006f), ModeInfo(42, 3840, 2160, 60.000004f),
        ModeInfo(34, 1920, 1080, 24.000002f), ModeInfo(43, 3840, 2160, 50.0f),
    )
    private val current = modes.first { it.id == 41 }

    @Test
    fun `film is matched to 23_976 not 24`() {
        val best = DisplayModeSwitcher.bestMode(modes, current, 23.976f, 3840, 2160, FrameRateMatching.FrameRate)
        assertEquals(23, best?.id)
    }

    @Test
    fun `true 24 fps goes to 24 Hz and 25 fps PAL to 25 or 50`() {
        assertEquals(31, DisplayModeSwitcher.bestMode(modes, current, 24.0f, 1920, 1080, FrameRateMatching.FrameRate)?.id)
        assertEquals(30, DisplayModeSwitcher.bestMode(modes, current, 25.0f, 1920, 1080, FrameRateMatching.FrameRate)?.id)
    }

    @Test
    fun `29_97 content may use 59_94 when it's the only fit`() {
        val no2997 = modes.filterNot { it.id == 22 }
        assertEquals(41, DisplayModeSwitcher.bestMode(no2997, current, 29.97003f, 3840, 2160, FrameRateMatching.FrameRate)?.id)
    }

    @Test
    fun `resolution matching picks the smallest mode that fits`() {
        val best = DisplayModeSwitcher.bestMode(modes, current, 23.976f, 1920, 1080, FrameRateMatching.FrameRateAndResolution)
        assertEquals(25, best?.id)
    }

    @Test
    fun `matching off never switches`() {
        assertNull(DisplayModeSwitcher.bestMode(modes, current, 23.976f, 1920, 1080, FrameRateMatching.Off))
    }

    @Test
    fun `short segments don't get a skip button`() {
        val settings = Settings(introAction = SegmentAction.AskToSkip)
        assertEquals(SegmentAction.Off, Segments.action(Segment(MediaSegmentType.INTRO, 0, 2_000), settings))
        assertEquals(SegmentAction.AskToSkip, Segments.action(Segment(MediaSegmentType.INTRO, 0, 60_000), settings))
        assertEquals(SegmentAction.AutoSkip, Segments.action(Segment(MediaSegmentType.INTRO, 0, 2_000), settings.copy(introAction = SegmentAction.AutoSkip)))
    }

    @Test
    fun `external subtitle ids survive ExoPlayer's period prefix`() {
        assertTrue(TrackIds.matchesExternal("1:jfsub-7", 7))
        assertTrue(TrackIds.matchesExternal("jfsub-7", 7))
        assertFalse(TrackIds.matchesExternal("1:jfsub-17", 7))
        assertTrue(TrackIds.isExternal("0:jfsub-3"))
        assertFalse(TrackIds.isExternal("3"))
    }

    @Test
    fun `blurhash decodes a known hash and rejects garbage`() {
        val pixels = BlurHash.decode("LEHV6nWB2yk8pyo0adR*.7kCMdnj", 8, 6)
        assertNotNull(pixels)
        assertEquals(48, pixels!!.size)
        assertTrue(pixels.all { (it ushr 24) == 0xFF })
        assertNull(BlurHash.decode("tooShort", 8, 6))
        assertNull(BlurHash.decode("LEHV6nWB2yk8pyo0adR*.7kCMdn", 8, 6))
    }

    @Test
    fun `durations and clocks read naturally`() {
        assertEquals("2h 12m", formatDuration(132 * 60_000L))
        assertEquals("47m", formatDuration(47 * 60_000L))
        assertEquals("1:02:05", formatClock(3_725_000))
        assertEquals("4:07", formatClock(247_000))
    }

    @Test
    fun `jellyfin ids gain dashes for java UUID`() {
        assertEquals("ef56507d-fdfc-451a-b52d-2390beb3919b", "ef56507dfdfc451ab52d2390beb3919b".toDashedUuid())
    }
}
