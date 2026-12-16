package com.example.shutoku

import android.content.res.AssetManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Индивидуальный акустический профиль двигателя, впуска, выхлопа, турбин и КПП для каждого автомобиля.
 */
data class EngineAudioProfile(
    val carId: CarId,
    val idleRpm: Double,
    val maxRpm: Double,
    val limiterRpm: Double,
    val limiterRateHz: Double,
    val limiterCutDepth: Double,
    // Гармоническая структура двигателя (узнаваемый характер RB26DETT vs 2JZ-GTE)
    val subHalfGain: Double,
    val subCrankGain: Double,
    val bankSplit15Gain: Double,
    val evenBody2Gain: Double,
    val firingCore3Gain: Double,
    val firingShape3: Double,
    val bankShape15: Double,
    val mid45Gain: Double,
    val high6Gain: Double,
    val topSing75Gain: Double,
    val exhaustHarmonicMix: Double,
    // Впуск и отклик на нажатие газа (6-ITB vs длинный ресивер)
    val intakeF1Hz: Double,
    val intakeQ1: Double,
    val intakeF2Hz: Double,
    val intakeQ2: Double,
    val intakeGain: Double,
    val tipInSnapGain: Double,
    val combAirBaseHz: Double,
    val combAirSpanHz: Double,
    // Выхлопная система (волновод, резонансы банки, сатурация и мягкий верх)
    val pipeDelaySamples: Int,
    val pipeFeedback: Double,
    val exhSubHz: Double,
    val exhSubQ: Double,
    val exhSubGain: Double,
    val exhThroatHz: Double,
    val exhThroatQ: Double,
    val exhThroatGain: Double,
    val exhRaspHz: Double,
    val exhRaspQ: Double,
    val exhRaspGain: Double,
    val exhLpBaseHz: Double,
    val exhLpRpmSpanHz: Double,
    val exhLpLoadSpanHz: Double,
    val exhWarmCeilingHz: Double,
    val exhSatBase: Double,
    val exhSatLoad: Double,
    val exhVolBase: Double,
    val exhVolLoad: Double,
    // Турбонаддув и блоу-офф (параллельный твин-турбо vs последовательный 2JZ)
    val usePhysicsBoost: Boolean,
    val turboAirBaseHz: Double,
    val turboAirSpanHz: Double,
    val turboAirQ: Double,
    val turboAirGain: Double,
    val turboWhistleBaseHz: Double,
    val turboWhistleSpanHz: Double,
    val turboWhistleGain: Double,
    val bovFallbackHz: Double,
    val bovFallbackChopHz: Double,
    val bovGainBase: Float,
    val bovGainBoost: Float,
    val bovPitchBase: Double,
    val bovPitchBoost: Double,
    // Отстрелы, бульканье на сбросе газа и КПП
    val popGainBase: Float,
    val popPitchBase: Double,
    val burbleRpmMin: Double,
    val burbleLpRate: Double,
    val burbleGain: Double,
    val shiftGain: Float,
    val shiftPitchUp: Double,
    val shiftPitchDown: Double
)

object EngineAudioProfiles {
    /**
     * Nissan Skyline GT-R R34 — 2.6L RB26DETT Parallel Twin-Turbo + 6-ITB + Титановый выхлоп:
     * собранный, звонко-бархатный гоночный голос рядной шестёрки с раздельным твин-скролл рыком 1.5x,
     * резвым впуском 6 дросселей на отклике газа, воздушным твин-турбо, флаттером BOV ("сту-ту-ту")
     * и чёткими титановыми отстрелами.
     */
    val SKYLINE_RB26 = EngineAudioProfile(
        carId = CarId.SKYLINE_R34,
        idleRpm = 950.0,
        maxRpm = 7850.0,
        limiterRpm = 7620.0,
        limiterRateHz = 19.0,
        limiterCutDepth = 0.16,
        subHalfGain = 0.18,
        subCrankGain = 0.36,
        bankSplit15Gain = 0.98,
        evenBody2Gain = 0.14,
        firingCore3Gain = 1.18,
        firingShape3 = 0.44,
        bankShape15 = 0.38,
        mid45Gain = 0.28,
        high6Gain = 0.22,
        topSing75Gain = 0.11,
        exhaustHarmonicMix = 0.56,
        intakeF1Hz = 305.0,
        intakeQ1 = 1.85,
        intakeF2Hz = 620.0,
        intakeQ2 = 1.95,
        intakeGain = 0.24,
        tipInSnapGain = 0.32,
        combAirBaseHz = 440.0,
        combAirSpanHz = 390.0,
        pipeDelaySamples = 120,
        pipeFeedback = 0.24,
        exhSubHz = 116.0,
        exhSubQ = 1.45,
        exhSubGain = 0.80,
        exhThroatHz = 275.0,
        exhThroatQ = 1.80,
        exhThroatGain = 0.78,
        exhRaspHz = 590.0,
        exhRaspQ = 2.05,
        exhRaspGain = 0.30,
        exhLpBaseHz = 285.0,
        exhLpRpmSpanHz = 820.0,
        exhLpLoadSpanHz = 340.0,
        exhWarmCeilingHz = 3200.0,
        exhSatBase = 1.24,
        exhSatLoad = 1.06,
        exhVolBase = 0.26,
        exhVolLoad = 0.17,
        usePhysicsBoost = false,
        turboAirBaseHz = 1380.0,
        turboAirSpanHz = 920.0,
        turboAirQ = 2.25,
        turboAirGain = 0.15,
        turboWhistleBaseHz = 0.0,
        turboWhistleSpanHz = 0.0,
        turboWhistleGain = 0.0,
        bovFallbackHz = 1650.0,
        bovFallbackChopHz = 16.5,
        bovGainBase = 0.27f,
        bovGainBoost = 0.35f,
        bovPitchBase = 0.90,
        bovPitchBoost = 0.22,
        popGainBase = 0.38f,
        popPitchBase = 0.88,
        burbleRpmMin = 2800.0,
        burbleLpRate = 0.095,
        burbleGain = 0.52,
        shiftGain = 0.35f,
        shiftPitchUp = 1.05,
        shiftPitchDown = 0.86
    )

    /**
     * Toyota Supra MK4 A80 — 3.0L 2JZ-GTE Sequential Twin-Turbo + Глубокий прямоточный выхлоп:
     * заметно более низкий, густой, бархатный и басовитый рокот 3-литровой рядной шестёрки (меньше рваной 1.5x,
     * мощная ровная база 1.0x + 2.0x + сочная певучая 3.0x/6.0x), длинная басовая банка выхлопа,
     * двухступенчатый последовательный наддув с мягким шёлковым свистом турбин, глубокий пневматический BOV
     * и гулкие басовые прострелы выхлопа.
     */
    val SUPRA_2JZ = EngineAudioProfile(
        carId = CarId.TOYOTA_SUPRA,
        idleRpm = 850.0,
        maxRpm = 7150.0,
        limiterRpm = 6930.0,
        limiterRateHz = 14.2,
        limiterCutDepth = 0.20,
        subHalfGain = 0.32,
        subCrankGain = 0.56,
        bankSplit15Gain = 0.38,
        evenBody2Gain = 0.42,
        firingCore3Gain = 1.28,
        firingShape3 = 0.32,
        bankShape15 = 0.24,
        mid45Gain = 0.14,
        high6Gain = 0.28,
        topSing75Gain = 0.04,
        exhaustHarmonicMix = 0.44,
        intakeF1Hz = 192.0,
        intakeQ1 = 1.65,
        intakeF2Hz = 405.0,
        intakeQ2 = 1.75,
        intakeGain = 0.21,
        tipInSnapGain = 0.20,
        combAirBaseHz = 310.0,
        combAirSpanHz = 280.0,
        pipeDelaySamples = 174,
        pipeFeedback = 0.30,
        exhSubHz = 80.0,
        exhSubQ = 1.35,
        exhSubGain = 1.12,
        exhThroatHz = 186.0,
        exhThroatQ = 1.60,
        exhThroatGain = 0.88,
        exhRaspHz = 390.0,
        exhRaspQ = 1.85,
        exhRaspGain = 0.22,
        exhLpBaseHz = 205.0,
        exhLpRpmSpanHz = 620.0,
        exhLpLoadSpanHz = 285.0,
        exhWarmCeilingHz = 2450.0,
        exhSatBase = 1.18,
        exhSatLoad = 0.96,
        exhVolBase = 0.28,
        exhVolLoad = 0.17,
        usePhysicsBoost = true,
        turboAirBaseHz = 880.0,
        turboAirSpanHz = 740.0,
        turboAirQ = 2.0,
        turboAirGain = 0.18,
        turboWhistleBaseHz = 960.0,
        turboWhistleSpanHz = 620.0,
        turboWhistleGain = 0.022,
        bovFallbackHz = 1180.0,
        bovFallbackChopHz = 6.5,
        bovGainBase = 0.31f,
        bovGainBoost = 0.38f,
        bovPitchBase = 0.94,
        bovPitchBoost = 0.16,
        popGainBase = 0.42f,
        popPitchBase = 0.92,
        burbleRpmMin = 2400.0,
        burbleLpRate = 0.058,
        burbleGain = 0.62,
        shiftGain = 0.38f,
        shiftPitchUp = 1.00,
        shiftPitchDown = 0.88
    )

    /**
     * Dodge Challenger LB★PERFORMANCE — 6.2L HEMI V8 Supercharged:
     * глубокий раскатистый кросс-плейн V8 с мощным низким рокотом (0.5x/1.0x/2.0x/4.0x),
     * длинной двойной выхлопной системой (196 отсчётов), деликатным механическим воем компрессора
     * под полным газом (без резкого писка и без турбо-BOV) и гулкими басовыми прострелами V8.
     */
    val CHALLENGER_V8 = EngineAudioProfile(
        carId = CarId.DODGE_CHALLENGER,
        idleRpm = 760.0,
        maxRpm = 7000.0,
        limiterRpm = 6740.0,
        limiterRateHz = 12.0,
        limiterCutDepth = 0.22,
        subHalfGain = 0.44,
        subCrankGain = 0.72,
        bankSplit15Gain = 0.16,
        evenBody2Gain = 0.96,
        firingCore3Gain = 0.42,
        firingShape3 = 0.24,
        bankShape15 = 0.20,
        mid45Gain = 0.44,
        high6Gain = 0.14,
        topSing75Gain = 0.02,
        exhaustHarmonicMix = 0.48,
        intakeF1Hz = 152.0,
        intakeQ1 = 1.55,
        intakeF2Hz = 335.0,
        intakeQ2 = 1.65,
        intakeGain = 0.23,
        tipInSnapGain = 0.26,
        combAirBaseHz = 260.0,
        combAirSpanHz = 240.0,
        pipeDelaySamples = 196,
        pipeFeedback = 0.32,
        exhSubHz = 68.0,
        exhSubQ = 1.30,
        exhSubGain = 1.24,
        exhThroatHz = 156.0,
        exhThroatQ = 1.55,
        exhThroatGain = 0.94,
        exhRaspHz = 340.0,
        exhRaspQ = 1.80,
        exhRaspGain = 0.24,
        exhLpBaseHz = 182.0,
        exhLpRpmSpanHz = 560.0,
        exhLpLoadSpanHz = 270.0,
        exhWarmCeilingHz = 2250.0,
        exhSatBase = 1.26,
        exhSatLoad = 1.02,
        exhVolBase = 0.29,
        exhVolLoad = 0.17,
        usePhysicsBoost = true,
        turboAirBaseHz = 760.0,
        turboAirSpanHz = 520.0,
        turboAirQ = 1.8,
        turboAirGain = 0.10,
        turboWhistleBaseHz = 1080.0,
        turboWhistleSpanHz = 740.0,
        turboWhistleGain = 0.032,
        bovFallbackHz = 950.0,
        bovFallbackChopHz = 5.0,
        bovGainBase = 0.0f,
        bovGainBoost = 0.0f,
        bovPitchBase = 1.0,
        bovPitchBoost = 0.0,
        popGainBase = 0.44f,
        popPitchBase = 0.94,
        burbleRpmMin = 2100.0,
        burbleLpRate = 0.048,
        burbleGain = 0.68,
        shiftGain = 0.40f,
        shiftPitchUp = 1.00,
        shiftPitchDown = 0.88
    )

    fun forCar(carId: CarId): EngineAudioProfile = when (carId) {
        CarId.SKYLINE_R34 -> SKYLINE_RB26
        CarId.TOYOTA_SUPRA -> SUPRA_2JZ
        CarId.DODGE_CHALLENGER -> CHALLENGER_V8
    }
}

/**
 * Гибридная стерео-аудиосистема Shutoku Drift с индивидуальным звуком под каждую модель автомобиля:
 * - Nissan Skyline GT-R R34 (RB26DETT): гоночный твин-скролл I6, 6-ITB впуск, титановый выхлоп, флаттер BOV и резкие отстрелы
 * - Toyota Supra MK4 A80 (2JZ-GTE): глубокий бархатный 3.0L I6, длинная басовая банка, последовательный твин-турбо, пневмо-BOV и гулкий выхлоп
 * - Общие системы окружения и шасси: 2-слойные стерео WAV-лупы дрифта шин, тормозная блокировка, ручник,
 *   отбойники, ночная атмосфера Токио и акустическое эхо тоннелей (моно-совместимо для игры в одном наушнике).
 */
class SoundEngine {
    companion object {
        private const val SAMPLE_RATE = 44100
        private const val BLOCK_FRAMES = 512
        private const val MAX_VOICES = 8
        private const val EXHAUST_DELAY_LEN = 256
        private const val REVERB_LEN = 4096
    }

    /** Легковесный биквад-фильтр (Direct Form II Transposed, 0 аллокаций). */
    private class Biquad {
        private var b0 = 1.0; private var b1 = 0.0; private var b2 = 0.0
        private var a1 = 0.0; private var a2 = 0.0
        private var z1 = 0.0; private var z2 = 0.0

        fun resetState() {
            z1 = 0.0
            z2 = 0.0
        }

        fun setBandpass(freqHz: Double, q: Double) {
            val f = freqHz.coerceIn(25.0, SAMPLE_RATE * 0.45)
            val w0 = 2.0 * PI * f / SAMPLE_RATE
            val cw = cos(w0)
            val alpha = sin(w0) / (2.0 * max(0.3, q))
            val invA0 = 1.0 / (1.0 + alpha)
            b0 = alpha * invA0
            b1 = 0.0
            b2 = -alpha * invA0
            a1 = (-2.0 * cw) * invA0
            a2 = (1.0 - alpha) * invA0
        }

        fun setLowpass(freqHz: Double, q: Double = 0.707) {
            val f = freqHz.coerceIn(30.0, SAMPLE_RATE * 0.45)
            val w0 = 2.0 * PI * f / SAMPLE_RATE
            val cw = cos(w0)
            val alpha = sin(w0) / (2.0 * max(0.3, q))
            val invA0 = 1.0 / (1.0 + alpha)
            b0 = (1.0 - cw) * 0.5 * invA0
            b1 = (1.0 - cw) * invA0
            b2 = b0
            a1 = (-2.0 * cw) * invA0
            a2 = (1.0 - alpha) * invA0
        }

        fun process(x: Double): Double {
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            return y
        }
    }

    private class SampleVoice {
        var active = false
        var sample: PcmSample? = null
        var pos = 0.0
        var rate = 1.0
        var gainL = 0f
        var gainR = 0f
        var sendReverb = 0f
        var startOrder = 0L
    }

    private val assetsBank = SoundAssetBank()

    @Volatile var activeCarId: CarId = CarId.SKYLINE_R34
        private set
    @Volatile var speed = 0f
    @Volatile var forwardSpeed = 0f
    @Volatile var lateralSpeed = 0f
    @Volatile var slip = 0f
    @Volatile var rearDriftSlip = 0f
    @Volatile var driftAngleAbs = 0f
    @Volatile var brakeLockSlip = 0f
    @Volatile var gas = false
    @Volatile var braking = false
    @Volatile var handbrake = false
    @Volatile var handbrakeBlend = 0f
    @Volatile var reversing = false
    @Volatile var engineRpm = 950f
    @Volatile var physicsBoost = 0f
    @Volatile var gear = 1
    @Volatile var tunnelFactor = 0f
    @Volatile var flameIntensity = 0f

    private val eventLock = Any()
    private var pendingImpactStrength = 0f
    private var pendingImpactPan = 0f
    @Volatile private var wallScrapeSpeed = 0f
    @Volatile private var wallScrapePan = 0f
    @Volatile private var wallScrapeHold = 0f

    @Volatile private var running = false
    private var thread: Thread? = null

    fun initAssets(assets: AssetManager) {
        assetsBank.loadAll(assets)
    }

    fun setCar(carId: CarId) {
        activeCarId = carId
    }

    fun updateFromGame(
        car: Car,
        gasPressed: Boolean,
        handbrakePressed: Boolean,
        flameInt: Float,
        dt: Float,
        carId: CarId = activeCarId
    ) {
        val p = car.physics
        activeCarId = carId
        speed = p.speed
        forwardSpeed = p.forwardSpeed
        lateralSpeed = p.lateralSpeed
        slip = p.tireSlipAudio
        driftAngleAbs = abs(p.driftAngleDeg)
        gas = gasPressed || p.reverseThrottle > 0.05f
        braking = p.isBraking
        handbrake = handbrakePressed
        handbrakeBlend = p.handbrakeBlend
        reversing = p.isReversing
        engineRpm = p.engineRpm
        physicsBoost = p.turboBoost
        gear = p.gear
        tunnelFactor = car.tunnelFactor
        flameIntensity = flameInt

        var maxRearDrift = 0f
        var maxBrakeLock = 0f
        val sp = p.speed
        for (i in 0 until 4) {
            val w = p.wheels[i]
            if (!w.grounded || w.normalLoad < 120f) continue
            val isRear = !w.config.isSteerable
            if (isRear && sp > 2.4f) {
                val latEx = max(0f, abs(w.slipAngle) - 0.136f)
                val spinEx = max(0f, w.slipRatio - 0.22f)
                val hbEx = if (p.handbrakeBlend > 0.10f) max(0f, -w.slipRatio - 0.18f) else 0f
                val dRaw = max(latEx * 2.55f, max(spinEx * 1.55f, hbEx * 1.50f))
                val dScaled = (dRaw * min(1f, (sp - 2.0f) / 6.5f)).coerceIn(0f, 1f)
                if (dScaled > maxRearDrift) maxRearDrift = dScaled
            }
            if (p.isBraking && sp > 7.5f && w.slipRatio < -0.26f) {
                val bDepth = ((-w.slipRatio - 0.26f) / 0.62f).coerceIn(0f, 1f)
                val bScaled = (bDepth * min(1f, (sp - 7.5f) / 9.5f)).coerceIn(0f, 1f)
                if (bScaled > maxBrakeLock) maxBrakeLock = bScaled
            }
        }
        rearDriftSlip = maxRearDrift
        brakeLockSlip = maxBrakeLock

        val imp = p.collisionImpulse
        val scr = p.collisionScrape
        if (imp > 0.9f || scr > 2.5f) {
            val fx = sin(p.yaw); val fz = cos(p.yaw)
            val lx = fz; val lz = -fx
            val dx = p.collisionContactX - p.x
            val dz = p.collisionContactZ - p.z
            val latSide = -(dx * lx + dz * lz)
            val pan = (latSide * 0.65f).coerceIn(-0.75f, 0.75f)
            if (imp > 0.95f) {
                val normImp = ((imp - 0.9f) / 14.0f).coerceIn(0.15f, 1.0f)
                synchronized(eventLock) {
                    if (normImp > pendingImpactStrength) {
                        pendingImpactStrength = normImp
                        pendingImpactPan = pan
                    }
                }
            }
            if (scr > 2.5f) {
                wallScrapeSpeed = (scr / 26.0f).coerceIn(0f, 1f)
                wallScrapePan = pan
                wallScrapeHold = 0.14f
            }
        } else if (wallScrapeHold > 0f) {
            wallScrapeHold = max(0f, wallScrapeHold - dt)
            if (wallScrapeHold <= 0f) wallScrapeSpeed = 0f
        }
    }

    @Synchronized
    fun start() {
        if (running) return
        running = true
        thread = Thread {
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            } catch (_: Throwable) {
            }
            runAudioLoop()
        }.apply {
            name = "ShutokuAudioEngine"
            isDaemon = true
            start()
        }
    }

    @Synchronized
    fun stop() {
        running = false
        val t = thread
        thread = null
        if (t != null && t !== Thread.currentThread()) {
            try {
                t.join(180)
            } catch (_: InterruptedException) {
            }
        }
    }

    private fun runAudioLoop() {
        val minBuf = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val bufBytes = max(minBuf, BLOCK_FRAMES * 4 * 3)
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build()
            )
            .setBufferSizeInBytes(bufBytes)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        val pcmOut = ShortArray(BLOCK_FRAMES * 2)
        val voices = Array(MAX_VOICES) { SampleVoice() }
        var voiceSeq = 0L

        var rng = 0x51A7F321
        fun randBipolar(): Double {
            var x = rng
            x = x xor (x shl 13)
            x = x xor (x ushr 17)
            x = x xor (x shl 5)
            rng = x
            return (x.toDouble() / 2147483648.0)
        }

        fun triggerSample(
            sample: PcmSample?,
            gain: Float,
            pitch: Double,
            pan: Float = 0f,
            reverbSend: Float = 0.25f
        ) {
            if (sample == null || gain <= 0.005f) return
            var chosen = voices[0]
            var oldest = Long.MAX_VALUE
            for (v in voices) {
                if (!v.active) {
                    chosen = v
                    break
                }
                if (v.startOrder < oldest) {
                    oldest = v.startOrder
                    chosen = v
                }
            }
            val pClamped = pan.coerceIn(-1f, 1f)
            val ang = (pClamped + 1f) * (PI.toFloat() * 0.25f)
            chosen.active = true
            chosen.sample = sample
            chosen.pos = 0.0
            chosen.rate = (sample.sampleRate.toDouble() / SAMPLE_RATE.toDouble()) * pitch.coerceIn(0.5, 2.0)
            chosen.gainL = gain * cos(ang.toDouble()).toFloat() * 1.414f
            chosen.gainR = gain * sin(ang.toDouble()).toFloat() * 1.414f
            chosen.sendReverb = reverbSend
            chosen.startOrder = ++voiceSeq
        }

        // Индивидуальные перестраиваемые фильтры двигателя/впуска/выхлопа/турбин
        val intakeFormant1 = Biquad()
        val intakeFormant2 = Biquad()
        val combAirLp = Biquad()
        val exhSubBp = Biquad()
        val exhThroatBp = Biquad()
        val exhRaspBp = Biquad()
        val exhMainLp = Biquad()
        val engineWarmLpL = Biquad()
        val engineWarmLpR = Biquad()
        val turboSpoolBp = Biquad()
        val bovFallbackBp = Biquad()

        fun applyStaticProfileFilters(prof: EngineAudioProfile, resetBuffers: Boolean) {
            if (resetBuffers) {
                intakeFormant1.resetState()
                intakeFormant2.resetState()
                combAirLp.resetState()
                exhSubBp.resetState()
                exhThroatBp.resetState()
                exhRaspBp.resetState()
                exhMainLp.resetState()
                engineWarmLpL.resetState()
                engineWarmLpR.resetState()
                turboSpoolBp.resetState()
                bovFallbackBp.resetState()
            }
            intakeFormant1.setBandpass(prof.intakeF1Hz, prof.intakeQ1)
            intakeFormant2.setBandpass(prof.intakeF2Hz, prof.intakeQ2)
            combAirLp.setLowpass(prof.combAirBaseHz, 0.85)
            exhSubBp.setBandpass(prof.exhSubHz, prof.exhSubQ)
            exhThroatBp.setBandpass(prof.exhThroatHz, prof.exhThroatQ)
            exhRaspBp.setBandpass(prof.exhRaspHz, prof.exhRaspQ)
            exhMainLp.setLowpass(prof.exhLpBaseHz + 240.0, 0.80)
            engineWarmLpL.setLowpass(prof.exhWarmCeilingHz, 0.72)
            engineWarmLpR.setLowpass(prof.exhWarmCeilingHz, 0.72)
            turboSpoolBp.setBandpass(prof.turboAirBaseHz, prof.turboAirQ)
            bovFallbackBp.setBandpass(prof.bovFallbackHz, 3.2)
        }

        var loadedCarId = activeCarId
        var prof = EngineAudioProfiles.forCar(loadedCarId)
        applyStaticProfileFilters(prof, resetBuffers = true)

        // Волновод выхлопной трубы (длина зависит от автомобиля: 120 у R34 vs 174 у Supra!)
        val exhDelayBuf = DoubleArray(EXHAUST_DELAY_LEN)
        var exhDelayIdx = 0

        // Дорога, дрифт-шины и жёсткое торможение
        val roadRumbleLp = Biquad().apply { setLowpass(118.0, 0.8) }
        val roadWetSprayBp = Biquad().apply { setBandpass(1450.0, 0.85) }
        val tireFallbackBp1 = Biquad().apply { setBandpass(780.0, 4.2) }
        val tireFallbackBp2 = Biquad().apply { setBandpass(1160.0, 4.5) }
        val brakeLockBp = Biquad().apply { setBandpass(460.0, 3.0) }

        // Скрежет металла об отбойник
        val scrapeBp1 = Biquad().apply { setBandpass(2100.0, 4.0) }
        val scrapeBp2 = Biquad().apply { setBandpass(3600.0, 4.8) }

        // Стерео-реверберация тоннелей и ночных улиц
        val revBufL = DoubleArray(REVERB_LEN)
        val revBufR = DoubleArray(REVERB_LEN)
        var revIdx = 0
        var revLpL = 0.0
        var revLpR = 0.0

        // Фазы и состояния
        var crankPhase = 0.0
        var turboWhistlePhase = 0.0
        var revGearPhase = 0.0
        var limiterPhase = 0.0
        var ambPos = 0.0
        var driftLoopPos = 0.0
        var scrubLoopPos = 0.0
        var driftWobblePhase = 0.0

        var smoothRpm = prof.idleRpm
        var smoothThrottle = 0.0
        var smoothLoad = 0.0
        var boost = 0.0
        var tipInEnv = 0.0
        var smoothDrift = 0.0
        var smoothDriftAngle = 0.0
        var smoothBrakeLock = 0.0
        var smoothSpeed = 0.0
        var smoothLat = 0.0
        var smoothTunnel = 0.0
        var smoothScrape = 0.0
        var combJitter = 0.0
        var burbleLp = 0.0
        var burbleEnv = 0.0
        var shiftBlipEnv = 0.0
        var hbBiteEnv = 0.0
        var bovFallbackEnv = 0.0
        var bovFallbackTime = 0.0
        var carSwitchFade = 1.0

        var prevGas = false
        var prevGear = 1
        var prevHandbrake = false
        var prevFlameInt = 0f
        var bovCooldown = 0.0
        var impactCooldown = 0.0
        var popCooldown = 0.0

        var dcPrevInL = 0.0; var dcPrevOutL = 0.0
        var dcPrevInR = 0.0; var dcPrevOutR = 0.0
        var masterGain = 0.0
        var limiterGain = 1.0

        val dtBlock = BLOCK_FRAMES.toDouble() / SAMPLE_RATE.toDouble()

        try {
            track.play()
            while (running || masterGain > 0.002) {
                // Бесшовное переключение звукового профиля при смене автомобиля (Skyline R34 <-> Supra MK4)
                val reqCarId = activeCarId
                if (reqCarId != loadedCarId) {
                    loadedCarId = reqCarId
                    prof = EngineAudioProfiles.forCar(loadedCarId)
                    applyStaticProfileFilters(prof, resetBuffers = true)
                    exhDelayBuf.fill(0.0)
                    smoothRpm = prof.idleRpm
                    boost = 0.0
                    burbleEnv = 0.0
                    burbleLp = 0.0
                    bovFallbackEnv = 0.0
                    tipInEnv = 0.0
                    prevGear = gear
                    prevGas = gas
                    carSwitchFade = 0.0
                }

                val targetMaster = if (running) 1.0 else 0.0
                val spNow = speed.toDouble()
                val latNow = lateralSpeed.toDouble()
                val gNow = gas
                val hbNow = handbrake
                val revNow = reversing
                val rpmNow = engineRpm.toDouble().coerceIn(prof.idleRpm - 80.0, prof.maxRpm + 250.0)
                val physBoostNow = physicsBoost.toDouble().coerceIn(0.0, 1.0)
                val gearNow = gear
                val tunNow = tunnelFactor.toDouble().coerceIn(0.0, 1.0)
                val driftNow = rearDriftSlip.toDouble().coerceIn(0.0, 1.0)
                val driftAngNow = driftAngleAbs.toDouble().coerceIn(0.0, 75.0)
                val brakeLockNow = brakeLockSlip.toDouble().coerceIn(0.0, 1.0)
                val flameNow = flameIntensity
                val scrapeTarget = wallScrapeSpeed.toDouble().coerceIn(0.0, 1.0)
                val scrapePanNow = wallScrapePan

                bovCooldown = max(0.0, bovCooldown - dtBlock)
                impactCooldown = max(0.0, impactCooldown - dtBlock)
                popCooldown = max(0.0, popCooldown - dtBlock)

                // Выбор индивидуальных сэмплов активной машины (с безопасным фолбеком)
                val bovSample = when (loadedCarId) {
                    CarId.TOYOTA_SUPRA -> assetsBank.supraBov ?: assetsBank.bovFlutter
                    CarId.SKYLINE_R34 -> assetsBank.bovFlutter
                    CarId.DODGE_CHALLENGER -> null // Механический компрессор HEMI V8 без турбо-BOV
                }
                val popSample = when (loadedCarId) {
                    CarId.TOYOTA_SUPRA -> assetsBank.supraExhaustPop ?: assetsBank.exhaustPop
                    CarId.DODGE_CHALLENGER -> assetsBank.challengerPop ?: assetsBank.supraExhaustPop ?: assetsBank.exhaustPop
                    CarId.SKYLINE_R34 -> assetsBank.exhaustPop
                }
                val shiftSample = when (loadedCarId) {
                    CarId.TOYOTA_SUPRA -> assetsBank.supraGearShift ?: assetsBank.gearShift
                    CarId.DODGE_CHALLENGER -> assetsBank.challengerGearShift ?: assetsBank.supraGearShift ?: assetsBank.gearShift
                    CarId.SKYLINE_R34 -> assetsBank.gearShift
                }

                // Мгновенный отклик впуска при нажатии на газ (резкий у 6-ITB RB26, глубокий у 2JZ)
                if (gNow && !prevGas && running) {
                    tipInEnv = 1.0
                }

                // 1. Переключения передач КПП + индивидуальный BOV под наддувом
                if (gearNow != prevGear && running) {
                    val isUpshift = gearNow > prevGear && prevGear > 0 && gearNow > 0
                    val isDownshift = gearNow < prevGear && prevGear > 0 && gearNow > 0
                    if (isUpshift || isDownshift || gearNow == 0) {
                        val shiftPitch = when {
                            isUpshift -> prof.shiftPitchUp + randBipolar() * 0.04
                            isDownshift -> prof.shiftPitchDown + randBipolar() * 0.04
                            else -> 0.92
                        }
                        triggerSample(shiftSample, prof.shiftGain, shiftPitch, 0f, 0.14f)
                        if (isDownshift && rpmNow > 2400.0) {
                            shiftBlipEnv = 0.62
                        }
                        if (isUpshift && boost > 0.22 && bovCooldown <= 0.0 && prof.bovGainBase > 0.01f) {
                            val bovGain = (prof.bovGainBase + boost * prof.bovGainBoost).toFloat()
                            val bovPitch = prof.bovPitchBase + boost * prof.bovPitchBoost + randBipolar() * 0.03
                            if (bovSample != null) {
                                triggerSample(bovSample, bovGain, bovPitch, 0.06f, 0.36f)
                            } else {
                                bovFallbackEnv = min(1.0, boost * 0.95)
                                bovFallbackTime = 0.0
                            }
                            bovCooldown = 0.20
                        }
                    }
                    prevGear = gearNow
                }

                // 2. Сброс давления турбины (BOV) при отпускании газа под наддувом
                if (prevGas && !gNow && boost > 0.22 && bovCooldown <= 0.0 && running && prof.bovGainBase > 0.01f) {
                    val bovGain = (prof.bovGainBase + boost * prof.bovGainBoost).toFloat()
                    val bovPitch = prof.bovPitchBase + boost * prof.bovPitchBoost + randBipolar() * 0.04
                    if (bovSample != null) {
                        triggerSample(bovSample, bovGain, bovPitch, 0.05f, 0.36f)
                    } else {
                        bovFallbackEnv = min(1.0, boost)
                        bovFallbackTime = 0.0
                    }
                    bovCooldown = 0.22
                }
                prevGas = gNow

                // 3. Отстрелы выхлопа — 100% синхронизированы с синим пламенем (титановый треск R34 vs басовый бум Supra)
                if (flameNow > 0.24f && prevFlameInt <= 0.18f && popCooldown <= 0.0 && running) {
                    val popGain = (prof.popGainBase + min(0.30f, flameNow * 0.30f))
                    val popPitch = prof.popPitchBase + randBipolar() * 0.12
                    triggerSample(popSample, popGain, popPitch, -0.10f, 0.50f)
                    popCooldown = 0.090
                }
                prevFlameInt = flameNow

                // 4. Ручник: чёткая трещотка + первичный срыв задних колёс
                if (hbNow && !prevHandbrake && spNow > 2.5 && running) {
                    triggerSample(assetsBank.handbrakePull, 0.32f, 0.96 + randBipolar() * 0.05, 0.08f, 0.06f)
                    if (spNow > 5.5) hbBiteEnv = min(1.0, spNow / 20.0)
                }
                prevHandbrake = hbNow

                // 5. Столкновение с отбойником
                var impStr = 0f
                var impPan = 0f
                synchronized(eventLock) {
                    if (pendingImpactStrength > 0f) {
                        impStr = pendingImpactStrength
                        impPan = pendingImpactPan
                        pendingImpactStrength = 0f
                    }
                }
                if (impStr > 0.05f && impactCooldown <= 0.0 && running) {
                    val impGain = (0.28f + impStr * 0.56f).coerceIn(0.22f, 0.86f)
                    val impPitch = 0.88 + (1.0 - impStr) * 0.18 + randBipolar() * 0.06
                    triggerSample(assetsBank.barrierImpact, impGain, impPitch, impPan, 0.44f)
                    impactCooldown = 0.13
                }

                // 6. Обновление динамических фильтров (1 раз на блок = 0 щелчков!)
                val rpmSpan = max(1000.0, prof.maxRpm - prof.idleRpm)
                val rpmNormBlock = ((smoothRpm - prof.idleRpm) / rpmSpan).coerceIn(0.0, 1.0)
                val exhCutoff = prof.exhLpBaseHz + rpmNormBlock * prof.exhLpRpmSpanHz + smoothLoad * prof.exhLpLoadSpanHz
                exhMainLp.setLowpass(exhCutoff, 0.80)
                combAirLp.setLowpass(prof.combAirBaseHz + rpmNormBlock * prof.combAirSpanHz, 0.85)
                turboSpoolBp.setBandpass(prof.turboAirBaseHz + boost * prof.turboAirSpanHz, prof.turboAirQ)

                val pipeDelay = prof.pipeDelaySamples
                val pipeFb = prof.pipeFeedback
                val targetThrottle = if (gNow) 1.0 else 0.0
                val ambSample = assetsBank.cityAmbience
                val ambRate = if (ambSample != null) ambSample.sampleRate.toDouble() / SAMPLE_RATE.toDouble() else 0.0
                val driftLoop = assetsBank.tireDriftLoop
                val scrubLoop = assetsBank.tireScrubLoop

                // Стерео-панорама шин по направлению бокового скольжения
                val tirePan = (smoothLat * 0.11).coerceIn(-0.62, 0.62)
                val tirePanL = cos((tirePan + 1.0) * PI * 0.25) * 1.414
                val tirePanR = sin((tirePan + 1.0) * PI * 0.25) * 1.414
                val scrapePanL = cos((scrapePanNow.toDouble() + 1.0) * PI * 0.25) * 1.414
                val scrapePanR = sin((scrapePanNow.toDouble() + 1.0) * PI * 0.25) * 1.414

                for (i in 0 until BLOCK_FRAMES) {
                    masterGain += (targetMaster - masterGain) * 0.0018
                    carSwitchFade += (1.0 - carSwitchFade) * 0.0032
                    smoothRpm += (rpmNow - smoothRpm) * 0.0017
                    smoothThrottle += (targetThrottle - smoothThrottle) * 0.0028
                    smoothSpeed += (spNow - smoothSpeed) * 0.0010
                    smoothLat += (latNow - smoothLat) * 0.0018
                    smoothDrift += (driftNow - smoothDrift) * (if (driftNow > smoothDrift) 0.0038 else 0.0015)
                    smoothDriftAngle += (driftAngNow - smoothDriftAngle) * 0.0018
                    smoothBrakeLock += (brakeLockNow - smoothBrakeLock) * (if (brakeLockNow > smoothBrakeLock) 0.0038 else 0.0028)
                    smoothTunnel += (tunNow - smoothTunnel) * 0.0005
                    smoothScrape += (scrapeTarget - smoothScrape) * (if (scrapeTarget > smoothScrape) 0.004 else 0.0018)

                    val rpmNorm = ((smoothRpm - prof.idleRpm) / rpmSpan).coerceIn(0.0, 1.0)
                    val idleBlend = ((prof.idleRpm + 420.0 - smoothRpm) / 420.0).coerceIn(0.0, 1.0)

                    val targetBoost = if (prof.usePhysicsBoost) {
                        if (gNow && !revNow) {
                            val seqSecondary = ((smoothRpm - 4050.0) / 1400.0).coerceIn(0.0, 1.0)
                            (physBoostNow * (0.78 + 0.22 * seqSecondary)).coerceIn(0.0, 1.0)
                        } else 0.0
                    } else {
                        if (gNow && !revNow && smoothRpm > 2200.0) {
                            min(1.0, (smoothRpm - 2200.0) / 3700.0) * (0.45 + 0.55 * smoothThrottle)
                        } else 0.0
                    }
                    boost += (targetBoost - boost) * (if (targetBoost > boost) 0.00060 else 0.0026)

                    val driftLoadBoost = smoothDrift * smoothThrottle * 0.22
                    val targetLoad = min(1.0, smoothThrottle * 0.76 + boost * 0.30 + shiftBlipEnv * 0.55 + driftLoadBoost)
                    smoothLoad += (targetLoad - smoothLoad) * 0.0024
                    shiftBlipEnv *= 0.9994
                    tipInEnv *= 0.99935
                    hbBiteEnv *= 0.9990

                    // =====================================================================
                    // 1. ИНДИВИДУАЛЬНЫЙ СИНТЕЗ ДВИГАТЕЛЯ (RB26DETT vs 2JZ-GTE)
                    // =====================================================================
                    val crankHz = smoothRpm / 60.0
                    crankPhase += 2.0 * PI * crankHz / SAMPLE_RATE
                    if (crankPhase >= 4.0 * PI) crankPhase -= 4.0 * PI

                    val rawNoise = randBipolar()
                    combJitter += (rawNoise - combJitter) * 0.009
                    val jitterMod = 1.0 + combJitter * (0.12 + 0.10 * idleBlend)

                    val p3 = crankPhase * 3.0
                    val p15 = crankPhase * 1.5
                    val pulseCore = sin(p3 + prof.firingShape3 * sin(p3))
                    val pulseBank = sin(p15 + prof.bankShape15 * sin(p15))
                    val evenBody = sin(crankPhase * 2.0 + 0.35) * prof.evenBody2Gain * (0.78 + 0.22 * smoothLoad)
                    val subGrowl = sin(crankPhase) * prof.subCrankGain * (0.85 + 0.30 * smoothLoad + 0.25 * idleBlend) +
                        sin(crankPhase * 0.5) * prof.subHalfGain * (0.70 + 0.85 * idleBlend)

                    // Верхняя музыкальная гармоника рядной шестёрки (плавно поёт на верхах, строго без писка!)
                    val topGate = ((rpmNorm - 0.35) / 0.65).coerceIn(0.0, 1.0)
                    val bodyMid = sin(crankPhase * 4.5 + 0.50) * prof.mid45Gain * (0.75 + 0.50 * smoothLoad) +
                        sin(crankPhase * 6.0 + 0.90) * prof.high6Gain * (0.60 + 0.70 * rpmNorm * (0.45 + 0.55 * smoothLoad)) +
                        sin(crankPhase * 7.5 + 1.25) * prof.topSing75Gain * topGate * (0.35 + 0.65 * smoothLoad)

                    val combAir = combAirLp.process(rawNoise) * (0.26 + 0.34 * smoothLoad)

                    var limiterMul = 1.0
                    if (gNow && smoothRpm > prof.limiterRpm) {
                        limiterPhase += 2.0 * PI * prof.limiterRateHz / SAMPLE_RATE
                        if (limiterPhase >= 2.0 * PI) limiterPhase -= 2.0 * PI
                        limiterMul = if (sin(limiterPhase) > 0.15) 1.0 else prof.limiterCutDepth
                    }

                    // A) Индивидуальный впуск (6-ITB bark на Skyline vs глубокий ресивер на Supra)
                    val tipInBoost = 1.0 + tipInEnv * prof.tipInSnapGain
                    val intakeRaw = (pulseBank * (0.55 * prof.bankSplit15Gain) +
                        evenBody * 0.75 +
                        pulseCore * 0.85 +
                        bodyMid * 0.50 +
                        combAir * 0.42) * jitterMod * tipInBoost
                    val intakeSat = tanh(intakeRaw * (1.02 + 1.05 * smoothLoad))
                    val intakeBark = intakeFormant1.process(intakeSat) * 0.88 + intakeFormant2.process(intakeSat) * 0.54
                    val intakeOut = intakeBark * (0.12 + 0.88 * smoothLoad) *
                        (prof.intakeGain + 0.11 * rpmNorm) * limiterMul * carSwitchFade

                    // B) Индивидуальный выхлоп + бульканье на сбросе газа
                    val exhRaw = (subGrowl +
                        evenBody +
                        pulseBank * prof.bankSplit15Gain +
                        pulseCore * prof.firingCore3Gain +
                        bodyMid * prof.exhaustHarmonicMix +
                        combAir * 0.44) * jitterMod
                    val bias = 0.15 * smoothLoad
                    val exhSat = (tanh((exhRaw + bias) * (prof.exhSatBase + prof.exhSatLoad * smoothLoad + driftLoadBoost * 0.55)) - tanh(bias)) * limiterMul

                    var overrunOut = 0.0
                    if (!gNow && smoothRpm > prof.burbleRpmMin && smoothThrottle < 0.18) {
                        if (abs(rawNoise) > 0.9958) {
                            burbleEnv = min(1.0, burbleEnv + 0.48 + 0.36 * rpmNorm)
                        }
                        burbleEnv *= 0.9962
                        burbleLp += (rawNoise * burbleEnv - burbleLp) * prof.burbleLpRate
                        val overNorm = ((smoothRpm - prof.burbleRpmMin) / 4000.0).coerceIn(0.0, 1.0)
                        overrunOut = burbleLp * prof.burbleGain * overNorm
                    }

                    // Волновод выхлопной трубы с индивидуальной длиной под модель авто
                    val pipeDelayed = exhDelayBuf[(exhDelayIdx - pipeDelay) and (EXHAUST_DELAY_LEN - 1)]
                    val pipeIn = exhSat + overrunOut + pipeDelayed * pipeFb
                    exhDelayBuf[exhDelayIdx] = pipeIn
                    exhDelayIdx = (exhDelayIdx + 1) and (EXHAUST_DELAY_LEN - 1)

                    val exhLp = exhMainLp.process(pipeIn)
                    val exhSub = exhSubBp.process(pipeIn) * prof.exhSubGain * (0.88 + 0.24 * smoothLoad)
                    val exhThroat = exhThroatBp.process(pipeIn) * prof.exhThroatGain * (0.76 + 0.24 * smoothLoad)
                    val exhRasp = exhRaspBp.process(pipeIn) * prof.exhRaspGain * (0.35 + 0.80 * rpmNorm * smoothLoad + smoothDrift * 0.38)
                    val exhVol = (prof.exhVolBase + prof.exhVolLoad * smoothLoad + 0.07 * rpmNorm) * carSwitchFade

                    // Тёплый мастер-фильтр двигателя: убирает цифровой песок, оставляет бархатный объём и полную моно-совместимость
                    val exhRawL = (exhLp * 1.04 + exhSub + exhThroat + exhRasp) * exhVol
                    val exhRawR = (exhLp * 0.96 + pipeDelayed * 0.10 + exhSub + exhThroat + exhRasp) * exhVol
                    val exhOutL = engineWarmLpL.process(exhRawL)
                    val exhOutR = engineWarmLpR.process(exhRawR)

                    // =====================================================================
                    // 2. ИНДИВИДУАЛЬНЫЙ ТВИН-ТУРБО НАДДУВ + ЗАДНЯЯ ПЕРЕДАЧА
                    // =====================================================================
                    val turboGain = boost * boost * (0.28 + 0.72 * smoothThrottle)
                    val turboAir = turboSpoolBp.process(rawNoise) * turboGain * prof.turboAirGain
                    var turboWhistle = 0.0
                    if (prof.turboWhistleGain > 0.0001 && turboGain > 0.02) {
                        // Мягкий шёлковый призвук крыльчатки последовательного твин-турбо 2JZ (960–1580 Гц, без резкого писка!)
                        val twHz = prof.turboWhistleBaseHz + boost * prof.turboWhistleSpanHz
                        turboWhistlePhase += 2.0 * PI * twHz / SAMPLE_RATE
                        if (turboWhistlePhase >= 2.0 * PI) turboWhistlePhase -= 2.0 * PI
                        val softSpool = sin(turboWhistlePhase) * 0.78 + sin(turboWhistlePhase * 1.5) * 0.22
                        turboWhistle = softSpool * turboGain * prof.turboWhistleGain
                    }
                    val turboL = (turboAir + turboWhistle) * carSwitchFade
                    val turboR = (turboAir * 0.93 + turboWhistle * 0.96) * carSwitchFade

                    var revGearWhine = 0.0
                    if (revNow && smoothSpeed > 0.5) {
                        val rgHz = 360.0 + smoothSpeed * 28.0
                        revGearPhase += 2.0 * PI * rgHz / SAMPLE_RATE
                        if (revGearPhase >= 2.0 * PI) revGearPhase -= 2.0 * PI
                        revGearWhine = sin(revGearPhase) * 0.022 * min(1.0, smoothSpeed / 6.0)
                    }

                    var bovFallback = 0.0
                    if (bovFallbackEnv > 0.005) {
                        bovFallbackTime += 1.0 / SAMPLE_RATE
                        val chop = max(0.0, sin(2.0 * PI * max(3.0, prof.bovFallbackChopHz - bovFallbackTime * 4.5) * bovFallbackTime))
                        bovFallback = bovFallbackBp.process(rawNoise) * bovFallbackEnv * (0.35 + 0.65 * chop) * 0.52
                        bovFallbackEnv *= exp(-4.8 / SAMPLE_RATE)
                    }

                    // =====================================================================
                    // 3. СОЧНЫЙ МНОГОСЛОЙНЫЙ ДРИФТ ШИН + ДОРОГА + БЛОКИРОВКА ТОРМОЗА
                    // =====================================================================
                    val spdNorm = min(1.0, smoothSpeed / 48.0)
                    val roadLow = roadRumbleLp.process(rawNoise) * spdNorm * 0.062
                    val roadWet = roadWetSprayBp.process(rawNoise) * spdNorm * spdNorm * 0.032

                    var driftOutL = 0.0
                    var driftOutR = 0.0
                    if (smoothDrift > 0.015) {
                        val dCurve = smoothDrift * (0.55 + 0.45 * smoothDrift)
                        val angNorm = (smoothDriftAngle / 42.0).coerceIn(0.0, 1.0)
                        driftWobblePhase += 2.0 * PI * 3.4 / SAMPLE_RATE
                        if (driftWobblePhase >= 2.0 * PI) driftWobblePhase -= 2.0 * PI
                        val organicMod = 1.0 + sin(driftWobblePhase) * 0.022 + combJitter * 0.035

                        var scrubSig = 0.0
                        if (scrubLoop != null && scrubLoop.frameCount > 2) {
                            val sRate = (scrubLoop.sampleRate.toDouble() / SAMPLE_RATE.toDouble()) *
                                (0.88 + spdNorm * 0.24 + smoothDrift * 0.14)
                            val si0 = scrubLoopPos.toInt() % scrubLoop.frameCount
                            val si1 = (si0 + 1) % scrubLoop.frameCount
                            val sFrac = scrubLoopPos - scrubLoopPos.toInt()
                            scrubSig = (scrubLoop.left[si0] + (scrubLoop.left[si1] - scrubLoop.left[si0]) * sFrac) *
                                (0.28 * smoothDrift)
                            scrubLoopPos += sRate
                            if (scrubLoopPos >= scrubLoop.frameCount) scrubLoopPos -= scrubLoop.frameCount
                        }

                        val screechAmt = ((smoothDrift - 0.08) / 0.92).coerceIn(0.0, 1.0)
                        val screechGain = (0.14 + 0.46 * (screechAmt * 0.65 + dCurve * 0.35)) * screechAmt
                        if (driftLoop != null && driftLoop.frameCount > 2 && screechAmt > 0.002) {
                            val dRate = (driftLoop.sampleRate.toDouble() / SAMPLE_RATE.toDouble()) *
                                (0.86 + spdNorm * 0.18 + angNorm * 0.16) * organicMod
                            val di0 = driftLoopPos.toInt() % driftLoop.frameCount
                            val di1 = (di0 + 1) % driftLoop.frameCount
                            val dFrac = driftLoopPos - driftLoopPos.toInt()
                            val rawDL = driftLoop.left[di0] + (driftLoop.left[di1] - driftLoop.left[di0]) * dFrac
                            val rawDR = if (driftLoop.isStereo) {
                                driftLoop.right[di0] + (driftLoop.right[di1] - driftLoop.right[di0]) * dFrac
                            } else rawDL
                            driftOutL = (rawDL * screechGain + scrubSig) * tirePanL
                            driftOutR = (rawDR * screechGain + scrubSig) * tirePanR
                            driftLoopPos += dRate
                            if (driftLoopPos >= driftLoop.frameCount) driftLoopPos -= driftLoop.frameCount
                        } else if (screechAmt > 0.002) {
                            val fb = (tireFallbackBp1.process(rawNoise) + tireFallbackBp2.process(rawNoise) * 0.7) * screechGain * 0.9
                            driftOutL = (fb + scrubSig) * tirePanL
                            driftOutR = (fb + scrubSig) * tirePanR
                        } else {
                            driftOutL = scrubSig * tirePanL
                            driftOutR = scrubSig * tirePanR
                        }
                    }

                    var brakeTireSig = 0.0
                    if (smoothBrakeLock > 0.02 || hbBiteEnv > 0.02) {
                        val chatter = 0.72 + 0.28 * sin(crankPhase * 1.1 + i * 0.004)
                        val brkNoise = brakeLockBp.process(rawNoise)
                        val bAmt = max(smoothBrakeLock, hbBiteEnv * 0.75)
                        brakeTireSig = tanh(brkNoise * 2.5) * bAmt * chatter * 0.28
                    }

                    val tireL = roadLow + roadWet + driftOutL + brakeTireSig * tirePanL
                    val tireR = roadLow * 0.95 + roadWet * 1.05 + driftOutR + brakeTireSig * tirePanR

                    var scrapeL = 0.0
                    var scrapeR = 0.0
                    if (smoothScrape > 0.015) {
                        val scSig = (scrapeBp1.process(rawNoise) * 0.65 + scrapeBp2.process(rawNoise) * 0.55) * smoothScrape * 0.34
                        scrapeL = scSig * scrapePanL
                        scrapeR = scSig * scrapePanR
                    }

                    // =====================================================================
                    // 4. ПОЛИФОНИЧЕСКИЙ СЭМПЛЕР WAV (BOV, ОТСТРЕЛЫ, КПП, РУЧНИК, УДАРЫ)
                    // =====================================================================
                    var oneShotL = 0.0
                    var oneShotR = 0.0
                    var oneShotRev = 0.0
                    for (v in voices) {
                        if (!v.active) continue
                        val smp = v.sample ?: continue
                        val idx0 = v.pos.toInt()
                        if (idx0 >= smp.frameCount - 1) {
                            v.active = false
                            continue
                        }
                        val frac = v.pos - idx0
                        val sL = smp.left[idx0] + (smp.left[idx0 + 1] - smp.left[idx0]) * frac
                        val sR = if (smp.isStereo) {
                            smp.right[idx0] + (smp.right[idx0 + 1] - smp.right[idx0]) * frac
                        } else sL
                        val outL = sL * v.gainL
                        val outR = sR * v.gainR
                        oneShotL += outL
                        oneShotR += outR
                        oneShotRev += (outL + outR) * 0.5 * v.sendReverb
                        v.pos += v.rate
                    }

                    // =====================================================================
                    // 5. НОЧНАЯ ГОРОДСКАЯ АТМОСФЕРА ЯПОНИИ
                    // =====================================================================
                    var ambL = 0.0
                    var ambR = 0.0
                    if (ambSample != null && ambSample.frameCount > 2) {
                        val aIdx0 = ambPos.toInt() % ambSample.frameCount
                        val aIdx1 = (aIdx0 + 1) % ambSample.frameCount
                        val aFrac = ambPos - ambPos.toInt()
                        val rawAmbL = ambSample.left[aIdx0] + (ambSample.left[aIdx1] - ambSample.left[aIdx0]) * aFrac
                        val rawAmbR = ambSample.right[aIdx0] + (ambSample.right[aIdx1] - ambSample.right[aIdx0]) * aFrac
                        val ambDuck = (1.0 - smoothTunnel * 0.65) * (1.0 - rpmNorm * 0.42)
                        val ambVol = 0.13 * ambDuck
                        ambL = rawAmbL * ambVol
                        ambR = rawAmbR * ambVol
                        ambPos += ambRate
                        if (ambPos >= ambSample.frameCount) ambPos -= ambSample.frameCount
                    }

                    // =====================================================================
                    // 6. АКУСТИЧЕСКОЕ ЭХО УЛИЦ И ТОННЕЛЕЙ SHUTOKU
                    // =====================================================================
                    val carDryL = exhOutL + intakeOut + turboL + revGearWhine + bovFallback + tireL + scrapeL
                    val carDryR = exhOutR + intakeOut + turboR + revGearWhine + bovFallback + tireR + scrapeR

                    val tap1L = revBufL[(revIdx - 1019) and (REVERB_LEN - 1)]
                    val tap2L = revBufL[(revIdx - 1811) and (REVERB_LEN - 1)]
                    val tap3L = revBufL[(revIdx - 2953) and (REVERB_LEN - 1)]
                    val tap1R = revBufR[(revIdx - 1103) and (REVERB_LEN - 1)]
                    val tap2R = revBufR[(revIdx - 1933) and (REVERB_LEN - 1)]
                    val tap3R = revBufR[(revIdx - 3079) and (REVERB_LEN - 1)]

                    val wetInL = exhOutL * 0.90 + intakeOut * 0.55 + driftOutL * 0.85 + oneShotRev
                    val wetInR = exhOutR * 0.90 + intakeOut * 0.55 + driftOutR * 0.85 + oneShotRev
                    val fbL = (tap1L * 0.42 + tap2R * 0.34 + tap3L * 0.24) * 0.45
                    val fbR = (tap1R * 0.42 + tap2L * 0.34 + tap3R * 0.24) * 0.45
                    revLpL += (fbL - revLpL) * 0.28
                    revLpR += (fbR - revLpR) * 0.28
                    revBufL[revIdx] = wetInL + revLpL
                    revBufR[revIdx] = wetInR + revLpR
                    revIdx = (revIdx + 1) and (REVERB_LEN - 1)

                    val revMix = 0.08 + smoothTunnel * 0.36
                    val mixL = carDryL + oneShotL + ambL + (tap1L * 0.55 + tap2L * 0.35 + tap3L * 0.25) * revMix
                    val mixR = carDryR + oneShotR + ambR + (tap1R * 0.55 + tap2R * 0.35 + tap3R * 0.25) * revMix

                    // =====================================================================
                    // 7. МАСТЕР-ШИНА: DC-БЛОКЕР + МЯГКИЙ СТЕРЕО-ЛИМИТЕР
                    // =====================================================================
                    val dcL = mixL - dcPrevInL + 0.996 * dcPrevOutL
                    dcPrevInL = mixL; dcPrevOutL = dcL
                    val dcR = mixR - dcPrevInR + 0.996 * dcPrevOutR
                    dcPrevInR = mixR; dcPrevOutR = dcR

                    val peak = max(abs(dcL), abs(dcR))
                    val desiredLim = if (peak > 0.80) 0.80 / peak else 1.0
                    limiterGain += (desiredLim - limiterGain) * (if (desiredLim < limiterGain) 0.08 else 0.0006)

                    val finalL = tanh(dcL * limiterGain * masterGain * 1.06).coerceIn(-0.98, 0.98)
                    val finalR = tanh(dcR * limiterGain * masterGain * 1.06).coerceIn(-0.98, 0.98)

                    pcmOut[i * 2] = (finalL * 32767.0).toInt().toShort()
                    pcmOut[i * 2 + 1] = (finalR * 32767.0).toInt().toShort()
                }
                track.write(pcmOut, 0, pcmOut.size)
            }
        } catch (_: Throwable) {
        } finally {
            try {
                track.stop()
                track.release()
            } catch (_: Throwable) {
            }
        }
    }
}
