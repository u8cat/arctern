package pl.u8cat.arctern

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.u8cat.arctern.data.Aircraft
import pl.u8cat.arctern.data.EditHistory
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightRepository
import pl.u8cat.arctern.data.ImportQueue
import pl.u8cat.arctern.data.SeatMap
import pl.u8cat.arctern.data.SeatMap.Deck
import pl.u8cat.arctern.data.SeatMap.Seat
import pl.u8cat.arctern.util.FlightMerge
import pl.u8cat.arctern.util.Flightera
import pl.u8cat.arctern.util.SeatMaps

/**
 * The data layer's fixes from the 0.1.7 review: conflicts queued and undone with their tracks, restores that edits
 * wait for, Flightera's codeshares told by airline, and seat map files shared with an aircraft's airline.
 */
class DataReviewTest {

    // Conflict queue.

    private val existing = Flight(id = "e", flightDate = 0L, departureIata = "AAA", arrivalIata = "BBB", seatNumber = "12A")
    private val conflict = FlightMerge.Conflict(existing, existing.copy(id = "i", seatNumber = "14C"))
    private val track = ImportQueue.Track("trip.gpx", java.io.File.createTempFile("trip", ".gpx", java.io.File("build").apply { mkdirs() }).apply { deleteOnExit() })

    @Test
    fun aConflict_queuedWithItsTrack_findsItWhenSettledAtOnce() {
        ImportQueue.clear()
        ImportQueue.add(listOf(conflict), mapOf("i" to track))
        assertEquals(listOf(conflict), ImportQueue.conflicts.value)
        assertEquals(track, ImportQueue.remove(conflict))
        ImportQueue.clear()
    }

    @Test
    fun undoingAnImport_takesItsConflictsTracksToo() {
        ImportQueue.clear()
        ImportQueue.add(listOf(conflict), mapOf("i" to track))
        ImportQueue.removeAll(listOf(conflict))
        assertEquals(emptyList<FlightMerge.Conflict>(), ImportQueue.conflicts.value)
        // Redone: the conflict comes back, its track doesn't linger from before.
        ImportQueue.add(listOf(conflict))
        assertNull(ImportQueue.remove(conflict))
        ImportQueue.clear()
    }

    // Edit history.

    @Test
    fun anEditMadeDuringARestore_waitsForIt_andTheHistoryStartsAfresh() = runBlocking {
        val order = mutableListOf<String>()
        val started = CompletableDeferred<Unit>()
        val restore = launch {
            EditHistory.startingAfresh {
                started.complete(Unit)
                repeat(3) { yield() } // the edit below has asked for its turn by now
                order += "restore"
            }
        }
        started.await()
        EditHistory.between { order += "edit" }
        restore.join()
        assertEquals(listOf("restore", "edit"), order)
        assertNull(EditHistory.state.value.undo)
        assertNull(EditHistory.state.value.redo)
    }

    // Flightera.

    /** A made-up airline's leg as Flightera names it: IATA number, with both of the airline's codes. */
    private val leg = Flightera.Leg(
        flightNumber = "EX123", departureIata = "AAA", departureIcao = "XAAA", arrivalIata = "BBB", arrivalIcao = "XBBB",
        airlineIata = "EX", airlineIcao = "EXA", airlineName = "Example Air",
    )
    private val flight = Flight(id = "f", flightDate = 0L, flightNumber = "EX123", departureIata = "AAA", arrivalIata = "BBB")

    @Test
    fun theUsersIcaoNumber_isTheSameFlight_notACodeshare() {
        val icao = flight.copy(flightNumber = "EXA 123", airlineIata = "EX", airlineIcao = "EXA")
        assertFalse(Flightera.codeshare(icao, leg))
        assertEquals("", Flightera.found(icao, leg).flight.operatingFlightNumber)
        // Without the flight's own airline codes, the leg's tell the airline.
        assertFalse(Flightera.codeshare(flight.copy(flightNumber = "EXA123"), leg))
        // The leg without codes, the flight with them.
        assertFalse(Flightera.codeshare(icao, leg.copy(airlineIata = "", airlineIcao = "")))
        assertFalse(Flightera.codeshare(flight.copy(flightNumber = "EX 0123"), leg))
    }

    @Test
    fun anotherAirlinesNumber_isACodeshare_anotherOfTheSameAirlinesIsNot() {
        val marketed = flight.copy(flightNumber = "EY456", airlineIata = "EY", airlineIcao = "EYX")
        assertTrue(Flightera.codeshare(marketed, leg))
        val found = Flightera.found(marketed, leg).flight
        assertEquals("EX123", found.operatingFlightNumber)
        assertEquals("EX", found.operatingAirlineCode)
        // The flight's airline codes count only when they are its number's airline: logged under another one's name.
        assertTrue(Flightera.codeshare(marketed.copy(airlineIata = "EX", airlineIcao = "EXA"), leg))
        assertFalse(Flightera.codeshare(flight.copy(flightNumber = "EX 124"), leg))
        assertFalse(Flightera.codeshare(flight.copy(flightNumber = ""), leg))
    }

    // Seat map files.

    /** Three made-up rows of economy 3-3 on a map without an airline. */
    private val map = SeatMap(
        id = 7,
        main = Deck(
            370, 600,
            (1..3).flatMap { r ->
                "ABCDEF".mapIndexed { i, l -> Seat(r, l, 'Y', 10 + i * 50 + if (i >= 3) 50 else 0, 20 + (r - 1) * 80, 50, 80) }
            },
        ),
        name = "Seats A",
    )

    private fun opened(text: String): SeatMap = (SeatMaps.readFile(text) as SeatMaps.Read.Ok).map.copy(id = 0)

    @Test
    fun aFileSharedFromAnAircraft_withItsAirline_isTheMapWithoutOne() {
        val plane = Aircraft(3, "N123AB", airline = "Example Air", seatMapId = 7)
        val file = opened(SeatMaps.fileText(map, plane))
        assertEquals("Example Air", file.airline)
        assertTrue(SeatMaps.sameAsShared(map, file, listOf(plane), emptyList(), null))
        // Its airline code when it has no name.
        val coded = plane.copy(airline = "", airlineCode = "EX")
        assertTrue(SeatMaps.sameAsShared(map, opened(SeatMaps.fileText(map, coded)), listOf(coded), emptyList(), null))
        // No aircraft using it has that airline, or the user's map has an airline of its own.
        assertFalse(SeatMaps.sameAsShared(map, file, emptyList(), emptyList(), null))
        assertFalse(SeatMaps.sameAsShared(map.copy(airline = "Other Air"), file, listOf(plane), emptyList(), null))
        // A seat fewer is another map, whatever the airline.
        val fewer = map.copy(main = map.main.copy(seats = map.main.seats.filter { it.label != "3F" }))
        assertFalse(SeatMaps.sameAsShared(map, opened(SeatMaps.fileText(fewer, plane)), listOf(plane), emptyList(), null))
    }

    @Test
    fun aBackupMapAddedUnderAFreeName_isFoundByItsContentWhenAddedAgain() {
        // The user's map of the name differs (a seat fewer); the backup's was added beside it as "Seats A 2".
        val mine = map.copy(id = 1, airline = "Example Air", main = map.main.copy(seats = map.main.seats.filter { it.label != "3F" }))
        val backup = map.copy(id = 9, airline = "Example Air")
        val added = backup.copy(id = 2, name = SeatMaps.freeName(backup.airline, backup.name, listOf(mine)))
        assertEquals("Seats A 2", added.name)
        assertEquals(added, FlightRepository.sameButName(backup, listOf(mine, added)))
        assertEquals(added, FlightRepository.sameButName(backup.copy(airline = " example air"), listOf(mine, added)))
        // Not yet added, or another airline's.
        assertNull(FlightRepository.sameButName(backup, listOf(mine)))
        assertNull(FlightRepository.sameButName(backup.copy(airline = "Other Air"), listOf(mine, added)))
    }
}
