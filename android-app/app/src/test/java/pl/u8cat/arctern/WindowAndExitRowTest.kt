package pl.u8cat.arctern

import org.junit.Assert.assertEquals
import org.junit.Test
import pl.u8cat.arctern.data.SeatMap
import pl.u8cat.arctern.data.SeatMap.Cells
import pl.u8cat.arctern.data.SeatMap.Deck
import pl.u8cat.arctern.data.SeatMap.Door
import pl.u8cat.arctern.data.SeatMap.Facility
import pl.u8cat.arctern.data.SeatMap.Kind
import pl.u8cat.arctern.data.SeatMap.Position
import pl.u8cat.arctern.data.SeatMap.Seat
import pl.u8cat.arctern.util.SeatPlan
import kotlin.math.ceil

/**
 * Which side of a seat is by the window, on made-up maps in cm as the app's cells are: a seat is by the window only where
 * nothing but a narrow strip of floor is between it and the walls, not beside open floor where seats stand in other rows
 * or toward a lavatory across an aisle. And which rows are exit rows: those an exit door stands beside, not those whose
 * backs or fronts it only grazes.
 */
class WindowAndExitRowTest {

    private fun box(kind: Kind, x: Int, y: Int, w: Int, h: Int) = Facility(kind, listOf(Cells(x, y, w, h)))

    /** Seats [letters] of row [n] side by side from cell [x] across, at cell [y], each [w] × [h] cells. */
    private fun seats(n: Int, letters: String, x: Int, y: Int, cabin: Char = 'Y', w: Int = 50, h: Int = 78) =
        letters.mapIndexed { i, l -> Seat(n, l, cabin, x + i * w, y, w, h) }

    /** A one-deck map as it is kept; nothing in it is drawn over anything else, so all of it is kept. */
    private fun map(width: Int, length: Int, seats: List<Seat>, facilities: List<Facility> = emptyList(), doors: List<Door> = emptyList(), tail: SeatMap.Taper? = null) =
        SeatMap(main = Deck(width, length, seats, facilities, doors, tail = tail)).normalized().also {
            assertEquals(seats.size, it.main.seats.size)
            assertEquals(facilities.size, it.main.facilities.size)
        }

    @Test
    fun aMiddleBlockWithEmptySides_isBesideTheAisles() {
        // 3-4-3: row 51 has only its middle block, with the floor where the rows ahead and behind have their side blocks.
        val m = map(
            600, 400,
            seats(50, "ABC", 10, 100) + seats(50, "DEFG", 200, 100) + seats(50, "HJK", 440, 100) +
                seats(51, "DEFG", 200, 180) +
                seats(52, "ABC", 10, 260) + seats(52, "DEFG", 200, 260) + seats(52, "HJK", 440, 260),
        )
        assertEquals(Position.AISLE, m.position(51, 'D'))
        assertEquals(Position.MIDDLE, m.position(51, 'E'))
        assertEquals(Position.AISLE, m.position(51, 'G'))
        assertEquals(Position.WINDOW, m.position(50, 'A'))
        assertEquals(Position.AISLE, m.position(50, 'C'))
        assertEquals(Position.WINDOW, m.position(52, 'K'))
    }

    @Test
    fun anAisleSeatAcrossFromALavatory_isNoWindowSeat() {
        // Row 7 has D, E and F only: a lavatory stands across the aisle from 7D, where the rows behind have A, B and C.
        val m = map(
            370, 1100,
            seats(7, "DEF", 214, 775, h = 83) + seats(8, "ABC", 6, 856, h = 83) + seats(8, "DEF", 214, 856, h = 83),
            listOf(box(Kind.LAVATORY, 0, 730, 116, 78)),
        )
        assertEquals("Aisle", m.describe(7, 'D'))
        assertEquals("Middle", m.describe(7, 'E'))
        assertEquals("Window", m.describe(7, 'F'))
        assertEquals("Window", m.describe(8, 'A'))
        assertEquals("Aisle", m.describe(8, 'C'))
    }

    @Test
    fun aLoneSeatAndASeatLeftOut_areBesideTheFloorWhereTheirNeighboursWouldBe() {
        // Row 8 has C alone on the left (A and B empty); row 15 leaves out A and F, as at an exit; the walls are straight.
        val m = map(
            370, 1400,
            seats(7, "ABC", 6, 400) + seats(7, "DEF", 214, 400) + seats(8, "C", 106, 480) + seats(8, "DEF", 214, 480) +
                seats(9, "ABC", 6, 560) + seats(9, "DEF", 214, 560) +
                seats(14, "ABC", 6, 1000) + seats(14, "DEF", 214, 1000) + seats(15, "BC", 56, 1100) + seats(15, "DE", 214, 1100) +
                seats(16, "ABC", 6, 1200) + seats(16, "DEF", 214, 1200),
        )
        assertEquals("Aisle", m.describe(8, 'C'))
        assertEquals("Window", m.describe(8, 'F'))
        assertEquals("Aisle", m.describe(15, 'B'))
        assertEquals("Aisle", m.describe(15, 'C'))
        assertEquals("Aisle", m.describe(15, 'E'))
        assertEquals("Window", m.describe(14, 'A'))
        assertEquals("Window", m.describe(16, 'F'))
    }

    @Test
    fun aSeatLeftOutWhereTheWallsComeIn_leavesTheNextByTheWindow() {
        // The walls come in from 400 cm to 60% of the width at the back (1000 cm). Rows 1-3 each have their A and F 2 cm
        // inside the walls, the others beside them; row 4, the last, leaves out A and F, its B to E where row 3's are.
        val tail = SeatMap.Taper(400, 0.6f)
        val plan = SeatPlan(SeatMap(main = Deck(420, 1000, tail = tail)), 390f)
        fun walls(y: Int) = ceil(maxOf(plan.inset(plan.y(y)), plan.inset(plan.y(y + 78))) / SeatMap.CELL).toInt()
        val rows = (1..3).flatMap { n -> (500 + (n - 1) * 80).let { y -> seats(n, "ABC", walls(y) + 2, y) + seats(n, "DEF", 420 - walls(y) - 152, y) } }
        fun x(letter: Char) = rows.first { it.row == 3 && it.letter == letter }.x
        val last = seats(4, "BC", x('B'), 740) + seats(4, "DE", x('D'), 740)
        val m = map(420, 1000, rows + last, tail = tail)
        // Row 3's A, as far from the walls as it is, wouldn't fit beside 4B: the walls come in further there.
        assertEquals("Window", m.describe(4, 'B'))
        assertEquals("Aisle", m.describe(4, 'C'))
        assertEquals("Window", m.describe(4, 'E'))
        // With straight walls, A and F are left out of row 4, and 4B and 4E are beside the floor where they would be.
        val straight = map(420, 1000, rows + last)
        assertEquals("Aisle", straight.describe(4, 'B'))
        assertEquals("Aisle", straight.describe(4, 'E'))
    }

    @Test
    fun suitesWithRoomByTheWindow_stayWindowSeats() {
        // Business 1-2-1 with 45 cm of floor between A and L and the walls (their consoles not drawn), and staggered B
        // and E between the rows ahead and behind's A and C, D and F (as alternating 2-2 and 1-1 rows).
        val suites = map(
            540, 400,
            listOf(1, 2).flatMap { n -> listOf(Seat(n, 'A', 'C', 45, 100 * n, 60, 90), Seat(n, 'E', 'C', 205, 100 * n, 60, 90), Seat(n, 'F', 'C', 275, 100 * n, 60, 90), Seat(n, 'L', 'C', 435, 100 * n, 60, 90)) },
        )
        assertEquals("Window and aisle · business", suites.describe(1, 'A'))
        assertEquals("Window and aisle · business", suites.describe(2, 'L'))
        assertEquals("Aisle · business", suites.describe(1, 'E'))
        val staggered = map(
            490, 800,
            listOf(1, 3).flatMap { n -> listOf(9, 149, 269, 409).zip("ACDF".toList()).map { (x, l) -> Seat(n, l, 'C', x, 200 + 100 * n, 70, 100) } } +
                listOf(Seat(2, 'B', 'C', 79, 400, 70, 100), Seat(2, 'E', 'C', 339, 400, 70, 100)),
        )
        assertEquals("Window and aisle · business", staggered.describe(2, 'B'))
        assertEquals("Window and aisle · business", staggered.describe(2, 'E'))
        assertEquals("Window and aisle · business", staggered.describe(1, 'A'))
        assertEquals("Aisle · business", staggered.describe(3, 'C'))
    }

    /** A 737's overwing exits, as drawn: rows of A, B and C, the doors' fronts beside the floor ahead of rows 16 and 17. */
    private fun overwing(doors: List<Door>) = map(
        353, 1700,
        listOf(14 to 1142, 15 to 1215, 16 to 1309, 17 to 1403, 18 to 1481).flatMap { (n, y) -> seats(n, "ABC", 8, y, h = 75) },
        doors = doors,
    )

    @Test
    fun aDoorGrazingTheBacksOfTheRowAhead_makesNoExitRow() {
        val m = overwing(listOf(Door(false, 1280, 54), Door(true, 1280, 54), Door(false, 1377, 53), Door(true, 1377, 53)))
        // The first door reaches 10 cm into row 15's cells, but only the room behind its seats' backs.
        assertEquals("Window", m.describe(15, 'A'))
        assertEquals("Window · exit row", m.describe(16, 'A'))
        assertEquals("Window · exit row", m.describe(17, 'A'))
        assertEquals("Window", m.describe(18, 'A'))
        // A door beside the back 5 cm of row 15's seats leaves it no exit row; beside their back 10 cm, it makes it one.
        assertEquals("Window", overwing(listOf(Door(false, 1269, 65))).describe(15, 'A'))
        assertEquals("Window · exit row", overwing(listOf(Door(false, 1264, 70))).describe(15, 'A'))
    }

    @Test
    fun aDoorReachingTheFrontsOfTheRowBehind_makesItAnExitRow() {
        // Row 18 right behind a door: the door reaches 5 cm into the front of its seats, or 1 cm.
        assertEquals("Window · exit row", overwing(listOf(Door(false, 1377, 109))).describe(18, 'A'))
        assertEquals("Window · exit row", overwing(listOf(Door(false, 1377, 105))).describe(18, 'A'))
        // One ending at their front, short of it, leaves it no exit row.
        assertEquals("Window", overwing(listOf(Door(false, 1377, 104))).describe(18, 'A'))
    }

    @Test
    fun aLongDoor_isBesideTwoRows() {
        // A 120 cm door beside rows 16 and 17 (at a 76 cm pitch), reaching 5 cm into the room behind row 15's backs.
        val m = map(353, 1400, (14..18).flatMap { seats(it, "ABC", 8, 1000 + (it - 16) * 76, h = 76) }, doors = listOf(Door(false, 995, 120), Door(true, 995, 120)))
        assertEquals("Window", m.describe(15, 'A'))
        assertEquals("Window · exit row", m.describe(16, 'A'))
        assertEquals("Window · exit row", m.describe(17, 'A'))
        assertEquals("Window", m.describe(18, 'A'))
        assertEquals("Middle · exit row", m.describe(16, 'B'))
    }
}
