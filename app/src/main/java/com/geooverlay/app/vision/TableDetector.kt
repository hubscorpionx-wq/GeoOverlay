package com.geooverlay.app.vision

/**
 * Riconosce il piano di gioco del tavolo (il panno all'interno delle sponde) in un'immagine dello schermo.
 *
 * Partendo dal centro indicato, si allarga riga per riga e colonna per colonna finché almeno metà
 * dei pixel della fascia centrale ha la tinta del panno. Le sponde, il legno e le buche hanno tinte
 * o luminosità diverse, quindi il rettangolo si ferma sul bordo interno delle sponde.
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
        var top = cy
        while (top > 0 && rowFraction(top - 1) >= 0.5f) top--
        var bottom = cy
        while (bottom < h - 1 && rowFraction(bottom + 1) >= 0.5f) bottom++
        var left = cx
        while (left > 0 && colFraction(left - 1) >= 0.5f) left--
        var right = cx
        while (right < w - 1 && colFraction(right + 1) >= 0.5f) right++

        if (right - left < w / 5 || bottom - top < h / 5) return null
        // Un "tavolo" grande quanto tutto lo schermo vuol dire che non c'è un tavolo riconoscibile.
        if (left == 0 && top == 0 && right == w - 1 && bottom == h - 1) return null
        return Box(left, top, right + 1, bottom + 1)
    }
}
