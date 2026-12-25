package com.airyl77.planetarium

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** Where the screen looks in the east/north/up world, with a stereographic projection. Angles in radians. */
class SkyCamera {
    var azimuth = Math.PI
        private set
    var altitude = 25 * DEG
        private set

    /** Clockwise tilt of the horizon relative to the screen; zero when browsing by hand. */
    var roll = 0.0
        private set

    var right = Vec3(1.0, 0.0, 0.0)
        private set
    var up = Vec3(0.0, 0.0, 1.0)
        private set
    var forward = Vec3(0.0, 1.0, 0.0)
        private set

    var width = 1
        private set
    var height = 1
        private set

    /** Field of view across the longer side of the screen, in degrees. */
    var fovDeg = 75.0
        set(value) {
            field = value.coerceIn(MIN_FOV, MAX_FOV)
            updateFocal()
        }

    /** Pixels per radian at the centre of the screen. */
    var focal = 1.0
        private set

    init {
        look(azimuth, altitude, roll)
    }

    fun resize(w: Int, h: Int) {
        width = max(1, w)
        height = max(1, h)
        updateFocal()
    }

    private fun updateFocal() {
        focal = max(width, height) / 2.0 / (2 * tan(fovDeg * DEG / 4))
    }

    fun look(azimuth: Double, altitude: Double, roll: Double) {
        this.azimuth = normalizeDegrees(azimuth / DEG) * DEG
        this.altitude = altitude.coerceIn(-Math.PI / 2, Math.PI / 2)
        this.roll = roll
        val a = this.azimuth
        val h = this.altitude
        forward = Vec3(sin(a) * cos(h), cos(a) * cos(h), sin(h))
        val level = Vec3(cos(a), -sin(a), 0.0)
        val levelUp = level cross forward
        right = level * cos(roll) + levelUp * sin(roll)
        up = levelUp * cos(roll) - level * sin(roll)
    }

    /** Moves [fraction] of the way towards the given screen axes; used to smooth the motion sensors. */
    fun approach(targetRight: Vec3, targetForward: Vec3, fraction: Double) {
        var f = forward * (1 - fraction) + targetForward * fraction
        if (f.length < 0.1) f = targetForward
        f = f.normalized()
        var r = right * (1 - fraction) + targetRight * fraction
        r -= f * (r dot f)
        if (r.length < 0.1) r = targetRight - f * (targetRight dot f)
        if (r.length < 1e-6) return
        r = r.normalized()
        val az = atan2(f.x, f.y)
        val level = Vec3(cos(az), -sin(az), 0.0)
        look(az, asin(f.z.coerceIn(-1.0, 1.0)), atan2(r dot (level cross f), r dot level))
    }

    /** Turns [fraction] of the way to a direction along the horizon and up or down, the way one turns one's head. */
    fun turnTowards(direction: Vec3, fraction: Double) {
        val turn = normalizeDegrees((atan2(direction.x, direction.y) - azimuth) / DEG + 180) - 180
        val climb = asin(direction.z.coerceIn(-1.0, 1.0)) - altitude
        look(azimuth + turn * DEG * fraction, altitude + climb * fraction, roll)
    }

    /** Moves the sky by a finger movement in screen pixels. */
    fun drag(dx: Double, dy: Double) {
        val sx = -dx / focal
        val sy = dy / focal
        val across = sx * cos(roll) - sy * sin(roll)
        val upward = sx * sin(roll) + sy * cos(roll)
        look(azimuth + across / max(cos(altitude), 0.15), altitude + upward, roll)
    }

    /** Eases the horizon back to level. Returns true while there is still tilt left. */
    fun level(dtSeconds: Double): Boolean {
        if (roll == 0.0) return false
        val r = roll * exp(-dtSeconds / 0.15)
        look(azimuth, altitude, if (abs(r) < 1e-3) 0.0 else r)
        return roll != 0.0
    }

    /** Zooms by [factor] (>1 magnifies). With [keepFocus] the sky under (x, y) stays put. */
    fun zoom(factor: Double, x: Double, y: Double, keepFocus: Boolean) {
        val anchor = unproject(x, y)
        fovDeg /= factor
        // A drag is only exact near the centre of the screen, so close in on the anchor in a few steps
        if (keepFocus) repeat(4) { project(anchor)?.let { drag(x - it.first, y - it.second) } }
    }

    /** Screen position of a world direction, or null when it is far behind the viewer. */
    fun project(v: Vec3): Pair<Double, Double>? {
        val z = v dot forward
        if (z < MIN_FORWARD) return null
        val k = 2 * focal / (1 + z)
        return Pair(width / 2.0 + k * (v dot right), height / 2.0 - k * (v dot up))
    }

    fun unproject(x: Double, y: Double): Vec3 {
        val u = (x - width / 2.0) / focal
        val v = (height / 2.0 - y) / focal
        val r = sqrt(u * u + v * v)
        if (r < 1e-12) return forward
        val theta = 2 * atan(r / 2)
        return forward * cos(theta) + (right * (u / r) + up * (v / r)) * sin(theta)
    }

    companion object {
        const val MIN_FOV = 0.5
        const val MAX_FOV = 130.0
        const val MIN_FORWARD = -0.6
    }
}
