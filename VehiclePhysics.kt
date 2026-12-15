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
    var steerSpeedLinear: Float = 0.108f,
    var steerSpeedQuad: Float = 0.00145f,
    var minSteerHighSpeedDeg: Float = 4.2f,
    var steerTurnRateLow: Float = 10.5f,
    var steerTurnRateHigh: Float = 6.7f,
    var steerReturnRateLow: Float = 11.5f,
    var steerReturnRateHigh: Float = 9.5f,
    var driftTurnInBonusDeg: Float = 5.5f,
    var driftCountersteerMaxDeg: Float = 46.0f,
    var driftCountersteerMarginDeg: Float = 6.5f,
    var casterSelfAlignGain: Float = 0.62f,
    var casterOverAngleBonus: Float = 0.36f,
    var casterMaxDeg: Float = 44.0f,

    // --- Плавный газ, ручной тормоз и переходы дрифта ---
    var throttleEngageRate: Float = 9.0f,
    var throttleReleaseRate: Float = 5.0f,
    var handbrakeMaxTorque: Float = 2150.0f,
    var handbrakeEngageRate: Float = 4.2f,
    var handbrakeReleaseRate: Float = 5.8f,
    var handbrakeMinSpeed: Float = 4.5f,
    var driftEnterRate: Float = 1.85f,
    var driftSustainRate: Float = 3.0f,
    var driftRecoverySlowRate: Float = 0.80f,
    var driftRecoveryFastRate: Float = 1.65f,
    var driftSustainMinAngleDeg: Float = 6.0f,
    var driftGraceDuration: Float = 0.50f,

    // --- Баланс сцепления шин (передняя и задняя оси) ---
    var frontMuLong: Float = 1.28f,
    var frontMuLat: Float = 1.24f,
    var frontBLat: Float = 8.4f,
    var frontDriftMuBonus: Float = 0.06f,

    var rearMuLong: Float = 1.30f,
    var rearMuLat: Float = 1.48f,
    var rearBLat: Float = 9.8f,
    var rearHandbrakeMuLongDrop: Float = 0.18f,
    var rearHandbrakeMuLatDrop: Float = 0.34f,
    var rearDriftMuLatDrop: Float = 0.36f,
    var rearMinMuLat: Float = 0.94f,
    var rearDriftBLatDrop: Float = 3.3f,

    // --- Стабилизация и демпфирование рысканья ---
    var gripYawDamping: Float = 360.0f,
    var driftYawDamping: Float = 1080.0f,
    var speedYawDampingGain: Float = 9.5f,
    var maxSpeedYawDamping: Float = 420.0f,
    var countersteerExtraYawDamp: Float = 520.0f,
    var straightCenterYawDamp: Float = 480.0f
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
 * при входе, удержании и выходе из дрифта.
 */
class PacejkaTireModel(
    private val handling: HandlingConfig = HandlingConfig()
) : TireModel {
    private fun magic(x: Float, b: Float, c: Float, e: Float): Float {
        val bx = b * x
        return sin(c * atan(bx - e * (bx - atan(bx))))
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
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

        // S-кривая для driftBlend исключает резкий скачок сцепления на границе скольжения и грипа
        val driftSmooth = smoothstep(0f, 1f, driftBlend)
        val absSaDeg = Math.toDegrees(abs(sa).toDouble()).toFloat()

        val muLong: Float
        val muLat: Float
        val bLat: Float
        val cLat: Float
        if (wheel.config.isSteerable) {
            muLong = handling.frontMuLong
            muLat = handling.frontMuLat + handling.frontDriftMuBonus * driftSmooth
            bLat = handling.frontBLat
            cLat = 1.30f
        } else {
            val hb = if (wheel.config.hasHandbrake) handbrakeBlend else 0f
            val slideBlend = max(hb, driftSmooth)
            muLong = handling.rearMuLong - handling.rearHandbrakeMuLongDrop * hb - 0.08f * driftSmooth
            val gripDrop = handling.rearHandbrakeMuLatDrop * hb +
                handling.rearDriftMuLatDrop * driftSmooth * (1f - 0.42f * hb)
            // Прогрессивный подхват задней шины при чрезмерном угле (> 32°) предотвращает неконтролируемый разворот
            val overAngleCatch = 0.16f * smoothstep(32f, 46f, absSaDeg) * (1f - 0.45f * hb)
            muLat = max(handling.rearMinMuLat, handling.rearMuLat - gripDrop + overAngleCatch)
            bLat = handling.rearBLat - handling.rearDriftBLatDrop * slideBlend
            cLat = 1.20f + 0.12f * slideBlend
        }

        val loadSens = 1f - 0.05f * min(2f, normalLoad / 4000f)
        val muLongEff = muLong * loadSens
        val muLatEff = muLat * loadSens
        wheel.effectiveMuLong = muLongEff

        var fxNorm = magic(sr, 10.0f, 1.38f, 0.25f)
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
 * - Скоростное нелинейное рулевое управление, плавное дозирование газа и естественный возврат кастера
 * - Предсказуемая инициация дрифта (руль + газ + ручник), стабильное удержание газом/контррулением,
 *   защита от бесконтрольного разворота и плавный возврат сцепления при отпускании газа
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
    private var throttleInput: Float = 0f
    private var driftGraceTimer: Float = 0f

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

    // Телеметрия реального столкновения (для физического отклика, звука и системы искр)
    var collisionImpulse: Float = 0f
    var collisionScrape: Float = 0f
    var collisionContactX: Float = 0f
    var collisionContactY: Float = 0.42f
    var collisionContactZ: Float = 0f
    var collisionNormalX: Float = 0f
    var collisionNormalZ: Float = 0f

    // 8 контрольных точек 3D-коллайдера днища и бамперов Skyline GT-R R34 (локальные координаты кузова)
    private val underbodyLocalX = floatArrayOf( 0.92f, -0.92f,  0.84f, -0.84f,  0.84f, -0.84f,  0.92f, -0.92f)
    private val underbodyLocalY = floatArrayOf( 0.165f, 0.165f, 0.155f, 0.155f, 0.155f, 0.155f, 0.175f, 0.175f)
    private val underbodyLocalZ = floatArrayOf( 2.42f,  2.42f,  1.34f,  1.34f, -1.34f, -1.34f, -2.30f, -2.30f)

    private val newComps = FloatArray(4)
    private val prevOmegas = FloatArray(4)
    private val tireOut = FloatArray(2)

    init {
        resetAt(0f, 0f, 0f)
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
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
        throttleInput = 0f
        driftGraceTimer = 0f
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
        if (dt <= 0f) return
        val fx = sin(yaw)
        val fz = cos(yaw)
        val lx = fz
        val lz = -fx

        val vf = vx * fx + vz * fz
        val vl = vx * lx + vz * lz
        val sp = hypot(vx, vz)
        forwardSpeed = vf
        lateralSpeed = vl

        val absDriftDeg = if (vf > 1.8f) {
            Math.toDegrees(atan2(abs(vl).toDouble(), max(abs(vf), 1.0f).toDouble())).toFloat()
        } else 0f
        // +1 = левый дрифт (vl < 0, нос повёрнут влево), -1 = правый дрифт (vl > 0, нос повёрнут вправо)
        val driftSign = when {
            vl < -0.25f -> 1f
            vl > 0.25f -> -1f
            else -> 0f
        }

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

        // === 2. ПЛАВНЫЙ ГАЗ И СКОРОСТНОЕ НЕЛИНЕЙНОЕ РУЛЕВОЕ УПРАВЛЕНИЕ ===
        val targetThrottle = if (gas && !serviceBrakeActive && !reversingActive) 1f else 0f
        val throtRate = if (targetThrottle > throttleInput) handling.throttleEngageRate else handling.throttleReleaseRate
        throttleInput += (targetThrottle - throttleInput) * min(1f, dt * throtRate)
        if (targetThrottle == 0f && throttleInput < 0.004f) throttleInput = 0f

        val targetSteer = (if (left) 1f else 0f) - (if (right) 1f else 0f)
        val highSpeedFrac = ((sp - 12.0f) / 42.0f).coerceIn(0f, 1f)
        val turnRate = handling.steerTurnRateLow +
            (handling.steerTurnRateHigh - handling.steerTurnRateLow) * highSpeedFrac +
            2.0f * driftBlend
        val returnRate = handling.steerReturnRateLow +
            (handling.steerReturnRateHigh - handling.steerReturnRateLow) * highSpeedFrac
        val steerRate = if (abs(targetSteer) > 0.01f) turnRate else returnRate
        steerInput += (targetSteer - steerInput) * min(1f, dt * steerRate)
        if (abs(targetSteer) < 0.01f && abs(steerInput) < 0.002f) {
            steerInput = 0f
        }
        val steerAbs = abs(steerInput)
        val shapedSteer = sign(steerInput) * (0.68f * steerAbs + 0.32f * steerAbs * steerAbs)

        // === 3. ИНИЦИАЦИЯ, УДЕРЖАНИЕ И ПЛАВНЫЙ ВЫХОД ИЗ ДРИФТА ===
        val hbActive = drift && !reversingActive && sp > 1.5f
        val hbTarget = if (hbActive) 1f else 0f
        val hbRate = if (hbActive) handling.handbrakeEngageRate else handling.handbrakeReleaseRate
        handbrakeBlend += (hbTarget - handbrakeBlend) * min(1f, dt * hbRate)
        if (!hbActive && handbrakeBlend < 0.004f) {
            handbrakeBlend = 0f
        }

        val speedFactor = ((sp - handling.handbrakeMinSpeed) / 10.0f).coerceIn(0f, 1f)
        val latFactor = min(1f, abs(vl) / 2.8f)
        val yawFactor = min(1f, abs(yawRate) / 0.75f)
        val steerOrSlide = max(abs(steerInput), max(latFactor, yawFactor * 0.85f))

        if (hbActive && sp > handling.handbrakeMinSpeed) {
            val entryTarget = min(1f, handbrakeBlend * speedFactor * (0.35f + 0.65f * steerOrSlide))
            driftBlend += (max(driftBlend, entryTarget) - driftBlend) * min(1f, dt * 5.2f)
            driftBlend = min(1f, driftBlend + dt * handling.driftEnterRate * speedFactor * (0.30f + 0.70f * steerOrSlide))
            driftGraceTimer = handling.driftGraceDuration
        } else {
            if (driftGraceTimer > 0f) {
                driftGraceTimer = max(0f, driftGraceTimer - dt)
            }
            val angleAlive = (absDriftDeg > handling.driftSustainMinAngleDeg) ||
                (driftGraceTimer > 0f && abs(yawRate) > 0.30f)

            if (driftBlend > 0.02f && vf > 3.8f && angleAlive) {
                // После отпускания ручника занос плавно поддерживается газом и углом, а короткий сброс газа не обрывает дрифт
                val effectiveAngle = max(absDriftDeg, if (driftGraceTimer > 0f) 16.0f else 0f)
                val angleNorm = smoothstep(5.0f, 18.0f, effectiveAngle)
                val gasFactor = 0.48f + 0.52f * throttleInput
                val minGraceFloor = if (driftGraceTimer > 0f) 0.28f else 0f
                val targetSustain = max(minGraceFloor, angleNorm * gasFactor * 0.98f)
                if (targetSustain >= driftBlend) {
                    driftBlend += (targetSustain - driftBlend) * min(1f, dt * handling.driftSustainRate)
                } else {
                    // Постепенное возвращение сцепления: медленнее на большом угле, быстрее при выравнивании машины
                    val recoveryRate = handling.driftRecoverySlowRate +
                        (handling.driftRecoveryFastRate - handling.driftRecoverySlowRate) *
                        (1f - smoothstep(8.0f, 24.0f, absDriftDeg))
                    driftBlend += (targetSustain - driftBlend) * min(1f, dt * recoveryRate)
                }
            } else {
                val finalRecRate = if (absDriftDeg < 6.0f) 1.45f else 0.90f
                driftBlend = max(0f, driftBlend - dt * finalRecRate)
            }
        }

        // === 4. СКОРОСТНАЯ КРИВАЯ РУЛЯ, ТОЧНОЕ КОНТРРУЛЕНИЕ И КАСТЕР ===
        val gripMaxDeg = max(
            handling.minSteerHighSpeedDeg,
            handling.maxSteerLowSpeedDeg / (1f + sp * handling.steerSpeedLinear + sp * sp * handling.steerSpeedQuad)
        )

        val isSliding = (absDriftDeg > 6.0f) && (vf > 3.5f) && (sp > 5.0f)
        // Контрруление: руль повёрнут в сторону скольжения (steerInput и vl одного знака)
        val isCountersteering = (driftBlend > 0.05f || isSliding) && (abs(vl) > 0.9f) && (steerInput * vl > 0f)
        val isDeepening = (driftBlend > 0.05f || isSliding) && (abs(vl) > 0.9f) && (steerInput * vl < 0f)

        val maxDeg = when {
            isCountersteering -> {
                // Плавное дозированное контрруление: чуть больше текущего угла (+6.5°), сходящее к gripMaxDeg у 0° (без рывка!)
                val angBlend = smoothstep(3.5f, 16.0f, absDriftDeg)
                val csCap = max(gripMaxDeg, min(handling.driftCountersteerMaxDeg, absDriftDeg + handling.driftCountersteerMarginDeg))
                val csAuth = max(driftBlend, angBlend) * angBlend
                gripMaxDeg + (csCap - gripMaxDeg) * min(1f, csAuth)
            }
            isDeepening -> {
                // На больших углах (>24°) мягко ограничиваем дополнительный докрут внутрь, чтобы не сорваться в разворот 180°
                val deepTaper = 1f - 0.72f * smoothstep(24.0f, 40.0f, absDriftDeg)
                (gripMaxDeg + handling.driftTurnInBonusDeg * driftBlend) * deepTaper
            }
            else -> gripMaxDeg + 4.0f * driftBlend
        }

        val userSteer = shapedSteer * Math.toRadians(maxDeg.toDouble()).toFloat()

        // Естественное самовыравнивание кастера (стабилизирует дугу на нейтральном руле и ловит перебор угла)
        var casterAlign = 0f
        if (vf > 3.5f && sp > 5.0f && absDriftDeg > 4.0f) {
            val slideWeight = max(driftBlend, smoothstep(4.0f, 14.0f, absDriftDeg))
            val slipAngleCar = atan2(vl, max(abs(vf), 2.5f))
            val overGain = handling.casterSelfAlignGain +
                handling.casterOverAngleBonus * smoothstep(26.0f, 42.0f, absDriftDeg)
            val casterLimit = Math.toRadians(handling.casterMaxDeg.toDouble()).toFloat()
            casterAlign = (slipAngleCar * overGain * slideWeight).coerceIn(-casterLimit, casterLimit)
        }
        val casterWeight = when {
            isCountersteering -> 0.08f
            isDeepening -> min(1f, (1f - 0.68f * abs(steerInput)) + 0.62f * smoothstep(28.0f, 44.0f, absDriftDeg))
            else -> 1f - 0.55f * abs(steerInput)
        }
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
            w.suspensionOffsetY = (c - staticCompression).coerceIn(-0.085f, 0.095f)
            w.grounded = c > 0.001f

            val damper = if (w.compressionVel >= 0f) cfg.damperCompression else cfg.damperRebound
            var fSpring = cfg.springStiffness * c + damper * w.compressionVel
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

        // === 6. ТРАНСМИССИЯ И ДВИГАТЕЛЬ RB26DETT (Задний привод, R и мягкий TCS в грипе) ===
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
            // Гистерезис переключений в дрифте, чтобы коробка не дёргалась посреди дуги
            val upShiftRpm = if (driftBlend > 0.25f) 7150f else 7000f
            val downShiftRpm = if (driftBlend > 0.25f) 2700f else 2900f
            if (roadRpm > upShiftRpm && gear < 6) {
                gear++
                totalRatio = gearRatios[gear - 1] * finalDrive
            } else if (roadRpm < downShiftRpm && gear > 1) {
                gear--
                totalRatio = gearRatios[gear - 1] * finalDrive
            }

            val wheelRpm = abs(avgRearOmega) * totalRatio * 9.5493f
            val targetRpm = (wheelRpm + 350f * throttleInput).coerceIn(950f, 7800f)
            engineRpm += (targetRpm - engineRpm) * min(1f, dt * 16f)

            val rpmNorm = ((engineRpm - 1000f) / 6600f).coerceIn(0f, 1f)
            wheelDriveTorque = if (throttleInput > 0.01f && !serviceBrakeActive) {
                val engTorque = if (engineRpm >= 7750f) 0f else (375f + 225f * sin(rpmNorm * PI.toFloat() * 0.85f))
                var tcsScale = 1f
                // Мягкий антибукс работает только в обычной езде и плавно выключается по мере входа в дрифт
                if (driftBlend < 0.35f) {
                    val gripStrength = 1f - smoothstep(0f, 0.35f, driftBlend)
                    val maxRearSr = max(abs(wheels[2].slipRatio), abs(wheels[3].slipRatio))
                    val maxRearSa = max(abs(wheels[2].slipAngle), abs(wheels[3].slipAngle))
                    val srLimit = max(0.05f, 0.12f - maxRearSa * 0.50f)
                    if (maxRearSr > srLimit) {
                        val tcsCut = min(0.82f, (maxRearSr - srLimit) * 6.0f)
                        tcsScale *= (1f - tcsCut * gripStrength)
                    }
                    if (maxRearSa > 0.085f) {
                        val latCut = min(0.50f, (maxRearSa - 0.085f) * 2.8f)
                        tcsScale *= (1f - latCut * gripStrength)
                    }
                }
                val driftDriveBoost = 1f + 0.18f * driftBlend * (1f - smoothstep(30.0f, 44.0f, absDriftDeg))
                engTorque * totalRatio * 0.88f * throttleInput * tcsScale * driftDriveBoost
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

            val propelling = (throttleInput > 0.01f && !serviceBrakeActive) || (reversingActive && reverseThrottle > 0.02f)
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
            if (handbrakeBlend > 0.01f && cfg.hasHandbrake && !reversingActive) {
                // Ослабляем блокирующий момент ручника после 20° заноса, чтобы он инициировал, а не разворачивал авто
                val hbTaper = 1f - 0.58f * smoothstep(20.0f, 38.0f, absDriftDeg)
                tBrakeMag += handling.handbrakeMaxTorque * handbrakeBlend * hbTaper
            }

            val tLsd = if (cfg.isDriven) {
                (prevOmegas[if (i == 2) 3 else 2] - prevOmegas[i]) * 210f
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

        // === 8. СТАБИЛИЗАЦИЯ РЫСКАНЬЯ, УДЕРЖАНИЕ УГЛА И ЗАЩИТА ОТ РАЗВОРОТА ===
        val driftSmooth = smoothstep(0f, 1f, driftBlend)

        // A) Мягкий импульс инициации только при совместном нажатии ручника + руля на скорости
        if (hbActive && sp > 5.5f && abs(steerInput) > 0.15f && absDriftDeg < 26.0f) {
            val initWindow = 1f - smoothstep(14.0f, 26.0f, absDriftDeg)
            torqueYaw += steerInput * handbrakeBlend * speedFactor * initWindow * 2450f
        }

        // B) Поддержка управляемой дуги газом в рабочем диапазоне углов (6..34°); контрруление снимает эту тягу
        if (driftSmooth > 0.12f && vf > 5.0f && driftSign != 0f && throttleInput > 0.05f) {
            val sweetBand = smoothstep(4.5f, 12.0f, absDriftDeg) * (1f - smoothstep(26.0f, 36.0f, absDriftDeg))
            val csReduce = when {
                isCountersteering -> 0.05f
                isDeepening -> 1.15f
                else -> 1.0f
            }
            torqueYaw += driftSign * throttleInput * driftSmooth * sweetBand * csReduce * 2250f
        }

        // C) Прогрессивная защита от бесконтрольного разворота при превышении ~29..46°
        if (vf > 3.5f && driftSign != 0f && absDriftDeg > 29.0f) {
            val overFrac = smoothstep(29.0f, 46.0f, absDriftDeg)
            torqueYaw -= driftSign * overFrac * 5200f
            torqueYaw -= yawRate * overFrac * 2400f
        }

        // D) Демпфирование обратного хлыста (whip-back) при выходе из заноса через 0°
        if (driftSmooth > 0.05f && absDriftDeg < 14.0f && vf > 4.0f) {
            if (isCountersteering || abs(steerInput) < 0.15f) {
                val whipZone = 1f - smoothstep(3.0f, 14.0f, absDriftDeg)
                torqueYaw -= yawRate * whipZone * 1650f
            }
        }

        // E) Скоростное демпфирование рысканья и курсовая устойчивость на прямой
        val speedYawDamp = min(handling.maxSpeedYawDamping, sp * handling.speedYawDampingGain)
        val csExtraDamp = if (isCountersteering) handling.countersteerExtraYawDamp else 0f
        val yawDamp = handling.gripYawDamping +
            (handling.driftYawDamping - handling.gripYawDamping) * driftSmooth +
            speedYawDamp + csExtraDamp
        torqueYaw -= yawRate * yawDamp

        if (abs(steerInput) < 0.04f && absDriftDeg < 3.5f && sp > 8.0f && driftSmooth < 0.08f) {
            torqueYaw -= yawRate * handling.straightCenterYawDamp
        }

        // === 9. АЭРОДИНАМИКА, ПЕРЕНОС ВЕСА И ИНТЕГРИРОВАНИЕ 6-DOF ===
        sumForceCarZ += -0.34f * vf * abs(vf) - 14.0f * vf
        sumForceCarX += -0.30f * vl * abs(vl)

        torquePitch += -cgHeight * sumForceCarZ - pitchRate * 720f
        torqueRoll += cgHeight * sumForceCarX - rollRate * 280f

        vy += (totalVerticalForce / mass) * dt
        y = (y + vy * dt).coerceIn(-0.055f, 0.12f)

        pitchRate += (torquePitch / inertiaPitch) * dt
        pitch = (pitch + pitchRate * dt).coerceIn(-0.072f, 0.085f)

        rollRate += (torqueRoll / inertiaRoll) * dt
        roll = (roll + rollRate * dt).coerceIn(-0.12f, 0.12f)

        // === 9B. НЕЗАВИСИМЫЙ 3D-КОЛЛАЙДЕР ДНИЩА И БАМПЕРОВ ===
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

        val activelyPropelling = (throttleInput > 0.01f && !serviceBrakeActive) || (reversingActive && reverseThrottle > 0.02f)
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
        val vPtX = vx - yawRate * rz
        val vPtZ = vz + yawRate * rx
        val vn = vPtX * outwardNx + vPtZ * outwardNz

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
