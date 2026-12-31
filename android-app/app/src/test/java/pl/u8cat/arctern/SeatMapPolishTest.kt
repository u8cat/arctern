package pl.u8cat.arctern

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.u8cat.arctern.data.Aircraft
import pl.u8cat.arctern.data.SeatMap
import pl.u8cat.arctern.data.SeatMap.Cells
import pl.u8cat.arctern.data.SeatMap.Companion.MAIN
import pl.u8cat.arctern.data.SeatMap.Companion.UPPER
import pl.u8cat.arctern.data.SeatMap.Deck
import pl.u8cat.arctern.data.SeatMap.Door
import pl.u8cat.arctern.data.SeatMap.Facility
import pl.u8cat.arctern.data.SeatMap.Kind
import pl.u8cat.arctern.data.SeatMap.Nose
import pl.u8cat.arctern.data.SeatMap.Seat
import pl.u8cat.arctern.ui.screens.pickedSpan
import pl.u8cat.arctern.ui.screens.rankedSuggestions
import pl.u8cat.arctern.ui.screens.typeSuggestions
import pl.u8cat.arctern.util.SeatMaps
import pl.u8cat.arctern.util.SeatPlan

/**
 * Seat maps: what a seat is behind when a box stands only at its side, the deck chips' and cabins' names, exit doors
 * drawn outside the cabin, the types a new map suggests, and where in the editor what is picked is.
 */
class SeatMapPolishTest {

    /** A row of seats: [letters] ("ABC DEF") from cell [x] across, at cell [y], each [w] × [h] cells, aisles [aisle] cells. */
    private fun row(n: Int, letters: String, y: Int, cabin: Char = 'Y', x: Int = 10, w: Int = 50, h: Int = 81, aisle: Int = 50): List<Seat> {
        var cx = x
        return letters.split(' ').flatMapIndexed { b, block ->
            if (b > 0) cx += aisle
            block.map { l -> Seat(n, l, cabin, cx, y, w, h).also { cx += w } }
        }
    }

    private fun box(kind: Kind, vararg boxes: Cells) = Facility(kind, boxes.toList())

    @Test
    fun aBoxOnlyAtASeatsSide_isNotWhatTheSeatIsBehind() {
        // Row 1's A, B and C over cells 10–160; a lavatory right ahead of them over cells 0–113, 3 of C's.
        val seats = row(1, "ABC DEF", 200)
        val m = SeatMap(main = Deck(370, 1000, seats, listOf(box(Kind.LAVATORY, Cells(0, 100, 113, 100)))))
        assertEquals("Window · behind a lavatory", m.describe(1, 'A'))
        assertEquals("Middle · behind a lavatory", m.describe(1, 'B'))
        assertEquals("Aisle", m.describe(1, 'C'))
        // In front of 10 cm of its cells, it is.
        val wider = SeatMap(main = Deck(370, 1000, seats, listOf(box(Kind.LAVATORY, Cells(0, 100, 120, 100)))))
        assertEquals("Aisle · behind a lavatory", wider.describe(1, 'C'))
        // As near as one at its side, one in front of it counts.
        val two = SeatMap(main = Deck(370, 1000, seats, listOf(box(Kind.CLOSET, Cells(0, 100, 113, 100)), box(Kind.GALLEY, Cells(113, 100, 90, 100)))))
        assertEquals("Window · behind a closet", two.describe(1, 'A'))
        assertEquals("Aisle · behind a galley", two.describe(1, 'C'))
    }

    @Test
    fun aBoxAtASeatsSide_stillEndsTheFloorAhead() {
        // Row 2, marked extra legroom, is 119 cm behind row 1, an exit door in the wall 75 to 115 cm ahead of it; a
        // lavatory 30 cm ahead of it over A, B and 3 cm of C. The rows behind it have no floor between them.
        val seats = row(1, "ABC DEF", 100) + row(2, "ABC DEF", 300).map { it.copy(marks = setOf(SeatMap.Mark.EXTRA_LEGROOM)) } +
            (3..5).flatMap { row(it, "ABC DEF", 381 + (it - 3) * 81) }
        val doors = listOf(Door(false, 185, 40))
        val open = SeatMap(main = Deck(370, 1000, seats, doors = doors))
        assertEquals("Aisle · extra legroom, behind an exit", open.describe(2, 'C'))
        assertEquals("Aisle", open.describe(3, 'C'))
        // The lavatory at C's side ends its floor before the door: C isn't behind the lavatory, nor the exit.
        val m = SeatMap(main = Deck(370, 1000, seats, listOf(box(Kind.LAVATORY, Cells(0, 230, 113, 40))), doors))
        assertEquals("Middle · extra legroom, behind a lavatory", m.describe(2, 'B'))
        assertEquals("Aisle · extra legroom", m.describe(2, 'C'))
        assertEquals("Aisle · extra legroom, behind an exit", m.describe(2, 'D'))
    }

    @Test
    fun theUsualA380Cabin_frontAisleSeats_areNotBehindTheLavatoryOrGalleyAtTheirSide() {
        // Its first row behind a lavatory over A–B (just reaching C's side) and a galley over J–K (just reaching H's).
        val m = SeatMaps.templates(Aircraft(registration = "TEST", typeCode = "A388", seats = "C12 Y450")).first().map
        assertEquals("Window · behind a lavatory", m.describe(1, 'A'))
        assertEquals("Middle · behind a lavatory", m.describe(1, 'B'))
        assertEquals("Aisle", m.describe(1, 'C'))
        assertEquals("Aisle", m.describe(1, 'H'))
        assertEquals("Middle · behind a galley", m.describe(1, 'J'))
        assertEquals("Window · behind a galley", m.describe(1, 'K'))
    }

    @Test
    fun aDecksChip_countsTheUsersSeatsOnIt() {
        assertEquals("Main deck", SeatMap.deckLabel(MAIN, 0))
        assertEquals("Main deck · 1 of yours", SeatMap.deckLabel(MAIN, 1))
        assertEquals("Upper deck · 3 of yours", SeatMap.deckLabel(UPPER, 3))
    }

    @Test
    fun cabins_areNamedAsTheFlightsClasses() {
        assertEquals(listOf("First", "Business", "Premium Economy", "Economy"), "FCWY".map { SeatMap.CABIN_NAMES.getValue(it) })
        // In a seat's description, in lower case.
        val m = SeatMap(main = Deck(370, 1000, row(1, "ABC DEF", 100, cabin = 'W')))
        assertEquals("Window · premium economy", m.describe(1, 'A'))
    }

    /**
     * That each of [plan]'s doors is drawn on its wall's line and outside it, from 2 inside its ends, clear of every seat
     * and box (those cut along the walls where they come in, 1.5 inside them, aside).
     */
    private fun assertDoorsOutside(plan: SeatPlan) {
        val half = SeatPlan.DOOR_BAR / 2f
        for (d in plan.doors) {
            val bar = plan.doorBar(d)
            assertEquals(d.y + 2f, bar.first().y - half, 0.001f)
            assertEquals(d.y + d.h - 2f, bar.last().y + half, 0.001f)
            for (p in bar) {
                val wall = if (d.right) plan.fx + plan.fw - plan.inset(p.y) else plan.fx + plan.inset(p.y)
                // Its inner edge on the wall's line, the rest outside.
                assertEquals(wall, if (d.right) p.x - half else p.x + half, 0.001f)
                for (s in plan.seats.map { it.box } + if (plan.narrows) emptyList() else plan.shapes.flatMap { it.rects }) {
                    if (p.y + half <= s.y || p.y - half >= s.bottom) continue
                    assertTrue("door clear of what is at y ${s.y}", if (d.right) s.right < wall else s.x > wall)
                }
            }
        }
    }

    @Test
    fun exitDoors_areDrawnOnTheWallsAndOutside_coveringNothingInTheCabin() {
        // Seats and boxes right at both walls, a door beside each in each wall.
        val seats = row(1, "ABC DEF", 200, x = 0, w = 60, aisle = 10)
        val boxes = listOf(box(Kind.GALLEY, Cells(0, 100, 100, 80)), box(Kind.LAVATORY, Cells(270, 100, 100, 80)))
        val doors = listOf(Door(false, 100, 180), Door(true, 100, 180))
        val plan = SeatPlan(SeatMap(main = Deck(370, 1000, seats, boxes, doors)), 390f)
        assertEquals(2, plan.doors.size)
        assertDoorsOutside(plan)
        // Where the walls come in at the nose, along them: a door there, and one beside the first row behind it.
        val inNose = listOf(Door(false, 0, 90), Door(true, 0, 90), Door(true, 320, 81))
        val nose = SeatPlan(SeatMap(main = Deck(370, 1000, row(1, "ABC DEF", 320, x = 0, w = 60, aisle = 10), boxes, inNose, nose = Nose(300, 0.6f))), 390f)
        assertTrue(nose.inset(nose.y(0)) > nose.inset(nose.y(90)))
        assertDoorsOutside(nose)
    }

    @Test
    fun aShortExitDoor_isADot() {
        val plan = SeatPlan(SeatMap(main = Deck(370, 1000, row(1, "ABC DEF", 200), doors = listOf(Door(false, 500, 10)))), 390f)
        val bar = plan.doorBar(plan.doors.single())
        assertEquals(1, bar.size)
        assertEquals(plan.y(505), bar.single().y, 0.001f)
    }

    @Test
    fun aNewMapsType_suggestsTheAirlinersWithKnownCabinsFirst() {
        val planes = listOf("F2TH · Dassault Falcon 2000", "H53S · Sikorsky CH-53E", "B738 · Boeing 737-800", "A320 · Airbus A320", "B77W · Boeing 777-300ER")
        val sorted = typeSuggestions(planes)
        assertEquals(listOf("A320 · Airbus A320", "B738 · Boeing 737-800", "B77W · Boeing 777-300ER", "F2TH · Dassault Falcon 2000", "H53S · Sikorsky CH-53E"), sorted)
        // Before anything is typed, those first; typed, any type is found.
        assertEquals(sorted.take(3), rankedSuggestions(sorted, "", max = 3))
        assertEquals(listOf("F2TH · Dassault Falcon 2000"), rankedSuggestions(sorted, "falcon"))
    }

    @Test
    fun whatIsPicked_spansItsCellsFrontToBack() {
        val d = Deck(370, 1000, row(1, "ABC DEF", 100) + row(2, "ABC DEF", 181), listOf(box(Kind.GALLEY, Cells(0, 300, 100, 80), Cells(0, 380, 50, 40))))
        assertNull(pickedSpan(d, emptySet(), null, null, null))
        assertEquals(100 until 262, pickedSpan(d, setOf("1A", "2F"), null, null, null))
        assertEquals(181 until 262, pickedSpan(d, setOf("2C"), null, null, null))
        assertEquals(300 until 420, pickedSpan(d, emptySet(), null, 0, null))
        assertEquals(50 until 51, pickedSpan(d, emptySet(), Cells(10, 50, 1, 1), null, null))
        assertEquals(600 until 680, pickedSpan(d, emptySet(), null, null, Door(true, 600, 80)))
    }
}
