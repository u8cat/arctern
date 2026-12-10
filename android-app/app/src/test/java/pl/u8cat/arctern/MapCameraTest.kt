package pl.u8cat.arctern

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.u8cat.arctern.ui.map.MapCamera
import pl.u8cat.arctern.ui.map.MapData
import pl.u8cat.arctern.ui.map.MapFocus
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

class MapCameraTest {
    // A flight-details map: 360 × 200 dp, 28 dp kept clear at the edges.
    private val width = 360.0
    private val height = 200.0
    private val padding = 28.0

    private fun circle(lat1: Double, lon1: Double, lat2: Double, lon2: Double) = MapData.greatCircle(lat1, lon1, lat2, lon2).flatten()

    /** Where [p] ([lon, lat]) lands on the globe as MapCamera reckons it, in dp from the middle. */
    private fun onScreen(view: MapFocus, p: DoubleArray): Pair<Double, Double> {
        val radius = 512.0 * 2.0.pow(view.zoom) / (2 * PI * cos(Math.toRadians(view.lat)))
        val la = Math.toRadians(p[1]); val lo = Math.toRadians(p[0])
        val cla = Math.toRadians(view.lat); val clo = Math.toRadians(view.lon)
        val x = cos(la) * cos(lo); val y = cos(la) * sin(lo); val z = sin(la)
        val east = -sin(clo) * x + cos(clo) * y
        val north = -sin(cla) * cos(clo) * x - sin(cla) * sin(clo) * y + cos(cla) * z
        return radius * east to radius * north
    }

    private fun assertShown(view: MapFocus, points: List<DoubleArray>) {
        for (p in points) {
            val (x, y) = onScreen(view, p)
            assertTrue("${p.toList()} at $x, $y", abs(x) <= width / 2 - padding + 1e-6 && abs(y) <= height / 2 - padding + 1e-6)
        }
    }

    @Test
    fun aShortFlight_isShownClose_withBothAirports() {
        // Rome to Lisbon.
        val points = circle(41.80, 12.25, 38.77, -9.13)
        val view = MapCamera.globe(points, width, height, padding)
        assertTrue(view.lat in 38.0..43.0 && view.lon in -9.0..12.0)
        assertTrue("zoom ${view.zoom}", view.zoom in 3.0..6.0)
        assertShown(view, points)
    }

    /** Where [p] ([lon, lat]) lands on the flat map, in dp from the middle. */
    private fun onFlatMap(view: MapFocus, p: DoubleArray): Pair<Double, Double> {
        val scale = 512.0 * 2.0.pow(view.zoom)
        val dLon = ((p[0] - view.lon + 540.0) % 360.0) - 180.0
        return dLon / 360.0 * scale to (mercator(p[1]) - mercator(view.lat)) / (2 * PI) * scale
    }

    private fun shownFlat(view: MapFocus, p: DoubleArray): Boolean {
        val (x, y) = onFlatMap(view, p)
        return abs(x) <= width / 2 - padding + 1e-6 && abs(y) <= height / 2 - padding + 1e-6
    }

    @Test
    fun aLongFlightOverTheArctic_givesUpThePolarStretch_toShowBothCitiesAndTheTrack() {
        // Hong Kong to New York: the great circle goes over the Arctic, the track over the Pacific.
        val circle = circle(22.31, 113.91, 40.64, -73.78)
        val track = listOf(doubleArrayOf(180.0, 50.0), doubleArrayOf(-150.0, 58.0), doubleArrayOf(150.0, 40.0))
        val view = MapCamera.flight(circle, track, width, height, padding)
        for (p in listOf(circle.first(), circle.last()) + track) assertTrue(p.toList().toString(), shownFlat(view, p))
        assertTrue(circle.any { !shownFlat(view, it) }) // the stretch nearest the pole is off the map
    }

    @Test
    fun aShortFlight_showsItsWholeCircle() {
        val circle = circle(41.80, 12.25, 38.77, -9.13)
        val view = MapCamera.flight(circle, emptyList(), width, height, padding)
        assertTrue(circle.all { shownFlat(view, it) })
        assertTrue("zoom ${view.zoom}", view.zoom in 3.0..6.0)
    }

    private fun mercator(lat: Double) = kotlin.math.ln(kotlin.math.tan(PI / 4 + Math.toRadians(lat) / 2))

    @Test
    fun oneAirportAtBothEnds_isAsCloseAsAllowed() {
        val view = MapCamera.globe(listOf(doubleArrayOf(8.57, 50.03), doubleArrayOf(8.57, 50.03)), width, height, padding, maxZoom = 9.0)
        assertEquals(9.0, view.zoom, 1e-9)
    }

    @Test
    fun theFlatMap_goesTheShortWayAcrossTheDateLine() {
        val view = MapCamera.flat(listOf(doubleArrayOf(170.0, 10.0), doubleArrayOf(-170.0, -10.0)), width, height, padding)
        assertEquals(180.0, abs(view.lon), 1e-6)
        assertEquals(0.0, view.lat, 1e-6)
        assertTrue("zoom ${view.zoom}", view.zoom in 2.0..4.0)
    }
}
