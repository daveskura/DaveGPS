package io.github.daveskura.davegps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeoTest {
    private fun fix(lat: Double, seconds: Int, speed: Float = 0f, accuracy: Float = 5f) =
        Fix(lat, 0.0, null, speed, null, accuracy, seconds * 1000L, seconds * 1000L)

    @Test
    fun distanceAndBearing() {
        // London to Paris is about 344 km, heading south-east.
        assertEquals(343_500.0, distanceM(51.5074, -0.1278, 48.8566, 2.3522), 1500.0)
        assertEquals(148.1, bearingDeg(51.5074, -0.1278, 48.8566, 2.3522), 0.5)
        assertEquals(90.0, bearingDeg(0.0, 179.9, 0.0, -179.9), 0.01)
        assertEquals(270.0, bearingDeg(0.0, 1.0, 0.0, 0.0), 0.01)
    }

    @Test
    fun mapOffsetCrossesDateLine() {
        val (east, north) = offsetM(0.0, 179.9, 0.0, -179.9)
        assertEquals(22_239.0, east, 5.0)
        assertEquals(0.0, north, 0.001)
    }

    @Test
    fun coordinates() {
        assertEquals("N 45°25.123'", formatCoord(45.0 + 25.123 / 60, true, CoordFormat.MINUTES))
        assertEquals("W 075°41.500'", formatCoord(-(75.0 + 41.5 / 60), false, CoordFormat.MINUTES))
        assertEquals("S 10°30'00.0\"", formatCoord(-10.5, true, CoordFormat.SECONDS))
        // Rounds up to the next degree instead of showing 60 minutes or 60 seconds.
        assertEquals("N 46°00.000'", formatCoord(45.9999999, true, CoordFormat.MINUTES))
        assertEquals("N 46°00'00.0\"", formatCoord(45.9999999, true, CoordFormat.SECONDS))
    }

    @Test
    fun units() {
        assertEquals("850M", formatDistance(850.0, true))
        assertEquals("1.00KM", formatDistance(999.7, true))
        assertEquals("12.3KM", formatDistance(12_345.0, true))
        assertEquals("1.00MI", formatDistance(1609.344, false))
        assertEquals("36.0", formatSpeed(10.0, true))
        assertEquals("000°", formatDegrees(359.8))
    }

    @Test
    fun altitudeSentence() {
        assertEquals(
            545.4,
            seaLevelAltitude("\$GPGGA,123519,4807.038,N,01131.000,E,1,08,0.9,545.4,M,46.9,M,,*47")!!, 0.001
        )
        assertNull(seaLevelAltitude("\$GPGGA,123519,,,,,0,00,,,M,,M,,*66"))
        assertNull(seaLevelAltitude("\$GPRMC,123519,A,4807.038,N"))
        assertNull(seaLevelAltitude(""))
    }

    @Test
    fun tripIgnoresWobbleAndPoorFixes() {
        val trip = Trip()
        for (i in 0..60) trip.add(fix(if (i % 2 == 0) 0.0 else 0.00002, i)) // 2 m wobble
        trip.add(fix(1.0, 61, accuracy = 200f))
        assertEquals(0.0, trip.distance, 0.0)
        assertEquals(0, trip.movingMs)
    }

    @Test
    fun tripCountsWalking() {
        val trip = Trip()
        for (i in 0..100) trip.add(fix(i * 0.00002, i, speed = 2.2f))
        assertEquals(222.0, trip.distance, 6.0)
        assertEquals(100_000, trip.movingMs)
        trip.pause()
        trip.add(fix(1.0, 5000))
        assertTrue("the gap while switched off is not travel", trip.distance < 230)
    }

    @Test
    fun tripIgnoresImpossibleJumps() {
        val trip = Trip()
        trip.add(fix(37.0, 0))
        trip.add(fix(45.0, 2))
        assertEquals(0.0, trip.distance, 0.0)
        trip.add(fix(45.0002, 12, speed = 2.2f))
        assertEquals(22.2, trip.distance, 0.5)
    }

    @Test
    fun lcdSurvivesFarAwayLines() {
        val lcd = Lcd()
        lcd.line(60.0, 70.0, 1e9, -1e9)
        lcd.line(-1e9, -1e9, -1e8, 1e9)
        lcd.text(-20, 140, "OFF THE EDGE °±", 4)
        assertEquals(3, lcd.pixels[70 * Lcd.W + 60].toInt())
    }

    private fun assertPosition(lat: Double, lon: Double, text: String) {
        val p = parsePosition(text) ?: throw AssertionError("not understood: $text")
        assertEquals(text, lat, p.first, 1e-6)
        assertEquals(text, lon, p.second, 1e-6)
    }

    @Test
    fun readsTypedPositions() {
        val lat = 45 + 25.29 / 60
        val lon = -(75 + 41.832 / 60)
        assertPosition(45.4215, -75.6972, "45.4215, -75.6972")
        assertPosition(45.4215, -75.6972, "45.4215 -75.6972")
        assertPosition(45.4215, -75.6972, "45.4215,-75.6972")
        assertPosition(45.4215, -75.6972, "45.4215° N, 75.6972° W")
        assertPosition(lat, lon, "N 45°25.290' W 075°41.832'")
        assertPosition(lat, lon, "n45 25.290 w75 41.832")
        assertPosition(lat, lon, "W 75 41.832 N 45 25.290")
        assertPosition(lat, lon, "45 25.290 -75 41.832")
        assertPosition(lat, lon, "45°25'17.4\"N 75°41'49.92\"W")
        assertPosition(-0.5, 0.25, "-0 30, 0 15")
        assertPosition(-33.8568, 151.2153, "33.8568S 151.2153E")
        for (format in CoordFormat.entries) {
            val p = parsePosition(formatCoord(-33.8568, true, format) + " " + formatCoord(151.2153, false, format))!!
            assertEquals(-33.8568, p.first, 2e-5)
            assertEquals(151.2153, p.second, 2e-5)
        }
    }

    @Test
    fun readsGeoLinks() {
        val plain = Place("", 45.4215, -75.6972)
        for (link in listOf(
            "geo:45.4215,-75.6972", "GEO:45.4215,-75.6972", "geo:45.4215,-75.6972,80",
            "geo:45.4215,-75.6972;crs=wgs84;u=35", "geo:45.4215,-75.6972?z=11", "geo:45.4215%2C-75.6972",
            "geo:0,0?q=45.4215,-75.6972", "geo:0,0?z=9&q=45.4215%2C+-75.6972",
            "geo:45.4215,-75.6972?q=1+Main+St", "geo:1,2?q=45.4215,-75.6972",
        )) assertEquals(link, plain, parseGeoLink(link))
        val cabin = plain.copy(name = "The Cabin (old)")
        assertEquals(cabin, parseGeoLink("geo:0,0?q=45.4215,-75.6972(The+Cabin%20(old))"))
        assertEquals(cabin, parseGeoLink("geo:0,0?q=45.4215%2C-75.6972%28The%20Cabin%20%28old%29%29"))
        assertEquals("50%", parseGeoLink("geo:1,2?q=1,2(50%)")?.name)
    }

    @Test
    fun refusesGeoLinksWithoutCoordinates() {
        for (link in listOf(
            "", "geo:", "geo:0,0", "geo:0,0?q=123+Main+St", "geo:0,0?q=", "geo:0,0?q=)(", "geo:91,0", "geo:45",
            "geo:1,2;crs=moon", "https://example.com/?q=1,2",
        )) assertNull(link, parseGeoLink(link))
    }

    @Test
    fun refusesUnclearPositions() {
        for (text in listOf(
            "", "45.4215", "45.4215,", "hello", "91, 0", "0, 181", "45 60.0, 75 10", "N 45 N 75", "45 N 75",
            "45,42 -75,69", "N 45,42 W 75,69", "N -45 W 75", "45.5 30, 75", "1 2 3", "N", "NW", "45 -25, 75", "- , -",
        )) assertNull(text, parsePosition(text))
    }
}
