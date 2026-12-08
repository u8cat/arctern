package pl.u8cat.arctern.data

import pl.u8cat.arctern.util.Tracks
import org.json.JSONArray
import org.json.JSONObject

/**
 * What a flight's details show of its track, worked out once when the track is attached or restored, so that opening
 * the flight needn't read the track file again: its number of points, its highest altitude (metres) and its altitude
 * profile, at most [PROFILE_POINTS] values from first point to last, each the highest of its stretch so the cruise
 * level shows. Kept in the app's own storage (FlightRepository), never exported: it can always be worked out again.
 */
data class TrackPreview(val points: Int, val maxAltitude: Double?, val profile: List<Float>) {

    fun toJson(): String = JSONObject()
        .put("v", VERSION)
        .put("points", points)
        .put("maxAltitude", maxAltitude ?: JSONObject.NULL)
        .put("profile", JSONArray(profile.map { Math.round(it) }))
        .toString()

    companion object {
        const val VERSION = 1
        const val PROFILE_POINTS = 240

        /** The preview of a track's [points]; without altitudes, just the count. */
        fun of(points: List<Tracks.Point>): TrackPreview {
            val altitudes = points.mapNotNull { it.alt }
            if (altitudes.size < 2) return TrackPreview(points.size, altitudes.maxOrNull(), emptyList())
            val n = minOf(PROFILE_POINTS, altitudes.size)
            val profile = (0 until n).map { i ->
                val from = i * altitudes.size / n
                val to = maxOf(from + 1, (i + 1) * altitudes.size / n)
                altitudes.subList(from, to).max().toFloat()
            }
            return TrackPreview(points.size, altitudes.max(), profile)
        }

        /** A preview [toJson] wrote; null when it isn't one, or from another version (then it is worked out again). */
        fun parse(json: String): TrackPreview? = runCatching {
            val o = JSONObject(json)
            if (o.optInt("v") != VERSION) return null
            val profile = o.optJSONArray("profile") ?: JSONArray()
            TrackPreview(
                points = o.getInt("points"),
                maxAltitude = if (o.isNull("maxAltitude")) null else o.getDouble("maxAltitude"),
                profile = (0 until profile.length()).map { profile.getDouble(it).toFloat() },
            )
        }.getOrNull()
    }
}
