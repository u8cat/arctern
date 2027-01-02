package pl.u8cat.arctern

import org.junit.Assert.assertEquals
import org.junit.Test
import pl.u8cat.arctern.util.PassportMap

/** The passport's page 1 map picks its middle so the fewest routes run across its edge, home nearest the middle. */
class PassportMapMiddleTest {
    private val nrt = 139.78
    private val sfo = -122.38
    private val syd = 151.18
    private val lax = -118.41
    private val lhr = -0.46
    private val jfk = -73.78
    private val dxb = 55.36

    @Test
    fun pacificRoutes_stopRunningAcrossTheEdge_whenTheMiddleMoves() {
        val routes = listOf(nrt to sfo, syd to lax, lhr to jfk, lhr to dxb)
        // The usual map (middle 0°, edge 180°) cuts both Pacific routes.
        assertEquals(2, PassportMap.crossings(routes, 180.0))
        val middle = PassportMap.middle(routes, home = lhr)
        assertEquals(0, PassportMap.crossings(routes, PassportMap.wrap(middle + 180.0)))
        // Free edges run 55.4° to 139.8° E and 118.4° to 73.8° W; nearest the one opposite home (179.5° E): 137.8° E, 2° off
        // Tokyo, so the middle is at 42.2° W.
        assertEquals(-42.22, middle, 0.01)
    }

    @Test
    fun whenNoEdgeIsBetter_homeIsInTheMiddle() {
        val lis = -9.13
        val mad = -3.57
        val cdg = 2.55
        assertEquals(lis, PassportMap.middle(listOf(lis to mad, mad to cdg), home = lis), 1e-9)
        // No routes: home in the middle; no home either: the usual 0°.
        assertEquals(lis, PassportMap.middle(emptyList(), home = lis), 1e-9)
        assertEquals(0.0, PassportMap.middle(listOf(lis to mad), home = null), 1e-9)
    }

    @Test
    fun theMiddlesEdge_isCrossedByNoMoreRoutesThanAnyOther() {
        val rnd = java.util.Random(18)
        val routes = List(80) { (360.0 * rnd.nextDouble() - 180.0) to (360.0 * rnd.nextDouble() - 180.0) }
        val middle = PassportMap.middle(routes, home = 21.0)
        val fewest = (0 until 3600).minOf { PassportMap.crossings(routes, it / 10.0 - 180.0) }
        assertEquals(true, PassportMap.crossings(routes, PassportMap.wrap(middle + 180.0)) <= fewest)
    }

    @Test
    fun aRouteIsSplitOnlyWhereItCrossesTheEdge_ofTheMapItIsDrawnOn() {
        val jfkLat = 40.64
        val hndLat = 35.55
        // New York to Tokyo over Alaska: split on the usual map, whole on one whose middle is in the Pacific.
        assertEquals(2, PassportMap.greatCircle(jfkLat, jfk, hndLat, nrt).size)
        assertEquals(1, PassportMap.greatCircle(jfkLat, jfk, hndLat, nrt, middle = -150.0).size)
        // The middle is at x 0.5, the edges at 0 and 1.
        assertEquals(0.5f, PassportMap.x(-150.0, middle = -150.0), 1e-6f)
        assertEquals(0.0f, PassportMap.x(30.0, middle = -150.0), 1e-6f)
        assertEquals(0.75f, PassportMap.x(-60.0, middle = -150.0), 1e-6f)
    }
}
