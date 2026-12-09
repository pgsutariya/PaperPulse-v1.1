package com.example.domain.audio

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioCueModelsTest {

    @Test
    fun shouldPlay_respectsMasterToggleVolumeAndEventSwitch() {
        val defaults = AudioCueSettings.DEFAULT
        assertTrue(defaults.shouldPlay(AudioCueEvent.ORDER_FILLED))
        assertTrue(defaults.shouldPlay(AudioCueEvent.TARGET_HIT))
        assertTrue(defaults.shouldPlay(AudioCueEvent.STOP_LOSS_HIT))

        assertFalse(defaults.copy(masterEnabled = false).shouldPlay(AudioCueEvent.ORDER_FILLED))
        assertFalse(defaults.copy(masterVolume = 0f).shouldPlay(AudioCueEvent.ORDER_FILLED))

        val mutedOrders = defaults.withProfile(
            AudioCueEvent.ORDER_FILLED,
            defaults.orderFilled.copy(enabled = false)
        )
        assertFalse(mutedOrders.shouldPlay(AudioCueEvent.ORDER_FILLED))
        assertTrue(mutedOrders.shouldPlay(AudioCueEvent.TARGET_HIT))

        val silentPreset = defaults.withProfile(
            AudioCueEvent.TARGET_HIT,
            defaults.targetHit.copy(preset = AudioCuePreset.SILENT)
        )
        assertFalse(silentPreset.shouldPlay(AudioCueEvent.TARGET_HIT))
    }

    @Test
    fun shouldPlay_enforcesHighProbabilitySignalThreshold() {
        val settings = AudioCueSettings.DEFAULT.copy(minHighProbPercent = 70)

        assertFalse(settings.shouldPlay(AudioCueEvent.HIGH_PROB_SIGNAL, winProbabilityPercent = 64))
        assertFalse(settings.shouldPlay(AudioCueEvent.HIGH_PROB_SIGNAL, winProbabilityPercent = 69))
        assertTrue(settings.shouldPlay(AudioCueEvent.HIGH_PROB_SIGNAL, winProbabilityPercent = 70))
        assertTrue(settings.shouldPlay(AudioCueEvent.HIGH_PROB_SIGNAL, winProbabilityPercent = 82))
        // Non-signal events ignore signal threshold
        assertTrue(settings.shouldPlay(AudioCueEvent.ORDER_FILLED, winProbabilityPercent = 40))
    }

    @Test
    fun scriptBuilder_appliesPitchScalingAndBuildsValidWebAudioCall() {
        val profile = AudioCueProfile(
            enabled = true,
            preset = AudioCuePreset.SONAR_PING,
            waveform = AudioWaveform.TRIANGLE,
            pitchMultiplier = 1.25f
        )
        val resolved = WebAudioCueScriptBuilder.resolveNotes(profile)
        assertEquals(2, resolved.size)
        assertEquals(739.99 * 1.25, resolved[0].frequencyHz, 0.5)

        val js = WebAudioCueScriptBuilder.buildPlayJsCall(profile, masterVolume = 0.75f)
        assertNotNull(js)
        assertTrue(js!!.contains("window.playPaperPulseCue"))
        assertTrue(js.contains("\"triangle\""))
        assertTrue(js.contains("0.750"))

        val silentJs = WebAudioCueScriptBuilder.buildPlayJsCall(
            profile.copy(preset = AudioCuePreset.SILENT),
            masterVolume = 0.8f
        )
        assertNull(silentJs)
    }

    @Test
    fun synthHostHtml_containsWebAudioApiPrimitives() {
        val html = WebAudioCueScriptBuilder.synthHostHtml
        assertTrue(html.contains("AudioContext"))
        assertTrue(html.contains("createOscillator"))
        assertTrue(html.contains("createGain"))
        assertTrue(html.contains("createBiquadFilter"))
        assertTrue(html.contains("playPaperPulseCue"))
    }

    @Test
    fun audioCueSettings_serializesAndDeserializesCleanly() {
        val custom = AudioCueSettings.DEFAULT.copy(
            masterVolume = 0.62f,
            minHighProbPercent = 75,
            orderFilled = AudioCueProfile(
                enabled = true,
                preset = AudioCuePreset.DESK_BEEP,
                waveform = AudioWaveform.SQUARE,
                pitchMultiplier = 1.15f
            )
        )
        val json = Json { ignoreUnknownKeys = true }
        val encoded = json.encodeToString(AudioCueSettings.serializer(), custom)
        val decoded = json.decodeFromString(AudioCueSettings.serializer(), encoded)
        assertEquals(custom, decoded)
    }
}
