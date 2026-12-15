package com.geooverlay.app.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.WindowManager

/**
 * Lente di ingrandimento: mentre si trascina un target mostra, in un angolo dello schermo,
 * la zona attorno al target ingrandita, con un mirino al centro.
 *
 * Usa MediaProjection (registrazione schermo, con il consenso dell'utente). Le immagini
 * restano in memoria solo per il disegno: nulla viene salvato o inviato.
 * La cattura viene elaborata solo mentre la lente è visibile.
 */
@SuppressLint("ViewConstructor")
class Magnifier(
    private val context: Context,
    private val wm: WindowManager,
    private val density: Float,
) {
    private val sizePx = (150 * density).toInt()
    private val view = LensView()
    private val params = OverlayWindows.floatingParams(sizePx, sizePx)
    private val handler = Handler(Looper.getMainLooper())

    private var projection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var frame: Bitmap? = null

    @Volatile private var active = false
    @Volatile private var grabbing = false
    private var frameAt = 0L
    private var attached = false
    private var focusX = 0f
    private var focusY = 0f
    private var accent = Color.WHITE

    /** Fattore di ingrandimento. */
    var zoom = 3f

    val isCapturing get() = projection != null

    private fun dp(v: Float) = v * density

    // ---------------------------------------------------------------- cattura

    fun startCapture(resultCode: Int, data: Intent, screenW: Int, screenH: Int) {
        val mpm = context.getSystemService(MediaProjectionManager::class.java)
        val p = runCatching { mpm.getMediaProjection(resultCode, data) }.getOrNull() ?: return
        projection = p
        val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                if (projection === p) release()
            }
        }
        projectionCallback = callback
        val ready = runCatching {
            p.registerCallback(callback, handler)
            createDisplay(screenW, screenH)
        }.isSuccess && display != null
        if (!ready) release()
    }

    private fun createDisplay(w: Int, h: Int) {
        val p = projection ?: return
        if (w <= 0 || h <= 0) return
        val old = reader
        val r = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        frameAt = 0L
        r.setOnImageAvailableListener({ onImage(it) }, handler)
        reader = r
        val dpi = context.resources.displayMetrics.densityDpi
        val d = display
        if (d == null) {
            display = runCatching {
                p.createVirtualDisplay(
                    "GeoOverlayLente", w, h, dpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, handler,
                )
            }.getOrNull()
        } else {
            try {
                d.resize(w, h, dpi)
                d.surface = r.surface
            } finally {
                old?.close()
            }
        }
    }

    /** Rotazione: la cattura segue le nuove dimensioni dello schermo. */
    fun onScreenSizeChanged(w: Int, h: Int) {
        if (projection != null && runCatching { createDisplay(w, h) }.isFailure) release()
    }

    private fun onImage(r: ImageReader) {
        if (r !== reader) return
        val img = runCatching { r.acquireLatestImage() }.getOrNull() ?: return
        try {
            if (!active && !grabbing) return
            val plane = img.planes[0]
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val buffer = plane.buffer
            buffer.rewind()
            val bw = rowStride / pixelStride
            val rows = minOf(img.height, buffer.remaining() / rowStride)
            if (bw <= 0 || rows <= 0) return
            var bmp = frame
            if (bmp == null || bmp.width != bw || bmp.height != rows) {
                bmp?.recycle()
                bmp = Bitmap.createBitmap(bw, rows, Bitmap.Config.ARGB_8888)
                frame = bmp
            }
            if (runCatching { bmp.copyPixelsFromBuffer(buffer) }.isFailure) return
            frameAt = SystemClock.uptimeMillis()
            view.invalidate()
        } finally {
            img.close()
        }
    }

    /**
     * Fornisce un'immagine dello schermo catturata dopo questa chiamata (attende al massimo ~0,5 s).
     * Serve a riconoscere le biglie mentre l'overlay è nascosto.
     */
    fun grab(cb: (Bitmap?) -> Unit) {
        if (projection == null || display == null || grabbing) {
            cb(null)
            return
        }
        val requested = SystemClock.uptimeMillis()
        grabbing = true
        var tries = 0
        val check = object : Runnable {
            override fun run() {
                if (projection == null || display == null) {
                    grabbing = false
                    cb(null)
                    return
                }
                tries++
                val fresh = frameAt > requested + 40
                if (fresh || tries >= 5) {
                    grabbing = false
                    cb(if (fresh) frame else null)
                } else {
                    handler.postDelayed(this, 100)
                }
            }
        }
        handler.postDelayed(check, 120)
    }

    // ---------------------------------------------------------------- finestra

    fun show(accentColor: Int) {
        if (projection == null) return
        accent = accentColor
        active = true
        if (!attached) {
            runCatching { wm.addView(view, params) }.onSuccess { attached = true }
        }
    }

    fun hide() {
        active = false
        if (attached) {
            runCatching { wm.removeViewImmediate(view) }
            attached = false
        }
    }

    /** Aggiorna il punto ingrandito e mette la lente dal lato opposto dello schermo. */
    fun update(fx: Double, fy: Double, screenW: Int) {
        focusX = fx.toFloat()
        focusY = fy.toFloat()
        val margin = (12 * density).toInt()
        val x = if (fx < screenW / 2.0) screenW - sizePx - margin else margin
        val y = (36 * density).toInt()
        if (params.x != x || params.y != y) {
            params.x = x
            params.y = y
            if (attached) runCatching { wm.updateViewLayout(view, params) }
        }
        if (attached) view.invalidate()
    }

    fun release() {
        hide()
        runCatching { display?.release() }
        display = null
        runCatching { reader?.setOnImageAvailableListener(null, null) }
        runCatching { reader?.close() }
        reader = null
        val p = projection
        projection = null
        projectionCallback?.let { callback -> runCatching { p?.unregisterCallback(callback) } }
        projectionCallback = null
        runCatching { p?.stop() }
        frame?.recycle()
        frame = null
        frameAt = 0L
        grabbing = false
    }

    // ---------------------------------------------------------------- disegno

    private inner class LensView : View(context) {
        private val clip = Path()
        private val bitmapPaint = Paint() // senza filtro: pixel nitidi per un centraggio preciso
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val src = Rect()
        private val dst = RectF()

        override fun onDraw(canvas: Canvas) {
            val s = width.toFloat()
            val c = s / 2f
            val r = c - dp(2f)

            clip.reset()
            clip.addCircle(c, c, r, Path.Direction.CW)
            canvas.save()
            canvas.clipPath(clip)
            canvas.drawColor(Color.BLACK)
            frame?.let { bmp ->
                val half = s / zoom / 2f
                src.set(
                    (focusX - half).toInt(), (focusY - half).toInt(),
                    (focusX + half).toInt(), (focusY + half).toInt(),
                )
                dst.set(0f, 0f, s, s)
                canvas.drawBitmap(bmp, src, dst, bitmapPaint)
            }
            canvas.restore()

            // Mirino al centro: indica il punto esatto del target.
            val arm = r * 0.45f
            val gap = dp(4f)
            for ((w, col) in listOf(dp(3f) to Color.BLACK, dp(1.4f) to accent)) {
                stroke.color = col
                stroke.strokeWidth = w
                canvas.drawLine(c - arm, c, c - gap, c, stroke)
                canvas.drawLine(c + gap, c, c + arm, c, stroke)
                canvas.drawLine(c, c - arm, c, c - gap, stroke)
                canvas.drawLine(c, c + gap, c, c + arm, stroke)
            }

            // Bordo della lente.
            stroke.color = Color.BLACK
            stroke.strokeWidth = dp(4f)
            canvas.drawCircle(c, c, r, stroke)
            stroke.color = accent
            stroke.strokeWidth = dp(2f)
            canvas.drawCircle(c, c, r, stroke)
        }
    }

    init {
        // Non intercetta il tocco: il trascinamento continua sotto la lente.
        params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
    }
}
