package pl.u8cat.arctern

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import pl.u8cat.arctern.data.Airport
import pl.u8cat.arctern.data.AppDatabase
import pl.u8cat.arctern.data.EditHistory
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.LandTravel
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.ui.screens.ListRow
import pl.u8cat.arctern.ui.screens.MonthSection
import pl.u8cat.arctern.ui.screens.ScrubMap
import pl.u8cat.arctern.ui.screens.monthSections
import pl.u8cat.arctern.util.Backup
import pl.u8cat.arctern.util.ClockStyle
import pl.u8cat.arctern.util.Connections
import pl.u8cat.arctern.util.ImportCheck
import pl.u8cat.arctern.util.LandTravels
import pl.u8cat.arctern.util.Units
import java.io.File
import java.lang.reflect.Modifier
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Land travels (0.1.8): their backup, the form's times and checks, Add's "already there", and My Flights' rows. */
class LandTravel018Test {

    /** Scratch files go in the build folder (the system temp folder may not be writable). */
    private val scratch = File("build/tmp/land-travel-test").apply { mkdirs() }

    private val paris = Airport("CDG", "LFPG", "Charles de Gaulle", "Paris", "France", 49.0097, 2.5479, tz = "Europe/Paris")
    private val london = Airport("LHR", "EGLL", "Heathrow", "London", "United Kingdom", 51.47, -0.4543, tz = "Europe/London")
    private val tokyo = Airport("HND", "RJTT", "Haneda", "Tokyo", "Japan", 35.5494, 139.7798, tz = "Asia/Tokyo")
    /** An airport the data knows without its time zone. */
    private val zoneless = Airport("XZQ", "", "Example Field", "Exampleton", "Nowhere", 10.0, 10.0)
    private val ref = ReferenceData(
        listOf(paris, london, tokyo, zoneless).flatMap { a -> listOf(a.iata to a, a.icao to a).filter { it.first.isNotEmpty() } }.toMap(),
        emptyMap(), emptyMap(),
    )

    private fun date(iso: String): Long = LocalDate.parse(iso).toEpochDay() * 86_400_000L
    private fun at(iso: String): Long = Instant.parse(iso).toEpochMilli()

    private val train = LandTravel(
        id = "land-1", travelDate = date("2025-03-14"), departureIata = "LHR", departureIcao = "EGLL", departureUtc = at("2025-03-14T09:01:00Z"),
        arrivalIata = "CDG", arrivalIcao = "LFPG", arrivalUtc = at("2025-03-14T12:47:00Z"),
    )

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

    // The database.

    @Test
    fun theMigration_createsTheTableAsRoomDoes() {
        // Room's own statement for the entity, from the code it generates (there after a build's KSP step).
        val impl = File("build/generated/ksp/debug/kotlin/pl/u8cat/arctern/data/AppDatabase_Impl.kt")
        assumeTrue("Room's generated code isn't there", impl.exists())
        val text = impl.readText()
        assertTrue("Room makes land_travels otherwise", text.contains("connection.execSQL(\"${AppDatabase.CREATE_LAND_TRAVELS}\")"))
        assertTrue("the database isn't version 7", text.contains("RoomOpenDelegate(7,"))
        // The same migration adds flights' durationEstimated, as Room declares it (DurationFlag018Test has the details).
        assertTrue("Room declares durationEstimated otherwise", text.contains("`durationEstimated` INTEGER NOT NULL"))
        assertTrue(AppDatabase.ADD_DURATION_ESTIMATED.startsWith("ALTER TABLE flights ADD COLUMN durationEstimated INTEGER NOT NULL "))
    }

    @Test
    fun theMigration_namesEveryColumnOfTheEntity() {
        val fields = LandTravel::class.java.declaredFields.filter { !Modifier.isStatic(it.modifiers) }.map { it.name }.toSet()
        val columns = Regex("`(\\w+)` (TEXT|INTEGER)").findAll(AppDatabase.CREATE_LAND_TRAVELS).map { it.groupValues[1] }.toSet()
        assertEquals(fields, columns)
    }

    // The backup.

    @Test
    fun everyLandTravelField_isInTheBackup() {
        val fields = LandTravel::class.java.declaredFields.filter { !Modifier.isStatic(it.modifiers) }.map { it.name }.toSet()
        assertEquals(fields, Backup.landTravelToJson(train).keys().asSequence().toSet())
        assertEquals(train, Backup.landTravelFromJson(Backup.landTravelToJson(train)))
    }

    @Test
    fun aBackup_keepsLandTravelsExactly() {
        runBlocking {
            val bus = LandTravel("land-2", date("2025-06-01"), "HND", "RJTT", at("2025-05-31T22:00:00Z"), "XZQ", "", at("2025-06-01T03:30:00Z"))
            val file = File.createTempFile("backup", ".zip", scratch)
            try {
                file.outputStream().use { out ->
                    Backup.write(out, listOf(Flight(id = "f-1", flightDate = date("2025-03-13"))), emptyList(), "0.1.8", landTravels = listOf(train, bus))
                }
                Backup.open(file).use { archive ->
                    assertEquals(listOf(train, bus), archive.landTravels)
                    assertEquals(1, archive.flights.size) // not flights
                }
            } finally {
                file.delete()
            }
        }
    }

    @Test
    fun anOlderBackup_hasNoLandTravels_andMissingValuesGetDefaults() {
        fun zip(manifest: String): File = File.createTempFile("old", ".zip", scratch).also { f ->
            ZipOutputStream(f.outputStream()).use { z ->
                z.putNextEntry(ZipEntry(Backup.MANIFEST)); z.write(manifest.toByteArray()); z.closeEntry()
            }
        }
        val old = zip("""{"format":"arctern-backup","version":1,"flights":[{"id":"f-1","flightDate":0}]}""")
        val sparse = zip(
            """{"format":"arctern-backup","version":1,"flights":[],"landTravels":[""" +
                """{"id":"l-1","departureUtc":${at("2025-03-14T23:30:00Z")},"arrivalUtc":${at("2025-03-15T01:00:00Z")},"departureIata":null}]}""",
        )
        try {
            Backup.open(old).use { assertEquals(emptyList<LandTravel>(), it.landTravels) }
            Backup.open(sparse).use {
                val t = it.landTravels.single()
                assertEquals(date("2025-03-14"), t.travelDate) // the departure's UTC date
                assertEquals("", t.departureIata)
                assertEquals("", t.arrivalIcao)
            }
        } finally {
            old.delete()
            sparse.delete()
        }
    }

    @Test
    fun add_takesOnlyThoseNotAlreadyThere() {
        val mine = listOf(train)
        // The same journey under another id (a backup made elsewhere), codes written otherwise: already there.
        val same = train.copy(id = "other", departureIata = " lhr", arrivalIata = "cdg ")
        val later = train.copy(id = "land-9", departureUtc = train.departureUtc + 3_600_000L, arrivalUtc = train.arrivalUtc + 3_600_000L)
        // Another journey under an id in use: it gets a new one.
        val clash = train.copy(arrivalIata = "HND", arrivalIcao = "RJTT")
        var n = 0
        val added = LandTravels.toAdd(mine, listOf(same, later, later.copy(id = "land-10"), clash)) { "new-${++n}" }
        assertEquals(listOf(later, clash.copy(id = "new-1")), added)
        assertEquals(emptyList<LandTravel>(), LandTravels.toAdd(mine + added, listOf(same, later, clash)))
    }

    @Test
    fun theRestoreMessages_countLandTravels() {
        val report = ImportCheck.Report(3, 0, 0, emptyList(), 0, landTravels = 2)
        assertEquals("Restored 3 flights. Restored 2 land travels.", ImportCheck.summary(report, replace = true, backup = true))
        assertTrue(ImportCheck.summary(report, replace = false, backup = true).endsWith(" Added 2 land travels."))
        assertEquals("3 flights, 1 track and 1 land travel", ImportCheck.contents(3, 1, 0, settings = false, iconAirlines = 0, landTravels = 1))
    }

    // The edit history.

    @Test
    fun theHistoryCache_keepsLandTravels_andReadsStepsWithoutThem() {
        val change = EditHistory.Change(
            "Deleted LHR → CDG by land", emptyList(), emptyList(),
            landBefore = listOf(EditHistory.LandSnapshot(train.id, train)), landAfter = listOf(EditHistory.LandSnapshot(train.id, null)),
        )
        val plain = EditHistory.Change("Edited XQ123", emptyList(), emptyList())
        val text = EditHistory.encode(listOf(change to 1L, plain to 2L), emptyList())
        val (done, _) = EditHistory.decode(text)
        assertEquals(listOf(train), done[0].first.landBefore.map { it.travel })
        assertEquals(listOf<LandTravel?>(null), done[0].first.landAfter.map { it.travel })
        assertTrue(done[1].first.landBefore.isEmpty() && done[1].first.landAfter.isEmpty())
        // A step that changed no land travel is written as before they were.
        assertFalse(JSONObject(text).getJSONArray("done").getJSONObject(1).has("landBefore"))
    }

    // The form's times and checks.

    @Test
    fun timesAreLocalAtTheirAirport_orUtc() {
        val parisZone = LandTravels.zone(paris, utc = false)
        assertEquals(ZoneId.of("Europe/Paris"), parisZone)
        // 09:00 in Paris on 14 March 2025 (UTC+1).
        assertEquals(at("2025-03-14T08:00:00Z"), LandTravels.instant(date("2025-03-14"), 9 * 60, parisZone))
        // In UTC mode, the time is UTC's; an airport without a known zone is in UTC too.
        assertEquals(ZoneOffset.UTC, LandTravels.zone(paris, utc = true))
        assertEquals(ZoneOffset.UTC, LandTravels.zone(zoneless, utc = false))
        assertEquals(at("2025-03-14T09:00:00Z"), LandTravels.instant(date("2025-03-14"), 9 * 60, ZoneOffset.UTC))
        // A fixed offset where the data gives no zone name.
        assertEquals(ZoneOffset.ofHours(3), LandTravels.zone(zoneless.copy(tzOffset = 3.0), utc = false))
        // Back again: the date and time the form shows.
        assertEquals(date("2025-03-14") to 9 * 60, LandTravels.wall(at("2025-03-14T08:00:00Z"), parisZone))
    }

    @Test
    fun aTimeTheClocksSkipped_isSavedLater() {
        val zone = LandTravels.zone(paris, utc = false)
        // 30 March 2025, 02:30 never happened in Paris: it is 03:30, as a flight's time is.
        assertTrue(LandTravels.skipped(date("2025-03-30"), 2 * 60 + 30, zone))
        assertFalse(LandTravels.skipped(date("2025-03-30"), 4 * 60, zone))
        assertEquals(at("2025-03-30T01:30:00Z"), LandTravels.instant(date("2025-03-30"), 2 * 60 + 30, zone))
    }

    @Test
    fun theTravelDate_isTheDeparturesLocalDate() {
        // 07:00 on 15 March in Tokyo is still the 14th in UTC.
        val leaves = LandTravels.instant(date("2025-03-15"), 7 * 60, LandTravels.zone(tokyo, utc = false))
        assertEquals(at("2025-03-14T22:00:00Z"), leaves)
        assertEquals(date("2025-03-15"), LandTravels.travelDate(leaves, LandTravels.zone(tokyo, utc = false)))
        assertEquals(date("2025-03-14"), LandTravels.travelDate(leaves, LandTravels.zone(zoneless, utc = false)))
    }

    @Test
    fun theForm_saysWhatIsMissingOrWrong() {
        val dep = at("2025-03-14T09:00:00Z")
        assertEquals("Pick the departure airport from the list, or type its code.", LandTravels.problem(null, paris, dep, dep))
        assertEquals("Pick the arrival airport from the list, or type its code.", LandTravels.problem(london, null, dep, dep))
        assertEquals("Set the departure date and time.", LandTravels.problem(london, paris, null, dep))
        assertEquals("Set the arrival date and time.", LandTravels.problem(london, paris, dep, null))
        assertEquals("The arrival is before the departure.", LandTravels.problem(london, paris, dep, dep - 60_000L))
        assertNull(LandTravels.problem(london, paris, dep, dep)) // arriving as it leaves is allowed
        assertNull(LandTravels.problem(london, paris, dep, dep + 60_000L))
    }

    @Test
    fun aNewTravelsPickers_startAtTheLatestArrival() {
        val now = at("2025-03-20T00:00:00Z")
        val intoParis = Flight(id = "a", flightDate = date("2025-03-10"), arrivalIata = "CDG", arrUtc = at("2025-03-10T12:00:00Z"))
        val intoLondon = Flight(id = "b", flightDate = date("2025-03-12"), arrivalIata = "LHR", actualArrUtc = at("2025-03-12T18:05:00Z"), arrUtc = at("2025-03-12T18:00:00Z"))
        val cancelled = intoLondon.copy(id = "c", actualArrUtc = at("2025-03-15T10:00:00Z"), cancelled = true)
        val upcoming = intoLondon.copy(id = "d", actualArrUtc = null, arrUtc = at("2025-03-25T10:00:00Z"))
        val flights = listOf(intoParis, intoLondon, cancelled, upcoming)
        assertEquals(at("2025-03-10T12:00:00Z"), LandTravels.startNear(flights, "CDG", now))
        assertEquals(at("2025-03-10T12:00:00Z"), LandTravels.startNear(flights, "cdg", now))
        assertEquals(at("2025-03-12T18:05:00Z"), LandTravels.startNear(flights, "", now)) // any: the gate arrival
        assertEquals(at("2025-03-12T18:05:00Z"), LandTravels.startNear(flights, "HND", now)) // none there: any
        assertNull(LandTravels.startNear(listOf(upcoming), "", now))
    }

    // My Flights.

    @Test
    fun theRow_showsTimesInTheTimeMode() {
        // London is UTC+0 in March, Paris UTC+1.
        assertEquals("09:01 → 13:47", LandTravels.times(train, ref, utc = false))
        assertEquals("09:01 → 12:47", LandTravels.times(train, ref, utc = true))
        // The next day's arrival, after its date; an airport without a zone in UTC, said so in local time.
        val night = LandTravel("n", date("2025-06-01"), "HND", "RJTT", at("2025-05-31T22:00:00Z"), "XZQ", "", at("2025-06-01T16:30:00Z"))
        assertEquals("07:00 → 16:30 UTC", LandTravels.times(night, ref, utc = false))
        assertEquals("22:00−1 → 16:30", LandTravels.times(night, ref, utc = true))
        assertEquals(226, LandTravels.minutes(train))
    }

    @Test
    fun aSearch_findsALandTravelByItsAirports() {
        assertTrue(LandTravels.matches(train, "", ref))
        assertTrue(LandTravels.matches(train, "cdg", ref))
        assertTrue(LandTravels.matches(train, "EGLL", ref))
        assertTrue(LandTravels.matches(train, "paris", ref))
        assertTrue(LandTravels.matches(train, "United King", ref))
        assertFalse(LandTravels.matches(train, "Tokyo", ref))
        assertFalse(LandTravels.matches(train, "paris", null)) // names only from the reference data
    }

    @Test
    fun upcomingUntilItLeaves() {
        assertFalse(LandTravels.departedBy(train, train.departureUtc - 1))
        assertTrue(LandTravels.departedBy(train, train.departureUtc))
    }

    private fun trip(id: String, day: String, leaves: String? = null) =
        listOf(Flight(id = id, flightDate = date(day), depUtc = leaves?.let { at(it) }))

    private fun land(id: String, day: String, leaves: String) =
        LandTravel(id, date(day), "LHR", "EGLL", at(leaves), "CDG", "LFPG", at(leaves) + 3_600_000L)

    @Test
    fun landTravels_goAmongTheTrips_inTimeOrder() {
        // The past, latest first.
        val trips = listOf(trip("t3", "2025-04-02", "2025-04-02T08:00:00Z"), trip("t2", "2025-03-14", "2025-03-14T18:00:00Z"), trip("t1", "2025-03-01"))
        val lands = listOf(land("l1", "2025-03-14", "2025-03-14T09:00:00Z"), land("l2", "2025-03-20", "2025-03-20T09:00:00Z"), land("l0", "2025-02-27", "2025-02-27T09:00:00Z"))
        val sections = monthSections(trips, lands)
        fun keys(s: MonthSection) = s.rows.map { it.key }
        assertEquals(listOf("2025-3", "2025-2", "2025-1"), sections.map { "${it.year}-${it.month}" }) // months count from 0
        assertEquals(listOf("t3"), keys(sections[0]))
        assertEquals(listOf("land-l2", "t2", "land-l1", "t1"), keys(sections[1]))
        assertEquals(listOf("land-l0"), keys(sections[2]))
        // The headers count flights; a month of land travels alone has none.
        assertEquals(listOf(1, 2, 0), sections.map { it.flights })
        assertEquals(listOf(0, 2, 1), sections.map { it.landTravels })
        // The scrubber counts every row under its header.
        assertEquals(3 + 1 + 4 + 1, ScrubMap(sections).count)

        // Upcoming, soonest first.
        val soon = monthSections(trips.reversed(), lands.sortedBy { it.departureUtc }, soonestFirst = true)
        assertEquals(listOf("land-l0", "t1", "land-l1", "t2", "land-l2", "t3"), soon.flatMap { it.rows.map(ListRow::key) })
    }

    // The data check: a land travel connects the legs around it.

    private fun flight(id: String, from: String, to: String, leaves: String, fromIcao: String = "", toIcao: String = "") =
        Flight(id = id, flightDate = date(leaves.take(10)), departureIata = from, departureIcao = fromIcao, arrivalIata = to, arrivalIcao = toIcao, depUtc = at(leaves))

    private fun byLand(id: String, from: String, to: String, leaves: String, fromIcao: String = "", toIcao: String = "") =
        LandTravel(id, date(leaves.take(10)), from, fromIcao, at(leaves), to, toIcao, at(leaves) + 3 * 3_600_000L)

    @Test
    fun aLandTravelBetweenItsLegs_isFine() {
        val flights = listOf(flight("in", "HND", "LHR", "2025-03-13T01:00:00Z"), flight("out", "CDG", "HND", "2025-03-20T10:00:00Z"))
        assertEquals(emptyMap<String, Any>(), Connections.landIssues(flights, listOf(byLand("l", "LHR", "CDG", "2025-03-14T09:00:00Z"))))
        // Alone, or with legs on one side only: nothing to check on the other.
        assertEquals(emptyMap<String, Any>(), Connections.landIssues(emptyList(), listOf(byLand("l", "LHR", "CDG", "2025-03-14T09:00:00Z"))))
        assertEquals(emptyMap<String, Any>(), Connections.landIssues(flights.take(1), listOf(byLand("l", "LHR", "CDG", "2025-03-14T09:00:00Z"))))
        // Codes as the app has them: an ICAO code matches the IATA one the flights pair it with.
        val icao = byLand("l", "", "", "2025-03-14T09:00:00Z", fromIcao = "EGLL", toIcao = "LFPG")
        val named = listOf(flight("in", "HND", "LHR", "2025-03-13T01:00:00Z", toIcao = "EGLL"), flight("out", "CDG", "HND", "2025-03-20T10:00:00Z", fromIcao = "LFPG"))
        assertEquals(emptyMap<String, Any>(), Connections.landIssues(named, listOf(icao)))
    }

    @Test
    fun aLandTravelThatDoesntConnect_isAnErrorNamingBothAirports() {
        val intoAms = flight("in", "HND", "AMS", "2025-03-13T01:00:00Z")
        val outOfBru = flight("out", "BRU", "HND", "2025-03-20T10:00:00Z")
        val train = byLand("l", "LHR", "CDG", "2025-03-14T09:00:00Z")
        val issues = Connections.landIssues(listOf(outOfBru, intoAms), listOf(train)).getValue("l")
        assertEquals(listOf(Connections.LandIssue(true, "LHR", "AMS", intoAms), Connections.LandIssue(false, "CDG", "BRU", outOfBru)), issues)
        assertEquals(
            listOf("This land travel starts at LHR, but the flight before it lands at AMS.", "This land travel ends at CDG, but the flight after it leaves from BRU."),
            issues.map { LandTravels.issueText(it) },
        )
        // Between two land travels: each names the other.
        val bus = byLand("b", "AMS", "LHR", "2025-03-14T04:00:00Z")
        val both = Connections.landIssues(emptyList(), listOf(train, bus.copy(arrivalIata = "STN")))
        assertEquals("This land travel ends at STN, but the land travel after it starts at LHR.", LandTravels.issueText(both.getValue("b").single()))
        assertEquals("This land travel starts at LHR, but the land travel before it ends at STN.", LandTravels.issueText(both.getValue("l").single()))
        // The flights around it are left alone: the error is the land travel's.
        assertEquals(setOf("l", "b"), both.keys)
    }

    @Test
    fun cancelledFlightsAreNoLegs_andADivertedOneArrivesWhereItWasDiverted() {
        val train = byLand("l", "LHR", "CDG", "2025-03-14T09:00:00Z")
        val cancelled = flight("c", "HND", "AMS", "2025-03-13T05:00:00Z").copy(cancelled = true)
        val diverted = flight("d", "HND", "CDG", "2025-03-13T01:00:00Z").copy(divertedTo = "LHR")
        assertEquals(emptyMap<String, Any>(), Connections.landIssues(listOf(diverted, cancelled), listOf(train)))
        val notDiverted = diverted.copy(divertedTo = "")
        assertEquals(
            listOf(Connections.LandIssue(true, "LHR", "CDG", notDiverted)),
            Connections.landIssues(listOf(notDiverted), listOf(train)).getValue("l"),
        )
    }

    @Test
    fun withoutLandTravels_theSectionsAreAsBefore() {
        val trips = listOf(trip("b", "2025-03-14"), trip("a", "2025-03-02"))
        val sections = monthSections(trips)
        assertEquals(trips, sections.single().trips)
        assertEquals(trips.map { ListRow.Trip(it) }, sections.single().rows)
    }
}
