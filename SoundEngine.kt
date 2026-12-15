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
 * Гибридная стерео-аудиосистема Nissan Skyline GT-R R34 (RB26DETT) — v1.8:
 * - Глубокий, плотный, мускулистый разгон рядной шестёрки RB26DETT (асимметричные импульсы сгорания 3x +
 *   раздельный твин-скролл 1.5x + мощный нижний и средне-низкий рык 105–540 Гц, БЕЗ писклявых высоких синусоид!)
 * - Тёплый воздушный наддув твин-турбо (без писка на разгоне и скорости) + блоу-офф флаттер (rb26_bov_flutter.wav)
 *   + сочные титановые отстрелы выхлопа (exhaust_pop.wav), синхронизированные с синим пламенем
 * - Выразительный живой дрифт: двухслойные бесшовные стерео WAV-лупы шин (tire_scrub_loop.wav + tire_drift_loop.wav)
 *   с динамическим питчем от скорости/угла заноса, стерео-панорамой, агрессивным подхватом выхлопа в заносе
 *   и тишиной в спокойных поворотах
 * - Переключения КПП Getrag, трещотка ручника, удары и скрежет об отбойники, ночная атмосфера Токио и эхо тоннелей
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

    fun updateFromGame(
        car: Car,
        gasPressed: Boolean,
        handbrakePressed: Boolean,
        flameInt: Float,
        dt: Float
    ) {
        val p = car.physics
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
                // Мёртвая зона ~7.8°: обычные спокойные повороты молчат, но настоящий занос откликается живо и сочно!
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
            name = "ShutokuAudioRB26"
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

        // === ГЛУБОКИЕ ТЁПЛЫЕ ФИЛЬТРЫ RB26DETT (НИКАКОГО ПИСКА НА РАЗГОНЕ И ВЫСОКОЙ СКОРОСТИ!) ===
        // 6-ITB Впуск: басовитый грудной рык впуска (275 Гц и 560 Гц вместо резких 880/1350 Гц)
        val intakeFormant1 = Biquad().apply { setBandpass(275.0, 1.8) }
        val intakeFormant2 = Biquad().apply { setBandpass(560.0, 1.9) }
        val combAirLp = Biquad().apply { setLowpass(560.0, 0.85) }

        // Титановый выхлоп RB26: мощный бас 108 Гц + сочный баритон 245 Гц + контролируемый металлический рык 520 Гц
        val exhSubBp = Biquad().apply { setBandpass(108.0, 1.45) }
        val exhThroatBp = Biquad().apply { setBandpass(245.0, 1.75) }
        val exhRaspBp = Biquad().apply { setBandpass(520.0, 2.0) }
        val exhMainLp = Biquad().apply { setLowpass(820.0, 0.80) }

        // Волновод выхлопной трубы (~3.15 мс -> 139 отсчётов @ 44.1 кГц, глубже и теплее резонанс банки!)
        val exhDelayBuf = DoubleArray(EXHAUST_DELAY_LEN)
        var exhDelayIdx = 0

        // Мягкий воздушный наддув твин-турбо (фильтрация воздуха 1150–2150 Гц — 0% писклявых синусоид!)
        val turboSpoolBp = Biquad().apply { setBandpass(1450.0, 2.2) }
        val bovFallbackBp = Biquad().apply { setBandpass(1600.0, 3.6) }

        // Дорога, дрифт-шины (резервный DSP + окраска под скорость) и жёсткое торможение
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
        var revGearPhase = 0.0
        var limiterPhase = 0.0
        var ambPos = 0.0
        var driftLoopPos = 0.0
        var scrubLoopPos = 0.0
        var driftWobblePhase = 0.0

        var smoothRpm = 950.0
        var smoothThrottle = 0.0
        var smoothLoad = 0.0
        var boost = 0.0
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
                val targetMaster = if (running) 1.0 else 0.0
                val spNow = speed.toDouble()
                val latNow = lateralSpeed.toDouble()
                val gNow = gas
                val hbNow = handbrake
                val revNow = reversing
                val rpmNow = engineRpm.toDouble().coerceIn(850.0, 7900.0)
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

                // 1. Переключения передач Getrag + BOV флаттер под наддувом
                if (gearNow != prevGear && running) {
                    val isUpshift = gearNow > prevGear && prevGear > 0 && gearNow > 0
                    val isDownshift = gearNow < prevGear && prevGear > 0 && gearNow > 0
                    if (isUpshift || isDownshift || gearNow == 0) {
                        val shiftPitch = when {
                            isUpshift -> 1.04 + randBipolar() * 0.04
                            isDownshift -> 0.85 + randBipolar() * 0.04
                            else -> 0.92
                        }
                        triggerSample(assetsBank.gearShift, 0.36f, shiftPitch, 0f, 0.14f)
                        if (isDownshift && rpmNow > 2500.0) {
                            shiftBlipEnv = 0.60
                        }
                        if (isUpshift && boost > 0.22 && bovCooldown <= 0.0) {
                            val bovGain = (0.28 + boost * 0.34).toFloat()
                            val bovPitch = 0.90 + boost * 0.22 + randBipolar() * 0.03
                            if (assetsBank.bovFlutter != null) {
                                triggerSample(assetsBank.bovFlutter, bovGain, bovPitch, 0.06f, 0.36f)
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
                if (prevGas && !gNow && boost > 0.22 && bovCooldown <= 0.0 && running) {
                    val bovGain = (0.26 + boost * 0.38).toFloat()
                    val bovPitch = 0.88 + boost * 0.24 + randBipolar() * 0.04
                    if (assetsBank.bovFlutter != null) {
                        triggerSample(assetsBank.bovFlutter, bovGain, bovPitch, 0.05f, 0.36f)
                    } else {
                        bovFallbackEnv = min(1.0, boost)
                        bovFallbackTime = 0.0
                    }
                    bovCooldown = 0.22
                }
                prevGas = gNow

                // 3. Отстрелы титанового выхлопа — 100% синхронизированы с синим пламенем!
                if (flameNow > 0.24f && prevFlameInt <= 0.18f && popCooldown <= 0.0 && running) {
                    val popGain = (0.38f + min(0.30f, flameNow * 0.30f))
                    val popPitch = 0.86 + randBipolar() * 0.14
                    triggerSample(assetsBank.exhaustPop, popGain, popPitch, -0.10f, 0.50f)
                    popCooldown = 0.085
                }
                prevFlameInt = flameNow

                // 4. Ручник: чёткая трещотка + мощный первичный срыв задних колёс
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
                val rpmNormBlock = ((smoothRpm - 900.0) / 6900.0).coerceIn(0.0, 1.0)
                // Потолок ФНЧ выхлопа ограничен 1340 Гц -> всегда глубокий мускулистый бас и ноль писка!
                val exhCutoff = 260.0 + rpmNormBlock * 760.0 + smoothLoad * 320.0
                exhMainLp.setLowpass(exhCutoff, 0.82)
                combAirLp.setLowpass(420.0 + rpmNormBlock * 360.0, 0.85)
                turboSpoolBp.setBandpass(1150.0 + boost * 950.0, 2.2)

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
                    smoothRpm += (rpmNow - smoothRpm) * 0.0017
                    smoothThrottle += (targetThrottle - smoothThrottle) * 0.0028
                    smoothSpeed += (spNow - smoothSpeed) * 0.0010
                    smoothLat += (latNow - smoothLat) * 0.0018
                    smoothDrift += (driftNow - smoothDrift) * (if (driftNow > smoothDrift) 0.0038 else 0.0015)
                    smoothDriftAngle += (driftAngNow - smoothDriftAngle) * 0.0018
                    smoothBrakeLock += (brakeLockNow - smoothBrakeLock) * (if (brakeLockNow > smoothBrakeLock) 0.0038 else 0.0028)
                    smoothTunnel += (tunNow - smoothTunnel) * 0.0005
                    smoothScrape += (scrapeTarget - smoothScrape) * (if (scrapeTarget > smoothScrape) 0.004 else 0.0018)

                    val rpmNorm = ((smoothRpm - 900.0) / 6900.0).coerceIn(0.0, 1.0)
                    val idleBlend = ((1350.0 - smoothRpm) / 450.0).coerceIn(0.0, 1.0)

                    val targetBoost = if (gNow && !revNow && smoothRpm > 2200.0) {
                        min(1.0, (smoothRpm - 2200.0) / 3700.0) * (0.45 + 0.55 * smoothThrottle)
                    } else 0.0
                    boost += (targetBoost - boost) * (if (targetBoost > boost) 0.00052 else 0.0026)

                    // Дополнительная агрессия и нагрузка мотора во время дрифта под газом!
                    val driftLoadBoost = smoothDrift * smoothThrottle * 0.22
                    val targetLoad = min(1.0, smoothThrottle * 0.76 + boost * 0.30 + shiftBlipEnv * 0.55 + driftLoadBoost)
                    smoothLoad += (targetLoad - smoothLoad) * 0.0024
                    shiftBlipEnv *= 0.9994
                    hbBiteEnv *= 0.9990

                    // =====================================================================
                    // 1. ГЛУБОКИЙ РЯДНЫЙ 6-ЦИЛИНДРОВЫЙ ДВИГАТЕЛЬ RB26DETT (0% ПИСКА!)
                    // =====================================================================
                    val crankHz = smoothRpm / 60.0
                    crankPhase += 2.0 * PI * crankHz / SAMPLE_RATE
                    if (crankPhase >= 4.0 * PI) crankPhase -= 4.0 * PI

                    val rawNoise = randBipolar()
                    combJitter += (rawNoise - combJitter) * 0.009
                    val jitterMod = 1.0 + combJitter * (0.14 + 0.10 * idleBlend)

                    // Асимметричные газовые импульсы сгорания 6 цилиндров (1-5-3-6-2-4):
                    // вместо тонких синусоид — плотные скруглённые толчки давления выхлопа!
                    val p3 = crankPhase * 3.0
                    val p15 = crankPhase * 1.5
                    val pulseCore = sin(p3 + 0.42 * sin(p3))
                    val pulseBank = sin(p15 + 0.35 * sin(p15))
                    // Грудной суб-бас коленвала остаётся мощным даже на 6000–7600 об/мин (не истончается на скорости!)
                    val subGrowl = sin(crankPhase) * (0.38 + 0.16 * smoothLoad + 0.14 * idleBlend) +
                        sin(crankPhase * 0.5) * (0.20 + 0.22 * idleBlend)
                    // Тёплая середина рядной шестёрки (4.5x и 6x) — без писклявых 9x и 12x!
                    val bodyMid = sin(crankPhase * 4.5 + 0.50) * (0.24 + 0.16 * smoothLoad) +
                        sin(crankPhase * 6.0 + 0.90) * (0.18 + 0.18 * rpmNorm * (0.45 + 0.55 * smoothLoad))
                    val combAir = combAirLp.process(rawNoise) * (0.28 + 0.36 * smoothLoad)

                    var limiterMul = 1.0
                    if (gNow && smoothRpm > 7640.0) {
                        limiterPhase += 2.0 * PI * 18.5 / SAMPLE_RATE
                        if (limiterPhase >= 2.0 * PI) limiterPhase -= 2.0 * PI
                        limiterMul = if (sin(limiterPhase) > 0.15) 1.0 else 0.16
                    }

                    // A) Глубокий 6-ITB впуск (грудной отклик на газ 275 / 560 Гц)
                    val intakeRaw = (pulseBank * 0.72 + pulseCore * 0.85 + bodyMid * 0.48 + combAir * 0.40) * jitterMod
                    val intakeSat = tanh(intakeRaw * (1.05 + 1.10 * smoothLoad))
                    val intakeBark = intakeFormant1.process(intakeSat) * 0.85 + intakeFormant2.process(intakeSat) * 0.55
                    val intakeOut = intakeBark * (0.12 + 0.88 * smoothLoad) * (0.16 + 0.12 * rpmNorm) * limiterMul

                    // B) Мощный титановый выхлоп RB26 + бульканье на сбросе газа
                    val exhRaw = (subGrowl * 0.88 + pulseBank * 1.06 + pulseCore * 1.15 + bodyMid * 0.50 + combAir * 0.48) * jitterMod
                    val bias = 0.16 * smoothLoad
                    val exhSat = (tanh((exhRaw + bias) * (1.25 + 1.05 * smoothLoad + driftLoadBoost * 0.6)) - tanh(bias)) * limiterMul

                    // Бульканье/потрескивание при сбросе газа выше 2800 RPM (особенно в перекладках дрифта!)
                    var overrunOut = 0.0
                    if (!gNow && smoothRpm > 2800.0 && smoothThrottle < 0.18) {
                        if (abs(rawNoise) > 0.9960) {
                            burbleEnv = min(1.0, burbleEnv + 0.48 + 0.36 * rpmNorm)
                        }
                        burbleEnv *= 0.9960
                        burbleLp += (rawNoise * burbleEnv - burbleLp) * 0.085
                        overrunOut = burbleLp * 0.54 * ((smoothRpm - 2800.0) / 4200.0).coerceIn(0.0, 1.0)
                    }

                    // Волновод выхлопной трубы (139 отсчётов ~ 3.15 мс)
                    val pipeDelayed = exhDelayBuf[(exhDelayIdx - 139) and (EXHAUST_DELAY_LEN - 1)]
                    val pipeIn = exhSat + overrunOut + pipeDelayed * 0.25
                    exhDelayBuf[exhDelayIdx] = pipeIn
                    exhDelayIdx = (exhDelayIdx + 1) and (EXHAUST_DELAY_LEN - 1)

                    val exhLp = exhMainLp.process(pipeIn)
                    val exhSub = exhSubBp.process(pipeIn) * (0.85 + 0.25 * smoothLoad)
                    val exhThroat = exhThroatBp.process(pipeIn) * (0.72 + 0.22 * smoothLoad)
                    val exhRasp = exhRaspBp.process(pipeIn) * (0.14 + 0.26 * rpmNorm * smoothLoad + smoothDrift * 0.14)
                    val exhVol = 0.26 + 0.17 * smoothLoad + 0.07 * rpmNorm
                    val exhOutL = (exhLp * 1.05 + exhSub + exhThroat + exhRasp) * exhVol
                    val exhOutR = (exhLp * 0.90 + pipeDelayed * 0.18 + exhSub + exhThroat + exhRasp) * exhVol

                    // =====================================================================
                    // 2. ТЁПЛЫЙ ВОЗДУШНЫЙ НАДДУВ ТВИН-ТУРБО (БЕЗ ПИСКА!) + ТОЛЬКО ЗАДНЯЯ КПП
                    // =====================================================================
                    val turboGain = boost * boost * (0.28 + 0.72 * smoothThrottle)
                    val turboSpool = turboSpoolBp.process(rawNoise) * turboGain * 0.15
                    val turboL = turboSpool
                    val turboR = turboSpool * 0.92

                    // Никакого писклявого воя коробки на передних передачах — только лёгкий звук задней передачи!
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
                        val chop = max(0.0, sin(2.0 * PI * (16.5 - bovFallbackTime * 5.0) * bovFallbackTime))
                        bovFallback = bovFallbackBp.process(rawNoise) * bovFallbackEnv * (0.30 + 0.70 * chop) * 0.55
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
                        // Нелинейная кривая отклика: уже в среднем заносе дрифт звучит мощно, а в глубоком — яростно!
                        val dCurve = smoothDrift * (0.55 + 0.45 * smoothDrift)
                        val angNorm = (smoothDriftAngle / 42.0).coerceIn(0.0, 1.0)
                        driftWobblePhase += 2.0 * PI * 3.4 / SAMPLE_RATE
                        if (driftWobblePhase >= 2.0 * PI) driftWobblePhase -= 2.0 * PI
                        val organicMod = 1.0 + sin(driftWobblePhase) * 0.022 + combJitter * 0.035

                        // Слой A: шершавый срыв и трение резины по влажному асфальту (tire_scrub_loop.wav)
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

                        // Слой B: агрессивный стерео-визг горячих шин (tire_drift_loop.wav) с динамическим питчем!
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

                    // Отдельный низкий рваный срыв при резком торможении / блокировке колёс или ударе по ручнику
                    var brakeTireSig = 0.0
                    if (smoothBrakeLock > 0.02 || hbBiteEnv > 0.02) {
                        val chatter = 0.72 + 0.28 * sin(crankPhase * 1.1 + i * 0.004)
                        val brkNoise = brakeLockBp.process(rawNoise)
                        val bAmt = max(smoothBrakeLock, hbBiteEnv * 0.75)
                        brakeTireSig = tanh(brkNoise * 2.5) * bAmt * chatter * 0.28
                    }

                    val tireL = roadLow + roadWet + driftOutL + brakeTireSig * tirePanL
                    val tireR = roadLow * 0.95 + roadWet * 1.05 + driftOutR + brakeTireSig * tirePanR

                    // Скрежет металла об отбойник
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

                    // Дрифт и выхлоп ощутимо отражаются от стен ночных кварталов и гулко ревут в тоннелях!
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
