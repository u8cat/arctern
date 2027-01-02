package pl.u8cat.arctern

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.u8cat.arctern.data.DashboardNotes
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightNote
import pl.u8cat.arctern.data.FlightTimes
import pl.u8cat.arctern.data.TaxiTimes
import pl.u8cat.arctern.ui.screens.tripMinutes
import pl.u8cat.arctern.ui.screens.tripSummary
import pl.u8cat.arctern.util.Format
import java.time.Instant

/**
 * Time rules from the second emulator test: a flight with only a date leaves at the end of it, a duration never sets an
 * actual time against a planned one, and a duration beside two clocks is between the minutes they show.
 */
class TimeRulesReviewTest {
    private val minute = 60_000L
    private val hour = 60 * minute
    private val day = 24 * hour
    private fun utc(s: String) = Instant.parse(s).toEpochMilli()

    private val date = utc("2026-03-14T00:00:00Z")

    /** A flight with only a date, and a duration (as from its distance). */
    private val dateOnly = Flight(id = "d", flightDate = date, departureIata = "LHR", arrivalIata = "CDG", durationMinutes = 70)

    @Test
    fun aFlightWithOnlyADate_leavesAtTheEndOfIt() {
        assertFalse(FlightTimes.hasDepartureTime(dateOnly))
        assertEquals(date + day, FlightTimes.leavesAt(dateOnly))
        assertFalse(FlightTimes.departedBy(dateOnly, date + 23 * hour + 59 * minute)) // still to come all its day
        assertTrue(FlightTimes.departedBy(dateOnly, date + day))
        // Landed, as recorded: it has left, whatever the hour.
        val landed = dateOnly.copy(landingUtc = date + 10 * hour)
        assertEquals(date + 10 * hour, FlightTimes.leavesAt(landed))
        assertTrue(FlightTimes.departedBy(landed, date + 11 * hour))
        // A time of day still decides.
        assertTrue(FlightTimes.departedBy(dateOnly.copy(depUtc = date + 9 * hour), date + 10 * hour))
        assertEquals(date + 9 * hour + 30 * minute, FlightTimes.leavesAt(dateOnly.copy(depUtc = date + 9 * hour + 30 * minute)))
    }

    @Test
    fun onTheDashboard_aFlightWithOnlyADate_isNextAllItsDay_neverOnTheWayOrJustLandedByAGuess() {
        val noon = date + 12 * hour
        val v = DashboardNotes.view(listOf(dateOnly), emptyMap(), noon)
        assertEquals("d", v.top?.id)
        assertFalse(v.topOnTheWay)
        assertNull(v.landed)
        assertFalse(DashboardNotes.timed(dateOnly, null))
        assertNull(DashboardNotes.arrives(dateOnly, null)) // no arrival by its duration from a departure made up
        assertFalse(DashboardNotes.onTheWay(dateOnly, null, noon))
        // Its Now buttons show on its date (from an hour before it begins), not earlier.
        assertTrue(DashboardNotes.stepsShown(dateOnly, null, date - 30 * minute))
        assertTrue(DashboardNotes.stepsShown(dateOnly, null, noon))
        assertFalse(DashboardNotes.stepsShown(dateOnly, null, date - 2 * hour))
        // Once its date is over: taken, but neither on the way nor just landed on a guess.
        val after = date + day + hour
        val later = DashboardNotes.view(listOf(dateOnly), emptyMap(), after)
        assertNull(later.top)
        assertNull(later.landed)
        // An arrival the user expects doesn't make it arrived either.
        val expected = FlightNote(arrives = date + 15 * hour)
        assertEquals(date + 15 * hour, DashboardNotes.arrives(dateOnly, expected))
        assertNull(DashboardNotes.arrivedAt(dateOnly, expected, after))
        assertFalse(DashboardNotes.justLanded(dateOnly, expected, after))
        // Times recorded do: off the gate at 10:00 (then expected at the gate after its 70 minutes), then at the gate.
        val left = dateOnly.copy(actualDepUtc = date + 10 * hour)
        assertTrue(DashboardNotes.onTheWay(left, null, date + 10 * hour + 30 * minute))
        assertEquals(date + 11 * hour + 10 * minute, DashboardNotes.arrives(left, null))
        val atGate = left.copy(actualArrUtc = date + 11 * hour)
        assertEquals("d", DashboardNotes.view(listOf(atGate), emptyMap(), noon).landed?.id)
    }

    @Test
    fun anEstimatedDeparture_timesAFlightWithOnlyADate_andMovesNoArrival() {
        // The arrival set first stays where it was: there was no departure to move it from.
        val n = DashboardNotes.withDeparture(dateOnly, FlightNote(arrives = date + 15 * hour), date + 13 * hour)
        assertEquals(date + 13 * hour, n.departs)
        assertEquals(date + 15 * hour, n.arrives)
        assertTrue(DashboardNotes.timed(dateOnly, n))
        // The departure alone: expected at the gate after its duration, and on the way once it has left.
        val alone = DashboardNotes.withDeparture(dateOnly, null, date + 13 * hour)
        assertNull(alone.arrives)
        assertEquals(date + 14 * hour + 10 * minute, DashboardNotes.arrives(dateOnly, alone))
        val v = DashboardNotes.view(listOf(dateOnly), mapOf("d" to alone), date + 13 * hour + 10 * minute)
        assertEquals("d", v.top?.id)
        assertTrue(v.topOnTheWay)
    }

    @Test
    fun aDuration_neverSetsAnActualTimeAgainstAPlannedOne() {
        // Planned 10:00 to 06:00 the next day (20 h); off the gate 2 h late.
        val f = Flight(id = "x", flightDate = date, departureIata = "SYD", arrivalIata = "LHR",
            depUtc = date + 10 * hour, arrUtc = date + day + 6 * hour, actualDepUtc = date + 12 * hour)
        // Nothing yet at the other end: the planned 20 h, not 18 h from the actual departure, at any time after.
        assertEquals(20 * 60, FlightTimes.minutesBetween(f))
        assertEquals(FlightTimes.Duration(20 * 60, estimated = false), FlightTimes.duration(f))
        assertTrue(FlightTimes.duration(f.copy(scheduledEstimated = true))!!.estimated)
        // Landed 09:00: the landing plus the usual taxi in, an estimate.
        val landed = f.copy(takeoffUtc = date + 12 * hour + 20 * minute, landingUtc = date + day + 9 * hour)
        assertEquals(21 * 60 + TaxiTimes.DEFAULT_IN, FlightTimes.minutesBetween(landed))
        assertTrue(FlightTimes.duration(landed)!!.estimated)
        // At the gate 09:12: both actual, exact.
        val arrived = landed.copy(actualArrUtc = date + day + 9 * hour + 12 * minute)
        assertEquals(21 * 60 + 12, FlightTimes.minutesBetween(arrived))
        assertFalse(FlightTimes.duration(arrived)!!.estimated)
        // Only the gate arrival and the takeoff: the takeoff less the usual taxi out (20 h 52 m from takeoff to the gate).
        assertEquals(20 * 60 + 52 + TaxiTimes.DEFAULT_OUT, FlightTimes.minutesBetween(arrived.copy(actualDepUtc = null)))
        // The gate arrival without a takeoff: both planned.
        assertEquals(20 * 60, FlightTimes.minutesBetween(f.copy(actualDepUtc = null, actualArrUtc = date + day + 9 * hour)))
    }

    @Test
    fun aTripsTime_likewise() {
        val first = Flight(id = "1", flightDate = date, depUtc = date + 8 * hour, arrUtc = date + 10 * hour, actualDepUtc = date + 9 * hour)
        val second = Flight(id = "2", flightDate = date, depUtc = date + 12 * hour, arrUtc = date + 15 * hour)
        // The first left an hour late, the second hasn't arrived: planned 08:00 to 15:00, not 09:00 to 15:00.
        assertEquals(7 * 60, tripMinutes(listOf(first, second)))
        assertEquals("Trip " + Format.duration(7 * 60), tripSummary(listOf(first, second), price = false, confirmation = false))
        // At the gate: actual both ends.
        assertEquals(6 * 60 + 20, tripMinutes(listOf(first, second.copy(actualArrUtc = date + 15 * hour + 20 * minute))))
        // Landed only: estimated from the landing.
        val landed = listOf(first, second.copy(landingUtc = date + 15 * hour))
        assertEquals(6 * 60 + TaxiTimes.DEFAULT_IN, tripMinutes(landed))
        assertEquals("Trip ~" + Format.duration(6 * 60 + TaxiTimes.DEFAULT_IN), tripSummary(landed, price = false, confirmation = false))
    }

    @Test
    fun aDurationBesideClocks_isBetweenTheMinutesTheyShow() {
        // 13:37:50 to 13:44:10 shows as 13:37 and 13:44: 7 minutes, not the 6 m 20 s between them.
        assertEquals(7, FlightTimes.span(utc("2026-03-14T13:37:50Z"), utc("2026-03-14T13:44:10Z")))
        assertEquals(0, FlightTimes.span(utc("2026-03-14T13:44:10Z"), utc("2026-03-14T13:44:50Z")))
        assertNull(FlightTimes.span(utc("2026-03-14T13:44:10Z"), utc("2026-03-14T13:44:10Z")))
        val f = Flight(id = "s", flightDate = date, actualDepUtc = utc("2026-03-14T13:37:50Z"), actualArrUtc = utc("2026-03-14T15:44:10Z"))
        assertEquals(2 * 60 + 7, FlightTimes.minutesBetween(f))
    }
}
