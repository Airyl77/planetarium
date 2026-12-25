package com.airyl77.planetarium

import android.content.res.AssetManager
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlin.math.acos
import kotlin.math.ceil

class Label(val name: String, val direction: Vec3)

class DeepSkyObject(val id: String, val commonName: String, val type: String, val magnitude: Double, val direction: Vec3)

/** Fixed sky: everything here is in equatorial J2000 unit vectors. */
class SkyCatalog(
    /** x, y, z per star, brightest star first. */
    val starXyz: FloatArray,
    val starMagnitude: FloatArray,
    val starColorIndex: FloatArray,
    val starHip: IntArray,
    /** Proper name by star index, or null. */
    val starName: Array<String?>,
    /** Bayer or Flamsteed designation by star index, or null. */
    val starDesignation: Array<String?>,
    val constellations: List<Label>,
    /** x, y, z of both ends of each short segment. */
    val constellationLines: FloatArray,
    val deepSky: List<DeepSkyObject>,
    val milkyWayXyz: FloatArray,
    val milkyWayBrightness: IntArray,
    val milkyWayLongitudes: Int,
    val milkyWayLatitudes: Int,
) {
    val starCount get() = starMagnitude.size

    fun starLabel(i: Int): String = starName[i] ?: starDesignation[i] ?: "HIP ${starHip[i]}"

    companion object {
        fun load(assets: AssetManager): SkyCatalog {
            fun rows(name: String) = assets.open(name).bufferedReader().useLines { lines ->
                lines.filter { it.isNotEmpty() }.map { it.split('\t') }.toList()
            }

            fun buffer(name: String) = ByteBuffer.wrap(
                assets.open(name).use { i -> ByteArrayOutputStream().also { i.copyTo(it) }.toByteArray() },
            )

            val stars = buffer("stars.bin")
            val n = stars.getInt()
            val xyz = FloatArray(n * 3)
            val magnitude = FloatArray(n)
            val color = FloatArray(n)
            val hip = IntArray(n)
            val byHip = HashMap<Int, Int>(n * 2)
            for (i in 0 until n) {
                hip[i] = stars.getInt()
                byHip[hip[i]] = i
                xyz.put(i, Vec3.spherical(stars.getFloat().toDouble(), stars.getFloat().toDouble()))
                magnitude[i] = stars.getShort() / 100f
                color[i] = stars.getShort() / 1000f
            }
            val names = arrayOfNulls<String>(n)
            val designations = arrayOfNulls<String>(n)
            for ((id, name, designation) in rows("star_names.tsv")) {
                val i = byHip[id.toInt()] ?: continue
                names[i] = name.ifEmpty { null }
                designations[i] = designation.ifEmpty { null }
            }

            val mw = buffer("milkyway.bin")
            val nLon = mw.getInt()
            val nLat = mw.getInt()
            val mwXyz = FloatArray(nLon * nLat * 3)
            val mwBrightness = IntArray(nLon * nLat)
            for (i in mwBrightness.indices) {
                mwXyz.put(i, Vec3.spherical(mw.getFloat().toDouble(), mw.getFloat().toDouble()))
                mwBrightness[i] = mw.get().toInt() and 0xff
            }

            return SkyCatalog(
                starXyz = xyz,
                starMagnitude = magnitude,
                starColorIndex = color,
                starHip = hip,
                starName = names,
                starDesignation = designations,
                constellations = rows("constellations.tsv").map { (name, ra, dec) ->
                    Label(name, Vec3.spherical(ra.toDouble(), dec.toDouble()))
                },
                constellationLines = segments(
                    rows("constellation_lines.tsv").map { row ->
                        row.map { p -> p.split(',').let { Vec3.spherical(it[0].toDouble(), it[1].toDouble()) } }
                    },
                ),
                deepSky = rows("messier.tsv").map {
                    DeepSkyObject(it[0], it[1], it[2], it[3].toDouble(), Vec3.spherical(it[4].toDouble(), it[5].toDouble()))
                },
                milkyWayXyz = mwXyz,
                milkyWayBrightness = mwBrightness,
                milkyWayLongitudes = nLon,
                milkyWayLatitudes = nLat,
            )
        }

        /** Splits great-circle polylines into short pieces so they bend correctly and clip well when zoomed. */
        fun segments(polylines: List<List<Vec3>>): FloatArray {
            val out = ArrayList<Vec3>()
            for (line in polylines) for ((a, b) in line.zipWithNext()) {
                val steps = ceil(acos((a dot b).coerceIn(-1.0, 1.0)) / (2 * DEG)).toInt().coerceAtLeast(1)
                var previous = a
                for (s in 1..steps) {
                    val f = s.toDouble() / steps
                    val next = (a * (1 - f) + b * f).normalized()
                    out += previous
                    out += next
                    previous = next
                }
            }
            return FloatArray(out.size * 3).also { array -> out.forEachIndexed { i, v -> array.put(i, v) } }
        }

        private fun FloatArray.put(index: Int, v: Vec3) {
            this[index * 3] = v.x.toFloat()
            this[index * 3 + 1] = v.y.toFloat()
            this[index * 3 + 2] = v.z.toFloat()
        }
    }
}
