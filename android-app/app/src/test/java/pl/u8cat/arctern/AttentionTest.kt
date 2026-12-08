package pl.u8cat.arctern

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.util.Attention
import pl.u8cat.arctern.util.Attention.Missing
import pl.u8cat.arctern.util.Connections

class AttentionTest {

    private val complete = Flight(
        id = "a", flightDate = 0L, flightNumber = "XQ123", airlineName = "Example Air", airlineIata = "XQ",
        departureIata = "LHR", departureName = "Heathrow", arrivalIata = "SIN", arrivalName = "Changi",
        depUtc = 1_000L, arrUtc = 2_000L,
    )

    private fun issue(level: Connections.Level) =
        Connections.Issue(level, Connections.Kind.OVERLAP, null, false, "LHR", "SIN", 0, 0.0, 0)

    @Test
    fun aCompleteFlightWithoutProblems_needsNothing() {
        assertEquals(emptyList<Missing>(), Attention.missing(complete))
        assertFalse(Attention.needed(complete, null))
    }

    @Test
    fun missingDetails_areListedInOrder() {
        val bare = complete.copy(depUtc = null, arrUtc = null, arrivalName = "")
        assertEquals(listOf(Missing.DEPARTURE_TIME, Missing.ARRIVAL_TIME, Missing.AIRPORT), Attention.missing(bare))
        // A flight without an airline (a private flight, say) needs nothing.
        assertEquals(emptyList<Missing>(), Attention.missing(complete.copy(airlineName = "", airlineIata = "")))
        // A local time waiting for its airport's time zone is still a time.
        assertEquals(emptyList<Missing>(), Attention.missing(complete.copy(depUtc = null, depHour = 9, depMinute = 30)))
        // A cancelled flight needs no details.
        assertEquals(emptyList<Missing>(), Attention.missing(bare.copy(cancelled = true)))
    }

    @Test
    fun problems_followTheMarker_soConfirmedWarningsDropOut() {
        val warning = listOf(issue(Connections.Level.WARNING))
        assertTrue(Attention.needed(complete, warning))
        assertEquals(1, Attention.problems(complete, warning).size)
        val confirmed = complete.copy(confirmed = true)
        assertFalse(Attention.needed(confirmed, warning))
        assertEquals(emptyList<Connections.Issue>(), Attention.problems(confirmed, warning))
        // Errors can't be confirmed away.
        val both = warning + issue(Connections.Level.ERROR)
        assertTrue(Attention.needed(confirmed, both))
        assertEquals(listOf(Connections.Level.ERROR), Attention.problems(confirmed, both).map { it.level })
    }
}
