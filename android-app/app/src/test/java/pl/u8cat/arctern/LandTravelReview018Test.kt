package pl.u8cat.arctern

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import pl.u8cat.arctern.data.Airport
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.LandTravel
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.ui.screens.deletePhrase
import pl.u8cat.arctern.ui.screens.deletedWhat
import pl.u8cat.arctern.ui.screens.fieldCode
import pl.u8cat.arctern.ui.screens.listedCount
import pl.u8cat.arctern.util.ClockStyle
import pl.u8cat.arctern.util.Connections
import pl.u8cat.arctern.util.Connections.LandIssue
import pl.u8cat.arctern.util.Format
import pl.u8cat.arctern.util.LandTravels
import pl.u8cat.arctern.util.Units
import java.time.Instant
import java.time.LocalDate

/**
 * The 0.1.8 review of land travels: the data check with flights of unknown order, a city's other airport and the times
 * around it, its texts, where the form's pickers start, and the counts of My Flights and the Danger zone.
 */
class LandTravelReview018Test {

    private val heathrow = Airport("LHR", "EGLL", "Heathrow", "London", "United Kingdom", 51.47, -0.4543, tz = "Europe/London")
    private val city = Airport("LCY", "EGLC", "London City", "London", "United Kingdom", 51.5053, 0.0553, tz = "Europe/London")
    private val paris = Airport("CDG", "LFPG", "Charles de Gaulle", "Paris", "France", 49.0097, 2.5479, tz = "Europe/Paris")
    private val amsterdam = Airport("AMS", "EHAM", "Schiphol", "Amsterdam", "Netherlands", 52.3105, 4.7683, tz = "Europe/Amsterdam")
    /** An airport the data knows without its time zone. */
    private val zoneless = Airport("XZQ", "", "Example Field", "Exampleton", "Nowhere", 10.0, 10.0)
    private val ref = ReferenceData(
        listOf(heathrow, city, paris, amsterdam, zoneless).flatMap { a -> listOf(a.iata to a, a.icao to a).filter { it.first.isNotEmpty() } }.toMap(),
        emptyMap(), emptyMap(),
    )

    private fun date(iso: String): Long = LocalDate.parse(iso).toEpochDay() * 86_400_000L
    private fun at(iso: String): Long = Instant.parse(iso).toEpochMilli()

    /** A flight leaving at [leaves] (null: only its date, [day]), arriving at [arrives] when given. */
    private fun flight(id: String, from: String, to: String, leaves: String?, arrives: String? = null, day: String = leaves!!.take(10)) =
        Flight(id = id, flightDate = date(day), departureIata = from, arrivalIata = to, depUtc = leaves?.let { at(it) }, arrUtc = arrives?.let { at(it) })

    private fun byLand(id: String, from: String, to: String, leaves: String, arrives: String) =
        LandTravel(id, date(leaves.take(10)), from, "", at(leaves), to, "", at(arrives))

    private var clock = ClockStyle.H24

    @Before
    fun twentyFourHours() {
        clock = Units.clock
        Units.clock = ClockStyle.H24
    }

    @After
    fun clockBack() {
        Units.clock = clock
    }

    // L1: a flight with only a date may come on either side of a land travel of its date.

    @Test
    fun aFlightWithOnlyADateNearby_leavesTheOrderUnknown_soNothingIsFlagged() {
        // AMS → LHR some time on the 14th, and by train from BRU to AMS that morning: in order, as far as anyone knows.
        val dateOnly = flight("f", "AMS", "LHR", null, day = "2025-03-14")
        val train = byLand("l", "BRU", "AMS", "2025-03-14T08:00:00Z", "2025-03-14T10:00:00Z")
        assertEquals(emptyMap<String, Any>(), Connections.landIssues(listOf(dateOnly), listOf(train), ref))
        // A day before counts too, and local times whose zone isn't known are no better than a date.
        assertEquals(emptyMap<String, Any>(), Connections.landIssues(listOf(dateOnly.copy(flightDate = date("2025-03-13"))), listOf(train), ref))
        val localOnly = dateOnly.copy(depHour = 9, depMinute = 0)
        assertEquals(emptyMap<String, Any>(), Connections.landIssues(listOf(localOnly), listOf(train), ref))
        // Two days before, it came first: checked.
        val earlier = dateOnly.copy(flightDate = date("2025-03-12"))
        assertEquals(listOf(LandIssue(true, "BRU", "LHR", earlier)), Connections.landIssues(listOf(earlier), listOf(train)).getValue("l"))
    }

    @Test
    fun aFlightWithOnlyADate_whichMayComeBetween_isNoFalseError() {
        // AMS → LHR at 06:00, LHR → CDG some time that day, then by train from CDG in the evening. The date-only flight
        // sorts first (the start of its date), so the train seemed to follow the AMS flight, landed at LHR.
        val timed = flight("e", "AMS", "LHR", "2025-03-14T06:00:00Z", "2025-03-14T07:00:00Z")
        val dateOnly = flight("f", "LHR", "CDG", null, day = "2025-03-14")
        val train = byLand("l", "CDG", "BRU", "2025-03-14T20:00:00Z", "2025-03-14T22:00:00Z")
        assertEquals(emptyMap<String, Any>(), Connections.landIssues(listOf(timed, dateOnly), listOf(train), ref))
    }

    @Test
    fun flightsWithOnlyTheSameDate_leaveWhichCameLastUnknown() {
        // Two date-only flights of one trip (AMS → FRA → LHR), listed so that the first sorts last; the train days later.
        val first = flight("a", "AMS", "FRA", null, day = "2025-03-09")
        val second = flight("b", "FRA", "LHR", null, day = "2025-03-09")
        val train = byLand("l", "LHR", "CDG", "2025-03-14T09:00:00Z", "2025-03-14T12:00:00Z")
        assertEquals(emptyMap<String, Any>(), Connections.landIssues(listOf(second, first), listOf(train)))
        // One alone on its date is in order: checked.
        assertEquals(listOf(LandIssue(true, "LHR", "FRA", first)), Connections.landIssues(listOf(first), listOf(train)).getValue("l"))
    }

    // L2: a city's other airport connects.

    @Test
    fun anotherAirportOfTheSameCity_connects() {
        val intoHeathrow = flight("in", "HND", "LHR", "2025-03-12T01:00:00Z", "2025-03-12T12:00:00Z")
        val outOfCity = flight("out", "LCY", "AMS", "2025-03-20T10:00:00Z")
        val train = byLand("l", "LCY", "LHR", "2025-03-14T09:00:00Z", "2025-03-14T10:00:00Z")
        assertEquals(emptyMap<String, Any>(), Connections.landIssues(listOf(intoHeathrow, outOfCity), listOf(train), ref))
        // Without the airports' places, only the same code connects.
        assertEquals(
            listOf(LandIssue(true, "LCY", "LHR", intoHeathrow), LandIssue(false, "LHR", "LCY", outOfCity)),
            Connections.landIssues(listOf(intoHeathrow, outOfCity), listOf(train)).getValue("l"),
        )
        // Farther apart (Paris, some 350 km), an error still.
        val intoParis = intoHeathrow.copy(arrivalIata = "CDG")
        assertEquals(listOf(LandIssue(true, "LCY", "CDG", intoParis)), Connections.landIssues(listOf(intoParis, outOfCity), listOf(train), ref).getValue("l"))
    }

    // L13: the times around it.

    @Test
    fun leavingBeforeTheLegBeforeArrives_isAnError() {
        val intoHeathrow = flight("in", "HND", "LHR", "2025-03-14T01:00:00Z", "2025-03-14T12:30:00Z")
        val train = byLand("l", "LHR", "CDG", "2025-03-14T09:00:00Z", "2025-03-14T12:00:00Z")
        val issues = Connections.landIssues(listOf(intoHeathrow), listOf(train), ref).getValue("l")
        assertEquals(listOf(LandIssue(true, "LHR", "LHR", intoHeathrow, at("2025-03-14T09:00:00Z"), at("2025-03-14T12:30:00Z"))), issues)
        // London is UTC+0 in March.
        assertEquals("This land travel leaves at 09:00, but the flight before it arrives at 12:30.", LandTravels.issueText(issues.single(), ref))
        // Landed, it arrived then, whatever was planned.
        val late = intoHeathrow.copy(arrUtc = at("2025-03-14T08:30:00Z"), landingUtc = at("2025-03-14T09:30:00Z"))
        assertEquals(at("2025-03-14T09:30:00Z"), Connections.landIssues(listOf(late), listOf(train), ref).getValue("l").single().otherTime)
        // Leaving as it arrives is fine.
        assertEquals(emptyMap<String, Any>(), Connections.landIssues(listOf(intoHeathrow.copy(arrUtc = train.departureUtc)), listOf(train), ref))
    }

    @Test
    fun arrivingAfterTheLegAfterLeaves_isAnError_inTheLocalTimeOfItsEnd() {
        val train = byLand("l", "LHR", "CDG", "2025-03-14T09:00:00Z", "2025-03-14T12:00:00Z")
        val outOfParis = flight("out", "CDG", "HND", "2025-03-14T11:00:00Z")
        val issue = Connections.landIssues(listOf(outOfParis), listOf(train), ref).getValue("l").single()
        assertEquals(LandIssue(false, "CDG", "CDG", outOfParis, at("2025-03-14T12:00:00Z"), at("2025-03-14T11:00:00Z")), issue)
        // Paris is UTC+1 in March; in UTC, as UTC has them.
        assertEquals("This land travel arrives at 13:00, but the flight after it leaves at 12:00.", LandTravels.issueText(issue, ref))
        assertEquals("This land travel arrives at 12:00, but the flight after it leaves at 11:00.", LandTravels.issueText(issue, ref, utc = true))
        // Leaving when it arrives is fine; without a time, nothing to check.
        assertEquals(emptyMap<String, Any>(), Connections.landIssues(listOf(outOfParis.copy(depUtc = train.arrivalUtc)), listOf(train), ref))
        val noTime = outOfParis.copy(depUtc = null, flightDate = date("2025-03-20"))
        assertEquals(emptyMap<String, Any>(), Connections.landIssues(listOf(noTime), listOf(train), ref))
    }

    @Test
    fun timesBetweenTwoLandTravels_andAcrossMidnight_andWithoutAZone() {
        val bus = byLand("b", "AMS", "LHR", "2025-03-14T04:00:00Z", "2025-03-14T10:00:00Z")
        val train = byLand("t", "LHR", "CDG", "2025-03-14T09:00:00Z", "2025-03-14T12:00:00Z")
        val both = Connections.landIssues(emptyList(), listOf(bus, train), ref)
        assertEquals("This land travel arrives at 10:00, but the land travel after it leaves at 09:00.", LandTravels.issueText(both.getValue("b").single(), ref))
        assertEquals("This land travel leaves at 09:00, but the land travel before it arrives at 10:00.", LandTravels.issueText(both.getValue("t").single(), ref))

        // On two dates: each time with its own.
        val night = flight("n", "AMS", "LHR", "2025-03-14T20:00:00Z", "2025-03-15T00:30:00Z")
        val late = byLand("l", "LHR", "CDG", "2025-03-14T23:30:00Z", "2025-03-15T03:00:00Z")
        assertEquals(
            "This land travel leaves at 23:30 on ${Format.dateShort(date("2025-03-14"))}, but the flight before it arrives at " +
                "00:30 on ${Format.dateShort(date("2025-03-15"))}.",
            LandTravels.issueText(Connections.landIssues(listOf(night), listOf(late), ref).getValue("l").single(), ref),
        )

        // Where the zone isn't known, in UTC and said so.
        val intoNowhere = flight("x", "AMS", "XZQ", "2025-06-01T01:00:00Z", "2025-06-01T10:00:00Z")
        val car = byLand("c", "XZQ", "XZQ", "2025-06-01T09:00:00Z", "2025-06-01T11:00:00Z")
        assertEquals(
            "This land travel leaves at 09:00 UTC, but the flight before it arrives at 10:00 UTC.",
            LandTravels.issueText(Connections.landIssues(listOf(intoNowhere), listOf(car), ref).getValue("c").single(), ref),
        )
    }

    // L11: the texts read right for legs still to come.

    @Test
    fun theAirportTexts_areInThePresentTense() {
        val intoAms = flight("in", "HND", "AMS", "2025-03-13T01:00:00Z")
        val bus = byLand("b", "AMS", "STN", "2025-03-14T04:00:00Z", "2025-03-14T07:00:00Z")
        val train = byLand("t", "LHR", "CDG", "2025-03-20T09:00:00Z", "2025-03-20T12:00:00Z")
        val trainAfterFlight = Connections.landIssues(listOf(intoAms), listOf(train)).getValue("t").single()
        assertEquals("This land travel starts at LHR, but the flight before it lands at AMS.", LandTravels.issueText(trainAfterFlight))
        val both = Connections.landIssues(emptyList(), listOf(bus, train))
        assertEquals("This land travel starts at LHR, but the land travel before it ends at STN.", LandTravels.issueText(both.getValue("t").single()))
        assertEquals("This land travel ends at STN, but the land travel after it starts at LHR.", LandTravels.issueText(both.getValue("b").single()))
    }

    // L3: the form tells an airport by its code.

    @Test
    fun anAirportPickedAgainOrTypedInLowerCase_hasTheSameCode() {
        assertEquals("LHR", fieldCode("LHR · Heathrow (United Kingdom)"))
        assertEquals("LHR", fieldCode("lhr"))
        assertEquals("LHR", fieldCode(" LHR "))
        assertEquals(LandTravels.code("LHR", "EGLL"), fieldCode("lhr"))
    }

    // L10: where the pickers start.

    @Test
    fun aFlightWithOnlyTodaysDate_hasNotArrivedYet() {
        val now = at("2025-03-14T03:00:00Z")
        // Only a date, today: it leaves some time today, so it hasn't arrived, though its date plus its hour has passed.
        val today = Flight(id = "t", flightDate = date("2025-03-14"), arrivalIata = "LHR", durationMinutes = 60)
        assertNull(LandTravels.startNear(listOf(today), "", now))
        // Yesterday's has: on its date.
        val yesterday = today.copy(id = "y", flightDate = date("2025-03-13"))
        assertEquals(date("2025-03-13") + 60 * 60_000L, LandTravels.startNear(listOf(today, yesterday), "LHR", now))
        // A timed one that arrived later is the latest.
        val timed = Flight(id = "f", flightDate = date("2025-03-13"), arrivalIata = "CDG", depUtc = at("2025-03-13T16:00:00Z"), arrUtc = at("2025-03-13T18:00:00Z"))
        assertEquals(at("2025-03-13T18:00:00Z"), LandTravels.startNear(listOf(today, yesterday, timed), "", now))
    }

    // L8 and S3: the counts.

    @Test
    fun theDangerZone_countsFlightsAndLandTravels() {
        assertEquals("Delete 3 flights!", deletePhrase(3, 2))
        assertEquals("Delete 1 flight!", deletePhrase(1))
        assertEquals("Delete 2 land travels!", deletePhrase(0, 2))
        assertEquals("Delete 1 land travel!", deletePhrase(0, 1))
        assertEquals("5 flights and 2 land travels", deletedWhat(5, 2))
        assertEquals("1 flight", deletedWhat(1, 0))
        assertEquals("1 land travel", deletedWhat(0, 1))
        assertEquals("0 flights", deletedWhat(0, 0))
    }

    @Test
    fun myFlights_countsTheLandTravelsListed() {
        assertEquals("3 of 72 flights", listedCount(3, 72, 0, 4))
        assertEquals("3 of 72 flights · 1 land travel", listedCount(3, 72, 1, 4))
        assertEquals("0 of 120 flights · 2 land travels", listedCount(0, 120, 2, 2))
        // A logbook of land travels alone: not "0 of 0 flights".
        assertEquals("1 of 2 land travels", listedCount(0, 0, 1, 2))
    }
}
