package pl.u8cat.arctern

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.u8cat.arctern.data.Aircraft
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.SeatMap
import pl.u8cat.arctern.data.SeatMap.Deck
import pl.u8cat.arctern.data.SeatMap.Seat
import pl.u8cat.arctern.util.SeatMaps

/**
 * A seat map file saved or shared from one of the user's maps and opened again is that map ([SeatMaps.sameAsShared]),
 * also when sharing gave it the type of an aircraft using the map, which the map itself hasn't; maps that differ aren't.
 */
class SeatMapFileSameTest {

    /** Five made-up rows of economy 3-3, each seat 50 × 80 cells, aisle 50, on a deck 370 cells across. */
    private val stored: SeatMap = SeatMap(
        id = 7,
        main = Deck(
            370, 600,
            (1..5).flatMap { r ->
                "ABCDEF".mapIndexed { i, l -> Seat(r, l, 'Y', 10 + i * 50 + if (i >= 3) 50 else 0, 20 + (r - 1) * 80, 50, 80) }
            },
        ),
        airline = "Example Air", name = "A359A",
    )

    /** An aircraft using [stored], without a type of its own: its flight gives it. */
    private val plane = Aircraft(3, "N123AB", seatMapId = 7)
    private val flights = listOf(Flight(id = "1", flightDate = 1_000, aircraftType = "A359", aircraftId = 3))
    private val users = listOf(plane)

    /** The map a seat map file [text] holds, as opening it in Settings names it. */
    private fun opened(text: String): SeatMap {
        val m = (SeatMaps.readFile(text) as SeatMaps.Read.Ok).map
        return m.copy(id = 0, name = m.name.ifBlank { SeatMaps.defaultName(m.typeCode, "", m.airline, listOf(stored)) })
    }

    @Test
    fun aFileSavedFromSettings_isTheMapItWasSavedFrom() {
        // Settings shows, and so saves, a map without a type with that of an aircraft using it.
        val shown = stored.copy(typeCode = SeatMaps.typeOf(stored, users, flights, null))
        val file = opened(SeatMaps.fileText(shown, null))
        assertEquals("A359", file.typeCode)
        assertEquals(stored, SeatMaps.withName(file.airline, file.name, listOf(stored)))
        assertFalse(SeatMaps.sameMap(stored, file)) // the type the file took
        assertTrue(SeatMaps.sameAsShared(stored, file, users, flights, null))
    }

    @Test
    fun aFileSharedFromAnAircraftsPage_isTheMapItUses() {
        // The aircraft page gives the file its aircraft's type, from its flights when its details have none.
        val typed = plane.copy(typeCode = SeatMaps.typeCode(plane, flights, null))
        val file = opened(SeatMaps.fileText(stored, typed))
        assertEquals("A359", file.typeCode)
        assertTrue(SeatMaps.sameAsShared(stored, file, users, flights, null))
        // An aircraft with a type in its details, and a second aircraft using the map, of another type, shared from.
        val other = Aircraft(4, "N123AC", typeCode = "a35k", seatMapId = 7)
        assertTrue(SeatMaps.sameAsShared(stored, opened(SeatMaps.fileText(stored, other)), users + other, flights, null))
    }

    @Test
    fun aFileWithoutAType_isTheSameMapAsBefore() {
        val file = opened(SeatMaps.fileText(stored, null))
        assertEquals("", file.typeCode)
        assertTrue(SeatMaps.sameAsShared(stored, file, users, flights, null))
        assertTrue(SeatMaps.sameAsShared(stored, file, emptyList(), emptyList(), null))
    }

    @Test
    fun mapsThatDiffer_areNotTheSame() {
        val typed = plane.copy(typeCode = SeatMaps.typeCode(plane, flights, null))
        // A seat taken away.
        val fewer = stored.copy(main = stored.main.copy(seats = stored.main.seats.filter { it.label != "5F" }))
        assertFalse(SeatMaps.sameAsShared(stored, opened(SeatMaps.fileText(fewer, typed)), users, flights, null))
        // A type no aircraft using it has.
        assertFalse(SeatMaps.sameAsShared(stored, opened(SeatMaps.fileText(stored.copy(typeCode = "A35K"), null)), users, flights, null))
        // A type, when no aircraft uses the map.
        val file = opened(SeatMaps.fileText(stored, typed))
        assertFalse(SeatMaps.sameAsShared(stored, file, emptyList(), flights, null))
        // The user's map of a type of its own, and the file's of another.
        assertFalse(SeatMaps.sameAsShared(stored.copy(typeCode = "A35K"), file, users, flights, null))
        assertTrue(SeatMaps.sameAsShared(stored.copy(typeCode = "A359"), file, users, flights, null))
    }
}
