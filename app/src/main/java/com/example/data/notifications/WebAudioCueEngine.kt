package com.example.data.notifications

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.example.data.repository.TradingPreferencesRepository
import com.example.domain.audio.AudioCueEvent
import com.example.domain.audio.AudioCueProfile
import com.example.domain.audio.AudioCueSettings
import com.example.domain.audio.AudioWaveform
import com.example.domain.audio.WebAudioCueScriptBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin

/**
 * Synthesizes customizable audio cues using a zero-latency pure-Kotlin PCM [AudioTrack]
 * oscillator engine matching the exact waveform, pitch, multi-note timing, and envelope defined in
 * [WebAudioCueScriptBuilder] — without booting a headless Chromium WebView on app startup.
 */
@Singleton
class WebAudioCueEngine @Inject constructor(
    private val prefsRepository: TradingPreferencesRepository,
    private val appScope: CoroutineScope
) {
    private val lastPlayedAt = ConcurrentHashMap<AudioCueEvent, Long>()

    @Volatile
    private var cachedSettings: AudioCueSettings = AudioCueSettings.DEFAULT

    @Volatile
    private var notificationToneEnabled: Boolean = true

    private val _engineStatus = MutableStateFlow("Native Audio Synth Ready")
    val engineStatus: StateFlow<String> = _engineStatus.asStateFlow()

    init {
        appScope.launch {
            prefsRepository.audioCueSettingsFlow.collect { settings ->
                cachedSettings = settings
            }
        }
        appScope.launch {
            prefsRepository.notificationPreferencesFlow.collect { prefs ->
                notificationToneEnabled = prefs.notificationToneEnabled
            }
        }
    }

    /**
     * Kept for startup compatibility; native PCM synthesis requires no Chromium WebView warm-up.
     */
    fun warmUp(@Suppress("UNUSED_PARAMETER") delayMs: Long = DEFAULT_WARMUP_DELAY_MS) {
        _engineStatus.value = "Native Audio Synth Ready"
    }

    /**
     * Plays the user's configured cue for [event] if enabled, notification tone is on, and any
     * [winProbabilityPercent] threshold passes, with per-event debouncing so rapid bursts don't
     * stack loudly.
     */
    fun playForEvent(
        event: AudioCueEvent,
        winProbabilityPercent: Int? = null,
        bypassDebounce: Boolean = false
    ) {
        if (!notificationToneEnabled) return
        val settings = cachedSettings
        if (!settings.shouldPlay(event, winProbabilityPercent)) return

        val now = System.currentTimeMillis()
        if (!bypassDebounce) {
            val prev = lastPlayedAt[event] ?: 0L
            if (now - prev < DEBOUNCE_MS) return
        }
        lastPlayedAt[event] = now

        val profile = settings.profileFor(event)
        playNativeSynth(profile = profile, masterVolume = settings.masterVolume)
    }

    /**
     * Immediate preview playback used by the Audio Cue customization UI.
     */
    fun previewProfile(profile: AudioCueProfile, masterVolume: Float) {
        if (masterVolume <= 0.01f) return
        playNativeSynth(profile = profile, masterVolume = masterVolume)
    }

    /**
     * Pure-Kotlin PCM oscillator synthesizer matching the exact waveform, pitch, notes, and
     * ADSR envelope without Chromium WebView overhead or startup log noise.
     */
    private fun playNativeSynth(profile: AudioCueProfile, masterVolume: Float) {
        val notes = WebAudioCueScriptBuilder.resolveNotes(profile)
        if (notes.isEmpty()) return
        val clampedVol = masterVolume.coerceIn(0f, 1f)
        if (clampedVol <= 0.01f) return

        appScope.launch(Dispatchers.Default) {
            runCatching {
                val sampleRate = 22_050
                val totalMs = notes.maxOf { it.startOffsetMs + it.durationMs } + 40
                val totalSamples = ((totalMs / 1000.0) * sampleRate).toInt().coerceIn(512, sampleRate * 4)
                val mix = DoubleArray(totalSamples)

                for (note in notes) {
                    val startSample = ((note.startOffsetMs / 1000.0) * sampleRate).toInt()
                    val lenSamples = ((note.durationMs / 1000.0) * sampleRate).toInt().coerceAtLeast(1)
                    val attackSamples = min((0.012 * sampleRate).toInt(), lenSamples / 4).coerceAtLeast(1)
                    val freq = note.frequencyHz
                    for (i in 0 until lenSamples) {
                        val idx = startSample + i
                        if (idx >= totalSamples) break
                        val t = i.toDouble() / sampleRate.toDouble()
                        val phase = (freq * t) % 1.0
                        val rawSample = when (profile.waveform) {
                            AudioWaveform.SINE -> sin(2.0 * PI * phase)
                            AudioWaveform.TRIANGLE -> (2.0 / PI) * asin(sin(2.0 * PI * phase))
                            AudioWaveform.SAWTOOTH -> 2.0 * (phase - floor(phase + 0.5)) * 0.55
                            AudioWaveform.SQUARE -> (if (phase < 0.5) 1.0 else -1.0) * 0.45
                        }
                        val env = if (i < attackSamples) {
                            i.toDouble() / attackSamples.toDouble()
                        } else {
                            val decayProgress = (i - attackSamples).toDouble() / (lenSamples - attackSamples).coerceAtLeast(1).toDouble()
                            (1.0 - decayProgress) * (1.0 - decayProgress)
                        }
                        mix[idx] += rawSample * env * note.gain
                    }
                }

                val pcm = ShortArray(totalSamples) { i ->
                    val scaled = (mix[i] * clampedVol * 0.55).coerceIn(-0.98, 0.98)
                    (scaled * Short.MAX_VALUE).toInt().toShort()
                }

                val bufferBytes = pcm.size * 2
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(bufferBytes)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()

                try {
                    track.write(pcm, 0, pcm.size)
                    track.play()
                    delay(totalMs.toLong() + 60L)
                    track.stop()
                } finally {
                    track.release()
                }
            }.onFailure {
                if (it is CancellationException) throw it
            }
        }
    }

    companion object {
        private const val DEBOUNCE_MS = 1_500L
        private const val DEFAULT_WARMUP_DELAY_MS = 4_000L
    }
}
