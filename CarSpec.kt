package com.example.shutoku

enum class CarId(val index: Int) {
    SKYLINE_R34(0),
    TOYOTA_SUPRA(1)
}

/**
 * Индивидуальные визуальные и геометрические привязки для каждого автомобиля:
 * путь к GLB-модели, координаты фар, задних фонарей, выхлопной трубы, контура коллайдеров и камеры.
 */
data class CarSpec(
    val id: CarId,
    val displayName: String,
    val subtitle: String,
    val engineSpec: String,
    val year: Int,
    val driveLabel: String,
    val powerHp: Int,
    val torqueNm: Int,
    val weightKg: Int,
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
    val hullLocalX: FloatArray,
    val hullLocalZ: FloatArray,
    val underbodyLocalX: FloatArray,
    val underbodyLocalY: FloatArray,
    val underbodyLocalZ: FloatArray,
    val chaseCamDist: Float,
    val garageCamDist: Float,
    val wheelCamFocusZ: Float,
    val physicsProfile: VehiclePhysicsProfile
)

object CarCatalog {
    val SKYLINE_R34 = CarSpec(
        id = CarId.SKYLINE_R34,
        displayName = "NISSAN SKYLINE GT-R R34",
        subtitle = "V-Spec II Special Edition",
        engineSpec = "2.6L RB26DETT Twin-Turbo I6",
        year = 2000,
        driveLabel = "RWD DRIFT",
        powerHp = 385,
        torqueNm = 600,
        weightKg = 1480,
        assetPaths = arrayOf(
            "skyline_r34.glb",
            "models/skyline_r34.glb",
            "skyline_gt-r_v-spec_ii_special_edition_asphalt_8.glb",
            "models/skyline_gt-r_v-spec_ii_special_edition_asphalt_8.glb"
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
        hullLocalX = floatArrayOf(0.94f, -0.94f, 0.96f, -0.96f, 0.94f, -0.94f),
        hullLocalZ = floatArrayOf(2.48f, 2.48f, 0.00f, 0.00f, -2.34f, -2.34f),
        underbodyLocalX = floatArrayOf(0.92f, -0.92f, 0.84f, -0.84f, 0.84f, -0.84f, 0.92f, -0.92f),
        underbodyLocalY = floatArrayOf(0.165f, 0.165f, 0.155f, 0.155f, 0.155f, 0.155f, 0.175f, 0.175f),
        underbodyLocalZ = floatArrayOf(2.42f, 2.42f, 1.34f, 1.34f, -1.34f, -1.34f, -2.30f, -2.30f),
        chaseCamDist = 6.55f,
        garageCamDist = 5.45f,
        wheelCamFocusZ = 1.34f,
        physicsProfile = VehiclePhysicsProfiles.SKYLINE_R34
    )

    val TOYOTA_SUPRA = CarSpec(
        id = CarId.TOYOTA_SUPRA,
        displayName = "TOYOTA SUPRA MK4 A80",
        subtitle = "RZ 6MT • 2JZ-GTE Torsen LSD",
        engineSpec = "3.0L 2JZ-GTE Sequential Twin-Turbo I6",
        year = 1997,
        driveLabel = "RWD TORSEN",
        powerHp = 445,
        torqueNm = 615,
        weightKg = 1510,
        assetPaths = arrayOf(
            "toyota_supra_mk4_a80.glb",
            "models/toyota_supra_mk4_a80.glb"
        ),
        headlightHalfX = 0.64f,
        headlightY = 0.56f,
        headlightZ = 2.08f,
        taillightHalfX = 0.46f,
        taillightY = 0.79f,
        taillightZ = -2.13f,
        exhaustTipX = 0.457f,
        exhaustTipY = 0.280f,
        exhaustTipZ = -2.257f,
        hullLocalX = floatArrayOf(0.94f, -0.94f, 0.96f, -0.96f, 0.94f, -0.94f),
        hullLocalZ = floatArrayOf(2.30f, 2.30f, 0.00f, 0.00f, -2.26f, -2.26f),
        underbodyLocalX = floatArrayOf(0.90f, -0.90f, 0.84f, -0.84f, 0.84f, -0.84f, 0.90f, -0.90f),
        underbodyLocalY = floatArrayOf(0.145f, 0.145f, 0.140f, 0.140f, 0.140f, 0.140f, 0.160f, 0.160f),
        underbodyLocalZ = floatArrayOf(2.22f, 2.22f, 1.26f, 1.26f, -1.26f, -1.26f, -2.18f, -2.18f),
        chaseCamDist = 6.40f,
        garageCamDist = 5.30f,
        wheelCamFocusZ = 1.26f,
        physicsProfile = VehiclePhysicsProfiles.TOYOTA_SUPRA_MK4_RZ
    )

    val ALL: Array<CarSpec> = arrayOf(SKYLINE_R34, TOYOTA_SUPRA)

    fun byId(id: CarId): CarSpec = ALL[id.index]
}
