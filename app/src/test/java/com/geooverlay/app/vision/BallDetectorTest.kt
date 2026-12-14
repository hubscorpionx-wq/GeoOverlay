package com.geooverlay.app.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class BallDetectorTest {
    private val feltColor = 0xFF3C9BBB.toInt() // panno azzurro (60, 155, 187)

    /** Scena sintetica: panno con biglie gialle e numero bianco al centro. */
    private fun scene(w: Int, h: Int, balls: List<Triple<Double, Double, Double>>): IntArray {
        val px = IntArray(w * h) { feltColor }
        for ((bx, by, r) in balls) for (y in 0 until h) for (x in 0 until w) {
            val d = hypot(x - bx, y - by)
            if (d <= r) px[y * w + x] = if (d < r * 0.45) 0xFFFFFFFF.toInt() else 0xFFE0B020.toInt()
        }
        return px
    }

    @Test
    fun feltHueIsCyan() {
        val px = scene(80, 60, listOf(Triple(40.0, 30.0, 10.0)))
        val felt = BallDetector.estimateFelt(px, px.size)
        assertNotNull(felt)
        assertEquals(194.0, felt!!.hue.toDouble(), 3.0)
    }

    @Test
    fun findsIsolatedBallCenter() {
        val w = 120
        val h = 100
        val px = scene(w, h, listOf(Triple(60.3, 47.7, 14.0)))
        val felt = BallDetector.estimateFelt(px, px.size)!!
        val b = BallDetector.detect(px, w, h, 66.0, 53.0, 30.0, felt)
        assertNotNull(b)
        assertEquals(60.3, b!!.x, 1.0)
        assertEquals(47.7, b.y, 1.0)
        assertEquals(14.0, b.radius, 1.5)
        assertTrue(b.isReliable)
    }

    @Test
    fun touchingBallsAreNotReliable() {
        val w = 140
        val h = 100
        val px = scene(w, h, listOf(Triple(55.0, 50.0, 14.0), Triple(83.0, 50.0, 14.0), Triple(69.0, 26.0, 14.0)))
        val felt = BallDetector.estimateFelt(px, px.size)!!
        val b = BallDetector.detect(px, w, h, 57.0, 52.0, 30.0, felt)
        assertTrue(b == null || !b.isReliable || hypot(b.x - 55.0, b.y - 50.0) < 2.0)
    }

    @Test
    fun aimedBallNearCushionWithGhostRing() {
        // Biglia contro l'ombra della sponda, attraversata dalla linea di mira, con il cerchio guida attaccato.
        val w = 140
        val h = 90
        val px = IntArray(w * h) { feltColor }
        for (y in 0 until 7) for (x in 0 until w) px[y * w + x] = 0xFF0A2832.toInt()
        for (y in 0 until h) for (x in 0 until w) {
            val d = hypot(x - 60.0, y - 20.0)
            if (d <= 12.0) px[y * w + x] = if (d < 12.0 * 0.45) 0xFFFFFFFF.toInt() else 0xFFE0B020.toInt()
        }
        for (y in 19..21) for (x in 60..110) px[y * w + x] = 0xFFFFFFFF.toInt()
        for (y in 0 until h) for (x in 0 until w) {
            if (kotlin.math.abs(hypot(x - 84.0, y - 20.0) - 12.0) <= 1.0) px[y * w + x] = 0xFFFFFFFF.toInt()
        }
        val felt = BallDetector.estimateFelt(px, px.size)!!
        for ((tx, ty) in listOf(66.0 to 26.0, 75.0 to 22.0, 84.0 to 20.0)) {
            val b = BallDetector.detect(px, w, h, tx, ty, 30.0, felt, openRadius = 4)
            assertNotNull(b)
            assertTrue("non affidabile da ($tx, $ty): $b", b!!.isReliable)
            assertEquals(60.0, b.x, 1.0)
            assertEquals(20.0, b.y, 1.0)
        }
    }

    @Test
    fun emptyFeltFindsNothing() {
        val px = IntArray(60 * 60) { feltColor }
        val felt = BallDetector.Felt(194f, 8f)
        assertTrue(BallDetector.detect(px, 60, 60, 30.0, 30.0, 20.0, felt) == null)
        assertFalse(BallDetector.isFelt(0xFFE0B020.toInt(), felt, FloatArray(3)))
    }
}
