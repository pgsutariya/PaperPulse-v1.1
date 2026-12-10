package com.example.domain.audio

import kotlinx.serialization.Serializable
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Trading & signal events that can trigger a customizable Web Audio API cue.
 */
@Serializable
enum class AudioCueEvent(
    val label: String,
    val subtitle: String
) {
    ORDER_FILLED(
        label = "Order Triggered & Filled",
        subtitle = "Market, limit, SL-M, and bracket order executions"
    ),
    TARGET_HIT(
        label = "Target Profit Hit",
        subtitle = "Fixed target and trailing target profit bookings"
    ),
    STOP_LOSS_HIT(
        label = "Stop-Loss & Square-Off",
        subtitle = "SL, trailing SL, and intraday square-off triggers"
    ),
    HIGH_PROB_SIGNAL(
        label = "High-Probability Signal",
        subtitle = "New signals meeting your win-probability gate & setups"
    ),
    SIGNAL_OUTCOME(
        label = "Signal Target / SL Update",
        subtitle = "Active signals resolving at T1, T2, or Stop Loss"
    ),
    INTRADAY_HIGH_BREAKOUT(
        label = "Intraday High Breakout",
        subtitle = "LTP crosses above the running intraday session high"
    ),
    INTRADAY_LOW_BREAKDOWN(
        label = "Intraday Low Breakdown",
        subtitle = "LTP crosses below the running intraday session low"
    ),
    PRICE_VOLATILITY_SPIKE(
        label = "Price Volatility Spike",
        subtitle = "Rapid LTP surge or drop exceeding your volatility threshold"
    )
}

/**
 * Standard Web Audio API `OscillatorNode.type` waveforms.
 */
@Serializable
enum class AudioWaveform(
    val jsType: String,
    val label: String
) {
    SINE("sine", "Sine"),
    TRIANGLE("triangle", "Triangle"),
    SAWTOOTH("sawtooth", "Sawtooth"),
    SQUARE("square", "Square")
}

/**
 * One synthesized note in a Web Audio API cue sequence.
 */
@Serializable
data class AudioToneNote(
    /** Fundamental frequency in Hz (before user pitch multiplier). */
    val frequencyHz: Double,
    /** Offset from start of cue in milliseconds. */
    val startOffsetMs: Int,
    /** Note duration in milliseconds. */
    val durationMs: Int,
    /** Relative gain for this note (0.0..1.0). */
    val gain: Double = 0.85
)

/**
 * Built-in multi-note audio cue presets synthesized via Web Audio API oscillators.
 */
@Serializable
enum class AudioCuePreset(
    val label: String,
    val defaultWaveform: AudioWaveform,
    val notes: List<AudioToneNote>
) {
    BELL_CHIME(
        label = "Execution Chime",
        defaultWaveform = AudioWaveform.TRIANGLE,
        notes = listOf(
            AudioToneNote(frequencyHz = 880.0, startOffsetMs = 0, durationMs = 110, gain = 0.75),
            AudioToneNote(frequencyHz = 1318.51, startOffsetMs = 90, durationMs = 220, gain = 0.90)
        )
    ),
    PROFIT_FANFARE(
        label = "Profit Fanfare",
        defaultWaveform = AudioWaveform.SINE,
        notes = listOf(
            AudioToneNote(frequencyHz = 523.25, startOffsetMs = 0, durationMs = 100, gain = 0.70),
            AudioToneNote(frequencyHz = 659.25, startOffsetMs = 85, durationMs = 100, gain = 0.78),
            AudioToneNote(frequencyHz = 783.99, startOffsetMs = 170, durationMs = 110, gain = 0.85),
            AudioToneNote(frequencyHz = 1046.50, startOffsetMs = 260, durationMs = 260, gain = 0.95)
        )
    ),
    RISK_WARNING(
        label = "Risk Alert",
        defaultWaveform = AudioWaveform.SAWTOOTH,
        notes = listOf(
            AudioToneNote(frequencyHz = 440.0, startOffsetMs = 0, durationMs = 130, gain = 0.65),
            AudioToneNote(frequencyHz = 349.23, startOffsetMs = 135, durationMs = 140, gain = 0.72),
            AudioToneNote(frequencyHz = 293.66, startOffsetMs = 280, durationMs = 240, gain = 0.80)
        )
    ),
    SONAR_PING(
        label = "Radar Ping",
        defaultWaveform = AudioWaveform.SINE,
        notes = listOf(
            AudioToneNote(frequencyHz = 739.99, startOffsetMs = 0, durationMs = 140, gain = 0.82),
            AudioToneNote(frequencyHz = 1108.73, startOffsetMs = 160, durationMs = 240, gain = 0.92)
        )
    ),
    CRYSTAL_PULSE(
        label = "Crystal Pulse",
        defaultWaveform = AudioWaveform.TRIANGLE,
        notes = listOf(
            AudioToneNote(frequencyHz = 587.33, startOffsetMs = 0, durationMs = 95, gain = 0.72),
            AudioToneNote(frequencyHz = 880.0, startOffsetMs = 80, durationMs = 110, gain = 0.82),
            AudioToneNote(frequencyHz = 1174.66, startOffsetMs = 165, durationMs = 230, gain = 0.90)
        )
    ),
    DESK_BEEP(
        label = "Desk Double-Beep",
        defaultWaveform = AudioWaveform.SQUARE,
        notes = listOf(
            AudioToneNote(frequencyHz = 987.77, startOffsetMs = 0, durationMs = 80, gain = 0.50),
            AudioToneNote(frequencyHz = 1318.51, startOffsetMs = 110, durationMs = 120, gain = 0.55)
        )
    ),
    BREAKOUT_SURGE(
        label = "Breakout Surge",
        defaultWaveform = AudioWaveform.TRIANGLE,
        notes = listOf(
            AudioToneNote(frequencyHz = 659.25, startOffsetMs = 0, durationMs = 85, gain = 0.72),
            AudioToneNote(frequencyHz = 880.0, startOffsetMs = 70, durationMs = 90, gain = 0.80),
            AudioToneNote(frequencyHz = 1318.51, startOffsetMs = 145, durationMs = 110, gain = 0.88),
            AudioToneNote(frequencyHz = 1567.98, startOffsetMs = 235, durationMs = 220, gain = 0.95)
        )
    ),
    BREAKDOWN_DROP(
        label = "Breakdown Drop",
        defaultWaveform = AudioWaveform.SAWTOOTH,
        notes = listOf(
            AudioToneNote(frequencyHz = 698.46, startOffsetMs = 0, durationMs = 90, gain = 0.68),
            AudioToneNote(frequencyHz = 523.25, startOffsetMs = 85, durationMs = 95, gain = 0.74),
            AudioToneNote(frequencyHz = 392.0, startOffsetMs = 175, durationMs = 110, gain = 0.80),
            AudioToneNote(frequencyHz = 311.13, startOffsetMs = 275, durationMs = 230, gain = 0.85)
        )
    ),
    VOLATILITY_SIREN(
        label = "Volatility Pulse",
        defaultWaveform = AudioWaveform.SQUARE,
        notes = listOf(
            AudioToneNote(frequencyHz = 880.0, startOffsetMs = 0, durationMs = 75, gain = 0.55),
            AudioToneNote(frequencyHz = 1174.66, startOffsetMs = 80, durationMs = 75, gain = 0.62),
            AudioToneNote(frequencyHz = 880.0, startOffsetMs = 165, durationMs = 75, gain = 0.55),
            AudioToneNote(frequencyHz = 1318.51, startOffsetMs = 245, durationMs = 160, gain = 0.68)
        )
    ),
    SILENT(
        label = "Muted",
        defaultWaveform = AudioWaveform.SINE,
        notes = emptyList()
    )
}

/**
 * Per-event customizable audio cue configuration.
 */
@Serializable
data class AudioCueProfile(
    val enabled: Boolean = true,
    val preset: AudioCuePreset = AudioCuePreset.BELL_CHIME,
    val waveform: AudioWaveform = preset.defaultWaveform,
    /** Pitch scale in range 0.75f..1.50f. */
    val pitchMultiplier: Float = 1.0f
)

/**
 * Complete user-customizable audio cue settings persisted in DataStore.
 */
@Serializable
data class AudioCueSettings(
    val masterEnabled: Boolean = true,
    /** Master volume in 0.0f..1.0f. */
    val masterVolume: Float = 0.80f,
    /** Minimum signal win-probability percentage required to fire the high-probability audio cue. */
    val minHighProbPercent: Int = 65,
    /** Minimum rapid price swing (%) within the short volatility window to fire a volatility alert. */
    val volatilityThresholdPct: Double = 0.75,
    /** Per-symbol cooldown (seconds) between repeated breakout or volatility sound alerts. */
    val breakoutCooldownSec: Int = 45,
    val orderFilled: AudioCueProfile = AudioCueProfile(
        enabled = true,
        preset = AudioCuePreset.BELL_CHIME,
        waveform = AudioWaveform.TRIANGLE,
        pitchMultiplier = 1.0f
    ),
    val targetHit: AudioCueProfile = AudioCueProfile(
        enabled = true,
        preset = AudioCuePreset.PROFIT_FANFARE,
        waveform = AudioWaveform.SINE,
        pitchMultiplier = 1.0f
    ),
    val stopLossHit: AudioCueProfile = AudioCueProfile(
        enabled = true,
        preset = AudioCuePreset.RISK_WARNING,
        waveform = AudioWaveform.SAWTOOTH,
        pitchMultiplier = 1.0f
    ),
    val highProbSignal: AudioCueProfile = AudioCueProfile(
        enabled = true,
        preset = AudioCuePreset.SONAR_PING,
        waveform = AudioWaveform.SINE,
        pitchMultiplier = 1.0f
    ),
    val signalOutcome: AudioCueProfile = AudioCueProfile(
        enabled = true,
        preset = AudioCuePreset.CRYSTAL_PULSE,
        waveform = AudioWaveform.TRIANGLE,
        pitchMultiplier = 1.0f
    ),
    val intradayHighBreakout: AudioCueProfile = AudioCueProfile(
        enabled = true,
        preset = AudioCuePreset.BREAKOUT_SURGE,
        waveform = AudioWaveform.TRIANGLE,
        pitchMultiplier = 1.0f
    ),
    val intradayLowBreakdown: AudioCueProfile = AudioCueProfile(
        enabled = true,
        preset = AudioCuePreset.BREAKDOWN_DROP,
        waveform = AudioWaveform.SAWTOOTH,
        pitchMultiplier = 1.0f
    ),
    val priceVolatilitySpike: AudioCueProfile = AudioCueProfile(
        enabled = true,
        preset = AudioCuePreset.VOLATILITY_SIREN,
        waveform = AudioWaveform.SQUARE,
        pitchMultiplier = 1.0f
    )
) {
    fun profileFor(event: AudioCueEvent): AudioCueProfile = when (event) {
        AudioCueEvent.ORDER_FILLED -> orderFilled
        AudioCueEvent.TARGET_HIT -> targetHit
        AudioCueEvent.STOP_LOSS_HIT -> stopLossHit
        AudioCueEvent.HIGH_PROB_SIGNAL -> highProbSignal
        AudioCueEvent.SIGNAL_OUTCOME -> signalOutcome
        AudioCueEvent.INTRADAY_HIGH_BREAKOUT -> intradayHighBreakout
        AudioCueEvent.INTRADAY_LOW_BREAKDOWN -> intradayLowBreakdown
        AudioCueEvent.PRICE_VOLATILITY_SPIKE -> priceVolatilitySpike
    }

    fun withProfile(event: AudioCueEvent, profile: AudioCueProfile): AudioCueSettings = when (event) {
        AudioCueEvent.ORDER_FILLED -> copy(orderFilled = profile)
        AudioCueEvent.TARGET_HIT -> copy(targetHit = profile)
        AudioCueEvent.STOP_LOSS_HIT -> copy(stopLossHit = profile)
        AudioCueEvent.HIGH_PROB_SIGNAL -> copy(highProbSignal = profile)
        AudioCueEvent.SIGNAL_OUTCOME -> copy(signalOutcome = profile)
        AudioCueEvent.INTRADAY_HIGH_BREAKOUT -> copy(intradayHighBreakout = profile)
        AudioCueEvent.INTRADAY_LOW_BREAKDOWN -> copy(intradayLowBreakdown = profile)
        AudioCueEvent.PRICE_VOLATILITY_SPIKE -> copy(priceVolatilitySpike = profile)
    }

    /**
     * Evaluates whether an audio cue should fire for [event] given an optional [winProbabilityPercent].
     */
    fun shouldPlay(event: AudioCueEvent, winProbabilityPercent: Int? = null): Boolean {
        if (!masterEnabled || masterVolume <= 0.01f) return false
        val profile = profileFor(event)
        if (!profile.enabled || profile.preset == AudioCuePreset.SILENT || profile.preset.notes.isEmpty()) {
            return false
        }
        if (event == AudioCueEvent.HIGH_PROB_SIGNAL && winProbabilityPercent != null) {
            return winProbabilityPercent >= minHighProbPercent
        }
        return true
    }

    companion object {
        val DEFAULT = AudioCueSettings()
        val HIGH_PROB_THRESHOLDS = listOf(55, 60, 65, 70, 75, 80)
        val VOLATILITY_THRESHOLDS_PCT = listOf(0.35, 0.50, 0.75, 1.0, 1.5, 2.0)
    }
}

/**
 * Builds the self-contained Web Audio API HTML/JS synth document and validated JS playback calls.
 */
object WebAudioCueScriptBuilder {

    const val BASE_URL = "https://paperpulse.local/"

    /**
     * Produces the resolved note list after applying pitch clamping and frequency bounds.
     */
    fun resolveNotes(profile: AudioCueProfile): List<AudioToneNote> {
        val pitch = profile.pitchMultiplier.coerceIn(0.75f, 1.50f).toDouble()
        return profile.preset.notes.map { note ->
            note.copy(
                frequencyHz = (note.frequencyHz * pitch).coerceIn(120.0, 4200.0),
                startOffsetMs = note.startOffsetMs.coerceAtLeast(0),
                durationMs = note.durationMs.coerceIn(30, 1500),
                gain = note.gain.coerceIn(0.05, 1.0)
            )
        }
    }

    /**
     * Builds the JavaScript call executed inside the Web Audio API synthesizer WebView.
     */
    fun buildPlayJsCall(profile: AudioCueProfile, masterVolume: Float): String? {
        if (profile.preset == AudioCuePreset.SILENT) return null
        val notes = resolveNotes(profile)
        if (notes.isEmpty()) return null
        val clampedVol = masterVolume.coerceIn(0.0f, 1.0f)
        val notesJson = notes.joinToString(prefix = "[", postfix = "]") { n ->
            String.format(
                Locale.US,
                "{\"freq\":%.2f,\"offsetMs\":%d,\"durationMs\":%d,\"gain\":%.3f}",
                n.frequencyHz,
                n.startOffsetMs,
                n.durationMs,
                n.gain
            )
        }
        return String.format(
            Locale.US,
            "window.playPaperPulseCue && window.playPaperPulseCue(%s, %.3f, %s);",
            "\"${profile.waveform.jsType}\"",
            clampedVol,
            notesJson
        )
    }

    /**
     * Minimal, zero-network HTML/JS host powered by the browser Web Audio API
     * (`AudioContext`, `OscillatorNode`, `BiquadFilterNode`, `GainNode` with smooth ADSR envelopes).
     */
    val synthHostHtml: String = """
        <!DOCTYPE html>
        <html>
        <head><meta charset="utf-8"><title>PaperPulse Web Audio Engine</title></head>
        <body>
        <script>
        (function() {
            var ctx = null;
            function ensureContext() {
                var AudioCtx = window.AudioContext || window.webkitAudioContext;
                if (!AudioCtx) return null;
                if (!ctx) {
                    ctx = new AudioCtx();
                }
                if (ctx.state === 'suspended' && typeof ctx.resume === 'function') {
                    ctx.resume().catch(function() {});
                }
                return ctx;
            }

            window.isPaperPulseAudioReady = function() {
                return !!(window.AudioContext || window.webkitAudioContext);
            };

            window.playPaperPulseCue = function(waveform, masterVolume, notes) {
                var audioCtx = ensureContext();
                if (!audioCtx || !Array.isArray(notes) || notes.length === 0) return false;
                var vol = Math.max(0, Math.min(1, Number(masterVolume) || 0));
                if (vol <= 0.005) return false;

                var now = audioCtx.currentTime + 0.015;
                var masterGain = audioCtx.createGain();
                masterGain.gain.setValueAtTime(vol * 0.65, now);

                // Gentle low-pass filter softens harsh upper harmonics on square/sawtooth waves.
                var filter = audioCtx.createBiquadFilter();
                filter.type = 'lowpass';
                filter.frequency.setValueAtTime(waveform === 'square' || waveform === 'sawtooth' ? 2800 : 6500, now);

                filter.connect(masterGain);
                masterGain.connect(audioCtx.destination);

                var validWave = (waveform === 'sine' || waveform === 'triangle' || waveform === 'sawtooth' || waveform === 'square')
                    ? waveform : 'sine';

                notes.forEach(function(n) {
                    var start = now + Math.max(0, (Number(n.offsetMs) || 0) / 1000);
                    var dur = Math.max(0.03, (Number(n.durationMs) || 120) / 1000);
                    var end = start + dur;
                    var peak = Math.max(0.02, Math.min(1, Number(n.gain) || 0.8));

                    var osc = audioCtx.createOscillator();
                    var env = audioCtx.createGain();

                    osc.type = validWave;
                    osc.frequency.setValueAtTime(Math.max(120, Math.min(4200, Number(n.freq) || 440)), start);

                    // Click-free attack and smooth exponential decay envelope
                    env.gain.setValueAtTime(0.0001, start);
                    env.gain.linearRampToValueAtTime(peak, start + Math.min(0.014, dur * 0.2));
                    env.gain.exponentialRampToValueAtTime(0.0001, end);

                    osc.connect(env);
                    env.connect(filter);

                    osc.start(start);
                    osc.stop(end + 0.02);
                });
                return true;
            };
        })();
        </script>
        </body>
        </html>
    """.trimIndent()
}
