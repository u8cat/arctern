package pl.u8cat.arctern

import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    /** Whether [done] comes true within [ms] milliseconds. */
    private fun within(ms: Long, done: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + ms
        while (!done()) {
            if (System.currentTimeMillis() > end) return false
            Thread.sleep(5)
        }
        return true
    }

    /** The queue's private [name] (a field of the object). */
    @Suppress("UNCHECKED_CAST")
    private fun <T> field(name: String): T = ImportQueue::class.java.getDeclaredField(name).apply { isAccessible = true }.get(null) as T

    @Test
    fun conflictsAdded_andTheQueueEmptied_areWrittenAtOnce_andTheTracksItNamesStay() {
        val base = Files.createTempDirectory(File("build").apply { mkdirs() }.toPath(), "import-queue-file").toFile()
        val queueFile = File(base, "import-conflicts.json")
        ImportQueue.clear()
        try {
            ImportQueue.start(queueFile)
            val track = ImportQueue.keep("trip.gpx", "<gpx/>")!!
            ImportQueue.add(listOf(conflict), mapOf("i" to track))
            // Well within the second a settlement waits: the app ending a moment later loses nothing.
            assertTrue(within(700) { queueFile.isFile })
            val (conflicts, tracks) = ImportQueue.decode(queueFile.readText(), track.file.parentFile)!!
            assertEquals(listOf(conflict), conflicts)
            assertEquals(mapOf("i" to track), tracks)

            // The next run (the app ended): only the file is left. The track it names stays, though older than the start;
            // a file it doesn't name goes.
            synchronized(ImportQueue) {
                field<HashMap<String, ImportQueue.Track>>("tracks").clear()
                field<MutableStateFlow<List<FlightMerge.Conflict>>>("_conflicts").value = emptyList()
            }
            val orphan = File(track.file.parentFile, "orphan.track").apply { writeText("<gpx/>") }
            val past = System.currentTimeMillis() - 60_000
            track.file.setLastModified(past)
            orphan.setLastModified(past)
            ImportQueue.start(queueFile)
            assertTrue(within(5_000) { ImportQueue.conflicts.value == listOf(conflict) })
            synchronized(ImportQueue) {} // the start's sweep, in the same block, is done
            assertTrue(track.file.isFile)
            assertFalse(orphan.exists())

            ImportQueue.clear()
            assertTrue(within(700) { !queueFile.exists() })
            assertFalse(track.file.exists())
        } finally {
            ImportQueue.clear()
            // Not kept in a file any more: the other tests' queues stay in memory.
            for (name in listOf("file", "tracksDir", "loaded")) {
                ImportQueue::class.java.getDeclaredField(name).apply { isAccessible = true }.set(null, null)
            }
            base.walkBottomUp().forEach { it.delete() }
        }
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
