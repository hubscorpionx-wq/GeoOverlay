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
    fun noTableNoBox() {
        val px = IntArray(200 * 120) { wood }
        assertNull(TableDetector.detect(px, 200, 120, 100, 60))
    }
}
