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
import pl.u8cat.arctern.data.SeatMap.Cells
import pl.u8cat.arctern.data.SeatMap.Companion.CELL
import pl.u8cat.arctern.data.SeatMap.Companion.MAIN
import pl.u8cat.arctern.data.SeatMap.Companion.UPPER
import pl.u8cat.arctern.data.SeatMap.Deck
import pl.u8cat.arctern.data.SeatMap.Door
import pl.u8cat.arctern.data.SeatMap.Facility
import pl.u8cat.arctern.data.SeatMap.Kind
import pl.u8cat.arctern.data.SeatMap.Mark
import pl.u8cat.arctern.data.SeatMap.Seat
import pl.u8cat.arctern.data.SeatMapRow
import pl.u8cat.arctern.data.SeatMapRows
import pl.u8cat.arctern.data.SeatMapWithParts
import pl.u8cat.arctern.legacy.OldSeatMap
import pl.u8cat.arctern.legacy.Regrid
import pl.u8cat.arctern.util.Backup
import pl.u8cat.arctern.util.SeatEdits
import pl.u8cat.arctern.util.SeatMaps
import pl.u8cat.arctern.util.SeatPlan
import java.io.File

/** Seat maps on their grid: what they hold, how seats are described, edits, files and backups, old maps, new maps' cabins, and the drawing. */
class SeatMapTest {

    /** A row of seats: [letters] ("ABC DEF") from cell [x] across, at cell [y], each [w] × [h] cells, aisles [aisle] cells. */
    private fun row(n: Int, letters: String, y: Int, cabin: Char = 'Y', x: Int = 3, w: Int = 3, h: Int = 4, aisle: Int = 3): List<Seat> {
        var cx = x
        return letters.split(' ').flatMapIndexed { b, block ->
            if (b > 0) cx += aisle
            block.map { l -> Seat(n, l, cabin, cx, y, w, h).also { cx += w } }
        }
    }

    private fun box(kind: Kind, x: Int, y: Int, w: Int, h: Int) = Facility(kind, listOf(Cells(x, y, w, h)))

    /** [m] with every position and size [k] times as large: a map drawn in tens of cm, in cm. */
    private fun scaled(m: SeatMap, k: Int = 10): SeatMap {
        fun d(x: Deck) = x.copy(
            width = x.width * k, length = x.length * k,
            seats = x.seats.map { it.copy(x = it.x * k, y = it.y * k, w = it.w * k, h = it.h * k) },
            facilities = x.facilities.map { f -> f.copy(boxes = f.boxes.map { Cells(it.x * k, it.y * k, it.w * k, it.h * k) }) },
            doors = x.doors.map { it.copy(y = it.y * k, h = it.h * k) },
            wing = x.wing?.let { (it.first * k)..(it.last * k) }, tail = x.tail?.let { it.copy(from = it.from * k) },
            nose = x.nose?.let { it.copy(to = it.to * k) },
        )
        return m.copy(main = d(m.main), upper = m.upper?.let(::d))
    }

    /**
     * A made-up A320, 27 cells across: at the front a lavatory and a galley with doors; business 2-2 in rows 1–3,
     * economy 3-3 in 4–12 (exits beside row 11, row 12 a cell further back) and 14–29 (no 29D); before row 14 a lavatory
     * over A–C with a bassinet hanging in front of it; lavatories at the back.
     */
    private val a320: SeatMap = run {
        val seats = mutableListOf<Seat>()
        for (r in 1..3) seats += row(r, "AC DF", 5 + (r - 1) * 6, 'C', x = 2, w = 5, h = 6)
        for (r in 4..11) seats += row(r, "ABC DEF", 23 + (r - 4) * 4)
        seats += row(12, "ABC DEF", 56).map { if (it.letter == 'F') it.copy(marks = setOf(Mark.NO_RECLINE)) else it }
        for (r in 14..29) seats += row(r, "ABC DEF", 67 + (r - 14) * 4)
        SeatMap(
            main = Deck(
                27, 136, seats.filter { it.label != "29D" },
                listOf(
                    box(Kind.LAVATORY, 0, 0, 9, 5), box(Kind.GALLEY, 15, 0, 12, 5), box(Kind.LAVATORY, 3, 60, 9, 5), box(Kind.BASSINET, 3, 65, 9, 2),
                    box(Kind.LAVATORY, 3, 131, 9, 5), box(Kind.LAVATORY, 15, 131, 9, 5),
                ),
                listOf(Door(false, 0, 5), Door(true, 0, 5), Door(false, 51, 4), Door(true, 51, 4)),
                wing = 40..80,
            ),
        )
    }

    /** A made-up double-decker: economy 3-4-3 on the main deck, business 1-2-1 upstairs with stairs at its back. */
    private val twoDecks = SeatMap(
        main = Deck(42, 140, (10..40).flatMap { row(it, "ABC DEFG HJK", (it - 10) * 4, x = 3) }, wing = 40..90),
        upper = Deck(30, 50, (1..5).flatMap { row(it, "A EF K", (it - 1) * 6, 'C', x = 3, w = 5, h = 6, aisle = 4) }, listOf(box(Kind.STAIRS, 12, 40, 6, 5)), wing = 12..30),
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
    fun countsLeaveOutBlockedSeats() {
        assertEquals(mapOf('C' to 12, 'Y' to 149), a320.counts)
        assertEquals("C12 Y149", a320.seatsText)
        val blocked = a320.copy(main = SeatEdits.changed(a320.main, setOf("4A", "4B")) { it.copy(marks = setOf(Mark.BLOCKED)) })
        assertEquals("C12 Y147", blocked.seatsText)
        assertEquals(161, a320.total)
        assertEquals(mapOf('C' to 20, 'Y' to 310), twoDecks.counts)
        assertTrue(a320.hasExits)
        assertFalse(twoDecks.hasExits)
    }

    @Test
    fun seatsAreDescribedByWhereTheySit() {
        // In cm, as the app's cells are.
        val a320 = scaled(a320)
        val twoDecks = scaled(twoDecks)
        assertEquals("Window · business · behind a lavatory", a320.describe(1, 'A'))
        assertEquals("Aisle · business · behind a galley", a320.describe(1, 'D'))
        assertEquals("Middle", a320.describe(5, 'B'))
        assertEquals("Window · exit row", a320.describe(11, 'A'))
        assertEquals("Window", a320.describe(12, 'A')) // a cell (10 cm) more floor, but not marked extra legroom
        assertEquals("Window · doesn't recline", a320.describe(12, 'F'))
        assertEquals("Window · behind a lavatory, bassinet position", a320.describe(14, 'A'))
        // 29D isn't there: 29E is by the aisle, and the map hasn't 29D.
        assertEquals(SeatMap.Position.AISLE, a320.position(29, 'E'))
        assertNull(a320.describe(29, 'D'))
        assertEquals("Window and aisle · business · upper deck", twoDecks.describe(1, 'A'))
        assertTrue(a320.besideWing(10, 'A'))
        assertFalse(a320.besideWing(20, 'A'))
        // Behind a partition across its cells' front edge, the open floor aside.
        val parted = a320.copy(main = a320.main.copy(facilities = a320.main.facilities + Facility(Kind.CURTAIN, listOf(Cells(0, 230, 270, 0)))))
        assertEquals("Window · behind a curtain", parted.describe(4, 'A'))
        // An ottoman ahead is a footrest, nothing to sit behind; a galley in its place is.
        assertEquals(Kind.OTTOMAN, Kind.of("ottoman"))
        fun ahead(kind: Kind) = scaled(SeatMap(main = Deck(27, 30, row(1, "ABC DEF", 4), facilities = listOf(Facility(kind, listOf(Cells(0, 2, 27, 2))))))).describe(1, 'A')!!
        assertFalse(ahead(Kind.OTTOMAN), "behind" in ahead(Kind.OTTOMAN))
        assertTrue(ahead(Kind.GALLEY), "behind a galley" in ahead(Kind.GALLEY))
        // Behind an exit: a door in the walls of the floor in front of a row marked extra legroom. Floor ahead alone, as
        // row 3's, is no extra legroom.
        val rows = listOf(0, 8, 14, 18, 22).flatMapIndexed { i, y -> row(i + 1, "ABC DEF", y) }
        val exit = scaled(SeatMap(main = Deck(27, 30, rows, doors = listOf(Door(false, 4, 4)))))
        assertEquals("Window", exit.describe(2, 'A'))
        assertEquals("Window", exit.describe(3, 'A'))
        val marked = exit.copy(main = SeatEdits.changed(exit.main, setOf("2A", "3A", "4A")) { it.copy(marks = setOf(Mark.EXTRA_LEGROOM)) })
        assertEquals("Window · extra legroom, behind an exit", marked.describe(2, 'A'))
        assertEquals("Window · extra legroom", marked.describe(3, 'A'))
        assertEquals("Window · extra legroom", marked.describe(4, 'A')) // no floor ahead of it
        assertEquals("Window", marked.describe(1, 'A'))
    }

    @Test
    fun normalizedKeepsWhatFitsOnTheDeck() {
        val seats = row(1, "ABC DEF", 0) + Seat(1, 'A', 'Y', 3, 10, 3, 4) + Seat(2, 'A', 'Y', 4, 1, 3, 4) + Seat(3, 'A', 'Y', 38, 0, 3, 4) +
            Seat(4, 'A', 'X', 3, 20, 3, 4) + Seat(5, 'a', 'Y', 3, 30, 3, 4).copy(angle = 90)
        val m = SeatMap(
            main = Deck(
                40, 40, seats,
                listOf(
                    box(Kind.GALLEY, 3, 2, 3, 3), // over 1A
                    box(Kind.GALLEY, 0, 10, 4, 2), box(Kind.GALLEY, 10, 10, 4, 2), // apart: two galleys
                    Facility(Kind.PARTITION, listOf(Cells(0, 4, 27, 0))), box(Kind.PARTITION, 0, 5, 2, 2), // a partition only as a line
                    Facility(Kind.LAVATORY, listOf(Cells(0, 12, 0, 3))),
                ),
                listOf(Door(false, 8, 4), Door(false, 10, 4), Door(true, 38, 6), Door(true, 5, 0)),
                wing = -5..60, tail = SeatMap.Taper(30, 0.1f),
            ),
            airline = " Example Air ", typeCode = "a320 ",
        ).normalized()
        // 1A only once, 2A over it, 3A past the wall and cabin X gone; 5A a capital, turned 60 at the most.
        assertEquals(listOf("1A", "1B", "1C", "1D", "1E", "1F", "5A"), m.main.seats.map { it.label })
        assertEquals(60, m.main.seats.last().angle)
        assertEquals(listOf(Kind.GALLEY, Kind.GALLEY, Kind.PARTITION), m.main.facilities.map { it.kind })
        assertEquals(listOf(Door(false, 8, 6), Door(true, 38, 2)), m.main.doors)
        assertEquals(0..39, m.main.wing)
        assertEquals(SeatMap.Taper(30, 0.3f), m.main.tail)
        // A nose within the deck, its width within bounds; one reaching its back goes.
        assertEquals(SeatMap.Nose(20, 0.3f), m.copy(main = m.main.copy(nose = SeatMap.Nose(20, 0.1f))).normalized().main.nose)
        assertNull(m.copy(main = m.main.copy(nose = SeatMap.Nose(40, 0.8f))).normalized().main.nose)
        assertEquals("Example Air", m.airline)
        assertEquals("A320", m.typeCode)
        assertEquals("A seat map needs at least one seat.", SeatMap().problem())
        assertNull(m.problem())
        // A facility's boxes stand apart when they don't join.
        assertEquals(2, SeatMap.parts(listOf(Cells(0, 0, 2, 2), Cells(3, 0, 2, 2))).size)
        assertEquals(1, SeatMap.parts(listOf(Cells(0, 0, 2, 2), Cells(2, 1, 2, 2))).size)
        assertEquals(1, SeatMap.parts(listOf(Cells(0, 0, 2, 2), Cells(2, 0, 0, 4))).size) // a line touching it
    }

    @Test
    fun aSeatMapFile_roundTrips_withoutTheRegistration() {
        val plane = Aircraft(1, "N123AB", model = "Airbus A320-214", typeCode = "A320", airline = "Example Air")
        val text = SeatMaps.fileText(a320, plane)
        assertFalse(text.contains("N123AB"))
        assertEquals(2, JSONObject(text).getInt("version"))
        // A row's seats together, each its letter and the cell it starts at.
        val rows = JSONObject(text).getJSONObject("seatMap").getJSONArray("decks").getJSONObject(0).getJSONArray("rows")
        assertEquals("A2 C7 D15 F20", rows.getJSONObject(0).getString("seats"))
        val read = SeatMaps.readFile(text) as SeatMaps.Read.Ok
        assertEquals(a320.normalized().copy(airline = "Example Air", typeCode = "A320"), read.map) // of the file's airline and type
        assertEquals("Example Air · Airbus A320-214", read.from)
        assertEquals("Example Air A320 seat map.json", SeatMaps.fileName(a320, plane))
        assertEquals("A_B A320 seat map.json", SeatMaps.fileName(a320, plane.copy(airline = "A/B")))
        val b744 = twoDecks.copy(airline = "Other Air", name = "B744A", typeCode = "B744")
        assertEquals(b744.normalized(), (SeatMaps.readFile(SeatMaps.fileText(b744, plane)) as SeatMaps.Read.Ok).map)
        assertTrue(SeatMaps.readFile("{}") is SeatMaps.Read.Failed)
        assertTrue(SeatMaps.readFile("not json") is SeatMaps.Read.Failed)
        val newer = JSONObject(text).put("version", SeatMaps.FILE_VERSION + 1).toString()
        assertTrue((SeatMaps.readFile(newer) as SeatMaps.Read.Failed).message.contains("newer"))
        // What it doesn't know or can't read is left out: a kind, a box that isn't four numbers.
        val unknown = JSONObject(text).apply {
            val facilities = getJSONObject("seatMap").getJSONArray("decks").getJSONObject(0).getJSONArray("facilities")
            facilities.put(JSONObject().put("kind", "spa").put("boxes", org.json.JSONArray().put(org.json.JSONArray("[0, 70, 2, 2]"))))
            facilities.put(JSONObject().put("kind", "closet").put("boxes", org.json.JSONArray().put(org.json.JSONArray("[0, 70]"))))
        }.toString()
        assertEquals(a320.normalized().copy(airline = "Example Air", typeCode = "A320"), (SeatMaps.readFile(unknown) as SeatMaps.Read.Ok).map)
        // Turned, backward and marked seats, the wing's shape, a taper and a nose are kept.
        val more = a320.copy(
            main = SeatEdits.changed(a320.main, setOf("1A", "2A")) { it.copy(angle = -30, facesBack = true, marks = setOf(Mark.BLOCKED)) }
                .copy(tail = SeatMap.Taper(120, 0.75f), nose = SeatMap.Nose(30, 0.8f)),
            wingShape = SeatMap.WingShape(27.5f, 0f),
        )
        assertEquals(more.normalized(), SeatMaps.fromJson(SeatMaps.toJson(more)))
    }

    @Test
    fun aMapIsKeptAsItsRows() {
        val m = twoDecks.copy(
            main = twoDecks.main.copy(
                seats = SeatEdits.changed(twoDecks.main, setOf("10A")) { it.copy(marks = setOf(Mark.NO_WINDOW, Mark.BLOCKED), angle = 15, facesBack = true) }.seats,
                facilities = listOf(box(Kind.GALLEY, 0, 125, 42, 5), Facility(Kind.CURTAIN, listOf(Cells(3, 124, 10, 0)))),
                doors = listOf(Door(true, 125, 5)), tail = SeatMap.Taper(110, 0.8f), nose = SeatMap.Nose(40, 0.75f),
            ),
            airline = "Example Air", name = "B744A", typeCode = "B744", wingShape = SeatMap.WingShape(37f, 5f),
        ).normalized()
        val r = SeatMapRows.of(9, m)
        val back = SeatMapWithParts(SeatMapRow(9, m.airline, m.name, m.typeCode, 37f, 5f), r.decks, r.seats, r.marks, r.facilities, r.boxes, r.doors).toSeatMap()
        assertEquals(m.copy(id = 9), back)
        assertEquals(listOf(MAIN, UPPER), r.decks.map { it.deck })
        assertEquals(setOf(Kind.GALLEY.key, Kind.CURTAIN.key, Kind.STAIRS.key), r.facilities.map { it.kind }.toSet())
    }

    @Test
    fun mapsAreNamed() {
        val ek = SeatMap(main = Deck(seats = row(1, "AB", 0)), airline = "Emirates", name = "A388A")
        assertEquals("Emirates A388A", ek.label)
        assertEquals("", a320.label)
        assertEquals("A388B", SeatMaps.defaultName("A388", "Airbus A380-861", "emirates", listOf(ek)))
        assertEquals("A388A", SeatMaps.defaultName("A388", "", "Qantas", listOf(ek)))
        assertEquals("Boeing 777A", SeatMaps.defaultName("", "Boeing 777", "", emptyList()))
        assertEquals("Seat map A", SeatMaps.defaultName("", "", "", emptyList()))
        val plane = Aircraft(5, "A6-ABC", airlineCode = "EK")
        val flown = Flight(id = "1", flightDate = 1_000, airlineName = "Emirates", aircraftId = 5)
        assertEquals("Emirates", SeatMaps.defaultAirline(plane, listOf(flown)))
        assertEquals("Example Air", SeatMaps.defaultAirline(plane.copy(airline = "Example Air"), listOf(flown)))
        assertEquals("EK", SeatMaps.defaultAirline(plane, emptyList()))
        // A map from before names is titled by its aircraft's airline and type, never its registration.
        assertEquals("Emirates A388A", SeatMaps.title(ek, plane, emptyList(), null))
        assertEquals("Emirates A388", SeatMaps.title(a320, plane, listOf(flown.copy(aircraftType = "A388")), null))
        assertEquals("Seat map", SeatMaps.title(a320, Aircraft(6, "A6-XYZ"), emptyList(), null))
    }

    @Test
    fun aSeatMapPackage_addsNewMaps_andReplacesTheUsersOnlyWhenAsked() {
        val mine = listOf(
            SeatMap(id = 5, main = Deck(seats = row(1, "AB", 0)), airline = "Example Air", name = "320A"),
            SeatMap(id = 6, main = Deck(seats = row(1, "AB", 0)), airline = "Example Air", name = "321A"),
            SeatMap(id = 7, main = Deck(seats = row(1, "ABC", 0)), airline = "Other Air", name = "Mine"),
        )
        val pack = listOf(
            SeatMap(main = Deck(seats = row(1, "AB", 0)), airline = "example air", name = "320a "), // the same as the user's
            SeatMap(main = Deck(seats = row(1, "ABC", 0)), airline = "Example Air", name = "321A", typeCode = "A321"), // differs
            SeatMap(main = Deck(seats = row(1, "AB", 0)), airline = "Example Air", name = "319A"), // new
            SeatMap(main = Deck(seats = row(2, "AB", 0)), airline = "Example Air", name = "319a"), // a second of a name
            SeatMap(main = Deck(), airline = "Example Air", name = "Empty"), // no seat
            SeatMap(main = Deck(seats = row(1, "AB", 0)), airline = "Example Air", typeCode = "A20N"), // named as a new map
            SeatMap(main = Deck(seats = row(3, "AB", 0)), airline = "Example Air", name = "321A"), // the user's taken already
        )
        val added = SeatMaps.planPack(pack, mine, replace = false)
        assertEquals(listOf("319A", "A20NA"), added.added.map { it.name })
        assertTrue(added.added.all { it.id == 0L })
        assertTrue(added.replaced.isEmpty())
        assertEquals(1, added.same)
        assertEquals(1, added.kept)
        assertEquals(3, added.skipped)

        val replaced = SeatMaps.planPack(pack, mine, replace = true)
        assertEquals(listOf("319A", "A20NA"), replaced.added.map { it.name })
        assertEquals(1, replaced.same)
        assertEquals(0, replaced.kept)
        // The package's map in place of the user's: its id, airline and name kept, the package's seats and type.
        val instead = replaced.replaced.single()
        assertEquals(6L, instead.id)
        assertEquals(3, instead.total)
        assertEquals("Example Air 321A", instead.label)
        assertEquals("A321", instead.typeCode)
        // Nothing of the user's is touched when the package has none of their names.
        assertTrue(SeatMaps.planPack(pack.drop(2), mine.take(0), replace = true).replaced.isEmpty())
    }

    @Test
    fun aMapStandsOnItsOwn_withItsAirlineTypeAndName() {
        val map = a320.copy(airline = "Example Air", name = "Short", typeCode = "a20n")
        val back = SeatMaps.fromJson(SeatMaps.toJson(map))!!
        assertEquals("A20N", back.typeCode)
        assertEquals("Example Air Short", SeatMaps.title(back, null, emptyList(), null))
        assertEquals("Example Air A20N", SeatMaps.title(back.copy(name = ""), null, emptyList(), null))
        val plane = Aircraft(1, "N123AB", typeCode = "A320", seatMapId = 3)
        assertEquals("A20N", SeatMaps.typeOf(back, listOf(plane), emptyList(), null))
        assertEquals("A320", SeatMaps.typeOf(a320, listOf(Aircraft(2, "N123AC"), plane), emptyList(), null))
        assertEquals("Example Air A20N seat map.json", SeatMaps.fileName(back.copy(name = ""), null))
        assertEquals(back, (SeatMaps.readFile(SeatMaps.fileText(back, null)) as SeatMaps.Read.Ok).map)
        val maps = listOf(back.copy(id = 1), back.copy(id = 2, name = "Short 2"), a320.copy(id = 3, airline = "Other", name = "Long"))
        assertEquals(2L, SeatMaps.withName(" example air", "short 2 ", maps)?.id)
        assertNull(SeatMaps.withName("Example Air", "Short", maps, except = 1))
        assertEquals("Short 3", SeatMaps.freeName("example air", "Short", maps))
        assertEquals("Long 2", SeatMaps.freeName("Other", "Long", maps))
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
        assertEquals("B77W", SeatMaps.typeCode(plane, listOf(older, newer), null))
        assertEquals("A359", SeatMaps.typeCode(plane.copy(typeCode = "A359"), listOf(older, newer), ref))
        assertEquals("", SeatMaps.typeCode(plane, listOf(other), ref))
        // So its new map starts as an A380's: business upstairs.
        val typed = plane.copy(typeCode = SeatMaps.typeCode(plane, listOf(newer), ref), seats = "C76 Y400")
        assertEquals(setOf('C'), SeatMaps.templates(typed).first().map.upper!!.seats.map { it.cabin }.toSet())
    }

    @Test
    fun seatsAreEditedManyAtOnce() {
        val d = a320.main
        // Moved a cell at a time, while there is room.
        val rows4 = d.seats.filter { it.row == 4 }.map { it.label }.toSet()
        assertNull(SeatEdits.moved(d, rows4, 0, -2)) // into row 3's seats (a cell into the room behind them is free)
        assertNull(SeatEdits.moved(d, rows4, -4, 0)) // past the wall
        val left = SeatEdits.moved(d, setOf("4A", "4B", "4C"), -1, 0)!!
        assertEquals(2, left.seats.first { it.label == "4A" }.x)
        assertNull(SeatEdits.resized(d, setOf("4A"), 6, null)) // into 4B's seat (into the room beside it is free)
        assertEquals(5, SeatEdits.resized(d, setOf("12F"), null, 5)!!.seats.first { it.label == "12F" }.h)
        // The seats between two, in the box they make.
        val a = d.seats.first { it.label == "5B" }
        val b = d.seats.first { it.label == "7E" }
        assertEquals(setOf("5B", "5C", "5D", "5E", "6B", "6C", "6D", "6E", "7B", "7C", "7D", "7E"), SeatEdits.between(d, a, b))
        // Renumbered: refused onto other seats' numbers.
        assertNull(SeatEdits.renumbered(a320, MAIN, rows4, 1))
        val r12 = d.seats.filter { it.row == 12 }.map { it.label }.toSet()
        assertEquals(setOf(13), SeatEdits.renumbered(a320, MAIN, r12, 1)!!.main.seats.filter { it.y == 56 }.map { it.row }.toSet())
        assertNull(SeatEdits.relettered(a320, MAIN, "4A", 'B'))
        assertEquals("4G", SeatEdits.relettered(a320, MAIN, "4A", 'g')!!.main.seats.first { it.y == 23 && it.x == 3 }.label)
        // Copied behind: as many rows on, as far back as they reach; refused onto other seats.
        assertNull(SeatEdits.copiedBehind(a320, MAIN, r12)) // onto the lavatory before row 14
        val last = d.seats.filter { it.row == 29 }.map { it.label }.toSet()
        val (copied, labels) = SeatEdits.copiedBehind(a320.copy(main = d.copy(facilities = d.facilities.take(4))), MAIN, last)!!
        assertEquals(setOf("30A", "30B", "30C", "30E", "30F"), labels)
        assertEquals(131, copied.main.seats.first { it.label == "30A" }.y)
        // Taken away.
        assertEquals(d.seats.size - 6, SeatEdits.removed(d, rows4).seats.size)
    }

    @Test
    fun rowsAreAddedCentredBehindWhatThereIs() {
        val empty = SeatMap(main = Deck(370, 80))
        val (m, added) = SeatEdits.addRows(empty, MAIN, SeatEdits.Rows('Y', "ABC DEF", 11, 4, 50, 80, 50), null)!!
        assertEquals(listOf(11, 12, 14, 15), m.main.rows) // no row 13
        assertEquals(24, added.size)
        assertEquals(10, m.main.seats.first { it.label == "11A" }.x) // (370 − 350) / 2
        assertEquals(210, m.main.seats.first { it.label == "11D" }.x)
        assertEquals(320, m.main.length) // longer to hold them
        // Behind what there is, and refused onto taken numbers; a wider deck when the rows need it.
        val (more, _) = SeatEdits.addRows(m, MAIN, SeatEdits.Rows('Y', "ABC DEFG HJK", 16, 1, 50, 80, 50), null)!!
        assertEquals(620, more.main.width) // 600 and 10 at each side
        assertEquals(320, more.main.seats.first { it.label == "16A" }.y)
        assertEquals(135, more.main.seats.first { it.label == "11A" }.x) // what was there, moved to the middle
        assertNull(SeatEdits.addRows(m, MAIN, SeatEdits.Rows('Y', "AB", 12, 1, 50, 80, 50), null))
        assertNull(SeatEdits.addRows(m, MAIN, SeatEdits.Rows('Y', "AB", 40, 1, 50, 80, 50), 20)) // over row 11
    }

    @Test
    fun facilitiesStandOnFreeCells_andGrowByJoinedOnes() {
        val d = a320.main
        assertNull(SeatEdits.withFacility(d, Kind.GALLEY, Cells(0, 5, 4, 2))) // over 1A (its seat, not only the room beside it)
        val galley = SeatEdits.withFacility(d, Kind.CLOSET, Cells(9, 0, 6, 5))!!
        val index = galley.facilities.lastIndex
        assertNull(SeatEdits.withBox(galley, index, Cells(20, 20, 1, 1))) // apart from it
        assertNotNull(SeatEdits.withBox(galley, index, Cells(12, 5, 2, 2)))
        // A partition is a line and may run along seats.
        assertNotNull(SeatEdits.withFacility(d, Kind.PARTITION, Cells(0, 23, 27, 0)))
        assertEquals(Cells(2, 3, 4, 5), SeatEdits.box(5 to 7, 2 to 3))
    }

    @Test
    fun theDecksRoom_growsAndShrinksAtEachSide() {
        val d = scaled(a320).main
        assertEquals(listOf(0, 0, 0, 0), SeatEdits.margins(d))
        assertNull(SeatEdits.withMargin(d, 0, -1))
        val wider = SeatEdits.withMargin(d, 0, 20)!!
        assertEquals(290, wider.width)
        assertEquals(50, wider.seats.first { it.label == "4A" }.x)
        val longer = SeatEdits.withMargin(d, 2, 30)!!
        assertEquals(1390, longer.length)
        assertEquals(260, longer.seats.first { it.label == "4A" }.y)
        assertEquals(Door(false, 540, 40), longer.doors.first { it.y > 30 && !it.right })
        assertEquals(430..830, longer.wing)
    }

    @Test
    fun theDrawing_putsEachCellInPlace() {
        val plan = SeatPlan(a320, 390f)
        assertEquals(27 * CELL, plan.fw, 0.01f)
        assertEquals((390f - plan.fw) / 2f, plan.fx, 0.01f)
        assertEquals(plan.nose + 136 * CELL, plan.cabinEnd, 0.01f)
        val s = plan.seats.first { it.id == "4A" }
        assertEquals(plan.x(3), s.cells.x, 0.01f)
        assertEquals(plan.y(23), s.cells.y, 0.01f)
        assertEquals(plan.x(3) + SeatPlan.GAP / 2f, s.box.x, 0.01f)
        assertEquals(4 * CELL - SeatPlan.ROW_GAP, s.box.h, 0.01f)
        // Each column's letter on its first seat, again where the column ahead had another letter.
        fun labelled(id: String) = plan.seats.first { it.id == id }.labelled
        assertTrue(labelled("1A"))
        assertTrue(labelled("4A")) // behind business: another cabin
        assertFalse(labelled("5A"))
        assertFalse(labelled("14A")) // as row 12's
        // Row numbers beside their seats; the cabins' runs.
        assertEquals(plan.y(23) + (4 * CELL - SeatPlan.ROW_GAP) / 2f, plan.rowLabels.first { it.row == 4 }.centerY, 0.01f)
        assertEquals(listOf('C', 'Y'), plan.runs.map { it.cabin })
        // Doors beside seats, with small signs, and at the front, with big ones.
        assertEquals(listOf(false, false, true, true), plan.doors.map { it.beside })
        assertEquals(11, plan.doors.last().row)
        // The wing over its cells; a facility at its cells, 1 inside them.
        assertEquals(plan.y(40), plan.wings.first().first().y, 0.01f)
        val lav = plan.shapes.first { it.kind == Kind.LAVATORY }.rects.single()
        assertEquals(plan.x(0) + 1f, lav.x, 0.01f)
        assertEquals(plan.cellAt(plan.x(3) + 0.1f, plan.y(23) + 0.1f), 3 to 23)
        assertNull(plan.cellAt(plan.fx - 1f, plan.y(23)))
        assertEquals("4A", plan.seatAt(plan.x(4), plan.y(24))?.id)
    }

    @Test
    fun theCabinNarrowsAsItsTypeOrAsSet() {
        // An A320's tail and nose; straight walls without a type.
        val typed = SeatPlan(a320.copy(typeCode = "A320"), 390f)
        assertNotNull(typed.taperTop)
        assertNotNull(typed.noseEnd)
        assertTrue(typed.inset(typed.cabinEnd) > 1f)
        val plain = SeatPlan(a320, 390f)
        assertNull(plain.taperTop)
        assertEquals(0f, plain.inset(plain.cabinEnd), 0.01f)
        // Its own: from its cell, to its width at the back.
        val own = SeatPlan(a320.copy(main = a320.main.copy(tail = SeatMap.Taper(131, 0.8f))), 390f)
        assertEquals(own.y(131), own.taperTop!!, 0.01f)
        assertEquals(27 * CELL * 0.1f, own.inset(own.cabinEnd), 0.01f)
        // Its own nose: that share of its width at its front, the full width from its cell on, the type's put aside;
        // straight walls when it is the full width.
        val nosed = SeatPlan(a320.copy(typeCode = "A320", main = a320.main.copy(nose = SeatMap.Nose(40, 0.7f))), 390f)
        assertEquals(nosed.y(40), nosed.noseEnd!!, 0.01f)
        assertEquals(nosed.fw * 0.15f, nosed.inset(nosed.y(0)), 0.01f)
        assertEquals(0f, nosed.inset(nosed.y(40)), 0.01f)
        assertNull(SeatPlan(a320.copy(typeCode = "A320", main = a320.main.copy(nose = SeatMap.Nose(1, 1f))), 390f).noseEnd)
        // One the usual tip can't curve through smoothly brings the tip nearer, still through that width.
        val blunt = SeatPlan(a320.copy(main = a320.main.copy(nose = SeatMap.Nose(40, 0.6f))), 390f)
        assertTrue(blunt.nose < blunt.fw * 0.95f)
        assertEquals(blunt.fw * 0.2f, blunt.inset(blunt.y(0)), 0.01f)
        // An A380's and a 747's upper decks narrow at both ends too; a 777 has none.
        val upper = SeatPlan(twoDecks.copy(typeCode = "A388"), 420f, deck = UPPER)
        assertNotNull(upper.taperTop)
        assertNotNull(upper.noseEnd)
        val b747 = SeatPlan(twoDecks.copy(typeCode = "B744"), 420f, deck = UPPER)
        assertNotNull(b747.taperTop)
        assertNotNull(b747.noseEnd)
        val b777 = SeatPlan(twoDecks.copy(typeCode = "B77W"), 420f, deck = UPPER)
        assertNull(b777.taperTop)
        assertNull(b777.noseEnd)
    }

    @Test
    fun oldMapsArePutOnTheGridAsTheyWereDrawn() {
        // 0.1.5's model: business 2-2 in rows 1–3 and economy 3-3 behind it, places between rows.
        val doors = OldSeatMap.Line(doorLeft = true, doorRight = true)
        fun over(kind: OldSeatMap.Kind, before: Int, line: Int, from: Int, to: Int) =
            OldSeatMap.Facility(kind, (from..to).map { OldSeatMap.Spot.Square(MAIN, before, line, it) })
        val old = OldSeatMap(
            sections = listOf(OldSeatMap.Section('C', 1, 3, "AC DF"), OldSeatMap.Section('Y', 4, 12, "ABC DEF"), OldSeatMap.Section('Y', 14, 29, "ABC DEF")),
            places = listOf(
                OldSeatMap.Place(MAIN, OldSeatMap.FRONT, listOf(doors, OldSeatMap.Line())),
                OldSeatMap.Place(MAIN, 11, listOf(doors)),
                OldSeatMap.Place(MAIN, 14, listOf(OldSeatMap.Line(), OldSeatMap.Line())),
                OldSeatMap.Place(MAIN, OldSeatMap.BACK, listOf(OldSeatMap.Line())),
            ),
            marks = mapOf(
                "29D" to setOf(OldSeatMap.Mark.MISSING), "12F" to setOf(OldSeatMap.Mark.NO_RECLINE),
                "20A" to setOf(OldSeatMap.Mark.EXIT), "6C" to setOf(OldSeatMap.Mark.FACES_BACK),
            ),
            wing = 9..18,
            facilities = listOf(
                over(OldSeatMap.Kind.LAVATORY, OldSeatMap.FRONT, 0, 0, 1), over(OldSeatMap.Kind.GALLEY, OldSeatMap.FRONT, 1, 3, 4),
                over(OldSeatMap.Kind.LAVATORY, 14, 0, 0, 2), over(OldSeatMap.Kind.BASSINET, 14, 1, 0, 2),
                over(OldSeatMap.Kind.PARTITION, 11, 0, 0, 6), OldSeatMap.Facility(OldSeatMap.Kind.CLOSET, listOf(OldSeatMap.Spot.Seat("29E"))),
            ),
            legroom = mapOf(5 to 0.25f),
            airline = "Example Air", name = "320", typeCode = "A320",
        )
        val m = Regrid.convert(old)
        val d = m.main
        fun at(id: String) = d.seats.first { it.label == id }
        // An A320's cabin, 3.7 m: 370 cm; economy 50 wide from 10 beside the wall, business as wide as the row's room allows (75).
        assertEquals(370, d.width)
        assertEquals(10, at("1A").x)
        assertEquals(75, at("1A").w)
        assertEquals(100, at("1A").h)
        assertEquals(210, at("1D").x) // 10 + 2 × 75 + a 50 aisle
        assertEquals(10, at("4A").x)
        assertEquals(210, at("4D").x)
        // Lines 1 m deep with a lavatory or galley, 80 cm with doors, 40 with bassinets; extra legroom 20 (a quarter of 80).
        assertEquals(200, at("1A").y)
        assertEquals(500, at("4A").y)
        assertEquals(600, at("5A").y)
        assertEquals(1160, at("11A").y)
        assertEquals(at("11A").y - 80, d.doors.first { !it.right && it.h == 80 && it.y < at("11A").y }.y)
        assertEquals(at("12A").y + 80 + 100 + 40, at("14A").y)
        // Row 5's seats marked extra legroom; row 11's, behind the exit doors' line, are behind its partition.
        assertEquals(listOf(5), d.seats.filter { Mark.EXTRA_LEGROOM in it.marks }.map { it.row }.distinct())
        assertEquals("Window · behind a partition", m.describe(11, 'A'))
        // 29D isn't there; a closet stands in 29E's place; 12F's mark, 6C facing backward, an exit beside 20A.
        assertNull(d.seats.firstOrNull { it.label == "29D" || it.label == "29E" })
        assertEquals(Cells(at("29F").x - 50, at("29F").y, 50, 80), d.facilities.first { it.kind == Kind.CLOSET }.boxes.single())
        assertEquals(setOf(Mark.NO_RECLINE), at("12F").marks)
        assertTrue(at("6C").facesBack)
        assertTrue(d.doors.any { !it.right && it.y == at("20A").y && it.h == 80 })
        // A partition in the doors' line: a line at its front.
        assertEquals(Cells(0, at("11A").y - 80, 370, 0), d.facilities.first { it.kind == Kind.PARTITION }.boxes.single())
        // The wing from 50 cm before row 9 to 20 behind row 18's back; seats counted as before.
        assertEquals((at("9A").y - 50)..(at("18A").y + 99), d.wing)
        assertEquals("C12 Y148", m.seatsText)
        assertEquals("Example Air", m.airline)
        assertEquals("A320", m.typeCode)
    }

    @Test
    fun oldHalfRowsAnglesAndTables_onTheGrid() {
        // First class 1-2-1, the middle pair half a row back; business turned toward the aisle, side tables.
        val old = OldSeatMap(
            sections = listOf(
                OldSeatMap.Section('F', 1, 3, "A EF K", halfBack = setOf(1)),
                OldSeatMap.Section('C', 4, 5, "A EF K", angle = 30),
            ),
        )
        val d = Regrid.convert(old).main
        fun at(id: String) = d.seats.first { it.label == id }
        assertEquals(at("1A").y + 65, at("1E").y) // half of 130 cm
        assertEquals(30, at("4A").angle) // toward the aisle on its right
        assertEquals(-30, at("4K").angle)
        assertEquals(-30, at("4E").angle) // toward the aisle on its left
        assertEquals(30, at("4F").angle)
    }

    @Test
    fun oldFiles_areReadOntoTheGrid() {
        // A file of version 2 without `decks`: sections, places, facilities over spots, legroom.
        val v2 = JSONObject(
            """{"airline": "Example Air", "name": "320", "typeCode": "A320", "wing": [9, 18],
             "sections": [{"cabin": "C", "rows": [1, 3], "seats": "AC DF"}, {"cabin": "Y", "rows": [4, 20], "seats": "ABC DEF"}],
             "places": [{"before": "front", "lines": [{"doors": "both"}]}, {"before": 10, "lines": [{"doors": "both"}]}],
             "marks": [{"seat": "12F", "marks": ["noRecline"]}, {"seat": "20F", "marks": ["missing"]}],
             "facilities": [{"kind": "galley", "spots": [{"before": "front", "line": 0, "across": [3, 4]}]}],
             "legroom": [{"row": 4, "extra": 0.5}]}""",
        )
        val m = SeatMaps.fromJson(v2, 4)!!
        assertEquals(4L, m.id)
        assertEquals("C12 Y101", m.seatsText)
        assertEquals(setOf(Mark.NO_RECLINE), m.find(12, 'F')!!.second.marks)
        assertEquals(listOf(Kind.GALLEY), m.main.facilities.map { it.kind })
        assertEquals(4, m.main.doors.size)
        // And as the first 0.1.5 builds wrote it: `features` before rows instead of `places`.
        val first = JSONObject(
            """{"sections": [{"cabin": "Y", "rows": [1, 20], "seats": "ABC DEF"}],
             "features": [{"before": "front", "kind": "exit"}, {"before": "front", "kind": "galley"}, {"before": "back", "kind": "lavatory"}]}""",
        )
        val f = SeatMaps.fromJson(first)!!
        assertEquals("Y120", f.seatsText)
        assertEquals(listOf(Kind.GALLEY, Kind.LAVATORY, Kind.LAVATORY), f.main.facilities.map { it.kind })
        assertEquals("Middle · behind a galley", f.describe(1, 'E'))
    }

    @Test
    fun newMapsStartFromTheirSeatCounts() {
        val plane = Aircraft(1, "N123AB", typeCode = "A320", seats = "C12 Y150")
        val (counted, economy) = SeatMaps.templates(plane)
        assertEquals("Business and economy", counted.title)
        assertEquals("C12 Y150", counted.split)
        assertEquals("3 rows of 2-2, then 25 rows of 3-3; no row 13", counted.note)
        assertEquals("C12 Y150", counted.map.seatsText)
        assertEquals(listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 14), counted.map.main.rows.take(13))
        assertTrue(counted.map.main.doors.isNotEmpty())
        assertNotNull(counted.map.main.wing)
        assertEquals("All economy", economy.title)
        assertEquals("Y162", economy.split)
        // A part row: the last row of the cabin keeps only the seats its count leaves.
        val odd = SeatMaps.templates(plane.copy(seats = "Y159")).single()
        assertEquals("Y159", odd.split)
        assertEquals(listOf('A', 'B', 'C'), odd.map.main.seats.filter { it.row == 28 }.map { it.letter })
        // An A380's business upstairs.
        val (a380, a380Economy) = SeatMaps.templates(plane.copy(typeCode = "A388", seats = "F8 C78 W52 Y371"))
        assertEquals("F8 C78 W52 Y371", a380.split)
        assertEquals(78, a380.map.upper!!.seats.size)
        assertNull(a380Economy.map.upper)
        assertEquals("ABC DEF", SeatMaps.usual("A319").economy)
        assertEquals("ABC DEF GHK", SeatMaps.usual("B789").economy)
        assertEquals(10, SeatMaps.empty(plane).main.rows.size)
    }

    @Test
    fun search_findsTheBestFirst() {
        fun r(q: String, title: String, named: List<String> = emptyList(), type: String = "", model: String = "") =
            SeatMaps.relevance(q, title, named, type, model)
        // A map's own title first: before a longer title holding it, and before one whose type code has a word typed.
        assertEquals(1.0, r("  UNITED   airlines 73g ", "United Airlines  73G"), 1e-9)
        assertTrue(r("United Airlines 73G", "United Airlines 73G") > r("United Airlines 73G", "China United Airlines 73G"))
        assertEquals(0.6 + 0.4 * 0.5, r("United Airlines 73G", "China United Airlines 73G"), 1e-9)
        val other = r("China Southern Airlines 359", "China Southern Airlines 350", type = "A359")
        assertEquals(0.6 * (3 + 0.8 * 0.5) / 4 + 0.4 * 0.25, other, 1e-9)
        assertTrue(r("China Southern Airlines 359", "China Southern Airlines 359", type = "A359") > other)
        // Some of a title: one starting with the first word typed first.
        assertTrue(r("united 73g", "United Airlines 73G") > r("united 73g", "China United Airlines 73G"))
        // A whole word, before a word's start, before the inside of one.
        assertEquals(0.6 + 0.4 * 0.75, r("air", "Air India 320"), 1e-9)
        assertEquals(0.6 * 0.75, r("air", "Sichuan Airlines 320"), 1e-9)
        assertEquals(0.6 * 0.5, r("ines", "Sichuan Airlines 320"), 1e-9)
        // A registration counts as the title does; the type code less, its model less again.
        assertEquals(0.6, r("N123AB", "Delta 359", named = listOf("Delta", "359", "N123AB")), 1e-9)
        assertEquals(0.6 * 0.8 * 0.5, r("359", "Lufthansa 35P", type = "A359"), 1e-9)
        assertEquals(0.6 * 0.6, r("a350", "Lufthansa 359", type = "A359", model = "Airbus A350-900"), 1e-9)
        // Not found: a word in none of them, or nothing typed.
        assertEquals(0.0, r("delta 777", "Delta 359", type = "A359", model = "Airbus A350-900"), 0.0)
        assertEquals(0.0, r("  ", "Delta 359"), 0.0)
    }

    @Test
    fun newMaps_putTheWingWhereTheirTypesIs() {
        // An A320's wing, from its scale drawings, where the deck reaches that far.
        val plane = Aircraft(1, "N123AB", typeCode = "A320", seats = "C12 Y150")
        assertEquals(870..1500, SeatMaps.wingOf("a20n", MAIN))
        assertEquals(870..1500, SeatMaps.templates(plane).first().map.main.wing)
        assertEquals(999..3270, SeatMaps.wingOf("A388", UPPER))
        assertNull(SeatMaps.wingOf("A320", UPPER))
        // A deck too short for it, or a type without one, keeps the wing it had.
        assertEquals(300..600, SeatMaps.usualWing("A320", MAIN, Deck(length = 1200), 300..600))
        assertNull(SeatMaps.wingOf("MD11", MAIN))
        assertEquals(300..600, SeatMaps.usualWing("MD11", MAIN, Deck(length = 3000), 300..600))
        // Types with no scale drawing of their cabin: from the maker's drawings.
        assertEquals(699..1405, SeatMaps.wingOf("B735", MAIN))
        assertEquals(1090..2150, SeatMaps.wingOf("B762", MAIN))
        assertEquals(437..690, SeatMaps.wingOf("DH8A", MAIN))
        // Wing angles from the scale drawings: a 737's leading edge swept back more than an A320's.
        assertEquals(36.7f, SeatMaps.shapeOf("B738")!!.wing.sweep, 0.01f)
        assertEquals(26.1f, SeatMaps.shapeOf("A20N")!!.wing.sweep, 0.01f)
        assertEquals(19.1f, SeatMaps.shapeOf("CRJ2")!!.wing.sweep, 0.01f)
        assertEquals(29.1f, SeatMaps.shapeOf("CRJ9")!!.wing.sweep, 0.01f)
        assertEquals(-4.8f, SeatMaps.shapeOf("E145")!!.wing.trailing, 0.01f)
        // A Dash 8-300's and an ATR's center wing square to the fuselage; a Fokker 100's trailing edge swept forward.
        assertEquals(0f, SeatMaps.shapeOf("DH8C")!!.wing.sweep, 0.01f)
        assertEquals(4.9f, SeatMaps.shapeOf("DH8D")!!.wing.sweep, 0.01f)
        assertEquals(0f, SeatMaps.shapeOf("AT76")!!.wing.sweep, 0.01f)
        assertEquals(4.1f, SeatMaps.shapeOf("F100")!!.wing.trailing, 0.01f)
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
