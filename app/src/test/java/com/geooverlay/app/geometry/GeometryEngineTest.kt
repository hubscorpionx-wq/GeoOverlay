package com.geooverlay.app.geometry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeometryEngineTest {
    private val b = Bounds(0.0, 0.0, 200.0, 100.0)
    private val eps = 1e-6

    @Test
    fun perimeterRoundTrip() {
        for (i in 0 until 600) {
            val t = i / 600.0
            val p = GeometryEngine.pointOnPerimeter(b, t)
            val back = GeometryEngine.perimeterParamOf(b, p)
            val d = minOf(kotlin.math.abs(back - t), 1 - kotlin.math.abs(back - t))
            assertTrue("t=$t back=$back", d < 1e-9)
        }
    }

    @Test
    fun perimeterCorners() {
        assertEquals(Vec2(0.0, 0.0), GeometryEngine.pointOnPerimeter(b, 0.0))
        assertEquals(Vec2(200.0, 0.0), GeometryEngine.pointOnPerimeter(b, 200.0 / 600.0))
        assertEquals(Vec2(200.0, 100.0), GeometryEngine.pointOnPerimeter(b, 300.0 / 600.0))
        assertEquals(Vec2(0.0, 100.0), GeometryEngine.pointOnPerimeter(b, 500.0 / 600.0))
    }

    @Test
    fun rayHitsRightWall() {
        val hit = GeometryEngine.castRay(b, Vec2(100.0, 50.0), Vec2(1.0, 0.0))
        assertNotNull(hit)
        assertEquals(200.0, hit!!.point.x, eps)
        assertEquals(50.0, hit.point.y, eps)
        assertEquals(setOf(Side.RIGHT), hit.sides)
    }

    @Test
    fun rayIntoCornerReflectsBothAxes() {
        val hit = GeometryEngine.castRay(b, Vec2(100.0, 50.0), Vec2(2.0, 1.0))!!
        assertTrue(hit.isCorner)
        val r = GeometryEngine.reflect(Vec2(2.0, 1.0), hit.sides)
        assertEquals(Vec2(-2.0, -1.0), r)
    }

    @Test
    fun traceProducesBouncesPlusOneSegments() {
        val path = GeometryEngine.trace(b, Vec2(50.0, 50.0), Vec2(1.0, 0.7), 4)
        assertEquals(5, path.segments.size)
        // Segmenti consecutivi collegati e tutti i punti dentro l'area.
        for (i in 1 until path.segments.size) {
            assertEquals(path.segments[i - 1].end, path.segments[i].start)
        }
        path.segments.forEach { assertTrue(b.contains(it.end)) }
    }

    @Test
    fun reflectionStartsWithDirectLine() {
        val t = 0.1
        val r = GeometryEngine.compute(b, Vec2(80.0, 60.0), t, 2)
        val sec = GeometryEngine.pointOnPerimeter(b, t)
        val first = r.reflection.segments.first()
        assertEquals(sec.x, first.end.x, 1e-6)
        assertEquals(sec.y, first.end.y, 1e-6)
    }

    @Test
    fun sixPocketLinesToCornersAndLongSideMiddles() {
        val main = Vec2(80.0, 60.0)
        val r = GeometryEngine.compute(b, main, 0.1, 0)
        assertEquals(6, r.pocketLines.size)
        val ends = r.pocketLines.map { it.end }
        val k = GeometryEngine.CORNER_POCKET_FRACTION * 100.0
        val expected = listOf(Vec2(k, k), Vec2(100.0, 0.0), Vec2(200.0 - k, k), Vec2(200.0 - k, 100.0 - k), Vec2(100.0, 100.0), Vec2(k, 100.0 - k))
        for (e in expected) assertTrue("manca $e", ends.any { it.distanceTo(e) < 1e-6 })
        r.pocketLines.forEach { assertEquals(main, it.start) }
    }

    @Test
    fun snapToCornerWorksAcrossZero() {
        val t = 1.0 - 2.0 / 600.0 // 2px prima dell'angolo in alto a sinistra
        assertEquals(0.0, GeometryEngine.snapToCorner(b, t, 4.0), eps)
    }

    @Test
    fun pocketsAreInsetInsideTheArea() {
        val p = GeometryEngine.pockets(b, 10.0)
        val k = 10.0 + GeometryEngine.CORNER_POCKET_FRACTION * 100.0
        assertEquals(k, p[0].x, 1e-9)
        assertEquals(k, p[0].y, 1e-9)
        assertEquals(Vec2(100.0, 10.0), p[1])
        assertEquals(200.0 - k, p[3].x, 1e-9)
        assertEquals(100.0 - k, p[3].y, 1e-9)
    }
}
