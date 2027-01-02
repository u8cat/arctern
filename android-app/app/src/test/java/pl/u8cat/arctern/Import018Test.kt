package pl.u8cat.arctern

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.u8cat.arctern.data.Airline
import pl.u8cat.arctern.data.Airport
import pl.u8cat.arctern.data.Enricher
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightTimes
import pl.u8cat.arctern.data.Incoming
import pl.u8cat.arctern.data.LocalTimes
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.util.Csv
import pl.u8cat.arctern.util.FlightFields
import pl.u8cat.arctern.util.FlightMerge
import pl.u8cat.arctern.util.Format
import java.time.Instant
import kotlin.math.roundToInt

/**
 * Two minor issues fixed: a duration estimated without the taxiing is found by the one-time judging of older versions'
 * durations only at its exact value (one a minute or two off is a file's), and a logbook's own CSV export read back finds
 * its flights under their stored airline names when the file names the same airline otherwise. Made-up airlines and
 * flights only.
 */
class Import018Test {

    private fun day(iso: String) = Format.parseIso(iso)!!
    private fun utc(iso: String) = Instant.parse(iso).toEpochMilli()

    private fun airOnly(km: Double) = (km / 800.0 * 60.0).roundToInt()

    // --- A duration estimated without the taxiing ---

    /** A made-up airport on the equator, where the distance between two is exactly 6,378.137 km times the angle. */
    private fun equator(code: String, lon: Double) = Airport(code, "X$code", "$code Field", code, "Nowhere", 0.0, lon, "Etc/UTC")

    private fun refWith(arrivalLon: Double) =
        ReferenceData(mapOf("XAA" to equator("XAA", 10.0), "XBB" to equator("XBB", arrivalLon)), emptyMap(), emptyMap())

    private val typed = Flight(id = "1", flightDate = day("2019-04-01"), departureIata = "XAA", arrivalIata = "XBB")

    /** The duration an older version's flight keeps, judged by value (it didn't say which it estimated). */
    private fun judged(f: Flight, ref: ReferenceData) = Incoming.admit(f, LocalTimes.NONE, null, ref).flight!!.durationMinutes

    @Test
    fun anEstimateWithoutTheTaxiing_isTakenForOneInTheOneTimeJudging_onlyAtItsExactValue() {
        val moved = refWith(13.2) // 356.22 km: 27 minutes in the air
        val now = Enricher.enrich(typed, moved)
        assertEquals(27, airOnly(now.distance))
        assertEquals(0, now.durationMinutes) // the estimate isn't kept
        assertEquals(FlightTimes.estimatedMinutes(now.distance, "XAA", "XBB", moved.taxiTimes), FlightTimes.duration(now, moved.taxiTimes)!!.minutes)
        // Kept by an older version as the time in the air alone (as estimates once were): the app's, none given.
        val stored = now.copy(durationMinutes = 27)
        assertEquals(0, judged(stored, moved))
        // The start-up pass leaves a duration kept as it is (only the update judges older ones).
        assertEquals(stored, Enricher.refreshDerived(stored, moved))
        // A minute or two off (a file's duration) stays as it is.
        for (d in listOf(25, 26, 28, 29)) assertEquals(d, judged(stored.copy(durationMinutes = d), moved))
    }

    @Test
    fun aDurationNearTheTimeInTheAir_staysWhereGiven_andIsMeasuredBetweenTimes() {
        val moved = refWith(13.2)
        val stored = Enricher.enrich(typed, moved).copy(durationMinutes = 26)
        // Both scheduled clocks of an older version, exactly what they give read in one zone: its estimate, none given.
        val clocks = LocalTimes(depHour = 10, depMinute = 0, arrHour = 10, arrMinute = 26)
        assertEquals(0, Incoming.givenDuration(stored, stored, clocks, null, null, null, moved.taxiTimes))
        assertEquals(27, Incoming.givenDuration(stored.copy(durationMinutes = 27), stored, clocks, null, null, null, moved.taxiTimes))
        // Measured between times: the times give it, none is kept.
        val measured = stored.copy(depUtc = utc("2019-04-01T07:00:00Z"), arrUtc = utc("2019-04-01T07:26:00Z"))
        assertEquals(0, Enricher.refreshDerived(measured, moved).durationMinutes)
        assertEquals(26, FlightTimes.duration(Enricher.refreshDerived(measured, moved))!!.minutes)
        // Given in a file: kept as given.
        assertEquals(26, Enricher.enrich(stored, moved).durationMinutes)
    }

    // --- Airline names read back from a CSV file ---

    private val lis = Airport("LIS", "LPPT", "Humberto Delgado", "Lisbon", "Portugal", 38.7813, -9.13592, "Europe/Lisbon")
    private val opo = Airport("OPO", "LPPR", "Francisco Sá Carneiro", "Porto", "Portugal", 41.2481, -8.68139, "Europe/Lisbon")
    private val fnc = Airport("FNC", "LPMA", "Cristiano Ronaldo", "Funchal", "Portugal", 32.6979, -16.7745, "Atlantic/Madeira")
    private val airports = listOf(lis, opo, fnc).flatMap { listOf(it.iata to it, it.icao to it) }.toMap()

    /** A made-up airline, "Kestrel Airways" until its rename of 2017-05-01, "Kestrel" since. */
    private val kestrel = Airline("XQ", "XQL", "Kestrel", validFrom = day("2017-05-01"))
    private val kestrelAirways = Airline("XQ", "XQL", "Kestrel Airways", validFrom = day("2001-01-01"), validTo = day("2017-05-01"))

    /** Codes that passed to another made-up airline after a gap: "Zephyr Air" until 2005, "Vega Lines" from 2009. */
    private val vega = Airline("ZV", "ZVA", "Vega Lines", validFrom = day("2009-01-01"))
    private val zephyr = Airline("ZV", "ZVA", "Zephyr Air", validFrom = day("1990-01-01"), validTo = day("2005-01-01"))

    /** The airline list as it was before the rename was dated: one XQ, named as before 2017. */
    private val before = Airline("XQ", "XQL", "Kestrel Airways").let { ReferenceData(airports, mapOf("XQ" to it, "XQL" to it), emptyMap()) }

    private val now = ReferenceData(
        airports, mapOf("XQ" to kestrel, "XQL" to kestrel, "ZV" to vega, "ZVA" to vega), emptyMap(),
        airlineHistory = mapOf("XQ" to listOf(kestrelAirways), "XQL" to listOf(kestrelAirways), "ZV" to listOf(zephyr), "ZVA" to listOf(zephyr)),
    )

    private val timed = Flight(
        id = "t", flightDate = day("2023-06-15"), flightNumber = "XQ9001", airlineIata = "XQ", departureIata = "LIS",
        arrivalIata = "OPO", depUtc = utc("2023-06-15T08:00:00Z"), arrUtc = utc("2023-06-15T09:00:00Z"),
    )
    private val dateOnly = Flight(id = "d", flightDate = day("2023-06-20"), flightNumber = "XQ9002", airlineIata = "XQ", departureIata = "OPO", arrivalIata = "FNC")

    /** Logged while the list had only the old name, then brought up to date by the start-up pass: names as stored. */
    private val stored = listOf(timed, dateOnly).map { Enricher.refreshDerived(Enricher.enrich(it, before), now) }

    @Test
    fun aLogbooksOwnCsvExport_readBack_findsEveryFlightUnderItsStoredAirlineName() {
        assertEquals(listOf("Kestrel Airways", "Kestrel Airways"), stored.map { it.airlineName })
        val file = Csv.read(Csv.serialize(stored)).flights.map { Enricher.enrich(it, now) }
        assertEquals(listOf("Kestrel", "Kestrel"), file.map { it.airlineName }) // as on their date
        val plan = FlightMerge.planAdd(stored, file, now) { Enricher.enrich(it, now) }
        assertTrue(plan.conflicts.isEmpty())
        assertTrue(plan.added.isEmpty())
        assertTrue(plan.merged.isEmpty())
        assertEquals(stored, plan.unchanged)
    }

    private fun flight(date: String, iata: String, icao: String, name: String, id: String = "old") = Flight(
        id = id, flightDate = day(date), airlineIata = iata, airlineIcao = icao, airlineName = name, departureIata = "LIS", arrivalIata = "OPO",
    )

    private fun conflictKeys(old: Flight, new: Flight) =
        FlightMerge.plan(listOf(old), listOf(new), now).conflicts.map { c -> c.fields.map { it.key } }

    @Test
    fun anAirlinesOtherName_isNoConflict_andTheStoredNameStays() {
        // Stored under the earlier name on a later date, and under the later name on an earlier one.
        assertTrue(conflictKeys(flight("2023-06-15", "XQ", "XQL", "Kestrel Airways"), flight("2023-06-15", "XQ", "XQL", "Kestrel", "new")).isEmpty())
        assertTrue(conflictKeys(flight("2010-06-15", "XQ", "XQL", "Kestrel"), flight("2010-06-15", "XQ", "XQL", "Kestrel Airways", "new")).isEmpty())
        // One code on one side only: that code is filled in, the name stays.
        val plan = FlightMerge.plan(listOf(flight("2023-06-15", "XQ", "", "Kestrel Airways")), listOf(flight("2023-06-15", "XQ", "XQL", "Kestrel", "new")), now)
        assertTrue(plan.conflicts.isEmpty())
        assertEquals(listOf(Triple("Kestrel Airways", "XQ", "XQL")), plan.merged.map { Triple(it.airlineName, it.airlineIata, it.airlineIcao) })
        // A conflict over something else: the import carries the stored name, so the airline isn't one of its fields.
        val seat = FlightMerge.plan(
            listOf(flight("2023-06-15", "XQ", "XQL", "Kestrel Airways").copy(seatNumber = "12A")),
            listOf(flight("2023-06-15", "XQ", "XQL", "Kestrel", "new").copy(seatNumber = "14C")), now,
        ).conflicts.single()
        assertEquals(listOf(FlightFields.Key.SEAT), seat.fields.map { it.key })
        assertEquals("Kestrel Airways", seat.imported.airlineName)
        assertEquals("Kestrel Airways", FlightMerge.override(seat.existing, seat.imported).airlineName)
    }

    @Test
    fun aDifferentAirline_orANameTheRecordsDontKnow_isStillAConflict() {
        val airline = listOf(FlightFields.Key.AIRLINE)
        // The codes passed to another airline after a gap: not one airline.
        assertEquals(listOf(airline), conflictKeys(flight("2012-03-01", "ZV", "ZVA", "Zephyr Air"), flight("2012-03-01", "ZV", "ZVA", "Vega Lines", "new")))
        // A name typed by the user.
        assertEquals(listOf(airline), conflictKeys(flight("2023-06-15", "XQ", "XQL", "Kestrel Air Lines"), flight("2023-06-15", "XQ", "XQL", "Kestrel", "new")))
        // Codes that differ, and no code on both sides.
        assertEquals(listOf(airline), conflictKeys(flight("2023-06-15", "ZV", "ZVA", "Kestrel Airways"), flight("2023-06-15", "XQ", "XQL", "Kestrel", "new")))
        assertFalse(FlightFields.sameAirline(flight("2023-06-15", "XQ", "", "Kestrel Airways"), flight("2023-06-15", "", "XQL", "Kestrel"), now))
        // Without the records the names just differ.
        assertEquals(listOf(airline), FlightMerge.plan(listOf(flight("2023-06-15", "XQ", "XQL", "Kestrel Airways")), listOf(flight("2023-06-15", "XQ", "XQL", "Kestrel", "new")), null).conflicts.map { c -> c.fields.map { it.key } })
    }

    @Test
    fun anAirlinesNames_areThoseOfItsRecordsFollowingOneAnother() {
        assertEquals(setOf("Kestrel", "Kestrel Airways"), now.airlineNames(kestrel))
        assertEquals(setOf("Kestrel", "Kestrel Airways"), now.airlineNames(kestrelAirways))
        assertEquals(setOf("Vega Lines"), now.airlineNames(vega)) // a gap before it
        assertEquals(setOf("Zephyr Air"), now.airlineNames(zephyr))
        // A record without an ICAO code has only its own name.
        val solo = Airline("K7", "", "Solo Air", validFrom = day("2015-01-01"))
        val soloBefore = Airline("K7", "", "Other Air", validFrom = day("2000-01-01"), validTo = day("2015-01-01"))
        val ref = ReferenceData(emptyMap(), mapOf("K7" to solo), emptyMap(), airlineHistory = mapOf("K7" to listOf(soloBefore)))
        assertEquals(setOf("Solo Air"), ref.airlineNames(solo))
    }
}
