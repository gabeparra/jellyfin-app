package dev.gabeparra.shieldfin

import dev.gabeparra.shieldfin.data.LiveTvRepository
import dev.gabeparra.shieldfin.data.deviceInstant
import dev.gabeparra.shieldfin.data.deviceLocal
import dev.gabeparra.shieldfin.playback.providerHlsUrl
import dev.gabeparra.shieldfin.ui.livetv.LiveTvViewModel
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.MediaProtocol
import org.jellyfin.sdk.model.api.MediaSourceInfo
import org.jellyfin.sdk.model.api.MediaSourceType
import org.jellyfin.sdk.model.api.MediaStreamProtocol
import org.jellyfin.sdk.model.api.Video3dFormat
import org.jellyfin.sdk.model.api.VideoType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID

class LiveTvTest {
    private fun channel(name: String, number: String?) =
        BaseItemDto(id = UUID.randomUUID(), name = name, number = number, type = BaseItemKind.TV_CHANNEL)

    @Test
    fun channelsSortByNumberThenName() {
        val list = listOf(channel("Tubi", null), channel("Ten", "10"), channel("Two", "2"), channel("Two point one", "2.1"), channel("Abc", null))
        assertEquals(listOf("Two", "Two point one", "Ten", "Abc", "Tubi"), list.sortedWith(LiveTvRepository.channelOrder).map { it.name })
    }

    @Test
    fun guideStartsOnTheHalfHour() {
        val zone = ZoneId.systemDefault()
        val t = ZonedDateTime.of(2026, 11, 1, 21, 47, 13, 0, zone).toInstant()
        assertEquals(ZonedDateTime.of(2026, 11, 1, 21, 30, 0, 0, zone).toInstant(), LiveTvViewModel.floorToSlot(t))
        val onSlot = ZonedDateTime.of(2026, 11, 1, 22, 0, 0, 0, zone).toInstant()
        assertEquals(onSlot, LiveTvViewModel.floorToSlot(onSlot))
    }

    @Test
    fun sdkDatesAreDeviceLocal() {
        // The SDK hands out local wall-clock times; converting back must give the same instant.
        val t = Instant.parse("2026-11-02T04:00:00Z")
        assertEquals(t, t.deviceLocal().deviceInstant())
    }

    private fun source(path: String, container: String, live: Boolean = true) = MediaSourceInfo(
        protocol = MediaProtocol.HTTP,
        id = "s",
        path = path,
        type = MediaSourceType.DEFAULT,
        container = container,
        isRemote = false,
        readAtNativeFramerate = false,
        ignoreDts = false,
        ignoreIndex = false,
        genPtsInput = false,
        supportsTranscoding = true,
        supportsDirectStream = false,
        supportsDirectPlay = false,
        isInfiniteStream = live,
        useMostCompatibleTranscodingProfile = false,
        requiresOpening = true,
        requiresClosing = true,
        requiresLooping = false,
        supportsProbing = true,
        videoType = VideoType.VIDEO_FILE,
        video3dFormat = Video3dFormat.HALF_SIDE_BY_SIDE,
        mediaStreams = emptyList(),
        mediaAttachments = emptyList(),
        formats = emptyList(),
        hasSegments = false,
        transcodingSubProtocol = MediaStreamProtocol.HLS,
    )

    @Test
    fun providerHlsPlaysDirectly() {
        val url = "https://aegis-cloudfront-1.tubi.video/abc/playlist.m3u8"
        assertEquals(url, providerHlsUrl(source(url, "hls"), "http://192.0.2.10:8096"))
    }

    @Test
    fun serverRelayAndRecordingsAreNotProviderHls() {
        val server = "http://192.0.2.10:8096"
        assertNull(providerHlsUrl(source("$server/LiveTv/LiveStreamFiles/x/stream.m3u8", "hls"), server))
        assertNull(providerHlsUrl(source("http://192.0.2.10:8409/iptv/channel/2.ts", "ts"), server))
        assertNull(providerHlsUrl(source("https://cdn.example.com/movie.m3u8", "hls", live = false), server))
    }
}
