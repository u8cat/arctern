package pl.u8cat.arctern

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.u8cat.arctern.data.DashboardNotes
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightNote
import pl.u8cat.arctern.ui.map.MapPalette
import pl.u8cat.arctern.ui.map.MapStyle
import pl.u8cat.arctern.ui.screens.landsTooSoon
import pl.u8cat.arctern.ui.screens.parseTypedClock
import pl.u8cat.arctern.util.Connections

/** The Dashboard's and the map's fixes from the third round of the app test. */
class DashboardRound3Test {
    private val minute = 60_000L
    private val hour = 60 * minute
    private val day = 24 * hour
    private val now = 1_830_000_000_000L // a made-up moment, on a whole minute
    private val day0 = Math.floorDiv(now, day) * day

    /**
     * A departure typed in the estimates, character by character, as the sheet takes it: each readable text from the note
     * as it was when typing began ([start]), taken nearest [near] on UTC's clock.
     */
    private fun typeDeparture(f: Flight, start: FlightNote, text: String, near: Long): FlightNote {
        var note = start
        for (i in 1..text.length) {
            parseTypedClock(text.take(i))?.let { m -> note = DashboardNotes.withDeparture(f, start, DashboardNotes.nearest(m, null, near)) }
        }
        return note
    }

    @Test
    fun aDepartureTypedDigitByDigit_endsAsTypedAtOnce() {
        // Only a date, with an arrival expected: "130" (01:30) on the way to "1305" moves nothing.
        val dateOnly = Flight(id = "d", flightDate = day0)
        val expected = FlightNote(arrives = day0 + 18 * hour)
        val noon = day0 + 12 * hour
        val typed = typeDeparture(dateOnly, expected, "1305", noon)
        assertEquals(DashboardNotes.withDeparture(dateOnly, expected, DashboardNotes.nearest(13 * 60 + 5, null, noon)), typed)
        assertEquals(day0 + 13 * hour + 5 * minute, typed.departs)
        assertEquals(day0 + 18 * hour, typed.arrives) // no time to move from: the arrival stays
        // With a planned departure, the arrival moves by as much as the departure typed in the end.
        val planned = Flight(id = "p", flightDate = day0, depUtc = day0 + 10 * hour, arrUtc = day0 + 14 * hour)
        val late = typeDeparture(planned, FlightNote(), "1305", day0 + 10 * hour)
        assertEquals(day0 + 13 * hour + 5 * minute, late.departs)
        assertEquals(day0 + 17 * hour + 5 * minute, late.arrives)
    }

    @Test
    fun aLandingInItsTakeoffsMinute_isRefused_asTheDataCheckFlagsIt() {
        for (landing in listOf(now - minute, now, now + minute, now + 2 * minute)) {
            val f = Flight(id = "f", flightDate = day0, takeoffUtc = now, landingUtc = landing)
            val flagged = Connections.flightIssues(f, now = now + day).any { it.kind == Connections.Kind.TIME_ORDER }
            assertEquals("landing ${(landing - now) / minute} min after takeoff", flagged, landsTooSoon(now, landing))
        }
        assertTrue(landsTooSoon(now, now))
        assertFalse(landsTooSoon(now, now + minute))
        assertTrue(landsTooSoon(now + 30_000, now)) // a takeoff with seconds: its own minute
    }

    /** [e]'s value for a dot of radius [r]: numbers, `["get", "r"]`, `+`, `*` and `/`. */
    private fun value(e: Any, r: Double): Double = when (e) {
        is Number -> e.toDouble()
        is JSONArray -> when (e.getString(0)) {
            "get" -> r.also { assertEquals("r", e.getString(1)) }
            "+" -> (1 until e.length()).sumOf { value(e.get(it), r) }
            "*" -> (1 until e.length()).fold(1.0) { product, i -> product * value(e.get(i), r) }
            "/" -> value(e.get(1), r) / value(e.get(2), r)
            else -> throw AssertionError("unexpected ${e.getString(0)}")
        }
        else -> throw AssertionError("unexpected $e")
    }

    /** A linear interpolation by zoom ([e]: `["interpolate", ["linear"], ["zoom"], z1, v1, …]`) at [zoom], held beyond its stops. */
    private fun atZoom(e: JSONArray, zoom: Double, r: Double): Double {
        assertEquals("interpolate", e.getString(0))
        assertEquals("linear", e.getJSONArray(1).getString(0))
        assertEquals("zoom", e.getJSONArray(2).getString(0))
        val stops = (3 until e.length() step 2).map { e.getDouble(it) to value(e.get(it + 1), r) }
        if (zoom <= stops.first().first) return stops.first().second
        if (zoom >= stops.last().first) return stops.last().second
        val i = stops.indexOfLast { it.first <= zoom }
        val (z1, v1) = stops[i]
        val (z2, v2) = stops[i + 1]
        return v1 + (v2 - v1) * (zoom - z1) / (z2 - z1)
    }

    @Test
    fun anAirportsCode_clearsItsDot_atEveryZoomAndSize() {
        val layers = JSONObject(MapStyle.build(MapPalette.DARK, globe = false)).getJSONArray("layers")
        fun layer(id: String) = (0 until layers.length()).map { layers.getJSONObject(it) }.single { it.getString("id") == id }
        val dot = layer(MapStyle.AIRPORT_LAYER).getJSONObject("paint")
        // The flight map's one-side layout (the Map tab's codes try several sides: MapCodes018Test).
        val codes = layer("airport-codes").also { MapStyle.codesOnOneSide(it.getJSONObject("layout"), "left") }
        val size = codes.getJSONObject("layout").getDouble("text-size")
        val offset = codes.getJSONObject("layout").getJSONArray("text-radial-offset")
        assertFalse(codes.getJSONObject("layout").has("text-offset")) // the radial offset alone
        val halo = codes.getJSONObject("paint").getDouble("text-halo-width")
        // Dots from the smallest (one flight on a busy map) to the largest, at every zoom.
        for (r in listOf(1.7, 2.5, 3.1, 4.0, 4.9)) {
            for (zoom in (0..20).map { it * 0.5 }) {
                val edge = atZoom(dot.getJSONArray("circle-radius"), zoom, r) + dot.getDouble("circle-stroke-width")
                val gap = atZoom(offset, zoom, r) * size - edge
                assertTrue("r $r at zoom $zoom: $gap dp", gap >= halo + 2)
            }
        }
    }
}
