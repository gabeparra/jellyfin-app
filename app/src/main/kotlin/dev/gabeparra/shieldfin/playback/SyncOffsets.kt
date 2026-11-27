package dev.gabeparra.shieldfin.playback

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import java.util.concurrent.atomic.AtomicLong

/**
 * Lip-sync and subtitle timing, adjustable while playing. Positive audio delay
 * plays the sound later than the picture (for a TV whose picture lags a soundbar,
 * the opposite is usually needed); positive subtitle delay shows subtitles later.
 */
class SyncOffsets(audioDelayMs: Int = 0) {
    val audioUs = AtomicLong(audioDelayMs * 1000L)
    val subtitleUs = AtomicLong(0)
}

/**
 * The audio sink is the player's clock: video frames are shown when the clock
 * reaches their time. Reporting the clock [SyncOffsets.audioUs] ahead makes the
 * picture run ahead of the sound, i.e. the sound arrives that much later.
 */
@OptIn(UnstableApi::class)
class OffsetAudioSink(sink: AudioSink, private val offsets: SyncOffsets) : ForwardingAudioSink(sink) {
    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
        val position = super.getCurrentPositionUs(sourceEnded)
        return if (position == AudioSink.CURRENT_POSITION_NOT_SET) position else position + offsets.audioUs.get()
    }
}

/**
 * Wraps a subtitle renderer so it renders as if the playback position were
 * [SyncOffsets.subtitleUs] earlier: cues show that much later (or earlier, for a
 * negative delay). Works for every subtitle the player renders as cues: SRT,
 * VTT, PGS and DVD, embedded or external. Styled ASS goes through libass instead.
 */
@OptIn(UnstableApi::class)
class DelayedSubtitleRenderer(private val inner: Renderer, private val offsets: SyncOffsets) : Renderer by inner {
    override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
        inner.render(positionUs - offsets.subtitleUs.get(), elapsedRealtimeUs)
    }
}
