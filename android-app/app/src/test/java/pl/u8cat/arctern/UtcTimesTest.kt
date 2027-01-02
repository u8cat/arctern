package pl.u8cat.arctern

import pl.u8cat.arctern.data.Airport
import pl.u8cat.arctern.data.Enricher
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightTimes
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.util.Csv
import pl.u8cat.arctern.util.DistanceUnit
import pl.u8cat.arctern.util.Format
import pl.u8cat.arctern.util.SpeedUnit
import pl.u8cat.arctern.util.Stats
import pl.u8cat.arctern.util.TimeMode
import pl.u8cat.arctern.util.Units
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.util.Locale

/** Times are stored in UTC; local times wait for their airport's time zone; display follows the user's units. */
class UtcTimesTest {

    private lateinit var locale: Locale

    @Before
    fun setUp() {
        locale = Locale.getDefault()
        Locale.setDefault(Locale.US)
    }

    @After
    fun tearDown() {
        Locale.setDefault(locale)
        Units.distance = DistanceUnit.KM
        Units.speed = SpeedUnit.KMH
        Units.time = TimeMode.LOCAL
    }

    private fun day(iso: String) = Format.parseIso(iso)!!
    private fun utc(iso: String) = Instant.parse(iso).toEpochMilli()

    private val cdg = Airport("CDG", "LFPG", "Charles de Gaulle", "Paris", "France", 49.01, 2.55, "Europe/Paris")
    private val jfk = Airport("JFK", "KJFK", "John F. Kennedy", "New York", "United States", 40.64, -73.78, "America/New_York")
    private val hkg = Airport("HKG", "VHHH", "Hong Kong International", "Hong Kong", "Hong Kong", 22.31, 113.91, "Asia/Hong_Kong")
    private val nrt = Airport("NRT", "RJAA", "Narita", "Tokyo", "Japan", 35.76, 140.39, "Asia/Tokyo")
    private val hnl = Airport("HNL", "PHNL", "Honolulu", "Honolulu", "United States", 21.32, -157.92, "Pacific/Honolulu")
    private val los = Airport("LOS", "DNMM", "Murtala Muhammed", "Lagos", "Nigeria", 6.58, 3.32) // no time zone yet

    private fun ref(vararg airports: Airport) =
        ReferenceData(airports.associateBy { it.iata }, airlines = emptyMap(), planes = emptyMap())

    private val all = ref(cdg, jfk, hkg, nrt, hnl, los)

    @Test
    fun aTimeAcrossADaylightSavingChange_showsAtTheOffsetOfItsOwnInstant() {
        // Frankfurt: planned 01:30 CEST (+2) on Oct 26, 2025, the night summer time ends at 03:00; left at 02:30Z, which
        // is 03:30 CET (+1), not 04:30 at the stored +2.
        val f = Flight(
            id = "d", flightDate = Format.parseIso("2025-10-26")!!, departureIata = "FRA", arrivalIata = "LHR",
            depUtc = java.time.Instant.parse("2025-10-25T23:30:00Z").toEpochMilli(), depUtcOffset = 120,
            actualDepUtc = java.time.Instant.parse("2025-10-26T02:30:00Z").toEpochMilli(),
        )
        val before = FlightTimes.zoneFor
        try {
            FlightTimes.zoneFor = { _, departure -> java.time.ZoneId.of(if (departure) "Europe/Berlin" else "Europe/London") }
            val actual = FlightTimes.clock(f, FlightTimes.Kind.ACTUAL_DEPARTURE, inUtc = false)!!
            assertEquals(3 to 30, actual.hour to actual.minute)
            assertEquals(60, actual.offsetMinutes)
            val planned = FlightTimes.clock(f, FlightTimes.Kind.SCHEDULED_DEPARTURE, inUtc = false)!!
            assertEquals(1 to 30, planned.hour to planned.minute)
            assertEquals(120, planned.offsetMinutes)
            // Without the zone (an airport the data hasn't), the offset stored with the flight.
            FlightTimes.zoneFor = { _, _ -> null }
            assertEquals(4 to 30, FlightTimes.clock(f, FlightTimes.Kind.ACTUAL_DEPARTURE, inUtc = false)!!.let { it.hour to it.minute })
        } finally {
            FlightTimes.zoneFor = before
        }
    }

    @Test
    fun localTimesAreStoredInUtc_withEachAirportsOffset() {
        val summer = Enricher.enrich(
            Flight(id = "1", flightDate = day("2026-07-01"), departureIata = "CDG", arrivalIata = "JFK",
                depHour = 10, depMinute = 0, arrHour = 12, arrMinute = 30), all)
        assertEquals(utc("2026-07-01T08:00:00Z"), summer.depUtc)
        assertEquals(utc("2026-07-01T16:30:00Z"), summer.arrUtc)
        assertEquals(120, summer.depUtcOffset)
        assertEquals(-240, summer.arrUtcOffset)
        assertEquals(-1, summer.depHour) // nothing left waiting for conversion
        assertEquals(-1, summer.arrHour)
        assertEquals(510, summer.durationMinutes)

        val winter = Enricher.enrich(summer.copy(flightDate = day("2026-01-15"), depUtc = null, arrUtc = null,
            depHour = 10, depMinute = 0, arrHour = 12, arrMinute = 30, durationMinutes = 0), all)
        assertEquals(utc("2026-01-15T09:00:00Z"), winter.depUtc) // DST-aware: Paris is UTC+1 in January
        assertEquals(60, winter.depUtcOffset)
    }

    @Test
    fun arrivalOnTheNextDay_showsDayShiftAndOffset() {
        val f = Enricher.enrich(
            Flight(id = "1", flightDate = day("2026-01-15"), departureIata = "CDG", arrivalIata = "HKG",
                depHour = 21, depMinute = 0, arrHour = 15, arrMinute = 0), all)
        assertEquals(utc("2026-01-16T07:00:00Z"), f.arrUtc)
        assertEquals(660, f.durationMinutes)
        assertEquals("21:00 · UTC+01:00", Format.departureDetail(f))
        assertEquals("15:00+1 · UTC+08:00", Format.arrivalDetail(f))
        assertEquals("21:00", Format.departureShort(f))

        Units.time = TimeMode.UTC
        assertEquals("20:00 · UTC", Format.departureDetail(f))
        assertEquals("07:00+1 · UTC", Format.arrivalDetail(f))
        assertEquals("20:00", Format.departureShort(f)) // in UTC mode, UTC times need no label
    }

    @Test
    fun crossingTheDateLine_arrivesBeforeItLeftByTheClock() {
        val f = Enricher.enrich(
            Flight(id = "1", flightDate = day("2026-03-01"), departureIata = "NRT", arrivalIata = "HNL",
                depHour = 22, depMinute = 0, arrHour = 10, arrMinute = 0), all)
        assertEquals(utc("2026-03-01T13:00:00Z"), f.depUtc)
        assertEquals(utc("2026-03-01T20:00:00Z"), f.arrUtc)
        assertEquals(420, f.durationMinutes)
        assertEquals("10:00 · UTC−10:00", Format.arrivalDetail(f))
    }

    @Test
    fun unknownTimeZone_keepsTheLocalTime_untilTheZoneIsKnown() {
        val kept = Enricher.enrich(
            Flight(id = "1", flightDate = day("2026-05-01"), departureIata = "LOS", arrivalIata = "CDG",
                depHour = 10, depMinute = 0, arrHour = 16, arrMinute = 30), all)
        assertNull(kept.depUtc)
        assertNull(kept.arrUtc) // the arrival's date depends on the departure
        assertEquals(10, kept.depHour)
        assertEquals(16, kept.arrHour)
        assertEquals("10:00 · local, UTC offset unknown", Format.departureDetail(kept))
        Units.time = TimeMode.UTC
        assertEquals("10:00 local", Format.departureShort(kept))

        val lagos = los.copy(tz = "Africa/Lagos")
        val converted = Enricher.refreshDerived(kept, ref(lagos, cdg))
        assertEquals(utc("2026-05-01T09:00:00Z"), converted.depUtc)
        assertEquals(utc("2026-05-01T14:30:00Z"), converted.arrUtc)
        assertEquals(-1, converted.depHour)
        assertEquals(330, converted.durationMinutes)
        assertEquals(converted, Enricher.refreshDerived(converted, ref(lagos, cdg))) // nothing more to do
    }

    @Test
    fun utcEntry_isExact_andTheFlightDateStaysAsGiven() {
        // 15:30 UTC on 1 March is 00:30 on 2 March in Tokyo. The flight date is an anchor: it stays 1 March, and each
        // time shows its own day around it.
        val (dep, arr) = FlightTimes.utcTimes(day("2026-03-01"), 15, 30, 23, 0)
        val f = Enricher.enrich(Flight(id = "1", flightDate = day("2026-03-01"), departureIata = "NRT", arrivalIata = "HNL",
            depUtc = dep, arrUtc = arr), all)
        assertEquals(utc("2026-03-01T15:30:00Z"), f.depUtc)
        assertEquals(utc("2026-03-01T23:00:00Z"), f.arrUtc)
        assertEquals(day("2026-03-01"), f.flightDate)
        assertEquals(450, f.durationMinutes)
        assertEquals("00:30+1 · UTC+09:00", Format.departureDetail(f)) // the day after the flight date, in Tokyo
        assertEquals("13:00 · UTC\u221210:00", Format.arrivalDetail(f))

        Units.time = TimeMode.UTC
        assertEquals(day("2026-03-01"), f.flightDate) // the same in UTC mode
        assertEquals("15:30 · UTC", Format.departureDetail(f))
        assertEquals("23:00 · UTC", Format.arrivalDetail(f))
    }

    @Test
    fun aPlannedDepartureWaitingForItsTimeZone_keepsItsOwnDate() {
        // Typed as 01:10 local on 2 March for a flight dated 1 March, before the airport's zone is known.
        val waiting = Flight(id = "1", flightDate = day("2026-03-01"), departureIata = "NRT", arrivalIata = "HNL",
            depHour = 1, depMinute = 10, depLocalDate = day("2026-03-02"))
        val f = Enricher.enrich(waiting, all)
        assertEquals(utc("2026-03-01T16:10:00Z"), f.depUtc) // 01:10 on 2 March in Tokyo
        assertEquals(day("2026-03-01"), f.flightDate)
        assertEquals(null, f.depLocalDate) // converted, so no longer waiting
    }

    @Test
    fun dateStatistics_stayTheSame_inBothTimeModes() {
        // 00:30 on 1 January 2026 in Tokyo is still 2025 in UTC, but the flight date is 1 January 2026 either way.
        val f = Enricher.enrich(Flight(id = "1", flightDate = day("2026-01-01"), departureIata = "NRT", arrivalIata = "HKG",
            depHour = 0, depMinute = 30), all)
        Units.time = TimeMode.LOCAL
        assertEquals(listOf(2026), Stats.years(listOf(f)))
        assertEquals("00:30", Format.departureShort(f))
        Units.time = TimeMode.UTC
        assertEquals(listOf(2026), Stats.years(listOf(f)))
        assertEquals("15:30\u22121", Format.departureShort(f))
    }

    @Test
    fun csvExport_isUtc_andReimportsExactly() {
        val f = Enricher.enrich(
            Flight(id = "1", flightDate = day("2026-01-15"), departureIata = "CDG", arrivalIata = "HKG",
                depHour = 21, depMinute = 0, arrHour = 15, arrMinute = 0), all)
        val kept = Enricher.enrich(Flight(id = "2", flightDate = day("2026-05-01"), departureIata = "LOS",
            arrivalIata = "CDG", depHour = 10, depMinute = 0), all)
        val csv = Csv.serialize(listOf(f, kept))
        assertTrue(csv.lines()[0].startsWith("Flight Date,"))
        assertTrue(csv.lines()[0].contains("Scheduled Dep Time (UTC),Scheduled Arr Time (UTC)"))
        assertTrue(csv.contains("2026-01-15 20:00,2026-01-16 07:00"))
        assertTrue(csv.contains("10:00 local"))
        assertTrue(Csv.declaresUtc(csv))

        val (again, keptAgain) = Csv.parseFlights(csv).map { Enricher.enrich(it, all) }
        assertEquals(f.depUtc, again.depUtc)
        assertEquals(f.arrUtc, again.arrUtc)
        assertEquals(f.arrUtcOffset, again.arrUtcOffset)
        assertNull(keptAgain.depUtc)
        assertEquals(10, keptAgain.depHour)
    }

    @Test
    fun import_readsTimesAsLocalOrUtc_asTheUserChose() {
        val csv = "Date,Flight number,From,To,Dep time,Arr time\n2026-07-01,AF1,CDG,JFK,10:00:00,12:30:00\n"
        assertFalse(Csv.declaresUtc(csv))
        val local = Enricher.enrich(Csv.parseFlights(csv).single(), all)
        assertEquals(utc("2026-07-01T08:00:00Z"), local.depUtc)
        val asUtc = Enricher.enrich(Csv.parseFlights(csv, timesAreUtc = true).single(), all)
        assertEquals(utc("2026-07-01T10:00:00Z"), asUtc.depUtc)
        assertEquals(utc("2026-07-01T12:30:00Z"), asUtc.arrUtc)
        assertEquals("12:00 · UTC+02:00", Format.departureDetail(asUtc))
    }

    @Test
    fun earlyAndNightFlights_useTheLocalClock() {
        val early = Flight(id = "1", flightDate = day("2026-07-01"), depUtc = utc("2026-07-01T05:00:00Z"), depUtcOffset = 120)
        val evening = Flight(id = "2", flightDate = day("2026-07-01"), depUtc = utc("2026-07-01T23:00:00Z"), depUtcOffset = -240)
        val waiting = Flight(id = "3", flightDate = day("2026-07-01"), depHour = 23, depMinute = 15)
        // After midnight is night, not early: 01:10 and 04:59 in Paris; 05:00 is early.
        val afterMidnight = Flight(id = "4", flightDate = day("2026-07-02"), depUtc = utc("2026-07-01T23:10:00Z"), depUtcOffset = 120)
        val lastNight = Flight(id = "5", flightDate = day("2026-07-02"), depUtc = utc("2026-07-02T02:59:00Z"), depUtcOffset = 120)
        val firstEarly = Flight(id = "6", flightDate = day("2026-07-02"), depUtc = utc("2026-07-02T03:00:00Z"), depUtcOffset = 120)
        val flights = listOf(early, evening, waiting, afterMidnight, lastNight, firstEarly)
        assertEquals(listOf("1", "6"), Stats.earlyFlightList(flights).map { it.id }) // 07:00 and 05:00 in Paris
        assertEquals(listOf("3", "4", "5"), Stats.nightFlightList(flights).map { it.id }) // 19:00 in New York is not night
    }

    @Test
    fun earlyAndNightLists_showTheTimes_inTheChosenTimeMode() {
        // Leaves Paris at 23:15 on 1 July, lands in New York at 05:40 the next day.
        val f = Flight(id = "1", flightDate = day("2026-07-01"), depUtc = utc("2026-07-01T21:15:00Z"), depUtcOffset = 120,
            arrUtc = utc("2026-07-02T09:40:00Z"), arrUtcOffset = -240)
        Units.time = TimeMode.LOCAL
        assertEquals("23:15 → 05:40+1", Format.departureArrival(f))
        Units.time = TimeMode.UTC
        assertEquals("21:15 → 09:40+1", Format.departureArrival(f))
    }

    @Test
    fun distances_followTheChosenUnit() {
        assertEquals("1,000\u2006\u2060km", Format.distance(1000.0))
        assertEquals("10,000+\u2006\u2060km", Format.distance(10_000.0, plus = true))
        Units.distance = DistanceUnit.MI
        assertEquals("1,000\u2006\u2060mi", Format.distance(1609.344))
        Units.distance = DistanceUnit.NM
        assertEquals("1,000\u2006\u2060nm", Format.distance(1852.0))
        assertEquals("—", Format.distance(0.0))
    }

    @Test
    fun everyWeekdayAndMonth_coversEachPair_onATwoDigitDay() {
        // What a flight's details title is sized by: the widest date must be among them.
        val dates = Format.everyWeekdayAndMonth()
        assertEquals(84, dates.size)
        assertEquals(7, dates.map { it.substringBefore(",") }.toSet().size)
        assertEquals(12, dates.map { it.substringAfter(", ").substringBefore(" ") }.toSet().size)
        assertTrue(dates.all { Regex(""" 2[2-8], """).containsMatchIn(it) })
    }

    @Test
    fun timeInTheAir_isShownInDays_hoursAndMinutes_monthsAndYears() {
        // Months and years only from one on (GeneralPolishTest).
        assertEquals(
            listOf("12.3 days", "295\u2006\u2060h\u00A012\u2006\u2060m"),
            Format.airTimes(295 * 60 + 12L),
        )
        assertEquals(listOf("8\u2006\u2060h\u00A051\u2006\u2060m"), Format.airTimes(531L)) // under two days
        assertEquals(listOf("—"), Format.airTimes(0L))
    }

    @Test
    fun numbersAndUnits_areSetApartByASixthOfAnEm_thatNeverBreaks() {
        // SI style: a space between a number and its unit symbol; narrow (U+2006), as siunitx sets it, and never broken (U+2060).
        assertEquals("8\u2006\u2060h\u00A051\u2006\u2060m", Format.duration(531))
        assertEquals("45\u2006\u2060m", Format.duration(45))
        assertEquals("1,234\u2006\u2060h\u00A05\u2006\u2060m", Format.duration(1234 * 60 + 5))
        assertEquals("850\u2006\u2060kg", Format.mass(850.0))
        assertEquals("12.4\u2006\u2060t", Format.mass(12_400.0))
        assertEquals("37\u2006\u2060%", Format.percent(0.37))
    }

    @Test
    fun speeds_followTheChosenUnit() {
        assertEquals("900\u2006\u2060km/h", Format.speed(900.0))
        Units.speed = SpeedUnit.MPH
        assertEquals("1,000\u2006\u2060mph", Format.speed(1609.344))
        Units.speed = SpeedUnit.KN
        assertEquals("1,000\u2006\u2060kn", Format.speed(1852.0))
    }

    @Test
    fun utcOffsets() {
        assertEquals("UTC+05:30", Format.utcOffset(330))
        assertEquals("UTC−03:30", Format.utcOffset(-210))
        assertEquals("UTC+00:00", Format.utcOffset(0))
    }

    @Test
    fun estimates_followTheTimesActuallyUsed() {
        val dep = Instant.parse("2025-06-01T10:00:00Z").toEpochMilli()
        val f = Flight(id = "e", flightDate = Format.parseIso("2025-06-01")!!, departureIata = "LHR", arrivalIata = "SIN",
            depUtc = dep, arrUtc = dep + 13 * 3_600_000L)
        assertFalse(FlightTimes.durationEstimated(f))
        assertTrue(FlightTimes.durationEstimated(f.copy(scheduledEstimated = true)))
        // An actual time still waiting for its time zone isn't used, so the estimated schedule still is.
        val waiting = f.copy(scheduledEstimated = true, actualDepLocal = dep + 3_600_000L)
        assertTrue(FlightTimes.departureEstimated(waiting))
        assertFalse(FlightTimes.departureEstimated(waiting.copy(actualDepUtc = dep)))
        // A duration without two known instants: an estimate when the app made it (from local clocks whose zone is
        // unknown, or the distance), not when it was given (typed, or a file's).
        assertTrue(FlightTimes.durationEstimated(f.copy(depUtc = null, arrUtc = null, durationMinutes = 780, durationEstimated = true)))
        assertFalse(FlightTimes.durationEstimated(f.copy(depUtc = null, arrUtc = null, durationMinutes = 780)))
        assertFalse(FlightTimes.durationEstimated(f.copy(depUtc = null, arrUtc = null, durationMinutes = 0, durationEstimated = true)))
    }
}
