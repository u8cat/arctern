package pl.u8cat.arctern

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.u8cat.arctern.data.SeatMap
import pl.u8cat.arctern.data.SeatMap.Cells
import pl.u8cat.arctern.data.SeatMap.Companion.CELL
import pl.u8cat.arctern.data.SeatMap.Companion.MAIN
import pl.u8cat.arctern.data.SeatMap.Companion.UPPER
import pl.u8cat.arctern.data.SeatMap.Deck
import pl.u8cat.arctern.data.SeatMap.Facility
import pl.u8cat.arctern.data.SeatMap.Kind
import pl.u8cat.arctern.data.SeatMap.Seat
import pl.u8cat.arctern.util.SeatEdits
import pl.u8cat.arctern.util.SeatPlan

/**
 * The seat map editor keeps seats clear of the walls as drawn where they come in at the nose and into the tail, and a
 * deck no longer than its type's cabin.
 */
class SeatEditsFixTest {

    /** A row of seats [letters] ("ABC DEF") from cell [x] across, at cell [y], each [w] × [h] cells, aisles [aisle] cells. */
    private fun row(n: Int, letters: String, y: Int, x: Int = 10, w: Int = 50, h: Int = 80, aisle: Int = 50): List<Seat> {
        var cx = x
        return letters.split(' ').flatMapIndexed { b, block ->
            if (b > 0) cx += aisle
            block.map { l -> Seat(n, l, 'Y', cx, y, w, h).also { cx += w } }
        }
    }

    private fun box(kind: Kind, x: Int, y: Int, w: Int, h: Int) = Facility(kind, listOf(Cells(x, y, w, h)))

    /** As good as touching a wall: what the editor lets a seat's solid part reach past one, in dp. */
    private val touch = 0.05f

    /**
     * How far the walls of [map]'s [deck], drawn as its type's, reach into the solid parts of the seats [labels] (all:
     * null), in dp; 0 or less when they don't.
     */
    private fun cut(map: SeatMap, labels: Collection<String>? = null, deck: Int = MAIN): Float {
        val plan = SeatPlan(map, 420f, deck = deck)
        val d = map.deck(deck)!!
        return d.seats.filter { labels == null || it.label in labels }.maxOf { s ->
            s.cushion.maxOf { (x, y) ->
                val inset = plan.inset(plan.y(0) + y * CELL)
                maxOf(inset - x * CELL, x * CELL - (plan.fw - inset))
            }
        }
    }

    /**
     * A made-up A320 cabin, 3.70 m wide and 12 m long: a galley at the front, economy 3-3 in rows 1–6 (as wide as the
     * cabin), row 7 2-2 and moved in where the cabin narrows into the tail, lavatories at the back.
     */
    private val cabin = SeatMap(
        main = Deck(
            370, 1200,
            (1..6).flatMap { row(it, "ABC DEF", 200 + (it - 1) * 80) } + row(7, "AC DF", 980, x = 30, aisle = 110),
            listOf(box(Kind.GALLEY, 0, 0, 370, 100), box(Kind.LAVATORY, 0, 1150, 150, 50), box(Kind.LAVATORY, 220, 1150, 150, 50)),
        ),
        typeCode = "A320",
    )

    /** A made-up A320 cabin 9 m long with economy 3-3 in rows 1–6 and nothing behind them. */
    private val short = SeatMap(main = Deck(370, 900, (1..6).flatMap { row(it, "ABC DEF", 200 + (it - 1) * 80) }), typeCode = "A320")

    @Test
    fun theCabinsAsDrawn_cutNoSeat() {
        assertTrue(cut(cabin) <= touch)
        assertTrue(cut(short) <= touch)
    }

    @Test
    fun rowsAddedBehindAll_whereTheCabinNarrows_areRefused() {
        // Two rows behind the lavatories, from 12 m to 13.6 m: the deck made only as long as they need, the walls
        // narrowing into the tail there would cut their window seats.
        val two = SeatEdits.Rows('Y', "ABC DEF", 31, 2, 50, 80, 50)
        assertNull(SeatEdits.addRows(cabin, MAIN, two, null))
        // The type given for the map's walls when it has none of its own.
        assertNull(SeatEdits.addRows(cabin.copy(typeCode = ""), MAIN, two, null, "A320"))
        // Straight walls without a type: only as long as they need.
        assertEquals(1360, SeatEdits.addRows(cabin.copy(typeCode = ""), MAIN, two, null)!!.first.main.length)
        // On a deck as long as the A320's cabin, they fit behind the lavatories, the deck as it is.
        val full = cabin.copy(main = cabin.main.copy(length = 2729))
        val (m, added) = SeatEdits.addRows(full, MAIN, two, null)!!
        assertEquals(1200, m.main.seats.first { it.label == "31A" }.y)
        assertEquals(2729, m.main.length)
        assertTrue(cut(m, added) <= touch)
        assertTrue(cut(m) <= touch)
        // Rows reaching past the A320's cabin are refused; a deck of no type grows for them.
        val many = SeatEdits.Rows('Y', "ABC DEF", 31, 20, 50, 80, 50)
        assertNull(SeatEdits.addRows(full, MAIN, many, null))
        assertEquals(2800, SeatEdits.addRows(full.copy(typeCode = ""), MAIN, many, null)!!.first.main.length)
    }

    @Test
    fun rowsWhereTheWallsCutThem_areRefused() {
        val rows = SeatEdits.Rows('Y', "ABC DEF", 31, 1, 50, 80, 50)
        // From a cell where the cabin narrows: refused, with the lavatories behind them or nothing.
        assertNull(SeatEdits.addRows(cabin, MAIN, rows, 1065))
        val open = cabin.copy(main = cabin.main.copy(facilities = cabin.main.facilities.take(1)))
        assertNull(SeatEdits.addRows(open, MAIN, rows, 1065))
        // Straight walls: they fit as the deck is.
        assertEquals(1200, SeatEdits.addRows(cabin.copy(typeCode = ""), MAIN, rows, 1065)!!.first.main.length)
        // On a deck as long as the A320's cabin, its narrowing is far behind them.
        val (m, added) = SeatEdits.addRows(open.copy(main = open.main.copy(length = 2729)), MAIN, rows, 1065)!!
        assertEquals(2729, m.main.length)
        assertTrue(cut(m, added) <= touch)
    }

    @Test
    fun rowsOnAnEmptyDeck_startWhereTheNoseLetsThem() {
        val four = SeatEdits.Rows('Y', "ABC DEF", 1, 4, 50, 80, 50)
        // An empty deck as long as the A320's cabin, as a new map starts.
        val empty = SeatMap(main = Deck(370, 2729), typeCode = "A320")
        val (m, added) = SeatEdits.addRows(empty, MAIN, four, null)!!
        val top = m.main.seats.minOf { it.y }
        assertTrue(top > 0)
        assertEquals(2729, m.main.length)
        assertTrue(cut(m, added) <= touch)
        // At the front, where the cabin is narrower in the nose, the walls would cut them.
        assertTrue(cut(m.copy(main = m.main.copy(seats = m.main.seats.map { it.copy(y = it.y - top) }))) > touch)
        // A deck shorter than they need, made only as long as that: its narrowing into the tail would cut them.
        assertNull(SeatEdits.addRows(SeatMap(main = Deck(370, 80), typeCode = "A320"), MAIN, four, null))
        // An A380's upper deck, empty as the editor starts it, as long as its cabin: in its nose.
        val three = SeatEdits.Rows('Y', "AC DEFG HK", 1, 3, 50, 80, 50)
        val upper = SeatMap(upper = Deck(580, 4615), typeCode = "A388")
        val (u, up) = SeatEdits.addRows(upper, UPPER, three, null)!!
        assertTrue(u.upper!!.seats.minOf { it.y } > 0)
        assertEquals(4615, u.upper!!.length)
        assertTrue(cut(u, up, UPPER) <= touch)
        assertNull(SeatEdits.addRows(SeatMap(upper = Deck(580, 80), typeCode = "A388"), UPPER, three, null))
    }

    @Test
    fun seatsMovedOrResizedIntoTheWalls_areRefused() {
        val d = cabin.main
        // 7A, 3 m into the narrowing: 10 cm toward the wall is room, 20 cm the wall cuts it.
        assertNotNull(SeatEdits.moved(d, setOf("7A"), -10, 0, MAIN, "A320"))
        assertNull(SeatEdits.moved(d, setOf("7A"), -20, 0, MAIN, "A320"))
        assertNotNull(SeatEdits.moved(d, setOf("7A"), -20, 0)) // straight walls
        // 7F made wider toward the wall.
        assertNotNull(SeatEdits.resized(d, setOf("7F"), 60, null, MAIN, "A320"))
        assertNull(SeatEdits.resized(d, setOf("7F"), 70, null, MAIN, "A320"))
        assertNotNull(SeatEdits.resized(d, setOf("7F"), 70, null))
        // A whole row further into the narrowing: its window seats cut.
        val row6 = short.main.seats.filter { it.row == 6 }.map { it.label }.toSet()
        assertNotNull(SeatEdits.moved(short.main, row6, 0, 10, MAIN, "A320"))
        assertNull(SeatEdits.moved(short.main, row6, 0, 40, MAIN, "A320"))
        assertNotNull(SeatEdits.moved(short.main, row6, 0, 40))
    }

    @Test
    fun aSeatTheWallsCutAlready_mayMoveOutOfThemButNotFurtherIn() {
        // The cabin's own narrowing from 5 m to 60 % of its width cuts row 6's window seats.
        val d = short.main.copy(tail = SeatMap.Taper(500, 0.6f))
        val narrowed = short.copy(typeCode = "", main = d)
        assertTrue(cut(narrowed, setOf("6A")) > touch)
        assertNotNull(SeatEdits.moved(d, setOf("6A"), 0, -10)) // forward, less cut
        assertNull(SeatEdits.moved(d, setOf("6A"), 0, 10)) // back, cut more
        assertNull(SeatEdits.moved(d, setOf("6A"), -10, 0)) // toward the wall
        assertNotNull(SeatEdits.moved(d, setOf("1A"), 0, -10)) // others as they are
    }

    @Test
    fun seatsCopiedBehind_whereTheWallsCutThem_areRefused() {
        val row6 = short.main.seats.filter { it.row == 6 }.map { it.label }.toSet()
        // Right behind row 6, from 6.8 m, where the 9 m deck narrows into the tail: refused, nothing behind them or a
        // closet.
        assertNull(SeatEdits.copiedBehind(short, MAIN, row6))
        val closet = short.copy(main = short.main.copy(facilities = listOf(box(Kind.CLOSET, 0, 880, 60, 20))))
        assertNull(SeatEdits.copiedBehind(closet, MAIN, row6))
        // Straight walls: they fit as the deck is.
        val plain = SeatEdits.copiedBehind(short.copy(typeCode = ""), MAIN, row6)!!.first
        assertEquals(680, plain.main.seats.first { it.label == "7A" }.y)
        assertEquals(900, plain.main.length)
        assertNotNull(SeatEdits.copiedBehind(closet.copy(typeCode = ""), MAIN, row6))
        // On a deck as long as the A320's cabin, its narrowing is far behind them.
        val (m, copies) = SeatEdits.copiedBehind(short.copy(main = short.main.copy(length = 2729)), MAIN, row6)!!
        assertEquals(680, m.main.seats.first { it.label == "7A" }.y)
        assertEquals(2729, m.main.length)
        assertTrue(cut(m, copies) <= touch)
    }

    @Test
    fun theDeck_neverGrowsPastItsTypesCabin() {
        // A made-up CRJ200 cabin (11.97 m, its walls straight), rows 1–14 of 2-2 from its front to 11.2 m.
        val crj = SeatMap(main = Deck(270, 1197, (1..14).flatMap { row(it, "AC DF", (it - 1) * 80) }), typeCode = "CRJ2")
        val row14 = crj.main.seats.filter { it.row == 14 }.map { it.label }.toSet()
        // A row of 80 cm behind them would reach 12 m: refused, where a deck of no type grows.
        val one = SeatEdits.Rows('Y', "AC DF", 15, 1, 50, 80, 50)
        assertNull(SeatEdits.addRows(crj, MAIN, one, null))
        assertEquals(1200, SeatEdits.addRows(crj.copy(typeCode = ""), MAIN, one, null)!!.first.main.length)
        assertNull(SeatEdits.copiedBehind(crj, MAIN, row14))
        assertEquals(1200, SeatEdits.copiedBehind(crj.copy(typeCode = ""), MAIN, row14)!!.first.main.length)
        // One of 77 cm fits.
        assertEquals(1197, SeatEdits.addRows(crj, MAIN, one.copy(h = 77), null)!!.first.main.length)
        // A deck shorter than its type's cabin grows as far as rows need, up to that.
        val shorter = crj.copy(main = crj.main.copy(length = 1120))
        assertEquals(1190, SeatEdits.addRows(shorter, MAIN, one.copy(h = 70), null)!!.first.main.length)
        assertNull(SeatEdits.addRows(shorter, MAIN, one, null))
        // More room at the back or the front: not past the cabin's length; less is fine.
        assertNull(SeatEdits.withMargin(crj.main, 3, 10, MAIN, "CRJ2"))
        assertNull(SeatEdits.withMargin(crj.main, 2, 10, MAIN, "CRJ2"))
        assertEquals(1187, SeatEdits.withMargin(crj.main, 3, -10, MAIN, "CRJ2")!!.length)
        assertEquals(1207, SeatEdits.withMargin(crj.main, 3, 10)!!.length)
        // A deck longer than its type's cabin (drawn so before) keeps its length, but grows no further.
        val longer = crj.copy(main = crj.main.copy(length = 1300))
        assertEquals(1300, SeatEdits.addRows(longer, MAIN, one, null)!!.first.main.length)
        assertNull(SeatEdits.withMargin(longer.main, 3, 10, MAIN, "CRJ2"))
        assertEquals(1290, SeatEdits.withMargin(longer.main, 3, -10, MAIN, "CRJ2")!!.length)
    }

    @Test
    fun theDecksRoom_neverBringsTheWallsIntoSeats() {
        val d = short.main
        // Less room at the back brings the narrowing forward into row 6; more takes it back.
        assertNull(SeatEdits.withMargin(d, 3, -100, MAIN, "A320"))
        assertNotNull(SeatEdits.withMargin(d, 3, -100))
        assertNotNull(SeatEdits.withMargin(d, 3, 50, MAIN, "A320"))
        // Less room at the left brings that wall nearer the window seats where it comes in.
        assertNull(SeatEdits.withMargin(d, 0, -10, MAIN, "A320"))
        assertNotNull(SeatEdits.withMargin(d, 0, -10))
    }
}
