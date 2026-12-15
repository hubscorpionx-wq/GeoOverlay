package com.geooverlay.app.vision

import com.geooverlay.app.geometry.Vec2
import kotlin.math.*

/** Classificazione cromatica prudente: il tipo UNKNOWN non viene forzato. */
enum class BallKind(val label: String) { CUE("Bianca"), BLACK("Nera"), SOLID("Intera"), STRIPE("Striscia"), UNKNOWN("Incerta") }
data class ObservedBall(val center: Vec2, val radius: Double, val kind: BallKind)

object BallClassification {
    fun classify(px: IntArray, w: Int, h: Int, ball: BallDetector.Ball): BallKind {
        if (w <= 0 || h <= 0 || w.toLong() * h > px.size || ball.radius < 2) return BallKind.UNKNOWN
        var white = 0; var dark = 0; var color = 0; var total = 0
        val hsv = FloatArray(3)
        // Esclude numero centrale, riflesso e bordo misto al panno.
        for (y in max(0, floor(ball.y-ball.radius).toInt())..min(h-1, ceil(ball.y+ball.radius).toInt())) {
            for (x in max(0, floor(ball.x-ball.radius).toInt())..min(w-1, ceil(ball.x+ball.radius).toInt())) {
                val d = hypot(x-ball.x,y-ball.y)/ball.radius
                if (d !in 0.48..0.83) continue
                BallDetector.hsv(px[y*w+x], hsv); total++
                when {
                    hsv[2] < 0.26f -> dark++
                    hsv[1] < 0.28f && hsv[2] > 0.64f -> white++
                    hsv[1] > 0.35f && hsv[2] > 0.28f -> color++
                }
            }
        }
        if (total < 12) return BallKind.UNKNOWN
        val a = white.toDouble()/total; val b = dark.toDouble()/total; val c = color.toDouble()/total
        return when {
            a >= 0.75 && c < 0.12 -> BallKind.CUE
            b >= 0.65 && c < 0.20 -> BallKind.BLACK
            a in 0.24..0.74 && c >= 0.20 -> BallKind.STRIPE
            c >= 0.60 && a < 0.20 -> BallKind.SOLID
            else -> BallKind.UNKNOWN
        }
    }
}
