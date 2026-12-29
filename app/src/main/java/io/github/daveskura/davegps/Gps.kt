package io.github.daveskura.davegps

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.OnNmeaMessageListener
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.AtomicFile
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import java.io.File
import java.io.IOException
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The receiver itself, shared by the screen and the trail-recording service.
 * Everything here runs on the main thread. [version] changes whenever there is something new to draw.
 */
@SuppressLint("StaticFieldLeak") // holds only the application context
object Gps {
    private const val TAG = "DaveGPS"
    private const val TRAIL_STEP_M = 5.0
    private const val MAX_TRAIL_POINTS = 50_000

    var version by mutableIntStateOf(0)
        private set

    var fix: Fix? = null
        private set
    var sats: List<Sat> = emptyList()
        private set

    /** Direction the top of the phone points, from true north. */
    var heading: Double? = null
        private set
    var compassUnsure = false
        private set
    var recording = false
        private set
    var trip = Trip()
        private set
    val places = mutableListOf<Place>()
    val trail = ArrayList<TrailPoint>()

    private lateinit var context: Context
    private lateinit var prefs: SharedPreferences
    private lateinit var locations: LocationManager
    private lateinit var sensors: SensorManager
    private val handler = Handler(Looper.getMainLooper())
    private val trailFile get() = File(context.filesDir, "trail.csv")
    private val placesFile get() = AtomicFile(File(context.filesDir, "places.csv"))

    private var ready = false
    private var screenOn = false
    private var listening = false
    private var sensing = false
    private var newSegment = true
    private var seaLevel = 0.0
    private var seaLevelAt = 0L
    private var tripSavedAt = 0L
    private var declination = 0f
    private var hasCompass = false
    private var hx = 0.0
    private var hy = 0.0

    fun changed() {
        version++
    }

    fun init(c: Context) {
        if (ready) return
        ready = true
        context = c.applicationContext
        prefs = context.getSharedPreferences("davegps", Context.MODE_PRIVATE)
        locations = context.getSystemService(LocationManager::class.java)
        sensors = context.getSystemService(SensorManager::class.java)
        trip = Trip(
            prefs.getFloat("tripDistance", 0f).toDouble(),
            prefs.getLong("tripMoving", 0),
            prefs.getFloat("tripMax", 0f).toDouble(),
        )
        load()
    }

    // ---- settings -----------------------------------------------------------------------------

    var metric: Boolean
        get() = prefs.getBoolean("metric", true)
        set(v) = prefs.edit { putBoolean("metric", v) }.also { changed() }

    var keepScreenOn: Boolean
        get() = prefs.getBoolean("keepOn", true)
        set(v) = prefs.edit { putBoolean("keepOn", v) }.also { changed() }

    var coordFormat: CoordFormat
        get() = CoordFormat.entries[prefs.getInt("coords", 0)]
        set(v) = prefs.edit { putInt("coords", v.ordinal) }.also { changed() }

    var target: Place?
        get() = prefs.getString("target", null)?.let(::parsePlace)
        set(v) = prefs.edit { putString("target", v?.let(::formatPlace)) }.also { changed() }

    // ---- status -------------------------------------------------------------------------------

    val hasPermission
        get() = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
    val hasReceiver get() = LocationManager.GPS_PROVIDER in locations.allProviders
    val switchedOn get() = locations.isProviderEnabled(LocationManager.GPS_PROVIDER)

    /** True while positions are arriving; false means [fix], if any, is out of date. */
    val live: Boolean
        get() = fix?.let { SystemClock.elapsedRealtime() - it.elapsedMs < 10_000 } ?: false

    // ---- turning on and off -------------------------------------------------------------------

    fun setScreenOn(on: Boolean) {
        screenOn = on
        if (!on) saveTrip()
        update()
    }

    fun setRecording(on: Boolean) {
        if (on && !recording) newSegment = true
        recording = on
        update()
    }

    /** Start or stop the hardware to match who needs it. Safe to call at any time. */
    @SuppressLint("MissingPermission") // checked through hasPermission
    fun update() {
        val want = (screenOn || recording) && hasPermission && hasReceiver
        if (want && !listening) {
            listening = true
            if (fix == null) {
                locations.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.let { fix = toFix(it) }
            }
            locations.requestLocationUpdates(
                LocationManager.GPS_PROVIDER, 1000, 0f, onLocation, Looper.getMainLooper()
            )
            locations.registerGnssStatusCallback(onSatellites, handler)
            locations.addNmeaListener(onNmea, handler)
        } else if (!want && listening) {
            listening = false
            locations.removeUpdates(onLocation)
            locations.unregisterGnssStatusCallback(onSatellites)
            locations.removeNmeaListener(onNmea)
            sats = emptyList()
            trip.pause()
            saveTrip()
        }

        if (screenOn && !sensing) {
            sensing = true
            val sensor = sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
                ?: sensors.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR)
            hasCompass = sensor != null &&
                sensors.registerListener(onSensor, sensor, SensorManager.SENSOR_DELAY_UI)
        } else if (!screenOn && sensing) {
            sensing = false
            sensors.unregisterListener(onSensor)
        }
        changed()
    }

    // ---- incoming data ------------------------------------------------------------------------

    private fun toFix(l: Location): Fix {
        val fresh = SystemClock.elapsedRealtime() - seaLevelAt < 3000
        return Fix(
            lat = l.latitude,
            lon = l.longitude,
            altitude = if (!l.hasAltitude()) null else if (fresh) seaLevel else l.altitude,
            speed = if (l.hasSpeed()) l.speed else 0f,
            course = if (l.hasBearing()) l.bearing else null,
            accuracy = if (l.hasAccuracy()) l.accuracy else 100f,
            timeMs = l.time,
            elapsedMs = l.elapsedRealtimeNanos / 1_000_000,
        )
    }

    // Every method is written out because old Android versions have no default versions of them.
    private val onLocation = object : LocationListener {
        override fun onLocationChanged(l: Location) {
            val f = toFix(l)
            fix = f
            declination = GeomagneticField(
                l.latitude.toFloat(), l.longitude.toFloat(), l.altitude.toFloat(), l.time
            ).declination
            if (!hasCompass && f.course != null && f.speed > 0.5f) heading = f.course.toDouble()
            trip.add(f)
            if (recording) addToTrail(f)
            if (f.elapsedMs - tripSavedAt >= 10_000) saveTrip()
            changed()
        }

        override fun onProviderEnabled(provider: String) = changed()
        override fun onProviderDisabled(provider: String) = changed()

        @Deprecated("Still called by Android 9 and older")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    }

    private val onSatellites = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(s: GnssStatus) {
            sats = List(s.satelliteCount) {
                Sat(s.getAzimuthDegrees(it), s.getElevationDegrees(it), s.getCn0DbHz(it), s.usedInFix(it))
            }.filter { it.signal > 0 }.sortedByDescending { it.signal }
            changed()
        }
    }

    // Android's own altitude can be tens of metres off sea level; the receiver's sentence is not.
    private val onNmea = OnNmeaMessageListener { message, _ ->
        seaLevelAltitude(message)?.let {
            seaLevel = it
            seaLevelAt = SystemClock.elapsedRealtime()
        }
    }

    private val onSensor = object : SensorEventListener {
        private val matrix = FloatArray(9)
        private val angles = FloatArray(3)

        override fun onSensorChanged(e: SensorEvent) {
            SensorManager.getRotationMatrixFromVector(matrix, e.values.copyOf(minOf(4, e.values.size)))
            SensorManager.getOrientation(matrix, angles)
            // Smooth as a vector so that turning through north does not spin the needle round.
            hx += (cos(angles[0].toDouble()) - hx) * 0.25
            hy += (sin(angles[0].toDouble()) - hy) * 0.25
            val new = norm360(Math.toDegrees(atan2(hy, hx)) + declination)
            if (heading?.roundToInt() != new.roundToInt()) {
                heading = new
                changed()
            }
        }

        override fun onAccuracyChanged(s: Sensor, accuracy: Int) {
            compassUnsure = accuracy <= SensorManager.SENSOR_STATUS_ACCURACY_LOW
            changed()
        }
    }

    // ---- trail, trip and places ---------------------------------------------------------------

    /** Where the most recent recording began. */
    val trailStart: Place?
        get() = trail.lastOrNull { it.startsSegment }?.let { Place("TRAIL START", it.lat, it.lon) }

    private fun addToTrail(f: Fix) {
        if (f.accuracy > Trip.MAX_ACCURACY_M) return
        val last = trail.lastOrNull()
        if (!newSegment && last != null &&
            distanceM(last.lat, last.lon, f.lat, f.lon) < TRAIL_STEP_M
        ) return
        val p = TrailPoint(f.lat, f.lon, f.timeMs, newSegment)
        newSegment = false
        trail.add(p)
        if (trail.size > MAX_TRAIL_POINTS) trail.subList(0, MAX_TRAIL_POINTS / 10).clear()
        saving { trailFile.appendText("${p.lat},${p.lon},${p.timeMs},${if (p.startsSegment) 1 else 0}\n") }
    }

    fun clearTrail() {
        trail.clear()
        newSegment = true
        saving { trailFile.writeText("") }
        changed()
    }

    fun resetTrip() {
        trip = Trip()
        saveTrip()
        changed()
    }

    private fun saveTrip() {
        tripSavedAt = SystemClock.elapsedRealtime()
        prefs.edit {
            putFloat("tripDistance", trip.distance.toFloat())
            putLong("tripMoving", trip.movingMs)
            putFloat("tripMax", trip.maxSpeed.toFloat())
        }
    }

    /** Saves the current position, or returns null if there is no up-to-date one. */
    fun mark(): Place? = fix?.takeIf { live }?.let { addPlace("", it.lat, it.lon) }

    /** Adds a place at the top of the list, under the next free number if it has no name. */
    fun addPlace(name: String, lat: Double, lon: Double): Place {
        val label = cleanName(name).ifEmpty {
            generateSequence(1) { it + 1 }
                .map { it.toString().padStart(3, '0') }
                .first { n -> places.none { it.name == n } }
        }
        return Place(label, lat, lon).also {
            places.add(0, it)
            savePlaces()
        }
    }

    fun rename(old: Place, name: String) {
        val clean = cleanName(name)
        val i = places.indexOf(old)
        if (clean.isEmpty() || i < 0) return
        val new = old.copy(name = clean)
        places[i] = new
        if (target == old) target = new
        savePlaces()
    }

    fun delete(place: Place) {
        places.remove(place)
        if (target == place) target = null
        savePlaces()
    }

    fun cleanName(s: String) =
        s.uppercase().filter { Font.has(it) && it != ',' }.trim().take(10)

    private fun savePlaces() {
        saving {
            val out = placesFile.startWrite()
            try {
                out.write(places.joinToString("\n", transform = ::formatPlace).toByteArray())
                placesFile.finishWrite(out)
            } catch (e: IOException) {
                placesFile.failWrite(out)
                throw e
            }
        }
        changed()
    }

    private fun load() {
        try {
            if (placesFile.baseFile.exists()) {
                placesFile.readFully().decodeToString().lines().mapNotNullTo(places, ::parsePlace)
            }
            if (trailFile.exists()) trailFile.forEachLine { line ->
                val p = line.split(',')
                val lat = p[0].toDoubleOrNull()
                val lon = p.getOrNull(1)?.toDoubleOrNull()
                val time = p.getOrNull(2)?.toLongOrNull()
                if (p.size == 4 && lat != null && lon != null && time != null) {
                    trail.add(TrailPoint(lat, lon, time, p[3] == "1"))
                }
            }
            if (trail.size > MAX_TRAIL_POINTS) trail.subList(0, trail.size - MAX_TRAIL_POINTS).clear()
        } catch (e: IOException) {
            Log.e(TAG, "Could not read saved data", e)
        }
    }

    /** A full disk should not take the navigator down while someone is out walking. */
    private inline fun saving(block: () -> Unit) {
        try {
            block()
        } catch (e: IOException) {
            Log.e(TAG, "Could not save", e)
        }
    }

    private fun formatPlace(p: Place) = "${p.name},${p.lat},${p.lon}"

    private fun parsePlace(s: String): Place? {
        val p = s.split(',')
        if (p.size != 3) return null
        return Place(p[0], p[1].toDoubleOrNull() ?: return null, p[2].toDoubleOrNull() ?: return null)
    }
}
