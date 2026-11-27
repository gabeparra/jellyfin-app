package dev.gabeparra.shieldfin

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * How fast this device's own AV1 decoder runs on a real clip, flat out, with no
 * screen involved. Push an IVF clip (e.g. 60 s of a House episode, video copied
 * out with `ffmpeg -c copy -f ivf`) to the app's files folder, then:
 *   adb push clip.ivf /sdcard/Android/data/dev.gabeparra.shieldfin/files/av1.ivf
 *   adb shell am instrument -w -e class dev.gabeparra.shieldfin.Av1Benchmark \
 *     dev.gabeparra.shieldfin.test/androidx.test.runner.AndroidJUnitRunner
 * and read the "Av1Benchmark" log. Real time for film is 23.976 fps.
 */
@RunWith(AndroidJUnit4::class)
class Av1Benchmark {
    private class Ivf(val width: Int, val height: Int, val frames: List<ByteArray>)

    private fun readIvf(file: File): Ivf {
        val bytes = file.readBytes()
        val head = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        check(String(bytes, 0, 4) == "DKIF") { "not an IVF file" }
        val headerLen = head.getShort(6).toInt()
        val width = head.getShort(12).toInt() and 0xffff
        val height = head.getShort(14).toInt() and 0xffff
        val frames = ArrayList<ByteArray>()
        var pos = headerLen
        while (pos + 12 <= bytes.size) {
            val size = head.getInt(pos)
            pos += 12
            if (size <= 0 || pos + size > bytes.size) break
            frames += bytes.copyOfRange(pos, pos + size)
            pos += size
        }
        return Ivf(width, height, frames)
    }

    @Test
    fun decodeFlatOut() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.getExternalFilesDir(null), "av1.ivf")
        assumeTrue("no clip at $file", file.exists())
        val clip = readIvf(file)
        val infos = MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos
            .filter { !it.isEncoder && it.supportedTypes.any { t -> t.equals(MediaFormat.MIMETYPE_VIDEO_AV1, true) } }
        infos.forEach { info ->
            val caps = info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AV1)
            val v = caps.videoCapabilities ?: return@forEach
            Log.i(TAG, "decoder ${info.name}: hw=${info.isHardwareAccelerated} sizes=${v.supportedWidths}x${v.supportedHeights} " +
                "fps@1080=${runCatching { v.getAchievableFrameRatesFor(1920, 1080) }.getOrNull()} " +
                "profiles=${caps.profileLevels.joinToString { "${it.profile}/${it.level}" }}")
        }
        val info: MediaCodecInfo = infos.firstOrNull() ?: error("no AV1 decoder on this device")
        Log.i(TAG, "clip: ${clip.width}x${clip.height}, ${clip.frames.size} frames, ${clip.frames.sumOf { it.size } / 1024} KiB")

        val codec = MediaCodec.createByCodecName(info.name)
        codec.configure(MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AV1, clip.width, clip.height), null, null, 0)
        codec.start()
        val out = MediaCodec.BufferInfo()
        var fed = 0
        var decoded = 0
        var inputDone = false
        val t0 = System.nanoTime()
        var lastLog = t0
        while (decoded < clip.frames.size) {
            if (!inputDone) {
                val i = codec.dequeueInputBuffer(2_000)
                if (i >= 0) {
                    if (fed < clip.frames.size) {
                        val data = clip.frames[fed]
                        codec.getInputBuffer(i)!!.apply { clear(); put(data) }
                        codec.queueInputBuffer(i, 0, data.size, fed * 41_708L, 0)
                        fed++
                    } else {
                        codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    }
                }
            }
            val o = codec.dequeueOutputBuffer(out, 2_000)
            if (o >= 0) {
                if (out.size > 0) decoded++
                codec.releaseOutputBuffer(o, false)
                if (out.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            } else if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                Log.i(TAG, "output format: ${codec.outputFormat}")
            }
            val now = System.nanoTime()
            if (now - lastLog > 5_000_000_000L) {
                lastLog = now
                Log.i(TAG, "… $decoded frames, ${"%.1f".format(decoded / ((now - t0) / 1e9))} fps so far")
            }
        }
        val seconds = (System.nanoTime() - t0) / 1e9
        codec.stop()
        codec.release()
        val fps = decoded / seconds
        Log.i(TAG, "RESULT ${info.name}: $decoded frames in ${"%.1f".format(seconds)} s = ${"%.1f".format(fps)} fps " +
            "(${"%.2f".format(fps / 23.976)}x real time for 23.976 fps film)")
    }

    private companion object {
        const val TAG = "Av1Benchmark"
    }
}
