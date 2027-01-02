package pl.u8cat.arctern

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import pl.u8cat.arctern.data.Airport
import pl.u8cat.arctern.data.AppDatabase
import pl.u8cat.arctern.data.EditHistory
import pl.u8cat.arctern.data.Enricher
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightTimes
import pl.u8cat.arctern.data.ImportQueue
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.ui.screens.fieldValue
import pl.u8cat.arctern.util.Backup
import pl.u8cat.arctern.util.Csv
import pl.u8cat.arctern.util.FlightFields
import pl.u8cat.arctern.util.FlightMerge
import pl.u8cat.arctern.util.Format
import pl.u8cat.arctern.util.Records
import java.io.File
import java.lang.reflect.Modifier
import java.time.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 0.1.8: a flight's duration says whether the app estimated it ([Flight.durationEstimated]). An estimate follows the
 * distance; a given duration is never replaced; durations kept before the mark are judged once by their values. Made-up
 * airports and flights only.
 */
class DurationFlag018Test {

    /** Scratch files go in the build folder (the system temp folder may not be writable). */
    private val scratch = File("build/tmp/duration-flag-test").apply { mkdirs() }

    private fun day(iso: String) = Format.parseIso(iso)!!
    private fun utc(iso: String) = Instant.parse(iso).toEpochMilli()

    /** A made-up airport on the equator, where the distance between two is exactly 6,378.137 km times the angle. */
    private fun equator(code: String, lon: Double, tz: String = "") = Airport(code, "X$code", "$code Field", code, "Nowhere", 0.0, lon, tz)

    private fun refWith(arrivalLon: Double, tz: String = "") =
        ReferenceData(mapOf("XAA" to equator("XAA", 10.0, tz), "XBB" to equator("XBB", arrivalLon, tz)), emptyMap(), emptyMap())

    /** 333.958 km: 25 minutes in the air, 47 with the default taxi out (15) and in (7). */
    private val then = refWith(13.0)

    /** XBB since placed farther: 356.222 km, 27 minutes in the air, 49 with the taxiing. */
    private val moved = refWith(13.2)

    private val typed = Flight(id = "1", flightDate = day("2019-04-01"), departureIata = "XAA", arrivalIata = "XBB")

    private val Flight.duration get() = durationMinutes to durationEstimated

    // The database.

    @Test
    fun theMigration_addsTheColumnAsRoomDeclaresIt() {
        assertEquals("ALTER TABLE flights ADD COLUMN durationEstimated INTEGER NOT NULL DEFAULT 0", AppDatabase.ADD_DURATION_ESTIMATED)
        // Room's own table, from the code it generates (there after a build's KSP step).
        val impl = File("build/generated/ksp/debug/kotlin/pl/u8cat/arctern/data/AppDatabase_Impl.kt")
        assumeTrue("Room's generated code isn't there", impl.exists())
        val text = impl.readText()
        val create = Regex("CREATE TABLE IF NOT EXISTS `flights` \\(([^\"]*)\\)\"").find(text)!!.groupValues[1]
        assertTrue(create.contains("`durationEstimated` INTEGER NOT NULL,"))
        // No default of Room's own: it then accepts the one the migration gives the rows already there.
        assertTrue(text.contains("TableInfo.Column(\"durationEstimated\", \"INTEGER\", true, 0, null,"))
        // Every column of the entity is in Room's table, and nothing else.
        val fields = Flight::class.java.declaredFields.filter { !Modifier.isStatic(it.modifiers) && it.name != "payments" }.map { it.name }.toSet()
        assertEquals(fields, Regex("`(\\w+)` (TEXT|INTEGER|REAL)").findAll(create).map { it.groupValues[1] }.toSet())
    }

    // Enriching.

    @Test
    fun enrich_marksOnlyWhatItEstimates() {
        // From the distance, gate to gate with the taxiing.
        assertEquals(47 to true, Enricher.enrich(typed, then).duration)
        // Given (typed, or a file's): kept, not marked.
        assertEquals(50 to false, Enricher.enrich(typed.copy(durationMinutes = 50), then).duration)
        // Measured between times.
        val timed = typed.copy(depUtc = utc("2019-04-01T07:00:00Z"), arrUtc = utc("2019-04-01T07:52:00Z"))
        assertEquals(52 to false, Enricher.enrich(timed, then).duration)
        assertEquals(52 to false, Enricher.enrich(timed.copy(durationMinutes = 47, durationEstimated = true), then).duration)
        // Two clocks read in one zone while the airports' zones are unknown: an estimate; with the zones known, measured.
        val clocks = typed.copy(depHour = 10, depMinute = 0, arrHour = 10, arrMinute = 55)
        assertEquals(55 to true, Enricher.enrich(clocks, then).duration)
        assertEquals(55 to false, Enricher.enrich(clocks, refWith(13.0, tz = "Etc/UTC")).duration)
    }

    @Test
    fun aMarkedDuration_followsTheDistance() {
        val stored = Enricher.enrich(typed, then)
        // The airport since placed farther: the start-up pass and an edit estimate it again, with today's distance.
        val refreshed = Enricher.refreshDerived(stored, moved)
        assertEquals(49 to true, refreshed.duration)
        assertEquals(refreshed, Enricher.refreshDerived(refreshed, moved))
        assertEquals(49 to true, Enricher.enrich(stored, moved).duration)
        // A track attached: its length in the air (800 km: an hour, and the taxiing).
        assertEquals(82 to true, Enricher.enrich(stored.copy(trackDistance = 800.0), then).duration)
        // Times that can be measured between: the duration is theirs, no estimate any more.
        val timed = stored.copy(depUtc = utc("2019-04-01T07:00:00Z"), arrUtc = utc("2019-04-01T07:52:00Z"))
        assertEquals(52 to false, Enricher.refreshDerived(timed, moved).duration)
        assertEquals(52 to false, Enricher.enrich(timed, moved).duration)
    }

    @Test
    fun anUnmarkedDuration_isNeverTouched_evenAtAnOldEstimatesValue() {
        val now = Enricher.enrich(typed, moved)
        // The time in the air alone by either distance, the estimate with the taxiing by either, and others.
        for (d in listOf(25, 27, 47, 49, 26, 50)) {
            val given = now.copy(durationMinutes = d, durationEstimated = false)
            assertEquals(given, Enricher.refreshDerived(given, moved))
            assertEquals(d to false, Enricher.enrich(given, moved).duration)
        }
    }

    // The one-time judging of durations kept before the mark.

    @Test
    fun theOneTimeJudging_marksExactlyTheOldEstimates() {
        // Stored when the distance was 333.958 km, unmarked as everything was.
        val old = Enricher.enrich(typed, then).copy(durationEstimated = false)
        // Before 0.1.7: the time in the air alone, by the distance then (25) or now (27); 0.1.7: with the taxiing (47, 49).
        for (d in listOf(25, 27, 47, 49)) {
            val judged = Enricher.refreshDerived(old.copy(durationMinutes = d), moved, legacy = true)
            assertEquals(49 to true, judged.duration)
            // Once: after it, it follows the distance as any estimate does.
            assertEquals(judged, Enricher.refreshDerived(judged, moved))
            assertEquals(judged, Enricher.refreshDerived(judged, moved, legacy = true))
        }
        // Anything else was given: it stays, unmarked.
        for (d in listOf(24, 26, 28, 46, 48, 50)) {
            val judged = Enricher.refreshDerived(old.copy(durationMinutes = d), moved, legacy = true)
            assertEquals(d to false, judged.duration)
            assertEquals(judged, Enricher.refreshDerived(judged, moved, legacy = true))
        }
        // With both clocks the duration is theirs: marked only at exactly what they give while the zones are unknown.
        val clocks = old.copy(depHour = 10, depMinute = 0, arrHour = 10, arrMinute = 25, durationMinutes = 25)
        assertEquals(25 to true, Enricher.refreshDerived(clocks, moved, legacy = true).duration)
        assertEquals(27 to false, Enricher.refreshDerived(clocks.copy(durationMinutes = 27), moved, legacy = true).duration)
        // Measured between times: theirs.
        val timed = old.copy(depUtc = utc("2019-04-01T07:00:00Z"), arrUtc = utc("2019-04-01T07:52:00Z"))
        assertEquals(52 to false, Enricher.refreshDerived(timed, moved, legacy = true).duration)
    }

    // The backup.

    @Test
    fun aBackup_keepsTheMark() {
        val estimated = Enricher.enrich(typed, then)
        val given = estimated.copy(id = "2", durationMinutes = 25, durationEstimated = false)
        runBlocking {
            val file = File.createTempFile("backup", ".zip", scratch)
            try {
                file.outputStream().use { Backup.write(it, listOf(estimated, given), emptyList(), "0.1.8") }
                Backup.open(file).use { assertEquals(listOf(estimated, given), it.flights) }
                // A backup that says is never judged, even at an old estimate's value.
                Backup.open(file, ref = moved).use { assertEquals(listOf(estimated, given), it.flights) }
            } finally {
                file.delete()
            }
        }
    }

    @Test
    fun anOlderBackupsDurations_areJudgedOnce_whenOpenedToRestore() {
        val base = Enricher.enrich(typed, then).copy(durationEstimated = false)
        val airOnly = base.copy(id = "a", durationMinutes = 25) // before 0.1.7
        val taxied = base.copy(id = "b", durationMinutes = 47) // 0.1.7
        val given = base.copy(id = "c", durationMinutes = 26) // a file's
        val manifest = JSONObject().put("format", Backup.FORMAT).put("version", Backup.VERSION)
            .put("flights", JSONArray(listOf(airOnly, taxied, given).map { Backup.flightToJson(it).apply { remove("durationEstimated") } }))
        val file = File.createTempFile("older", ".zip", scratch)
        try {
            ZipOutputStream(file.outputStream()).use { z ->
                z.putNextEntry(ZipEntry(Backup.MANIFEST)); z.write(manifest.toString().toByteArray()); z.closeEntry()
            }
            // Opened to be restored (with the reference data): the old estimates marked and estimated again, the rest as given.
            val restored = Backup.open(file, ref = moved).use { it.flights }
            assertEquals(listOf(49 to true, 49 to true, 26 to false), restored.map { it.duration })
            assertEquals(listOf(airOnly, taxied, given).map { it.copy(durationMinutes = 0, durationEstimated = false) },
                restored.map { it.copy(durationMinutes = 0, durationEstimated = false) }) // nothing else changed
            // Added (refreshed as stored flights are) or restored (the start-up pass's refresh): as judged.
            assertEquals(listOf(49 to true, 49 to true, 26 to false), restored.map { Enricher.refreshDerived(it, moved).duration })
            // Opened only to be looked at: as the file has them.
            assertEquals(listOf(25 to false, 47 to false, 26 to false), Backup.open(file).use { a -> a.flights.map { it.duration } })
        } finally {
            file.delete()
        }
    }

    @Test
    fun theEditHistoryAndTheConflictQueue_keepTheMark_andOlderFilesReadAsGiven() {
        val estimated = Enricher.enrich(typed, then)
        val step = EditHistory.Change("Edited", listOf(EditHistory.Snapshot("1", estimated, EditHistory.Track.Untouched)), emptyList())
        val text = EditHistory.encode(listOf(step to 1L), emptyList())
        assertEquals(estimated, EditHistory.decode(text).first.single().first.before.single().flight)
        val older = JSONObject(text).apply {
            getJSONArray("done").getJSONObject(0).getJSONArray("before").getJSONObject(0).getJSONObject("flight").remove("durationEstimated")
        }
        assertEquals(estimated.copy(durationEstimated = false), EditHistory.decode(older.toString()).first.single().first.before.single().flight)

        val conflict = FlightMerge.Conflict(estimated, estimated.copy(id = "new", durationMinutes = 60, durationEstimated = false))
        assertEquals(listOf(conflict), ImportQueue.decode(ImportQueue.encode(listOf(conflict), emptyMap()))!!.first)
    }

    @Test
    fun anOlderEditHistoryOrConflictQueue_hasItsDurationsJudgedAsItIsRead() {
        val base = Enricher.enrich(typed, then).copy(durationEstimated = false)
        val airOnly = base.copy(id = "a", durationMinutes = 25) // an estimate before 0.1.7
        val given = base.copy(id = "c", durationMinutes = 26) // typed
        fun JSONObject.unmarked() = apply { remove("durationEstimated") }

        // The edit history, as 0.1.7 wrote it: no mark.
        val step = EditHistory.Change(
            "Edited", listOf(EditHistory.Snapshot("a", airOnly, EditHistory.Track.Untouched)), listOf(EditHistory.Snapshot("c", given, EditHistory.Track.Untouched)),
        )
        val text = EditHistory.encode(listOf(step to 1L), emptyList())
        assertTrue(Backup.marksDurations(text))
        val older = JSONObject(text).apply {
            getJSONArray("done").getJSONObject(0).let { o ->
                o.getJSONArray("before").getJSONObject(0).getJSONObject("flight").unmarked()
                o.getJSONArray("after").getJSONObject(0).getJSONObject("flight").unmarked()
            }
        }.toString()
        assertFalse(Backup.marksDurations(older))
        // Read with the reference data, as at the start after the update: judged as the logbook's own (and a backup's).
        val judged = EditHistory.decode(older, null, moved).first.single().first
        assertEquals(49 to true, judged.before.single().flight!!.duration)
        assertEquals(26 to false, judged.after.single().flight!!.duration)
        // Written again, it says so: never judged again.
        val again = EditHistory.encode(listOf(judged to 1L), emptyList())
        assertTrue(Backup.marksDurations(again))
        assertEquals(judged.before.single().flight, EditHistory.decode(again, null, then).first.single().first.before.single().flight)

        // The conflict queue, likewise.
        val conflict = FlightMerge.Conflict(airOnly, given.copy(id = "new"))
        val queue = JSONObject(ImportQueue.encode(listOf(conflict), emptyMap())).apply {
            getJSONArray("conflicts").getJSONObject(0).let { it.getJSONObject("existing").unmarked(); it.getJSONObject("imported").unmarked() }
        }.toString()
        assertFalse(Backup.marksDurations(queue))
        val back = ImportQueue.decode(queue, null, moved)!!.first.single()
        assertEquals(49 to true, back.existing.duration)
        assertEquals(26 to false, back.imported.duration)
        assertTrue(Backup.marksDurations(ImportQueue.encode(listOf(back), emptyMap())))
    }

    // CSV files.

    @Test
    fun aCsvExport_readBack_estimatesAgain_andFindsItsFlightsAlreadyThere() {
        val estimated = Enricher.enrich(typed, then)
        val timed = Enricher.enrich(
            typed.copy(id = "2", flightDate = day("2019-04-02"), depUtc = utc("2019-04-02T07:00:00Z"), arrUtc = utc("2019-04-02T07:52:00Z")), then,
        )
        // The export has no duration: an estimate is made again, a measured one measured again.
        val back = Csv.read(Csv.serialize(listOf(estimated, timed))).flights.map { Enricher.enrich(it, then) }
        assertEquals(listOf(47 to true, 52 to false), back.map { it.duration })
        val plan = FlightMerge.planAdd(listOf(estimated, timed), back, then) { Enricher.enrich(it, then) }
        assertTrue(plan.conflicts.isEmpty())
        assertEquals(listOf(estimated, timed), plan.unchanged)
        // A file's Duration column is given, whatever its value.
        assertEquals(47 to false, Enricher.enrich(Csv.read("Date,From,To,Duration\n2019-04-01,XAA,XBB,0:47\n").flights.single(), then).duration)
    }

    // Matching an import.

    @Test
    fun theMarkAlone_isNoConflict_andGoesWithTheMinutes() {
        val estimated = Enricher.enrich(typed, then)
        val given = estimated.copy(durationEstimated = false)
        // The same minutes, marked on one side only: no conflict; the stored flight keeps its own.
        assertTrue(FlightFields.conflicting(estimated, given.copy(id = "new")).isEmpty())
        assertEquals(estimated, FlightMerge.keepExisting(estimated, given.copy(id = "new")))
        assertEquals(given, FlightMerge.keepExisting(given, estimated.copy(id = "new")))
        assertEquals(estimated, FlightMerge.plan(listOf(estimated), listOf(given.copy(id = "new")), then).merged.single())
        // A duration filled in takes its mark along.
        val none = estimated.copy(durationMinutes = 0, durationEstimated = false)
        assertEquals(47 to true, FlightMerge.keepExisting(none, estimated.copy(id = "new")).duration)
        // Different minutes are a conflict; the side taken brings its mark.
        val other = given.copy(id = "new", durationMinutes = 60)
        assertEquals(listOf(FlightFields.Key.DURATION), FlightFields.conflicting(estimated, other).map { it.key })
        assertEquals(60 to false, FlightMerge.choose(estimated, other, setOf(FlightFields.Key.DURATION)).duration)
        assertEquals(47 to true, FlightMerge.override(other, estimated.copy(id = "new")).duration)
    }

    // Display.

    @Test
    fun onlyAnEstimate_hasATilde() {
        val estimated = Enricher.enrich(typed, then)
        val given = estimated.copy(durationEstimated = false)
        assertEquals("~" + Format.duration(47), Format.flightDuration(estimated))
        assertEquals(Format.duration(47), Format.flightDuration(given)) // typed, or a file's
        assertTrue(FlightTimes.durationEstimated(estimated))
        assertFalse(FlightTimes.durationEstimated(given))
        // With times, as they are: measured, or estimated where an end is.
        val timed = Enricher.enrich(typed.copy(depUtc = utc("2019-04-01T07:00:00Z"), arrUtc = utc("2019-04-01T07:52:00Z")), then)
        assertEquals(Format.duration(52), Format.flightDuration(timed))
        assertEquals("~" + Format.duration(52), Format.flightDuration(timed.copy(scheduledEstimated = true)))
        // The records and the conflict screen say so alike.
        val records = Records.of(listOf(estimated.copy(id = "e", durationMinutes = 40), given.copy(id = "g", durationMinutes = 90)), null)
        assertEquals("g" to false, records.longestTime!!.let { it.flight.id to it.estimated })
        assertEquals("e" to true, records.shortestTime!!.let { it.flight.id to it.estimated })
        assertEquals("~" + Format.duration(47), fieldValue(FlightFields.Key.DURATION, estimated))
        assertEquals(Format.duration(47), fieldValue(FlightFields.Key.DURATION, given))
    }
}
