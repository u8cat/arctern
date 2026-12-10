package pl.u8cat.arctern

import org.junit.Assert.assertEquals
import org.junit.Test
import pl.u8cat.arctern.util.FlightRoute
import pl.u8cat.arctern.util.RouteColors
import pl.u8cat.arctern.util.RouteColors.Band

class RouteColorsTest {

    @Test
    fun bands_followFlightradar24() {
        assertEquals(
            listOf(Band.UPCOMING, Band.ONE, Band.TWO, Band.THREE_FOUR, Band.THREE_FOUR, Band.FIVE_SIX, Band.FIVE_SIX,
                Band.SEVEN_EIGHT, Band.SEVEN_EIGHT, Band.NINE_TEN, Band.NINE_TEN, Band.MORE, Band.MORE),
            (0..11).map { RouteColors.band(it) } + RouteColors.band(250),
        )
        // On light maps, Flightradar24's own colours.
        assertEquals(0xFFF89800.toInt(), Band.ONE.color(dark = false))
        assertEquals(0xFF000000.toInt(), Band.MORE.color(dark = false))
    }

    @Test
    fun aRoute_countsBothWays_andIsUpcomingOnlyWithoutFlightsThatLeft() {
        val lhr = 51.47 to -0.45
        val sin = 1.36 to 103.99
        val jfk = 40.64 to -73.78
        fun route(a: Pair<Double, Double>, b: Pair<Double, Double>, upcoming: Boolean = false) =
            FlightRoute(a.first, a.second, b.first, b.second, upcoming = upcoming)
        val uses = RouteColors.uses(
            listOf(route(lhr, sin), route(sin, lhr), route(lhr, sin, upcoming = true), route(lhr, jfk, upcoming = true)),
        )
        assertEquals(2, uses.size)
        val lhrSin = uses.getValue(RouteColors.pairKey(sin, lhr))
        assertEquals(RouteColors.Use(flown = 2, upcoming = 1), lhrSin)
        assertEquals(Band.TWO, lhrSin.band)
        assertEquals(Band.UPCOMING, uses.getValue(RouteColors.pairKey(jfk, lhr)).band)
    }
}
