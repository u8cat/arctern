package pl.u8cat.arctern

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.u8cat.arctern.data.Aircraft
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.Plane
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.data.SeatMap
import pl.u8cat.arctern.data.SeatMap.Companion.BACK
import pl.u8cat.arctern.data.SeatMap.Companion.FRONT
import pl.u8cat.arctern.data.SeatMap.Companion.MAIN
import pl.u8cat.arctern.data.SeatMap.Companion.UPPER
import pl.u8cat.arctern.data.SeatMap.Item
import pl.u8cat.arctern.data.SeatMap.Kind
import pl.u8cat.arctern.data.SeatMap.Line
import pl.u8cat.arctern.data.SeatMap.Mark
import pl.u8cat.arctern.data.SeatMap.Place
import pl.u8cat.arctern.data.SeatMap.Section
import pl.u8cat.arctern.data.SeatMapRow
import pl.u8cat.arctern.data.SeatMapWithParts
import pl.u8cat.arctern.data.SeatMarkRow
import pl.u8cat.arctern.data.SeatSectionRow
import pl.u8cat.arctern.util.Backup
import pl.u8cat.arctern.util.SeatMaps
import pl.u8cat.arctern.util.SeatPlan
import java.io.File

/** Seat maps: what they hold, how seats are described, files and backups, new maps' cabins, and the drawing's layout. */
class SeatMapTest {

    private val doors = Line(doorLeft = true, doorRight = true)

    /**
     * A made-up A320: business 2-2 in rows 1–3, economy 3-3 in 4–12 and 14–29. At the front a lavatory over A–C with
     * the doors, then a galley over D–F; exits before rows 11 and 12; before row 14 a lavatory over A–C with bassinets
     * in front of it; lavatories at the back.
     */
    private val a320 = SeatMap(
        sections = listOf(Section('C', 1, 3, "AC DF"), Section('Y', 4, 12, "ABC DEF"), Section('Y', 14, 29, "ABC DEF")),
        places = listOf(
            Place(MAIN, FRONT, listOf(Line(listOf(Item(Kind.LAVATORY, 0, 1)), doorLeft = true, doorRight = true), Line(listOf(Item(Kind.GALLEY, 3, 4))))),
            Place(MAIN, 11, listOf(doors)),
            Place(MAIN, 12, listOf(doors)),
            Place(MAIN, 14, listOf(Line(listOf(Item(Kind.LAVATORY, 0, 2))), Line(listOf(Item(Kind.BASSINET, 0, 2))))),
            Place(MAIN, BACK, listOf(Line(listOf(Item(Kind.LAVATORY, 0, 2), Item(Kind.LAVATORY, 4, 6))))),
        ),
        marks = mapOf("29D" to setOf(Mark.MISSING), "12F" to setOf(Mark.NO_RECLINE)),
        wing = 9..18,
    )

    /** A made-up double-decker: business 1-2-1 upstairs in rows 1–5, economy 3-4-3 on the main deck in 10–40. */
    private val twoDecks = SeatMap(
        sections = listOf(Section('Y', 10, 40, "ABC DEFG HJK"), Section('C', 1, 5, "A EF K", UPPER)),
        places = listOf(Place(UPPER, BACK, listOf(Line(listOf(Item(Kind.STAIRS, 2, 3)))))),
        wing = 20..30,
        upperWing = 3..5,
    )

    @Test
    fun seatsAndLettersAreReadAsWritten() {
        assertEquals(12 to 'F', SeatMap.parseSeat("12F"))
        assertEquals(12 to 'F', SeatMap.parseSeat(" 012 f "))
        assertNull(SeatMap.parseSeat("F12"))
        assertNull(SeatMap.parseSeat("0A"))
        assertEquals("ABC DEF", SeatMap.parseLetters("abc  def"))
        assertEquals("A EF K", SeatMap.parseLetters("A|EF|K"))
        assertEquals("ABC JKL", SeatMap.parseLetters("ABC-JKL"))
        assertNull(SeatMap.parseLetters("ABC ABD")) // B twice
        assertNull(SeatMap.parseLetters("AB1 DEF"))
        assertNull(SeatMap.parseLetters("A B C D E"))
        assertNull(SeatMap.parseLetters(""))
        assertEquals(listOf('A', 'B', 'C', null, 'D', 'E', 'F'), Section('Y', 1, 1, "ABC DEF").units)
        assertEquals(listOf('A', null, 'E', 'F', null, 'K'), Section('C', 1, 1, "A EF K").units)
    }

    @Test
    fun countsLeaveOutMissingSeats() {
        assertEquals(mapOf('C' to 12, 'Y' to 149), a320.counts)
        assertEquals(161, a320.total)
        assertEquals("C12 Y149", a320.seatsText)
        // Blocked seats aren't sold: not counted (a missing one only once).
        val blocked = a320.withMark("2A", Mark.BLOCKED, true).withMark("20B", Mark.BLOCKED, true).withMark("29D", Mark.BLOCKED, true)
        assertEquals("C11 Y148", blocked.seatsText)
        assertFalse(a320.hasSeat(29, 'D'))
        assertTrue(a320.hasSeat(29, 'E'))
        assertFalse(a320.hasSeat(13, 'A'))
        assertFalse(a320.hasSeat(2, 'B'))
        assertEquals(listOf(MAIN, UPPER), twoDecks.decks)
        assertEquals("C20 Y310", twoDecks.seatsText)
    }

    @Test
    fun seatsAreDescribedByWhereTheySit() {
        assertEquals(SeatMap.Position.WINDOW, a320.position(12, 'F'))
        assertEquals(SeatMap.Position.MIDDLE, a320.position(20, 'B'))
        assertEquals(SeatMap.Position.AISLE, a320.position(20, 'D'))
        assertEquals("Window · extra legroom, behind an exit, doesn't recline", a320.describe(12, 'F'))
        assertEquals("Window · business", a320.describe(2, 'A'))
        assertEquals("Window · business", a320.describe(1, 'A')) // the galley is across the aisle
        assertEquals("Aisle · business · behind a galley", a320.describe(1, 'D'))
        assertEquals("Window · behind a lavatory, bassinet position", a320.describe(14, 'A')) // past the bassinet's line
        assertEquals("Aisle", a320.describe(14, 'D'))
        assertEquals("Aisle", a320.describe(21, 'C'))
        assertNull(a320.describe(2, 'B'))
        assertFalse(a320.exitBefore(1)) // the front's doors aren't before the first row
        assertTrue(a320.exitBefore(11))
        assertTrue(a320.besideWing(10))
        val oneTwoOne = SeatMap(sections = listOf(Section('C', 1, 5, "A EF K")))
        assertEquals(SeatMap.Position.WINDOW_AISLE, oneTwoOne.position(3, 'A'))
        assertEquals(SeatMap.Position.AISLE, oneTwoOne.position(3, 'E'))
        assertEquals("Window, no window · business", oneTwoOne.withMark("3K", Mark.NO_WINDOW, true).describe(3, 'K')?.replace(" and aisle", ""))
        assertEquals("Window and aisle · business · upper deck", twoDecks.describe(3, 'A'))
        // Staggered business: each row has only some of its letters, and its seats are by where the others aren't.
        val gone = setOf(Mark.MISSING)
        val staggered = SeatMap(
            sections = listOf(Section('C', 7, 8, "AB DEFG JK")),
            marks = listOf("7B", "7D", "7G", "7J", "8A", "8E", "8F", "8K").associateWith { gone },
        )
        assertEquals(SeatMap.Position.WINDOW_AISLE, staggered.position(7, 'A'))
        assertEquals(SeatMap.Position.AISLE, staggered.position(7, 'E'))
        assertEquals(SeatMap.Position.WINDOW_AISLE, staggered.position(8, 'B'))
        assertEquals(SeatMap.Position.AISLE, staggered.position(8, 'G'))
        assertEquals(SeatMap.Position.AISLE, a320.position(29, 'E')) // 29D isn't there
        assertTrue(twoDecks.besideWing(4))
        assertFalse(twoDecks.besideWing(10))
    }

    @Test
    fun normalizedKeepsOnlyWhatTheRowsHave() {
        val m = a320.copy(
            sections = a320.sections.reversed().dropLast(1).plus(Section('C', 3, 3, "AC DF")),
            places = a320.places + listOf(
                Place(MAIN, 2, listOf(doors)), // row 2 is gone
                Place(MAIN, 3, listOf(Line(listOf(Item(Kind.CLOSET, 0, 0))))), // before the first row, but the front has one
                Place(MAIN, 20, listOf(Line(listOf(Item(Kind.CLOSET, 5, 9), Item(Kind.BAR, 0, 2), Item(Kind.STAIRS, 2, 3))))),
                Place(UPPER, 21, listOf(Line(doorLeft = true))), // row 21 is on the main deck
                Place(UPPER, FRONT, listOf(doors)), // no upper deck
                Place(MAIN, 30, listOf(doors)),
                Place(MAIN, 25, emptyList()),
            ),
            marks = a320.marks + ("1A" to setOf(Mark.BLOCKED)),
            wing = 1..40,
        ).normalized()
        assertEquals(listOf(3, 4, 14), m.sections.map { it.first })
        assertNull(m.place(MAIN, 2))
        assertEquals(a320.place(MAIN, FRONT), m.place(MAIN, FRONT))
        assertEquals(listOf(Item(Kind.BAR, 0, 2), Item(Kind.CLOSET, 5, 6)), m.place(MAIN, 20)!!.lines.single().items)
        assertEquals(Line(doorLeft = true), m.place(MAIN, 21)!!.lines.single())
        assertEquals(listOf(FRONT, 11, 12, 14, 20, 21, BACK), m.places.map { it.before })
        assertNull(m.marks["1A"])
        assertEquals(3..29, m.wing)
        // A place before the first row goes to the front when there is none there.
        val moved = SeatMap(sections = listOf(Section('Y', 5, 9, "AB CD")), places = listOf(Place(MAIN, 5, listOf(doors)))).normalized()
        assertEquals(listOf(Place(MAIN, FRONT, listOf(doors))), moved.places)
        assertEquals(listOf(MAIN, UPPER), twoDecks.normalized().sections.map { it.deck })
        assertEquals(2..5, twoDecks.copy(upperWing = 2..40).normalized().upperWing)
    }

    @Test
    fun problemsAreFound() {
        assertNull(a320.problem())
        assertNull(twoDecks.problem())
        assertNotNull(SeatMap().problem())
        assertNotNull(a320.copy(sections = a320.sections + Section('Y', 29, 30, "ABC DEF")).problem())
        assertNotNull(a320.copy(sections = listOf(Section('X', 1, 2, "AB"))).problem())
        assertNotNull(a320.copy(sections = listOf(Section('Y', 1, 2, "ab"))).problem())
        assertNotNull(a320.copy(sections = listOf(Section('Y', 1, 2, "AB", deck = 2))).problem())
        assertNotNull(twoDecks.copy(sections = twoDecks.sections + Section('Y', 4, 8, "AB CD")).problem()) // rows 4 and 5 twice
        // While editing, runs may share rows: the drawing copes, and saving says which rows.
        val shared = a320.copy(sections = a320.sections + Section('W', 14, 16, "AB CD"))
        assertEquals("Rows 14–16 are in two runs of rows: number one of them differently.", shared.problem())
        assertEquals("Row 3 is in two runs of rows: number one of them differently.", a320.copy(sections = a320.sections + Section('Y', 3, 3, "AB")).problem())
        assertTrue(SeatPlan(shared, 390f).seats.isNotEmpty())
    }

    @Test
    fun aSeatMapFile_roundTrips_withoutTheRegistration() {
        val plane = Aircraft(1, "N123AB", model = "Airbus A320-214", typeCode = "A320", airline = "Example Air")
        val text = SeatMaps.fileText(a320, plane)
        assertFalse(text.contains("N123AB"))
        val read = SeatMaps.readFile(text) as SeatMaps.Read.Ok
        assertEquals(a320.normalized().copy(airline = "Example Air", typeCode = "A320"), read.map) // of the file's airline and type
        assertEquals("Example Air · Airbus A320-214", read.from)
        assertEquals("Example Air A320 seat map.json", SeatMaps.fileName(a320, plane))
        assertEquals("A_B A320 seat map.json", SeatMaps.fileName(a320, plane.copy(airline = "A/B")))
        assertEquals("Example Air A320B seat map.json", SeatMaps.fileName(a320.copy(airline = "Example Air", name = "A320B"), plane))
        val b744 = twoDecks.copy(airline = "Other Air", name = "B744A", typeCode = "B744")
        assertEquals(b744.normalized(), (SeatMaps.readFile(SeatMaps.fileText(b744, plane)) as SeatMaps.Read.Ok).map)
        assertTrue(SeatMaps.readFile("{}") is SeatMaps.Read.Failed)
        assertTrue(SeatMaps.readFile("not json") is SeatMaps.Read.Failed)
        val newer = JSONObject(text).put("version", SeatMaps.FILE_VERSION + 1).toString()
        assertTrue((SeatMaps.readFile(newer) as SeatMaps.Read.Failed).message.contains("newer"))
        val bad = JSONObject(text).apply { getJSONObject("seatMap").getJSONArray("sections").getJSONObject(0).put("seats", "A A") }.toString()
        assertTrue(SeatMaps.readFile(bad) is SeatMaps.Read.Failed)
        // What it doesn't know is left out: a kind, and a line's item without units.
        val unknown = JSONObject(text).apply {
            val items = getJSONObject("seatMap").getJSONArray("places").getJSONObject(0).getJSONArray("lines").getJSONObject(0).getJSONArray("items")
            items.put(JSONObject().put("kind", "spa").put("across", org.json.JSONArray().put(2).put(2)))
            items.put(JSONObject().put("kind", "galley"))
        }.toString()
        assertEquals(a320.normalized().copy(airline = "Example Air", typeCode = "A320"), (SeatMaps.readFile(unknown) as SeatMaps.Read.Ok).map)
    }

    @Test
    fun mapsAreNamed_andMiddleSeatsSitHalfARowBack() {
        val ek = SeatMap(sections = listOf(Section('Y', 1, 2, "AB")), airline = "Emirates Airline", name = "A388A")
        assertEquals("Emirates Airline A388A", ek.label)
        assertEquals("", a320.label)
        assertEquals("A388B", SeatMaps.defaultName("A388", "Airbus A380-861", "emirates airline", listOf(ek)))
        assertEquals("A388A", SeatMaps.defaultName("A388", "", "Qantas", listOf(ek)))
        assertEquals("Boeing 777A", SeatMaps.defaultName("", "Boeing 777", "", emptyList()))
        assertEquals("Seat map A", SeatMaps.defaultName("", "", "", emptyList()))
        val plane = Aircraft(5, "A6-ABC", airlineCode = "EK")
        val flown = Flight(id = "1", flightDate = 1_000, airlineName = "Emirates", aircraftId = 5)
        assertEquals("Emirates", SeatMaps.defaultAirline(plane, listOf(flown)))
        assertEquals("Example Air", SeatMaps.defaultAirline(plane.copy(airline = "Example Air"), listOf(flown)))
        assertEquals("EK", SeatMaps.defaultAirline(plane, emptyList()))
        // A map from before names is titled by its aircraft's airline and type, never its registration.
        assertEquals("Emirates Airline A388A", SeatMaps.title(ek, plane, emptyList(), null))
        assertEquals("Emirates A388", SeatMaps.title(a320, plane, listOf(flown.copy(aircraftType = "A388")), null))
        assertEquals("Seat map", SeatMaps.title(a320, Aircraft(6, "A6-XYZ"), emptyList(), null))
        // First class 1-2-1, the middle pair half a row back; showers at the front, side tables by business seats.
        val suites = SeatMap(
            sections = listOf(Section('F', 1, 3, "A EF K", halfBack = setOf(1, 7)), Section('C', 4, 5, "AB EF JK")),
            places = listOf(Place(MAIN, FRONT, listOf(Line(listOf(Item(Kind.SHOWER, 0, 1), Item(Kind.SHOWER, 4, 5)))))),
            taken = mapOf("4B" to Kind.TABLE, "5A" to Kind.TABLE),
            airline = " Emirates Airline ", name = "A388A ",
        ).normalized()
        assertEquals(setOf(1), suites.sections.first().halfBack) // no block 7
        assertEquals("A388A", suites.name)
        assertEquals("Window and aisle · first · behind a shower", suites.describe(1, 'A'))
        assertEquals("Window and aisle · business", suites.describe(5, 'B')) // 5A is a table; and the one ahead is 4B's side table
        assertEquals(suites, SeatMaps.fromJson(SeatMaps.toJson(suites)))
        val rows = SeatMapWithParts(
            SeatMapRow(1, airline = "Emirates Airline", name = "A388A"),
            listOf(SeatSectionRow(1, 1, 3, "F", "A EF K", MAIN, halfBack = 2)), emptyList(), emptyList(), listOf(SeatMarkRow(1, "2A", "table")),
        ).toSeatMap()
        assertEquals("Emirates Airline A388A", rows.label)
        assertEquals(setOf(1), rows.sections.single().halfBack)
        assertEquals(mapOf("2A" to Kind.TABLE), rows.taken)
        // Drawn: E and F half a row lower than A and K, the run that much longer; tables as items.
        val plan = SeatPlan(suites, 390f)
        val a = plan.seats.single { it.id == "1A" }.box
        val e = plan.seats.single { it.id == "1E" }.box
        assertEquals(a.y + (a.h + SeatPlan.ROW_GAP) / 2f, e.y, 0.01f)
        val first = plan.sections.single { it.index == 0 }
        assertTrue(first.bottom >= plan.seats.single { it.id == "3E" }.box.bottom - 0.01f)
        assertEquals(listOf(Kind.TABLE, Kind.TABLE), plan.standing.map { it.kind })
        // Each table joins the seat beside it: 4B's reaches under 4A, 5A's under 5B; as long as a seat.
        val (t4, t5) = plan.standing.map { it.box }
        val a4 = plan.seats.single { it.id == "4A" }.box
        val b5 = plan.seats.single { it.id == "5B" }.box
        assertEquals(a4.right - SeatPlan.TABLE_REACH, t4.x, 0.01f)
        assertEquals(b5.x + SeatPlan.TABLE_REACH, t5.right, 0.01f)
        assertEquals(a4.h, t4.h, 0.01f)
    }

    @Test
    fun kindsStandInSeatsPlaces() {
        // Stairs where the middle seats of rows 41–44 would be (one also marked missing), a galley in 52D and 52E.
        val m = SeatMap(
            sections = listOf(Section('Y', 41, 53, "ABC DEFG HJK")),
            places = listOf(Place(MAIN, 52, listOf(doors))),
            marks = mapOf("41D" to setOf(Mark.MISSING), "45A" to setOf(Mark.NO_RECLINE)),
            taken = (41..44).flatMap { r -> "DEFG".map { SeatMap.seat(r, it) to Kind.STAIRS } }.toMap() + mapOf("52D" to Kind.GALLEY, "52E" to Kind.GALLEY, "99A" to Kind.BAR),
        ).normalized()
        assertEquals(mapOf("45A" to setOf(Mark.NO_RECLINE)), m.marks) // a place something stands in isn't missing too
        assertNull(m.taken["99A"]) // no row 99
        assertFalse(m.hasSeat(41, 'D'))
        assertEquals(mapOf('Y' to 130 - 18), m.counts)
        assertEquals("Aisle · behind the stairs", m.describe(45, 'D'))
        assertEquals("Aisle · behind a galley", m.describe(53, 'D'))
        assertEquals("Aisle · extra legroom, behind an exit", m.describe(52, 'F')) // E has the galley: F is by the aisle
        assertEquals("Window · behind a lavatory, doesn't recline", m.withTaken("44A", Kind.LAVATORY).describe(45, 'A'))
        assertEquals(m, m.withTaken("43C", Kind.CLOSET).withMark("43C", Mark.MISSING, true).withMark("43C", Mark.MISSING, false))
        // Files and backups keep them, in the seats' marks; so does the database.
        assertEquals(m, SeatMaps.fromJson(SeatMaps.toJson(m)))
        val rows = SeatMapWithParts(
            SeatMapRow(1), listOf(SeatSectionRow(1, 41, 53, "Y", "ABC DEFG HJK", MAIN)), emptyList(), emptyList(),
            listOf(SeatMarkRow(1, "41D", "stairs"), SeatMarkRow(1, "45A", "noRecline"), SeatMarkRow(1, "46A", "spa")),
        ).toSeatMap()
        assertEquals(mapOf("41D" to Kind.STAIRS), rows.taken)
        assertEquals(mapOf("45A" to setOf(Mark.NO_RECLINE)), rows.marks)
        // Drawn as one item over the four seats and four rows; each column lettered on its first seat there is.
        val plan = SeatPlan(m, 390f)
        assertEquals(listOf(Kind.STAIRS to 4..7, Kind.GALLEY to 4..5), plan.standing.map { it.kind to it.from..it.to })
        assertEquals(plan.rowTop(41), plan.standing.first().box.y)
        assertEquals(setOf("41A", "41B", "41C", "45D", "45E", "45F", "45G", "41H", "41J", "41K"), plan.seats.filter { it.labelled }.map { it.id }.toSet())
    }

    @Test
    fun anAircraftWithoutAType_goesByItsFlights() {
        val a380 = Plane("388", "A388", "Airbus A380-800")
        val ref = ReferenceData(emptyMap(), emptyMap(), mapOf("388" to a380, "A388" to a380))
        val plane = Aircraft(5, "A6-ABC")
        val older = Flight(id = "1", flightDate = 1_000, aircraftType = "B77W", aircraftId = 5)
        val newer = Flight(id = "2", flightDate = 2_000, aircraftName = "Airbus A380-800", aircraftId = 5)
        val other = Flight(id = "3", flightDate = 3_000, aircraftType = "A320", aircraftId = 6)
        assertEquals("A388", SeatMaps.typeCode(plane, listOf(older, newer, other), ref))
        assertEquals("A388", SeatMaps.typeCode(plane, listOf(newer.copy(aircraftName = "", aircraftType = "388")), ref))
        assertEquals("B77W", SeatMaps.typeCode(plane, listOf(older, newer), null)) // the name can't be read without the list
        assertEquals("A359", SeatMaps.typeCode(plane.copy(typeCode = "A359"), listOf(older, newer), ref)) // its own comes first
        assertEquals("", SeatMaps.typeCode(plane, listOf(other), ref))
        // So its new map starts as an A380's: business upstairs.
        val typed = plane.copy(typeCode = SeatMaps.typeCode(plane, listOf(newer), ref), seats = "C76 Y400")
        assertEquals(listOf(UPPER), SeatMaps.templates(typed).first().map.sections.filter { it.cabin == 'C' }.map { it.deck }.distinct())
    }

    @Test
    fun aSeatsMarks_outliveWhatStandsInItsPlace_andRunsOfRowsGoFrontToBack() {
        val m = SeatMap(sections = listOf(Section('Y', 1, 3, "ABC DEF"))).withMark("2A", SeatMap.Mark.NO_WINDOW, true).withTaken("2A", Kind.CLOSET)
        val back = SeatMaps.fromJson(SeatMaps.toJson(m))!!
        assertEquals(Kind.CLOSET, back.taken["2A"])
        assertEquals(setOf(SeatMap.Mark.NO_WINDOW), back.marksOf("2A")) // for when the seat is put back
        assertEquals(m.normalized(), back)
        // A deck's runs of rows front to back, whatever their order in the list (rows added in front come last).
        val two = SeatMap(sections = listOf(Section('Y', 10, 30, "ABC DEF"), Section('C', 8, 9, "A EF K")))
        assertEquals(listOf(8, 10), two.sectionsOf(SeatMap.MAIN).map { it.first })
    }

    @Test
    fun lettersThatCantBeUsed_sayWhy() {
        assertNull(SeatMap.lettersProblem("abc def"))
        assertEquals("Each letter only once: A repeats", SeatMap.lettersProblem("AAB CDE"))
        assertEquals("Each letter only once: A, C repeat", SeatMap.lettersProblem("AAC C"))
        assertEquals("Only letters A to Z, a space for each aisle: ABC DEF", SeatMap.lettersProblem("AB1 CD"))
        assertEquals("Type the letters, a space for each aisle: ABC DEF", SeatMap.lettersProblem("  "))
        assertEquals("5 blocks of seats: 4 at most", SeatMap.lettersProblem("A B C D E"))
        assertEquals("5 seats to a block at most", SeatMap.lettersProblem("ABCDEF GH"))
        assertEquals("13 seats across: 12 at most", SeatMap.lettersProblem("ABCDE FGHJK LMN"))
    }

    @Test
    fun aMapStandsOnItsOwn_withItsAirlineTypeAndName() {
        // Its type in JSON (backups, files), upper-cased; titled without an aircraft.
        val map = a320.copy(airline = "Example Air", name = "Short", typeCode = "a20n")
        val back = SeatMaps.fromJson(SeatMaps.toJson(map))!!
        assertEquals("A20N", back.typeCode)
        assertEquals("Example Air Short", SeatMaps.title(back, null, emptyList(), null))
        assertEquals("Example Air A20N", SeatMaps.title(back.copy(name = ""), null, emptyList(), null))
        assertEquals("Seat map", SeatMaps.title(a320, null, emptyList(), null))
        // Its own type before an aircraft's; that of the first aircraft using it with one when it has none.
        val plane = Aircraft(1, "N123AB", typeCode = "A320", seatMapId = 3)
        assertEquals("A20N", SeatMaps.typeOf(back, listOf(plane), emptyList(), null))
        assertEquals("A320", SeatMaps.typeOf(a320, listOf(Aircraft(2, "N123AC"), plane), emptyList(), null))
        assertEquals("", SeatMaps.typeOf(a320, emptyList(), emptyList(), null))
        // A file of a map of no aircraft: named by its own airline and type, read back as it was.
        assertEquals("Example Air A20N seat map.json", SeatMaps.fileName(back.copy(name = ""), null))
        assertEquals(back, (SeatMaps.readFile(SeatMaps.fileText(back, null)) as SeatMaps.Read.Ok).map)
        // Names are the airline's own: the map with one, case aside (but the map itself, renamed); a free one like it.
        val maps = listOf(back.copy(id = 1), back.copy(id = 2, name = "Short 2"), a320.copy(id = 3, airline = "Other", name = "Long"))
        assertEquals(2L, SeatMaps.withName(" example air", "short 2 ", maps)?.id)
        assertNull(SeatMaps.withName("Example Air", "Short", maps, except = 1))
        assertNull(SeatMaps.withName("Example Air", "Long", maps))
        assertEquals("Long", SeatMaps.freeName("Example Air", "Long", maps))
        assertEquals("Short 3", SeatMaps.freeName("example air", "Short", maps))
        assertEquals("Long 2", SeatMaps.freeName("Other", "Long", maps))
    }

    @Test
    fun aMapFromTheFirstBuilds_keepsItsExitsGalleysAndLavatories() {
        // As the first 0.1.5 builds wrote it, in backups and files: `features` before rows instead of `places`.
        val old = JSONObject(
            """{"wing": [9, 18], "sections": [{"cabin": "C", "rows": [1, 3], "seats": "AC DF"}, {"cabin": "Y", "rows": [4, 12], "seats": "ABC DEF"},
               {"cabin": "Y", "rows": [14, 29], "seats": "ABC DEF"}],
             "features": [{"before": "front", "kind": "exit"}, {"before": "front", "kind": "galley"}, {"before": "front", "kind": "lavatory"},
               {"before": 11, "kind": "exit"}, {"before": 14, "kind": "lavatory"}, {"before": 20, "kind": "bar"}, {"before": 30, "kind": "exit"},
               {"before": "back", "kind": "galley"}, {"before": "back", "kind": "lavatory"}],
             "marks": [{"seat": "12F", "marks": ["noRecline"]}]}""",
        )
        val m = SeatMaps.fromJson(old, 7)!!
        assertEquals(7L, m.id)
        assertEquals(
            listOf(
                Place(MAIN, FRONT, listOf(Line(listOf(Item(Kind.LAVATORY, 0, 1), Item(Kind.GALLEY, 3, 4)), doorLeft = true, doorRight = true))),
                Place(MAIN, 11, listOf(doors)),
                Place(MAIN, 14, listOf(Line(listOf(Item(Kind.LAVATORY, 0, 2), Item(Kind.LAVATORY, 4, 6))))),
                Place(MAIN, BACK, listOf(Line(listOf(Item(Kind.LAVATORY, 0, 2), Item(Kind.GALLEY, 4, 6))))),
            ),
            m.places,
        )
        assertEquals(mapOf("12F" to setOf(Mark.NO_RECLINE)), m.marks)
        assertEquals(9..18, m.wing)
        assertEquals("Window · extra legroom, behind an exit", m.describe(11, 'F'))
        assertEquals("Window · business · behind a lavatory", m.describe(1, 'A'))
        // Three blocks: lavatories over the outer two, the galley between; one block: a line for each.
        val wide = JSONObject("""{"sections": [{"cabin": "Y", "rows": [1, 40], "seats": "ABC DEFG HJK"}],
            "features": [{"before": "front", "kind": "galley"}, {"before": "front", "kind": "lavatory"}, {"before": "back", "kind": "galley"}]}""")
        assertEquals(
            listOf(
                Place(MAIN, FRONT, listOf(Line(listOf(Item(Kind.LAVATORY, 0, 2), Item(Kind.GALLEY, 4, 7), Item(Kind.LAVATORY, 9, 11))))),
                Place(MAIN, BACK, listOf(Line(listOf(Item(Kind.GALLEY, 4, 7))))),
            ),
            SeatMaps.fromJson(wide)!!.places,
        )
        val small = JSONObject("""{"sections": [{"cabin": "Y", "rows": [1, 9], "seats": "AB"}],
            "features": [{"before": "back", "kind": "exit"}, {"before": "back", "kind": "galley"}, {"before": "back", "kind": "lavatory"}]}""")
        assertEquals(
            listOf(Place(MAIN, BACK, listOf(Line(listOf(Item(Kind.LAVATORY, 0, 1)), doorLeft = true, doorRight = true), Line(listOf(Item(Kind.GALLEY, 0, 1)))))),
            SeatMaps.fromJson(small)!!.places,
        )
        // A map with places has its features left alone.
        assertEquals(listOf(Place(MAIN, BACK, listOf(doors))), SeatMaps.fromJson(JSONObject(small.toString()).put("places", org.json.JSONArray().put(JSONObject("""{"before": "back", "lines": [{"doors": "both"}]}"""))))!!.places)
    }

    @Test
    fun newMapsStartFromTheirSeatCounts() {
        val plane = Aircraft(1, "N123AB", typeCode = "A320", seats = "C12 Y150")
        val (counted, economy) = SeatMaps.templates(plane)
        assertEquals("Business and economy", counted.title)
        assertEquals("C12 Y150", counted.split)
        assertEquals("3 rows of 2-2, then 25 rows of 3-3; no row 13", counted.note)
        assertEquals(
            listOf(Section('C', 1, 3, "AC DF"), Section('Y', 4, 12, "ABC DEF"), Section('Y', 14, 29, "ABC DEF")),
            counted.map.sections,
        )
        assertEquals(
            listOf(Line(listOf(Item(Kind.LAVATORY, 0, 1), Item(Kind.GALLEY, 3, 4)), doorLeft = true, doorRight = true)),
            counted.map.place(MAIN, FRONT)!!.lines,
        )
        assertEquals(
            listOf(Line(listOf(Item(Kind.LAVATORY, 0, 2), Item(Kind.LAVATORY, 4, 6))), Line(listOf(Item(Kind.GALLEY, 0, 6)), doorLeft = true, doorRight = true)),
            counted.map.place(MAIN, BACK)!!.lines,
        )
        assertEquals(10..18, counted.map.wing)
        assertEquals("All economy", economy.title)
        assertEquals("Y162", economy.split)
        // A part row: the last row of the cabin keeps only the seats its count leaves.
        val odd = SeatMaps.templates(plane.copy(seats = "Y159")).single()
        assertEquals("Y159", odd.split)
        assertEquals(setOf("28D", "28E", "28F"), odd.map.marks.keys) // rows 1–12 and 14–28
        // Without seat counts: its type's usual rows of economy.
        assertEquals(listOf("Y320"), SeatMaps.templates(plane.copy(seats = "", typeCode = "A333")).map { it.split })
        assertEquals("ABC DEF", SeatMaps.usual("A319").economy)
        assertEquals("AC DEFG HK", SeatMaps.usual("A310").economy)
        assertEquals("ABC DEF GHK", SeatMaps.usual("B789").economy)
        assertEquals("AC DF", SeatMaps.usual("E190").economy)
        assertEquals("ABC DEF", SeatMaps.usual("").economy)
        // An A380's business upstairs, its rows numbered after the main deck's.
        val (a380, a380Economy) = SeatMaps.templates(plane.copy(typeCode = "A388", seats = "F8 C78 W52 Y371"))
        assertEquals("F8 C78 W52 Y371", a380.split)
        assertEquals("Main deck: 2 rows of 1-2-1, then 7 rows of 2-4-2, then 38 rows of 3-4-3; upper deck: 20 rows of 1-2-1; no row 13", a380.note)
        assertEquals(listOf(Section('C', 49, 68, "A EF K", UPPER)), a380.map.sectionsOf(UPPER))
        assertNotNull(a380.map.place(UPPER, FRONT))
        assertEquals(55..61, a380.map.upperWing)
        assertEquals(listOf(MAIN), a380Economy.map.decks)
    }

    @Test
    fun theDrawing_placesSeatsLinesAndTheWing() {
        val plan = SeatPlan(a320, 358f)
        assertEquals(12 + 25 * 6, plan.seats.size) // missing seats have their place too
        assertEquals(listOf(FRONT, 11, 12, 14, BACK), plan.placed.map { it.before })
        val seat = plan.seats.first { it.id == "12F" }
        assertEquals("12F", plan.seatAt(seat.box.x + seat.box.w / 2, seat.box.y + seat.box.h / 2)?.id)
        assertEquals(1, plan.sectionAt(plan.fx + plan.fw / 2, seat.box.y))
        // Items at the ends of a line reach the walls; others stand over their seats.
        val front = plan.placed.first()
        assertEquals(plan.fx + SeatPlan.WALL + 1f, front.lines[0].items.single().box.x, 0.01f)
        assertEquals(plan.fx + plan.fw - SeatPlan.WALL - 1f, front.lines[1].items.single().box.right, 0.01f)
        val bassinet = plan.placed.first { it.before == 14 }.lines[1].items.single()
        assertEquals(plan.seats.first { it.id == "14A" }.box.x + 1f, bassinet.box.x, 0.01f)
        // A place is its lines, padded, before the row's gap: an exit's a door line.
        val exit12 = plan.placed.first { it.before == 12 }
        assertEquals(12, plan.placedAt(plan.fx + 10f, exit12.top + exit12.lines[0].h / 2)?.before)
        assertEquals(6, plan.spotAt(plan.fx + 10f, plan.rowTop(6)!! - 2f)?.before)
        val without = SeatPlan(a320.withPlace(MAIN, 11, emptyList()), 358f)
        assertEquals(SeatPlan.DOOR_LINE + 2 * SeatPlan.LINE_PAD + SeatPlan.ROW_GAP, plan.height - without.height, 0.01f)
        val close = SeatPlan(a320, 358f, rowGaps = true)
        assertEquals(listOf(13 to 13), close.skips.map { it.from to it.to })
        assertEquals(SeatPlan.SKIP, close.height - plan.height, 0.01f)
        assertTrue(plan.rowTop(12)!! > plan.rowTop(11)!!)
        // The wing spans its rows; none without one.
        assertEquals(4, plan.wings.size)
        assertTrue(SeatPlan(a320.copy(wing = null), 358f).wings.isEmpty())
        assertTrue(SeatPlan(a320.copy(wing = 13..13), 358f).wings.isEmpty()) // no row 13
    }

    @Test
    fun exitsBesideSeats_makeAnExitRow_andAreDrawnInTheirWall() {
        // Overwing exits beside rows 11 and 12 rather than before them; 12A's seat taken away for the exit.
        val exit = setOf(Mark.EXIT)
        val m = a320.copy(
            places = a320.places.filter { it.before != 11 && it.before != 12 },
            marks = mapOf("11A" to exit, "11F" to exit, "12A" to setOf(Mark.EXIT, Mark.MISSING), "12F" to setOf(Mark.EXIT, Mark.NO_RECLINE), "11B" to exit),
        ).normalized()
        assertEquals(setOf("11A", "11F", "12A", "12F"), m.marks.keys) // an exit beside 11B, a middle seat, goes
        assertTrue(m.atWall(4, 'A'))
        assertTrue(m.atWall(2, 'F'))
        assertFalse(m.atWall(2, 'C'))
        assertTrue(m.exitBeside(11))
        assertTrue(m.exitBeside(12))
        assertFalse(m.exitBeside(10))
        assertFalse(m.exitBefore(12))
        assertTrue(m.hasExits)
        assertFalse(m.copy(places = emptyList(), marks = emptyMap()).hasExits)
        assertEquals("Middle · exit row", m.describe(11, 'B'))
        assertEquals("Window · exit row, doesn't recline", m.describe(12, 'F'))
        assertEquals("Window · exit row, not a seat on this map", m.describe(12, 'A'))
        // Kept through files, backups' JSON and the database's marks.
        assertEquals(m, SeatMaps.fromJson(SeatMaps.toJson(m)))
        assertEquals(setOf(Mark.EXIT, Mark.MISSING), SeatMapWithParts(SeatMapRow(), emptyList(), emptyList(), emptyList(), listOf(SeatMarkRow(0, "12A", "exit"), SeatMarkRow(0, "12A", "missing"))).toSeatMap().marksOf("12A"))
        // A door in the left wall beside 11A and 12A (missing or not), in the right beside 11F and 12F, as long as the seat.
        val plan = SeatPlan(m, 358f)
        assertEquals(listOf(true, false, true, false), plan.doors.map { it.left })
        val seat11 = plan.seats.first { it.id == "11A" }.box
        assertEquals(seat11.y, plan.doors.first().y, 0.01f)
        assertEquals(seat11.h, plan.doors.first().h, 0.01f)
        assertTrue(SeatPlan(a320, 358f).doors.isEmpty())
    }

    @Test
    fun exitsBesideSeats_edgeCases() {
        val exit = setOf(Mark.EXIT)
        // Letters edited after the exit was set: F is no longer by the wall, G was never marked.
        val base = SeatMap(sections = listOf(Section('Y', 10, 14, "ABC DEF")), marks = mapOf("12F" to exit))
        val wider = base.copy(sections = listOf(Section('Y', 10, 14, "ABC DEFG")))
        assertFalse(wider.exitBeside(12))
        assertTrue(SeatPlan(wider, 358f).doors.isEmpty())
        assertTrue(wider.normalized().marks.isEmpty())
        // …and the marked letter gone altogether.
        val narrower = SeatMap(sections = listOf(Section('Y', 10, 14, "ABC DE")), marks = mapOf("12F" to exit))
        assertTrue(narrower.normalized().marks.isEmpty())
        // A one-seat row: its seat is by the wall, the door in the left wall.
        val single = SeatMap(sections = listOf(Section('C', 1, 3, "A")), marks = mapOf("2A" to exit)).normalized()
        assertTrue(single.atWall(2, 'A'))
        assertTrue(single.exitBeside(2))
        assertEquals(listOf(true), SeatPlan(single, 358f).doors.map { it.left })
        // An exit beside a lavatory standing in a seat's place: kept, drawn, and the row is still an exit row.
        val lav = SeatMap(sections = listOf(Section('Y', 20, 25, "AC DEFG HK")))
            .withTaken("24A", Kind.LAVATORY).withMark("24A", Mark.EXIT, true).normalized()
        assertEquals(setOf(Mark.EXIT), lav.marksOf("24A"))
        assertEquals(Kind.LAVATORY, lav.taken["24A"])
        assertTrue(lav.exitBeside(24))
        assertEquals("Aisle · exit row", lav.describe(24, 'D'))
        assertEquals(1, SeatPlan(lav, 358f).doors.size)
        // Taking the lavatory away again keeps the exit; so does marking the seat missing and back.
        val back = lav.withTaken("24A", null)
        assertEquals(setOf(Mark.EXIT), back.marksOf("24A"))
        assertEquals(setOf(Mark.EXIT), back.withMark("24A", Mark.MISSING, true).withMark("24A", Mark.MISSING, false).marksOf("24A"))
        // A block half a row back: the door sits beside its seat, as low as the seat.
        val staggered = SeatMap(sections = listOf(Section('Y', 30, 34, "AC DEFG HK", halfBack = setOf(0, 2))), marks = mapOf("31A" to exit, "31K" to exit))
        val sp = SeatPlan(staggered, 358f)
        for (d in sp.doors) {
            val seat = sp.seats.first { it.id == if (d.left) "31A" else "31K" }.box
            assertEquals(seat.y, d.y, 0.01f)
        }
        assertTrue(sp.doors.first().y > sp.seats.first { it.id == "31D" }.box.y)
        // The upper deck's exits are drawn on the upper deck only.
        val decks = twoDecks.copy(marks = mapOf("3A" to exit, "3K" to exit)).normalized()
        assertTrue(SeatPlan(decks, 358f).doors.isEmpty())
        assertEquals(2, SeatPlan(decks, 358f, deck = UPPER).doors.size)
        assertEquals("Window and aisle · business · upper deck · exit row", decks.describe(3, 'A'))
        // Files: exits on a middle seat, on a skipped row's seat, and a lower-case seat.
        val json = JSONObject(
            """{"sections": [{"cabin": "Y", "rows": [10, 12], "seats": "ABC DEF"}, {"cabin": "Y", "rows": [14, 15], "seats": "ABC DEF"}],
               "marks": [{"seat": "11B", "marks": ["exit"]}, {"seat": "13A", "marks": ["exit"]}, {"seat": "14a", "marks": ["exit"]}]}"""
        )
        assertEquals(mapOf("14A" to exit), SeatMaps.fromJson(json)!!.marks)
        // Only exits beside seats: the map still has exits.
        assertTrue(SeatMaps.fromJson(json)!!.hasExits)
        // Both kinds on one row: an exit row with extra legroom.
        val both = a320.copy(marks = mapOf("11A" to exit)).normalized()
        assertEquals("Window · exit row, extra legroom, behind an exit", both.describe(11, 'A'))
        // Backups keep them.
        runBlocking {
            val scratch = File("build/tmp/backup-test").apply { mkdirs() }
            val file = File.createTempFile("exits", ".zip", scratch)
            try {
                val m = lav.copy(id = 3)
                file.outputStream().use { Backup.write(it, emptyList(), emptyList(), "test", seatMaps = listOf(m)) }
                Backup.open(file).use { assertEquals(listOf(m.normalized()), it.seatMaps) }
            } finally {
                file.delete()
            }
        }
    }

    @Test
    fun theDrawing_spreadsRoomierCabins_andDrawsEachDeck() {
        val main = SeatPlan(twoDecks, 358f)
        val economy = main.seats.filter { it.row == 10 }
        assertEquals(10, economy.size)
        assertEquals(main.fx + SeatPlan.SIDE, economy.first().box.x, 0.01f)
        assertEquals(main.fx + main.fw - SeatPlan.SIDE, economy.last().box.right, 0.01f)
        assertEquals(18f, economy.first().box.w, 0.01f)
        assertFalse(main.roundBack)
        assertEquals(2, main.tailplane.size)
        // Business 1-2-1 in a 3-4-3 fuselage: seats as wide as business grows, the window seats by the walls.
        val wide = SeatPlan(twoDecks.copy(sections = twoDecks.sections.map { it.copy(deck = MAIN) }), 358f)
        val business = wide.seats.filter { it.row == 1 }
        assertEquals(SeatPlan.MAX_WIDTHS.getValue('C'), business.first().box.w, 0.01f)
        assertEquals(wide.fx + SeatPlan.SIDE, business.first().box.x, 0.01f)
        assertEquals(wide.fx + wide.fw - SeatPlan.SIDE, business.last().box.right, 0.01f)
        assertTrue(business.first().box.h > SeatPlan.size('C').second)
        // The upper deck: its own rows and wing, a round back and no tailplane.
        val upper = SeatPlan(twoDecks, 358f, deck = UPPER)
        assertEquals((1..5).toSet(), upper.seats.map { it.row }.toSet())
        assertTrue(upper.roundBack)
        assertTrue(upper.tailplane.isEmpty())
        assertEquals(4, upper.wings.size)
        assertEquals(listOf(BACK), upper.placed.map { it.before })
        assertTrue(upper.fw < main.fw)
        // An A380's upper deck is as wide as its usual 2-4-2 economy, its business seats growing into it; no rule for others.
        val a380 = SeatPlan(twoDecks, 358f, deck = UPPER, typeCode = "A388")
        assertEquals(SeatPlan.sectionWidth(Section('Y', 1, 1, "AC DEFG HK")) + 2 * SeatPlan.SIDE, a380.fw, 0.01f)
        assertTrue(a380.seats.first().box.w > upper.seats.first().box.w)
        assertEquals(upper.fw, SeatPlan(twoDecks, 358f, deck = UPPER, typeCode = "B789").fw, 0.01f)
    }

    @Test
    fun aBackup_keepsSeatMapsAndWhichAircraftUseThem() {
        runBlocking {
            val scratch = File("build/tmp/backup-test").apply { mkdirs() }
            val file = File.createTempFile("seatmaps", ".zip", scratch)
            val map = a320.copy(id = 7)
            val decks = twoDecks.copy(id = 8)
            val one = Aircraft(5, "N123AB", typeCode = "A320", seatMapId = 7)
            val two = Aircraft(6, "N123AC", typeCode = "A320", seatMapId = 7)
            val three = Aircraft(7, "N123AD", typeCode = "A388", seatMapId = 8)
            try {
                file.outputStream().use {
                    Backup.write(
                        it, emptyList(), emptyList(), "test", aircraft = listOf(one, two, three).map { a -> Backup.AircraftEntry(a) },
                        seatMaps = listOf(map, decks),
                    )
                }
                Backup.open(file).use { archive ->
                    assertEquals(listOf(one, two, three), archive.aircraft)
                    assertEquals(listOf(map.normalized(), decks.normalized()), archive.seatMaps)
                }
            } finally {
                file.delete()
            }
        }
    }
}
