package pl.u8cat.arctern

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.u8cat.arctern.data.DashboardNotes
import pl.u8cat.arctern.data.DashboardNotes.KEEP_MS
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightNote
import pl.u8cat.arctern.util.Backup
import java.io.File

/** 0.1.7's Dashboard: the flight on top, the coming week, the flight just taken, and the user's estimated times. */
class DashboardNotesTest {
    private val hour = 3_600_000L
    private val minute = 60_000L
    private val day = 24 * hour
    private val now = 1_830_000_000_000L // a made-up moment; flights are placed around it

    /** A flight planned to leave [dep] and arrive [arr] from now. */
    private fun flight(id: String, dep: Long, arr: Long?) =
        Flight(id = id, flightDate = Math.floorDiv(now + dep, day) * day, depUtc = now + dep, arrUtc = arr?.let { now + it })

    @Test
    fun onceLanded_theGateIsExpectedSoonAfter_whateverWasPlannedOrEstimated() {
        // Planned at the gate in 3 h, estimated in 4 h; it landed 2 h early.
        val early = flight("early", -5 * hour, 3 * hour).copy(takeoffUtc = now - 4 * hour, landingUtc = now - 10 * minute)
        val note = FlightNote(arrives = now + 4 * hour)
        assertEquals(now - 10 * minute + 7 * minute, DashboardNotes.arrives(early, note))
        assertEquals(now - 10 * minute + 7 * minute, DashboardNotes.arrives(early, null))
        // Not landed yet: the estimate, else the plan.
        val flying = early.copy(landingUtc = null)
        assertEquals(now + 4 * hour, DashboardNotes.arrives(flying, note))
        assertEquals(now + 3 * hour, DashboardNotes.arrives(flying, null))
    }

    @Test
    fun theNextFlightIsOnTop_andTheOthersThisWeekBelow() {
        val next = flight("next", 3 * hour + 47 * minute, 10 * hour)
        val back = flight("back", 22 * hour, 27 * hour)
        val later = flight("later", 5 * day, 5 * day + 7 * hour)
        val farAway = flight("far", 27 * day, 28 * day)
        val v = DashboardNotes.view(listOf(farAway, later, back, next), emptyMap(), now)
        assertEquals("next", v.top?.id)
        assertFalse(v.topOnTheWay)
        assertEquals(listOf("back", "later"), v.coming.map { it.id })
        assertNull(v.landed)
        // None this week: the next one is on top all the same.
        assertEquals("far", DashboardNotes.view(listOf(farAway), emptyMap(), now).top?.id)
    }

    @Test
    fun aFlightOnTheWay_replacesTheNextOne() {
        val flying = flight("flying", -hour, 5 * hour).copy(actualDepUtc = now - 50 * minute, takeoffUtc = now - 30 * minute)
        val next = flight("next", 20 * hour, 26 * hour)
        val v = DashboardNotes.view(listOf(next, flying), emptyMap(), now)
        assertEquals("flying", v.top?.id)
        assertTrue(v.topOnTheWay)
        assertEquals(listOf("next"), v.coming.map { it.id })
    }

    @Test
    fun aLaterDeparture_movesTheArrival_andTheUserCanSetTheArrival() {
        val f = flight("f", 3 * hour, 9 * hour)
        val late = DashboardNotes.withDeparture(f, null, now + 4 * hour + 30 * minute)
        assertEquals(now + 4 * hour + 30 * minute, late.departs)
        assertEquals(now + 10 * hour + 30 * minute, late.arrives) // 1 h 30 m later, as the departure
        assertEquals(now + 10 * hour + 30 * minute, DashboardNotes.arrives(f, late))
        val set = DashboardNotes.withArrival(late, now + 10 * hour)
        assertEquals(now + 10 * hour, DashboardNotes.arrives(f, set))
        // Moved again, from the estimate the user has: the arrival they set moves by as much.
        assertEquals(now + 10 * hour + 15 * minute, DashboardNotes.withDeparture(f, set, now + 4 * hour + 45 * minute).arrives)
        // Leaving the gate late without an estimate moves the expected arrival too.
        val left = f.copy(actualDepUtc = now + 3 * hour + 20 * minute)
        assertEquals(now + 9 * hour + 20 * minute, DashboardNotes.arrives(left, null))
    }

    @Test
    fun theEstimate_decidesWhenTheFlightIsOnTheWay_andWhenTheNowButtonsShow() {
        val f = flight("f", 30 * minute, 6 * hour)
        assertTrue(DashboardNotes.stepsShown(f, null, now)) // within an hour of leaving
        val delayed = DashboardNotes.withDeparture(f, null, now + 2 * hour)
        assertFalse(DashboardNotes.stepsShown(f, delayed, now))
        val pastPlanned = now + hour // its planned departure is past, but it leaves at the estimate
        assertTrue(DashboardNotes.onTheWay(f, null, pastPlanned))
        assertFalse(DashboardNotes.onTheWay(f, delayed, pastPlanned))
        assertEquals("f", DashboardNotes.view(listOf(f), mapOf("f" to delayed), pastPlanned).top?.id)
    }

    @Test
    fun aTimeStampedNow_countsAtOnce_evenAheadOfTheMinuteClock() {
        // The clock read 40 s before the stamp, which took the minute now: the flight has left, then is at the gate.
        val clock = now - 40_000L
        val f = flight("f", 36 * minute, 3 * hour)
        val left = f.copy(actualDepUtc = now)
        assertTrue(DashboardNotes.onTheWay(left, null, clock))
        assertEquals("f", DashboardNotes.view(listOf(left), emptyMap(), clock).top?.id)
        val atGate = left.copy(actualArrUtc = now)
        assertEquals(now, DashboardNotes.arrivedAt(atGate, null, clock))
        assertEquals("f", DashboardNotes.view(listOf(atGate), emptyMap(), clock).landed?.id)
    }

    @Test
    fun aFlightJustTaken_showsFor48HoursOrUntilPutAway() {
        val landed = flight("landed", -6 * hour, -2 * hour).copy(actualArrUtc = now - 2 * hour)
        assertEquals("landed", DashboardNotes.view(listOf(landed), emptyMap(), now).landed?.id)
        assertNull(DashboardNotes.view(listOf(landed), mapOf("landed" to FlightNote(dismissed = true)), now).landed)
        assertNull(DashboardNotes.view(listOf(landed), emptyMap(), now + KEEP_MS).landed) // 50 h after it arrived
    }

    @Test
    fun notesGo_48HoursAfterArrival_orWithTheirFlight() {
        val landed = flight("landed", -6 * hour, -2 * hour)
        val coming = flight("coming", 3 * hour, 9 * hour)
        val notes = mapOf("landed" to FlightNote(dismissed = true), "coming" to FlightNote(departs = now + 4 * hour), "gone" to FlightNote(dismissed = true))
        val flights = listOf(landed, coming).associateBy { it.id }
        assertEquals(setOf("landed", "coming"), DashboardNotes.pruned(notes, flights, now).keys)
        assertEquals(setOf("coming"), DashboardNotes.pruned(notes, flights, now + KEEP_MS).keys)
    }

    @Test
    fun aTimeTyped_isTakenOnTheAirportsClock_onTheDayNearestTheExpectedOne() {
        val day0 = Math.floorDiv(now, day) * day // UTC midnight before now
        val expected = day0 + 23 * hour + 30 * minute // 23:30 UTC = 18:30 at UTC−5
        assertEquals(18 * 60 + 30, DashboardNotes.minutesOfDay(expected, -300))
        // 19:10 at UTC−5 that evening, not the evening before
        assertEquals(day0 + day + 10 * minute, DashboardNotes.nearest(19 * 60 + 10, -300, expected))
        // 00:40 at UTC−5, past midnight there: the next day
        assertEquals(day0 + day + 5 * hour + 40 * minute, DashboardNotes.nearest(40, -300, expected))
        // An unknown offset: UTC's clock
        assertEquals(day0 + 23 * hour + 50 * minute, DashboardNotes.nearest(23 * 60 + 50, null, expected))
    }

    @Test
    fun notes_readBackAsWritten_andAsTheirOwnPartOfABackup() {
        val notes = mapOf("a" to FlightNote(departs = now, arrives = now + hour), "b" to FlightNote(dismissed = true))
        assertEquals(notes, DashboardNotes.fromJson(DashboardNotes.toJson(notes)))
        runBlocking {
            val scratch = File("build/tmp/dashboard-test").apply { mkdirs() }
            val file = File.createTempFile("backup", ".zip", scratch)
            try {
                val flights = listOf(flight("a", hour, 3 * hour)) // "b" isn't in the backup: its note is left out
                file.outputStream().use { Backup.write(it, flights, emptyList(), "test", dashboard = notes) }
                Backup.open(file).use { assertEquals(mapOf("a" to notes.getValue("a")), it.dashboard) }
                file.outputStream().use { Backup.write(it, flights, emptyList(), "test") }
                Backup.open(file).use { assertEquals(emptyMap<String, FlightNote>(), it.dashboard) }
            } finally {
                file.delete()
            }
        }
    }
}
