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
 * 1. Il colore del panno: tinta più frequente nell'area, più saturazione e luminosità tipiche
 *    misurate attorno al punto (funziona anche con panni rossi e biglie rosse).
 * 2. Il panno in ombra (lungo le sponde) resta panno: ha la stessa tinta, solo più scura.
 * 3. Il bianco sottile (linea di mira, cerchio guida del gioco) non conta come biglia.
 * 4. I buchi chiusi (numero, riflessi) vengono riempiti; le parti sottili rimaste vengono tolte.
 * 5. Centro dalla trasformata di distanza, rifinito con un cerchio ai minimi quadrati sul bordo.
 *
 * Una biglia è affidabile se il bordo visibile è un arco pulito (anche parziale, es. contro
 * la sponda) e se è piena: il cerchio guida del gioco è vuoto dentro e viene scartato.
 */
object BallDetector {

    data class Felt(val hue: Float, val tolerance: Float)

    /**
     * @param x centro (coordinate della finestra di pixel passata a [detect])
     * @param radius raggio stimato
     * @param cv variazione relativa della lunghezza dei raggi
     * @param fraction quota dei raggi coerenti con un cerchio
     * @param residual scarto medio dei punti di bordo dal cerchio, relativo al raggio
     * @param fill quota di "non panno" nel disco interno, prima del riempimento dei buchi
     */
    data class Ball(
        val x: Double, val y: Double, val radius: Double, val cv: Double, val fraction: Double,
        val residual: Double = 1.0, val fill: Double = 1.0,
    ) {
        /** Bordo circolare pulito e interno pieno. */
        val isReliable get() = fraction >= 0.6 && residual <= 0.075 && fill >= 0.5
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
        return Felt(peak, (3f * mad).coerceIn(5f, 10f))
    }

    fun isFelt(c: Int, felt: Felt, tmp: FloatArray): Boolean {
        hsv(c, tmp)
        return hueDistance(tmp[0], felt.hue) <= felt.tolerance && tmp[1] >= 0.30f
    }

    private fun median(a: FloatArray, n: Int): Float {
        val c = a.copyOf(n)
        c.sort()
        return c[n / 2]
    }

    private fun mad(a: FloatArray, n: Int, med: Float): Float {
        val c = FloatArray(n) { abs(a[it] - med) }
        c.sort()
        return c[n / 2]
    }

    /**
     * Cerca la biglia più vicina a (tapX, tapY) entro searchR, nella finestra di pixel [px] (w × h).
     * Prova i candidati dal più vicino e restituisce il primo affidabile (o il più vicino se nessuno
     * lo è). Fuori da [minX, maxX] × [minY, maxY] (sponde, buche) tutto conta come panno.
     * [openRadius] toglie le parti più sottili di così (in pixel): circa un terzo del raggio di una biglia.
     */
    fun detect(
        px: IntArray, w: Int, h: Int, tapX: Double, tapY: Double, searchR: Double, felt: Felt,
        minX: Double = 0.0, minY: Double = 0.0, maxX: Double = w.toDouble(), maxY: Double = h.toDouble(),
        openRadius: Int = 2,
    ): Ball? {
        val candidates = detectCandidates(px, w, h, tapX, tapY, searchR, felt, minX, minY, maxX, maxY, openRadius, 8, null)
        return candidates.firstOrNull { it.isReliable } ?: candidates.firstOrNull()
    }

    /** Scansione unica della scena: separa i massimi locali anche quando due dischi si toccano. */
    fun detectAll(px: IntArray, w: Int, h: Int, felt: Felt, expectedRadius: Double): List<Ball> {
        if (!expectedRadius.isFinite() || expectedRadius < 2.0) return emptyList()
        return detectCandidates(px, w, h, w / 2.0, h / 2.0, hypot(w.toDouble(), h.toDouble()), felt,
            0.0, 0.0, w.toDouble(), h.toDouble(), max(1, (expectedRadius * 0.24).roundToInt()), 96, expectedRadius)
            .filter { it.isReliable && it.radius in expectedRadius * 0.65..expectedRadius * 1.4 }
            .sortedByDescending { it.fraction - it.residual }
            .fold(mutableListOf<Ball>()) { accepted, b ->
                if (accepted.size < 16 && accepted.none { hypot(it.x - b.x, it.y - b.y) < min(it.radius, b.radius) * 1.3 }) accepted.add(b)
                accepted
            }
    }

    private fun detectCandidates(
        px: IntArray, w: Int, h: Int, tapX: Double, tapY: Double, searchR: Double, felt: Felt,
        minX: Double, minY: Double, maxX: Double, maxY: Double, openRadius: Int,
        limit: Int, expectedRadius: Double?,
    ): List<Ball> {
        if (w < 3 || h < 3 || w.toLong() * h > px.size) return emptyList()
        val n = w * h
        val hue = FloatArray(n)
        val sat = FloatArray(n)
        val value = FloatArray(n)
        val tmp = FloatArray(3)
        for (i in 0 until n) {
            hsv(px[i], tmp)
            hue[i] = tmp[0]
            sat[i] = tmp[1]
            value[i] = tmp[2]
        }

        // Riferimento locale del panno: saturazione e luminosità tipiche dei pixel con la sua tinta.
        val sList = FloatArray(n)
        val vList = FloatArray(n)
        var m = 0
        for (i in 0 until n) {
            if (hueDistance(hue[i], felt.hue) <= felt.tolerance) {
                sList[m] = sat[i]
                vList[m] = value[i]
                m++
            }
        }
        if (m < 50) return emptyList()
        val sMed = median(sList, m)
        val vMed = median(vList, m)
        val tS = max(0.25f, 3f * mad(sList, m, sMed))
        val tV = max(0.2f, 3f * mad(vList, m, vMed))

        // Bianco sottile (linee e cerchio della mira): non è una biglia.
        val white = BooleanArray(n) { sat[it] < 0.25f && value[it] > 0.75f }
        val dWhite = chamfer(white, w, h)
        val notWhiteCore = BooleanArray(n) { dWhite[it] <= 1f }
        val dCore = chamfer(notWhiteCore, w, h)

        val mask = BooleanArray(n)
        for (i in 0 until n) {
            val felty = hueDistance(hue[i], felt.hue) <= felt.tolerance && sat[i] >= sMed - tS && value[i] <= vMed + tV
            val thinWhite = white[i] && dCore[i] > 1.01f
            mask[i] = !felty && !thinWhite
        }
        val raw = mask.copyOf()
        fillHoles(mask, w, h)

        // Fuori dall'area di gioco tutto conta come panno.
        for (y in 0 until h) for (x in 0 until w) {
            if (x < minX || x >= maxX || y < minY || y >= maxY) {
                mask[y * w + x] = false
                raw[y * w + x] = false
            }
        }

        // Apertura: toglie le parti sottili rimaste (resti di linee, ombre strette).
        if (openRadius > 0) {
            val d1 = chamfer(mask, w, h)
            val notCore = BooleanArray(n) { d1[it] <= openRadius }
            val d2 = chamfer(notCore, w, h)
            for (i in 0 until n) if (mask[i] && d2[i] > openRadius + 0.01f) mask[i] = false
        }
        val dt = chamfer(mask, w, h)

        val r2 = searchR * searchR
        var peak = 0f
        for (y in 0 until h) for (x in 0 until w) {
            val dx = x - tapX
            val dy = y - tapY
            if (dx * dx + dy * dy > r2) continue
            val v = dt[y * w + x]
            if (v > peak) peak = v
        }
        if (peak < 2f) return emptyList()

        // Massimi locali della distanza (≥ metà del picco): ognuno è il centro approssimato di una biglia.
        val candidates = ArrayList<DoubleArray>()
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val dx = x - tapX
            val dy = y - tapY
            val d2 = dx * dx + dy * dy
            if (d2 > r2) continue
            val v = dt[y * w + x]
            if (expectedRadius == null && v < 0.5f * peak) continue
            if (expectedRadius != null && (v < expectedRadius * 0.55 || v > expectedRadius * 1.4)) continue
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
        if (candidates.isEmpty()) return emptyList()
        if (expectedRadius == null) candidates.sortBy { it[3] }
        else candidates.sortBy { abs(it[2] - expectedRadius) }

        return candidates.take(limit).map { c ->
            refine(mask, raw, w, h, c[0].toInt(), c[1].toInt(), c[2].toFloat())
        }
    }

    /** Riempie i buchi chiusi della maschera (zone di panno circondate da "biglia"). */
    private fun fillHoles(mask: BooleanArray, w: Int, h: Int) {
        val outside = BooleanArray(w * h)
        val queue = IntArray(w * h)
        var head = 0
        var tail = 0
        fun push(i: Int) {
            if (!mask[i] && !outside[i]) {
                outside[i] = true
                queue[tail++] = i
            }
        }
        for (x in 0 until w) { push(x); push((h - 1) * w + x) }
        for (y in 0 until h) { push(y * w); push(y * w + w - 1) }
        while (head < tail) {
            val i = queue[head++]
            val x = i % w
            val y = i / w
            if (x > 0) push(i - 1)
            if (x < w - 1) push(i + 1)
            if (y > 0) push(i - w)
            if (y < h - 1) push(i + w)
        }
        for (i in 0 until w * h) if (!outside[i]) mask[i] = true
    }

    /** Rifinisce il centro lanciando raggi fino al bordo e adattando un cerchio ai minimi quadrati. */
    private fun refine(mask: BooleanArray, raw: BooleanArray, w: Int, h: Int, cx: Int, cy: Int, cv: Float): Ball {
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
        val medRays = (sortedLen[RAYS / 2 - 1] + sortedLen[RAYS / 2]) / 2.0
        val mean = len.average()
        var variance = 0.0
        for (l in len) variance += (l - mean) * (l - mean)
        val cvRays = if (mean > 0) sqrt(variance / RAYS) / mean else 1.0

        // Cerchio ai minimi quadrati sui raggi coerenti (scarta quelli che finiscono in un'altra biglia).
        var sxx = 0.0; var sxy = 0.0; var sx = 0.0; var syy = 0.0; var sy = 0.0; var nn = 0.0
        var bx = 0.0; var by = 0.0; var bz = 0.0
        var kept = 0
        for (k in 0 until RAYS) {
            if (len[k] < 0.7 * medRays || len[k] > 1.2 * medRays) continue
            kept++
            val x = ex[k]
            val y = ey[k]
            val z = x * x + y * y
            sxx += 4 * x * x; sxy += 4 * x * y; sx += 2 * x
            syy += 4 * y * y; sy += 2 * y; nn += 1.0
            bx += 2 * x * z; by += 2 * y * z; bz += z
        }
        var fx = cx.toDouble()
        var fy = cy.toDouble()
        var radius = medRays
        var residual = 1.0
        if (kept >= 8) {
            // Sistema normale 3x3: [sxx sxy sx; sxy syy sy; sx sy nn] · [a b c] = [bx by bz]
            val det = sxx * (syy * nn - sy * sy) - sxy * (sxy * nn - sy * sx) + sx * (sxy * sy - syy * sx)
            if (abs(det) > 1e-9) {
                val a = (bx * (syy * nn - sy * sy) - sxy * (by * nn - sy * bz) + sx * (by * sy - syy * bz)) / det
                val b = (sxx * (by * nn - sy * bz) - bx * (sxy * nn - sy * sx) + sx * (sxy * bz - by * sx)) / det
                val c = (sxx * (syy * bz - by * sy) - sxy * (sxy * bz - by * sx) + bx * (sxy * sy - syy * sx)) / det
                val r = sqrt(max(0.0, c + a * a + b * b))
                if (hypot(a - cx, b - cy) < 0.6 * medRays && r > 0) {
                    fx = a
                    fy = b
                    radius = r
                    var s2 = 0.0
                    var cnt = 0
                    for (k in 0 until RAYS) {
                        if (len[k] < 0.7 * medRays || len[k] > 1.2 * medRays) continue
                        val d = hypot(ex[k] - fx, ey[k] - fy) - radius
                        s2 += d * d
                        cnt++
                    }
                    residual = sqrt(s2 / cnt) / radius
                }
            }
        }

        // Interno pieno? Il cerchio guida del gioco è vuoto dentro, una biglia no.
        var inside = 0
        var solid = 0
        val ri = 0.6 * radius
        val y0 = max(0, (fy - ri).toInt())
        val y1 = min(h - 1, (fy + ri).toInt() + 1)
        val x0 = max(0, (fx - ri).toInt())
        val x1 = min(w - 1, (fx + ri).toInt() + 1)
        for (y in y0..y1) for (x in x0..x1) {
            if (hypot(x - fx, y - fy) > ri) continue
            inside++
            if (raw[y * w + x]) solid++
        }
        val fill = if (inside > 0) solid.toDouble() / inside else 0.0

        return Ball(fx, fy, radius, cvRays, kept.toDouble() / RAYS, residual, fill)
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
