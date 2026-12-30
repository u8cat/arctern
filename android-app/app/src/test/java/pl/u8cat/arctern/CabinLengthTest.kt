package pl.u8cat.arctern

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.u8cat.arctern.data.Aircraft
import pl.u8cat.arctern.data.SeatMap
import pl.u8cat.arctern.data.SeatMap.Companion.CELL
import pl.u8cat.arctern.data.SeatMap.Companion.MAIN
import pl.u8cat.arctern.data.SeatMap.Companion.UPPER
import pl.u8cat.arctern.legacy.OldTemplates
import pl.u8cat.arctern.util.SeatMaps
import pl.u8cat.arctern.util.SeatPlan

/** Each aircraft type's cabin length, as the seat map package's maps have it, and new maps starting at their type's size. */
class CabinLengthTest {

    /** As good as touching a wall: what the editor lets a seat's solid part reach past one, in dp. */
    private val touch = 0.05f

    /** How far the walls of [map]'s [deck], drawn as its type's, reach into its seats' solid parts, in dp; 0 or less when they don't. */
    private fun cut(map: SeatMap, deck: Int = MAIN): Float {
        val plan = SeatPlan(map, 420f, deck = deck)
        return map.deck(deck)!!.seats.maxOf { s ->
            s.cushion.maxOf { (x, y) ->
                val inset = plan.inset(plan.y(0) + y * CELL)
                maxOf(inset - x * CELL, x * CELL - (plan.fw - inset))
            }
        }
    }

    /**
     * How far the cells of [map]'s [deck]'s seats reach into the line its walls, drawn as its type's, are drawn with (3 dp
     * wide: past 1.5 dp inside its middle), in dp; 0 or less when they don't.
     */
    private fun onLine(map: SeatMap, deck: Int = MAIN): Float {
        val plan = SeatPlan(map, 420f, deck = deck)
        return map.deck(deck)!!.seats.maxOf { s ->
            listOf(s.x to s.y, s.right to s.y, s.x to s.bottom, s.right to s.bottom).maxOf { (x, y) ->
                val inset = plan.inset(plan.y(y)) + 1.5f
                maxOf(inset - x * CELL, x * CELL - (plan.fw - inset))
            }
        }
    }

    private val types = listOf(
        "A20N", "A21N", "A319", "A320", "A321", "A332", "A333", "A339", "A343", "A346", "A359", "A35K", "A388", "AJ27", "AT72",
        "AT76", "B38M", "B39M", "B712", "B733", "B734", "B735", "B737", "B738", "B739", "B744", "B748", "B752", "B753", "B762",
        "B763", "B764", "B772", "B773", "B77L", "B77W", "B788", "B789", "B78X", "BCS1", "BCS3", "C919", "CRJ2", "CRJ7", "CRJ9",
        "CRJX", "DH8A", "DH8C", "DH8D", "DHC6", "E145", "E170", "E190", "E195", "E290", "E295", "E75L", "F100", "F70", "SU95",
        "T204", "T214",
    )

    @Test
    fun eachTypeHasItsCabinLength() {
        assertEquals(2729, SeatMaps.cabinLength("A320", MAIN))
        assertEquals(2730, SeatMaps.cabinLength(" a20n ", MAIN)) // case and spaces aside
        assertEquals(5226, SeatMaps.cabinLength("A388", MAIN))
        assertEquals(4615, SeatMaps.cabinLength("A388", UPPER))
        assertEquals(1843, SeatMaps.cabinLength("B744", UPPER))
        assertEquals(2216, SeatMaps.cabinLength("B748", UPPER))
        assertEquals(612, SeatMaps.cabinLength("DHC6", MAIN))
        // By the exact code: not a family's prefix, no upper deck where the type has none, nothing for an unknown type.
        assertNull(SeatMaps.cabinLength("A32", MAIN))
        assertNull(SeatMaps.cabinLength("A320", UPPER))
        assertNull(SeatMaps.cabinLength("MD11", MAIN))
        assertNull(SeatMaps.cabinLength("", MAIN))
        // Each a deck's size, and its wing within it, as a new map puts it ([SeatMaps.usualWing]).
        for (t in types) {
            for (deck in listOf(MAIN, UPPER)) {
                val length = SeatMaps.cabinLength(t, deck) ?: continue
                assertTrue(t, length in SeatMap.MIN_SIZE..SeatMap.MAX_LENGTH)
                SeatMaps.wingOf(t, deck)?.let { assertTrue(t, it.last < length) }
            }
            assertNotNull(t, SeatMaps.cabinLength(t, MAIN))
        }
    }

    @Test
    fun anEmptyStart_isAsBigAsItsTypesCabin() {
        val a320 = SeatMaps.empty(Aircraft(1, "N123AB", typeCode = "A320"))
        assertEquals(370, a320.main.width)
        assertEquals(2729, a320.main.length)
        assertEquals((1..10).toList(), a320.main.rows)
        // From where the walls coming in at the nose leave them room: none of them cut.
        assertTrue(a320.main.seats.minOf { it.y } > 0)
        assertTrue(cut(a320.copy(typeCode = "A320")) <= touch)
        // A cabin too short for ten rows holds as many as fit.
        val small = SeatMaps.empty(Aircraft(1, "N123AB", typeCode = "DHC6"))
        assertEquals(612, small.main.length)
        assertEquals((1..7).toList(), small.main.rows)
        // An A380's main deck as wide and long as its cabin.
        val a380 = SeatMaps.empty(Aircraft(1, "N123AB", typeCode = "A388"))
        assertEquals(654, a380.main.width)
        assertEquals(5226, a380.main.length)
        assertEquals(100, a380.main.seats.size)
        assertTrue(cut(a380.copy(typeCode = "A388")) <= touch)
        // A type of unknown length starts with ten rows where its walls leave them room, on a deck long enough for its walls
        // to start narrowing into the tail behind them, the floor behind empty (not a spindle of a deck only as long as the
        // rows, its nose and tail meeting); one whose walls don't narrow there as long as the rows need; none, as before.
        val shaped = listOf("MD11", "DC10", "B742", "B74S", "B779", "B732", "MD82", "DC93", "MD90", "E175", "A306", "A342", "A318", "AT45")
        for (type in shaped + listOf("E135", "CRJ1")) {
            val other = SeatMaps.empty(Aircraft(1, "N123AB", typeCode = type)).copy(typeCode = type)
            assertEquals(type, 10, other.main.rows.size)
            assertTrue(type, other.main.length >= 800)
            assertTrue(type, cut(other) <= touch)
            assertTrue(type, onLine(other) <= touch)
            val plan = SeatPlan(other, 420f)
            val back = other.main.seats.maxOf { it.y + it.h }
            val top = plan.taperTop
            if (type in shaped) {
                assertNotNull(type, top)
                assertTrue(type, top!! - plan.nose >= back * CELL - 0.01f)
                assertTrue(type, other.main.length > back)
            } else {
                assertNull(type, top)
                assertEquals(type, back, other.main.length)
            }
        }
        val none = SeatMaps.empty(Aircraft(1, "N123AB"))
        assertEquals(800, none.main.length)
        assertEquals(10, none.main.rows.size)
    }

    @Test
    fun anEmptyStart_ofEveryTypeOfKnownLength_keepsItsSeatsOffTheWalls() {
        for (t in types) {
            val m = SeatMaps.empty(Aircraft(1, "N123AB", typeCode = t)).copy(typeCode = t)
            // On a deck of its cabin's size, its rows where they fit.
            assertEquals(t, SeatMaps.cabinLength(t, MAIN), m.main.length)
            assertTrue(t, m.main.rows.isNotEmpty())
            // The walls cut none of its seats, as the editor checks; nor do they reach into their cells, as drawn.
            assertTrue(t, cut(m) <= touch)
            assertTrue(t, onLine(m) <= touch)
        }
        // An A380's long nose: its first row's window seats off the walls' line, a cell further forward on it.
        val a380 = SeatMaps.empty(Aircraft(1, "N123AB", typeCode = "A388")).copy(typeCode = "A388")
        val forward = a380.copy(main = a380.main.copy(seats = a380.main.seats.map { it.copy(y = it.y - 1) }))
        assertTrue(onLine(forward) > touch)
        assertEquals(10, a380.main.rows.size)
    }

    @Test
    fun usualCabins_fillTheirTypesCabin_theirBackAtItsBack() {
        val plane = Aircraft(1, "N123AB", typeCode = "A320", seats = "C12 Y150")
        val (counted, economy) = SeatMaps.templates(plane)
        val built = OldTemplates.build(mapOf('C' to 12, 'Y' to 150), SeatMaps.usual("A320"), emptySet())!!.map.main
        val d = counted.map.main
        assertEquals(2729, d.length)
        assertEquals(2729, economy.map.main.length)
        assertEquals("3 rows of 2-2, then 25 rows of 3-3; no row 13", counted.note)
        // The rows and what stands before them where a cabin of no type has them, for the A320's walls: the outer seats
        // of its first and last rows, where the walls come in at the nose and into the tail, moved in. The lavatories,
        // galley and exit doors behind them at the deck's back, the floor between empty.
        assertEquals(built.seats.map { it.label to it.y }, d.seats.map { it.label to it.y })
        assertEquals(listOf(1, 29), d.seats.filter { s -> built.seats.single { it.label == s.label }.x != s.x }.map { it.row }.distinct())
        val last = d.seats.maxOf { it.y + it.h }
        val by = d.length - built.length
        assertTrue(by > 0)
        fun front(m: SeatMap.Deck) = m.facilities.filter { f -> f.boxes.all { it.y < last } }
        fun back(m: SeatMap.Deck) = m.facilities.filter { f -> f.boxes.all { it.y >= last } }
        assertEquals(front(built), front(d))
        assertEquals(built.facilities.size, front(d).size + back(d).size)
        assertTrue(back(d).isNotEmpty())
        assertEquals(back(built).flatMap { f -> f.boxes.map { it.y + by } }, back(d).flatMap { f -> f.boxes.map { it.y } })
        assertEquals(d.length, d.facilities.flatMap { it.boxes }.maxOf { it.y + it.h })
        assertEquals(built.doors.filter { it.y < last }, d.doors.filter { it.y < last })
        val doors = d.doors.filter { it.y >= last }
        assertTrue(doors.isNotEmpty())
        assertTrue(doors.all { it.y + it.h == d.length })
        assertTrue(d.facilities.flatMap { it.boxes }.none { it.y < last + by && it.y + it.h > last })
        // The wing where an A320's is.
        assertEquals(870..1500, d.wing)
    }

    @Test
    fun usualCabins_ofBothDecks_andTheWingWhereTheTypesIs() {
        // An A380's main and upper decks as long as their cabins.
        val (a380, a380Economy) = SeatMaps.templates(Aircraft(1, "N123AB", typeCode = "A388", seats = "F8 C78 W52 Y371"))
        assertEquals(5226, a380.map.main.length)
        assertEquals(4615, a380.map.upper!!.length)
        assertEquals(5226, a380Economy.map.main.length)
        assertEquals(1432..3826, a380.map.main.wing)
        assertEquals(999..3270, a380.map.upper!!.wing)
        // A 777-300ER's 30 rows reach not as far as its wing's back; in its cabin's length, the wing is its type's.
        val b77w = SeatMaps.templates(Aircraft(1, "N123AB", typeCode = "B77W", seats = "Y300")).single().map.main
        assertEquals(5882, b77w.length)
        assertEquals(2200..3564, b77w.wing)
    }

    @Test
    fun withoutItsSeatsKnown_aUsualCabinHasTheRowsItsTypesCabinHolds() {
        // A CRJ200's cabin holds 11 of the regional jets' usual 20 rows of 2-2.
        val crj = SeatMaps.templates(Aircraft(1, "N123AB", typeCode = "CRJ2")).single()
        assertEquals("Y44", crj.split)
        assertEquals("11 rows of 2-2", crj.note)
        assertEquals(1197, crj.map.main.length)
        // An A320's holds the usual 30.
        val a320 = SeatMaps.templates(Aircraft(1, "N123AB", typeCode = "A320")).single()
        assertEquals("Y180", a320.split)
        assertEquals(2729, a320.map.main.length)
        // A type of unknown length: its usual rows.
        assertEquals("Y360", SeatMaps.templates(Aircraft(1, "N123AB", typeCode = "MD11")).single().split)
    }

    @Test
    fun aUsualCabinLongerThanItsTypes_staysAsBuilt_andSaysSo() {
        val t = SeatMaps.templates(Aircraft(1, "N123AB", typeCode = "A320", seats = "Y240")).single()
        val built = OldTemplates.build(mapOf('Y' to 240), SeatMaps.usual("A320"), emptySet(), "A320")!!
        assertTrue(built.map.main.length > 2729)
        assertEquals(built.map.main.length, t.map.main.length)
        assertEquals(built.map.main.seats, t.map.main.seats)
        assertEquals(built.note + "; longer than the A320's cabin", t.note)
        // As long as its rows need: its back's lavatories right behind its last row.
        val d = t.map.main
        val last = d.seats.maxOf { it.y + it.h }
        assertEquals(last, d.facilities.flatMap { it.boxes }.filter { it.y >= last }.minOf { it.y })
        // A type of unknown length: as built, for its walls.
        val other = SeatMaps.templates(Aircraft(1, "N123AB", typeCode = "MD11", seats = "Y240")).single()
        assertEquals(OldTemplates.build(mapOf('Y' to 240), SeatMaps.usual("MD11"), emptySet(), "MD11")!!.map, other.map)
        assertEquals(OldTemplates.build(mapOf('Y' to 240), SeatMaps.usual(""), emptySet())!!.map, SeatMaps.templates(Aircraft(1, "N123AB", seats = "Y240")).single().map)
    }

    @Test
    fun usualCabins_ofEveryTypeOfKnownLength_keepTheirSeatsOffTheWalls() {
        for (t in types) {
            val usual = SeatMaps.usual(t)
            val economy = usual.rows * usual.economy.count { it != ' ' }
            // Its seats not known, or made up: all economy, two cabins, four; an A380's business upstairs.
            for (seats in listOf("", "Y$economy", "C12 Y${economy * 3 / 4}", "F8 C30 W24 Y${economy * 2 / 3}")) {
                for (start in SeatMaps.templates(Aircraft(1, "N123AB", typeCode = t, seats = seats))) {
                    val m = start.map.copy(typeCode = t)
                    for (deck in listOf(MAIN, UPPER)) {
                        val d = m.deck(deck) ?: continue
                        val what = "$t \"$seats\" ${start.split}${if (deck == UPPER) " upstairs" else ""}"
                        // The walls cut none of its seats, as the editor checks; nor do they reach into their cells, as drawn.
                        assertTrue(what, cut(m, deck) <= touch)
                        assertTrue(what, onLine(m, deck) <= touch)
                        // As long as its type's cabin, or longer and saying so; its back's lavatories and galley at its back.
                        val length = SeatMaps.cabinLength(t, deck)!!
                        assertTrue(what, d.length >= length)
                        if (d.length > length) assertTrue(what, start.note.endsWith("; longer than the $t's cabin"))
                        assertEquals(what, d.length, d.facilities.flatMap { it.boxes }.maxOf { it.y + it.h })
                    }
                }
            }
            // Its seats not known: rows that fit in its cabin.
            val usualStart = SeatMaps.templates(Aircraft(1, "N123AB", typeCode = t)).single()
            assertEquals(t, SeatMaps.cabinLength(t, MAIN), usualStart.map.main.length)
        }
        // A 737-300's long nose: of its usual 30 rows, 25 fit off its walls, behind floor left empty in front of the
        // lavatory, galley and exit doors at its front; 26 don't.
        val b733 = SeatMaps.templates(Aircraft(1, "N123AB", typeCode = "B733")).single()
        assertEquals("Y150", b733.split)
        assertTrue(b733.map.main.facilities.flatMap { it.boxes }.minOf { it.y } > 0)
        assertTrue(b733.map.main.doors.minOf { it.y } > 0)
        assertTrue(SeatMaps.templates(Aircraft(1, "N123AB", typeCode = "B733", seats = "Y156")).single().note.endsWith("; longer than the B733's cabin"))
    }
}
