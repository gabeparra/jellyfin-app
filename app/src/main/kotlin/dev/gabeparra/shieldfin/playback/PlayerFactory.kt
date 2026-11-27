package dev.gabeparra.shieldfin.playback

import android.content.Context
import android.media.AudioFormat
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.Renderer
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioCapabilities
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.ts.TsExtractor
import dev.gabeparra.shieldfin.data.Settings
import io.github.peerless2012.ass.media.AssHandler
import io.github.peerless2012.ass.media.factory.AssRenderersFactory
import io.github.peerless2012.ass.media.kt.withAssMkvSupport
import io.github.peerless2012.ass.media.parser.AssSubtitleParserFactory
import io.github.peerless2012.ass.media.type.AssRenderType
import okhttp3.OkHttpClient

/** A configured player and, when styled subtitles are on, the libass handler drawing them. */
class PlayerBundle(val player: ExoPlayer, val ass: AssHandler?, val sync: SyncOffsets) {
    fun release() {
        player.release()
        ass?.release()
    }
}

/**
 * Renderers that take the TV's bitstream formats as passthrough, decode the
 * rest with the platform decoders, and fall back to Jellyfin's FFmpeg build
 * for what Android can't decode (DTS, TrueHD): EXTENSION_RENDERER_MODE_ON
 * means FFmpeg is used only when no platform renderer handles the format.
 */
@OptIn(UnstableApi::class)
private class ShieldRenderersFactory(
    context: Context,
    private val passthrough: Boolean,
    private val sync: SyncOffsets,
) : DefaultRenderersFactory(context) {
    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioOutputPlaybackParams: Boolean,
    ): AudioSink? {
        val sink = if (passthrough) {
            super.buildAudioSink(context, enableFloatOutput, enableAudioOutputPlaybackParams) ?: return null
        } else {
            // No context: the sink assumes PCM-only output, so everything is decoded here.
            @Suppress("DEPRECATION")
            DefaultAudioSink.Builder()
                .setAudioCapabilities(AudioCapabilities.DEFAULT_AUDIO_CAPABILITIES)
                .setEnableFloatOutput(enableFloatOutput)
                .build()
        }
        return OffsetAudioSink(sink, sync)
    }

    override fun buildTextRenderers(
        context: Context,
        output: TextOutput,
        outputLooper: Looper,
        extensionRendererMode: Int,
        out: ArrayList<Renderer>,
    ) {
        val built = ArrayList<Renderer>()
        super.buildTextRenderers(context, output, outputLooper, extensionRendererMode, built)
        built.mapTo(out) { DelayedSubtitleRenderer(it, sync) }
    }
}

@OptIn(UnstableApi::class)
class PlayerFactory(private val context: Context, private val okHttp: OkHttpClient) {
    fun create(settings: Settings): PlayerBundle {
        val ass = if (settings.styledSubtitles) AssHandler(AssRenderType.OVERLAY_OPEN_GL) else null

        // No call timeout: a paused stream's connection can sit idle for a long time.
        val http = OkHttpDataSource.Factory(okHttp.newBuilder().callTimeout(java.time.Duration.ZERO).build())
        val dataSource = DefaultDataSource.Factory(context, http)
        val extractors = DefaultExtractorsFactory()
            .setConstantBitrateSeekingEnabled(true)
            .setConstantBitrateSeekingAlwaysEnabled(true)
            .setTsExtractorTimestampSearchBytes(TsExtractor.DEFAULT_TIMESTAMP_SEARCH_BYTES * 3)

        // FFmpeg decodes AC3 when the TV can't take it as bitstream; see Ac3ChannelChanges.
        val ffmpegAc3 = settings.decodeAudioOnDevice &&
            !(settings.audioPassthrough && DeviceCapabilities(context).canPassthrough(AudioFormat.ENCODING_AC3))
        fun watched(factory: ExtractorsFactory) = if (ffmpegAc3) Ac3ChannelChanges(factory) else factory

        val mediaSources = if (ass != null) {
            val parser = AssSubtitleParserFactory(ass)
            DefaultMediaSourceFactory(dataSource, watched(extractors.withAssMkvSupport(parser, ass)))
                .setSubtitleParserFactory(parser)
        } else {
            DefaultMediaSourceFactory(dataSource, watched(extractors))
        }

        val sync = SyncOffsets(settings.audioDelayMs)
        val baseRenderers = ShieldRenderersFactory(context, settings.audioPassthrough, sync)
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(
                if (settings.decodeAudioOnDevice) DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
                else DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF,
            )
        val renderers = if (ass != null) AssRenderersFactory(ass, baseRenderers) else baseRenderers

        val trackSelector = DefaultTrackSelector(context).apply {
            setParameters(
                buildUponParameters()
                    // Re-pick tracks when the receiver or TV is switched and its formats change.
                    .setAllowInvalidateSelectionsOnRendererCapabilitiesChange(true)
                    // Keep every audio track selectable even when it needs FFmpeg.
                    .setExceedRendererCapabilitiesIfNecessary(true),
            )
        }

        // A 4K remux peaks near 100 Mbps; ~160 MB is 12+ seconds of it, enough to ride out Wi-Fi dips.
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(30_000, 120_000, 2_500, 5_000)
            .setTargetBufferBytes(160 * 1024 * 1024)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()

        val player = ExoPlayer.Builder(context)
            .setRenderersFactory(renderers)
            .setMediaSourceFactory(mediaSources)
            .setTrackSelector(trackSelector)
            .setLoadControl(loadControl)
            .setSeekBackIncrementMs(settings.seekStepSeconds * 1000L)
            .setSeekForwardIncrementMs(settings.seekStepSeconds * 1000L)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
        // The display mode is switched by DisplayModeSwitcher, which knows the content's real frame rate.
        player.videoChangeFrameRateStrategy = C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF
        ass?.init(player)
        return PlayerBundle(player, ass, sync)
    }
}
