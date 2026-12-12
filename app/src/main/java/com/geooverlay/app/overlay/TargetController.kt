package com.geooverlay.app.overlay

import com.geooverlay.app.geometry.GeometryEngine
import com.geooverlay.app.geometry.Vec2

/**
 * Gestisce i due target in modo indipendente.
 *
 * - Principale: libero nell'area, salvato in coordinate normalizzate (u, v) così la posizione
 *   resta esatta anche quando l'area viene spostata o ridimensionata.
 * - Secondario: vincolato al perimetro, salvato come parametro t in [0,1).
 *
 * Il trascinamento è relativo (il target non "salta" sotto il dito) e scalato dalla sensibilità,
 * così con sensibilità bassa si ottiene un posizionamento sub-pixel.
 */
class TargetController(
    private val settings: SettingsManager,
    private val boundary: BoundaryController,
    private val cornerSnapPx: Double,
) {
    var mainU: Double = settings.mainU.toDouble().coerceIn(0.0, 1.0)
        private set
    var mainV: Double = settings.mainV.toDouble().coerceIn(0.0, 1.0)
        private set
    var perimeterT: Double = GeometryEngine.wrap01(settings.perimeterT.toDouble())
        private set

    private var mainDragStart = Vec2.ZERO
    private var secDragStart = Vec2.ZERO

    fun reload() {
        mainU = settings.mainU.toDouble().coerceIn(0.0, 1.0)
        mainV = settings.mainV.toDouble().coerceIn(0.0, 1.0)
        perimeterT = GeometryEngine.wrap01(settings.perimeterT.toDouble())
    }

    fun save() = settings.saveTargets(mainU.toFloat(), mainV.toFloat(), perimeterT.toFloat())

    // ---------------------------------------------------------------- posizioni in pixel

    fun mainPoint(): Vec2 {
        val b = boundary.bounds
        return Vec2(b.left + mainU * b.width, b.top + mainV * b.height)
    }

    fun secondaryPoint(): Vec2 = GeometryEngine.pointOnPerimeter(boundary.bounds, perimeterT)

    // ---------------------------------------------------------------- target principale

    fun beginMainDrag() {
        mainDragStart = mainPoint()
    }

    fun dragMain(totalDx: Double, totalDy: Double) {
        val s = settings.dragSensitivity.toDouble()
        setMainPoint(mainDragStart + Vec2(totalDx * s, totalDy * s))
    }

    fun setMainPoint(p: Vec2) {
        val b = boundary.bounds
        val c = b.clamp(p)
        mainU = if (b.width > 0) (c.x - b.left) / b.width else 0.5
        mainV = if (b.height > 0) (c.y - b.top) / b.height else 0.5
    }

    // ---------------------------------------------------------------- target secondario

    fun beginSecondaryDrag() {
        secDragStart = secondaryPoint()
    }

    fun dragSecondary(totalDx: Double, totalDy: Double) {
        val s = settings.dragSensitivity.toDouble()
        val p = secDragStart + Vec2(totalDx * s, totalDy * s)
        var t = GeometryEngine.perimeterParamOf(boundary.bounds, p)
        if (settings.cornerSnap) t = GeometryEngine.snapToCorner(boundary.bounds, t, cornerSnapPx)
        perimeterT = t
    }

    /** Passo fine lungo il perimetro (pixel, positivo = senso orario). */
    fun stepSecondary(pixels: Double) {
        perimeterT = GeometryEngine.stepAlongPerimeter(boundary.bounds, perimeterT, pixels)
    }
}
