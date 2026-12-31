package pl.u8cat.arctern.ui.screens

import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.caverock.androidsvg.SVG
import pl.u8cat.arctern.util.Flags
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The flag of an airport's [country], flat and 4:3, [height] tall, with a hairline edge so white parts show on a white
 * card. [iata] picks the flag of an airport whose country as named no longer exists. Nothing when there is no flag.
 */
@Composable
internal fun CountryFlag(country: String, iata: String, modifier: Modifier = Modifier, height: Dp = 14.dp) {
    val context = LocalContext.current
    val flag by produceState(Flags.cached(country, iata), country, iata) {
        value = withContext(Dispatchers.IO) { Flags.flag(context, country, iata) }
    }
    val edge = MaterialTheme.colorScheme.outline
    flag?.let { svg ->
        Canvas(modifier.size(width = height * 4f / 3f, height = height).border(Dp.Hairline, edge)) {
            drawIntoCanvas { svg.renderToCanvas(it.nativeCanvas, RectF(0f, 0f, size.width, size.height)) }
        }
    }
}
