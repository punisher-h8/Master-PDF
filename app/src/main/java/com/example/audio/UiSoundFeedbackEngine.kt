package com.example.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.View
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

private const val TAG = "UiSoundFeedbackEngine"
private const val SAMPLE_RATE = 44100

enum class UiSoundType {
    /** Soft glassy tap for cards, buttons, and general taps */
    TAP,
    /** Smooth upward wood/marimba tick for tabs, folders, and navigation */
    NAV,
    /** Crisp mechanical switch pop for toggles, chips, and theme changes */
    TOGGLE,
    /** Gentle dual-note harmonic chime for favorites, saves, and completions */
    SUCCESS
}

/**
 * Zero-permission, ultra-low-latency synthesized UI sound & haptic feedback controller.
 * Pre-generates short, warm acoustic PCM waveforms in memory and plays them asynchronously
 * via AudioTrack so taps feel crisp, subtle, and responsive on every Android device.
 */
class UiSoundFeedbackEngine(context: Context) {

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lastPlayedAtMs = AtomicLong(0L)

    @Volatile
    var soundEnabled: Boolean = true

    @Volatile
    var hapticEnabled: Boolean = true

    @Volatile
    var visualEffectsEnabled: Boolean = true

    private val soundBuffers: Map<UiSoundType, ShortArray> by lazy {
        mapOf(
            UiSoundType.TAP to synthesizeTapPcm(),
            UiSoundType.NAV to synthesizeNavPcm(),
            UiSoundType.TOGGLE to synthesizeTogglePcm(),
            UiSoundType.SUCCESS to synthesizeSuccessPcm()
        )
    }

    /**
     * Plays a synthesized UI sound and triggers subtle haptic feedback if enabled.
     * Debounces rapid overlapping clicks (e.g., global tap + button handler) within 55ms
     * unless [forcePriority] is true (e.g., SUCCESS/NAV/TOGGLE semantic clicks).
     */
    fun trigger(
        type: UiSoundType = UiSoundType.TAP,
        view: View? = null,
        forcePriority: Boolean = type != UiSoundType.TAP
    ) {
        val now = System.currentTimeMillis()
        val prev = lastPlayedAtMs.get()
        if (!forcePriority && (now - prev) < 65L) {
            return
        }
        if (forcePriority && (now - prev) < 28L) {
            return
        }
        lastPlayedAtMs.set(now)

        if (hapticEnabled && view != null) {
            performHaptic(view, type)
        }

        if (!soundEnabled) return
        if (isDeviceMuted()) return

        scope.launch {
            playPcm(soundBuffers[type] ?: return@launch)
        }
    }

    private fun performHaptic(view: View, type: UiSoundType) {
        val flag = when (type) {
            UiSoundType.TAP -> HapticFeedbackConstants.CLOCK_TICK
            UiSoundType.NAV -> HapticFeedbackConstants.KEYBOARD_TAP
            UiSoundType.TOGGLE -> HapticFeedbackConstants.CLOCK_TICK
            UiSoundType.SUCCESS -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                HapticFeedbackConstants.CONFIRM
            } else {
                HapticFeedbackConstants.VIRTUAL_KEY
            }
        }
        runCatching {
            view.performHapticFeedback(
                flag,
                HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING
            )
        }
    }

    private fun isDeviceMuted(): Boolean {
        val am = audioManager ?: return false
        return am.ringerMode != AudioManager.RINGER_MODE_NORMAL ||
            am.getStreamVolume(AudioManager.STREAM_MUSIC) == 0
    }

    private fun playPcm(samples: ShortArray) {
        val byteCount = samples.size * 2
        var track: AudioTrack? = null
        try {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val format = AudioFormat.Builder()
                .setSampleRate(SAMPLE_RATE)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()

            track = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(format)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(byteCount)
                .build()

            // A MODE_STATIC track reports STATE_NO_STATIC_DATA until its data is written, so the
            // old "state != STATE_INITIALIZED" check before write() released every sound unplayed.
            if (track.state == AudioTrack.STATE_UNINITIALIZED) {
                return
            }
            val written = track.write(samples, 0, samples.size)
            if (written <= 0 || track.state != AudioTrack.STATE_INITIALIZED) {
                Log.w(TAG, "Sound not ready (written=$written, state=${track.state})")
                return
            }
            track.play()

            // Wait until the whole sound has actually been played before stopping. A fixed
            // sleep of the sound's length is not enough: when the audio output is in standby
            // it takes longer than these ~25 ms sounds to wake up, so stop() used to cut every
            // click before a single frame reached the speaker (silent on many devices).
            val deadline = System.currentTimeMillis() + 1_000L
            while (track.playbackHeadPosition < samples.size && System.currentTimeMillis() < deadline) {
                Thread.sleep(10L)
            }
            track.stop()
        } catch (t: Throwable) {
            Log.w(TAG, "Sound playback skipped: ${t.message}")
        } finally {
            runCatching { track?.release() }
        }
    }

    fun release() {
        scope.cancel()
    }

    // ---- Acoustic Micro-Sound Synthesizers ----

    private fun synthesizeTapPcm(): ShortArray {
        // Warm soft wooden/glass click (~55 ms) with quick pitch drop
        val durationSec = 0.055
        val count = (SAMPLE_RATE * durationSec).toInt()
        val pcm = ShortArray(count)
        var phase = 0.0
        for (i in 0 until count) {
            val t = i.toDouble() / SAMPLE_RATE
            val progress = i.toDouble() / count
            val freq = 960.0 - 440.0 * progress
            phase += 2.0 * PI * freq / SAMPLE_RATE
            val attack = (i / 18.0).coerceAtMost(1.0)
            val env = attack * exp(-t * 60.0)
            val sample = (sin(phase) * 0.78 + sin(phase * 2.04) * 0.22) * env * 0.62
            pcm[i] = (sample * Short.MAX_VALUE).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return pcm
    }

    private fun synthesizeNavPcm(): ShortArray {
        // Smooth upward marimba bubble (~65 ms)
        val durationSec = 0.065
        val count = (SAMPLE_RATE * durationSec).toInt()
        val pcm = ShortArray(count)
        var phase = 0.0
        for (i in 0 until count) {
            val t = i.toDouble() / SAMPLE_RATE
            val progress = i.toDouble() / count
            val freq = 580.0 + 340.0 * progress
            phase += 2.0 * PI * freq / SAMPLE_RATE
            val attack = (i / 26.0).coerceAtMost(1.0)
            val env = attack * exp(-t * 48.0)
            val sample = (sin(phase) * 0.85 + sin(phase * 1.5) * 0.15) * env * 0.62
            pcm[i] = (sample * Short.MAX_VALUE).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return pcm
    }

    private fun synthesizeTogglePcm(): ShortArray {
        // Crisp tactile switch snap (~50 ms)
        val durationSec = 0.050
        val count = (SAMPLE_RATE * durationSec).toInt()
        val pcm = ShortArray(count)
        var phase = 0.0
        for (i in 0 until count) {
            val t = i.toDouble() / SAMPLE_RATE
            val progress = i.toDouble() / count
            val freq = 1280.0 - 380.0 * progress
            phase += 2.0 * PI * freq / SAMPLE_RATE
            val attack = (i / 12.0).coerceAtMost(1.0)
            val env = attack * exp(-t * 70.0)
            val sample = (sin(phase) * 0.7 + sin(phase * 2.5) * 0.3) * env * 0.60
            pcm[i] = (sample * Short.MAX_VALUE).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return pcm
    }

    private fun synthesizeSuccessPcm(): ShortArray {
        // Gentle two-note harmonic chime: C6 (1046.5 Hz) -> E6 (1318.5 Hz), ~130 ms
        val durationSec = 0.130
        val count = (SAMPLE_RATE * durationSec).toInt()
        val pcm = ShortArray(count)
        val split = (SAMPLE_RATE * 0.048).toInt()
        for (i in 0 until count) {
            val t = i.toDouble() / SAMPLE_RATE
            val note1Env = (i / 30.0).coerceAtMost(1.0) * exp(-t * 36.0)
            val note1 = sin(2.0 * PI * 1046.5 * t) * note1Env * 0.40

            val note2 = if (i >= split) {
                val t2 = (i - split).toDouble() / SAMPLE_RATE
                val attack2 = ((i - split) / 30.0).coerceAtMost(1.0)
                val env2 = attack2 * exp(-t2 * 28.0)
                (sin(2.0 * PI * 1318.5 * t2) * 0.8 + sin(2.0 * PI * 2637.0 * t2) * 0.2) * env2 * 0.45
            } else 0.0

            val mixed = note1 + note2
            pcm[i] = (mixed * Short.MAX_VALUE).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return pcm
    }
}
