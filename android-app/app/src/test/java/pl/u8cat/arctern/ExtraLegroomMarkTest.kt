package pl.u8cat.arctern

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.u8cat.arctern.data.Aircraft
import pl.u8cat.arctern.data.SeatMap
import pl.u8cat.arctern.data.SeatMap.Cells
import pl.u8cat.arctern.data.SeatMap.Companion.MAIN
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
import java.io.File

/**
 * Extra legroom as a seat's mark, as the airline sells it: how a seat marked so is described (and that floor ahead
 * alone never says it, nor a blocked seat), that the mark is kept as the map's rows, in files and backups and with seats
 * copied behind, and that old maps' extra legroom becomes the mark. Made-up maps, in cm as the app's cells are.
 */
class ExtraLegroomMarkTest {

    private val extra = setOf(Mark.EXTRA_LEGROOM)

    /** Seats [letters] of row [n] side by side from cell [x] across, at cell [y], each 50 × 78 cells. */
    private fun seats(n: Int, letters: String, x: Int, y: Int) = letters.mapIndexed { i, l -> Seat(n, l, 'Y', x + i * 50, y, 50, 78) }

    private fun box(kind: Kind, x: Int, y: Int, w: Int, h: Int) = Facility(kind, listOf(Cells(x, y, w, h)))

    /**
     * Economy 3-3 on a deck 370 cm wide, nothing marked: a wall at the front, row 1 20 cm behind it (an exit door in the
     * wall beside that floor); row 2 right behind row 1; row 4 40 cm behind row 3, exit doors in both walls beside that
     * floor; a partition 70 cm behind row 5, a bassinet hanging behind it, row 6 40 cm behind it; row 7 right behind row 6.
     */
    private val cabin: SeatMap = run {
        val ys = listOf(1 to 100, 2 to 178, 3 to 256, 4 to 374, 5 to 452, 6 to 600, 7 to 678)
        val all = ys.flatMap { (n, y) -> seats(n, "ABC", 10, y) + seats(n, "DEF", 210, y) }
        val facilities = listOf(box(Kind.OTHER, 0, 0, 370, 80), Facility(Kind.PARTITION, listOf(Cells(0, 560, 370, 0))), box(Kind.BASSINET, 10, 565, 150, 30))
        val doors = listOf(Door(false, 80, 20), Door(false, 334, 40), Door(true, 334, 40))
        SeatMap(main = Deck(370, 1000, all, facilities, doors), airline = "Example Air", name = "Test").normalized().also {
            assertEquals(all.size, it.main.seats.size)
            assertEquals(facilities.size, it.main.facilities.size)
        }
    }

    /** [m] with seats [labels] marked [marks] too. */
    private fun marked(m: SeatMap, vararg labels: String, marks: Set<Mark> = extra): SeatMap =
        m.copy(main = SeatEdits.changed(m.main, labels.toSet()) { it.copy(marks = it.marks + marks) })

    @Test
    fun theMark_isKnownByItsKey_andOfferedWithTheOthers() {
        assertEquals(Mark.EXTRA_LEGROOM, Mark.of("extraLegroom"))
        assertEquals("Extra legroom", Mark.EXTRA_LEGROOM.label)
        // The editor offers every mark there is, in this order.
        assertEquals(listOf("No window", "Doesn't recline", "Blocked", "Extra legroom"), Mark.entries.map { it.label })
    }

    @Test
    fun floorAheadAlone_isNoExtraLegroom() {
        assertEquals("Window · behind a wall", cabin.describe(1, 'A'))
        assertEquals("Window", cabin.describe(2, 'A'))
        // 40 cm of floor with exit doors beside it: neither extra legroom nor behind an exit, unmarked.
        assertEquals("Window", cabin.describe(4, 'A'))
        assertEquals("Aisle", cabin.describe(4, 'C'))
        assertEquals("Window · behind a partition, bassinet position", cabin.describe(6, 'A'))
    }

    @Test
    fun aMarkedSeat_saysExtraLegroom_beforeWhatItIsBehind() {
        val m = marked(cabin, "1A", "2A", "4A", "4C", "6A")
        // What it faces comes first: a wall 20 cm ahead, though an exit door is beside that floor.
        assertEquals("Window · extra legroom, behind a wall", m.describe(1, 'A'))
        // With no floor ahead, still extra legroom: it is the mark that says it.
        assertEquals("Window · extra legroom", m.describe(2, 'A'))
        assertEquals("Window · extra legroom, behind an exit", m.describe(4, 'A'))
        assertEquals("Aisle · extra legroom, behind an exit", m.describe(4, 'C'))
        assertEquals("Window · extra legroom, behind a partition, bassinet position", m.describe(6, 'A'))
        // The other marks after it; no window with the position.
        val more = marked(marked(m, "7C", marks = setOf(Mark.EXTRA_LEGROOM, Mark.NO_RECLINE)), "5A", marks = setOf(Mark.EXTRA_LEGROOM, Mark.NO_WINDOW))
        assertEquals("Aisle · extra legroom, doesn't recline", more.describe(7, 'C'))
        assertEquals("Window, no window · extra legroom", more.describe(5, 'A'))
        // Seats not marked beside them say nothing of it.
        assertEquals("Middle", m.describe(4, 'B'))
        assertEquals("Middle", m.describe(2, 'B'))
    }

    @Test
    fun aBlockedSeat_neverSaysExtraLegroom_butKeepsTheMark() {
        // Blocked seats aren't sold: marked extra legroom too, they say neither it nor "behind an exit".
        val blocked = setOf(Mark.EXTRA_LEGROOM, Mark.BLOCKED)
        val m = marked(cabin, "1A", "2A", "4A", "4C", "6A", "7C", marks = blocked)
        assertEquals("Window · behind a wall, blocked", m.describe(1, 'A'))
        assertEquals("Window · blocked", m.describe(2, 'A'))
        assertEquals("Window · blocked", m.describe(4, 'A'))
        assertEquals("Aisle · blocked", m.describe(4, 'C'))
        assertEquals("Window · behind a partition, bassinet position, blocked", m.describe(6, 'A'))
        assertEquals(emptyList<String>(), m.aheadText(4, 'A'))
        val all = marked(m, "7C", marks = setOf(Mark.NO_RECLINE, Mark.NO_WINDOW))
        assertEquals("Aisle · doesn't recline, blocked", all.describe(7, 'C'))
        // The mark stays on the seat: unblocked, it says it again.
        assertEquals(blocked, m.find(4, 'A')!!.second.marks)
        assertEquals(blocked, SeatMaps.fromJson(SeatMaps.toJson(m))!!.find(4, 'A')!!.second.marks)
        val unblocked = m.copy(main = SeatEdits.changed(m.main, setOf("4A", "4C")) { it.copy(marks = it.marks - Mark.BLOCKED) })
        assertEquals("Window · extra legroom, behind an exit", unblocked.describe(4, 'A'))
        assertEquals("Aisle · extra legroom, behind an exit", unblocked.describe(4, 'C'))
    }

    @Test
    fun theMark_isKeptAsTheMapsRows_inFiles_andInBackups() {
        val m = marked(marked(cabin, "4A", "4F"), "4A", marks = setOf(Mark.NO_RECLINE, Mark.BLOCKED))
        // As the database keeps it: a seat_marks row by its key.
        val rows = SeatMapRows.of(9, m)
        assertEquals(setOf("4A" to "noRecline", "4A" to "extraLegroom", "4A" to "blocked", "4F" to "extraLegroom"), rows.marks.map { it.seat to it.mark }.toSet())
        val back = SeatMapWithParts(SeatMapRow(9, m.airline, m.name, m.typeCode), rows.decks, rows.seats, rows.marks, rows.facilities, rows.boxes, rows.doors).toSeatMap()
        assertEquals(m.copy(id = 9), back)
        // In a file: by key, in the marks' order (extra legroom after the others, as the seat map package has it); read
        // back as it was.
        val json = SeatMaps.toJson(m)
        val written = json.getJSONArray("marks")
        assertEquals("""{"seat":"4A","marks":["noRecline","blocked","extraLegroom"]}""", written.getJSONObject(0).toString())
        assertEquals("""{"seat":"4F","marks":["extraLegroom"]}""", written.getJSONObject(1).toString())
        assertEquals(m.normalized(), SeatMaps.fromJson(json))
        val file = SeatMaps.readFile(SeatMaps.fileText(m, null)) as SeatMaps.Read.Ok
        assertEquals(extra, file.map.find(4, 'F')!!.second.marks)
        // A mark this version doesn't know is left out, the others kept.
        written.getJSONObject(1).getJSONArray("marks").put("lieFlat")
        assertEquals(extra, SeatMaps.fromJson(json)!!.find(4, 'F')!!.second.marks)
        // In a backup.
        val scratch = File("build/tmp/backup-test").apply { mkdirs() }
        val zip = File.createTempFile("legroom", ".zip", scratch)
        try {
            runBlocking { zip.outputStream().use { Backup.write(it, emptyList(), emptyList(), "test", seatMaps = listOf(m.copy(id = 3))) } }
            Backup.open(zip).use { archive -> assertEquals(m.copy(id = 3), archive.seatMaps.single()) }
        } finally {
            zip.delete()
        }
    }

    @Test
    fun copiedBehind_seatsKeepTheMark_asTheirOtherMarks_andNewRowsHaveNone() {
        val m = marked(marked(cabin, "7A", "7B"), "7A", marks = setOf(Mark.NO_RECLINE))
        val (copied, labels) = SeatEdits.copiedBehind(m, MAIN, setOf("7A", "7B"))!!
        assertEquals(setOf("8A", "8B"), labels)
        assertEquals(setOf(Mark.EXTRA_LEGROOM, Mark.NO_RECLINE), copied.find(8, 'A')!!.second.marks)
        assertEquals(extra, copied.find(8, 'B')!!.second.marks)
        val (added, new) = SeatEdits.addRows(cabin, MAIN, SeatEdits.Rows('Y', "ABC DEF", 20, 2, 50, 78, 50), null)!!
        assertTrue(added.seats.filter { it.label in new }.all { it.marks.isEmpty() })
    }

    /**
     * A 0.1.5 map: economy 3-3 in rows 1–20, a line with exit doors in both walls before row 10 and a galley in it in
     * front of D–F, and extra legroom in front of row 15.
     */
    private val old = OldSeatMap(
        sections = listOf(OldSeatMap.Section('Y', 1, 20, "ABC DEF")),
        places = listOf(OldSeatMap.Place(MAIN, 10, listOf(OldSeatMap.Line(doorLeft = true, doorRight = true)))),
        facilities = listOf(OldSeatMap.Facility(OldSeatMap.Kind.GALLEY, (4..6).map { OldSeatMap.Spot.Square(MAIN, 10, 0, it) })),
        legroom = mapOf(15 to 0.5f),
        typeCode = "A320",
    )

    @Test
    fun oldMapsExtraLegroom_becomesTheMark_onTheSeatsOldMapsSaidHadIt() {
        val m = Regrid.convert(old)
        // Row 15's seats, and those behind the exit with nothing ahead to sit behind; not those behind the galley.
        val marks = m.seats.filter { Mark.EXTRA_LEGROOM in it.marks }.map { it.label }.toSet()
        assertEquals(setOf("10A", "10B", "10C", "15A", "15B", "15C", "15D", "15E", "15F"), marks)
        assertEquals("Window · extra legroom, behind an exit", m.describe(10, 'A'))
        assertEquals("Aisle · behind a galley", m.describe(10, 'D'))
        assertEquals("Window · extra legroom", m.describe(15, 'A'))
        assertEquals("Window", m.describe(14, 'A'))
        // Each seat described as 0.1.5 described it.
        for (s in m.seats) assertEquals(s.label, old.describe(s.row, s.letter), m.describe(s.row, s.letter))
        // As an old file or a 0.1.5 backup has it.
        val file = JSONObject(
            """{"typeCode": "A320", "sections": [{"cabin": "Y", "rows": [1, 20], "seats": "ABC DEF"}],
             "places": [{"before": 10, "lines": [{"doors": "both"}]}], "legroom": [{"row": 15, "extra": 0.5}]}""",
        )
        val read = SeatMaps.fromJson(file, 4)!!
        assertEquals(setOf(10, 15), read.seats.filter { Mark.EXTRA_LEGROOM in it.marks }.map { it.row }.toSet())
        assertEquals(12, read.seats.count { Mark.EXTRA_LEGROOM in it.marks })
    }

    @Test
    fun usualCabinsAndEmptyStarts_haveNoMarks() {
        for (a in listOf(Aircraft(1, "N123AB", typeCode = "A320", seats = "C12 Y150"), Aircraft(2, "N123AC", typeCode = "A388", seats = "F14 C76 W56 Y371"))) {
            for (t in SeatMaps.templates(a)) assertTrue(t.title, t.map.seats.all { it.marks.isEmpty() })
            assertTrue(SeatMaps.empty(a).seats.all { it.marks.isEmpty() })
        }
    }
}
