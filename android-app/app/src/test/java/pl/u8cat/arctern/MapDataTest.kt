package pl.u8cat.arctern

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.ui.map.MapData
import pl.u8cat.arctern.ui.map.MapPalette
import pl.u8cat.arctern.ui.map.MapStyle
import pl.u8cat.arctern.util.FlightRoute
import pl.u8cat.arctern.util.RouteColors
import kotlin.math.abs

class MapDataTest {
    private val fra = 50.03 to 8.57
    private val jfk = 40.64 to -73.78

    private fun route(a: Pair<Double, Double>, b: Pair<Double, Double>, upcoming: Boolean = false) =
        FlightRoute(a.first, a.second, b.first, b.second, upcoming = upcoming)

    /** The color the style gives a route of [band] ([MapStyle.routeColor]), on a [dark] map or a light one. */
    private fun styleColor(band: Int, dark: Boolean): String {
        val match = MapStyle.routeColor(dark)
        return (2 until match.length() - 1 step 2).first { match.getInt(it) == band }.let { match.getString(it + 1) }
    }

    @Test
    fun returnFlights_shareOneLine_andCountAtBothAirports() {
        val routes = listOf(route(fra, jfk), route(jfk, fra), route(fra, jfk))
        val airports = MapData.airports(routes, null)
        assertEquals(listOf(3, 3), airports.map { it.flights })
        val features = JSONObject(MapData.routes(routes, airports)).getJSONArray("features")
        assertEquals(1, features.length())
        val props = features.getJSONObject(0).getJSONObject("properties")
        assertEquals(RouteColors.Band.THREE_FOUR.ordinal, props.getInt("band"))
        assertEquals("#C6005D", styleColor(props.getInt("band"), dark = false))
        assertEquals(3, props.getInt("flown"))
    }

    @Test
    fun aTappedRoute_listsItsFlightsBothWays() {
        val lhr = 51.47 to -0.45
        fun flown(id: String, a: Pair<Double, Double>, b: Pair<Double, Double>) =
            FlightRoute(a.first, a.second, b.first, b.second, Flight(id = id, flightDate = 0L))
        val routes = listOf(flown("out", fra, jfk), flown("other", fra, lhr), flown("back", jfk, fra))
        val features = JSONObject(MapData.routes(routes, MapData.airports(routes, null))).getJSONArray("features")
        // Each line says which pair it is, as numbered by flightsOn.
        assertEquals(listOf(0, 1), (0 until features.length()).map { features.getJSONObject(it).getJSONObject("properties").getInt("k") })
        assertEquals(listOf("out", "back"), MapData.flightsOn(routes, 0).map { it.id })
        assertEquals(listOf("other"), MapData.flightsOn(routes, 1).map { it.id })
        assertTrue(MapData.flightsOn(routes, 5).isEmpty()) // a pair no longer there
    }

    @Test
    fun anUpcomingRoute_isWhiteOnDarkMaps_andGrayOnLightOnes() {
        val routes = listOf(route(fra, jfk, upcoming = true))
        val airports = MapData.airports(routes, null)
        fun color(dark: Boolean) = styleColor(
            JSONObject(MapData.routes(routes, airports)).getJSONArray("features").getJSONObject(0).getJSONObject("properties").getInt("band"), dark,
        )
        assertEquals("#FFFFFF", color(dark = true))
        assertEquals("#8E98A6", color(dark = false))
    }

    @Test
    fun aGreatCircle_bendsTowardsThePole_inSmallSteps() {
        val parts = MapData.greatCircle(fra.first, fra.second, jfk.first, jfk.second)
        assertEquals(1, parts.size)
        val line = parts[0]
        assertEquals(fra.second, line.first()[0], 1e-9)
        assertEquals(jfk.first, line.last()[1], 1e-9)
        assertTrue(line.maxOf { it[1] } > 52.0) // north of both ends, as a great circle from Europe to New York goes
        assertTrue(line.zipWithNext().all { (p, q) -> abs(p[0] - q[0]) < 2.0 && abs(p[1] - q[1]) < 2.0 })
    }

    @Test
    fun aRouteOverThePacific_isCutAtTheDateLine() {
        // Tokyo Narita to San Francisco.
        val parts = MapData.greatCircle(35.77, 140.39, 37.62, -122.38)
        assertEquals(2, parts.size)
        assertEquals(180.0, parts[0].last()[0], 1e-9)
        assertEquals(-180.0, parts[1].first()[0], 1e-9)
        assertEquals(parts[0].last()[1], parts[1].first()[1], 1e-9)
        assertTrue(parts.flatten().all { it[0] in -180.0..180.0 })
        // Its bounds run east past 180° instead of around the world.
        val b = MapData.bounds(parts)!!
        assertTrue(b[1] > 180.0 && b[3] < b[1] && b[1] - b[3] < 120.0)
    }

    @Test
    fun aTrack_isAlsoCutAtTheDateLine() {
        val json = JSONObject(MapData.track(doubleArrayOf(60.0, 179.5, 60.1, 179.9, 60.2, -179.8, 60.3, -179.4)))
        val geometry = json.getJSONArray("features").getJSONObject(0).getJSONObject("geometry")
        assertEquals("MultiLineString", geometry.getString("type"))
        assertEquals(0, JSONObject(MapData.track(DoubleArray(0))).getJSONArray("features").length())
    }

    @Test
    fun theStyle_drawsTheGlobeOnlyWhenAsked_andHasEachLayerOnce() {
        val globe = JSONObject(MapStyle.build(MapPalette.DARK, globe = true))
        assertEquals("globe", globe.getJSONObject("projection").getString("type"))
        assertFalse(JSONObject(MapStyle.build(MapPalette.LIGHT, globe = false)).has("projection"))
        assertEquals("pmtiles://asset://map/world.pmtiles", globe.getJSONObject("sources").getJSONObject("world").getString("url"))
        val ids = (0 until globe.getJSONArray("layers").length()).map { globe.getJSONArray("layers").getJSONObject(it).getString("id") }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(ids.containsAll(listOf(MapStyle.ROUTE_LAYER, MapStyle.AIRPORT_LAYER, "path", "track")))
        assertTrue(ids.indexOf(MapStyle.ROUTE_LAYER) < ids.indexOf(MapStyle.AIRPORT_LAYER))
    }
}
