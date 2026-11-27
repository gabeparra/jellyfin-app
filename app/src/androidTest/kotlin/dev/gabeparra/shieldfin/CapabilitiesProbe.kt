package dev.gabeparra.shieldfin

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.gabeparra.shieldfin.data.Settings
import dev.gabeparra.shieldfin.playback.DeviceCapabilities
import dev.gabeparra.shieldfin.playback.DeviceProfileFactory
import kotlinx.serialization.json.Json
import org.jellyfin.sdk.model.api.DeviceProfile
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Reads what this device can decode and pass through, and the profile that
 * produces, without opening any screen. Run it on a TV with:
 *   ./gradlew :app:connectedDebugAndroidTest   (or am instrument, see README)
 * and read the "CapabilitiesProbe" log.
 */
@RunWith(AndroidJUnit4::class)
class CapabilitiesProbe {
    @Test
    fun probe() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val device = DeviceCapabilities(context)
        device.summary().forEach { (k, v) -> Log.i(TAG, "$k: $v") }
        val caps = DeviceProfileFactory.capabilitiesOf(device)
        Log.i(TAG, "capabilities: $caps")
        Log.i(TAG, "unsupported HEVC ranges: ${DeviceProfileFactory.unsupportedHevcRanges(caps)}")
        val profile = DeviceProfileFactory.build(caps, Settings())
        Log.i(TAG, "direct play: " + profile.directPlayProfiles.joinToString { "${it.container} | ${it.videoCodec} | ${it.audioCodec}" })
        Log.i(TAG, "profile bytes: ${Json.encodeToString(DeviceProfile.serializer(), profile).length}")

        // Every source of passthrough truth the platform offers, side by side.
        val attrs = android.media.AudioAttributes.Builder()
            .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MOVIE)
            .build()
        val encodings = mapOf(
            "AC3" to android.media.AudioFormat.ENCODING_AC3,
            "E_AC3" to android.media.AudioFormat.ENCODING_E_AC3,
            "E_AC3_JOC" to android.media.AudioFormat.ENCODING_E_AC3_JOC,
            "DTS" to android.media.AudioFormat.ENCODING_DTS,
            "DTS_HD" to android.media.AudioFormat.ENCODING_DTS_HD,
            "TRUEHD" to android.media.AudioFormat.ENCODING_DOLBY_TRUEHD,
        )
        val masks = mapOf(
            "stereo" to android.media.AudioFormat.CHANNEL_OUT_STEREO,
            "5.1" to android.media.AudioFormat.CHANNEL_OUT_5POINT1,
            "7.1" to android.media.AudioFormat.CHANNEL_OUT_7POINT1_SURROUND,
        )
        encodings.forEach { (name, enc) ->
            val results = masks.map { (mname, mask) ->
                val fmt = android.media.AudioFormat.Builder().setEncoding(enc).setChannelMask(mask).setSampleRate(48_000).build()
                "$mname=${android.media.AudioTrack.isDirectPlaybackSupported(fmt, attrs)}"
            }
            Log.i(TAG, "isDirectPlaybackSupported $name: ${results.joinToString()}")
        }
        val am = context.getSystemService(android.media.AudioManager::class.java)
        am.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS).forEach { d ->
            Log.i(TAG, "output device type=${d.type} name=${d.productName} encodings=${d.encodings.toList()} channelCounts=${d.channelCounts.toList()} sampleRates=${d.sampleRates.toList()}")
        }
        Log.i(TAG, "surround setting=${android.provider.Settings.Global.getString(context.contentResolver, "encoded_surround_output")}")
    }

    private companion object {
        const val TAG = "CapabilitiesProbe"
    }
}
