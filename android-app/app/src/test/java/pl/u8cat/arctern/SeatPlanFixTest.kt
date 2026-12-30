package pl.u8cat.arctern

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.u8cat.arctern.data.SeatMap
import pl.u8cat.arctern.data.SeatMap.Cells
import pl.u8cat.arctern.data.SeatMap.Deck
import pl.u8cat.arctern.data.SeatMap.Door
import pl.u8cat.arctern.data.SeatMap.Facility
import pl.u8cat.arctern.data.SeatMap.Kind
import pl.u8cat.arctern.data.SeatMap.Seat
import pl.u8cat.arctern.util.SeatPlan

/** The seat map drawing: seat letters where rows overlap, pictograms in small and L-shaped boxes, exit signs beside row numbers. */
class SeatPlanFixTest {

    /** A row of seats: [letters] ("ABC DEF") from cell [x] across, at cell [y], each [w] × [h] cells, aisles [aisle] cells. */
    private fun row(n: Int, letters: String, y: Int, cabin: Char = 'Y', x: Int = 10, w: Int = 50, h: Int = 81, aisle: Int = 50): List<Seat> {
        var cx = x
        return letters.split(' ').flatMapIndexed { b, block ->
            if (b > 0) cx += aisle
            block.map { l -> Seat(n, l, cabin, cx, y, w, h).also { cx += w } }
        }
    }

    private fun box(kind: Kind, vararg boxes: Cells) = Facility(kind, boxes.toList())

    /** That [shape]'s pictogram, a square [SeatPlan.Shape.iconSize] across in its icon box's middle, is all in its boxes and inside the walls. */
    private fun assertPictogramInside(plan: SeatPlan, shape: SeatPlan.Shape) {
        val size = shape.iconSize
        assertTrue("${shape.kind} has a pictogram", size >= SeatPlan.MIN_ICON)
        val i = shape.icon
        assertTrue(size <= i.w && size <= i.h)
        val cx = i.x + i.w / 2f
        val cy = i.y + i.h / 2f
        for (x in listOf(cx - size / 2f, cx, cx + size / 2f)) for (y in listOf(cy - size / 2f, cy, cy + size / 2f)) {
            assertTrue("$x, $y in ${shape.kind}", shape.rects.any { it.contains(x, y) })
            assertTrue("$x, $y inside the walls", x >= plan.fx + plan.inset(y) + 1.5f && x <= plan.fx + plan.fw - plan.inset(y) - 1.5f)
        }
    }

    @Test
    fun letters_showOnceOnEachColumnsFirstSeat_whereRowsOverlap() {
        // Seats 81 cm long every 76 cm, their cells reaching 5 cm into the next row's: premium economy in rows 1–2,
        // economy in 3–6; behind a gap, row 7 of two seats moved a seat across (A where B is), then rows 8 and 9.
        val seats = mutableListOf<Seat>()
        for (r in 1..6) seats += row(r, "ABC DEF", 100 + (r - 1) * 76, if (r <= 2) 'W' else 'Y')
        seats += listOf(Seat(7, 'A', 'Y', 60, 700, 50, 81), Seat(7, 'C', 'Y', 110, 700, 50, 81))
        seats += row(8, "ABC DEF", 779)
        seats += row(9, "ABC DEF", 855)
        val plan = SeatPlan(SeatMap(main = Deck(370, 1000, seats)), 390f)
        fun labelled(id: String) = plan.seats.first { it.id == id }.labelled
        for (l in "ABCDEF") {
            assertTrue(labelled("1$l"))
            assertFalse(labelled("2$l"))
            assertTrue(labelled("3$l")) // behind another cabin
            for (r in 4..6) assertFalse(labelled("$r$l"))
            assertFalse(labelled("9$l"))
        }
        // Where the column ahead has another letter, and the seat behind that one.
        assertTrue(labelled("7A")) // behind 6B
        assertFalse(labelled("7C"))
        assertTrue(labelled("8B")) // behind 7A
        assertFalse(labelled("8A"))
        assertFalse(labelled("8C"))
        assertFalse(labelled("8D"))
    }

    @Test
    fun aPictogram_isDrawnInItsSize() {
        // Roomy: 4 above and below it, 3 at each side, 16 at most.
        assertEquals(16f, SeatPlan.iconSizeIn(40f, 40f), 0.001f)
        assertEquals(12f, SeatPlan.iconSizeIn(30f, 20f), 0.001f)
        // Shallow: three quarters of the box's narrower side, up to 8; none under 6.
        assertEquals(8f, SeatPlan.iconSizeIn(38f, 15.3f), 0.001f)
        assertEquals(6.75f, SeatPlan.iconSizeIn(30f, 9f), 0.001f)
        assertEquals(0f, SeatPlan.iconSizeIn(30f, 7f), 0.001f)
    }

    @Test
    fun anLShapedLavatory_showsItsPictogram_whereTheWallsComeIn() {
        // A made-up ATR 72-600: 2-2 rows, and behind the rear doors a lavatory narrowing to the back, where the cabin
        // narrows into the tail.
        val seats = (1..17).flatMap { row(it, "AB CD", 258 + (it - 1) * 73, x = 9, w = 49, h = 77, aisle = 41) }
        val lavatory = box(Kind.LAVATORY, Cells(30, 1650, 85, 50), Cells(45, 1700, 70, 50))
        val map = SeatMap(main = Deck(257, 1784, seats, listOf(lavatory), listOf(Door(false, 1570, 78), Door(true, 1580, 62))), typeCode = "AT76")
        val plan = SeatPlan(map, 390f)
        val shape = plan.shapes.single { it.kind == Kind.LAVATORY }
        assertTrue(plan.inset(shape.icon.y + shape.icon.h / 2f) > 0f)
        // In its upright, the foot being too low for a pictogram of more than 8.
        assertTrue(shape.iconSize >= 12f)
        assertPictogramInside(plan, shape)
    }

    @Test
    fun shallowBoxes_showTheirPictograms() {
        // A made-up Superjet: a lavatory and a galley 54 cm deep at the cabin's front in the nose.
        val seats = (1..3).flatMap { row(it, "AC DF", 242 + (it - 1) * 97, 'C', x = 9, w = 52, h = 97, aisle = 72) } +
            (6..20).flatMap { row(it, "AC DEF", 600 + (it - 6) * 76, x = 7, aisle = 60) }
        val front = listOf(box(Kind.LAVATORY, Cells(0, 0, 125, 54)), box(Kind.GALLEY, Cells(195, 0, 129, 54)))
        val plan = SeatPlan(SeatMap(main = Deck(324, 1925, seats, front), typeCode = "SU95"), 390f)
        assertTrue(plan.noseEnd != null)
        for (kind in listOf(Kind.LAVATORY, Kind.GALLEY)) assertPictogramInside(plan, plan.shapes.single { it.kind == kind })
    }

    @Test
    fun aUShapedSnackBar_showsItsPictogramInALeg_whenItsBarIsTooLow() {
        val bar = box(Kind.SNACK_BAR, Cells(100, 1000, 200, 25), Cells(100, 1025, 45, 40), Cells(255, 1025, 45, 40))
        val plan = SeatPlan(SeatMap(main = Deck(370, 1500, row(1, "ABC DEF", 100), listOf(bar))), 390f)
        val shape = plan.shapes.single()
        val cx = shape.icon.x + shape.icon.w / 2f
        assertTrue(cx < plan.x(145) || cx > plan.x(255))
        assertPictogramInside(plan, shape)
    }

    @Test
    fun exitSigns_keepClearOfTheRowNumbersTheyWouldMeet() {
        // 2-2 rows 78 cm apart; a left door from 70 cm into row 9's cells to 2 cm before row 11's: beside rows 9 and 10,
        // its middle beside row 10's number.
        val seats = (1..12).flatMap { row(it, "AB CD", 226 + (it - 1) * 78, x = 5, w = 50, h = 78, aisle = 41) }
        val plan = SeatPlan(SeatMap(main = Deck(251, 1222, seats, doors = listOf(Door(false, 920, 80)))), 390f)
        val door = plan.doors.single()
        assertTrue(door.beside)
        assertEquals(9, door.row)
        // The row numbers as drawn: right-aligned left of the seats, about 6 a digit and 12 high.
        val numbers = plan.rowLabels.associate { r -> r.row to (6f * r.row.toString().length).let { w -> SeatPlan.Box(r.right - w, r.centerY - 6f, w, 12f) } }
        val cy = door.y + door.h / 2f
        // Beyond row 9's number, the sign would cover row 10's: it goes 3 left of that one.
        val ten = numbers.getValue(10)
        val right = SeatPlan.leftOf(numbers.values.toList(), plan.fx - 8f - 6f - 3f, cy - 6f, cy + 6f)
        assertEquals(ten.x - 3f, right, 0.01f)
        // Where it meets no number, it stays.
        assertEquals(plan.fx - 11f, SeatPlan.leftOf(numbers.values.toList(), plan.fx - 11f, plan.y(0), plan.y(100)), 0.01f)
    }
}
