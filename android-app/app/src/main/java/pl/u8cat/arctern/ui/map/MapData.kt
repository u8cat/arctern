package pl.u8cat.arctern.ui.map

import org.json.JSONArray
import org.json.JSONObject
import pl.u8cat.arctern.data.Airport
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.util.FlightRoute
import pl.u8cat.arctern.util.RouteColors
import pl.u8cat.arctern.util.Stats
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** An airport on the map: where it is, its code, how many of the shown flights used it, and those flights. */
internal class MapAirport(
    val airport: Airport?,
    val code: String,
    val lat: Double,
    val lon: Double,
    val flights: Int,
    val flightList: List<Flight>,
)

/** A pair of airports' route as tapped on the map: both ends' codes, how it was used, and its flights either way. */
internal data class MapRoute(val from: String, val to: String, val use: RouteColors.Use, val flightList: List<Flight> = emptyList())

/**
 * The Map tab's routes and airports for [flights] (with the reference data [ref], [upcoming] the ids of those still to
 * come): the [routes] drawn ([Stats.mapRoutes]), their [airports] ([MapData.airports]) and the routes' GeoJSON
 * ([MapData.routes]).
 */
internal class MapLayers(
    val flights: List<Flight>,
    val ref: ReferenceData,
    val upcoming: Set<String>,
    val routes: List<FlightRoute>,
    val airports: List<MapAirport>,
    val routeJson: String,
)

/** What the map draws, as GeoJSON for [MapStyle]'s sources. Longitudes and latitudes in degrees. */
internal object MapData {
    /** Great circles are drawn as straight pieces this many degrees of arc long at most. */
    private const val STEP_DEGREES = 1.0

    /** The last [layers] made, given again for the same flights, reference data and upcoming flights. */
    @Volatile
    private var lastLayers: MapLayers? = null

    /**
     * The Map tab's [MapLayers] for [flights] (the non-cancelled ones), with [ref] and [upcoming] the ids of those still to
     * come: slow for a long logbook (thousands of great circles), so worked out off the main thread, once for each.
     */
    fun layers(flights: List<Flight>, ref: ReferenceData, upcoming: Set<String>): MapLayers {
        lastLayers?.takeIf { it.flights === flights && it.ref === ref && it.upcoming == upcoming }?.let { return it }
        val drawn = Stats.mapRoutes(flights, ref, upcoming)
        val ends = airports(drawn, ref)
        return MapLayers(flights, ref, upcoming, drawn, ends, routes(drawn, ends)).also { lastLayers = it }
    }

    /** The airports the [routes] use, in the order first met, with their flights. */
    fun airports(routes: List<FlightRoute>, ref: ReferenceData?): List<MapAirport> {
        val byPos = HashMap<Pair<Double, Double>, Airport>()
        ref?.allAirports?.forEach { byPos[it.lat to it.lon] = it }
        val counts = LinkedHashMap<Pair<Double, Double>, Int>()
        val flights = HashMap<Pair<Double, Double>, MutableList<Flight>>()
        for (r in routes) {
            val a = r.depLat to r.depLon
            val b = r.arrLat to r.arrLon
            for (end in if (a == b) listOf(a) else listOf(a, b)) {
                counts[end] = (counts[end] ?: 0) + 1
                r.flight?.let { flights.getOrPut(end) { mutableListOf() } += it }
            }
        }
        return counts.map { (pos, n) ->
            val ap = byPos[pos]
            MapAirport(ap, ap?.let { it.iata.ifEmpty { it.icao } } ?: "?", pos.first, pos.second, n, flights[pos].orEmpty())
        }
    }

    /** The [routes]' flights on the airport pair numbered [k] in the routes' GeoJSON ([routes]), either way. */
    fun flightsOn(routes: List<FlightRoute>, k: Int): List<Flight> {
        val key = RouteColors.uses(routes).keys.elementAtOrNull(k) ?: return emptyList()
        return routes.filter { RouteColors.pairKey(it.depLat to it.depLon, it.arrLat to it.arrLon) == key }.mapNotNull { it.flight }
    }

    /**
     * One feature per pair of airports, either way: its great circle, color band ([RouteColors]; the style colors it
     * by that, light or dark, [MapStyle]), width (wider for more flights) and opacity (fainter as routes get many);
     * `from`/`to` codes, `flown` and `upcoming` for a tap. Written straight out: a long logbook's is a megabyte or more.
     */
    fun routes(routes: List<FlightRoute>, airports: List<MapAirport>): String {
        val codes = airports.associate { (it.lat to it.lon) to it.code }
        val uses = RouteColors.uses(routes)
        val opacity = (0.9 * sqrt(60.0 / maxOf(uses.size, 1))).coerceIn(0.35, 0.9)
        val out = StringBuilder(256 + uses.size * 1024)
        out.append("{\"type\":\"FeatureCollection\",\"features\":[")
        for ((k, entry) in uses.entries.withIndex()) {
            val (key, use) = entry
            val (a, b) = key
            val band = use.band
            if (k > 0) out.append(',')
            out.append("{\"type\":\"Feature\",\"geometry\":")
            line(out, greatCircle(a.first, a.second, b.first, b.second))
            out.append(",\"properties\":{\"band\":").append(band.ordinal)
            out.append(",\"width\":").append(number(1.2 + maxOf(band.ordinal, 1) * 0.35))
            out.append(",\"opacity\":").append(number(opacity))
            out.append(",\"k\":").append(k) // which pair, to find its flights when tapped ([flightsOn])
            out.append(",\"from\":").append(JSONObject.quote(codes[a] ?: "?"))
            out.append(",\"to\":").append(JSONObject.quote(codes[b] ?: "?"))
            out.append(",\"flown\":").append(use.flown)
            out.append(",\"upcoming\":").append(use.upcoming)
            out.append("}}")
        }
        return out.append("]}").toString()
    }

    /** [parts] as a GeoJSON line ([line]), written to [out]. */
    private fun line(out: StringBuilder, parts: List<List<DoubleArray>>) {
        fun coords(part: List<DoubleArray>) {
            out.append('[')
            part.forEachIndexed { i, p ->
                if (i > 0) out.append(',')
                out.append('[').append(number(round(p[0]))).append(',').append(number(round(p[1]))).append(']')
            }
            out.append(']')
        }
        if (parts.size == 1) {
            out.append("{\"type\":\"LineString\",\"coordinates\":")
            coords(parts[0])
        } else {
            out.append("{\"type\":\"MultiLineString\",\"coordinates\":[")
            parts.forEachIndexed { i, part -> if (i > 0) out.append(','); coords(part) }
            out.append(']')
        }
        out.append('}')
    }

    /** [v] as JSON writes a number: a whole one without its ".0". */
    private fun number(v: Double): String = if (v == kotlin.math.floor(v) && kotlin.math.abs(v) < 1e15) v.toLong().toString() else v.toString()

    /** The [airports] as dots: `i` (the index in the list, for a tap), `code`, `flights`, dot radius `r` and colour. */
    fun airports(airports: List<MapAirport>, color: Int): String {
        // Smaller dots on busy maps, so they don't run into blobs.
        val scale = when {
            airports.size > 150 -> 0.55
            airports.size > 50 -> 0.75
            else -> 1.0
        }
        val features = JSONArray()
        airports.forEachIndexed { i, a ->
            features.put(
                feature(
                    point(a.lat, a.lon),
                    JSONObject().put("i", i).put("code", a.code).put("flights", a.flights)
                        .put("r", (2.5 + min(sqrt(a.flights.toDouble()), 4.0) * 0.6) * scale)
                        .put("color", hex(color)),
                ),
            )
        }
        return collection(features)
    }

    /** The great circle from the first point to the second, as a line. */
    fun path(lat1: Double, lon1: Double, lat2: Double, lon2: Double): String =
        collection(JSONArray().put(feature(line(greatCircle(lat1, lon1, lat2, lon2)), JSONObject())))

    /** A track's points (latitude, longitude, …), as a line. */
    fun track(latLon: DoubleArray): String {
        if (latLon.size < 4) return collection(JSONArray())
        val points = (0 until latLon.size / 2).map { doubleArrayOf(latLon[it * 2 + 1], latLon[it * 2]) }
        return collection(JSONArray().put(feature(line(splitAtDateLine(points)), JSONObject())))
    }

    /**
     * Points along the great circle from (lat1, lon1) to (lat2, lon2), each piece at most [STEP_DEGREES] of arc, as
     * [longitude, latitude] pairs cut where they cross the date line (so each part stays within −180…180).
     */
    fun greatCircle(lat1: Double, lon1: Double, lat2: Double, lon2: Double): List<List<DoubleArray>> {
        val a = xyz(lat1, lon1)
        val b = xyz(lat2, lon2)
        val angle = acos((a[0] * b[0] + a[1] * b[1] + a[2] * b[2]).coerceIn(-1.0, 1.0))
        val n = maxOf(1, ceil(Math.toDegrees(angle) / STEP_DEGREES).toInt())
        val s = sin(angle)
        val points = (0..n).map { i ->
            val t = i.toDouble() / n
            if (s < 1e-9) {
                if (t < 0.5) doubleArrayOf(lon1, lat1) else doubleArrayOf(lon2, lat2)
            } else {
                val wa = sin((1 - t) * angle) / s
                val wb = sin(t * angle) / s
                val x = wa * a[0] + wb * b[0]
                val y = wa * a[1] + wb * b[1]
                val z = wa * a[2] + wb * b[2]
                doubleArrayOf(Math.toDegrees(atan2(y, x)), Math.toDegrees(asin(z.coerceIn(-1.0, 1.0))))
            }
        }
        return splitAtDateLine(points)
    }

    /** [points] ([longitude, latitude]) cut into parts where a step jumps across ±180°, each part ending on the line. */
    fun splitAtDateLine(points: List<DoubleArray>): List<List<DoubleArray>> {
        val parts = mutableListOf(mutableListOf<DoubleArray>())
        for (p in points) {
            val part = parts.last()
            val prev = part.lastOrNull()
            if (prev != null && kotlin.math.abs(p[0] - prev[0]) > 180) {
                val edge = if (prev[0] > 0) 180.0 else -180.0
                val unwrapped = p[0] + if (prev[0] > 0) 360 else -360
                val t = (edge - prev[0]) / (unwrapped - prev[0])
                val lat = prev[1] + t * (p[1] - prev[1])
                part += doubleArrayOf(edge, lat)
                parts += mutableListOf(doubleArrayOf(-edge, lat))
            }
            parts.last() += p
        }
        return parts
    }

    /** The north, east, south and west edges around [points] ([longitude, latitude] parts). */
    fun bounds(parts: List<List<DoubleArray>>): DoubleArray? {
        val all = parts.flatten()
        if (all.isEmpty()) return null
        val lats = all.map { it[1] }
        // Across the date line, the bounds run east past 180°.
        val crosses = parts.size > 1
        val lons = all.map { if (crosses && it[0] < 0) it[0] + 360 else it[0] }
        return doubleArrayOf(lats.max(), lons.max(), lats.min(), lons.min())
    }

    private fun xyz(lat: Double, lon: Double): DoubleArray {
        val la = Math.toRadians(lat)
        val lo = Math.toRadians(lon)
        return doubleArrayOf(cos(la) * cos(lo), cos(la) * sin(lo), sin(la))
    }

    private fun line(parts: List<List<DoubleArray>>): JSONObject {
        fun coords(part: List<DoubleArray>) = JSONArray().apply { part.forEach { put(JSONArray().put(round(it[0])).put(round(it[1]))) } }
        return if (parts.size == 1) JSONObject().put("type", "LineString").put("coordinates", coords(parts[0]))
        else JSONObject().put("type", "MultiLineString").put("coordinates", JSONArray().apply { parts.forEach { put(coords(it)) } })
    }

    private fun point(lat: Double, lon: Double) =
        JSONObject().put("type", "Point").put("coordinates", JSONArray().put(round(lon)).put(round(lat)))

    private fun feature(geometry: JSONObject, properties: JSONObject) =
        JSONObject().put("type", "Feature").put("geometry", geometry).put("properties", properties)

    private fun collection(features: JSONArray) = JSONObject().put("type", "FeatureCollection").put("features", features).toString()

    private fun round(v: Double) = Math.round(v * 1e5) / 1e5

    private fun hex(color: Int) = "#%06X".format(color and 0xFFFFFF)
}
