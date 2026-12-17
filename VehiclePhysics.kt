package com.example.shutoku

import kotlin.math.*

enum class WheelId(val index: Int) {
    FL(0),
    FR(1),
    RL(2),
    RR(3)
}

enum class DriveMode {
    FORWARD,
    BRAKING,
    REVERSE_HOLD,
    REVERSE
}

/**
 * Централизованные настраиваемые параметры рулевого управления, ручного тормоза и баланса дрифта.
 * Позволяют точно корректировать поведение автомобиля без переписывания физической модели.
 */
data class HandlingConfig(
    // --- Рулевое управление ---
    var maxSteerLowSpeedDeg: Float = 38.0f,
    var steerSpeedLinear: Float = 0.105f,
    var steerSpeedQuad: Float = 0.0014f,
    var minSteerHighSpeedDeg: Float = 4.2f,
    var steerTurnRate: Float = 12.0f,
    var steerReturnRate: Float = 12.5f,
    var driftTurnInBonusDeg: Float = 4.5f,
    var driftCountersteerMaxDeg: Float = 50.0f,
    var driftCountersteerMarginDeg: Float = 12.0f,
    var casterSelfAlignGain: Float = 0.72f,
    var casterMaxDeg: Float = 42.0f,

    // --- Ручной тормоз и плавный переход в дрифт ---
    var handbrakeMaxTorque: Float = 2550.0f,
    var handbrakeEngageRate: Float = 2.8f,
    var handbrakeReleaseRate: Float = 4.5f,
    var handbrakeMinSpeed: Float = 4.5f,
    var driftEnterRate: Float = 2.0f,
    var driftSustainRate: Float = 2.4f,
    var driftRecoveryRate: Float = 2.4f,
    var driftSustainMinAngleDeg: Float = 8.0f,

    // --- Баланс сцепления шин (передняя и задняя оси) ---
    var frontMuLong: Float = 1.28f,
    var frontMuLat: Float = 1.24f,
    var frontBLat: Float = 8.6f,
    var frontDriftMuBonus: Float = 0.08f,

    var rearMuLong: Float = 1.30f,
    var rearMuLat: Float = 1.48f,
    var rearBLat: Float = 10.0f,
    var rearHandbrakeMuLongDrop: Float = 0.20f,
    var rearHandbrakeMuLatDrop: Float = 0.34f,
    var rearDriftMuLatDrop: Float = 0.28f,
    var rearMinMuLat: Float = 0.94f,
    var rearDriftBLatDrop: Float = 2.6f,

    // --- Демпфирование рысканья ---
    var gripYawDamping: Float = 310.0f,
    var driftYawDamping: Float = 670.0f
)

data class WheelMountSpec(
    val id: WheelId,
    val mountX: Float,
    val mountY: Float,
    val mountZ: Float,
    val radius: Float
)

data class WheelConfig(
    val id: WheelId,
    var mountX: Float,
    var mountY: Float,
    var mountZ: Float,
    var radius: Float,
    val maxTravel: Float,
    val springStiffness: Float,
    val damperCompression: Float,
    val damperRebound: Float,
    val antiRollStiffness: Float,
    val isSteerable: Boolean,
    val isDriven: Boolean,
    val brakeBias: Float,
    val hasHandbrake: Boolean
)

class WheelState(val config: WheelConfig) {
    var compression: Float = 0f
    var compressionVel: Float = 0f
    var suspensionOffsetY: Float = 0f
    var normalLoad: Float = 0f
    var steerAngle: Float = 0f
    var angularVelocity: Float = 0f
    var spinAngle: Float = 0f
    var slipRatio: Float = 0f
    var slipAngle: Float = 0f
    var forceLongitudinal: Float = 0f
    var forceLateral: Float = 0f
    var effectiveMuLong: Float = 1.2f
    var grounded: Boolean = true
}

interface TireModel {
    fun computeForces(
        wheel: WheelState,
        vLong: Float,
        vLat: Float,
        normalLoad: Float,
        handbrakeBlend: Float,
        driftBlend: Float,
        outFxFy: FloatArray
    )
}

/**
 * Физическая модель шин по формуле Пацейки с фрикционным эллипсом (combined slip),
 * чувствительностью к вертикальной нагрузке Fz и плавным переходом сцепления задней оси
 * при использовании ручного тормоза.
 */
class PacejkaTireModel(
    private val handling: HandlingConfig = HandlingConfig()
) : TireModel {
    private fun magic(x: Float, b: Float, c: Float, e: Float): Float {
        val bx = b * x
        return sin(c * atan(bx - e * (bx - atan(bx))))
    }

    override fun computeForces(
        wheel: WheelState,
        vLong: Float,
        vLat: Float,
        normalLoad: Float,
        handbrakeBlend: Float,
        driftBlend: Float,
        outFxFy: FloatArray
    ) {
        val denomLong = max(abs(vLong), 2.5f)
        val sr = ((wheel.angularVelocity * wheel.config.radius - vLong) / denomLong).coerceIn(-1.5f, 1.5f)
        val denomLat = max(abs(vLong), 1.8f)
        val sa = atan2(-vLat, denomLat)

        wheel.slipRatio = sr
        wheel.slipAngle = sa

        if (normalLoad <= 1f) {
            wheel.effectiveMuLong = 0f
            outFxFy[0] = 0f
            outFxFy[1] = 0f
            return
        }

        val muLong: Float
        val muLat: Float
        val bLat: Float
        val cLat: Float
        if (wheel.config.isSteerable) {
            muLong = handling.frontMuLong
            muLat = handling.frontMuLat + handling.frontDriftMuBonus * driftBlend
            bLat = handling.frontBLat
            cLat = 1.32f
        } else {
            val hb = if (wheel.config.hasHandbrake) handbrakeBlend else 0f
            val slideBlend = max(hb, driftBlend)
            muLong = handling.rearMuLong - handling.rearHandbrakeMuLongDrop * hb - 0.10f * driftBlend
            val gripDrop = handling.rearHandbrakeMuLatDrop * hb +
                handling.rearDriftMuLatDrop * driftBlend * (1f - 0.40f * hb)
            muLat = max(handling.rearMinMuLat, handling.rearMuLat - gripDrop)
            bLat = handling.rearBLat - handling.rearDriftBLatDrop * slideBlend
            // Более пологая вершина (1.22) в обычном режиме исключает резкий срыв задней оси в повороте
            cLat = 1.22f + 0.14f * slideBlend
        }

        val loadSens = 1f - 0.05f * min(2f, normalLoad / 4000f)
        val muLongEff = muLong * loadSens
        val muLatEff = muLat * loadSens
        wheel.effectiveMuLong = muLongEff

        var fxNorm = magic(sr, 10.0f, 1.40f, 0.25f)
        var fyNorm = magic(sa, bLat, cLat, 0.28f)

        val combined = hypot(fxNorm, fyNorm)
        if (combined > 1f) {
            fxNorm /= combined
            fyNorm /= combined
        }

        outFxFy[0] = fxNorm * muLongEff * normalLoad
        outFxFy[1] = fyNorm * muLatEff * normalLoad
    }
}

/**
 * 6-DOF физика Nissan Skyline GT-R R34 V-Spec II:
 * - 4 независимые стойки подвески (пружина, раздельные демпферы сжатия/отбоя, стабилизаторы)
 * - Реальный перенос веса (клевок при торможении, приседание на газе, крен в повороте)
 * - Автомат состояний тормоз / пауза на остановке / плавный задний ход
 * - Отзывчивое скоростное рулевое управление с естественным возвратом и настраиваемым HandlingConfig
 * - Постепенный ручной тормоз, управляемое снижение сцепления задней оси и плавный выход из дрифта
 */
class VehiclePhysics(
    val handling: HandlingConfig = HandlingConfig(),
    private val tireModel: TireModel = PacejkaTireModel(handling)
) {
    // Параметры Nissan Skyline GT-R R34 V-Spec II (база 2.675 м, колея ~1.64 м, радиус колёс 0.34 м)
    private val mass = 1480f
    private val gravity = 9.81f
    private val cgHeight = 0.44f
    private val inertiaPitch = 2280f
    private val inertiaYaw = 2320f
    private val inertiaRoll = 590f
    private val wheelInertia = 1.48f

    private val gearRatios = floatArrayOf(3.30f, 2.08f, 1.48f, 1.14f, 0.90f, 0.72f)
    private val reverseGearRatio = 3.18f
    private val finalDrive = 3.70f
    private val maxReverseSpeed = 11.0f // ~39.6 км/ч
    private val reverseHoldDelay = 0.20f

    val wheels = arrayOf(
        WheelState(WheelConfig(WheelId.FL,  0.8282f, 0.3521f,  1.3400f, 0.3406f, 0.16f, 43000f, 4300f, 5000f, 18000f, true,  false, 0.66f, false)),
        WheelState(WheelConfig(WheelId.FR, -0.8282f, 0.3521f,  1.3400f, 0.3406f, 0.16f, 43000f, 4300f, 5000f, 18000f, true,  false, 0.66f, false)),
        WheelState(WheelConfig(WheelId.RL,  0.8110f, 0.3563f, -1.3354f, 0.3406f, 0.16f, 38500f, 4300f, 5000f, 16800f, false, true,  0.34f, true)),
        WheelState(WheelConfig(WheelId.RR, -0.8110f, 0.3563f, -1.3354f, 0.3406f, 0.16f, 38500f, 4300f, 5000f, 16800f, false, true,  0.34f, true))
    )

    private var staticCompression: Float = computeStaticCompression()

    // Состояние кузова (мировая СК: +Z вперед, +Y вверх, +X влево)
    var x: Float = 0f
    var y: Float = 0f
    var z: Float = 0f
    var vx: Float = 0f
    var vy: Float = 0f
    var vz: Float = 0f

    var yaw: Float = 0f
    var pitch: Float = 0f
    var roll: Float = 0f
    var yawRate: Float = 0f
    var pitchRate: Float = 0f
    var rollRate: Float = 0f

    // Состояние трансмиссии, заднего хода и дрифт-режима
    var driveMode: DriveMode = DriveMode.FORWARD
        private set
    private var reverseHoldTimer: Float = 0f
    var reverseThrottle: Float = 0f
        private set
    var isBraking: Boolean = false
        private set
    var isReversing: Boolean = false
        private set

    var driftBlend: Float = 0f
        private set
    var handbrakeBlend: Float = 0f
        private set

    // Управление и телеметрия
    var steerInput: Float = 0f
    var engineRpm: Float = 950f
    var gear: Int = 1 // 0 = R, 1..6 = передние передачи
    var forwardSpeed: Float = 0f
    var lateralSpeed: Float = 0f
    var tireSlipAudio: Float = 0f

    val speed: Float get() = hypot(vx, vz)
    val driftAngleDeg: Float
        get() = if (forwardSpeed > 2.5f) {
            Math.toDegrees(atan2(lateralSpeed.toDouble(), max(abs(forwardSpeed), 0.5f).toDouble())).toFloat()
        } else 0f

    // Телеметрия реального столкновения (для физического отклика и системы искр)
    var collisionImpulse: Float = 0f
    var collisionScrape: Float = 0f
    var collisionContactX: Float = 0f
    var collisionContactY: Float = 0.42f
    var collisionContactZ: Float = 0f
    var collisionNormalX: Float = 0f
    var collisionNormalZ: Float = 0f

    // 8 контрольных точек 3D-коллайдера днища и бамперов Skyline GT-R R34 (локальные координаты кузова)
    // Защищают карбоновый сплиттер, пороги и задний диффузор от проваливания в асфальт
    private val underbodyLocalX = floatArrayOf( 0.92f, -0.92f,  0.84f, -0.84f,  0.84f, -0.84f,  0.92f, -0.92f)
    private val underbodyLocalY = floatArrayOf( 0.165f, 0.165f, 0.155f, 0.155f, 0.155f, 0.155f, 0.175f, 0.175f)
    private val underbodyLocalZ = floatArrayOf( 2.42f,  2.42f,  1.34f,  1.34f, -1.34f, -1.34f, -2.30f, -2.30f)

    private val newComps = FloatArray(4)
    private val prevOmegas = FloatArray(4)
    private val tireOut = FloatArray(2)

    init {
        resetAt(0f, 0f, 0f)
    }

    private fun computeStaticCompression(): Float {
        var totalK = 0f
        for (w in wheels) totalK += w.config.springStiffness
        return (mass * gravity) / totalK
    }

    fun applyWheelMounts(mounts: List<WheelMountSpec>) {
        for (m in mounts) {
            val cfg = wheels[m.id.index].config
            cfg.mountX = m.mountX
            cfg.mountY = m.mountY
            cfg.mountZ = m.mountZ
            cfg.radius = m.radius
        }
        staticCompression = computeStaticCompression()
        for (w in wheels) {
            w.compression = staticCompression
            w.suspensionOffsetY = 0f
        }
    }

    fun resetAt(px: Float, pz: Float, heading: Float) {
        x = px; y = 0f; z = pz
        vx = 0f; vy = 0f; vz = 0f
        yaw = heading; pitch = 0f; roll = 0f
        yawRate = 0f; pitchRate = 0f; rollRate = 0f
        driveMode = DriveMode.FORWARD
        reverseHoldTimer = 0f
        reverseThrottle = 0f
        isBraking = false
        isReversing = false
        driftBlend = 0f
        handbrakeBlend = 0f
        steerInput = 0f
        engineRpm = 950f
        gear = 1
        forwardSpeed = 0f
        lateralSpeed = 0f
        tireSlipAudio = 0f
        collisionImpulse = 0f
        collisionScrape = 0f
        for (w in wheels) {
            w.compression = staticCompression
            w.compressionVel = 0f
            w.suspensionOffsetY = 0f
            w.normalLoad = (mass * gravity) * 0.25f
            w.steerAngle = 0f
            w.angularVelocity = 0f
            w.spinAngle = 0f
            w.slipRatio = 0f
            w.slipAngle = 0f
            w.forceLongitudinal = 0f
            w.forceLateral = 0f
            w.effectiveMuLong = 1.2f
            w.grounded = true
        }
    }

    fun step(
        dt: Float,
        gas: Boolean,
        brake: Boolean,
        drift: Boolean,
        left: Boolean,
        right: Boolean,
        surfaceHeightAt: (Float, Float) -> Float
    ) {
        val fx = sin(yaw)
        val fz = cos(yaw)
        val lx = fz
        val lz = -fx

        val vf = vx * fx + vz * fz
        val vl = vx * lx + vz * lz
        val sp = hypot(vx, vz)
        forwardSpeed = vf
        lateralSpeed = vl

        val absDriftDeg = if (vf > 2.0f) {
            Math.toDegrees(atan2(abs(vl).toDouble(), max(abs(vf), 1.0f).toDouble())).toFloat()
        } else 0f

        // === 1. АВТОМАТ СОСТОЯНИЙ ТОРМОЗА И ЗАДНЕГО ХОДА ===
        if (gas && brake) {
            reverseThrottle = 0f
            reverseHoldTimer = 0f
            driveMode = if (sp > 0.25f) DriveMode.BRAKING else DriveMode.FORWARD
        } else {
            when (driveMode) {
                DriveMode.FORWARD -> {
                    reverseThrottle = 0f
                    reverseHoldTimer = 0f
                    if (brake) {
                        if (vf > 0.30f) {
                            driveMode = DriveMode.BRAKING
                        } else if (!drift) {
                            driveMode = DriveMode.REVERSE_HOLD
                            reverseHoldTimer = 0f
                        }
                    }
                }
                DriveMode.BRAKING -> {
                    reverseThrottle = 0f
                    if (!brake && !(gas && vf < -0.30f)) {
                        driveMode = if (vf < -0.25f) DriveMode.REVERSE else DriveMode.FORWARD
                        reverseHoldTimer = 0f
                    } else if (brake && !gas && abs(vf) <= 0.25f && sp <= 0.35f) {
                        if (!drift) {
                            driveMode = DriveMode.REVERSE_HOLD
                            reverseHoldTimer = 0f
                        }
                    } else if (gas && !brake && vf >= -0.20f) {
                        driveMode = DriveMode.FORWARD
                    }
                }
                DriveMode.REVERSE_HOLD -> {
                    reverseThrottle = 0f
                    if (!brake || gas || drift || vf > 0.35f) {
                        driveMode = if (vf >= -0.20f) DriveMode.FORWARD else DriveMode.REVERSE
                        reverseHoldTimer = 0f
                    } else {
                        reverseHoldTimer += dt
                        if (reverseHoldTimer >= reverseHoldDelay) {
                            driveMode = DriveMode.REVERSE
                            reverseThrottle = 0f
                        }
                    }
                }
                DriveMode.REVERSE -> {
                    if (gas) {
                        reverseThrottle = 0f
                        driveMode = if (vf < -0.25f) DriveMode.BRAKING else DriveMode.FORWARD
                    } else if (brake && !drift) {
                        reverseThrottle = min(1f, reverseThrottle + dt * 2.2f)
                    } else {
                        reverseThrottle = max(0f, reverseThrottle - dt * 10.0f)
                        if (vf > -0.15f && sp < 0.25f) {
                            driveMode = DriveMode.FORWARD
                        }
                    }
                }
            }
        }

        val serviceBrakeActive = (driveMode == DriveMode.BRAKING) ||
            (driveMode == DriveMode.REVERSE_HOLD) ||
            (gas && brake)
        val reversingActive = (driveMode == DriveMode.REVERSE)
        isBraking = serviceBrakeActive
        isReversing = reversingActive && (reverseThrottle > 0.02f || vf < -0.25f)

        // === 2. ПЛАВНОЕ, НО ОТЗЫВЧИВОЕ СГЛАЖИВАНИЕ РУЛЯ С ЕСТЕСТВЕННЫМ ВОЗВРАТОМ ===
        val targetSteer = (if (left) 1f else 0f) - (if (right) 1f else 0f)
        val steerRate = if (abs(targetSteer) > 0.01f) handling.steerTurnRate else handling.steerReturnRate
        steerInput += (targetSteer - steerInput) * min(1f, dt * steerRate)
        if (abs(targetSteer) < 0.01f && abs(steerInput) < 0.002f) {
            steerInput = 0f
        }

        // === 3. ПОСТЕПЕННЫЙ РУЧНОЙ ТОРМОЗ И ПЛАВНЫЙ ПЕРЕХОД В ДРИФТ ===
        val hbActive = drift && !reversingActive && sp > 1.5f
        val hbTarget = if (hbActive) 1f else 0f
        val hbRate = if (hbActive) handling.handbrakeEngageRate else handling.handbrakeReleaseRate
        handbrakeBlend += (hbTarget - handbrakeBlend) * min(1f, dt * hbRate)
        if (!hbActive && handbrakeBlend < 0.005f) {
            handbrakeBlend = 0f
        }

        val speedFactor = ((sp - handling.handbrakeMinSpeed) / 14.0f).coerceIn(0f, 1f)
        val latFactor = min(1f, abs(vl) / 4.0f)
        val steerOrLat = max(abs(steerInput), latFactor)

        if (hbActive && sp > handling.handbrakeMinSpeed) {
            // Плавный вход в дрифт с учётом скорости, угла руля и текущей боковой скорости
            val entryGain = 0.30f + 0.70f * steerOrLat
            val targetDrift = min(1f, handbrakeBlend * speedFactor * (0.45f + 0.55f * steerOrLat))
            driftBlend += (max(driftBlend, targetDrift) - driftBlend) * min(1f, dt * handling.driftEnterRate * 2.0f)
            driftBlend = min(1f, driftBlend + dt * handling.driftEnterRate * speedFactor * entryGain * 0.40f)
        } else if (driftBlend > 0.02f && vf > 4.0f && absDriftDeg > handling.driftSustainMinAngleDeg) {
            // После отпускания ручника занос поддерживается пропорционально реальному углу и газу
            // и постепенно восстанавливает сцепление по мере выравнивания машины.
            val angleNorm = min(1f, (absDriftDeg - handling.driftSustainMinAngleDeg) / 18.0f)
            val targetSustain = angleNorm * if (gas) 0.88f else 0.35f
            val rate = if (targetSustain >= driftBlend) handling.driftSustainRate else handling.driftRecoveryRate
            driftBlend += (targetSustain - driftBlend) * min(1f, dt * rate)
        } else {
            // Плавное возвращение к полному сцеплению
            driftBlend = max(0f, driftBlend - dt * handling.driftRecoveryRate)
        }

        // === 4. СКОРОСТНАЯ КРИВАЯ РУЛЯ, КАСТЕР И КОНТРРУЛЕНИЕ БЕЗ РЕЗКОГО РЫВКА ===
        val gripMaxDeg = max(
            handling.minSteerHighSpeedDeg,
            handling.maxSteerLowSpeedDeg / (1f + sp * handling.steerSpeedLinear + sp * sp * handling.steerSpeedQuad)
        )

        val isSliding = (absDriftDeg > 7.5f) && (vf > 3.5f) && (sp > 5.0f)
        // Контрруление: руль повернут в сторону скольжения (steerInput и vl одного знака)
        val isCountersteering = (driftBlend > 0.05f || isSliding) && (abs(vl) > 1.2f) && (steerInput * vl > 0f)
        val maxDeg = if (isCountersteering) {
            val csCap = max(gripMaxDeg, min(handling.driftCountersteerMaxDeg, absDriftDeg + handling.driftCountersteerMarginDeg))
            val csAuth = max(driftBlend, min(1f, (absDriftDeg - 6.0f) / 12.0f))
            gripMaxDeg + (csCap - gripMaxDeg) * min(1f, csAuth)
        } else {
            // При повороте В поворот не открываем резко 50° — добавляем лишь плавный запас
            gripMaxDeg + handling.driftTurnInBonusDeg * driftBlend
        }

        val userSteer = steerInput * Math.toRadians(maxDeg.toDouble()).toFloat()

        // Естественное самовыравнивание кастера при любом боковом скольжении (помогает мягко выйти из заноса)
        var casterAlign = 0f
        if (vf > 3.5f && sp > 5.0f && absDriftDeg > 5.0f) {
            val slideWeight = max(driftBlend, min(1f, (absDriftDeg - 5.0f) / 12.0f))
            val slipAngleCar = atan2(vl, max(abs(vf), 2.5f))
            val casterLimit = Math.toRadians(handling.casterMaxDeg.toDouble()).toFloat()
            casterAlign = (slipAngleCar * handling.casterSelfAlignGain * slideWeight).coerceIn(-casterLimit, casterLimit)
        }
        val casterWeight = if (isCountersteering) 0.25f else (1f - 0.60f * abs(steerInput))
        val lockLimit = Math.toRadians(52.0).toFloat()
        val baseSteer = (userSteer + casterAlign * casterWeight).coerceIn(-lockLimit, lockLimit)

        // === 5. РАСЧЁТ 4 СТОЕК ПОДВЕСКИ С ПРОГРЕССИВНЫМИ ОТБОЙНИКАМИ ===
        val sinPitch = sin(pitch)
        val cosPitch = cos(pitch)
        val sinRoll = sin(roll)
        val cosRoll = cos(roll)
        for (i in 0 until 4) {
            val cfg = wheels[i].config
            val wx = x + fx * cfg.mountZ + lx * cfg.mountX
            val wz = z + fz * cfg.mountZ + lz * cfg.mountX
            val groundY = surfaceHeightAt(wx, wz)
            // Точная высота точки крепления стойки над поверхностью дороги с учётом крена и тангажа
            val mountWorldY = y + (cfg.mountX * sinRoll + cfg.mountY * cosRoll) * cosPitch - cfg.mountZ * sinPitch
            val hubRideDelta = (mountWorldY - cfg.mountY) - groundY
            newComps[i] = (staticCompression - hubRideDelta).coerceIn(0f, cfg.maxTravel)
        }

        var totalVerticalForce = -mass * gravity
        var torquePitch = 0f
        var torqueRoll = 0f

        for (i in 0 until 4) {
            val w = wheels[i]
            val cfg = w.config
            val c = newComps[i]
            w.compressionVel = (c - w.compression) / dt
            w.compression = c
            // Колесо остаётся в реальном контакте с асфальтом в пределах хода подвески
            w.suspensionOffsetY = (c - staticCompression).coerceIn(-0.085f, 0.095f)
            w.grounded = c > 0.001f

            val damper = if (w.compressionVel >= 0f) cfg.damperCompression else cfg.damperRebound
            var fSpring = cfg.springStiffness * c + damper * w.compressionVel
            // Прогрессивный гидравлический отбойник в последних 28% хода стойки (исключает пробой подвески)
            val bumpStart = cfg.maxTravel * 0.72f
            if (c > bumpStart) {
                val overTravel = c - bumpStart
                fSpring += overTravel * overTravel * 950000f + max(0f, w.compressionVel) * 4200f
            }
            val fArb = cfg.antiRollStiffness * (c - newComps[i xor 1])
            val fzWheel = max(0f, fSpring + fArb)
            w.normalLoad = fzWheel

            totalVerticalForce += fzWheel
            torquePitch += -cfg.mountZ * fzWheel
            torqueRoll += cfg.mountX * fzWheel
        }

        // === 6. ТРАНСМИССИЯ И ДВИГАТЕЛЬ SR20DET (Задний привод, передача R и TCS в грипе) ===
        for (i in 0 until 4) prevOmegas[i] = wheels[i].angularVelocity
        val avgRearOmega = 0.5f * (prevOmegas[2] + prevOmegas[3])

        val wheelDriveTorque: Float
        if (reversingActive) {
            gear = 0
            val revTotalRatio = reverseGearRatio * finalDrive
            val revWheelRpm = abs(avgRearOmega) * revTotalRatio * 9.5493f
            val targetRpm = (revWheelRpm + reverseThrottle * 550f).coerceIn(950f, 5200f)
            engineRpm += (targetRpm - engineRpm) * min(1f, dt * 14f)

            val speedTaper = ((maxReverseSpeed + vf) / 2.8f).coerceIn(0f, 1f)
            wheelDriveTorque = if (reverseThrottle > 0.005f && !hbActive) {
                val engTorque = 235f * reverseThrottle * speedTaper
                -engTorque * revTotalRatio * 0.85f
            } else {
                val engBrake = -45f * tanh(avgRearOmega / 3.0f)
                engBrake * revTotalRatio * 0.30f
            }
        } else {
            if (gear < 1) gear = 1
            val rearRadius = wheels[WheelId.RL.index].config.radius
            val roadOmega = max(0f, vf) / rearRadius
            var totalRatio = gearRatios[gear - 1] * finalDrive
            val roadRpm = roadOmega * totalRatio * 9.5493f
            if (roadRpm > 7000f && gear < 6) {
                gear++
                totalRatio = gearRatios[gear - 1] * finalDrive
            } else if (roadRpm < 2900f && gear > 1) {
                gear--
                totalRatio = gearRatios[gear - 1] * finalDrive
            }

            val wheelRpm = abs(avgRearOmega) * totalRatio * 9.5493f
            val targetRpm = (wheelRpm + if (gas && !serviceBrakeActive) 350f else 0f).coerceIn(950f, 7800f)
            engineRpm += (targetRpm - engineRpm) * min(1f, dt * 16f)

            val rpmNorm = ((engineRpm - 1000f) / 6600f).coerceIn(0f, 1f)
            wheelDriveTorque = if (gas && !serviceBrakeActive) {
                val engTorque = if (engineRpm >= 7750f) 0f else (375f + 225f * sin(rpmNorm * PI.toFloat() * 0.85f))
                var tcsScale = 1f
                if (driftBlend < 0.25f) {
                    val gripStrength = 1f - driftBlend / 0.25f
                    val maxRearSr = max(abs(wheels[2].slipRatio), abs(wheels[3].slipRatio))
                    val maxRearSa = max(abs(wheels[2].slipAngle), abs(wheels[3].slipAngle))
                    val srLimit = max(0.04f, 0.11f - maxRearSa * 0.55f)
                    if (maxRearSr > srLimit) {
                        val tcsCut = min(0.85f, (maxRearSr - srLimit) * 6.5f)
                        tcsScale *= (1f - tcsCut * gripStrength)
                    }
                    if (maxRearSa > 0.075f) {
                        val latCut = min(0.55f, (maxRearSa - 0.075f) * 3.0f)
                        tcsScale *= (1f - latCut * gripStrength)
                    }
                }
                engTorque * totalRatio * 0.88f * tcsScale
            } else {
                val engBrake = -45f * tanh(avgRearOmega / 4.0f)
                engBrake * totalRatio * 0.35f
            }
        }

        // === 7. ИНДИВИДУАЛЬНЫЕ СИЛЫ ШИН И ПОЛУНЕЯВНОЕ ВРАЩЕНИЕ 4 КОЛЁС ===
        var sumForceCarX = 0f
        var sumForceCarZ = 0f
        var torqueYaw = 0f
        var maxSlipMetric = 0f

        for (i in 0 until 4) {
            val w = wheels[i]
            val cfg = w.config

            // Геометрия Аккермана для передней оси
            w.steerAngle = if (cfg.isSteerable) {
                if (abs(baseSteer) > 1e-4f) {
                    val isInner = (baseSteer > 0f && cfg.mountX > 0f) || (baseSteer < 0f && cfg.mountX < 0f)
                    baseSteer * if (isInner) 1.07f else 0.94f
                } else 0f
            } else 0f

            val vxCar = vl + yawRate * cfg.mountZ
            val vzCar = vf - yawRate * cfg.mountX
            val cs = cos(w.steerAngle)
            val sn = sin(w.steerAngle)
            val vLong = vzCar * cs + vxCar * sn
            val vLat = vxCar * cs - vzCar * sn

            tireModel.computeForces(w, vLong, vLat, w.normalLoad, handbrakeBlend, driftBlend, tireOut)
            var wFx = tireOut[0]
            var wFy = tireOut[1]

            val propelling = (gas && !serviceBrakeActive) || (reversingActive && reverseThrottle > 0.02f)
            if (sp < 0.35f && !propelling) {
                val damp = sp / 0.35f
                wFy *= damp
                if (abs(w.angularVelocity) < 0.2f) wFx *= damp
            }
            w.forceLongitudinal = wFx
            w.forceLateral = wFy

            if (w.grounded && w.normalLoad > 50f && sp > 3.0f) {
                val latExcess = max(0f, abs(w.slipAngle) - 0.14f) * sp * 1.10f
                val longExcess = max(0f, abs(w.slipRatio) - 0.22f) * sp * 0.75f
                maxSlipMetric = max(maxSlipMetric, max(latExcess, longExcess))
            }

            val tDrive = if (cfg.isDriven) wheelDriveTorque * 0.5f else 0f
            var tBrakeMag = if (serviceBrakeActive) 5400f * cfg.brakeBias else 0f
            // Постепенная настраиваемая сила ручного тормоза (без мгновенной блокировки в первый кадр)
            if (handbrakeBlend > 0.01f && cfg.hasHandbrake && !reversingActive) {
                tBrakeMag += handling.handbrakeMaxTorque * handbrakeBlend
            }

            val tLsd = if (cfg.isDriven) {
                (prevOmegas[if (i == 2) 3 else 2] - prevOmegas[i]) * 180f
            } else 0f

            val denomLong = max(abs(vLong), 2.5f)
            var kTire = 0f
            if (w.normalLoad > 1f && abs(w.slipRatio) < 0.45f) {
                kTire = (w.effectiveMuLong * w.normalLoad * 14.0f * cfg.radius * cfg.radius) / denomLong
                kTire *= max(0.15f, 1f - abs(w.slipRatio) / 0.45f)
            }

            val tTire = -wFx * cfg.radius
            val tRollRes = -w.angularVelocity * 0.55f
            val netTorque = tDrive + tLsd + tTire + tRollRes
            w.angularVelocity += (netTorque / (wheelInertia + dt * kTire)) * dt

            if (tBrakeMag > 0f) {
                val maxDw = (tBrakeMag / wheelInertia) * dt
                w.angularVelocity = if (abs(w.angularVelocity) <= maxDw) {
                    0f
                } else {
                    w.angularVelocity - sign(w.angularVelocity) * maxDw
                }
            }
            w.angularVelocity = w.angularVelocity.coerceIn(-65f, 340f)
            w.spinAngle += w.angularVelocity * dt
            if (w.spinAngle > 628.318f) w.spinAngle -= 628.318f
            if (w.spinAngle < -628.318f) w.spinAngle += 628.318f

            val fCarZ = wFx * cs - wFy * sn
            val fCarX = wFx * sn + wFy * cs
            sumForceCarZ += fCarZ
            sumForceCarX += fCarX
            torqueYaw += cfg.mountZ * fCarX - cfg.mountX * fCarZ
        }

        tireSlipAudio = maxSlipMetric

        // === 8. АЭРОДИНАМИКА, ПЕРЕНОС ВЕСА И ИНТЕГРИРОВАНИЕ 6-DOF ===
        sumForceCarZ += -0.34f * vf * abs(vf) - 14.0f * vf
        sumForceCarX += -0.30f * vl * abs(vl)

        torquePitch += -cgHeight * sumForceCarZ - pitchRate * 720f
        torqueRoll += cgHeight * sumForceCarX - rollRate * 280f
        val yawDamp = handling.gripYawDamping + (handling.driftYawDamping - handling.gripYawDamping) * driftBlend
        torqueYaw -= yawRate * yawDamp

        vy += (totalVerticalForce / mass) * dt
        y = (y + vy * dt).coerceIn(-0.055f, 0.12f)

        pitchRate += (torquePitch / inertiaPitch) * dt
        pitch = (pitch + pitchRate * dt).coerceIn(-0.072f, 0.085f)

        rollRate += (torqueRoll / inertiaRoll) * dt
        roll = (roll + rollRate * dt).coerceIn(-0.12f, 0.12f)

        // === 8B. НЕЗАВИСИМЫЙ 3D-КОЛЛАЙДЕР ДНИЩА И ЗАДНЕГО БАМПЕРА (ЗАЩИТА ОТ ПРОВАЛИВАНИЯ В АСФАЛЬТ) ===
        val sp2 = sin(pitch)
        val cp2 = cos(pitch)
        val sr2 = sin(roll)
        val cr2 = cos(roll)
        var maxUnderbodyPen = 0f
        for (pIdx in 0 until 8) {
            val lpx = underbodyLocalX[pIdx]
            val lpy = underbodyLocalY[pIdx]
            val lpz = underbodyLocalZ[pIdx]
            val wpx = x + fx * lpz + lx * lpx
            val wpz = z + fz * lpz + lz * lpx
            val groundY = surfaceHeightAt(wpx, wpz) + 0.012f
            val worldPtY = y + (lpx * sr2 + lpy * cr2) * cp2 - lpz * sp2
            val pen = groundY - worldPtY
            if (pen > 0f) {
                if (pen > maxUnderbodyPen) maxUnderbodyPen = pen
                // Упруго-демпфирующая реакция отбоя от асфальта + восстанавливающий момент тангажа/крена
                val fContact = pen * 95000f
                vy += (fContact / mass) * dt
                pitchRate += ((-lpz * fContact) / inertiaPitch) * dt
                rollRate += ((lpx * fContact) / inertiaRoll) * dt
                if (lpz < -0.5f && pitchRate < 0f) pitchRate *= 0.45f
                if (lpz > 0.5f && pitchRate > 0f) pitchRate *= 0.45f
            }
        }
        if (maxUnderbodyPen > 0f) {
            y += maxUnderbodyPen
            if (vy < 0f) vy = 0f
            pitch = pitch.coerceIn(-0.068f, 0.080f)
            roll = roll.coerceIn(-0.11f, 0.11f)
        }

        val axWorld = (fx * sumForceCarZ + lx * sumForceCarX) / mass
        val azWorld = (fz * sumForceCarZ + lz * sumForceCarX) / mass
        vx += axWorld * dt
        vz += azWorld * dt

        val activelyPropelling = (gas && !serviceBrakeActive) || (reversingActive && reverseThrottle > 0.02f)
        if (sp < 0.15f && !activelyPropelling) {
            val stopDamp = max(0f, 1f - dt * 10f)
            vx *= stopDamp
            vz *= stopDamp
            yawRate *= stopDamp
            if (serviceBrakeActive) {
                vx = 0f; vz = 0f; yawRate = 0f
            }
        }

        x += vx * dt
        z += vz * dt

        yawRate += (torqueYaw / inertiaYaw) * dt
        yaw += yawRate * dt
    }

    /**
     * Физическая реакция при ударе или скольжении углом кузова/бампера об ограждение.
     * Вычисляет импульс в точке контакта (cpX, cpZ), момент рысканья r x F и телеметрию для искр.
     */
    fun resolveBarrierContact(
        outwardNx: Float,
        outwardNz: Float,
        penetration: Float,
        cpX: Float,
        cpZ: Float
    ) {
        x -= outwardNx * penetration
        z -= outwardNz * penetration

        val rx = cpX - x
        val rz = cpZ - z
        // Скорость точки контакта на кузове: v_pt = v + omega x r (в XZ: vx_pt = vx - yawRate*rz, vz_pt = vz + yawRate*rx)
        val vPtX = vx - yawRate * rz
        val vPtZ = vz + yawRate * rx
        val vn = vPtX * outwardNx + vPtZ * outwardNz

        // Тангенциальная скорость скольжения вдоль отбойника
        val tx = -outwardNz
        val tz = outwardNx
        val vt = abs(vPtX * tx + vPtZ * tz)

        if (vn > 0f) {
            val restitution = 0.22f
            val rCrossN = rx * outwardNz - rz * outwardNx
            val invEffMass = (1f / mass) + (rCrossN * rCrossN) / inertiaYaw
            val jNormal = ((1f + restitution) * vn) / max(invEffMass, 1e-5f)

            vx -= outwardNx * (jNormal / mass)
            vz -= outwardNz * (jNormal / mass)
            yawRate -= (rCrossN * jNormal) / inertiaYaw

            val scrapeDamp = 1f - min(vn * 0.010f + vt * 0.002f, 0.24f)
            vx *= scrapeDamp
            vz *= scrapeDamp
            yawRate *= 0.86f
        }

        // Регистрируем контакт для системы искр (только при реальном ударе или трении о стену на скорости)
        val contactEnergy = max(vn * 1.35f, if (penetration > 0.004f && vt > 4.5f) vt * 0.34f else 0f)
        if (contactEnergy > 0.85f && contactEnergy > collisionImpulse) {
            collisionImpulse = contactEnergy.coerceIn(0.85f, 26f)
            collisionScrape = vt
            collisionContactX = cpX
            collisionContactY = (0.34f + y + min(0.28f, vn * 0.02f)).coerceIn(0.24f, 0.72f)
            collisionContactZ = cpZ
            collisionNormalX = -outwardNx
            collisionNormalZ = -outwardNz
        }
    }
}
