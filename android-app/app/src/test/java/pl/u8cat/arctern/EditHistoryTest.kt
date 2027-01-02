package pl.u8cat.arctern

import pl.u8cat.arctern.data.Payment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.u8cat.arctern.data.EditHistory
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightTrack
import pl.u8cat.arctern.data.Steps
import pl.u8cat.arctern.data.TrackPreview
import pl.u8cat.arctern.util.Tracks

class EditHistoryTest {

    private val minute = 60_000L
    private val window = 30 * minute

    @Test
    fun undoAndRedo_goBackAndForthAsOftenAsWanted() {
        val steps = Steps<String>(window)
        steps.push("a", 0)
        steps.push("b", minute)
        steps.push("c", 2 * minute)
        val now = 3 * minute
        assertEquals("c", steps.undo(now))
        assertEquals("b", steps.undo(now))
        assertEquals("a", steps.undo(now))
        assertNull(steps.undo(now))
        // Redone in the order they were made.
        assertEquals("a", steps.redo(now))
        assertEquals("b", steps.redo(now))
        assertEquals("c", steps.redo(now))
        assertNull(steps.redo(now))
        assertEquals("c", steps.undo(now))
        assertEquals("c", steps.redo(now))
    }

    @Test
    fun aNewEdit_endsWhatCouldBeRedone() {
        val steps = Steps<String>(window)
        steps.push("a", 0)
        steps.push("b", minute)
        assertEquals("b", steps.undo(2 * minute))
        steps.push("c", 2 * minute)
        assertNull(steps.redo(2 * minute))
        assertEquals("c" to 2 * minute, steps.nextUndo(2 * minute))
        assertEquals("c", steps.undo(2 * minute))
        assertEquals("a", steps.undo(2 * minute))
    }

    @Test
    fun editsOlderThanTheWindow_canNoLongerBeUndoneOrRedone() {
        val steps = Steps<String>(window)
        steps.push("old", 0)
        steps.push("new", 20 * minute)
        // 35 minutes in: "old" is past its 30 minutes, "new" isn't.
        assertEquals("new", steps.undo(35 * minute))
        assertNull(steps.undo(35 * minute))
        assertEquals("new", steps.redo(35 * minute))
        // A redo waits only as long as its edit is within the window; one that has gone ends the chain after it.
        steps.push("later", 40 * minute)
        assertEquals("later", steps.undo(41 * minute))
        assertEquals("new", steps.undo(41 * minute))
        assertEquals("new" to 20 * minute, steps.nextRedo(41 * minute))
        assertNull(steps.nextRedo(51 * minute)) // "new" is past its window, so "later" can't be redone either
        assertNull(steps.redo(51 * minute))
    }

    @Test
    fun savedSteps_comeBack_andStepsMadeMeanwhileStayNewest() {
        val saved = Steps<String>(window)
        saved.push("a", 0)
        saved.push("b", minute)
        saved.undo(2 * minute)
        val (done, undone) = saved.export(2 * minute)

        val fresh = Steps<String>(window)
        fresh.import(done, undone)
        assertEquals("b" to minute, fresh.nextRedo(3 * minute))
        assertEquals("a" to 0L, fresh.nextUndo(3 * minute))

        // An edit made before the saved steps were read: it stays the newest; nothing saved can be redone after it.
        val busy = Steps<String>(window)
        busy.push("c", 3 * minute)
        busy.import(done, undone)
        assertEquals("c", busy.undo(4 * minute))
        assertEquals("a", busy.undo(4 * minute))
        assertEquals("a", busy.redo(4 * minute))
        assertEquals("c", busy.redo(4 * minute))
        assertNull(busy.redo(4 * minute))
    }

    @Test
    fun theCacheFile_keepsFlightsAndTracksExactly() {
        val flight = Flight(id = "x", flightDate = 1_709_424_000_000L, flightNumber = "XQ123", departureIata = "LHR",
            arrivalIata = "SIN", notes = "line one\nline \"two\"", payments = listOf(Payment(1234.5, "GBP")), grouped = true)
        val points = listOf(Tracks.Point(51.47, -0.45, time = 1_709_478_300_000L), Tracks.Point(1.36, 103.99, time = 1_709_536_800_000L))
        // The track's original file: a copy in the history's folder, kept by its name.
        val dir = java.nio.file.Files.createTempDirectory(java.io.File("build").apply { mkdirs() }.toPath(), "edit-history").toFile().apply { deleteOnExit() }
        val copy = java.io.File(dir, "copy.track").apply { writeText("<gpx/>"); deleteOnExit() }
        val kept = EditHistory.Track.Kept(FlightTrack("x", "XQ123.gpx", Tracks.encode(points)), copy, TrackPreview.of(points))
        val change = EditHistory.Change(
            "Deleted XQ123",
            before = listOf(EditHistory.Snapshot("x", flight, kept), EditHistory.Snapshot("y", flight.copy(id = "y"), EditHistory.Track.Untouched)),
            after = listOf(EditHistory.Snapshot("x", null, EditHistory.Track.None), EditHistory.Snapshot("y", flight.copy(id = "y", grouped = false), EditHistory.Track.Untouched)),
        )
        val (done, undone) = EditHistory.decode(EditHistory.encode(listOf(change to 5 * minute), emptyList()), dir)
        assertEquals(emptyList<Any>(), undone)
        val (back, at) = done.single()
        assertEquals(5 * minute, at)
        assertEquals("Deleted XQ123", back.label)
        assertEquals(listOf(flight, flight.copy(id = "y")), back.before.map { it.flight })
        assertEquals(listOf(null, flight.copy(id = "y", grouped = false)), back.after.map { it.flight })
        val track = back.before[0].track as EditHistory.Track.Kept
        assertEquals(kept.track, track.track)
        assertEquals(copy, track.original)
        assertEquals("<gpx/>", track.original!!.readText())
        assertEquals(kept.preview!!.toJson(), track.preview!!.toJson())
        assertEquals(EditHistory.Track.None, back.after[0].track)
        assertTrue(back.before[1].track === EditHistory.Track.Untouched)
    }

    @Test
    fun aCopyAnOlderVersionKeptInTheCache_isMovedToTheHistorysFolder() {
        val base = java.nio.file.Files.createTempDirectory(java.io.File("build").apply { mkdirs() }.toPath(), "edit-history-older").toFile()
        try {
            val cache = java.io.File(base, "cache-copies").apply { mkdirs() }
            val dir = java.io.File(base, "copies")
            val copy = java.io.File(cache, "copy.track").apply { writeText("<gpx/>") }
            val points = listOf(Tracks.Point(51.47, -0.45), Tracks.Point(1.36, 103.99))
            val flight = Flight(id = "x", flightDate = 1_709_424_000_000L, departureIata = "LHR", arrivalIata = "SIN")
            val kept = EditHistory.Track.Kept(FlightTrack("x", "trip.gpx", Tracks.encode(points)), copy, TrackPreview.of(points))
            val change = EditHistory.Change(
                "Edited", listOf(EditHistory.Snapshot("x", flight, kept)), listOf(EditHistory.Snapshot("x", flight.copy(notes = "n"), kept)),
            )
            val text = EditHistory.encode(listOf(change to minute), emptyList())
            // Read where copies are kept now: the one in the cache moved there, both snapshots keeping it.
            val back = EditHistory.decode(text, dir, olderDir = cache).first.single().first
            val moved = java.io.File(dir, "copy.track")
            assertEquals(moved, (back.before.single().track as EditHistory.Track.Kept).original)
            assertEquals(moved, (back.after.single().track as EditHistory.Track.Kept).original)
            assertEquals("<gpx/>", moved.readText())
            assertFalse(copy.exists())
            // Gone from both: none kept.
            moved.delete()
            assertNull((EditHistory.decode(text, dir, olderDir = cache).first.single().first.before.single().track as EditHistory.Track.Kept).original)
        } finally {
            base.walkBottomUp().forEach { it.delete() }
        }
    }
}
