package pl.u8cat.arctern

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.u8cat.arctern.data.Airline
import pl.u8cat.arctern.data.Airport
import pl.u8cat.arctern.data.Enricher
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightTimes
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.data.TaxiTimes
import pl.u8cat.arctern.util.Backup
import pl.u8cat.arctern.util.FlightFields
import pl.u8cat.arctern.util.FlightMerge
import pl.u8cat.arctern.util.Format
import pl.u8cat.arctern.util.Groups
import pl.u8cat.arctern.util.ImportCheck
import java.io.File
import java.time.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.roundToInt

/**
 * From the emulator's second round: a logbook's own backup added to it finds every flight already there, flights with
 * only a date take their place at the end of their date in trips too, and a duration estimated from the distance is gate
 * to gate. Made-up flights only.
 */
class ImportRound2Test {

    /** Scratch files go in the build folder (the system temp folder may not be writable). */
    private val scratch = File("build/tmp/import-round2-test").apply { mkdirs() }

    private fun day(iso: String) = Format.parseIso(iso)!!
    private fun utc(iso: String) = Instant.parse(iso).toEpochMilli()

    private val lis = Airport("LIS", "LPPT", "Humberto Delgado", "Lisbon", "Portugal", 38.7813, -9.13592, "Europe/Lisbon")
    private val opo = Airport("OPO", "LPPR", "Francisco Sá Carneiro", "Porto", "Portugal", 41.2481, -8.68139, "Europe/Lisbon")
    private val fnc = Airport("FNC", "LPMA", "Cristiano Ronaldo", "Funchal", "Portugal", 32.6979, -16.7745, "Atlantic/Madeira")
    private val airports = listOf(lis, opo, fnc).flatMap { listOf(it.iata to it, it.icao to it) }.toMap()

    /** The airline list as it was before the rename was dated: one TP, named as before 2017. */
    private val before = Airline("TP", "TAP", "TAP Portugal").let { tp ->
        ReferenceData(airports, mapOf("TP" to tp, "TAP" to tp), emptyMap())
    }

    /** The airline list now: "TAP Portugal" from 2005 until the rename of 2017-09-14, "TAP Air Portugal" since. */
    private val now = run {
        val renamed = Airline("TP", "TAP", "TAP Air Portugal", validFrom = day("2017-09-14"))
        val old = Airline("TP", "TAP", "TAP Portugal", validFrom = day("2005-02-01"), validTo = day("2017-09-14"))
        ReferenceData(
            airports, mapOf("TP" to renamed, "TAP" to renamed), emptyMap(),
            airlineHistory = mapOf("TP" to listOf(old), "TAP" to listOf(old)),
        )
    }

    private val timed = Flight(
        id = "t", flightDate = day("2023-06-15"), flightNumber = "TP9001", airlineIata = "TP", departureIata = "LIS",
        arrivalIata = "OPO", depUtc = utc("2023-06-15T08:00:00Z"), arrUtc = utc("2023-06-15T09:00:00Z"),
    )
    private val dateOnly = Flight(id = "d", flightDate = day("2023-06-20"), flightNumber = "TP9002", airlineIata = "TP", departureIata = "OPO", arrivalIata = "FNC")

    private fun airOnly(km: Double) = (km / 800.0 * 60.0).roundToInt()

    /** Logged while the list had only the old name, the estimate then without the taxiing, and not marked as one. */
    private val logged = listOf(timed, dateOnly).map { Enricher.enrich(it, before) }
        .map { f -> if (f.depUtc == null) f.copy(durationMinutes = airOnly(f.distance), durationEstimated = false) else f }

    /** As the app stores them now: brought up to date by the start-up pass, which judged the old durations once. */
    private val stored = logged.map { Enricher.refreshDerived(it, now, legacy = true) }

    /** A backup's flights as the restore reads them; [older]: one from before 0.1.8, which doesn't mark estimates. */
    private fun backupOf(flights: List<Flight>, older: Boolean = false): List<Flight> = runBlocking {
        val file = File.createTempFile("own", ".zip", scratch)
        try {
            if (older) ZipOutputStream(file.outputStream()).use { z ->
                val list = flights.map { Backup.flightToJson(it).apply { remove("durationEstimated") } }
                z.putNextEntry(ZipEntry(Backup.MANIFEST))
                z.write(JSONObject().put("format", Backup.FORMAT).put("version", Backup.VERSION).put("flights", JSONArray(list)).toString().toByteArray())
                z.closeEntry()
            } else file.outputStream().use { out -> Backup.write(out, flights, emptyList(), "test") }
            Backup.open(file, ref = now).use { it.flights }
        } finally {
            file.delete()
        }
    }

    /** A backup's flights on Add: ids already in use get new ones, then they are prepared as stored flights are. */
    private fun added(backup: List<Flight>): FlightMerge.Plan {
        val prepare = { f: Flight -> Enricher.refreshDerived(f, now) }
        return FlightMerge.planAdd(stored, backup.map { it.copy(id = "copy-${it.id}") }.map(prepare), prepare)
    }

    @Test
    fun aLogbooksOwnBackup_findsEveryFlightAlreadyThere() {
        // Stored names stay as they were given; a 2023 flight entered now takes the record's name of 2023.
        assertEquals(listOf("TAP Portugal", "TAP Portugal"), stored.map { it.airlineName })
        assertEquals("TAP Air Portugal", Enricher.enrich(timed, now).airlineName)
        assertEquals("TAP Portugal", Enricher.enrich(timed.copy(flightDate = day("2010-06-15")), now).airlineName)

        val backup = backupOf(stored)
        assertEquals(stored, backup)
        val plan = added(backup)
        assertTrue(plan.conflicts.isEmpty())
        assertTrue(plan.merged.isEmpty())
        assertTrue(plan.added.isEmpty())
        assertEquals(stored, plan.unchanged)
        assertEquals(mapOf("copy-t" to "t", "copy-d" to "d"), plan.matched) // tracks and notes still find their flights

        // A backup made before the update (the old estimate in it, unmarked) finds them too.
        assertEquals(stored, added(backupOf(logged, older = true)).unchanged)

        // Enriched as a CSV file's flights are, both 2023 flights take the name of 2023, the airline's later name: the
        // same airline, so the stored name stays and they are already there (the emulator once showed two conflicts).
        val fileFlights = backup.map { Enricher.enrich(it.copy(id = "copy-${it.id}"), now) }
        assertEquals(listOf("TAP Air Portugal", "TAP Air Portugal"), fileFlights.map { it.airlineName })
        val asFile = FlightMerge.planAdd(stored, fileFlights, now) { Enricher.enrich(it, now) }
        assertTrue(asFile.conflicts.isEmpty())
        assertEquals(stored, asFile.unchanged)
        // Judged without the records, the names differ.
        val unjudged = FlightMerge.planAdd(stored, fileFlights, null) { Enricher.enrich(it, now) }
        assertEquals(listOf(listOf(FlightFields.Key.AIRLINE), listOf(FlightFields.Key.AIRLINE)), unjudged.conflicts.map { c -> c.fields.map { it.key } })
    }

    @Test
    fun aMergeThatFillsSomethingIn_isMerged_andOneThatDoesNot_isAlreadyThere() {
        val prepare = { f: Flight -> Enricher.refreshDerived(f, now) }
        val withSeat = stored[0].copy(id = "copy-t", seatNumber = "14C")
        val plan = FlightMerge.planAdd(stored, listOf(withSeat, stored[1].copy(id = "copy-d")), prepare)
        assertEquals(listOf("t" to "14C"), plan.merged.map { it.id to it.seatNumber })
        assertEquals(listOf("d"), plan.unchanged.map { it.id })
        assertTrue(plan.added.isEmpty() && plan.conflicts.isEmpty())
    }

    @Test
    fun theMessage_saysWhatWasAlreadyThere_andCountsOnlyWhatChanged() {
        fun report(imported: Int, merged: Int = 0, conflicts: Int = 0, unchanged: Int = 0, tracks: Int = 0) =
            ImportCheck.Report(imported, merged, conflicts, emptyList(), 0, tracks, unchanged = unchanged)
        assertEquals("All 72 flights were already here.", ImportCheck.summary(report(72, unchanged = 72), replace = false, backup = true))
        assertEquals("The flight was already here.", ImportCheck.summary(report(1, unchanged = 1), replace = false, backup = false))
        assertEquals(
            "Imported 72 flights: 1 new, 1 merged with existing entries, 68 already here, 2 to decide; 1 track attached.",
            ImportCheck.summary(report(72, merged = 1, conflicts = 2, unchanged = 68, tracks = 1), replace = false, backup = true),
        )
        assertEquals(1, report(72, merged = 1, conflicts = 2, unchanged = 68).added)
    }

    @Test
    fun flightsWithOnlyADate_keepTheirPlaceAtTheStartOfTheirDate_soStoredTripsStayTogether() {
        // A flight with only a date on Dec 31, a timed flight that day, and one on Jan 5 from where the first landed.
        val lastDay = Flight(id = "a", flightDate = day("2025-12-31"), departureIata = "LHR", arrivalIata = "DUB")
        val thatMorning = Flight(
            id = "x", flightDate = day("2025-12-31"), departureIata = "CDG", arrivalIata = "AMS",
            depUtc = utc("2025-12-31T10:00:00Z"), arrUtc = utc("2025-12-31T11:15:00Z"),
        )
        val onward = Flight(id = "b", flightDate = day("2026-01-05"), departureIata = "DUB", arrivalIata = "EDI")
        val logbook = listOf(lastDay, thatMorning, onward)
        // Time order as trips were always chained: a flight with only a date at the start of its date.
        assertEquals(day("2025-12-31"), FlightTimes.departureOrDate(lastDay))
        assertEquals(listOf(listOf("a"), listOf("x"), listOf("b")), Groups.trips(logbook).map { t -> t.map { it.id } })
        // A trip stored with a date-only first leg and a timed second one that day stays whole.
        val second = thatMorning.copy(departureIata = "DUB", arrivalIata = "CDG", grouped = true)
        assertEquals(listOf(listOf("a", "x")), Groups.trips(listOf(lastDay, second)).map { t -> t.map { it.id } })
        // The timed flight between the two: they can't be merged across it.
        assertNotNull(Groups.merge(logbook, setOf("a", "b")).first)
    }

    @Test
    fun aDurationFromTheDistance_isGateToGate_withTheTaxiing() {
        val lhr = Airport("LHR", "EGLL", "Heathrow", "London", "United Kingdom", 51.4706, -0.461941, "Europe/London")
        val cdg = Airport("CDG", "LFPG", "Charles de Gaulle", "Paris", "France", 49.0128, 2.55, "Europe/Paris")
        val ref = ReferenceData(mapOf("LHR" to lhr, "CDG" to cdg), emptyMap(), emptyMap())
        val typed = Flight(id = "1", flightDate = day("2025-05-01"), departureIata = "LHR", arrivalIata = "CDG")
        val f = Enricher.enrich(typed, ref)
        val air = airOnly(f.distance)
        assertEquals(26, air) // the time in the air alone, all the estimate once was
        assertEquals(air + TaxiTimes.DEFAULT_OUT + TaxiTimes.DEFAULT_IN, f.durationMinutes)
        assertTrue(FlightTimes.durationEstimated(f))
        // The airports' own taxi times where known.
        val taxied = ReferenceData(mapOf("LHR" to lhr, "CDG" to cdg), emptyMap(), emptyMap(), taxiTimes = TaxiTimes(mapOf("LHR" to (20 to 9), "CDG" to (18 to 8))))
        assertEquals(air + 20 + 8, Enricher.enrich(typed, taxied).durationMinutes)

        // A stored estimate without the taxiing (unmarked, as from before 0.1.8) gets it in the one-time judging after
        // the update; a duration given in a file is kept as given.
        val old = f.copy(durationMinutes = air, durationEstimated = false)
        val refreshed = Enricher.refreshDerived(old, ref, legacy = true)
        assertEquals(f.durationMinutes, refreshed.durationMinutes)
        assertEquals(refreshed, Enricher.refreshDerived(refreshed, ref))
        assertEquals(f, Enricher.refreshDerived(f, ref))
        assertEquals(air, Enricher.enrich(old, ref).durationMinutes)
        assertEquals(air, Enricher.refreshDerived(old, ref).durationMinutes) // judged only in that one pass
        // Any other duration stays: a file's, or one from the clocks.
        assertEquals(75, Enricher.refreshDerived(old.copy(durationMinutes = 75), ref, legacy = true).durationMinutes)
        assertEquals(75, Enricher.enrich(old.copy(durationMinutes = 75), ref).durationMinutes)
        val clocks = old.copy(depHour = 10, depMinute = 0, arrHour = 10, arrMinute = 26)
        assertEquals(air, Enricher.refreshDerived(clocks, ReferenceData(emptyMap(), emptyMap(), emptyMap())).durationMinutes)
        // Measured between times, it isn't an estimate's.
        val measured = Enricher.enrich(typed.copy(depUtc = utc("2025-05-01T07:00:00Z"), arrUtc = utc("2025-05-01T08:15:00Z")), ref)
        assertEquals(75, measured.durationMinutes)
    }
}
