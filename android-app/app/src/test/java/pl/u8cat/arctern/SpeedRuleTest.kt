package pl.u8cat.arctern

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.u8cat.arctern.data.Airport
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightTimes
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.data.TaxiTimes
import pl.u8cat.arctern.ui.screens.countdownTo
import pl.u8cat.arctern.util.Connections
import pl.u8cat.arctern.util.Connections.Kind
import pl.u8cat.arctern.util.Connections.Level
import pl.u8cat.arctern.util.TimeStats
import java.time.Instant

/**
 * Never mix (the user, 2027-01-01): the speed check, time in the air and average speed pair times as durations do
 * ([FlightTimes.gates]), whatever the flight's age; and a date-only countdown by its date read as UTC. Made-up flights.
 */
class SpeedRuleTest {

    private fun utc(iso: String) = Instant.parse(iso).toEpochMilli()

    private val minute = 60_000L
    private val hour = 60 * minute
    private val day = 24 * hour
    private val taxi = TaxiTimes()

    private val ref = ReferenceData(
        airports = listOf(
            Airport("ORD", "KORD", "O'Hare", "Chicago", "United States", 41.9786, -87.9048),
            Airport("EWR", "KEWR", "Newark Liberty", "Newark", "United States", 40.6925, -74.1687),
        ).associateBy { it.iata },
        airlines = emptyMap(),
        planes = emptyMap(),
    )

    /** Planned to leave at [dep] and arrive 2 h later, over 1,500 km: 750 km/h gate to gate. */
    private fun planned(dep: Long) = Flight(
        id = "u", flightDate = Math.floorDiv(dep, day) * day, departureIata = "ORD", arrivalIata = "EWR",
        depUtc = dep, arrUtc = dep + 2 * hour, distance = 1500.0,
    )

    /** In the air by the planned times: 2 h less both default taxi times. */
    private val plannedAirMinutes = 120 - TaxiTimes.DEFAULT_OUT - TaxiTimes.DEFAULT_IN
    private val plannedKmh = 1500.0 / (plannedAirMinutes / 60.0)

    private fun now() = System.currentTimeMillis() / minute * minute

    @Test
    fun onlyAGateOutStamp_twoDaysOld_isTimedByItsPlannedTimes() {
        // Left the gate 90 minutes late, half an hour before its planned arrival, two days ago, and nothing recorded
        // after that: against the planned arrival it would be 3,000 km/h.
        val now = now()
        val f = planned(now - 2 * day).let { it.copy(actualDepUtc = it.depUtc!! + 90 * minute) }
        assertNull(Connections.check(listOf(f), ref, now)["u"])
        val speed = TimeStats.speed(f, taxi)!!
        assertEquals(plannedKmh, speed.kmh, 1e-9)
        assertTrue(speed.estimated)
        assertEquals(TimeStats.AirTime(plannedAirMinutes, estimated = true), TimeStats.airTime(f, taxi))
        assertEquals(120, FlightTimes.minutesBetween(f))
        // Just as when it had only left: no different a minute, a day or a year on.
        for (later in listOf(now - 2 * day + 100 * minute, now + day, now + 365 * day)) {
            assertNull(Connections.check(listOf(f), ref, later)["u"])
        }
    }

    @Test
    fun aFlightThatLeftAfterItsPlannedArrival_isNotInfinitelyFast() {
        // Left the gate 3 h late, an hour after its planned arrival, its arrival not recorded.
        val now = now()
        val f = planned(now - 2 * day).let { it.copy(actualDepUtc = it.depUtc!! + 3 * hour) }
        assertNull(Connections.check(listOf(f), ref, now)["u"])
        assertEquals(plannedKmh, TimeStats.speed(f, taxi)!!.kmh, 1e-9)
        assertEquals(TimeStats.AirTime(plannedAirMinutes, estimated = true), TimeStats.airTime(f, taxi))
        // Just left, the same.
        val justLeft = planned(now - 3 * hour - 10 * minute).let { it.copy(actualDepUtc = now - 10 * minute) }
        assertNull(Connections.check(listOf(justLeft), ref, now)["u"])
        // With its arrival recorded, its actual times: 40 minutes gate to gate is 2,250 km/h, an error.
        val quick = f.copy(actualArrUtc = f.actualDepUtc!! + 40 * minute)
        assertEquals(listOf(Level.ERROR to Kind.FLIGHT_SPEED), Connections.check(listOf(quick), ref, now)["u"].orEmpty().map { it.level to it.kind })
        // A landing goes with the gate-out stamp, plus the airport's taxi in: 20 minutes and that, still an error.
        val landed = f.copy(landingUtc = f.actualDepUtc!! + 20 * minute)
        assertEquals(listOf(Level.ERROR to Kind.FLIGHT_SPEED), Connections.check(listOf(landed), ref, now)["u"].orEmpty().map { it.level to it.kind })
    }

    @Test
    fun aTakeoffAlone_orALandingAlone_isNotSetAgainstAPlannedTime() {
        val now = now()
        val plan = planned(now - 2 * day)
        // Took off 90 minutes late, or landed 80 minutes early, nothing else recorded: the planned times, both ends.
        for (f in listOf(plan.copy(takeoffUtc = plan.depUtc!! + 90 * minute), plan.copy(landingUtc = plan.depUtc!! + 40 * minute))) {
            assertNull(Connections.check(listOf(f), ref, now)["u"])
            assertEquals(plannedKmh, TimeStats.speed(f, taxi)!!.kmh, 1e-9)
            assertEquals(TimeStats.AirTime(plannedAirMinutes, estimated = true), TimeStats.airTime(f, taxi))
        }
    }

    @Test
    fun aDateOnlyCountdown_countsFromTodaysUtcDate() {
        // Only a date: it leaves at the end of that date read as UTC, so it is "Today" until then, wherever the phone is.
        val f = Flight(id = "d", flightDate = utc("2025-06-10T00:00:00Z"), departureIata = "ORD", arrivalIata = "EWR")
        fun countdown(now: Long) = countdownTo(f, FlightTimes.leavesAt(f), now, timed = false)
        assertEquals("Today", countdown(utc("2025-06-10T00:00:00Z")))
        assertEquals("Today", countdown(utc("2025-06-10T23:59:00Z")))
        assertFalse(FlightTimes.departedBy(f, utc("2025-06-10T23:59:00Z")))
        assertTrue(FlightTimes.departedBy(f, utc("2025-06-11T00:00:00Z")))
        assertEquals("In 1 day", countdown(utc("2025-06-09T23:59:00Z")))
        assertEquals("In 2 days", countdown(utc("2025-06-08T00:00:00Z")))
    }
}
