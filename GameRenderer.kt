package com.example.shutoku

import android.content.Context
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.Build
import android.os.PowerManager
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

enum class GameMode {
    GARAGE,
    DRIVING
}

class GameRenderer(private val context: Context) : GLSurfaceView.Renderer {
    private val track = Track()
    private val car = Car(track)
    private val localRoadHeight: (Float, Float) -> Float = { x, z ->
        track.surfaceHeightNear(x, z, car.nearestIdx)
    }
    private var remoteRoadIndex = 0
    private val remoteRoadHeight: (Float, Float) -> Float = { x, z ->
        track.surfaceHeightNear(x, z, remoteRoadIndex)
    }
    private val sound = SoundEngine()
    private val texManager = TextureManager()
    val orbitalCamera = OrbitalCamera()
    private val frustum = FrustumCuller()
    private val shadowMapper = ShadowMapper()
    private val postProcessor = PostProcessor()
    private val driftEffects = DriftEffects()
    private val sparksEffect = CollisionSparksEffect()
    private val exhaustFlame = ExhaustFlameEffect()
    private val landmarkProps = LandmarkPropManager()
    private val tougeForest = TougeForestRenderer()
    val lan = LocalMultiplayer(context)
    val carCustomization = CarCustomizationStore(context)
    @Volatile private var tuningDirty: Boolean = true
    @Volatile private var techTuningDirty: Boolean = true
    private val localTech = CarTechConfig()
    private val tmpPaintCfg = CarPaintConfig()
    private val tmpPaintLin = FloatArray(3)

    // Пул 3D-сборок по типу авто (макс. 3 модели в VRAM: если игроки на одинаковых авто — память не дублируется!)
    private val assemblyPool = arrayOfNulls<CarAssembly>(CarId.values().size)
    private val remotePoses = Array(LocalMultiplayer.MAX_PLAYERS) { RemoteCarPose() }
    private val remoteRootMatrices = Array(LocalMultiplayer.MAX_PLAYERS) { FloatArray(16) }
    private val remoteRendered = BooleanArray(LocalMultiplayer.MAX_PLAYERS)
    private var remotePoseCount = 0
    private val localRootMatrixCopy = FloatArray(16)

    private var cityTextures: CityTextures? = null
    private var activeTexTier = -1
    private var activeShadowSize = -1
    private var cityWorld: CityWorld? = null
    private var carAssembly: CarAssembly? = null
    private var loadError: String? = null
    @Volatile var gameMode: GameMode = GameMode.GARAGE
        private set
    @Volatile var selectedCar: CarSpec = CarCatalog.SKYLINE_R34
        private set
    @Volatile var selectedMap: MapId = MapId.SHUTOKU_CITY
        private set
    @Volatile private var pendingCarId: CarId? = null
    @Volatile private var pendingMapId: MapId? = null
    @Volatile private var pendingEnterGarage: Boolean = false
    @Volatile private var pendingStartDrive: Boolean = false
    @Volatile var hudEditPaused: Boolean = false
    private var skyVao = 0
    private var skyVbo = 0

    // Шейдер мира (GGX асфальт с нормал-мапой и анти-тайлингом, 6 фасадов, читаемые указатели)
    private var worldProg = 0
    private var wVP = 0
    private var wCam = 0
    private var wTime = 0
    private var wMatType = 0
    private var wAlbedo = 0
    private var wAux = 0
    private var wNormalDetail = 0
    private var wRoadNormal = 0
    private var wRoadRough = 0
    private var wUseRoadPbr = 0
    private var wWetEnabled = 0
    private var wMicroDetail = 0
    private var wQualityTier = 0
    private var wHdr = 0
    private var wExposure = 0
    private var wContrast = 0
    private var wTunnelFactor = 0
    private var wLampCount = 0
    private var wNeonCount = 0
    private var wLamps = 0
    private var wLampCols = 0
    private var wNeonPos = 0
    private var wNeonCol = 0
    private var wHeadL = 0
    private var wHeadR = 0
    private var wHeadDir = 0
    private var wHeadLeft = 0
    private var wTailPos = 0
    private var wBrake = 0
    private var wReverse = 0
    private var wFlamePos = 0
    private var wFlameInt = 0
    private var wLightVP = 0
    private var wShadowMap = 0
    private var wShadowEnabled = 0
    private var wShadowTexel = 0
    private var wShadowPcfMode = 0
    private var wIsTouge = 0

    // Шейдер Nissan Silvia S15 (двухслойный GGX металлик + Clearcoat + Micro-Flake + Tokyo Night IBL)
    private var modelProg = 0
    private var mVP = 0
    private var mModel = 0
    private var mCam = 0
    private var mLampCount = 0
    private var mNeonCount = 0
    private var mQualityTier = 0
    private var mTunnelFactor = 0
    private var mLamps = 0
    private var mLampCols = 0
    private var mNeonPos = 0
    private var mNeonCol = 0
    private var mTex = 0
    private var mHasTex = 0
    private var mIgnoreTexAlpha = 0
    private var mAlphaMode = 0
    private var mAlphaCutoff = 0
    private var mBaseColor = 0
    private var mOpacity = 0
    private var mMetallic = 0
    private var mRoughness = 0
    private var mClearcoat = 0
    private var mClearcoatRoughness = 0
    private var mEmissive = 0
    private var mEmissiveBoost = 0
    private var mUnlitNightMix = 0
    private var mMetalRoughTex = 0
    private var mHasMetalRoughTex = 0
    private var mNormalTex = 0
    private var mHasNormalTex = 0
    private var mNormalScale = 0
    private var mOcclusionTex = 0
    private var mHasOcclusionTex = 0
    private var mOcclusionStrength = 0
    private var mEmissiveTex = 0
    private var mHasEmissiveTex = 0
    private var mClearcoatRoughTex = 0
    private var mHasClearcoatRoughTex = 0
    private var mClearcoatUvScale = 0
    private var mDetailUvScale = 0
    private var mIsCarPaint = 0
    private var mMatClass = 0
    private var mFpvGlass = 0
    private var mIsTouge = 0
    private var mEnvCube = 0
    private var mEnvMaxMip = 0
    private var mEnvRot = 0
    private var mCarGroundY = 0
    private var mFlamePos = 0
    private var mFlameInt = 0
    private var mHeadL = 0
    private var mHeadR = 0
    private var mHeadDir = 0
    private var mHeadLeft = 0
    private var mReceiveHeadlight = 0
    private var mTailPos = 0
    private var mBrake = 0
    private var mLightVP = 0
    private var mShadowMap = 0
    private var mShadowEnabled = 0
    private var mShadowTexel = 0
    private var mShadowPcfMode = 0
    private var mHdr = 0
    private var mExposure = 0
    private var mContrast = 0

    // Шейдер ночного неба Токио
    private var skyProg = 0
    private var uSkyFwd = 0
    private var uSkyRight = 0
    private var uSkyUp = 0
    private var uSkyTanFov = 0
    private var uSkyAspect = 0
    private var uSkyTime = 0
    private var uSkyHdr = 0
    private var uSkyExposure = 0
    private var uSkyContrast = 0
    private var uSkyIsTouge = 0

    private val proj = FloatArray(16)
    private val view = FloatArray(16)
    private val vp = FloatArray(16)
    private val lampPosBuf = FloatArray(24)
    private val lampColBuf = FloatArray(24)
    private val neonPosBuf = FloatArray(18)
    private val neonColBuf = FloatArray(18)
    private val pickIdx = IntArray(8)
    private val pickDist = FloatArray(8)
    private var transOrder = IntArray(32)
    private var transDepthSq = FloatArray(32)

    private var surfaceW = 1
    private var surfaceH = 1
    private var aspect = 1.8f
    private var last = 0L
    private var startNs = 0L
    private var physicsAccumulator = 0f
    private var glReady = false
    private var frameCounter = 0
    private var pendingLandmarkLoad = false

    // Кэш ближайших источников света (убирает перебор сотен фонарей/вывесок каждый кадр)
    private var lastLightX = Float.NaN
    private var lastLightZ = Float.NaN
    private var lastLightYaw = 0f
    private var lastLightDriving = false
    private var lastLightLamps = -1
    private var lastLightNeons = -1
    private var lightsCacheDirty = true

    // Кэш карты теней (не перерисовываем 2048x2048 Depth FBO в гараже и при стоянке)
    private var lastShadowX = Float.NaN
    private var lastShadowZ = Float.NaN
    private var lastShadowYaw = 0f
    private var lastShadowExt = -1f
    private var lastShadowMapSize = -1
    private var lastShadowCarId: CarId? = null
    private var lastShadowMapId: MapId? = null
    private var lastShadowInGarage = false
    private var shadowCacheDirty = true

    // Кэш текста HUD (обновляем ~10 раз/сек вместо 60 аллокаций String.format/сек на GL-потоке)
    private var lastHudBuildSec = -1f

    // Жёсткий стабильный лок на 60 FPS (16.667 мс на кадр, без рывков и паразитных 120/144 Гц!)
    private var nextFrameDeadlineNs = 0L

    @Volatile var hud: String = "ЗАГРУЗКА SHUTOKU..."
    @Volatile var hudError: String? = null
        private set
    @Volatile var hudSpeedKmh: Int = 0
        private set
    @Volatile var hudRpmNorm: Float = 0f
        private set
    @Volatile var hudGear: Int = 1
        private set
    @Volatile var hudReversing: Boolean = false
        private set
    @Volatile var hudLap: Int = 1
        private set
    @Volatile var hudLapTimeSec: Float = 0f
        private set
    @Volatile var hudBestTimeSec: Float = 0f
        private set
    @Volatile var hudDriftDeg: Int = 0
        private set
    @Volatile var hudCarX: Float = 0f
        private set
    @Volatile var hudCarZ: Float = 0f
        private set
    @Volatile var hudCarHeading: Float = 0f
        private set
    @Volatile var hudNearestIdx: Int = 0
        private set
    @Volatile var hudTrackVersion: Int = 1
        private set

    @Volatile var hudRemoteCount: Int = 0
        private set
    private val hudRemoteX = FloatArray(LocalMultiplayer.MAX_PLAYERS)
    private val hudRemoteZ = FloatArray(LocalMultiplayer.MAX_PLAYERS)
    private val remoteCopyLock = Any()

    fun copyRemoteMarkers(outX: FloatArray, outZ: FloatArray): Int {
        synchronized(remoteCopyLock) {
            val c = min(hudRemoteCount, min(outX.size, outZ.size))
            for (i in 0 until c) {
                outX[i] = hudRemoteX[i]
                outZ[i] = hudRemoteZ[i]
            }
            return c
        }
    }

    private val trackCopyLock = Any()

    fun copyTrackPoints2D(): Pair<FloatArray, FloatArray> {
        synchronized(trackCopyLock) {
            return Pair(track.cx.copyOf(), track.cz.copyOf())
        }
    }

    fun reportExternalError(msg: String) {
        if (loadError == null) loadError = msg
        hudError = loadError ?: msg
        hud = loadError ?: msg
    }

    fun pauseSound() = sound.stop()
    fun resumeSound() = sound.start()

    fun selectNextCar(): CarSpec {
        val all = CarCatalog.ALL
        val next = all[(selectedCar.id.index + 1) % all.size]
        selectedCar = next
        pendingCarId = next.id
        return next
    }

    fun selectPrevCar(): CarSpec {
        val all = CarCatalog.ALL
        val prev = all[(selectedCar.id.index + all.size - 1) % all.size]
        selectedCar = prev
        pendingCarId = prev.id
        return prev
    }

    fun cycleMap(): MapId {
        if (lan.mode == LanMode.CLIENT) {
            // Клиент в LAN следует за картой хоста
            return selectedMap
        }
        val next = selectedMap.next()
        selectedMap = next
        pendingMapId = next
        if (lan.mode == LanMode.HOST) {
            lan.setHostMap(next)
        }
        return next
    }

    fun startLanHost(): Int {
        val code = lan.hostRoom(selectedMap)
        return code
    }

    fun joinLanRoom(code: Int, hostIpOptional: String = "") {
        lan.joinRoom(code, hostIpOptional)
    }

    fun notifyTechTuningChanged() {
        techTuningDirty = true
    }

    private fun applyLocalTech(carId: CarId) {
        techTuningDirty = false
        carCustomization.copyTech(carId, localTech)
        car.applyTechTuning(
            localTech.powerPct / 100f, localTech.stiffnessPct / 100f,
            localTech.extraSteerDeg.toFloat(), localTech.lsdPct / 100f,
            localTech.brakeBiasPct / 100f
        )
    }

    fun notifyCarTuningChanged() {
        tuningDirty = true
    }

    private fun applyActiveTuningTo(asm: CarAssembly?, carId: CarId) {
        carCustomization.copyConfig(carId, tmpPaintCfg)
        if (asm == null) return
        tmpPaintCfg.stance.applyTo(asm)
        val details = tmpPaintCfg.details
        asm.applyDetails(details.rimColorIdx, details.caliperColorIdx, details.windowTintPct, texManager.whiteTexId)
        if (tmpPaintCfg.isStock) {
            asm.applyPaint(true, 1f, 1f, 1f, PaintFinish.METALLIC, texManager.whiteTexId)
        } else {
            tmpPaintCfg.toLinearRgb(tmpPaintLin)
            asm.applyPaint(false, tmpPaintLin[0], tmpPaintLin[1], tmpPaintLin[2], tmpPaintCfg.finish, texManager.whiteTexId)
        }
    }

    fun disconnectLan() {
        lan.disconnect()
        driftEffects.resetAllRemote()
        synchronized(remoteCopyLock) {
            hudRemoteCount = 0
        }
    }

    fun enterGarageMode() {
        gameMode = GameMode.GARAGE
        pendingEnterGarage = true
        pendingStartDrive = false
    }

    fun startDrivingMode() {
        gameMode = GameMode.DRIVING
        pendingStartDrive = true
        pendingEnterGarage = false
    }

    private fun obtainCarAssembly(carId: CarId): CarAssembly? {
        val idx = carId.index
        assemblyPool[idx]?.let { return it }
        val spec = CarCatalog.byId(carId)
        val loaded = try {
            CarAssembly.load(context.assets, texManager, spec)
        } catch (_: Throwable) {
            null
        }
        if (loaded != null) {
            assemblyPool[idx] = loaded
        }
        return loaded
    }

    private fun currentSpawnSlot(): Int {
        return if (lan.isActive && lan.localSlot in 0 until LocalMultiplayer.MAX_PLAYERS) lan.localSlot else -1
    }

    private fun loadSelectedCar(spec: CarSpec, releaseOldGlResources: Boolean = true) {
        // В одиночной игре освобождаем старые модели из пула; в LAN оставляем пул общим для соперников
        if (releaseOldGlResources && !lan.isActive) {
            for (i in assemblyPool.indices) {
                if (i != spec.id.index) {
                    assemblyPool[i]?.release(texManager)
                    assemblyPool[i] = null
                }
            }
        }
        carAssembly = null

        selectedCar = spec
        car.applyCarSpec(spec)
        sound.setCar(spec.id)
        exhaustFlame.setExhaustTips(spec.exhaustTipXs, spec.exhaustTipY, spec.exhaustTipZ, spec.exhaustFlameRadiusScale)
        orbitalCamera.setVehicleFraming(
            chaseDist = spec.chaseCamDist,
            garageDist = spec.garageCamDist,
            wheelZ = spec.wheelCamFocusZ,
            eyeLocalX = spec.fpvEyeX,
            eyeLocalY = spec.fpvEyeY,
            eyeLocalZ = spec.fpvEyeZ,
            eyePitchDeg = spec.fpvPitchDeg
        )

        carAssembly = try {
            loadError = null
            val existing = assemblyPool[spec.id.index]
            val asm = existing ?: CarAssembly.load(context.assets, texManager, spec).also {
                assemblyPool[spec.id.index] = it
            }
            car.applyWheelMounts(asm.wheelMounts)
            asm
        } catch (t: Throwable) {
            loadError = "GLB ERROR (${spec.displayName}): ${t.message}"
            null
        }
        car.reset(currentSpawnSlot())
        physicsAccumulator = 0f
        driftEffects.reset()
        sparksEffect.reset()
        exhaustFlame.reset()
        tuningDirty = false
        applyLocalTech(spec.id)
        applyActiveTuningTo(carAssembly, spec.id)
        carAssembly?.syncFromPhysics(car.physics, braking = false, reversing = false, headlightsOn = true, dt = 0.016f)
    }

    // === 1. ШЕЙДЕР НОЧНОГО НЕБА ТОКИО ===
    private val skyVS = """#version 300 es
layout(location = 0) in vec2 aPos;
out vec2 vNdc;
void main() {
    vNdc = aPos;
    gl_Position = vec4(aPos, 0.9999, 1.0);
}
"""

    private val skyFS = """#version 300 es
precision highp float;
in vec2 vNdc;
uniform vec3 uFwd;
uniform vec3 uRight;
uniform vec3 uUp;
uniform float uTanFov;
uniform float uAspect;
uniform float uTime;
uniform float uHdr;
uniform float uExposure;
uniform float uContrast;
uniform float uIsTouge;
out vec4 outColor;

float hash21(vec2 p) {
    p = fract(p * vec2(234.34, 435.345));
    p += dot(p, p + 34.23);
    return fract(p.x * p.y);
}

float noise2(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    float a = hash21(i);
    float b = hash21(i + vec2(1.0, 0.0));
    float c = hash21(i + vec2(0.0, 1.0));
    float d = hash21(i + vec2(1.0, 1.0));
    return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}

void main() {
    vec3 dir = normalize(uFwd + uRight * (vNdc.x * uAspect * uTanFov) + uUp * (vNdc.y * uTanFov));
    float y = clamp(dir.y, 0.0, 1.0);

    vec3 col;
    if (uIsTouge > 0.5) {
        // Атмосферное сумеречное небо японского горного перевала (без звёзд, луны и галактик):
        // холодный сине-серый верх и туман + тёплый оранжево-золотой свет уходящего заката у горизонта
        vec3 zenith = vec3(0.004, 0.011, 0.022);
        vec3 midSky = vec3(0.022, 0.048, 0.076);
        vec3 horizon = vec3(0.042, 0.076, 0.106);

        col = mix(horizon, midSky, pow(y, 0.48));
        col = mix(col, zenith, smoothstep(0.16, 0.72, y));

        // Тёплое оранжево-золотое зарево вдоль горизонта (ориентировано к закатной стороне перевала)
        vec2 sunAz = normalize(vec2(-0.58, 0.81));
        vec2 dirHor = normalize(dir.xz + vec2(0.0001));
        float sunAlign = clamp(dot(dirHor, sunAz) * 0.5 + 0.5, 0.0, 1.0);
        float sunsetGlow = exp(-y * 7.8) * (0.28 + 0.72 * sunAlign * sunAlign);
        float tightBand = exp(-y * 16.5) * (0.35 + 0.65 * pow(sunAlign, 3.0));
        col += vec3(0.30, 0.125, 0.032) * sunsetGlow + vec3(0.24, 0.10, 0.024) * tightBand;

        // Низкая полоса горной дымки и тёмные облака над хребтами
        if (y > 0.01) {
            vec2 cUv = dir.xz / (y + 0.28) * 0.48 + vec2(uTime * 0.0025, uTime * 0.0012);
            float c1 = noise2(cUv * 2.2);
            float c2 = noise2(cUv * 4.8 + vec2(5.3, 2.7));
            float cloud = smoothstep(0.38, 0.84, c1 * 0.62 + c2 * 0.38) * smoothstep(0.01, 0.24, y) * exp(-y * 1.9);
            vec3 mistCloud = mix(vec3(0.020, 0.042, 0.064), vec3(0.18, 0.088, 0.035), sunsetGlow * 0.85);
            col = mix(col, mistCloud, cloud * 0.42);
        }
    } else {
        // Настоящее почти чёрное городское ночное небо Японии (без звёзд, луны, галактик и космической дымки)
        vec3 zenith = vec3(0.0005, 0.0007, 0.0012);
        vec3 midSky = vec3(0.0014, 0.0018, 0.0030);
        vec3 horizon = vec3(0.0072, 0.0074, 0.0098);

        col = mix(horizon, midSky, pow(y, 0.42));
        col = mix(col, zenith, smoothstep(0.14, 0.72, y));

        // Едва заметное рассеянное ночное городское свечение прямо у линии горизонта (тёпло-нейтральный тон мегаполиса)
        float lowBand = exp(-y * 11.5);
        col += vec3(0.011, 0.0085, 0.0068) * lowBand;

        // Очень слабая тёмная фактура низких ночных облаков над городом (убирает плоский градиент, но остаётся почти чёрной)
        if (y > 0.015) {
            vec2 cUv = dir.xz / (y + 0.24) * 0.55 + vec2(uTime * 0.003, uTime * 0.0015);
            float c1 = noise2(cUv * 2.4);
            float c2 = noise2(cUv * 5.2 + vec2(7.1, 3.4));
            float cloud = smoothstep(0.42, 0.85, c1 * 0.65 + c2 * 0.35) * smoothstep(0.015, 0.22, y) * exp(-y * 2.2);
            vec3 darkOvercast = vec3(0.0055, 0.0058, 0.0075) + vec3(0.005, 0.004, 0.003) * lowBand;
            col = mix(col, darkOvercast, cloud * 0.35);
        }
    }

    if (uHdr < 0.5) {
        col *= uExposure;
        col = clamp((col * (2.51 * col + 0.03)) / (col * (2.43 * col + 0.59) + 0.14), 0.0, 1.0);
        col = clamp(pow(max(col, vec3(0.0)), vec3(uContrast)), 0.0, 1.0);
        col = pow(max(col, vec3(0.0)), vec3(1.0 / 2.2));
    }
    outColor = vec4(col, 1.0);
}
"""

    // === 2. ШЕЙДЕР МИРА: ПРИОРИТЕТ №1 GGX АСФАЛЬТ С МИКРОРЕЛЬЕФОМ + 6 ФАСАДОВ + ЧИТАЕМЫЕ УКАЗАТЕЛИ ===
    private val worldVS = """#version 300 es
uniform mat4 uVP;
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNrm;
layout(location = 2) in vec2 aUv;
out vec3 vWorld;
out vec3 vNrm;
out vec2 vUv;
void main() {
    vWorld = aPos;
    vNrm = aNrm;
    vUv = aUv;
    gl_Position = uVP * vec4(aPos, 1.0);
}
"""

    private val worldFS = """#version 300 es
precision highp float;
in vec3 vWorld;
in vec3 vNrm;
in vec2 vUv;

uniform vec3 uCam;
uniform float uTime;
uniform int uMatType;
uniform sampler2D uAlbedo;
uniform sampler2D uAux;
uniform sampler2D uNormalDetail;
uniform sampler2D uRoadNormal;
uniform sampler2D uRoadRough;
uniform float uUseRoadPbr;
uniform float uWetEnabled;
uniform float uMicroDetail;
uniform int uQualityTier;
uniform float uHdr;
uniform float uExposure;
uniform float uContrast;
uniform float uTunnelFactor;

uniform int uLampCount;
uniform int uNeonCount;
uniform vec3 uLamps[8];
uniform vec3 uLampCols[8];
uniform vec3 uNeonPos[6];
uniform vec3 uNeonCol[6];
uniform vec3 uHeadL;
uniform vec3 uHeadR;
uniform vec3 uHeadDir;
uniform vec3 uHeadLeft;
uniform vec3 uTailPos;
uniform float uBrake;
uniform float uReverse;
uniform vec3 uFlamePos;
uniform float uFlameInt;
uniform mat4 uLightVP;
uniform highp sampler2DShadow uShadowMap;
uniform float uShadowEnabled;
uniform float uShadowTexel;
uniform int uShadowPcfMode;
uniform float uIsTouge;

out vec4 outColor;

float hash21(vec2 p) {
    p = fract(p * vec2(127.1, 311.7));
    p += dot(p, p + 34.53);
    return fract(p.x * p.y);
}

const vec3 SUN_DIR = vec3(-0.360704, 0.721408, 0.591154);
const vec2 VOGEL_12[12] = vec2[12](
    vec2(-0.022243,  0.202909),
    vec2(-0.208992, -0.285171),
    vec2( 0.447632,  0.089213),
    vec2(-0.461848,  0.279935),
    vec2( 0.171738, -0.587798),
    vec2( 0.298957,  0.607419),
    vec2(-0.685695, -0.267375),
    vec2( 0.737118, -0.285758),
    vec2(-0.373136,  0.754389),
    vec2(-0.247851, -0.854539),
    vec2( 0.798989,  0.486433),
    vec2(-0.960438,  0.189453)
);

float calcShadow(vec3 worldPos, vec3 n) {
    if (uShadowEnabled < 0.5 || uShadowPcfMode <= 0) return 1.0;
    float ndl = max(dot(n, SUN_DIR), 0.0);
    float normalOff = mix(0.050, 0.015, ndl);
    vec4 ls = uLightVP * vec4(worldPos + n * normalOff, 1.0);
    vec3 proj = ls.xyz / max(ls.w, 0.0001) * 0.5 + 0.5;
    if (proj.z > 0.998 || proj.x < 0.01 || proj.x > 0.99 || proj.y < 0.01 || proj.y > 0.99) return 1.0;

    float bias = max(0.0010 * (1.0 - ndl), 0.00035);
    float refZ = proj.z - bias;
    float sum = 0.0;

    if (uShadowPcfMode == 1) {
        sum = texture(uShadowMap, vec3(proj.xy, refZ));
    } else if (uShadowPcfMode == 2) {
        vec2 t = vec2(uShadowTexel * 0.85);
        sum += texture(uShadowMap, vec3(proj.xy + vec2(-t.x, -t.y), refZ));
        sum += texture(uShadowMap, vec3(proj.xy + vec2( t.x, -t.y), refZ));
        sum += texture(uShadowMap, vec3(proj.xy + vec2(-t.x,  t.y), refZ));
        sum += texture(uShadowMap, vec3(proj.xy + vec2( t.x,  t.y), refZ));
        sum *= 0.25;
    } else {
        float filterR = uShadowTexel * 1.85;
        for (int i = 0; i < 12; i++) {
            sum += texture(uShadowMap, vec3(proj.xy + VOGEL_12[i] * filterR, refZ));
        }
        sum *= 0.0833333;
    }

    float edgeFade = smoothstep(0.01, 0.14, min(min(proj.x, 1.0 - proj.x), min(proj.y, 1.0 - proj.y)));
    return mix(1.0, sum, edgeFade);
}

float cookTorranceSpec(float ndh, float ndv, float ndl, float rough) {
    float a = max(rough * rough, 0.025);
    float a2 = a * a;
    float denomD = ndh * ndh * (a2 - 1.0) + 1.0;
    float D = a2 / (3.14159 * denomD * denomD + 0.0001);
    float k = (rough + 1.0);
    k = (k * k) * 0.125;
    float gv = ndv / (ndv * (1.0 - k) + k);
    float gl = ndl / (ndl * (1.0 - k) + k);
    return min((D * gv * gl) / (4.0 * ndv * ndl + 0.001), 3.6);
}

vec3 decodeFixtureColor(float codeU) {
    if (codeU < 0.15) return vec3(1.0, 0.84, 0.60);
    if (codeU < 0.35) return vec3(0.92, 0.96, 1.0);
    if (codeU < 0.55) return vec3(1.0, 0.54, 0.14);
    if (codeU < 0.75) return vec3(0.76, 0.88, 1.0);
    return vec3(1.0, 0.16, 0.14);
}

/**
 * Реалистичный проекторный ближний свет фар Silvia S15:
 * - Чёткая горизонтальная светотеневая граница (СТГ) со ступенькой вверх на левую обочину (японский стандарт)
 * - Яркое центральное пятно перед машиной + широкая засветка обочин вблизи + плавное затухание вдали (до 76м)
 * - Корректная реакция шероховатого асфальта под скользящим углом (дорога реально читается в луче фар!)
 */
float headlightBeam(vec3 worldPos, vec3 n, vec3 headPos, vec3 headFwd, vec3 headLeft, bool isRoadSurf) {
    vec3 toP = worldPos - headPos;
    float fwd = dot(toP, headFwd);
    if (fwd <= 0.25) return 0.0;
    float d2 = dot(toP, toP);
    if (d2 > 7056.0) return 0.0;
    float dist = sqrt(d2);

    float lat = dot(toP, headLeft);
    float latTan = lat / fwd;
    float vertTan = toP.y / fwd;

    // Мягкая естественная светотеневая граница (СТГ) со ступенькой на левую обочину без жёсткого обрыва
    float cutoffY = -0.018 + 0.046 * smoothstep(-0.06, 0.18, latTan);
    float topCutoff = 1.0 - smoothstep(cutoffY - 0.038, cutoffY + 0.044, vertTan);
    if (topCutoff <= 0.001) return 0.0;
    float bottomFade = smoothstep(-0.92, -0.12, vertTan);

    float coreH = 1.0 - smoothstep(0.06, 0.36, abs(latTan));
    float wideH = 1.0 - smoothstep(0.18, 0.76, abs(latTan));
    float hotV = smoothstep(cutoffY - 0.28, cutoffY - 0.02, vertTan);
    float nearFill = smoothstep(16.0, 3.0, dist) * (1.0 - smoothstep(0.14, 0.68, abs(latTan)));

    float pattern = (coreH * (0.96 + 0.62 * hotV) + wideH * 0.52 + nearFill * 0.28) * topCutoff * bottomFade;
    float rangeFade = smoothstep(84.0, 22.0, dist);
    float att = rangeFade / (1.28 + dist * 0.038 + dist * dist * 0.00120);

    vec3 dir = toP / max(dist, 0.001);
    float ndlRaw = max(dot(n, -dir), 0.0);
    // Каменная крошка асфальта мягко рассеивает свет фар под скользящим углом
    float ndl = isRoadSurf ? (0.34 + 0.66 * pow(ndlRaw, 0.28)) : ndlRaw;
    return pattern * att * ndl;
}

vec3 applyConcreteMicroBump(vec3 nIn, vec3 worldPos, float strength) {
    vec2 bUv = (abs(nIn.x) > 0.5) ? worldPos.zy : worldPos.xy;
    vec2 tilt = texture(uNormalDetail, bUv * 0.42).rg * 2.0 - 1.0;
    vec3 tAxis = normalize(cross(vec3(0.0, 1.0, 0.0), nIn) + vec3(0.0001, 0.0, 0.0));
    vec3 bAxis = cross(nIn, tAxis);
    return normalize(nIn + (tAxis * tilt.x + bAxis * tilt.y) * strength);
}

vec3 applyRoadPbrNormal(vec3 geomN, vec3 worldPos, vec2 uv, float strength) {
    vec3 dp1 = dFdx(worldPos);
    vec3 dp2 = dFdy(worldPos);
    vec2 duv1 = dFdx(uv);
    vec2 duv2 = dFdy(uv);
    vec3 dp2perp = cross(dp2, geomN);
    vec3 dp1perp = cross(geomN, dp1);
    vec3 T = dp2perp * duv1.x + dp1perp * duv2.x;
    vec3 B = dp2perp * duv1.y + dp1perp * duv2.y;
    float invMax = max(dot(T, T), dot(B, B));
    if (invMax < 1e-8) return geomN;
    float s = inversesqrt(invMax);
    mat3 tbn = mat3(T * s, B * s, geomN);
    vec3 mapN = texture(uRoadNormal, uv).xyz * 2.0 - 1.0;
    mapN.xy *= strength;
    float lenSq = dot(mapN, mapN);
    if (lenSq < 1e-5) return geomN;
    return normalize(tbn * (mapN * inversesqrt(lenSq)));
}

void main() {
    vec3 n = normalize(vNrm);
    if (!gl_FrontFacing) n = -n;
    vec3 toCam = uCam - vWorld;
    float camDist = length(toCam);
    vec3 viewDir = toCam / max(camDist, 0.0001);

    vec3 baseCol = vec3(0.08);
    vec3 emiCol = vec3(0.0);
    float rough = 0.68;
    float specStr = 0.20;
    float wetness = 0.0;
    float sparkle = 0.0;
    float paintMask = 0.0;

    if (uMatType == 0) {
        vec3 macroA = texture(uAux, vWorld.xz * 0.0078).rgb;
        vec3 macroB = texture(uAux, vWorld.xz * 0.025 + vec2(0.41, 0.73)).rgb;

        if (uUseRoadPbr > 0.5) {
            // Бесшовный PBR-материал мокрого асфальта (2048x2048, масштаб ~6м x 6м = 1:1 к реальному полотну)
            vec2 roadUv = vUv * vec2(3.5, 4.0);
            vec3 albTex = texture(uAlbedo, roadUv).rgb;
            float pbrRough = texture(uRoadRough, roadUv).r;

            // Калибровка под ночную атмосферу Токио + лёгкая мировая вариация без видимого тайлинга
            baseCol = pow(max(albTex, vec3(0.0)), vec3(2.2)) * 0.64;
            float toneMod = 0.80 + 0.36 * (macroA.g * 0.62 + macroB.g * 0.38);
            vec3 patchTint = mix(vec3(0.95, 0.98, 1.03), vec3(1.03, 1.00, 0.97), macroB.g);
            baseCol *= patchTint * toneMod;

            // Японская дорожная разметка поверх бесшовного PBR-асфальта (чёткая, с антиалиасингом fwidth)
            float fwU = max(fwidth(vUv.x) * 1.15, 0.0012);
            float u = vUv.x;
            float vF = fract(vUv.y);
            float centerL = (1.0 - smoothstep(0.00315 - fwU, 0.00315 + fwU, abs(u - 0.49265)));
            float centerR = (1.0 - smoothstep(0.00315 - fwU, 0.00315 + fwU, abs(u - 0.50735)));
            float amberLine = max(centerL, centerR);

            float edgeL = 1.0 - smoothstep(0.0050 - fwU, 0.0050 + fwU, abs(u - 0.037));
            float edgeR = 1.0 - smoothstep(0.0050 - fwU, 0.0050 + fwU, abs(u - 0.963));
            float dashMask = step(0.0625, vF) * step(vF, 0.3125) + step(0.5625, vF) * step(vF, 0.8125);
            float laneL = (1.0 - smoothstep(0.0048 - fwU, 0.0048 + fwU, abs(u - 0.256))) * dashMask;
            float laneR = (1.0 - smoothstep(0.0048 - fwU, 0.0048 + fwU, abs(u - 0.744))) * dashMask;
            float whiteLine = max(max(edgeL, edgeR), max(laneL, laneR));

            // Лёгкий естественный износ краски по фактуре шероховатости асфальта
            float paintWear = 0.80 + 0.20 * smoothstep(0.45, 0.74, pbrRough);
            float amberMask = amberLine * 0.92 * paintWear;
            float whiteMask = whiteLine * 0.90 * paintWear;
            paintMask = clamp(max(amberMask, whiteMask), 0.0, 1.0);
            vec3 amberCol = vec3(0.76, 0.34, 0.022);
            vec3 whiteCol = vec3(0.76, 0.79, 0.82);
            baseCol = mix(baseCol, whiteCol, whiteMask);
            baseCol = mix(baseCol, amberCol, amberMask);

            // Реалистичные лужи и влажная плёнка: локальная шероховатость PBR-карты + крупные лужи + бордюры
            float curbEdge = 1.0 - smoothstep(0.02, 0.20, min(u, 1.0 - u));
            float pbrWetDip = smoothstep(0.68, 0.44, pbrRough);
            float puddleMask = smoothstep(0.35, 0.68, macroA.r * 0.60 + macroB.r * 0.40 + pbrWetDip * 0.24);
            float tougeWetBonus = (uIsTouge > 0.5) ? 0.11 : 0.0;
            float rawWet = puddleMask * 0.86 + curbEdge * 0.28 + pbrWetDip * 0.24 + tougeWetBonus - 0.04;
            wetness = clamp(rawWet, 0.0, 0.94) * uWetEnabled * (1.0 - uTunnelFactor * 0.74) * (1.0 - paintMask * 0.48);

            // Настоящая карта нормалей PBR-асфальта (разглаживается водой внутри луж!)
            if (uMicroDetail > 0.5 && uQualityTier >= 1) {
                float baseNrmStr = (uQualityTier == 1) ? 0.85 : ((uQualityTier == 2) ? 1.10 : 1.25);
                float nrmStr = mix(baseNrmStr, 0.07, wetness * 0.92) * (1.0 - paintMask * 0.40);
                n = applyRoadPbrNormal(n, vWorld, roadUv, nrmStr);

                if (uQualityTier >= 3) {
                    float closeFade = clamp(1.0 - camDist / 34.0, 0.0, 1.0);
                    float spRaw = smoothstep(0.71, 0.78, pbrRough) * smoothstep(0.28, 0.44, albTex.r);
                    sparkle = spRaw * closeFade * (1.0 - wetness * 0.75) * (1.0 - paintMask) * 0.38;
                }
            }

            baseCol *= mix(1.0, 0.54, wetness);
            float dryRough = clamp(pbrRough * (0.94 + 0.22 * macroB.b), 0.32, 0.92);
            rough = mix(dryRough, 0.085, wetness);
            rough = mix(rough, 0.56, paintMask * (1.0 - wetness * 0.55));
            specStr = mix(0.30, 1.48, wetness);
        } else {
            vec3 albTex = texture(uAlbedo, vUv).rgb;
            baseCol = pow(max(albTex, vec3(0.0)), vec3(2.08));

            float maxC = max(max(albTex.r, albTex.g), albTex.b);
            paintMask = smoothstep(0.46, 0.66, maxC);

            float toneMod = 0.74 + 0.44 * (macroA.g * 0.62 + macroB.g * 0.38);
            vec3 patchTint = mix(vec3(0.95, 0.98, 1.03), vec3(1.03, 1.00, 0.97), macroB.g);
            baseCol *= mix(patchTint * toneMod, vec3(1.0), paintMask * 0.80);

            float curbEdge = 1.0 - smoothstep(0.02, 0.20, min(vUv.x, 1.0 - vUv.x));
            float puddleMask = smoothstep(0.36, 0.70, macroA.r * 0.62 + macroB.r * 0.38);
            float rawWet = puddleMask * 0.86 + curbEdge * 0.28 + macroB.g * 0.08 - 0.04;
            wetness = clamp(rawWet, 0.0, 0.93) * uWetEnabled * (1.0 - uTunnelFactor * 0.74) * (1.0 - paintMask * 0.46);

            if (uMicroDetail > 0.5 && uQualityTier >= 1) {
                vec3 nDet1 = texture(uNormalDetail, vWorld.xz * 0.22).rgb;
                float closeFade = clamp(1.0 - camDist / 38.0, 0.0, 1.0);
                vec2 microTilt;
                if (uQualityTier == 1) {
                    microTilt = (nDet1.rg * 2.0 - 1.0) * 0.52;
                    float gritMod = mix(1.0, 0.86 + 0.28 * nDet1.b, closeFade * (1.0 - paintMask * 0.72));
                    baseCol *= gritMod;
                } else {
                    vec3 nDet2 = texture(uNormalDetail, vWorld.xz * 0.68 + vec2(0.29, 0.61)).rgb;
                    vec3 nDet3 = (uQualityTier >= 3 && closeFade > 0.02)
                        ? texture(uNormalDetail, vWorld.xz * 1.75 + vec2(0.13, 0.47)).rgb
                        : nDet2;
                    microTilt = (nDet1.rg * 2.0 - 1.0) * 0.45
                        + (nDet2.rg * 2.0 - 1.0) * 0.35
                        + (nDet3.rg * 2.0 - 1.0) * (uQualityTier >= 3 ? 0.32 * closeFade : 0.0);
                    float gritHeight = nDet2.b * 0.55 + nDet3.b * 0.45;
                    float gritMod = mix(1.0, 0.76 + 0.48 * gritHeight, closeFade * (1.0 - paintMask * 0.72));
                    baseCol *= gritMod;
                    if (uQualityTier >= 3) {
                        float spRaw = smoothstep(0.76, 0.96, nDet3.b) * smoothstep(0.55, 0.90, nDet2.b);
                        sparkle = spRaw * closeFade * (1.0 - wetness * 0.75) * (1.0 - paintMask) * 0.46;
                    }
                }
                float bumpScale = mix(uQualityTier == 1 ? 0.26 : 0.36, 0.04, wetness) * (1.0 - paintMask * 0.45);
                n = normalize(vec3(microTilt.x * bumpScale, 1.0, microTilt.y * bumpScale));
            }

            baseCol *= mix(1.0, 0.56, wetness);
            float dryRough = mix(0.76, 0.92, macroB.b);
            rough = mix(dryRough, 0.10, wetness);
            specStr = mix(0.22, 1.42, wetness);
        }

    } else if (uMatType == 1) {
        vec3 albTex = texture(uAlbedo, vUv).rgb;
        float hGrad = mix(0.84, 1.04, smoothstep(0.0, 22.0, vWorld.y));
        baseCol = pow(max(albTex, vec3(0.0)), vec3(1.98)) * 0.84 * hGrad;
        if (uMicroDetail > 0.5 && uQualityTier >= 2 && camDist < 55.0) {
            n = applyConcreteMicroBump(n, vWorld, (uQualityTier >= 3 ? 0.18 : 0.12) * (1.0 - camDist / 55.0));
        }
        rough = 0.82;
        specStr = 0.15;

    } else if (uMatType == 2) {
        vec3 albTex = texture(uAlbedo, vUv).rgb;
        float wearMod = 0.88 + 0.22 * texture(uAux, vWorld.xz * 0.03).g;
        baseCol = pow(max(albTex, vec3(0.0)), vec3(1.92)) * wearMod * vec3(0.95, 0.99, 1.05);
        if (uMicroDetail > 0.5 && uQualityTier >= 2 && camDist < 48.0) {
            n = applyConcreteMicroBump(n, vWorld, (uQualityTier >= 3 ? 0.24 : 0.16) * (1.0 - camDist / 48.0));
        }
        rough = 0.82;
        specStr = 0.15;

    } else if (uMatType == 3) {
        vec3 albTex = texture(uAlbedo, vUv).rgb;
        float lum = dot(albTex, vec3(0.333));
        baseCol = vec3(0.062, 0.070, 0.085) * (0.76 + 0.48 * lum);
        rough = 0.34;
        specStr = 0.68;

    } else if (uMatType == 4) {
        vec3 albTex = texture(uAlbedo, vUv).rgb;
        baseCol = pow(max(albTex, vec3(0.0)), vec3(1.95)) * 0.84;
        rough = 0.44;
        specStr = 0.28;

    } else if (uMatType >= 5 && uMatType <= 12) {
        vec3 albTex = max(texture(uAlbedo, vUv).rgb, vec3(0.0));
        baseCol = albTex * albTex;

        vec2 bldCell = floor(vWorld.xz * 0.045);
        float bldSeed = hash21(bldCell);
        vec3 bldTint = mix(vec3(0.88, 0.92, 1.00), vec3(1.06, 1.02, 0.96), bldSeed);
        baseCol *= bldTint;

        bool isGlassFacade = (uMatType == 5 || uMatType == 8 || uMatType == 12);

        if (abs(n.y) < 0.55) {
            if (!isGlassFacade && uMicroDetail > 0.5 && uQualityTier >= 2 && camDist < 55.0) {
                n = applyConcreteMicroBump(n, vWorld, (uQualityTier >= 3 ? 0.14 : 0.10) * (1.0 - camDist / 55.0));
            }

            vec2 winGrid = (uMatType == 5 || uMatType == 8) ? vec2(16.0, 16.0)
                : ((uMatType == 10 || uMatType == 11) ? vec2(10.0, 12.0) : vec2(10.0, 14.0));
            vec2 cellId = floor(vUv * winGrid);

            vec2 pOff = vec2(0.0);
            if (uQualityTier >= 2) {
                vec3 tAxis = normalize(cross(vec3(0.0, 1.0, 0.0), n) + vec3(0.0001, 0.0, 0.0));
                float pScale = (uQualityTier >= 3) ? 0.012 : 0.009;
                pOff = clamp(vec2(dot(viewDir, tAxis), viewDir.y) * pScale, vec2(-0.009), vec2(0.009));
            }
            vec3 winEmi = texture(uAux, vUv - pOff).rgb;
            vec3 winLin = pow(max(winEmi, vec3(0.0)), vec3(1.95));

            float officeGroup = floor(cellId.x * 0.45);
            float winRnd = hash21(cellId + vec2(bldSeed * 37.0, bldSeed * 19.0));
            float grpRnd = hash21(vec2(officeGroup + bldSeed * 23.0, cellId.y + bldSeed * 41.0));
            float floorRnd = hash21(vec2(bldSeed * 53.0, cellId.y));
            float techFloorMask = step(0.14, floorRnd);

            float winActive = smoothstep(0.22, 0.50, winRnd * 0.55 + grpRnd * 0.45) * techFloorMask;
            float brightness = 0.42 + 0.58 * hash21(cellId * 1.7 + vec2(bldSeed * 11.0));

            vec3 tempShift = mix(vec3(1.06, 0.92, 0.76), vec3(0.82, 0.95, 1.10), fract(bldSeed * 7.3 + grpRnd * 0.55));
            float viewFade = 0.76 + 0.24 * max(dot(n, viewDir), 0.0);
            float facadeBoost = isGlassFacade ? 0.88 : 0.84;
            float groundBoost = (vWorld.y < 7.0) ? 1.24 : 1.0;
            emiCol = winLin * tempShift * winActive * brightness * viewFade * facadeBoost * groundBoost;

            // Тёмное ночное стекло отражает только реальный тёмный горизонт (не светится само в темноте!)
            vec3 refl = reflect(-viewDir, n);
            float ry = clamp(refl.y, -0.2, 1.0);
            float fres = pow(1.0 - max(dot(n, viewDir), 0.0), 3.0);
            vec3 glassSky = mix(vec3(0.012, 0.016, 0.025), vec3(0.004, 0.008, 0.018), clamp(ry, 0.0, 1.0));

            if (isGlassFacade) {
                baseCol = mix(baseCol, glassSky, 0.48 + 0.32 * fres);
                rough = 0.18;
                specStr = 0.90;
            } else {
                baseCol = mix(baseCol, glassSky, 0.16 * fres);
                rough = 0.66;
                specStr = 0.24;
            }
        } else {
            baseCol = vec3(0.042, 0.046, 0.054);
            rough = 0.86;
            specStr = 0.08;
        }

    } else if (uMatType == 13) {
        vec3 signTex = texture(uAlbedo, vUv).rgb;
        vec3 linSign = pow(max(signTex, vec3(0.0)), vec3(1.85));
        baseCol = linSign * 0.18;
        emiCol = linSign * 1.48;
        rough = 0.35;
        specStr = 0.16;

    } else if (uMatType == 14) {
        vec3 signTex = texture(uAlbedo, vUv).rgb;
        vec3 linSign = pow(max(signTex, vec3(0.0)), vec3(1.95));
        baseCol = linSign * 0.44;
        emiCol = linSign * 0.12;
        rough = 0.46;
        specStr = 0.14;

    } else if (uMatType == 15) {
        vec3 fc = decodeFixtureColor(vUv.x);
        baseCol = fc * 0.24;
        emiCol = fc * 2.15;

    } else if (uMatType == 16) {
        float pulse = 0.25 + 0.75 * pow(0.5 + 0.5 * sin(uTime * 3.1 + vWorld.x * 0.07 + vWorld.z * 0.05), 4.0);
        baseCol = vec3(0.25, 0.02, 0.02);
        emiCol = vec3(2.4, 0.10, 0.06) * pulse;

    } else if (uMatType == 17) {
        vec3 albTex = texture(uAlbedo, vUv).rgb;
        baseCol = pow(max(albTex, vec3(0.0)), vec3(1.98));
        float swWet = clamp(texture(uAux, vWorld.xz * 0.015).r - 0.35, 0.0, 0.65) * uWetEnabled;
        baseCol *= mix(1.0, 0.66, swWet);
        rough = mix(0.78, 0.22, swWet);
        specStr = mix(0.15, 0.70, swWet);

    } else if (uMatType == 18) {
        // Текстурированные первые этажи Японии: светящиеся витрины Konbini/Раменных/Кафе и матовые стальные рольставни гаражей
        vec3 albTex = texture(uAlbedo, vUv).rgb;
        baseCol = pow(max(albTex, vec3(0.0)), vec3(1.88));
        float lum = dot(albTex, vec3(0.299, 0.587, 0.114));
        bool isGarageShutter = (vUv.x < 0.25 && vUv.y > 0.50);
        float glowMask = isGarageShutter ? 0.0 : smoothstep(0.46, 0.82, lum);
        emiCol = baseCol * glowMask * 1.05;
        rough = isGarageShutter ? 0.52 : mix(0.48, 0.14, glowMask);
        specStr = isGarageShutter ? 0.58 : mix(0.28, 0.78, glowMask);

    } else if (uMatType == 19) {
        vec3 albTex = texture(uAlbedo, vUv).rgb;
        baseCol = pow(max(albTex, vec3(0.0)), vec3(2.00));
        if (uIsTouge > 0.5) {
            // Тёмный японский кедр и горная хвоя (глубокий холодно-зелёный силуэт в сине-сером тумане)
            baseCol *= vec3(0.58, 0.78, 0.86);
        }
        rough = 0.90;
        specStr = 0.06;

    } else if (uMatType == 20) {
        vec3 albTex = texture(uAlbedo, vUv).rgb;
        baseCol = pow(max(albTex, vec3(0.0)), vec3(2.00));
        float chWet = clamp(texture(uAux, vWorld.xz * 0.012).r - 0.40, 0.0, 0.60) * uWetEnabled;
        rough = mix(0.74, 0.20, chWet);
        specStr = mix(0.20, 0.78, chWet);

    } else if (uMatType == 21) {
        // БЕЛАЯ ЯПОНСКАЯ ДОРОЖНАЯ РАЗМЕТКА (ЗЕБРА ПЕШЕХОДНОГО ПЕРЕХОДА, СТОП-ЛИНИИ, СТАРТ)
        vec3 albTex = texture(uAlbedo, vUv).rgb;
        baseCol = pow(max(albTex, vec3(0.0)), vec3(1.85)) * 0.92;
        float mWet = clamp(texture(uAux, vWorld.xz * 0.012).r - 0.35, 0.0, 0.55) * uWetEnabled;
        baseCol *= mix(1.0, 0.78, mWet);
        paintMask = 0.95;
        rough = mix(0.68, 0.20, mWet);
        specStr = mix(0.22, 0.85, mWet);

    } else if (uMatType == 22) {
        // Оптимизированное трипланарное наложение горных скал и мха (вдали > 85м — 1 быстрый сэмпл вместо 12!)
        float macroScale = 0.068;
        vec3 rockSrgb;
        if (camDist > 85.0) {
            rockSrgb = texture(uAlbedo, vWorld.xz * macroScale).rgb;
        } else {
            vec3 triW = pow(abs(n), vec3(4.0));
            triW /= max(triW.x + triW.y + triW.z, 0.0001);
            vec2 uvX = vWorld.zy * macroScale;
            vec2 uvY = vWorld.xz * macroScale;
            vec2 uvZ = vWorld.xy * macroScale;
            rockSrgb = texture(uAlbedo, uvX).rgb * triW.x
                     + texture(uAlbedo, uvY).rgb * triW.y
                     + texture(uAlbedo, uvZ).rgb * triW.z;

            float detailFade = clamp(1.0 - camDist / 52.0, 0.0, 1.0);
            if (detailFade > 0.03 && uQualityTier >= 2) {
                float detScale = 0.23;
                vec2 detUv = (abs(n.y) > 0.65) ? vWorld.xz : ((abs(n.x) > abs(n.z)) ? vWorld.zy : vWorld.xy);
                vec3 rockDet = texture(uAlbedo, detUv * detScale + vec2(0.37, 0.19)).rgb;
                rockSrgb = mix(rockSrgb, rockSrgb * (0.64 + 0.82 * rockDet), detailFade * 0.68);
            }

            if (uMicroDetail > 0.5 && uQualityTier >= 1 && camDist < 62.0) {
                float nStr = ((uQualityTier >= 3) ? 0.55 : ((uQualityTier == 2) ? 0.42 : 0.30)) * (1.0 - camDist / 62.0);
                vec2 nxT = texture(uAux, uvX).rg * 2.0 - 1.0;
                vec2 nyT = texture(uAux, uvY).rg * 2.0 - 1.0;
                vec2 nzT = texture(uAux, uvZ).rg * 2.0 - 1.0;
                vec3 pert = vec3(0.0, nxT.y, nxT.x) * triW.x
                          + vec3(nyT.x, 0.0, nyT.y) * triW.y
                          + vec3(nzT.x, nzT.y, 0.0) * triW.z;
                n = normalize(n + pert * nStr);
            }
        }
        vec3 rockLin = pow(max(rockSrgb, vec3(0.0)), vec3(2.05));
        float macroVar = 0.88 + 0.24 * sin(vWorld.x * 0.029 + vWorld.z * 0.023) * cos(vWorld.y * 0.09);
        rockLin *= macroVar * vec3(0.86, 0.90, 0.96);

        float mossSlope = smoothstep(0.58, 0.86, n.y);
        float mossPatch = 0.52 + 0.48 * sin(vWorld.x * 0.065 - vWorld.z * 0.058);
        vec3 pineFloor = rockLin * vec3(0.46, 0.84, 0.50);
        baseCol = mix(rockLin, pineFloor, mossSlope * (0.45 + 0.42 * mossPatch));
        rough = mix(0.74, 0.88, mossSlope);
        specStr = mix(0.26, 0.14, mossSlope);
    }

    // === ГЛУБОКАЯ НОЧЬ БЕЗ СЕРОЙ ЗАСВЕТКИ + ЕСТЕСТВЕННЫЕ ГЛУБОКИЕ ТЕНИ ===
    float shadowFac = (uMatType == 15 || uMatType == 16) ? 1.0 : calcShadow(vWorld, n);
    float openSky = 1.0 - uTunnelFactor * 0.75;
    float hemi = 0.5 + 0.5 * n.y;

    // Атмосферная японская ночь: глубокая темнота на дороге, но читаемая 3D-архитектура зданий за счёт уличного отражённого света!
    bool isArchSurf = (uMatType == 1 || uMatType == 2 || uMatType == 3 || (uMatType >= 5 && uMatType <= 12) || uMatType == 17 || uMatType == 18 || uMatType == 19 || uMatType == 22);
    vec3 amb;
    vec3 light;
    if (uIsTouge > 0.5) {
        // Сумеречный горный перевал: холодный сине-серый свет неба + тёплый отсвет заката с горизонта
        vec3 tougeRoadAmb = mix(vec3(0.010, 0.018, 0.026), vec3(0.026, 0.044, 0.062), hemi);
        vec3 tougeEnvAmb = mix(vec3(0.012, 0.022, 0.032), vec3(0.032, 0.056, 0.078), hemi);
        amb = (isArchSurf ? tougeEnvAmb : tougeRoadAmb) * openSky;
        amb *= mix(isArchSurf ? 0.50 : 0.34, 1.0, shadowFac);
        amb += vec3(0.026, 0.017, 0.009) * uTunnelFactor;

        vec3 sunsetDir = normalize(vec3(-0.56, 0.20, 0.80));
        float sunsetDif = max(dot(n, sunsetDir), 0.0) * (isArchSurf ? 0.12 : 0.09) * openSky * shadowFac;
        float coolSkyDif = max(dot(n, SUN_DIR), 0.0) * (isArchSurf ? 0.11 : 0.07) * openSky * shadowFac;
        light = amb + vec3(0.95, 0.54, 0.22) * sunsetDif + vec3(0.55, 0.74, 0.92) * coolSkyDif;
    } else {
        vec3 roadAmb = mix(vec3(0.0055, 0.0062, 0.0092), vec3(0.013, 0.015, 0.022), hemi);
        vec3 archAmb = mix(vec3(0.016, 0.017, 0.022), vec3(0.028, 0.032, 0.044), hemi);
        // Мягкий отражённый свет ночных улиц, витрин и асфальта снизу на нижние этажи, балконы и навесы зданий
        float streetBounceMask = exp(-max(vWorld.y, 0.0) * 0.075) * (0.45 + 0.55 * (1.0 - max(n.y, 0.0)));
        vec3 streetBounce = isArchSurf ? (vec3(0.034, 0.028, 0.023) * streetBounceMask) : vec3(0.0);

        amb = ((isArchSurf ? archAmb : roadAmb) + streetBounce) * openSky;
        amb *= mix(isArchSurf ? 0.45 : 0.28, 1.0, shadowFac);
        amb += vec3(0.020, 0.017, 0.014) * uTunnelFactor;

        float dif = max(dot(n, SUN_DIR), 0.0) * (isArchSurf ? 0.14 : 0.08) * openSky * shadowFac;
        light = amb + vec3(0.70, 0.78, 0.92) * dif;
    }
    vec3 specTotal = vec3(0.0);

    float ndv = max(dot(n, viewDir), 0.001);
    float roadFres = 0.03 + 0.97 * pow(1.0 - ndv, 4.2);

    // 1. Уличные фонари (пропускаем цикл за 130м для снижения нагрузки на GPU на дальних горах)
    float groundShadowMod = (uMatType == 0 || uMatType == 17 || uMatType == 20 || uMatType == 21) ? mix(0.45, 1.0, shadowFac) : mix(0.82, 1.0, shadowFac);
    if (camDist < 130.0) {
    for (int i = 0; i < 8; i++) {
        if (i >= uLampCount) break;
        vec3 toL = uLamps[i] - vWorld;
        float d2 = dot(toL, toL);
        if (d2 >= 2500.0) continue;
        float dist = sqrt(max(d2, 0.01));
        float radialFade = smoothstep(50.0, 10.0, dist);
        vec3 lDir = toL / dist;
        // Направленный вниз плафон уличного фонаря: ярко под столбом, темно выше уровня ламп!
        float downCone = mix(smoothstep(-0.26, 0.36, lDir.y), 1.0, uTunnelFactor * 0.85);
        float att = (radialFade * downCone) / (1.0 + d2 * 0.0135);
        float ndl = max(dot(n, lDir), 0.0);
        vec3 lCol = uLampCols[i];
        light += lCol * ndl * att * 1.95 * groundShadowMod;

        if (ndl > 0.0) {
            vec3 hDir = normalize(lDir + viewDir);
            float ndh = max(dot(n, hDir), 0.0);
            float ct = cookTorranceSpec(ndh, ndv, ndl, rough);
            specTotal += lCol * ct * ndl * att * specStr * groundShadowMod * (uMatType == 0 ? (0.35 + 0.65 * roadFres) : 0.30);

            if (uMatType == 0 && wetness > 0.08) {
                vec3 hWet = normalize(lDir + viewDir * vec3(1.0, 0.28, 1.0));
                float streak = pow(max(dot(n, hWet), 0.0), 54.0);
                specTotal += lCol * streak * att * wetness * groundShadowMod * (0.48 + 0.48 * roadFres);
            }
            if (sparkle > 0.01) {
                specTotal += lCol * pow(ndh, 18.0) * att * sparkle * 0.85;
            }
        }
    }
    }

    // 2. До 6 ближайших вывесок, витрин Konbini/раменных и автоматов: освещают фасады, балконы, тротуары и отражаются в мокром асфальте!
    for (int i = 0; i < 6; i++) {
        if (i >= uNeonCount) break;
        vec3 toN = uNeonPos[i] - vWorld;
        float d2 = dot(toN, toN);
        if (d2 >= 1444.0) continue;
        float dist = sqrt(max(d2, 0.01));
        float nFade = smoothstep(38.0, 8.0, dist);
        float att = nFade / (1.0 + d2 * 0.013);
        vec3 nDir = toN / dist;
        float ndl = max(dot(n, nDir), 0.0);
        light += uNeonCol[i] * ndl * att * 0.92 * groundShadowMod;
        if (uMatType == 0 && wetness > 0.08) {
            vec3 hN = normalize(nDir + viewDir * vec3(1.0, 0.28, 1.0));
            float spN = pow(max(dot(n, hN), 0.0), 44.0);
            specTotal += uNeonCol[i] * spN * att * wetness * groundShadowMod * (0.62 + 0.56 * roadFres);
        }
    }

    // 3. Отражение неба и окружения в мокром асфальте (на Touge — чистое сумеречное небо + тёплое золото горизонта без городских пятен!)
    if (uMatType == 0 && wetness > 0.08) {
        vec3 streetRefl;
        if (uIsTouge > 0.5) {
            vec3 rDir = reflect(-viewDir, n);
            vec2 sunAz = normalize(vec2(-0.58, 0.81));
            float sAlign = clamp(dot(normalize(rDir.xz + vec2(0.0001)), sunAz) * 0.5 + 0.5, 0.0, 1.0);
            float horBand = exp(-max(rDir.y, 0.0) * 8.0);
            vec3 coolMistSky = mix(vec3(0.018, 0.036, 0.054), vec3(0.048, 0.086, 0.118), roadFres);
            vec3 warmSunsetRefl = vec3(0.18, 0.085, 0.025) * horBand * (0.25 + 0.75 * sAlign * sAlign);
            streetRefl = coolMistSky + warmSunsetRefl * shadowFac;
        } else {
            streetRefl = mix(vec3(0.004, 0.007, 0.014), vec3(0.020, 0.025, 0.036), roadFres);
            if (uQualityTier >= 2) {
                vec3 rDir = reflect(-viewDir, n);
                float az = atan(rDir.z, rDir.x + 0.0001);
                float cityMask = smoothstep(0.20, 0.04, abs(rDir.y));
                float winBand = pow(0.5 + 0.5 * sin(az * 28.0 + vWorld.x * 0.05), 3.0) *
                                pow(0.5 + 0.5 * sin(vWorld.z * 0.09 + rDir.y * 26.0), 2.0);
                float shopReflGain = (uQualityTier >= 3) ? 0.30 : 0.18;
                vec3 warmShopRefl = mix(vec3(0.24, 0.17, 0.09), vec3(0.12, 0.17, 0.24), 0.5 + 0.5 * sin(az * 7.0));
                streetRefl += warmShopRefl * cityMask * winBand * shopReflGain * shadowFac;
            }
        }
        float wetReflScale = (uQualityTier == 1) ? 0.65 : ((uQualityTier == 2) ? 0.90 : 1.08);
        specTotal += streetRefl * openSky * wetness * (0.16 + 0.84 * roadFres) * wetReflScale;
    }

    // 4. СБАЛАНСИРОВАННЫЕ ПЕРЕДНИЕ ФАРЫ (ранний выход за 84м экономит расчёт на далёких горах)
    if (camDist < 84.0) {
        bool isRoadLike = (uMatType == 0 || uMatType == 17 || uMatType == 20 || uMatType == 21);
        float headRaw = headlightBeam(vWorld, n, uHeadL, uHeadDir, uHeadLeft, isRoadLike)
                      + headlightBeam(vWorld, n, uHeadR, uHeadDir, uHeadLeft, isRoadLike);
        float headSum = headRaw / (1.0 + headRaw * 0.14);
        float retroBoost = (uMatType == 0 || uMatType == 21) ? (1.0 + paintMask * 0.55) : ((uMatType == 14) ? 1.32 : 1.0);
        vec3 headCol = vec3(0.95, 0.98, 1.0);
        light += headSum * headCol * 3.65 * retroBoost;
        if (uMatType == 0 && headSum > 0.005) {
            float wetBeamSheen = (0.04 + wetness * 0.24) * (0.35 + 0.65 * roadFres) + sparkle * 0.45;
            specTotal += headCol * headSum * wetBeamSheen;
        }
    }

    // 5. Задние фонари и стоп-сигналы (ранний выход за 20 м экономит расчёты по всему городу)
    vec3 toT = uTailPos - vWorld;
    float dt2 = dot(toT, toT);
    if (dt2 < 400.0) {
        float tailAtt = 1.0 / (1.0 + dt2 * 0.22);
        float tailBoost = mix(0.55, 2.55, uBrake);
        vec3 tailCol = mix(vec3(1.0, 0.036, 0.016), vec3(0.95, 0.92, 0.86), uReverse * 0.75);
        vec3 tailDir = toT * inversesqrt(max(dt2, 0.01));
        light += tailCol * max(dot(n, tailDir), 0.0) * tailAtt * tailBoost;
        if (uMatType == 0 && wetness > 0.08) {
            vec3 hT = normalize(tailDir + viewDir);
            float spT = pow(max(dot(n, hT), 0.0), 42.0);
            specTotal += tailCol * spT * tailAtt * tailBoost * wetness * 0.90;
        }
    }

    if (uFlameInt > 0.02) {
        vec3 toF = uFlamePos - vWorld;
        float df2 = dot(toF, toF);
        if (df2 < 256.0) {
            float fAtt = 1.0 / (1.0 + df2 * 0.36);
            vec3 fDir = toF * inversesqrt(max(df2, 0.01));
            vec3 blueCol = vec3(0.16, 0.56, 1.0);
            light += blueCol * max(dot(n, fDir), 0.0) * fAtt * uFlameInt * 1.9;
            if (uMatType == 0 && wetness > 0.08) {
                vec3 hF = normalize(fDir + viewDir);
                specTotal += blueCol * pow(max(dot(n, hF), 0.0), 36.0) * fAtt * uFlameInt * wetness * 1.35;
            }
        }
    }

    vec3 col = baseCol * light + specTotal + emiCol;
    if (uMatType == 14) {
        col = min(col, vec3(0.68));
    } else if (uMatType == 13) {
        // Сохраняем чёткую читаемость неоновых вывесок без пересвета в белое пятно
        float maxS = max(max(col.r, col.g), col.b);
        if (maxS > 2.10) col *= 2.10 / maxS;
    }

    if (uIsTouge > 0.5) {
        // Объёмный горный туман перевала Touge (чистые ближние скалы и асфальт, глубокая сине-серая дымка и закатный отсвет вдали)
        vec3 rayDir = -viewDir;
        vec2 sunAz = normalize(vec2(-0.58, 0.81));
        float sunScatter = clamp(dot(normalize(rayDir.xz + vec2(0.0001)), sunAz) * 0.5 + 0.5, 0.0, 1.0);
        vec3 mistBase = vec3(0.030, 0.064, 0.094);
        vec3 mistWarm = vec3(0.26, 0.12, 0.038) * (sunScatter * sunScatter) * smoothstep(-0.12, 0.14, rayDir.y);
        vec3 tougeFogCol = mistBase + mistWarm * 0.52;

        float relY = vWorld.y - uCam.y;
        float valleyPool = exp(-max(relY + 6.0, 0.0) * 0.052);
        float mistWisp = 0.89 + 0.22 * sin(vWorld.x * 0.022 + vWorld.z * 0.018 + uTime * 0.12);
        float fogDist = max(0.0, camDist - 18.0);
        float dens = mix(0.0028, 0.0074, valleyPool) * mistWisp;
        float f = 1.0 - exp(-fogDist * dens);
        float ridgeMist = (uMatType == 22 || uMatType == 19) ? (1.0 - exp(-max(0.0, camDist - 24.0) * 0.0026 * valleyPool)) * 0.22 : 0.0;
        col = mix(col, tougeFogCol, clamp(f + ridgeMist, 0.0, 0.94));
    } else {
        // Ночная воздушная перспектива города (без изменений!)
        vec3 horizonFog = vec3(0.0072, 0.0074, 0.0098);
        float heightAtt = exp(-max(vWorld.y, 0.0) * 0.006);
        float fogDensity = mix(0.0016, 0.0030, heightAtt);
        float fogDist = max(0.0, camDist - 22.0);
        float f = 1.0 - exp(-fogDist * fogDensity);
        col = mix(col, horizonFog, clamp(f, 0.0, 0.90));
    }

    if (uHdr < 0.5) {
        col *= uExposure;
        col = clamp((col * (2.51 * col + 0.03)) / (col * (2.43 * col + 0.59) + 0.14), 0.0, 1.0);
        col = clamp(pow(max(col, vec3(0.0)), vec3(uContrast)), 0.0, 1.0);
        col = pow(max(col, vec3(0.0)), vec3(1.0 / 2.2));
    }
    outColor = vec4(col, 1.0);
}
"""

    // === 3. ШЕЙДЕР NISSAN SILVIA S15 (ДВУХСЛОЙНЫЙ GGX МЕТАЛЛИК + CLEARCOAT + MICRO-FLAKE + TOKYO NIGHT IBL) ===
    private val modelVS = """#version 300 es
uniform mat4 uVP;
uniform mat4 uModel;
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNrm;
layout(location = 2) in vec2 aUv;
out vec3 vWorld;
out vec3 vLocalPos;
out vec3 vNrm;
out vec2 vUv;
void main() {
    vec4 w = uModel * vec4(aPos, 1.0);
    vWorld = w.xyz;
    vLocalPos = aPos;
    vNrm = mat3(uModel) * aNrm;
    vUv = aUv;
    gl_Position = uVP * w;
}
"""

    private val modelFS = """#version 300 es
precision highp float;
in vec3 vWorld;
in vec3 vLocalPos;
in vec3 vNrm;
in vec2 vUv;

// Полные PBR-карты glTF 2.0 + кубическая карта окружения Токио (OpenGL ES 3.0, texture units 0..7)
uniform sampler2D uTex;                // unit 0: Base Color (sRGB -> linear)
uniform float uHasTex;
uniform sampler2D uMetalRoughTex;      // unit 1: Metallic (B) + Roughness (G), LINEAR
uniform float uHasMetalRoughTex;
uniform sampler2D uNormalTex;          // unit 2: Tangent-space Normal Map, LINEAR
uniform float uHasNormalTex;
uniform float uNormalScale;
uniform highp sampler2DShadow uShadowMap; // unit 3: Shadow Map
uniform sampler2D uOcclusionTex;       // unit 4: Ambient Occlusion (R), LINEAR
uniform float uHasOcclusionTex;
uniform float uOcclusionStrength;
uniform sampler2D uEmissiveTex;        // unit 5: Emissive Map (sRGB -> linear)
uniform float uHasEmissiveTex;
uniform sampler2D uClearcoatRoughTex;  // unit 6: KHR_materials_clearcoat Roughness (G), LINEAR
uniform float uHasClearcoatRoughTex;
uniform vec2 uClearcoatUvScale;
uniform float uDetailUvScale;
uniform samplerCube uEnvCube;          // unit 7: GGX-Prefiltered Tokyo Night HDR Cubemap (4.0x range)
uniform float uEnvMaxMip;
uniform vec2 uEnvRot;                  // (roadTx, roadTz) — выравнивание отражений трассы и небоскрёбов по дороге

uniform float uIgnoreTexAlpha;
uniform int uAlphaMode;
uniform float uAlphaCutoff;
uniform vec3 uBaseColor;
uniform float uOpacity;
uniform float uMetallic;
uniform float uRoughness;
uniform float uClearcoat;
uniform float uClearcoatRoughness;
uniform vec3 uEmissive;
uniform vec3 uEmissiveBoost;
uniform float uUnlitNightMix;
uniform float uIsCarPaint;
uniform int uMatClass;                 // 0=std, 1=carPaint, 2=glass, 3=rubber, 4=bareMetal, 5=opticalLight
uniform float uFpvGlass;               // 1.0 только для стёкол кабины изнутри в виде от 1 лица
uniform float uIsTouge;                // 1.0 на горном перевале Touge
uniform float uCarGroundY;
uniform vec3 uFlamePos;
uniform float uFlameInt;
uniform vec3 uHeadL;
uniform vec3 uHeadR;
uniform vec3 uHeadDir;
uniform vec3 uHeadLeft;
uniform float uReceiveHeadlight;
uniform vec3 uTailPos;
uniform float uBrake;
uniform mat4 uLightVP;
uniform float uShadowEnabled;
uniform float uShadowTexel;
uniform int uShadowPcfMode;
uniform float uHdr;
uniform float uExposure;
uniform float uContrast;

uniform vec3 uCam;
uniform int uLampCount;
uniform int uNeonCount;
uniform int uQualityTier;
uniform float uTunnelFactor;
uniform vec3 uLamps[8];
uniform vec3 uLampCols[8];
uniform vec3 uNeonPos[6];
uniform vec3 uNeonCol[6];

out vec4 outColor;

const float PI = 3.14159265;

float hash21(vec2 p) {
    p = fract(p * vec2(127.1, 311.7));
    p += dot(p, p + 34.53);
    return fract(p.x * p.y);
}

float hash31(vec3 p) {
    p = fract(p * 0.1031);
    p += dot(p, p.yzx + 33.33);
    return fract((p.x + p.y) * p.z);
}

vec3 srgbToLinear(vec3 c) {
    vec3 lo = c / 12.92;
    vec3 hi = pow(max((c + 0.055) / 1.055, vec3(0.0)), vec3(2.4));
    return mix(lo, hi, step(vec3(0.04045), c));
}

// === Физически обоснованная BRDF Cook-Torrance (GGX + Smith Geometry + Schlick Fresnel) ===
float distributionGGX(float ndh, float alpha) {
    float a2 = alpha * alpha;
    float d = ndh * ndh * (a2 - 1.0) + 1.0;
    return a2 / (PI * d * d + 0.0001);
}

float geometrySmithGGX(float ndv, float ndl, float rough) {
    float r = rough + 1.0;
    float k = (r * r) * 0.125;
    float gv = ndv / (ndv * (1.0 - k) + k);
    float gl = ndl / (ndl * (1.0 - k) + k);
    return gv * gl;
}

vec3 fresnelSchlick(float cosTheta, vec3 F0) {
    float t = clamp(1.0 - cosTheta, 0.0, 1.0);
    float t2 = t * t;
    return F0 + (vec3(1.0) - F0) * (t2 * t2 * t);
}

vec3 fresnelSchlickRoughness(float cosTheta, vec3 F0, float rough) {
    float t = clamp(1.0 - cosTheta, 0.0, 1.0);
    float t2 = t * t;
    return F0 + (max(vec3(1.0 - rough), F0) - F0) * (t2 * t2 * t);
}

// Вычисление касательного базиса (cotangent frame) через dFdx/dFdy (ядро OpenGL ES 3.0)
vec3 applyNormalMap(vec3 geomN, vec3 worldPos, vec2 uv) {
    vec3 dp1 = dFdx(worldPos);
    vec3 dp2 = dFdy(worldPos);
    vec2 duv1 = dFdx(uv);
    vec2 duv2 = dFdy(uv);

    vec3 dp2perp = cross(dp2, geomN);
    vec3 dp1perp = cross(geomN, dp1);
    vec3 T = dp2perp * duv1.x + dp1perp * duv2.x;
    vec3 B = dp2perp * duv1.y + dp1perp * duv2.y;

    float invMax = max(dot(T, T), dot(B, B));
    if (invMax < 1e-8) return geomN;
    float s = inversesqrt(invMax);
    mat3 tbn = mat3(T * s, B * s, geomN);

    vec3 mapN = texture(uNormalTex, uv).xyz * 2.0 - 1.0;
    mapN.xy *= uNormalScale;
    float lenSq = dot(mapN, mapN);
    if (lenSq < 1e-5) return geomN;
    return normalize(tbn * (mapN * inversesqrt(lenSq)));
}

// Выборка предварительно отфильтрованной GGX-кубмапы ночного Токио/Shutoku (HDR 4.0x, выровнена по трассе!)
vec3 sampleCarEnv(vec3 refl, vec3 worldPos, float rough, float tunnelFac) {
    // Поворачиваем вектор отражения в локальный коридор трассы Shutoku (огни эстакады всегда идут вдоль дороги!)
    vec3 envDir = vec3(
        refl.x * uEnvRot.y - refl.z * uEnvRot.x,
        refl.y,
        refl.x * uEnvRot.x + refl.z * uEnvRot.y
    );
    // Линейная шкала mip-уровней соответствует сферической GGX-свёртке в CityTextures
    float mip = clamp(rough * uEnvMaxMip, 0.0, uEnvMaxMip);
    vec3 raw = textureLod(uEnvCube, envDir, mip).rgb;
    vec3 env = pow(max(raw, vec3(0.0)), vec3(2.2)) * 4.0;

    // В тоннеле заменяем открытое небо приглушёнными потолочными LED-лентами
    if (tunnelFac > 0.04) {
        float sharp = clamp(1.0 - rough * 1.1, 0.0, 1.0);
        float ov = smoothstep(0.30, 0.90, envDir.y);
        float sTun = pow(0.5 + 0.5 * sin((worldPos.x * 0.28 + worldPos.z * 0.28) + envDir.x * 2.0), mix(5.0, 20.0, sharp));
        vec3 tunEnv = vec3(0.015, 0.013, 0.012) + vec3(0.95, 0.78, 0.54) * ov * sTun * (0.22 + 0.30 * sharp);
        env = mix(env, tunEnv, tunnelFac * 0.80);
    }
    return env;
}

float propHeadlightBeam(vec3 worldPos, vec3 n, vec3 headPos, vec3 headFwd, vec3 headLeft) {
    vec3 toP = worldPos - headPos;
    float fwd = dot(toP, headFwd);
    if (fwd <= 0.35) return 0.0;
    float d2 = dot(toP, toP);
    if (d2 > 6084.0) return 0.0;
    float dist = sqrt(d2);
    float latTan = dot(toP, headLeft) / fwd;
    float vertTan = toP.y / fwd;
    float cutoffY = -0.018 + 0.046 * smoothstep(-0.06, 0.18, latTan);
    float topCutoff = 1.0 - smoothstep(cutoffY - 0.036, cutoffY + 0.042, vertTan);
    if (topCutoff <= 0.001) return 0.0;
    float coreH = 1.0 - smoothstep(0.06, 0.34, abs(latTan));
    float wideH = 1.0 - smoothstep(0.18, 0.72, abs(latTan));
    float rangeFade = smoothstep(78.0, 20.0, dist);
    float att = rangeFade / (1.65 + dist * 0.055 + dist * dist * 0.0018);
    vec3 dir = toP / max(dist, 0.001);
    return (coreH * 0.95 + wideH * 0.42) * topCutoff * att * max(dot(n, -dir), 0.0);
}

const vec3 SUN_DIR = vec3(-0.360704, 0.721408, 0.591154);
const vec2 VOGEL_8[8] = vec2[8](
    vec2(-0.012291,  0.249698),
    vec2(-0.276444, -0.333285),
    vec2( 0.553800,  0.076192),
    vec2(-0.544069,  0.376150),
    vec2( 0.166789, -0.731219),
    vec2( 0.410097,  0.720639),
    vec2(-0.857926, -0.276519),
    vec2( 0.880170, -0.403485)
);
const vec2 VOGEL_12[12] = vec2[12](
    vec2(-0.022243,  0.202909),
    vec2(-0.208992, -0.285171),
    vec2( 0.447632,  0.089213),
    vec2(-0.461848,  0.279935),
    vec2( 0.171738, -0.587798),
    vec2( 0.298957,  0.607419),
    vec2(-0.685695, -0.267375),
    vec2( 0.737118, -0.285758),
    vec2(-0.373136,  0.754389),
    vec2(-0.247851, -0.854539),
    vec2( 0.798989,  0.486433),
    vec2(-0.960438,  0.189453)
);

float calcModelShadow(vec3 worldPos, vec3 n, bool isVehicleMesh) {
    if (uShadowEnabled < 0.5 || uShadowPcfMode <= 0) return 1.0;
    float ndl = max(dot(n, SUN_DIR), 0.0);
    float normalOff = isVehicleMesh ? mix(0.014, 0.0035, ndl) : mix(0.045, 0.015, ndl);
    vec4 ls = uLightVP * vec4(worldPos + n * normalOff, 1.0);
    vec3 proj = ls.xyz / max(ls.w, 0.0001) * 0.5 + 0.5;
    if (proj.z > 0.998 || proj.x < 0.01 || proj.x > 0.99 || proj.y < 0.01 || proj.y > 0.99) return 1.0;
    float bias = isVehicleMesh
        ? max(0.00068 * (1.0 - ndl), 0.00020)
        : max(0.0014 * (1.0 - ndl), 0.0005);
    float refZ = proj.z - bias;
    float sum = 0.0;
    if (uShadowPcfMode == 1) {
        return texture(uShadowMap, vec3(proj.xy, refZ));
    } else if (uShadowPcfMode == 2) {
        float filterR = uShadowTexel * (isVehicleMesh ? 1.05 : 1.25);
        for (int i = 0; i < 8; i++) {
            sum += texture(uShadowMap, vec3(proj.xy + VOGEL_8[i] * filterR, refZ));
        }
        return sum * 0.125;
    } else {
        float filterR = uShadowTexel * (isVehicleMesh ? 1.45 : 1.85);
        for (int i = 0; i < 12; i++) {
            sum += texture(uShadowMap, vec3(proj.xy + VOGEL_12[i] * filterR, refZ));
        }
        return sum * 0.0833333;
    }
}

// Двухслойная автомобильная BRDF (Cook-Torrance GGX + Multi-Scatter + Karis Representative-Point Area Reflection + Clearcoat)
// Инварианты (ndv, reflBase, reflCc, fCcOut) вынесены из цикла — идентичный результат без лишних вычислений!
void evalPbrLight(
    vec3 toLight,
    float lightDist,
    float lightRadius,
    vec3 radiance,
    vec3 n,
    vec3 ccN,
    vec3 viewDir,
    float ndv,
    vec3 reflBase,
    vec3 reflCc,
    float fCcOut,
    vec3 albedo,
    vec3 F0,
    vec3 multiScatter,
    float metallic,
    float rough,
    float alpha,
    float cc,
    float ccAlpha,
    bool evalClearcoat,
    float flake,
    inout vec3 outDiff,
    inout vec3 outSpec
) {
    vec3 lDir = toLight / max(lightDist, 0.001);
    float ndl = max(dot(n, lDir), 0.0);
    float ccNdlRaw = max(dot(ccN, lDir), 0.0);
    if (ndl <= 0.0001 && ccNdlRaw <= 0.0001) return;

    float areaSpread = clamp(lightRadius / (2.0 * max(lightDist, 0.8)), 0.0, 0.28);

    vec3 lSpecBase = lDir;
    if (lightRadius > 0.05) {
        vec3 cToRay = dot(toLight, reflBase) * reflBase - toLight;
        vec3 closest = toLight + cToRay * clamp(lightRadius / max(length(cToRay), 1e-4), 0.0, 1.0);
        lSpecBase = normalize(closest);
    }
    vec3 hBase = normalize(lSpecBase + viewDir);
    float ndh = max(dot(n, hBase), 0.0);
    float hdv = max(dot(hBase, viewDir), 0.0);
    float ndlSpec = max(dot(n, lSpecBase), 0.0);

    float alphaBase = clamp(alpha + areaSpread * 0.72, 0.003, 1.0);
    float normBase = alpha / alphaBase;
    normBase *= normBase;

    vec3 F = fresnelSchlick(hdv, F0);
    float D = distributionGGX(ndh, alphaBase) * normBase;
    float G = geometrySmithGGX(ndv, max(ndlSpec, 0.001), rough);
    float flakeMask = flake * smoothstep(0.55, 0.96, ndh);
    vec3 specBase = min((D * G) / (4.0 * ndv * max(ndlSpec, 0.001) + 0.001), 4.0) * F * multiScatter * (1.0 + flakeMask * 0.55);

    vec3 kD = (vec3(1.0) - F) * (1.0 - metallic);
    vec3 diffBase = kD * albedo;

    if (evalClearcoat && cc > 0.02) {
        vec3 lSpecCc = lDir;
        if (lightRadius > 0.05) {
            vec3 cToRayCc = dot(toLight, reflCc) * reflCc - toLight;
            vec3 closestCc = toLight + cToRayCc * clamp(lightRadius / max(length(cToRayCc), 1e-4), 0.0, 1.0);
            lSpecCc = normalize(closestCc);
        }
        vec3 hCc = normalize(lSpecCc + viewDir);
        float ccNdl = max(dot(ccN, lSpecCc), 0.0);
        float ccNdh = max(dot(ccN, hCc), 0.0);
        float ccHdv = max(dot(hCc, viewDir), 0.0);
        float ccLdh = max(dot(lSpecCc, hCc), 0.001);
        float fc1 = 1.0 - ccHdv;
        float fc2 = fc1 * fc1;
        float fCc = (0.04 + 0.96 * (fc2 * fc2 * fc1)) * cc;

        float alphaCc = clamp(ccAlpha + areaSpread * 0.52, 0.0018, 1.0);
        float normCc = ccAlpha / alphaCc;
        normCc *= normCc;
        float dCcCore = distributionGGX(ccNdh, alphaCc) * normCc;

        float alphaCcWide = clamp(ccAlpha * 4.2 + areaSpread * 1.15, 0.032, 1.0);
        float normCcWide = ccAlpha / alphaCcWide;
        normCcWide *= normCcWide;
        float dCcWide = distributionGGX(ccNdh, alphaCcWide) * normCcWide;

        float dCc = dCcCore * 0.82 + dCcWide * 0.24;
        float vCc = 0.25 / max(ccLdh * ccLdh, 0.06);
        float specCc = min(dCc * vCc * fCc, 3.8);
        float baseTrans = (1.0 - fCc) * (1.0 - fCcOut * 0.55);
        outDiff += radiance * diffBase * baseTrans * ndl;
        outSpec += radiance * (specBase * baseTrans * ndlSpec + vec3(specCc) * ccNdl);
    } else {
        outDiff += radiance * diffBase * ndl;
        outSpec += radiance * specBase * ndlSpec;
    }
}

void main() {
    vec3 geomN = normalize(vNrm);
    if (!gl_FrontFacing) geomN = -geomN;
    vec3 viewDir = normalize(uCam - vWorld);

    // Быстрый путь для лобового/боковых стёкол изнутри в виде от 1 лица:
    // убирает 12-tap тени и 14 тяжёлых PBR-ламп на 100% экрана (устраняет падение до 10-15 FPS в 1-м лице!)
    if (uFpvGlass > 0.5) {
        float ndvG = max(dot(geomN, viewDir), 0.001);
        float fg1 = 1.0 - ndvG;
        float fg2 = fg1 * fg1;
        float fresG = 0.03 + 0.36 * (fg2 * fg2 * fg1);
        vec3 reflG = reflect(-viewDir, geomN);
        vec3 envG = sampleCarEnv(reflG, vWorld, 0.04, uTunnelFactor);
        vec3 colG = uBaseColor * 0.04 + envG * (fresG * 0.28);
        if (uHdr < 0.5) {
            colG *= uExposure;
            colG = clamp((colG * (2.51 * colG + 0.03)) / (colG * (2.43 * colG + 0.59) + 0.14), 0.0, 1.0);
            colG = pow(max(colG, vec3(0.0)), vec3(1.0 / 2.2));
        }
        outColor = vec4(colG, clamp(uOpacity + fresG * 0.22, 0.04, 0.34));
        return;
    }

    bool isVehicle = (uReceiveHeadlight < 0.5);

    // 1. Base Color (sRGB -> Linear) и альфа
    vec4 tex = (uHasTex > 0.5) ? texture(uTex, vUv) : vec4(1.0);
    float alpha = (uIgnoreTexAlpha > 0.5) ? uOpacity : (tex.a * uOpacity);
    if (uAlphaMode == 1 && alpha < uAlphaCutoff) discard;

    vec3 albedo = uBaseColor * ((uHasTex > 0.5) ? srgbToLinear(tex.rgb) : vec3(1.0));

    bool isCarPaint = (uMatClass == 1) || (uIsCarPaint > 0.5);
    bool isGlass = (uMatClass == 2);
    bool isRubber = (uMatClass == 3);
    bool isBareMetal = (uMatClass == 4);
    bool isOpticalLight = (uMatClass == 5);
    bool isTrimPlastic = (uMatClass == 6);

    // 2. Metallic-Roughness Map (glTF 2.0: G = Roughness, B = Metallic, строго LINEAR; масштабируется uDetailUvScale для микро-зерна автокраски)
    vec2 detUv = vUv * max(uDetailUvScale, 0.01);
    float metallic = uMetallic;
    float rough = uRoughness;
    if (uHasMetalRoughTex > 0.5) {
        vec4 mrSample = texture(uMetalRoughTex, detUv);
        rough *= mrSample.g;
        metallic *= mrSample.b;
    }
    metallic = clamp(metallic, 0.0, 1.0);
    rough = clamp(rough, 0.038, 0.98);

    // 3. Normal Map (glTF 2.0 tangent-space, LINEAR, активна на MED / HIGH / ULTRA)
    // По спецификации KHR_materials_clearcoat (как в car_painting_shader):
    // для автокраски нормал-мапа микро-зерна действует на базовый металлический слой (n),
    // а верхний прозрачный лак Clearcoat остаётся оптически гладким (ccN = geomN)!
    vec3 n = (uHasNormalTex > 0.5 && uQualityTier >= 1)
        ? applyNormalMap(geomN, vWorld, detUv)
        : geomN;
    vec3 ccN = (!isCarPaint && uHasNormalTex > 0.5 && uQualityTier >= 1)
        ? normalize(mix(geomN, n, 0.22))
        : geomN;

    // 4. Ambient Occlusion Map (glTF 2.0: R = AO, LINEAR) + затенение вблизи асфальта под порогами/арками/шинами
    float ao = 1.0;
    if (uHasOcclusionTex > 0.5) {
        float aoSample = texture(uOcclusionTex, vUv).r;
        ao = clamp(1.0 + uOcclusionStrength * (aoSample - 1.0), 0.14, 1.0);
    }
    float heightAboveRoad = max(vWorld.y - uCarGroundY, 0.0);
    float groundProxAo = isVehicle
        ? mix(0.42, 1.0, smoothstep(0.02, 0.44, heightAboveRoad))
        : 1.0;
    // Для резины шин — дополнительное естественное затемнение нижней части, контактирующей с мокрым асфальтом
    if (isVehicle && uMatClass == 3) {
        groundProxAo *= mix(0.62, 1.0, smoothstep(0.01, 0.22, heightAboveRoad));
    }
    float totalAo = ao * groundProxAo;

    // 5. Геометрический Specular Anti-Aliasing (Toksvig/Kaplanyan): сглаживает рёбра панелей без замыливания плоскостей
    vec3 dndu = dFdx(geomN);
    vec3 dndv = dFdy(geomN);
    float geomVar = clamp(max(dot(dndu, dndu), dot(dndv, dndv)) * 0.14, 0.0, 0.065);

    // 6. Clearcoat (KHR_materials_clearcoat) + тонкая фактура лака на ULTRA
    float cc = clamp(uClearcoat, 0.0, 1.0);
    float ccRough = uClearcoatRoughness;
    if (uHasClearcoatRoughTex > 0.5 && uQualityTier >= 2) {
        float ccMap = texture(uClearcoatRoughTex, vUv * uClearcoatUvScale).g;
        ccRough = mix(ccRough * 0.55, ccRough * 1.02, ccMap);
    }
    float effRough = sqrt(clamp(rough * rough + geomVar * 0.52, 0.0014, 0.96));
    float effCcRough = sqrt(clamp(ccRough * ccRough + geomVar * 0.32, 0.0008, 0.80));
    float alphaRough = max(effRough * effRough, 0.0024);
    float ccAlpha = max(effCcRough * effCcRough, 0.0010);

    float ndv = max(dot(n, viewDir), 0.001);
    float ccNdv = max(dot(ccN, viewDir), 0.001);

    // Слой 1 (Пигмент и глубина лака): преломление Снеллиуса (IOR=1.5) + поглощение Beer-Lambert + металлик-флоп
    // Чистый насыщенный цвет металлической базы (как в car_painting_shader) без выбеливания и пластика!
    vec3 paintAlbedo = albedo;
    if (isCarPaint) {
        float cosIn = sqrt(max(0.05, 1.0 - (1.0 - ccNdv * ccNdv) * 0.4444));
        float opticalDepth = clamp((1.0 / cosIn) - 1.0, 0.0, 1.2);
        vec3 beerDeep = pow(max(albedo, vec3(0.001)), vec3(1.0 + 0.48 * opticalDepth));
        float flop = pow(ndv, 0.50);
        paintAlbedo = beerDeep * mix(0.72, 1.22, flop);
    }

    // Физический F0: для тёмного/чёрного автометаллика учитываем реальный графитово-серебристый отблеск микро-хлопьев,
    // чтобы чёрный лак сверкал глубокими отражениями, а не проваливался в тусклый пластик!
    float dielecF0 = isRubber ? 0.022 : (isTrimPlastic ? 0.036 : 0.040);
    vec3 paintMetalF0 = max(paintAlbedo, vec3(0.052, 0.056, 0.066));
    vec3 F0 = isCarPaint
        ? mix(vec3(0.040), paintMetalF0, metallic)
        : mix(vec3(dielecF0), paintAlbedo, metallic);
    // Multi-scattering компенсация (Turquin): сохраняет яркость и чистоту высокого металлика (~0.96, rough ~0.247)
    vec3 multiScatter = vec3(1.0) + F0 * (isCarPaint ? (0.42 * effRough) : (0.30 * effRough));

    float fp1 = 1.0 - ccNdv;
    float fp2 = fp1 * fp1;
    float fresPow = fp2 * fp2 * fp1;
    // Глубокий керамический полиуретановый Clearcoat (IOR=1.56): 5% в лоб -> ~94% на скользящих гранях крыльев
    float ccF0 = isCarPaint ? 0.050 : 0.040;
    float ccFresEnv = (ccF0 + (0.91 - effCcRough * 0.52) * fresPow) * cc;
    float fCcOut = (0.04 + 0.96 * fresPow) * cc;
    vec3 envFresnel = fresnelSchlickRoughness(ndv, F0, effRough);
    // Lagarde specular occlusion: гасит ложные отражения в глубоких зазорах, арках и под днищем
    float specOcc = clamp(pow(ndv + totalAo, exp2(-16.0 * effRough - 1.0)) - 1.0 + totalAo, 0.12, 1.0);

    // 7. Непрямое ночное освещение + предфильтрованная GGX-кубмапа Токио/Shutoku (IBL)
    float openSky = 1.0 - uTunnelFactor * 0.68;
    float hemi = 0.5 + 0.5 * n.y;
    float carShadow = calcModelShadow(vWorld, geomN, isVehicle);
    vec3 amb = mix(vec3(0.011, 0.012, 0.016), vec3(0.027, 0.033, 0.054), hemi) * openSky;
    amb *= mix(isVehicle ? 0.34 : 0.42, 1.0, carShadow);
    amb += vec3(0.024, 0.020, 0.016) * uTunnelFactor;

    // Пропускание света сквозь верхний слой лака внутрь базового покрытия (энергетическая сохранность)
    float ccTrans = 1.0 - ccFresEnv;
    float glassDiffCut = isGlass ? 0.12 : 1.0;
    vec3 kDEnv = (vec3(1.0) - envFresnel) * (1.0 - metallic) * ccTrans * glassDiffCut;
    vec3 diffTotal = kDEnv * paintAlbedo * amb * totalAo;
    if (isCarPaint) {
        // Тонкая подложка пигмента в глубокой тени, чтобы высокий metallic=0.96 не проваливался в чёрный в тоннелях
        diffTotal += paintAlbedo * amb * totalAo * ccTrans * 0.08;
    }
    vec3 specTotal = vec3(0.0);

    // Слой 2 (Отражения металлической базы с реальным микро-зерном normal/roughness из car_painting_shader)
    vec3 refl = reflect(-viewDir, n);
    vec3 envCol = sampleCarEnv(refl, vWorld, effRough, uTunnelFactor);
    float envBaseGain = isBareMetal ? 1.02 : (isCarPaint ? 1.04 : (isRubber ? 0.22 : (isTrimPlastic ? 0.36 : 0.56)));
    float reflHorizonOcc = isVehicle ? mix(0.54, 1.0, smoothstep(-0.42, 0.06, refl.y)) : 1.0;
    specTotal += envCol * envFresnel * multiScatter * specOcc * reflHorizonOcc * ccTrans * envBaseGain;

    vec3 ccRefl = reflect(-viewDir, ccN);
    // Слой 3 (Независимый кристально-гладкий верхний слой лака Clearcoat по геометрической нормали ccN!)
    if (cc > 0.03) {
        vec3 ccEnv = sampleCarEnv(ccRefl, vWorld, effCcRough, uTunnelFactor);
        if (isCarPaint && uQualityTier >= 2) {
            vec3 ccEnvGlow = sampleCarEnv(ccRefl, vWorld, clamp(effCcRough * 3.2, 0.12, 0.28), uTunnelFactor);
            ccEnv = ccEnv * 0.92 + ccEnvGlow * 0.15;
        }
        float ccHorOcc = isVehicle ? mix(0.58, 1.0, smoothstep(-0.36, 0.06, ccRefl.y)) : 1.0;
        float ccGain = (uQualityTier >= 3) ? 1.22 : ((uQualityTier == 2) ? 1.06 : ((uQualityTier == 1) ? 0.86 : 0.62));
        if (isGlass) ccGain *= 1.06;
        specTotal += ccEnv * ccFresEnv * ccGain * ccHorOcc * mix(0.48, 1.0, totalAo);
    }

    // Матовая бархатистость резины шин на скользящих углах
    if (isRubber) {
        float rubberSheen = pow(1.0 - ndv, 3.2) * 0.026 * openSky * totalAo;
        diffTotal += vec3(0.09, 0.095, 0.105) * rubberSheen;
    }

    // Физический отблеск металлической крошки из реальных карт car_painting_shader (normal tilt + roughness micro-dip, 0 алиасинга!)
    float flake = 0.0;
    if (isCarPaint && uQualityTier >= 1) {
        float nTilt = clamp(length(n - geomN) * 38.0, 0.0, 1.0);
        float rDip = smoothstep(0.245, 0.175, rough);
        flake = (nTilt * 0.55 + rDip * 0.45) * ((uQualityTier >= 3) ? 0.55 : ((uQualityTier == 2) ? 0.42 : 0.28));
    }

    // 8. Направленный свет ночного неба/города (с чёткими тенями от спойлера, зеркал и арок)
    vec3 moonRad = vec3(0.66, 0.80, 1.0) * (0.18 * openSky * carShadow);
    evalPbrLight(SUN_DIR * 60.0, 60.0, 0.0, moonRad, n, ccN, viewDir, ndv, refl, ccRefl, fCcOut, paintAlbedo, F0, multiScatter, metallic, effRough, alphaRough, cc, ccAlpha, isCarPaint || isGlass, 0.0, diffTotal, specTotal);

    // 9. Уличные фонари: Karis Representative-Point отражение реальных плафонов (~0.72м) на капоте, крыше и дверях!
    float lampAo = mix(0.65, 1.0, groundProxAo);
    float neonAo = mix(0.70, 1.0, groundProxAo);
    for (int i = 0; i < 8; i++) {
        if (i >= uLampCount) break;
        vec3 toL = uLamps[i] - vWorld;
        float d2 = dot(toL, toL);
        if (d2 >= 2704.0) continue;
        float lDist = sqrt(max(d2, 0.01));
        float radialFade = smoothstep(52.0, 10.0, lDist);
        vec3 lDir = toL / lDist;
        float downCone = mix(smoothstep(-0.08, 0.42, lDir.y), 1.0, uTunnelFactor * 0.85);
        float att = (radialFade * downCone) / (1.0 + d2 * 0.0135);
        float lampSelfShadow = isVehicle ? mix(mix(0.64, 1.0, carShadow), 1.0, smoothstep(0.65, 0.15, lDir.y)) : 1.0;
        vec3 radiance = uLampCols[i] * (att * 1.54 * lampSelfShadow * lampAo);
        bool doCc = (uQualityTier >= 2) || (uQualityTier == 1 && (i < 4 || isCarPaint));
        evalPbrLight(toL, lDist, 0.72, radiance, n, ccN, viewDir, ndv, refl, ccRefl, fCcOut, paintAlbedo, F0, multiScatter, metallic, effRough, alphaRough, cc, ccAlpha, doCc, flake, diffTotal, specTotal);
    }

    // 10. Неоновые вывески и витрины: Karis Representative-Point отражение реальных вывесок (~1.05м) на бортах и крыльях!
    for (int i = 0; i < 6; i++) {
        if (i >= uNeonCount) break;
        vec3 toN = uNeonPos[i] - vWorld;
        float d2 = dot(toN, toN);
        if (d2 >= 1156.0) continue;
        float nDist = sqrt(max(d2, 0.01));
        float radialFade = smoothstep(34.0, 8.0, nDist);
        float att = radialFade / (1.0 + d2 * 0.018);
        vec3 radiance = uNeonCol[i] * (att * 0.80 * neonAo);
        bool doCcNeon = (uQualityTier >= 2);
        evalPbrLight(toN, nDist, 1.05, radiance, n, ccN, viewDir, ndv, refl, ccRefl, fCcOut, paintAlbedo, F0, multiScatter, metallic, effRough, alphaRough, cc, ccAlpha, doCcNeon, flake * 0.6, diffTotal, specTotal);
    }

    // 11. Фары (только для уличных объектов) / отсвет стопов и тонкий контур силуэта (для автомобиля)
    if (!isVehicle) {
        float hRaw = propHeadlightBeam(vWorld, n, uHeadL, uHeadDir, uHeadLeft)
                   + propHeadlightBeam(vWorld, n, uHeadR, uHeadDir, uHeadLeft);
        float hSum = hRaw / (1.0 + hRaw * 0.25);
        diffTotal += (1.0 - metallic) * albedo * vec3(0.95, 0.98, 1.0) * hSum * 1.65;
    } else {
        if (uAlphaMode != 2) {
            vec3 toT = uTailPos - vWorld;
            float dt2 = dot(toT, toT);
            if (dt2 < 5.5) {
                float tAtt = 1.0 / (1.0 + dt2 * 2.4);
                vec3 tDir = toT * inversesqrt(max(dt2, 0.02));
                diffTotal += (1.0 - metallic) * albedo * vec3(1.0, 0.035, 0.015) * max(dot(n, tDir), 0.0) * tAtt * mix(0.12, 0.68, uBrake);
            }
        }
        // Выразительный естественный силуэтный отблеск ночного неба на гранях и расширителях кузова (не на резине!)
        if (!isRubber) {
            float rim = pow(1.0 - ccNdv, 4.2) * max(0.0, geomN.y * 0.62 + 0.38) * openSky * totalAo;
            specTotal += vec3(0.028, 0.040, 0.066) * rim * (0.24 + 0.86 * cc);
        }
    }

    // 12. Синий отсвет пламени выхлопа
    if (uFlameInt > 0.02 && uUnlitNightMix < 0.5) {
        vec3 toF = uFlamePos - vWorld;
        float df2 = dot(toF, toF);
        float fDist = sqrt(max(df2, 0.01));
        float fAtt = 1.0 / (1.0 + df2 * 0.85);
        vec3 fRad = vec3(0.18, 0.58, 1.0) * (fAtt * uFlameInt * 1.45);
        evalPbrLight(toF, fDist, 0.28, fRad, n, ccN, viewDir, ndv, refl, ccRefl, fCcOut, paintAlbedo, F0, multiScatter, metallic, effRough, alphaRough, cc, ccAlpha, uQualityTier >= 2, 0.0, diffTotal, specTotal);
    }

    // 13. Emissive Map (sRGB -> Linear) + многокамерная оптическая детализация фар и задних фонарей
    vec3 emissivePart = uEmissive;
    if (uHasEmissiveTex > 0.5) {
        emissivePart *= srgbToLinear(texture(uEmissiveTex, vUv).rgb);
    }
    vec3 dynEmissive = uEmissiveBoost;
    if (isOpticalLight) {
        // Если у оптики задана карта LED-маски (uEmissiveTex), динамический свет повторяет 3D-рисунок LED-ячеек и рёбер (0% плоского пятна!)
        if (uHasEmissiveTex > 0.5) {
            vec3 ledMask = srgbToLinear(texture(uEmissiveTex, vUv).rgb);
            dynEmissive *= ledMask;
        }
        // Естественная направленность автомобильной оптики: рельеф рефлекторов (ndv) + объёмный фокус ядра
        float opticFocus = (uHasEmissiveTex > 0.5)
            ? (0.52 + 0.68 * pow(ndv, 1.35))
            : (0.86 + 0.34 * pow(ndv, 1.25));
        emissivePart *= opticFocus;
        dynEmissive *= opticFocus;
    }
    emissivePart += dynEmissive;

    vec3 col;
    if (uUnlitNightMix > 0.5) {
        vec3 rawLin = (uHasTex > 0.5) ? srgbToLinear(tex.rgb) : uBaseColor;
        float luma = dot(tex.rgb, vec3(0.299, 0.587, 0.114));
        float litMask = smoothstep(0.34, 0.80, luma);
        col = rawLin * vec3(0.04, 0.05, 0.07) + diffTotal * 0.90 + rawLin * litMask * 0.82 + specTotal * 0.28 + emissivePart;
    } else {
        // Мягкое сжатие экстремальных пиков блика: кузов и хром живые, без паразитного белого ореола Bloom
        vec3 cappedSpec = specTotal / (vec3(1.0) + max(vec3(0.0), specTotal - vec3(1.05)) * 0.55);
        col = diffTotal + cappedSpec + emissivePart;
    }

    // Воздушная перспектива только за 18м (на самом автомобиле 0% дымки!)
    vec3 horizonFog = (uIsTouge > 0.5) ? vec3(0.032, 0.068, 0.100) : vec3(0.006, 0.009, 0.016);
    float fogRate = (uIsTouge > 0.5) ? 0.0065 : 0.0030;
    float fogD = max(0.0, length(vWorld - uCam) - 18.0);
    float f = 1.0 - exp(-fogD * fogRate);
    col = mix(col, horizonFog, clamp(f, 0.0, 0.90));

    if (uHdr < 0.5) {
        col *= uExposure;
        col = clamp((col * (2.51 * col + 0.03)) / (col * (2.43 * col + 0.59) + 0.14), 0.0, 1.0);
        col = clamp(pow(max(col, vec3(0.0)), vec3(uContrast)), 0.0, 1.0);
        col = pow(max(col, vec3(0.0)), vec3(1.0 / 2.2));
    }

    // Физический Френель прозрачности стекла: прозрачное под прямым углом (видно салон/фары), плотно отражает под острым
    float finalAlpha = 1.0;
    if (uAlphaMode == 2) {
        if (isGlass) {
            float glassF = 0.04 + 0.96 * fresPow;
            finalAlpha = clamp(alpha + glassF * (1.0 - alpha) * 0.85, alpha, 0.95);
        } else {
            finalAlpha = clamp(alpha + fresPow * 0.36, 0.22, 0.94);
        }
    }
    outColor = vec4(col, finalAlpha);
}
"""

    private fun compile(type: Int, src: String): Int {
        val s = GLES30.glCreateShader(type)
        GLES30.glShaderSource(s, src)
        GLES30.glCompileShader(s)
        val ok = IntArray(1)
        GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) {
            val log = GLES30.glGetShaderInfoLog(s)
            GLES30.glDeleteShader(s)
            throw RuntimeException("Shader error: $log")
        }
        return s
    }

    private fun linkProgram(vSrc: String, fSrc: String): Int {
        val vs = compile(GLES30.GL_VERTEX_SHADER, vSrc)
        val fs = try {
            compile(GLES30.GL_FRAGMENT_SHADER, fSrc)
        } catch (t: Throwable) {
            GLES30.glDeleteShader(vs)
            throw t
        }
        val p = GLES30.glCreateProgram()
        GLES30.glAttachShader(p, vs)
        GLES30.glAttachShader(p, fs)
        GLES30.glLinkProgram(p)
        GLES30.glDetachShader(p, vs)
        GLES30.glDetachShader(p, fs)
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
        val ok = IntArray(1)
        GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) {
            val log = GLES30.glGetProgramInfoLog(p)
            GLES30.glDeleteProgram(p)
            throw RuntimeException("Link error: $log")
        }
        return p
    }

    /**
     * Сценарий A (потеря EGL-контекста и создание нового):
     * Обнуляем все устаревшие OpenGL-идентификаторы и ссылки на объекты старого контекста
     * СТРОГО без вызовов glDelete*, чтобы не затронуть ресурсы нового контекста.
     * CPU-данные (кэш GLB-моделей в ModelLoaderRegistry, выбранный автомобиль, режим) сохраняются.
     */
    private fun resetAllGlHandlesForNewContext() {
        skyVao = 0
        skyVbo = 0
        skyProg = 0
        worldProg = 0
        modelProg = 0

        cityTextures = null
        activeTexTier = -1
        activeShadowSize = -1
        cityWorld = null
        carAssembly = null
        for (i in assemblyPool.indices) assemblyPool[i] = null

        texManager.resetGlHandles()
        shadowMapper.resetGlHandles()
        postProcessor.resetGlHandles()
        driftEffects.resetGlHandles()
        sparksEffect.resetGlHandles()
        exhaustFlame.resetGlHandles()
        landmarkProps.resetGlHandles()
        tougeForest.resetGlHandles()
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        glReady = false
        try {
        // 0. Сначала сбрасываем все GL-дескрипторы старого контекста без glDelete*
        resetAllGlHandlesForNewContext()

        GLES30.glClearColor(0.002f, 0.002f, 0.004f, 1f)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_CULL_FACE)

        // 1. Небо
        skyProg = linkProgram(skyVS, skyFS)
        uSkyFwd = GLES30.glGetUniformLocation(skyProg, "uFwd")
        uSkyRight = GLES30.glGetUniformLocation(skyProg, "uRight")
        uSkyUp = GLES30.glGetUniformLocation(skyProg, "uUp")
        uSkyTanFov = GLES30.glGetUniformLocation(skyProg, "uTanFov")
        uSkyAspect = GLES30.glGetUniformLocation(skyProg, "uAspect")
        uSkyTime = GLES30.glGetUniformLocation(skyProg, "uTime")
        uSkyHdr = GLES30.glGetUniformLocation(skyProg, "uHdr")
        uSkyExposure = GLES30.glGetUniformLocation(skyProg, "uExposure")
        uSkyContrast = GLES30.glGetUniformLocation(skyProg, "uContrast")
        uSkyIsTouge = GLES30.glGetUniformLocation(skyProg, "uIsTouge")

        val skyIds = IntArray(1)
        GLES30.glGenVertexArrays(1, skyIds, 0)
        skyVao = skyIds[0]
        GLES30.glBindVertexArray(skyVao)
        val skyVb = IntArray(1)
        GLES30.glGenBuffers(1, skyVb, 0)
        skyVbo = skyVb[0]
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, skyVbo)
        val tri = floatArrayOf(-1f, -1f, 3f, -1f, -1f, 3f)
        val fb = ByteBuffer.allocateDirect(tri.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        fb.put(tri).position(0)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, tri.size * 4, fb, GLES30.GL_STATIC_DRAW)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 8, 0)
        GLES30.glBindVertexArray(0)

        // 2. Город и асфальт
        worldProg = linkProgram(worldVS, worldFS)
        wVP = GLES30.glGetUniformLocation(worldProg, "uVP")
        wCam = GLES30.glGetUniformLocation(worldProg, "uCam")
        wTime = GLES30.glGetUniformLocation(worldProg, "uTime")
        wMatType = GLES30.glGetUniformLocation(worldProg, "uMatType")
        wAlbedo = GLES30.glGetUniformLocation(worldProg, "uAlbedo")
        wAux = GLES30.glGetUniformLocation(worldProg, "uAux")
        wNormalDetail = GLES30.glGetUniformLocation(worldProg, "uNormalDetail")
        wRoadNormal = GLES30.glGetUniformLocation(worldProg, "uRoadNormal")
        wRoadRough = GLES30.glGetUniformLocation(worldProg, "uRoadRough")
        wUseRoadPbr = GLES30.glGetUniformLocation(worldProg, "uUseRoadPbr")
        wWetEnabled = GLES30.glGetUniformLocation(worldProg, "uWetEnabled")
        wMicroDetail = GLES30.glGetUniformLocation(worldProg, "uMicroDetail")
        wQualityTier = GLES30.glGetUniformLocation(worldProg, "uQualityTier")
        wHdr = GLES30.glGetUniformLocation(worldProg, "uHdr")
        wExposure = GLES30.glGetUniformLocation(worldProg, "uExposure")
        wContrast = GLES30.glGetUniformLocation(worldProg, "uContrast")
        wTunnelFactor = GLES30.glGetUniformLocation(worldProg, "uTunnelFactor")
        wLampCount = GLES30.glGetUniformLocation(worldProg, "uLampCount")
        wNeonCount = GLES30.glGetUniformLocation(worldProg, "uNeonCount")
        wLamps = GLES30.glGetUniformLocation(worldProg, "uLamps")
        wLampCols = GLES30.glGetUniformLocation(worldProg, "uLampCols")
        wNeonPos = GLES30.glGetUniformLocation(worldProg, "uNeonPos")
        wNeonCol = GLES30.glGetUniformLocation(worldProg, "uNeonCol")
        wHeadL = GLES30.glGetUniformLocation(worldProg, "uHeadL")
        wHeadR = GLES30.glGetUniformLocation(worldProg, "uHeadR")
        wHeadDir = GLES30.glGetUniformLocation(worldProg, "uHeadDir")
        wHeadLeft = GLES30.glGetUniformLocation(worldProg, "uHeadLeft")
        wTailPos = GLES30.glGetUniformLocation(worldProg, "uTailPos")
        wBrake = GLES30.glGetUniformLocation(worldProg, "uBrake")
        wReverse = GLES30.glGetUniformLocation(worldProg, "uReverse")
        wFlamePos = GLES30.glGetUniformLocation(worldProg, "uFlamePos")
        wFlameInt = GLES30.glGetUniformLocation(worldProg, "uFlameInt")
        wLightVP = GLES30.glGetUniformLocation(worldProg, "uLightVP")
        wShadowMap = GLES30.glGetUniformLocation(worldProg, "uShadowMap")
        wShadowEnabled = GLES30.glGetUniformLocation(worldProg, "uShadowEnabled")
        wShadowTexel = GLES30.glGetUniformLocation(worldProg, "uShadowTexel")
        wShadowPcfMode = GLES30.glGetUniformLocation(worldProg, "uShadowPcfMode")
        wIsTouge = GLES30.glGetUniformLocation(worldProg, "uIsTouge")
        // Привязываем постоянные слоты сэмплеров worldProg один раз при линковке
        GLES30.glUseProgram(worldProg)
        GLES30.glUniform1i(wAlbedo, 0)
        GLES30.glUniform1i(wAux, 1)
        GLES30.glUniform1i(wNormalDetail, 2)
        GLES30.glUniform1i(wShadowMap, 3)
        GLES30.glUniform1i(wRoadNormal, 4)
        GLES30.glUniform1i(wRoadRough, 5)

        // 3. Nissan Silvia S15
        modelProg = linkProgram(modelVS, modelFS)
        mVP = GLES30.glGetUniformLocation(modelProg, "uVP")
        mModel = GLES30.glGetUniformLocation(modelProg, "uModel")
        mCam = GLES30.glGetUniformLocation(modelProg, "uCam")
        mLampCount = GLES30.glGetUniformLocation(modelProg, "uLampCount")
        mNeonCount = GLES30.glGetUniformLocation(modelProg, "uNeonCount")
        mQualityTier = GLES30.glGetUniformLocation(modelProg, "uQualityTier")
        mTunnelFactor = GLES30.glGetUniformLocation(modelProg, "uTunnelFactor")
        mLamps = GLES30.glGetUniformLocation(modelProg, "uLamps")
        mLampCols = GLES30.glGetUniformLocation(modelProg, "uLampCols")
        mNeonPos = GLES30.glGetUniformLocation(modelProg, "uNeonPos")
        mNeonCol = GLES30.glGetUniformLocation(modelProg, "uNeonCol")
        mTex = GLES30.glGetUniformLocation(modelProg, "uTex")
        mHasTex = GLES30.glGetUniformLocation(modelProg, "uHasTex")
        mIgnoreTexAlpha = GLES30.glGetUniformLocation(modelProg, "uIgnoreTexAlpha")
        mAlphaMode = GLES30.glGetUniformLocation(modelProg, "uAlphaMode")
        mAlphaCutoff = GLES30.glGetUniformLocation(modelProg, "uAlphaCutoff")
        mBaseColor = GLES30.glGetUniformLocation(modelProg, "uBaseColor")
        mOpacity = GLES30.glGetUniformLocation(modelProg, "uOpacity")
        mMetallic = GLES30.glGetUniformLocation(modelProg, "uMetallic")
        mRoughness = GLES30.glGetUniformLocation(modelProg, "uRoughness")
        mClearcoat = GLES30.glGetUniformLocation(modelProg, "uClearcoat")
        mClearcoatRoughness = GLES30.glGetUniformLocation(modelProg, "uClearcoatRoughness")
        mEmissive = GLES30.glGetUniformLocation(modelProg, "uEmissive")
        mEmissiveBoost = GLES30.glGetUniformLocation(modelProg, "uEmissiveBoost")
        mUnlitNightMix = GLES30.glGetUniformLocation(modelProg, "uUnlitNightMix")
        mMetalRoughTex = GLES30.glGetUniformLocation(modelProg, "uMetalRoughTex")
        mHasMetalRoughTex = GLES30.glGetUniformLocation(modelProg, "uHasMetalRoughTex")
        mNormalTex = GLES30.glGetUniformLocation(modelProg, "uNormalTex")
        mHasNormalTex = GLES30.glGetUniformLocation(modelProg, "uHasNormalTex")
        mNormalScale = GLES30.glGetUniformLocation(modelProg, "uNormalScale")
        mOcclusionTex = GLES30.glGetUniformLocation(modelProg, "uOcclusionTex")
        mHasOcclusionTex = GLES30.glGetUniformLocation(modelProg, "uHasOcclusionTex")
        mOcclusionStrength = GLES30.glGetUniformLocation(modelProg, "uOcclusionStrength")
        mEmissiveTex = GLES30.glGetUniformLocation(modelProg, "uEmissiveTex")
        mHasEmissiveTex = GLES30.glGetUniformLocation(modelProg, "uHasEmissiveTex")
        mClearcoatRoughTex = GLES30.glGetUniformLocation(modelProg, "uClearcoatRoughTex")
        mHasClearcoatRoughTex = GLES30.glGetUniformLocation(modelProg, "uHasClearcoatRoughTex")
        mClearcoatUvScale = GLES30.glGetUniformLocation(modelProg, "uClearcoatUvScale")
        mDetailUvScale = GLES30.glGetUniformLocation(modelProg, "uDetailUvScale")
        mIsCarPaint = GLES30.glGetUniformLocation(modelProg, "uIsCarPaint")
        mMatClass = GLES30.glGetUniformLocation(modelProg, "uMatClass")
        mFpvGlass = GLES30.glGetUniformLocation(modelProg, "uFpvGlass")
        mIsTouge = GLES30.glGetUniformLocation(modelProg, "uIsTouge")
        mEnvCube = GLES30.glGetUniformLocation(modelProg, "uEnvCube")
        mEnvMaxMip = GLES30.glGetUniformLocation(modelProg, "uEnvMaxMip")
        mEnvRot = GLES30.glGetUniformLocation(modelProg, "uEnvRot")
        mCarGroundY = GLES30.glGetUniformLocation(modelProg, "uCarGroundY")
        mFlamePos = GLES30.glGetUniformLocation(modelProg, "uFlamePos")
        mFlameInt = GLES30.glGetUniformLocation(modelProg, "uFlameInt")
        mHeadL = GLES30.glGetUniformLocation(modelProg, "uHeadL")
        mHeadR = GLES30.glGetUniformLocation(modelProg, "uHeadR")
        mHeadDir = GLES30.glGetUniformLocation(modelProg, "uHeadDir")
        mHeadLeft = GLES30.glGetUniformLocation(modelProg, "uHeadLeft")
        mReceiveHeadlight = GLES30.glGetUniformLocation(modelProg, "uReceiveHeadlight")
        mTailPos = GLES30.glGetUniformLocation(modelProg, "uTailPos")
        mBrake = GLES30.glGetUniformLocation(modelProg, "uBrake")
        mLightVP = GLES30.glGetUniformLocation(modelProg, "uLightVP")
        mShadowMap = GLES30.glGetUniformLocation(modelProg, "uShadowMap")
        mShadowEnabled = GLES30.glGetUniformLocation(modelProg, "uShadowEnabled")
        mShadowTexel = GLES30.glGetUniformLocation(modelProg, "uShadowTexel")
        mShadowPcfMode = GLES30.glGetUniformLocation(modelProg, "uShadowPcfMode")
        mHdr = GLES30.glGetUniformLocation(modelProg, "uHdr")
        mExposure = GLES30.glGetUniformLocation(modelProg, "uExposure")
        mContrast = GLES30.glGetUniformLocation(modelProg, "uContrast")
        // Привязываем постоянные слоты сэмплеров modelProg один раз при линковке
        GLES30.glUseProgram(modelProg)
        GLES30.glUniform1i(mTex, 0)
        GLES30.glUniform1i(mMetalRoughTex, 1)
        GLES30.glUniform1i(mNormalTex, 2)
        GLES30.glUniform1i(mShadowMap, 3)
        GLES30.glUniform1i(mOcclusionTex, 4)
        GLES30.glUniform1i(mEmissiveTex, 5)
        GLES30.glUniform1i(mClearcoatRoughTex, 6)
        GLES30.glUniform1i(mEnvCube, 7)
        GLES30.glUniform1f(mFpvGlass, 0f)

        shadowMapper.init(::linkProgram)
        postProcessor.init(::linkProgram)
        driftEffects.init(::linkProgram)
        sparksEffect.init(::linkProgram)
        exhaustFlame.init(::linkProgram)
        tougeForest.init(::linkProgram)

        texManager.init()
        val initQ = GraphicsSettings.quality
        cityTextures = CityTextures(context.assets, texManager, initQ.texResolutionTier, initQ.shadowTexSize)
        activeTexTier = initQ.texResolutionTier
        activeShadowSize = initQ.shadowTexSize

        shadowMapper.ensureSize(initQ.shadowMapSize)
        if (initQ.postProcessEnabled && surfaceW > 1 && surfaceH > 1) {
            postProcessor.resize(
                surfaceW, surfaceH,
                needBloom = initQ.bloomEnabled,
                halfResBloom = initQ.bloomHalfRes,
                bloomLevels = initQ.bloomPasses,
                maxShortSide = renderCapFor(initQ)
            )
        }

        // В новом контексте cityWorld уже обнулён без glDelete* — создаём активную карту (Город или Горный Touge)
        synchronized(trackCopyLock) {
            track.loadMap(selectedMap)
        }
        hudTrackVersion++
        cityWorld = if (selectedMap == MapId.TOUGE_PASS) TougeBuilder.build(track) else CityBuilder.build(track)
        if (selectedMap == MapId.TOUGE_PASS) {
            tougeForest.ensureLoaded(context.assets, texManager, track, initQ.texResolutionTier)
        }

        // В новом контексте carAssembly уже обнулён без glDelete* — пересоздаём меши и загружаем все текстуры из CPU-кэша GLB
        loadSelectedCar(selectedCar, releaseOldGlResources = false)
        if (gameMode == GameMode.GARAGE) {
            orbitalCamera.enterGarage(car.h)
        } else {
            orbitalCamera.resetToDriving(car.h)
        }

        pendingLandmarkLoad = true
        frameCounter = 0
        lightsCacheDirty = true
        shadowCacheDirty = true
        glReady = true

        sound.initAssets(context.assets)
        sound.start()
        startNs = System.nanoTime()
        last = startNs
        } catch (t: Throwable) {
            glReady = false
            val msg = "INIT ERROR: ${t.javaClass.simpleName}: ${t.message}"
            loadError = msg
            hud = msg
        }
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        surfaceW = max(1, width)
        surfaceH = max(1, height)
        GLES30.glViewport(0, 0, surfaceW, surfaceH)
        aspect = surfaceW.toFloat() / surfaceH.toFloat()
        val q = GraphicsSettings.quality
        if (q.postProcessEnabled) {
            postProcessor.resize(
                surfaceW, surfaceH,
                needBloom = q.bloomEnabled,
                halfResBloom = q.bloomHalfRes,
                bloomLevels = q.bloomPasses,
                maxShortSide = renderCapFor(q)
            )
        } else {
            postProcessor.releaseTargets()
        }
    }

    private fun renderCapFor(q: QualityLevel): Int = when (q) {
        QualityLevel.LOW -> 720
        QualityLevel.MEDIUM -> 768
        QualityLevel.HIGH -> 864
        QualityLevel.ULTRA -> 1000
    }

    private fun fmt(t: Float): String {
        val m = (t / 60f).toInt()
        val s = t - m * 60f
        return String.format(Locale.US, "%d:%04.1f", m, s)
    }

    private fun selectNearestLights(
        source: List<WorldPointLight>,
        count: Int,
        outPos: FloatArray,
        outCol: FloatArray
    ) {
        if (count <= 0 || source.isEmpty()) return
        for (k in 0 until count) {
            pickIdx[k] = -1
            pickDist[k] = Float.MAX_VALUE
        }
        val cfx = sin(car.h); val cfz = cos(car.h)
        val ahead = if (orbitalCamera.isDrivingMode) 14.0f else 2.0f
        val px = car.x + cfx * ahead
        val pz = car.z + cfz * ahead
        for (i in 0 until source.size) {
            val l = source[i]
            val dx = l.x - px; val dz = l.z - pz
            val d2 = dx * dx + dz * dz
            if (d2 >= pickDist[count - 1]) continue
            var slot = count - 1
            while (slot > 0 && d2 < pickDist[slot - 1]) {
                pickDist[slot] = pickDist[slot - 1]
                pickIdx[slot] = pickIdx[slot - 1]
                slot--
            }
            pickDist[slot] = d2
            pickIdx[slot] = i
        }
        for (k in 0 until count) {
            val idx = if (pickIdx[k] >= 0) pickIdx[k] else 0
            val l = source[idx]
            outPos[k * 3] = l.x; outPos[k * 3 + 1] = l.y; outPos[k * 3 + 2] = l.z
            outCol[k * 3] = l.r; outCol[k * 3 + 1] = l.g; outCol[k * 3 + 2] = l.b
        }
    }

    private fun updateNearestLights(quality: QualityLevel) {
        val world = cityWorld ?: return
        val drv = orbitalCamera.isDrivingMode
        val dx = car.x - lastLightX
        val dz = car.z - lastLightZ
        val dyaw = abs(atan2(sin(car.h - lastLightYaw), cos(car.h - lastLightYaw)))
        if (!lightsCacheDirty &&
            lastLightLamps == quality.activeLamps &&
            lastLightNeons == quality.activeNeons &&
            lastLightDriving == drv &&
            (dx * dx + dz * dz) < 0.56f &&
            dyaw < 0.06f
        ) {
            return
        }
        lastLightX = car.x
        lastLightZ = car.z
        lastLightYaw = car.h
        lastLightDriving = drv
        lastLightLamps = quality.activeLamps
        lastLightNeons = quality.activeNeons
        lightsCacheDirty = false
        selectNearestLights(world.streetLamps, quality.activeLamps, lampPosBuf, lampColBuf)
        selectNearestLights(world.neonLights, quality.activeNeons, neonPosBuf, neonColBuf)
    }

    private fun bindWorldMaterial(matType: WorldMaterialType, ct: CityTextures) {
        GLES30.glUniform1i(wMatType, matType.id)
        val albTex: Int
        val auxTex: Int
        when (matType) {
            WorldMaterialType.ROAD -> { albTex = ct.roadAlbedo; auxTex = ct.roadWetMacro }
            WorldMaterialType.CONCRETE -> { albTex = ct.concreteAlbedo; auxTex = texManager.blackTexId }
            WorldMaterialType.BARRIER_CONCRETE -> { albTex = ct.barrierConcreteAlbedo; auxTex = texManager.blackTexId }
            WorldMaterialType.DARK_METAL -> { albTex = ct.concreteAlbedo; auxTex = texManager.blackTexId }
            WorldMaterialType.TUNNEL_WALL -> { albTex = ct.tunnelWallAlbedo; auxTex = texManager.blackTexId }
            WorldMaterialType.GLASS_TOWER -> { albTex = ct.glassFacadeAlbedo; auxTex = ct.glassFacadeEmissive }
            WorldMaterialType.COMMERCIAL_TOWER -> { albTex = ct.commercialFacadeAlbedo; auxTex = ct.commercialFacadeEmissive }
            WorldMaterialType.RESIDENTIAL_TOWER -> { albTex = ct.residentialFacadeAlbedo; auxTex = ct.residentialFacadeEmissive }
            WorldMaterialType.TECH_TOWER -> { albTex = ct.techFacadeAlbedo; auxTex = ct.techFacadeEmissive }
            WorldMaterialType.SHOWA_BLOCK -> { albTex = ct.showaFacadeAlbedo; auxTex = ct.showaFacadeEmissive }
            WorldMaterialType.BRUTALIST_TOWER -> { albTex = ct.brutalistFacadeAlbedo; auxTex = ct.brutalistFacadeEmissive }
            WorldMaterialType.TERRACOTTA_TOWER -> { albTex = ct.terracottaFacadeAlbedo; auxTex = ct.terracottaFacadeEmissive }
            WorldMaterialType.CURTAIN_TOWER -> { albTex = ct.curtainFacadeAlbedo; auxTex = ct.curtainFacadeEmissive }
            WorldMaterialType.NEON_SIGN -> { albTex = ct.neonSignAtlas; auxTex = texManager.blackTexId }
            WorldMaterialType.GANTRY_SIGN -> { albTex = ct.gantrySignAtlas; auxTex = texManager.blackTexId }
            WorldMaterialType.SIDEWALK -> { albTex = ct.sidewalkAlbedo; auxTex = ct.roadWetMacro }
            WorldMaterialType.PROP_ATLAS -> { albTex = ct.streetPropAtlas; auxTex = texManager.blackTexId }
            WorldMaterialType.FOLIAGE -> { albTex = ct.foliageAlbedo; auxTex = texManager.blackTexId }
            WorldMaterialType.CURVE_CHEVRON -> { albTex = ct.curveChevronAlbedo; auxTex = ct.roadWetMacro }
            WorldMaterialType.ROAD_MARKING -> { albTex = ct.roadMarkingAlbedo; auxTex = ct.roadWetMacro }
            WorldMaterialType.MOUNTAIN_ROCK -> { albTex = ct.mountainRockAlbedo; auxTex = ct.mountainRockNormal }
            else -> { albTex = texManager.whiteTexId; auxTex = texManager.blackTexId }
        }
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, albTex)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, auxTex)
    }

    private fun drawWorld(
        world: CityWorld,
        ct: CityTextures,
        quality: QualityLevel,
        sceneHdr: Boolean,
        tunnelFac: Float,
        ex: Float, ey: Float, ez: Float,
        elapsed: Float
    ) {
        val fx = sin(car.h)
        val fz = cos(car.h)
        val lx = fz
        val lz = -fx

        GLES30.glUseProgram(worldProg)
        GLES30.glUniformMatrix4fv(wVP, 1, false, vp, 0)
        GLES30.glUniform3f(wCam, ex, ey, ez)
        GLES30.glUniform1f(wTime, elapsed)
        // Слоты сэмплеров 0..5 уже привязаны один раз при линковке worldProg
        GLES30.glUniform1f(wUseRoadPbr, if (ct.hasRoadPbrTextures) 1f else 0f)
        GLES30.glUniform1f(wWetEnabled, if (quality.wetReflections) 1f else 0f)
        GLES30.glUniform1f(wMicroDetail, if (quality.microSurfaceDetail) 1f else 0f)
        GLES30.glUniform1i(wQualityTier, quality.tierIndex)
        GLES30.glUniform1f(wHdr, if (sceneHdr) 1f else 0f)
        GLES30.glUniform1f(wExposure, quality.exposure)
        GLES30.glUniform1f(wContrast, quality.contrast)
        GLES30.glUniform1f(wTunnelFactor, tunnelFac)
        GLES30.glUniform1i(wLampCount, quality.activeLamps)
        GLES30.glUniform1i(wNeonCount, quality.activeNeons)
        GLES30.glUniform3fv(wLamps, 8, lampPosBuf, 0)
        GLES30.glUniform3fv(wLampCols, 8, lampColBuf, 0)
        GLES30.glUniform3fv(wNeonPos, 6, neonPosBuf, 0)
        GLES30.glUniform3fv(wNeonCol, 6, neonColBuf, 0)

        // Привязываем микрорельеф бетона (слот 2) и реальные PBR-карты мокрого асфальта (слоты 4 и 5)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ct.roadNormalDetail)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE4)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ct.roadPbrNormal)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE5)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ct.roadPbrRough)

        val spc = selectedCar
        val headY = spc.headlightY + car.y + tmpPaintCfg.stance.rideHeightM
        val beamPitchY = (-0.018f - sin(car.physics.pitch)).coerceIn(-0.18f, 0.14f)
        GLES30.glUniform3f(wHeadL, car.x + fx * spc.headlightZ + lx * spc.headlightHalfX, headY, car.z + fz * spc.headlightZ + lz * spc.headlightHalfX)
        GLES30.glUniform3f(wHeadR, car.x + fx * spc.headlightZ - lx * spc.headlightHalfX, headY, car.z + fz * spc.headlightZ - lz * spc.headlightHalfX)
        GLES30.glUniform3f(wHeadDir, fx, beamPitchY, fz)
        GLES30.glUniform3f(wHeadLeft, lx, 0f, lz)

        GLES30.glUniform3f(wTailPos, car.x + fx * spc.taillightZ, spc.taillightY + car.y + tmpPaintCfg.stance.rideHeightM, car.z + fz * spc.taillightZ)
        GLES30.glUniform1f(wBrake, if (car.isBraking) 1f else 0f)
        GLES30.glUniform1f(wReverse, if (car.isReversing) 1f else 0f)
        GLES30.glUniform3f(wFlamePos, exhaustFlame.worldTipX, exhaustFlame.worldTipY, exhaustFlame.worldTipZ)
        GLES30.glUniform1f(wFlameInt, exhaustFlame.flameIntensity)
        GLES30.glUniformMatrix4fv(wLightVP, 1, false, shadowMapper.lightVP, 0)
        GLES30.glUniform1f(wShadowEnabled, if (shadowMapper.ready) 1f else 0f)
        GLES30.glUniform1f(wShadowTexel, if (shadowMapper.mapSize > 0) 1f / shadowMapper.mapSize else 0f)
        GLES30.glUniform1i(wShadowPcfMode, quality.shadowPcfMode)
        GLES30.glUniform1f(wIsTouge, if (selectedMap == MapId.TOUGE_PASS) 1f else 0f)
        val shTex = shadowMapper.bindTexId
        if (shTex != 0) {
            GLES30.glActiveTexture(GLES30.GL_TEXTURE3)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, shTex)
        }

        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDepthMask(true)

        bindWorldMaterial(if (selectedMap == MapId.TOUGE_PASS) WorldMaterialType.MOUNTAIN_ROCK else WorldMaterialType.CONCRETE, ct)
        world.groundMesh.draw()

        var lastMatId = -1
        val maxLod = quality.maxLodTier
        val detailDistSq = quality.detailDrawDist * quality.detailDrawDist
        for (ci in 0 until world.chunks.size) {
            val chunk = world.chunks[ci]
            if (!frustum.isAabbVisible(chunk.aabb)) continue
            val batches = chunk.batches
            for (bi in 0 until batches.size) {
                val b = batches[bi]
                if (b.lodTier > maxLod) continue
                if (b.lodTier == maxLod && maxLod > 0 && detailDistSq > 0f) {
                    val cx = ex.coerceIn(b.aabb.minX, b.aabb.maxX)
                    val cz = ez.coerceIn(b.aabb.minZ, b.aabb.maxZ)
                    val dx = cx - ex
                    val dz = cz - ez
                    if (dx * dx + dz * dz > detailDistSq) continue
                }
                if (!frustum.isAabbVisible(b.aabb)) continue
                if (b.materialType.id != lastMatId) {
                    bindWorldMaterial(b.materialType, ct)
                    if (b.materialType == WorldMaterialType.ROAD_MARKING || b.materialType == WorldMaterialType.CURVE_CHEVRON) {
                        GLES30.glEnable(GLES30.GL_POLYGON_OFFSET_FILL)
                        GLES30.glPolygonOffset(-2.0f, -2.0f)
                    } else {
                        GLES30.glDisable(GLES30.GL_POLYGON_OFFSET_FILL)
                    }
                    lastMatId = b.materialType.id
                }
                b.mesh.draw()
            }
        }
        GLES30.glDisable(GLES30.GL_POLYGON_OFFSET_FILL)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
    }

    private fun drawModelList(
        items: List<DrawItem>,
        transparentPass: Boolean,
        camX: Float,
        camY: Float,
        camZ: Float,
        isLocalCar: Boolean = true
    ) {
        val count = items.size
        if (count == 0) return

        var lastTex0 = -1
        var lastTex1 = -1
        var lastTex2 = -1
        var lastTex4 = -1
        var lastTex5 = -1
        var lastTex6 = -1
        var lastDoubleSided = false
        var lastMat: MaterialRuntime? = null
        var lastFpvGlassFlag = -1f
        val isFpv = isLocalCar && orbitalCamera.isFirstPerson

        if (transparentPass) {
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
            GLES30.glDepthMask(false)
            // Стабильная сортировка прозрачных деталей по слою и удалению от камеры (back-to-front, без аллокаций)
            if (transOrder.size < count) {
                transOrder = IntArray(count)
                transDepthSq = FloatArray(count)
            }
            for (i in 0 until count) {
                val it = items[i]
                val wm = it.node.worldMatrix
                val m = it.part.mesh
                val wx = wm[0] * m.centerX + wm[4] * m.centerY + wm[8] * m.centerZ + wm[12]
                val wy = wm[1] * m.centerX + wm[5] * m.centerY + wm[9] * m.centerZ + wm[13]
                val wz = wm[2] * m.centerX + wm[6] * m.centerY + wm[10] * m.centerZ + wm[14]
                val dx = wx - camX; val dy = wy - camY; val dz = wz - camZ
                transOrder[i] = i
                transDepthSq[i] = dx * dx + dy * dy + dz * dz
            }
            for (k in 1 until count) {
                val keyIdx = transOrder[k]
                val keyLayer = items[keyIdx].part.material.transparentLayer
                val keyDist = transDepthSq[keyIdx]
                var j = k - 1
                while (j >= 0) {
                    val cmpIdx = transOrder[j]
                    val cmpLayer = items[cmpIdx].part.material.transparentLayer
                    val cmpDist = transDepthSq[cmpIdx]
                    // Сначала меньший слой (стёкла кабины -> внешние колпаки -> светящиеся линзы), внутри слоя — от дальних к ближним
                    val moveRight = (cmpLayer > keyLayer) || (cmpLayer == keyLayer && cmpDist < keyDist)
                    if (!moveRight) break
                    transOrder[j + 1] = cmpIdx
                    j--
                }
                transOrder[j + 1] = keyIdx
            }
        } else {
            GLES30.glDisable(GLES30.GL_BLEND)
            GLES30.glDepthMask(true)
        }
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glCullFace(GLES30.GL_BACK)
        GLES30.glFrontFace(GLES30.GL_CCW)

        for (step in 0 until count) {
            val item = items[if (transparentPass) transOrder[step] else step]
            val node = item.node
            if (!node.visible) continue
            val part = item.part
            val mesh = part.mesh

            // В виде от 1 лица отсекаем узлы авто за спиной водителя (задние колёса, бампер, багажник, выхлоп)
            if (isFpv && mesh.boundRadius > 0f) {
                val wm = node.worldMatrix
                val wx = wm[0] * mesh.centerX + wm[4] * mesh.centerY + wm[8] * mesh.centerZ + wm[12]
                val wy = wm[1] * mesh.centerX + wm[5] * mesh.centerY + wm[9] * mesh.centerZ + wm[13]
                val wz = wm[2] * mesh.centerX + wm[6] * mesh.centerY + wm[10] * mesh.centerZ + wm[14]
                if (!frustum.isSphereVisible(wx, wy, wz, mesh.boundRadius * 1.15f)) continue
            }

            val mat = part.material
            val isFpvCabinGlass = isFpv && mat.materialClass == 2 && mat.alphaMode == AlphaMode.BLEND && mat.transparentLayer == 0
            val fpvFlag = if (isFpvCabinGlass) 1f else 0f

            if (mat !== lastMat || fpvFlag != lastFpvGlassFlag) {
                lastMat = mat
                lastFpvGlassFlag = fpvFlag

                if (mat.doubleSided != lastDoubleSided) {
                    if (mat.doubleSided) GLES30.glDisable(GLES30.GL_CULL_FACE)
                    else GLES30.glEnable(GLES30.GL_CULL_FACE)
                    lastDoubleSided = mat.doubleSided
                }

                if (mat.textureId != lastTex0) {
                    GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, mat.textureId)
                    lastTex0 = mat.textureId
                }

                val hasMr = mat.hasMetallicRoughnessTex && mat.metallicRoughnessTexId != 0
                if (hasMr && mat.metallicRoughnessTexId != lastTex1) {
                    GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, mat.metallicRoughnessTexId)
                    lastTex1 = mat.metallicRoughnessTexId
                }
                val hasNm = mat.hasNormalTex && mat.normalTexId != 0
                if (hasNm && mat.normalTexId != lastTex2) {
                    GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, mat.normalTexId)
                    lastTex2 = mat.normalTexId
                }
                val hasOc = mat.hasOcclusionTex && mat.occlusionTexId != 0
                if (hasOc && mat.occlusionTexId != lastTex4) {
                    GLES30.glActiveTexture(GLES30.GL_TEXTURE4)
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, mat.occlusionTexId)
                    lastTex4 = mat.occlusionTexId
                }
                val hasEm = mat.hasEmissiveTex && mat.emissiveTexId != 0
                if (hasEm && mat.emissiveTexId != lastTex5) {
                    GLES30.glActiveTexture(GLES30.GL_TEXTURE5)
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, mat.emissiveTexId)
                    lastTex5 = mat.emissiveTexId
                }
                val hasCcR = mat.hasClearcoatRoughnessTex && mat.clearcoatRoughnessTexId != 0
                if (hasCcR && mat.clearcoatRoughnessTexId != lastTex6) {
                    GLES30.glActiveTexture(GLES30.GL_TEXTURE6)
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, mat.clearcoatRoughnessTexId)
                    lastTex6 = mat.clearcoatRoughnessTexId
                }

                GLES30.glUniform1f(mHasTex, if (mat.hasTexture) 1f else 0f)
                GLES30.glUniform1f(mHasMetalRoughTex, if (hasMr) 1f else 0f)
                GLES30.glUniform1f(mHasNormalTex, if (hasNm) 1f else 0f)
                GLES30.glUniform1f(mNormalScale, mat.normalScale)
                GLES30.glUniform1f(mHasOcclusionTex, if (hasOc) 1f else 0f)
                GLES30.glUniform1f(mOcclusionStrength, mat.occlusionStrength)
                GLES30.glUniform1f(mHasEmissiveTex, if (hasEm) 1f else 0f)
                GLES30.glUniform1f(mHasClearcoatRoughTex, if (hasCcR) 1f else 0f)
                GLES30.glUniform2f(mClearcoatUvScale, mat.clearcoatUvScaleX, mat.clearcoatUvScaleY)
                GLES30.glUniform1f(mDetailUvScale, mat.detailUvScale)
                GLES30.glUniform1f(mIgnoreTexAlpha, if (mat.ignoreTextureAlpha) 1f else 0f)
                GLES30.glUniform1i(
                    mAlphaMode,
                    when (mat.alphaMode) {
                        AlphaMode.OPAQUE -> 0
                        AlphaMode.MASK -> 1
                        AlphaMode.BLEND -> 2
                    }
                )
                GLES30.glUniform1f(mAlphaCutoff, mat.alphaCutoff)
                GLES30.glUniform3f(mBaseColor, mat.baseColor[0], mat.baseColor[1], mat.baseColor[2])
                val effOpacity = if (isFpvCabinGlass) min(mat.opacity, 0.10f) else mat.opacity
                GLES30.glUniform1f(mOpacity, effOpacity)
                GLES30.glUniform1f(mMetallic, mat.metallic)
                GLES30.glUniform1f(mRoughness, mat.roughness)
                GLES30.glUniform1f(mClearcoat, mat.clearcoat)
                GLES30.glUniform1f(mClearcoatRoughness, mat.clearcoatRoughness)
                GLES30.glUniform1f(mIsCarPaint, if (mat.isCarPaint) 1f else 0f)
                GLES30.glUniform1i(mMatClass, mat.materialClass)
                GLES30.glUniform1f(mFpvGlass, fpvFlag)
                GLES30.glUniform3f(
                    mEmissive,
                    mat.emissiveColor[0] * mat.emissiveStrength,
                    mat.emissiveColor[1] * mat.emissiveStrength,
                    mat.emissiveColor[2] * mat.emissiveStrength
                )
                GLES30.glUniform1f(mUnlitNightMix, mat.unlitNightMix)
            }

            GLES30.glUniformMatrix4fv(mModel, 1, false, node.worldMatrix, 0)
            GLES30.glUniform3f(
                mEmissiveBoost,
                node.emissiveBoostColor[0] * node.emissiveBoost,
                node.emissiveBoostColor[1] * node.emissiveBoost,
                node.emissiveBoostColor[2] * node.emissiveBoost
            )

            mesh.draw()
        }
        if (lastFpvGlassFlag > 0.5f) {
            GLES30.glUniform1f(mFpvGlass, 0f)
        }

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
    }

    private fun drawLandmarkPart(mesh: IndexedMesh, mat: MaterialRuntime, worldMat: FloatArray) {
        if (mat.doubleSided) GLES30.glDisable(GLES30.GL_CULL_FACE) else GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, mat.textureId)
        GLES30.glUniformMatrix4fv(mModel, 1, false, worldMat, 0)
        GLES30.glUniform1f(mHasTex, if (mat.hasTexture) 1f else 0f)
        GLES30.glUniform1f(mIgnoreTexAlpha, 1f)
        GLES30.glUniform1i(mAlphaMode, 0)
        GLES30.glUniform1f(mAlphaCutoff, 0.5f)
        GLES30.glUniform3f(mBaseColor, mat.baseColor[0], mat.baseColor[1], mat.baseColor[2])
        GLES30.glUniform1f(mOpacity, 1f)
        GLES30.glUniform1f(mMetallic, mat.metallic)
        GLES30.glUniform1f(mRoughness, mat.roughness)
        GLES30.glUniform1f(mClearcoat, mat.clearcoat)
        GLES30.glUniform1f(mClearcoatRoughness, mat.clearcoatRoughness)
        GLES30.glUniform3f(
            mEmissive,
            mat.emissiveColor[0] * mat.emissiveStrength,
            mat.emissiveColor[1] * mat.emissiveStrength,
            mat.emissiveColor[2] * mat.emissiveStrength
        )
        GLES30.glUniform3f(mEmissiveBoost, 0f, 0f, 0f)
        GLES30.glUniform1f(mUnlitNightMix, mat.unlitNightMix)
        mesh.draw()
    }

    private fun drawLandmarks(quality: QualityLevel, camX: Float, camZ: Float) {
        if (!landmarkProps.loaded) return
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDepthMask(true)
        for (i in 0 until landmarkProps.instances.size) {
            val inst = landmarkProps.instances[i]
            if (!frustum.isAabbVisible(inst.worldAabb)) continue
            val dx = inst.placement.x - camX
            val dz = inst.placement.z - camZ
            val distSq = dx * dx + dz * dz
            val parts = landmarkProps.selectPartsForInstance(inst, distSq, quality) ?: continue
            for (pIdx in 0 until parts.size) {
                val part = parts[pIdx]
                drawLandmarkPart(part.mesh, part.material, inst.worldMatrix)
            }
        }
        GLES30.glDisable(GLES30.GL_CULL_FACE)
    }

    private fun renderShadowPass(world: CityWorld?, assembly: CarAssembly?, quality: QualityLevel) {
        shadowMapper.ensureSize(quality.shadowMapSize)
        if (!shadowMapper.ready) return

        // В 3D-гараже сужаем орто-каскад до 7.5м прямо вокруг машины — в 3-4 раза выше плотность текселей теней деталей кузова!
        val inGarage = (gameMode == GameMode.GARAGE)
        val ext = if (inGarage) min(quality.shadowExtent, 7.5f) else quality.shadowExtent
        val chunkR = ext + 18f
        val batchR = ext + 12f
        val propR = ext + 14f
        val propR2 = propR * propR

        val cfx = sin(car.h); val cfz = cos(car.h)
        val ahead = if (inGarage) 0f else 8f
        val centerX = car.x + cfx * ahead
        val centerZ = car.z + cfz * ahead

        // Кэшируем карту теней: в гараже и при неподвижном авто не перерисовываем Depth FBO 60 раз/сек
        val curCarId = assembly?.carId
        val curMapId = selectedMap
        val sdx = centerX - lastShadowX
        val sdz = centerZ - lastShadowZ
        val sdyaw = abs(atan2(sin(car.h - lastShadowYaw), cos(car.h - lastShadowYaw)))
        val stationaryReuse = !shadowCacheDirty &&
            lastShadowCarId == curCarId &&
            lastShadowMapId == curMapId &&
            lastShadowInGarage == inGarage &&
            lastShadowMapSize == quality.shadowMapSize &&
            abs(lastShadowExt - ext) < 0.01f &&
            (inGarage || ((sdx * sdx + sdz * sdz) < 0.0025f && sdyaw < 0.004f))
        if (stationaryReuse) return

        lastShadowX = centerX
        lastShadowZ = centerZ
        lastShadowYaw = car.h
        lastShadowExt = ext
        lastShadowMapSize = quality.shadowMapSize
        lastShadowCarId = curCarId
        lastShadowMapId = curMapId
        lastShadowInGarage = inGarage
        shadowCacheDirty = false

        shadowMapper.updateLightMatrix(centerX, centerZ, ext, car.groundY)
        shadowMapper.beginShadowPass()

        if (world != null) {
            shadowMapper.setIdentityModel()
            val maxLod = quality.maxLodTier
            for (ci in 0 until world.chunks.size) {
                val chunk = world.chunks[ci]
                val a = chunk.aabb
                if (a.maxX < centerX - chunkR || a.minX > centerX + chunkR || a.maxZ < centerZ - chunkR || a.minZ > centerZ + chunkR) continue
                val batches = chunk.batches
                for (bi in 0 until batches.size) {
                    val b = batches[bi]
                    if (b.lodTier > maxLod) continue
                    if (b.materialType == WorldMaterialType.ROAD || b.materialType == WorldMaterialType.CURVE_CHEVRON || b.materialType == WorldMaterialType.ROAD_MARKING || b.materialType == WorldMaterialType.SIDEWALK) continue
                    val ba = b.aabb
                    if (ba.maxX < centerX - batchR || ba.minX > centerX + batchR || ba.maxZ < centerZ - batchR || ba.minZ > centerZ + batchR) continue
                    b.mesh.draw()
                }
            }
        }

        if (selectedMap == MapId.SHUTOKU_CITY && landmarkProps.loaded) {
            for (i in 0 until landmarkProps.instances.size) {
                val inst = landmarkProps.instances[i]
                val dx = inst.placement.x - centerX
                val dz = inst.placement.z - centerZ
                if (dx * dx + dz * dz > propR2) continue
                shadowMapper.setModelMatrix(inst.worldMatrix)
                val parts = inst.bundle.parts
                for (p in 0 until parts.size) parts[p].mesh.draw()
            }
        }

        if (assembly != null) {
            val items = assembly.shadowCasterList
            for (i in 0 until items.size) {
                val it = items[i]
                shadowMapper.setModelMatrix(it.node.worldMatrix)
                it.part.mesh.draw()
            }
        }

        if (selectedMap == MapId.TOUGE_PASS && tougeForest.loaded) {
            tougeForest.drawShadows(shadowMapper.lightVP, centerX, centerZ, ext)
        }

        GLES30.glBindVertexArray(0)
        shadowMapper.endShadowPass()
    }

    override fun onDrawFrame(gl: GL10?) {
        if (!glReady) {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            GLES30.glClearColor(0.02f, 0.03f, 0.06f, 1f)
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
            hud = loadError ?: "ЗАГРУЗКА..."
            return
        }
        try {
        frameCounter++
        if (pendingLandmarkLoad && frameCounter >= 2 && selectedMap == MapId.SHUTOKU_CITY) {
            pendingLandmarkLoad = false
            landmarkProps.load(context.assets, texManager, track, cityTextures?.streetPropAtlas ?: texManager.whiteTexId)
            val builtWorld = cityWorld
            if (builtWorld != null && landmarkProps.lanternLights.isNotEmpty()) {
                (builtWorld.neonLights as? MutableList<WorldPointLight>)?.addAll(landmarkProps.lanternLights)
            }
            lightsCacheDirty = true
            shadowCacheDirty = true
        }
        val now = System.nanoTime()
        val dt = min((now - last) / 1e9f, 0.05f)
        val elapsed = (now - startNs) / 1e9f
        last = now

        val quality = GraphicsSettings.quality

        // Пересборка текстур и буфера bloom при смене профиля LOW / MED / HIGH / ULTRA без потери текстур пропсов!
        if (quality.texResolutionTier != activeTexTier || quality.shadowTexSize != activeShadowSize) {
            cityTextures?.release()
            val rebuilt = CityTextures(context.assets, texManager, quality.texResolutionTier, quality.shadowTexSize)
            cityTextures = rebuilt
            activeTexTier = quality.texResolutionTier
            activeShadowSize = quality.shadowTexSize
            if (landmarkProps.loaded) {
                landmarkProps.updatePropAtlasTexture(rebuilt.streetPropAtlas)
            }
            if (selectedMap == MapId.TOUGE_PASS) {
                tougeForest.ensureLoaded(context.assets, texManager, track, quality.texResolutionTier)
            }
        }
        if (quality.postProcessEnabled) {
            postProcessor.resize(
                surfaceW, surfaceH,
                needBloom = quality.bloomEnabled,
                halfResBloom = quality.bloomHalfRes,
                bloomLevels = quality.bloomPasses,
                maxShortSide = renderCapFor(quality)
            )
        } else if (postProcessor.ready) {
            postProcessor.releaseTargets()
        }

        // В LAN-режиме клиент автоматически подхватывает карту хоста
        if (lan.mode == LanMode.CLIENT && lan.connectedToHost) {
            val hMap = lan.hostMapId
            if (hMap != selectedMap && pendingMapId == null) {
                selectedMap = hMap
                pendingMapId = hMap
            }
        }

        val nextMapId = pendingMapId
        if (nextMapId != null) {
            pendingMapId = null
            cityWorld?.release()
            cityWorld = null
            synchronized(trackCopyLock) {
                track.loadMap(nextMapId)
            }
            hudTrackVersion++
            cityWorld = if (nextMapId == MapId.TOUGE_PASS) TougeBuilder.build(track) else CityBuilder.build(track)
            if (nextMapId == MapId.TOUGE_PASS) {
                tougeForest.ensureLoaded(context.assets, texManager, track, quality.texResolutionTier)
            } else if (!landmarkProps.loaded) {
                pendingLandmarkLoad = true
            }
            Input.clearAll()
            car.reset(currentSpawnSlot())
            physicsAccumulator = 0f
            driftEffects.reset()
            sparksEffect.reset()
            exhaustFlame.reset()
            lightsCacheDirty = true
            shadowCacheDirty = true
            carAssembly?.syncFromPhysics(car.physics, braking = false, reversing = false, headlightsOn = true, dt = 0.016f)
            if (gameMode == GameMode.GARAGE) {
                orbitalCamera.enterGarage(car.h)
            } else {
                orbitalCamera.resetToDriving(car.h)
            }
        }

        val nextCarId = pendingCarId
        if (nextCarId != null) {
            pendingCarId = null
            loadSelectedCar(CarCatalog.byId(nextCarId))
            shadowCacheDirty = true
            if (gameMode == GameMode.GARAGE) {
                orbitalCamera.enterGarage(car.h)
            }
        }
        if (pendingEnterGarage) {
            pendingEnterGarage = false
            Input.clearAll()
            car.reset()
            physicsAccumulator = 0f
            driftEffects.reset()
            sparksEffect.reset()
            exhaustFlame.reset()
            orbitalCamera.enterGarage(car.h)
        }
        if (pendingStartDrive) {
            pendingStartDrive = false
            Input.clearAll()
            car.reset(currentSpawnSlot())
            physicsAccumulator = 0f
            driftEffects.reset()
            sparksEffect.reset()
            exhaustFlame.reset()
            orbitalCamera.resetToDriving(car.h)
        }

        if (techTuningDirty) applyLocalTech(carAssembly?.carId ?: selectedCar.id)
        if (tuningDirty) {
            tuningDirty = false
            applyActiveTuningTo(carAssembly, selectedCar.id)
            shadowCacheDirty = true
            lightsCacheDirty = true
        }

        if (gameMode == GameMode.GARAGE) {
            carAssembly?.syncFromPhysics(car.physics, braking = false, reversing = false, headlightsOn = true, dt = dt)
            sound.updateFromGame(
                car = car,
                gasPressed = false,
                handbrakePressed = false,
                flameInt = 0f,
                dt = dt,
                carId = selectedCar.id
            )
        } else {
            if (Input.reset) {
                car.reset(currentSpawnSlot())
                physicsAccumulator = 0f
                driftEffects.reset()
                sparksEffect.reset()
                exhaustFlame.reset()
                orbitalCamera.resetToDriving(car.h)
                Input.reset = false
            }
            if (!hudEditPaused || lan.isActive) {
                val fixedDt = 1f / 240f
                physicsAccumulator = min(physicsAccumulator + dt, fixedDt * 12f)
                var substeps = 0
                while (physicsAccumulator >= fixedDt && substeps < 12) {
                    car.update(fixedDt)
                    physicsAccumulator -= fixedDt
                    substeps++
                }
            }

            val gasActive = Input.gas && !car.isBraking && !car.isReversing
            carAssembly?.syncFromPhysics(car.physics, car.isBraking, car.isReversing, headlightsOn = true, dt = dt)
            exhaustFlame.update(dt, car, gasActive, carAssembly?.rootNode?.worldMatrix)

            sound.updateFromGame(
                car = car,
                gasPressed = gasActive,
                handbrakePressed = Input.drift,
                flameInt = exhaustFlame.flameIntensity,
                dt = dt,
                carId = selectedCar.id
            )

            driftEffects.update(dt, car.physics, quality, localRoadHeight)
            sparksEffect.update(dt, car.physics)
        }

        // LAN-обмен: отправляем позу локального авто и получаем интерполированные позы соперников
        if (lan.isActive) {
            val flW = car.physics.wheels[WheelId.FL.index]
            lan.publishLocalState(
                carId = selectedCar.id,
                mapId = selectedMap,
                x = car.x, y = car.y, z = car.z,
                vx = car.vx, vz = car.vz,
                yaw = car.h, pitch = car.physics.pitch, roll = car.physics.roll,
                steerRad = flW.steerAngle,
                wheelSpinRad = flW.spinAngle,
                braking = car.isBraking,
                reversing = car.isReversing,
                inDriving = (gameMode == GameMode.DRIVING),
                driftDeg = car.driftAngleDeg,
                smokeIntensity = if (gameMode == GameMode.DRIVING) driftEffects.localSmokeIntensity else 0f,
                flameIntensity = if (gameMode == GameMode.DRIVING) exhaustFlame.flameIntensity else 0f,
                flameLength = exhaustFlame.currentFlameLength,
                paintIsStock = tmpPaintCfg.isStock,
                paintFinishId = tmpPaintCfg.finish.id,
                paintColorInt = tmpPaintCfg.toSrgbColorInt(),
                stance = tmpPaintCfg.stance,
                details = tmpPaintCfg.details
            )
            remotePoseCount = if (gameMode == GameMode.DRIVING) lan.sampleRemotePoses(remotePoses) else 0
            synchronized(remoteCopyLock) {
                hudRemoteCount = remotePoseCount
                for (ri in 0 until remotePoseCount) {
                    hudRemoteX[ri] = remotePoses[ri].x
                    hudRemoteZ[ri] = remotePoses[ri].z
                }
            }
            // Генерируем дым из-под задних колёс и следы шин для ближних соперников в LAN
            if (gameMode == GameMode.DRIVING && remotePoseCount > 0) {
                for (ri in 0 until remotePoseCount) {
                    val rp = remotePoses[ri]
                    if (!rp.active) continue
                    val rdx = rp.x - car.x; val rdz = rp.z - car.z
                    if (rdx * rdx + rdz * rdz > 180f * 180f) continue
                    val rearHalfTrack = when (rp.carId) {
                        CarId.DODGE_CHALLENGER -> 0.90f
                        CarId.TOYOTA_SUPRA -> 0.83f
                        else -> 0.81f
                    }
                    val rearWheelZ = when (rp.carId) {
                        CarId.DODGE_CHALLENGER -> -1.46f
                        CarId.TOYOTA_SUPRA -> -1.28f
                        else -> -1.34f
                    }
                    remoteRoadIndex = if (track.hasElevation) track.nearest(rp.x, rp.z) else 0
                    driftEffects.emitRemoteDrift(
                        dt = dt,
                        slot = rp.slot,
                        carX = rp.x,
                        carZ = rp.z,
                        carVx = rp.vx,
                        carVz = rp.vz,
                        carYaw = rp.yaw,
                        rearHalfTrack = rearHalfTrack,
                        rearWheelZ = rearWheelZ,
                        smokeIntensity = rp.smokeIntensity,
                        braking = rp.braking,
                        quality = quality,
                        surfaceHeightAt = remoteRoadHeight
                    )
                }
            }
        } else {
            remotePoseCount = 0
            if (hudRemoteCount != 0) {
                synchronized(remoteCopyLock) { hudRemoteCount = 0 }
            }
        }

        orbitalCamera.update(dt, elapsed, car, track, quality)
        val ex = orbitalCamera.eyeX
        val ey = orbitalCamera.eyeY
        val ez = orbitalCamera.eyeZ
        val tx = orbitalCamera.lookX
        val ty = orbitalCamera.lookY
        val tz = orbitalCamera.lookZ
        val fov = orbitalCamera.fovDeg
        val nearPlane = if (orbitalCamera.isFirstPerson) 0.08f else 0.35f
        val farPlane = if (selectedMap == MapId.TOUGE_PASS) 2350f else 980f
        Matrix.perspectiveM(proj, 0, fov, aspect, nearPlane, farPlane)
        Matrix.setLookAtM(view, 0, ex, ey, ez, tx, ty, tz, 0f, 1f, 0f)
        Matrix.multiplyMM(vp, 0, proj, 0, view, 0)
        frustum.extractFromVP(vp)

        // 0. Проход динамической карты теней (512 / 1024 / 2048px)
        renderShadowPass(cityWorld, carAssembly, quality)

        val usePost = quality.postProcessEnabled && postProcessor.ready
        // Линейный HDR выводится в буфер ТОЛЬКО если активен float HDR FBO (никогда не пишем линейный HDR в 8-бит RGBA8!)
        val sceneHdr = usePost && postProcessor.isHdrFbo
        if (usePost) {
            postProcessor.beginScene()
        } else {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            GLES30.glViewport(0, 0, surfaceW, surfaceH)
        }

        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)

        var fwdX = tx - ex; var fwdY = ty - ey; var fwdZ = tz - ez
        val fLen = sqrt(fwdX * fwdX + fwdY * fwdY + fwdZ * fwdZ)
        fwdX /= fLen; fwdY /= fLen; fwdZ /= fLen
        var rX = -fwdZ; var rZ = fwdX
        val rLen = sqrt(rX * rX + rZ * rZ)
        rX /= rLen; rZ /= rLen
        val uX = -rZ * fwdY
        val uY = rZ * fwdX - rX * fwdZ
        val uZ = rX * fwdY

        // 1. Ночное небо Токио
        GLES30.glDepthMask(false)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glUseProgram(skyProg)
        GLES30.glUniform3f(uSkyFwd, fwdX, fwdY, fwdZ)
        GLES30.glUniform3f(uSkyRight, rX, 0f, rZ)
        GLES30.glUniform3f(uSkyUp, uX, uY, uZ)
        GLES30.glUniform1f(uSkyTanFov, tan(Math.toRadians(fov * 0.5)).toFloat())
        GLES30.glUniform1f(uSkyAspect, aspect)
        GLES30.glUniform1f(uSkyTime, elapsed)
        GLES30.glUniform1f(uSkyHdr, if (sceneHdr) 1f else 0f)
        GLES30.glUniform1f(uSkyExposure, quality.exposure)
        GLES30.glUniform1f(uSkyContrast, quality.contrast)
        GLES30.glUniform1f(uSkyIsTouge, if (selectedMap == MapId.TOUGE_PASS) 1f else 0f)
        GLES30.glBindVertexArray(skyVao)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
        GLES30.glDepthMask(true)

        // 2. Обновляем ближайшие фонари/вывески (с кэшированием позиции)
        updateNearestLights(quality)
        val tunnelFac = car.tunnelFactor
        val ct = cityTextures
        val world = cityWorld
        val assembly = carAssembly
        val isFpvFrame = orbitalCamera.isFirstPerson
        var modelUniformsUploaded = false

        fun bindModelProgramFrame() {
            GLES30.glUseProgram(modelProg)
            if (!modelUniformsUploaded) {
                modelUniformsUploaded = true
                GLES30.glUniformMatrix4fv(mVP, 1, false, vp, 0)
                GLES30.glUniform3f(mCam, ex, ey, ez)
                GLES30.glUniform1i(mLampCount, quality.activeLamps)
                GLES30.glUniform1i(mNeonCount, quality.activeNeons)
                GLES30.glUniform1i(mQualityTier, quality.tierIndex)
                GLES30.glUniform1f(mTunnelFactor, tunnelFac)
                GLES30.glUniform3fv(mLamps, 8, lampPosBuf, 0)
                GLES30.glUniform3fv(mLampCols, 8, lampColBuf, 0)
                GLES30.glUniform3fv(mNeonPos, 6, neonPosBuf, 0)
                GLES30.glUniform3fv(mNeonCol, 6, neonColBuf, 0)
                val mFx = sin(car.h); val mFz = cos(car.h)
                val mLx = mFz; val mLz = -mFx
                val mSpc = selectedCar
                val mHeadY = mSpc.headlightY + car.y + tmpPaintCfg.stance.rideHeightM
                GLES30.glUniform3f(mHeadL, car.x + mFx * mSpc.headlightZ + mLx * mSpc.headlightHalfX, mHeadY, car.z + mFz * mSpc.headlightZ + mLz * mSpc.headlightHalfX)
                GLES30.glUniform3f(mHeadR, car.x + mFx * mSpc.headlightZ - mLx * mSpc.headlightHalfX, mHeadY, car.z + mFz * mSpc.headlightZ - mLz * mSpc.headlightHalfX)
                GLES30.glUniform3f(mHeadDir, mFx, 0f, mFz)
                GLES30.glUniform3f(mHeadLeft, mLx, 0f, mLz)
                GLES30.glUniform3f(mTailPos, car.x + mFx * mSpc.taillightZ, mSpc.taillightY + car.y + tmpPaintCfg.stance.rideHeightM, car.z + mFz * mSpc.taillightZ)
                GLES30.glUniform1f(mBrake, if (car.isBraking) 1f else 0f)
                GLES30.glUniform3f(mFlamePos, exhaustFlame.worldTipX, exhaustFlame.worldTipY, exhaustFlame.worldTipZ)
                GLES30.glUniform1f(mFlameInt, exhaustFlame.flameIntensity)
                GLES30.glUniformMatrix4fv(mLightVP, 1, false, shadowMapper.lightVP, 0)
                GLES30.glUniform1f(mShadowEnabled, if (shadowMapper.ready) 1f else 0f)
                GLES30.glUniform1f(mShadowTexel, if (shadowMapper.mapSize > 0) 1f / shadowMapper.mapSize else 0f)
                GLES30.glUniform1i(mShadowPcfMode, quality.shadowPcfMode)
                GLES30.glUniform1f(mHdr, if (sceneHdr) 1f else 0f)
                GLES30.glUniform1f(mExposure, quality.exposure)
                GLES30.glUniform1f(mContrast, quality.contrast)

                val envMip = ct?.carEnvMaxMip ?: 0f
                val segIdx = car.nearestIdx.coerceIn(0, track.n - 1)
                GLES30.glUniform1f(mEnvMaxMip, envMip)
                GLES30.glUniform2f(mEnvRot, track.tx[segIdx], track.tz[segIdx])
                GLES30.glUniform1f(mCarGroundY, car.groundY)
                GLES30.glUniform1f(mIsTouge, if (selectedMap == MapId.TOUGE_PASS) 1f else 0f)
            }

            val mShTex = shadowMapper.bindTexId
            if (mShTex != 0) {
                GLES30.glActiveTexture(GLES30.GL_TEXTURE3)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, mShTex)
            }
            val envCubeId = if (selectedMap == MapId.TOUGE_PASS) {
                ct?.tougeEnvCube ?: texManager.fallbackCubeTexId
            } else {
                ct?.carEnvCube ?: texManager.fallbackCubeTexId
            }
            if (envCubeId != 0) {
                GLES30.glActiveTexture(GLES30.GL_TEXTURE7)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_CUBE_MAP, envCubeId)
            }
            val fallback2D = texManager.whiteTexId
            if (fallback2D != 0) {
                GLES30.glActiveTexture(GLES30.GL_TEXTURE1); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, fallback2D)
                GLES30.glActiveTexture(GLES30.GL_TEXTURE2); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, fallback2D)
                GLES30.glActiveTexture(GLES30.GL_TEXTURE4); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, fallback2D)
                GLES30.glActiveTexture(GLES30.GL_TEXTURE5); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, fallback2D)
                GLES30.glActiveTexture(GLES30.GL_TEXTURE6); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, fallback2D)
            }
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        }

        // В виде от 1 лица рисуем непрозрачный кокпит/капот/стойки ДО города -> аппаратный Early-Z отбрасывает ~45% перекрытых пикселей мира!
        if (isFpvFrame && assembly != null) {
            bindModelProgramFrame()
            GLES30.glUniform1f(mReceiveHeadlight, 0f)
            drawModelList(assembly.opaqueDrawList, transparentPass = false, camX = ex, camY = ey, camZ = ez)
            GLES30.glBindVertexArray(0)
        }

        // 3. Город / горный перевал Touge, детализированный асфальт, инстансированный хвойный лес и следы/тень
        if (world != null && ct != null) {
            drawWorld(world, ct, quality, sceneHdr, tunnelFac, ex, ey, ez, elapsed)

            if (selectedMap == MapId.TOUGE_PASS && tougeForest.loaded) {
                val fFx = sin(car.h); val fFz = cos(car.h)
                val fLx = fFz; val fLz = -fFx
                val fSpc = selectedCar
                val fHeadY = fSpc.headlightY + car.y + tmpPaintCfg.stance.rideHeightM
                val fBeamPitchY = (-0.018f - sin(car.physics.pitch)).coerceIn(-0.18f, 0.14f)
                tougeForest.prepareVisible(ex, ey, ez, frustum, quality)
                tougeForest.draw(
                    vp = vp,
                    camX = ex, camY = ey, camZ = ez,
                    elapsed = elapsed,
                    quality = quality,
                    tunnelFac = tunnelFac,
                    lampPosBuf = lampPosBuf,
                    lampColBuf = lampColBuf,
                    headLX = car.x + fFx * fSpc.headlightZ + fLx * fSpc.headlightHalfX,
                    headLY = fHeadY,
                    headLZ = car.z + fFz * fSpc.headlightZ + fLz * fSpc.headlightHalfX,
                    headRX = car.x + fFx * fSpc.headlightZ - fLx * fSpc.headlightHalfX,
                    headRY = fHeadY,
                    headRZ = car.z + fFz * fSpc.headlightZ - fLz * fSpc.headlightHalfX,
                    headDirX = fFx, headDirY = fBeamPitchY, headDirZ = fFz,
                    headLeftX = fLx, headLeftZ = fLz,
                    shadowMapper = shadowMapper,
                    sceneHdr = sceneHdr
                )
            }

            val wFl = car.physics.wheels[WheelId.FL.index].config
            val wRl = car.physics.wheels[WheelId.RL.index].config
            val shSpc = selectedCar
            val shScaleX = if (shSpc.id == CarId.DODGE_CHALLENGER) 1.14f else 1.0f
            val shScaleZ = if (shSpc.id == CarId.DODGE_CHALLENGER) 1.12f else 1.0f
            driftEffects.drawGroundOverlays(
                vp = vp,
                carX = car.x,
                carZ = car.z,
                carYaw = car.h,
                shadowTexId = ct.carShadowTex,
                hdrOutput = sceneHdr,
                drawSkids = quality.skidMarks,
                carY = car.y + tmpPaintCfg.stance.rideHeightM,
                wheelFrontX = kotlin.math.abs(wFl.mountX) + tmpPaintCfg.stance.frontOffsetM,
                wheelFrontZ = wFl.mountZ,
                wheelRearX = kotlin.math.abs(wRl.mountX) + tmpPaintCfg.stance.rearOffsetM,
                wheelRearZ = wRl.mountZ,
                bodyScaleX = shScaleX,
                bodyScaleZ = shScaleZ,
                carGroundY = car.groundY,
                surfaceHeightAt = localRoadHeight
            )

            // Лёгкие контактные тени под машинами соперников в LAN
            if (gameMode == GameMode.DRIVING && remotePoseCount > 0) {
                for (ri in 0 until remotePoseCount) {
                    val rp = remotePoses[ri]
                    if (!rp.active) continue
                    val rdx = rp.x - ex; val rdz = rp.z - ez
                    if (rdx * rdx + rdz * rdz > 220f * 220f) continue
                    if (!frustum.isSphereVisible(rp.x, rp.y + 0.8f, rp.z, 3.5f)) continue
                    remoteRoadIndex = if (track.hasElevation) track.nearest(rp.x, rp.z) else 0
                    val rGroundY = track.surfaceHeightNear(rp.x, rp.z, remoteRoadIndex)
                    val rScX = if (rp.carId == CarId.DODGE_CHALLENGER) 1.14f else 1.0f
                    val rScZ = if (rp.carId == CarId.DODGE_CHALLENGER) 1.12f else 1.0f
                    driftEffects.drawContactShadowOnly(
                        vp = vp,
                        carX = rp.x, carZ = rp.z, carYaw = rp.yaw,
                        shadowTexId = ct.carShadowTex,
                        carY = rp.y + rp.stance.rideHeightM,
                        carGroundY = rGroundY,
                        bodyScaleX = rScX,
                        bodyScaleZ = rScZ,
                        surfaceHeightAt = remoteRoadHeight
                    )
                }
            }
        }

        // 4. Уличные объекты и активный автомобиль (Skyline R34 / Supra MK4 / Dodge Challenger)
        if (assembly != null || landmarkProps.loaded) {
            bindModelProgramFrame()

            // Уличные объекты (столбы, знаки, светофоры, автоматы) получают направленный свет фар
            GLES30.glUniform1f(mHasMetalRoughTex, 0f)
            GLES30.glUniform1f(mHasNormalTex, 0f)
            GLES30.glUniform1f(mNormalScale, 1f)
            GLES30.glUniform1f(mHasOcclusionTex, 0f)
            GLES30.glUniform1f(mOcclusionStrength, 1f)
            GLES30.glUniform1f(mHasEmissiveTex, 0f)
            GLES30.glUniform1f(mHasClearcoatRoughTex, 0f)
            GLES30.glUniform2f(mClearcoatUvScale, 1f, 1f)
            GLES30.glUniform1f(mDetailUvScale, 1f)
            GLES30.glUniform1f(mIsCarPaint, 0f)
            GLES30.glUniform1i(mMatClass, 0)
            GLES30.glUniform1f(mFpvGlass, 0f)
            if (selectedMap == MapId.SHUTOKU_CITY) {
                GLES30.glUniform1f(mReceiveHeadlight, 1f)
                drawLandmarks(quality, ex, ez)
            }

            if (assembly != null) {
                System.arraycopy(assembly.chassisGroup.worldMatrix, 0, localRootMatrixCopy, 0, 16)
                GLES30.glUniform1f(mReceiveHeadlight, 0f)
                if (!isFpvFrame) {
                    drawModelList(assembly.opaqueDrawList, transparentPass = false, camX = ex, camY = ey, camZ = ez, isLocalCar = true)
                }
                drawModelList(assembly.transparentDrawList, transparentPass = true, camX = ex, camY = ey, camZ = ez, isLocalCar = true)
            }

            for (ri in remoteRendered.indices) remoteRendered[ri] = false

            // Отрисовка машин соперников в LAN (переиспользуем модели из assemblyPool без дублирования VRAM!)
            if (gameMode == GameMode.DRIVING && remotePoseCount > 0) {
                var sharedLocalTouched = false
                for (ri in 0 until remotePoseCount) {
                    val rp = remotePoses[ri]
                    if (!rp.active) continue
                    val rdx = rp.x - ex; val rdz = rp.z - ez
                    if (rdx * rdx + rdz * rdz > 260f * 260f) continue
                    if (!frustum.isSphereVisible(rp.x, rp.y + 0.9f, rp.z, 3.6f)) continue

                    val rAsm = obtainCarAssembly(rp.carId) ?: continue
                    if (rAsm === assembly) sharedLocalTouched = true
                    rAsm.applyPaint(
                        isStock = rp.paintIsStock,
                        linR = CarPaintConfig.srgbByteToLinear(rp.paintR),
                        linG = CarPaintConfig.srgbByteToLinear(rp.paintG),
                        linB = CarPaintConfig.srgbByteToLinear(rp.paintB),
                        finish = rp.paintFinish,
                        whiteTexId = texManager.whiteTexId
                    )
                    rp.stance.applyTo(rAsm)
                    val details = rp.details
                    rAsm.applyDetails(details.rimColorIdx, details.caliperColorIdx, details.windowTintPct, texManager.whiteTexId)
                    rAsm.syncFromNetwork(
                        x = rp.x, y = rp.y, z = rp.z,
                        yawRad = rp.yaw, pitchRad = rp.pitch, rollRad = rp.roll,
                        steerRad = rp.steerRad, wheelSpinRad = rp.wheelSpinRad,
                        braking = rp.braking, reversing = rp.reversing, headlightsOn = rp.headlightsOn
                    )
                    System.arraycopy(rAsm.chassisGroup.worldMatrix, 0, remoteRootMatrices[ri], 0, 16)
                    remoteRendered[ri] = true

                    val rGroundY = if (track.hasElevation) track.surfaceHeight(rp.x, rp.z) else 0f
                    GLES30.glUniform1f(mCarGroundY, rGroundY)
                    // Машина соперника освещается вашими фарами при парном дрифте!
                    GLES30.glUniform1f(mReceiveHeadlight, 1f)
                    drawModelList(rAsm.opaqueDrawList, transparentPass = false, camX = ex, camY = ey, camZ = ez, isLocalCar = false)
                    drawModelList(rAsm.transparentDrawList, transparentPass = true, camX = ex, camY = ey, camZ = ez, isLocalCar = false)
                }
                if (sharedLocalTouched && assembly != null) {
                    applyActiveTuningTo(assembly, selectedCar.id)
                    assembly.syncFromPhysics(car.physics, car.isBraking, car.isReversing, headlightsOn = true, dt = 0f)
                }
            }
            GLES30.glBindVertexArray(0)
        }

        // 5. Короткие синие вспышки пламени из выхлопной трубы (свои + соперников в LAN) + искры от столкновений
        if (assembly != null) {
            exhaustFlame.draw(vp, localRootMatrixCopy, elapsed, sceneHdr)
        }
        if (gameMode == GameMode.DRIVING && remotePoseCount > 0) {
            for (ri in 0 until remotePoseCount) {
                if (!remoteRendered[ri]) continue
                val rp = remotePoses[ri]
                if (rp.flameIntensity > 0.02f) {
                    exhaustFlame.drawForSpec(
                        vp = vp,
                        carWorldMatrix = remoteRootMatrices[ri],
                        spec = CarCatalog.byId(rp.carId),
                        intensity = rp.flameIntensity,
                        length = rp.flameLength,
                        elapsed = elapsed,
                        hdrOutput = sceneHdr,
                        phaseOffset = ri * 1.13f
                    )
                }
            }
        }
        sparksEffect.draw(vp, ex, ey, ez, sceneHdr)

        // 6. Объёмный вращающийся дым дрифта и торможения
        if (ct != null && quality.driftParticles) {
            val cFx = sin(car.h); val cFz = cos(car.h)
            val cLx = cFz; val cLz = -cFx
            val sSpc = selectedCar
            val tailBaseX = car.x + cFx * sSpc.taillightZ
            val tailBaseY = sSpc.taillightY + car.y + tmpPaintCfg.stance.rideHeightM
            val tailBaseZ = car.z + cFz * sSpc.taillightZ
            driftEffects.drawSmoke(
                vp = vp,
                camX = ex, camY = ey, camZ = ez,
                camRightX = rX, camRightY = 0f, camRightZ = rZ,
                camUpX = uX, camUpY = uY, camUpZ = uZ,
                tailLX = tailBaseX + cLx * sSpc.taillightHalfX,
                tailLY = tailBaseY,
                tailLZ = tailBaseZ + cLz * sSpc.taillightHalfX,
                tailRX = tailBaseX - cLx * sSpc.taillightHalfX,
                tailRY = tailBaseY,
                tailRZ = tailBaseZ - cLz * sSpc.taillightHalfX,
                lamp0X = lampPosBuf[0], lamp0Y = lampPosBuf[1], lamp0Z = lampPosBuf[2],
                lamp0R = lampColBuf[0], lamp0G = lampColBuf[1], lamp0B = lampColBuf[2],
                lamp1X = lampPosBuf[3], lamp1Y = lampPosBuf[4], lamp1Z = lampPosBuf[5],
                lamp1R = lampColBuf[3], lamp1G = lampColBuf[4], lamp1B = lampColBuf[5],
                flameX = exhaustFlame.worldTipX,
                flameY = exhaustFlame.worldTipY,
                flameZ = exhaustFlame.worldTipZ,
                flameInt = exhaustFlame.flameIntensity,
                braking = car.isBraking,
                smokeTexId = ct.smokeSprite,
                hdrOutput = sceneHdr,
                groundY = car.groundY
            )
        }

        // 7. Постобработка (единый HDR-конвейер для MED/HIGH/ULTRA + пирамидальный Bloom для HIGH/ULTRA)
        if (usePost) {
            val speedFxAmt = if (quality.speedFx) ((car.speed - 32f) / 34f).coerceIn(0f, 1f) else 0f
            postProcessor.endSceneAndPresent(
                bloomEnabled = quality.bloomEnabled,
                bloomStrength = quality.bloomStrength,
                bloomThreshold = quality.bloomThreshold,
                exposure = quality.exposure,
                contrast = quality.contrast,
                vignetteStrength = quality.vignetteStrength,
                speedFx = speedFxAmt,
                sharpenStrength = quality.sharpenStrength
            )
        }

        // Обновляем живую телеметрию HUD без аллокаций (спидометр + тахометр + GPS мини-карта)
        val err = loadError
        hudError = err
        if (err != null) {
            hud = err
        } else if (gameMode == GameMode.GARAGE) {
            if (hud.isNotEmpty()) hud = ""
        } else {
            val prof = selectedCar.physicsProfile
            val rpmSpan = max(1000f, prof.redlineRpm - prof.idleRpm)
            hudSpeedKmh = (car.speed * 3.6f).toInt().coerceAtLeast(0)
            hudRpmNorm = ((car.rpm - prof.idleRpm) / rpmSpan).coerceIn(0f, 1f)
            hudGear = car.gear
            hudReversing = car.isReversing
            hudLap = car.lap
            hudLapTimeSec = car.lapTime
            hudBestTimeSec = car.best
            hudDriftDeg = abs(car.driftAngleDeg).toInt()
            hudCarX = car.x
            hudCarZ = car.z
            hudCarHeading = car.h
            hudNearestIdx = car.nearestIdx
        }

        // ЖЁСТКИЙ СТАБИЛЬНЫЙ ЛОК НА 60 FPS (16.667 мс на кадр, монотонный таймер — никогда не разгоняется выше 60 FPS!)
        val frameBudgetNs = 16_666_667L
        val afterDrawNs = System.nanoTime()
        if (nextFrameDeadlineNs == 0L || afterDrawNs - nextFrameDeadlineNs > frameBudgetNs * 2L) {
            nextFrameDeadlineNs = now + frameBudgetNs
        } else {
            nextFrameDeadlineNs += frameBudgetNs
        }
        val remainNs = nextFrameDeadlineNs - afterDrawNs
        if (remainNs > 1_200_000L) {
            val sleepMs = (remainNs - 500_000L) / 1_000_000L
            if (sleepMs > 0L) {
                try {
                    Thread.sleep(sleepMs)
                } catch (_: InterruptedException) {
                }
            }
        }
        } catch (t: Throwable) {
            val msg = "RENDER ERROR: ${t.javaClass.simpleName}: ${t.message}"
            loadError = msg
            hud = msg
        }
    }
}
