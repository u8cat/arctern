package pl.u8cat.arctern

import pl.u8cat.arctern.data.Payment
import pl.u8cat.arctern.data.Airport
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.util.Connections
import pl.u8cat.arctern.util.Csv
import pl.u8cat.arctern.util.Format
import pl.u8cat.arctern.util.Groups
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** Connected flights (Flight.grouped): the connection rule, CSV, and the checks. Made-up flights only. */
class GroupsTest {

    private fun utc(iso: String) = Instant.parse(iso).toEpochMilli()

    private fun flight(id: String, from: String, to: String, dep: String, arr: String, booking: String = "") = Flight(
        id = id, flightDate = Format.parseIso(dep.take(10))!!, departureIata = from, arrivalIata = to,
        depUtc = utc(dep), arrUtc = utc(arr), bookingReference = booking,
    )

    // London → Frankfurt → Singapore, then home from Singapore four days later.
    private val first = flight("a", "LHR", "FRA", "2025-03-01T07:00:00Z", "2025-03-01T08:30:00Z", booking = "XYZ789")
    private val second = flight("b", "FRA", "SIN", "2025-03-01T11:00:00Z", "2025-03-02T04:00:00Z")
    private val home = flight("c", "SIN", "LHR", "2025-03-06T15:00:00Z", "2025-03-07T05:00:00Z")

    private fun connected(vararg flights: Flight) = Groups.connectedIds(flights.map(Groups::leg))

    @Test
    fun aFlightFromWhereTheLastOneLanded_withinADay_isAConnection() {
        assertEquals(setOf("b"), connected(first, second, home)) // home leaves 4 days later: a new trip
    }

    @Test
    fun aReturnFlight_isNotAConnection_evenTheSameDay() {
        val back = flight("r", "FRA", "LHR", "2025-03-01T18:00:00Z", "2025-03-01T18:45:00Z")
        assertEquals(emptySet<String>(), connected(first, back))
    }

    @Test
    fun differentBookingReferences_areSeparateTickets_butOneMissingStillConnects() {
        assertEquals(emptySet<String>(), connected(first, second.copy(bookingReference = "QQQ111")))
        assertEquals(setOf("b"), connected(first, second.copy(bookingReference = "xyz789"))) // same code, any case
    }

    @Test
    fun moreThan24Hours_orACancelledFlightBetween_decide() {
        val late = second.copy(depUtc = utc("2025-03-02T09:00:00Z"), arrUtc = utc("2025-03-03T02:00:00Z"))
        assertEquals(emptySet<String>(), connected(first, late)) // 24.5 h after landing
        // A cancelled flight doesn't count as "the flight before": the connection is to the one before it.
        val cancelled = flight("x", "FRA", "MUC", "2025-03-01T09:30:00Z", "2025-03-01T10:30:00Z").copy(cancelled = true)
        assertEquals(setOf("b"), connected(first, cancelled, second))
    }

    @Test
    fun theRule_setsOnlyTheFlightsAsked_andTripsFollowTheFlags() {
        val logbook = listOf(home, second, first) // any order
        val onlyNew = Groups.applyRule(logbook, ids = setOf("c"))
        assertFalse(onlyNew.single { it.id == "b" }.grouped) // not asked: kept as it was
        val all = Groups.applyRule(logbook)
        assertTrue(all.single { it.id == "b" }.grouped)
        assertEquals(listOf(listOf("a", "b"), listOf("c")), Groups.trips(all).map { trip -> trip.map { it.id } })
        assertEquals("a", Groups.previous(all.single { it.id == "b" }, all)?.id)
    }

    @Test
    fun aFlightAddedByHand_joinsTheFlightsBeforeAndAfterIt() {
        // Logged: London → Frankfurt, then (later) Singapore → London. Add the missing Frankfurt → Singapore leg.
        val (added, next) = Groups.onAdded(listOf(first, home), second, keepAddedFlag = false)
        assertTrue(added.grouped)
        assertEquals(null, next) // home leaves days later: still a new trip
        // Add the first leg after the second was logged: the second now connects to it.
        val (firstAdded, secondNow) = Groups.onAdded(listOf(second, home), first, keepAddedFlag = false)
        assertFalse(firstAdded.grouped)
        assertTrue(secondNow!!.grouped)
        // The user's own choice in the form is kept for the added flight; its neighbour still follows the rule.
        val (kept, _) = Groups.onAdded(listOf(first), second.copy(grouped = false), keepAddedFlag = true)
        assertFalse(kept.grouped)
        // Inserted between two connected flights without connecting to the later one: that one is cut loose.
        val stray = flight("s", "FRA", "MUC", "2025-03-01T09:00:00Z", "2025-03-01T10:00:00Z")
        val (_, cut) = Groups.onAdded(listOf(first, second.copy(grouped = true)), stray, keepAddedFlag = false)
        assertFalse(cut!!.grouped)
    }

    @Test
    fun csv_keepsTheFlag_andSaysWhenAFileHasIt() {
        val text = Csv.serialize(listOf(first, second.copy(grouped = true)))
        assertTrue(Csv.declaresConnections(text))
        assertEquals(listOf(false, true), Csv.parseFlights(text).map { it.grouped })
        assertFalse(Csv.declaresConnections("Date,From,To\n2025-03-01,LHR,FRA\n"))
    }

    @Test
    fun aConnectionWithItsOwnPrice_isAnError_itsOwnBookingAWarning_andOneNotFollowingItsFlight_anError() {
        val lhr = Airport("LHR", "EGLL", "Heathrow", "London", "United Kingdom", 51.47, -0.45, "Europe/London")
        val fra = Airport("FRA", "EDDF", "Frankfurt", "Frankfurt", "Germany", 50.03, 8.56, "Europe/Berlin")
        val sin = Airport("SIN", "WSSS", "Changi", "Singapore", "Singapore", 1.36, 103.99, "Asia/Singapore")
        val ref = ReferenceData(listOf(lhr, fra, sin).associateBy { it.iata }, emptyMap(), emptyMap())
        val paid = Connections.check(listOf(first, second.copy(grouped = true, payments = listOf(Payment(500.0, "EUR")))), ref)
        assertEquals(listOf(Connections.Kind.TRIP_PAYMENT), paid["b"].orEmpty().map { it.kind })
        assertEquals(Connections.Level.ERROR, Connections.marker(second.copy(confirmed = true), paid["b"])) // can't be confirmed away
        val booked = Connections.check(listOf(first, second.copy(grouped = true, bookingReference = "ABC123")), ref)
        assertEquals(Connections.Level.WARNING, Connections.marker(second, booked["b"]))
        val broken = Connections.check(listOf(first, home.copy(grouped = true)), ref)
        // (It also gets the usual warning that FRA → SIN can't be covered on the ground in four days.)
        val gap = broken["c"].orEmpty().single { it.kind == Connections.Kind.TRIP_BREAK }
        assertEquals(listOf("FRA", "SIN", Connections.Level.ERROR.name), listOf(gap.from, gap.to, gap.level.name))
        assertEquals(Connections.Level.ERROR, Connections.marker(home.copy(grouped = true, confirmed = true), broken["c"])) // can't be confirmed away
        assertTrue(Connections.check(listOf(first, second.copy(grouped = true)), ref).isEmpty())
    }

    @Test
    fun merging_joinsWholeTrips_thatFollowOneAnother_atTheSameAirport() {
        // Singapore → Sydney four days after landing there: a trip of its own.
        val onward = flight("d", "SIN", "SYD", "2025-03-06T15:00:00Z", "2025-03-06T23:00:00Z")
        val tripOne = listOf(first, second.copy(grouped = true))
        // Choosing one leg of a trip takes the whole trip; the later trip's first flight becomes grouped.
        val (problem, changed) = Groups.merge(tripOne + onward, setOf("b", "d"))
        assertEquals(null, problem)
        assertEquals(listOf("d" to true), changed.map { it.id to it.grouped })
        // Any gap is fine when the user merges (four days in Singapore here).
        assertEquals(null, Groups.merge(tripOne + onward, setOf("a", "d")).first)
    }

    @Test
    fun merging_isRefused_withTheReason() {
        val tripOne = listOf(first, second.copy(grouped = true))
        fun kind(flights: List<Flight>, ids: Set<String>) = Groups.merge(flights, ids).let { (p, changed) ->
            assertTrue(changed.isEmpty())
            p?.kind
        }
        assertEquals(Groups.MergeProblem.Kind.ONE_TRIP, kind(tripOne, setOf("a", "b")))
        assertEquals(Groups.MergeProblem.Kind.ONE_TRIP, kind(tripOne + home, setOf("c")))
        val cancelled = home.copy(cancelled = true)
        assertEquals(Groups.MergeProblem.Kind.CANCELLED, kind(tripOne + cancelled, setOf("a", "c")))
        // "home" comes between the first trip and a later flight from London.
        val later = flight("e", "LHR", "DUB", "2025-03-10T09:00:00Z", "2025-03-10T10:20:00Z")
        val between = Groups.merge(tripOne + home + later, setOf("a", "e")).first!!
        assertEquals(Groups.MergeProblem.Kind.BETWEEN to "c", between.kind to between.flight?.id)
        // Flying straight back to where the trip came from is a return flight, not a connection.
        val back = flight("r", "FRA", "LHR", "2025-03-01T18:00:00Z", "2025-03-01T19:45:00Z")
        val returning = Groups.merge(listOf(first, back), setOf("a", "r")).first!!
        assertEquals(listOf("RETURN", "a", "r"), listOf(returning.kind.name, returning.flight?.id, returning.next?.id))
        // The first trip lands in Singapore; a flight leaving London can't continue it.
        val airport = Groups.merge(tripOne + later, setOf("b", "e")).first!!
        assertEquals(listOf("AIRPORT", "b", "e"), listOf(airport.kind.name, airport.flight?.id, airport.next?.id))
    }

    @Test
    fun deletingAFlight_letsTheFlightGroupedToItStartATrip() {
        val third = flight("t", "SIN", "SYD", "2025-03-02T06:00:00Z", "2025-03-02T14:00:00Z").copy(grouped = true)
        val trip = listOf(first, second.copy(grouped = true), third)
        assertEquals(listOf("t"), Groups.afterDeleting(trip, setOf("b")).map { it.id })
        assertEquals(listOf("b"), Groups.afterDeleting(trip, setOf("a")).map { it.id })
        assertEquals(emptyList<String>(), Groups.afterDeleting(trip, setOf("a", "b", "t")).map { it.id })
        assertTrue(Groups.afterDeleting(trip, setOf("a")).all { !it.grouped })
    }
}
