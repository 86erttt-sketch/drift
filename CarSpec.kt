package com.example.shutoku

enum class CarId(val index: Int) {
    SKYLINE_R34(0),
    MAZDA_RX7(1)
}

/**
 * Индивидуальные визуальные и геометрические привязки для каждого автомобиля в гараже:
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
    val wheelCamFocusZ: Float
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
        wheelCamFocusZ = 1.34f
    )

    val MAZDA_RX7 = CarSpec(
        id = CarId.MAZDA_RX7,
        displayName = "MAZDA RX-7 FD3S",
        subtitle = "Spirit R Type A • Rotary",
        engineSpec = "1.3L 13B-REW Twin-Turbo Rotary",
        year = 1999,
        driveLabel = "RWD",
        powerHp = 335,
        torqueNm = 485,
        weightKg = 1260,
        assetPaths = arrayOf(
            "mazda_rx-7.glb",
            "models/mazda_rx-7.glb"
        ),
        headlightHalfX = 0.635f,
        headlightY = 0.65f,
        headlightZ = 1.88f,
        taillightHalfX = 0.56f,
        taillightY = 0.745f,
        taillightZ = -2.14f,
        exhaustTipX = -0.529f,
        exhaustTipY = 0.277f,
        exhaustTipZ = -2.237f,
        hullLocalX = floatArrayOf(0.92f, -0.92f, 0.94f, -0.94f, 0.92f, -0.92f),
        hullLocalZ = floatArrayOf(2.14f, 2.14f, 0.00f, 0.00f, -2.30f, -2.30f),
        underbodyLocalX = floatArrayOf(0.88f, -0.88f, 0.80f, -0.80f, 0.80f, -0.80f, 0.88f, -0.88f),
        underbodyLocalY = floatArrayOf(0.140f, 0.140f, 0.135f, 0.135f, 0.135f, 0.135f, 0.155f, 0.155f),
        underbodyLocalZ = floatArrayOf(2.06f, 2.06f, 1.26f, 1.26f, -1.26f, -1.26f, -2.22f, -2.22f),
        chaseCamDist = 6.20f,
        garageCamDist = 5.10f,
        wheelCamFocusZ = 1.27f
    )

    val ALL: Array<CarSpec> = arrayOf(SKYLINE_R34, MAZDA_RX7)

    fun byId(id: CarId): CarSpec = ALL[id.index]
}
