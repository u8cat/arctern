package pl.u8cat.arctern

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.u8cat.arctern.data.Aircraft
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.SeatMap
import pl.u8cat.arctern.data.SeatMap.Companion.CELL
import pl.u8cat.arctern.data.SeatMap.Companion.MAIN
import pl.u8cat.arctern.data.SeatMap.Companion.UPPER
import pl.u8cat.arctern.data.SeatMap.Kind
import pl.u8cat.arctern.legacy.OldJson
import pl.u8cat.arctern.legacy.OldSeatMap
import pl.u8cat.arctern.legacy.OldSeatMap.Line
import pl.u8cat.arctern.legacy.OldSeatMap.Place
import pl.u8cat.arctern.legacy.OldSeatMap.Section
import pl.u8cat.arctern.legacy.OldTemplates
import pl.u8cat.arctern.legacy.Regrid
import pl.u8cat.arctern.util.Backup
import pl.u8cat.arctern.util.SeatMaps
import pl.u8cat.arctern.util.SeatPlan
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Old maps put on the grid keep their seats off the walls as drawn where they come in at the nose and into the tail:
 * their outer blocks move in as far as their aisles let them, and where that isn't enough, their rows go back from the
 * nose and the cabin's back further back.
 */
class OldMapWallsTest {

    /** As good as touching a wall: what the editor lets a seat's solid part reach past one, in dp. */
    private val touch = 0.05f

    /**
     * How far each seat of [map]'s [deck] reaches into the walls as drawn where they come in, in dp, by seat (0 or less:
     * it doesn't): its solid part past the middle of their line, as the editor checks, or its cells into the line itself
     * (1.5 dp inside its middle; a seat nearer than that to the straight walls, as far inside as there), as new maps'
     * first rows keep off it.
     */
    private fun reach(map: SeatMap, deck: Int): Map<String, Float> {
        val d = map.deck(deck)!!
        val plan = SeatPlan(map, d.width * CELL + 100f, deck)
        fun past(x: Float, y: Float): Float {
            val inset = plan.inset(plan.y(0) + y * CELL)
            return maxOf(inset - x * CELL, x * CELL - (plan.fw - inset))
        }
        return d.seats.associate { s ->
            val corners = listOf(s.x to s.y, s.right to s.y, s.x to s.bottom, s.right to s.bottom)
            s.label to maxOf(
                s.cushion.maxOf { (x, y) -> past(x, y) },
                corners.maxOf { (x, y) -> past(x.toFloat(), y.toFloat()) } - maxOf(-1.5f, maxOf(-s.x * CELL, s.right * CELL - plan.fw)),
            )
        }
    }

    /** The seats of [map] the walls as drawn reach ([reach], more than touching them): "51A", or "upper 51A" upstairs. */
    private fun onWalls(map: SeatMap): List<String> = listOfNotNull(MAIN, UPPER.takeIf { map.upper != null }).flatMap { deck ->
        reach(map, deck).filterValues { it > touch }.keys.map { (if (deck == UPPER) "upper " else "") + it }
    }

    /** [n] rows of [cabin] with [letters] across on [deck] from row [from] (none numbered 13), as sections. */
    private fun rows(cabin: Char, letters: String, from: Int, n: Int, deck: Int = OldSeatMap.MAIN): List<Section> {
        val out = mutableListOf<Section>()
        var row = from
        var left = n
        while (left > 0) {
            if (row == 13) row++
            val end = minOf(row + left - 1, if (row < 13) 12 else OldSeatMap.MAX_ROW)
            out += Section(cabin, row, end, letters, deck)
            left -= end - row + 1
            row = end + 1
        }
        return out
    }

    /**
     * An old map of a [type]'s usual cabins of [counts] seats ([SeatMaps.usual]), as 0.1.5 started new maps from them
     * ([OldTemplates]): an A380's business upstairs when it has other cabins too, rows from 1 without a row 13, each
     * deck's front a line with exit doors, a lavatory over its first block and a galley over its last, its back a line
     * with lavatories, then a galley across between exit doors.
     */
    private fun usual(type: String, counts: Map<Char, Int>): OldSeatMap {
        val usual = SeatMaps.usual(type)
        val upstairs = if (type.startsWith("A38") && counts.size > 1) setOf('C') else emptySet()
        val sections = mutableListOf<Section>()
        for (deck in listOf(OldSeatMap.MAIN, OldSeatMap.UPPER)) for (cabin in "FCWY") {
            val count = counts[cabin] ?: continue
            if ((cabin in upstairs) != (deck == OldSeatMap.UPPER)) continue
            val letters = usual.letters(cabin)
            val across = letters.count { it != ' ' }
            sections += rows(cabin, letters, (sections.maxOfOrNull { it.last } ?: 0) + 1, (count + across - 1) / across, deck)
        }
        val places = mutableListOf<Place>()
        val facilities = mutableListOf<OldSeatMap.Facility>()
        for (deck in sections.map { it.deck }.distinct()) {
            val front = sections.first { it.deck == deck }
            val back = sections.last { it.deck == deck }
            places += Place(deck, OldSeatMap.FRONT, listOf(Line(doorLeft = true, doorRight = true)))
            places += Place(deck, OldSeatMap.BACK, listOf(Line(), Line(doorLeft = true, doorRight = true)))
            facilities += OldTemplates.lineFacilities(
                deck, OldSeatMap.FRONT, 0,
                OldTemplates.over(front, listOf(0), OldSeatMap.Kind.LAVATORY) +
                    OldTemplates.over(front, listOf(front.blocks.lastIndex).filter { it > 0 }, OldSeatMap.Kind.GALLEY),
            )
            facilities += OldTemplates.lineFacilities(deck, OldSeatMap.BACK, 0, OldTemplates.over(back, listOf(0, back.blocks.lastIndex), OldSeatMap.Kind.LAVATORY))
            facilities += OldTemplates.lineFacilities(deck, OldSeatMap.BACK, 1, listOf(OldSeatMap.Item(OldSeatMap.Kind.GALLEY, 0, back.units.lastIndex)))
        }
        return OldSeatMap(sections = sections, places = places, facilities = facilities, typeCode = type)
    }

    /**
     * An old map of a [type] all of one [cabin] (first or business), as wide as its usual economy rows (the upper deck's
     * on a double-decker, [SeatMaps.usualRow]), its rows from 1 about as many as fill its cabin, from the front of
     * each deck or behind a line with exit doors there ([doors]).
     */
    private fun dense(type: String, cabin: Char, doors: Boolean): OldSeatMap {
        val pitch = if (cabin == 'F') 130 else 100
        val sections = rows(cabin, SeatMaps.usual(type).economy, 1, (SeatMaps.cabinLength(type, MAIN)!! / pitch - 3).coerceAtLeast(3)).toMutableList()
        SeatMaps.cabinLength(type, UPPER)?.let { length ->
            sections += rows(cabin, SeatMaps.usualRow(type, UPPER)!!, sections.last().last + 1, (length / pitch - 2).coerceAtLeast(3), OldSeatMap.UPPER)
        }
        val places = if (!doors) emptyList() else sections.map { it.deck }.distinct().map { Place(it, OldSeatMap.FRONT, listOf(Line(doorLeft = true, doorRight = true))) }
        return OldSeatMap(sections = sections, places = places, typeCode = type)
    }

    /**
     * A made-up all-first A380 as 0.1.5 drew it: 3-4-3 on the main deck from row 1, 2-4-2 upstairs from row 51 (only the
     * window pairs there), each deck's front a line with exit doors, another before rows 7 and 57.
     */
    private val allFirst = OldSeatMap(
        sections = listOf(
            Section('F', 1, 12, "ABC DEFG HJK"), Section('F', 14, 45, "ABC DEFG HJK"), Section('F', 51, 80, "AB DEFG JK", OldSeatMap.UPPER),
        ),
        places = listOf(
            Place(OldSeatMap.MAIN, OldSeatMap.FRONT, listOf(Line(doorLeft = true, doorRight = true))),
            Place(OldSeatMap.MAIN, 7, listOf(Line(doorLeft = true, doorRight = true))),
            Place(OldSeatMap.UPPER, OldSeatMap.FRONT, listOf(Line(doorLeft = true, doorRight = true))),
            Place(OldSeatMap.UPPER, 57, listOf(Line(doorLeft = true, doorRight = true))),
        ),
        marks = "DEFG".associate { OldSeatMap.seat(51, it) to setOf(OldSeatMap.Mark.MISSING) },
        typeCode = "A388",
    )

    @Test
    fun anAllFirstA380_keepsItsFrontAndBackRowsOffTheWalls() {
        val m = Regrid.convert(allFirst)
        assertEquals(emptyList<String>(), onWalls(m))
        assertEquals("F676", m.seatsText)
        for ((deck, first, last) in listOf(Triple(MAIN, 1, 45), Triple(UPPER, 51, 80))) {
            val d = m.deck(deck)!!
            fun at(row: Int, letter: Char) = d.seats.first { it.row == row && it.letter == letter }
            // Its first row's outer blocks as far in as the aisles beside them let them go: those aisles 20 cm.
            val middle = d.seats.filter { it.letter == 'D' }.minOf { it.x }
            assertEquals(20, middle - at(first, if (deck == MAIN) 'C' else 'B').right)
            // Still not enough where it was: it went back from the nose, its exit doors right in front of it, the floor
            // in front of them empty; a cell further forward, the walls would reach it.
            val front = d.doors.filter { it.y < at(first, 'A').y }
            assertEquals(listOf(false, true), front.map { it.right }.sorted())
            assertTrue(front.all { it.y > 0 && it.y + it.h == at(first, 'A').y })
            val forward = reach(m.withDeck(deck, d.copy(seats = d.seats.map { if (it.row == first) it.copy(y = it.y - 1) else it })), deck)
            assertTrue(maxOf(forward.getValue("${first}A"), forward.getValue("${first}K")) > 0f)
            // Its last row as far in too, and the cabin's back as far behind it as keeps the walls coming in off it: a
            // cell shorter, they would reach it.
            assertEquals(20, middle - at(last, if (deck == MAIN) 'C' else 'B').right)
            assertTrue(d.length > at(last, 'A').bottom)
            val shorter = reach(m.withDeck(deck, d.copy(length = d.length - 1)), deck)
            assertTrue(maxOf(shorter.getValue("${last}A"), shorter.getValue("${last}K")) > 0f)
        }
    }

    @Test
    fun oldMapsOfEveryTypeOfKnownLength_keepTheirSeatsOffTheWalls() {
        val types = listOf(
            "A20N", "A21N", "A319", "A320", "A321", "A332", "A333", "A339", "A343", "A346", "A359", "A35K", "A388", "AJ27", "AT72",
            "AT76", "B38M", "B39M", "B712", "B733", "B734", "B735", "B737", "B738", "B739", "B744", "B748", "B752", "B753", "B762",
            "B763", "B764", "B772", "B773", "B77L", "B77W", "B788", "B789", "B78X", "BCS1", "BCS3", "C919", "CRJ2", "CRJ7", "CRJ9",
            "CRJX", "DH8A", "DH8C", "DH8D", "DHC6", "E145", "E170", "E190", "E195", "E290", "E295", "E75L", "F100", "F70", "SU95",
            "T204", "T214",
        )
        for (t in types) {
            val usual = SeatMaps.usual(t)
            val economy = usual.rows * usual.economy.count { it != ' ' }
            val maps = listOf(
                usual(t, mapOf('Y' to economy)),
                usual(t, mapOf('C' to 12, 'Y' to economy * 3 / 4)),
                usual(t, mapOf('F' to 8, 'C' to 30, 'W' to 24, 'Y' to economy * 2 / 3)),
            ) + listOf('F', 'C').flatMap { cabin -> listOf(dense(t, cabin, doors = true), dense(t, cabin, doors = false)) }
            for (old in maps) {
                val m = Regrid.convert(old)
                val what = "$t ${old.sections.first().cabin} ${old.seatsText}"
                assertEquals(what, emptyList<String>(), onWalls(m))
                assertEquals(what, old.normalized().seatsText, m.seatsText)
            }
        }
    }

    @Test
    fun aMapTheWallsLeaveRoom_isPutOnTheGridAsDrawn() {
        // An A320's usual 30 rows of economy: right behind the front's line (a lavatory's, 1 m), each right behind the
        // one before, the lavatories and galley right behind the last; the rows moving in only where the cabin narrows.
        val old = usual("A320", mapOf('Y' to 180))
        val m = Regrid.convert(old)
        val d = m.main
        assertEquals((0 until 30).map { 100 + it * 80 }, d.rows.map { r -> d.seats.first { it.row == r }.y })
        assertEquals(100 + 30 * 80 + 200, d.length)
        assertEquals(10, d.seats.first { it.label == "10A" }.x)
        assertTrue(d.seats.first { it.label == "31A" }.x > 10)
        assertEquals(emptyList<String>(), onWalls(m))
        // Without them, the walls narrowing into the tail would reach its last row as far in as it can go: the cabin's
        // back goes as far behind it as keeps them off.
        val bare = Regrid.convert(old.copy(places = old.places.filter { it.before != OldSeatMap.BACK }))
        assertEquals(emptyList<String>(), onWalls(bare))
        assertTrue(bare.main.length > 100 + 30 * 80)
        assertEquals(d.seats.map { it.label to it.y }, bare.main.seats.map { it.label to it.y })
    }

    @Test
    fun aTaperOfItsOwn_isKeptOffToo() {
        // A made-up A320 whose cabin narrows from row 22 to 60% of its width: its last rows' outer blocks can't move in
        // that far, so the cabin's back goes further back, its lavatories with it; the narrowing still starts at row 22.
        val old = OldSeatMap(
            sections = rows('Y', "ABC DEF", 1, 30),
            places = listOf(Place(OldSeatMap.MAIN, OldSeatMap.BACK, listOf(Line()))),
            facilities = OldTemplates.lineFacilities(OldSeatMap.MAIN, OldSeatMap.BACK, 0, listOf(OldSeatMap.Item(OldSeatMap.Kind.LAVATORY, 0, 2))),
            tail = OldSeatMap.Taper(22, 0.6f),
            typeCode = "A320",
        )
        val m = Regrid.convert(old)
        val d = m.main
        assertEquals(emptyList<String>(), onWalls(m))
        assertEquals("Y180", m.seatsText)
        assertEquals(d.seats.first { it.label == "22A" }.y, d.tail!!.from)
        val last = d.seats.maxOf { it.bottom }
        val lavatory = d.facilities.single { it.kind == Kind.LAVATORY }.boxes.single()
        assertTrue(lavatory.y > last)
        assertEquals(d.length, lavatory.bottom)
    }

    /**
     * A made-up wide-body cabin as a 0.1.5 backup or seat map file kept it, without a type: business 1-2-1 from row 11,
     * economy 3-3-3 from row 30 to 62, nothing in front of or behind them.
     */
    private val typeless = JSONObject(
        """{"airline":"Example Air","name":"359X","sections":[{"cabin":"C","rows":[11,18],"seats":"A EF K"},{"cabin":"Y","rows":[30,62],"seats":"ABC DEF HJK"}]}""",
    )

    /** A made-up aircraft using map 5, of no type itself, and its flight on an A350-900. */
    private val user = Aircraft(id = 3, registration = "ZZ-ABC", seatMapId = 5)
    private val userFlights = listOf(Flight("f-1", 0L, aircraftType = "A359", registration = "ZZ-ABC", aircraftId = 3))

    @Test
    fun aMapWithoutATypeUsedByAnA350_isPutOnTheGridOffItsWalls() {
        // Drawn as an A350 (its aircraft's type, from its flight), it is put on the grid as one and keeps that type.
        val type = SeatMaps.usersType(listOf(user), userFlights, null)
        assertEquals("A359", type)
        val m = SeatMaps.fromJson(typeless, 5, type)!!
        assertEquals("A359", m.typeCode)
        assertTrue(m.main.width >= SeatMaps.cabinWidth("A359", MAIN)!!)
        assertEquals(emptyList<String>(), onWalls(m))
        // Put on the grid without it, its first and last rows' window seats would be where the A350's walls come in.
        val plain = SeatMaps.fromJson(typeless, 5)!!
        assertEquals(plain.seatsText, m.seatsText)
        val cut = onWalls(plain.copy(typeCode = "A359"))
        assertTrue(cut.toString(), "11A" in cut && "62K" in cut)
    }

    @Test
    fun aMapWithoutATypeUsedByNoAircraftOfOne_isPutOnTheGridAsBefore() {
        // No aircraft, or one without a type nor flights of one: straight walls, its first row right at the deck's front,
        // as before.
        val bare = Aircraft(id = 4, registration = "ZZ-ABD", seatMapId = 5)
        for (type in listOf(SeatMaps.usersType(emptyList(), emptyList(), null), SeatMaps.usersType(listOf(bare), listOf(Flight("f-2", 0L, aircraftId = 4)), null))) {
            assertEquals("", type)
            val m = SeatMaps.fromJson(typeless, 5, type)!!
            assertEquals(Regrid.convert(OldJson.fromJson(typeless, 5)!!).copy(id = 5), m)
            assertEquals("", m.typeCode)
            assertEquals(0, m.main.seats.first { it.label == "11A" }.y)
        }
    }

    @Test
    fun aMapUsedByAircraftOfSeveralTypes_isOfTheMostCommon() {
        val users = listOf(
            Aircraft(id = 1, registration = "ZZ-ABF", typeCode = "A359", seatMapId = 5),
            Aircraft(id = 2, registration = "ZZ-ABE", seatMapId = 5), // of its latest flight's type
            Aircraft(id = 3, registration = "ZZ-ABD", typeCode = "B77W", seatMapId = 5),
        )
        val flights = listOf(Flight("f-1", 0L, aircraftType = "A359", aircraftId = 2), Flight("f-2", 86_400_000L, aircraftType = "b77w", aircraftId = 2))
        assertEquals("B77W", SeatMaps.usersType(users, flights, null))
        // As many of each: the first by registration's, whatever their order.
        val two = users.take(2)
        assertEquals("B77W", SeatMaps.usersType(two, flights, null))
        assertEquals("B77W", SeatMaps.usersType(two.reversed(), flights, null))
    }

    @Test
    fun aMapWithoutATypeInA015Backup_isRestoredOffItsAircraftsWalls() {
        val scratch = File("build/tmp/old-map-walls-test").apply { mkdirs() }
        val file = File.createTempFile("backup", ".zip", scratch)
        try {
            val manifest = JSONObject().put("format", Backup.FORMAT).put("version", 1)
                .put("flights", JSONArray().put(Backup.flightToJson(userFlights.single().copy(aircraftId = null))))
                .put("aircraft", JSONArray().put(JSONObject().put("id", 3).put("registration", "zz-abc").put("seatMapId", 5)))
                .put("seatMaps", JSONArray().put(JSONObject(typeless.toString()).put("id", 5)))
            ZipOutputStream(file.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry(Backup.MANIFEST))
                zip.write(manifest.toString().toByteArray())
                zip.closeEntry()
            }
            // Its aircraft's flights are its by registration, as restoring links them.
            Backup.open(file).use { archive ->
                val m = archive.seatMaps.single()
                assertEquals("A359", m.typeCode)
                assertEquals(emptyList<String>(), onWalls(m))
                assertEquals(5L, archive.aircraft.single().seatMapId)
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun anOldFileWithoutAMapType_isPutOnTheGridOfTheTypeItIsDrawnWith() {
        // The file's type (a type the map shared had from its aircraft), else the type of the aircraft it is opened for.
        val shared = JSONObject().put("format", SeatMaps.FILE_FORMAT).put("version", 1).put("typeCode", "a359").put("seatMap", typeless)
        val none = JSONObject(shared.toString()).put("typeCode", "")
        for ((text, type) in listOf(shared.toString() to "", none.toString() to "A359")) {
            val m = (SeatMaps.readFile(text, type) as SeatMaps.Read.Ok).map
            assertEquals("A359", m.typeCode)
            assertEquals(emptyList<String>(), onWalls(m))
        }
        assertEquals("", (SeatMaps.readFile(none.toString()) as SeatMaps.Read.Ok).map.typeCode)
    }
}
