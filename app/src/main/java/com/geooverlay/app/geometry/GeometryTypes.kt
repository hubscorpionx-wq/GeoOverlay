package com.geooverlay.app.geometry

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Tipi matematici puri: nessuna dipendenza da Android.
 * Tutte le coordinate sono in pixel dello schermo (double per la precisione).
 */
data class Vec2(val x: Double, val y: Double) {
    operator fun plus(o: Vec2) = Vec2(x + o.x, y + o.y)
    operator fun minus(o: Vec2) = Vec2(x - o.x, y - o.y)
    operator fun times(s: Double) = Vec2(x * s, y * s)
    fun dot(o: Vec2) = x * o.x + y * o.y
    fun length() = sqrt(x * x + y * y)
    fun distanceTo(o: Vec2) = (this - o).length()
    fun normalized(): Vec2 {
        val l = length()
        return if (l < 1e-9) ZERO else Vec2(x / l, y / l)
    }
    fun isZero() = length() < 1e-9

    companion object {
        val ZERO = Vec2(0.0, 0.0)
    }
}

/** Rettangolo allineato agli assi: l'area di lavoro. */
data class Bounds(val left: Double, val top: Double, val right: Double, val bottom: Double) {
    val width get() = right - left
    val height get() = bottom - top
    val perimeter get() = 2.0 * (width + height)
    val center get() = Vec2((left + right) / 2.0, (top + bottom) / 2.0)

    val topLeft get() = Vec2(left, top)
    val topRight get() = Vec2(right, top)
    val bottomRight get() = Vec2(right, bottom)
    val bottomLeft get() = Vec2(left, bottom)
    val corners get() = listOf(topLeft, topRight, bottomRight, bottomLeft)

    fun clamp(p: Vec2) = Vec2(min(max(p.x, left), right), min(max(p.y, top), bottom))

    fun contains(p: Vec2, eps: Double = 1e-6) =
        p.x >= left - eps && p.x <= right + eps && p.y >= top - eps && p.y <= bottom + eps
}

/** Lati del rettangolo, in senso orario a partire dall'alto. */
enum class Side { TOP, RIGHT, BOTTOM, LEFT }

/** Punto d'impatto su uno o due lati (due = angolo). */
data class Hit(val point: Vec2, val sides: Set<Side>) {
    val isCorner get() = sides.size >= 2
}

/** Segmento di una traiettoria; index = 0 per il primo tratto, poi 1, 2... dopo ogni rimbalzo. */
data class Segment(val start: Vec2, val end: Vec2, val index: Int) {
    val length get() = start.distanceTo(end)
}

/** Traiettoria composta da segmenti consecutivi e dai punti di rimbalzo. */
data class TracePath(val segments: List<Segment>, val hits: List<Hit>) {
    companion object {
        val EMPTY = TracePath(emptyList(), emptyList())
    }
}

/** Risultato completo di un calcolo, pronto per il renderer. */
data class GeometryResult(
    val bounds: Bounds,
    val mainPoint: Vec2,
    val secondaryPoint: Vec2,
    val secondarySides: Set<Side>,
    /** Linea diretta principale → secondario. */
    val direct: Segment?,
    /** Le 6 buche: 4 angoli + centro dei 2 lati lunghi. */
    val pockets: List<Vec2>,
    /** Linee guida dal target principale verso ciascuna buca. */
    val pocketLines: List<Segment>,
    /** Riflessione (blu): dal principale verso il secondario, riflessa sul bordo e oltre. */
    val reflection: TracePath,
)
