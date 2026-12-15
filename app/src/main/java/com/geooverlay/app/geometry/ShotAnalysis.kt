package com.geooverlay.app.geometry

import com.geooverlay.app.vision.BallKind
import com.geooverlay.app.vision.ObservedBall
import kotlin.math.*

/** Stima geometrica dei tiri diretti; non misura forza, rotazione o movimento reali. */
object ShotAnalysis {
    data class Shot(val cue: ObservedBall, val target: ObservedBall, val pocket: Vec2, val ghost: Vec2, val score: Double)
    fun best(bounds: Bounds, balls: List<ObservedBall>, pockets: List<Vec2>, group: BallKind?): Shot? {
        val cue = balls.filter { it.kind == BallKind.CUE }.singleOrNull() ?: return null
        if (cue.radius <= 0 || !bounds.contains(cue.center)) return null
        val shots = ArrayList<Shot>()
        for (target in balls) {
            if (target === cue || target.radius <= 0 || !bounds.contains(target.center)) continue
            if (group != null && target.kind != group) continue
            if (group == null && target.kind !in listOf(BallKind.SOLID, BallKind.STRIPE)) continue
            for (pocket in pockets) {
                val out = (pocket-target.center).normalized(); if (out.isZero()) continue
                val ghost = target.center - out*(cue.radius+target.radius)
                val inner = Bounds(bounds.left+cue.radius,bounds.top+cue.radius,bounds.right-cue.radius,bounds.bottom-cue.radius)
                if (!inner.contains(ghost)) continue
                val incoming = (ghost-cue.center).normalized(); val alignment = incoming.dot(out)
                if (alignment < 0.25 || cue.center.distanceTo(ghost) < cue.radius*0.3) continue
                val others = balls.filter { it !== cue && it !== target }
                if (others.any { blocked(cue.center,ghost,cue.radius,it) || blocked(target.center,pocket,target.radius,it) }) continue
                val distance = cue.center.distanceTo(ghost)+target.center.distanceTo(pocket)
                val score = alignment*alignment/(1.0+distance/max(bounds.width,bounds.height))
                shots += Shot(cue,target,pocket,ghost,score)
            }
        }
        return shots.maxByOrNull { it.score }
    }
    private fun blocked(a: Vec2,b: Vec2,r: Double,o: ObservedBall): Boolean {
        val d=b-a; val n=d.dot(d); if(n<1e-9) return o.center.distanceTo(a)<r+o.radius
        val t=((o.center-a).dot(d)/n).coerceIn(0.0,1.0)
        return o.center.distanceTo(a+d*t)<(r+o.radius)*1.03
    }
    fun simulate(bounds: Bounds, shot: Shot, strength: Double, restitution: Double, spin: Double,
                 cushion: Double, pockets: List<Vec2>): PhysicsEngine.ImpactSimulation {
        val velocity=(shot.ghost-shot.cue.center).normalized()*(max(bounds.width,bounds.height)*(0.45+strength.coerceIn(0.0,1.0)*1.55))
        return PhysicsEngine.simulateImpact(bounds, PhysicsEngine.BallState(shot.ghost,velocity,shot.cue.radius,spin),
            PhysicsEngine.BallState(shot.target.center,Vec2.ZERO,shot.target.radius), restitution=restitution,
            spinTransfer=0.25,cushionRestitution=cushion,pockets=pockets,pocketRadius=shot.cue.radius*2.2)
    }
}
