package com.example.shutoku

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

class SoundEngine {
    @Volatile var speed = 0f
    @Volatile var slip = 0f
    @Volatile var gas = false
    @Volatile private var running = false
    private var thread: Thread? = null

    fun start() {
        if (running) return
        running = true
        thread = Thread {
            val sr = 22050
            val bufSize = max(
                AudioTrack.getMinBufferSize(
                    sr,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ),
                2048
            )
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
                        .setSampleRate(sr)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(bufSize)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()

            val samples = ShortArray(512)
            val rnd = Random()
            var phase1 = 0.0
            var phase2 = 0.0
            var screechPhase = 0.0
            var lpEngine = 0.0
            var lpNoise = 0.0
            var smoothRpm = 0.2
            var smoothSlip = 0.0

            try {
                track.play()
                while (running) {
                    val sp = speed
                    val gearSpeed = (sp % 15f) / 15f
                    val baseRpm = if (sp < 2f) 0.18 else 0.32 + gearSpeed * 0.68
                    val targetRpm = min(1.0, baseRpm + if (gas) 0.14 else 0.0)
                    val targetSlip = min(1.0, max(0.0, (abs(slip) - 2.2) / 14.0))

                    for (i in samples.indices) {
                        smoothRpm += (targetRpm - smoothRpm) * 0.0025
                        smoothSlip += (targetSlip - smoothSlip) * 0.003

                        val freq = 42.0 + smoothRpm * 145.0
                        phase1 += 2.0 * PI * freq / sr
                        phase2 += 2.0 * PI * (freq * 1.505) / sr
                        if (phase1 > 2.0 * PI) phase1 -= 2.0 * PI
                        if (phase2 > 2.0 * PI) phase2 -= 2.0 * PI

                        val saw = (phase1 / PI) - 1.0
                        val sub = sin(phase1 * 0.5)
                        val growl = sin(phase2) * 0.45 + sin(phase1 * 2.0) * 0.25
                        val rawEng = (saw * 0.35 + sub * 0.45 + growl * 0.35)
                        lpEngine += (rawEng - lpEngine) * (0.12 + smoothRpm * 0.22)
                        val engVol = 0.18 + (if (gas) 0.16 else 0.05) + smoothRpm * 0.12

                        var screech = 0.0
                        if (smoothSlip > 0.01) {
                            val noise = rnd.nextDouble() * 2.0 - 1.0
                            lpNoise += (noise - lpNoise) * 0.35
                            val sFreq = 920.0 + smoothSlip * 260.0 + sin(phase1 * 0.2) * 40.0
                            screechPhase += 2.0 * PI * sFreq / sr
                            if (screechPhase > 2.0 * PI) screechPhase -= 2.0 * PI
                            val squeal = sin(screechPhase) * 0.55 + sin(screechPhase * 1.48) * 0.25
                            screech = (squeal * 0.6 + lpNoise * 0.4) * smoothSlip * 0.32
                        }

                        val mix = max(-0.95, min(0.95, lpEngine * engVol + screech))
                        samples[i] = (mix * 32767.0).toInt().toShort()
                    }
                    track.write(samples, 0, samples.size)
                }
            } catch (_: Throwable) {
            } finally {
                try {
                    track.stop()
                    track.release()
                } catch (_: Throwable) {
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        running = false
        thread = null
    }
}
