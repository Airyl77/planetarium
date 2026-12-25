package com.airyl77.planetarium

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.MotionEvent.PointerCoords
import android.view.MotionEvent.PointerProperties
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ListView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File

/** Runs the real activity and draws it; pictures end up in app/build/screenshots. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-420dpi")
class MainActivityTest {
    private val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
    private val sky = find(activity.window.decorView)!!

    private fun find(v: View): SkyView? = when (v) {
        is SkyView -> v
        is ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { find(v.getChildAt(it)) }
        else -> null
    }

    private fun look(az: Double, alt: Double, fov: Double, roll: Double = 0.0) {
        sky.following = false
        sky.camera.look(az * DEG, alt * DEG, roll * DEG)
        sky.camera.fovDeg = fov
    }

    private fun screenshot(name: String): Bitmap {
        val root = activity.window.decorView
        shadowOf(Looper.getMainLooper()).idle()
        val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        val file = File("build/screenshots/$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return bitmap
    }

    private fun touch(action: Int, down: Long, vararg points: Pair<Float, Float>, at: Long) {
        val properties = Array(points.size) { i -> PointerProperties().apply { id = i } }
        val coords = Array(points.size) { i ->
            PointerCoords().apply { x = points[i].first; y = points[i].second; pressure = 1f; size = 1f }
        }
        val e = MotionEvent.obtain(
            down, at, action, points.size, properties, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0,
        )
        sky.onTouchEvent(e)
        e.recycle()
    }

    @Test
    fun drawsTheSkyInEveryDirection() {
        look(180.0, 25.0, 75.0)
        val bitmap = screenshot("south")
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        assertTrue("no stars visible", pixels.count { Color.green(it) > 150 } > 500)

        look(0.0, 60.0, 130.0); screenshot("north_wide")
        look(90.0, 0.0, 60.0, roll = 25.0); screenshot("east_tilted")
        look(0.0, 90.0, 100.0); screenshot("zenith")
        look(0.0, -60.0, 100.0); screenshot("below")
    }

    @Test
    fun zoomsInOnTheMoon() {
        val moment = sky.moment()
        val moon = moment.toWorld * moment.bodies.first { it.body == Body.MOON }.direction
        look(Astronomy.azimuthDeg(moon), moon.latitudeDeg, 2.0)
        val target = sky.renderer.pick(sky.width / 2f, sky.height / 2f, sky.camera, moment)
        assertEquals(Target.SolarSystem(Body.MOON), target)
        sky.onSelect(target)
        screenshot("moon")
    }

    @Test
    fun layersCanBeChanged() {
        look(200.0, 45.0, 50.0)
        sky.renderer.layers = Layer.entries.toSet()
        screenshot("all_layers")
        sky.renderer.layers = emptySet()
        screenshot("stars_only")
    }

    @Test
    fun draggingMovesTheSkyAndStopsFollowingThePhone() {
        look(180.0, 30.0, 60.0)
        sky.following = true
        val azimuth = sky.camera.azimuth
        val t = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, t, 500f to 1000f, at = t)
        for (i in 1..10) touch(MotionEvent.ACTION_MOVE, t, 500f + i * 30 to 1000f, at = t + i * 16)
        assertFalse(sky.following)
        assertTrue("sky should follow the finger", sky.camera.azimuth < azimuth - 5 * DEG)
    }

    @Test
    fun pinchingZoomsWithoutLosingThePhone() {
        look(180.0, 30.0, 60.0)
        sky.following = true
        val t = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, t, 450f to 1000f, at = t)
        val second = MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        touch(second, t, 450f to 1000f, 650f to 1000f, at = t + 10)
        for (i in 1..20) {
            touch(MotionEvent.ACTION_MOVE, t, 450f - i * 15 to 1000f, 650f + i * 15 to 1000f, at = t + 10 + i * 16)
        }
        assertTrue("field of view is ${sky.camera.fovDeg}", sky.camera.fovDeg < 40)
        assertTrue(sky.following)
    }

    @Test
    fun followsThePhone() {
        sky.following = false
        look(180.0, 30.0, 60.0)
        sky.following = true
        val goal = SkyCamera().apply { look(250 * DEG, 50 * DEG, 10 * DEG) }
        val canvas = Canvas(Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888))
        sky.onPhoneOrientation(goal.right, goal.forward)
        repeat(200) { sky.draw(canvas); Thread.sleep(2) }
        assertEquals(250.0, sky.camera.azimuth / DEG, 0.5)
        assertEquals(50.0, sky.camera.altitude / DEG, 0.5)
    }

    private fun settle() {
        val canvas = Canvas(Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888))
        repeat(200) { sky.draw(canvas); Thread.sleep(10) }
    }

    @Test
    fun searchFindsThingsByName() {
        val search = SkySearch(
            SkyCatalog.load(activity.assets),
            activity.resources.getStringArray(R.array.bodies).toList(),
            SkySearch.Kinds("body", "constellation", "star"),
        )
        fun first(query: String) = search.find(query).first()
        assertEquals(Target.SolarSystem(Body.JUPITER), first("jup").target)
        assertEquals("Vega", first(" VEGA ").name)
        assertEquals("Vega", first("alpha lyr").name)
        assertEquals("Vega", first("α Lyr").name)
        assertEquals("Vega", first("HIP 91262").name)
        assertTrue(first("orion").target is Target.Constellation)
        assertTrue(first("bootes").target is Target.Constellation)
        assertTrue(search.find("major").any { it.name == "Ursa Major" })
        assertEquals("M31", (first("m31").target as Target.DeepSky).item.id)
        assertTrue(search.find("qqqq").isEmpty())
        assertEquals(Body.entries.size + 89, search.find("").size)
    }

    @Test
    fun choosingASearchResultTurnsTheViewToIt() {
        look(10.0, 10.0, 75.0)
        sky.following = true
        val button = ArrayList<View>()
        activity.window.decorView.findViewsWithText(button, "Search", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
        button.single().performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val dialog = ShadowDialog.getLatestDialog()
        dialog.findViewById<EditText>(R.id.search_input).setText("neptune")
        val list = dialog.findViewById<ListView>(R.id.search_results)
        assertEquals(1, list.count)
        list.performItemClick(list, 0, 0)
        assertFalse(dialog.isShowing)
        assertFalse(sky.following)
        settle()
        // In the middle of the screen, and zoomed in enough to be drawn
        val picked = sky.renderer.pick(sky.width / 2f, sky.height / 2f, sky.camera, sky.moment())
        assertEquals(Target.SolarSystem(Body.NEPTUNE), picked)
        screenshot("search_neptune")

        val orion = SkyCatalog.load(activity.assets).constellations.first { it.name == "Orion" }
        sky.show(Target.Constellation(orion))
        settle()
        screenshot("search_orion")
        look(sky.camera.azimuth / DEG - 120, 30.0, 60.0)
        screenshot("search_pointer")
    }

    @Test
    fun faintDeepSkyObjectsAreDrawnWhenChosen() {
        val m57 = SkyCatalog.load(activity.assets).deepSky.first { it.id == "M57" }
        for (layers in listOf(setOf(Layer.DEEP_SKY), emptySet())) {
            sky.renderer.layers = layers
            sky.show(Target.DeepSky(m57))
            settle()
            val bitmap = screenshot("search_m57")
            // The green symbol has a radius of 5dp, inside the yellow selection ring
            val reach = (8 * activity.resources.displayMetrics.density).toInt()
            val symbol = (-reach..reach).any { dx ->
                val c = bitmap.getPixel(sky.width / 2 + dx, sky.height / 2)
                Color.green(c) > 120 && Color.green(c) > Color.red(c) + 40
            }
            assertTrue("M57 is not drawn with layers $layers", symbol)
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun buttonsFitOnANarrowScreen() {
        shadowOf(Looper.getMainLooper()).idle()
        screenshot("narrow")
        val row = activity.window.decorView.let { root ->
            ArrayList<View>().also {
                root.findViewsWithText(it, "Search", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
            }.single().parent as ViewGroup
        }
        for (i in 0 until row.childCount) {
            val button = row.getChildAt(i)
            val size = 48 * activity.resources.displayMetrics.density
            assertTrue("button $i is clipped", button.left >= 0 && button.right <= row.width)
            assertTrue("button $i is too small to touch", button.width >= size && button.height >= size)
        }
    }

    @Test
    fun starNamesAreLoaded() {
        val catalog = SkyCatalog.load(activity.assets)
        assertEquals("Sirius", catalog.starName[0])
        assertNotNull(catalog.deepSky.find { it.id == "M31" })
    }
}
