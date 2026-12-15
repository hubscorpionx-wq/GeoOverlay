package com.geooverlay.app.geometry

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Modello 2D semplificato per il biliardo. Le velocità sono espresse in unità arbitrarie;
 * non sostituisce una stima da telecamera della velocità reale della stecca.
 */
object PhysicsEngine {
    data class BallState(val position: Vec2, val velocity: Vec2, val radius: Double, val spin: Double = 0.0)
    data class Collision(val cueAfter: BallState, val objectAfter: BallState, val normal: Vec2)
    data class PhysicsPath(val path: TracePath, val pocketed: Boolean, val finalVelocity: Vec2)
    data class ImpactSimulation(
        val collision: Collision,
        val cueBallPath: PhysicsPath,
        val objectBallPath: PhysicsPath,
    )

    /** Calcola l'urto e propaga entrambe le traiettorie successive, inclusa la bianca. */
    fun simulateImpact(
        bounds: Bounds, cue: BallState, target: BallState,
        restitution: Double = 0.96, spinTransfer: Double = 0.12,
        friction: Double = 0.985, cushionRestitution: Double = 0.88,
        pockets: List<Vec2> = emptyList(), pocketRadius: Double = cue.radius * 2.2,
    ): ImpactSimulation {
        val impact = collide(cue, target, restitution, spinTransfer)
        return ImpactSimulation(
            impact,
            trace(bounds, impact.cueAfter, friction = friction, cushionRestitution = cushionRestitution,
                pockets = pockets, pocketRadius = pocketRadius),
            trace(bounds, impact.objectAfter, friction = friction, cushionRestitution = cushionRestitution,
                pockets = pockets, pocketRadius = pocketRadius),
        )
    }

    /** Urto obliquo tra due biglie con coefficiente di restituzione e trasferimento tangenziale (effetto). */
    fun collide(cue: BallState, target: BallState, restitution: Double = 0.96, spinTransfer: Double = 0.12): Collision {
        val n = (target.position - cue.position).normalized()
        if (n.isZero()) return Collision(cue, target, Vec2.ZERO)
        val relative = cue.velocity - target.velocity
        val closing = relative.dot(n)
        if (closing <= 0.0) return Collision(cue, target, n)
        val e = restitution.coerceIn(0.0, 1.0)
        val invA = 1.0 / max(1e-9, cue.radius * cue.radius)
        val invB = 1.0 / max(1e-9, target.radius * target.radius)
        val impulse = (1.0 + e) * closing / (invA + invB)
        val cueV = cue.velocity - n * (impulse * invA)
        val targetV = target.velocity + n * (impulse * invB)
        val tangent = Vec2(-n.y, n.x)
        val effect = (cue.spin * spinTransfer).coerceIn(-1.0, 1.0)
        val cueWithSpin = cueV + tangent * (effect * relative.length() * 0.18)
        val targetWithSpin = targetV - tangent * (effect * relative.length() * 0.06)
        return Collision(cue.copy(velocity = cueWithSpin, spin = cue.spin * 0.55), target.copy(velocity = targetWithSpin, spin = target.spin + effect * 0.25), n)
    }

    /** Propaga una biglia con attrito, effetto laterale, rimbalzi elastici e cattura nelle buche. */
    fun trace(
        bounds: Bounds, start: BallState, maxSteps: Int = 900, dt: Double = 0.025,
        friction: Double = 0.985, cushionRestitution: Double = 0.88,
        pockets: List<Vec2> = emptyList(), pocketRadius: Double = start.radius * 2.2,
    ): PhysicsPath {
        require(bounds.width.isFinite() && bounds.height.isFinite() && bounds.width > 0 && bounds.height > 0)
        require(dt.isFinite() && dt > 0.0 && maxSteps >= 0)
        require(start.radius.isFinite() && start.radius >= 0.0 && start.radius * 2 < min(bounds.width, bounds.height))
        require(listOf(start.position.x, start.position.y, start.velocity.x, start.velocity.y, start.spin, friction, cushionRestitution, pocketRadius).all { it.isFinite() })
        val r = start.radius
        val inner = Bounds(bounds.left + r, bounds.top + r, bounds.right - r, bounds.bottom - r)
        var p = inner.clamp(start.position)
        var v = start.velocity
        var spin = start.spin
        val segments = ArrayList<Segment>()
        val hits = ArrayList<Hit>()
        var segmentStart = p
        var pocketed = false
        val left = inner.left; val right = inner.right
        val top = inner.top; val bottom = inner.bottom
        val cushion = cushionRestitution.coerceIn(0.0, 1.0)
        if (isPocketed(p, pockets, pocketRadius)) return PhysicsPath(TracePath.EMPTY, true, Vec2.ZERO)
        for (step in 0 until maxSteps) {
            if (v.length() < 0.015) break
            val tangent = Vec2(-v.y, v.x)
            v += tangent * (spin * 0.012 * dt)
            val next = p + v * dt
            var nx = next.x; var ny = next.y
            val sides = linkedSetOf<Side>()
            if (nx < left) { nx = left; sides += Side.LEFT }
            if (nx > right) { nx = right; sides += Side.RIGHT }
            if (ny < top) { ny = top; sides += Side.TOP }
            if (ny > bottom) { ny = bottom; sides += Side.BOTTOM }
            val q = Vec2(nx, ny)
            val capture = firstPocketContact(p, q, pockets, pocketRadius)
            if (capture != null) {
                if (segmentStart.distanceTo(capture) > 1e-9) segments += Segment(segmentStart, capture, hits.size)
                pocketed = true
                p = capture
                v = Vec2.ZERO
                break
            }
            if (sides.isNotEmpty()) {
                segments += Segment(segmentStart, q, hits.size)
                hits += Hit(q, sides)
                if (Side.LEFT in sides || Side.RIGHT in sides) v = Vec2(-v.x * cushion, v.y)
                if (Side.TOP in sides || Side.BOTTOM in sides) v = Vec2(v.x, -v.y * cushion)
                spin *= 0.72
                segmentStart = q
            }
            // Campiona le curve: altrimenti il renderer riceverebbe soltanto la corda rettilinea.
            if (sides.isEmpty() && kotlin.math.abs(spin) > 1e-6 && step % 8 == 7) {
                if (segmentStart.distanceTo(q) > 1e-9) segments += Segment(segmentStart, q, hits.size)
                segmentStart = q
            }
            p = q
            v *= friction.coerceIn(0.90, 1.0)
        }
        if (!pocketed && segmentStart.distanceTo(p) > 0.01) segments += Segment(segmentStart, p, hits.size)
        return PhysicsPath(TracePath(segments, hits), pocketed, v)
    }

    // Primo contatto del segmento con un disco: evita di saltare una buca tra due campioni.
    private fun firstPocketContact(from: Vec2, to: Vec2, pockets: List<Vec2>, radius: Double): Vec2? {
        if (radius < 0.0) return null
        val delta = to - from
        val a = delta.dot(delta)
        if (a < 1e-12) return if (isPocketed(from, pockets, radius)) from else null
        var first = Double.POSITIVE_INFINITY
        for (center in pockets) {
            val offset = from - center
            val c = offset.dot(offset) - radius * radius
            if (c <= 0.0) return from
            val b = offset.dot(delta)
            val disc = b * b - a * c
            if (disc < 0.0) continue
            val t = (-b - sqrt(disc)) / a
            if (t in 0.0..1.0 && t < first) first = t
        }
        return if (first.isFinite()) from + delta * first else null
    }

    fun isPocketed(point: Vec2, pockets: List<Vec2>, radius: Double): Boolean =
        pockets.any { it.distanceTo(point) <= radius.coerceAtLeast(0.0) }
}
