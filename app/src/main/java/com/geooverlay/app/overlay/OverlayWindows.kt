package com.geooverlay.app.overlay

import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.WindowManager

/** Parametri comuni delle finestre overlay: stesso sistema di coordinate (schermo) per tutte. */
object OverlayWindows {

    private const val BASE_FLAGS =
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED

    private fun base(w: Int, h: Int, flags: Int) = WindowManager.LayoutParams(
        w, h,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        flags,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = 0
        y = 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    /**
     * Finestra di disegno a schermo intero: non toccabile.
     * Da Android 12 il tocco attraversa una finestra overlay solo se la sua opacità
     * è ≤ 0.8 (InputManager.getMaximumObscuringOpacityForTouch): per questo alpha = 0.8.
     */
    fun drawingParams() = base(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        BASE_FLAGS or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
    ).apply { alpha = 0.8f }

    /** Finestra di dimensioni fisse, senza flag di tocco aggiuntivi. */
    fun floatingParams(w: Int, h: Int) = base(w, h, BASE_FLAGS)

    /** Finestra piccola che riceve il tocco solo dentro i propri limiti. */
    fun touchParams(w: Int, h: Int) = base(
        w, h,
        BASE_FLAGS or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
    )
}
