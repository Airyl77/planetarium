package com.airyl77.planetarium

/** Time scales and coordinate frames. World frame everywhere is x = east, y = true north, z = up. */
object Astronomy {
    private const val TT_MINUS_UT_DAYS = 69.2 / 86400.0
    private const val OBLIQUITY_J2000 = 23.4392911

    /** Julian centuries since J2000 in universal time. */
    private fun daysUt(epochMillis: Long) = epochMillis / 86_400_000.0 + 2440587.5 - 2451545.0

    fun centuriesTt(epochMillis: Long) = (daysUt(epochMillis) + TT_MINUS_UT_DAYS) / 36525.0

    fun localSiderealDeg(epochMillis: Long, longitudeDeg: Double): Double {
        val d = daysUt(epochMillis)
        val t = d / 36525.0
        return normalizeDegrees(280.46061837 + 360.98564736629 * d + 0.000387933 * t * t + longitudeDeg)
    }

    /** Equatorial J2000 to equatorial of date (IAU 1976 precession). */
    fun precession(t: Double): Mat3 {
        val zeta = (2306.2181 * t + 0.30188 * t * t) / 3600
        val z = (2306.2181 * t + 1.09468 * t * t) / 3600
        val theta = (2004.3109 * t - 0.42665 * t * t) / 3600
        return Mat3.axesZ(-z) * Mat3.axesY(theta) * Mat3.axesZ(-zeta)
    }

    /** Equatorial of date to the observer's east/north/up frame. */
    fun equatorialToWorld(epochMillis: Long, latitudeDeg: Double, longitudeDeg: Double): Mat3 {
        val lst = localSiderealDeg(epochMillis, longitudeDeg)
        val up = Vec3.spherical(lst, latitudeDeg)
        val east = Vec3.spherical(lst + 90.0, 0.0)
        return Mat3(east, up cross east, up)
    }

    fun j2000ToWorld(epochMillis: Long, latitudeDeg: Double, longitudeDeg: Double) =
        equatorialToWorld(epochMillis, latitudeDeg, longitudeDeg) * precession(centuriesTt(epochMillis))

    val eclipticToEquatorialJ2000: Mat3 = Mat3.axesX(-OBLIQUITY_J2000)

    fun eclipticToEquatorialOfDate(t: Double) = Mat3.axesX(-(OBLIQUITY_J2000 - 0.0130042 * t))

    fun azimuthDeg(world: Vec3) = normalizeDegrees(90.0 - world.longitudeDeg)
}
