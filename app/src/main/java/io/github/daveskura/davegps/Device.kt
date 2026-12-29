package io.github.daveskura.davegps

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class Page(val title: String) {
    SATELLITES("SATELLITE"), MAP("MAP"), COMPASS("COMPASS"), TRIP("TRIP"), PLACES("PLACES"), SETUP("SETUP")
}

enum class Key { UP, DOWN, PAGE, ENTER, MARK, LIGHT }

class MenuItem(val label: String, val value: String = "", val action: () -> Unit = {})

class Popup(val title: String, val items: List<MenuItem>, val lines: List<String> = emptyList()) {
    var selected = 0
}

/** A problem that stops the receiver working, and what ENTER does about it. */
class Trouble(val lines: List<String>, val fix: (() -> Unit)?)

/** What the buttons do. Anything needing Android itself is passed in from the activity. */
class Device(
    private val askPermission: () -> Unit,
    private val openLocationSettings: () -> Unit,
    private val startRecording: () -> Unit,
    private val stopRecording: () -> Unit,
) {
    var page = Page.SATELLITES
        private set
    var popup: Popup? = null
        private set
    var zoom = 2
        private set
    var light by mutableStateOf(false)
        private set
    var renaming by mutableStateOf<Place?>(null)
    var enteringPosition by mutableStateOf(false)
    private val selection = IntArray(Page.entries.size)

    val selected: Int get() = selection[page.ordinal].coerceIn(0, maxOf(0, items().size - 1))

    val trouble: Trouble?
        get() = when {
            !Gps.hasReceiver -> Trouble(listOf("THIS PHONE HAS", "NO GPS RECEIVER"), null)
            !Gps.hasPermission -> Trouble(
                listOf("DAVEGPS NEEDS", "PRECISE LOCATION", "", "PRESS ENTER", "TO ALLOW IT"), askPermission
            )
            !Gps.switchedOn -> Trouble(
                listOf("PHONE LOCATION", "IS SWITCHED OFF", "", "PRESS ENTER", "TO TURN IT ON"),
                openLocationSettings
            )
            else -> null
        }

    /** The list on the current page, if it has one. */
    fun items(): List<MenuItem> = when (page) {
        Page.PLACES -> buildList {
            if (Gps.target != null) add(MenuItem("STOP NAVIGATING") { Gps.target = null })
            add(MenuItem("ENTER POSITION") { enteringPosition = true })
            Gps.trailStart?.let { add(MenuItem("TRAIL START", distanceTo(it)) { goTo(it) }) }
            for (p in Gps.places) add(MenuItem(p.name, distanceTo(p)) { placeMenu(p) })
        }
        Page.SETUP -> listOf(
            MenuItem("UNITS", if (Gps.metric) "METRIC" else "IMPERIAL") { Gps.metric = !Gps.metric },
            MenuItem("POSITION", Gps.coordFormat.label) {
                Gps.coordFormat = CoordFormat.entries.let { it[(Gps.coordFormat.ordinal + 1) % it.size] }
            },
            MenuItem("STAY LIT", if (Gps.keepScreenOn) "YES" else "NO") { Gps.keepScreenOn = !Gps.keepScreenOn },
            MenuItem("RECORD TRAIL", if (Gps.recording) "ON" else "OFF") { toggleRecording() },
            MenuItem("ERASE TRAIL") { confirm("ERASE TRAIL?") { Gps.clearTrail() } },
            MenuItem("RESET TRIP") { confirm("RESET TRIP?") { Gps.resetTrip() } },
        )
        else -> emptyList()
    }

    fun press(key: Key) {
        val p = popup
        when {
            key == Key.LIGHT -> light = !light
            p != null -> when (key) {
                Key.UP -> p.selected = (p.selected + p.items.size - 1) % p.items.size
                Key.DOWN -> p.selected = (p.selected + 1) % p.items.size
                Key.ENTER -> {
                    popup = null // first, because the action may open another
                    p.items[p.selected].action()
                }
                else -> popup = null
            }
            key == Key.PAGE -> page = Page.entries[(page.ordinal + 1) % Page.entries.size]
            key == Key.ENTER && trouble != null && page != Page.SETUP -> trouble?.fix?.invoke()
            key == Key.MARK -> mark()
            page == Page.MAP -> when (key) {
                Key.UP -> zoom = maxOf(0, zoom - 1)
                Key.DOWN -> zoom = minOf(SCALES.lastIndex, zoom + 1)
                else -> toggleRecording()
            }
            page == Page.TRIP && key == Key.ENTER -> confirm("RESET TRIP?") { Gps.resetTrip() }
            page == Page.COMPASS && key == Key.ENTER -> page = Page.PLACES
            page == Page.PLACES || page == Page.SETUP -> {
                val list = items()
                if (list.isNotEmpty()) when (key) {
                    Key.UP -> selection[page.ordinal] = (selected + list.size - 1) % list.size
                    Key.DOWN -> selection[page.ordinal] = (selected + 1) % list.size
                    else -> list[selected].action()
                }
            }
        }
        Gps.changed()
    }

    fun closePopup(): Boolean {
        if (popup == null) return false
        popup = null
        Gps.changed()
        return true
    }

    private fun distanceTo(p: Place): String {
        val f = Gps.fix ?: return ""
        return formatDistance(distanceM(f.lat, f.lon, p.lat, p.lon), Gps.metric)
    }

    private fun goTo(p: Place) {
        Gps.target = p
        page = Page.COMPASS
    }

    fun positionEntered(name: String, lat: Double, lon: Double) {
        val place = Gps.addPlace(name, lat, lon)
        popup = Popup(
            "SAVED ${place.name}",
            listOf(MenuItem("GO THERE") { goTo(place) }, MenuItem("NOT NOW"))
        )
        Gps.changed()
    }

    /** Another app sent a geo: link. Nothing is saved or changed until the user chooses. */
    fun linkOpened(link: String) {
        renaming = null // an open dialog would hide the popup
        enteringPosition = false
        val found = parseGeoLink(link)
        popup = if (found == null) {
            Popup("CANNOT USE LINK", listOf(MenuItem("OK")), listOf("IT HAS NO", "COORDINATES"))
        } else {
            val name = Gps.cleanName(found.name)
            Popup(
                name.ifEmpty { "PLACE FROM LINK" },
                listOf(
                    MenuItem("GO THERE") { goTo(found.copy(name = name.ifEmpty { "LINK" })) },
                    MenuItem("SAVE") { positionEntered(name, found.lat, found.lon) },
                    MenuItem("CANCEL"),
                ),
                listOf(
                    formatCoord(found.lat, true, Gps.coordFormat),
                    formatCoord(found.lon, false, Gps.coordFormat),
                ),
            )
        }
        Gps.changed()
    }

    private fun mark() {
        val place = Gps.mark()
        popup = if (place == null) {
            Popup("NO POSITION YET", listOf(MenuItem("OK")))
        } else {
            Popup(
                "SAVED AS ${place.name}",
                listOf(
                    MenuItem("OK"),
                    MenuItem("GIVE IT A NAME") { renaming = place },
                    MenuItem("UNDO") { Gps.delete(place) },
                )
            )
        }
    }

    private fun placeMenu(p: Place) {
        popup = Popup(
            p.name,
            listOf(
                MenuItem("GO TO") { goTo(p) },
                MenuItem("RENAME") { renaming = p },
                MenuItem("DELETE") { confirm("DELETE ${p.name}?") { Gps.delete(p) } },
                MenuItem("CANCEL"),
            )
        )
    }

    private fun confirm(question: String, action: () -> Unit) {
        popup = Popup(question, listOf(MenuItem("NO"), MenuItem("YES", action = action)))
    }

    private fun toggleRecording() = if (Gps.recording) stopRecording() else startRecording()

    companion object {
        /** Length of the map's scale bar: metric and imperial, in metres, with labels. */
        class Scale(val metres: Double, val label: String)

        val SCALES: List<Pair<Scale, Scale>> = listOf(
            Scale(20.0, "20M") to Scale(15.24, "50FT"),
            Scale(50.0, "50M") to Scale(30.48, "100FT"),
            Scale(100.0, "100M") to Scale(91.44, "300FT"),
            Scale(200.0, "200M") to Scale(152.4, "500FT"),
            Scale(500.0, "500M") to Scale(402.336, "1/4MI"),
            Scale(1000.0, "1KM") to Scale(804.672, "1/2MI"),
            Scale(2000.0, "2KM") to Scale(1609.344, "1MI"),
            Scale(5000.0, "5KM") to Scale(4828.032, "3MI"),
            Scale(10_000.0, "10KM") to Scale(8046.72, "5MI"),
            Scale(50_000.0, "50KM") to Scale(48_280.32, "30MI"),
            Scale(200_000.0, "200KM") to Scale(160_934.4, "100MI"),
        )
    }
}
