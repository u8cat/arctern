package pl.u8cat.arctern

import androidx.compose.ui.input.key.Key
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.u8cat.arctern.data.Aircraft
import pl.u8cat.arctern.data.SeatMap
import pl.u8cat.arctern.data.SeatMap.Companion.CELL
import pl.u8cat.arctern.data.SeatMap.Companion.MAIN
import pl.u8cat.arctern.data.SeatMap.Companion.UPPER
import pl.u8cat.arctern.ui.screens.pressesFocused
import pl.u8cat.arctern.util.SeatMaps
import pl.u8cat.arctern.util.SeatPlan

/** Fixes from a full test of the app: the keys a parked focus keeps to itself, and wide bodies' usual seats across. */
class FullTest4FixesTest {

    /** As good as touching a wall: what the editor lets a seat's solid part reach past one, in dp. */
    private val touch = 0.05f

    /** How far the walls of [map]'s main deck, drawn as its type's, reach into its seats' solid parts, in dp; 0 or less when they don't. */
    private fun cut(map: SeatMap): Float {
        val plan = SeatPlan(map, 420f)
        return map.main.seats.maxOf { s ->
            s.cushion.maxOf { (x, y) ->
                val inset = plan.inset(plan.y(0) + y * CELL)
                maxOf(inset - x * CELL, x * CELL - (plan.fw - inset))
            }
        }
    }

    /** How far the cells of [map]'s main deck's seats reach into the line its walls are drawn with, in dp; 0 or less when they don't. */
    private fun onLine(map: SeatMap): Float {
        val plan = SeatPlan(map, 420f)
        return map.main.seats.maxOf { s ->
            listOf(s.x to s.y, s.right to s.y, s.x to s.bottom, s.right to s.bottom).maxOf { (x, y) ->
                val inset = plan.inset(plan.y(y)) + 1.5f
                maxOf(inset - x * CELL, x * CELL - (plan.fw - inset))
            }
        }
    }

    /** "2-5-2" for "AC DEFGH JK". */
    private fun across(letters: String) = letters.split(' ').joinToString("-") { it.length.toString() }

    @Test
    fun aParkedFocus_keepsTheKeysThatWouldPressWhatItMovesOnTo() {
        // Enter, the number pad's, a D-pad's center: each would move the focus into the panel and press its first button.
        assertTrue(pressesFocused(Key.Enter))
        assertTrue(pressesFocused(Key.NumPadEnter))
        assertTrue(pressesFocused(Key.DirectionCenter))
        // The keys that move the focus on, Back and the rest go on.
        for (k in listOf(Key.Tab, Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight, Key.Back, Key.Escape, Key.Spacebar, Key.A)) {
            assertFalse(k.toString(), pressesFocused(k))
        }
    }

    @Test
    fun wideBodies_haveTheirUsualSeatsAcross() {
        // The DC-10 and MD-11 (one fuselage) and the TriStar: nine across, 2-5-2.
        for (t in listOf("MD11", "DC10", "L101", " md11 ")) {
            assertEquals(t, "AC DEFGH JK", SeatMaps.usual(t).economy)
            assertNull(t, SeatMap.lettersProblem(SeatMaps.usual(t).economy))
        }
        // Il-86 and Il-96: 3-3-3.
        assertEquals("3-3-3", across(SeatMaps.usual("IL96").economy))
        assertEquals("3-3-3", across(SeatMaps.usual("IL86").economy))
        // The others as they were.
        for ((t, usual) in listOf(
            "A306" to "2-4-2", "A310" to "2-4-2", "A332" to "2-4-2", "A343" to "2-4-2", "B763" to "2-3-2", "B788" to "3-3-3",
            "A359" to "3-3-3", "B77W" to "3-4-3", "B744" to "3-4-3", "A388" to "3-4-3", "A320" to "3-3", "A319" to "3-3",
            "MD82" to "2-3", "DC93" to "2-3", "" to "3-3",
        )) {
            assertEquals(t, usual, across(SeatMaps.usual(t).economy))
        }
        assertEquals("2-4-2", across(SeatMaps.usualRow("A388", UPPER)!!))
        assertEquals("3-3", across(SeatMaps.usualRow("B744", UPPER)!!))
        assertEquals("2-5-2", across(SeatMaps.usualRow("MD11", MAIN)!!))
    }

    @Test
    fun usualCabins_ofTheNewlyNineAcross_keepTheirSeatsOffTheWalls() {
        for (t in listOf("MD11", "DC10", "L101", "IL96", "IL86")) {
            val usual = SeatMaps.usual(t)
            val economy = usual.rows * usual.economy.count { it != ' ' }
            // An empty start: ten rows as many across as usual.
            val empty = SeatMaps.empty(Aircraft(1, "N123AB", typeCode = t)).copy(typeCode = t)
            assertEquals(t, 10, empty.main.rows.size)
            assertEquals(t, 10 * usual.economy.count { it != ' ' }, empty.main.seats.size)
            assertTrue(t, cut(empty) <= touch)
            assertTrue(t, onLine(empty) <= touch)
            // Usual cabins, the seats not known or made up: all economy, two cabins, four.
            for (seats in listOf("", "Y$economy", "C12 Y${economy * 3 / 4}", "F8 C30 W24 Y${economy * 2 / 3}")) {
                for (start in SeatMaps.templates(Aircraft(1, "N123AB", typeCode = t, seats = seats))) {
                    val m = start.map.copy(typeCode = t)
                    val what = "$t \"$seats\" ${start.split}"
                    assertTrue(what, cut(m) <= touch)
                    assertTrue(what, onLine(m) <= touch)
                    assertTrue(what, m.problem() == null)
                }
            }
        }
        // Without its seats known, an MD-11 starts with its usual 40 rows of nine.
        assertEquals("Y360", SeatMaps.templates(Aircraft(1, "N123AB", typeCode = "MD11")).single().split)
        assertTrue(SeatMaps.templates(Aircraft(1, "N123AB", typeCode = "MD11")).single().note.contains("2-5-2"))
    }
}
