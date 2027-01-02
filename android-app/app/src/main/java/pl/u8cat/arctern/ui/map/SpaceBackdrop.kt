package pl.u8cat.arctern.ui.map

import android.content.Context
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.tan

/** Where the globe faces and how it is turned: what the stars follow. */
internal data class SkyView(val lat: Double, val lon: Double, val bearing: Double)

/**
 * The real stars to magnitude 6.5 (`map/stars.bin`, made from the HYG database while building): each one's direction
 * on the sky (x, y, z, equatorial, J2000) and its magnitude, brightest first.
 */
internal class StarCatalogue(val xyz: FloatArray, val magnitude: FloatArray) {
    val size: Int get() = magnitude.size

    companion object {
        @Volatile private var loaded: StarCatalogue? = null

        fun load(context: Context): StarCatalogue = loaded ?: synchronized(this) {
            loaded ?: read(context.assets.open("map/stars.bin").use { it.readBytes() }).also { loaded = it }
        }

        internal fun read(bytes: ByteArray): StarCatalogue {
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val n = b.int
            val xyz = FloatArray(n * 3)
            val mag = FloatArray(n)
            for (i in 0 until n) {
                xyz[i * 3] = b.float; xyz[i * 3 + 1] = b.float; xyz[i * 3 + 2] = b.float
                mag[i] = b.short / 100f
            }
            return StarCatalogue(xyz, mag)
        }
    }
}

/** The Earth's turn against the stars at [millis]: Greenwich mean sidereal time, in radians. */
internal fun siderealAngle(millis: Long): Double {
    val days = millis / 86_400_000.0 + 2_440_587.5 - 2_451_545.0 // since J2000.0
    return Math.toRadians((280.46061837 + 360.98564736629 * days) % 360.0)
}

/**
 * Where the stars show on a map [width] × [height] px whose camera looks down on [view] at the [sidereal] angle. The
 * stars lie beyond the globe, straight on through it: the camera looks along −c (c being the place it is over), with
 * north up (turned by the bearing) and east to the right, through MapLibre's lens (36.87° high), so they move as a
 * real sky would. Worked out once per frame; [at] then costs a few multiplications per star.
 */
internal class SkyProjection(view: SkyView, sidereal: Double, private val width: Float, private val height: Float) {
    // Rows of the turn from equatorial directions to the camera's right, up and depth.
    private val r = DoubleArray(9)
    private val focal = height / 2 / tan(Math.toRadians(36.87) / 2)

    init {
        val la = Math.toRadians(view.lat); val lo = Math.toRadians(view.lon); val b = Math.toRadians(view.bearing)
        val cs = cos(sidereal); val ss = sin(sidereal)
        // Earth-fixed axes: east, north, and the place's own direction, then the bearing's turn.
        val c = doubleArrayOf(cos(la) * cos(lo), cos(la) * sin(lo), sin(la))
        val e = doubleArrayOf(-sin(lo), cos(lo), 0.0)
        val n = doubleArrayOf(-sin(la) * cos(lo), -sin(la) * sin(lo), cos(la))
        val right = DoubleArray(3) { cos(b) * e[it] - sin(b) * n[it] }
        val up = DoubleArray(3) { cos(b) * n[it] + sin(b) * e[it] }
        val depth = DoubleArray(3) { -c[it] }
        // An equatorial direction (x0, y0, z) is (x0·cs + y0·ss, −x0·ss + y0·cs, z) on the turning Earth.
        for ((row, axis) in listOf(right, up, depth).withIndex()) {
            r[row * 3] = axis[0] * cs - axis[1] * ss
            r[row * 3 + 1] = axis[0] * ss + axis[1] * cs
            r[row * 3 + 2] = axis[2]
        }
    }

    /** Star [i] of [xyz] on the map, or null when it is behind the camera or off the map. */
    fun at(xyz: FloatArray, i: Int): Offset? = if (place(xyz, i)) Offset(x, y) else null

    /** Where the last star [place]d is on the map. */
    var x = 0f
        private set
    var y = 0f
        private set

    /** Whether star [i] of [xyz] is on the map (not behind the camera nor off it), then at [x], [y]: as [at], nothing made. */
    fun place(xyz: FloatArray, i: Int): Boolean {
        val x = xyz[i * 3]; val y = xyz[i * 3 + 1]; val z = xyz[i * 3 + 2]
        val depth = r[6] * x + r[7] * y + r[8] * z
        if (depth <= 1e-6) return false
        val px = width / 2 + focal * (r[0] * x + r[1] * y + r[2] * z) / depth
        val py = height / 2 - focal * (r[3] * x + r[4] * y + r[5] * z) / depth
        if (px < -4 || py < -4 || px > width + 4 || py > height + 4) return false
        this.x = px.toFloat()
        this.y = py.toFloat()
        return true
    }
}

/**
 * Space around the globe, drawn behind the see-through map: deep blue, lighter towards the middle where the globe
 * sits ([dark] false), or black ([dark] true), with the real stars where they are beyond the globe now ([view] is
 * read when drawing, so a moving globe only redraws this). Brighter stars are larger and whiter.
 */
@Composable
internal fun SpaceBackdrop(dark: Boolean, view: () -> SkyView?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val stars by produceState<StarCatalogue?>(null) { value = withContext(Dispatchers.IO) { runCatching { StarCatalogue.load(context) }.getOrNull() } }
    val glow = remember(dark) { if (dark) Color(0xFF0B0F17) else Color(0xFF4A6C90) }
    val deep = remember(dark) { if (dark) Color.Black else Color(0xFF1D3350) }
    val starAlpha = if (dark) 1f else 0.8f
    // In a layer of its own, drawn again (as the globe turns) without what is around it; its gradient made once per size.
    Spacer(
        modifier.graphicsLayer().drawWithCache {
            val space = Brush.radialGradient(listOf(glow, deep), center = size.center, radius = max(size.width, size.height) * 0.75f)
            onDrawBehind {
                drawRect(space)
                val catalogue = stars ?: return@onDrawBehind
                val sky = view() ?: return@onDrawBehind
                val projection = SkyProjection(sky, siderealAngle(System.currentTimeMillis()), size.width, size.height)
                for (i in 0 until catalogue.size) {
                    if (!projection.place(catalogue.xyz, i)) continue
                    val m = catalogue.magnitude[i]
                    // Sirius (−1.5) about 2.2 dp and fully bright; the faintest (6.5) half a dp and faint.
                    val radius = (1.85f - 0.22f * m).coerceIn(0.5f, 2.4f)
                    val alpha = (1f - (m + 1.5f) / 9.5f).coerceIn(0.18f, 1f)
                    drawCircle(Color.White.copy(alpha = alpha * starAlpha), radius.dp.toPx(), Offset(projection.x, projection.y))
                }
            }
        },
    )
}
