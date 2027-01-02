package pl.u8cat.arctern

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.ImportQueue
import pl.u8cat.arctern.util.FlightMerge
import java.io.File
import java.nio.file.Files

class ImportQueueTest {

    private val existing = Flight(id = "e", flightDate = 0L, departureIata = "LHR", arrivalIata = "SIN", seatNumber = "12A")
    private val conflict = FlightMerge.Conflict(existing, existing.copy(id = "i", seatNumber = "14C"))

    /** The queue's folder for waiting track files. */
    private val dir = Files.createTempDirectory(java.io.File("build").apply { mkdirs() }.toPath(), "import-queue").toFile().apply { deleteOnExit() }

    @Test
    fun theQueue_keepsConflictsAndTheirTracks_inItsFile() {
        val file = File(dir, "waiting.track").apply { writeText("<gpx/>"); deleteOnExit() }
        val text = ImportQueue.encode(listOf(conflict), mapOf("i" to ImportQueue.Track("trip.gpx", file)))
        val (conflicts, tracks) = ImportQueue.decode(text, dir)!!
        assertEquals(listOf(conflict), conflicts)
        assertEquals(mapOf("i" to ImportQueue.Track("trip.gpx", file)), tracks)
        assertEquals("<gpx/>", tracks.getValue("i").text())
        assertNull(ImportQueue.decode("""{"version":2,"conflicts":[]}""", dir))
    }

    @Test
    fun aQueueHoldingItsTracksTexts_isReadToo_eachWrittenToAFile() {
        // As queues kept the tracks before their files.
        val text = ImportQueue.encode(listOf(conflict), emptyMap()).replace(
            "\"tracks\":[]", "\"tracks\":[{\"flightId\":\"i\",\"name\":\"trip.gpx\",\"text\":\"<gpx>\\n</gpx>\"}]",
        )
        val (conflicts, tracks) = ImportQueue.decode(text, dir)!!
        assertEquals(listOf(conflict), conflicts)
        val track = tracks.getValue("i")
        assertEquals("trip.gpx", track.name)
        assertEquals(dir, track.file.parentFile)
        assertEquals("<gpx>\n</gpx>", track.text())
        track.file.delete()
    }

    @Test
    fun settlingAConflict_takesItsTrackOffTheQueue() {
        val file = File(dir, "settled.track").apply { writeText("<gpx/>"); deleteOnExit() }
        ImportQueue.clear()
        ImportQueue.add(listOf(conflict))
        ImportQueue.addTrack("i", ImportQueue.Track("trip.gpx", file))
        assertEquals(listOf(conflict), ImportQueue.conflicts.value)
        assertEquals(ImportQueue.Track("trip.gpx", file), ImportQueue.remove(conflict))
        assertEquals(emptyList<FlightMerge.Conflict>(), ImportQueue.conflicts.value)
        assertNull(ImportQueue.remove(conflict)) // a track review, never queued: nothing to take
    }
}
