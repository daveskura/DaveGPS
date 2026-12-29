package io.github.daveskura.davegps

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private const val TOP = 11
private const val MID = Lcd.W / 2
private const val BAR = 30

fun drawScreen(lcd: Lcd, device: Device) {
    val trouble = device.trouble
    if (trouble != null && device.page != Page.SETUP) {
        trouble.lines.forEachIndexed { i, s -> lcd.textCentered(48 + i * 11, s) }
    } else {
        when (device.page) {
            Page.SATELLITES -> satellites(lcd)
            Page.MAP -> map(lcd, device)
            Page.COMPASS -> compass(lcd)
            Page.TRIP -> trip(lcd)
            Page.PLACES -> places(lcd, device)
            Page.SETUP -> list(lcd, device.items(), device.selected, TOP + 3, 13)
        }
    }
    header(lcd, device.page.title)
    device.popup?.let { popup(lcd, it) }
}

private fun header(lcd: Lcd, title: String) {
    lcd.fill(0, 0, Lcd.W, TOP - 1)
    lcd.text(2, 1, title, c = 0)
    lcd.textRight(Lcd.W - 2, 1, SimpleDateFormat("HH:mm", Locale.US).format(Date()), c = 0)
    if (Gps.recording) lcd.text(64, 1, "REC", c = 0)
}

private fun satellites(lcd: Lcd) {
    val fix = Gps.fix
    val metric = Gps.metric
    lcd.textCentered(
        14,
        when {
            fix != null && Gps.live ->
                (if (fix.altitude != null) "3D FIX ±" else "2D FIX ±") + formatDistance(fix.accuracy.toDouble(), metric)
            fix != null -> "SIGNAL LOST"
            else -> "SEARCHING SKY" + ".".repeat((System.currentTimeMillis() / 1000 % 4).toInt())
        }
    )
    val cy = 58
    val r = 32
    lcd.circle(MID, cy, r)
    lcd.circle(MID, cy, r / 2, 1)
    lcd.line(MID.toDouble(), (cy - r).toDouble(), MID.toDouble(), (cy + r).toDouble(), 1)
    lcd.line((MID - r).toDouble(), cy.toDouble(), (MID + r).toDouble(), cy.toDouble(), 1)
    lcd.text(MID - 2, cy - r + 2, "N")
    for (s in Gps.sats) {
        val d = (90 - s.elevation) / 90.0 * r
        val a = Math.toRadians(s.azimuth.toDouble())
        val x = MID + (d * sin(a)).roundToInt()
        val y = cy - (d * cos(a)).roundToInt()
        if (s.used) lcd.fill(x - 2, y - 2, 5, 5) else {
            lcd.fill(x - 1, y - 1, 3, 3, 0)
            lcd.box(x - 2, y - 2, 5, 5, 2)
        }
    }
    // Strongest signals first; solid bars are the satellites in use.
    lcd.fill(3, 118, 114, 1)
    Gps.sats.take(19).forEachIndexed { i, s ->
        val h = (s.signal / 50 * 22).roundToInt().coerceIn(1, 23)
        if (s.used) lcd.fill(3 + i * 6, 118 - h, 5, h) else lcd.box(3 + i * 6, 118 - h, 5, h, 2)
    }
    if (fix != null) {
        lcd.textCentered(121, formatCoord(fix.lat, true, Gps.coordFormat))
        lcd.textCentered(130, formatCoord(fix.lon, false, Gps.coordFormat))
    } else {
        lcd.textCentered(121, "GO OUTSIDE WITH A")
        lcd.textCentered(130, "CLEAR VIEW OF SKY")
    }
    lcd.textCentered(140, "USING ${Gps.sats.count { it.used }} OF ${Gps.sats.size} SATS", c = 2)
}

private fun map(lcd: Lcd, device: Device) {
    val bottom = Lcd.H - 11
    val cy = (TOP + bottom) / 2
    val scale = Device.SCALES[device.zoom].let { if (Gps.metric) it.first else it.second }
    val perPixel = scale.metres / BAR
    val last = Gps.trail.lastOrNull()
    val lat0 = Gps.fix?.lat ?: last?.lat
    val lon0 = Gps.fix?.lon ?: last?.lon
    if (lat0 == null || lon0 == null) {
        lcd.textCentered(66, "WAITING FOR")
        lcd.textCentered(77, "POSITION")
    } else {
        lcd.clip(TOP, bottom)
        fun at(lat: Double, lon: Double): Pair<Double, Double> {
            val (e, n) = offsetM(lat0, lon0, lat, lon)
            return Pair(MID + e / perPixel, cy - n / perPixel)
        }
        var from: Pair<Double, Double>? = null
        for (p in Gps.trail) {
            val to = at(p.lat, p.lon)
            val f = from
            if (f != null && !p.startsSegment) lcd.line(f.first, f.second, to.first, to.second, 2)
            from = to
        }
        val f = from
        if (Gps.recording && f != null) lcd.line(f.first, f.second, MID.toDouble(), cy.toDouble(), 2)

        val target = Gps.target
        if (target != null) {
            val (x, y) = at(target.lat, target.lon)
            lcd.line(MID.toDouble(), cy.toDouble(), x, y, 3, dash = 3)
        }
        for (p in listOfNotNull(target) + Gps.places) {
            val (dx, dy) = at(p.lat, p.lon)
            if (dx !in -5.0..Lcd.W + 5.0 || dy !in TOP - 5.0..bottom + 5.0) continue
            val x = dx.roundToInt()
            val y = dy.roundToInt()
            lcd.fill(x - 2, y - 2, 5, 5)
            lcd.px(x, y, 0)
            lcd.text(x + 5, y - 3, p.name)
        }
        arrow(lcd, MID, cy, Gps.heading ?: 0.0, 8.0)
        lcd.noClip()
        lcd.text(2, TOP + 2, "N")
        lcd.triangle(4.0, TOP + 11.0, 1.0, TOP + 16.0, 7.0, TOP + 16.0)
    }
    lcd.fill(0, bottom, Lcd.W, 1)
    lcd.fill(2, bottom + 6, BAR, 1)
    lcd.fill(2, bottom + 3, 1, 7)
    lcd.fill(1 + BAR, bottom + 3, 1, 7)
    lcd.text(35, bottom + 3, scale.label)
    lcd.textRight(Lcd.W - 1, bottom + 3, if (Gps.recording) "ENT:STOP" else "ENT:REC")
}

private fun compass(lcd: Lcd) {
    val heading = Gps.heading
    val target = Gps.target
    val fix = Gps.fix
    val cy = 72
    val r = 42
    lcd.textCentered(
        14,
        when {
            Gps.compassUnsure -> "MOVE IN A FIGURE 8"
            target != null -> "TO ${target.name}"
            else -> "ENTER: PICK A PLACE"
        }
    )
    lcd.circle(MID, cy, r)
    lcd.circle(MID, cy, r - 1)
    lcd.triangle(MID.toDouble(), cy - r + 3.0, MID - 4.0, cy - r - 5.0, MID + 4.0, cy - r - 5.0)
    if (heading == null) {
        lcd.textCentered(cy - 8, "START WALKING")
        lcd.textCentered(cy + 2, "FOR DIRECTION")
    } else {
        for (deg in 0 until 360 step 15) {
            val a = Math.toRadians(deg - heading)
            if (deg % 90 == 0) {
                val x = MID + ((r - 9) * sin(a)).roundToInt()
                val y = cy - ((r - 9) * cos(a)).roundToInt()
                lcd.text(x - 2, y - 3, "NESW"[deg / 90].toString())
            } else {
                val inner = if (deg % 45 == 0) r - 8 else r - 5
                lcd.line(
                    MID + inner * sin(a), cy - inner * cos(a),
                    MID + (r - 2) * sin(a), cy - (r - 2) * cos(a),
                )
            }
        }
        if (target == null || fix == null) {
            val s = formatDegrees(heading)
            lcd.text(MID - 25, cy - 7, s, 2)
        }
    }
    lcd.fill(0, 119, Lcd.W, 1)
    if (target != null && fix != null) {
        val distance = distanceM(fix.lat, fix.lon, target.lat, target.lon)
        val bearing = bearingDeg(fix.lat, fix.lon, target.lat, target.lon)
        if (Gps.live && distance < maxOf(15f, fix.accuracy)) {
            lcd.fill(MID - 26, cy - 6, 53, 13)
            lcd.textCentered(cy - 3, "ARRIVED", c = 0)
        } else if (heading != null) {
            arrow(lcd, MID, cy, bearing - heading, 24.0)
        }
        lcd.text(2, 122, if (Gps.live) "DISTANCE" else "OLD FIX", c = 2)
        lcd.text(74, 122, "BEARING", c = 2)
        val d = formatDistance(distance, Gps.metric)
        val number = d.trimEnd { it.isLetter() }
        lcd.text(2, 132, number, 2)
        lcd.text(3 + number.length * 12, 139, d.drop(number.length))
        lcd.text(75, 132, formatDegrees(bearing).dropLast(1), 2)
        lcd.text(111, 131, "°")
    } else {
        lcd.text(2, 122, "SPEED ${speedUnit(Gps.metric)}", c = 2)
        lcd.text(2, 132, if (Gps.live) formatSpeed(shownSpeed(), Gps.metric) else "--.-", 2)
    }
}

private fun shownSpeed(): Double = Gps.fix?.speed?.takeIf { it >= 0.3f }?.toDouble() ?: 0.0

/** A navigator's arrowhead with a notched tail, pointing [degrees] clockwise from up. */
private fun arrow(lcd: Lcd, x: Int, y: Int, degrees: Double, size: Double) {
    fun at(angle: Double, length: Double): Pair<Double, Double> {
        val a = Math.toRadians(degrees + angle)
        return Pair(x + length * sin(a), y - length * cos(a))
    }
    val tip = at(0.0, size)
    val left = at(-145.0, size)
    val right = at(145.0, size)
    val tail = at(180.0, size * 0.4)
    lcd.triangle(tip.first, tip.second, left.first, left.second, tail.first, tail.second)
    lcd.triangle(tip.first, tip.second, right.first, right.second, tail.first, tail.second)
}

private fun trip(lcd: Lcd) {
    val metric = Gps.metric
    val trip = Gps.trip
    lcd.textCentered(17, if (Gps.live) formatSpeed(shownSpeed(), metric) else "--.-", 4)
    lcd.textCentered(50, speedUnit(metric), c = 2)
    val rows = listOf(
        "ALTITUDE" to formatAltitude(Gps.fix?.altitude, metric),
        "DISTANCE" to formatDistance(trip.distance, metric),
        "MOVING" to formatDuration(trip.movingMs),
        "AVERAGE" to formatSpeed(trip.average, metric),
        "TOP SPEED" to formatSpeed(trip.maxSpeed, metric),
    )
    rows.forEachIndexed { i, (label, value) ->
        val y = 64 + i * 14
        lcd.fill(2, y - 4, Lcd.W - 4, 1, 1)
        lcd.text(2, y, label, c = 2)
        lcd.textRight(Lcd.W - 2, y, value)
    }
    lcd.textCentered(138, "ENTER: RESET TRIP", c = 2)
}

private fun places(lcd: Lcd, device: Device) {
    list(lcd, device.items(), device.selected, TOP + 3, 13)
    if (Gps.places.isEmpty() && Gps.trailStart == null) {
        listOf("NO PLACES SAVED", "", "PRESS MARK TO SAVE", "WHERE YOU ARE NOW")
            .forEachIndexed { i, s -> lcd.textCentered(62 + i * 11, s) }
    }
}

private fun list(lcd: Lcd, items: List<MenuItem>, selected: Int, top: Int, rowHeight: Int) {
    val visible = (Lcd.H - top) / rowHeight
    val first = (selected - visible / 2).coerceIn(0, maxOf(0, items.size - visible))
    items.drop(first).take(visible).forEachIndexed { i, item ->
        val y = top + i * rowHeight
        val on = first + i == selected
        if (on) lcd.fill(0, y - 2, Lcd.W, 11)
        lcd.text(2, y, item.label, c = if (on) 0 else 3)
        lcd.textRight(Lcd.W - 2, y, item.value, c = if (on) 0 else 3)
    }
}

private fun popup(lcd: Lcd, p: Popup) {
    val top = 19 + if (p.lines.isEmpty()) 0 else p.lines.size * 10 + 4
    val h = top + 1 + p.items.size * 13
    val y = (Lcd.H - h) / 2
    lcd.fill(4, y, Lcd.W - 8, h, 0)
    lcd.box(4, y, Lcd.W - 8, h)
    lcd.box(5, y + 1, Lcd.W - 10, h - 2)
    lcd.textCentered(y + 5, p.title)
    p.lines.forEachIndexed { i, s -> lcd.textCentered(y + 18 + i * 10, s) }
    p.items.forEachIndexed { i, item ->
        val iy = y + top + i * 13
        val on = i == p.selected
        if (on) lcd.fill(9, iy - 2, Lcd.W - 18, 11)
        lcd.textCentered(iy, item.label, c = if (on) 0 else 3)
    }
}
