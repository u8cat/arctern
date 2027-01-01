package pl.u8cat.arctern

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.u8cat.arctern.data.Airport
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.util.Attention
import pl.u8cat.arctern.util.Connections
import pl.u8cat.arctern.util.Connections.Kind
import pl.u8cat.arctern.util.Connections.Level
import pl.u8cat.arctern.util.Format
import pl.u8cat.arctern.util.NumberStyle
import pl.u8cat.arctern.util.Units
import java.time.Instant

/** Round 2 of the app test: actual times in the future, the same flight twice, spelling, long countdowns. */
class ChecksRound2Test {

    private fun utc(iso: String) = Instant.parse(iso).toEpochMilli()

    private val ref = ReferenceData(
        airports = listOf(
            Airport("ORD", "KORD", "O'Hare", "Chicago", "United States", 41.9786, -87.9048),
            Airport("EWR", "KEWR", "Newark Liberty", "Newark", "United States", 40.6925, -74.1687),
        ).associateBy { it.iata },
        airlines = emptyMap(),
        planes = emptyMap(),
    )

    /** Planned 10:00–12:00 UTC on Jan 1, 2025, about 1,150 km. */
    private val planned = Flight(
        id = "f", flightDate = utc("2025-01-01T00:00:00Z"), flightNumber = "XQ123", departureIata = "ORD", arrivalIata = "EWR",
        depUtc = utc("2025-01-01T10:00:00Z"), arrUtc = utc("2025-01-01T12:00:00Z"), distance = 1150.0,
    )

    private fun futureTimes(issues: List<Connections.Issue>) = issues.filter { it.kind == Kind.FUTURE_TIME }

    @Test
    fun anActualTimeAfterNow_isAnError_namingTheTime() {
        val now = utc("2025-01-01T11:00:00Z")
        val f = planned.copy(actualDepUtc = utc("2025-01-01T10:05:00Z"), takeoffUtc = utc("2025-01-01T10:20:00Z"),
            landingUtc = utc("2025-01-01T11:40:00Z"))
        val issue = futureTimes(Connections.flightIssues(f, now = now)).single()
        assertEquals(Level.ERROR, issue.level)
        assertEquals("landing", issue.from)
        assertEquals(40L, issue.gapMinutes)
        // Can't be confirmed away; shown in Needs attention.
        val issues = Connections.check(listOf(f.copy(confirmed = true)), ref, now = now)["f"]
        assertEquals(Level.ERROR, Connections.marker(f.copy(confirmed = true), issues))
        assertTrue(Attention.needed(f.copy(confirmed = true), issues))
        // A few minutes ahead is a clock a little off, not the future.
        val stamped = f.copy(landingUtc = utc("2025-01-01T11:00:00Z") + Connections.FUTURE_MINUTES * 60_000L)
        assertEquals(emptyList<Any>(), futureTimes(Connections.flightIssues(stamped, now = now)))
        // Each time in the future is named, in order; a cancelled flight's too.
        val ahead = planned.copy(actualDepUtc = utc("2025-01-01T12:00:00Z"), takeoffUtc = utc("2025-01-01T12:15:00Z"),
            landingUtc = utc("2025-01-01T13:30:00Z"), actualArrUtc = utc("2025-01-01T13:40:00Z"))
        assertEquals(listOf("gate out", "takeoff", "landing", "gate in"), futureTimes(Connections.flightIssues(ahead, now = now)).map { it.from })
        val cancelled = Connections.flightIssues(planned.copy(cancelled = true, takeoffUtc = utc("2025-01-02T10:00:00Z")), now = now)
        assertEquals(listOf(Level.ERROR to Kind.FUTURE_TIME, Level.WARNING to Kind.CANCELLED_FLOWN), cancelled.map { it.level to it.kind })
        // Once the time has come, nothing.
        assertNull(Connections.check(listOf(f), ref, now = utc("2025-01-01T12:30:00Z"))["f"])
    }

    @Test
    fun theSameFlightTwice_isAWarningOnBoth() {
        // Dates only, so no overlap or connection checks join in.
        val a = Flight(id = "a", flightDate = utc("2025-03-01T00:00:00Z"), flightNumber = "XQ123", departureIata = "ORD",
            departureIcao = "KORD", arrivalIata = "EWR")
        val b = a.copy(id = "b", flightNumber = "xq 123", departureIata = "") // the same airport by its ICAO code
        val issues = Connections.check(listOf(a, b), ref)
        val onA = issues["a"].orEmpty().single()
        val onB = issues["b"].orEmpty().single()
        assertEquals(Level.WARNING to Kind.DUPLICATE, onA.level to onA.kind)
        assertEquals(Level.WARNING to Kind.DUPLICATE, onB.level to onB.kind)
        assertSame(b, onA.other)
        assertSame(a, onB.other)
        assertEquals(listOf("ORD", "EWR"), listOf(onA.from, onA.to))
        assertNull(Connections.marker(a.copy(confirmed = true), issues["a"])) // possible (a turnback flown again): confirmable
        // Not when one was cancelled, or the date, the number or an airport differs, or there is no number.
        assertTrue(Connections.check(listOf(a, b.copy(cancelled = true)), ref).isEmpty())
        assertTrue(Connections.check(listOf(a, b.copy(flightDate = utc("2025-03-02T00:00:00Z"))), ref).isEmpty())
        assertTrue(Connections.check(listOf(a, b.copy(flightNumber = "XQ124")), ref).isEmpty())
        assertTrue(Connections.check(listOf(a, b.copy(arrivalIata = "ORD")), ref).values.flatten().none { it.kind == Kind.DUPLICATE })
        assertTrue(Connections.check(listOf(a.copy(flightNumber = ""), b.copy(flightNumber = "")), ref).isEmpty())
        // A number without an airline code is the same flight only with the same airline.
        val jet = a.copy(flightNumber = "902", airlineName = "Example Air")
        assertTrue(Connections.check(listOf(jet, b.copy(flightNumber = "902", airlineName = "Other Air")), ref).isEmpty())
        assertEquals(2, Connections.check(listOf(jet, b.copy(flightNumber = "902", airlineName = "example air")), ref).size)
        // Three times: one warning each.
        val c = a.copy(id = "c")
        assertEquals(listOf(1, 1, 1), Connections.check(listOf(a, b, c), ref).let { m -> listOf("a", "b", "c").map { m[it].orEmpty().size } })
    }

    @Test
    fun theSameFlightTwiceWithItsTimes_alsoOverlaps() {
        val issues = Connections.check(listOf(planned, planned.copy(id = "g")), ref, now = utc("2025-06-01T00:00:00Z"))
        assertEquals(setOf(Kind.OVERLAP, Kind.DUPLICATE), issues["f"].orEmpty().map { it.kind }.toSet())
    }

    @Test
    fun anAirportNotFound_isSpelledTheAmericanWay() {
        assertEquals("Airport not recognized", Attention.Missing.AIRPORT.text)
    }

    @Test
    fun longCountdowns_groupTheirDays() {
        val before = Units.numbers
        try {
            Units.numbers = NumberStyle.COMMA_POINT
            assertEquals("In 26,663 days", Format.countdownDays(26_663))
            assertEquals("In 26,663 days", Format.countdown(26_663L * 24 * 60 + 5))
            assertEquals("In 1 day", Format.countdownDays(1))
            assertEquals("Today", Format.countdownDays(0))
            Units.numbers = NumberStyle.POINT_COMMA
            assertEquals("In 1.234 days", Format.countdown(1_234L * 24 * 60))
        } finally {
            Units.numbers = before
        }
    }
}
