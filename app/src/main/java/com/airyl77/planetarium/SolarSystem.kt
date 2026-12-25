package com.airyl77.planetarium

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

enum class Body(val radiusKm: Double) {
    SUN(695_700.0), MOON(1737.4), MERCURY(2439.7), VENUS(6051.8), MARS(3389.5),
    JUPITER(69_911.0), SATURN(58_232.0), URANUS(25_362.0), NEPTUNE(24_622.0)
}

/** @property direction unit vector as seen by the observer, equatorial J2000. */
class BodyPosition(
    val body: Body,
    val direction: Vec3,
    val distanceKm: Double,
    val magnitude: Double,
    val illuminatedFraction: Double,
) {
    val angularDiameterDeg get() = 2 * asin(body.radiusKm / distanceKm) / DEG
}

/**
 * Planets from the JPL approximate Keplerian elements (Standish, valid 1800-2050) and the Moon from the
 * leading terms of Meeus chapter 47. Errors are a few arcminutes, well below what is visible on screen
 * except at the very highest zoom.
 */
object SolarSystem {
    const val AU_KM = 149_597_870.7
    private const val EARTH_RADIUS_KM = 6378.14
    private const val LIGHT_CENTURIES_PER_AU = 499.004784 / 86400.0 / 36525.0

    /** a (au), e, inclination, mean longitude, longitude of perihelion, longitude of node; then rates per century. */
    private class Elements(vararg val v: Double)

    private val earth = Elements(
        1.00000261, 0.01671123, -0.00001531, 100.46457166, 102.93768193, 0.0,
        0.00000562, -0.00004392, -0.01294668, 35999.37244981, 0.32327364, 0.0,
    )
    private val planets = mapOf(
        Body.MERCURY to Elements(
            0.38709927, 0.20563593, 7.00497902, 252.25032350, 77.45779628, 48.33076593,
            0.00000037, 0.00001906, -0.00594749, 149472.67411175, 0.16047689, -0.12534081,
        ),
        Body.VENUS to Elements(
            0.72333566, 0.00677672, 3.39467605, 181.97909950, 131.60246718, 76.67984255,
            0.00000390, -0.00004107, -0.00078890, 58517.81538729, 0.00268329, -0.27769418,
        ),
        Body.MARS to Elements(
            1.52371034, 0.09339410, 1.84969142, -4.55343205, -23.94362959, 49.55953891,
            0.00001847, 0.00007882, -0.00813131, 19140.30268499, 0.44441088, -0.29257343,
        ),
        Body.JUPITER to Elements(
            5.20288700, 0.04838624, 1.30439695, 34.39644051, 14.72847983, 100.47390909,
            -0.00011607, -0.00013253, -0.00183714, 3034.74612775, 0.21252668, 0.20469106,
        ),
        Body.SATURN to Elements(
            9.53667594, 0.05386179, 2.48599187, 49.95424423, 92.59887831, 113.66242448,
            -0.00125060, -0.00050991, 0.00193609, 1222.49362201, -0.41897216, -0.28867794,
        ),
        Body.URANUS to Elements(
            19.18916464, 0.04725744, 0.77263783, 313.23810451, 170.95427630, 74.01692503,
            -0.00196176, -0.00004397, -0.00242939, 428.48202785, 0.40805281, 0.04240589,
        ),
        Body.NEPTUNE to Elements(
            30.06992276, 0.00859048, 1.77004347, -55.12002969, 44.96476227, 131.78422574,
            0.00026291, 0.00005105, 0.00035372, 218.45945325, -0.32241464, -0.00508664,
        ),
    )

    /** Heliocentric ecliptic J2000 position in au. */
    private fun heliocentric(el: Elements, t: Double): Vec3 {
        val (a, e, i, l, peri) = List(5) { el.v[it] + el.v[it + 6] * t }
        val node = el.v[5] + el.v[11] * t
        val m = normalizeDegrees(l - peri) * DEG
        var ea = m + e * sin(m)
        repeat(8) { ea -= (ea - e * sin(ea) - m) / (1 - e * cos(ea)) }
        val inPlane = Vec3(a * (cos(ea) - e), a * sqrt(1 - e * e) * sin(ea), 0.0)
        return Mat3.axesZ(-node) * (Mat3.axesX(-i) * (Mat3.axesZ(-(peri - node)) * inPlane))
    }

    // D, M, M', F, longitude (1e-6 deg), distance (1e-3 km)
    private val moonLonDist = arrayOf(
        intArrayOf(0, 0, 1, 0, 6288774, -20905355), intArrayOf(2, 0, -1, 0, 1274027, -3699111),
        intArrayOf(2, 0, 0, 0, 658314, -2955968), intArrayOf(0, 0, 2, 0, 213618, -569925),
        intArrayOf(0, 1, 0, 0, -185116, 48888), intArrayOf(0, 0, 0, 2, -114332, -3149),
        intArrayOf(2, 0, -2, 0, 58793, 246158), intArrayOf(2, -1, -1, 0, 57066, -152138),
        intArrayOf(2, 0, 1, 0, 53322, -170733), intArrayOf(2, -1, 0, 0, 45758, -204586),
        intArrayOf(0, 1, -1, 0, -40923, -129620), intArrayOf(1, 0, 0, 0, -34720, 108743),
        intArrayOf(0, 1, 1, 0, -30383, 104755), intArrayOf(2, 0, 0, -2, 15327, 10321),
        intArrayOf(0, 0, 1, 2, -12528, 0), intArrayOf(0, 0, 1, -2, 10980, 79661),
        intArrayOf(4, 0, -1, 0, 10675, -34782), intArrayOf(0, 0, 3, 0, 10034, -23210),
        intArrayOf(4, 0, -2, 0, 8548, -21636), intArrayOf(2, 1, -1, 0, -7888, 24208),
        intArrayOf(2, 1, 0, 0, -6766, 30824), intArrayOf(1, 0, -1, 0, -5163, -8379),
        intArrayOf(1, 1, 0, 0, 4987, -16675), intArrayOf(2, -1, 1, 0, 4036, -12831),
    )

    // D, M, M', F, latitude (1e-6 deg)
    private val moonLat = arrayOf(
        intArrayOf(0, 0, 0, 1, 5128122), intArrayOf(0, 0, 1, 1, 280602), intArrayOf(0, 0, 1, -1, 277693),
        intArrayOf(2, 0, 0, -1, 173237), intArrayOf(2, 0, -1, 1, 55413), intArrayOf(2, 0, -1, -1, 46271),
        intArrayOf(2, 0, 0, 1, 32573), intArrayOf(0, 0, 2, 1, 17198), intArrayOf(2, 0, 1, -1, 9266),
        intArrayOf(0, 0, 2, -1, 8822), intArrayOf(2, -1, 0, -1, 8216), intArrayOf(2, 0, -2, -1, 4324),
        intArrayOf(2, 0, 1, 1, 4200),
    )

    /** Geocentric Moon in km, equatorial of date. */
    private fun moon(t: Double): Vec3 {
        val args = doubleArrayOf(
            297.8501921 + 445267.1114034 * t - 0.0018819 * t * t,
            357.5291092 + 35999.0502909 * t - 0.0001536 * t * t,
            134.9633964 + 477198.8675055 * t + 0.0087414 * t * t,
            93.2720950 + 483202.0175233 * t - 0.0036539 * t * t,
        )
        fun phase(term: IntArray) = (0..3).sumOf { term[it] * normalizeDegrees(args[it]) } * DEG
        fun eccentricity(term: IntArray) = (1 - 0.002516 * t).pow(abs(term[1]))
        var lon = 218.3164477 + 481267.88123421 * t - 0.0015786 * t * t
        var dist = 385000.56
        var lat = 0.0
        for (k in moonLonDist) {
            lon += k[4] * 1e-6 * eccentricity(k) * sin(phase(k))
            dist += k[5] * 1e-3 * eccentricity(k) * cos(phase(k))
        }
        for (k in moonLat) lat += k[4] * 1e-6 * eccentricity(k) * sin(phase(k))
        return Astronomy.eclipticToEquatorialOfDate(t) * (Vec3.spherical(normalizeDegrees(lon), lat) * dist)
    }

    fun positions(epochMillis: Long, latitudeDeg: Double, longitudeDeg: Double): List<BodyPosition> {
        val t = Astronomy.centuriesTt(epochMillis)
        val toJ2000 = Astronomy.precession(t).transposed()
        val observer = toJ2000 *
            (Vec3.spherical(Astronomy.localSiderealDeg(epochMillis, longitudeDeg), latitudeDeg) * EARTH_RADIUS_KM)
        val earthHelio = heliocentric(earth, t)
        val sunGeo = earthHelio * -1.0

        fun toObserver(eclipticAu: Vec3) = Astronomy.eclipticToEquatorialJ2000 * eclipticAu * AU_KM - observer

        val result = ArrayList<BodyPosition>()
        val sun = toObserver(sunGeo)
        result += BodyPosition(Body.SUN, sun.normalized(), sun.length, -26.7, 1.0)

        val moon = toJ2000 * moon(t) - observer
        // Phase angle: Sun-Moon-observer
        val moonPhase = angleDeg(sun - moon, moon * -1.0)
        result += BodyPosition(
            Body.MOON, moon.normalized(), moon.length,
            -12.73 + 0.026 * moonPhase + 4e-9 * moonPhase.pow(4), illuminated(moonPhase),
        )

        for ((body, el) in planets) {
            var helio = heliocentric(el, t)
            helio = heliocentric(el, t - (helio - earthHelio).length * LIGHT_CENTURIES_PER_AU)
            val geo = helio - earthHelio
            val phase = angleDeg(helio, geo)
            val v = toObserver(geo)
            result += BodyPosition(
                body, v.normalized(), v.length, magnitude(body, helio.length, geo.length, phase), illuminated(phase),
            )
        }
        return result
    }

    private fun angleDeg(a: Vec3, b: Vec3) = acos((a.normalized() dot b.normalized()).coerceIn(-1.0, 1.0)) / DEG

    private fun illuminated(phaseDeg: Double) = (1 + cos(phaseDeg * DEG)) / 2

    /** Meeus chapter 41; Saturn's rings are ignored. */
    private fun magnitude(body: Body, r: Double, delta: Double, i: Double): Double {
        val d = 5 * log10(r * delta)
        return when (body) {
            Body.MERCURY -> -0.42 + d + 0.0380 * i - 0.000273 * i * i + 0.000002 * i * i * i
            Body.VENUS -> -4.40 + d + 0.0009 * i + 0.000239 * i * i - 0.00000065 * i * i * i
            Body.MARS -> -1.52 + d + 0.016 * i
            Body.JUPITER -> -9.40 + d + 0.005 * i
            Body.SATURN -> -8.88 + d
            Body.URANUS -> -7.19 + d
            Body.NEPTUNE -> -6.87 + d
            Body.SUN, Body.MOON -> error("not a planet")
        }
    }
}
