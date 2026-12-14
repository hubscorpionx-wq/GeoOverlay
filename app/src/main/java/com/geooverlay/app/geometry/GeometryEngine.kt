package com.geooverlay.app.geometry

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Motore geometrico puro (testabile su JVM senza Android).
 *
 * Convenzione del perimetro: parametro t in [0, 1), percorso in senso orario
 * a partire dall'angolo in alto a sinistra:
 *   lato superiore (sx→dx) → lato destro (alto→basso) → lato inferiore (dx→sx) → lato sinistro (basso→alto).
 */
object GeometryEngine {

    /**
     * Tolleranza numerica (pixel) per riconoscere un impatto esattamente sull'angolo.
     * Volutamente minima: un target a 0.3 px dall'angolo deve riflettere su un solo lato.
     * Per agganciarsi all'angolo si usa snapToCorner.
     */
    const val CORNER_TOLERANCE_PX = 1e-6

    /** Tolleranza solo visiva per etichettare un punto come "su un lato / su un angolo". */
    const val SIDE_LABEL_TOLERANCE_PX = 0.5

    // ---------------------------------------------------------------- perimetro

    fun wrap01(t: Double): Double {
        val r = t % 1.0
        return if (r < 0) r + 1.0 else r
    }

    /** Punto sul perimetro corrispondente al parametro t. */
    fun pointOnPerimeter(b: Bounds, t: Double): Vec2 {
        val w = b.width
        val h = b.height
        var d = wrap01(t) * b.perimeter
        if (d <= w) return Vec2(b.left + d, b.top)
        d -= w
        if (d <= h) return Vec2(b.right, b.top + d)
        d -= h
        if (d <= w) return Vec2(b.right - d, b.bottom)
        d -= w
        return Vec2(b.left, b.bottom - min(d, h))
    }

    /** Parametro t del punto del perimetro più vicino a p (p può essere anche fuori dall'area). */
    fun perimeterParamOf(b: Bounds, p: Vec2): Double {
        if (b.perimeter <= 0.0) return 0.0
        val c = b.clamp(p)
        val dTop = c.y - b.top
        val dBottom = b.bottom - c.y
        val dLeft = c.x - b.left
        val dRight = b.right - c.x
        val m = minOf(dTop, dBottom, dLeft, dRight)
        val w = b.width
        val h = b.height
        val dist = when (m) {
            dTop -> c.x - b.left
            dRight -> w + (c.y - b.top)
            dBottom -> w + h + (b.right - c.x)
            else -> 2 * w + h + (b.bottom - c.y)
        }
        return wrap01(dist / b.perimeter)
    }

    /** Sposta t lungo il perimetro di un numero preciso di pixel (positivo = senso orario). */
    fun stepAlongPerimeter(b: Bounds, t: Double, pixels: Double): Double =
        if (b.perimeter <= 0.0) t else wrap01(t + pixels / b.perimeter)

    /** Se t è entro snapPx da un angolo, lo aggancia esattamente all'angolo. */
    fun snapToCorner(b: Bounds, t: Double, snapPx: Double): Double {
        if (snapPx <= 0.0 || b.perimeter <= 0.0) return t
        val p = b.perimeter
        val cornerParams = doubleArrayOf(0.0, b.width / p, (b.width + b.height) / p, (2 * b.width + b.height) / p)
        val tw = wrap01(t)
        for (c in cornerParams) {
            var diff = abs(tw - c) * p
            diff = min(diff, p - diff) // distanza circolare
            if (diff <= snapPx) return c
        }
        return tw
    }

    /** Lati su cui giace un punto del bordo (due lati = angolo). */
    fun sidesAt(b: Bounds, p: Vec2, tol: Double = SIDE_LABEL_TOLERANCE_PX): Set<Side> {
        val s = mutableSetOf<Side>()
        if (abs(p.y - b.top) <= tol) s += Side.TOP
        if (abs(p.y - b.bottom) <= tol) s += Side.BOTTOM
        if (abs(p.x - b.left) <= tol) s += Side.LEFT
        if (abs(p.x - b.right) <= tol) s += Side.RIGHT
        return s
    }

    // ---------------------------------------------------------------- raggi e intersezioni

    /**
     * Interseca un raggio (origine dentro o sul bordo dell'area) con il bordo.
     * Restituisce il punto di uscita oppure null se il raggio punta già verso l'esterno.
     */
    fun castRay(b: Bounds, origin: Vec2, dir: Vec2): Hit? {
        if (dir.isZero()) return null
        val eps = 1e-12
        val tx = when {
            dir.x > eps -> (b.right - origin.x) / dir.x
            dir.x < -eps -> (b.left - origin.x) / dir.x
            else -> Double.POSITIVE_INFINITY
        }
        val ty = when {
            dir.y > eps -> (b.bottom - origin.y) / dir.y
            dir.y < -eps -> (b.top - origin.y) / dir.y
            else -> Double.POSITIVE_INFINITY
        }
        val t = min(tx, ty)
        if (!t.isFinite() || t <= 1e-9) return null

        val raw = origin + dir * t
        val sides = mutableSetOf<Side>()
        val hitX = abs(tx - t) * dir.length() <= CORNER_TOLERANCE_PX
        val hitY = abs(ty - t) * dir.length() <= CORNER_TOLERANCE_PX
        if (hitX) sides += if (dir.x > 0) Side.RIGHT else Side.LEFT
        if (hitY) sides += if (dir.y > 0) Side.BOTTOM else Side.TOP

        // Riporta esattamente il punto sul bordo (elimina l'errore numerico).
        var px = raw.x
        var py = raw.y
        if (Side.LEFT in sides) px = b.left
        if (Side.RIGHT in sides) px = b.right
        if (Side.TOP in sides) py = b.top
        if (Side.BOTTOM in sides) py = b.bottom
        return Hit(b.clamp(Vec2(px, py)), sides)
    }

    /** Riflessione speculare della direzione sui lati colpiti (angolo = inversione di entrambe le componenti). */
    fun reflect(dir: Vec2, sides: Set<Side>): Vec2 {
        var x = dir.x
        var y = dir.y
        if (Side.LEFT in sides || Side.RIGHT in sides) x = -x
        if (Side.TOP in sides || Side.BOTTOM in sides) y = -y
        return Vec2(x, y)
    }

    /**
     * Traccia una traiettoria con rimbalzi sulle pareti.
     * @param bounces numero di riflessioni: i segmenti prodotti sono bounces + 1.
     */
    fun trace(b: Bounds, origin: Vec2, direction: Vec2, bounces: Int): TracePath {
        var dir = direction.normalized()
        if (dir.isZero() || b.width <= 0 || b.height <= 0) return TracePath.EMPTY
        val segments = ArrayList<Segment>(bounces + 1)
        val hits = ArrayList<Hit>(bounces + 1)
        var current = b.clamp(origin)
        for (i in 0..bounces.coerceAtLeast(0)) {
            val hit = castRay(b, current, dir) ?: break
            segments += Segment(current, hit.point, i)
            hits += hit
            if (i == bounces) break
            dir = reflect(dir, hit.sides)
            current = hit.point
        }
        return TracePath(segments, hits)
    }

    // ---------------------------------------------------------------- buche

    /** Le buche d'angolo hanno l'imbocco tagliato in diagonale: il punto va un po' più dentro (quota del lato corto). */
    const val CORNER_POCKET_FRACTION = 0.038

    /**
     * Le 6 buche dell'area: i 4 angoli più il punto centrale dei due lati lunghi
     * (sopra e sotto se l'area è orizzontale, a sinistra e a destra se è verticale).
     */
    fun pockets(b: Bounds, insetPx: Double = 0.0): List<Vec2> {
        // Rientro: positivo verso l'interno, negativo verso l'esterno (dentro la buca); 0 = imbocco.
        val i = insetPx.coerceIn(-200.0, max(0.0, min(b.width, b.height) / 2.0 - 1.0))
        val c = b.center
        val k = i + CORNER_POCKET_FRACTION * min(b.width, b.height)
        val middles = if (b.width >= b.height) {
            listOf(Vec2(c.x, b.top + i), Vec2(c.x, b.bottom - i))
        } else {
            listOf(Vec2(b.left + i, c.y), Vec2(b.right - i, c.y))
        }
        return listOf(
            Vec2(b.left + k, b.top + k), middles[0], Vec2(b.right - k, b.top + k),
            Vec2(b.right - k, b.bottom - k), middles[1], Vec2(b.left + k, b.bottom - k),
        )
    }

    // ---------------------------------------------------------------- calcolo completo

    /**
     * Calcola tutte le geometrie a partire dai due target.
     * @param mainPoint target principale (libero nell'area).
     * @param perimeterT parametro del target secondario (vincolato al perimetro).
     */
    fun compute(b: Bounds, mainPoint: Vec2, perimeterT: Double, bounces: Int, pocketInset: Double = 0.0): GeometryResult {
        val main = b.clamp(mainPoint)
        val sec = pointOnPerimeter(b, perimeterT)
        val secSides = sidesAt(b, sec)
        val toSec = sec - main
        val degenerate = toSec.length() < 1e-6

        val direct = if (degenerate) null else Segment(main, sec, 0)

        // Linee guida dal principale verso le 6 buche.
        val pockets = pockets(b, pocketInset)
        val pocketLines = pockets.filter { it.distanceTo(main) > 1e-6 }.map { Segment(main, it, 0) }

        // Blu: dal principale al secondario (primo segmento = linea diretta), riflessa nel punto del secondario.
        val reflection = if (degenerate) TracePath.EMPTY else trace(b, main, toSec, bounces)

        return GeometryResult(b, main, sec, secSides, direct, pockets, pocketLines, reflection)
    }
}
