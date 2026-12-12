package com.geooverlay.app.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Piccola finestra trasparente che intercetta il tocco solo attorno a un elemento
 * (un target, un angolo, la maniglia di spostamento). Fuori da queste zone il tocco
 * raggiunge normalmente l'app sottostante.
 */
@SuppressLint("ClickableViewAccessibility")
class HandleWindow(
    context: Context,
    private val wm: WindowManager,
    private val sizePx: Int,
    private val listener: Listener,
) {
    interface Listener {
        fun onDragStart() {}
        fun onDrag(totalDx: Double, totalDy: Double)
        fun onDragEnd() {}
        fun onTap() {}
    }

    val view = View(context)
    val params: WindowManager.LayoutParams = OverlayWindows.touchParams(sizePx, sizePx)
    private var attached = false
    private var visible = true

    private val slop = ViewConfiguration.get(context).scaledTouchSlop / 2f
    private var downX = 0f
    private var downY = 0f
    private var dragging = false

    init {
        view.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; dragging = false
                    listener.onDragStart()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) dragging = true
                    if (dragging) listener.onDrag(dx.toDouble(), dy.toDouble())
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragging) listener.onTap()
                    listener.onDragEnd()
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    listener.onDragEnd()
                    true
                }
                else -> false
            }
        }
    }

    fun attach() {
        if (attached) return
        wm.addView(view, params)
        attached = true
    }

    fun detach() {
        if (!attached) return
        runCatching { wm.removeViewImmediate(view) }
        attached = false
    }

    /** Centra la zona di tocco sul punto (coordinate schermo). */
    fun moveCenterTo(x: Double, y: Double) {
        val nx = (x - sizePx / 2.0).roundToInt()
        val ny = (y - sizePx / 2.0).roundToInt()
        if (nx == params.x && ny == params.y) return
        params.x = nx
        params.y = ny
        if (attached && visible) runCatching { wm.updateViewLayout(view, params) }
    }

    /** Nasconde la zona e la rende non toccabile (nessun blocco del tocco quando i controlli sono nascosti). */
    fun setVisible(show: Boolean) {
        if (visible == show) return
        visible = show
        view.visibility = if (show) View.VISIBLE else View.GONE
        params.flags = if (show) params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        else params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        if (attached) runCatching { wm.updateViewLayout(view, params) }
    }
}
