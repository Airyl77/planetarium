package com.airyl77.planetarium

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.acos

/** Reference altitudes and azimuths were computed with PyEphem 4 (VSOP87, no refraction). */
class AstronomyTest {
    private class Case(val time: Long, val lat: Double, val lon: Double, val vega: Pair<Double, Double>, val bodies: List<Triple<Double, Double, Int>>)

    // altitude, azimuth, percent lit - in Body order
    private val cases = listOf(
        Case(
            1798142400000, 51.4769, 0.0, 17.078 to 311.818,
            listOf(
                Triple(-36.669, 278.054, 100), Triple(29.869, 86.223, 99), Triple(-40.550, 281.286, 99),
                Triple(-51.020, 341.795, 45), Triple(-13.148, 52.381, 92), Triple(-4.798, 61.343, 99),
                Triple(35.268, 211.084, 100), Triple(52.505, 135.433, 100), Triple(31.591, 217.571, 100),
            ),
        ),
        Case(
            1784086200000, -33.87, 151.21, -59.802 to 69.677,
            listOf(
                Triple(30.697, 335.855, 100), Triple(32.557, 347.974, 1), Triple(33.077, 329.461, 1),
                Triple(41.237, 28.651, 63), Triple(5.453, 301.199, 94), Triple(35.229, 347.227, 100),
                Triple(-28.485, 253.720, 100), Triple(0.662, 295.893, 100), Triple(-34.172, 243.681, 100),
            ),
        ),
        Case(
            1898596800000, 40.71, -74.01, 78.965 to 95.314,
            listOf(
                Triple(4.777, 104.114, 100), Triple(20.400, 134.619, 9), Triple(5.935, 111.555, 98),
                Triple(25.202, 146.515, 40), Triple(-4.686, 86.040, 98), Triple(24.588, 211.365, 99),
                Triple(-23.729, 39.882, 100), Triple(-25.711, 12.417, 100), Triple(-9.026, 78.761, 100),
            ),
        ),
    )

    private fun separationDeg(a: Vec3, b: Vec3) =
        acos((a.normalized() dot b.normalized()).coerceIn(-1.0, 1.0)) / DEG

    private fun horizontal(altitude: Double, azimuth: Double) = Vec3.spherical(90 - azimuth, altitude)

    @Test
    fun starsAreWhereEphemSaysTheyAre() {
        val vega = Vec3.spherical(279.23473, 38.78369)
        for (c in cases) {
            val world = Astronomy.j2000ToWorld(c.time, c.lat, c.lon) * vega
            assertEquals(0.0, separationDeg(world, horizontal(c.vega.first, c.vega.second)), 0.02)
        }
    }

    @Test
    fun solarSystemMatchesEphem() {
        for (c in cases) {
            val toWorld = Astronomy.j2000ToWorld(c.time, c.lat, c.lon)
            val positions = SolarSystem.positions(c.time, c.lat, c.lon)
            assertEquals(Body.entries.toSet(), positions.map { it.body }.toSet())
            for (p in positions) {
                val (alt, az, lit) = c.bodies[p.body.ordinal]
                val error = separationDeg(toWorld * p.direction, horizontal(alt, az))
                assertTrue("${p.body} at ${c.time} is off by $error°", error < 0.15)
                assertEquals("${p.body} phase", lit.toDouble(), p.illuminatedFraction * 100, 1.5)
            }
        }
    }

    @Test
    fun moonAndSunLookHalfADegreeWide() {
        val positions = SolarSystem.positions(cases[0].time, 0.0, 0.0)
        for (p in positions.filter { it.body == Body.SUN || it.body == Body.MOON }) {
            assertEquals(0.53, p.angularDiameterDeg, 0.05)
        }
    }
}
