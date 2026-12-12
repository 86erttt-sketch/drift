package com.example.shutoku

import kotlin.math.*

enum class WheelId(val index: Int) {
    FL(0),
    FR(1),
    RL(2),
    RR(3)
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
    var grounded: Boolean = true
}

interface TireModel {
    fun computeForces(
        wheel: WheelState,
        vLong: Float,
        vLat: Float,
        normalLoad: Float,
        handbrakeActive: Boolean,
        outFxFy: FloatArray
    )
}

/**
 * Упрощённая физическая модель шин по формуле Пацейки с фрикционным эллипсом
 * (combined slip) и зависимостью коэффициента сцепления от вертикальной нагрузки.
 */
class PacejkaTireModel : TireModel {
    private fun magic(x: Float, b: Float, c: Float, e: Float): Float {
        val bx = b * x
        return sin(c * atan(bx - e * (bx - atan(bx))))
    }

    override fun computeForces(
        wheel: WheelState,
        vLong: Float,
        vLat: Float,
        normalLoad: Float,
        handbrakeActive: Boolean,
        outFxFy: FloatArray
    ) {
        val denomLong = max(abs(vLong), 2.5f)
        val sr = ((wheel.angularVelocity * wheel.config.radius - vLong) / denomLong).coerceIn(-1.5f, 1.5f)
        val denomLat = max(abs(vLong), 1.6f)
        val sa = atan2(-vLat, denomLat)

        wheel.slipRatio = sr
        wheel.slipAngle = sa

        if (normalLoad <= 1f) {
            outFxFy[0] = 0f
            outFxFy[1] = 0f
            return
        }

        // Положительный статический запас устойчивости на прямой (зад >= перед по жёсткости увода),
        // а ручник или пробуксовка задней оси разрывают сцепление через круг трения -> управляемый дрифт.
        val muBase: Float
        val bLat: Float
        if (wheel.config.isSteerable) {
            muBase = 1.24f
            bLat = 7.4f
        } else if (handbrakeActive && wheel.config.hasHandbrake) {
            muBase = 0.58f
            bLat = 5.2f
        } else {
            muBase = 1.24f
            bLat = 8.2f
        }

        // Чувствительность сцепления к нагрузке (load sensitivity)
        val mu = muBase * (1f - 0.05f * min(2f, normalLoad / 4000f))

        var fxNorm = magic(sr, 11.0f, 1.45f, 0.25f)
        var fyNorm = magic(sa, bLat, 1.38f, 0.35f)

        val combined = hypot(fxNorm, fyNorm)
        if (combined > 1f) {
            fxNorm /= combined
            fyNorm /= combined
        }

        outFxFy[0] = fxNorm * mu * normalLoad
        outFxFy[1] = fyNorm * mu * normalLoad
    }
}

/**
 * 6-DOF физика Nissan Silvia Spec-R (S15):
 * - 4 независимые стойки подвески (пружина, раздельные демпферы сжатия/отбоя, стабилизаторы)
 * - Реальный перенос веса (клевок при торможении, приседание на газе, крен в повороте)
 * - Индивидуальное сцепление каждого колеса по нагрузке Fz
 * - Задний привод с 2-way LSD, 6-ступенчатой КПП и естественным самовыравниванием кастера
 */
class VehiclePhysics(
    private val tireModel: TireModel = PacejkaTireModel()
) {
    // Параметры Nissan Silvia S15 Spec-R
    private val mass = 1240f
    private val gravity = 9.81f
    private val cgHeight = 0.45f
    private val inertiaPitch = 1850f
    private val inertiaYaw = 1900f
    private val inertiaRoll = 480f
    private val wheelInertia = 1.25f

    private val gearRatios = floatArrayOf(3.30f, 2.08f, 1.48f, 1.14f, 0.90f, 0.72f)
    private val finalDrive = 3.70f

    val wheels = arrayOf(
        WheelState(WheelConfig(WheelId.FL,  0.7303f, 0.3083f,  1.2558f, 0.3083f, 0.16f, 36000f, 3600f, 4200f, 15000f, true,  false, 0.66f, false)),
        WheelState(WheelConfig(WheelId.FR, -0.7303f, 0.3083f,  1.2558f, 0.3083f, 0.16f, 36000f, 3600f, 4200f, 15000f, true,  false, 0.66f, false)),
        WheelState(WheelConfig(WheelId.RL,  0.7303f, 0.3083f, -1.2710f, 0.3083f, 0.16f, 32000f, 3600f, 4200f, 14000f, false, true,  0.34f, true)),
        WheelState(WheelConfig(WheelId.RR, -0.7303f, 0.3083f, -1.2710f, 0.3083f, 0.16f, 32000f, 3600f, 4200f, 14000f, false, true,  0.34f, true))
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

    // Управление и трансмиссия
    var steerInput: Float = 0f
    var engineRpm: Float = 950f
    var gear: Int = 1
    var forwardSpeed: Float = 0f
    var lateralSpeed: Float = 0f
    var tireSlipAudio: Float = 0f

    val speed: Float get() = hypot(vx, vz)
    val driftAngleDeg: Float
        get() = if (speed > 2.5f) {
            Math.toDegrees(atan2(lateralSpeed.toDouble(), max(abs(forwardSpeed), 0.5f).toDouble())).toFloat()
        } else 0f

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
        steerInput = 0f
        engineRpm = 950f
        gear = 1
        forwardSpeed = 0f
        lateralSpeed = 0f
        tireSlipAudio = 0f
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

        // 1. Рулевое управление с адаптивным выворотом и естественным кастером
        val targetSteer = (if (left) 1f else 0f) - (if (right) 1f else 0f)
        val steerRate = if (abs(targetSteer) > 0.01f) 9.0f else 10.0f
        steerInput += (targetSteer - steerInput) * min(1f, dt * steerRate)

        val slipAngleCar = if (vf > 1.5f) atan2(vl, max(abs(vf), 2.0f)) else 0f
        val slipFactor = min(1f, abs(vl) / 5.0f)
        val speedLimit = 1f / (1f + max(0f, sp - 14f) * (0.024f * (1f - 0.70f * slipFactor)))
        val maxRad = Math.toRadians(48.0).toFloat()
        val casterLimit = Math.toRadians(38.0).toFloat()
        val casterAlign = if (sp > 5f) (slipAngleCar * 0.72f).coerceIn(-casterLimit, casterLimit) else 0f
        val userSteer = steerInput * maxRad * speedLimit
        val lockLimit = Math.toRadians(52.0).toFloat()
        val baseSteer = (userSteer + casterAlign * (1f - 0.45f * abs(steerInput))).coerceIn(-lockLimit, lockLimit)

        // 2. Расчёт 4 стоек подвески по высоте поверхности под каждым колесом
        val sinPitch = sin(pitch)
        val sinRoll = sin(roll)
        for (i in 0 until 4) {
            val cfg = wheels[i].config
            val wx = x + fx * cfg.mountZ + lx * cfg.mountX
            val wz = z + fz * cfg.mountZ + lz * cfg.mountX
            val groundY = surfaceHeightAt(wx, wz)
            val deltaMountY = (y - groundY) - cfg.mountZ * sinPitch + cfg.mountX * sinRoll
            newComps[i] = (staticCompression - deltaMountY).coerceIn(0f, cfg.maxTravel)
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
            w.suspensionOffsetY = (c - staticCompression).coerceIn(-0.075f, 0.075f)
            w.grounded = c > 0.001f

            val damper = if (w.compressionVel >= 0f) cfg.damperCompression else cfg.damperRebound
            val fSpring = cfg.springStiffness * c + damper * w.compressionVel
            val fArb = cfg.antiRollStiffness * (c - newComps[i xor 1])
            val fzWheel = max(0f, fSpring + fArb)
            w.normalLoad = fzWheel

            totalVerticalForce += fzWheel
            torquePitch += -cfg.mountZ * fzWheel
            torqueRoll += cfg.mountX * fzWheel
        }

        // 3. Трансмиссия и двигатель SR20DET (6 передач, переключение по скорости дороги)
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

        for (i in 0 until 4) prevOmegas[i] = wheels[i].angularVelocity
        val avgRearOmega = 0.5f * (prevOmegas[2] + prevOmegas[3])
        val wheelRpm = abs(avgRearOmega) * totalRatio * 9.5493f
        val targetRpm = (wheelRpm + if (gas) 350f else 0f).coerceIn(950f, 7800f)
        engineRpm += (targetRpm - engineRpm) * min(1f, dt * 16f)

        val rpmNorm = ((engineRpm - 1000f) / 6600f).coerceIn(0f, 1f)
        val wheelDriveTorque = if (gas) {
            val engTorque = if (engineRpm >= 7750f) 0f else (310f + 180f * sin(rpmNorm * PI.toFloat() * 0.85f))
            engTorque * totalRatio * 0.90f
        } else {
            val engBrake = -45f * tanh(avgRearOmega / 4.0f)
            engBrake * totalRatio * 0.35f
        }

        // 4. Индивидуальные силы шин и динамика вращения каждого из 4 колёс
        var sumForceCarX = 0f
        var sumForceCarZ = 0f
        var torqueYaw = 0f
        val reversing = brake && vf < 0.6f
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

            // Локальная скорость пятна контакта колеса в СК кузова
            val vxCar = vl + yawRate * cfg.mountZ
            val vzCar = vf - yawRate * cfg.mountX
            val cs = cos(w.steerAngle)
            val sn = sin(w.steerAngle)
            val vLong = vzCar * cs + vxCar * sn
            val vLat = vxCar * cs - vzCar * sn

            tireModel.computeForces(w, vLong, vLat, w.normalLoad, drift, tireOut)
            var wFx = tireOut[0]
            var wFy = tireOut[1]

            // Гашение микродрожания на стоянке
            if (sp < 0.4f && !gas && !reversing) {
                val damp = sp / 0.4f
                wFy *= damp
                if (abs(w.angularVelocity) < 0.2f) wFx *= damp
            }
            w.forceLongitudinal = wFx
            w.forceLateral = wFy

            // Метрика проскальзывания для звука резины
            if (w.grounded && sp > 2.5f) {
                val slipLatSpeed = abs(vLat)
                val slipLongSpeed = abs(w.angularVelocity * cfg.radius - vLong) * 0.65f
                maxSlipMetric = max(maxSlipMetric, max(slipLatSpeed, slipLongSpeed))
            }

            // Крутящий момент колеса (привод, 2-way LSD, тормоз, ручник)
            var tDrive = if (cfg.isDriven) wheelDriveTorque * 0.5f else 0f
            var tBrakeMag: Float
            if (reversing && cfg.isDriven) {
                tDrive = if (vf > -14f) -1600f else 0f
                tBrakeMag = 0f
            } else {
                tBrakeMag = if (brake) 5200f * cfg.brakeBias else 0f
            }
            if (drift && cfg.hasHandbrake) {
                tBrakeMag += 4800f
            }

            val tLsd = if (cfg.isDriven) {
                (prevOmegas[if (i == 2) 3 else 2] - prevOmegas[i]) * 160f
            } else 0f

            val tTire = -wFx * cfg.radius
            val tRollRes = -w.angularVelocity * 0.55f

            w.angularVelocity += ((tDrive + tLsd + tTire + tRollRes) / wheelInertia) * dt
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

            // Силы шины обратно в СК кузова (X=влево, Z=вперед)
            val fCarZ = wFx * cs - wFy * sn
            val fCarX = wFx * sn + wFy * cs
            sumForceCarZ += fCarZ
            sumForceCarX += fCarX
            torqueYaw += cfg.mountZ * fCarX - cfg.mountX * fCarZ
        }

        tireSlipAudio = maxSlipMetric

        // 5. Аэродинамика и перенос веса на кузов
        sumForceCarZ += -0.34f * vf * abs(vf) - 14.0f * vf
        sumForceCarX += -0.30f * vl * abs(vl)

        torquePitch += -cgHeight * sumForceCarZ - pitchRate * 720f
        torqueRoll += cgHeight * sumForceCarX - rollRate * 280f
        torqueYaw -= yawRate * 420f

        // 6. Интегрирование 6-DOF
        vy += (totalVerticalForce / mass) * dt
        y = (y + vy * dt).coerceIn(-0.08f, 0.12f)

        pitchRate += (torquePitch / inertiaPitch) * dt
        pitch = (pitch + pitchRate * dt).coerceIn(-0.12f, 0.12f)

        rollRate += (torqueRoll / inertiaRoll) * dt
        roll = (roll + rollRate * dt).coerceIn(-0.16f, 0.16f)

        val axWorld = (fx * sumForceCarZ + lx * sumForceCarX) / mass
        val azWorld = (fz * sumForceCarZ + lz * sumForceCarX) / mass
        vx += axWorld * dt
        vz += azWorld * dt

        if (sp < 0.15f && !gas && !brake) {
            val stopDamp = max(0f, 1f - dt * 10f)
            vx *= stopDamp
            vz *= stopDamp
            yawRate *= stopDamp
        }

        x += vx * dt
        z += vz * dt

        yawRate += (torqueYaw / inertiaYaw) * dt
        yaw += yawRate * dt
    }

    /** Мягкое скольжение вдоль отбойника при выходе за ширину трассы. */
    fun resolveBarrierCollision(nx: Float, nz: Float, penetration: Float) {
        x -= nx * penetration
        z -= nz * penetration
        val vn = vx * nx + vz * nz
        if (vn > 0f) {
            // Почти неупругое скольжение (wall-tap) вместо резкого отскока
            vx -= nx * vn * 1.12f
            vz -= nz * vn * 1.12f
            val scrapeDamp = 1f - min(vn * 0.008f, 0.22f)
            vx *= scrapeDamp
            vz *= scrapeDamp
            yawRate *= 0.85f
        }
    }
}
