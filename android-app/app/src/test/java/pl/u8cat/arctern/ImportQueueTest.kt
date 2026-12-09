package pl.u8cat.arctern

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.ImportQueue
import pl.u8cat.arctern.util.FlightMerge

class ImportQueueTest {

    private val existing = Flight(id = "e", flightDate = 0L, departureIata = "LHR", arrivalIata = "SIN", seatNumber = "12A")
    private val conflict = FlightMerge.Conflict(existing, existing.copy(id = "i", seatNumber = "14C"))

    @Test
    fun theQueue_keepsConflictsAndTheirTracks_inItsFile() {
        val text = ImportQueue.encode(listOf(conflict), mapOf("i" to ImportQueue.Track("trip.gpx", "<gpx/>")))
        val (conflicts, tracks) = ImportQueue.decode(text)!!
        assertEquals(listOf(conflict), conflicts)
        assertEquals(mapOf("i" to ImportQueue.Track("trip.gpx", "<gpx/>")), tracks)
        assertNull(ImportQueue.decode("""{"version":2,"conflicts":[]}"""))
    }

    @Test
    fun settlingAConflict_takesItsTrackOffTheQueue() {
        ImportQueue.clear()
        ImportQueue.add(listOf(conflict))
        ImportQueue.addTrack("i", ImportQueue.Track("trip.gpx", "<gpx/>"))
        assertEquals(listOf(conflict), ImportQueue.conflicts.value)
        assertEquals(ImportQueue.Track("trip.gpx", "<gpx/>"), ImportQueue.remove(conflict))
        assertEquals(emptyList<FlightMerge.Conflict>(), ImportQueue.conflicts.value)
        assertNull(ImportQueue.remove(conflict)) // a track review, never queued: nothing to take
    }
}
