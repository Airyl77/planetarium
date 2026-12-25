package com.airyl77.planetarium

import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

const val DEG = Math.PI / 180.0

data class Vec3(val x: Double, val y: Double, val z: Double) {
    operator fun plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
    operator fun times(k: Double) = Vec3(x * k, y * k, z * k)
    infix fun dot(o: Vec3) = x * o.x + y * o.y + z * o.z
    infix fun cross(o: Vec3) = Vec3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    val length get() = sqrt(this dot this)
    fun normalized() = this * (1.0 / length)

    /** Angle in the x-y plane from +x towards +y, in degrees 0..360. */
    val longitudeDeg get() = normalizeDegrees(atan2(y, x) / DEG)
    val latitudeDeg get() = asin((z / length).coerceIn(-1.0, 1.0)) / DEG

    companion object {
        fun spherical(lonDeg: Double, latDeg: Double): Vec3 {
            val c = cos(latDeg * DEG)
            return Vec3(c * cos(lonDeg * DEG), c * sin(lonDeg * DEG), sin(latDeg * DEG))
        }
    }
}

/** 3x3 matrix given by its rows. */
data class Mat3(val r0: Vec3, val r1: Vec3, val r2: Vec3) {
    operator fun times(v: Vec3) = Vec3(r0 dot v, r1 dot v, r2 dot v)
    operator fun times(m: Mat3): Mat3 {
        val t = m.transposed()
        return Mat3(t * r0, t * r1, t * r2)
    }

    fun transposed() = Mat3(Vec3(r0.x, r1.x, r2.x), Vec3(r0.y, r1.y, r2.y), Vec3(r0.z, r1.z, r2.z))

    companion object {
        /** Rotates the coordinate axes by [deg] about z (vectors turn the other way). */
        fun axesZ(deg: Double): Mat3 {
            val c = cos(deg * DEG)
            val s = sin(deg * DEG)
            return Mat3(Vec3(c, s, 0.0), Vec3(-s, c, 0.0), Vec3(0.0, 0.0, 1.0))
        }

        fun axesY(deg: Double): Mat3 {
            val c = cos(deg * DEG)
            val s = sin(deg * DEG)
            return Mat3(Vec3(c, 0.0, -s), Vec3(0.0, 1.0, 0.0), Vec3(s, 0.0, c))
        }

        fun axesX(deg: Double): Mat3 {
            val c = cos(deg * DEG)
            val s = sin(deg * DEG)
            return Mat3(Vec3(1.0, 0.0, 0.0), Vec3(0.0, c, s), Vec3(0.0, -s, c))
        }
    }
}

fun normalizeDegrees(d: Double) = ((d % 360.0) + 360.0) % 360.0
