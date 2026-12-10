package pl.u8cat.arctern.ui.map

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** Where the camera looks (degrees) and how close (MapLibre zoom). */
internal data class MapFocus(val lat: Double, val lon: Double, val zoom: Double)

/**
 * Camera positions that show given points ([longitude, latitude]) whole in a map of a given size, in dp. MapLibre
 * draws the world 512 dp wide at zoom 0 and twice as wide at each zoom up.
 */
internal object MapCamera {
    private const val WORLD = 512.0

    /**
     * The globe turned to the middle of [points] and as close as lets each of them show within [padding] of the
     * edges. On the globe, a point's offset from the middle is the globe's radius times its distance on the tangent
     * plane; the radius is taken as MapLibre's at the middle's latitude (the scale of the flat map there), so the
     * view errs on the far side, never cutting a point off.
     */
    fun globe(points: List<DoubleArray>, width: Double, height: Double, padding: Double, maxZoom: Double = 10.0): MapFocus =
        globeFit(points, width, height, padding).let { it.copy(zoom = it.zoom.coerceIn(0.0, maxZoom)) }

    /**
     * A flight's flat map: around its great [circle] (from airport to airport) and its [track] when they fit at the
     * widest zoom; else giving up the circle's points nearest a pole, as few as it takes, so both airports and the
     * whole track always show.
     */
    fun flight(circle: List<DoubleArray>, track: List<DoubleArray>, width: Double, height: Double, padding: Double, maxZoom: Double = 10.0): MapFocus {
        val ends = listOf(circle.first(), circle.last()) + track
        for (limit in circle.map { abs(it[1]) }.distinct().sortedDescending()) {
            val fit = flatFit(ends + circle.filter { abs(it[1]) <= limit }, width, height, padding)
            if (fit.zoom >= 0) return fit.copy(zoom = minOf(fit.zoom, maxZoom))
        }
        return flat(ends, width, height, padding, maxZoom)
    }

    /** [globe] without the zoom's limits: below 0 when the points can't all show. */
    private fun globeFit(points: List<DoubleArray>, width: Double, height: Double, padding: Double): MapFocus {
        val v = points.map { xyz(it[1], it[0]) }
        var cx = v.sumOf { it[0] }
        var cy = v.sumOf { it[1] }
        var cz = v.sumOf { it[2] }
        val len = sqrt(cx * cx + cy * cy + cz * cz)
        if (len < 1e-9) return MapFocus(points.first()[1], points.first()[0], -1.0)
        cx /= len; cy /= len; cz /= len
        val lat = Math.toDegrees(atan2(cz, sqrt(cx * cx + cy * cy)))
        val lon = Math.toDegrees(atan2(cy, cx))
        val la = Math.toRadians(lat)
        val lo = Math.toRadians(lon)
        val east = doubleArrayOf(-sin(lo), cos(lo), 0.0)
        val north = doubleArrayOf(-sin(la) * cos(lo), -sin(la) * sin(lo), cos(la))
        var maxEast = 0.0
        var maxNorth = 0.0
        for (p in v) {
            // A point beyond the rim is counted as on it: the closest it can come to showing.
            val behind = p[0] * cx + p[1] * cy + p[2] * cz < 0
            val e = abs(p[0] * east[0] + p[1] * east[1] + p[2] * east[2])
            val n = abs(p[0] * north[0] + p[1] * north[1] + p[2] * north[2])
            maxEast = maxOf(maxEast, if (behind) 1.0 else e)
            maxNorth = maxOf(maxNorth, if (behind) 1.0 else n)
        }
        val radius = minOf(half(width, padding) / maxOf(maxEast, 1e-6), half(height, padding) / maxOf(maxNorth, 1e-6))
        return MapFocus(lat, lon, log2(radius * 2 * PI * cos(la) / WORLD))
    }

    /**
     * The flat map around [points], across the date line where that is the narrower way, as close as lets each of
     * them show within [padding] of the edges (if the map is large enough at zoom 0).
     */
    fun flat(points: List<DoubleArray>, width: Double, height: Double, padding: Double, maxZoom: Double = 10.0): MapFocus =
        flatFit(points, width, height, padding).let { it.copy(zoom = it.zoom.coerceIn(0.0, maxZoom)) }

    /** [flat] without the zoom's limits: below 0 when the points can't all show; [Double.MAX_VALUE] for one point. */
    private fun flatFit(points: List<DoubleArray>, width: Double, height: Double, padding: Double): MapFocus {
        // The longitudes' span: the circle minus its widest empty gap.
        val lons = points.map { ((it[0] + 540.0) % 360.0) - 180.0 }.sorted()
        var gap = lons.first() + 360.0 - lons.last()
        var west = lons.first()
        for (i in 1 until lons.size) {
            val g = lons[i] - lons[i - 1]
            if (g > gap) { gap = g; west = lons[i] }
        }
        val span = 360.0 - gap
        val lon = ((west + span / 2 + 540.0) % 360.0) - 180.0
        val ys = points.map { mercator(it[1]) }
        val top = ys.max()
        val bottom = ys.min()
        val zoomX = if (span < 1e-6) Double.MAX_VALUE else log2(2 * half(width, padding) / (span / 360.0 * WORLD))
        val zoomY = if (top - bottom < 1e-9) Double.MAX_VALUE else log2(2 * half(height, padding) / ((top - bottom) / (2 * PI) * WORLD))
        return MapFocus(inverseMercator((top + bottom) / 2), lon, minOf(zoomX, zoomY))
    }

    /** Half the map's width or height, less the padding (at most half of it). */
    private fun half(size: Double, padding: Double) = maxOf(size / 2 - padding, size / 4)

    private fun mercator(lat: Double) = ln(tan(PI / 4 + Math.toRadians(lat.coerceIn(-85.05, 85.05)) / 2))

    private fun inverseMercator(y: Double) = Math.toDegrees(2 * atan(exp(y)) - PI / 2)

    private fun xyz(lat: Double, lon: Double): DoubleArray {
        val la = Math.toRadians(lat)
        val lo = Math.toRadians(lon)
        return doubleArrayOf(cos(la) * cos(lo), cos(la) * sin(lo), sin(la))
    }
}
