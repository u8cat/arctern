package pl.u8cat.arctern

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.u8cat.arctern.data.SeatMap
import pl.u8cat.arctern.data.SeatMap.Companion.MAIN
import pl.u8cat.arctern.data.SeatMap.Companion.UPPER
import pl.u8cat.arctern.data.SeatMap.Deck
import pl.u8cat.arctern.data.SeatMap.Door
import pl.u8cat.arctern.data.SeatMap.Seat
import pl.u8cat.arctern.ui.screens.Tool
import pl.u8cat.arctern.ui.screens.amongRows
import pl.u8cat.arctern.ui.screens.discardNote
import pl.u8cat.arctern.ui.screens.sizeRefusal
import pl.u8cat.arctern.ui.screens.stepsMatter
import pl.u8cat.arctern.ui.screens.wingPlace
import pl.u8cat.arctern.util.SeatEdits

/**
 * Fixes from the emulator retest: a typed room at a side of an empty deck is that room, a size the editor refuses says
 * why, the editor's steps show only while there is something to step, and its panels name a row only where one is.
 */
class RetestFixesTest {

    /** [d]'s room at [side] typed as [room], as the Size panel takes it on Enter. */
    private fun typed(d: Deck, side: Int, room: Int, deck: Int = MAIN, type: String = ""): Deck? =
        SeatEdits.withMargin(d, side, room - SeatEdits.margins(d)[side], deck, type)

    @Test
    fun aTypedRoomOnAnEmptyDeck_isThatRoom() {
        // An empty upper deck 3.70 m wide: its room is measured to its middle, 185 at each side.
        val d = Deck(width = 370, length = 800)
        assertEquals(listOf(185, 185, 400, 400), SeatEdits.margins(d))
        // 150 at the left (it was 167, the deck re-centered with 168 at the right): both sides change alike.
        val left = typed(d, 0, 150)!!
        assertEquals(300, left.width)
        assertEquals(listOf(150, 150), SeatEdits.margins(left).take(2))
        // An odd width keeps the extra cell at the right, and the side typed is as typed.
        val odd = Deck(width = 371, length = 800)
        assertEquals(150, SeatEdits.margins(typed(odd, 0, 150)!!)[0])
        assertEquals(150, SeatEdits.margins(typed(odd, 1, 150)!!)[1])
        // Front and back alike: what is at the front moves with it either way.
        val parts = d.copy(doors = listOf(Door(false, 100, 80)), wing = 300..500)
        val back = typed(parts, 3, 450)!!
        assertEquals(900, back.length)
        assertEquals(listOf(450, 450), SeatEdits.margins(back).drop(2))
        assertEquals(150, back.doors.single().y)
        assertEquals(350..550, back.wing)
        val front = typed(parts, 2, 300)!!
        assertEquals(600, front.length)
        assertEquals(0, front.doors.single().y)
        assertEquals(200..400, front.wing)
    }

    @Test
    fun aStepOnAnEmptyDeck_changesTheRoomByTheStep() {
        val d = Deck(width = 370, length = 800)
        assertEquals(195, SeatEdits.margins(SeatEdits.withMargin(d, 0, 10)!!)[0])
        assertEquals(175, SeatEdits.margins(SeatEdits.withMargin(d, 1, -10)!!)[1])
        assertEquals(401, SeatEdits.margins(SeatEdits.withMargin(d, 3, 1)!!)[3])
    }

    @Test
    fun aDeckWithSeats_changesAtTheSideAlone() {
        val d = Deck(width = 370, length = 800, seats = listOf(Seat(1, 'A', 'Y', 100, 200, 50, 80)))
        assertEquals(listOf(100, 220, 200, 520), SeatEdits.margins(d))
        val left = typed(d, 0, 150)!!
        assertEquals(420, left.width)
        assertEquals(listOf(150, 220), SeatEdits.margins(left).take(2))
        assertEquals(150, left.seats.single().x)
        val back = typed(d, 3, 500)!!
        assertEquals(780, back.length)
        assertEquals(200, back.seats.single().y)
    }

    @Test
    fun aSizeRefused_saysWhy() {
        val d = Deck(width = 370, length = 800)
        // 10 at the left of an empty deck would make it 20 cm wide.
        assertNull(typed(d, 0, 10))
        assertTrue(sizeRefusal(d, 0, 10 - 185, MAIN, "").startsWith("The cabin can't be narrower than 40"))
        assertNull(typed(d, 1, SeatMap.MAX_WIDTH))
        assertTrue(sizeRefusal(d, 1, SeatMap.MAX_WIDTH - 185, MAIN, "").startsWith("The cabin can't be wider than 12"))
        assertNull(typed(d, 2, 10))
        assertTrue(sizeRefusal(d, 2, 10 - 400, MAIN, "").startsWith("The cabin can't be shorter than 40"))
        assertTrue(sizeRefusal(d, 3, SeatMap.MAX_LENGTH, MAIN, "").startsWith("The cabin can't be longer than 80"))
        // An A380's upper deck, as long as its cabin (2307 cm in front of its middle, 2308 behind): no longer.
        val upper = Deck(width = 580, length = 4615)
        assertNull(typed(upper, 3, 2400, UPPER, "A388"))
        assertEquals("That would make the cabin longer than the A388's.", sizeRefusal(upper, 3, 2400 - 2308, UPPER, "A388"))
        assertNotNull(typed(upper, 3, 2000, UPPER, "A388"))
        // Cutting into a seat.
        val seated = Deck(width = 370, length = 800, seats = listOf(Seat(1, 'A', 'Y', 0, 200, 50, 80)))
        assertNull(SeatEdits.withMargin(seated, 0, -1))
        assertEquals("That would cut into what stands on the deck.", sizeRefusal(seated, 0, -1, MAIN, ""))
    }

    @Test
    fun theSteps_showOnlyWithSomethingToStep() {
        val seat = Seat(5, 'A', 'Y', 20, 500, 50, 80)
        val plain = SeatMap(main = Deck(width = 370, length = 2729, seats = listOf(seat)))
        for (tool in listOf(Tool.SEATS, Tool.FACILITIES, Tool.DOORS, Tool.SIZE)) assertTrue(tool.name, stepsMatter(tool, plain, MAIN, ""))
        // The wing: taken away, nothing to step; drawn, its edges.
        assertFalse(stepsMatter(Tool.WING, plain, MAIN, ""))
        assertTrue(stepsMatter(Tool.WING, plain.withDeck(MAIN, plain.main.copy(wing = 900..1300)), MAIN, ""))
        // Straight walls at the nose and the tail; an A320's narrow at both, and a deck's own nose too.
        assertFalse(stepsMatter(Tool.NOSE, plain, MAIN, ""))
        assertFalse(stepsMatter(Tool.TAIL, plain, MAIN, ""))
        assertTrue(stepsMatter(Tool.NOSE, plain, MAIN, "A320"))
        assertTrue(stepsMatter(Tool.TAIL, plain, MAIN, "A320"))
        assertTrue(stepsMatter(Tool.NOSE, plain.withDeck(MAIN, plain.main.copy(nose = SeatMap.Nose(300, 0.8f))), MAIN, ""))
        // An empty deck has none of its type's narrowing.
        val empty = SeatMap(main = Deck(width = 370, length = 2729))
        assertFalse(stepsMatter(Tool.NOSE, empty, MAIN, "A320"))
        // No upper deck: nothing at all.
        assertFalse(stepsMatter(Tool.SIZE, plain, UPPER, ""))
    }

    /** Rows 1–10 of economy 2-2 from 3 m back to 11 m, 80 cm each, on a deck 3.70 m wide and 27.29 m long. */
    private val tenRows = Deck(
        width = 370, length = 2729,
        seats = (1..10).flatMap { r -> listOf('A' to 40, 'C' to 90, 'D' to 190, 'F' to 240).map { (l, x) -> Seat(r, l, 'Y', x, 300 + (r - 1) * 80, 50, 80) } },
    )

    @Test
    fun aPlace_namesARowOnlyWhereOneIs() {
        // Beside a row while its seats' cells reach over it.
        assertEquals("beside row 1", amongRows(tenRows, 300))
        assertEquals("beside row 10", amongRows(tenRows, 1099))
        // Far behind the last row (the tail's narrowing from 23.59 m), right behind it, and ahead of the first.
        assertEquals("behind the last row", amongRows(tenRows, 2359))
        assertEquals("behind the last row", amongRows(tenRows, 1100))
        assertEquals("ahead of the first row", amongRows(tenRows, 100))
        // Between two rows apart (a galley between them).
        val apart = tenRows.copy(seats = tenRows.seats + Seat(11, 'A', 'Y', 40, 1300, 50, 80))
        assertEquals("between rows 10 and 11", amongRows(apart, 1200))
        // A deck without seats: no row to name.
        assertEquals("", amongRows(Deck(width = 370, length = 2729), 1200))
    }

    @Test
    fun theWing_isWhereItIs_itsWindowSeatsOnlyWhereThereAreSeats() {
        // No seats: where it is, nothing about window seats.
        val bare = wingPlace(Deck(width = 370, length = 2729), 870..1499)
        assertTrue(bare, bare.startsWith("From 8"))
        assertTrue(bare, bare.endsWith(" back."))
        assertFalse(bare, bare.contains("window"))
        // Rows 8–10 beside it (from 8.6 m to 11 m).
        assertEquals("Beside rows 8 to 10: the window seats there see the wing.", wingPlace(tenRows, 870..1499))
        assertEquals("Beside row 8: the window seats there see the wing.", wingPlace(tenRows, 870..929))
        // Behind all the rows: where it is, and that it is behind them.
        val behind = wingPlace(tenRows, 1400..1999)
        assertTrue(behind, behind.startsWith("From 14"))
        assertTrue(behind, behind.endsWith(" back, behind the last row."))
    }

    @Test
    fun discardingANewMap_saysItWontBeSaved() {
        assertEquals("This seat map won't be saved.", discardNote(SeatMap(main = tenRows)))
        assertEquals("The seat map stays as it was.", discardNote(SeatMap(id = 7, main = tenRows)))
    }
}
