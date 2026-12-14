package com.geooverlay.app.vision

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Riconoscimento di una biglia vicino a un punto, su pixel ARGB (nessuna dipendenza da Android).
 *
 * 1. Il colore del panno si ricava dalla tinta più frequente nell'area di gioco.
 * 2. Tutto ciò che non ha la tinta del panno è "biglia" (numeri bianchi, riflessi e biglia nera compresi).
 * 3. La trasformata di distanza trova il centro della macchia più vicina al punto indicato.
 * 4. Il centro viene rifinito lanciando raggi fino al bordo e adattando un cerchio ai minimi quadrati.
 *
 * Il risultato include due indici di qualità: con biglie isolate il bordo è un cerchio regolare
 * (cv basso, fraction alta); con biglie attaccate tra loro il bordo è irregolare e il risultato
 * va scartato.
 */
object BallDetector {

    data class Felt(val hue: Float, val tolerance: Float)

    /**
     * @param x centro (coordinate della finestra di pixel passata a [detect])
     * @param radius raggio stimato
     * @param cv variazione relativa della lunghezza dei raggi (0 = cerchio perfetto)
     * @param fraction quota dei raggi coerenti con un cerchio
     */
    data class Ball(val x: Double, val y: Double, val radius: Double, val cv: Double, val fraction: Double) {
        /** Biglia isolata riconosciuta con un bordo circolare pulito. */
        val isReliable get() = cv <= 0.15 && fraction >= 0.8
    }

    private const val RAYS = 48

    fun hueDistance(a: Float, b: Float): Float {
        val d = abs(a - b) % 360f
        return if (d > 180f) 360f - d else d
    }

    /** Converte un colore ARGB in tinta (0..360), saturazione e luminosità (0..1). */
    fun hsv(c: Int, out: FloatArray) {
        val r = (c shr 16 and 255) / 255f
        val g = (c shr 8 and 255) / 255f
        val b = (c and 255) / 255f
        val mx = max(r, max(g, b))
        val mn = min(r, min(g, b))
        val d = mx - mn
        var h = when {
            d == 0f -> 0f
            mx == r -> 60f * (((g - b) / d) % 6f)
            mx == g -> 60f * (((b - r) / d) + 2f)
            else -> 60f * (((r - g) / d) + 4f)
        }
        if (h < 0f) h += 360f
        out[0] = h
        out[1] = if (mx == 0f) 0f else d / mx
        out[2] = mx
    }

    /** Tinta del panno: picco dell'istogramma delle tinte sature, più una tolleranza dalla sua dispersione. */
    fun estimateFelt(samples: IntArray, count: Int): Felt? {
        val hsv = FloatArray(3)
        val hues = FloatArray(count)
        val hist = IntArray(360)
        var n = 0
        for (i in 0 until count) {
            hsv(samples[i], hsv)
            if (hsv[1] >= 0.2f && hsv[2] >= 0.2f) {
                hues[n++] = hsv[0]
                hist[hsv[0].toInt().coerceIn(0, 359)]++
            }
        }
        if (n < 20) return null
        var bestBin = 0
        var bestCount = -1
        for (bin in 0 until 360) {
            var s = 0
            for (k in -3..3) s += hist[(bin + k + 360) % 360]
            if (s > bestCount) { bestCount = s; bestBin = bin }
        }
        val peak = bestBin + 0.5f
        val dev = FloatArray(n) { hueDistance(hues[it], peak) }
        dev.sort()
        // Dispersione misurata solo sui campioni vicini al picco (il panno).
        var m = 0
        while (m < n && dev[m] <= 20f) m++
        val mad = if (m > 0) dev[m / 2] else 2f
        return Felt(peak, (5f * mad).coerceIn(8f, 12f))
    }

    fun isFelt(c: Int, felt: Felt, tmp: FloatArray): Boolean {
        hsv(c, tmp)
        return hueDistance(tmp[0], felt.hue) <= felt.tolerance && tmp[1] >= 0.30f && tmp[2] >= 0.25f
    }

    /**
     * Cerca la biglia più vicina a (tapX, tapY) entro searchR, nella finestra di pixel [px] (w × h).
     * Prova i candidati dal più vicino e restituisce il primo con un bordo circolare pulito
     * (o il più vicino se nessuno lo è). I centri fuori da [minX, maxX] × [minY, maxY]
     * (per esempio le buche oltre il bordo del tavolo) vengono ignorati.
     * Restituisce null se lì non c'è nulla di diverso dal panno.
     */
    fun detect(
        px: IntArray, w: Int, h: Int, tapX: Double, tapY: Double, searchR: Double, felt: Felt,
        minX: Double = 0.0, minY: Double = 0.0, maxX: Double = w.toDouble(), maxY: Double = h.toDouble(),
    ): Ball? {
        if (w < 3 || h < 3) return null
        val tmp = FloatArray(3)
        val mask = BooleanArray(w * h) { !isFelt(px[it], felt, tmp) }
        val dt = chamfer(mask, w, h)

        val r2 = searchR * searchR
        var peak = 0f
        for (y in 0 until h) for (x in 0 until w) {
            val dx = x - tapX
            val dy = y - tapY
            if (dx * dx + dy * dy > r2 || x < minX || x > maxX || y < minY || y > maxY) continue
            val v = dt[y * w + x]
            if (v > peak) peak = v
        }
        if (peak < 2f) return null

        // Massimi locali della distanza (≥ metà del picco): ognuno è il centro approssimato di una biglia.
        val candidates = ArrayList<DoubleArray>()
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            if (x < minX || x > maxX || y < minY || y > maxY) continue
            val dx = x - tapX
            val dy = y - tapY
            val d2 = dx * dx + dy * dy
            if (d2 > r2) continue
            val v = dt[y * w + x]
            if (v < 0.5f * peak) continue
            var isMax = true
            loop@ for (oy in -1..1) for (ox in -1..1) {
                if (dt[(y + oy) * w + (x + ox)] > v) { isMax = false; break@loop }
            }
            if (!isMax) continue
            // Un solo candidato per biglia: scarta i massimi vicinissimi a uno già trovato.
            var dup = false
            for (c in candidates) if (hypot(c[0] - x, c[1] - y) < v) { dup = true; break }
            if (!dup) candidates.add(doubleArrayOf(x.toDouble(), y.toDouble(), v.toDouble(), d2))
        }
        if (candidates.isEmpty()) return null
        candidates.sortBy { it[3] }

        var first: Ball? = null
        for (c in candidates.take(8)) {
            val b = refine(mask, w, h, c[0].toInt(), c[1].toInt(), c[2].toFloat())
            if (first == null) first = b
            if (b.isReliable) return b
        }
        return first
    }

    /** Rifinisce il centro lanciando raggi fino al bordo e adattando un cerchio ai minimi quadrati. */
    private fun refine(mask: BooleanArray, w: Int, h: Int, cx: Int, cy: Int, cv: Float): Ball {
        val ex = DoubleArray(RAYS)
        val ey = DoubleArray(RAYS)
        val len = DoubleArray(RAYS)
        val maxLen = 4.0 * cv + 4.0
        for (k in 0 until RAYS) {
            val a = 2.0 * Math.PI * k / RAYS
            val ca = cos(a)
            val sa = sin(a)
            var r = 0.0
            while (true) {
                r += 0.5
                val ix = (cx + ca * r).roundToInt()
                val iy = (cy + sa * r).roundToInt()
                if (ix < 0 || iy < 0 || ix >= w || iy >= h || !mask[iy * w + ix] || r > maxLen) break
            }
            len[k] = r
            ex[k] = cx + ca * r
            ey[k] = cy + sa * r
        }
        val sortedLen = len.copyOf().also { it.sort() }
        var med = (sortedLen[RAYS / 2 - 1] + sortedLen[RAYS / 2]) / 2.0
        val mean = len.average()
        var variance = 0.0
        for (l in len) variance += (l - mean) * (l - mean)
        val cvRays = if (mean > 0) sqrt(variance / RAYS) / mean else 1.0

        // Cerchio ai minimi quadrati sui raggi coerenti (scarta quelli che finiscono in un'altra biglia).
        var sxx = 0.0; var sxy = 0.0; var sx = 0.0; var syy = 0.0; var sy = 0.0; var n = 0.0
        var bx = 0.0; var by = 0.0; var bz = 0.0
        var kept = 0
        for (k in 0 until RAYS) {
            if (len[k] < 0.7 * med || len[k] > 1.2 * med) continue
            kept++
            val x = ex[k]
            val y = ey[k]
            val z = x * x + y * y
            sxx += 4 * x * x; sxy += 4 * x * y; sx += 2 * x
            syy += 4 * y * y; sy += 2 * y; n += 1.0
            bx += 2 * x * z; by += 2 * y * z; bz += z
        }
        var fx = cx.toDouble()
        var fy = cy.toDouble()
        if (kept >= 8) {
            // Sistema normale 3x3: [sxx sxy sx; sxy syy sy; sx sy n] · [a b c] = [bx by bz]
            val det = sxx * (syy * n - sy * sy) - sxy * (sxy * n - sy * sx) + sx * (sxy * sy - syy * sx)
            if (abs(det) > 1e-9) {
                val a = (bx * (syy * n - sy * sy) - sxy * (by * n - sy * bz) + sx * (by * sy - syy * bz)) / det
                val b = (sxx * (by * n - sy * bz) - bx * (sxy * n - sy * sx) + sx * (sxy * bz - by * sx)) / det
                val c = (sxx * (syy * bz - by * sy) - sxy * (sxy * bz - by * sx) + bx * (sxy * sy - syy * sx)) / det
                val r = sqrt(max(0.0, c + a * a + b * b))
                if (hypot(a - cx, b - cy) < 0.6 * med && r > 0) {
                    fx = a; fy = b; med = r
                }
            }
        }
        return Ball(fx, fy, med, cvRays, kept.toDouble() / RAYS)
    }

    /** Distanza approssimata (chamfer 3-4) di ogni pixel "biglia" dal pixel "panno" più vicino. */
    fun chamfer(mask: BooleanArray, w: Int, h: Int): FloatArray {
        val inf = Int.MAX_VALUE / 4
        val d = IntArray(w * h) { if (mask[it]) inf else 0 }
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            if (d[i] == 0) continue
            var v = d[i]
            v = min(v, if (x > 0) d[i - 1] + 3 else 3)
            if (y > 0) {
                v = min(v, d[i - w] + 3)
                v = min(v, if (x > 0) d[i - w - 1] + 4 else 4)
                v = min(v, if (x < w - 1) d[i - w + 1] + 4 else 4)
            } else {
                v = min(v, 3)
            }
            if (x == w - 1) v = min(v, 3)
            if (y == h - 1) v = min(v, 3)
            d[i] = v
        }
        for (y in h - 1 downTo 0) for (x in w - 1 downTo 0) {
            val i = y * w + x
            var v = d[i]
            if (v == 0) continue
            if (x < w - 1) v = min(v, d[i + 1] + 3)
            if (y < h - 1) {
                v = min(v, d[i + w] + 3)
                if (x < w - 1) v = min(v, d[i + w + 1] + 4)
                if (x > 0) v = min(v, d[i + w - 1] + 4)
            }
            d[i] = v
        }
        return FloatArray(w * h) { d[it] / 3f }
    }
}
