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

enum class EngineTorqueMode {
    SKYLINE_RB26,
    SUPRA_2JZ_GTE,
    CHALLENGER_HEMI_V8
}

/**
 * Централизованные настраиваемые параметры рулевого управления, ручного тормоза и баланса дрифта.
 * Позволяют точно корректировать поведение каждого автомобиля без переписывания физической модели.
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
    var steerLockDeg: Float = 52.0f,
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
    var driftFinalRecLowRate: Float = 1.45f,
    var driftFinalRecHighRate: Float = 0.90f,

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
    var rearOverAngleCatch: Float = 0.14f,
    var rearCatchStartDeg: Float = 40.0f,
    var rearCatchEndDeg: Float = 56.0f,

    // --- Стабилизация и демпфирование рысканья ---
    var gripYawDamping: Float = 340.0f,
    var driftYawDamping: Float = 1020.0f,
    var handbrakeYawDamping: Float = 620.0f,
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
        steerLockDeg = src.steerLockDeg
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
        driftFinalRecLowRate = src.driftFinalRecLowRate
        driftFinalRecHighRate = src.driftFinalRecHighRate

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
        rearOverAngleCatch = src.rearOverAngleCatch
        rearCatchStartDeg = src.rearCatchStartDeg
        rearCatchEndDeg = src.rearCatchEndDeg

        gripYawDamping = src.gripYawDamping
        driftYawDamping = src.driftYawDamping
        handbrakeYawDamping = src.handbrakeYawDamping
        speedYawDampingGain = src.speedYawDampingGain
        maxSpeedYawDamping = src.maxSpeedYawDamping
        countersteerExtraYawDamp = src.countersteerExtraYawDamp
        straightCenterYawDamp = src.straightCenterYawDamp
    }
}

/**
 * Индивидуальный физический профиль автомобиля для общей 6-DOF системы VehiclePhysics.
 * Разделяет паспортные/подтверждённые параметры шасси и трансмиссии и расчётные настройки динамики.
 */
data class VehiclePhysicsProfile(
    val id: CarId,
    // Масса, геометрия ЦТ и моменты инерции
    val mass: Float,
    val cgHeight: Float,
    val cgLocalZ: Float, // продольное смещение ЦТ (+Z вперёд для развесовки 53/47)
    val wheelbaseM: Float,
    val inertiaPitch: Float,
    val inertiaYaw: Float,
    val inertiaRoll: Float,
    val wheelInertia: Float,

    // Подвеска и тормоза (передняя и задняя оси)
    val maxTravel: Float,
    val frontSpringStiffness: Float,
    val rearSpringStiffness: Float,
    val frontDamperCompression: Float,
    val frontDamperRebound: Float,
    val rearDamperCompression: Float,
    val rearDamperRebound: Float,
    val frontAntiRoll: Float,
    val rearAntiRoll: Float,
    val frontBrakeBias: Float,
    val maxBrakeTorque: Float,

    // КПП и главная пара (6-ступенчатая МКПП)
    val gearRatios: FloatArray,
    val reverseGearRatio: Float,
    val finalDrive: Float,
    val drivetrainEfficiency: Float,
    val idleRpm: Float,
    val maxRpm: Float,
    val redlineRpm: Float,
    val upShiftRpm: Float,
    val upShiftDriftRpm: Float,
    val downShiftRpm: Float,
    val downShiftDriftRpm: Float,
    val rpmResponseRate: Float,
    val engineBrakeBase: Float,

    // Двигатель и турбонаддув
    val engineTorqueMode: EngineTorqueMode,
    val naBaseTorqueMin: Float,
    val naBaseTorqueSpan: Float,
    val boostPeakTorque: Float,
    val turboSpoolLowRate: Float,
    val turboSpoolHighRate: Float,
    val turboDecayRate: Float,

    // Задний дифференциал (LSD / Torsen) и контроль тяги
    val torsenTorqueBias: Float,     // 0 = симметричный 50/50, >0 = Torsen перенос тяги на нагруженное колесо
    val lsdLockUnderPower: Float,    // блокировка по разности угловых скоростей под газом
    val lsdLockCoast: Float,         // блокировка под сброс газа
    val tcsSlipBase: Float,
    val tcsMaxCut: Float,
    val driftDriveBoost: Float,

    // Управляемость в дрифте и анти-спин огибающая
    val handbrakeYawTorque: Float,
    val driftGasYawTorque: Float,
    val sweetEndStartDeg: Float,
    val sweetEndFullDeg: Float,
    val spinProtStartDeg: Float,
    val spinProtFullDeg: Float,
    val spinProtYawDamp: Float,
    val spinProtRestoreDeg: Float,
    val spinProtRestoreTorque: Float,
    val whipDampTorque: Float,

    // Аэродинамика и сопротивление качению
    val aeroDragCoeff: Float,
    val rollingDragCoeff: Float,

    // Индивидуальные настройки руля, шин и демпфирования
    val handling: HandlingConfig,
    // Опциональные индивидуальные параметры про-дрифта (по умолчанию = эталон R34/Supra без изменений!)
    val throttleDriftTrigger: Float = 0f,
    val steerCenterSoftness: Float = 0.30f
)

object VehiclePhysicsProfiles {
    /**
     * Nissan Skyline GT-R R34 V-Spec II — эталонный профиль v2.0/v2.5 без малейших изменений!
     */
    val SKYLINE_R34 = VehiclePhysicsProfile(
        id = CarId.SKYLINE_R34,
        mass = 1480f,
        cgHeight = 0.44f,
        cgLocalZ = 0f,
        wheelbaseM = 2.675f,
        inertiaPitch = 2280f,
        inertiaYaw = 2320f,
        inertiaRoll = 590f,
        wheelInertia = 1.48f,
        maxTravel = 0.16f,
        frontSpringStiffness = 43000f,
        rearSpringStiffness = 38500f,
        frontDamperCompression = 4300f,
        frontDamperRebound = 5000f,
        rearDamperCompression = 4300f,
        rearDamperRebound = 5000f,
        frontAntiRoll = 18000f,
        rearAntiRoll = 16800f,
        frontBrakeBias = 0.66f,
        maxBrakeTorque = 5400f,
        gearRatios = floatArrayOf(3.30f, 2.08f, 1.48f, 1.14f, 0.90f, 0.72f),
        reverseGearRatio = 3.18f,
        finalDrive = 3.70f,
        drivetrainEfficiency = 0.88f,
        idleRpm = 950f,
        maxRpm = 7800f,
        redlineRpm = 7750f,
        upShiftRpm = 7000f,
        upShiftDriftRpm = 7150f,
        downShiftRpm = 2900f,
        downShiftDriftRpm = 2700f,
        rpmResponseRate = 16f,
        engineBrakeBase = 45f,
        engineTorqueMode = EngineTorqueMode.SKYLINE_RB26,
        naBaseTorqueMin = 0f,
        naBaseTorqueSpan = 0f,
        boostPeakTorque = 0f,
        turboSpoolLowRate = 0f,
        turboSpoolHighRate = 0f,
        turboDecayRate = 0f,
        torsenTorqueBias = 0f,
        lsdLockUnderPower = 210f,
        lsdLockCoast = 210f,
        tcsSlipBase = 0.12f,
        tcsMaxCut = 0.82f,
        driftDriveBoost = 0.16f,
        handbrakeYawTorque = 2550f,
        driftGasYawTorque = 2150f,
        sweetEndStartDeg = 24.0f,
        sweetEndFullDeg = 34.0f,
        spinProtStartDeg = 40.0f,
        spinProtFullDeg = 62.0f,
        spinProtYawDamp = 2600f,
        spinProtRestoreDeg = 48.0f,
        spinProtRestoreTorque = 2200f,
        whipDampTorque = 1400f,
        aeroDragCoeff = 0.34f,
        rollingDragCoeff = 14.0f,
        handling = HandlingConfig()
    )

    /**
     * Toyota Supra MK4 A80 RZ (JZA80, 1997+ VVT-i 2JZ-GTE, 6MT Getrag V160, RWD + Torsen LSD).
     * Подтверждённые заводские параметры:
     * - Переднемоторная компоновка FR, задний привод, штатный дифференциал Torsen LSD
     * - Колёсная база: 2550 мм (2.550 м)
     * - Снаряжённая масса JDM RZ 6MT: 1510 кг, развесовка 53% перед / 47% зад
     * - КПП Getrag V160 6MT: 3.827 / 2.360 / 1.685 / 1.312 / 1.000 / 0.793, R: 3.280, главная пара JDM RZ: 3.266
     * - 2JZ-GTE 3.0L последовательный твин-турбо (красная зона ~6800-7050 об/мин), Cd = 0.32
     * Расчётные/настроенные параметры:
     * - Высота ЦТ 0.415 м (ниже R34), моменты инерции 2240/2180/560, пружины 46400/41150 (точно под баланс 53/47)
     * - Кривая момента 2JZ-GTE под масштаб трассы Shutoku (атмо-база 225..280 Н·м + последовательный наддув до +345 Н·м)
     * - Прогрессивная характеристика шин и мягкий выход из дрифта без snap-grip и бесконтрольного спина
     */
    val TOYOTA_SUPRA_MK4_RZ = VehiclePhysicsProfile(
        id = CarId.TOYOTA_SUPRA,
        mass = 1510f,
        cgHeight = 0.415f,
        cgLocalZ = 0.0765f, // 53% перед / 47% зад на базе 2.55 м
        wheelbaseM = 2.550f,
        inertiaPitch = 2240f,
        inertiaYaw = 2180f,
        inertiaRoll = 560f,
        wheelInertia = 1.52f,
        maxTravel = 0.155f,
        frontSpringStiffness = 46400f,
        rearSpringStiffness = 41150f, // 46400 / 41150 = 1.1276 == 53/47 -> идеально ровная посадка
        frontDamperCompression = 4600f,
        frontDamperRebound = 5300f,
        rearDamperCompression = 4250f,
        rearDamperRebound = 4950f,
        frontAntiRoll = 19600f,
        rearAntiRoll = 15400f,
        frontBrakeBias = 0.68f,
        maxBrakeTorque = 5750f,
        gearRatios = floatArrayOf(3.827f, 2.360f, 1.685f, 1.312f, 1.000f, 0.793f),
        reverseGearRatio = 3.280f,
        finalDrive = 3.266f,
        drivetrainEfficiency = 0.88f,
        idleRpm = 850f,
        maxRpm = 7200f,
        redlineRpm = 7050f,
        upShiftRpm = 6400f,
        upShiftDriftRpm = 6550f,
        downShiftRpm = 2450f,
        downShiftDriftRpm = 2350f,
        rpmResponseRate = 14.5f,
        engineBrakeBase = 52f,
        engineTorqueMode = EngineTorqueMode.SUPRA_2JZ_GTE,
        naBaseTorqueMin = 225f,
        naBaseTorqueSpan = 55f,
        boostPeakTorque = 345f,
        turboSpoolLowRate = 3.4f,
        turboSpoolHighRate = 7.2f,
        turboDecayRate = 8.0f,
        torsenTorqueBias = 0.65f,
        lsdLockUnderPower = 265f,
        lsdLockCoast = 140f,
        tcsSlipBase = 0.13f,
        tcsMaxCut = 0.80f,
        driftDriveBoost = 0.20f,
        handbrakeYawTorque = 2500f,
        driftGasYawTorque = 2320f,
        sweetEndStartDeg = 25.0f,
        sweetEndFullDeg = 36.0f,
        spinProtStartDeg = 35.0f,
        spinProtFullDeg = 54.0f,
        spinProtYawDamp = 3400f,
        spinProtRestoreDeg = 43.0f,
        spinProtRestoreTorque = 2850f,
        whipDampTorque = 1650f,
        aeroDragCoeff = 0.32f,
        rollingDragCoeff = 13.5f,
        handling = HandlingConfig(
            maxSteerLowSpeedDeg = 39.5f,
            steerSpeedLinear = 0.104f,
            steerSpeedQuad = 0.00140f,
            minSteerHighSpeedDeg = 4.4f,
            steerTurnRateLow = 11.6f,
            steerTurnRateHigh = 7.8f,
            steerReturnRateLow = 12.0f,
            steerReturnRateHigh = 9.8f,
            driftTurnInBonusDeg = 6.8f,
            driftCountersteerMaxDeg = 52.0f,
            driftCountersteerMarginDeg = 9.5f,
            steerLockDeg = 54.0f,
            casterSelfAlignGain = 0.76f,
            casterOverAngleBonus = 0.28f,
            casterMaxDeg = 45.0f,

            throttleEngageRate = 8.2f,
            throttleReleaseRate = 4.8f,
            handbrakeMaxTorque = 2250f,
            handbrakeEngageRate = 4.6f,
            handbrakeReleaseRate = 5.6f,
            handbrakeMinSpeed = 4.0f,
            driftEnterRate = 2.10f,
            driftSustainRate = 3.15f,
            driftRecoverySlowRate = 0.64f,
            driftRecoveryFastRate = 1.38f,
            driftSustainMinAngleDeg = 5.0f,
            driftGraceDuration = 0.62f,
            driftFinalRecLowRate = 1.25f,
            driftFinalRecHighRate = 0.78f,

            frontMuLong = 1.30f,
            frontMuLat = 1.24f,
            frontBLat = 8.6f,
            frontDriftMuBonus = 0.09f,

            rearMuLong = 1.32f,
            rearMuLat = 1.52f,
            rearBLat = 9.3f,
            rearHandbrakeMuLongDrop = 0.17f,
            rearHandbrakeMuLatDrop = 0.37f,
            rearDriftMuLatDrop = 0.38f,
            rearMinMuLat = 0.94f,
            rearDriftBLatDrop = 3.1f,
            rearOverAngleCatch = 0.20f,
            rearCatchStartDeg = 35.0f,
            rearCatchEndDeg = 50.0f,

            gripYawDamping = 370f,
            driftYawDamping = 990f,
            handbrakeYawDamping = 620f,
            speedYawDampingGain = 9.2f,
            maxSpeedYawDamping = 420f,
            countersteerExtraYawDamp = 45f,
            straightCenterYawDamp = 540f
        )
    )

    /**
     * Сбалансированный индивидуальный профиль Dodge Challenger LB★PERFORMANCE (6.2L HEMI V8 Supercharged):
     * - В обычной езде стабильный держак без самопроизвольных срывов (чёткий руль, нормальный грип на прямой и в дугах)
     * - В заносе (после инициации) дольше и глубже удерживает угол благодаря 2-way LSD, расширенному контррулению до 58°
     *   и плавному выходу из скольжения (без резкого схватывания и без бесконтрольного спина)
     */
    val DODGE_CHALLENGER_LB = VehiclePhysicsProfile(
        id = CarId.DODGE_CHALLENGER,
        mass = 1680f,
        cgHeight = 0.425f,
        cgLocalZ = 0.103f, // 53.5% перед / 46.5% зад на базе 2.941 м
        wheelbaseM = 2.941f,
        inertiaPitch = 2640f,
        inertiaYaw = 2560f,
        inertiaRoll = 610f,
        wheelInertia = 1.56f,
        maxTravel = 0.155f,
        frontSpringStiffness = 56500f,
        rearSpringStiffness = 49200f, // 56500 / 49200 = 1.148 == 53.5/46.5 -> ровная посадка 75.0 мм
        frontDamperCompression = 5500f,
        frontDamperRebound = 6400f,
        rearDamperCompression = 4850f,
        rearDamperRebound = 5650f,
        frontAntiRoll = 25200f,
        rearAntiRoll = 16800f,
        frontBrakeBias = 0.70f,
        maxBrakeTorque = 6650f,
        gearRatios = floatArrayOf(3.480f, 2.240f, 1.640f, 1.280f, 1.000f, 0.790f),
        reverseGearRatio = 3.220f,
        finalDrive = 3.270f,
        drivetrainEfficiency = 0.88f,
        idleRpm = 740f,
        maxRpm = 6800f,
        redlineRpm = 6650f,
        upShiftRpm = 6050f,
        upShiftDriftRpm = 6350f,
        downShiftRpm = 2300f,
        downShiftDriftRpm = 2150f,
        rpmResponseRate = 16.0f,
        engineBrakeBase = 66f,
        engineTorqueMode = EngineTorqueMode.CHALLENGER_HEMI_V8,
        naBaseTorqueMin = 445f,
        naBaseTorqueSpan = 145f,
        boostPeakTorque = 275f,
        turboSpoolLowRate = 14.5f,
        turboSpoolHighRate = 19.0f,
        turboDecayRate = 13.0f,
        torsenTorqueBias = 0.38f, // Спортивный 2-way LSD: ровная предсказуемая тяга на оба задних колеса в длинных дугах
        lsdLockUnderPower = 385f,
        lsdLockCoast = 240f,
        tcsSlipBase = 0.13f,      // В грипе держит машину ровно; при переходе в дрифт (driftBlend >= 0.35) полностью отключается
        tcsMaxCut = 0.76f,
        driftDriveBoost = 0.24f,
        handbrakeYawTorque = 3050f,
        driftGasYawTorque = 2750f,
        sweetEndStartDeg = 28.0f,
        sweetEndFullDeg = 41.0f,
        spinProtStartDeg = 42.0f,
        spinProtFullDeg = 60.0f,
        spinProtYawDamp = 3950f,
        spinProtRestoreDeg = 50.0f,
        spinProtRestoreTorque = 3350f,
        whipDampTorque = 1950f,
        aeroDragCoeff = 0.35f,
        rollingDragCoeff = 14.5f,
        handling = HandlingConfig(
            maxSteerLowSpeedDeg = 40.5f,
            steerSpeedLinear = 0.100f,
            steerSpeedQuad = 0.00134f,
            minSteerHighSpeedDeg = 4.4f,
            steerTurnRateLow = 11.4f,
            steerTurnRateHigh = 7.8f,
            steerReturnRateLow = 12.6f,
            steerReturnRateHigh = 10.2f,
            driftTurnInBonusDeg = 8.0f,
            driftCountersteerMaxDeg = 58.0f,
            driftCountersteerMarginDeg = 11.5f,
            steerLockDeg = 60.0f,
            casterSelfAlignGain = 0.84f,
            casterOverAngleBonus = 0.28f,
            casterMaxDeg = 49.0f,

            throttleEngageRate = 10.5f,
            throttleReleaseRate = 5.4f,
            handbrakeMaxTorque = 2780f,
            handbrakeEngageRate = 5.2f,
            handbrakeReleaseRate = 6.0f,
            handbrakeMinSpeed = 3.8f,
            driftEnterRate = 2.35f,
            driftSustainRate = 3.35f,
            driftRecoverySlowRate = 0.42f,
            driftRecoveryFastRate = 1.05f,
            driftSustainMinAngleDeg = 4.6f,
            driftGraceDuration = 0.85f,
            driftFinalRecLowRate = 1.05f,
            driftFinalRecHighRate = 0.64f,

            frontMuLong = 1.32f,
            frontMuLat = 1.28f,
            frontBLat = 8.8f,
            frontDriftMuBonus = 0.11f,

            rearMuLong = 1.32f,
            rearMuLat = 1.48f,
            rearBLat = 9.0f,
            rearHandbrakeMuLongDrop = 0.20f,
            rearHandbrakeMuLatDrop = 0.38f,
            rearDriftMuLatDrop = 0.39f,
            rearMinMuLat = 0.90f,
            rearDriftBLatDrop = 3.2f,
            rearOverAngleCatch = 0.22f,
            rearCatchStartDeg = 40.0f,
            rearCatchEndDeg = 56.0f,

            gripYawDamping = 445f,
            driftYawDamping = 1120f,
            handbrakeYawDamping = 700f,
            speedYawDampingGain = 10.0f,
            maxSpeedYawDamping = 480f,
            countersteerExtraYawDamp = 54f,
            straightCenterYawDamp = 650f
        ),
        throttleDriftTrigger = 0f,
        steerCenterSoftness = 0.36f
    )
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
    val isDriven: Boolean,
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
            // Мягкий прогрессивный подхват задней шины на глубоком угле при отпущенном ручнике
            val overAngleCatch = handling.rearOverAngleCatch *
                smoothstep(handling.rearCatchStartDeg, handling.rearCatchEndDeg, absSaDeg) * (1f - hb)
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
 * Общая 6-DOF физика автомобилей Shutoku Drift с индивидуальными профилями (VehiclePhysicsProfile):
 * - 4 независимые стойки подвески (пружина, раздельные демпферы сжатия/отбоя, стабилизаторы)
 * - Реальный перенос веса с учётом высоты и продольного положения центра тяжести (развесовки)
 * - Индивидуальная кривая крутящего момента, 6-ступенчатая КПП, отклик турбонаддува и задний LSD/Torsen
 * - Автомат состояний тормоз / пауза на остановке / плавный задний ход
 * - Скоростное нелинейное рулевое управление, плавное дозирование газа и естественный возврат кастера
 * - Предсказуемая инициация дрифта, стабильное удержание, плавные перекладки и анти-спин защита
 */
class VehiclePhysics(
    val handling: HandlingConfig = HandlingConfig(),
    private val tireModel: TireModel = PacejkaTireModel(handling)
) {
    private var activeProfile: VehiclePhysicsProfile = VehiclePhysicsProfiles.SKYLINE_R34

    private var tunePowerScale = 1f
    private var tuneLsdScale = 1f
    private var tuneSpinShiftDeg = 0f

    private var mass = 1480f
    private val gravity = 9.81f
    private var cgHeight = 0.44f
    private var cgLocalZ = 0f
    private var inertiaPitch = 2280f
    private var inertiaYaw = 2320f
    private var inertiaRoll = 590f
    private var wheelInertia = 1.48f

    private var gearRatios = floatArrayOf(3.30f, 2.08f, 1.48f, 1.14f, 0.90f, 0.72f)
    private var reverseGearRatio = 3.18f
    private var finalDrive = 3.70f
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

    // Состояние трансмиссии, заднего хода, турбонаддува и дрифт-режима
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
    var turboBoost: Float = 0f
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

    // 8 контрольных точек 3D-коллайдера днища и бамперов активного автомобиля
    private var underbodyLocalX = floatArrayOf( 0.92f, -0.92f,  0.84f, -0.84f,  0.84f, -0.84f,  0.92f, -0.92f)
    private var underbodyLocalY = floatArrayOf( 0.165f, 0.165f, 0.155f, 0.155f, 0.155f, 0.155f, 0.175f, 0.175f)
    private var underbodyLocalZ = floatArrayOf( 2.42f,  2.42f,  1.34f,  1.34f, -1.34f, -1.34f, -2.30f, -2.30f)

    fun applyProfile(profile: VehiclePhysicsProfile) {
        activeProfile = profile
        mass = profile.mass
        cgHeight = profile.cgHeight
        cgLocalZ = profile.cgLocalZ
        inertiaPitch = profile.inertiaPitch
        inertiaYaw = profile.inertiaYaw
        inertiaRoll = profile.inertiaRoll
        wheelInertia = profile.wheelInertia
        gearRatios = profile.gearRatios.copyOf()
        reverseGearRatio = profile.reverseGearRatio
        finalDrive = profile.finalDrive
        handling.copyFrom(profile.handling)

        for (w in wheels) w.config.maxTravel = profile.maxTravel
        applyTechTuning(1f, 1f, 0f, 1f, 0f)
        turboBoost = 0f
        engineRpm = profile.idleRpm
    }

    // Всегда пересчитываем от исходного профиля, включая повторный выбор пресета.
    fun applyTechTuning(
        powerScale: Float, stiffnessScale: Float, extraSteerDeg: Float,
        lsdScale: Float, frontBrakeBiasOverride: Float
    ) {
        val p = activeProfile
        tunePowerScale = powerScale.coerceIn(0.80f, 1.35f)
        tuneLsdScale = lsdScale.coerceIn(0.60f, 1.60f)
        val stiffness = stiffnessScale.coerceIn(0.75f, 1.40f)
        val damping = sqrt(stiffness)
        val extra = extraSteerDeg.coerceIn(0f, 14f)
        val bias = if (frontBrakeBiasOverride <= 0f) p.frontBrakeBias
            else frontBrakeBiasOverride.coerceIn(0.55f, 0.78f)

        val base = p.handling
        handling.steerLockDeg = (base.steerLockDeg + extra).coerceAtMost(68f)
        handling.driftCountersteerMaxDeg = (base.driftCountersteerMaxDeg + extra).coerceAtMost(66f)
        handling.maxSteerLowSpeedDeg = (base.maxSteerLowSpeedDeg + extra * 0.35f).coerceAtMost(48f)
        tuneSpinShiftDeg = extra * 0.45f

        for (w in wheels) {
            val cfg = w.config
            val front = cfg.isSteerable
            cfg.springStiffness = (if (front) p.frontSpringStiffness else p.rearSpringStiffness) * stiffness
            cfg.antiRollStiffness = (if (front) p.frontAntiRoll else p.rearAntiRoll) * stiffness
            cfg.damperCompression = (if (front) p.frontDamperCompression else p.rearDamperCompression) * damping
            cfg.damperRebound = (if (front) p.frontDamperRebound else p.rearDamperRebound) * damping
            cfg.brakeBias = if (front) bias else 1f - bias
        }
        staticCompression = computeStaticCompression()
        if (vx * vx + vy * vy + vz * vz < 0.0001f) resetSpringLoads()
    }

    fun applyUnderbodyBounds(lx: FloatArray, ly: FloatArray, lz: FloatArray) {
        if (lx.size == 8 && ly.size == 8 && lz.size == 8) {
            underbodyLocalX = lx.copyOf()
            underbodyLocalY = ly.copyOf()
            underbodyLocalZ = lz.copyOf()
        }
    }

    private val newComps = FloatArray(4)
    private val wheelGroundY = FloatArray(4)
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
        resetSpringLoads()
    }

    private fun resetSpringLoads() {
        for (w in wheels) {
            w.compression = staticCompression
            w.compressionVel = 0f
            w.suspensionOffsetY = 0f
            w.normalLoad = w.config.springStiffness * staticCompression
        }
    }

    fun resetAt(startX: Float, startZ: Float, startYaw: Float, startY: Float = 0f, startPitch: Float = 0f) {
        x = startX
        y = startY
        z = startZ
        vx = 0f
        vy = 0f
        vz = 0f
        yaw = startYaw
        pitch = startPitch
        roll = 0f
        yawRate = 0f
        pitchRate = 0f
        rollRate = 0f

        driveMode = DriveMode.FORWARD
        reverseHoldTimer = 0f
        reverseThrottle = 0f
        isBraking = false
        isReversing = false

        driftBlend = 0f
        handbrakeBlend = 0f
        turboBoost = 0f
        throttleInput = 0f
        driftGraceTimer = 0f

        steerInput = 0f
        engineRpm = activeProfile.idleRpm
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
            w.normalLoad = w.config.springStiffness * staticCompression
            w.steerAngle = 0f
            w.angularVelocity = 0f
            w.spinAngle = 0f
            w.slipRatio = 0f
            w.slipAngle = 0f
            w.forceLongitudinal = 0f
            w.forceLateral = 0f
            w.grounded = true
        }
    }

    private fun computeEngineTorque(rpm: Float, throttle: Float, dt: Float): Float =
        baseEngineTorque(rpm, throttle, dt) * tunePowerScale

    private fun baseEngineTorque(rpm: Float, throttle: Float, dt: Float): Float {
        val p = activeProfile
        if (p.engineTorqueMode == EngineTorqueMode.SKYLINE_RB26) {
            // Оригинальная кривая Skyline GT-R R34 (v2.0/v2.5 без изменений)
            if (rpm >= p.redlineRpm) return 0f
            val rpmNorm = ((rpm - 1000f) / 6600f).coerceIn(0f, 1f)
            return 375f + 225f * sin(rpmNorm * PI.toFloat() * 0.85f)
        }
        if (p.engineTorqueMode == EngineTorqueMode.CHALLENGER_HEMI_V8) {
            // 6.2L HEMI V8 Supercharged: мгновенный наддув механического нагнетателя прямо с холостых (0% турболага)
            if (rpm >= p.redlineRpm) {
                turboBoost = max(0f, turboBoost - dt * 8.0f)
                return 0f
            }
            val rpmNorm = ((rpm - p.idleRpm) / (p.redlineRpm - p.idleRpm)).coerceIn(0f, 1f)
            val scTarget = (throttle * (0.38f + 0.62f * smoothstep(1100f, 4400f, rpm))).coerceIn(0f, 1f)
            val scRate = if (scTarget > turboBoost) p.turboSpoolHighRate else p.turboDecayRate
            turboBoost += (scTarget - turboBoost) * min(1f, dt * scRate)
            val v8Base = p.naBaseTorqueMin + p.naBaseTorqueSpan * sin((0.18f + rpmNorm * 0.78f) * PI.toFloat())
            val scTorque = p.boostPeakTorque * turboBoost * (0.85f + 0.15f * smoothstep(1600f, 4200f, rpm))
            return v8Base + scTorque
        }

        // Индивидуальная кривая 2JZ-GTE (последовательный твин-турбо Supra MK4 RZ):
        // 1) Первая турбина раздувается рано (1600..3400 об/мин), формируя плотную полку момента в середине
        // 2) Короткий переход на последовательную схему около 4050 об/мин
        // 3) Вторая турбина подключается на 4200..4900 об/мин и держит тягу до отсечки 7050 об/мин
        if (rpm >= p.redlineRpm) {
            turboBoost = max(0f, turboBoost - dt * 5.0f)
            return 0f
        }
        val primary = smoothstep(1600f, 3400f, rpm)
        val secondary = smoothstep(4200f, 4900f, rpm)
        val dipArg = (rpm - 4050f) / 260f
        val seqDip = 1f - 0.045f * exp(-dipArg * dipArg)
        val boostTarget = throttle * (primary * 0.86f + secondary * 0.14f).coerceIn(0f, 1f) * seqDip

        if (boostTarget > turboBoost) {
            val spoolRate = p.turboSpoolLowRate +
                (p.turboSpoolHighRate - p.turboSpoolLowRate) * smoothstep(2000f, 5200f, rpm)
            turboBoost += (boostTarget - turboBoost) * min(1f, dt * spoolRate)
        } else {
            turboBoost += (boostTarget - turboBoost) * min(1f, dt * p.turboDecayRate)
        }

        val rpmNorm = ((rpm - 900f) / (p.redlineRpm - 900f)).coerceIn(0f, 1f)
        val baseTorque = p.naBaseTorqueMin + p.naBaseTorqueSpan * sin(rpmNorm * PI.toFloat() * 0.88f)
        val midPlateau = smoothstep(1800f, 3300f, rpm) * (1f - 0.14f * smoothstep(5800f, p.redlineRpm, rpm))
        val boostTorque = p.boostPeakTorque * midPlateau * turboBoost * seqDip
        return baseTorque + boostTorque
    }

    fun step(
        dt: Float,
        gas: Boolean,
        brake: Boolean,
        drift: Boolean,
        left: Boolean,
        right: Boolean,
        surfaceHeightAt: (Float, Float) -> Float = { _, _ -> 0f }
    ) {
        val safeDt = dt.coerceIn(0.0005f, 0.03f)
        val subSteps = 2
        val h = safeDt / subSteps
        for (s in 0 until subSteps) {
            substep(h, gas, brake, drift, left, right, surfaceHeightAt)
        }
    }

    private fun substep(
        dt: Float,
        gas: Boolean,
        brake: Boolean,
        drift: Boolean,
        left: Boolean,
        right: Boolean,
        surfaceHeightAt: (Float, Float) -> Float
    ) {
        val p = activeProfile
        val fx = sin(yaw)
        val fz = cos(yaw)
        val lx = fz
        val lz = -fx

        val vf = vx * fx + vz * fz
        val vl = vx * lx + vz * lz
        val sp = hypot(vx, vz)
        forwardSpeed = vf
        lateralSpeed = vl

        val driftDeg = if (sp > 2.2f && vf > -1.5f) {
            Math.toDegrees(atan2(vl.toDouble(), max(vf, 0.25f).toDouble())).toFloat()
        } else 0f
        val absDriftDeg = abs(driftDeg)
        val driftSign = if (abs(vl) > 0.35f) sign(-vl) else 0f

        // === 1. АВТОМАТ СОСТОЯНИЙ: ТОРМОЗ / ПАУЗА НА ОСТАНОВКЕ / ПЛАВНЫЙ ЗАДНИЙ ХОД ===
        if (gas && brake) {
            reverseHoldTimer = 0f
            reverseThrottle = 0f
            driveMode = DriveMode.BRAKING
        } else {
            when (driveMode) {
                DriveMode.FORWARD -> {
                    reverseHoldTimer = 0f
                    reverseThrottle = 0f
                    if (brake && !gas && !drift) {
                        if (vf > 0.25f) {
                            driveMode = DriveMode.BRAKING
                        } else if (sp < 0.35f) {
                            driveMode = DriveMode.REVERSE_HOLD
                        }
                    } else if (brake && !gas && drift && vf > 0.25f) {
                        driveMode = DriveMode.BRAKING
                    }
                }
                DriveMode.BRAKING -> {
                    reverseThrottle = 0f
                    if (gas) {
                        driveMode = DriveMode.FORWARD
                    } else if (!brake) {
                        driveMode = if (vf < -0.25f) DriveMode.REVERSE else DriveMode.FORWARD
                    } else if (vf <= 0.20f && sp < 0.35f) {
                        if (!drift) {
                            driveMode = DriveMode.REVERSE_HOLD
                            reverseHoldTimer = 0f
                        }
                    }
                }
                DriveMode.REVERSE_HOLD -> {
                    reverseThrottle = 0f
                    if (gas || !brake || drift) {
                        reverseHoldTimer = 0f
                        driveMode = DriveMode.FORWARD
                    } else if (vf > 0.35f) {
                        reverseHoldTimer = 0f
                        driveMode = DriveMode.BRAKING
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
        val centerSoft = p.steerCenterSoftness
        val shapedSteer = sign(steerInput) * ((1f - centerSoft) * steerAbs + centerSoft * steerAbs * steerAbs)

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

        val rearWheelSpin = max(wheels[WheelId.RL.index].slipRatio, wheels[WheelId.RR.index].slipRatio)
        val gasDriftInit = p.throttleDriftTrigger > 0.01f &&
            !hbActive &&
            !serviceBrakeActive &&
            !reversingActive &&
            throttleInput > 0.42f &&
            sp > 5.0f &&
            ((abs(steerInput) > 0.16f && (rearWheelSpin > 0.09f || absDriftDeg > 3.8f)) ||
                (absDriftDeg > 7.5f && throttleInput > 0.50f))

        if (hbActive && sp > handling.handbrakeMinSpeed) {
            val entryTarget = min(1f, handbrakeBlend * speedFactor * (0.40f + 0.60f * steerOrSlide))
            driftBlend += (max(driftBlend, entryTarget) - driftBlend) * min(1f, dt * 5.5f)
            driftBlend = min(1f, driftBlend + dt * handling.driftEnterRate * speedFactor * (0.35f + 0.65f * steerOrSlide))
            driftGraceTimer = handling.driftGraceDuration
        } else if (gasDriftInit) {
            // Профессиональная инициация и подхват дрифта прямо газом (активно только для Drift Spec профилей!)
            val spinDemand = smoothstep(0.08f, 0.34f, rearWheelSpin)
            val angleDemand = smoothstep(3.5f, 18.0f, absDriftDeg)
            val steerDemand = abs(steerInput) * smoothstep(5.0f, 14.0f, sp)
            val gasTarget = (p.throttleDriftTrigger * throttleInput *
                (0.42f + 0.58f * max(steerDemand, max(spinDemand, angleDemand)))).coerceIn(0f, 0.96f)
            if (gasTarget > driftBlend) {
                driftBlend += (gasTarget - driftBlend) * min(1f, dt * handling.driftEnterRate * 1.45f)
            } else {
                driftBlend += (gasTarget - driftBlend) * min(1f, dt * handling.driftSustainRate * 0.45f)
            }
            driftGraceTimer = max(driftGraceTimer, handling.driftGraceDuration * 0.72f)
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
                val finalRecRate = if (absDriftDeg < 6.0f) handling.driftFinalRecLowRate else handling.driftFinalRecHighRate
                driftBlend = max(0f, driftBlend - dt * finalRecRate)
            }
        }

        // === 4. СКОРОСТНАЯ КРИВАЯ РУЛЯ И КАСТЕР ===
        val gripMaxDeg = max(
            handling.minSteerHighSpeedDeg,
            handling.maxSteerLowSpeedDeg / (1f + sp * handling.steerSpeedLinear + sp * sp * handling.steerSpeedQuad)
        )

        val isSliding = (absDriftDeg > 5.5f) && (sp > 4.5f)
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
                val deepTaper = if (hbActive) 1f else (1f - 0.45f * smoothstep(42.0f, 62.0f, absDriftDeg))
                val bonus = if (hbActive) 10.0f else handling.driftTurnInBonusDeg
                (gripMaxDeg + bonus * driftBlend) * deepTaper
            }
            else -> gripMaxDeg + (if (hbActive) 9.0f else 4.5f) * driftBlend
        }

        val userSteer = shapedSteer * Math.toRadians(maxDeg.toDouble()).toFloat()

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
        val lockLimit = Math.toRadians(handling.steerLockDeg.toDouble()).toFloat()
        val baseSteer = (userSteer + casterAlign * casterWeight).coerceIn(-lockLimit, lockLimit)

        // === 5. РАСЧЁТ 4 СТОЕК ПОДВЕСКИ С УЧЁТОМ ПОЛОЖЕНИЯ ЦТ (cgLocalZ) ===
        val sinPitch = sin(pitch)
        val cosPitch = cos(pitch)
        val sinRoll = sin(roll)
        val cosRoll = cos(roll)
        for (i in 0 until 4) {
            val cfg = wheels[i].config
            val relZ = cfg.mountZ - cgLocalZ
            val wx = x + fx * cfg.mountZ + lx * cfg.mountX
            val wz = z + fz * cfg.mountZ + lz * cfg.mountX
            val groundY = surfaceHeightAt(wx, wz)
            wheelGroundY[i] = groundY
            val mountWorldY = y + (cfg.mountX * sinRoll + cfg.mountY * cosRoll) * cosPitch - relZ * sinPitch
            val hubRideDelta = (mountWorldY - cfg.mountY) - groundY
            newComps[i] = (staticCompression - hubRideDelta).coerceIn(0f, cfg.maxTravel)
        }
        val centerGroundY = 0.25f * (wheelGroundY[0] + wheelGroundY[1] + wheelGroundY[2] + wheelGroundY[3])
        val frontGroundY = 0.5f * (wheelGroundY[0] + wheelGroundY[1])
        val rearGroundY = 0.5f * (wheelGroundY[2] + wheelGroundY[3])
        val roadPitch = if (abs(frontGroundY - rearGroundY) > 0.0005f) {
            -atan2(frontGroundY - rearGroundY, max(activeProfile.wheelbaseM, 1.5f))
        } else 0f

        var totalVerticalForce = -mass * gravity
        var torquePitch = 0f
        var torqueRoll = 0f

        for (i in 0 until 4) {
            val w = wheels[i]
            val cfg = w.config
            val relZ = cfg.mountZ - cgLocalZ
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
            torquePitch += -relZ * fzWheel
            torqueRoll += cfg.mountX * fzWheel
        }

        // === 6. ТРАНСМИССИЯ, ИНДИВИДУАЛЬНАЯ КРИВАЯ МОМЕНТА И ТУРБОНАДДУВ ===
        for (i in 0 until 4) prevOmegas[i] = wheels[i].angularVelocity
        val avgRearOmega = 0.5f * (prevOmegas[2] + prevOmegas[3])

        val wheelDriveTorque: Float
        if (reversingActive) {
            gear = 0
            turboBoost = max(0f, turboBoost - dt * 6f)
            val revTotalRatio = reverseGearRatio * finalDrive
            val revWheelRpm = abs(avgRearOmega) * revTotalRatio * 9.5493f
            val targetRpm = (revWheelRpm + reverseThrottle * 550f).coerceIn(p.idleRpm, 5200f)
            engineRpm += (targetRpm - engineRpm) * min(1f, dt * 14f)

            val speedTaper = ((maxReverseSpeed + vf) / 2.8f).coerceIn(0f, 1f)
            wheelDriveTorque = if (reverseThrottle > 0.005f && !hbActive) {
                val engTorque = 235f * reverseThrottle * speedTaper
                -engTorque * revTotalRatio * 0.85f
            } else {
                val engBrake = -p.engineBrakeBase * tanh(avgRearOmega / 3.0f)
                engBrake * revTotalRatio * 0.30f
            }
        } else {
            if (gear < 1) gear = 1
            val rearRadius = wheels[WheelId.RL.index].config.radius
            val roadOmega = max(0f, vf) / rearRadius
            var totalRatio = gearRatios[gear - 1] * finalDrive
            val roadRpm = roadOmega * totalRatio * 9.5493f

            val upShiftRpm = if (driftBlend > 0.25f) p.upShiftDriftRpm else p.upShiftRpm
            val downShiftRpm = if (driftBlend > 0.25f) p.downShiftDriftRpm else p.downShiftRpm
            if (roadRpm > upShiftRpm && gear < 6) {
                gear++
                totalRatio = gearRatios[gear - 1] * finalDrive
            } else if (roadRpm < downShiftRpm && gear > 1) {
                gear--
                totalRatio = gearRatios[gear - 1] * finalDrive
            }

            val wheelRpm = abs(avgRearOmega) * totalRatio * 9.5493f
            val targetRpm = (wheelRpm + 350f * throttleInput).coerceIn(p.idleRpm, p.maxRpm)
            engineRpm += (targetRpm - engineRpm) * min(1f, dt * p.rpmResponseRate)

            val activeThrottle = if (throttleInput > 0.01f && !serviceBrakeActive) throttleInput else 0f
            val engTorque = computeEngineTorque(engineRpm, activeThrottle, dt)

            wheelDriveTorque = if (activeThrottle > 0.01f) {
                var tcsScale = 1f
                if (driftBlend < 0.35f) {
                    val gripStrength = 1f - smoothstep(0f, 0.35f, driftBlend)
                    val maxRearSr = max(abs(wheels[2].slipRatio), abs(wheels[3].slipRatio))
                    val maxRearSa = max(abs(wheels[2].slipAngle), abs(wheels[3].slipAngle))
                    val srLimit = max(0.05f, p.tcsSlipBase - maxRearSa * 0.50f)
                    if (maxRearSr > srLimit) {
                        val tcsCut = min(p.tcsMaxCut, (maxRearSr - srLimit) * 6.0f)
                        tcsScale *= (1f - tcsCut * gripStrength)
                    }
                    if (maxRearSa > 0.085f) {
                        val latCut = min(0.50f, (maxRearSa - 0.085f) * 2.8f)
                        tcsScale *= (1f - latCut * gripStrength)
                    }
                }
                val driftDriveBoost = 1f + p.driftDriveBoost * driftBlend * (1f - smoothstep(32.0f, 48.0f, absDriftDeg))
                engTorque * totalRatio * p.drivetrainEfficiency * activeThrottle * tcsScale * driftDriveBoost
            } else {
                val engBrake = -p.engineBrakeBase * tanh(avgRearOmega / 4.0f)
                engBrake * totalRatio * 0.35f
            }
        }

        // Распределение крутящего момента задней оси: симметричное 50/50 или Torsen LSD (перенос на нагруженное колесо)
        val rearLeftLoad = wheels[WheelId.RL.index].normalLoad
        val rearRightLoad = wheels[WheelId.RR.index].normalLoad
        val rearLoadSum = max(rearLeftLoad + rearRightLoad, 1f)
        val rearTorqueFracL: Float
        val rearTorqueFracR: Float
        if (p.torsenTorqueBias > 0f && wheelDriveTorque > 0f) {
            val rawFracL = rearLeftLoad / rearLoadSum
            rearTorqueFracL = (0.5f + (rawFracL - 0.5f) * p.torsenTorqueBias).coerceIn(0.32f, 0.68f)
            rearTorqueFracR = 1f - rearTorqueFracL
        } else {
            rearTorqueFracL = 0.5f
            rearTorqueFracR = 0.5f
        }

        // === 7. ИНДИВИДУАЛЬНЫЕ СИЛЫ ШИН И ПОЛУНЕЯВНОЕ ВРАЩЕНИЕ 4 КОЛЁС ===
        var sumForceCarX = 0f
        var sumForceCarZ = 0f
        var torqueYaw = 0f
        var maxSlipMetric = 0f

        for (i in 0 until 4) {
            val w = wheels[i]
            val cfg = w.config
            val relZ = cfg.mountZ - cgLocalZ

            w.steerAngle = if (cfg.isSteerable) {
                if (abs(baseSteer) > 1e-4f) {
                    val isInner = (baseSteer > 0f && cfg.mountX > 0f) || (baseSteer < 0f && cfg.mountX < 0f)
                    baseSteer * if (isInner) 1.07f else 0.94f
                } else 0f
            } else 0f

            val vxCar = vl + yawRate * relZ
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

            val tDrive = if (cfg.isDriven) {
                wheelDriveTorque * if (i == WheelId.RL.index) rearTorqueFracL else rearTorqueFracR
            } else 0f
            var tBrakeMag = 0f
            if (serviceBrakeActive) {
                if (cfg.isSteerable) {
                    val brkScale = if (trailBrakeDrift) 0.40f else 1.0f
                    val absCut = if (w.slipRatio < -0.18f && (trailBrakeDrift || abs(steerInput) > 0.10f)) 0.18f else 1.0f
                    tBrakeMag = p.maxBrakeTorque * cfg.brakeBias * brkScale * absCut
                } else {
                    tBrakeMag = p.maxBrakeTorque * cfg.brakeBias
                }
            }
            if (handbrakeBlend > 0.01f && cfg.hasHandbrake) {
                val hbTaper = 1f - 0.45f * smoothstep(32.0f, 56.0f, absDriftDeg)
                tBrakeMag += handling.handbrakeMaxTorque * handbrakeBlend * hbTaper
            }

            val tLsd = if (cfg.isDriven) {
                val lsdGain = (if (wheelDriveTorque > 0f) p.lsdLockUnderPower else p.lsdLockCoast) * tuneLsdScale
                (prevOmegas[if (i == 2) 3 else 2] - prevOmegas[i]) * lsdGain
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
            torqueYaw += relZ * fCarX - cfg.mountX * fCarZ
        }

        tireSlipAudio = maxSlipMetric

        // === 8. СТАБИЛИЗАЦИЯ РЫСКАНЬЯ, УДЕРЖАНИЕ УГЛА И ЗАЩИТА ОТ РАЗВОРОТА ===
        val driftSmooth = smoothstep(0f, 1f, driftBlend)

        if (hbActive && sp > 4.5f && abs(steerInput) > 0.12f) {
            val sameDirAsDrift = (driftSign != 0f) && (steerInput * driftSign > 0f)
            val initWindow = if (sameDirAsDrift) (1f - smoothstep(34.0f, 54.0f, absDriftDeg)) else 1.0f
            val trailBonus = if (trailBrakeDrift) 1.25f else 1.0f
            torqueYaw += steerInput * handbrakeBlend * speedFactor * initWindow * trailBonus * p.handbrakeYawTorque
        }

        if (driftSmooth > 0.12f && sp > 4.5f && driftSign != 0f && throttleInput > 0.05f) {
            val sweetBand = smoothstep(4.5f, 12.0f, absDriftDeg) * (1f - smoothstep(p.sweetEndStartDeg, p.sweetEndFullDeg, absDriftDeg))
            val csReduce = when {
                isCountersteering -> 0.05f
                isDeepening -> 1.15f
                else -> 1.0f
            }
            torqueYaw += driftSign * throttleInput * driftSmooth * sweetBand * csReduce * p.driftGasYawTorque
        } else if (p.throttleDriftTrigger > 0.01f && gasDriftInit && abs(steerInput) > 0.18f && absDriftDeg < 14.0f) {
            // Моментный срыв задней оси при резком открытии газа в поворот на Challenger Drift Spec
            val kickWindow = (1f - smoothstep(5.0f, 14.0f, absDriftDeg)) * smoothstep(5.0f, 14.0f, sp)
            torqueYaw += steerInput * throttleInput * kickWindow * p.throttleDriftTrigger * (p.driftGasYawTorque * 0.62f)
        }

        val spinStart = p.spinProtStartDeg + tuneSpinShiftDeg
        if (sp > 3.5f && driftSign != 0f && absDriftDeg > spinStart && !hbActive) {
            val overFrac = smoothstep(spinStart, p.spinProtFullDeg + tuneSpinShiftDeg, absDriftDeg)
            if (yawRate * driftSign > 0f) {
                torqueYaw -= yawRate * overFrac * p.spinProtYawDamp
            }
            val restoreStart = p.spinProtRestoreDeg + tuneSpinShiftDeg
            if (absDriftDeg > restoreStart && !isDeepening) {
                val extFrac = smoothstep(restoreStart, restoreStart + 20.0f, absDriftDeg)
                torqueYaw -= driftSign * extFrac * p.spinProtRestoreTorque
            }
        }

        if (driftSmooth > 0.05f && absDriftDeg < 12.0f && vf > 4.0f && !hbActive && abs(steerInput) < 0.15f) {
            val whipZone = 1f - smoothstep(3.0f, 12.0f, absDriftDeg)
            torqueYaw -= yawRate * whipZone * p.whipDampTorque
        }

        val speedYawDamp = min(handling.maxSpeedYawDamping, sp * handling.speedYawDampingGain)
        val driftDampEff = if (hbActive && abs(steerInput) > 0.15f) handling.handbrakeYawDamping else handling.driftYawDamping
        val csExtra = if (isCountersteering && absDriftDeg > 18.0f) handling.countersteerExtraYawDamp * driftSmooth else 0f
        val yawDamp = handling.gripYawDamping +
            (driftDampEff - handling.gripYawDamping) * driftSmooth +
            speedYawDamp + csExtra
        torqueYaw -= yawRate * yawDamp

        if (abs(steerInput) < 0.04f && absDriftDeg < 3.5f && sp > 8.0f && driftSmooth < 0.08f && !hbActive) {
            torqueYaw -= yawRate * handling.straightCenterYawDamp
        }

        // === 9. АЭРОДИНАМИКА, ПЕРЕНОС ВЕСА И ИНТЕГРИРОВАНИЕ 6-DOF ===
        sumForceCarZ += -p.aeroDragCoeff * vf * abs(vf) - p.rollingDragCoeff * vf
        if (abs(roadPitch) > 0.002f) {
            sumForceCarZ += mass * gravity * sin(roadPitch)
        }
        sumForceCarX += -0.30f * vl * abs(vl)

        torquePitch += -cgHeight * sumForceCarZ - pitchRate * 720f
        torqueRoll += cgHeight * sumForceCarX - rollRate * 280f

        vy += (totalVerticalForce / mass) * dt
        y = (y + vy * dt).coerceIn(centerGroundY - 0.055f, centerGroundY + 0.24f)

        pitchRate += (torquePitch / inertiaPitch) * dt
        pitch = (pitch + pitchRate * dt).coerceIn(roadPitch - 0.072f, roadPitch + 0.085f)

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
            val worldPtY = y + (lpx * sr2 + lpy * cr2) * cp2 - (lpz - cgLocalZ) * sp2
            val pen = groundY - worldPtY
            if (pen > 0f) {
                if (pen > maxUnderbodyPen) maxUnderbodyPen = pen
                val fContact = pen * 95000f
                vy += (fContact / mass) * dt
                pitchRate += ((-(lpz - cgLocalZ) * fContact) / inertiaPitch) * dt
                rollRate += ((lpx * fContact) / inertiaRoll) * dt
                if (lpz < -0.5f && pitchRate < 0f) pitchRate *= 0.45f
                if (lpz > 0.5f && pitchRate > 0f) pitchRate *= 0.45f
            }
        }
        if (maxUnderbodyPen > 0f) {
            y += maxUnderbodyPen
            if (vy < 0f) vy = 0f
            pitch = pitch.coerceIn(roadPitch - 0.068f, roadPitch + 0.080f)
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
        val vPtX = vx + yawRate * rz
        val vPtZ = vz - yawRate * rx
        val vn = vPtX * outwardNx + vPtZ * outwardNz

        val tx = -outwardNz
        val tz = outwardNx
        val vtSigned = vPtX * tx + vPtZ * tz
        val vt = abs(vtSigned)

        if (vn > 0f) {
            val restitution = if (vn < 3.0f) 0.04f else min(0.18f, 0.04f + (vn - 3.0f) * 0.015f)
            val rCrossN = rx * outwardNz - rz * outwardNx
            val invEffMass = (1f / mass) + (rCrossN * rCrossN) / inertiaYaw
            val jNormal = ((1f + restitution) * vn) / max(invEffMass, 1e-5f)

            vx -= outwardNx * (jNormal / mass)
            vz -= outwardNz * (jNormal / mass)

            val yawImp = ((rCrossN * jNormal) / inertiaYaw) * 0.55f
            yawRate += yawImp.coerceIn(-1.8f, 1.8f)

            if (vt > 0.05f) {
                val muWall = 0.16f
                val jTang = min(muWall * jNormal, mass * vt * 0.15f)
                val sVt = if (vtSigned >= 0f) 1f else -1f
                vx -= tx * sVt * (jTang / mass)
                vz -= tz * sVt * (jTang / mass)
            }
        }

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
            collisionContactY = y + (0.34f + min(0.28f, vn * 0.02f)).coerceIn(0.24f, 0.72f)
            collisionContactZ = cpZ
            collisionNormalX = -outwardNx
            collisionNormalZ = -outwardNz
        }
    }
}
