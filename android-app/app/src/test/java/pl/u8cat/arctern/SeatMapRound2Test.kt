package pl.u8cat.arctern

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.u8cat.arctern.data.SeatMap
import pl.u8cat.arctern.data.SeatMap.Deck
import pl.u8cat.arctern.data.SeatMap.Door
import pl.u8cat.arctern.data.SeatMap.Seat
import pl.u8cat.arctern.ui.screens.renumberedPicked
import pl.u8cat.arctern.util.SeatPlan

/**
 * Seat maps after the second full test: extra legroom only where a seat is marked so, the cockpit's
 * windows only on the deck the cockpit is on, and picked seats staying picked when renumbered. Made-up maps, in cm as
 * the app's cells are.
 */
class SeatMapRound2Test {

    /** Seats [letters] of row [n] side by side from cell [x] across, at cell [y], each [w] × [h] cells. */
    private fun seats(n: Int, letters: String, x: Int, y: Int, cabin: Char = 'Y', w: Int = 50, h: Int = 78, back: Boolean = false) =
        letters.mapIndexed { i, l -> Seat(n, l, cabin, x + i * w, y, w, h, facesBack = back) }

    /** A one-deck map as it is kept; nothing in it is drawn over anything else, so all of it is kept. */
    private fun map(width: Int, length: Int, seats: List<Seat>, doors: List<Door> = emptyList(), typeCode: String = ""): SeatMap =
        SeatMap(main = Deck(width, length, seats, emptyList(), doors), typeCode = typeCode).normalized().also {
            assertEquals(seats.size, it.main.seats.size)
        }

    @Test
    fun lieFlatSeats_haveExtraLegroomOnlyWhenMarked() {
        // Business 1-2-1, the seats their solid part only (90 deep) with 60 cm of floor ahead of each in rows 2 to 5, as
        // lie-flat seats are drawn; row 6 has 100 cm, row 7 70, its A marked extra legroom.
        val rows = listOf(2 to 100, 3 to 250, 4 to 400, 5 to 550, 6 to 740, 7 to 900)
        val m = map(
            520, 1100,
            listOf(Seat(1, 'A', 'C', 20, 0, 60, 90)) +
                rows.flatMap { (n, y) -> listOf(Seat(n, 'A', 'C', 20, y, 60, 90), Seat(n, 'E', 'C', 200, y, 60, 90), Seat(n, 'L', 'C', 440, y, 60, 90)) }
                    .map { if (it.label == "7A") it.copy(marks = setOf(SeatMap.Mark.EXTRA_LEGROOM)) else it },
        )
        assertEquals("Window and aisle · business", m.describe(3, 'A'))
        assertEquals("Aisle · business", m.describe(4, 'E'))
        // However much floor is ahead of it, a seat not marked has no extra legroom.
        assertEquals("Window and aisle · business", m.describe(6, 'A'))
        assertEquals("Window and aisle · business · extra legroom", m.describe(7, 'A'))
    }

    @Test
    fun economyExitRowsAndRoomyRows_haveExtraLegroomWhenMarked() {
        // Economy 3-3, each seat's cells its whole pitch (no floor between the rows): row 11 at an exit door with 40 cm of
        // floor ahead, row 20 with 20 cm ahead and no door, row 21 just 10; the A seats of rows 11, 20 and 21 marked extra
        // legroom.
        val ys = (5..25).associateWith { n -> 100 + (n - 5) * 78 + (if (n >= 11) 40 else 0) + (if (n >= 20) 20 else 0) + (if (n >= 21) 10 else 0) }
        val all = ys.flatMap { (n, y) -> seats(n, "ABC", 10, y) + seats(n, "DEF", 210, y) }
            .map { if (it.letter == 'A' && it.row in setOf(11, 20, 21)) it.copy(marks = setOf(SeatMap.Mark.EXTRA_LEGROOM)) else it }
        val exitY = ys.getValue(11) - 40
        val m = map(370, 2200, all, listOf(Door(false, exitY, 40), Door(true, exitY, 40)))
        assertEquals("Window · extra legroom, behind an exit", m.describe(11, 'A'))
        assertEquals("Window · extra legroom", m.describe(20, 'A'))
        assertEquals("Window · extra legroom", m.describe(21, 'A'))
        // Not marked, the exit door ahead says nothing either.
        assertEquals("Aisle", m.describe(11, 'C'))
        assertEquals("Window", m.describe(20, 'F'))
        assertEquals("Middle", m.describe(15, 'B'))
    }

    /** A map with a main deck and an upper deck, a row on each. */
    private fun twoDecks(typeCode: String) = SeatMap(
        main = Deck(600, 1000, seats(10, "ABC", 100, 300)),
        upper = Deck(500, 800, seats(80, "ABC", 100, 300)),
        typeCode = typeCode,
    )

    @Test
    fun cockpitWindows_onlyOnTheDeckTheCockpitIsOn() {
        // A 747's cockpit is on its upper deck, every variant's.
        for (type in listOf("B744", "B748", "B74S", "B742", "b741")) {
            assertEquals(type, SeatMap.UPPER, SeatPlan.cockpitDeck(type))
            assertFalse(type, SeatPlan(twoDecks(type), 390f, deck = SeatMap.MAIN).cockpit)
            assertTrue(type, SeatPlan(twoDecks(type), 390f, deck = SeatMap.UPPER).cockpit)
        }
        // An A380's is on its main deck.
        assertTrue(SeatPlan(twoDecks("A388"), 390f, deck = SeatMap.MAIN).cockpit)
        assertFalse(SeatPlan(twoDecks("A388"), 390f, deck = SeatMap.UPPER).cockpit)
        // A single-deck aircraft's, or one of no known type, on the main deck.
        val a320 = map(370, 1000, seats(1, "ABC", 10, 100), typeCode = "A320")
        assertTrue(SeatPlan(a320, 390f).cockpit)
        assertTrue(SeatPlan(twoDecks(""), 390f, deck = SeatMap.MAIN).cockpit)
        assertFalse(SeatPlan(twoDecks(""), 390f, deck = SeatMap.UPPER).cockpit)
        // The type the plan is drawn as, else the map's own.
        assertFalse(SeatPlan(twoDecks(""), 390f, deck = SeatMap.MAIN, typeCode = "B744").cockpit)
        assertTrue(SeatPlan(twoDecks("B744"), 390f, deck = SeatMap.UPPER, typeCode = "").cockpit)
    }

    @Test
    fun renumberedSeats_stayPicked() {
        val m = map(370, 1000, (1..5).flatMap { n -> seats(n, "ABC", 10, 100 + (n - 1) * 78) })
        val done = renumberedPicked(m, SeatMap.MAIN, setOf("2A", "2B", "3A"), 5)
        assertNotNull(done)
        val (next, picked) = done!!
        assertEquals(setOf("7A", "7B", "8A"), picked)
        assertTrue(picked.all { id -> next.main.seats.any { it.label == id } })
        assertTrue(next.hasSeat(2, 'C'))
        assertFalse(next.hasSeat(2, 'A'))
        // A row on either way, onto numbers other seats have: refused.
        assertNull(renumberedPicked(m, SeatMap.MAIN, setOf("2A"), -1))
        assertNull(renumberedPicked(m, SeatMap.MAIN, setOf("2A"), 1))
        val freed = map(370, 1000, (2..5).flatMap { n -> seats(n, "ABC", 10, 100 + (n - 1) * 78) })
        assertEquals(setOf("1A", "1B", "1C"), renumberedPicked(freed, SeatMap.MAIN, setOf("2A", "2B", "2C"), -1)?.second)
    }
}
