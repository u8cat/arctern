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

/**
 * How seats are described on made-up maps, in cm as the app's cells are: suite cabins with tables and ottomans beside
 * the seats, rows with seats one behind another, seats facing backward, and aisles narrowed in the nose.
 */
class SeatDescriptionTest {

    private fun box(kind: Kind, x: Int, y: Int, w: Int, h: Int) = Facility(kind, listOf(Cells(x, y, w, h)))

    /** Seats [letters] of row [n] side by side from cell [x] across, at cell [y], each [w] × [h] cells. */
    private fun seats(n: Int, letters: String, x: Int, y: Int, cabin: Char = 'Y', w: Int = 50, h: Int = 78, back: Boolean = false) =
        letters.mapIndexed { i, l -> Seat(n, l, cabin, x + i * w, y, w, h, facesBack = back) }

    private fun suite(n: Int, letter: Char, x: Int, y: Int, back: Boolean = false) = Seat(n, letter, 'C', x, y, 60, 90, facesBack = back)

    /** A one-deck map as it is kept; nothing in it is drawn over anything else, so all of it is kept. */
    private fun map(width: Int, length: Int, seats: List<Seat>, facilities: List<Facility> = emptyList(), doors: List<Door> = emptyList()): SeatMap =
        SeatMap(main = Deck(width, length, seats, facilities, doors)).normalized().also {
            assertEquals(seats.size, it.main.seats.size)
            assertEquals(facilities.size, it.main.facilities.size)
        }

    /**
     * Business 1-2-1. Row 1: A and L by the windows, E and G together in the middle half a row ahead, a table beside
     * each toward the aisle. Row 2: C and J in from the windows (tables by the walls), D and H apart with their tables
     * between them, an ottoman beside each toward the aisle at its front. Row 3: E, F and G in the middle with consoles
     * between them.
     */
    private val suites = map(
        540, 700,
        listOf(
            suite(1, 'A', 10, 200), suite(1, 'E', 205, 170), suite(1, 'G', 275, 170), suite(1, 'L', 470, 200),
            suite(2, 'C', 40, 350), suite(2, 'D', 180, 330), suite(2, 'H', 300, 330), suite(2, 'J', 440, 350),
            suite(3, 'A', 10, 500), suite(3, 'E', 170, 500), suite(3, 'F', 270, 500), suite(3, 'G', 370, 500), suite(3, 'L', 470, 500),
        ),
        listOf(
            box(Kind.TABLE, 70, 210, 45, 60), box(Kind.TABLE, 160, 180, 45, 60), box(Kind.TABLE, 335, 180, 45, 60), box(Kind.TABLE, 425, 210, 45, 60),
            box(Kind.TABLE, 0, 360, 40, 60), box(Kind.TABLE, 500, 360, 40, 60), box(Kind.TABLE, 240, 340, 30, 60), box(Kind.TABLE, 270, 340, 30, 60),
            box(Kind.OTTOMAN, 140, 320, 40, 45), box(Kind.OTTOMAN, 360, 320, 40, 45),
            box(Kind.TABLE, 235, 510, 30, 60), box(Kind.TABLE, 335, 510, 30, 60),
        ),
    )

    @Test
    fun tablesAndOttomansBesideSuites_onlyNarrowTheAisle() {
        // 45 cm of floor between the tables of row 1's A and E, 40 between row 2's C and the ottoman beside D.
        assertEquals("Window and aisle · business", suites.describe(1, 'A'))
        assertEquals("Aisle · business", suites.describe(1, 'E'))
        assertEquals(Position.AISLE, suites.position(1, 'G'))
        assertEquals(Position.WINDOW_AISLE, suites.position(1, 'L'))
        assertEquals(Position.WINDOW_AISLE, suites.position(2, 'C'))
        assertEquals(Position.AISLE, suites.position(2, 'D'))
        assertEquals(Position.AISLE, suites.position(2, 'H'))
        assertEquals(Position.WINDOW_AISLE, suites.position(2, 'J'))
        // Tables filling the floor between two seats, or leaving less than 30 cm of it, make no aisle.
        assertEquals(Position.AISLE, suites.position(3, 'E'))
        assertEquals(Position.MIDDLE, suites.position(3, 'F'))
        assertEquals(Position.AISLE, suites.position(3, 'G'))
    }

    @Test
    fun aLavatoryBehindTheLastRow_leavesItsAisle() {
        // Economy 3-3, the right block 10 cm further back; a lavatory behind the left one reaches 10 cm into the aisle,
        // behind where the two blocks stand side by side.
        val m = map(370, 300, seats(30, "ABC", 10, 100) + seats(30, "DEF", 210, 110), listOf(box(Kind.LAVATORY, 0, 182, 170, 90)))
        assertEquals(Position.AISLE, m.position(30, 'C'))
        assertEquals(Position.AISLE, m.position(30, 'D'))
        assertEquals(Position.MIDDLE, m.position(30, 'B'))
        // A box standing in the aisle itself, beside both, closes it.
        val blocked = map(370, 300, seats(30, "ABC", 10, 100) + seats(30, "DEF", 210, 110), listOf(box(Kind.CLOSET, 160, 120, 50, 40)))
        assertEquals(Position.WINDOW, blocked.position(30, 'A'))
        assertEquals(Position.MIDDLE, blocked.position(30, 'C'))
        assertEquals(Position.MIDDLE, blocked.position(30, 'D'))
    }

    /**
     * A made-up turboprop's front: row 1's A and B, C and D across the aisle, and its E and F ahead of C and D facing
     * backward, a closet and a lavatory in front of them; exit doors beside row 1, the right one a little further back.
     */
    private val turboprop = map(
        250, 500,
        seats(1, "AB", 5, 220) + seats(1, "CD", 145, 220) + seats(1, "EF", 145, 100, back = true) + seats(2, "AB", 5, 298) + seats(2, "CD", 145, 298),
        listOf(box(Kind.CLOSET, 0, 0, 90, 140), box(Kind.LAVATORY, 170, 0, 80, 95)),
        listOf(Door(false, 150, 70), Door(true, 200, 80)),
    )

    @Test
    fun seatsOneBehindAnother_areComparedWithThoseBesideThem() {
        assertEquals(Position.WINDOW, turboprop.position(1, 'A'))
        assertEquals(Position.AISLE, turboprop.position(1, 'B'))
        assertEquals(Position.AISLE, turboprop.position(1, 'C'))
        assertEquals(Position.WINDOW, turboprop.position(1, 'D')) // F, ahead of it, is no seat further right
        assertEquals(Position.AISLE, turboprop.position(1, 'E')) // B, across the aisle though further back, is further left
        assertEquals(Position.WINDOW, turboprop.position(1, 'F'))
        assertEquals(Position.WINDOW, turboprop.position(2, 'D'))
    }

    @Test
    fun aSeatFacingBackward_isDescribedByWhatIsTowardTheTail() {
        // E and F face C and D across 42 cm, the exit doors beside that floor; the lavatory is at their backs. Marked
        // extra legroom, they are behind an exit.
        assertEquals("Aisle · exit row, faces backward", turboprop.describe(1, 'E'))
        assertEquals("Window · exit row", turboprop.describe(1, 'D'))
        val marked = turboprop.copy(main = turboprop.main.copy(seats = turboprop.main.seats.map { it.copy(marks = setOf(SeatMap.Mark.EXTRA_LEGROOM)) }))
        assertEquals("Aisle · exit row, extra legroom, behind an exit, faces backward", marked.describe(1, 'E'))
        assertEquals("Window · exit row, extra legroom, behind an exit, faces backward", marked.describe(1, 'F'))
        assertEquals("Window · exit row, extra legroom, behind an exit", marked.describe(1, 'D'))
        // Business: 1A with a galley at its back faces 2A across 90 cm; 3A, 1.1 m behind 2A's back, faces an ottoman 30 cm
        // away (4A behind it); 1C faces a lavatory 30 cm away.
        val m = map(
            300, 800,
            listOf(suite(1, 'A', 10, 120, back = true), suite(1, 'C', 150, 120, back = true), suite(2, 'A', 10, 300), suite(3, 'A', 10, 500, back = true), suite(4, 'A', 10, 700)),
            listOf(box(Kind.GALLEY, 0, 0, 120, 115), box(Kind.LAVATORY, 140, 240, 100, 90), box(Kind.OTTOMAN, 15, 620, 40, 40)),
        )
        assertEquals("Window and aisle · business · faces backward", m.describe(1, 'A'))
        assertEquals("Window and aisle · business · behind a lavatory, faces backward", m.describe(1, 'C'))
        // 2A and 3A, alone in their rows, have the aisle on their right: 2A's toward the lavatory, 3A's where 1C stands.
        assertEquals("Window and aisle · business", m.describe(2, 'A'))
        assertEquals("Window and aisle · business · faces backward", m.describe(3, 'A'))
    }

    @Test
    fun aRowReachingIntoTheNext_isTheSeatAhead() {
        // Economy at a 76 cm pitch, each seat 80 deep: a row's cells reach 4 cm into the next one's (its solid part
        // doesn't). Row 1 is behind a partition with a bassinet; the rows behind it have no floor in front.
        val m = map(
            200, 600, (1..4).flatMap { seats(it, "ABC", 10, 160 + (it - 1) * 76, h = 80) },
            listOf(Facility(Kind.PARTITION, listOf(Cells(0, 100, 200, 0))), box(Kind.BASSINET, 10, 105, 50, 40)),
        )
        assertEquals("Window · behind a partition, bassinet position", m.describe(1, 'A'))
        assertEquals("Window", m.describe(2, 'A'))
        assertEquals("Window", m.describe(3, 'A'))
        assertEquals("Middle", m.describe(4, 'B'))
        // Facing backward, toward the tail: the row behind reaches into each one's cells; a lavatory 28 cm behind the last.
        val back = map(200, 500, (1..3).flatMap { seats(it, "AB", 10, 100 + (it - 1) * 76, h = 80, back = true) }, listOf(box(Kind.LAVATORY, 0, 360, 200, 60)))
        assertEquals("Window · faces backward", back.describe(1, 'A'))
        assertEquals("Window · faces backward", back.describe(2, 'A'))
        assertEquals("Window · behind a lavatory, faces backward", back.describe(3, 'A'))
    }

    @Test
    fun aBassinetBeyondAPartition_isForTheSeatsFacingIt() {
        // 1A faces backward toward a partition 70 cm behind it; the bassinet hangs on the partition's far side, before 2A.
        val m = map(
            200, 500, listOf(suite(1, 'A', 10, 100, back = true), suite(2, 'A', 10, 330)),
            listOf(Facility(Kind.PARTITION, listOf(Cells(0, 260, 200, 0))), box(Kind.BASSINET, 15, 262, 50, 40)),
        )
        assertEquals("Window · business · behind a partition, faces backward", m.describe(1, 'A'))
        assertEquals("Window · business · behind a partition, bassinet position", m.describe(2, 'A'))
    }

    /** Economy 3-4-3, rows 1 and 2 in the nose with their outer blocks moved in so that [nose] cm are left of each aisle. */
    private fun nose(nose: Int) = map(
        654, 500,
        (1..4).flatMap { r ->
            val y = 100 + (r - 1) * 80
            val inset = if (r <= 2) 60 - nose else 0
            seats(r, "ABC", 17 + inset, y) + seats(r, "DEFG", 227, y) + seats(r, "HJK", 487 - inset, y)
        },
    )

    @Test
    fun anAisleNarrowedByTheWalls_isStillAnAisle() {
        // 20 cm left between C and D, G and H, which have 60 between them in rows 3 and 4.
        val m = nose(20)
        assertEquals("Aisle", m.describe(1, 'C'))
        assertEquals(Position.AISLE, m.position(1, 'D'))
        assertEquals(Position.AISLE, m.position(2, 'C'))
        assertEquals(Position.AISLE, m.position(2, 'D'))
        assertEquals(Position.AISLE, m.position(2, 'G'))
        assertEquals(Position.AISLE, m.position(2, 'H'))
        assertEquals(Position.MIDDLE, m.position(2, 'B'))
        assertEquals(Position.WINDOW, m.position(2, 'A'))
        assertEquals(Position.AISLE, m.position(3, 'C'))
        // Less than 20 cm is no aisle.
        assertEquals(Position.MIDDLE, nose(15).position(1, 'C'))
        assertEquals(Position.MIDDLE, nose(15).position(2, 'H'))
        // Business 2-2 with 20 cm between the seats of each pair in every row: no aisle there.
        val pairs = map(340, 400, (1..3).flatMap { r -> listOf(suite(r, 'A', 10, r * 100), suite(r, 'C', 90, r * 100), suite(r, 'D', 190, r * 100), suite(r, 'F', 270, r * 100)) })
        assertEquals(Position.WINDOW, pairs.position(2, 'A'))
        assertEquals(Position.AISLE, pairs.position(2, 'C'))
        assertEquals(Position.AISLE, pairs.position(2, 'D'))
        assertEquals(Position.WINDOW, pairs.position(2, 'F'))
    }
}
