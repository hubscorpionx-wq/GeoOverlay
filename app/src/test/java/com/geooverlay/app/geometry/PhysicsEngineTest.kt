package com.geooverlay.app.geometry

import org.junit.Assert.*
import org.junit.Test

class PhysicsEngineTest {
    @Test fun straightCollisionTransfersMostForwardVelocity() {
        val cue = PhysicsEngine.BallState(Vec2(0.0, 0.0), Vec2(10.0, 0.0), 5.0)
        val target = PhysicsEngine.BallState(Vec2(10.0, 0.0), Vec2.ZERO, 5.0)
        val result = PhysicsEngine.collide(cue, target)
        assertTrue(result.objectAfter.velocity.x > 8.0)
        assertTrue(kotlin.math.abs(result.cueAfter.velocity.x) < 1.0)
    }

    @Test fun cushionReversesVelocityAndStaysInsideBounds() {
        val bounds = Bounds(0.0, 0.0, 100.0, 60.0)
        val ball = PhysicsEngine.BallState(Vec2(80.0, 30.0), Vec2(20.0, 0.0), 4.0)
        val result = PhysicsEngine.trace(bounds, ball, maxSteps = 20, dt = 0.1, friction = 1.0)
        assertTrue(result.path.hits.isNotEmpty())
        assertTrue(result.finalVelocity.x < 0.0)
        result.path.segments.forEach { segment ->
            assertTrue(bounds.contains(segment.end))
        }
    }

    @Test fun impactReturnsWhiteBallAndObjectBallTrajectories() {
        val bounds = Bounds(0.0, 0.0, 400.0, 200.0)
        val cue = PhysicsEngine.BallState(Vec2(100.0, 100.0), Vec2(12.0, 0.0), 5.0)
        val target = PhysicsEngine.BallState(Vec2(112.0, 100.0), Vec2.ZERO, 5.0)
        val simulation = PhysicsEngine.simulateImpact(bounds, cue, target, pockets = emptyList())
        assertNotNull(simulation.cueBallPath)
        assertNotNull(simulation.objectBallPath)
        assertTrue(simulation.objectBallPath.path.segments.sumOf { it.length } > simulation.cueBallPath.path.segments.sumOf { it.length })
    }

    @Test fun pocketDetectionUsesConfiguredRadius() {
        val pockets = listOf(Vec2(0.0, 0.0))
        assertTrue(PhysicsEngine.isPocketed(Vec2(2.0, 1.0), pockets, 3.0))
        assertFalse(PhysicsEngine.isPocketed(Vec2(10.0, 10.0), pockets, 3.0))
    }
    @Test fun fastMotionDoesNotSkipPocketAndStops() {
        val bounds = Bounds(0.0, 0.0, 100.0, 60.0)
        val ball = PhysicsEngine.BallState(Vec2(10.0, 30.0), Vec2(200.0, 0.0), 2.0)
        val result = PhysicsEngine.trace(bounds, ball, maxSteps = 1, dt = 0.4,
            pockets = listOf(Vec2(50.0, 30.0)), pocketRadius = 3.0)
        assertTrue(result.pocketed)
        assertEquals(Vec2.ZERO, result.finalVelocity)
        assertEquals(47.0, result.path.segments.last().end.x, 1e-6)
    }

    @Test fun startIsClampedInsideRadius() {
        val result = PhysicsEngine.trace(Bounds(0.0, 0.0, 100.0, 60.0),
            PhysicsEngine.BallState(Vec2(-10.0, 30.0), Vec2(10.0, 0.0), 5.0), maxSteps = 2)
        assertEquals(5.0, result.path.segments.first().start.x, 1e-6)
    }

    @Test fun spinProducesCurvedSegments() {
        val result = PhysicsEngine.trace(Bounds(0.0, 0.0, 100.0, 60.0),
            PhysicsEngine.BallState(Vec2(20.0, 30.0), Vec2(10.0, 0.0), 2.0, 0.8), maxSteps = 40)
        assertTrue(result.path.segments.size > 1)
        assertTrue(result.path.segments.last().end.y > 30.0)
    }
}
