package pl.u8cat.arctern

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import pl.u8cat.arctern.data.Airline
import pl.u8cat.arctern.data.Airport
import pl.u8cat.arctern.data.Dated
import pl.u8cat.arctern.data.EditHistory
import pl.u8cat.arctern.data.FlatJsonArray
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightRepository
import pl.u8cat.arctern.data.Payment
import pl.u8cat.arctern.data.PaymentBook
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.data.TrackFiles
import pl.u8cat.arctern.util.Backup
import pl.u8cat.arctern.util.Csv
import pl.u8cat.arctern.util.FlightFields
import pl.u8cat.arctern.util.FlightMerge
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.StringReader
import java.nio.file.Files
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.zip.ZipInputStream
import kotlin.math.abs
import kotlin.random.Random

/**
 * The data layer's speed-ups of 0.1.8 give the same results as the code they replace: each compared with that code (kept
 * here as it was) on random logbooks or the bundled data.
 */
class PerfData018Test {

    private val day = 86_400_000L

    // The edit history reads only the flights a change writes.

    /** What a step found before: every flight read before and after the change, those that differ, in that order. */
    private fun oldChanged(before: List<Flight>, after: List<Flight>): List<String> {
        val b = before.associateBy { it.id }
        val a = after.associateBy { it.id }
        return (b.keys + a.keys).filter { b[it] != a[it] }
    }

    @Test
    fun aStep_keepsTheFlightsAReadOfTheWholeLogbookWouldHaveFound() {
        repeat(400) { seed ->
            val r = Random(seed)
            // Even seeds: every flight on a date of its own, so the order is the whole logbook's exactly; odd: shared dates.
            val distinct = seed % 2 == 0
            var nextDate = 0L
            fun date() = if (distinct) 19_000 * day + day * nextDate++ else 19_000 * day + day * r.nextInt(4)
            fun flight(id: String) = Flight(id = id, flightDate = date(), flightNumber = "XQ${r.nextInt(100)}", departureIata = "AAA", arrivalIata = "BBB")
            val logbook = LinkedHashMap<String, Flight>()
            repeat(r.nextInt(0, 30)) { i -> logbook["f$i"] = flight("f$i") }
            // As the database lists them: by flight date, newest first.
            val before = logbook.values.sortedByDescending { it.flightDate }
            // The journal FlightRepository keeps: each flight as it was just before its first write.
            val journal = LinkedHashMap<String, Flight?>()
            fun write(id: String, f: Flight?) {
                if (id !in journal) journal[id] = logbook[id]
                if (f == null) logbook.remove(id) else logbook[id] = f
            }
            var added = 0
            repeat(r.nextInt(0, 12)) {
                val ids = logbook.keys.toList()
                when (r.nextInt(6)) {
                    0 -> ids.randomOrNull(r)?.let { write(it, logbook.getValue(it).copy(notes = "edited ${r.nextInt()}")) }
                    1 -> ids.randomOrNull(r)?.let { write(it, logbook.getValue(it)) } // saved as it was
                    2 -> ids.randomOrNull(r)?.let { write(it, null) } // deleted
                    3 -> "n${added++}".let { write(it, flight(it)) } // added
                    4 -> ids.randomOrNull(r)?.let { write(it, logbook.getValue(it).copy(flightDate = date())) } // moved to another date
                    else -> write("gone${r.nextInt(3)}", null) // an update of a flight not there
                }
            }
            val after = logbook.values.sortedByDescending { it.flightDate }
            val old = oldChanged(before, after)
            val new = EditHistory.changedFlights(journal, logbook)
            assertEquals("seed $seed", old.toSet(), new.toSet())
            if (distinct) assertEquals("seed $seed", old, new)
            // The snapshots: the same flights before and after.
            val b = before.associateBy { it.id }
            for (id in new) assertEquals("seed $seed", b[id], journal[id])
        }
    }

    @Test
    fun aKeptTrackFile_isCopied_andAnOlderCacheFileWithItsText_stillLoads() {
        val dir = Files.createTempDirectory(java.io.File("build").apply { mkdirs() }.toPath(), "edit-history").toFile()
        try {
            // A cache file holding the track's text itself, as they were written before the copies.
            val old = """{"version":1,"done":[{"at":5,"label":"Removed the track of XQ1","before":[{"id":"x","flight":null,""" +
                """"track":{"kind":"kept","name":"XQ1.gpx","points":"1.000000,2.000000;3.000000,4.000000","original":"<gpx>old</gpx>","preview":null}}],""" +
                """"after":[{"id":"x","flight":null,"track":{"kind":"none"}}]}],"undone":[]}"""
            val (done, undone) = EditHistory.decode(old, dir)
            assertTrue(undone.isEmpty())
            val kept = done.single().first.before.single().track as EditHistory.Track.Kept
            assertEquals("XQ1.gpx", kept.track.name)
            assertEquals(dir, kept.original!!.parentFile)
            assertEquals("<gpx>old</gpx>", kept.original!!.readText())
            assertEquals(EditHistory.Track.None, done.single().first.after.single().track)
            // Written again, the file names the copy instead of holding the text; read back, the same copy.
            val again = EditHistory.encode(done, emptyList())
            assertFalse(again.contains("<gpx>old</gpx>"))
            val (back, _) = EditHistory.decode(again, dir)
            assertEquals(kept.original, (back.single().first.before.single().track as EditHistory.Track.Kept).original)
            // A copy gone (the cache cleared), or a name that is a path: no original.
            kept.original!!.delete()
            assertNull((EditHistory.decode(again, dir).first.single().first.before.single().track as EditHistory.Track.Kept).original)
            val path = again.replace(kept.original!!.name, "../" + kept.original!!.name)
            assertNull((EditHistory.decode(path, dir).first.single().first.before.single().track as EditHistory.Track.Kept).original)
        } finally {
            dir.listFiles()?.forEach { it.delete() }
            dir.delete()
        }
    }

    @Test
    fun twoTrackCopies_areTheSame_onlyWithTheSameBytes() {
        val dir = Files.createTempDirectory(java.io.File("build").apply { mkdirs() }.toPath(), "edit-history").toFile()
        try {
            val big = "x".repeat(200_000)
            val a = File(dir, "a").apply { writeText(big) }
            val b = File(dir, "b").apply { writeText(big) }
            val c = File(dir, "c").apply { writeText(big.dropLast(1) + "y") }
            val d = File(dir, "d").apply { writeText(big + "x") }
            assertTrue(EditHistory.sameContent(a, b))
            assertFalse(EditHistory.sameContent(a, c))
            assertFalse(EditHistory.sameContent(a, d))
            assertFalse(EditHistory.sameContent(a, null))
            assertTrue(EditHistory.sameContent(null, null))
        } finally {
            dir.listFiles()?.forEach { it.delete() }
            dir.delete()
        }
    }

    // Long tracks are read in parts.

    @Test
    fun aTracksPoints_readInParts_areTheWholeText() {
        val text = (0 until 2_345).joinToString("") { ('a' + it % 26).toString() }
        // SQLite's substr: 1-based, cut at the end.
        fun substr(start: Int, count: Int) = text.substring(minOf(start - 1, text.length), minOf(start - 1 + count, text.length))
        for (part in listOf(1, 7, 1_000, 2_344, 2_345, 5_000)) {
            assertEquals(text, FlightRepository.readInParts(text.length, part) { s, c -> substr(s, c) })
        }
        assertEquals("", FlightRepository.readInParts(0, 10) { _, _ -> "" })
    }

    @Test
    fun trackFileNames_areTheHashAsBefore() {
        for (id in listOf("", "f-1", "0d7c5e8e-1b2a-4c3d-9e8f-7a6b5c4d3e2f", "ünïcødé ✈", "a/b\\c")) {
            val old = MessageDigest.getInstance("SHA-256").digest(id.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
            assertEquals(old, TrackFiles.fileName(id))
        }
    }

    // Matching an import looks only at the entries of its date.

    /** [FlightMerge.plan] as it was, comparing each imported flight with every entry. */
    private fun oldPlan(existing: List<Flight>, imported: List<Flight>): FlightMerge.Plan {
        val taken = mutableSetOf<String>()
        val merged = mutableListOf<Flight>()
        val conflicts = mutableListOf<FlightMerge.Conflict>()
        val added = mutableListOf<Flight>()
        val matched = mutableMapOf<String, String>()
        for (given in imported) {
            val old = existing.filter { it.id !in taken && FlightMerge.matches(it, given) }
                .minByOrNull { abs((it.depUtc ?: 0L) - (given.depUtc ?: 0L)) }
            when {
                old == null -> added += given
                FlightFields.conflicting(old, given).isEmpty() -> merged += FlightMerge.keepExisting(old, given).also { taken += old.id }
                else -> conflicts += FlightMerge.Conflict(old, given).also { taken += old.id }
            }
            if (old != null) matched[given.id] = old.id
        }
        return FlightMerge.Plan(merged, conflicts, added, matched)
    }

    private fun randomFlight(r: Random, id: String): Flight {
        val date = (19_000 + r.nextInt(5)) * day
        val airports = listOf("AAA", "BBB", "CCC")
        // Times on the half hour, so that equally close entries happen.
        val dep = if (r.nextInt(4) == 0) null else date + r.nextInt(48) * 30 * 60_000L
        return Flight(
            id = id, flightDate = date, departureIata = airports[r.nextInt(3)], arrivalIata = airports[r.nextInt(3)],
            depUtc = dep, arrUtc = dep?.let { it + (1 + r.nextInt(8)) * 30 * 60_000L },
            seatNumber = listOf("", "12A", "14C")[r.nextInt(3)], flightNumber = listOf("", "XQ1", "XQ2")[r.nextInt(3)],
        )
    }

    @Test
    fun matchingByDate_givesTheSamePlan() {
        repeat(60) { seed ->
            val r = Random(seed)
            val existing = List(r.nextInt(0, 150)) { randomFlight(r, "e$it") }
            // Some of them again, as a logbook's own export brings them, and others.
            val imported = List(r.nextInt(0, 100)) { i ->
                if (existing.isNotEmpty() && r.nextBoolean()) existing.random(r).copy(id = "i$i", seatNumber = listOf("", "12A", "30F")[r.nextInt(3)])
                else randomFlight(r, "i$i")
            }
            assertEquals("seed $seed", oldPlan(existing, imported), FlightMerge.plan(existing, imported, ref = null))
            val prepare: (Flight) -> Flight = { it.copy(notes = "prepared") }
            val old = oldPlan(existing, imported).let { p ->
                val before = existing.associateBy { it.id }
                val (filled, same) = p.merged.partition { it != before[it.id] }
                p.copy(merged = filled.map(prepare), unchanged = same)
            }
            assertEquals("seed $seed", old, FlightMerge.planAdd(existing, imported, null, prepare))
        }
    }

    // The reference data read as it streams in.

    private fun asset(name: String) = listOf("src/main/assets/$name", "app/src/main/assets/$name").map(::File).first { it.exists() }

    private fun JSONObject.text(key: String): String = if (isNull(key)) "" else optString(key, "")

    private fun JSONObject.dateMillis(key: String): Long? =
        text(key).takeIf { it.isNotEmpty() && it != "null" }?.let { LocalDate.parse(it).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() }

    private fun <T : Dated> index(item: T, codes: List<String>, current: HashMap<String, T>, history: HashMap<String, MutableList<T>>) {
        for (code in codes.filter { it.isNotEmpty() }) {
            val key = code.uppercase(java.util.Locale.ROOT)
            if (item.validTo != null) history.getOrPut(key) { mutableListOf() } += item else current[key] = item
        }
    }

    private fun <T : Dated> HashMap<String, MutableList<T>>.sortedByStart() =
        mapValues { (_, list) -> list.sortedByDescending { it.validFrom ?: Long.MIN_VALUE } }

    /** airports.json read as it was: the whole text, as a tree of JSON objects. */
    private fun oldAirports(json: String): Pair<Map<String, Airport>, Map<String, List<Airport>>> {
        val map = HashMap<String, Airport>()
        val history = HashMap<String, MutableList<Airport>>()
        val arr = JSONArray(json)
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val iata = o.text("iata")
            val icao = o.text("icao")
            if (iata.isEmpty() && icao.isEmpty()) continue
            val a = Airport(
                iata = iata, icao = icao, name = o.text("name"), city = o.text("city"), country = o.text("country"),
                lat = o.optDouble("latitude", 0.0), lon = o.optDouble("longitude", 0.0), tz = o.text("tzDatabase"),
                tzOffset = if (o.isNull("timezone")) null else o.optDouble("timezone").takeIf { !it.isNaN() },
                validFrom = o.dateMillis("validFrom"), validTo = o.dateMillis("validTo"),
            )
            index(a, listOf(iata, icao), map, history)
        }
        return map to history.sortedByStart()
    }

    private fun oldAirlines(json: String): Pair<Map<String, Airline>, Map<String, List<Airline>>> {
        val map = HashMap<String, Airline>()
        val history = HashMap<String, MutableList<Airline>>()
        val arr = JSONArray(json)
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val iata = o.text("iata")
            val icao = o.text("icao")
            if (iata.isEmpty() && icao.isEmpty()) continue
            val a = Airline(iata = iata, icao = icao, name = o.text("name"), validFrom = o.dateMillis("validFrom"), validTo = o.dateMillis("validTo"))
            index(a, listOf(iata, icao), map, history)
        }
        return map to history.sortedByStart()
    }

    @Test
    fun theBundledAirportsAndAirlines_readAsTheyStreamIn_areTheSame() {
        val airports = asset("airports.json")
        val (oldMap, oldHistory) = oldAirports(airports.readText())
        val (newMap, newHistory) = airports.bufferedReader().use { ReferenceData.parseAirportsWithHistory(it) }
        assertTrue(oldMap.size > 5_000)
        assertEquals(oldMap, newMap)
        assertEquals(oldHistory, newHistory)
        assertEquals(oldMap, ReferenceData.parseAirportsWithHistory(airports.readText()).first)
        val airlines = asset("airlines.json")
        val (oldAirlines, oldAirlineHistory) = oldAirlines(airlines.readText())
        val (newAirlines, newAirlineHistory) = airlines.bufferedReader().use { ReferenceData.parseAirlines(it) }
        assertEquals(oldAirlines, newAirlines)
        assertEquals(oldAirlineHistory, newAirlineHistory)
    }

    @Test
    fun anAirlineByName_isTheOneASearchThroughThemAllFinds() {
        val (airlines, history) = ReferenceData.parseAirlines(asset("airlines.json").readText())
        val ref = ReferenceData(emptyMap(), airlines, emptyMap(), emptyMap(), history)
        val names = airlines.values.map { it.name }.distinct().filterIndexed { i, _ -> i % 4 == 0 }
        val asked = names + names.map { it.uppercase() } + names.map { it.lowercase() } +
            listOf("", " ", "No Such Airline", "İstanbul", "istanbul", "ISTANBUL", "ß", "SS")
        for (n in asked) {
            val old = n.takeIf { it.isNotEmpty() }?.let { airlines.values.firstOrNull { a -> a.name.equals(it, ignoreCase = true) } }
            assertSame(n, old, ref.airlineByName(n))
        }
        assertNull(ref.airlineByName(null))
        // Two airlines of one name (case aside): the first in the map's order, as before.
        val twins = linkedMapOf("AA" to Airline("AA", "", "Twin Air"), "BB" to Airline("BB", "", "TWIN AIR"))
        assertSame(twins.getValue("AA"), ReferenceData(emptyMap(), twins, emptyMap()).airlineByName("twin air"))
    }

    @Test
    fun theStreamedJson_readsTextsNumbersAndNulls_asOrgJsonDoes() {
        val json = """ [ {"a": "x\"y\\z\/é\n\t", "b": -1.5e3, "c": null, "d": true, "e": {"x": [1, "]}"]}, "f": [], "g": 12},
            |{} , {"a":"last"}]""".trimMargin()
        val rows = mutableListOf<Map<String, Any?>>()
        FlatJsonArray(StringReader(json)).forEachObject { rows += HashMap(it) }
        val tree = JSONArray(json)
        assertEquals(3, rows.size)
        assertEquals(tree.getJSONObject(0).getString("a"), rows[0]["a"])
        assertEquals(tree.getJSONObject(0).getDouble("b"), (rows[0]["b"] as FlatJsonArray.NumberLiteral).literal.toDouble(), 0.0)
        assertTrue(rows[0].containsKey("c") && rows[0]["c"] == null)
        assertEquals(true, rows[0]["d"])
        assertSame(FlatJsonArray.NESTED, rows[0]["e"])
        assertSame(FlatJsonArray.NESTED, rows[0]["f"])
        assertEquals("12", (rows[0]["g"] as FlatJsonArray.NumberLiteral).literal)
        assertTrue(rows[1].isEmpty())
        assertEquals("last", rows[2]["a"])
        var none = 0
        FlatJsonArray(StringReader(" [ ] ")).forEachObject { none++ }
        assertEquals(0, none)
        for (bad in listOf("{}", "[{\"a\": 1", "[{\"a\" 1}]", "[{\"a\": \"x}]", "[{\"a\": tru}]")) {
            try {
                FlatJsonArray(StringReader(bad)).forEachObject { }
                fail("read: $bad")
            } catch (e: JSONException) {
                // not such an array
            }
        }
    }

    // A backup's CSV part, written row by row.

    @Test
    fun theBackupsCsvPart_isTheCsvExport() = runBlocking {
        val flights = listOf(
            Flight(id = "a", flightDate = 19_500 * day, flightNumber = "XQ1", departureIata = "LHR", arrivalIata = "CDG",
                notes = "one, \"two\"\nthree", payments = listOf(Payment(12.5, "EUR")), depUtc = 19_500 * day + 3_600_000L),
            Flight(id = "b", flightDate = 0L),
        )
        val out = ByteArrayOutputStream()
        Backup.write(out, flights, emptyList(), "test")
        val csv = ZipInputStream(ByteArrayInputStream(out.toByteArray())).use { zip ->
            generateSequence { zip.nextEntry }.first { it.name == Backup.CSV }
            zip.readBytes().toString(Charsets.UTF_8)
        }
        assertEquals(Csv.serialize(flights, PaymentBook()), csv)
        assertEquals(Csv.serialize(flights, PaymentBook()), StringBuilder().also { Csv.serializeTo(it, flights, PaymentBook()) }.toString())
    }
}
