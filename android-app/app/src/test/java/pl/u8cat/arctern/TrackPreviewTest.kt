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
    fun aTrackWithoutAltitudes_hasJustItsCount() {
        val p = TrackPreview.of(List(50) { Tracks.Point(50.0, 8.5 + it * 0.01) })
        assertEquals(50, p.points)
        assertNull(p.maxAltitude)
        assertTrue(p.profile.isEmpty())
    }

    @Test
    fun aPreview_isReadBackAsSaved_andAnotherVersionIsWorkedOutAgain() {
        val p = TrackPreview.of(climbCruiseDescend(1_000))
        assertEquals(p.copy(profile = p.profile.map { Math.round(it).toFloat() }), TrackPreview.parse(p.toJson()))
        assertNull(TrackPreview.parse(p.toJson().replace("\"v\":1", "\"v\":0")))
        assertNull(TrackPreview.parse("not json"))
    }
}
