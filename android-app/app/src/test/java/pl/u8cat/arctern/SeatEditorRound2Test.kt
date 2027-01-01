package pl.u8cat.arctern

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import pl.u8cat.arctern.data.SeatMap
import pl.u8cat.arctern.data.SeatMap.Deck
import pl.u8cat.arctern.data.SeatMap.Seat
import pl.u8cat.arctern.ui.screens.SeatMapDrafts
import pl.u8cat.arctern.util.SeatEdits
import java.util.UUID

/**
 * The seat map editor after the second pass of the second test: its changes not yet saved and its undo steps held in
 * memory by the editing's key, so that another tab and back finds them, never another map's. Made-up maps, in cm as the
 * app's cells are.
 */
class SeatEditorRound2Test {

    /** A key no other test uses. */
    private fun key() = "test-" + UUID.randomUUID()

    /** Map [id] with row 1's seats A and B side by side. */
    private fun map(id: Long) = SeatMap(
        id = id,
        main = Deck(370, 1000, listOf(Seat(1, 'A', 'Y', 10, 100, 50, 78), Seat(1, 'B', 'Y', 60, 100, 50, 78))),
    )

    @Test
    fun aDraft_isFoundAgainByItsKey_withItsUndoAndRedo() {
        val k = key()
        val start = map(7)
        val moved = SeatEdits.moved(start.main, setOf("1A", "1B"), 0, 10, SeatMap.MAIN, "")!!.let { start.withDeck(SeatMap.MAIN, it) }
        val relettered = SeatEdits.relettered(moved, SeatMap.MAIN, "1B", 'C')!!
        // Moved, relettered, then the letter undone: one step back, one forward.
        SeatMapDrafts.put(k, SeatMapDrafts.Draft(7, moved, listOf(start), listOf(relettered)))
        val kept = SeatMapDrafts.get(k, 7)!!
        assertEquals(moved, kept.map)
        assertEquals(listOf(start), kept.earlier)
        assertEquals(listOf(relettered), kept.later)
        SeatMapDrafts.drop(k)
    }

    @Test
    fun aDraft_isNeverAnotherMapsOrAnotherEditings() {
        val k = key()
        SeatMapDrafts.put(k, SeatMapDrafts.Draft(7, map(7), emptyList(), emptyList()))
        // The same key for another map (or a new one), or another key: nothing.
        assertNull(SeatMapDrafts.get(k, 8))
        assertNull(SeatMapDrafts.get(k, 0))
        assertNull(SeatMapDrafts.get(key(), 7))
        SeatMapDrafts.drop(k)
    }

    @Test
    fun savedOrLeft_theDraftIsForgotten() {
        val k = key()
        SeatMapDrafts.put(k, SeatMapDrafts.Draft(0, map(0), listOf(map(0)), emptyList()))
        assertNotNull(SeatMapDrafts.get(k, 0))
        SeatMapDrafts.drop(k)
        assertNull(SeatMapDrafts.get(k, 0))
    }

    @Test
    fun beyondTheMost_theLeastRecentlyUsedGoes() {
        val keys = List(SeatMapDrafts.KEPT) { key() }
        keys.forEachIndexed { i, k -> SeatMapDrafts.put(k, SeatMapDrafts.Draft(i.toLong(), map(i.toLong()), emptyList(), emptyList())) }
        // The first one used again (as an editor composed anew reads it), the second is the least recently used.
        assertNotNull(SeatMapDrafts.get(keys[0], 0))
        val extra = key()
        SeatMapDrafts.put(extra, SeatMapDrafts.Draft(99, map(99), emptyList(), emptyList()))
        assertNotNull(SeatMapDrafts.get(keys[0], 0))
        assertNull(SeatMapDrafts.get(keys[1], 1))
        for (i in 2 until keys.size) assertNotNull(SeatMapDrafts.get(keys[i], i.toLong()))
        assertNotNull(SeatMapDrafts.get(extra, 99))
        (keys + extra).forEach { SeatMapDrafts.drop(it) }
    }
}
