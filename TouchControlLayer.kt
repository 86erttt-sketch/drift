package com.example.shutoku

import android.content.Context
import android.graphics.Rect
import android.view.MotionEvent
import android.view.View
import android.view.ViewParent
import android.widget.FrameLayout
import kotlin.math.hypot
import kotlin.math.min

enum class ControlAction(val isSteeringGroup: Boolean, val isPedalGroup: Boolean, val isMomentary: Boolean) {
    LEFT(true, false, true),
    RIGHT(true, false, true),
    GAS(false, true, true),
    BRAKE(false, true, true),
    DRIFT(false, true, true),
    CAM_PRESET(false, false, false),
    CAM_DRIVE(false, false, false),
    FX_CYCLE(false, false, false),
    RESET(false, false, false),
    GARAGE_OPEN(false, false, false),
    GARAGE_PREV(false, false, false),
    GARAGE_NEXT(false, false, false),
    GARAGE_MAP(false, false, false),
    GARAGE_LAN(false, false, false),
    GARAGE_PAINT(false, false, false),
    GARAGE_DRIVE(false, false, false),
    HUD_EDIT(false, false, false)
}

/**
 * Корневой контроллер сенсорного ввода без залипания кнопок:
 * - Отслеживает каждый pointerId отдельно по всем событиям MotionEvent
 * - На каждом событии (включая ACTION_MOVE и ACTION_POINTER_UP) сверяет активные слоты
 *   с реальным списком пальцев в MotionEvent — потерянный или отменённый системой палец
 *   немедленно освобождается и никогда не оставляет GAS / BRK / DRIFT / руль зажатыми
 * - Вычисляет координаты кнопок в локальной иерархии View (не зависит от анимации системных панелей)
 * - Разделяет игровые кнопки и жесты свободной орбитальной камеры без конфликтов
 */
class TouchControlLayer(
    context: Context,
    private val camera: OrbitalCamera,
    private val onUtilityTap: (ControlAction) -> Unit
) : FrameLayout(context) {

    private class BoundButton(
        val action: ControlAction,
        val view: View,
        val rect: Rect = Rect()
    )

    companion object {
        private const val MAX_TRACKED_POINTERS = 12
        private const val ROLE_NONE = 0
        private const val ROLE_BUTTON = 1
        private const val ROLE_CAMERA = 2
    }

    private val buttons = ArrayList<BoundButton>(10)
    private val density = context.resources.displayMetrics.density
    private val buttonPadPx = (10f * density).toInt()
    private val slideOutPx = (48f * density).toInt()

    private val pId = IntArray(MAX_TRACKED_POINTERS) { -1 }
    private val pRole = IntArray(MAX_TRACKED_POINTERS) { ROLE_NONE }
    private val pAction = arrayOfNulls<ControlAction>(MAX_TRACKED_POINTERS)
    private val pLastX = FloatArray(MAX_TRACKED_POINTERS)
    private val pLastY = FloatArray(MAX_TRACKED_POINTERS)
    private var prevPinchDist = -1f
    var editMode: Boolean = false
        set(value) {
            field = value
            if (value) resetAll()
        }

    private var passthroughView: View? = null
    private var passthroughGestureActive: Boolean = false

    fun setPassthroughView(v: View?) {
        passthroughView = v
        passthroughGestureActive = false
    }

    private fun isInsidePassthrough(x: Float, y: Float): Boolean {
        val pv = passthroughView ?: return false
        if (!isEffectivelyVisible(pv) || pv.width <= 0 || pv.height <= 0) return false
        var l = pv.left + pv.translationX
        var t = pv.top + pv.translationY
        var p: ViewParent? = pv.parent
        while (p is View && p !== this) {
            val parentView: View = p
            l += parentView.left + parentView.translationX
            t += parentView.top + parentView.translationY
            p = parentView.parent
        }
        return x >= l && x <= l + pv.width && y >= t && y <= t + pv.height
    }

    fun registerButton(action: ControlAction, view: View) {
        view.isClickable = false
        view.isFocusable = false
        buttons.add(BoundButton(action, view))
    }

    /** Проверяет реальную видимость кнопки вместе со ВСЕМИ её родительскими контейнерами. */
    private fun isEffectivelyVisible(v: View): Boolean {
        if (v.visibility != View.VISIBLE || !v.isShown) return false
        var p: ViewParent? = v.parent
        while (p is View) {
            val parentView: View = p
            if (parentView.visibility != View.VISIBLE) return false
            if (parentView === this) break
            p = parentView.parent
        }
        return true
    }

    /** Вычисляет прямоугольники кнопок относительно самого TouchControlLayer (без getLocationInWindow). */
    private fun updateButtonRects() {
        for (i in 0 until buttons.size) {
            val b = buttons[i]
            val v = b.view
            if (!isEffectivelyVisible(v)) {
                b.rect.setEmpty()
                continue
            }
            var l = v.left + v.translationX.toInt()
            var t = v.top + v.translationY.toInt()
            var p: ViewParent? = v.parent
            while (p is View && p !== this) {
                val pv: View = p
                l += pv.left + pv.translationX.toInt()
                t += pv.top + pv.translationY.toInt()
                p = pv.parent
            }
            b.rect.set(l, t, l + v.width, t + v.height)
        }
    }

    private fun hitTestButton(x: Float, y: Float, pad: Int): ControlAction? {
        val ix = x.toInt()
        val iy = y.toInt()
        var bestAction: ControlAction? = null
        var bestDist2 = Float.MAX_VALUE
        for (i in 0 until buttons.size) {
            val b = buttons[i]
            if (!isEffectivelyVisible(b.view)) continue
            val r = b.rect
            if (r.width() <= 0 || r.height() <= 0) continue
            if (ix >= r.left - pad && ix <= r.right + pad && iy >= r.top - pad && iy <= r.bottom + pad) {
                val dx = x - (r.left + r.right) * 0.5f
                val dy = y - (r.top + r.bottom) * 0.5f
                val d2 = dx * dx + dy * dy
                if (d2 < bestDist2) {
                    bestDist2 = d2
                    bestAction = b.action
                }
            }
        }
        return bestAction
    }

    private fun findSlotById(id: Int): Int {
        for (i in 0 until MAX_TRACKED_POINTERS) {
            if (pRole[i] != ROLE_NONE && pId[i] == id) return i
        }
        return -1
    }

    private fun allocateSlot(id: Int): Int {
        val existing = findSlotById(id)
        if (existing >= 0) return existing
        for (i in 0 until MAX_TRACKED_POINTERS) {
            if (pRole[i] == ROLE_NONE) {
                pId[i] = id
                return i
            }
        }
        return -1
    }

    private fun clearSlot(slot: Int) {
        if (slot in 0 until MAX_TRACKED_POINTERS) {
            pId[slot] = -1
            pRole[slot] = ROLE_NONE
            pAction[slot] = null
        }
    }

    /** Удаляет любые зависшие слоты, чьи pointerId уже отсутствуют в текущем MotionEvent. */
    private fun pruneOrphanedPointers(ev: MotionEvent, ignorePointerId: Int = -1) {
        for (s in 0 until MAX_TRACKED_POINTERS) {
            if (pRole[s] == ROLE_NONE) continue
            val id = pId[s]
            if (id < 0 || id == ignorePointerId || ev.findPointerIndex(id) < 0) {
                if (pRole[s] == ROLE_CAMERA) prevPinchDist = -1f
                clearSlot(s)
            }
        }
    }

    fun resetAll() {
        for (i in 0 until MAX_TRACKED_POINTERS) clearSlot(i)
        prevPinchDist = -1f
        passthroughGestureActive = false
        Input.clearAll()
        syncVisualAlphas()
    }

    private fun recomputeDrivingInputs() {
        var left = false
        var right = false
        var gas = false
        var brake = false
        var drift = false

        for (i in 0 until MAX_TRACKED_POINTERS) {
            if (pRole[i] != ROLE_BUTTON) continue
            when (pAction[i]) {
                ControlAction.LEFT -> left = true
                ControlAction.RIGHT -> right = true
                ControlAction.GAS -> gas = true
                ControlAction.BRAKE -> brake = true
                ControlAction.DRIFT -> drift = true
                else -> {}
            }
        }

        Input.left = left
        Input.right = right
        Input.gas = gas
        Input.brake = brake
        Input.drift = drift
        syncVisualAlphas()
    }

    private fun syncVisualAlphas() {
        for (i in 0 until buttons.size) {
            val b = buttons[i]
            var pressed = false
            for (s in 0 until MAX_TRACKED_POINTERS) {
                if (pRole[s] == ROLE_BUTTON && pAction[s] == b.action) {
                    pressed = true
                    break
                }
            }
            val v = b.view
            if (v is HudIconButton) {
                v.setPressedVisual(pressed)
                v.alpha = if (pressed) min(1.0f, v.baseOpacity + 0.18f) else v.baseOpacity
            } else {
                v.alpha = if (pressed) 1.0f else 0.94f
                v.scaleX = if (pressed) 0.96f else 1.0f
                v.scaleY = if (pressed) 0.96f else 1.0f
            }
        }
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (editMode) return false
        return when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                passthroughGestureActive = isInsidePassthrough(ev.x, ev.y)
                !passthroughGestureActive
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val pass = passthroughGestureActive
                passthroughGestureActive = false
                !pass
            }
            else -> !passthroughGestureActive
        }
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (width <= 0 || height <= 0) {
            resetAll()
            return true
        }

        val action = ev.actionMasked
        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (action == MotionEvent.ACTION_DOWN) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                pruneOrphanedPointers(ev)
                updateButtonRects()
                val idx = ev.actionIndex
                if (idx !in 0 until ev.pointerCount) {
                    recomputeDrivingInputs()
                    return true
                }
                val id = ev.getPointerId(idx)
                val x = ev.getX(idx)
                val y = ev.getY(idx)
                val slot = allocateSlot(id)
                if (slot >= 0) {
                    pLastX[slot] = x
                    pLastY[slot] = y
                    val hit = hitTestButton(x, y, buttonPadPx)
                    if (hit != null) {
                        pRole[slot] = ROLE_BUTTON
                        pAction[slot] = hit
                        if (!hit.isMomentary) {
                            onUtilityTap(hit)
                        }
                    } else {
                        pRole[slot] = ROLE_CAMERA
                        pAction[slot] = null
                        prevPinchDist = -1f
                    }
                }
                recomputeDrivingInputs()
            }

            MotionEvent.ACTION_MOVE -> {
                pruneOrphanedPointers(ev)
                updateButtonRects()
                var camSlot0 = -1
                var camSlot1 = -1

                for (i in 0 until ev.pointerCount) {
                    val id = ev.getPointerId(i)
                    val x = ev.getX(i)
                    val y = ev.getY(i)
                    val slot = findSlotById(id)
                    if (slot < 0) continue

                    if (pRole[slot] == ROLE_BUTTON) {
                        val curAct = pAction[slot]
                        if (curAct != null && curAct.isMomentary) {
                            val newHit = hitTestButton(x, y, buttonPadPx)
                            if (newHit != null && newHit.isMomentary) {
                                val sameGroup = (curAct.isSteeringGroup && newHit.isSteeringGroup) ||
                                    (curAct.isPedalGroup && newHit.isPedalGroup)
                                if (sameGroup) {
                                    pAction[slot] = newHit
                                }
                            } else {
                                val stillNear = hitTestButton(x, y, slideOutPx) == curAct
                                if (!stillNear) {
                                    pAction[slot] = null
                                    clearSlot(slot)
                                }
                            }
                        }
                        if (pRole[slot] == ROLE_BUTTON) {
                            pLastX[slot] = x
                            pLastY[slot] = y
                        }
                    } else if (pRole[slot] == ROLE_CAMERA) {
                        if (camSlot0 < 0) camSlot0 = slot
                        else if (camSlot1 < 0) camSlot1 = slot
                    }
                }

                val minDim = min(width, height).toFloat().coerceAtLeast(320f)
                if (camSlot0 >= 0 && camSlot1 >= 0) {
                    val i0 = ev.findPointerIndex(pId[camSlot0])
                    val i1 = ev.findPointerIndex(pId[camSlot1])
                    if (i0 >= 0 && i1 >= 0) {
                        val x0 = ev.getX(i0); val y0 = ev.getY(i0)
                        val x1 = ev.getX(i1); val y1 = ev.getY(i1)
                        val dist = hypot(x1 - x0, y1 - y0)
                        if (prevPinchDist > 0f) {
                            camera.onOrbitPinch(dist - prevPinchDist, minDim)
                        }
                        prevPinchDist = dist
                        pLastX[camSlot0] = x0; pLastY[camSlot0] = y0
                        pLastX[camSlot1] = x1; pLastY[camSlot1] = y1
                    }
                } else if (camSlot0 >= 0) {
                    val i0 = ev.findPointerIndex(pId[camSlot0])
                    if (i0 >= 0) {
                        val x0 = ev.getX(i0); val y0 = ev.getY(i0)
                        val dx = x0 - pLastX[camSlot0]
                        val dy = y0 - pLastY[camSlot0]
                        camera.onOrbitDrag(dx, dy, minDim)
                        pLastX[camSlot0] = x0; pLastY[camSlot0] = y0
                    }
                    prevPinchDist = -1f
                }

                recomputeDrivingInputs()
            }

            MotionEvent.ACTION_POINTER_UP -> {
                val idx = ev.actionIndex
                val releasedId = if (idx in 0 until ev.pointerCount) ev.getPointerId(idx) else -1
                if (releasedId >= 0) {
                    val slot = findSlotById(releasedId)
                    if (slot >= 0) {
                        if (pRole[slot] == ROLE_CAMERA) prevPinchDist = -1f
                        clearSlot(slot)
                    }
                }
                pruneOrphanedPointers(ev, ignorePointerId = releasedId)
                recomputeDrivingInputs()
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                resetAll()
            }
        }
        return true
    }
}
