package pl.u8cat.arctern

import pl.u8cat.arctern.data.TrackPreview
import pl.u8cat.arctern.util.Tracks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The track preview the details draw instead of reading the track file each time. */
class TrackPreviewTest {
    private fun climbCruiseDescend(n: Int) = (0 until n).map { i ->
        val alt = when {
            i < n / 10 -> 11_000.0 * i / (n / 10)
            i > n - n / 10 -> 11_000.0 * (n - i) / (n / 10)
            i == n / 2 -> 11_900.0 // a step climb, one point long
            else -> 11_000.0
        }
        Tracks.Point(50.0 + i * 1e-4, 8.5, alt)
    }

    @Test
    fun aLongTrack_isThinnedToAShortProfile_thatKeepsItsHighestPoint() {
        val p = TrackPreview.of(climbCruiseDescend(20_000))
        assertEquals(20_000, p.points)
        assertEquals(TrackPreview.PROFILE_POINTS, p.profile.size)
        assertEquals(11_900.0, p.maxAltitude!!, 0.0)
        assertEquals(11_900f, p.profile.max(), 0f) // each value is the highest of its stretch
        assertTrue(p.profile.first() < 1_000f && p.profile.last() < 1_000f)
    }

    @Test
    fun aTrackWithNaNAltitudes_skipsThem() {
        val p = TrackPreview.of(List(50) { Tracks.Point(50.0, 8.5 + it * 0.01, alt = if (it % 2 == 0) Double.NaN else 1000.0 + it) })
        assertEquals(1049.0, p.maxAltitude!!, 1e-9)
    }

    @Test
    fun aTrackWithoutAltitudes_hasJustItsCount() {
        val p = TrackPreview.of(List(50) { Tracks.Point(50.0, 8.5 + it * 0.01) })
        assertEquals(50, p.points)
        assertNull(p.maxAltitude)
        assertTrue(p.profile.isEmpty())
    }

    @Test
    fun aPreview_isReadBackAsSaved_andAnotherVersionIsWorkedOutAgain() {
        val p = TrackPreview.of(climbCruiseDescend(1_000))
        val saved = p.copy(profile = p.profile.map { Math.round(it).toFloat() }, path = p.path.map { Math.round(it * 1e5) / 1e5 }.toDoubleArray())
        assertEquals(saved, TrackPreview.parse(p.toJson()))
        assertNull(TrackPreview.parse(p.toJson().replace("\"v\":${TrackPreview.VERSION}", "\"v\":1")))
        assertNull(TrackPreview.parse("not json"))
    }

    @Test
    fun thePath_keepsTheTurns_inAFewPoints() {
        // 6,000 points north, then 6,000 east: the corner and both ends are all the map needs.
        val north = (0 until 6_000).map { Tracks.Point(50.0 + it * 1e-4, 8.5) }
        val east = (1..6_000).map { Tracks.Point(50.5999, 8.5 + it * 1e-4) }
        val path = TrackPreview.of(north + east).path
        assertEquals(listOf(50.0, 8.5, 50.5999, 8.5, 50.5999, 9.1), path.map { Math.round(it * 1e4) / 1e4 })
    }

    @Test
    fun aLongWigglyPath_isCutToTheLimit_andCrossesTheDateLine() {
        // A zigzag from 170°E to 170°W across the date line.
        val points = (0 until 20_000).map { Tracks.Point(40.0 + (it % 7) * 0.01, 170.0 + it * 1e-3) }
        val path = TrackPreview.of(points).path
        assertTrue(path.size / 2 in 2..TrackPreview.PATH_POINTS)
        val lons = path.filterIndexed { i, _ -> i % 2 == 1 }
        assertTrue(lons.all { it in -180.0..180.0 })
        assertEquals(170.0, lons.first(), 1e-9)
        assertEquals(-170.001, lons.last(), 1e-6)
    }
}
