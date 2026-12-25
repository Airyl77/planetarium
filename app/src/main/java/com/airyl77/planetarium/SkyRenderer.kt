package com.airyl77.planetarium

import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

enum class Layer(val labelRes: Int, val onByDefault: Boolean) {
    CONSTELLATIONS(R.string.layer_constellations, true),
    LABELS(R.string.layer_labels, true),
    MILKY_WAY(R.string.layer_milky_way, true),
    DEEP_SKY(R.string.layer_deep_sky, true),
    GROUND(R.string.layer_ground, true),
    GRID(R.string.layer_grid, false),
    NIGHT(R.string.layer_night, false),
}

/** Something the user can tap on. */
sealed interface Target {
    data class Star(val index: Int) : Target
    data class DeepSky(val item: DeepSkyObject) : Target
    data class SolarSystem(val body: Body) : Target
    data class Constellation(val label: Label) : Target
}

/** The sky at one moment for one place. */
class SkyMoment(val epochMillis: Long, latitude: Double, longitude: Double, val bodies: List<BodyPosition>) {
    val toWorld = Astronomy.j2000ToWorld(epochMillis, latitude, longitude)
}

class SkyRenderer(private val resources: Resources, private val catalog: SkyCatalog) {
    private val dp = resources.displayMetrics.density
    var layers: Set<Layer> = Layer.entries.filter { it.onByDefault }.toSet()

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val oval = RectF()
    private val bodyNames = resources.getStringArray(R.array.bodies)
    private val compassNames = resources.getStringArray(R.array.compass)

    private var lines = FloatArray(8192)
    private var lineCount = 0

    private val milkyWayPoints = FloatArray(catalog.milkyWayBrightness.size * 2)
    private val milkyWayVisible = BooleanArray(catalog.milkyWayBrightness.size)
    private val milkyWayIndices = ShortArray((catalog.milkyWayLongitudes) * (catalog.milkyWayLatitudes - 1) * 6)
    private val milkyWayColors = IntArray(catalog.milkyWayBrightness.size) {
        Color.argb((catalog.milkyWayBrightness[it] * 0.38f).toInt(), 165, 185, 225)
    }

    /** Labels already placed this frame, as left, top, right, bottom. */
    private val occupied = ArrayList<RectF>()

    // Current projection: rows of (J2000 or world) -> (right, up, forward), as floats for the hot loops
    private val m = FloatArray(9)
    private var cx = 0f
    private var cy = 0f
    private var focal = 1f
    private var width = 0f
    private var height = 0f
    private var px = 0f
    private var py = 0f

    private fun use(camera: SkyCamera, toWorld: Mat3?) {
        val basis = Mat3(camera.right, camera.up, camera.forward)
        val matrix = if (toWorld == null) basis else basis * toWorld
        listOf(matrix.r0, matrix.r1, matrix.r2).forEachIndexed { i, row ->
            m[i * 3] = row.x.toFloat()
            m[i * 3 + 1] = row.y.toFloat()
            m[i * 3 + 2] = row.z.toFloat()
        }
        width = camera.width.toFloat()
        height = camera.height.toFloat()
        cx = width / 2
        cy = height / 2
        focal = camera.focal.toFloat()
    }

    /** Projects into [px], [py]; false when the direction is far behind the viewer. */
    private fun project(x: Float, y: Float, z: Float): Boolean {
        val f = m[6] * x + m[7] * y + m[8] * z
        if (f < SkyCamera.MIN_FORWARD) return false
        val k = 2 * focal / (1 + f)
        px = cx + k * (m[0] * x + m[1] * y + m[2] * z)
        py = cy - k * (m[3] * x + m[4] * y + m[5] * z)
        return true
    }

    private fun project(v: Vec3) = project(v.x.toFloat(), v.y.toFloat(), v.z.toFloat())

    private fun project(xyz: FloatArray, i: Int) = project(xyz[i * 3], xyz[i * 3 + 1], xyz[i * 3 + 2])

    private fun onScreen(margin: Float) =
        px > -margin && px < width + margin && py > -margin && py < height + margin

    private fun limitingMagnitude(camera: SkyCamera) =
        min(8.5, 4.8 + 2.9 * log10(SkyCamera.MAX_FOV / camera.fovDeg)).toFloat()

    fun draw(canvas: Canvas, camera: SkyCamera, moment: SkyMoment, selected: Target?) {
        occupied.clear()
        canvas.drawColor(SKY)
        use(camera, moment.toWorld)
        if (Layer.MILKY_WAY in layers) drawMilkyWay(canvas)
        if (Layer.GRID in layers) {
            use(camera, null)
            drawGrid(canvas, camera)
            use(camera, moment.toWorld)
        }
        if (Layer.CONSTELLATIONS in layers) drawConstellationLines(canvas)
        drawStars(canvas, camera)
        drawDeepSky(canvas, camera, (selected as? Target.DeepSky)?.item)
        drawBodies(canvas, camera, moment)
        if (Layer.LABELS in layers) {
            drawStarLabels(canvas, camera)
            drawConstellationLabels(canvas, camera)
        }
        if (Layer.GROUND in layers) drawGround(canvas, camera)
        use(camera, null)
        drawCompassPoints(canvas)
        use(camera, moment.toWorld)
        if (selected != null) drawSelection(canvas, camera, moment, selected)
    }

    private fun drawMilkyWay(canvas: Canvas) {
        val nLat = catalog.milkyWayLatitudes
        val nLon = catalog.milkyWayLongitudes
        for (i in milkyWayVisible.indices) {
            milkyWayVisible[i] = project(catalog.milkyWayXyz, i)
            milkyWayPoints[i * 2] = if (milkyWayVisible[i]) px else 0f
            milkyWayPoints[i * 2 + 1] = if (milkyWayVisible[i]) py else 0f
        }
        var n = 0
        for (lon in 0 until nLon) for (lat in 0 until nLat - 1) {
            val a = lon * nLat + lat
            val b = (lon + 1) % nLon * nLat + lat
            if (!(milkyWayVisible[a] && milkyWayVisible[a + 1] && milkyWayVisible[b] && milkyWayVisible[b + 1])) continue
            for (v in intArrayOf(a, a + 1, b, b, a + 1, b + 1)) milkyWayIndices[n++] = v.toShort()
        }
        fill.color = Color.WHITE
        if (n > 0) {
            canvas.drawVertices(
                Canvas.VertexMode.TRIANGLES, milkyWayPoints.size, milkyWayPoints, 0, null, 0,
                milkyWayColors, 0, milkyWayIndices, 0, n, fill,
            )
        }
    }

    private fun addLine(x0: Float, y0: Float, x1: Float, y1: Float) {
        if (max(x0, x1) < 0 || min(x0, x1) > width || max(y0, y1) < 0 || min(y0, y1) > height) return
        if (lineCount + 4 > lines.size) lines = lines.copyOf(lines.size * 2)
        lines[lineCount++] = x0
        lines[lineCount++] = y0
        lines[lineCount++] = x1
        lines[lineCount++] = y1
    }

    private fun flushLines(canvas: Canvas, color: Int, widthDp: Float) {
        stroke.color = color
        stroke.strokeWidth = widthDp * dp
        canvas.drawLines(lines, 0, lineCount, stroke)
        lineCount = 0
    }

    private fun drawConstellationLines(canvas: Canvas) {
        val xyz = catalog.constellationLines
        for (i in 0 until xyz.size / 6) {
            if (!project(xyz, i * 2)) continue
            val x = px
            val y = py
            if (project(xyz, i * 2 + 1)) addLine(x, y, px, py)
        }
        flushLines(canvas, CONSTELLATION_LINE, 1f)
    }

    /** Altitude/azimuth grid, only for the part of the sky in view. */
    private fun drawGrid(canvas: Canvas, camera: SkyCamera) {
        val step = when {
            camera.fovDeg > 45 -> 15.0
            camera.fovDeg > 12 -> 5.0
            camera.fovDeg > 3 -> 1.0
            else -> 0.25
        }
        val radius = min(90.0, camera.fovDeg * 0.75 + step)
        val alt = camera.altitude / DEG
        val az = camera.azimuth / DEG
        val lowAlt = max(-90.0, alt - radius)
        val highAlt = min(90.0, alt + radius)
        val nearPole = max(abs(lowAlt), abs(highAlt)) > 80
        val azRadius = if (nearPole) 180.0 else min(180.0, radius / cos(max(abs(lowAlt), abs(highAlt)) * DEG))
        val azStep = if (nearPole) max(step, 5.0) else step

        fun direction(azimuth: Double, altitude: Double) = Vec3.spherical(90 - azimuth, altitude)
        fun curve(samples: Int, at: (Double) -> Vec3) {
            var visible = false
            var x = 0f
            var y = 0f
            for (s in 0..samples) {
                val ok = project(at(s.toDouble() / samples))
                if (ok && visible) addLine(x, y, px, py)
                visible = ok
                x = px
                y = py
            }
        }

        var a = floor(lowAlt / step) * step
        while (a <= highAlt) {
            val altitude = a
            if (abs(altitude) < 90) curve(if (nearPole) 90 else 40) { direction(az + (2 * it - 1) * azRadius, altitude) }
            a += step
        }
        a = floor((az - azRadius) / azStep) * azStep
        val end = if (nearPole) a + 360 - azStep / 2 else az + azRadius
        while (a <= end) {
            val azimuth = a
            curve(30) { direction(azimuth, lowAlt + it * (highAlt - lowAlt)) }
            a += azStep
        }
        flushLines(canvas, GRID_LINE, 0.75f)
    }

    private fun starRadius(magnitude: Float, limit: Float) = (0.6f + 0.55f * (limit - magnitude)).coerceIn(0.6f, 5f) * dp

    private fun drawStars(canvas: Canvas, camera: SkyCamera) {
        val limit = limitingMagnitude(camera)
        for (i in 0 until catalog.starCount) {
            val magnitude = catalog.starMagnitude[i]
            if (magnitude > limit) break
            if (!project(catalog.starXyz, i) || !onScreen(8 * dp)) continue
            val radius = starRadius(magnitude, limit)
            val color = starColor(catalog.starColorIndex[i])
            if (magnitude < 1.6f) {
                fill.color = color and 0xffffff or (0x28 shl 24)
                canvas.drawCircle(px, py, radius * 2.3f, fill)
            }
            val alpha = ((limit - magnitude) * 0.7f + 0.3f).coerceIn(0f, 1f)
            fill.color = color and 0xffffff or ((alpha * 255).toInt() shl 24)
            canvas.drawCircle(px, py, radius, fill)
        }
    }

    private fun drawStarLabels(canvas: Canvas, camera: SkyCamera) {
        val limit = limitingMagnitude(camera)
        val namesTo = limit - 3.2f
        val designationsTo = if (camera.fovDeg < 25) limit - 1.8f else -9f
        text.textSize = 12 * dp
        text.color = STAR_LABEL
        for (i in 0 until catalog.starCount) {
            val magnitude = catalog.starMagnitude[i]
            if (magnitude > max(namesTo, designationsTo)) break
            val label = catalog.starName[i]?.takeIf { magnitude <= namesTo || camera.fovDeg < 25 }
                ?: catalog.starDesignation[i]?.takeIf { magnitude <= designationsTo } ?: continue
            if (!project(catalog.starXyz, i) || !onScreen(0f)) continue
            placeLabel(canvas, label, px + starRadius(magnitude, limit) + 4 * dp, py + 4 * dp)
        }
    }

    /** Draws a label unless it would overlap one that is already there. */
    private fun placeLabel(canvas: Canvas, label: String, x: Float, baseline: Float) {
        val box = RectF(x, baseline - text.textSize, x + text.measureText(label), baseline + 3 * dp)
        if (occupied.any { RectF.intersects(it, box) }) return
        occupied += box
        canvas.drawText(label, x, baseline, text)
    }

    private fun drawConstellationLabels(canvas: Canvas, camera: SkyCamera) {
        if (camera.fovDeg < 8) return
        text.textSize = 12 * dp
        text.color = CONSTELLATION_LABEL
        text.letterSpacing = 0.12f
        for (c in catalog.constellations) {
            if (!project(c.direction) || !onScreen(0f)) continue
            placeLabel(canvas, c.name, px - text.measureText(c.name) / 2, py)
        }
        text.letterSpacing = 0f
    }

    private fun deepSkyLimit(camera: SkyCamera) = limitingMagnitude(camera) + 0.3f

    /** The [selected] object is drawn even when it is too faint for this field of view or the layer is off. */
    private fun drawDeepSky(canvas: Canvas, camera: SkyCamera, selected: DeepSkyObject?) {
        val layerOn = Layer.DEEP_SKY in layers
        val limit = deepSkyLimit(camera)
        text.textSize = 11 * dp
        text.color = DEEP_SKY
        stroke.color = DEEP_SKY
        stroke.strokeWidth = 1.2f * dp
        for (d in catalog.deepSky) {
            if (d.id != selected?.id && (!layerOn || d.magnitude > limit)) continue
            if (!project(d.direction) || !onScreen(0f)) continue
            canvas.drawCircle(px, py, 5 * dp, stroke)
            if (Layer.LABELS in layers && camera.fovDeg < 60) {
                val label = if (camera.fovDeg < 25) d.commonName.ifEmpty { d.id } else d.id
                placeLabel(canvas, label, px + 8 * dp, py + 4 * dp)
            }
        }
    }

    private fun bodyRadius(b: BodyPosition): Float {
        val symbol = when (b.body) {
            Body.SUN, Body.MOON -> 11f
            else -> (4.5f - 0.55f * b.magnitude.toFloat()).coerceIn(2.5f, 6f)
        } * dp
        return max(symbol, (focal * b.angularDiameterDeg * DEG / 2).toFloat())
    }

    private fun drawBodies(canvas: Canvas, camera: SkyCamera, moment: SkyMoment) {
        val sun = moment.bodies.first { it.body == Body.SUN }.direction
        text.textSize = 13 * dp
        text.typeface = Typeface.DEFAULT_BOLD
        // Farthest first, so that the Moon covers whatever it hides
        for (b in moment.bodies.sortedByDescending { it.distanceKm }) {
            if (b.magnitude > limitingMagnitude(camera) + 1) continue
            if (!project(b.direction)) continue
            val r = bodyRadius(b)
            if (!onScreen(r * 2)) continue
            val x = px
            val y = py
            val color = BODY_COLORS[b.body.ordinal]
            if (b.body == Body.SUN) {
                fill.color = color and 0xffffff or (0x30 shl 24)
                canvas.drawCircle(x, y, r * 1.6f, fill)
            }
            fill.color = color
            if (b.body == Body.SUN || r < 7 * dp) canvas.drawCircle(x, y, r, fill)
            else drawPhase(canvas, b, sun, x, y, r, color)
            if (Layer.LABELS in layers) {
                text.color = color
                placeLabel(canvas, bodyNames[b.body.ordinal], x + r + 5 * dp, y + 5 * dp)
            }
        }
        text.typeface = Typeface.DEFAULT
    }

    /** A disc lit from the Sun's side. */
    private fun drawPhase(canvas: Canvas, b: BodyPosition, sun: Vec3, x: Float, y: Float, r: Float, color: Int) {
        val d = b.direction
        val towardsSun = sun - d * (sun dot d)
        val angle = if (towardsSun.length > 1e-9 && project((d + towardsSun.normalized() * 0.001).normalized())) {
            atan2(py - y, px - x) / DEG.toFloat()
        } else 0f
        fill.color = DARK_SIDE
        canvas.drawCircle(x, y, r, fill)
        fill.color = color
        val terminator = (1 - 2 * b.illuminatedFraction).toFloat() * r
        path.reset()
        oval.set(-r, -r, r, r)
        path.arcTo(oval, -90f, 180f)
        if (abs(terminator) > 0.01f) {
            oval.set(-abs(terminator), -r, abs(terminator), r)
            path.arcTo(oval, 90f, if (terminator > 0) -180f else 180f)
        }
        path.close()
        canvas.save()
        canvas.translate(x, y)
        canvas.rotate(angle)
        canvas.drawPath(path, fill)
        canvas.restore()
    }

    /**
     * Shades everything below the horizon. In a stereographic view the horizon is an exact circle; when
     * its radius gets large only the arc near the screen is drawn, to stay within GPU precision.
     */
    private fun drawGround(canvas: Canvas, camera: SkyCamera) {
        val a = camera.altitude
        val reach = hypot(width, height).toDouble()
        val radius = 2 * focal / max(1e-12, abs(sin(a)))
        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate((camera.roll / DEG).toFloat())
        path.reset()
        if (radius < 3 * reach) {
            val centre = (-2 * focal * cos(a) / sin(a)).toFloat()
            path.addCircle(0f, centre, radius.toFloat(), Path.Direction.CW)
            path.fillType = if (a > 0) Path.FillType.INVERSE_WINDING else Path.FillType.WINDING
            canvas.clipRect(-reach.toFloat(), -reach.toFloat(), reach.toFloat(), reach.toFloat())
        } else {
            val nearest = 2 * focal * tan(a / 2)
            val steps = 48
            for (i in 0..steps) {
                val x = (2.0 * i / steps - 1) * reach
                val sag = x * x / (radius + sqrt(radius * radius - x * x))
                val y = (if (a > 0) nearest - sag else nearest + sag).coerceIn(-2 * reach, 2 * reach)
                if (i == 0) path.moveTo(x.toFloat(), y.toFloat()) else path.lineTo(x.toFloat(), y.toFloat())
            }
            path.lineTo(reach.toFloat(), 3 * reach.toFloat())
            path.lineTo(-reach.toFloat(), 3 * reach.toFloat())
            path.close()
        }
        fill.color = GROUND
        canvas.drawPath(path, fill)
        path.fillType = Path.FillType.WINDING
        stroke.color = HORIZON
        stroke.strokeWidth = 1.5f * dp
        canvas.drawPath(path, stroke)
        canvas.restore()
    }

    private fun drawCompassPoints(canvas: Canvas) {
        text.typeface = Typeface.DEFAULT_BOLD
        for ((i, name) in compassNames.withIndex()) {
            if (!project(Vec3.spherical(90 - i * 45.0, 0.0)) || !onScreen(0f)) continue
            val main = i % 2 == 0
            text.textSize = (if (main) 18 else 13) * dp
            text.color = if (main) COMPASS else COMPASS_MINOR
            canvas.drawText(name, px - text.measureText(name) / 2, py + text.textSize * 1.2f, text)
        }
        text.typeface = Typeface.DEFAULT
    }

    fun direction(target: Target, moment: SkyMoment): Vec3 = when (target) {
        is Target.Star -> catalog.starXyz.let { s ->
            val i = target.index * 3
            Vec3(s[i].toDouble(), s[i + 1].toDouble(), s[i + 2].toDouble())
        }
        is Target.DeepSky -> target.item.direction
        is Target.Constellation -> target.label.direction
        is Target.SolarSystem -> moment.bodies.first { it.body == target.body }.direction
    }

    private fun drawSelection(canvas: Canvas, camera: SkyCamera, moment: SkyMoment, target: Target) {
        stroke.color = SELECTION
        stroke.strokeWidth = 2 * dp
        val direction = direction(target, moment)
        if (!project(direction) || !onScreen(0f)) return drawPointer(canvas, camera, moment.toWorld * direction)
        val r = when (target) {
            is Target.Star -> starRadius(catalog.starMagnitude[target.index], limitingMagnitude(camera))
            is Target.DeepSky -> 5 * dp
            is Target.Constellation -> 40 * dp
            is Target.SolarSystem -> bodyRadius(moment.bodies.first { it.body == target.body })
        }
        canvas.drawCircle(px, py, r + 8 * dp, stroke)
    }

    /** An arrow around the middle of the screen showing which way to turn to reach something out of view. */
    private fun drawPointer(canvas: Canvas, camera: SkyCamera, world: Vec3) {
        val angle = atan2(-(world dot camera.up), world dot camera.right) / DEG
        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(angle.toFloat())
        val tip = min(width, height) * 0.36f
        canvas.drawLine(tip - 36 * dp, 0f, tip, 0f, stroke)
        canvas.drawLine(tip - 11 * dp, -9 * dp, tip, 0f, stroke)
        canvas.drawLine(tip - 11 * dp, 9 * dp, tip, 0f, stroke)
        canvas.restore()
    }

    /** The widest field of view, in degrees, at which [target] is drawn. */
    fun widestFieldFor(target: Target, moment: SkyMoment): Double {
        val limit = when (target) {
            is Target.Star -> catalog.starMagnitude[target.index] + 0.5
            is Target.DeepSky -> target.item.magnitude
            is Target.SolarSystem -> moment.bodies.first { it.body == target.body }.magnitude - 0.8
            is Target.Constellation -> return SkyCamera.MAX_FOV
        }
        return (SkyCamera.MAX_FOV / Math.pow(10.0, (limit - 4.8) / 2.9)).coerceIn(5.0, SkyCamera.MAX_FOV)
    }

    /** The object nearest to a tap, favouring bright ones; null when nothing drawn is close. */
    fun pick(x: Float, y: Float, camera: SkyCamera, moment: SkyMoment): Target? {
        use(camera, moment.toWorld)
        var best: Target? = null
        var bestScore = Float.MAX_VALUE
        fun offer(magnitude: Float, radius: Float, target: () -> Target) {
            val distance = max(0f, hypot(px - x, py - y) - radius) / dp
            val score = distance + 2 * magnitude
            if (distance < 28 && score < bestScore) {
                bestScore = score
                best = target()
            }
        }

        val limit = limitingMagnitude(camera)
        for (b in moment.bodies) {
            if (b.magnitude <= limit + 1 && project(b.direction)) {
                offer(max(-6f, b.magnitude.toFloat()), bodyRadius(b)) { Target.SolarSystem(b.body) }
            }
        }
        for (i in 0 until catalog.starCount) {
            if (catalog.starMagnitude[i] > limit) break
            if (project(catalog.starXyz, i)) offer(catalog.starMagnitude[i], 0f) { Target.Star(i) }
        }
        if (Layer.DEEP_SKY in layers) {
            for (d in catalog.deepSky) {
                // Extended objects are circled on the map, so treat them as easier to hit than equally faint stars
                if (d.magnitude <= deepSkyLimit(camera) && project(d.direction)) {
                    offer(d.magnitude.toFloat() - 4, 5 * dp) { Target.DeepSky(d) }
                }
            }
        }
        return best
    }

    private companion object {
        const val SKY = 0xff050914.toInt()
        const val GROUND = 0xc8121a14.toInt()
        const val HORIZON = 0xff4f6b52.toInt()
        const val CONSTELLATION_LINE = 0x804f7fc4.toInt()
        const val CONSTELLATION_LABEL = 0xff7f9fd0.toInt()
        const val GRID_LINE = 0x503f8f8f
        const val STAR_LABEL = 0xffc9d3e6.toInt()
        const val DEEP_SKY = 0xff72c7a8.toInt()
        const val COMPASS = 0xffffb35c.toInt()
        const val COMPASS_MINOR = 0xffb98a55.toInt()
        const val SELECTION = 0xffffd54a.toInt()
        const val DARK_SIDE = 0xff23272f.toInt()

        /** In [Body] order. */
        val BODY_COLORS = longArrayOf(
            0xffffe28a, 0xffe9e6da, 0xffc9b8a4, 0xfffff3cf, 0xffff8a5c, 0xffffdcb0, 0xfff0d58c, 0xffa6e3ea, 0xff86a8ff,
        ).map { it.toInt() }.toIntArray()

        /** Approximate colour for a B-V index: blackbody temperature (Ballesteros), then an RGB fit. */
        private val STAR_COLORS = IntArray(48) { step ->
            val bv = -0.4 + step * 0.05
            val t = 46 * (1 / (0.92 * bv + 1.7) + 1 / (0.92 * bv + 0.62))
            val red = if (t <= 66) 255.0 else 329.7 * Math.pow(t - 60, -0.1332)
            val green = if (t <= 66) 99.47 * ln(t) - 161.1 else 288.1 * Math.pow(t - 60, -0.0755)
            val blue = if (t >= 66) 255.0 else 138.5 * ln(t - 10) - 305.0
            Color.rgb(red.toInt().coerceIn(0, 255), green.toInt().coerceIn(0, 255), blue.toInt().coerceIn(0, 255))
        }

        fun starColor(bv: Float) = STAR_COLORS[((bv + 0.4f) / 0.05f).toInt().coerceIn(0, STAR_COLORS.size - 1)]
    }
}
