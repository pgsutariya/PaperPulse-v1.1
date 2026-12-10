package com.example.data.notifications

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.data.repository.TradingPreferencesRepository
import com.example.domain.audio.AudioCueEvent
import com.example.domain.audio.AudioCueProfile
import com.example.domain.audio.AudioCueSettings
import com.example.domain.audio.AudioWaveform
import com.example.domain.audio.WebAudioCueScriptBuilder
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin

/**
 * Synthesizes customizable audio cues using the Web Audio API (`AudioContext` + `OscillatorNode` +
 * `BiquadFilterNode` + `GainNode`) hosted inside an off-screen headless `WebView`, with an
 * automatic native PCM `AudioTrack` fallback if WebView is unavailable or still initializing.
 */
@Singleton
class WebAudioCueEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val prefsRepository: TradingPreferencesRepository,
    private val appScope: CoroutineScope
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val lastPlayedAt = ConcurrentHashMap<AudioCueEvent, Long>()
    private val warmupScheduled = AtomicBoolean(false)

    @Volatile
    private var cachedSettings: AudioCueSettings = AudioCueSettings.DEFAULT

    @Volatile
    private var webView: WebView? = null

    @Volatile
    private var webAudioPageReady: Boolean = false

    @Volatile
    private var webViewInitAttempted: Boolean = false

    private val _engineStatus = MutableStateFlow("Web Audio API Standby")
    val engineStatus: StateFlow<String> = _engineStatus.asStateFlow()

    init {
        appScope.launch {
            prefsRepository.audioCueSettingsFlow.collect { settings ->
                cachedSettings = settings
            }
        }
    }

    /**
     * Schedules headless Web Audio API WebView warm-up after [delayMs] and once the main thread's
     * message queue is idle, so Chromium's cold start never blocks MainActivity's first frame draw
     * or SurfaceSyncGroup transaction.
     */
    fun warmUp(delayMs: Long = DEFAULT_WARMUP_DELAY_MS) {
        if (webViewInitAttempted) return
        if (!warmupScheduled.compareAndSet(false, true)) return
        mainHandler.postDelayed({
            if (webViewInitAttempted) return@postDelayed
            runCatching {
                Looper.myQueue().addIdleHandler {
                    initWebViewOnMain()
                    false
                }
            }.onFailure {
                initWebViewOnMain()
            }
        }, delayMs.coerceAtLeast(0L))
    }

    /**
     * Plays the user's configured cue for [event] if enabled and passing any [winProbabilityPercent]
     * threshold, with per-event debouncing so rapid bursts don't stack loudly.
     */
    fun playForEvent(
        event: AudioCueEvent,
        winProbabilityPercent: Int? = null,
        bypassDebounce: Boolean = false
    ) {
        val settings = cachedSettings
        if (!settings.shouldPlay(event, winProbabilityPercent)) return

        val now = System.currentTimeMillis()
        if (!bypassDebounce) {
            val prev = lastPlayedAt[event] ?: 0L
            if (now - prev < DEBOUNCE_MS) return
        }
        lastPlayedAt[event] = now

        val profile = settings.profileFor(event)
        playProfile(profile = profile, masterVolume = settings.masterVolume)
    }

    /**
     * Immediate preview playback used by the Audio Cue customization UI.
     */
    fun previewProfile(profile: AudioCueProfile, masterVolume: Float) {
        if (masterVolume <= 0.01f) return
        playProfile(profile = profile, masterVolume = masterVolume)
    }

    private fun playProfile(profile: AudioCueProfile, masterVolume: Float) {
        val jsCall = WebAudioCueScriptBuilder.buildPlayJsCall(profile, masterVolume) ?: return
        val view = webView
        if (view != null && webAudioPageReady) {
            mainHandler.post {
                runCatching {
                    view.evaluateJavascript(jsCall) { result ->
                        if (result == "false" || result == "null") {
                            playNativeFallback(profile, masterVolume)
                        }
                    }
                }.onFailure {
                    playNativeFallback(profile, masterVolume)
                }
            }
        } else {
            // Play immediately via zero-latency native PCM synth without stalling the UI thread
            // on synchronous WebView construction; warm up WebView gently in the background.
            playNativeFallback(profile, masterVolume)
            if (!webViewInitAttempted) {
                warmUp(delayMs = EARLY_CUE_WARMUP_DELAY_MS)
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun initWebViewOnMain() {
        if (webViewInitAttempted) return
        webViewInitAttempted = true
        runCatching {
            val wv = WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.mediaPlaybackRequiresUserGesture = false
                settings.cacheMode = WebSettings.LOAD_NO_CACHE
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        webAudioPageReady = true
                        _engineStatus.value = "Web Audio API Ready"
                    }
                }
                loadDataWithBaseURL(
                    WebAudioCueScriptBuilder.BASE_URL,
                    WebAudioCueScriptBuilder.synthHostHtml,
                    "text/html",
                    "UTF-8",
                    null
                )
            }
            webView = wv
        }.onFailure {
            webAudioPageReady = false
            _engineStatus.value = "Native Audio Synth Fallback"
        }
    }

    /**
     * Pure-Kotlin PCM oscillator fallback matching the exact same waveform, pitch, notes, and
     * envelope when headless WebView is unavailable (e.g., first millisecond before page load or
     * WebView-restricted environments).
     */
    private fun playNativeFallback(profile: AudioCueProfile, masterVolume: Float) {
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

                // try/finally, not a trailing release(): runCatching swallows whatever write(),
                // play() or the wait throws, so without this an AudioTrack — a native resource —
                // would leak silently on every failure. delay() rather than Thread.sleep() because
                // this runs on Dispatchers.Default, which is sized to the CPU count and shared
                // with the scan loop and the chart recompute; blocking one of those threads for
                // the length of a cue puts that work behind the sound.
                try {
                    track.write(pcm, 0, pcm.size)
                    track.play()
                    delay(totalMs.toLong() + 60L)
                    track.stop()
                } finally {
                    track.release()
                }
            }.onFailure {
                // runCatching catches CancellationException too; swallowing it would leave this
                // coroutine completing normally after its scope was cancelled.
                if (it is CancellationException) throw it
            }
        }
    }

    companion object {
        private const val DEBOUNCE_MS = 1_500L
        private const val DEFAULT_WARMUP_DELAY_MS = 4_000L
        private const val EARLY_CUE_WARMUP_DELAY_MS = 1_500L
    }
}
