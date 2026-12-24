package com.airyl77.planetarium

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal

/** @property source how the position became known, for display. */
data class Place(val latitude: Double, val longitude: Double, val source: Source) {
    enum class Source { DEFAULT, DEVICE, MANUAL }
}

/** Remembers the observing place and asks the device for the current one. Approximate location is plenty. */
class PlaceProvider(private val context: Context) {
    private val prefs = context.getSharedPreferences("place", Context.MODE_PRIVATE)
    private val manager = context.getSystemService(LocationManager::class.java)
    private var pending: CancellationSignal? = null

    val hasPermission
        get() = context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    fun load(): Place {
        val source = Place.Source.entries.find { it.name == prefs.getString("source", null) } ?: return GREENWICH
        return Place(prefs.getFloat("lat", 0f).toDouble(), prefs.getFloat("lon", 0f).toDouble(), source)
    }

    fun save(place: Place) = prefs.edit()
        .putString("source", place.source.name)
        .putFloat("lat", place.latitude.toFloat())
        .putFloat("lon", place.longitude.toFloat())
        .apply()

    /** Reports the last known position at once if there is one, then a fresh fix; null if none can be had. */
    @SuppressLint("MissingPermission") // guarded by hasPermission
    fun locate(onResult: (Place?) -> Unit) {
        cancel()
        val provider = PROVIDERS.firstOrNull { manager.hasProvider(it) && manager.isProviderEnabled(it) }
        if (!hasPermission || provider == null) return onResult(null)
        val last = manager.getLastKnownLocation(provider)
        last?.let { onResult(it.toPlace()) }
        val signal = CancellationSignal().also { pending = it }
        manager.getCurrentLocation(provider, signal, context.mainExecutor) { fix ->
            if (signal.isCanceled) return@getCurrentLocation
            if (fix != null) onResult(fix.toPlace()) else if (last == null) onResult(null)
        }
    }

    fun cancel() {
        pending?.cancel()
        pending = null
    }

    private fun Location.toPlace() = Place(latitude, longitude, Place.Source.DEVICE)

    companion object {
        const val PERMISSION = Manifest.permission.ACCESS_COARSE_LOCATION
        val GREENWICH = Place(51.4769, 0.0, Place.Source.DEFAULT)
        private val PROVIDERS =
            listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
    }
}
