package com.geooverlay.app.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

/**
 * Barra di controllo flottante e trascinabile:
 *  ✥ trascina la barra · ◉ mostra/nasconde i controlli · ⤢ modalità resize (✓ salva, ↺ annulla)
 *  ▣ area automatica sul tavolo · ≡ menu rapido · ◀ ▶ passo fine del target secondario
 *  ⚙ impostazioni · ✕ chiude l'overlay
 */
@SuppressLint("ClickableViewAccessibility")
class ControlBar(
    context: Context,
    private val wm: WindowManager,
    private val density: Float,
    private val actions: Actions,
) {
    interface Actions {
        fun onToggleControls()
        fun onResizeToggle()
        fun onResizeCancel()
        fun onAutoSize()
        fun onQuickMenu()
        fun onStepSecondary(pixels: Double)
        fun onStepEnd()
        fun onOpenSettings()
        fun onClose()
    }

    private fun dp(v: Float) = (v * density).toInt()

    private val root = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = GradientDrawable().apply {
            cornerRadius = 22f * density
            setColor(Color.argb(200, 18, 16, 28))
            setStroke(dp(1f), Color.argb(120, 255, 255, 255))
        }
        setPadding(dp(4f), dp(2f), dp(4f), dp(2f))
        elevation = 6f * density
    }

    private val params = OverlayWindows.touchParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
    ).apply { x = dp(12f); y = dp(80f) }

    private val handler = Handler(Looper.getMainLooper())
    private val grip = button(context, "✥")
    private val toggle = button(context, "◉")
    private val resize = button(context, "⤢")
    private val cancel = button(context, "↺ Annulla")
    private val autoSize = button(context, "▣")
    private val menu = button(context, "≡")
    private val left = button(context, "◀")
    private val right = button(context, "▶")
    private val settings = button(context, "⚙")
    private val close = button(context, "✕")
    private val hideable = listOf(resize, autoSize, menu, left, right, settings, close)
    private var attached = false
    private var resizeMode = false
    private var controlsVisible = true

    init {
        listOf(grip, toggle, resize, cancel, autoSize, menu, left, right, settings, close).forEach { root.addView(it) }
        cancel.visibility = View.GONE
        cancel.textSize = 14f
        cancel.setPadding(dp(8f), 0, dp(8f), 0)
        setupDrag()
        toggle.setOnClickListener { actions.onToggleControls() }
        resize.setOnClickListener { actions.onResizeToggle() }
        cancel.setOnClickListener { actions.onResizeCancel() }
        autoSize.setOnClickListener { actions.onAutoSize() }
        menu.setOnClickListener { actions.onQuickMenu() }
        settings.setOnClickListener { actions.onOpenSettings() }
        close.setOnClickListener { actions.onClose() }
        setupRepeat(left, -1.0)
        setupRepeat(right, +1.0)
    }

    private fun button(ctx: Context, label: String) = TextView(ctx).apply {
        text = label
        textSize = 17f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        minWidth = dp(40f)
        minHeight = dp(40f)
        isClickable = true
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.TRANSPARENT)
        }
    }

    fun attach() {
        if (attached) return
        wm.addView(root, params)
        attached = true
    }

    fun detach() {
        handler.removeCallbacksAndMessages(null)
        if (!attached) return
        runCatching { wm.removeViewImmediate(root) }
        attached = false
    }

    fun setControlsVisible(visible: Boolean) {
        controlsVisible = visible
        hideable.forEach { it.visibility = if (visible) View.VISIBLE else View.GONE }
        cancel.visibility = if (visible && resizeMode) View.VISIBLE else View.GONE
        toggle.text = if (visible) "◉" else "○"
        toggle.alpha = if (visible) 1f else 0.7f
    }

    fun setCaptureHidden(hidden: Boolean) { root.visibility = if (hidden) View.INVISIBLE else View.VISIBLE }

    /** Punto sotto la barra dove aprire il menu rapido. */
    fun menuAnchor(): IntArray = intArrayOf(params.x, params.y + root.height + dp(6f))

    /** In modalità resize ⤢ diventa ✓ (salva) e compare ↺ (annulla). */
    fun setResizeMode(on: Boolean) {
        resizeMode = on
        resize.text = if (on) "✓ Salva" else "⤢"
        resize.textSize = if (on) 14f else 17f
        resize.setPadding(if (on) dp(8f) else 0, 0, if (on) dp(8f) else 0, 0)
        resize.setTextColor(if (on) Color.rgb(120, 230, 140) else Color.WHITE)
        cancel.visibility = if (on && controlsVisible) View.VISIBLE else View.GONE
    }

    private fun setupDrag() {
        var startX = 0; var startY = 0
        var downX = 0f; var downY = 0f
        grip.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x; startY = params.y; downX = e.rawX; downY = e.rawY; true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = startX + (e.rawX - downX).toInt()
                    params.y = startY + (e.rawY - downY).toInt()
                    if (attached) runCatching { wm.updateViewLayout(root, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    // Tocco senza spostamento sulla maniglia = mostra/nascondi controlli.
                    if (abs(e.rawX - downX) < dp(4f) && abs(e.rawY - downY) < dp(4f)) actions.onToggleControls()
                    true
                }
                else -> false
            }
        }
    }

    /** Pressione singola = 1 px; tenendo premuto accelera (1 → 2 → 4 px per passo). */
    private fun setupRepeat(v: View, sign: Double) {
        var steps = 0
        val repeater = object : Runnable {
            override fun run() {
                steps++
                val px = when {
                    steps > 40 -> 4.0
                    steps > 15 -> 2.0
                    else -> 1.0
                }
                actions.onStepSecondary(sign * px)
                handler.postDelayed(this, 45)
            }
        }
        v.setOnTouchListener { view, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.alpha = 0.6f
                    steps = 0
                    actions.onStepSecondary(sign)
                    handler.postDelayed(repeater, 350)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.alpha = 1f
                    handler.removeCallbacks(repeater)
                    actions.onStepEnd()
                    true
                }
                else -> true
            }
        }
    }
}
