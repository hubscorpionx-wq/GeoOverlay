package com.geooverlay.app.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.ScrollView

/**
 * Menu rapido flottante, aperto dal pulsante ≡ della barra:
 * attiva/disattiva il target sponda, sceglie quante sponde e le altre opzioni più usate,
 * senza dover aprire l'app.
 */
class QuickMenu(
    private val context: Context,
    private val wm: WindowManager,
    private val density: Float,
    private val settings: SettingsManager,
    private val onScan: () -> Unit,
    private val onClearScan: () -> Unit,
) {
    private val params = OverlayWindows.touchParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
    )
    private var root: View? = null

    private val accent: Int
        get() = intArrayOf(Color.rgb(124, 92, 255), Color.rgb(0, 190, 225), Color.rgb(45, 190, 125), Color.rgb(225, 150, 45))[settings.accentPreset]
    private val off = Color.rgb(58, 62, 74)

    val isShowing get() = root != null

    private fun dp(v: Float) = (v * density).toInt()

    fun toggle(x: Int, y: Int) {
        if (isShowing) hide() else show(x, y)
    }

    fun show(x: Int, y: Int) {
        hide()
        val content = build()
        val view = ScrollView(context).apply {
            isFillViewport = false
            addView(content)
        }
        val metrics = context.resources.displayMetrics
        val margin = dp(8f)
        val maxHeight = (metrics.heightPixels - 2 * margin).coerceAtLeast(dp(64f))
        content.measure(View.MeasureSpec.makeMeasureSpec(metrics.widthPixels, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        val height = content.measuredHeight.coerceAtMost(maxHeight).coerceAtLeast(dp(48f))
        params.height = height
        params.x = x.coerceIn(0, (metrics.widthPixels - content.measuredWidth).coerceAtLeast(0))
        params.y = y.coerceIn(0, (metrics.heightPixels - height - margin).coerceAtLeast(0))
        runCatching { wm.addView(view, params) }.onSuccess { root = view }
    }

    fun hide() {
        root?.let { runCatching { wm.removeViewImmediate(it) } }
        root = null
    }

    // ---------------------------------------------------------------- costruzione

    private fun build(): View {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = 18f * density
                setColor(Color.argb(248, 13, 16, 23))
                setStroke(dp(1f), Color.argb(105, 124, 145, 180))
            }
            setPadding(dp(14f), dp(8f), dp(14f), dp(10f))
            elevation = 8f * density
            minimumWidth = dp(240f)
        }

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(context).apply {
            text = "GEOOVERLAY  ·  CONTROL"
            setTextColor(Color.WHITE)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.06f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(TextView(context).apply {
            text = "✕"
            setTextColor(Color.argb(200, 255, 255, 255))
            textSize = 16f
            gravity = Gravity.CENTER
            minWidth = dp(36f)
            minHeight = dp(36f)
            setOnClickListener { hide() }
        })
        box.addView(header)

        box.addView(toggleRow("Target sponda e traiettoria", settings.bankEnabled) { settings.bankEnabled = it })
        box.addView(stepperRow("Sponde", 1, SettingsManager.MAX_BOUNCES + 1, { settings.bounces + 1 }) { settings.bounces = it - 1 })
        box.addView(divider())
        box.addView(toggleRow("Linee verso le buche", settings.showPocketLines) { settings.showPocketLines = it })
        box.addView(toggleRow("Aggancio alle biglie", settings.autoSnap) { settings.autoSnap = it })
        box.addView(toggleRow("Maniglie sfalsate", settings.offsetGrips) { settings.offsetGrips = it })
        box.addView(toggleRow("Modalità minimalista", settings.minimalMode) { settings.minimalMode = it })
        box.addView(divider())
        val groupRow = row()
        groupRow.addView(label("Gruppo (manuale)"))
        val groups = listOf("Tutte", "Intere", "Strisce", "Nera")
        groupRow.addView(pill(groups[settings.analysisGroup], accent).apply {
            setOnClickListener { settings.analysisGroup = (settings.analysisGroup + 1) % groups.size; text = groups[settings.analysisGroup] }
        })
        box.addView(groupRow)
        box.addView(pill("Smart Aim · Scansiona", accent).apply { setOnClickListener { hide(); onScan() } })
        box.addView(pill("Cancella analisi", off).apply { setOnClickListener { hide(); onClearScan() } })
        return box
    }

    private fun divider() = View(context).apply {
        setBackgroundColor(Color.argb(40, 255, 255, 255))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1f)).apply {
            topMargin = dp(6f)
            bottomMargin = dp(6f)
        }
    }

    private fun label(text: String) = TextView(context).apply {
        this.text = text
        setTextColor(Color.rgb(236, 238, 242))
        textSize = 14f
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    }

    private fun pill(text: String, color: Int) = TextView(context).apply {
        this.text = text
        setTextColor(Color.WHITE)
        textSize = 13f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        minWidth = dp(52f)
        setPadding(dp(10f), dp(5f), dp(10f), dp(5f))
        background = GradientDrawable().apply {
            cornerRadius = 14f * density
            setColor(color)
        }
    }

    private fun row() = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(6f), 0, dp(6f))
    }

    private fun toggleRow(text: String, initial: Boolean, onChange: (Boolean) -> Unit): View {
        val r = row()
        var state = initial
        val p = pill("", off)
        fun paint() {
            p.text = if (state) "ON" else "OFF"
            (p.background as GradientDrawable).setColor(if (state) accent else off)
        }
        paint()
        val click = View.OnClickListener {
            state = !state
            paint()
            onChange(state)
        }
        r.setOnClickListener(click)
        p.setOnClickListener(click)
        r.addView(label(text))
        r.addView(p)
        return r
    }

    private fun stepperRow(text: String, min: Int, max: Int, get: () -> Int, set: (Int) -> Unit): View {
        val r = row()
        val value = TextView(context).apply {
            setTextColor(Color.WHITE)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.06f
            gravity = Gravity.CENTER
            minWidth = dp(34f)
            this.text = get().toString()
        }
        fun step(delta: Int) {
            val v = (get() + delta).coerceIn(min, max)
            set(v)
            value.text = v.toString()
        }
        r.addView(label(text))
        r.addView(pill("−", off).apply { minWidth = dp(38f); setOnClickListener { step(-1) } })
        r.addView(value)
        r.addView(pill("+", accent).apply { minWidth = dp(38f); setOnClickListener { step(+1) } })
        return r
    }
}
