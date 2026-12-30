package pl.u8cat.arctern

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.u8cat.arctern.data.SeatMap
import pl.u8cat.arctern.data.SeatMap.Companion.CELL
import pl.u8cat.arctern.data.SeatMap.Deck
import pl.u8cat.arctern.data.SeatMap.Seat
import pl.u8cat.arctern.ui.screens.Tool
import pl.u8cat.arctern.ui.screens.panelKind
import pl.u8cat.arctern.util.SeatEdits
import pl.u8cat.arctern.util.SeatPlan
import kotlin.math.ceil

/** Fixes from a full test of the app: seat letters down a tapering nose, and what the seat map editor's panel shows. */
class FullTest3FixesTest {

    /** A deck [width] cells wide whose front is in a narrow nose, with [seats]. */
    private fun nosed(seats: List<Seat>, width: Int = 800) = SeatMap(main = Deck(width, 3000, seats, nose = SeatMap.Nose(1000, 0.3f)))

    /**
     * Rows 10 to 15 in the nose from 1.6 m behind the deck's front, each where the walls are 26 cm further out than at the
     * row ahead (80 cm behind it at least): each side's block against the walls at its front, A B on the left and H K on the
     * right, A B C and G H K from row 13 (the new seat at the aisle); and in the middle, a pair D E in rows 10 and 11,
     * then D E F in row 12, half a seat across from them; 46 cm seats 50 apart.
     */
    private fun noseRows(width: Int = 800): List<Seat> {
        // The walls as drawn don't depend on the seats.
        val walls = SeatPlan(nosed(listOf(Seat(40, 'A', 'Y', 380, 2500, 46, 76)), width), 390f)
        fun inset(y: Int) = ceil(walls.inset(walls.y(y)) / CELL).toInt()
        val seats = mutableListOf<Seat>()
        val mid = width / 2
        var y = 160
        for (r in 10..15) {
            if (r > 10) {
                val ahead = inset(y)
                y += 80
                while (ahead - inset(y) < 26) y++
            }
            val inside = inset(y) + 2
            (if (r >= 13) "ABC" else "AB").forEachIndexed { k, l -> seats += Seat(r, l, 'Y', inside + 50 * k, y, 46, 76) }
            (if (r >= 13) "KHG" else "KH").forEachIndexed { k, l -> seats += Seat(r, l, 'Y', width - inside - 46 - 50 * k, y, 46, 76) }
            when (r) {
                10, 11 -> "DE".forEachIndexed { k, l -> seats += Seat(r, l, 'Y', mid - 49 + 52 * k, y, 46, 76) }
                12 -> "DEF".forEachIndexed { k, l -> seats += Seat(r, l, 'Y', mid - 75 + 52 * k, y, 46, 76) }
            }
        }
        return seats
    }

    @Test
    fun letters_downATaperingNose_showOncePerColumn() {
        val seats = noseRows()
        val plan = SeatPlan(nosed(seats), 390f)
        fun seat(id: String) = seats.single { it.label == id }
        fun labelled(id: String) = plan.seats.single { it.id == id }.labelled
        // Each row's outer blocks further out than the row ahead's by more than half a seat (and less than two thirds):
        // the column's seat ahead over half of its cells across would be none, or another letter's.
        for (r in 11..15) {
            assertTrue("${r}A", seat("${r - 1}A").x - seat("${r}A").x in 24..30)
            assertTrue("${r}K", seat("${r}K").x - seat("${r - 1}K").x in 24..30)
        }
        // Lettered on the first row only; a new seat at the aisle on its first row.
        for (l in "ABHK") {
            assertTrue(labelled("10$l"))
            for (r in 11..15) assertFalse("$r$l", labelled("$r$l"))
        }
        for (l in "CG") {
            assertTrue(labelled("13$l"))
            for (r in 14..15) assertFalse("$r$l", labelled("$r$l"))
        }
        // The middle block isn't by the walls: laid out otherwise in row 12, half a seat across, lettered again, though
        // the walls come in as much there.
        val middle = { id: String -> plan.inset(plan.y(seat(id).y + 38)) }
        assertTrue(middle("11E") - middle("12E") >= SeatPlan.WALLS_SHARE * 26 * CELL)
        assertTrue(labelled("10D"))
        assertFalse(labelled("11D"))
        for (l in "DEF") assertTrue("12$l", labelled("12$l"))
        // With straight walls, rows that far apart across start new columns, as they always did.
        val straight = SeatPlan(SeatMap(main = Deck(800, 3000, seats)), 390f)
        assertTrue(straight.seats.single { it.id == "11A" }.labelled)
    }

    @Test
    fun theEditorsPanel_showsSomethingElse_whenWhatIsPickedGoesOrChanges() {
        val seats = (1..3).flatMap { r -> "ABCDEF".mapIndexed { k, l -> Seat(r, l, 'Y', 10 + 50 * k + (if (k >= 3) 50 else 0), 100 + 80 * (r - 1), 50, 80) } }
        val map = SeatMap(main = Deck(370, 1000, seats))
        fun kind(
            m: SeatMap = map, tool: Tool = Tool.SEATS, deck: Int = SeatMap.MAIN, picked: Set<String> = setOf("2C"),
            first: Pair<Int, Int>? = null, facility: Int? = null,
        ) = panelKind(m, deck, tool, "", picked, first, null, facility, null, null)
        val one = kind()
        // Unpicked (Back too), another tool, more seats picked (all of the row), an empty cell tapped: something else.
        assertNotEquals(one, kind(picked = emptySet()))
        assertNotEquals(one, kind(tool = Tool.FACILITIES))
        assertNotEquals(one, kind(picked = setOf("2A", "2B", "2C", "2D", "2E", "2F")))
        assertNotEquals(kind(picked = emptySet()), kind(picked = emptySet(), first = 0 to 400))
        // Its letter typed, or its row renumbered: the seat stays picked as what it is now, the panel as it was, and so
        // does the focus in it; the same while the map only has it moved.
        val relettered = SeatEdits.relettered(map, SeatMap.MAIN, "2C", 'G')!!
        assertEquals(one, kind(m = relettered))
        assertEquals(one, kind(m = relettered, picked = setOf("2G")))
        val moved = SeatEdits.moved(map.main, setOf("2C"), 0, 1, SeatMap.MAIN, "")!!
        assertEquals(one, kind(m = map.withDeck(SeatMap.MAIN, moved)))
        // The wing drawn or taken away: its panel's buttons give way to others.
        assertNotEquals(kind(tool = Tool.WING, picked = emptySet()), kind(m = map.withDeck(SeatMap.MAIN, map.main.copy(wing = 300..500)), tool = Tool.WING, picked = emptySet()))
        // Another upper deck, or none: the decks' chips change.
        assertNotEquals(one, kind(m = map.copy(upper = Deck())))
    }
}
