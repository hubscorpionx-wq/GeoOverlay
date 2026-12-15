package com.geooverlay.app.overlay

import com.geooverlay.app.geometry.Bounds
import com.geooverlay.app.geometry.Vec2
import kotlin.math.max
import kotlin.math.min

enum class Corner { TOP_LEFT, TOP_RIGHT, BOTTOM_RIGHT, BOTTOM_LEFT }

enum class Edge { TOP, RIGHT, BOTTOM, LEFT }

/**
 * Gestisce l'area rettangolare: posizione, dimensioni, proporzioni e limiti dello schermo.
 * Le operazioni di trascinamento lavorano su "delta totale dall'inizio del gesto"
 * per evitare la deriva dovuta all'accumulo di arrotondamenti.
 */
class BoundaryController(
    private val settings: SettingsManager,
    private var screenW: Int,
    private var screenH: Int,
    private val minSizePx: Double,
) {
    var bounds: Bounds = Bounds(0.0, 0.0, 1.0, 1.0)
        private set

    private var dragStart: Bounds = bounds

    init {
        load()
    }

    /** Orizzontale e verticale hanno ognuno la propria area salvata. */
    val landscape get() = screenW > screenH

    /** Carica l'area salvata per l'orientamento attuale, così com'era (nessun adattamento automatico). */
    fun load() {
        val a = settings.areaFor(landscape)
        bounds = if (a == null) defaultBounds()
        else Bounds(a[0].toDouble(), a[1].toDouble(), (a[0] + a[2]).toDouble(), (a[1] + a[3]).toDouble())
        bounds = clampToScreen(bounds)
    }

    fun save() {
        settings.saveAreaFor(landscape, bounds.left.toFloat(), bounds.top.toFloat(), bounds.width.toFloat(), bounds.height.toFloat())
    }

    /** Rotazione: carica l'area salvata per il nuovo orientamento, senza sovrascrivere quella vecchia. */
    fun onScreenSizeChanged(w: Int, h: Int) {
        val wasLandscape = landscape
        screenW = w
        screenH = h
        if (landscape != wasLandscape) load() else bounds = clampToScreen(bounds)
    }

    private fun defaultBounds(): Bounds {
        val w = screenW * 0.8
        val ratio = settings.aspectRatio.toDouble().takeIf { it > 0 } ?: 2.0
        val h = min(w / ratio, screenH * 0.6)
        val left = (screenW - w) / 2
        val top = (screenH - h) / 2
        return Bounds(left, top, left + w, top + h)
    }

    // ------------------------------------------------------------ proporzioni

    /** Adatta l'altezza al rapporto impostato mantenendo il centro. */
    fun applyAspectRatio(save: Boolean = true) {
        val ratio = settings.aspectRatio.toDouble()
        if (ratio <= 0) return
        val c = bounds.center
        var w = bounds.width
        var h = w / ratio
        if (h > screenH) { h = screenH.toDouble(); w = h * ratio }
        if (w > screenW) { w = screenW.toDouble(); h = w / ratio }
        bounds = clampToScreen(Bounds(c.x - w / 2, c.y - h / 2, c.x + w / 2, c.y + h / 2))
        if (save) save()
    }

    // ------------------------------------------------------------ spostamento

    /** Ripristina un'area salvata in precedenza (annulla del resize). */
    fun restore(b: Bounds) {
        bounds = clampToScreen(b)
    }

    /** Imposta un'area calcolata (es. dal riconoscimento del tavolo), entro i limiti dello schermo. */
    fun setBounds(b: Bounds) {
        bounds = clampToScreen(b)
    }

    fun beginDrag() {
        dragStart = bounds
    }

    fun moveBy(totalDx: Double, totalDy: Double) {
        val s = dragStart
        val dx = totalDx.coerceIn(-s.left, screenW - s.right)
        val dy = totalDy.coerceIn(-s.top, screenH - s.bottom)
        bounds = Bounds(s.left + dx, s.top + dy, s.right + dx, s.bottom + dy)
    }

    // ------------------------------------------------------------ ridimensionamento

    /** Ridimensiona trascinando un angolo: l'angolo opposto resta fermo. */
    fun resizeFromCorner(corner: Corner, totalDx: Double, totalDy: Double) {
        val s = dragStart
        val fixed: Vec2
        val moving: Vec2
        when (corner) {
            Corner.TOP_LEFT -> { fixed = s.bottomRight; moving = s.topLeft }
            Corner.TOP_RIGHT -> { fixed = s.bottomLeft; moving = s.topRight }
            Corner.BOTTOM_RIGHT -> { fixed = s.topLeft; moving = s.bottomRight }
            Corner.BOTTOM_LEFT -> { fixed = s.topRight; moving = s.bottomLeft }
        }
        val signX = if (moving.x >= fixed.x) 1.0 else -1.0
        val signY = if (moving.y >= fixed.y) 1.0 else -1.0

        // Spazio massimo disponibile verso lo schermo nella direzione del trascinamento.
        val maxW = if (signX > 0) screenW - fixed.x else fixed.x
        val maxH = if (signY > 0) screenH - fixed.y else fixed.y

        var w = ((moving.x + totalDx) - fixed.x) * signX
        var h = ((moving.y + totalDy) - fixed.y) * signY
        w = w.coerceIn(minSizePx, max(minSizePx, maxW))
        h = h.coerceIn(minSizePx, max(minSizePx, maxH))

        val ratio = settings.aspectRatio.toDouble()
        if (ratio > 0) {
            // Usa la dimensione dominante del gesto, poi rispetta i limiti.
            if (w / ratio >= h) h = w / ratio else w = h * ratio
            if (w > maxW) { w = maxW; h = w / ratio }
            if (h > maxH) { h = maxH; w = h * ratio }
        }

        val x2 = fixed.x + w * signX
        val y2 = fixed.y + h * signY
        bounds = Bounds(min(fixed.x, x2), min(fixed.y, y2), max(fixed.x, x2), max(fixed.y, y2))
    }

    /** Ridimensiona spostando un solo lato: gli altri tre restano fermi. */
    fun resizeFromEdge(edge: Edge, totalDx: Double, totalDy: Double) {
        val s = dragStart
        var l = s.left
        var t = s.top
        var r = s.right
        var b = s.bottom
        when (edge) {
            Edge.LEFT -> l = (s.left + totalDx).coerceIn(0.0, max(0.0, s.right - minSizePx))
            Edge.RIGHT -> r = (s.right + totalDx).coerceIn(min(screenW.toDouble(), s.left + minSizePx), screenW.toDouble())
            Edge.TOP -> t = (s.top + totalDy).coerceIn(0.0, max(0.0, s.bottom - minSizePx))
            Edge.BOTTOM -> b = (s.bottom + totalDy).coerceIn(min(screenH.toDouble(), s.top + minSizePx), screenH.toDouble())
        }
        bounds = Bounds(l, t, r, b)
    }

    /** Centro di un lato: posizione della sua maniglia. */
    fun edgePoint(edge: Edge): Vec2 {
        val c = bounds.center
        return when (edge) {
            Edge.TOP -> Vec2(c.x, bounds.top)
            Edge.RIGHT -> Vec2(bounds.right, c.y)
            Edge.BOTTOM -> Vec2(c.x, bounds.bottom)
            Edge.LEFT -> Vec2(bounds.left, c.y)
        }
    }

    fun cornerPoint(corner: Corner): Vec2 = when (corner) {
        Corner.TOP_LEFT -> bounds.topLeft
        Corner.TOP_RIGHT -> bounds.topRight
        Corner.BOTTOM_RIGHT -> bounds.bottomRight
        Corner.BOTTOM_LEFT -> bounds.bottomLeft
    }

    /** Punto della maniglia di spostamento: centro del lato superiore, appena sopra il bordo. */
    fun moveHandlePoint(offsetPx: Double): Vec2 {
        val y = if (bounds.top - offsetPx >= 0) bounds.top - offsetPx else bounds.top + offsetPx
        return Vec2(bounds.center.x, y)
    }

    private fun clampToScreen(b: Bounds): Bounds {
        var w = min(max(b.width, minSizePx), screenW.toDouble())
        var h = min(max(b.height, minSizePx), screenH.toDouble())
        if (w <= 0) w = minSizePx
        if (h <= 0) h = minSizePx
        val l = b.left.coerceIn(0.0, max(0.0, screenW - w))
        val t = b.top.coerceIn(0.0, max(0.0, screenH - h))
        return Bounds(l, t, l + w, t + h)
    }
}
