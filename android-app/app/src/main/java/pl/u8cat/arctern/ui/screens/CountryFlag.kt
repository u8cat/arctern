package pl.u8cat.arctern.ui.screens

import android.graphics.RectF
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import com.caverock.androidsvg.SVG
import pl.u8cat.arctern.util.Flags
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** A flag drawn at a size in pixels ([FlagPictures]). */
private data class FlagPicture(val svg: SVG, val width: Int, val height: Int)

/**
 * Flags drawn as pictures, each once at each size in pixels, the latest used kept (a few MB): a flag's drawing is slow to
 * draw again each time its screen is, and a page of countries shows many.
 */
private object FlagPictures : LruCache<FlagPicture, ImageBitmap>(4 shl 20) {
    override fun sizeOf(key: FlagPicture, value: ImageBitmap): Int = value.width * value.height * 4

    /** [svg] at [size], as it draws on the screen at that size: from those kept, else drawn now (off the main thread). */
    fun of(svg: SVG, size: IntSize): ImageBitmap? {
        if (size.width <= 0 || size.height <= 0) return null
        val key = FlagPicture(svg, size.width, size.height)
        get(key)?.let { return it }
        val bitmap = createBitmap(size.width, size.height)
        synchronized(svg) { svg.renderToCanvas(android.graphics.Canvas(bitmap), RectF(0f, 0f, size.width.toFloat(), size.height.toFloat())) }
        return bitmap.asImageBitmap().also { put(key, it) }
    }
}

/**
 * The flag of an airport's [country], flat and 4:3, [height] tall, with a hairline edge so white parts show on a white
 * card. [iata] picks the flag of an airport whose country as named no longer exists. Nothing when there is no flag.
 */
@Composable
internal fun CountryFlag(country: String, iata: String, modifier: Modifier = Modifier, height: Dp = 14.dp) {
    val context = LocalContext.current
    val width = height * 4f / 3f
    // The size it is laid out at, in pixels: its picture is drawn that size.
    val pixels = with(LocalDensity.current) { IntSize(width.roundToPx(), height.roundToPx()) }
    val flag by produceState<Pair<SVG, ImageBitmap?>?>(
        Flags.cached(country, iata)?.let { it to FlagPictures.get(FlagPicture(it, pixels.width, pixels.height)) }, country, iata, pixels,
    ) {
        value = withContext(Dispatchers.IO) { Flags.flag(context, country, iata)?.let { it to FlagPictures.of(it, pixels) } }
    }
    val edge = MaterialTheme.colorScheme.outline
    flag?.let { (svg, picture) ->
        Canvas(modifier.size(width = width, height = height).border(Dp.Hairline, edge)) {
            // Its picture at the size it got; until drawn, or at another size, the drawing itself.
            if (picture != null && picture.width == size.width.roundToInt() && picture.height == size.height.roundToInt()) {
                drawImage(picture)
            } else {
                drawIntoCanvas { synchronized(svg) { svg.renderToCanvas(it.nativeCanvas, RectF(0f, 0f, size.width, size.height)) } }
            }
        }
    }
}
