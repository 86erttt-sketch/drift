package com.example.shutoku

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Синтез звука SR20DET (Nissan Silvia S15):
 * - 4-цилиндровый рядный мотор с мягкой сатурацией выхлопа и синхронизацией с КПП/оборотами физики
 * - Свист турбины под газом и блоу-офф (stututu) при сбросе газа или переключении вверх
 * - Реалистичный отфильтрованный визг резины в заносе
 */
class SoundEngine {
    @Volatile var speed = 0f
    @Volatile var slip = 0f
    @Volatile var gas = false
    @Volatile var engineRpm = 0f
    @Volatile var gear = 1
    @Volatile private var running = false
    private var thread: Thread? = null

    @Synchronized
    fun start() {
        if (running) return
        running = true
        thread = Thread {
            val sr = 44100
            val bufSize = max(
                AudioTrack.getMinBufferSize(
                    sr,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ),
                4096
            )
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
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

            val samples = ShortArray(1024)
            val rnd = Random()

            var crankPhase = 0.0
            var turboPhase = 0.0
            var smoothRpm = 950.0
            var smoothThrottle = 0.0
            var boost = 0.0
            var prevGas = false
            var prevGear = 1
            var bovEnv = 0.0
            var bovTime = 0.0

            // фильтры для выхлопа и резины
            var lp1 = 0.0
            var lp2 = 0.0
            var bp1 = 0.0
            var bp2 = 0.0
            var lpBov = 0.0
            var hpBov = 0.0
            var smoothSlip = 0.0
            var skidPhase1 = 0.0
            var skidPhase2 = 0.0
            var skidLp = 0.0

            val gearRatios = doubleArrayOf(3.6, 2.35, 1.65, 1.24, 0.96, 0.78)
            var fallbackGear = 0

            try {
                track.play()
                while (running) {
                    val sp = speed.toDouble()
                    val gOn = gas
                    val extRpm = engineRpm.toDouble()
                    val extGear = gear

                    val targetRpm: Double
                    if (extRpm > 500.0) {
                        // Используем реальные обороты и переключения передач из 4-колёсной физики
                        if (extGear > prevGear && boost > 0.30) {
                            bovEnv = min(1.0, boost * 0.9)
                            bovTime = 0.0
                        }
                        prevGear = extGear
                        targetRpm = min(7800.0, max(900.0, extRpm))
                    } else {
                        val wheelRpm = sp * 115.0
                        var calcRpm = 900.0 + wheelRpm * gearRatios[fallbackGear]
                        if (calcRpm > 7300.0 && fallbackGear < 5) {
                            fallbackGear++
                            calcRpm = 900.0 + wheelRpm * gearRatios[fallbackGear]
                            if (boost > 0.35) {
                                bovEnv = min(1.0, boost * 0.9)
                                bovTime = 0.0
                            }
                        } else if (calcRpm < 2700.0 && fallbackGear > 0) {
                            fallbackGear--
                            calcRpm = 900.0 + wheelRpm * gearRatios[fallbackGear]
                        }
                        val slipBonus = min(1400.0, abs(slip.toDouble()) * 90.0)
                        targetRpm = min(7800.0, max(900.0, calcRpm + (if (gOn) 350.0 + slipBonus else 0.0)))
                    }

                    val targetThrottle = if (gOn) 1.0 else 0.0
                    val targetSlip = min(1.0, max(0.0, (abs(slip.toDouble()) - 2.2) / 13.0))

                    // триггер блоу-оффа при сбросе газа
                    if (prevGas && !gOn && boost > 0.32) {
                        bovEnv = min(1.0, boost)
                        bovTime = 0.0
                    }
                    prevGas = gOn

                    for (i in samples.indices) {
                        smoothRpm += (targetRpm - smoothRpm) * 0.0018
                        smoothThrottle += (targetThrottle - smoothThrottle) * 0.003
                        smoothSlip += (targetSlip - smoothSlip) * 0.0015

                        // наддув турбины
                        val targetBoost = if (gOn && smoothRpm > 2400.0) {
                            min(1.0, (smoothRpm - 2400.0) / 4200.0)
                        } else 0.0
                        boost += (targetBoost - boost) * (if (gOn) 0.0005 else 0.0025)

                        // частота вспышек рядной четверки (2 вспышки за оборот)
                        val firingHz = (smoothRpm / 60.0) * 2.0
                        crankPhase += 2.0 * PI * firingHz / sr
                        if (crankPhase > 4.0 * PI) crankPhase -= 4.0 * PI

                        // богатый тембр JDM банки выхлопа
                        val h05 = sin(crankPhase * 0.5) * 0.42
                        val h1 = sin(crankPhase) * 0.85
                        val h2 = sin(crankPhase * 2.0 + 0.4) * (0.45 + 0.2 * smoothThrottle)
                        val h3 = sin(crankPhase * 3.0 + 1.1) * (0.22 + 0.18 * smoothThrottle)
                        val h4 = sin(crankPhase * 4.0) * (0.1 + 0.12 * smoothThrottle)
                        val pulseNoise = (rnd.nextDouble() * 2.0 - 1.0) * 0.14 * (0.3 + 0.7 * smoothThrottle)

                        val rawEng = tanh((h05 + h1 + h2 + h3 + h4 + pulseNoise) * (1.2 + 0.9 * smoothThrottle))

                        // двухступенчатый фильтр выхлопа (теплый бас + рык под газом)
                        val cutoff = min(0.45, 0.035 + (smoothRpm / 7800.0) * 0.18 + smoothThrottle * 0.12)
                        lp1 += (rawEng - lp1) * cutoff
                        lp2 += (lp1 - lp2) * (cutoff * 0.85)
                        val engVol = 0.22 + smoothThrottle * 0.16 + (smoothRpm / 7800.0) * 0.08
                        val engOut = lp2 * engVol

                        // свист турбины
                        val turboHz = 1700.0 + boost * 2400.0
                        turboPhase += 2.0 * PI * turboHz / sr
                        if (turboPhase > 2.0 * PI) turboPhase -= 2.0 * PI
                        val turboOut = sin(turboPhase) * boost * smoothThrottle * 0.035

                        // блоу-офф (stututu flutter)
                        var bovOut = 0.0
                        if (bovEnv > 0.005) {
                            bovTime += 1.0 / sr
                            val n = rnd.nextDouble() * 2.0 - 1.0
                            lpBov += (n - lpBov) * 0.35
                            hpBov += (lpBov - hpBov) * 0.08
                            val band = lpBov - hpBov
                            val flutter = 0.55 + 0.45 * sin(2.0 * PI * 19.0 * bovTime)
                            bovOut = band * bovEnv * flutter * 0.45
                            bovEnv *= exp(-5.8 / sr)
                        }

                        // визг резины в заносе
                        var skidOut = 0.0
                        if (smoothSlip > 0.01) {
                            val wNoise = rnd.nextDouble() * 2.0 - 1.0
                            skidLp += (wNoise - skidLp) * 0.22
                            val sFreq = 680.0 + smoothSlip * 240.0 + sin(crankPhase * 0.1) * 25.0
                            skidPhase1 += 2.0 * PI * sFreq / sr
                            skidPhase2 += 2.0 * PI * (sFreq * 1.19) / sr
                            if (skidPhase1 > 2.0 * PI) skidPhase1 -= 2.0 * PI
                            if (skidPhase2 > 2.0 * PI) skidPhase2 -= 2.0 * PI

                            val rawSkid = (sin(skidPhase1) * 0.4 + sin(skidPhase2) * 0.3 + skidLp * 0.85)
                            bp1 += (rawSkid - bp1) * 0.18
                            bp2 += (bp1 - bp2) * 0.04
                            val filteredSkid = (bp1 - bp2) * 0.8 + skidLp * 0.25
                            skidOut = tanh(filteredSkid * 1.4) * smoothSlip * 0.24
                        }

                        val mix = max(-0.95, min(0.95, engOut + turboOut + bovOut + skidOut))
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

    @Synchronized
    fun stop() {
        running = false
        thread = null
    }
}
