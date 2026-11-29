package com.example.system

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

/**
 * Native Android tactile & audio confirmation:
 * - New accepted vehicle: crisp 120ms 880Hz sine beep (respects silent mode) + 100ms vibration
 * - "Verify" vehicle: softer 580Hz double tone + double vibrate pattern [0, 60, 60, 60]
 */
class FeedbackManager(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun notifyVehicleLogged(
        needsVerify: Boolean,
        beepEnabled: Boolean,
        vibrateEnabled: Boolean
    ) {
        if (vibrateEnabled) {
            triggerVibration(needsVerify)
        }
        if (beepEnabled && !isSilentMode()) {
            scope.launch {
                playSineBeep(
                    frequencyHz = if (needsVerify) 580.0 else 920.0,
                    durationMs = if (needsVerify) 90 else 120
                )
            }
        }
    }

    private fun isSilentMode(): Boolean {
        return runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            am?.ringerMode != AudioManager.RINGER_MODE_NORMAL
        }.getOrDefault(false)
    }

    @Suppress("DEPRECATION")
    private fun triggerVibration(needsVerify: Boolean) {
        runCatching {
            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator
            } else {
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator == null || !vibrator.hasVibrator()) return

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (needsVerify) {
                    // Double vibrate [60, 60, 60]
                    vibrator.vibrate(
                        VibrationEffect.createWaveform(longArrayOf(0L, 60L, 60L, 60L), -1)
                    )
                } else {
                    vibrator.vibrate(
                        VibrationEffect.createOneShot(100L, VibrationEffect.DEFAULT_AMPLITUDE)
                    )
                }
            } else {
                if (needsVerify) {
                    vibrator.vibrate(longArrayOf(0L, 60L, 60L, 60L), -1)
                } else {
                    vibrator.vibrate(100L)
                }
            }
        }
    }

    private fun playSineBeep(frequencyHz: Double, durationMs: Int) {
        runCatching {
            val sampleRate = 22050
            val numSamples = (sampleRate * durationMs) / 1000
            val samples = ShortArray(numSamples)
            val fadeSamples = (numSamples * 0.12f).toInt().coerceAtLeast(1)

            for (i in 0 until numSamples) {
                val envelope = when {
                    i < fadeSamples -> i.toFloat() / fadeSamples
                    i > numSamples - fadeSamples -> (numSamples - i).toFloat() / fadeSamples
                    else -> 1f
                }
                val angle = 2.0 * PI * i * frequencyHz / sampleRate
                samples[i] = (sin(angle) * Short.MAX_VALUE * 0.35 * envelope).toInt().toShort()
            }

            val minBuf = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(samples.size * 2)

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
                .setBufferSizeInBytes(minBuf)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()

            track.write(samples, 0, samples.size)
            track.play()
            Thread.sleep(durationMs.toLong() + 30L)
            track.stop()
            track.release()
        }
    }
}
