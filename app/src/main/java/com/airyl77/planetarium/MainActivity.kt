package com.airyl77.planetarium

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import java.util.Date
import kotlin.math.abs
import kotlin.math.roundToInt

class MainActivity : Activity() {
    private lateinit var catalog: SkyCatalog
    private lateinit var sky: SkyView
    private lateinit var sensor: OrientationSensor
    private lateinit var places: PlaceProvider
    private lateinit var place: Place
    private lateinit var placeText: TextView
    private lateinit var directionText: TextView
    private lateinit var infoText: TextView
    private lateinit var followButton: ImageButton
    private var compassReliable = true

    private val prefs by lazy { getSharedPreferences("view", Context.MODE_PRIVATE) }
    private val dp by lazy { resources.displayMetrics.density }

    /** The sky turns slowly; once a second is enough when nobody is moving the view. */
    private val tick = object : Runnable {
        override fun run() {
            sky.invalidate()
            showPlace()
            showInfo()
            sky.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        catalog = SkyCatalog.load(assets)
        places = PlaceProvider(this)
        sky = SkyView(this, catalog)
        sky.contentDescription = getString(R.string.sky_description)
        sensor = OrientationSensor(
            this,
            displayRotation = { display.rotation },
            onOrientation = sky::onPhoneOrientation,
            onAccuracy = { compassReliable = it },
        )
        setContentView(buildLayout())

        // Called while drawing, when views must not be changed
        sky.onViewChanged = { directionText.post(::showDirection) }
        sky.onSelect = {
            sky.selected = it
            showInfo()
        }
        sky.onFollowChanged = ::onFollowChanged
        applyLayers(
            Layer.entries.filter { prefs.getBoolean(it.name, it.onByDefault) }.toSet(),
        )
        usePlace(places.load())
        savedInstanceState?.let {
            sky.camera.fovDeg = it.getDouble("fov")
            sky.camera.look(it.getDouble("az"), it.getDouble("alt"), 0.0)
        }
        sky.following = sensor.available && savedInstanceState?.getBoolean("following") != false
        onFollowChanged(sky.following)
        if (savedInstanceState == null && !places.hasPermission && place.source != Place.Source.MANUAL) {
            requestPermissions(arrayOf(PlaceProvider.PERMISSION), REQUEST_LOCATION)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putDouble("fov", sky.camera.fovDeg)
        outState.putDouble("az", sky.camera.azimuth)
        outState.putDouble("alt", sky.camera.altitude)
        outState.putBoolean("following", sky.following)
    }

    override fun onStart() {
        super.onStart()
        if (sky.following) sensor.start()
        if (places.hasPermission && place.source != Place.Source.MANUAL) locate(reportFailure = false)
        tick.run()
    }

    override fun onStop() {
        super.onStop()
        sensor.stop()
        places.cancel()
        sky.removeCallbacks(tick)
    }

    // ---- Place ----

    private fun usePlace(p: Place) {
        place = p
        sky.setPlace(p.latitude, p.longitude)
        sensor.setPlace(p.latitude, p.longitude)
        showPlace()
        showInfo()
    }

    private fun locate(reportFailure: Boolean) = places.locate { found ->
        if (found != null) {
            places.save(found)
            usePlace(found)
        } else if (reportFailure || place.source == Place.Source.DEFAULT) {
            toast(R.string.location_unavailable)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_LOCATION || grantResults.isEmpty()) return
        if (grantResults[0] == PackageManager.PERMISSION_GRANTED) locate(reportFailure = true)
        else toast(R.string.location_denied)
    }

    private fun showPlaceDialog() {
        fun field(hint: Int, value: Double) = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or
                InputType.TYPE_NUMBER_FLAG_SIGNED
            setHint(hint)
            contentDescription = getString(hint)
            setText(String.format(java.util.Locale.ROOT, "%.4f", value))
        }

        val latitude = field(R.string.latitude_hint, place.latitude)
        val longitude = field(R.string.longitude_hint, place.longitude)
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(24), px(8), px(24), 0)
            for ((label, input) in listOf(R.string.latitude_hint to latitude, R.string.longitude_hint to longitude)) {
                addView(TextView(context).apply { setText(label) })
                addView(input)
            }
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.location)
            .setView(form)
            .setPositiveButton(R.string.use_these) { _, _ ->
                val lat = latitude.text.toString().toDoubleOrNull()?.takeIf { abs(it) <= 90 }
                val lon = longitude.text.toString().toDoubleOrNull()?.takeIf { abs(it) <= 180 }
                if (lat == null || lon == null) {
                    toast(R.string.location_invalid)
                } else {
                    places.cancel()
                    Place(lat, lon, Place.Source.MANUAL).let {
                        places.save(it)
                        usePlace(it)
                    }
                }
            }
            .setNeutralButton(R.string.use_current) { _, _ ->
                if (places.hasPermission) locate(reportFailure = true)
                else requestPermissions(arrayOf(PlaceProvider.PERMISSION), REQUEST_LOCATION)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // ---- View options ----

    private fun onFollowChanged(following: Boolean) {
        followButton.isSelected = following
        followButton.setColorFilter(if (following) ACCENT else Color.WHITE)
        followButton.contentDescription = getString(if (following) R.string.follow_on else R.string.follow_off)
        sensor.stop()
        if (following) sensor.start()
    }

    private fun toggleFollow() {
        if (!sensor.available) toast(R.string.no_sensor) else sky.following = !sky.following
    }

    private fun applyLayers(layers: Set<Layer>) {
        sky.renderer.layers = layers
        sky.invalidate()
        // Night vision: keep only a red image of the whole screen
        val root = sky.parent as View
        if (Layer.NIGHT in layers) {
            val red = ColorMatrix(
                floatArrayOf(
                    0.35f, 0.45f, 0.2f, 0f, 0f,
                    0f, 0f, 0f, 0f, 0f,
                    0f, 0f, 0f, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f,
                ),
            )
            root.setLayerType(View.LAYER_TYPE_HARDWARE, Paint().apply { colorFilter = ColorMatrixColorFilter(red) })
        } else {
            root.setLayerType(View.LAYER_TYPE_NONE, null)
        }
    }

    private fun showLayersDialog() {
        val all = Layer.entries
        AlertDialog.Builder(this)
            .setTitle(R.string.layers)
            .setMultiChoiceItems(
                all.map { getString(it.labelRes) }.toTypedArray(),
                all.map { it in sky.renderer.layers }.toBooleanArray(),
            ) { _, i, on ->
                prefs.edit().putBoolean(all[i].name, on).apply()
                applyLayers(if (on) sky.renderer.layers + all[i] else sky.renderer.layers - all[i])
            }
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    // ---- Search ----

    private val search by lazy {
        SkySearch(
            catalog,
            resources.getStringArray(R.array.bodies).toList(),
            SkySearch.Kinds(getString(R.string.solar_system), getString(R.string.constellation), getString(R.string.star)),
        )
    }

    private fun showSearchDialog() {
        val results = object : ArrayAdapter<SearchResult>(this, android.R.layout.simple_list_item_2, android.R.id.text1) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                super.getView(position, convertView, parent).also {
                    val result = getItem(position)!!
                    it.findViewById<TextView>(android.R.id.text1).text = result.name
                    it.findViewById<TextView>(android.R.id.text2).text = result.detail
                }
        }
        results.addAll(search.find(""))
        val input = EditText(this).apply {
            id = R.id.search_input
            setHint(R.string.search_hint)
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_SEARCH
        }
        val nothing = TextView(this).apply {
            setText(R.string.search_nothing)
            setPadding(px(4), px(16), 0, px(16))
        }
        val list = ListView(this).apply {
            id = R.id.search_results
            adapter = results
            emptyView = nothing
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(20), px(16), px(20), 0)
            addView(input)
            addView(nothing)
            addView(list, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        }
        val dialog = AlertDialog.Builder(this)
            .setView(content)
            .setNegativeButton(android.R.string.cancel, null)
            .create()

        fun choose(position: Int) {
            if (position >= results.count) return
            dialog.dismiss()
            sky.show(results.getItem(position)!!.target)
            showInfo()
        }
        list.setOnItemClickListener { _, _, position, _ -> choose(position) }
        input.setOnEditorActionListener { _, _, _ ->
            choose(0)
            true
        }
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable) {
                results.clear()
                results.addAll(search.find(s.toString()))
                list.setSelection(0)
            }
        })
        dialog.window!!.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE,
        )
        dialog.show()
        input.requestFocus()
    }

    // ---- Text ----

    private fun showPlace() {
        val coordinates = getString(
            R.string.coordinates,
            abs(place.latitude), getString(if (place.latitude >= 0) R.string.north else R.string.south),
            abs(place.longitude), getString(if (place.longitude >= 0) R.string.east else R.string.west),
        )
        val time = DateFormat.getTimeFormat(this).format(Date())
        placeText.text = when (place.source) {
            Place.Source.DEFAULT -> getString(R.string.place_default, time)
            Place.Source.DEVICE -> getString(R.string.place_device, coordinates, time)
            Place.Source.MANUAL -> getString(R.string.place_manual, coordinates, time)
        }
    }

    private fun compassName(azimuthDeg: Double) =
        resources.getStringArray(R.array.compass)[(azimuthDeg / 45).roundToInt() % 8]

    private fun showDirection() {
        val camera = sky.camera
        val azimuth = camera.azimuth / DEG
        val line = getString(
            R.string.direction, compassName(azimuth), azimuth.roundToInt() % 360,
            (camera.altitude / DEG).roundToInt(), camera.fovDeg,
        )
        val full = if (sky.following && !compassReliable) "$line\n${getString(R.string.calibrate)}" else line
        // Changing the text triggers a layout pass, so only do it when needed
        if (directionText.text.toString() != full) directionText.text = full
    }

    private fun showInfo() {
        val target = sky.selected
        infoText.visibility = if (target == null) View.GONE else View.VISIBLE
        if (target == null) return
        val moment = sky.moment()
        val direction = sky.renderer.direction(target, moment)
        val title: String
        val detail: String
        val magnitude: Double?
        when (target) {
            is Target.Star -> {
                title = catalog.starLabel(target.index)
                detail = listOfNotNull(
                    getString(R.string.star),
                    catalog.starDesignation[target.index].takeIf { it != title },
                    "HIP ${catalog.starHip[target.index]}".takeIf { it != title },
                ).joinToString(" · ")
                magnitude = catalog.starMagnitude[target.index].toDouble()
            }
            is Target.DeepSky -> {
                title = target.item.commonName.ifEmpty { target.item.id }
                detail = listOf(target.item.type, target.item.id).joinToString(" · ")
                magnitude = target.item.magnitude
            }
            is Target.Constellation -> {
                title = target.label.name
                detail = getString(R.string.constellation)
                magnitude = null
            }
            is Target.SolarSystem -> {
                val b = moment.bodies.first { it.body == target.body }
                title = resources.getStringArray(R.array.bodies)[target.body.ordinal]
                val distance = if (b.body == Body.MOON) getString(R.string.distance_km, b.distanceKm)
                else getString(R.string.distance_au, b.distanceKm / SolarSystem.AU_KM)
                detail = if (b.body == Body.SUN) distance
                else "$distance · ${getString(R.string.illuminated, (b.illuminatedFraction * 100).roundToInt())}"
                magnitude = b.magnitude
            }
        }
        val world = moment.toWorld * direction
        val azimuth = Astronomy.azimuthDeg(world)
        val lines = listOfNotNull(
            title,
            detail,
            magnitude?.let { getString(R.string.magnitude, it) },
            getString(R.string.position, world.latitudeDeg, azimuth, compassName(azimuth)) +
                if (world.z < 0) " · ${getString(R.string.below_horizon)}" else "",
            getString(R.string.equatorial, direction.longitudeDeg / 15, direction.latitudeDeg),
        )
        infoText.text = lines.joinToString("\n")
    }

    private fun toast(message: Int) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    // ---- Layout ----

    private fun px(dips: Int) = (dips * dp).roundToInt()

    private fun panel(radius: Int) = GradientDrawable().apply {
        setColor(0xb3141b2b.toInt())
        cornerRadius = radius * dp
    }

    private fun label(sizeSp: Float) = TextView(this).apply {
        setTextColor(0xffe6ebf5.toInt())
        textSize = sizeSp
        background = panel(12)
        setPadding(px(12), px(8), px(12), px(8))
    }

    private fun button(icon: Int, description: Int, action: () -> Unit) = ImageButton(this).apply {
        setImageResource(icon)
        contentDescription = getString(description)
        // The gap between buttons is part of their 48dp touch area, so six of them fit on a 320dp screen
        background = InsetDrawable(panel(24), px(3))
        setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(px(48), px(48))
    }

    private fun buildLayout(): View {
        placeText = label(13f).apply { setOnClickListener { showPlaceDialog() } }
        directionText = label(13f)
        infoText = label(14f).apply { visibility = View.GONE }
        followButton = button(R.drawable.ic_explore, R.string.follow_off, ::toggleFollow)

        fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun wrap() = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { bottomMargin = px(6) }

        val top = column().apply {
            addView(placeText, wrap())
            addView(directionText, wrap())
        }
        val buttons = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            addView(followButton)
            addView(button(R.drawable.ic_search, R.string.search, ::showSearchDialog))
            addView(button(R.drawable.ic_zoom_out, R.string.zoom_out) { sky.zoomBy(1 / 1.6) })
            addView(button(R.drawable.ic_zoom_in, R.string.zoom_in) { sky.zoomBy(1.6) })
            addView(button(R.drawable.ic_layers, R.string.layers, ::showLayersDialog))
            addView(button(R.drawable.ic_place, R.string.location, ::showPlaceDialog))
        }
        val bottom = column().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            addView(infoText, wrap())
            addView(buttons)
        }
        val overlay = FrameLayout(this).apply {
            addView(top, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.START))
            addView(bottom, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
            setOnApplyWindowInsetsListener { v, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(bars.left + px(12), bars.top + px(8), bars.right + px(12), bars.bottom + px(12))
                insets
            }
        }
        return FrameLayout(this).apply {
            addView(sky, MATCH_PARENT, MATCH_PARENT)
            addView(overlay, MATCH_PARENT, MATCH_PARENT)
        }
    }

    private companion object {
        const val REQUEST_LOCATION = 1
        const val ACCENT = 0xffffb35c.toInt()
    }
}
