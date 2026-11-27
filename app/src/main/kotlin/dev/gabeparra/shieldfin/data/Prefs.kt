package dev.gabeparra.shieldfin.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

enum class FrameRateMatching { Off, FrameRate, FrameRateAndResolution }

/** What to do when playback enters an intro, recap, credits or preview segment. */
enum class SegmentAction { Off, AskToSkip, AutoSkip }

enum class SubtitleSize(val scale: Float) { Small(0.8f), Medium(1.0f), Large(1.25f), Huge(1.5f) }

data class Settings(
    /** 0 means no limit: always ask the server for the original file. */
    val maxBitrateMbps: Int = 0,
    /** Send Dolby/DTS bitstreams to the TV or receiver when it says it can decode them. */
    val audioPassthrough: Boolean = true,
    /**
     * Decode formats the TV can't take (DTS, TrueHD) on the Shield with FFmpeg, as
     * multichannel PCM, instead of asking the server to transcode the audio.
     */
    val decodeAudioOnDevice: Boolean = true,
    val frameRateMatching: FrameRateMatching = FrameRateMatching.FrameRate,
    val introAction: SegmentAction = SegmentAction.AskToSkip,
    val creditsAction: SegmentAction = SegmentAction.AskToSkip,
    val recapAction: SegmentAction = SegmentAction.AskToSkip,
    val previewAction: SegmentAction = SegmentAction.AskToSkip,
    val autoplayNextEpisode: Boolean = true,
    val nextEpisodeCountdownSeconds: Int = 10,
    val subtitleSize: SubtitleSize = SubtitleSize.Medium,
    val subtitleBackground: Boolean = false,
    /** Render ASS/SSA subtitles with libass (fonts, colors, positioning) instead of as plain text. */
    val styledSubtitles: Boolean = true,
    /** Seek step for left/right on the remote while the controls are hidden. */
    val seekStepSeconds: Int = 10,
    /** Lip sync: positive plays the sound later than the picture. A property of the TV and speakers, so it's kept. */
    val audioDelayMs: Int = 0,
)

private val Context.settingsDataStore by preferencesDataStore("settings")

class Prefs(private val context: Context) {
    private object Keys {
        val maxBitrate = intPreferencesKey("max_bitrate_mbps")
        val passthrough = booleanPreferencesKey("audio_passthrough")
        val decodeOnDevice = booleanPreferencesKey("decode_audio_on_device")
        val frameRate = stringPreferencesKey("frame_rate_matching")
        val intro = stringPreferencesKey("intro_action")
        val credits = stringPreferencesKey("credits_action")
        val recap = stringPreferencesKey("recap_action")
        val preview = stringPreferencesKey("preview_action")
        val autoplay = booleanPreferencesKey("autoplay_next")
        val countdown = intPreferencesKey("next_countdown")
        val subSize = stringPreferencesKey("subtitle_size")
        val audioDelay = intPreferencesKey("audio_delay_ms")
        val subBackground = booleanPreferencesKey("subtitle_background")
        val styledSubs = booleanPreferencesKey("styled_subtitles")
        val seekStep = intPreferencesKey("seek_step")
    }

    val settings: Flow<Settings> = context.settingsDataStore.data.map { it.toSettings() }

    suspend fun current(): Settings = settings.first()

    suspend fun update(transform: (Settings) -> Settings) {
        context.settingsDataStore.edit { prefs ->
            val s = transform(prefs.toSettings())
            prefs[Keys.maxBitrate] = s.maxBitrateMbps
            prefs[Keys.passthrough] = s.audioPassthrough
            prefs[Keys.decodeOnDevice] = s.decodeAudioOnDevice
            prefs[Keys.frameRate] = s.frameRateMatching.name
            prefs[Keys.intro] = s.introAction.name
            prefs[Keys.credits] = s.creditsAction.name
            prefs[Keys.recap] = s.recapAction.name
            prefs[Keys.preview] = s.previewAction.name
            prefs[Keys.autoplay] = s.autoplayNextEpisode
            prefs[Keys.countdown] = s.nextEpisodeCountdownSeconds
            prefs[Keys.subSize] = s.subtitleSize.name
            prefs[Keys.subBackground] = s.subtitleBackground
            prefs[Keys.audioDelay] = s.audioDelayMs
            prefs[Keys.styledSubs] = s.styledSubtitles
            prefs[Keys.seekStep] = s.seekStepSeconds
        }
    }

    private fun Preferences.toSettings(): Settings {
        val d = Settings()
        return Settings(
            maxBitrateMbps = this[Keys.maxBitrate] ?: d.maxBitrateMbps,
            audioPassthrough = this[Keys.passthrough] ?: d.audioPassthrough,
            decodeAudioOnDevice = this[Keys.decodeOnDevice] ?: d.decodeAudioOnDevice,
            frameRateMatching = enumOr(this[Keys.frameRate], d.frameRateMatching),
            introAction = enumOr(this[Keys.intro], d.introAction),
            creditsAction = enumOr(this[Keys.credits], d.creditsAction),
            recapAction = enumOr(this[Keys.recap], d.recapAction),
            previewAction = enumOr(this[Keys.preview], d.previewAction),
            autoplayNextEpisode = this[Keys.autoplay] ?: d.autoplayNextEpisode,
            nextEpisodeCountdownSeconds = this[Keys.countdown] ?: d.nextEpisodeCountdownSeconds,
            subtitleSize = enumOr(this[Keys.subSize], d.subtitleSize),
            subtitleBackground = this[Keys.subBackground] ?: d.subtitleBackground,
            audioDelayMs = this[Keys.audioDelay] ?: d.audioDelayMs,
            styledSubtitles = this[Keys.styledSubs] ?: d.styledSubtitles,
            seekStepSeconds = this[Keys.seekStep] ?: d.seekStepSeconds,
        )
    }

    private inline fun <reified E : Enum<E>> enumOr(name: String?, default: E): E =
        name?.let { n -> enumValues<E>().firstOrNull { it.name == n } } ?: default
}
