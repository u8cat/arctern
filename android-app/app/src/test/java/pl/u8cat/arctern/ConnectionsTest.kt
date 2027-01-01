package pl.u8cat.arctern

import pl.u8cat.arctern.data.Airport
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.Payment
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.util.Connections
import pl.u8cat.arctern.util.Connections.Kind
import pl.u8cat.arctern.util.Connections.Level
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class ConnectionsTest {

    private fun utc(iso: String) = Instant.parse(iso).toEpochMilli()

    private val ref = ReferenceData(
        airports = listOf(
            Airport("ORD", "KORD", "O'Hare", "Chicago", "United States", 41.9786, -87.9048),
            Airport("EWR", "KEWR", "Newark Liberty", "Newark", "United States", 40.6925, -74.1687),
            Airport("JFK", "KJFK", "John F. Kennedy", "New York", "United States", 40.6398, -73.7789),
            Airport("BOS", "KBOS", "Logan", "Boston", "United States", 42.3643, -71.0052),
        ).associateBy { it.iata },
        airlines = emptyMap(),
        planes = emptyMap(),
    )

    /** A flight with a plausible average speed (about 600 km/h over [km]). */
    private fun flight(id: String, from: String, to: String, dep: String, arr: String, km: Double = 0.0) =
        Flight(id = id, flightDate = 0L, departureIata = from, arrivalIata = to, depUtc = utc(dep), arrUtc = utc(arr), distance = km)

    private fun only(issues: Map<String, List<Connections.Issue>>, id: String) = issues[id].orEmpty().single()

    @Test
    fun overlappingFlights_areErrors() {
        val a = flight("a", "ORD", "EWR", "2025-01-01T10:00:00Z", "2025-01-01T12:00:00Z")
        val b = flight("b", "EWR", "BOS", "2025-01-01T11:30:00Z", "2025-01-01T12:30:00Z")
        val issues = Connections.check(listOf(b, a), ref)
        assertEquals(Kind.OVERLAP, only(issues, "a").kind)
        assertEquals(Level.ERROR, only(issues, "b").level)
    }

    @Test
    fun changingAirportsFasterThan200kmh_isAnError() {
        // Landing at Newark, leaving Boston (about 320 km away) an hour later.
        val a = flight("a", "ORD", "EWR", "2025-01-01T10:00:00Z", "2025-01-01T12:00:00Z")
        val b = flight("b", "BOS", "ORD", "2025-01-01T13:00:00Z", "2025-01-01T15:30:00Z")
        val issue = only(Connections.check(listOf(a, b), ref), "a")
        assertEquals(Kind.TOO_FAST, issue.kind)
        assertEquals(Level.ERROR, issue.level)
        assertTrue(issue.kmh > 200)
    }

    @Test
    fun airportChangeWithoutTimeForCheckIn_isAWarning() {
        // Newark to JFK is about 33 km: 90 minutes is possible, but with an hour for check-in it is too short.
        val a = flight("a", "ORD", "EWR", "2025-01-01T10:00:00Z", "2025-01-01T12:00:00Z")
        val b = flight("b", "JFK", "BOS", "2025-01-01T13:30:00Z", "2025-01-01T14:30:00Z")
        val issue = only(Connections.check(listOf(a, b), ref), "b")
        assertEquals(Kind.TOO_SHORT, issue.kind)
        assertEquals(Level.WARNING, issue.level)
        assertTrue(issue.neededMinutes > 90)
        val later = b.copy(depUtc = utc("2025-01-01T16:00:00Z"), arrUtc = utc("2025-01-01T17:00:00Z"))
        assertTrue(Connections.check(listOf(a, later), ref).isEmpty())
    }

    @Test
    fun tooShortConnectionAtTheSameAirport_isAWarning() {
        val a = flight("a", "ORD", "EWR", "2025-01-01T10:00:00Z", "2025-01-01T12:00:00Z")
        val quick = flight("b", "EWR", "BOS", "2025-01-01T12:20:00Z", "2025-01-01T13:20:00Z")
        assertEquals(Level.WARNING, only(Connections.check(listOf(a, quick), ref), "b").level)
        val fine = quick.copy(depUtc = utc("2025-01-01T12:45:00Z"), arrUtc = utc("2025-01-01T13:45:00Z"))
        assertTrue(Connections.check(listOf(a, fine), ref).isEmpty())
    }

    @Test
    fun flightSpeed_over2000IsAnError_over1000AWarning() {
        val supersonic = flight("s", "ORD", "EWR", "2025-01-01T10:00:00Z", "2025-01-01T10:20:00Z", km = 1150.0)
        val brisk = flight("b", "ORD", "EWR", "2025-02-01T10:00:00Z", "2025-02-01T11:05:00Z", km = 1150.0) // 1062 km/h
        val normal = flight("n", "ORD", "EWR", "2025-03-01T10:00:00Z", "2025-03-01T11:20:00Z", km = 1150.0) // 863 km/h, a tailwind
        val issues = Connections.check(listOf(supersonic, brisk, normal), ref)
        assertEquals(Level.ERROR, only(issues, "s").level)
        assertEquals(Kind.FLIGHT_SPEED, only(issues, "b").kind)
        assertEquals(Level.WARNING, only(issues, "b").level)
        assertNull(issues["n"])
    }

    @Test
    fun aFlightThatLeft_withOnlyItsPlannedArrival_isTimedByItsPlannedTimes() {
        // Planned 10:00–12:00 over 1,500 km, left at 11:30, no arrival recorded: 750 km/h, not 3,000.
        val f = flight("u", "ORD", "EWR", "2025-01-01T10:00:00Z", "2025-01-01T12:00:00Z", km = 1500.0).copy(actualDepUtc = utc("2025-01-01T11:30:00Z"))
        assertNull(Connections.check(listOf(f), ref, now = utc("2025-01-01T12:30:00Z"))["u"])
        assertNull(Connections.check(listOf(f), ref, now = utc("2025-01-02T11:00:00Z"))["u"]) // 23.5 hours on
        // A day on, and a year on, still its planned times: an actual departure never goes with a planned arrival.
        assertNull(Connections.check(listOf(f), ref, now = utc("2025-01-02T12:00:00Z"))["u"])
        assertNull(Connections.check(listOf(f), ref, now = utc("2026-01-01T12:00:00Z"))["u"])
        // With its actual arrival, its actual times.
        val landed = f.copy(actualArrUtc = utc("2025-01-01T13:40:00Z"))
        assertNull(Connections.check(listOf(landed), ref, now = utc("2025-01-01T14:00:00Z"))["u"])
    }

    @Test
    fun confirmingAFlight_hidesWarningsButNotErrors() {
        val warning = listOf(Connections.Issue(Level.WARNING, Kind.FLIGHT_SPEED, null, false, "ORD", "EWR", 80, 1150.0, 0))
        val error = warning.map { it.copy(level = Level.ERROR) }
        val f = Flight(id = "f", flightDate = 0L)
        assertEquals(Level.WARNING, Connections.marker(f, warning))
        assertNull(Connections.marker(f.copy(confirmed = true), warning))
        assertEquals(Level.ERROR, Connections.marker(f.copy(confirmed = true), error))
        assertNull(Connections.marker(f, null))
    }

    @Test
    fun flightsWithoutUtcTimes_areSkipped() {
        val waiting = Flight(id = "w", flightDate = 0L, departureIata = "ORD", arrivalIata = "EWR", depHour = 10, arrHour = 12)
        val timed = flight("t", "ORD", "EWR", "1970-01-01T09:00:00Z", "1970-01-01T13:00:00Z")
        assertTrue(Connections.check(listOf(waiting, timed), ref).isEmpty())
    }

    private fun kinds(f: Flight) = Connections.flightIssues(f).map { it.level to it.kind }

    @Test
    fun timesOutOfOrder_areErrors() {
        val f = flight("t", "ORD", "EWR", "2025-01-01T10:00:00Z", "2025-01-01T12:00:00Z", 1100.0)
        assertEquals(emptyList<Any>(), kinds(f))
        val gateInFirst = f.copy(takeoffUtc = utc("2025-01-01T10:20:00Z"), landingUtc = utc("2025-01-01T11:50:00Z"),
            actualArrUtc = utc("2025-01-01T11:40:00Z"))
        val issue = Connections.flightIssues(gateInFirst).single()
        assertEquals(Level.ERROR to Kind.TIME_ORDER, issue.level to issue.kind)
        assertEquals(listOf("landing", "gate in", 10L), listOf(issue.from, issue.to, issue.gapMinutes))
        // Takeoff and landing can't share a minute; a gate time may round to the runway's.
        val sameMinute = utc("2025-01-01T10:20:00Z")
        assertEquals(listOf(Level.ERROR to Kind.TIME_ORDER), kinds(f.copy(takeoffUtc = sameMinute, landingUtc = sameMinute)))
        assertEquals(emptyList<Any>(), kinds(f.copy(actualDepUtc = sameMinute, takeoffUtc = sameMinute)))
        // Planned times the wrong way round: an error, estimates too (no estimate can arrive before it leaves)…
        val swapped = f.copy(arrUtc = utc("2025-01-01T09:00:00Z"))
        assertEquals(listOf(Level.ERROR to Kind.TIME_ORDER), kinds(swapped))
        assertEquals(listOf(Level.ERROR to Kind.TIME_ORDER), kinds(swapped.copy(scheduledEstimated = true)))
        // …and not also a flight that "arrives before it leaves".
        assertEquals(listOf(Kind.TIME_ORDER), Connections.check(listOf(swapped), ref)["t"].orEmpty().map { it.kind })
    }

    @Test
    fun longTaxis_timesFarFromTheSchedule_andOddDurations_areWarnings() {
        val f = flight("w", "ORD", "EWR", "2025-01-01T10:00:00Z", "2025-01-01T12:00:00Z", 1100.0)
        val taxi = f.copy(actualDepUtc = utc("2025-01-01T10:00:00Z"), takeoffUtc = utc("2025-01-01T13:30:00Z"))
        assertEquals(listOf(Level.WARNING to Kind.TAXI), kinds(taxi))
        assertEquals("out", Connections.flightIssues(taxi).single().from)
        assertEquals(listOf(Level.WARNING to Kind.OFF_SCHEDULE), kinds(f.copy(actualDepUtc = utc("2025-01-02T11:00:00Z")))) // a day late
        assertEquals(listOf(Level.WARNING to Kind.OFF_SCHEDULE), kinds(f.copy(actualDepUtc = utc("2025-01-01T07:30:00Z")))) // 2.5 h early
        assertEquals(emptyList<Any>(), kinds(f.copy(actualDepUtc = utc("2025-01-01T20:00:00Z"), scheduledEstimated = true)))
        val long = flight("l", "ORD", "EWR", "2025-01-01T10:00:00Z", "2025-01-02T07:00:00Z", 12000.0)
        assertEquals(listOf(Level.WARNING to Kind.FLIGHT_LONG), kinds(long))
    }

    @Test
    fun aFlightTooSlowInTheAir_isAWarning() {
        // 300 km in 4 h gate to gate: 3 h 38 m in the air less the default taxi times, about 82 km/h.
        val slow = flight("s", "ORD", "EWR", "2025-01-01T10:00:00Z", "2025-01-01T14:00:00Z", 300.0)
        val issue = Connections.check(listOf(slow), ref)["s"].orEmpty().single()
        assertEquals(Level.WARNING to Kind.FLIGHT_SLOW, issue.level to issue.kind)
        assertEquals(218L, issue.gapMinutes)
        // Measured from takeoff to landing: 300 km in 1 h is fine, however long the taxiing.
        val flown = slow.copy(takeoffUtc = utc("2025-01-01T12:00:00Z"), landingUtc = utc("2025-01-01T13:00:00Z"))
        assertTrue(Connections.check(listOf(flown), ref)["s"].orEmpty().none { it.kind == Kind.FLIGHT_SLOW })
        // A short hop may well average little: not checked.
        val hop = flight("h", "ORD", "EWR", "2025-01-01T10:00:00Z", "2025-01-01T11:30:00Z", 80.0)
        assertNull(Connections.check(listOf(hop), ref)["h"])
    }

    @Test
    fun statusAirportsPaymentsAndSeat_areChecked() {
        val f = flight("x", "ORD", "EWR", "2025-01-01T10:00:00Z", "2025-01-01T12:00:00Z", 1100.0)
        assertEquals(listOf(Level.WARNING to Kind.CANCELLED_FLOWN), kinds(f.copy(cancelled = true, takeoffUtc = utc("2025-01-01T10:20:00Z"))))
        assertEquals(listOf(Level.WARNING to Kind.CANCELLED_FLOWN), kinds(f.copy(cancelled = true, trackDistance = 1100.0)))
        // Impossible: not flown yet landed elsewhere; diverted to where it was going anyway.
        assertEquals(listOf(Level.ERROR to Kind.CANCELLED_DIVERTED), kinds(f.copy(cancelled = true, divertedTo = "BOS")))
        assertEquals(listOf(Level.ERROR to Kind.DIVERTED_HOME), kinds(f.copy(divertedTo = "ewr")))
        assertEquals(emptyList<Any>(), kinds(f.copy(divertedTo = "BOS")))
        assertEquals(listOf(Level.WARNING to Kind.SAME_AIRPORT), kinds(f.copy(arrivalIata = "ORD")))
        // Paid a day or two after the flight date: possible across time zones far apart; later, impossible. Money back
        // may come any time.
        fun paid(days: Int, amount: Double = 100.0) = f.copy(payments = listOf(Payment(amount, "USD", date = f.flightDate + days * 86_400_000L)))
        assertEquals(listOf(Level.WARNING to Kind.PAID_AFTER), kinds(paid(1)))
        assertEquals(listOf(Level.WARNING to Kind.PAID_AFTER), kinds(paid(2)))
        assertEquals(listOf(Level.ERROR to Kind.PAID_AFTER), kinds(paid(3)))
        assertEquals(emptyList<Any>(), kinds(paid(0))) // paid on the day
        assertEquals(emptyList<Any>(), kinds(paid(30, -100.0))) // a refund, a month later
        // A trip's payments may be for its last flight: a bag paid on the way back.
        val back = f.copy(id = "back", flightDate = f.flightDate + 7 * 86_400_000L)
        assertEquals(emptyList<Any>(), Connections.flightIssues(paid(7), tripLast = back).map { it.level to it.kind })
        assertEquals(back, Connections.flightIssues(paid(10), tripLast = back).single().other)
        // Cashback of 100 % at most.
        assertEquals(emptyList<Any>(), kinds(f.copy(payments = listOf(Payment(100.0, "USD", adjustment = -1.0)))))
        assertEquals(listOf(Level.ERROR to Kind.CASHBACK_OVER), kinds(f.copy(payments = listOf(Payment(100.0, "USD", adjustment = -1.2)))))
        assertEquals(listOf(Level.WARNING to Kind.SEAT_TYPE), kinds(f.copy(seatNumber = "32a", seatType = "Aisle")))
        assertEquals(emptyList<Any>(), kinds(f.copy(seatNumber = "32A", seatType = "Window")))
        assertEquals(emptyList<Any>(), kinds(f.copy(seatNumber = "32C", seatType = "Aisle")))
    }

    @Test
    fun whatCantHappen_isAnError_evenFromEstimatedTimes() {
        val a = flight("a", "LHR", "JFK", "2025-01-01T10:00:00Z", "2025-01-01T18:00:00Z", 5555.0).copy(scheduledEstimated = true)
        val b = flight("b", "JFK", "BOS", "2025-01-01T17:00:00Z", "2025-01-01T18:30:00Z", 300.0).copy(scheduledEstimated = true)
        // Estimated flights that overlap still can't both have been flown.
        assertEquals(listOf(Level.ERROR to Kind.OVERLAP), Connections.check(listOf(a, b), ref)["b"].orEmpty().map { it.level to it.kind })
        // An estimate of over 2,000 km/h gate to gate is faster than any airliner.
        val rocket = flight("r", "LHR", "JFK", "2025-01-02T10:00:00Z", "2025-01-02T12:00:00Z", 5555.0).copy(scheduledEstimated = true)
        assertEquals(listOf(Level.ERROR to Kind.FLIGHT_SPEED), Connections.check(listOf(rocket), ref)["r"].orEmpty().map { it.level to it.kind })
    }
}
