package com.geooverlay.app.vision

import kotlin.math.abs
import kotlin.math.max

/**
 * Riconosce il piano di gioco del tavolo (il panno all'interno delle sponde) in un'immagine dello schermo.
 *
 * Metodo principale ("ombra della sponda"): dal centro verso l'esterno il panno si scurisce
 * gradualmente fino all'ombra ai piedi della sponda, poi la luminosità risale di colpo sul naso
 * della sponda. Il bordo è l'ultima riga scura prima del salto. Si raccolgono tutti i salti di
 * questo tipo e si tiene il più esterno, fermandosi quando si esce dal tavolo (legno, rotaie scure,
 * interfaccia del gioco). Stecca e linee di mira non vengono scambiate per sponde perché davanti
 * a loro il panno non è in ombra.
 *
 * Riserva: se su un lato l'ombra non si trova, si usa il bordo del panno trovato per tinta.
 */
object TableDetector {

    data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int)

    fun detect(px: IntArray, w: Int, h: Int, centerX: Int, centerY: Int): Box? {
        if (w < 40 || h < 40) return null
        val outer = detectByHue(px, w, h, centerX, centerY)
        val inner = detectByShadow(px, w, h, centerX, centerY)
        val left = inner[0] ?: outer?.left ?: return null
        val top = inner[1] ?: outer?.top ?: return null
        val right = inner[2]?.plus(1) ?: outer?.right ?: return null
        val bottom = inner[3]?.plus(1) ?: outer?.bottom ?: return null
        if (right - left < w / 5 || bottom - top < h / 5) return outer
        return Box(left, top, right, bottom)
    }

    // ---------------------------------------------------------------- metodo dell'ombra

    /** Restituisce [left, top, right, bottom] (inclusivi); null sui lati dove l'ombra non si trova. */
    private fun detectByShadow(px: IntArray, w: Int, h: Int, centerX: Int, centerY: Int): Array<Int?> {
        val bandW = w / 6
        val bandH = h / 6
        val cx = centerX.coerceIn(bandW, w - bandW - 1)
        val cy = centerY.coerceIn(bandH, h - bandH - 1)
        val felt = feltAround(px, w, cx, cy, bandW, bandH) ?: return arrayOfNulls(4)
        val tol = felt.tolerance + 6f
        val tmp = FloatArray(3)
        val buf = FloatArray(max(w, h))

        // Luminosità mediana e quota di panno di una riga (o colonna) nella fascia centrale.
        val rowV = HashMap<Int, Float>()
        val colV = HashMap<Int, Float>()
        val rowF = HashMap<Int, Float>()
        val colF = HashMap<Int, Float>()
        fun measure(isRow: Boolean, k: Int) {
            var n = 0
            var f = 0
            if (isRow) {
                var x = cx - bandW
                while (x < cx + bandW) {
                    BallDetector.hsv(px[k * w + x], tmp)
                    buf[n++] = tmp[2]
                    if (BallDetector.hueDistance(tmp[0], felt.hue) <= tol && tmp[1] >= 0.3f) f++
                    x += 2
                }
            } else {
                var y = cy - bandH
                while (y < cy + bandH) {
                    BallDetector.hsv(px[y * w + k], tmp)
                    buf[n++] = tmp[2]
                    if (BallDetector.hueDistance(tmp[0], felt.hue) <= tol && tmp[1] >= 0.3f) f++
                    y += 2
                }
            }
            buf.sort(0, n)
            val med = buf[n / 2]
            if (isRow) { rowV[k] = med; rowF[k] = f.toFloat() / n } else { colV[k] = med; colF[k] = f.toFloat() / n }
        }
        fun v(isRow: Boolean, k: Int): Float {
            val map = if (isRow) rowV else colV
            return map[k] ?: run { measure(isRow, k); map[k]!! }
        }
        fun feltFraction(isRow: Boolean, k: Int): Float {
            val map = if (isRow) rowF else colF
            return map[k] ?: run { measure(isRow, k); map[k]!! }
        }

        fun scan(isRow: Boolean, start: Int, step: Int, limit: Int): Int? {
            val bed = v(isRow, start)
            var best: Int? = null
            var off = 0
            var i = start
            fun ok(k: Int) = k in 0..limit
            while (ok(i + 2 * step)) {
                val cur = v(isRow, i)
                // Fuori dal tavolo: niente panno o tutto molto scuro per qualche riga di fila.
                if (feltFraction(isRow, i) < 0.2f || cur < 0.2f) off++ else off = 0
                if (off >= 6) break
                if (v(isRow, i + 2 * step) - cur >= 0.15f && cur <= bed - 0.12f) {
                    var sumBehind = 0f
                    var nb = 0
                    for (k in 4..10) if (ok(i - k * step)) { sumBehind += v(isRow, i - k * step); nb++ }
                    var minAhead = Float.MAX_VALUE
                    for (k in 2..5) if (ok(i + k * step)) minAhead = minOf(minAhead, v(isRow, i + k * step))
                    val gradual = nb > 0 && sumBehind / nb <= bed - 0.08f
                    if (gradual && minAhead != Float.MAX_VALUE && minAhead - cur >= 0.1f) {
                        val j = i + step
                        best = if (v(isRow, j) <= cur + 0.05f) j else i
                    }
                }
                i += step
            }
            return best
        }

        return arrayOf(
            scan(false, cx, -1, w - 1),
            scan(true, cy, -1, h - 1),
            scan(false, cx, 1, w - 1),
            scan(true, cy, 1, h - 1),
        )
    }

    private fun feltAround(px: IntArray, w: Int, cx: Int, cy: Int, bandW: Int, bandH: Int): BallDetector.Felt? {
        val samples = IntArray(((2 * bandW) / 4 + 1) * ((2 * bandH) / 4 + 1))
        var n = 0
        var y = cy - bandH
        while (y < cy + bandH) {
            var x = cx - bandW
            while (x < cx + bandW) {
                samples[n++] = px[y * w + x]
                x += 4
            }
            y += 4
        }
        return BallDetector.estimateFelt(samples, n)
    }

    // ---------------------------------------------------------------- riserva: panno per tinta

    /**
     * Si allarga dal centro finché almeno metà della fascia centrale ha la tinta del panno,
     * saltando ostacoli sottili (stecca, linee di mira).
     */
    private fun detectByHue(px: IntArray, w: Int, h: Int, centerX: Int, centerY: Int): Box? {
        val bandW = w / 8
        val bandH = h / 8
        val cx = centerX.coerceIn(bandW, w - bandW - 1)
        val cy = centerY.coerceIn(bandH, h - bandH - 1)
        val felt = feltAround(px, w, cx, cy, bandW, bandH) ?: return null
        val tol = felt.tolerance + 6f
        val tmp = FloatArray(3)
        fun isFelt(c: Int): Boolean {
            BallDetector.hsv(c, tmp)
            return BallDetector.hueDistance(tmp[0], felt.hue) <= tol && tmp[1] >= 0.30f && tmp[2] >= 0.20f
        }

        fun rowFraction(row: Int): Float {
            var f = 0
            var t = 0
            var x = cx - bandW
            while (x < cx + bandW) {
                if (isFelt(px[row * w + x])) f++
                t++
                x += 2
            }
            return f.toFloat() / t
        }

        fun colFraction(col: Int): Float {
            var f = 0
            var t = 0
            var yy = cy - bandH
            while (yy < cy + bandH) {
                if (isFelt(px[yy * w + col])) f++
                t++
                yy += 2
            }
            return f.toFloat() / t
        }

        if (rowFraction(cy) < 0.5f || colFraction(cx) < 0.5f) return null
        fun expand(start: Int, step: Int, limit: Int, gap: Int, fraction: (Int) -> Float): Int {
            var best = start
            var misses = 0
            var i = start + step
            while (i in 0..limit) {
                if (fraction(i) >= 0.5f) {
                    best = i
                    misses = 0
                } else if (++misses > gap) {
                    break
                }
                i += step
            }
            return best
        }
        val gapRows = max(6, h / 20)
        val gapCols = max(6, w / 20)
        val top = expand(cy, -1, h - 1, gapRows, ::rowFraction)
        val bottom = expand(cy, 1, h - 1, gapRows, ::rowFraction)
        val left = expand(cx, -1, w - 1, gapCols, ::colFraction)
        val right = expand(cx, 1, w - 1, gapCols, ::colFraction)

        if (right - left < w / 5 || bottom - top < h / 5) return null
        // Un "tavolo" grande quanto tutto lo schermo vuol dire che non c'è un tavolo riconoscibile.
        if (left == 0 && top == 0 && right == w - 1 && bottom == h - 1) return null
        return Box(left, top, right + 1, bottom + 1)
    }

    @Suppress("unused")
    private fun near(a: Int, b: Int, d: Int) = abs(a - b) <= d
}
