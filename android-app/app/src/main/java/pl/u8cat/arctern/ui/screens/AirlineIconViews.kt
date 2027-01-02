package pl.u8cat.arctern.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.util.AirlineIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import android.util.LruCache
import androidx.core.graphics.createBitmap

/**
 * The icon of [f]'s airline: the user's own, else the one bundled with the app, else a plane in a circle. [size] is
 * its height and, for a square icon, its width; a wordmark is lower and wider (up to [WIDEST] times [size]). Decorative: the
 * airline's name goes with it.
 */
@Composable
internal fun AirlineIcon(f: Flight, size: Dp = 20.dp) {
    val own = AirlineIcons.own(AirlineIcons.key(f))
    val bundled = if (own == null) AirlineIcons.bundled(f) else null
    when {
        own is AirlineIcons.Own.Picture -> PictureIcon(own, size)
        own is AirlineIcons.Own.Vector -> BundledIcon(own.icon, size)
        own is AirlineIcons.Own.Svg -> SvgIcon(own, size)
        bundled != null -> BundledIcon(bundled, size)
        else -> GenericIcon(f, size)
    }
}

/**
 * Contrast with the card below which a one-colour icon is drawn in the text colour: only one that would all but vanish
 * (navy or black on a dark card), so a gold or lime logo keeps its colour on a light one.
 */
private const val INK_BELOW = 1.5f

/** How an icon of the user's is drawn on the card, judged as for bundled icons. */
private enum class Look { PLAIN, INK, DISC }

/**
 * The [Look] of a picture or SVG with [tones]: a one-colour icon that would hardly show on the card in the text colour;
 * in the dark theme, one with a good part (a fifth) all but vanishing on a light disc; else as it is.
 */
@Composable
private fun lookOf(tones: AirlineIcons.Tones): Look {
    val surface = MaterialTheme.colorScheme.surface
    val ls = surface.luminance()
    fun contrast(l: Float) = (maxOf(l, ls) + 0.05f) / (minOf(l, ls) + 0.05f)
    if (tones.luminances.isEmpty()) return Look.PLAIN
    if (tones.oneColour && contrast(AirlineIcons.luminance(tones.average)) < INK_BELOW) return Look.INK
    val faint = tones.luminances.count { contrast(it) < 1.5f }.toFloat() / tones.luminances.size
    return if (ls < 0.5f && faint >= 0.2f) Look.DISC else Look.PLAIN
}

/** A picture of the user's: square (rounded), or wide for a wordmark; in the text colour or on a disc where needed. */
@Composable
private fun PictureIcon(icon: AirlineIcons.Own.Picture, size: Dp) {
    val look = lookOf(icon.tones)
    val ink = MaterialTheme.colorScheme.onSurface
    val bitmap = remember(icon) { icon.bitmap.asImageBitmap() }
    val aspect = bitmap.width.toFloat() / bitmap.height
    val tint = if (look == Look.INK) ColorFilter.tint(ink) else null
    if (aspect >= 1.25f) {
        val height = size * WORDMARK_HEIGHT
        val pill = if (look == Look.DISC) Modifier.clip(RoundedCornerShape(50)).background(ink).padding(horizontal = height * 0.35f, vertical = height * 0.15f) else Modifier
        Box(pill) {
            Image(bitmap, null, Modifier.height(height).width(wide(size, aspect)), contentScale = ContentScale.Fit, colorFilter = tint)
        }
    } else if (look == Look.DISC) {
        Box(Modifier.size(size).clip(CircleShape).background(ink), contentAlignment = Alignment.Center) {
            Image(bitmap, null, Modifier.size(size * 0.68f), contentScale = ContentScale.Fit)
        }
    } else {
        Image(bitmap, null, Modifier.size(size).clip(RoundedCornerShape(size * 0.2f)), contentScale = ContentScale.Crop, colorFilter = tint)
    }
}

/** An SVG drawing of the user's, drawn into its slot (wider for a wordmark) at whatever size it's shown. */
@Composable
private fun SvgIcon(icon: AirlineIcons.Own.Svg, size: Dp) {
    val look = lookOf(icon.tones)
    val ink = MaterialTheme.colorScheme.onSurface
    val aspect = icon.width / icon.height
    val wideIcon = aspect >= 1.25f
    val slot = if (wideIcon) Modifier.height(size * WORDMARK_HEIGHT).width(wide(size, aspect)) else Modifier.size(size * if (look == Look.DISC) 0.68f else 1f)
    val drawing = @Composable {
        Canvas(slot) {
            // Drawn once at this size into a picture kept for the next time ([SvgPictures]); in the text colour, the
            // drawing's shape filled with the ink.
            val image = SvgPictures.of(icon, this.size.width.roundToInt(), this.size.height.roundToInt()) ?: return@Canvas
            drawImage(image, colorFilter = if (look == Look.INK) ColorFilter.tint(ink) else null)
        }
    }
    when {
        look != Look.DISC -> drawing()
        wideIcon -> Box(Modifier.clip(RoundedCornerShape(50)).background(ink).padding(horizontal = size * 0.28f, vertical = size * 0.12f)) { drawing() }
        else -> Box(Modifier.size(size).clip(CircleShape).background(ink), contentAlignment = Alignment.Center) { drawing() }
    }
}

/**
 * The icon of an airline without one: its code in white on a glossy disc, or a plane without a code. The disc's colour
 * follows from the code, so each airline keeps its own; the colours are the theme's blue turned round the colour wheel.
 */
@Composable
private fun GenericIcon(f: Flight, size: Dp) {
    val code = f.airlineIata.ifEmpty { f.airlineIcao }.trim().uppercase(java.util.Locale.ROOT).take(3)
    val primary = MaterialTheme.colorScheme.primary
    val base = remember(code, primary) {
        val hsv = FloatArray(3).also { android.graphics.Color.colorToHSV(primary.toArgb(), it) }
        val turn = if (code.isEmpty()) 0 else Math.floorMod(code.hashCode(), GENERIC_HUES)
        Color.hsv((hsv[0] + turn * 360f / GENERIC_HUES) % 360f, hsv[1].coerceIn(0.45f, 0.8f), hsv[2].coerceIn(0.55f, 0.75f))
    }
    val fill = Brush.linearGradient(listOf(lerp(base, Color.White, 0.18f), lerp(base, Color.Black, 0.28f)))
    val textSize = with(LocalDensity.current) { (size * if (code.length > 2) 0.3f else 0.38f).toSp() }
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(fill)
            .drawBehind {
                // A soft highlight across the top, as on a glazed badge.
                drawCircle(Color.White.copy(alpha = 0.16f), radius = this.size.width * 0.75f, center = Offset(this.size.width * 0.3f, -this.size.height * 0.25f))
            },
        contentAlignment = Alignment.Center,
    ) {
        if (code.isEmpty()) {
            Icon(Icons.Filled.Flight, contentDescription = null, tint = Color.White, modifier = Modifier.size(size * 0.55f).rotate(45f))
        } else {
            Text(code, color = Color.White, fontSize = textSize, fontWeight = FontWeight.Bold, letterSpacing = 0.sp, maxLines = 1)
        }
    }
}

/** How many colours the generic icons take, evenly round the colour wheel. */
private const val GENERIC_HUES = 8

/** A wordmark is drawn a little lower than a square icon, as tall as capital letters next to it. */
private const val WORDMARK_HEIGHT = 0.8f

/** Widest a wide icon is drawn, as a multiple of the icon's size: a long wordmark fits by getting lower. */
private const val WIDEST = 2f

/** The slot for an icon of [size] with [aspect] (width / height): as wide as it needs, at most [WIDEST] times [size]. */
private fun wide(size: Dp, aspect: Float): Dp = (size * WORDMARK_HEIGHT * aspect).coerceAtMost(size * WIDEST)

/**
 * A bundled icon in its own colours, like other flight apps show them. A one-colour icon that would hardly show on
 * the card (Lufthansa's navy crane in the dark theme) is drawn in the text colour instead. In the dark theme, an icon
 * with a part that would all but vanish (a dark navy or black part) sits on a small light disc.
 */
@Composable
private fun BundledIcon(icon: AirlineIcons.Bundled, size: Dp) {
    val colors = MaterialTheme.colorScheme
    val surface = colors.surface
    val ink = colors.onSurface
    val dark = surface.luminance() < 0.5f
    val iconColors = remember(icon) { icon.shapes.flatMap { listOfNotNull(it.fill, it.stroke) }.distinct().map { Color(it) } }
    // Chosen by eye for the icon in the dark theme, else judged by its colours.
    val chosen = if (dark) icon.onDark else null
    val recolor = chosen?.let { it == AirlineIcons.OnDark.INK } ?: (iconColors.size == 1 && contrast(iconColors[0], surface) < INK_BELOW)
    val disc = chosen?.let { it == AirlineIcons.OnDark.DISC } ?: (dark && !recolor && iconColors.any { contrast(it, surface) < 1.5f })
    val vector = remember(icon, recolor, ink) { BundledVectors.of(icon, if (recolor) ink else null) }
    val painter = rememberVectorPainter(vector)
    val aspect = icon.width / icon.height
    if (icon.lettering || aspect >= 1.25f) {
        // A wordmark: as tall as capitals, as wide as it needs; on a light pill when a part would vanish.
        val height = size * WORDMARK_HEIGHT
        val shape = RoundedCornerShape(50)
        val pill = if (disc) Modifier.clip(shape).background(ink).padding(horizontal = height * 0.35f, vertical = height * 0.15f) else Modifier
        Box(pill, contentAlignment = Alignment.Center) {
            Image(painter, contentDescription = null, modifier = Modifier.height(height).width(wide(size, aspect)), contentScale = ContentScale.Fit)
        }
    } else if (disc) {
        Box(Modifier.size(size).clip(CircleShape).background(ink), contentAlignment = Alignment.Center) {
            Image(painter, contentDescription = null, modifier = Modifier.size(size * 0.68f), contentScale = ContentScale.Fit)
        }
    } else {
        Image(painter, contentDescription = null, modifier = Modifier.size(size), contentScale = ContentScale.Fit)
    }
}

/**
 * SVG icons of the user's drawn into pictures, each at the pixel size it is shown at, kept for the next card that shows
 * it (up to [BYTES] of them): an SVG is read anew from its document each time it is drawn.
 */
private object SvgPictures {
    private const val BYTES = 8 shl 20

    private data class Key(val icon: AirlineIcons.Own.Svg, val width: Int, val height: Int)

    private val pictures = object : LruCache<Key, ImageBitmap>(BYTES) {
        override fun sizeOf(key: Key, value: ImageBitmap): Int = value.width * value.height * 4
    }

    /** [icon] drawn into [width] × [height] pixels, as it would be drawn into a slot of that size; null for an empty slot. */
    fun of(icon: AirlineIcons.Own.Svg, width: Int, height: Int): ImageBitmap? {
        if (width <= 0 || height <= 0) return null
        val key = Key(icon, width, height)
        pictures.get(key)?.let { return it }
        val bitmap = createBitmap(width, height)
        icon.svg.renderToCanvas(android.graphics.Canvas(bitmap), android.graphics.RectF(0f, 0f, width.toFloat(), height.toFloat()))
        return bitmap.asImageBitmap().also { pictures.put(key, it) }
    }
}

/**
 * Bundled icons as vectors, one for each icon and ink, shared by every card that shows it: its paths are read once,
 * not each time a card comes into view.
 */
private object BundledVectors {
    private data class Key(val icon: AirlineIcons.Bundled, val ink: Color?)

    private val vectors = LruCache<Key, ImageVector>(256)

    fun of(icon: AirlineIcons.Bundled, ink: Color?): ImageVector {
        val key = Key(icon, ink)
        return vectors.get(key) ?: vectorOf(icon, ink).also { vectors.put(key, it) }
    }
}

/** A bundled icon as a vector, in its own colours or all in [ink]. */
private fun vectorOf(icon: AirlineIcons.Bundled, ink: Color?): ImageVector {
    val builder = ImageVector.Builder(
        defaultWidth = icon.width.dp, defaultHeight = icon.height.dp,
        viewportWidth = icon.width, viewportHeight = icon.height,
    )
    for (shape in icon.shapes) {
        fun paint(argb: Long?) = argb?.let { SolidColor(ink?.copy(alpha = Color(it).alpha) ?: Color(it)) }
        builder.addPath(
            pathData = runCatching { addPathNodes(shape.path) }.getOrElse { emptyList() }, // one from before paths were checked
            pathFillType = if (shape.evenOdd) PathFillType.EvenOdd else PathFillType.NonZero,
            fill = paint(shape.fill),
            stroke = paint(shape.stroke),
            strokeLineWidth = shape.strokeWidth,
        )
    }
    return builder.build()
}

/** WCAG contrast ratio of two colours (1 to 21). */
private fun contrast(a: Color, b: Color): Float {
    val la = a.luminance() + 0.05f
    val lb = b.luminance() + 0.05f
    return max(la, lb) / min(la, lb)
}

/** "Airline   [icon] Lufthansa  >" in a flight's details; a tap opens [AirlineIconSheet] when the airline has a code. */
@Composable
internal fun AirlineDetailRow(f: Flight, onClick: (() -> Unit)?) {
    val name = f.airlineName.ifEmpty { f.airlineIata }
    if (name.isEmpty()) return
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClickLabel = "Airline icon", onClick = onClick) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "Airline",
            modifier = Modifier.width(120.dp),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        AirlineIcon(f)
        Text(
            name,
            modifier = Modifier.padding(start = 6.dp).weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
        )
        if (onClick != null) {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/** Choosing the user's own icon for [f]'s airline, or removing it. [f]'s airline must have a code (AirlineIcons.key). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AirlineIconSheet(f: Flight, onDismiss: () -> Unit) {
    val key = AirlineIcons.key(f) ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var unreadable by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch { unreadable = !withContext(Dispatchers.IO) { AirlineIcons.set(context, key, uri) } }
    }
    val hasOwn = AirlineIcons.hasOwn(key)
    val colors = MaterialTheme.colorScheme
    // Fully open, so that one Back closes it.
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                Modifier.padding(bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AirlineIcon(f, size = 44.dp)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(f.airlineName.ifEmpty { key }, fontSize = 18.sp, fontWeight = FontWeight.Medium)
                    val which = when {
                        hasOwn -> "my icon"
                        AirlineIcons.bundled(f) != null -> "built-in icon"
                        else -> "no icon of its own yet"
                    }
                    Text(
                        (listOf(f.airlineIata, f.airlineIcao).filter { it.isNotBlank() } + which).joinToString(" · "),
                        fontSize = 13.sp,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            SheetAction(Icons.Outlined.Image, "Choose an image…", enabled = true) {
                unreadable = false
                picker.launch("image/*")
            }
            SheetAction(Icons.Outlined.Delete, "Remove my icon", enabled = hasOwn) {
                scope.launch(Dispatchers.IO) { AirlineIcons.remove(context, key) }
            }
            if (unreadable) {
                Text("Arctern can't read that file as an image.", style = MaterialTheme.typography.bodySmall, color = colors.error)
            }
            Text(
                "The chosen icon is shown for every flight with this airline. It stays on this device and goes into your backups.",
                modifier = Modifier.padding(top = 4.dp),
                fontSize = 12.sp,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SheetAction(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, enabled: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val tint = if (enabled) colors.onSurface else colors.onSurface.copy(alpha = 0.38f)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(icon, contentDescription = null, tint = if (enabled) colors.primary else tint, modifier = Modifier.size(20.dp))
        Text(text, fontSize = 15.sp, color = tint)
    }
}
