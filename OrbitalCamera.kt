package com.example.shutoku

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

enum class CameraMode(val label: String) {
    CHASE("DRV"),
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
    private var initialized: Boolean = false
    @Volatile private var baseChaseDist: Float = 6.55f
    @Volatile private var garageBaseDist: Float = 5.45f
    @Volatile private var wheelFocusZ: Float = 1.34f
    @Volatile private var garageUserPause: Float = 0f

    var eyeX: Float = 0f; private set
    var eyeY: Float = 2.15f; private set
    var eyeZ: Float = -6.3f; private set
    var lookX: Float = 0f; private set
    var lookY: Float = 0.96f; private set
    var lookZ: Float = 5.8f; private set
    var fovDeg: Float = 56f; private set

    private val projBuf = FloatArray(5)

    val isDrivingMode: Boolean get() = mode == CameraMode.CHASE
    val isGarageMode: Boolean get() = mode == CameraMode.GARAGE

    fun setVehicleFraming(chaseDist: Float, garageDist: Float, wheelZ: Float) {
        baseChaseDist = chaseDist
        garageBaseDist = garageDist
        wheelFocusZ = wheelZ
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
            CameraMode.CHASE, CameraMode.ORBIT -> CameraMode.PRESET_REAR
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

            val camDist = baseChaseDist + speedNorm * 0.65f
            eyeX = car.x - cfx * camDist + clx * chaseLatOffset
            eyeY = 2.15f - speedNorm * 0.14f + speedShake
            eyeZ = car.z - cfz * camDist + clz * chaseLatOffset
            lookX = car.x + cfx * 5.8f
            lookY = 0.96f + speedShake * 0.5f
            lookZ = car.z + cfz * 5.8f
            fovDeg = 56f + min(car.speed * 0.28f, 18f)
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
            var py = max(0.36f, lookY + dirY * dist)
            var pz = lookZ + dirZ * dist

            track.projectOnTrack(px, pz, car.nearestIdx, projBuf)
            val segIdx = projBuf[0].toInt()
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
            if (track.isTunnel[segIdx]) {
                py = min(py, 6.75f)
            }

            val vx = px - car.x
            val vy = py - (car.y + 0.72f)
            val vz = pz - car.z
            val distToCar = sqrt(vx * vx + vy * vy + vz * vz)
            if (distToCar < 3.05f && distToCar > 0.01f) {
                val sc = 3.05f / distToCar
                px = car.x + vx * sc
                py = max(0.38f, (car.y + 0.72f) + vy * sc)
                pz = car.z + vz * sc
            }

            eyeX = px
            eyeY = py
            eyeZ = pz
            fovDeg = 52f
        }
    }
}
