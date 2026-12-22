package com.mrcardboard.core

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

object SoundFx {
    private val executor = Executors.newSingleThreadExecutor()
    private const val SAMPLE_RATE = 22050

    fun playClick() = playTone(880.0, 500.0, 45)
    fun playHit() = playTone(320.0, 140.0, 110)
    fun playTarget() = playTone(660.0, 1100.0, 140)
    fun playBowRelease() = playTone(220.0, 520.0, 120)
    fun playPop() = playTone(520.0, 1300.0, 75)

    private fun playTone(startHz: Double, endHz: Double, durationMs: Int) {
        executor.execute {
            try {
                val count = (SAMPLE_RATE * durationMs) / 1000
                val samples = ShortArray(count)
                var phase = 0.0
                for (i in 0 until count) {
                    val t = i.toDouble() / count
                    val freq = startHz + (endHz - startHz) * t
                    phase += 2.0 * PI * freq / SAMPLE_RATE
                    val env = exp(-4.0 * t)
                    samples[i] = (sin(phase) * env * 14000.0).toInt().toShort()
                }

                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_GAME)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(samples.size * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()

                track.write(samples, 0, samples.size)
                track.play()
                Thread.sleep(durationMs.toLong() + 20L)
                track.release()
            } catch (_: Exception) {
            }
        }
    }
}
