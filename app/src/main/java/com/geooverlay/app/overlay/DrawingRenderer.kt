package com.geooverlay.app.overlay

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import com.geooverlay.app.geometry.GeometryResult
import com.geooverlay.app.geometry.ShotAnalysis
import com.geooverlay.app.geometry.PhysicsEngine
import com.geooverlay.app.vision.ObservedBall
import com.geooverlay.app.vision.BallKind
import com.geooverlay.app.geometry.Segment
import com.geooverlay.app.geometry.Side
import com.geooverlay.app.geometry.TracePath
import com.geooverlay.app.geometry.Vec2
import java.util.Locale
import kotlin.math.max

/**
 * Disegna su Canvas il risultato del GeometryEngine. Non contiene matematica di dominio:
 * riceve punti già calcolati e si occupa solo dello stile.
 *
 * Effetto "leggermente 3D": ogni linea ha un'ombra scura sfalsata sotto, i cerchi hanno
 * un gradiente radiale con riflesso e un doppio contorno nero/bianco.
 */
class DrawingRenderer(private val density: Float) {

    data class Style(
        val lineAlpha: Int,
        val lineWidthDp: Float,
        val showPocketLines: Boolean,
        val showReflection: Boolean,
        val showBouncePoints: Boolean,
        val showCoordinates: Boolean,
        val controlsVisible: Boolean,
        val resizeMode: Boolean,
        val bankEnabled: Boolean = true,
        val minimalMode: Boolean = false,
        val accentPreset: Int = 0,
    )

    /** Elementi di controllo da disegnare (solo quando i controlli sono visibili). */
    data class Handles(
        val moveHandle: Vec2?,
        val edges: List<Vec2>,
        val grips: List<Pair<Vec2, Vec2>>,
    )

    data class Analysis(val balls: List<ObservedBall>, val shot: ShotAnalysis.Shot?, val physics: PhysicsEngine.ImpactSimulation?)

    private fun dp(v: Float) = v * density

    private val pocketBlue = Color.rgb(70, 120, 255)
    private val directCyan = Color.rgb(0, 210, 255)
    private val bounceOrange = Color.rgb(255, 150, 40)

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.BLACK
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(200, 255, 255, 255)
    }
    private val borderShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(110, 0, 0, 0)
    }
    private val cornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.SQUARE
        color = Color.WHITE
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 11f * density
        setShadowLayer(2f * density, 0f, 0f, Color.BLACK)
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(150, 20, 20, 30)
    }
    private val handleStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(230, 255, 255, 255)
    }

    private val gripLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(200, 255, 255, 255)
        pathEffect = DashPathEffect(floatArrayOf(6f * density, 5f * density), 0f)
    }

    private val path = Path()

    fun draw(canvas: Canvas, r: GeometryResult, style: Style, handles: Handles, analysis: Analysis? = null) {
        if (!style.minimalMode) drawArea(canvas, r, style)

        val lw = dp(style.lineWidthDp)
        if (style.showPocketLines) drawPocketLines(canvas, r, style.lineAlpha, lw)
        if (style.bankEnabled && style.showReflection) drawPath(canvas, r.reflection, bounceOrange, style.lineAlpha, lw, style.showBouncePoints)
        // Linea diretta tra i due target, sempre visibile (anche se i percorsi sono disattivati).
        if (style.bankEnabled && !style.showReflection) r.direct?.let { drawSegment(canvas, it, directCyan, style.lineAlpha, lw) }

        if (!style.minimalMode && style.controlsVisible) handles.grips.forEach { (target, grip) -> drawGrip(canvas, target, grip) }

        val palette = intArrayOf(Color.rgb(124, 92, 255), Color.rgb(0, 210, 255), Color.rgb(55, 210, 135), Color.rgb(255, 180, 55))
        val targetColor = palette[style.accentPreset.coerceIn(0, 3)]
        if (!style.minimalMode) {
            if (style.bankEnabled) drawTarget(canvas, r.secondaryPoint, dp(11f), targetColor, r.secondarySides.size >= 2)
            drawTarget(canvas, r.mainPoint, dp(11f), Color.rgb(255, 210, 60), false, scope = true)
        }

        if (!style.minimalMode && style.controlsVisible && style.resizeMode) {
            handles.moveHandle?.let { drawMoveHandle(canvas, it) }
            handles.edges.forEachIndexed { i, p -> drawEdgeHandle(canvas, p, vertical = i % 2 == 1) }
        }
        if (style.showCoordinates) drawCoordinates(canvas, r)
        analysis?.let { drawAnalysis(canvas, it, style) }
    }

    // ---------------------------------------------------------------- area

    private fun drawAnalysis(canvas: Canvas, a: Analysis, style: Style) {
        val alpha = style.lineAlpha.coerceIn(90, 255)
        val width = dp(style.lineWidthDp).coerceAtLeast(dp(1f))
        for (ball in a.balls) {
            val col = when (ball.kind) {
                BallKind.CUE -> Color.WHITE
                BallKind.BLACK -> Color.LTGRAY
                BallKind.SOLID -> Color.rgb(55,210,135)
                BallKind.STRIPE -> Color.rgb(255,180,55)
                BallKind.UNKNOWN -> Color.GRAY
            }
            strokePaint.color = col; strokePaint.alpha = alpha; strokePaint.strokeWidth = dp(1.3f)
            canvas.drawCircle(ball.center.x.toFloat(),ball.center.y.toFloat(),ball.radius.toFloat()+dp(2f),strokePaint)
            if (!style.minimalMode) {
                textPaint.color = col
                canvas.drawText(ball.kind.label,ball.center.x.toFloat()+ball.radius.toFloat()+dp(4f),ball.center.y.toFloat(),textPaint)
                textPaint.color = Color.WHITE
            }
        }
        val shot = a.shot ?: return
        val green = Color.rgb(55, 240, 150)
        drawSegment(canvas, Segment(shot.cue.center,shot.ghost,0),green,alpha,width)
        drawSegment(canvas, Segment(shot.target.center,shot.pocket,0),green,alpha,width)
        strokePaint.color = green; strokePaint.alpha = alpha; strokePaint.strokeWidth = width
        canvas.drawCircle(shot.ghost.x.toFloat(),shot.ghost.y.toFloat(),shot.cue.radius.toFloat(),strokePaint)
        a.physics?.let { sim ->
            sim.cueBallPath.path.segments.forEach { drawSegment(canvas,it,Color.WHITE,alpha/2,width) }
            sim.objectBallPath.path.segments.forEach { drawSegment(canvas,it,Color.rgb(200,120,255),alpha/2,width) }
        }
    }

    private fun drawArea(canvas: Canvas, r: GeometryResult, style: Style) {
        val b = r.bounds
        val l = b.left.toFloat(); val t = b.top.toFloat(); val rr = b.right.toFloat(); val bb = b.bottom.toFloat()
        val off = dp(1f)
        borderShadow.strokeWidth = dp(2f)
        canvas.drawRect(l + off, t + off, rr + off, bb + off, borderShadow)
        borderPaint.color = if (style.resizeMode) Color.rgb(255, 210, 60) else Color.argb(200, 255, 255, 255)
        borderPaint.strokeWidth = dp(1f)
        canvas.drawRect(l, t, rr, bb, borderPaint)

        // Angoli chiaramente marcati (staffe a L); più evidenti quando i controlli sono visibili.
        val len = dp(if (style.resizeMode) 18f else 12f)
        cornerPaint.strokeWidth = dp(if (style.resizeMode) 3.5f else 2.5f)
        shadowPaint.alpha = 120
        shadowPaint.strokeWidth = cornerPaint.strokeWidth + dp(1.5f)
        for (p in listOf(shadowPaint, cornerPaint)) {
            val o = if (p === shadowPaint) off else 0f
            corner(canvas, l + o, t + o, len, len, p)
            corner(canvas, rr + o, t + o, -len, len, p)
            corner(canvas, rr + o, bb + o, -len, -len, p)
            corner(canvas, l + o, bb + o, len, -len, p)
        }
        if (style.resizeMode) {
            for (c in b.corners) drawHandleDot(canvas, c.x.toFloat(), c.y.toFloat(), dp(7f))
        }
    }

    private fun corner(canvas: Canvas, x: Float, y: Float, dx: Float, dy: Float, p: Paint) {
        path.reset()
        path.moveTo(x + dx, y)
        path.lineTo(x, y)
        path.lineTo(x, y + dy)
        canvas.drawPath(path, p)
    }

    private fun drawHandleDot(canvas: Canvas, x: Float, y: Float, radius: Float) {
        canvas.drawCircle(x, y, radius, handlePaint)
        handleStroke.strokeWidth = dp(1.5f)
        canvas.drawCircle(x, y, radius, handleStroke)
    }

    private fun drawMoveHandle(canvas: Canvas, p: Vec2) {
        val x = p.x.toFloat(); val y = p.y.toFloat()
        val w = dp(22f); val h = dp(9f)
        canvas.drawRoundRect(x - w, y - h, x + w, y + h, h, h, handlePaint)
        handleStroke.strokeWidth = dp(1.5f)
        canvas.drawRoundRect(x - w, y - h, x + w, y + h, h, h, handleStroke)
        // Freccette a croce: icona "sposta"
        handleStroke.strokeWidth = dp(1.2f)
        canvas.drawLine(x - dp(10f), y, x + dp(10f), y, handleStroke)
        canvas.drawLine(x, y - dp(5f), x, y + dp(5f), handleStroke)
    }

    /** Barretta al centro di un lato: trascinandola si sposta solo quel lato. */
    private fun drawEdgeHandle(canvas: Canvas, p: Vec2, vertical: Boolean) {
        val x = p.x.toFloat(); val y = p.y.toFloat()
        val a = dp(14f); val b = dp(4.5f)
        val hw = if (vertical) b else a
        val hh = if (vertical) a else b
        canvas.drawRoundRect(x - hw, y - hh, x + hw, y + hh, b, b, handlePaint)
        handleStroke.strokeWidth = dp(1.5f)
        canvas.drawRoundRect(x - hw, y - hh, x + hw, y + hh, b, b, handleStroke)
    }

    /** Maniglia sfalsata: anello collegato al target da una linea tratteggiata. */
    private fun drawGrip(canvas: Canvas, target: Vec2, grip: Vec2) {
        val tx = target.x.toFloat(); val ty = target.y.toFloat()
        val gx = grip.x.toFloat(); val gy = grip.y.toFloat()
        val rad = dp(13f)
        gripLine.strokeWidth = dp(1.2f)
        canvas.drawLine(tx, ty, gx, gy, gripLine)
        canvas.drawCircle(gx, gy, rad, handlePaint)
        handleStroke.strokeWidth = dp(1.5f)
        canvas.drawCircle(gx, gy, rad, handleStroke)
        // Croce: "trascina da qui"
        handleStroke.strokeWidth = dp(1.2f)
        val k = dp(6f)
        canvas.drawLine(gx - k, gy, gx + k, gy, handleStroke)
        canvas.drawLine(gx, gy - k, gx, gy + k, handleStroke)
    }

    // ---------------------------------------------------------------- linee

    private fun drawSegment(canvas: Canvas, s: Segment, color: Int, alpha: Int, width: Float) {
        val off = max(dp(1f), width * 0.6f)
        shadowPaint.strokeWidth = width + dp(1f)
        shadowPaint.alpha = (alpha * 0.45f).toInt()
        canvas.drawLine(s.start.x.toFloat() + off, s.start.y.toFloat() + off,
            s.end.x.toFloat() + off, s.end.y.toFloat() + off, shadowPaint)

        linePaint.color = color
        linePaint.alpha = alpha
        linePaint.strokeWidth = width
        canvas.drawLine(s.start.x.toFloat(), s.start.y.toFloat(), s.end.x.toFloat(), s.end.y.toFloat(), linePaint)

        // Filo di luce centrale per il volume.
        linePaint.color = Color.WHITE
        linePaint.alpha = (alpha * 0.35f).toInt()
        linePaint.strokeWidth = max(width * 0.35f, dp(0.4f))
        canvas.drawLine(s.start.x.toFloat(), s.start.y.toFloat(), s.end.x.toFloat(), s.end.y.toFloat(), linePaint)
    }

    private fun drawPath(canvas: Canvas, tp: TracePath, color: Int, alpha: Int, width: Float, hitsVisible: Boolean) {
        tp.segments.forEach { seg ->
            // I segmenti successivi sfumano leggermente per distinguere l'ordine dei rimbalzi.
            val a = (alpha * (1f - 0.12f * seg.index)).toInt().coerceAtLeast(alpha / 3)
            // Primo tratto (verso il target sul bordo) azzurro, i rimbalzi nel colore della traiettoria.
            drawSegment(canvas, seg, if (seg.index == 0) directCyan else color, a, width)
        }
        if (!hitsVisible) return
        // Punti di rimbalzo (escluso l'ultimo impatto, che è il termine della traiettoria).
        tp.hits.forEachIndexed { i, hit ->
            val x = hit.point.x.toFloat(); val y = hit.point.y.toFloat()
            val rad = dp(if (i == tp.hits.lastIndex) 2.5f else 3.5f)
            fillPaint.shader = null
            fillPaint.color = color
            fillPaint.alpha = alpha
            canvas.drawCircle(x, y, rad, fillPaint)
            strokePaint.color = Color.WHITE
            strokePaint.alpha = 220
            strokePaint.strokeWidth = dp(1f)
            canvas.drawCircle(x, y, rad, strokePaint)
        }
    }

    /** 6 linee guida dal target principale alle buche, con un pallino dove finisce ognuna. */
    private fun drawPocketLines(canvas: Canvas, r: GeometryResult, alpha: Int, width: Float) {
        r.pocketLines.forEach { drawSegment(canvas, it, pocketBlue, alpha, width) }
        r.pockets.forEach { p ->
            // Pallino pieno con bordo nero e riflesso: dove finisce ogni linea.
            val x = p.x.toFloat(); val y = p.y.toFloat()
            val rad = dp(4.5f)
            fillPaint.shader = null
            fillPaint.color = Color.BLACK
            fillPaint.alpha = 200
            canvas.drawCircle(x, y, rad + dp(1.3f), fillPaint)
            fillPaint.color = pocketBlue
            fillPaint.alpha = 255
            canvas.drawCircle(x, y, rad, fillPaint)
            fillPaint.color = Color.WHITE
            fillPaint.alpha = 200
            canvas.drawCircle(x - rad * 0.3f, y - rad * 0.3f, rad * 0.35f, fillPaint)
        }
    }

    // ---------------------------------------------------------------- target

    private fun drawTarget(canvas: Canvas, p: Vec2, radius: Float, dotColor: Int, atCorner: Boolean, scope: Boolean = false) {
        val x = p.x.toFloat(); val y = p.y.toFloat()

        // Ombra morbida
        fillPaint.shader = null
        fillPaint.color = Color.argb(70, 0, 0, 0)
        canvas.drawCircle(x + dp(1.5f), y + dp(2f), radius + dp(1.5f), fillPaint)

        // Riempimento a sfera semitrasparente (riflesso in alto a sinistra).
        fillPaint.shader = RadialGradient(
            x - radius * 0.35f, y - radius * 0.4f, radius * 1.3f,
            intArrayOf(Color.argb(90, 255, 255, 255), Color.argb(25, 255, 255, 255), Color.argb(45, 0, 0, 0)),
            floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(x, y, radius, fillPaint)
        fillPaint.shader = null

        // Doppio contorno: nero esterno + bianco interno → leggibile su qualsiasi sfondo.
        strokePaint.color = Color.BLACK
        strokePaint.alpha = 230
        strokePaint.strokeWidth = dp(3.2f)
        canvas.drawCircle(x, y, radius, strokePaint)
        strokePaint.color = Color.WHITE
        strokePaint.alpha = 255
        strokePaint.strokeWidth = dp(1.4f)
        canvas.drawCircle(x, y, radius, strokePaint)

        // Mirino sottile
        strokePaint.alpha = 150
        strokePaint.strokeWidth = dp(0.8f)
        val g = radius * 0.45f
        canvas.drawLine(x - radius + dp(2f), y, x - g, y, strokePaint)
        canvas.drawLine(x + g, y, x + radius - dp(2f), y, strokePaint)
        canvas.drawLine(x, y - radius + dp(2f), x, y - g, strokePaint)
        canvas.drawLine(x, y + g, x, y + radius - dp(2f), strokePaint)

        if (scope) {
            // Croce a mirino: esce di poco oltre il cerchio.
            val ext = radius + dp(7f)
            for ((pw, col) in listOf(dp(2.6f) to Color.BLACK, dp(1.2f) to Color.WHITE)) {
                strokePaint.color = col
                strokePaint.alpha = if (col == Color.BLACK) 200 else 255
                strokePaint.strokeWidth = pw
                canvas.drawLine(x - ext, y, x - g, y, strokePaint)
                canvas.drawLine(x + g, y, x + ext, y, strokePaint)
                canvas.drawLine(x, y - ext, x, y - g, strokePaint)
                canvas.drawLine(x, y + g, x, y + ext, strokePaint)
            }
        }

        // Punto centrale evidenziato
        val dot = dp(2.6f)
        fillPaint.color = Color.BLACK
        canvas.drawCircle(x, y, dot + dp(1.2f), fillPaint)
        fillPaint.color = dotColor
        canvas.drawCircle(x, y, dot, fillPaint)
        fillPaint.color = Color.WHITE
        canvas.drawCircle(x - dot * 0.35f, y - dot * 0.35f, dot * 0.35f, fillPaint)

        if (atCorner) {
            strokePaint.color = dotColor
            strokePaint.alpha = 200
            strokePaint.strokeWidth = dp(1f)
            canvas.drawCircle(x, y, radius + dp(4f), strokePaint)
        }
    }

    // ---------------------------------------------------------------- coordinate

    private fun drawCoordinates(canvas: Canvas, r: GeometryResult) {
        val b = r.bounds
        val m = r.mainPoint
        val s = r.secondaryPoint
        val side = when {
            r.secondarySides.size >= 2 -> "angolo"
            Side.TOP in r.secondarySides -> "lato sup."
            Side.RIGHT in r.secondarySides -> "lato dx"
            Side.BOTTOM in r.secondarySides -> "lato inf."
            else -> "lato sx"
        }
        val l1 = String.format(Locale.US, "P1  x=%.1f  y=%.1f", m.x - b.left, m.y - b.top)
        val l2 = String.format(Locale.US, "P2  x=%.1f  y=%.1f  (%s)", s.x - b.left, s.y - b.top, side)
        val x = b.left.toFloat() + dp(6f)
        val y = b.bottom.toFloat() + dp(14f)
        canvas.drawText(l1, x, y, textPaint)
        canvas.drawText(l2, x, y + dp(13f), textPaint)
    }
}
