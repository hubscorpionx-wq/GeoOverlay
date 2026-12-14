package com.geooverlay.app.vision

import kotlin.math.abs
import kotlin.math.max

/**
 * Riconosce il piano di gioco del tavolo (il panno all'interno delle sponde) in un'immagine dello schermo.
 *
 * Partendo dal centro indicato, si allarga riga per riga e colonna per colonna finché almeno metà
 * dei pixel della fascia centrale ha la tinta del panno. Le sponde, il legno e le buche hanno tinte
 * o luminosità diverse, quindi il rettangolo si ferma sul bordo interno delle sponde.
 * Righe o colonne interrotte da oggetti sottili (stecca, linee di mira) vengono saltate.
 * Infine il bordo viene spostato sul "naso" delle sponde: il salto netto tra il riflesso chiaro
 * della sponda e la sua ombra scura sul panno.
 */
object TableDetector {

    data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int)

    fun detect(px: IntArray, w: Int, h: Int, centerX: Int, centerY: Int): Box? {
        if (w < 40 || h < 40) return null
        val cx = centerX.coerceIn(w / 8, w - w / 8 - 1)
        val cy = centerY.coerceIn(h / 8, h - h / 8 - 1)

        // Tinta del panno dalla zona centrale.
        val bandW = w / 8
        val bandH = h / 8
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
        val felt = BallDetector.estimateFelt(samples, n) ?: return null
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
        // Si allarga finché c'è panno, saltando ostacoli sottili (stecca, linee di mira) fino a "gap" righe/colonne.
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

        // Bordo interno delle sponde: il salto di luminosità più forte nella fascia della sponda.
        val boxW = right - left + 1
        val boxH = bottom - top + 1
        val vTmp = FloatArray(3)
        fun value(c: Int): Float {
            BallDetector.hsv(c, vTmp)
            return vTmp[2]
        }
        val rowBuf = FloatArray(boxW)
        val colBuf = FloatArray(boxH)
        fun rowValue(row: Int): Float {
            var k = 0
            var x = left + boxW / 4
            while (x < right - boxW / 4) {
                rowBuf[k++] = value(px[row * w + x])
                x += 2
            }
            if (k == 0) return 0f
            rowBuf.sort(0, k)
            return rowBuf[k / 2]
        }
        fun colValue(col: Int): Float {
            var k = 0
            var yy = top + boxH / 4
            while (yy < bottom - boxH / 4) {
                colBuf[k++] = value(px[yy * w + col])
                yy += 2
            }
            if (k == 0) return 0f
            colBuf.sort(0, k)
            return colBuf[k / 2]
        }
        fun nose(start: Int, step: Int, count: Int, f: (Int) -> Float): Int {
            var best = 0f
            var pos = start
            var prev = f(start)
            for (k in 1 until count) {
                val c = start + step * k
                val cur = f(c)
                val d = abs(prev - cur)
                if (d > best) {
                    best = d
                    pos = c
                }
                prev = cur
            }
            // Senza un salto netto (nessuna sponda visibile) il bordo resta dov'è.
            return if (best >= 0.15f) pos else start
        }
        val bandRows = max(6, (boxH * 0.09).toInt())
        val bandCols = max(6, (boxW * 0.09).toInt())
        val innerTop = nose(top, 1, bandRows, ::rowValue)
        val innerBottom = nose(bottom, -1, bandRows, ::rowValue)
        val innerLeft = nose(left, 1, bandCols, ::colValue)
        val innerRight = nose(right, -1, bandCols, ::colValue)
        return Box(innerLeft, innerTop, innerRight + 1, innerBottom + 1)
    }
}
