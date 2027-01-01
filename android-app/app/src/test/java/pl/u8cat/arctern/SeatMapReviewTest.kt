package pl.u8cat.arctern

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.u8cat.arctern.data.SeatMap
import pl.u8cat.arctern.data.SeatMap.Cells
import pl.u8cat.arctern.data.SeatMap.Companion.MAIN
import pl.u8cat.arctern.data.SeatMap.Companion.UPPER
import pl.u8cat.arctern.data.SeatMap.Deck
import pl.u8cat.arctern.data.SeatMap.Door
import pl.u8cat.arctern.data.SeatMap.Facility
import pl.u8cat.arctern.data.SeatMap.Kind
import pl.u8cat.arctern.data.SeatMap.Mark
import pl.u8cat.arctern.data.SeatMap.Nose
import pl.u8cat.arctern.data.SeatMap.Seat
import pl.u8cat.arctern.data.SeatMap.Taper
import pl.u8cat.arctern.ui.screens.PICTURE_PIXELS
import pl.u8cat.arctern.ui.screens.fittedFileName
import pl.u8cat.arctern.ui.screens.pictureScale
import pl.u8cat.arctern.util.SeatEdits
import pl.u8cat.arctern.util.SeatPlan

/**
 * Seat map fixes from a code review: turning a seat or facing it backward is refused like a move when it
 * would stand over something or into the walls; a size change keeps the doors, wing, nose and tail on the deck (a
 * straight-walls nose or tail staying straight); an exit row is looked for on the seat's own deck; "behind an exit"
 * needs something ending the floor ahead; a shared file's name fits the file system, and a very large map's picture
 * stays within its pixels.
 */
class SeatMapReviewTest {

    /** Two economy seats side by side, 1A and 1B, on a deck 2 m wide and 4 m long. */
    private val pair = Deck(
        width = 200, length = 400,
        seats = listOf(Seat(1, 'A', 'Y', 10, 100, 50, 80), Seat(1, 'B', 'Y', 60, 100, 50, 80)),
    )

    @Test
    fun aSeatTurnedOverItsNeighbor_isRefused() {
        // Unchecked, the turn puts 1A over 1B, which saving would then drop.
        val unchecked = SeatEdits.changed(pair, setOf("1A")) { it.copy(angle = 45) }
        assertEquals(listOf("1A"), SeatMap(main = unchecked).normalized().seats.map { it.label })
        assertNull(SeatEdits.turned(pair, setOf("1A")) { it.copy(angle = 45) })
        // A small turn leaves it clear of 1B.
        val turned = SeatEdits.turned(pair, setOf("1A")) { it.copy(angle = 5) }
        assertNotNull(turned)
        assertEquals(5, turned!!.seats.first { it.label == "1A" }.angle)
        assertEquals(2, SeatMap(main = turned).normalized().seats.size)
        // Nothing picked, nothing to turn.
        assertNull(SeatEdits.turned(pair, emptySet()) { it.copy(angle = 5) })
    }

    @Test
    fun aSeatFacingBackwardOverABox_isRefused() {
        // A lavatory in the room behind 1A's back: its solid part, at the back of its cells when it faces backward, would
        // stand over it.
        val d = Deck(
            width = 200, length = 400, seats = listOf(Seat(1, 'A', 'Y', 10, 100, 50, 80)),
            facilities = listOf(Facility(Kind.LAVATORY, listOf(Cells(10, 170, 50, 60)))),
        )
        assertNull(SeatEdits.turned(d, setOf("1A")) { it.copy(facesBack = true) })
        val bare = d.copy(facilities = emptyList())
        assertTrue(SeatEdits.turned(bare, setOf("1A")) { it.copy(facesBack = true) }!!.seats.single().facesBack)
    }

    @Test
    fun aSeatTurnedIntoTheWalls_isRefused() {
        // The cabin narrowing from its front to 30% of its width at its back: 1A, clear of the walls as it stands, would
        // reach into them turned 60 degrees counterclockwise, but not turned 5.
        val narrowing = Deck(width = 200, length = 1000, seats = listOf(Seat(1, 'A', 'Y', 30, 500, 50, 80)), tail = Taper(0, 0.3f))
        assertNull(SeatEdits.turned(narrowing, setOf("1A"), MAIN, "") { it.copy(angle = -60) })
        assertNotNull(SeatEdits.turned(narrowing, setOf("1A"), MAIN, "") { it.copy(angle = -5) })
        // Between straight walls, it may.
        assertNotNull(SeatEdits.turned(narrowing.copy(tail = null), setOf("1A"), MAIN, "") { it.copy(angle = -60) })
    }

    /** A seat 2 m back on a deck 3.70 m wide and 10 m long: 2 m of room at the front, 7.2 m at the back. */
    private val seated = Deck(width = 370, length = 1000, seats = listOf(Seat(1, 'A', 'Y', 100, 200, 50, 80)))

    @Test
    fun lessRoomAtTheFront_keepsStraightWallsStraight() {
        // Straight walls set for a type with a nose of its own: moved ahead of the front, they would be dropped on saving,
        // and the type's nose would come back.
        val d = seated.copy(nose = Nose(1, 1f))
        val next = SeatEdits.withMargin(d, 2, -50, MAIN, "A320")!!
        assertEquals(Nose(1, 1f), next.nose)
        val saved = SeatMap(main = next, typeCode = "A320").normalized()
        assertEquals(Nose(1, 1f), saved.main.nose)
        assertNull(SeatPlan(saved, 390f).noseEnd)
    }

    @Test
    fun lessRoomAtTheBack_keepsAStraightTailStraight() {
        // Straight walls at the back as the editor sets them for a type narrowing there: from the deck's last cell.
        val d = seated.copy(tail = Taper(999, 1f))
        val next = SeatEdits.withMargin(d, 3, -100)!!
        assertEquals(900, next.length)
        assertEquals(Taper(899, 1f), next.tail)
        assertEquals(Taper(899, 1f), SeatMap(main = next).normalized().main.tail)
    }

    @Test
    fun aSizeChange_keepsDoorsWingNoseAndTailOnTheDeck() {
        val d = seated.copy(
            doors = listOf(Door(false, 0, 80), Door(false, 900, 80)), wing = 850..979, nose = Nose(950, 0.8f), tail = Taper(20, 0.8f),
        )
        // 50 cm less at the front: the front door cut short, the narrowing into the tail from the front on.
        val shorter = SeatEdits.withMargin(d, 2, -50)!!
        assertEquals(listOf(Door(false, 0, 30), Door(false, 850, 80)), shorter.doors)
        assertEquals(800..929, shorter.wing)
        assertEquals(Taper(0, 0.8f), shorter.tail)
        assertEquals(Nose(900, 0.8f), shorter.nose)
        // 1 m less at the back: the back door gone, the wing and the nose's full width at the last cell.
        val back = SeatEdits.withMargin(d, 3, -100)!!
        assertEquals(listOf(Door(false, 0, 80)), back.doors)
        assertEquals(850..899, back.wing)
        assertEquals(Nose(899, 0.8f), back.nose)
        assertEquals(Taper(20, 0.8f), back.tail)
        // Saved as they are.
        assertEquals(back, SeatMap(main = back).normalized().main)
    }

    @Test
    fun anExitRow_isLookedForOnTheSeatsOwnDeck() {
        // Row 10 on both decks: 10A on the main deck, 10K on the upper; an exit door beside only one of them.
        fun twoDecks(mainDoor: Boolean) = SeatMap(
            main = Deck(width = 370, length = 2000, seats = listOf(Seat(10, 'A', 'Y', 10, 500, 50, 80)), doors = if (mainDoor) listOf(Door(false, 500, 80)) else emptyList()),
            upper = Deck(width = 300, length = 1000, seats = listOf(Seat(10, 'K', 'Y', 10, 500, 50, 80)), doors = if (mainDoor) emptyList() else listOf(Door(false, 500, 80))),
        )
        val onMain = twoDecks(mainDoor = true)
        assertTrue(onMain.describe(10, 'A')!!.contains("exit row"))
        assertFalse(onMain.describe(10, 'K')!!.contains("exit row"))
        assertTrue(onMain.exitBeside(10, MAIN))
        assertFalse(onMain.exitBeside(10, UPPER))
        val onUpper = twoDecks(mainDoor = false)
        assertFalse(onUpper.describe(10, 'A')!!.contains("exit row"))
        assertTrue(onUpper.describe(10, 'K')!!.contains("exit row"))
    }

    @Test
    fun behindAnExit_needsSomethingEndingTheFloorAhead() {
        // 2A with extra legroom, an exit door beside the floor ahead of it, which runs to the deck's front: not behind it.
        val open = SeatMap(
            main = Deck(width = 370, length = 1000, seats = listOf(Seat(2, 'A', 'Y', 10, 100, 50, 80, marks = setOf(Mark.EXTRA_LEGROOM))), doors = listOf(Door(false, 20, 60))),
        )
        assertEquals(listOf("extra legroom"), open.aheadText(2, 'A'))
        // A galley ahead, 90 cm away, ends that floor: behind the exit.
        val galley = open.copy(main = open.main.copy(facilities = listOf(Facility(Kind.GALLEY, listOf(Cells(10, 0, 50, 10))))))
        assertEquals(listOf("extra legroom", "behind an exit"), galley.aheadText(2, 'A'))
    }

    @Test
    fun aLongFileName_isCutShortToFit() {
        assertEquals("Example Air A320A seat map.json", fittedFileName("Example Air A320A seat map.json", ".json"))
        assertEquals("A".repeat(250) + ".json", fittedFileName("A".repeat(300) + " seat map.json", ".json"))
        // Two bytes a letter, and four for a character of two chars, never cut between them.
        assertEquals("Ł".repeat(125) + ".png", fittedFileName("Ł".repeat(200) + ".png", ".png"))
        val faces = fittedFileName("😀".repeat(100) + ".json", ".json")
        assertEquals("😀".repeat(62) + ".json", faces)
        assertTrue(faces.toByteArray(Charsets.UTF_8).size <= 255)
    }

    @Test
    fun aVeryLargeMapsPicture_staysWithinItsPixels() {
        // An A320's picture at 3 pixels a dp.
        assertEquals(3f, pictureScale(390f, 1200f, 3f), 0f)
        // Two decks of the largest cabin: fewer pixels a dp.
        val w = 968f
        val h = 3100f
        val px = pictureScale(w, h, 3f)
        assertTrue(px < 3f)
        assertTrue(w * px * (h * px) <= PICTURE_PIXELS * 1.001f)
    }
}
