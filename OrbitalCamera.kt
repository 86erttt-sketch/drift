package com.example.shutoku

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

enum class CameraMode(val label: String) {
    CHASE("DRV"),
    FIRST_PERSON("1-Е"),
    ORBIT("360°"),
    PRESET_REAR("ЗАД"),
    PRESET_FRONT("ПЕРЕД"),
    PRESET_LEFT("ЛЕВО"),
    PRESET_RIGHT("ПРАВО"),
    PRESET_TOP("ВЕРХ"),
    PRESET_WHEEL("КОЛЕСО"),
    GARAGE("ГАРАЖ")
}

/**
 * Полноценная система камер Shutoku Drift:
 * - Стандартная динамическая камера вождения (CHASE)
 * - 6 готовых ракурсов осмотра (сзади, спереди, слева, справа, сверху, низкий возле колёс)
 * - Свободная орбитальная камера 360° (1 палец — вращение, 2 пальца — зум)
 * - Мягкое сглаживание и защита от прохождения сквозь кузов автомобиля, асфальт, отбойники и потолок тоннеля
 */
class OrbitalCamera {
    @Volatile
    var mode: CameraMode = CameraMode.CHASE
        private set

    @Volatile private var targetYawRel: Float = 0f
    @Volatile private var targetPitch: Float = 0.24f
    @Volatile private var targetDist: Float = 6.3f
    @Volatile private var targetLookY: Float = 0.85f
    @Volatile private var targetLookX: Float = 0f
    @Volatile private var targetLookZ: Float = 0f

    private var smoothYawRel: Float = 0f
    private var smoothPitch: Float = 0.24f
    private var smoothDist: Float = 6.55f
    private var smoothLookY: Float = 0.85f
    private var smoothLookX: Float = 0f
    private var smoothLookZ: Float = 0f

    private var chaseHeading: Float = 0f
    private var chaseLatOffset: Float = 0f
    private var smoothChaseY: Float = 0f
    private var initialized: Boolean = false
    @Volatile private var baseChaseDist: Float = 6.55f
    @Volatile private var garageBaseDist: Float = 5.45f
    @Volatile private var wheelFocusZ: Float = 1.34f
    @Volatile private var fpvEyeX: Float = 0.00f
    @Volatile private var fpvEyeY: Float = 1.18f
    @Volatile private var fpvEyeZ: Float = 0.44f
    @Volatile private var fpvPitchRad: Float = -0.044f
    @Volatile private var fpvUserYaw: Float = 0f
    @Volatile private var fpvUserPitch: Float = 0f
    @Volatile private var fpvLookPause: Float = 0f
    private var smoothFpvDriftYaw: Float = 0f
    private var smoothFpvUserYaw: Float = 0f
    private var smoothFpvUserPitch: Float = 0f
    private var smoothFpvHeadSway: Float = 0f
    @Volatile private var garageUserPause: Float = 0f

    var eyeX: Float = 0f; private set
    var eyeY: Float = 2.15f; private set
    var eyeZ: Float = -6.3f; private set
    var lookX: Float = 0f; private set
    var lookY: Float = 0.96f; private set
    var lookZ: Float = 5.8f; private set
    var fovDeg: Float = 56f; private set

    private val projBuf = FloatArray(5)

    val isDrivingMode: Boolean get() = mode == CameraMode.CHASE || mode == CameraMode.FIRST_PERSON
    val isFirstPerson: Boolean get() = mode == CameraMode.FIRST_PERSON
    val isGarageMode: Boolean get() = mode == CameraMode.GARAGE

    fun setVehicleFraming(
        chaseDist: Float,
        garageDist: Float,
        wheelZ: Float,
        eyeLocalX: Float = 0f,
        eyeLocalY: Float = 1.18f,
        eyeLocalZ: Float = 0.44f,
        eyePitchDeg: Float = -2.5f
    ) {
        baseChaseDist = chaseDist
        garageBaseDist = garageDist
        wheelFocusZ = wheelZ
        fpvEyeX = eyeLocalX
        fpvEyeY = eyeLocalY
        fpvEyeZ = eyeLocalZ
        fpvPitchRad = Math.toRadians(eyePitchDeg.toDouble()).toFloat()
        if (mode == CameraMode.GARAGE) {
            targetDist = garageDist
        } else if (mode == CameraMode.CHASE) {
            targetDist = chaseDist
        }
    }

    fun enterGarage(carHeading: Float? = null) {
        mode = CameraMode.GARAGE
        targetYawRel = 2.48f
        targetPitch = 0.21f
        targetDist = garageBaseDist
        targetLookX = 0f; targetLookY = 0.72f; targetLookZ = 0.08f
        smoothYawRel = targetYawRel
        smoothPitch = targetPitch
        smoothDist = targetDist
        smoothLookX = targetLookX; smoothLookY = targetLookY; smoothLookZ = targetLookZ
        garageUserPause = 0f
        if (carHeading != null) {
            chaseHeading = carHeading
            chaseLatOffset = 0f
            initialized = true
        }
    }

    fun resetToDriving(carHeading: Float? = null) {
        mode = CameraMode.CHASE
        targetYawRel = 0f
        targetPitch = 0.24f
        targetDist = baseChaseDist
        targetLookX = 0f; targetLookY = 0.85f; targetLookZ = 0f
        if (carHeading != null) {
            chaseHeading = carHeading
            chaseLatOffset = 0f
            initialized = true
        }
    }

    fun cyclePreset(): CameraMode {
        val next = when (mode) {
            CameraMode.CHASE, CameraMode.ORBIT -> CameraMode.FIRST_PERSON
            CameraMode.FIRST_PERSON -> CameraMode.PRESET_REAR
            CameraMode.PRESET_REAR -> CameraMode.PRESET_FRONT
            CameraMode.PRESET_FRONT -> CameraMode.PRESET_LEFT
            CameraMode.PRESET_LEFT -> CameraMode.PRESET_RIGHT
            CameraMode.PRESET_RIGHT -> CameraMode.PRESET_TOP
            CameraMode.PRESET_TOP -> CameraMode.PRESET_WHEEL
            CameraMode.PRESET_WHEEL -> CameraMode.CHASE
            CameraMode.GARAGE -> CameraMode.GARAGE
        }
        applyPreset(next)
        return next
    }

    private fun applyPreset(preset: CameraMode) {
        mode = preset
        when (preset) {
            CameraMode.CHASE -> {
                targetYawRel = 0f; targetPitch = 0.24f; targetDist = baseChaseDist
                targetLookX = 0f; targetLookY = 0.85f; targetLookZ = 0f
            }
            CameraMode.FIRST_PERSON -> {
                fpvUserYaw = 0f
                fpvUserPitch = 0f
                fpvLookPause = 0f
                smoothFpvUserYaw = 0f
                smoothFpvUserPitch = 0f
                smoothFpvDriftYaw = 0f
                smoothFpvHeadSway = 0f
            }
            CameraMode.PRESET_REAR -> {
                targetYawRel = 0f; targetPitch = 0.20f; targetDist = 5.65f
                targetLookX = 0f; targetLookY = 0.78f; targetLookZ = 0f
            }
            CameraMode.PRESET_FRONT -> {
                targetYawRel = Math.PI.toFloat(); targetPitch = 0.16f; targetDist = 5.50f
                targetLookX = 0f; targetLookY = 0.72f; targetLookZ = 0.2f
            }
            CameraMode.PRESET_LEFT -> {
                targetYawRel = (Math.PI * 0.5).toFloat(); targetPitch = 0.14f; targetDist = 5.50f
                targetLookX = 0f; targetLookY = 0.72f; targetLookZ = 0f
            }
            CameraMode.PRESET_RIGHT -> {
                targetYawRel = -(Math.PI * 0.5).toFloat(); targetPitch = 0.14f; targetDist = 5.50f
                targetLookX = 0f; targetLookY = 0.72f; targetLookZ = 0f
            }
            CameraMode.PRESET_TOP -> {
                targetYawRel = 0f; targetPitch = 1.24f; targetDist = 9.5f
                targetLookX = 0f; targetLookY = 0.60f; targetLookZ = 0f
            }
            CameraMode.PRESET_WHEEL -> {
                targetYawRel = 1.18f; targetPitch = 0.06f; targetDist = 3.15f
                targetLookX = 0.68f; targetLookY = 0.38f; targetLookZ = wheelFocusZ
            }
            CameraMode.ORBIT, CameraMode.GARAGE -> {}
        }
    }

    fun onOrbitDrag(dxPx: Float, dyPx: Float, screenMinDim: Float) {
        val norm = max(320f, screenMinDim)
        if (mode == CameraMode.FIRST_PERSON) {
            // Свайп в виде от 1 лица поворачивает голову водителя (осмотр вбок при дрифте) с автовозвратом
            fpvUserYaw = (fpvUserYaw - (dxPx / norm) * 2.6f).coerceIn(-1.15f, 1.15f)
            fpvUserPitch = (fpvUserPitch - (dyPx / norm) * 1.4f).coerceIn(-0.24f, 0.22f)
            fpvLookPause = 1.6f
            return
        }
        if (mode == CameraMode.CHASE) {
            mode = CameraMode.ORBIT
            targetYawRel = 0f
            targetPitch = 0.24f
            targetDist = 5.8f
            targetLookX = 0f; targetLookY = 0.76f; targetLookZ = 0f
            smoothYawRel = targetYawRel
            smoothPitch = targetPitch
            smoothDist = targetDist
            smoothLookX = targetLookX; smoothLookY = targetLookY; smoothLookZ = targetLookZ
        } else if (mode == CameraMode.GARAGE) {
            garageUserPause = 4.5f
        } else if (mode != CameraMode.ORBIT) {
            mode = CameraMode.ORBIT
            targetLookX = 0f; targetLookY = 0.76f; targetLookZ = 0f
        }
        targetYawRel -= (dxPx / norm) * 4.4f
        targetPitch = (targetPitch + (dyPx / norm) * 2.8f).coerceIn(0.05f, 1.36f)
    }

    fun onOrbitPinch(deltaDistPx: Float, screenMinDim: Float) {
        if (mode == CameraMode.FIRST_PERSON) return
        val norm = max(320f, screenMinDim)
        if (mode == CameraMode.CHASE) {
            mode = CameraMode.ORBIT
            targetYawRel = 0f
            targetPitch = 0.24f
            targetDist = 5.8f
            targetLookX = 0f; targetLookY = 0.76f; targetLookZ = 0f
        } else if (mode == CameraMode.GARAGE) {
            garageUserPause = 4.5f
        } else if (mode != CameraMode.ORBIT) {
            mode = CameraMode.ORBIT
        }
        targetDist = (targetDist - (deltaDistPx / norm) * 11.0f).coerceIn(3.15f, 15.0f)
    }

    fun update(dt: Float, elapsed: Float, car: Car, track: Track, quality: QualityLevel) {
        if (!initialized) {
            chaseHeading = car.h
            smoothChaseY = car.y
            initialized = true
        }

        if (mode == CameraMode.CHASE) {
            val targetH = if (car.forwardSpeed > 4.5f) {
                val velH = atan2(car.vx, car.vz)
                val diff = atan2(sin(velH - car.h), cos(velH - car.h))
                car.h + diff * 0.44f
            } else car.h
            val dh = targetH - chaseHeading
            chaseHeading += atan2(sin(dh), cos(dh)) * min(1f, dt * 5.4f)

            val targetLatSway = (car.physics.lateralSpeed * 0.045f).coerceIn(-0.65f, 0.65f)
            chaseLatOffset += (targetLatSway - chaseLatOffset) * min(1f, dt * 4.5f)

            val speedNorm = ((car.speed - 22f) / 36f).coerceIn(0f, 1f)
            val speedShake = if (quality.speedFx && car.speed > 34f) {
                sin(elapsed * 42f) * 0.013f * speedNorm
            } else 0f

            val cfx = sin(chaseHeading)
            val cfz = cos(chaseHeading)
            val clx = cfz
            val clz = -cfx

            if (kotlin.math.abs(car.y - smoothChaseY) > 4.0f) {
                smoothChaseY = car.y
            } else {
                smoothChaseY += (car.y - smoothChaseY) * min(1f, dt * 10.0f)
            }
            val camBaseY = if (track.hasElevation) smoothChaseY else 0f
            val slopeLookBias = if (track.hasElevation) (-car.physics.pitch * 4.5f).coerceIn(-0.45f, 0.45f) else 0f

            val camDist = baseChaseDist + speedNorm * 0.65f
            eyeX = car.x - cfx * camDist + clx * chaseLatOffset
            eyeY = camBaseY + 2.15f - speedNorm * 0.14f + speedShake
            eyeZ = car.z - cfz * camDist + clz * chaseLatOffset
            lookX = car.x + cfx * 5.8f
            lookY = camBaseY + 0.96f + slopeLookBias + speedShake * 0.5f
            lookZ = car.z + cfz * 5.8f
            fovDeg = 56f + min(car.speed * 0.28f, 18f)
        } else if (mode == CameraMode.FIRST_PERSON) {
            // Вид от 1 лица (салон/кокпит): точная привязка к месту водителя, естественный поворот взгляда в занос (Drift Neck FX)
            // и мягкая стабилизация горизонта при кренах подвески
            if (fpvLookPause > 0f) {
                fpvLookPause = max(0f, fpvLookPause - dt)
            } else {
                val rec = min(1f, dt * 4.5f)
                fpvUserYaw += (0f - fpvUserYaw) * rec
                fpvUserPitch += (0f - fpvUserPitch) * rec
            }
            smoothFpvUserYaw += (fpvUserYaw - smoothFpvUserYaw) * min(1f, dt * 11f)
            smoothFpvUserPitch += (fpvUserPitch - smoothFpvUserPitch) * min(1f, dt * 11f)

            val targetDriftYaw = if (car.forwardSpeed > 3.5f) {
                val velH = atan2(car.vx, car.vz)
                val diff = atan2(sin(velH - car.h), cos(velH - car.h))
                (diff * 0.42f).coerceIn(-0.48f, 0.48f)
            } else 0f
            smoothFpvDriftYaw += (targetDriftYaw - smoothFpvDriftYaw) * min(1f, dt * 6.5f)

            val targetSway = (-car.physics.lateralSpeed * 0.0038f).coerceIn(-0.045f, 0.045f)
            smoothFpvHeadSway += (targetSway - smoothFpvHeadSway) * min(1f, dt * 7.0f)

            val speedNorm = ((car.speed - 18f) / 42f).coerceIn(0f, 1f)
            val vib = if (quality.speedFx && car.speed > 26f) {
                sin(elapsed * 46f) * 0.0035f * speedNorm
            } else 0f

            val yaw = car.h
            val pitch = car.physics.pitch * 0.55f
            val roll = car.physics.roll * 0.55f
            val cy = cos(yaw); val sy = sin(yaw)
            val cp = cos(pitch); val sp = sin(pitch)
            val cr = cos(roll); val sr = sin(roll)

            // Локальная точка глаз водителя -> мировые координаты (Ry(yaw) * Rx(pitch) * Rz(roll))
            val lx0 = fpvEyeX + smoothFpvHeadSway
            val ly0 = fpvEyeY + vib
            val lz0 = fpvEyeZ
            // Rz(roll)
            val x1 = lx0 * cr - ly0 * sr
            val y1 = lx0 * sr + ly0 * cr
            val z1 = lz0
            // Rx(pitch)
            val x2 = x1
            val y2 = y1 * cp - z1 * sp
            val z2 = y1 * sp + z1 * cp
            // Ry(yaw) + translation
            eyeX = car.x + x2 * cy + z2 * sy
            eyeY = car.y + y2
            eyeZ = car.z - x2 * sy + z2 * cy

            val lookYaw = yaw + smoothFpvDriftYaw + smoothFpvUserYaw
            val lookPitch = fpvPitchRad - pitch * 0.70f + smoothFpvUserPitch
            val clp = cos(lookPitch)
            val slp = sin(lookPitch)
            val lookDist = 18.0f
            lookX = eyeX + sin(lookYaw) * clp * lookDist
            lookY = eyeY + slp * lookDist
            lookZ = eyeZ + cos(lookYaw) * clp * lookDist
            fovDeg = 68f + min(car.speed * 0.16f, 10f)
        } else {
            if (mode == CameraMode.GARAGE) {
                if (garageUserPause > 0f) {
                    garageUserPause = max(0f, garageUserPause - dt)
                } else {
                    targetYawRel += dt * 0.22f
                }
            }
            val k = min(1f, dt * 10.5f)
            smoothYawRel += (targetYawRel - smoothYawRel) * k
            smoothPitch += (targetPitch - smoothPitch) * k
            smoothDist += (targetDist - smoothDist) * k
            smoothLookX += (targetLookX - smoothLookX) * k
            smoothLookY += (targetLookY - smoothLookY) * k
            smoothLookZ += (targetLookZ - smoothLookZ) * k

            val cfx = sin(car.h); val cfz = cos(car.h)
            val clx = cfz; val clz = -cfx

            lookX = car.x + clx * smoothLookX + cfx * smoothLookZ
            lookY = car.y + smoothLookY
            lookZ = car.z + clz * smoothLookX + cfz * smoothLookZ

            val worldOrbitYaw = car.h + smoothYawRel
            val cosP = cos(smoothPitch)
            val sinP = sin(smoothPitch)
            val dirX = -sin(worldOrbitYaw) * cosP
            val dirY = sinP
            val dirZ = -cos(worldOrbitYaw) * cosP

            val dist = max(3.25f, smoothDist)
            var px = lookX + dirX * dist
            var py = max(car.y + 0.36f, lookY + dirY * dist)
            var pz = lookZ + dirZ * dist

            track.projectOnTrack(px, pz, car.nearestIdx, projBuf)
            val segIdx = projBuf[0].toInt()
            val segY = track.cy[segIdx]
            val latD = projBuf[1]
            val hw = projBuf[2]
            val nlx = projBuf[3]
            val nlz = projBuf[4]
            val wallLim = hw - 0.65f
            if (kotlin.math.abs(latD) > wallLim) {
                val signD = if (latD > 0f) 1f else -1f
                val push = kotlin.math.abs(latD) - wallLim
                px -= nlx * signD * push
                pz -= nlz * signD * push
            }
            py = max(segY + 0.36f, py)
            if (track.isTunnel[segIdx]) {
                py = min(py, segY + 6.75f)
            }

            val vx = px - car.x
            val vy = py - (car.y + 0.72f)
            val vz = pz - car.z
            val distToCar = sqrt(vx * vx + vy * vy + vz * vz)
            if (distToCar < 3.05f && distToCar > 0.01f) {
                val sc = 3.05f / distToCar
                px = car.x + vx * sc
                py = max(segY + 0.38f, (car.y + 0.72f) + vy * sc)
                pz = car.z + vz * sc
            }

            eyeX = px
            eyeY = py
            eyeZ = pz
            fovDeg = 52f
        }
    }
}
