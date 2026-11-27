package dev.gabeparra.shieldfin.playback

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableBitArray
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.Ac3Util
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.text.SubtitleParser
import java.io.EOFException

/**
 * Gives Dolby Digital (AC3) tracks a new format wherever the stream's channel count changes.
 *
 * TV recordings switch AC3 between 5.1 and stereo at ad breaks, sometimes for only two frames
 * (South Park S29E04 at 570.6 s, 987.0 s, 1306.1 s). FFmpeg's decoder JNI sets up its resampler
 * for the first frame's channel layout and never redoes it, so the first frame with a different
 * layout crashes the app in native code (swr_convert, null pointer). Media3 builds a new decoder
 * on any input format change, so marking each switch as one gives FFmpeg a fresh resampler there.
 * The container's channel count is not trusted: the first frame sets the format too.
 */
@OptIn(UnstableApi::class)
class Ac3ChannelChanges(private val inner: ExtractorsFactory) : ExtractorsFactory {
    override fun createExtractors(): Array<Extractor> = inner.createExtractors().map(::Watched).toTypedArray()

    override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> =
        inner.createExtractors(uri, responseHeaders).map(::Watched).toTypedArray()

    override fun setSubtitleParserFactory(subtitleParserFactory: SubtitleParser.Factory): ExtractorsFactory {
        inner.setSubtitleParserFactory(subtitleParserFactory)
        return this
    }

    @Deprecated("Media3 legacy subtitle path")
    @Suppress("DEPRECATION")
    override fun experimentalSetTextTrackTranscodingEnabled(textTrackTranscodingEnabled: Boolean): ExtractorsFactory {
        inner.experimentalSetTextTrackTranscodingEnabled(textTrackTranscodingEnabled)
        return this
    }

    override fun experimentalSetCodecsToParseWithinGopSampleDependencies(
        codecsToParseWithinGopSampleDependencies: Int,
    ): ExtractorsFactory {
        inner.experimentalSetCodecsToParseWithinGopSampleDependencies(codecsToParseWithinGopSampleDependencies)
        return this
    }

    override fun setParseHagcMetadata(parseHagcMetadata: Boolean): ExtractorsFactory {
        inner.setParseHagcMetadata(parseHagcMetadata)
        return this
    }

    private class Watched(private val extractor: Extractor) : Extractor {
        override fun sniff(input: ExtractorInput) = extractor.sniff(input)
        override fun getSniffFailureDetails() = extractor.sniffFailureDetails
        override fun init(output: ExtractorOutput) = extractor.init(WatchedOutput(output))
        override fun read(input: ExtractorInput, seekPosition: PositionHolder) = extractor.read(input, seekPosition)
        override fun seek(position: Long, timeUs: Long) = extractor.seek(position, timeUs)
        override fun release() = extractor.release()
        override fun getUnderlyingImplementation() = extractor.underlyingImplementation
    }

    private class WatchedOutput(private val output: ExtractorOutput) : ExtractorOutput {
        override fun track(id: Int, type: Int): TrackOutput {
            val track = output.track(id, type)
            return if (type == C.TRACK_TYPE_AUDIO) Ac3Track(track) else track
        }

        override fun endTracks() = output.endTracks()
        override fun seekMap(seekMap: SeekMap) = output.seekMap(seekMap)
    }
}

/** A track output that re-sends the format with each AC3 sample's own channel count when it changes. */
@OptIn(UnstableApi::class)
internal class Ac3Track(private val out: TrackOutput) : TrackOutput {
    private var upstream: Format? = null
    private var sentChannels = Format.NO_VALUE // the channel count downstream has now
    private val head = ByteArray(HEAD_BYTES)
    private var headLength = 0
    private val scratch = ByteArray(HEAD_BYTES)

    private val watching get() = upstream?.sampleMimeType == MimeTypes.AUDIO_AC3

    override fun durationUs(durationUs: Long) = out.durationUs(durationUs)

    override fun format(format: Format) {
        upstream = format
        sentChannels = format.channelCount
        out.format(format)
    }

    override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int {
        if (!watching || sampleDataPart != TrackOutput.SAMPLE_DATA_PART_MAIN || headLength >= HEAD_BYTES) {
            return out.sampleData(input, length, allowEndOfInput, sampleDataPart)
        }
        // Read the start of the sample here, then hand it on. A short write is allowed.
        val read = input.read(scratch, 0, minOf(length, HEAD_BYTES - headLength))
        if (read == C.RESULT_END_OF_INPUT) {
            if (allowEndOfInput) return C.RESULT_END_OF_INPUT
            throw EOFException()
        }
        System.arraycopy(scratch, 0, head, headLength, read)
        headLength += read
        out.sampleData(ParsableByteArray(scratch.copyOf(read)), read, sampleDataPart)
        return read
    }

    override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
        if (watching && sampleDataPart == TrackOutput.SAMPLE_DATA_PART_MAIN && headLength < HEAD_BYTES) {
            val n = minOf(length, HEAD_BYTES - headLength)
            System.arraycopy(data.data, data.position, head, headLength, n)
            headLength += n
        }
        out.sampleData(data, length, sampleDataPart)
    }

    override fun sampleMetadata(
        timeUs: Long,
        flags: Int,
        size: Int,
        offset: Int,
        cryptoData: TrackOutput.CryptoData?,
    ) {
        val format = upstream
        if (format != null && watching && offset == 0 && cryptoData == null) {
            val channels = ac3Channels(head, headLength)
            if (channels != null && channels != sentChannels) {
                sentChannels = channels
                out.format(format.buildUpon().setChannelCount(channels).build())
            }
        }
        headLength = 0
        out.sampleMetadata(timeUs, flags, size, offset, cryptoData)
    }

    companion object {
        private const val HEAD_BYTES = 16

        /** Channels (LFE included) of the AC3 syncframe at the start of [head], or null if it isn't one. */
        fun ac3Channels(head: ByteArray, length: Int): Int? {
            if (length < 8 || head[0] != 0x0B.toByte() || head[1] != 0x77.toByte()) return null
            // bsid above 10 is E-AC3, whose header this does not cover.
            if ((head[5].toInt() and 0xFF) ushr 3 > 10) return null
            return runCatching { Ac3Util.parseAc3SyncframeInfo(ParsableBitArray(head.copyOf(length))).channelCount }
                .getOrNull()
        }
    }
}
