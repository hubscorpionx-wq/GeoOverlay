package com.geooverlay.app.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.view.View
import com.geooverlay.app.geometry.GeometryResult

/**
 * Vista a schermo intero, completamente trasparente e NON toccabile:
 * il tocco passa sempre all'app sottostante. Si limita a delegare il disegno al renderer.
 */
@SuppressLint("ViewConstructor")
class OverlayCanvasView(context: Context, private val renderer: DrawingRenderer) : View(context) {

    private var result: GeometryResult? = null
    private var style: DrawingRenderer.Style? = null
    private var handles = DrawingRenderer.Handles(null, emptyList(), emptyList())
    private var analysis: DrawingRenderer.Analysis? = null
    private val loc = IntArray(2)

    fun update(result: GeometryResult, style: DrawingRenderer.Style, handles: DrawingRenderer.Handles, analysis: DrawingRenderer.Analysis? = null) {
        this.result = result
        this.style = style
        this.handles = handles
        this.analysis = analysis
        postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        val r = result ?: return
        val s = style ?: return
        // Il modello lavora in coordinate schermo: compensa l'eventuale offset della finestra.
        getLocationOnScreen(loc)
        canvas.save()
        canvas.translate(-loc[0].toFloat(), -loc[1].toFloat())
        renderer.draw(canvas, r, s, handles, analysis)
        canvas.restore()
    }
}
