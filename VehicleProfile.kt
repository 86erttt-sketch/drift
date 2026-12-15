package com.example.shutoku

import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sin

enum class CarId(val index: Int) {
    SKYLINE_R34(0),
    MAZDA_RX7(1),
    TOYOTA_SUPRA(2)
}

enum class DriveType(val shortLabel: String) {
    RWD("RWD"),
    AWD_REAR_BIASED("ATTESA AWD")
}

/**
 * Геометрические и визуальные точки привязки кузова конкретной 3D-модели:
 * координаты фар, задних фонарей, выхлопа, тени, коллайдера и камеры.
 */
data class CarVisualSpec(
    val assetPaths: Array<String>,
    val headlightHalfX: Float,
    val headlightY: Float,
    val headlightZ: Float,
    val taillightHalfX: Float,
    val taillightY: Float,
    val taillightZ: Float,
    val exhaustTipX: Float,
    val exhaustTipY: Float,
    val exhaustTipZ: Float,
    val shadowHalfW: Float,
    val shadowHalfL: Float,
    val hullLocalX: FloatArray,
    val hullLocalZ: FloatArray,
    val underbodyLocalX: FloatArray,
    val underbodyLocalY: FloatArray,
    val underbodyLocalZ: FloatArray,
    val chaseCamDist: Float,
    val garageCamDist: Float,
    val wheelCamFocusZ: Float
)

/**
 * Полный индивидуальный профиль автомобиля, напрямую управляющий единым физическим движком VehiclePhysics:
 * масса, развесовка, центр масс, база, колея, колёса, привод, кривая момента, КПП, подвеска,
 * рулевое управление, тормоза, дифференциал LSD, сцепление шин и аэродинамика.
 */
data class VehicleProfile(
    val id: CarId,
    val displayName: String,
    val subtitle: String,
    val engineSpec: String,
    val year: Int,

    // Масса, развесовка и моменты инерции
    val massKg: Float,
    val frontWeightBias: Float,
    val cgHeight: Float,
    val inertiaPitch: Float,
    val inertiaYaw: Float,
    val inertiaRoll: Float,
    val wheelInertia: Float,

    // Геометрия шасси и колёс
    val wheelbase: Float,
    val frontTrack: Float,
    val rearTrack: Float,
    val frontWheelRadius: Float,
    val rearWheelRadius: Float,
    val frontTireWidth: Float,
    val rearTireWidth: Float,

    // Привод, двигатель и трансмиссия
    val driveType: DriveType,
    val frontDriveSplit: Float,
    val maxPowerHp: Int,
    val peakTorqueNm: Float,
    val baseTorqueNm: Float,
    val idleRpm: Float,
    val redlineRpm: Float,
    val upShiftRpm: Float,
    val downShiftRpm: Float,
    val torqueCurve: FloatArray,
    val gearRatios: FloatArray,
    val reverseGearRatio: Float,
    val finalDrive: Float,

    // Подвеска, тормоза и дифференциал
    val frontSpringStiffness: Float,
    val rearSpringStiffness: Float,
    val damperCompression: Float,
    val damperRebound: Float,
    val frontAntiRoll: Float,
    val rearAntiRoll: Float,
    val maxSuspensionTravel: Float,
    val brakeMaxTorque: Float,
    val frontBrakeBias: Float,
    val lsdLockFactor: Float,

    // Аэродинамика
    val dragCoeff: Float,
    val rollingResistance: Float,
    val downforceCoeff: Float,

    // Настройки рулевого управления, ручника и баланса сцепления/дрифта
    val handling: HandlingConfig,

    // Показатели для карточки в гараже (0..100)
    val statPower: Int,
    val statTorque: Int,
    val statHandling: Int,
    val statDrift: Int,

    // Визуальные и коллайдерные привязки GLB-модели
    val visual: CarVisualSpec
) {
    /**
     * Вычисляет реальный крутящий момент двигателя (Н·м) по текущим оборотам из индивидуальной кривой момента.
     */
    fun sampleEngineTorque(rpm: Float): Float {
        if (rpm >= redlineRpm - 50f) return 0f
        val norm = ((rpm - idleRpm) / max(1000f, redlineRpm - idleRpm)).coerceIn(0f, 1f)
        if (torqueCurve.size < 2) {
            return baseTorqueNm + (peakTorqueNm - baseTorqueNm) * sin(norm * PI.toFloat() * 0.85f)
        }
        val scaled = norm * (torqueCurve.size - 1)
        val idx0 = scaled.toInt().coerceIn(0, torqueCurve.size - 2)
        val frac = (scaled - idx0).coerceIn(0f, 1f)
        val mult = torqueCurve[idx0] + (torqueCurve[idx0 + 1] - torqueCurve[idx0]) * frac
        return peakTorqueNm * mult
    }
}

object CarCatalog {
    val SKYLINE_R34 = VehicleProfile(
        id = CarId.SKYLINE_R34,
        displayName = "NISSAN SKYLINE GT-R R34",
        subtitle = "V-Spec II Special Edition",
        engineSpec = "2.6L RB26DETT Twin-Turbo I6",
        year = 2000,
        massKg = 1480f,
        frontWeightBias = 0.50f,
        cgHeight = 0.44f,
        inertiaPitch = 2280f,
        inertiaYaw = 2320f,
        inertiaRoll = 590f,
        wheelInertia = 1.48f,
        wheelbase = 2.675f,
        frontTrack = 1.656f,
        rearTrack = 1.622f,
        frontWheelRadius = 0.3406f,
        rearWheelRadius = 0.3406f,
        frontTireWidth = 0.255f,
        rearTireWidth = 0.285f,
        driveType = DriveType.RWD,
        frontDriveSplit = 0.0f,
        maxPowerHp = 385,
        peakTorqueNm = 600f,
        baseTorqueNm = 375f,
        idleRpm = 950f,
        redlineRpm = 7800f,
        upShiftRpm = 7000f,
        downShiftRpm = 2900f,
        torqueCurve = floatArrayOf(0.625f, 0.748f, 0.858f, 0.941f, 0.990f, 1.000f, 0.971f, 0.905f, 0.808f),
        gearRatios = floatArrayOf(3.30f, 2.08f, 1.48f, 1.14f, 0.90f, 0.72f),
        reverseGearRatio = 3.18f,
        finalDrive = 3.70f,
        frontSpringStiffness = 43000f,
        rearSpringStiffness = 38500f,
        damperCompression = 4300f,
        damperRebound = 5000f,
        frontAntiRoll = 18000f,
        rearAntiRoll = 16800f,
        maxSuspensionTravel = 0.16f,
        brakeMaxTorque = 5400f,
        frontBrakeBias = 0.66f,
        lsdLockFactor = 210f,
        dragCoeff = 0.34f,
        rollingResistance = 14.0f,
        downforceCoeff = 0.12f,
        handling = HandlingConfig(),
        statPower = 86,
        statTorque = 88,
        statHandling = 88,
        statDrift = 92,
        visual = CarVisualSpec(
            assetPaths = arrayOf(
                "skyline_r34.glb",
                "models/skyline_r34.glb",
                "skyline_gt-r_v-spec_ii_special_edition_asphalt_8.glb"
            ),
            headlightHalfX = 0.58f,
            headlightY = 0.70f,
            headlightZ = 2.16f,
            taillightHalfX = 0.56f,
            taillightY = 0.89f,
            taillightZ = -2.22f,
            exhaustTipX = 0.409f,
            exhaustTipY = 0.303f,
            exhaustTipZ = -2.223f,
            shadowHalfW = 1.28f,
            shadowHalfL = 2.68f,
            hullLocalX = floatArrayOf(0.94f, -0.94f, 0.96f, -0.96f, 0.94f, -0.94f),
            hullLocalZ = floatArrayOf(2.48f, 2.48f, 0.00f, 0.00f, -2.34f, -2.34f),
            underbodyLocalX = floatArrayOf(0.92f, -0.92f, 0.84f, -0.84f, 0.84f, -0.84f, 0.92f, -0.92f),
            underbodyLocalY = floatArrayOf(0.165f, 0.165f, 0.155f, 0.155f, 0.155f, 0.155f, 0.175f, 0.175f),
            underbodyLocalZ = floatArrayOf(2.42f, 2.42f, 1.34f, 1.34f, -1.34f, -1.34f, -2.30f, -2.30f),
            chaseCamDist = 6.55f,
            garageCamDist = 5.45f,
            wheelCamFocusZ = 1.34f
        )
    )

    val MAZDA_RX7 = VehicleProfile(
        id = CarId.MAZDA_RX7,
        displayName = "MAZDA RX-7 FD3S",
        subtitle = "Spirit R Type A • Rotary",
        engineSpec = "1.3L 13B-REW Twin-Turbo Rotary",
        year = 1999,
        massKg = 1260f,
        frontWeightBias = 0.50f,
        cgHeight = 0.41f,
        inertiaPitch = 1840f,
        inertiaYaw = 1880f,
        inertiaRoll = 475f,
        wheelInertia = 1.30f,
        wheelbase = 2.538f,
        frontTrack = 1.518f,
        rearTrack = 1.535f,
        frontWheelRadius = 0.3394f,
        rearWheelRadius = 0.3394f,
        frontTireWidth = 0.245f,
        rearTireWidth = 0.265f,
        driveType = DriveType.RWD,
        frontDriveSplit = 0.0f,
        maxPowerHp = 335,
        peakTorqueNm = 485f,
        baseTorqueNm = 260f,
        idleRpm = 1050f,
        redlineRpm = 8600f,
        upShiftRpm = 7850f,
        downShiftRpm = 3300f,
        torqueCurve = floatArrayOf(0.50f, 0.58f, 0.68f, 0.80f, 0.91f, 0.98f, 1.00f, 0.96f, 0.88f),
        gearRatios = floatArrayOf(3.48f, 2.15f, 1.49f, 1.12f, 0.86f, 0.69f),
        reverseGearRatio = 3.25f,
        finalDrive = 4.10f,
        frontSpringStiffness = 36500f,
        rearSpringStiffness = 33500f,
        damperCompression = 3700f,
        damperRebound = 4350f,
        frontAntiRoll = 15200f,
        rearAntiRoll = 14400f,
        maxSuspensionTravel = 0.155f,
        brakeMaxTorque = 4950f,
        frontBrakeBias = 0.64f,
        lsdLockFactor = 190f,
        dragCoeff = 0.31f,
        rollingResistance = 12.2f,
        downforceCoeff = 0.14f,
        handling = HandlingConfig(
            maxSteerLowSpeedDeg = 40.5f,
            steerSpeedLinear = 0.102f,
            steerTurnRateLow = 12.2f,
            steerTurnRateHigh = 8.4f,
            handbrakeMaxTorque = 1920f,
            frontMuLat = 1.29f,
            frontBLat = 9.0f,
            rearMuLat = 1.44f,
            rearDriftMuLatDrop = 0.35f,
            rearMinMuLat = 0.93f,
            gripYawDamping = 305f,
            driftYawDamping = 910f
        ),
        statPower = 78,
        statTorque = 74,
        statHandling = 96,
        statDrift = 94,
        visual = CarVisualSpec(
            assetPaths = arrayOf("mazda_rx-7.glb", "models/mazda_rx-7.glb"),
            headlightHalfX = 0.635f,
            headlightY = 0.65f,
            headlightZ = 1.88f,
            taillightHalfX = 0.56f,
            taillightY = 0.745f,
            taillightZ = -2.14f,
            exhaustTipX = -0.529f,
            exhaustTipY = 0.277f,
            exhaustTipZ = -2.237f,
            shadowHalfW = 1.18f,
            shadowHalfL = 2.46f,
            hullLocalX = floatArrayOf(0.92f, -0.92f, 0.94f, -0.94f, 0.92f, -0.92f),
            hullLocalZ = floatArrayOf(2.14f, 2.14f, 0.00f, 0.00f, -2.30f, -2.30f),
            underbodyLocalX = floatArrayOf(0.88f, -0.88f, 0.80f, -0.80f, 0.80f, -0.80f, 0.88f, -0.88f),
            underbodyLocalY = floatArrayOf(0.140f, 0.140f, 0.135f, 0.135f, 0.135f, 0.135f, 0.155f, 0.155f),
            underbodyLocalZ = floatArrayOf(2.06f, 2.06f, 1.26f, 1.26f, -1.26f, -1.26f, -2.22f, -2.22f),
            chaseCamDist = 6.20f,
            garageCamDist = 5.10f,
            wheelCamFocusZ = 1.27f
        )
    )

    val TOYOTA_SUPRA = VehicleProfile(
        id = CarId.TOYOTA_SUPRA,
        displayName = "TOYOTA SUPRA MK4 A80",
        subtitle = "RZ Twin-Turbo • Street Widebody",
        engineSpec = "3.0L 2JZ-GTE Twin-Turbo I6",
        year = 1997,
        massKg = 1545f,
        frontWeightBias = 0.53f,
        cgHeight = 0.43f,
        inertiaPitch = 2420f,
        inertiaYaw = 2460f,
        inertiaRoll = 625f,
        wheelInertia = 1.56f,
        wheelbase = 2.528f,
        frontTrack = 1.548f,
        rearTrack = 1.599f,
        frontWheelRadius = 0.340f,
        rearWheelRadius = 0.340f,
        frontTireWidth = 0.265f,
        rearTireWidth = 0.305f,
        driveType = DriveType.RWD,
        frontDriveSplit = 0.0f,
        maxPowerHp = 445,
        peakTorqueNm = 665f,
        baseTorqueNm = 410f,
        idleRpm = 900f,
        redlineRpm = 7600f,
        upShiftRpm = 6850f,
        downShiftRpm = 2750f,
        torqueCurve = floatArrayOf(0.62f, 0.74f, 0.89f, 0.97f, 1.00f, 0.99f, 0.95f, 0.89f, 0.80f),
        gearRatios = floatArrayOf(3.52f, 2.18f, 1.52f, 1.16f, 0.90f, 0.71f),
        reverseGearRatio = 3.20f,
        finalDrive = 3.45f,
        frontSpringStiffness = 45500f,
        rearSpringStiffness = 40500f,
        damperCompression = 4550f,
        damperRebound = 5250f,
        frontAntiRoll = 19200f,
        rearAntiRoll = 17800f,
        maxSuspensionTravel = 0.155f,
        brakeMaxTorque = 5750f,
        frontBrakeBias = 0.67f,
        lsdLockFactor = 255f,
        dragCoeff = 0.32f,
        rollingResistance = 14.5f,
        downforceCoeff = 0.20f,
        handling = HandlingConfig(
            maxSteerLowSpeedDeg = 37.5f,
            steerSpeedLinear = 0.110f,
            steerTurnRateLow = 10.6f,
            steerTurnRateHigh = 7.0f,
            handbrakeMaxTorque = 2280f,
            frontMuLat = 1.25f,
            rearMuLat = 1.51f,
            rearDriftMuLatDrop = 0.37f,
            rearMinMuLat = 0.94f,
            gripYawDamping = 380f,
            driftYawDamping = 1090f
        ),
        statPower = 96,
        statTorque = 98,
        statHandling = 85,
        statDrift = 90,
        visual = CarVisualSpec(
            assetPaths = arrayOf("toyota_supra_mk4_a80.glb", "models/toyota_supra_mk4_a80.glb"),
            headlightHalfX = 0.64f,
            headlightY = 0.56f,
            headlightZ = 2.08f,
            taillightHalfX = 0.52f,
            taillightY = 0.79f,
            taillightZ = -2.14f,
            exhaustTipX = -0.54f,
            exhaustTipY = 0.27f,
            exhaustTipZ = -2.24f,
            shadowHalfW = 1.26f,
            shadowHalfL = 2.54f,
            hullLocalX = floatArrayOf(0.94f, -0.94f, 0.96f, -0.96f, 0.94f, -0.94f),
            hullLocalZ = floatArrayOf(2.30f, 2.30f, 0.00f, 0.00f, -2.26f, -2.26f),
            underbodyLocalX = floatArrayOf(0.90f, -0.90f, 0.84f, -0.84f, 0.84f, -0.84f, 0.90f, -0.90f),
            underbodyLocalY = floatArrayOf(0.145f, 0.145f, 0.140f, 0.140f, 0.140f, 0.140f, 0.160f, 0.160f),
            underbodyLocalZ = floatArrayOf(2.22f, 2.22f, 1.26f, 1.26f, -1.26f, -1.26f, -2.18f, -2.18f),
            chaseCamDist = 6.40f,
            garageCamDist = 5.30f,
            wheelCamFocusZ = 1.26f
        )
    )

    val ALL: Array<VehicleProfile> = arrayOf(SKYLINE_R34, MAZDA_RX7, TOYOTA_SUPRA)

    fun byId(id: CarId): VehicleProfile = ALL[id.index]
}
