package com.geooverlay.app.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class TableDetectorTest {
    private val wood = 0xFF8A2020.toInt()
    private val felt = 0xFF3C9BBB.toInt()

    @Test
    fun findsFeltInsideRails() {
        val w = 300
        val h = 160
        val px = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            if (x in 30 until 270 && y in 20 until 140) felt else wood
        }
        for (y in 60 until 72) for (x in 100 until 112) px[y * w + x] = 0xFFE0B020.toInt()
        val box = TableDetector.detect(px, w, h, 150, 80)
        assertNotNull(box)
        assertEquals(30.0, box!!.left.toDouble(), 1.0)
        assertEquals(20.0, box.top.toDouble(), 1.0)
        assertEquals(270.0, box.right.toDouble(), 1.0)
        assertEquals(140.0, box.bottom.toDouble(), 1.0)
    }

    @Test
    fun cueStickAcrossTableIsIgnored() {
        val w = 300
        val h = 160
        val px = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            if (x in 30 until 270 && y in 20 until 140) felt else wood
        }
        // Stecca: fascia scura spessa 4 px che attraversa tutto il tavolo sotto il centro.
        for (y in 100 until 104) for (x in 30 until 270) px[y * w + x] = 0xFF402010.toInt()
        val box = TableDetector.detect(px, w, h, 150, 80)
        assertNotNull(box)
        assertEquals(140.0, box!!.bottom.toDouble(), 1.0)
        assertEquals(20.0, box.top.toDouble(), 1.0)
    }

    @Test
    fun cushionShadowGivesInnerEdge() {
        // Legno, sponde chiare e piano che si scurisce gradualmente verso le sponde.
        val w = 300
        val h = 160
        val l = 30
        val t = 24
        val r = 270
        val b = 136
        val px = IntArray(w * h) { 0xFF5A1E19.toInt() }
        for (y in t - 10 until b + 10) for (x in l - 10 until r + 10) px[y * w + x] = 0xFF5ABEE1.toInt()
        for (y in t until b) for (x in l until r) {
            val d = minOf(x - l, r - 1 - x, y - t, b - 1 - y)
            val k = 0.55 + 0.45 * minOf(1.0, d / 12.0)
            val rr = (60 * k).toInt()
            val gg = (155 * k).toInt()
            val bb = (187 * k).toInt()
            px[y * w + x] = (0xFF shl 24) or (rr shl 16) or (gg shl 8) or bb
        }
        val box = TableDetector.detect(px, w, h, 150, 80)
        assertNotNull(box)
        assertEquals(30.0, box!!.left.toDouble(), 1.0)
        assertEquals(24.0, box.top.toDouble(), 1.0)
        assertEquals(270.0, box.right.toDouble(), 1.0)
        assertEquals(136.0, box.bottom.toDouble(), 1.0)
    }

    @Test
    fun noTableNoBox() {
        val px = IntArray(200 * 120) { wood }
        assertNull(TableDetector.detect(px, 200, 120, 100, 60))
    }
}
