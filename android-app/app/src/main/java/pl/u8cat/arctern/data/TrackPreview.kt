package pl.u8cat.arctern.data

import pl.u8cat.arctern.util.Tracks
import org.json.JSONArray
import org.json.JSONObject

/**
 * What a flight's details show of its track, worked out once when the track is attached or restored, so that opening
 * the flight needn't read the track file again: its number of points, its highest altitude (metres), its altitude
 * profile, at most [PROFILE_POINTS] values from first point to last, each the highest of its stretch so the cruise
 * level shows, and its [path] for the map: the track simplified to at most [PATH_POINTS] points that keep its shape
 * (latitude, longitude, …). Kept in the app's own storage (FlightRepository), never exported: it can always be worked
 * out again.
 */
data class TrackPreview(val points: Int, val maxAltitude: Double?, val profile: List<Float>, val path: DoubleArray = DoubleArray(0)) {

    fun toJson(): String = JSONObject()
        .put("v", VERSION)
        .put("points", points)
        .put("maxAltitude", maxAltitude ?: JSONObject.NULL)
        .put("profile", JSONArray(profile.map { Math.round(it) }))
        .put("path", JSONArray(path.map { Math.round(it * 1e5) / 1e5 }))
        .toString()

    override fun equals(other: Any?): Boolean = other is TrackPreview && points == other.points &&
        maxAltitude == other.maxAltitude && profile == other.profile && path.contentEquals(other.path)

    override fun hashCode(): Int = ((points * 31 + maxAltitude.hashCode()) * 31 + profile.hashCode()) * 31 + path.contentHashCode()

    companion object {
        const val VERSION = 2
        const val PROFILE_POINTS = 240
        const val PATH_POINTS = 500

        /** The preview of a track's [points]; without altitudes, no profile. */
        fun of(points: List<Tracks.Point>): TrackPreview {
            val path = simplify(points, PATH_POINTS)
            val altitudes = points.mapNotNull { p -> p.alt?.takeIf { it.isFinite() } } // "NaN" in a file is none
            if (altitudes.size < 2) return TrackPreview(points.size, altitudes.maxOrNull(), emptyList(), path)
            val n = minOf(PROFILE_POINTS, altitudes.size)
            val profile = (0 until n).map { i ->
                val from = i * altitudes.size / n
                val to = maxOf(from + 1, (i + 1) * altitudes.size / n)
                altitudes.subList(from, to).max().toFloat()
            }
            return TrackPreview(points.size, altitudes.max(), profile, path)
        }

        /**
         * [points] cut down to at most [max] by Ramer–Douglas–Peucker, the tolerance doubling from about a metre until
         * few enough are left, so straight stretches lose their points and turns keep theirs; latitude, longitude, ….
         * Longitudes are made continuous across the date line while simplifying and wrapped back after.
         */
        internal fun simplify(points: List<Tracks.Point>, max: Int): DoubleArray {
            val n = points.size
            if (n == 0) return DoubleArray(0)
            val lat = DoubleArray(n) { points[it].lat }
            val lon = DoubleArray(n)
            lon[0] = points[0].lon
            for (i in 1 until n) {
                var d = points[i].lon - points[i - 1].lon
                if (d > 180) d -= 360 else if (d < -180) d += 360
                lon[i] = lon[i - 1] + d
            }
            // Flat coordinates, longitude shrunk as at the track's middle latitude: good enough to judge which points a
            // line can do without, and a meridian stays straight.
            val shrink = kotlin.math.cos(Math.toRadians((lat.min() + lat.max()) / 2))
            val x = DoubleArray(n) { (lon[it] - lon[0]) * shrink }
            var keep = BooleanArray(n) { true }
            var tolerance = 1e-5
            while (keep.count { it } > max) {
                keep = rdp(x, lat, tolerance)
                tolerance *= 2
            }
            val out = DoubleArray(keep.count { it } * 2)
            var j = 0
            for (i in 0 until n) if (keep[i]) {
                out[j++] = lat[i]
                out[j++] = ((lon[i] + 540.0) % 360.0) - 180.0
            }
            return out
        }

        private fun rdp(x: DoubleArray, y: DoubleArray, tolerance: Double): BooleanArray {
            val n = x.size
            val keep = BooleanArray(n)
            keep[0] = true
            keep[n - 1] = true
            val stack = ArrayDeque<IntArray>()
            if (n > 2) stack.addLast(intArrayOf(0, n - 1))
            while (stack.isNotEmpty()) {
                val (a, b) = stack.removeLast().let { it[0] to it[1] }
                val dx = x[b] - x[a]
                val dy = y[b] - y[a]
                val len = kotlin.math.hypot(dx, dy)
                var far = -1
                var farDist = tolerance
                for (i in a + 1 until b) {
                    val d = if (len == 0.0) kotlin.math.hypot(x[i] - x[a], y[i] - y[a])
                    else kotlin.math.abs(dy * (x[i] - x[a]) - dx * (y[i] - y[a])) / len
                    if (d > farDist) { far = i; farDist = d }
                }
                if (far >= 0) {
                    keep[far] = true
                    if (far - a > 1) stack.addLast(intArrayOf(a, far))
                    if (b - far > 1) stack.addLast(intArrayOf(far, b))
                }
            }
            return keep
        }

        /** A preview [toJson] wrote; null when it isn't one, or from another version (then it is worked out again). */
        fun parse(json: String): TrackPreview? = runCatching {
            val o = JSONObject(json)
            if (o.optInt("v") != VERSION) return null
            val profile = o.optJSONArray("profile") ?: JSONArray()
            val path = o.optJSONArray("path") ?: JSONArray()
            TrackPreview(
                points = o.getInt("points"),
                maxAltitude = if (o.isNull("maxAltitude")) null else o.getDouble("maxAltitude"),
                profile = (0 until profile.length()).map { profile.getDouble(it).toFloat() },
                path = DoubleArray(path.length()) { path.getDouble(it) },
            )
        }.getOrNull()
    }
}
