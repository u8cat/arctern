package pl.u8cat.arctern.util

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.zip.GZIPInputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.tan

/**
 * The passport's flat world map, drawn the way the app's flat map is (Web Mercator): the land of the bundled world map
 * (the `earth` layer of its zoom-0 tile, read once from `map/world.pmtiles`) and each route as a great circle. Points are
 * fractions of the world's width: x from 0 at the map's left edge to 1 at its right (180° W to 180° E when its middle
 * is 0°; each passport picks its own [middle]), y from 0 at the map's top (85.05° N); the passport shows [NORTH] to [SOUTH].
 */
object PassportMap {
    /** The latitudes shown; land beyond is cut off. */
    const val NORTH = 76.0
    const val SOUTH = -56.0

    val top: Float = y(NORTH)
    val bottom: Float = y(SOUTH)

    /** Where [lon] is across a map whose middle is at longitude [middle]. */
    fun x(lon: Double, middle: Double = 0.0): Float = ((wrap(lon - middle) + 180.0) / 360.0).toFloat()

    fun y(lat: Double): Float = ((1 - ln(tan(PI / 4 + Math.toRadians(lat) / 2)) / PI) / 2).toFloat()

    /**
     * The land's outlines from a PMTiles file ([input], read from its start): the rings of the `earth` layer of tile 0/0/0,
     * each as x, y pairs. Empty when the file isn't one that can be read so.
     */
    fun readLand(input: InputStream): List<FloatArray> = runCatching {
        val reader = Forward(input)
        val header = reader.read(127)
        if (String(header, 0, 7, Charsets.US_ASCII) != "PMTiles") return emptyList()
        fun u64(at: Int): Long = (0 until 8).fold(0L) { v, i -> v or ((header[at + i].toLong() and 0xFF) shl (8 * i)) }
        val rootOffset = u64(8)
        val rootLength = u64(16)
        val dataOffset = u64(56)
        val tileCompression = header[98].toInt()
        reader.skipTo(rootOffset)
        val entries = directory(gunzip(reader.read(rootLength.toInt())))
        val z0 = entries.firstOrNull { it.id == 0L } ?: return emptyList()
        reader.skipTo(dataOffset + z0.offset)
        val raw = reader.read(z0.length)
        earth(if (tileCompression == 2) gunzip(raw) else raw)
    }.getOrDefault(emptyList())

    /**
     * The great circle from ([lat1], [lon1]) to ([lat2], [lon2]) in [steps] parts, as lines of x, y pairs on a map whose
     * middle is at [middle]: split where it crosses the map's edge (the opposite meridian), so no part runs across it.
     */
    fun greatCircle(lat1: Double, lon1: Double, lat2: Double, lon2: Double, steps: Int = 48, middle: Double = 0.0): List<FloatArray> {
        // In plain numbers, none boxed: a passport's map draws thousands of these.
        val p1 = Math.toRadians(lat1)
        val l1 = Math.toRadians(lon1)
        val p2 = Math.toRadians(lat2)
        val l2 = Math.toRadians(lon2)
        val ax = cos(p1) * cos(l1)
        val ay = cos(p1) * sin(l1)
        val az = sin(p1)
        val bx = cos(p2) * cos(l2)
        val by = cos(p2) * sin(l2)
        val bz = sin(p2)
        val angle = acos((ax * bx + ay * by + az * bz).coerceIn(-1.0, 1.0))
        // Each point's x and y, in order; a line ends where the next point is across the map's edge.
        val xy = FloatArray(2 * (steps + 1))
        val ends = BooleanArray(steps + 1)
        var last = 0.0
        for (i in 0..steps) {
            val t = i.toDouble() / steps
            val ka = if (angle < 1e-9) 1.0 - t else sin((1 - t) * angle) / sin(angle)
            val kb = if (angle < 1e-9) t else sin(t * angle) / sin(angle)
            val px = ka * ax + kb * bx
            val py = ka * ay + kb * by
            val pz = ka * az + kb * bz
            val lat = Math.toDegrees(atan2(pz, hypot(px, py)))
            val across = wrap(Math.toDegrees(atan2(py, px)) - middle)
            if (i > 0 && abs(across - last) > 180) ends[i - 1] = true
            last = across
            xy[2 * i] = ((across + 180.0) / 360.0).toFloat()
            xy[2 * i + 1] = y(lat)
        }
        ends[steps] = true
        val lines = ArrayList<FloatArray>(1)
        var from = 0
        for (i in 0..steps) {
            if (!ends[i]) continue
            // Lines of one point are left out.
            if (i > from) lines += xy.copyOfRange(2 * from, 2 * i + 2)
            from = i + 1
        }
        return lines
    }

    /** [lon] as −180 until 180. */
    fun wrap(lon: Double): Double = ((lon + 180.0) % 360.0 + 360.0) % 360.0 - 180.0

    /** [lon] as 0 until 360 east of [from]. */
    private fun east(lon: Double, from: Double): Double = ((lon - from) % 360.0 + 360.0) % 360.0

    /**
     * The longitudes a route's great circle passes, as where it starts and how far east it runs (the shorter way round,
     * under 180°); null for one along a meridian or between opposite meridians (over a pole), which crosses no edge cleanly.
     */
    private fun span(lon1: Double, lon2: Double): Pair<Double, Double>? {
        val d = wrap(lon2 - lon1)
        if (abs(d) < 1e-9 || abs(d) >= 180.0 - 1e-9) return null
        return if (d > 0) wrap(lon1) to d else wrap(lon2) to -d
    }

    /** How many of the [routes] (their two ends' longitudes) run across the map's edge at longitude [edge]. */
    fun crossings(routes: List<Pair<Double, Double>>, edge: Double): Int = crossed(routes.mapNotNull { span(it.first, it.second) }, edge)

    /** How many of the [spans] ([span]) run across the map's edge at longitude [edge]. */
    private fun crossed(spans: List<Pair<Double, Double>>, edge: Double): Int =
        spans.count { (start, length) -> east(edge, start).let { it > 0.0 && it < length } }

    /**
     * The map's middle longitude: its edge (the opposite meridian) crossed by the fewest [routes] (each as drawn, once),
     * kept 2° off any route's end where the gap between ends allows, else midway; among equal ones the middle nearest
     * [home] (none: 0°, the usual map).
     */
    fun middle(routes: List<Pair<Double, Double>>, home: Double?): Double {
        val spans = routes.mapNotNull { span(it.first, it.second) }
        // The edge that would put home in the middle; edges are measured east of it.
        val want = wrap((home ?: 0.0) + 180.0)
        if (spans.isEmpty()) return wrap(want + 180.0)
        // Where the count can change: the spans' ends, east of the wanted edge.
        val cuts = spans.flatMap { (start, length) -> listOf(east(start, want), east(start + length, want)) }.distinct().sorted()
        var best: Triple<Int, Double, Double>? = null // crossings, distance from the wanted edge, edge (east of it)
        for (i in cuts.indices) {
            val lo = cuts[i]
            val hi = if (i + 1 < cuts.size) cuts[i + 1] else cuts[0] + 360.0
            if (hi - lo < 1e-9) continue
            val count = crossed(spans, wrap(want + (lo + hi) / 2))
            // The arc's point nearest the wanted edge (0 or 360 east of it), up to 2° inside the arc.
            val margin = minOf(2.0, (hi - lo) / 2)
            val near = if (lo < 360.0 && hi > 360.0) 360.0 else if (lo + margin <= 360.0 - (hi - margin)) lo + margin else hi - margin
            val at = near.coerceIn(lo + margin, hi - margin)
            val distance = minOf(at % 360.0, 360.0 - at % 360.0)
            if (best == null || count < best.first || count == best.first && distance < best.second) best = Triple(count, distance, at)
        }
        return wrap(want + best!!.third + 180.0)
    }

    // ---------- reading a PMTiles file ----------

    private class Entry(val id: Long, val offset: Long, val length: Int)

    /** Reads an input stream forward only, by offsets from its start. */
    private class Forward(private val input: InputStream) {
        private var at = 0L
        fun read(n: Int): ByteArray {
            val out = ByteArray(n)
            var done = 0
            while (done < n) {
                val r = input.read(out, done, n - done)
                if (r < 0) error("ended early")
                done += r
            }
            at += n
            return out
        }

        fun skipTo(offset: Long) {
            require(offset >= at)
            var left = offset - at
            while (left > 0) {
                val s = input.skip(left)
                if (s <= 0) { read(1); left-- } else left -= s
            }
            at = offset
        }
    }

    private fun gunzip(bytes: ByteArray): ByteArray = GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readBytes() }

    private class Bytes(val b: ByteArray, var at: Int = 0, val end: Int = b.size) {
        fun more() = at < end
        fun varint(): Long {
            var shift = 0
            var v = 0L
            while (true) {
                val x = b[at++].toInt() and 0xFF
                v = v or ((x and 0x7F).toLong() shl shift)
                if (x < 0x80) return v
                shift += 7
            }
        }
    }

    /** A PMTiles v3 directory: run-length encoded tile ids, run lengths, lengths and offsets. */
    private fun directory(b: ByteArray): List<Entry> {
        val r = Bytes(b)
        val n = r.varint().toInt()
        val ids = LongArray(n)
        var last = 0L
        for (i in 0 until n) { last += r.varint(); ids[i] = last }
        repeat(n) { r.varint() } // run lengths
        val lengths = IntArray(n) { r.varint().toInt() }
        val offsets = LongArray(n)
        for (i in 0 until n) {
            val v = r.varint()
            offsets[i] = if (v == 0L && i > 0) offsets[i - 1] + lengths[i - 1] else v - 1
        }
        return (0 until n).map { Entry(ids[it], offsets[it], lengths[it]) }
    }

    /** The rings of the Mapbox vector tile [tile]'s `earth` layer, as fractions of the tile's extent. */
    private fun earth(tile: ByteArray): List<FloatArray> {
        val rings = mutableListOf<FloatArray>()
        val t = Bytes(tile)
        while (t.more()) {
            val key = t.varint().toInt()
            if (key shr 3 == 3 && key and 7 == 2) {
                val len = t.varint().toInt()
                layer(Bytes(tile, t.at, t.at + len), rings)
                t.at += len
            } else skip(t, key and 7)
        }
        return rings
    }

    private fun skip(r: Bytes, wire: Int) {
        when (wire) {
            0 -> r.varint()
            1 -> r.at += 8
            2 -> { val len = r.varint().toInt(); r.at += len } // the length read first: it moves `at`
            5 -> r.at += 4
            else -> error("wire type $wire")
        }
    }

    private fun layer(r: Bytes, rings: MutableList<FloatArray>) {
        var name = ""
        var extent = 4096
        val features = mutableListOf<Pair<Int, Int>>()
        while (r.more()) {
            val key = r.varint().toInt()
            when {
                key == (1 shl 3 or 2) -> { val len = r.varint().toInt(); name = String(r.b, r.at, len, Charsets.UTF_8); r.at += len }
                key == (2 shl 3 or 2) -> { val len = r.varint().toInt(); features += r.at to r.at + len; r.at += len }
                key == (5 shl 3) -> extent = r.varint().toInt()
                else -> skip(r, key and 7)
            }
        }
        if (name != "earth") return
        for ((from, to) in features) geometry(Bytes(r.b, from, to), extent.toFloat(), rings)
    }

    private fun geometry(f: Bytes, extent: Float, rings: MutableList<FloatArray>) {
        while (f.more()) {
            val key = f.varint().toInt()
            if (key != (4 shl 3 or 2)) { skip(f, key and 7); continue }
            val end = f.varint().toInt() + f.at
            var x = 0
            var y = 0
            var ring = ArrayList<Float>()
            while (f.at < end) {
                val c = f.varint().toInt()
                val cmd = c and 7
                val count = c shr 3
                when (cmd) {
                    1, 2 -> repeat(count) {
                        val dx = f.varint().toInt()
                        val dy = f.varint().toInt()
                        x += (dx ushr 1) xor -(dx and 1)
                        y += (dy ushr 1) xor -(dy and 1)
                        if (cmd == 1 && ring.isNotEmpty()) { rings += ring.toFloatArray(); ring = ArrayList() }
                        ring += x / extent
                        ring += y / extent
                    }
                    7 -> if (ring.isNotEmpty()) { rings += ring.toFloatArray(); ring = ArrayList() }
                }
            }
            if (ring.isNotEmpty()) rings += ring.toFloatArray()
        }
    }
}
