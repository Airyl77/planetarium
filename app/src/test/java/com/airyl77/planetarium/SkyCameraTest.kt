package com.airyl77.planetarium

import android.view.Surface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SkyCameraTest {
    private fun camera(az: Double, alt: Double, roll: Double = 0.0) = SkyCamera().apply {
        resize(1080, 2400)
        look(az * DEG, alt * DEG, roll * DEG)
    }

    private fun assertVec(expected: Vec3, actual: Vec3) = assertEquals(0.0, (expected - actual).length, 1e-6)

    @Test
    fun eastIsRightAndZenithIsUpWhenLookingNorth() {
        val c = camera(0.0, 0.0)
        val (ex, ey) = c.project(Vec3.spherical(80.0, 0.0))!!
        assertTrue(ex > 540)
        assertEquals(1200.0, ey, 1e-6)
        assertTrue(c.project(Vec3.spherical(90.0, 10.0))!!.second < 1200)
    }

    @Test
    fun longSideSpansTheFieldOfView() {
        val c = camera(0.0, 0.0)
        c.fovDeg = 60.0
        assertEquals(0.0, c.project(Vec3.spherical(90.0, 30.0))!!.second, 1e-6)
    }

    @Test
    fun unprojectReversesProject() {
        val c = camera(123.0, 40.0, 20.0)
        for ((x, y) in listOf(0.0 to 0.0, 540.0 to 1200.0, 1000.0 to 2300.0)) {
            val (px, py) = c.project(c.unproject(x, y))!!
            assertEquals(x, px, 1e-6)
            assertEquals(y, py, 1e-6)
        }
    }

    @Test
    fun draggingCarriesTheSkyWithTheFinger() {
        for (roll in listOf(0.0, 35.0)) {
            val c = camera(200.0, 30.0, roll)
            val star = c.unproject(540.0, 1200.0)
            c.drag(30.0, -20.0)
            val (x, y) = c.project(star)!!
            assertEquals(570.0, x, 1.0)
            assertEquals(1180.0, y, 1.0)
        }
    }

    @Test
    fun pinchKeepsTheSkyUnderTheFingers() {
        val c = camera(200.0, 30.0)
        val star = c.unproject(700.0, 1000.0)
        repeat(20) { c.zoom(1.05, 700.0, 1000.0, keepFocus = true) }
        val (x, y) = c.project(star)!!
        assertEquals(700.0, x, 1.0)
        assertEquals(1000.0, y, 1.0)
        assertTrue(c.fovDeg < 30)
    }

    @Test
    fun zoomAndAltitudeStayWithinLimits() {
        val c = camera(0.0, 80.0)
        c.zoom(1e6, 540.0, 1200.0, keepFocus = false)
        assertEquals(SkyCamera.MIN_FOV, c.fovDeg, 0.0)
        c.zoom(1e-6, 540.0, 1200.0, keepFocus = false)
        assertEquals(SkyCamera.MAX_FOV, c.fovDeg, 0.0)
        repeat(100) { c.drag(0.0, 500.0) }
        assertEquals(90.0, c.altitude / DEG, 1e-9)
        assertNotNull(c.project(Vec3(0.0, 0.0, 1.0)))
    }

    @Test
    fun sensorAxesAreReachedIncludingTilt() {
        val target = camera(310.0, 55.0, -70.0)
        val c = camera(10.0, 0.0)
        repeat(200) { c.approach(target.right, target.forward, 0.2) }
        assertVec(target.forward, c.forward)
        assertVec(target.right, c.right)
        assertVec(target.up, c.up)
    }

    // Device held upright, screen facing south, so its back looks north: x = east, y = up, z = south
    private val upright = floatArrayOf(1f, 0f, 0f, 0f, 0f, -1f, 0f, 1f, 0f)

    @Test
    fun uprightPhoneLooksNorth() {
        val (right, forward) = OrientationSensor.screenAxes(upright, Surface.ROTATION_0, 0.0)
        assertVec(Vec3(1.0, 0.0, 0.0), right)
        assertVec(Vec3(0.0, 1.0, 0.0), forward)
    }

    @Test
    fun landscapeKeepsTheHorizonLevel() {
        // Turned a quarter anticlockwise: device x points up, device y points west
        val turned = floatArrayOf(0f, -1f, 0f, 0f, 0f, -1f, 1f, 0f, 0f)
        val (right, forward) = OrientationSensor.screenAxes(turned, Surface.ROTATION_90, 0.0)
        assertVec(Vec3(1.0, 0.0, 0.0), right)
        assertVec(Vec3(0.0, 1.0, 0.0), forward)
    }

    @Test
    fun magneticDeclinationTurnsTheViewEast() {
        val (_, forward) = OrientationSensor.screenAxes(upright, Surface.ROTATION_0, 10.0)
        assertEquals(10.0, Astronomy.azimuthDeg(forward), 1e-4)
    }
}
