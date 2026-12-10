package pl.u8cat.arctern

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.ui.screens.ScrubMap
import pl.u8cat.arctern.ui.screens.Shown
import pl.u8cat.arctern.ui.screens.listPlace
import pl.u8cat.arctern.ui.screens.monthSections
import pl.u8cat.arctern.ui.screens.wantsScrubber
import pl.u8cat.arctern.util.Format

class MonthHeadersTest {

    private fun trip(id: String, date: String, legs: Int = 1) =
        (1..legs).map { Flight(id = "$id$it", flightDate = Format.parseIso(date)!!, departureIata = "LHR", arrivalIata = "SIN") }

    @Test
    fun trips_areCutByTheMonthOfTheirFirstFlight() {
        // Latest first, as My Flights lists them by date.
        val trips = listOf(trip("a", "2025-03-30", legs = 2), trip("b", "2025-03-02"), trip("c", "2025-02-28"), trip("d", "2024-12-31"))
        val sections = monthSections(trips)
        assertEquals(listOf("March 2025", "February 2025", "December 2024"), sections.map { it.label })
        assertEquals(listOf(3, 1, 1), sections.map { it.flights }) // flights, not trips
        assertEquals(emptyList<Any>(), monthSections(emptyList()))
    }

    @Test
    fun theScrubber_mapsItsTrackToHeadersAndTrips_andMarksEachYear() {
        val sections = monthSections(listOf(trip("a", "2025-03-30"), trip("b", "2025-03-02"), trip("c", "2024-12-31")))
        val map = ScrubMap(sections)
        assertEquals(5, map.count) // March 2025 header + 2 trips, December 2024 header + 1 trip
        assertEquals(listOf(2025 to 0, 2024 to 3), map.years)
        // With 2 items on screen, the track runs from item 0 to item 3 (the last full screen).
        assertEquals(1f, map.fractionOf(3f, onScreen = 2f))
        assertEquals(0.5f, map.fractionOf(1.5f, onScreen = 2f))
        // Dragging sticks to the top of each year: 2025 until the finger reaches 2024's mark (item 3 = the end).
        assertEquals(0, map.yearAt(0f, onScreen = 2f))
        assertEquals(0, map.yearAt(0.9f, onScreen = 2f))
        assertEquals(1, map.yearAt(1f, onScreen = 2f))
    }

    @Test
    fun theScrubber_movesSmoothlyDown_whileTheListScrollsDown() {
        // Trips of one and two flights (cards of two heights) over three years, under month headers.
        val trips = (0 until 30).map { i ->
            val date = "${2025 - i / 10}-${(12 - i % 10).toString().padStart(2, '0')}-${(28 - i % 3 * 9).toString().padStart(2, '0')}"
            trip("t$i", date, legs = if (i % 4 == 1) 2 else 1)
        }
        val sections = monthSections(trips)
        val map = ScrubMap(sections)
        val sizes = sections.flatMap { s -> listOf(60) + s.trips.map { if (it.size == 2) 700 else 400 } }
        val headers = sections.runningFold(0) { at, s -> at + 1 + s.trips.size }.dropLast(1)
        val spacing = 30
        val height = 2000
        val starts = sizes.runningFold(0) { at, size -> at + size + spacing }.dropLast(1)
        val bottom = starts.last() + sizes.last() - height
        var last = -1f
        for (p in (0..bottom step 7) + bottom) {
            val first = starts.indexOfLast { it <= p }
            val shown = sizes.indices.filter { starts[it] < p + height && starts[it] + sizes[it] + spacing > p } // as Compose lists them
                .map { Shown(it, starts[it] - p, sizes[it]) }.toMutableList()
            // The month header pinned at the top, listed before the first item, as Compose lists it.
            val header = headers.last { it <= first }
            if (header < first) shown.add(0, Shown(header, 0, sizes[header]))
            val place = listPlace(first, p - starts[first], shown, end = height, spacing = spacing)
            val fraction = map.fractionOf(place.scrolled, place.onScreen)
            assertTrue("at $p px: $fraction after $last", fraction >= last - 1e-5f)
            if (p == 0) assertEquals(0f, fraction)
            last = fraction
        }
        assertEquals(1f, last, 1e-4f)
    }

    @Test
    fun theScrubber_isForLongListsOverSeveralYears() {
        val oneYear = monthSections((1..30).map { trip("t$it", "2025-01-${(it % 28 + 1).toString().padStart(2, '0')}") })
        assertFalse(wantsScrubber(oneYear))
        val twoYears = monthSections((1..20).map { trip("t$it", if (it <= 10) "2025-05-01" else "2024-05-01") })
        assertTrue(wantsScrubber(twoYears))
        assertFalse(wantsScrubber(twoYears.map { it.copy(trips = it.trips.take(5)) })) // only 10 trips
    }
}
