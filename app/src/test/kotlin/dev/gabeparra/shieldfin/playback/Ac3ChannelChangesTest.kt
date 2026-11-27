package dev.gabeparra.shieldfin.playback

import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.extractor.TrackOutput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Headers are the first 16 bytes of real frames from South Park S29E04 (HDTV), around 570.6 s. */
class Ac3ChannelChangesTest {
    private val surround = hex("0b77290b1c30e1c7fcec92400003ffff") // acmod 3/2 + LFE
    private val stereo = hex("0b774d761c3043101392490000701bed") // acmod 2/0

    @Test fun readsChannelsFromRealHeaders() {
        assertEquals(6, Ac3Track.ac3Channels(surround, 16))
        assertEquals(2, Ac3Track.ac3Channels(stereo, 16))
        assertNull(Ac3Track.ac3Channels(ByteArray(16), 16))
        assertNull(Ac3Track.ac3Channels(surround, 4))
    }

    @Test fun eachChannelSwitchIsAFormatChange() {
        val sink = RecordingOutput()
        val track = Ac3Track(sink)
        track.format(ac3(6))
        // 5.1, a two-frame stereo blip, back to 5.1: what the recording does at its ad breaks.
        listOf(surround, surround, stereo, stereo, surround, surround).forEach { track.writeSample(it) }
        assertEquals(listOf(6, 6, 2, 2, 6, 6), sink.sampleChannels)
        assertEquals(listOf(6, 2, 6), sink.formats.map { it.channelCount })
        assertEquals(6 * FRAME, sink.bytes)
    }

    @Test fun startingInsideAStereoPartSetsTheFormatFromTheFrame() {
        val sink = RecordingOutput()
        val track = Ac3Track(sink)
        track.format(ac3(6))
        listOf(stereo, surround).forEach { track.writeSample(it) }
        assertEquals(listOf(2, 6), sink.sampleChannels)
    }

    @Test fun otherCodecsPassUntouched() {
        val sink = RecordingOutput()
        val track = Ac3Track(sink)
        track.format(Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AAC).setChannelCount(6).build())
        listOf(surround, stereo).forEach { track.writeSample(it) }
        assertEquals(listOf(6, 6), sink.sampleChannels)
        assertEquals(1, sink.formats.size)
    }

    private fun ac3(channels: Int) =
        Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AC3).setChannelCount(channels).setSampleRate(48_000).build()

    /** Writes a 1536-byte frame starting with [header] the way MatroskaExtractor does: in a loop. */
    private fun TrackOutput.writeSample(header: ByteArray) {
        val frame = header.copyOf(FRAME)
        val reader = ArrayReader(frame)
        var written = 0
        while (written < FRAME) {
            val n = sampleData(reader, FRAME - written, false)
            written += n
        }
        sampleMetadata(0, C.BUFFER_FLAG_KEY_FRAME, FRAME, 0, null)
    }

    private class ArrayReader(private val data: ByteArray) : DataReader {
        private var pos = 0
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (pos == data.size) return C.RESULT_END_OF_INPUT
            val n = minOf(length, data.size - pos)
            System.arraycopy(data, pos, buffer, offset, n)
            pos += n
            return n
        }
    }

    private class RecordingOutput : TrackOutput {
        val formats = mutableListOf<Format>()
        val sampleChannels = mutableListOf<Int>()
        var bytes = 0

        override fun format(format: Format) {
            // SampleQueue ignores a format equal to the current one.
            if (formats.lastOrNull() != format) formats += format
        }

        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int {
            val n = input.read(ByteArray(length), 0, length)
            bytes += n
            return n
        }

        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
            data.skipBytes(length)
            bytes += length
        }

        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
            sampleChannels += formats.last().channelCount
        }
    }

    private companion object {
        const val FRAME = 1536
        fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }
}
