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
    var steerTurnRateLow: Float = 11.0f,
    var steerTurnRateHigh: Float = 7.4f,
    var steerReturnRateLow: Float = 11.5f,
    var steerReturnRateHigh: Float = 9.5f,
    var driftTurnInBonusDeg: Float = 6.5f,
    var driftCountersteerMaxDeg: Float = 50.0f,
    var driftCountersteerMarginDeg: Float = 8.5f,
    var casterSelfAlignGain: Float = 0.72f,
    var casterOverAngleBonus: Float = 0.24f,
    var casterMaxDeg: Float = 44.0f,

    // --- Плавный газ, ручной тормоз и переходы дрифта ---
    var throttleEngageRate: Float = 9.0f,
    var throttleReleaseRate: Float = 5.0f,
    var handbrakeMaxTorque: Float = 2150.0f,
    var handbrakeEngageRate: Float = 4.4f,
    var handbrakeReleaseRate: Float = 5.8f,
    var handbrakeMinSpeed: Float = 4.0f,
    var driftEnterRate: Float = 2.0f,
    var driftSustainRate: Float = 3.0f,
    var driftRecoverySlowRate: Float = 0.78f,
    var driftRecoveryFastRate: Float = 1.63f,
    var driftSustainMinAngleDeg: Float = 5.5f,
    var driftGraceDuration: Float = 0.55f,

    // --- Баланс сцепления шин (передняя и задняя оси) ---
    var frontMuLong: Float = 1.28f,
    var frontMuLat: Float = 1.24f,
    var frontBLat: Float = 8.4f,
    var frontDriftMuBonus: Float = 0.08f,

    var rearMuLong: Float = 1.30f,
    var rearMuLat: Float = 1.48f,
    var rearBLat: Float = 9.8f,
    var rearHandbrakeMuLongDrop: Float = 0.18f,
    var rearHandbrakeMuLatDrop: Float = 0.34f,
    var rearDriftMuLatDrop: Float = 0.34f,
    var rearMinMuLat: Float = 0.95f,
    var rearDriftBLatDrop: Float = 3.2f,

    // --- Стабилизация и демпфирование рысканья ---
    var gripYawDamping: Float = 340.0f,
    var driftYawDamping: Float = 1020.0f,
    var speedYawDampingGain: Float = 8.5f,
    var maxSpeedYawDamping: Float = 380.0f,
    var countersteerExtraYawDamp: Float = 0.0f,
    var straightCenterYawDamp: Float = 480.0f
) {
    fun copyFrom(src: HandlingConfig) {
        maxSteerLowSpeedDeg = src.maxSteerLowSpeedDeg
        steerSpeedLinear = src.steerSpeedLinear
        steerSpeedQuad = src.steerSpeedQuad
        minSteerHighSpeedDeg = src.minSteerHighSpeedDeg
        steerTurnRateLow = src.steerTurnRateLow
        steerTurnRateHigh = src.steerTurnRateHigh
        steerReturnRateLow = src.steerReturnRateLow
        steerReturnRateHigh = src.steerReturnRateHigh
        driftTurnInBonusDeg = src.driftTurnInBonusDeg
        driftCountersteerMaxDeg = src.driftCountersteerMaxDeg
        driftCountersteerMarginDeg = src.driftCountersteerMarginDeg
        casterSelfAlignGain = src.casterSelfAlignGain
        casterOverAngleBonus = src.casterOverAngleBonus
        casterMaxDeg = src.casterMaxDeg
        throttleEngageRate = src.throttleEngageRate
        throttleReleaseRate = src.throttleReleaseRate
        handbrakeMaxTorque = src.handbrakeMaxTorque
        handbrakeEngageRate = src.handbrakeEngageRate
        handbrakeReleaseRate = src.handbrakeReleaseRate
        handbrakeMinSpeed = src.handbrakeMinSpeed
        driftEnterRate = src.driftEnterRate
        driftSustainRate = src.driftSustainRate
        driftRecoverySlowRate = src.driftRecoverySlowRate
        driftRecoveryFastRate = src.driftRecoveryFastRate
        driftSustainMinAngleDeg = src.driftSustainMinAngleDeg
        driftGraceDuration = src.driftGraceDuration
        frontMuLong = src.frontMuLong
        frontMuLat = src.frontMuLat
        frontBLat = src.frontBLat
        frontDriftMuBonus = src.frontDriftMuBonus
        rearMuLong = src.rearMuLong
        rearMuLat = src.rearMuLat
        rearBLat = src.rearBLat
        rearHandbrakeMuLongDrop = src.rearHandbrakeMuLongDrop
        rearHandbrakeMuLatDrop = src.rearHandbrakeMuLatDrop
        rearDriftMuLatDrop = src.rearDriftMuLatDrop
        rearMinMuLat = src.rearMinMuLat
        rearDriftBLatDrop = src.rearDriftBLatDrop
        gripYawDamping = src.gripYawDamping
        driftYawDamping = src.driftYawDamping
        speedYawDampingGain = src.speedYawDampingGain
        maxSpeedYawDamping = src.maxSpeedYawDamping
        countersteerExtraYawDamp = src.countersteerExtraYawDamp
        straightCenterYawDamp = src.straightCenterYawDamp
    }
}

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
    var maxTravel: Float,
    var springStiffness: Float,
    var damperCompression: Float,
    var damperRebound: Float,
    var antiRollStiffness: Float,
    val isSteerable: Boolean,
    var isDriven: Boolean,
    var brakeBias: Float,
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
            // Мягкий подхват задней шины только при экстремальном угле (> 40°) и отпущенном ручнике
            val overAngleCatch = 0.14f * smoothstep(40f, 56f, absSaDeg) * (1f - hb)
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
    initialProfile: VehicleProfile = CarCatalog.SKYLINE_R34
) {
    var profile: VehicleProfile = initialProfile
        private set
    val handling: HandlingConfig = initialProfile.handling.copy()
    private val tireModel: TireModel = PacejkaTireModel(handling)

    private var mass = initialProfile.massKg
    private val gravity = 9.81f
    private var cgHeight = initialProfile.cgHeight
    private var cgOffsetZ = 0f
    private var inertiaPitch = initialProfile.inertiaPitch
    private var inertiaYaw = initialProfile.inertiaYaw
    private var inertiaRoll = initialProfile.inertiaRoll
    private var wheelInertia = initialProfile.wheelInertia

    private var gearRatios = initialProfile.gearRatios.copyOf()
    private var reverseGearRatio = initialProfile.reverseGearRatio
    private var finalDrive = initialProfile.finalDrive
    private var idleRpm = initialProfile.idleRpm
    private var redlineRpm = initialProfile.redlineRpm
    private var upShiftRpmBase = initialProfile.upShiftRpm
    private var downShiftRpmBase = initialProfile.downShiftRpm
    private var brakeMaxTorque = initialProfile.brakeMaxTorque
    private var lsdLockFactor = initialProfile.lsdLockFactor
    private var dragCoeff = initialProfile.dragCoeff
    private var rollingResistance = initialProfile.rollingResistance
    private var downforceCoeff = initialProfile.downforceCoeff
    private var frontDriveSplit = initialProfile.frontDriveSplit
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
        get() = if (speed > 2.2f && forwardSpeed > -1.5f) {
            Math.toDegrees(atan2(lateralSpeed.toDouble(), max(forwardSpeed, 0.25f).toDouble())).toFloat()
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
    private var underbodyLocalX = initialProfile.visual.underbodyLocalX.copyOf()
    private var underbodyLocalY = initialProfile.visual.underbodyLocalY.copyOf()
    private var underbodyLocalZ = initialProfile.visual.underbodyLocalZ.copyOf()

    private val newComps = FloatArray(4)
    private val prevOmegas = FloatArray(4)
    private val tireOut = FloatArray(2)

    init {
        applyProfile(initialProfile)
        resetAt(0f, 0f, 0f)
    }

    fun applyProfile(newProfile: VehicleProfile) {
        profile = newProfile
        handling.copyFrom(newProfile.handling)
        mass = newProfile.massKg
        cgHeight = newProfile.cgHeight
        cgOffsetZ = (newProfile.frontWeightBias - 0.50f) * newProfile.wheelbase
        inertiaPitch = newProfile.inertiaPitch
        inertiaYaw = newProfile.inertiaYaw
        inertiaRoll = newProfile.inertiaRoll
        wheelInertia = newProfile.wheelInertia

        gearRatios = newProfile.gearRatios.copyOf()
        reverseGearRatio = newProfile.reverseGearRatio
        finalDrive = newProfile.finalDrive
        idleRpm = newProfile.idleRpm
        redlineRpm = newProfile.redlineRpm
        upShiftRpmBase = newProfile.upShiftRpm
        downShiftRpmBase = newProfile.downShiftRpm
        brakeMaxTorque = newProfile.brakeMaxTorque
        lsdLockFactor = newProfile.lsdLockFactor
        dragCoeff = newProfile.dragCoeff
        rollingResistance = newProfile.rollingResistance
        downforceCoeff = newProfile.downforceCoeff
        frontDriveSplit = if (newProfile.driveType == DriveType.AWD_REAR_BIASED) {
            newProfile.frontDriveSplit.coerceIn(0f, 0.45f)
        } else 0f

        underbodyLocalX = newProfile.visual.underbodyLocalX.copyOf()
        underbodyLocalY = newProfile.visual.underbodyLocalY.copyOf()
        underbodyLocalZ = newProfile.visual.underbodyLocalZ.copyOf()

        val halfWb = newProfile.wheelbase * 0.5f
        val halfFrontT = newProfile.frontTrack * 0.5f
        val halfRearT = newProfile.rearTrack * 0.5f
        val frontDriven = frontDriveSplit > 0.01f

        for (w in wheels) {
            val c = w.config
            c.maxTravel = newProfile.maxSuspensionTravel
            c.damperCompression = newProfile.damperCompression
            c.damperRebound = newProfile.damperRebound
            if (c.isSteerable) {
                c.mountX = if (c.id == WheelId.FL) halfFrontT else -halfFrontT
                c.mountY = newProfile.frontWheelRadius
                c.mountZ = halfWb
                c.radius = newProfile.frontWheelRadius
                c.springStiffness = newProfile.frontSpringStiffness
                c.antiRollStiffness = newProfile.frontAntiRoll
                c.brakeBias = newProfile.frontBrakeBias
                c.isDriven = frontDriven
            } else {
                c.mountX = if (c.id == WheelId.RL) halfRearT else -halfRearT
                c.mountY = newProfile.rearWheelRadius
                c.mountZ = -halfWb
                c.radius = newProfile.rearWheelRadius
                c.springStiffness = newProfile.rearSpringStiffness
                c.antiRollStiffness = newProfile.rearAntiRoll
                c.brakeBias = 1f - newProfile.frontBrakeBias
                c.isDriven = true
            }
        }
        staticCompression = computeStaticCompression()
        engineRpm = idleRpm
        for (w in wheels) {
            w.compression = staticCompression
            w.suspensionOffsetY = 0f
            w.normalLoad = (mass * gravity) * 0.25f
        }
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
        engineRpm = idleRpm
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

        val absDriftDeg = if (sp > 2.0f) {
            Math.toDegrees(atan2(abs(vl).toDouble(), max(vf, 0.25f).toDouble())).toFloat()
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
            3.0f * driftBlend
        val returnRate = handling.steerReturnRateLow +
            (handling.steerReturnRateHigh - handling.steerReturnRateLow) * highSpeedFrac
        val steerRate = if (abs(targetSteer) > 0.01f) turnRate else returnRate
        steerInput += (targetSteer - steerInput) * min(1f, dt * steerRate)
        if (abs(targetSteer) < 0.01f && abs(steerInput) < 0.002f) {
            steerInput = 0f
        }
        val steerAbs = abs(steerInput)
        val shapedSteer = sign(steerInput) * (0.70f * steerAbs + 0.30f * steerAbs * steerAbs)

        // === 3. ИНИЦИАЦИЯ, УДЕРЖАНИЕ И ПЛАВНЫЙ ВЫХОД ИЗ ДРИФТА (включая BRK+DRIFT и перекладки) ===
        val hbActive = drift && sp > 1.5f
        val trailBrakeDrift = serviceBrakeActive && drift && sp > 4.0f
        val hbTarget = if (hbActive) 1f else 0f
        val hbRate = if (hbActive) handling.handbrakeEngageRate else handling.handbrakeReleaseRate
        handbrakeBlend += (hbTarget - handbrakeBlend) * min(1f, dt * hbRate)
        if (!hbActive && handbrakeBlend < 0.004f) {
            handbrakeBlend = 0f
        }

        val speedFactor = ((sp - handling.handbrakeMinSpeed) / 10.0f).coerceIn(0f, 1f)
        val latFactor = min(1f, abs(vl) / 2.6f)
        val yawFactor = min(1f, abs(yawRate) / 0.70f)
        val steerOrSlide = max(abs(steerInput), max(latFactor, yawFactor * 0.85f))

        if (hbActive && sp > handling.handbrakeMinSpeed) {
            val entryTarget = min(1f, handbrakeBlend * speedFactor * (0.40f + 0.60f * steerOrSlide))
            driftBlend += (max(driftBlend, entryTarget) - driftBlend) * min(1f, dt * 5.5f)
            driftBlend = min(1f, driftBlend + dt * handling.driftEnterRate * speedFactor * (0.35f + 0.65f * steerOrSlide))
            driftGraceTimer = handling.driftGraceDuration
        } else {
            if (driftGraceTimer > 0f) {
                driftGraceTimer = max(0f, driftGraceTimer - dt)
            }
            val angleAlive = (absDriftDeg > handling.driftSustainMinAngleDeg) ||
                (driftGraceTimer > 0f && (abs(yawRate) > 0.25f || abs(steerInput) > 0.15f))

            if (driftBlend > 0.02f && sp > 3.5f && angleAlive) {
                val effectiveAngle = max(absDriftDeg, if (driftGraceTimer > 0f) 16.0f else 0f)
                val angleNorm = smoothstep(5.0f, 18.0f, effectiveAngle)
                val gasFactor = 0.52f + 0.48f * throttleInput
                val minGraceFloor = if (driftGraceTimer > 0f) 0.32f else 0f
                val targetSustain = max(minGraceFloor, angleNorm * gasFactor * 0.98f)
                if (targetSustain >= driftBlend) {
                    driftBlend += (targetSustain - driftBlend) * min(1f, dt * handling.driftSustainRate)
                } else {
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

        // === 4. СКОРОСТНАЯ КРИВАЯ РУЛЯ И КАСТЕР (КАСТЕР НИКОГДА НЕ БОРЕТСЯ С АКТИВНЫМ РУЛЕМ ИГРОКА!) ===
        val gripMaxDeg = max(
            handling.minSteerHighSpeedDeg,
            handling.maxSteerLowSpeedDeg / (1f + sp * handling.steerSpeedLinear + sp * sp * handling.steerSpeedQuad)
        )

        val isSliding = (absDriftDeg > 5.5f) && (sp > 4.5f)
        // Контрруление / перекладка: руль повёрнут в сторону боковой скорости (steerInput и vl одного знака)
        val isCountersteering = (driftBlend > 0.05f || isSliding) && (abs(vl) > 0.8f) && (steerInput * vl > 0f)
        val isDeepening = (driftBlend > 0.05f || isSliding) && (abs(vl) > 0.8f) && (steerInput * vl < 0f)

        val maxDeg = when {
            isCountersteering -> {
                val angBlend = smoothstep(2.5f, 14.0f, absDriftDeg)
                val extraMargin = if (hbActive) 14.0f else handling.driftCountersteerMarginDeg
                val csBase = gripMaxDeg + if (hbActive) 8.0f else 0f
                val csCap = max(csBase, min(handling.driftCountersteerMaxDeg, absDriftDeg + extraMargin))
                val csAuth = max(driftBlend, angBlend)
                gripMaxDeg + (csCap - gripMaxDeg) * min(1f, csAuth)
            }
            isDeepening -> {
                // При зажатом ручнике/BRK+DRIFT даём полный контроль над углом, без искусственного урезания руля
                val deepTaper = if (hbActive) 1f else (1f - 0.45f * smoothstep(42.0f, 62.0f, absDriftDeg))
                val bonus = if (hbActive) 10.0f else handling.driftTurnInBonusDeg
                (gripMaxDeg + bonus * driftBlend) * deepTaper
            }
            else -> gripMaxDeg + (if (hbActive) 9.0f else 4.5f) * driftBlend
        }

        val userSteer = shapedSteer * Math.toRadians(maxDeg.toDouble()).toFloat()

        // Самовыравнивание кастера работает ТОЛЬКО когда игрок отпустил кнопки руля (handsOff^2 -> 0 при нажатии LEFT/RIGHT!)
        // и полностью выключается при зажатом DRIFT, чтобы игра никогда не центрировала машину против воли игрока!
        var casterAlign = 0f
        if (vf > 2.5f && sp > 4.5f && absDriftDeg > 4.0f && !hbActive) {
            val slideWeight = max(driftBlend, smoothstep(4.0f, 14.0f, absDriftDeg))
            val slipAngleCar = atan2(vl, max(vf, 2.0f))
            val overGain = handling.casterSelfAlignGain +
                handling.casterOverAngleBonus * smoothstep(28.0f, 44.0f, absDriftDeg)
            val casterLimit = Math.toRadians(handling.casterMaxDeg.toDouble()).toFloat()
            casterAlign = (slipAngleCar * overGain * slideWeight).coerceIn(-casterLimit, casterLimit)
        }
        val handsOff = (1f - abs(steerInput)).coerceIn(0f, 1f)
        val casterWeight = handsOff * handsOff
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
            val weightBiasScale = if (cfg.isSteerable) (profile.frontWeightBias * 2f) else ((1f - profile.frontWeightBias) * 2f)
            val aeroDownforce = downforceCoeff * sp * sp * (if (cfg.isSteerable) 0.44f else 0.56f) * 0.5f
            val fzWheel = max(0f, (fSpring + fArb) * weightBiasScale + aeroDownforce)
            w.normalLoad = fzWheel

            totalVerticalForce += fzWheel
            torquePitch += -(cfg.mountZ - cgOffsetZ) * fzWheel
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
            val upShiftRpm = if (driftBlend > 0.25f) (upShiftRpmBase + 150f) else upShiftRpmBase
            val downShiftRpm = if (driftBlend > 0.25f) (downShiftRpmBase - 200f) else downShiftRpmBase
            if (roadRpm > upShiftRpm && gear < gearRatios.size) {
                gear++
                totalRatio = gearRatios[gear - 1] * finalDrive
            } else if (roadRpm < downShiftRpm && gear > 1) {
                gear--
                totalRatio = gearRatios[gear - 1] * finalDrive
            }

            val wheelRpm = abs(avgRearOmega) * totalRatio * 9.5493f
            val targetRpm = (wheelRpm + 350f * throttleInput).coerceIn(idleRpm, redlineRpm)
            engineRpm += (targetRpm - engineRpm) * min(1f, dt * 16f)

            wheelDriveTorque = if (throttleInput > 0.01f && !serviceBrakeActive) {
                val engTorque = profile.sampleEngineTorque(engineRpm)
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
                val driftDriveBoost = 1f + 0.16f * driftBlend * (1f - smoothstep(32.0f, 48.0f, absDriftDeg))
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

            val axleDriveShare = if (cfg.isSteerable) frontDriveSplit else (1f - frontDriveSplit)
            val tDrive = if (cfg.isDriven && axleDriveShare > 0.001f) wheelDriveTorque * axleDriveShare * 0.5f else 0f
            var tBrakeMag = 0f
            if (serviceBrakeActive) {
                if (cfg.isSteerable) {
                    val brkScale = if (trailBrakeDrift) 0.40f else 1.0f
                    val absCut = if (w.slipRatio < -0.18f && (trailBrakeDrift || abs(steerInput) > 0.10f)) 0.18f else 1.0f
                    tBrakeMag = brakeMaxTorque * cfg.brakeBias * brkScale * absCut
                } else {
                    tBrakeMag = brakeMaxTorque * cfg.brakeBias
                }
            }
            if (handbrakeBlend > 0.01f && cfg.hasHandbrake) {
                val hbTaper = 1f - 0.45f * smoothstep(32.0f, 56.0f, absDriftDeg)
                tBrakeMag += handling.handbrakeMaxTorque * handbrakeBlend * hbTaper
            }

            val tLsd = if (!cfg.isSteerable) {
                (prevOmegas[if (i == 2) 3 else 2] - prevOmegas[i]) * lsdLockFactor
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
            torqueYaw += (cfg.mountZ - cgOffsetZ) * fCarX - cfg.mountX * fCarZ
        }

        tireSlipAudio = maxSlipMetric

        // === 8. СТАБИЛИЗАЦИЯ РЫСКАНЬЯ, УДЕРЖАНИЕ УГЛА И ЗАЩИТА ОТ РАЗВОРОТА ===
        val driftSmooth = smoothstep(0f, 1f, driftBlend)

        // A) Управляемый занос и смена направления при нажатии DRIFT (или BRK+DRIFT) + руль
        if (hbActive && sp > 4.5f && abs(steerInput) > 0.12f) {
            val sameDirAsDrift = (driftSign != 0f) && (steerInput * driftSign > 0f)
            val initWindow = if (sameDirAsDrift) (1f - smoothstep(34.0f, 54.0f, absDriftDeg)) else 1.0f
            val trailBonus = if (trailBrakeDrift) 1.25f else 1.0f
            torqueYaw += steerInput * handbrakeBlend * speedFactor * initWindow * trailBonus * 2550f
        }

        // B) Поддержка управляемой дуги газом в рабочем диапазоне углов (6..34°); контрруление снимает эту тягу
        if (driftSmooth > 0.12f && sp > 4.5f && driftSign != 0f && throttleInput > 0.05f) {
            val sweetBand = smoothstep(4.5f, 12.0f, absDriftDeg) * (1f - smoothstep(24.0f, 34.0f, absDriftDeg))
            val csReduce = when {
                isCountersteering -> 0.05f
                isDeepening -> 1.15f
                else -> 1.0f
            }
            torqueYaw += driftSign * throttleInput * driftSmooth * sweetBand * csReduce * 2150f
        }

        // C) Мягкая защита от бесконтрольного спина ТОЛЬКО на экстремальных углах (>40°) и когда НЕ зажат ручник
        // (никогда не выпрямляет машину насильно, если игрок сам держит угол или меняет направление!)
        if (sp > 3.5f && driftSign != 0f && absDriftDeg > 40.0f && !hbActive) {
            val overFrac = smoothstep(40.0f, 62.0f, absDriftDeg)
            if (yawRate * driftSign > 0f) {
                torqueYaw -= yawRate * overFrac * 2600f
            }
            if (absDriftDeg > 48.0f && !isDeepening) {
                val extFrac = smoothstep(48.0f, 68.0f, absDriftDeg)
                torqueYaw -= driftSign * extFrac * 2200f
            }
        }

        // D) Демпфирование обратного хлыста у 0° ТОЛЬКО когда игрок отпустил руль (не мешает перекладке кнопками!)
        if (driftSmooth > 0.05f && absDriftDeg < 12.0f && vf > 4.0f && !hbActive && abs(steerInput) < 0.15f) {
            val whipZone = 1f - smoothstep(3.0f, 12.0f, absDriftDeg)
            torqueYaw -= yawRate * whipZone * 1400f
        }

        // E) Скоростное демпфирование рысканья и курсовая устойчивость на прямой (только при отпущенном руле и ручнике)
        val speedYawDamp = min(handling.maxSpeedYawDamping, sp * handling.speedYawDampingGain)
        val driftDampEff = if (hbActive && abs(steerInput) > 0.15f) 620f else handling.driftYawDamping
        val yawDamp = handling.gripYawDamping +
            (driftDampEff - handling.gripYawDamping) * driftSmooth +
            speedYawDamp
        torqueYaw -= yawRate * yawDamp

        if (abs(steerInput) < 0.04f && absDriftDeg < 3.5f && sp > 8.0f && driftSmooth < 0.08f && !hbActive) {
            torqueYaw -= yawRate * handling.straightCenterYawDamp
        }

        // === 9. АЭРОДИНАМИКА, ПЕРЕНОС ВЕСА И ИНТЕГРИРОВАНИЕ 6-DOF ===
        sumForceCarZ += -dragCoeff * vf * abs(vf) - rollingResistance * vf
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
        cpZ: Float,
        dt: Float = 1f / 240f
    ) {
        x -= outwardNx * penetration
        z -= outwardNz * penetration

        val rx = cpX - x
        val rz = cpZ - z
        // Точная кинематика в правой СК (+Z вперёд, +Y вверх, +X влево, +yaw влево):
        // v_pt = (vx + yawRate * rz, vz - yawRate * rx)
        val vPtX = vx + yawRate * rz
        val vPtZ = vz - yawRate * rx
        val vn = vPtX * outwardNx + vPtZ * outwardNz

        val tx = -outwardNz
        val tz = outwardNx
        val vtSigned = vPtX * tx + vPtZ * tz
        val vt = abs(vtSigned)

        if (vn > 0f) {
            // При лёгком касании борта (wall-tap) почти без отскока; при сильном лобовом ударе — естественный отбой
            val restitution = if (vn < 3.0f) 0.04f else min(0.18f, 0.04f + (vn - 3.0f) * 0.015f)
            val rCrossN = rx * outwardNz - rz * outwardNx
            val invEffMass = (1f / mass) + (rCrossN * rCrossN) / inertiaYaw
            val jNormal = ((1f + restitution) * vn) / max(invEffMass, 1e-5f)

            vx -= outwardNx * (jNormal / mass)
            vz -= outwardNz * (jNormal / mass)

            // Исправленный знак момента импульса (плавно отводит бампер от борта, а не втягивает машину в стену!)
            val yawImp = ((rCrossN * jNormal) / inertiaYaw) * 0.55f
            yawRate += yawImp.coerceIn(-1.8f, 1.8f)

            // Честное кулоновское трение строго вдоль борта (пропорционально силе удара jNormal, НЕ гасит скорость в ноль!)
            if (vt > 0.05f) {
                val muWall = 0.16f
                val jTang = min(muWall * jNormal, mass * vt * 0.15f)
                val sVt = if (vtSigned >= 0f) 1f else -1f
                vx -= tx * sVt * (jTang / mass)
                vz -= tz * sVt * (jTang / mass)
            }
        }

        // Непрерывное мягкое скольжение вдоль отбойника с учётом dt (при 240 Гц не убивает скорость и дрифт!)
        if (vt > 0.10f) {
            val vNorm = vx * outwardNx + vz * outwardNz
            val vTang = (vx * tx + vz * tz) * max(0f, 1f - dt * 0.55f)
            vx = outwardNx * vNorm + tx * vTang
            vz = outwardNz * vNorm + tz * vTang
        }
        yawRate *= max(0f, 1f - dt * 2.2f)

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
