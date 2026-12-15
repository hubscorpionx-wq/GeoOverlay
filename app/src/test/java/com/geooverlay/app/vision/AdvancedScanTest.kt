package com.geooverlay.app.vision

import com.geooverlay.app.geometry.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class AdvancedScanTest {
    @Test fun recognizesFourTypesAndTouchingBalls() {
        val w=420; val h=300; val r=10.0
        val pixels=IntArray(w*h){0xFF3C9BBB.toInt()}
        val centers=listOf(65 to 100,85 to 100,150 to 145,250 to 200)
        for ((i,c) in centers.withIndex()) for(y in c.second-11..c.second+11) for(x in c.first-11..c.first+11) {
            if(hypot((x-c.first).toDouble(),(y-c.second).toDouble())>r) continue
            pixels[y*w+x]=when(i) {
                0 -> 0xFFE0B020.toInt()
                1 -> if(abs(y-c.second)<4) 0xFFDD4020.toInt() else 0xFFF4F4F4.toInt()
                2 -> 0xFFF4F4F4.toInt()
                else -> 0xFF191919.toInt()
            }
        }
        val felt=BallDetector.estimateFelt(pixels,pixels.size)!!
        val found=BallDetector.detectAll(pixels,w,h,felt,r)
        val expected=listOf(BallKind.SOLID,BallKind.STRIPE,BallKind.CUE,BallKind.BLACK)
        for((i,c) in centers.withIndex()) {
            val b=found.minByOrNull { hypot(it.x-c.first,it.y-c.second) }!!
            assertTrue("Missing center $c: $found",hypot(b.x-c.first,b.y-c.second)<2.0)
            assertEquals(expected[i],BallClassification.classify(pixels,w,h,b))
        }
        assertEquals(4,found.size)
    }
    @Test fun choosesGroupAndRejectsObstacle() {
        val bounds=Bounds(0.0,0.0,400.0,200.0)
        val cue=ObservedBall(Vec2(50.0,100.0),5.0,BallKind.CUE)
        val solid=ObservedBall(Vec2(150.0,100.0),5.0,BallKind.SOLID)
        val stripe=ObservedBall(Vec2(150.0,150.0),5.0,BallKind.STRIPE)
        val pocket=Vec2(395.0,100.0)
        val shot=ShotAnalysis.best(bounds,listOf(cue,solid,stripe),listOf(pocket),BallKind.SOLID)!!
        assertEquals(solid,shot.target)
        assertEquals(140.0,shot.ghost.x,1e-6)
        val blocker=ObservedBall(Vec2(100.0,100.0),5.0,BallKind.UNKNOWN)
        assertTrue(ShotAnalysis.best(bounds,listOf(cue,solid,stripe,blocker),listOf(pocket),BallKind.SOLID)==null)
        val sim=ShotAnalysis.simulate(bounds,shot,0.7,0.96,0.0,0.88,listOf(pocket))
        assertTrue(sim.objectBallPath.path.segments.isNotEmpty())
    }
    @Test fun uncertainWithoutUniqueCue() {
        val bounds=Bounds(0.0,0.0,200.0,100.0)
        val balls=listOf(ObservedBall(Vec2(20.0,50.0),5.0,BallKind.CUE),ObservedBall(Vec2(40.0,50.0),5.0,BallKind.CUE),ObservedBall(Vec2(70.0,50.0),5.0,BallKind.SOLID))
        assertTrue(ShotAnalysis.best(bounds,balls,listOf(Vec2(200.0,50.0)),null)==null)
    }
}
