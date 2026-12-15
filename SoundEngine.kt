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
 * Полноценная гибридная стерео-аудиосистема Nissan Skyline GT-R R34 (RB26DETT) для Android (44.1 кГц, 0 аллокаций в цикле):
 * - Рядный 6-цилиндровый двигатель RB26DETT (3 вспышки за оборот, раздельный коллектор 3+3, 6-ITB впуск + титановый выхлоп
 *   с фиксированными резонансными формантами, волноводом выхлопной трубы, отсечкой и прострелами/хлопками при сбросе газа)
 * - Твин-турбо наддув (стерео-свист 2 турбин + воздушный поток) и блоу-офф / компрессорный флаттер (stu-tu-tu) из WAV-сэмпла
 * - Многослойный звук шин: мокрый асфальт на скорости, прогрессивный дрифт-визг (0 визга в спокойном повороте!),
 *   отдельная жёсткая блокировка при торможении и механическая трещотка + срыв задней оси при ручнике
 * - Переключения 6-ступенчатой КПП Getrag, удары и скрежет об отбойники (синхронизированы с физикой и искрами),
 *   ночная городская атмосфера Японии после дождя и стерео-реверберация в тоннелях
 * - DC-блокер, плавный fade-in/fade-out без щелчков и мягкий мастеринг-лимитер без перегрузок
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

        fun setPeaking(freqHz: Double, q: Double, gainLinear: Double) {
            val f = freqHz.coerceIn(30.0, SAMPLE_RATE * 0.45)
            val w0 = 2.0 * PI * f / SAMPLE_RATE
            val cw = cos(w0)
            val a = max(0.1, gainLinear)
            val alpha = sin(w0) / (2.0 * max(0.3, q))
            val invA0 = 1.0 / (1.0 + alpha / a)
            b0 = (1.0 + alpha * a) * invA0
            b1 = (-2.0 * cw) * invA0
            b2 = (1.0 - alpha * a) * invA0
            a1 = (-2.0 * cw) * invA0
            a2 = (1.0 - alpha / a) * invA0
        }

        fun process(x: Double): Double {
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            return y
        }
    }

    /** Предвыделенный слот полифонического WAV-сэмплера с линейной интерполяцией и стерео-панорамой. */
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

    // Телеметрия игрового потока (читается lock-free аудиотредом каждый блок ~11.6 мс)
    @Volatile var speed = 0f
    @Volatile var forwardSpeed = 0f
    @Volatile var lateralSpeed = 0f
    @Volatile var slip = 0f
    @Volatile var rearDriftSlip = 0f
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

    // Потокобезопасные одноразовые триггеры от физики (удары об отбойник)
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

    /**
     * Обновляет всю игровую телеметрию за один вызов из GameRenderer (0 аллокаций).
     * Вызывается ДО того, как sparksEffect сбросит collisionImpulse!
     */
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
        gas = gasPressed || p.reverseThrottle > 0.05f
        braking = p.isBraking
        handbrake = handbrakePressed
        handbrakeBlend = p.handbrakeBlend
        reversing = p.isReversing
        engineRpm = p.engineRpm
        gear = p.gear
        tunnelFactor = car.tunnelFactor
        flameIntensity = flameInt

        // Разделяем фактическое скольжение в дрифте (задние колёса) и жёсткое торможение/блокировку
        var maxRearDrift = 0f
        var maxBrakeLock = 0f
        val sp = p.speed
        for (i in 0 until 4) {
            val w = p.wheels[i]
            if (!w.grounded || w.normalLoad < 130f) continue
            val isRear = !w.config.isSteerable
            if (isRear && sp > 2.6f) {
                val latEx = max(0f, abs(w.slipAngle) - 0.165f) // ~9.5° мёртвая зона: спокойные повороты не визжат!
                val spinEx = max(0f, w.slipRatio - 0.25f)
                val hbEx = if (p.handbrakeBlend > 0.12f) max(0f, -w.slipRatio - 0.20f) else 0f
                val dRaw = max(latEx * 2.15f, max(spinEx * 1.45f, hbEx * 1.35f))
                val dScaled = (dRaw * min(1f, (sp - 2.2f) / 7.5f)).coerceIn(0f, 1f)
                if (dScaled > maxRearDrift) maxRearDrift = dScaled
            }
            if (p.isBraking && sp > 7.5f && w.slipRatio < -0.26f) {
                val bDepth = ((-w.slipRatio - 0.26f) / 0.65f).coerceIn(0f, 1f)
                val bScaled = (bDepth * min(1f, (sp - 7.5f) / 10.0f)).coerceIn(0f, 1f)
                if (bScaled > maxBrakeLock) maxBrakeLock = bScaled
            }
        }
        rearDriftSlip = maxRearDrift
        brakeLockSlip = maxBrakeLock

        // Регистрация удара и скольжения кузова об отбойник
        val imp = p.collisionImpulse
        val scr = p.collisionScrape
        if (imp > 0.9f || scr > 2.5f) {
            val fx = sin(p.yaw); val fz = cos(p.yaw)
            val lx = fz; val lz = -fx
            val dx = p.collisionContactX - p.x
            val dz = p.collisionContactZ - p.z
            // +X локально слева -> отрицательный pan (левый канал), правый борт -> положительный pan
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

        // Быстрый PRNG Xorshift32 (0 аллокаций, в 10x быстрее java.util.Random)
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

        // === ФИЛЬТРЫ RB26DETT (ВПУСК + ТИТАНОВЫЙ ВЫХЛОП + ТУРБИНЫ + ШИНЫ + СКРЕЖЕТ) ===
        // 6-ITB впуск (2 фиксированные форманты + воздушный шум)
        val intakeFormant1 = Biquad().apply { setBandpass(315.0, 2.1) }
        val intakeFormant2 = Biquad().apply { setBandpass(880.0, 2.4) }
        val intakeAirBp = Biquad().apply { setBandpass(1350.0, 1.3) }

        // Титановый выхлоп RB26 (3 фиксированные физические моды трубы + динамический ФНЧ)
        val exhFormantLow = Biquad().apply { setPeaking(114.0, 1.8, 1.75) }
        val exhFormantMid = Biquad().apply { setPeaking(265.0, 2.0, 1.45) }
        val exhFormantRasp = Biquad().apply { setBandpass(650.0, 2.3) }
        val exhMainLp = Biquad().apply { setLowpass(900.0, 0.78) }

        // Волновод выхлопной трубы (2.85 мс отражение -> характерный живой металлический тембр RB26!)
        val exhDelayBuf = DoubleArray(EXHAUST_DELAY_LEN)
        var exhDelayIdx = 0

        // Турбины (поток сжатого воздуха) + резервный BOV-фильтр
        val turboAirBp = Biquad().apply { setBandpass(3300.0, 2.8) }
        val bovFallbackBp = Biquad().apply { setBandpass(1650.0, 3.8) }

        // Дорога (мокрый асфальт) и дрифт-шины (3 резонансные моды визга + шероховатый скраб + тормозная блокировка)
        val roadRumbleLp = Biquad().apply { setLowpass(125.0, 0.8) }
        val roadWetSprayBp = Biquad().apply { setBandpass(1950.0, 0.9) }
        val tireScrubBp = Biquad().apply { setBandpass(1280.0, 1.5) }
        val tireSquealF1 = Biquad().apply { setBandpass(720.0, 6.5) }
        val tireSquealF2 = Biquad().apply { setBandpass(940.0, 7.2) }
        val tireSquealF3 = Biquad().apply { setBandpass(1210.0, 6.0) }
        val brakeLockBp = Biquad().apply { setBandpass(520.0, 3.6) }

        // Металлический скрежет кузова об отбойник
        val scrapeBp1 = Biquad().apply { setBandpass(2150.0, 4.2) }
        val scrapeBp2 = Biquad().apply { setBandpass(3850.0, 5.0) }

        // Стерео-реверберация тоннелей (кольцевые буферы L/R с 3 отводами и ФНЧ-затуханием)
        val revBufL = DoubleArray(REVERB_LEN)
        val revBufR = DoubleArray(REVERB_LEN)
        var revIdx = 0
        var revLpL = 0.0
        var revLpR = 0.0

        // Фазы и сглаженные состояния
        var crankPhase = 0.0
        var turboPhaseL = 0.0
        var turboPhaseR = 0.0
        var gearWhinePhase = 0.0
        var tireOsc1 = 0.0
        var tireOsc2 = 0.0
        var limiterPhase = 0.0
        var ambPos = 0.0

        var smoothRpm = 950.0
        var smoothThrottle = 0.0
        var smoothLoad = 0.0
        var boost = 0.0
        var smoothDrift = 0.0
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
        var filterUpdateCounter = 0

        // Мастер-динамика: DC-блокер + плавный fade-in/out + мягкий стерео-лимитер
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
                val brkNow = braking
                val hbNow = handbrake
                val hbBlendNow = handbrakeBlend.toDouble()
                val revNow = reversing
                val rpmNow = engineRpm.toDouble().coerceIn(850.0, 7900.0)
                val gearNow = gear
                val tunNow = tunnelFactor.toDouble().coerceIn(0.0, 1.0)
                val driftNow = rearDriftSlip.toDouble().coerceIn(0.0, 1.0)
                val brakeLockNow = brakeLockSlip.toDouble().coerceIn(0.0, 1.0)
                val flameNow = flameIntensity
                val scrapeTarget = wallScrapeSpeed.toDouble().coerceIn(0.0, 1.0)
                val scrapePanNow = wallScrapePan

                bovCooldown = max(0.0, bovCooldown - dtBlock)
                impactCooldown = max(0.0, impactCooldown - dtBlock)
                popCooldown = max(0.0, popCooldown - dtBlock)

                // 1. Событие переключения передач (6-ступенчатая Getrag R34)
                if (gearNow != prevGear && running) {
                    val isUpshift = gearNow > prevGear && prevGear > 0 && gearNow > 0
                    val isDownshift = gearNow < prevGear && prevGear > 0 && gearNow > 0
                    if (isUpshift || isDownshift || gearNow == 0) {
                        val shiftPitch = when {
                            isUpshift -> 1.06 + randBipolar() * 0.04
                            isDownshift -> 0.86 + randBipolar() * 0.04
                            else -> 0.94
                        }
                        triggerSample(assetsBank.gearShift, 0.34f, shiftPitch, 0f, 0.12f)
                        if (isDownshift && rpmNow > 2600.0) {
                            shiftBlipEnv = 0.55
                        }
                        // Сброс давления твин-турбо (BOV flutter) на переключении вверх под наддувом!
                        if (isUpshift && boost > 0.24 && bovCooldown <= 0.0) {
                            val bovGain = (0.24 + boost * 0.32).toFloat()
                            val bovPitch = 0.92 + boost * 0.24 + randBipolar() * 0.03
                            if (assetsBank.bovFlutter != null) {
                                triggerSample(assetsBank.bovFlutter, bovGain, bovPitch, 0.06f, 0.35f)
                            } else {
                                bovFallbackEnv = min(1.0, boost * 0.95)
                                bovFallbackTime = 0.0
                            }
                            bovCooldown = 0.22
                        }
                    }
                    prevGear = gearNow
                }

                // 2. Сброс давления турбины при отпускании газа под наддувом
                if (prevGas && !gNow && boost > 0.24 && bovCooldown <= 0.0 && running) {
                    val bovGain = (0.22 + boost * 0.36).toFloat()
                    val bovPitch = 0.88 + boost * 0.26 + randBipolar() * 0.04
                    if (assetsBank.bovFlutter != null) {
                        triggerSample(assetsBank.bovFlutter, bovGain, bovPitch, 0.05f, 0.35f)
                    } else {
                        bovFallbackEnv = min(1.0, boost)
                        bovFallbackTime = 0.0
                    }
                    bovCooldown = 0.24
                }
                prevGas = gNow

                // 3. Хлопок / прострел титанового выхлопа — 100% синхронизирован с синим пламенем ExhaustFlameEffect!
                if (flameNow > 0.24f && prevFlameInt <= 0.18f && popCooldown <= 0.0 && running) {
                    val popGain = (0.34f + min(0.28f, flameNow * 0.28f))
                    val popPitch = 0.88 + randBipolar() * 0.14
                    triggerSample(assetsBank.exhaustPop, popGain, popPitch, -0.10f, 0.48f)
                    popCooldown = 0.085
                }
                prevFlameInt = flameNow

                // 4. Механический щелчок ручника и резкий срыв задних колёс
                if (hbNow && !prevHandbrake && spNow > 2.5 && running) {
                    triggerSample(assetsBank.handbrakePull, 0.28f, 0.96 + randBipolar() * 0.06, 0.08f, 0.05f)
                    if (spNow > 6.0) hbBiteEnv = min(1.0, spNow / 24.0)
                }
                prevHandbrake = hbNow

                // 5. Столкновение с отбойником (синхронизировано с физикой и искрами)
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
                    val impGain = (0.26f + impStr * 0.56f).coerceIn(0.20f, 0.84f)
                    val impPitch = 0.88 + (1.0 - impStr) * 0.18 + randBipolar() * 0.06
                    triggerSample(assetsBank.barrierImpact, impGain, impPitch, impPan, 0.42f)
                    impactCooldown = 0.13
                }

                // 6. Периодическое обновление параметров динамических фильтров (1 раз на 11.6 мс -> 0 щелчков и минимум CPU!)
                filterUpdateCounter++
                val rpmNormBlock = ((smoothRpm - 900.0) / 6900.0).coerceIn(0.0, 1.0)
                val exhCutoff = 280.0 + rpmNormBlock * 2350.0 + smoothLoad * 950.0
                exhMainLp.setLowpass(exhCutoff, 0.78)
                val sqBase = 630.0 + smoothDrift * 260.0 + min(140.0, smoothSpeed * 3.8)
                tireSquealF1.setBandpass(sqBase, 6.2)
                tireSquealF2.setBandpass(sqBase * 1.31, 7.0)
                tireSquealF3.setBandpass(sqBase * 1.67, 5.8)

                val targetThrottle = if (gNow) 1.0 else 0.0
                val ambSample = assetsBank.cityAmbience
                val ambRate = if (ambSample != null) ambSample.sampleRate.toDouble() / SAMPLE_RATE.toDouble() else 0.0
                val tirePan = (smoothLat * 0.10).coerceIn(-0.55, 0.55)
                val tirePanL = cos((tirePan + 1.0) * PI * 0.25) * 1.414
                val tirePanR = sin((tirePan + 1.0) * PI * 0.25) * 1.414
                val scrapePanL = cos((scrapePanNow.toDouble() + 1.0) * PI * 0.25) * 1.414
                val scrapePanR = sin((scrapePanNow.toDouble() + 1.0) * PI * 0.25) * 1.414

                for (i in 0 until BLOCK_FRAMES) {
                    masterGain += (targetMaster - masterGain) * 0.0018
                    smoothRpm += (rpmNow - smoothRpm) * 0.0016
                    smoothThrottle += (targetThrottle - smoothThrottle) * 0.0024
                    smoothSpeed += (spNow - smoothSpeed) * 0.0010
                    smoothLat += (latNow - smoothLat) * 0.0015
                    smoothDrift += (driftNow - smoothDrift) * (if (driftNow > smoothDrift) 0.0025 else 0.0014)
                    smoothBrakeLock += (brakeLockNow - smoothBrakeLock) * (if (brakeLockNow > smoothBrakeLock) 0.0035 else 0.0028)
                    smoothTunnel += (tunNow - smoothTunnel) * 0.0005
                    smoothScrape += (scrapeTarget - smoothScrape) * (if (scrapeTarget > smoothScrape) 0.004 else 0.0018)

                    val rpmNorm = ((smoothRpm - 900.0) / 6900.0).coerceIn(0.0, 1.0)
                    val idleBlend = ((1350.0 - smoothRpm) / 450.0).coerceIn(0.0, 1.0)

                    // Реальная физика наддува Twin-Turbo RB26DETT
                    val targetBoost = if (gNow && !revNow && smoothRpm > 2250.0) {
                        min(1.0, (smoothRpm - 2250.0) / 3800.0) * (0.45 + 0.55 * smoothThrottle)
                    } else 0.0
                    boost += (targetBoost - boost) * (if (targetBoost > boost) 0.00048 else 0.0026)

                    // Нагрузка на двигатель (газ + наддув + перегазовка при переключении вниз)
                    val targetLoad = min(1.0, smoothThrottle * 0.72 + boost * 0.35 + shiftBlipEnv * 0.55)
                    smoothLoad += (targetLoad - smoothLoad) * 0.0022
                    shiftBlipEnv *= 0.9994
                    hbBiteEnv *= 0.9991

                    // =====================================================================
                    // 1. ДВИГАТЕЛЬ NISSAN SKYLINE GT-R R34 — RB26DETT (РЯДНАЯ ШЕСТЁРКА)
                    // =====================================================================
                    val crankHz = smoothRpm / 60.0
                    crankPhase += 2.0 * PI * crankHz / SAMPLE_RATE
                    if (crankPhase >= 4.0 * PI) crankPhase -= 4.0 * PI

                    // Органическая нестабильность сгорания от цикла к циклу (убирает искусственную цикличность!)
                    val rawNoise = randBipolar()
                    combJitter += (rawNoise - combJitter) * 0.0085
                    val jitterMod = 1.0 + combJitter * (0.14 + 0.10 * idleBlend)

                    // Гармонический ряд RB26DETT (порядок 1-5-3-6-2-4, 3 вспышки/об + раздельный 3+3 коллектор):
                    val p05 = crankPhase * 0.5
                    val p15 = crankPhase * 1.5 // 3-цилиндровая полугруппа (фирменный твин-турбо рык!)
                    val p30 = crankPhase * 3.0 // Главная поющая частота рядной шестёрки!
                    val p60 = crankPhase * 6.0 // Высокооборотный вой RB26
                    val p90 = crankPhase * 9.0 // Металлический крик на 6000-7800 об/мин

                    val idleLope = sin(p05) * (0.34 * idleBlend + 0.06) + sin(crankPhase) * (0.28 * idleBlend + 0.14)
                    val splitBank = sin(p15 + 0.18) * (0.34 + 0.22 * smoothLoad) + sin(p15 - 0.16) * 0.24
                    val i6Core = sin(p30) * (0.88 + 0.20 * smoothLoad) + sin(p30 + 0.22) * 0.30
                    val i6Mid = sin(crankPhase * 4.5 + 0.6) * (0.18 + 0.16 * smoothLoad) +
                        sin(p60 + 0.45) * (0.26 + 0.34 * rpmNorm * (0.45 + 0.55 * smoothLoad))
                    val i6Scream = sin(p90 + 1.1) * (0.06 + 0.28 * rpmNorm * rpmNorm * (0.35 + 0.65 * smoothLoad)) +
                        sin(crankPhase * 12.0) * (0.09 * rpmNorm * rpmNorm * smoothLoad)

                    // Отсечка по оборотам у красной зоны (7640+ RPM под газом)
                    var limiterMul = 1.0
                    if (gNow && smoothRpm > 7640.0) {
                        limiterPhase += 2.0 * PI * 18.5 / SAMPLE_RATE
                        if (limiterPhase >= 2.0 * PI) limiterPhase -= 2.0 * PI
                        limiterMul = if (sin(limiterPhase) > 0.15) 1.0 else 0.18
                    }

                    // Раздельное формирование: A) 6-ITB Впуск (откликается на педаль газа)
                    val intakeRaw = (splitBank * 0.55 + i6Core * 0.72 + i6Mid * 0.85 + i6Scream * 0.90) * jitterMod
                    val intakeDriven = tanh(intakeRaw * (0.95 + 1.15 * smoothLoad))
                    val intakeBark = intakeFormant1.process(intakeDriven) * 0.90 + intakeFormant2.process(intakeDriven) * 0.78
                    val intakeAir = intakeAirBp.process(rawNoise) * (0.08 + 0.26 * rpmNorm) * smoothThrottle
                    val intakeOut = (intakeBark * (0.14 + 0.86 * smoothLoad) + intakeAir) * (0.14 + 0.14 * rpmNorm) * limiterMul

                    // Раздельное формирование: B) Титановая выхлопная система RB26 + бульканье на сбросе газа (overrun)
                    val exhRaw = (idleLope + splitBank * 0.92 + i6Core * 1.10 + i6Mid * 0.72 + i6Scream * 0.65 + rawNoise * (0.08 + 0.12 * smoothLoad)) * jitterMod
                    val bias = 0.14 * smoothLoad
                    val exhSaturated = (tanh((exhRaw + bias) * (1.15 + 1.05 * smoothLoad)) - tanh(bias)) * limiterMul

                    // Мягкое бульканье/потрескивание выхлопа при торможении двигателем (сброс газа выше 3000 RPM)
                    var overrunOut = 0.0
                    if (!gNow && smoothRpm > 2900.0 && smoothThrottle < 0.18) {
                        if (abs(rawNoise) > 0.9965) {
                            burbleEnv = min(1.0, burbleEnv + 0.45 + 0.35 * rpmNorm)
                        }
                        burbleEnv *= 0.9962
                        burbleLp += (rawNoise * burbleEnv - burbleLp) * 0.08
                        overrunOut = burbleLp * 0.48 * ((smoothRpm - 2900.0) / 4500.0).coerceIn(0.0, 1.0)
                    }

                    // Волновод выхлопной трубы (~2.85 мс -> 126 отсчётов @ 44.1 кГц)
                    val pipeDelayed = exhDelayBuf[(exhDelayIdx - 126) and (EXHAUST_DELAY_LEN - 1)]
                    val pipeIn = exhSaturated + overrunOut + pipeDelayed * 0.24
                    exhDelayBuf[exhDelayIdx] = pipeIn
                    exhDelayIdx = (exhDelayIdx + 1) and (EXHAUST_DELAY_LEN - 1)

                    var exhFiltered = exhMainLp.process(pipeIn)
                    exhFiltered = exhFormantLow.process(exhFiltered)
                    exhFiltered = exhFormantMid.process(exhFiltered)
                    val exhRasp = exhFormantRasp.process(pipeIn) * (0.10 + 0.32 * rpmNorm * smoothLoad)
                    val exhVol = 0.20 + 0.16 * smoothLoad + 0.09 * rpmNorm
                    val exhOutL = (exhFiltered + exhRasp) * exhVol
                    // Лёгкая стерео-глубина выхлопа (1.6 мс сдвиг между левым и правым каналом)
                    val exhOutR = (exhFiltered * 0.84 + pipeDelayed * 0.22 + exhRasp) * exhVol

                    // =====================================================================
                    // 2. ТВИН-ТУРБО НАДДУВ + КОРОБКА ПЕРЕДАЧ + РЕЗЕРВНЫЙ BOV
                    // =====================================================================
                    val turboHzL = 1950.0 + boost * 4350.0 + rpmNorm * 450.0
                    val turboHzR = turboHzL * 1.032 // Вторая турбина чуть расстроена -> объёмный стерео-свист!
                    turboPhaseL += 2.0 * PI * turboHzL / SAMPLE_RATE
                    turboPhaseR += 2.0 * PI * turboHzR / SAMPLE_RATE
                    if (turboPhaseL >= 2.0 * PI) turboPhaseL -= 2.0 * PI
                    if (turboPhaseR >= 2.0 * PI) turboPhaseR -= 2.0 * PI

                    val turboGain = boost * boost * (0.35 + 0.65 * smoothThrottle)
                    val turboAir = turboAirBp.process(rawNoise) * turboGain * 0.11
                    val turboL = (sin(turboPhaseL) * 0.036 + sin(turboPhaseL * 2.0) * 0.010) * turboGain + turboAir
                    val turboR = (sin(turboPhaseR) * 0.036 + sin(turboPhaseR * 2.0) * 0.010) * turboGain + turboAir * 0.92

                    // Лёгкий спортивный вой прямозубых/усиленных шестерён Getrag под газом на скорости
                    val gwHz = 420.0 + smoothSpeed * 24.0 + smoothRpm * 0.14
                    gearWhinePhase += 2.0 * PI * gwHz / SAMPLE_RATE
                    if (gearWhinePhase >= 2.0 * PI) gearWhinePhase -= 2.0 * PI
                    val gwGain = (if (revNow) 0.028 else 0.016) * (0.25 + 0.75 * smoothThrottle) * min(1.0, smoothSpeed / 12.0)
                    val gearWhine = sin(gearWhinePhase) * gwGain

                    // Резервный процедурный BOV (работает только если WAV не загружен)
                    var bovFallback = 0.0
                    if (bovFallbackEnv > 0.005) {
                        bovFallbackTime += 1.0 / SAMPLE_RATE
                        val chop = max(0.0, sin(2.0 * PI * (16.5 - bovFallbackTime * 5.0) * bovFallbackTime))
                        bovFallback = bovFallbackBp.process(rawNoise) * bovFallbackEnv * (0.30 + 0.70 * chop) * 0.55
                        bovFallbackEnv *= exp(-4.8 / SAMPLE_RATE)
                    }

                    // =====================================================================
                    // 3. ШИНЫ: ДОРОГА, ПРОГРЕССИВНЫЙ ДРИФТ, ИНТЕНСИВНОЕ ТОРМОЖЕНИЕ И РУЧНИК
                    // =====================================================================
                    val spdNorm = min(1.0, smoothSpeed / 48.0)
                    val roadLow = roadRumbleLp.process(rawNoise) * spdNorm * 0.055
                    val roadWet = roadWetSprayBp.process(rawNoise) * spdNorm * spdNorm * 0.038

                    var tireDriftSig = 0.0
                    if (smoothDrift > 0.015) {
                        val scrub = tireScrubBp.process(rawNoise) * smoothDrift * 0.22
                        val squealAmt = ((smoothDrift - 0.18) / 0.82).coerceIn(0.0, 1.0)
                        if (squealAmt > 0.001) {
                            val oscHz = 690.0 + smoothDrift * 230.0 + combJitter * 38.0
                            tireOsc1 += 2.0 * PI * oscHz / SAMPLE_RATE
                            tireOsc2 += 2.0 * PI * (oscHz * 1.29) / SAMPLE_RATE
                            if (tireOsc1 >= 2.0 * PI) tireOsc1 -= 2.0 * PI
                            if (tireOsc2 >= 2.0 * PI) tireOsc2 -= 2.0 * PI
                            val exciter = tanh((rawNoise * 0.85 + sin(tireOsc1) * 0.42 + sin(tireOsc2) * 0.28) * (1.2 + squealAmt))
                            val resHowl = tireSquealF1.process(exciter) * 0.62 +
                                tireSquealF2.process(exciter) * 0.50 +
                                tireSquealF3.process(exciter) * 0.34
                            tireDriftSig = scrub + tanh(resHowl * 1.8) * squealAmt * 0.24
                        } else {
                            tireDriftSig = scrub
                        }
                    }

                    // Отдельный низкий шероховатый звук жёсткого торможения / блокировки (не срабатывает при лёгком тормозе!)
                    var brakeTireSig = 0.0
                    if (smoothBrakeLock > 0.02 || hbBiteEnv > 0.02) {
                        val chatter = 0.72 + 0.28 * sin(crankPhase * 1.1 + i * 0.004)
                        val brkNoise = brakeLockBp.process(rawNoise)
                        val bAmt = max(smoothBrakeLock, hbBiteEnv * 0.65)
                        brakeTireSig = tanh(brkNoise * 2.4) * bAmt * chatter * 0.24
                    }

                    val tireTotal = tireDriftSig + brakeTireSig
                    val tireL = roadLow + roadWet + tireTotal * tirePanL
                    val tireR = roadLow * 0.95 + roadWet * 1.05 + tireTotal * tirePanR

                    // Скрежет металла об отбойник (синхронизирован с искрами)
                    var scrapeL = 0.0
                    var scrapeR = 0.0
                    if (smoothScrape > 0.015) {
                        val scSig = (scrapeBp1.process(rawNoise) * 0.65 + scrapeBp2.process(rawNoise) * 0.55) * smoothScrape * 0.32
                        scrapeL = scSig * scrapePanL
                        scrapeR = scSig * scrapePanR
                    }

                    // =====================================================================
                    // 4. ПОЛИФОНИЧЕСКИЙ СЭМПЛЕР WAV (BOV, ХЛОПКИ, КПП, РУЧНИК, УДАРЫ)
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
                    // 5. НОЧНАЯ ГОРОДСКАЯ АТМОСФЕРА ЯПОНИИ (БЕСШОВНЫЙ СТЕРЕО-ЛУП С АВТО-ДАКИНГОМ)
                    // =====================================================================
                    var ambL = 0.0
                    var ambR = 0.0
                    if (ambSample != null && ambSample.frameCount > 2) {
                        val aIdx0 = ambPos.toInt() % ambSample.frameCount
                        val aIdx1 = (aIdx0 + 1) % ambSample.frameCount
                        val aFrac = ambPos - ambPos.toInt()
                        val rawAmbL = ambSample.left[aIdx0] + (ambSample.left[aIdx1] - ambSample.left[aIdx0]) * aFrac
                        val rawAmbR = ambSample.right[aIdx0] + (ambSample.right[aIdx1] - ambSample.right[aIdx0]) * aFrac
                        // Тише в тоннелях и мягко приглушается на высоких оборотах, чтобы не забивать мотор
                        val ambDuck = (1.0 - smoothTunnel * 0.65) * (1.0 - rpmNorm * 0.42)
                        val ambVol = 0.11 * ambDuck
                        ambL = rawAmbL * ambVol
                        ambR = rawAmbR * ambVol
                        ambPos += ambRate
                        if (ambPos >= ambSample.frameCount) ambPos -= ambSample.frameCount
                    }

                    // =====================================================================
                    // 6. АКУСТИЧЕСКАЯ РЕВЕРБЕРАЦИЯ ТОННЕЛЕЙ SHUTOKU (СТЕРЕО 3-TAP DELAY)
                    // =====================================================================
                    val carDryL = exhOutL + intakeOut + turboL + gearWhine + bovFallback + tireL + scrapeL
                    val carDryR = exhOutR + intakeOut + turboR + gearWhine + bovFallback + tireR + scrapeR

                    val tap1L = revBufL[(revIdx - 1019) and (REVERB_LEN - 1)] // ~23.1 мс
                    val tap2L = revBufL[(revIdx - 1811) and (REVERB_LEN - 1)] // ~41.0 мс
                    val tap3L = revBufL[(revIdx - 2953) and (REVERB_LEN - 1)] // ~67.0 мс
                    val tap1R = revBufR[(revIdx - 1103) and (REVERB_LEN - 1)] // ~25.0 мс
                    val tap2R = revBufR[(revIdx - 1933) and (REVERB_LEN - 1)] // ~43.8 мс
                    val tap3R = revBufR[(revIdx - 3079) and (REVERB_LEN - 1)] // ~69.8 мс

                    val wetInL = (exhOutL + intakeOut * 0.6 + turboL + tireDriftSig * 0.4 + oneShotRev)
                    val wetInR = (exhOutR + intakeOut * 0.6 + turboR + tireDriftSig * 0.4 + oneShotRev)
                    val fbL = (tap1L * 0.42 + tap2R * 0.34 + tap3L * 0.24) * 0.44
                    val fbR = (tap1R * 0.42 + tap2L * 0.34 + tap3R * 0.24) * 0.44
                    revLpL += (fbL - revLpL) * 0.28
                    revLpR += (fbR - revLpR) * 0.28
                    revBufL[revIdx] = wetInL + revLpL
                    revBufR[revIdx] = wetInR + revLpR
                    revIdx = (revIdx + 1) and (REVERB_LEN - 1)

                    // Едва заметное отражение от стен ночных улиц (0.06) + мощное эхо бетонного тоннеля (до 0.42)
                    val revMix = 0.055 + smoothTunnel * 0.36
                    var mixL = carDryL + oneShotL + ambL + (tap1L * 0.55 + tap2L * 0.35 + tap3L * 0.25) * revMix
                    var mixR = carDryR + oneShotR + ambR + (tap1R * 0.55 + tap2R * 0.35 + tap3R * 0.25) * revMix

                    // =====================================================================
                    // 7. МАСТЕР-ШИНА: DC-БЛОКЕР + ПЛАВНЫЙ СТЕРЕО-ЛИМИТЕР (0 ЩЕЛЧКОВ, 0 КЛИППИНГА)
                    // =====================================================================
                    val dcL = mixL - dcPrevInL + 0.996 * dcPrevOutL
                    dcPrevInL = mixL; dcPrevOutL = dcL
                    val dcR = mixR - dcPrevInR + 0.996 * dcPrevOutR
                    dcPrevInR = mixR; dcPrevOutR = dcR

                    val peak = max(abs(dcL), abs(dcR))
                    val desiredLim = if (peak > 0.78) 0.78 / peak else 1.0
                    limiterGain += (desiredLim - limiterGain) * (if (desiredLim < limiterGain) 0.08 else 0.0006)

                    val finalL = tanh(dcL * limiterGain * masterGain * 1.05).coerceIn(-0.98, 0.98)
                    val finalR = tanh(dcR * limiterGain * masterGain * 1.05).coerceIn(-0.98, 0.98)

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
