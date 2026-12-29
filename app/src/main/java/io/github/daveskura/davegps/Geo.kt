package io.github.daveskura.davegps

import java.net.URLDecoder
import java.util.Locale
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

const val EARTH_RADIUS_M = 6371008.8

data class Fix(
    val lat: Double,
    val lon: Double,
    val altitude: Double?,
    val speed: Float,
    val course: Float?,
    val accuracy: Float,
    val timeMs: Long,
    val elapsedMs: Long,
)

data class Sat(val azimuth: Float, val elevation: Float, val signal: Float, val used: Boolean)

data class Place(val name: String, val lat: Double, val lon: Double)

data class TrailPoint(val lat: Double, val lon: Double, val timeMs: Long, val startsSegment: Boolean)

enum class CoordFormat(val label: String) { MINUTES("DEG MIN"), SECONDS("DMS"), DECIMAL("DECIMAL") }

/** Great-circle distance in metres. */
fun distanceM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val p1 = Math.toRadians(lat1)
    val p2 = Math.toRadians(lat2)
    val a = sin((p2 - p1) / 2)
    val b = sin(Math.toRadians(lon2 - lon1) / 2)
    return 2 * EARTH_RADIUS_M * asin(min(1.0, sqrt(a * a + cos(p1) * cos(p2) * b * b)))
}

/** Initial bearing from point 1 to point 2, degrees from true north, 0 until 360. */
fun bearingDeg(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val p1 = Math.toRadians(lat1)
    val p2 = Math.toRadians(lat2)
    val d = Math.toRadians(lon2 - lon1)
    return norm360(Math.toDegrees(atan2(sin(d) * cos(p2), cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(d))))
}

fun norm360(d: Double): Double = ((d % 360) + 360) % 360

private fun f(pattern: String, vararg a: Any) = String.format(Locale.US, pattern, *a)

fun formatDegrees(d: Double): String = f("%03d°", norm360(d).roundToInt() % 360)

fun formatDistance(m: Double, metric: Boolean): String {
    if (metric && m < 999.5) return f("%.0fM", m)
    if (!metric && m * 3.28084 < 999.5) return f("%.0fFT", m * 3.28084)
    val big = if (metric) m / 1000 else m / 1609.344
    val unit = if (metric) "KM" else "MI"
    return when {
        big < 9.995 -> f("%.2f", big)
        big < 99.95 -> f("%.1f", big)
        else -> f("%.0f", big)
    } + unit
}

fun formatSpeed(mps: Double, metric: Boolean): String {
    val v = mps * if (metric) 3.6 else 2.236936
    return if (v < 99.95) f("%.1f", v) else f("%.0f", v)
}

fun speedUnit(metric: Boolean) = if (metric) "KM/H" else "MPH"

fun formatAltitude(m: Double?, metric: Boolean): String = when {
    m == null -> "----"
    metric -> "${m.roundToInt()}M"
    else -> "${(m * 3.28084).roundToInt()}FT"
}

fun formatDuration(ms: Long): String {
    val s = ms / 1000
    return f("%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
}

fun formatCoord(value: Double, isLat: Boolean, format: CoordFormat): String {
    val hemi = if (isLat) (if (value < 0) "S" else "N") else (if (value < 0) "W" else "E")
    val degPattern = if (isLat) "%02d" else "%03d"
    val v = abs(value)
    // Work in the smallest displayed unit so that rounding carries (never shows 60 minutes).
    return when (format) {
        CoordFormat.DECIMAL -> f("%s %.5f°", hemi, v)
        CoordFormat.MINUTES -> {
            val t = (v * 60_000).roundToLong()
            f("%s $degPattern°%02d.%03d'", hemi, t / 60_000, t / 1000 % 60, t % 1000)
        }
        CoordFormat.SECONDS -> {
            val t = (v * 36_000).roundToLong()
            f("%s $degPattern°%02d'%02d.%d\"", hemi, t / 36_000, t / 600 % 60, t / 10 % 60, t % 10)
        }
    }
}

/** Offset in metres (east, north) of a point from a centre; good at map-screen distances. */
fun offsetM(lat0: Double, lon0: Double, lat: Double, lon: Double): Pair<Double, Double> {
    var dLon = lon - lon0
    dLon -= 360 * floor((dLon + 180) / 360)
    return Pair(
        Math.toRadians(dLon) * EARTH_RADIUS_M * cos(Math.toRadians(lat0)),
        Math.toRadians(lat - lat0) * EARTH_RADIUS_M,
    )
}

/** Height above sea level from an NMEA GGA sentence, or null if it is another sentence or has no fix. */
fun seaLevelAltitude(nmea: String): Double? {
    if (nmea.length < 6 || nmea[0] != '$' || nmea.substring(3, 6) != "GGA") return null
    val parts = nmea.split(',')
    if (parts.size < 10 || parts[6].isEmpty() || parts[6] == "0") return null
    return parts[9].toDoubleOrNull()
}

/** Adds up distance, moving time and top speed, ignoring the wobble of a stationary GPS. */
class Trip(var distance: Double = 0.0, var movingMs: Long = 0, var maxSpeed: Double = 0.0) {
    private var anchor: Fix? = null
    private var last: Fix? = null

    val average: Double get() = if (movingMs > 0) distance / (movingMs / 1000.0) else 0.0

    fun add(fix: Fix) {
        if (fix.accuracy > MAX_ACCURACY_M) return
        val a = anchor
        if (a == null) {
            anchor = fix
        } else {
            val d = distanceM(a.lat, a.lon, fix.lat, fix.lon)
            if (d >= maxOf(5.0, fix.accuracy / 2.0)) {
                // Faster than any airliner means the receiver corrected itself, not that we moved.
                if (d <= (fix.elapsedMs - a.elapsedMs) / 1000.0 * MAX_SPEED_MPS) distance += d
                anchor = fix
            }
        }
        val dt = fix.elapsedMs - (last?.elapsedMs ?: fix.elapsedMs)
        if (fix.speed > 0.5f) {
            if (dt in 1..10_000) movingMs += dt
            if (fix.speed > maxSpeed) maxSpeed = fix.speed.toDouble()
        }
        last = fix
    }

    /** Forget the last position so time spent switched off is not counted as travel. */
    fun pause() {
        anchor = null
        last = null
    }

    companion object {
        const val MAX_ACCURACY_M = 30f
        private const val MAX_SPEED_MPS = 350.0
    }
}

/**
 * Reads a typed or pasted position: "45.4215, -75.6972", "N 45 25.290 W 75 41.832",
 * "45°25'17.4"N 75°41'49.9"W" and similar. Null if it is incomplete, out of range or ambiguous.
 */
fun parsePosition(input: String): Pair<Double, Double>? {
    val s = input.trim().uppercase().replace('−', '-')
    if (!s.matches(Regex("""[-+0-9.,;:NSEW\s°º'"′″’”]+"""))) return null
    val letters = s.filter { it in "NSEW" }
    val parts: List<String> = when (letters.length) {
        0 -> {
            val byComma = s.split(',')
            val words = s.split(Regex("""\s+"""))
            when {
                byComma.size == 2 -> byComma
                byComma.size > 2 || words.size % 2 != 0 -> return null
                else -> words.chunked(words.size / 2) { it.joinToString(" ") }
            }
        }
        2 -> {
            if (Regex("""\d,\d""").containsMatchIn(s)) return null // a decimal comma, probably
            val pieces = s.split('N', 'S', 'E', 'W')
            // Letters come either before both numbers or after both.
            val blank = if (s[0] in "NSEW") 0 else 2
            if (pieces[blank].any { it.isDigit() }) return null
            pieces.filterIndexed { i, _ -> i != blank }
        }
        else -> return null
    }
    val values = parts.map { parseAngle(it, signed = letters.isEmpty()) ?: return null }
    val signed = values.mapIndexed { i, v -> if (letters.getOrNull(i) in listOf('S', 'W')) -v else v }
    val latFirst = letters.isEmpty() || letters[0] in "NS"
    if (letters.isNotEmpty() && (letters[1] in "NS") == latFirst) return null
    val (lat, lon) = if (latFirst) signed else signed.reversed()
    return if (abs(lat) <= 90 && abs(lon) <= 180) Pair(lat, lon) else null
}

/**
 * Reads a geo: link such as "geo:45.4215,-75.6972" or "geo:0,0?q=45.4215,-75.6972(Cabin)".
 * The name is empty if the link has none. Null if the link gives no coordinates, only an address
 * perhaps, which cannot be looked up without the internet.
 */
fun parseGeoLink(link: String): Place? {
    if (!link.startsWith("geo:", ignoreCase = true)) return null
    val path = link.drop(4).substringBefore('?').split(';')
    // Coordinates on anything but the usual WGS 84 (another planet, even) would be misread.
    if (path.drop(1).any { it.startsWith("crs=", true) && !it.equals("crs=wgs84", true) }) return null
    val query = link.substringAfter('?', "").split('&')
        .firstOrNull { it.startsWith("q=") }?.drop(2)?.let(::decodeUrl).orEmpty().trim()
    val hasName = query.endsWith(')') && '(' in query
    val name = if (hasName) query.substringAfter('(').dropLast(1).trim() else ""
    val asked = parsePosition(if (hasName) query.substringBefore('(') else query)
    // The path may have an altitude as a third number. By convention 0,0 there means "see the query".
    val centre = decodeUrl(path[0]).split(',').takeIf { it.size in 2..3 }
        ?.let { parsePosition(it[0] + "," + it[1]) }
        ?.takeIf { it.first != 0.0 || it.second != 0.0 }
    val (lat, lon) = asked ?: centre ?: return null
    return Place(name, lat, lon)
}

private fun decodeUrl(s: String): String = try {
    URLDecoder.decode(s, "UTF-8")
} catch (_: IllegalArgumentException) {
    s // a stray % sign
}

/** Degrees, optionally followed by minutes and seconds; only the last may have decimals. */
private fun parseAngle(text: String, signed: Boolean): Double? {
    val words = text.split(Regex("""[\s,;:°º'"′″’”]+""")).filter { it.isNotEmpty() }
    if (words.size !in 1..3) return null
    var total = 0.0
    words.forEachIndexed { i, w ->
        val pattern = (if (i == 0 && signed) "[-+]?" else "") + """\d+""" +
            if (i == words.lastIndex) """(\.\d*)?""" else ""
        if (!w.matches(Regex(pattern))) return null
        val v = abs(w.toDouble())
        if (i > 0 && v >= 60) return null
        total += v / listOf(1, 60, 3600)[i]
    }
    return if (words[0].startsWith("-")) -total else total
}
