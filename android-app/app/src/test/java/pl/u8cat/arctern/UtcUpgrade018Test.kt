package pl.u8cat.arctern

import android.database.Cursor
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import pl.u8cat.arctern.data.Airport
import pl.u8cat.arctern.data.EditHistory
import pl.u8cat.arctern.data.Enricher
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightTimes
import pl.u8cat.arctern.data.ImportQueue
import pl.u8cat.arctern.data.Incoming
import pl.u8cat.arctern.data.LocalTimes
import pl.u8cat.arctern.data.Payment
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.data.RemovedFlights
import pl.u8cat.arctern.data.UtcUpgrade
import pl.u8cat.arctern.legacy.Sql
import pl.u8cat.arctern.ui.screens.aircraftFieldCode
import pl.u8cat.arctern.ui.screens.planeSuggestions
import pl.u8cat.arctern.ui.screens.removedText
import pl.u8cat.arctern.util.Backup
import pl.u8cat.arctern.util.Csv
import pl.u8cat.arctern.util.FlightMerge
import pl.u8cat.arctern.util.Format
import pl.u8cat.arctern.util.ImportCheck
import pl.u8cat.arctern.util.Tracks
import java.io.BufferedReader
import java.io.File
import java.io.Writer
import java.lang.reflect.Modifier
import java.lang.reflect.Proxy
import java.time.Instant
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.roundToInt

/**
 * 0.1.8: every airport a flight names is a known one with a time zone, so every time is kept in UTC; a duration is kept
 * only as a file gave it, the app's estimates worked out when needed ([FlightTimes.duration]) and kept with the
 * statistics' facts only. The 6 → 7 migration (and the update of an earlier 0.1.8 build's database) converts the local
 * times kept so far, judges the durations once and takes out, after backing them up, the flights it can't take in
 * ([UtcUpgrade]). Made-up airports and flights only.
 */
class UtcUpgrade018Test {

    /** Scratch files go in the build folder (the system temp folder may not be writable). */
    private val scratch = File("build/tmp/utc-upgrade-test").apply { mkdirs() }

    @After
    fun clean() {
        scratch.listFiles().orEmpty().forEach { it.deleteRecursively() }
    }

    private fun day(iso: String) = Format.parseIso(iso)!!
    private fun utc(iso: String) = Instant.parse(iso).toEpochMilli()
    private fun wall(iso: String, h: Int, m: Int) = FlightTimes.wall(day(iso), h * 60 + m)

    private fun asset(name: String) = listOf("src/main/assets/$name", "app/src/main/assets/$name").map(::File).first { it.exists() }

    /** Made-up airports on the equator (the distance between two is 6,378.137 km times the angle), each with a zone. */
    private fun equator(code: String, lon: Double, zone: String) = Airport(code, "X$code", "$code Field", "$code City", "Nowhere", 0.0, lon, zone)

    private val xaa = equator("XAA", 10.0, "Europe/Paris")
    private val xbb = equator("XBB", 13.0, "America/New_York")
    private val xcc = equator("XCC", 20.0, "Asia/Tokyo")
    private val ref = ReferenceData(listOf(xaa, xbb, xcc).flatMap { listOf(it.iata to it, it.icao to it) }.toMap(), emptyMap(), emptyMap())

    // The bundled reference data.

    @Test
    fun everyBundledAirport_hasATimeZoneTheAppReads() {
        val rows = JSONArray(asset("airports.json").readText())
        val bad = (0 until rows.length()).map { rows.getJSONObject(it) }.filter { o ->
            val tz = if (o.isNull("tzDatabase")) "" else o.optString("tzDatabase")
            tz.isEmpty() || runCatching { ZoneId.of(tz) }.isFailure
        }.map { it.optString("id") + " " + it.optString("icao") }
        assertEquals(emptyList<String>(), bad)
        // As the app reads them, current and historical rows alike: each has a zone.
        val (airports, history) = ReferenceData.parseAirportsWithHistory(asset("airports.json").reader())
        assertTrue((airports.values + history.values.flatten()).all { FlightTimes.zoneOf(it) is ZoneId && it.tz.isNotEmpty() })
    }

    @Test
    fun theFlightForm_takesKnownTypeCodesOfAnyLength() {
        val planes = ReferenceData(emptyMap(), emptyMap(), ReferenceData.parsePlanes(asset("planes.json").readText()))
        assertEquals("P2012", aircraftFieldCode("P2012 · Tecnam P2012 Traveller", planes))
        assertEquals("P2006", aircraftFieldCode("p2006", planes))
        // Every entry of the form's list stands for its code, whatever its length.
        for (entry in planeSuggestions(planes)) assertEquals(entry, entry.substringBefore(" · "), aircraftFieldCode(entry, planes))
        // Codes as before: 2 to 4 characters; a longer word no type has is a name.
        assertEquals("A320", aircraftFieldCode("A320 · Airbus A320", planes))
        assertEquals("", aircraftFieldCode("Tecnam", planes))
        assertEquals("", aircraftFieldCode("P2012", null)) // not known without the list
    }

    // Coming in: imports, backups and the app's own files.

    @Test
    fun aFlightWithAnAirportTheAppDoesntKnow_isSkipped_andListed() {
        val csv = "Date,From,To,Dep time (UTC),Diverted To\n2025-01-02,XAA,XBB,10:00,\n2025-01-03,XAA,ZZZ,10:00,\n" +
            "2025-01-04,QQQ,XBB,10:00,\n2025-01-05,XBB,XAA,10:00,QQQ\n2025-01-06,XAA,XCC,11:00,XBB\n"
        val file = Csv.read(csv)
        val (flights, skipped) = Incoming.admitAll(file.flights, file.local, ref)
        assertEquals(listOf(day("2025-01-02"), day("2025-01-06")), flights.map { it.flightDate })
        assertEquals(Incoming.Skipped(3, listOf("ZZZ", "QQQ")), skipped)
        val report = ImportCheck.Report(2, 0, 0, emptyList(), 0, skipped = skipped)
        assertEquals("Imported 2 flights: 2 new. 3 flights skipped: airports not recognized: ZZZ, QQQ.", ImportCheck.summary(report, replace = false, backup = false))
        // A missing code is no known airport either.
        assertEquals("1 flight skipped: airports not recognized: no airport given.", ImportCheck.skippedText(Incoming.Skipped(1, listOf(""))))
        assertNull(ImportCheck.skippedText(Incoming.Skipped()))
    }

    @Test
    fun anOlderBackup_convertsItsLocalTimes_judgesItsDurations_andSkipsUnknownAirports() {
        // As 0.1.7 wrote them: local times still waiting for a zone, durations unmarked.
        fun older(f: Flight, local: LocalTimes = LocalTimes.NONE): JSONObject =
            Backup.flightToJson(f).apply { remove("durationEstimated"); local.putInto(this); if (local.isEmpty) LocalTimes(-1, -1).putInto(this) }
        val waiting = Flight(id = "w", flightDate = day("2025-07-01"), departureIata = "XAA", arrivalIata = "XBB", durationMinutes = 150)
        val estimate = Flight(id = "e", flightDate = day("2025-07-02"), departureIata = "XAA", arrivalIata = "XCC", distance = 1113.195,
            durationMinutes = (1113.195 / 800 * 60).roundToInt())
        val unknown = Flight(id = "u", flightDate = day("2025-07-03"), departureIata = "XAA", arrivalIata = "ZZZ")
        val flights = listOf(
            older(waiting, LocalTimes(depHour = 10, depMinute = 0, arrHour = 12, arrMinute = 30, actualDep = wall("2025-07-01", 10, 20))),
            older(estimate), older(unknown),
        )
        val zip = File(scratch, "older.zip")
        ZipOutputStream(zip.outputStream()).use { z ->
            z.putNextEntry(ZipEntry(Backup.MANIFEST))
            z.write(JSONObject().put("format", Backup.FORMAT).put("version", 1).put("flights", JSONArray(flights)).toString().toByteArray())
            z.closeEntry()
        }
        Backup.open(zip, ref = ref).use { archive ->
            val (w, e) = archive.flights
            // 10:00 in Paris (UTC+2), 12:30 in New York (UTC−4); measured, so the file's duration isn't kept.
            assertEquals(utc("2025-07-01T08:00:00Z"), w.depUtc)
            assertEquals(utc("2025-07-01T16:30:00Z"), w.arrUtc)
            assertEquals(utc("2025-07-01T08:20:00Z"), w.actualDepUtc)
            assertEquals(120 to -240, w.depUtcOffset to w.arrUtcOffset)
            assertEquals(0, w.durationMinutes)
            // The time in the air alone at 800 km/h: an older version's estimate, not kept.
            assertEquals(0, e.durationMinutes)
            assertEquals(Incoming.Skipped(1, listOf("ZZZ")), archive.skipped)
        }
        // Opened without the reference data (only to look at it): a flight with local times can't come in.
        Backup.open(zip).use { assertEquals(listOf("e", "u"), it.flights.map { f -> f.id }) }
    }

    @Test
    fun anOlderConflictQueueOrEditHistory_keepsLoading_withoutFlightsTheLogbookWontTake() {
        val known = Flight(id = "k", flightDate = day("2025-07-01"), departureIata = "XAA", arrivalIata = "XBB", depUtc = utc("2025-07-01T08:00:00Z"))
        val unknown = known.copy(id = "u", arrivalIata = "ZZZ")
        val queue = ImportQueue.encode(listOf(FlightMerge.Conflict(known, known.copy(id = "n")), FlightMerge.Conflict(unknown, known.copy(id = "m"))), emptyMap())
        assertEquals(listOf("k"), ImportQueue.decode(queue, null, ref)!!.first.map { it.existing.id })
        // Local times of an older queue: converted.
        val older = JSONObject(queue).apply {
            getJSONArray("conflicts").getJSONObject(0).getJSONObject("imported").apply {
                remove("depUtc"); LocalTimes(depHour = 11, depMinute = 0).putInto(this)
            }
        }.toString()
        assertEquals(utc("2025-07-01T09:00:00Z"), ImportQueue.decode(older, null, ref)!!.first.single().imported.depUtc)

        val step = EditHistory.Change("Edited", listOf(EditHistory.Snapshot("k", known, EditHistory.Track.Untouched)), emptyList())
        assertEquals(known, EditHistory.decode(EditHistory.encode(listOf(step to 1L), emptyList()), null, ref).first.single().first.before.single().flight)
        // A step with a flight the logbook won't take can't be undone rightly: the history isn't read back at all.
        val bad = EditHistory.Change("Edited", listOf(EditHistory.Snapshot("u", unknown, EditHistory.Track.Untouched)), emptyList())
        assertTrue(runCatching { EditHistory.decode(EditHistory.encode(listOf(step to 1L, bad to 2L), emptyList()), null, ref) }.isFailure)
    }

    // Durations.

    @Test
    fun estimates_areNeverKept_butWorkedOutWhereShown() {
        val f = Enricher.enrich(Flight(id = "1", flightDate = day("2025-01-01"), departureIata = "XAA", arrivalIata = "XCC"), ref)
        assertTrue(f.distance > 1000)
        assertEquals(0, f.durationMinutes)
        val shown = FlightTimes.duration(f, ref.taxiTimes)!!
        assertEquals(FlightTimes.estimatedMinutes(f.distance, "XAA", "XCC", ref.taxiTimes), shown.minutes)
        assertTrue(shown.estimated)
        assertEquals("~" + Format.duration(shown.minutes), Format.flightDuration(f))
        // Not in a backup, nor in a CSV export.
        assertEquals(0, Backup.flightToJson(f).getInt("durationMinutes"))
        assertFalse(Csv.serialize(listOf(f)).lines()[0].contains("Duration"))
        // A file's duration is kept as given (no "~"), and only while the times don't measure one.
        val given = Enricher.enrich(f.copy(durationMinutes = 95), ref)
        assertEquals(FlightTimes.Duration(95, estimated = false), FlightTimes.duration(given))
        val timed = Enricher.enrich(given.copy(depUtc = utc("2025-01-01T10:00:00Z"), arrUtc = utc("2025-01-01T11:10:00Z")), ref)
        assertEquals(0, timed.durationMinutes)
        assertEquals(FlightTimes.Duration(70, estimated = false), FlightTimes.duration(timed))
    }

    // The migration and the update of an earlier 0.1.8 build's database, on SQLite.

    /** The `flights` table of database versions 4 to 6 (as `MIGRATION_3_4` builds it). */
    private val flightsV6 = "CREATE TABLE IF NOT EXISTS `flights` (`id` TEXT NOT NULL, `flightDate` INTEGER NOT NULL, `flightNumber` TEXT NOT NULL, `airlineIata` TEXT NOT NULL, `airlineIcao` TEXT NOT NULL, `airlineName` TEXT NOT NULL, `departureIata` TEXT NOT NULL, `departureIcao` TEXT NOT NULL, `departureName` TEXT NOT NULL, `departureCity` TEXT NOT NULL, `departureCountry` TEXT NOT NULL, `arrivalIata` TEXT NOT NULL, `arrivalIcao` TEXT NOT NULL, `arrivalName` TEXT NOT NULL, `arrivalCity` TEXT NOT NULL, `arrivalCountry` TEXT NOT NULL, `aircraftType` TEXT NOT NULL, `aircraftName` TEXT NOT NULL, `registration` TEXT NOT NULL, `seatNumber` TEXT NOT NULL, `cabinClass` TEXT NOT NULL, `seatType` TEXT NOT NULL, `flightReason` TEXT NOT NULL, `notes` TEXT NOT NULL, `depHour` INTEGER NOT NULL, `depMinute` INTEGER NOT NULL, `arrHour` INTEGER NOT NULL, `arrMinute` INTEGER NOT NULL, `depUtc` INTEGER, `arrUtc` INTEGER, `depUtcOffset` INTEGER, `arrUtcOffset` INTEGER, `durationMinutes` INTEGER NOT NULL, `distance` REAL NOT NULL, `confirmed` INTEGER NOT NULL, `actualDepUtc` INTEGER, `actualArrUtc` INTEGER, `takeoffUtc` INTEGER, `landingUtc` INTEGER, `actualDepLocal` INTEGER, `actualArrLocal` INTEGER, `takeoffLocal` INTEGER, `landingLocal` INTEGER, `depTerminal` TEXT NOT NULL, `depGate` TEXT NOT NULL, `depRunway` TEXT NOT NULL, `arrTerminal` TEXT NOT NULL, `arrGate` TEXT NOT NULL, `arrRunway` TEXT NOT NULL, `baggageBelt` TEXT NOT NULL, `bookingReference` TEXT NOT NULL, `cancelled` INTEGER NOT NULL, `divertedTo` TEXT NOT NULL, `operatingAirlineCode` TEXT NOT NULL, `operatingAirlineName` TEXT NOT NULL, `operatingFlightNumber` TEXT NOT NULL, `trackDistance` REAL, `scheduledEstimated` INTEGER NOT NULL, `arrLocalDate` INTEGER, `grouped` INTEGER NOT NULL, `dataSource` TEXT NOT NULL, `depLocalDate` INTEGER, `aircraftId` INTEGER, PRIMARY KEY(`id`), FOREIGN KEY(`aircraftId`) REFERENCES `aircraft`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )"

    /** Room's statements for a new database, from the code it generates (there after a build's KSP step). */
    private fun roomStatements(): List<String> {
        val impl = File("build/generated/ksp/debug/kotlin/pl/u8cat/arctern/data/AppDatabase_Impl.kt")
        assumeTrue("Room's generated code isn't there", impl.exists())
        val create = impl.readText().substringAfter("createAllTables").substringBefore("dropAllTables")
        // Room's statements hold no quotes of their own.
        return Regex("""execSQL\("([^"]*)"\)""").findAll(create).map { it.groupValues[1] }.filter { "room_master_table" !in it }.toList()
    }

    @Test
    fun theRebuiltTable_isRoomsOwn() {
        val statements = roomStatements()
        assertTrue(UtcUpgrade.CREATE_FLIGHTS.replace("`flights_new`", "`flights`") in statements)
        assertTrue(UtcUpgrade.INDEX_FLIGHTS in statements)
        // Every column of the entity, in Room's order, and none of those it loses.
        val fields = Flight::class.java.declaredFields.filter { !Modifier.isStatic(it.modifiers) && it.name != "payments" }.map { it.name }
        assertEquals(fields.toSet(), UtcUpgrade.COLUMNS.toSet())
        assertTrue(UtcUpgrade.DROPPED.none { it in UtcUpgrade.COLUMNS })
        // The v6 table had every column it keeps, and those it loses.
        val v6 = Regex("`(\\w+)` (?:TEXT|INTEGER|REAL)").findAll(flightsV6).map { it.groupValues[1] }.toSet()
        assertEquals(v6, UtcUpgrade.COLUMNS.toSet() + UtcUpgrade.DROPPED - "durationEstimated")
    }

    /** A SQLite database through Python's sqlite3 (the JVM tests have no SQLite of their own): the app's [Sql] on it. */
    private class Sqlite : Sql, AutoCloseable {
        private val process = ProcessBuilder(
            "python3", "-I", "-c",
            """
            |import sys, json, sqlite3
            |db = sqlite3.connect(":memory:", isolation_level=None)
            |for line in sys.stdin:
            |    c = json.loads(line)
            |    try:
            |        cur = db.execute(c["sql"], c["args"])
            |        out = {"cols": [d[0] for d in (cur.description or [])], "rows": [list(r) for r in cur.fetchall()]}
            |    except Exception as e:
            |        out = {"error": str(e)}
            |    sys.stdout.write(json.dumps(out) + "\n")
            |    sys.stdout.flush()
            """.trimMargin(),
        ).start()
        private val input: Writer = process.outputStream.bufferedWriter()
        private val output: BufferedReader = process.inputStream.bufferedReader()

        private fun run(sql: String, args: Array<Any?>): JSONObject {
            input.write(JSONObject().put("sql", sql).put("args", JSONArray(args.map { it ?: JSONObject.NULL })).toString() + "\n")
            input.flush()
            val answer = JSONObject(output.readLine() ?: error("python3 ended"))
            if (answer.has("error")) error("$sql: ${answer.getString("error")}")
            return answer
        }

        override fun exec(sql: String, args: Array<Any?>) {
            run(sql, args)
        }

        override fun query(sql: String, args: Array<Any?>): Cursor {
            val answer = run(sql, args)
            val cols = answer.getJSONArray("cols").let { a -> List(a.length()) { a.getString(it) } }
            val rows = answer.getJSONArray("rows").let { a -> List(a.length()) { a.getJSONArray(it) } }
            var at = -1
            fun value(i: Int): Any? = rows[at].opt(i).takeIf { it != JSONObject.NULL }
            return Proxy.newProxyInstance(Cursor::class.java.classLoader, arrayOf(Cursor::class.java)) { _, m, a ->
                when (m.name) {
                    "moveToNext" -> (++at < rows.size)
                    "moveToFirst" -> rows.isNotEmpty().also { at = 0 }
                    "getCount" -> rows.size
                    "getColumnCount" -> cols.size
                    "getColumnNames" -> cols.toTypedArray()
                    "getColumnIndex" -> cols.indexOf(a!![0] as String)
                    "isNull" -> value(a!![0] as Int) == null
                    "getString" -> value(a!![0] as Int)?.toString()
                    "getLong" -> (value(a!![0] as Int) as Number).toLong()
                    "getInt" -> (value(a!![0] as Int) as Number).toInt()
                    "getDouble" -> (value(a!![0] as Int) as Number).toDouble()
                    "close" -> null
                    "isClosed" -> false
                    "hashCode" -> System.identityHashCode(rows)
                    "equals" -> false
                    "toString" -> "cursor of $sql"
                    else -> throw UnsupportedOperationException(m.name)
                }
            } as Cursor
        }

        /** Every row of [sql] as column name to value (numbers as [Number], text as [String], null as null). */
        fun rows(sql: String, vararg args: Any?): List<Map<String, Any?>> = query(sql, arrayOf(*args)).use { c ->
            buildList { while (c.moveToNext()) add(c.columnNames.indices.associate { i -> c.columnNames[i] to (if (c.isNull(i)) null else c.getString(i)) }) }
        }

        /** The tables with their columns (name, type, not null, key), foreign keys and indices, as SQLite tells them. */
        fun schema(): Map<String, List<Any>> = rows("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%'").associate { t ->
            val name = t.getValue("name") as String
            name to listOf(
                rows("PRAGMA table_info(`$name`)").map { listOf(it["name"], (it["type"] as String).uppercase(), it["notnull"], it["pk"]) }.sortedBy { it.toString() },
                rows("PRAGMA foreign_key_list(`$name`)").map { listOf(it["table"], it["from"], it["to"], it["on_update"], it["on_delete"]) }.sortedBy { it.toString() },
                rows("PRAGMA index_list(`$name`)").filter { !(it["name"] as String).startsWith("sqlite_autoindex") }
                    .map { listOf(it["name"], it["unique"]) + rows("PRAGMA index_info(`${it["name"]}`)").map { c -> c["name"] } }.sortedBy { it.toString() },
            )
        }

        override fun close() {
            runCatching { input.close() }
            process.waitFor()
        }

        companion object {
            /** A new one, or none (the test skipped) where python3 can't be run. */
            fun open(): Sqlite {
                val ok = runCatching { ProcessBuilder("python3", "-c", "import sqlite3").start().waitFor() == 0 }.getOrDefault(false)
                assumeTrue("python3 with sqlite3 isn't there", ok)
                return Sqlite()
            }
        }
    }

    /** A database of [flights] (with [extra] statements after them) as the app kept it at v6 ([early]: an earlier 0.1.8 build's v7). */
    private fun oldDatabase(db: Sqlite, early: Boolean) {
        for (s in roomStatements()) {
            when {
                s.startsWith("CREATE TABLE IF NOT EXISTS `flights`") -> db.exec(flightsV6)
                "`land_travels`" in s && !early -> {}
                else -> db.exec(s)
            }
        }
        if (early) db.exec("ALTER TABLE flights ADD COLUMN durationEstimated INTEGER NOT NULL DEFAULT 0")
    }

    /** A row of the old table: the columns given, the rest their defaults ("" / 0 / null, the clocks −1). */
    private fun insert(db: Sqlite, values: Map<String, Any?>) {
        val defaults = linkedMapOf<String, Any?>()
        for (m in Regex("`(\\w+)` (TEXT|INTEGER|REAL)( NOT NULL)?").findAll(flightsV6)) {
            val (name, type, notNull) = m.destructured
            defaults[name] = when {
                notNull.isEmpty() -> null
                name in setOf("depHour", "depMinute", "arrHour", "arrMinute") -> -1
                type == "TEXT" -> ""
                type == "REAL" -> 0.0
                else -> 0
            }
        }
        val row = defaults + values
        db.exec("INSERT INTO flights (${row.keys.joinToString(",") { "`$it`" }}) VALUES (${row.keys.joinToString(",") { "?" }})", row.values.toTypedArray())
    }

    private val km = 1113.195 // XAA to XCC, 10° of longitude on the equator
    private val airOnly = (km / 800 * 60).roundToInt()

    /** Every kept column set to something other than its default, for a flight the update keeps as it is. */
    private val full = mapOf(
        "id" to "full", "flightDate" to day("2024-03-03"), "flightNumber" to "XQ400", "airlineIata" to "XQ", "airlineIcao" to "XQL",
        "airlineName" to "Kestrel", "departureIata" to "XAA", "departureIcao" to "XXAA", "departureName" to "XAA Field", "departureCity" to "XAA City",
        "departureCountry" to "Nowhere", "arrivalIata" to "XBB", "arrivalIcao" to "XXBB", "arrivalName" to "XBB Field", "arrivalCity" to "XBB City",
        "arrivalCountry" to "Nowhere", "aircraftType" to "A359", "aircraftName" to "Airbus A350-900", "registration" to "XX-ABC", "seatNumber" to "32K",
        "cabinClass" to "Economy", "seatType" to "Window", "flightReason" to "Other", "notes" to "line one\nline \"two\", 航站楼",
        "depUtc" to utc("2024-03-03T09:00:00Z"), "arrUtc" to utc("2024-03-03T17:00:00Z"), "depUtcOffset" to 60, "arrUtcOffset" to -300,
        "durationMinutes" to 0, "distance" to 333.958, "confirmed" to 1, "actualDepUtc" to utc("2024-03-03T09:05:00Z"),
        "actualArrUtc" to utc("2024-03-03T17:10:00Z"), "takeoffUtc" to utc("2024-03-03T09:20:00Z"), "landingUtc" to utc("2024-03-03T17:00:00Z"),
        "depTerminal" to "T1", "depGate" to "Z25", "depRunway" to "25C", "arrTerminal" to "T2", "arrGate" to "7", "arrRunway" to "04L",
        "baggageBelt" to "12", "bookingReference" to "ABC123", "cancelled" to 1, "divertedTo" to "XCC", "operatingAirlineCode" to "ZV",
        "operatingAirlineName" to "Vega Lines", "operatingFlightNumber" to "ZV9001", "trackDistance" to 340.5, "scheduledEstimated" to 1,
        "grouped" to 1, "dataSource" to "e-mail", "aircraftId" to 1,
    )

    /** The flights of both tests: what the update converts, judges, keeps and takes out. */
    private fun flights(db: Sqlite, early: Boolean) {
        db.exec("INSERT INTO aircraft (id, registration, model, typeCode, serialNumber, built, modeS, airline, airlineCode, operator, operatorCode, country, photo, photoCredit, seats) VALUES (1, 'XX-ABC', 'A350', '', '', '', '', '', '', '', '', '', '', '', '')")
        db.exec("INSERT INTO aircraft (id, registration, model, typeCode, serialNumber, built, modeS, airline, airlineCode, operator, operatorCode, country, photo, photoCredit, seats) VALUES (2, 'XX-GON', '', '', '', '', '', '', '', '', '', '', '', '', '')")
        val mark = if (early) mapOf("durationEstimated" to 0) else emptyMap()
        insert(db, full + mark)
        // Local times kept while the zones were unknown (and their duration read in one zone): converted, measured.
        insert(db, mapOf("id" to "conv", "flightDate" to day("2025-07-01"), "departureIata" to "XAA", "arrivalIata" to "XBB",
            "depHour" to 10, "depMinute" to 0, "arrHour" to 12, "arrMinute" to 30, "arrLocalDate" to day("2025-07-01"),
            "actualDepLocal" to wall("2025-07-01", 10, 20), "durationMinutes" to 150) + mark)
        // An airport the app doesn't know: taken out, with its payment, track and aircraft.
        insert(db, mapOf("id" to "gone", "flightDate" to day("2025-07-02"), "departureIata" to "XAA", "arrivalIata" to "ZZZ",
            "depHour" to 9, "depMinute" to 15, "registration" to "XX-GON", "aircraftId" to 2) + mark)
        db.exec("INSERT INTO prices (flightId, seq, amount, currency, method, adjustment, payee, item, date) VALUES ('gone', 1, 120.5, 'EUR', NULL, 0.0, NULL, 'Ticket', NULL)")
        db.exec("INSERT INTO prices (flightId, seq, amount, currency, method, adjustment, payee, item, date) VALUES ('full', 1, 99.0, 'PLN', NULL, 0.0, NULL, 'Ticket', NULL)")
        db.exec("INSERT INTO tracks (flightId, name, points) VALUES ('gone', 'gone.gpx', '0.000000,10.000000;0.000000,11.000000')")
        // Diverted to an airport the app doesn't know: taken out too.
        insert(db, mapOf("id" to "diverted", "flightDate" to day("2025-07-03"), "departureIata" to "XAA", "arrivalIata" to "XBB", "divertedTo" to "QQQ") + mark)
        // Durations without times: the time in the air alone (before 0.1.7), with the taxiing (0.1.7), and one given.
        val untimed = mapOf("flightDate" to day("2025-07-04"), "departureIata" to "XAA", "arrivalIata" to "XCC", "distance" to km)
        // Grouped to the diverted flight before it, taken out: it starts a trip of its own.
        insert(db, untimed + mapOf("id" to "air", "durationMinutes" to airOnly, "grouped" to 1) + mark)
        insert(db, untimed + mapOf("id" to "taxied", "durationMinutes" to FlightTimes.estimatedMinutes(km, "XAA", "XCC", ref.taxiTimes)) + mark)
        insert(db, untimed + mapOf("id" to "given", "durationMinutes" to airOnly + 1) + mark)
        // An earlier 0.1.8 build's flag: its estimate, whatever the value.
        if (early) insert(db, untimed + mapOf("id" to "flagged", "durationMinutes" to 61, "durationEstimated" to 1))
    }

    /** [flights] in an old database ([early]: an earlier 0.1.8 build's) updated; [keep] is what the update calls before it deletes any. */
    private fun upgraded(early: Boolean, marksHold: Boolean = true, keep: (Sqlite, UtcUpgrade.Removed) -> Unit = { _, _ -> }): Pair<Sqlite, UtcUpgrade.Removed> {
        val db = Sqlite.open()
        oldDatabase(db, early)
        flights(db, early)
        // As the migration runs: land travels (for v6), then the update, within one transaction.
        db.exec("CREATE TABLE IF NOT EXISTS `land_travels` (`id` TEXT NOT NULL, `travelDate` INTEGER NOT NULL, `departureIata` TEXT NOT NULL, `departureIcao` TEXT NOT NULL, `departureUtc` INTEGER NOT NULL, `arrivalIata` TEXT NOT NULL, `arrivalIcao` TEXT NOT NULL, `arrivalUtc` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        assertTrue(UtcUpgrade.needed(db))
        var saved: UtcUpgrade.Removed? = null
        val removed = UtcUpgrade.run(db, ref, marksHold) { r ->
            // Before anything is deleted, the flights taken out are all still there.
            assertEquals(r.flights.size, db.rows("SELECT id FROM flights WHERE id IN ('gone', 'diverted')").size)
            saved = r
            keep(db, r)
        }
        assertEquals(saved?.flights, removed.flights)
        return db to removed
    }

    @Test
    fun theMigration_convertsJudgesAndTakesOut_andBuildsTheTableAsRoomDoes() {
        val (db, removed) = upgraded(early = false)
        db.use {
            // The schema of a new database, every index and foreign key.
            val fresh = Sqlite.open().use { f -> roomStatements().forEach { s -> f.exec(s) }; f.schema() }
            assertEquals(fresh, db.schema())
            assertFalse(UtcUpgrade.needed(db))
            val rows = db.rows("SELECT * FROM flights ORDER BY id").associateBy { it.getValue("id") }
            assertEquals(setOf("air", "conv", "full", "given", "taxied"), rows.keys)
            // Every other column's data kept, exactly.
            val kept = rows.getValue("full")
            for ((column, value) in full) assertEquals(column, value?.toString(), kept[column])
            // Converted with the airports' zones, offsets worked out; measured, so the duration read in one zone goes.
            val conv = rows.getValue("conv")
            assertEquals(utc("2025-07-01T08:00:00Z").toString(), conv["depUtc"])
            assertEquals(utc("2025-07-01T16:30:00Z").toString(), conv["arrUtc"])
            assertEquals(utc("2025-07-01T08:20:00Z").toString(), conv["actualDepUtc"])
            assertEquals(listOf("120", "-240", "0"), listOf(conv["depUtcOffset"], conv["arrUtcOffset"], conv["durationMinutes"]))
            // The older versions' estimates go; a duration given stays.
            assertEquals(listOf("0", "0", (airOnly + 1).toString()), listOf("air", "taxied", "given").map { rows.getValue(it)["durationMinutes"] })
            // The trip of a flight taken out isn't joined onto the one before it.
            assertEquals("0", rows.getValue("air")["grouped"])
            // Taken out: their payments, tracks and the aircraft left with nothing go too; the others stay.
            assertEquals(listOf("full"), db.rows("SELECT flightId FROM prices").map { it["flightId"] })
            assertEquals(emptyList<Any>(), db.rows("SELECT flightId FROM tracks"))
            assertEquals(listOf("1"), db.rows("SELECT id FROM aircraft").map { it["id"] })
            // What it took out, as it was: the local times, the payment, the track, the airports' codes.
            assertEquals(listOf("gone", "diverted"), removed.flights.map { it.id })
            assertEquals(LocalTimes(depHour = 9, depMinute = 15), removed.times["gone"])
            assertEquals(listOf(Payment(120.5, "EUR")), removed.flights.first().payments)
            assertEquals(listOf("gone"), removed.tracks.map { it.flightId })
            assertEquals(listOf("ZZZ", "QQQ"), removed.codes)
        }
    }

    @Test
    fun anEarlier018BuildsDatabase_isUpdatedTheSameWay_itsFlagsHeld() {
        val (db, _) = upgraded(early = true)
        db.use {
            val fresh = Sqlite.open().use { f -> roomStatements().forEach { s -> f.exec(s) }; f.schema() }
            assertEquals(fresh, db.schema())
            val rows = db.rows("SELECT id, durationMinutes FROM flights").associate { it["id"] to it["durationMinutes"] }
            // Flagged as its estimate: none kept. Flagged as given: kept, even at an older estimate's value.
            assertEquals("0", rows["flagged"])
            assertEquals(airOnly.toString(), rows["air"])
            assertEquals((airOnly + 1).toString(), rows["given"])
        }
        // Its judging left undone (the flags not set yet): every duration judged by value.
        val (db2, _) = upgraded(early = true, marksHold = false)
        db2.use {
            val rows = db2.rows("SELECT id, durationMinutes FROM flights").associate { it["id"] to it["durationMinutes"] }
            assertEquals(listOf("0", "0", (airOnly + 1).toString()), listOf("air", "taxied", "given").map { rows[it] })
        }
    }

    @Test
    fun theFlightsTakenOut_areKeptInABackup_thatRestoresThemOnceTheirAirportsAreKnown() {
        val zip = File(scratch, "removed/arctern-removed-flights.zip")
        val tracks = File(scratch, "tracks").apply { mkdirs() }
        // As the update keeps them: before they are deleted.
        upgraded(early = false) { db, removed -> UtcUpgrade.writeBackup(tracks, "0.1.8", db, removed, zip) }.first.close()
        assertTrue(zip.isFile)
        assertFalse(File(zip.path + ".part").exists())
        // With today's airports: skipped again, and listed.
        Backup.open(zip, ref = ref).use { a ->
            assertEquals(emptyList<Flight>(), a.flights)
            assertEquals(Incoming.Skipped(2, listOf("ZZZ", "QQQ")), a.skipped)
        }
        // Once ZZZ and QQQ are known: back, the local time converted, with its payment and its track (a GPX of its positions).
        val known = ReferenceData(
            (listOf(xaa, xbb, xcc) + equator("ZZZ", 11.0, "Europe/Paris") + equator("QQQ", 12.0, "Europe/Paris")).associateBy { it.iata },
            emptyMap(), emptyMap(),
        )
        Backup.open(zip, ref = known).use { a ->
            val gone = a.flights.first { it.id == "gone" }
            assertEquals(utc("2025-07-02T07:15:00Z"), gone.depUtc)
            assertEquals(listOf(Payment(120.5, "EUR")), gone.payments)
            val track = a.tracks.single()
            assertEquals("gone", track.flightId)
            assertEquals(2, Tracks.parse(runBlocking { track.text() }).size)
            assertEquals(listOf("diverted", "gone"), a.flights.map { it.id }.sorted())
        }
    }

    @Test
    fun theMessage_saysHowManyWentAndWhereTheyAre() {
        val file = File(scratch, "x.zip")
        assertEquals(
            "2 flights name airports that aren't in the list of airports (ZZZ, QQQ), so they were taken out of the logbook. " +
                "A backup of them, with their tracks and payments, was made first: share it or save it to keep them.",
            removedText(RemovedFlights(2, "ZZZ, QQQ", file)),
        )
        assertTrue(removedText(RemovedFlights(1, "", file)).startsWith("1 flight names an airport that isn't in the list of airports, so it was"))
        assertNotNull(UtcUpgrade.REMOVED_DIR)
    }
}
