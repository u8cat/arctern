package pl.u8cat.arctern

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.SeatMap
import pl.u8cat.arctern.data.SeatMap.Deck
import pl.u8cat.arctern.data.SeatMap.Seat
import pl.u8cat.arctern.ui.screens.MySeat
import pl.u8cat.arctern.ui.screens.NO_DECK
import pl.u8cat.arctern.ui.screens.deckShown
import pl.u8cat.arctern.util.SeatPlan
import kotlin.math.hypot

/** A seat map's view keeps the deck picked while the editor shows; the glow round the user's seat stays off the walls' line. */
class SeatMapViewFixTest {

    /** A row of seats: [letters] ("ABC DEF") from cell [x] across, at cell [y], each [w] × 81 cells, aisles [aisle] cells. */
    private fun row(n: Int, letters: String, y: Int, x: Int = 10, w: Int = 50, aisle: Int = 50): List<Seat> {
        var cx = x
        return letters.split(' ').flatMapIndexed { b, block ->
            if (b > 0) cx += aisle
            block.map { l -> Seat(n, l, 'Y', cx, y, w, 81).also { cx += w } }
        }
    }

    private val twoDecks = SeatMap(main = Deck(600, 1000, row(30, "ABC DEFG HJK", 100)), upper = Deck(500, 800, row(80, "AC DEG HK", 100)))

    private fun seat(id: String, row: Int, letter: Char, date: Long) = MySeat(Flight(id = id, flightDate = date), row, letter)

    // --- The deck shown ---

    @Test
    fun aDoubleDecker_opensOnTheDeckOfTheLatestSeat_elseTheMainDeck() {
        // Newest first, as the view gets them.
        assertEquals(SeatMap.UPPER, deckShown(twoDecks, NO_DECK, listOf(seat("2", 80, 'A', 2_000), seat("1", 30, 'A', 1_000))))
        assertEquals(SeatMap.MAIN, deckShown(twoDecks, NO_DECK, listOf(seat("1", 30, 'K', 1_000))))
        assertEquals(SeatMap.MAIN, deckShown(twoDecks, NO_DECK, emptyList()))
    }

    @Test
    fun theDeckPicked_staysShown_overTheDeckItOpenedOn() {
        // Picked, then kept by the screen while the editor shows instead: back from it, the same deck.
        val yours = listOf(seat("1", 80, 'A', 1_000))
        assertEquals(SeatMap.MAIN, deckShown(twoDecks, SeatMap.MAIN, yours))
        assertEquals(SeatMap.UPPER, deckShown(twoDecks, SeatMap.UPPER, emptyList()))
    }

    @Test
    fun aDeckPickedThatTheMapNoLongerHas_givesWayToTheOneItOpensOn() {
        // The upper deck picked, then taken away in the editor.
        val oneDeck = twoDecks.copy(upper = null)
        assertEquals(SeatMap.MAIN, deckShown(oneDeck, SeatMap.UPPER, listOf(seat("1", 30, 'A', 1_000))))
    }

    // --- The glow round the user's seat ---

    /** Where the drawing cuts what stands in the cabin and the glow round a seat: the inner edge of the walls' line. */
    private fun innerLeft(plan: SeatPlan, y: Float) = plan.fx + plan.inset(y) + 1.5f
    private fun innerRight(plan: SeatPlan, y: Float) = plan.fx + plan.fw - plan.inset(y) - 1.5f

    /** The glow's reach: 3 round the seat, and the ring round a picked seat to 4.25 (2.5 wide on that line). */
    private val glow = 3f
    private val ring = 4.25f

    /** Whether something reaching [out] round seat [id]'s cushion crosses the walls' line's inner edge anywhere along it. */
    private fun crosses(plan: SeatPlan, id: String, out: Float): Boolean {
        val b = plan.seats.first { it.id == id }.box
        var y = b.y - out
        while (y <= b.bottom + out) {
            if (b.x - out < innerLeft(plan, y) || b.right + out > innerRight(plan, y)) return true
            y += 0.5f
        }
        return false
    }

    private fun clear(plan: SeatPlan, id: String) = !crosses(plan, id, 0f)

    @Test
    fun aWindowSeatsGlow_reachesTheWallsLine_whereTheDrawingCutsIt_andAnAisleSeatsDoesNot() {
        // A cabin narrowing into the tail from cell 600: row 1 at straight walls, row 9 where they come in, each window
        // seat clear of the line, and its glow reaching onto it unless cut. Row 9 is narrower, as the walls come in.
        val seats = row(1, "ABC DEF", 100, x = 5) + row(9, "ABC DEF", 780, x = 32, w = 45, aisle = 26)
        val plan = SeatPlan(SeatMap(main = Deck(360, 1000, seats, tail = SeatMap.Taper(600, 0.7f))), 390f)
        assertTrue(plan.narrows)
        for (id in listOf("1A", "1F", "9A", "9F")) {
            assertTrue("$id clear of the walls' line", clear(plan, id))
            assertTrue("$id's glow reaches the walls' line", crosses(plan, id, glow))
        }
        // Away from the walls: nothing cut, drawn as before.
        for (id in listOf("1C", "1D", "9C", "9D")) assertTrue("$id's ring inside the cabin", !crosses(plan, id, ring))
    }

    @Test
    fun whereTheDrawingCutsTheGlow_isOffTheWallsLine_whereTheWallsComeIn() {
        // The walls' line is drawn 3 wide along the outline: the cut, 1.5 in from it across, keeps off the line though
        // the line slants (within 0.1, where it slants most among seats).
        val seats = (1..12).flatMap { r -> row(r, "ABC DEF", 60 + (r - 1) * 76, x = 32, w = 45, aisle = 26) }
        val plan = SeatPlan(SeatMap(main = Deck(360, 1000, seats, tail = SeatMap.Taper(600, 0.7f))), 390f)
        val outline = plan.outline!!
        fun distance(x: Float, y: Float): Float = outline.indices.minOf { i ->
            val a = outline[i]
            val c = outline[(i + 1) % outline.size]
            val dx = c.x - a.x
            val dy = c.y - a.y
            val t = if (dx == 0f && dy == 0f) 0f else (((x - a.x) * dx + (y - a.y) * dy) / (dx * dx + dy * dy)).coerceIn(0f, 1f)
            hypot(x - (a.x + t * dx), y - (a.y + t * dy))
        }
        val top = plan.seats.minOf { it.box.y } - ring
        val bottom = plan.seats.maxOf { it.box.bottom } + ring
        var y = top
        while (y <= bottom) {
            assertTrue("left at $y", distance(innerLeft(plan, y), y) >= 1.4f)
            assertTrue("right at $y", distance(innerRight(plan, y), y) >= 1.4f)
            y += 1f
        }
    }
}
