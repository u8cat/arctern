package pl.u8cat.arctern.ui.screens

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pl.u8cat.arctern.ui.isAppInDarkTheme
import pl.u8cat.arctern.util.PassportDesigns
import pl.u8cat.arctern.util.PassportDesigns.forYear
import kotlin.math.sqrt

/**
 * A passport's look in the theme's mode: the colors and drawings of its design's light or dark look ([PassportDesigns]),
 * the all-time passport's or its year's.
 */
internal class PassportLook(val dark: Boolean, val art: PassportDesigns.Look, val symbols: Map<String, PassportDesigns.Symbol>) {
    private fun c(token: String) = Color(art.colors.getValue(token))
    val page = c("page")
    val pageEdge = c("pageEdge")
    val title = c("title")
    val bandText = c("bandText")
    val text = c("text")
    val label = c("label")
    val accent = c("accent")
    val highlight = c("highlight")
    val track = c("track")
    val bar = c("bar")
    val line = c("line")
    val land = c("land")
    val dot = c("dot")
    val mrzBackground = c("mrzBackground")
    val mrzText = c("mrzText")
    val photo = c("photo")
    val board = c("board")
    val boardText = c("boardText")
    val flap = c("flap")
    val flapText = c("flapText")
    val flapEdge = c("flapEdge")
    val cover = c("cover")
    val coverText = c("coverText")

    /** Parts of a whole, in order (makers, cabins). */
    val parts = art.parts.map { Color(it) }

    /** The calendar's shades, from no flight to the most. */
    val shades = art.shades.map { Color(it) }
}

/**
 * The designs read from the app's assets, each once: [PassportDesigns.CHOICE] and the design files it names, a year's
 * generic design made from its file as read.
 */
private object PassportArt {
    private var choice: PassportDesigns.Choice? = null

    /** Each design file as read, by id. */
    private val files = HashMap<String, PassportDesigns.Design>()
    private val designs = HashMap<Pair<String, Int?>, PassportDesigns.Design>()

    private fun read(context: Context, name: String) =
        context.assets.open("${PassportDesigns.DIR}/$name").bufferedReader().use { it.readText() }

    private fun choice(context: Context): PassportDesigns.Choice =
        choice ?: PassportDesigns.choice(read(context, PassportDesigns.CHOICE)).also { choice = it }

    private fun file(context: Context, id: String): PassportDesigns.Design =
        files.getOrPut(id) { PassportDesigns.parse(read(context, "$id.json")) }

    /** The design of [year]'s passport (null: the all-time one); the all-time design should a year's fail to read. */
    @Synchronized
    fun design(context: Context, year: Int?): PassportDesigns.Design {
        val c = choice(context)
        fun load(key: Pair<String, Int?>) = designs.getOrPut(key) {
            file(context, key.first).let { d -> key.second?.let { d.forYear(it, c.generic) } ?: d }
        }
        return runCatching { load(c.of(year)) }.getOrElse { load(c.of(null)) }
    }

    /** Every design named read, and its paths parsed ([pathOf]), ahead of their first drawing: call off the main thread. */
    fun preload(context: Context) {
        val ids = runCatching { synchronized(this) { choice(context) }.ids }.getOrNull() ?: return
        for (id in ids) {
            val d = runCatching { synchronized(this) { file(context, id) } }.getOrNull() ?: continue
            val shapes = listOf(d.light, d.dark).flatMap { it.cover + it.band + it.head + it.paper } + d.symbols.values.flatMap { it.shapes }
            for (s in shapes) if (s is PassportDesigns.PathShape) pathOf(s.d)
        }
    }
}

/** Reads the passports' designs ahead of their first drawing, so that the main thread needn't: call off it. */
internal fun preloadPassportDesigns(context: Context) = PassportArt.preload(context)

/** The look of [year]'s passport (null: the all-time one), [dark] or light (null: as the theme). */
@Composable
internal fun passportLook(year: Int? = null, dark: Boolean? = null): PassportLook {
    val context = LocalContext.current
    val inDark = dark ?: isAppInDarkTheme()
    return remember(year, inDark) {
        PassportArt.design(context, year).let { d -> PassportLook(inDark, if (inDark) d.dark else d.light, d.symbols) }
    }
}

/** Each path of the designs parsed once. */
private val PATHS = HashMap<String, Path>()

private fun pathOf(d: String): Path = synchronized(PATHS) { PATHS.getOrPut(d) { PathParser().parsePathString(d).toPath() } }

/** Each rect of the designs as a path, made once. */
private val RECTS = HashMap<List<Float>, Path>()

private fun rectOf(s: PassportDesigns.Rect): Path = synchronized(RECTS) {
    RECTS.getOrPut(listOf(s.x, s.y, s.w, s.h, s.radius)) { Path().apply { addRoundRect(RoundRect(s.x, s.y, s.x + s.w, s.y + s.h, CornerRadius(s.radius))) } }
}

/** A dashed stroke's outline ([dashed]): of a path (its `d`, or a rect's corners and radius), its stroke and dashes, at a scale drawn. */
private data class Dashed(val shape: Any, val width: Float, val dash: List<Float>, val cap: String, val scale: Float)

/**
 * Each dashed stroke's outline as made ([dashed]); null for one that has none (a hairline), drawn as its stroke. The
 * latest used kept, should a window resized again and again draw them at ever new scales.
 */
private val DASHED = object : LinkedHashMap<Dashed, Path?>(64, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Dashed, Path?>?): Boolean = size > 400
}

/**
 * [path]'s stroke by [ink], dashed, as the outline of its dashes in the path's units: dashed and stroked once, then filled
 * with the stroke's paint, a dashed stroke being slow to draw each frame (with a gradient above all). Skia measures dashes
 * along curves, and strokes them, more finely the larger they are drawn, so it is made as a stroke is dashed [scale]
 * pixels a unit (the larger of the two when scaled unevenly): made that large, then scaled back. Null for none.
 */
private fun dashed(path: Path, shape: Any, ink: PassportDesigns.Ink, dash: List<Float>, scale: Float): Path? {
    val key = Dashed(shape, ink.strokeWidth, dash, ink.cap, scale)
    synchronized(DASHED) { if (key in DASHED) return DASHED[key] }
    val made = if (ink.strokeWidth <= 0f || !(scale > 0f) || scale.isInfinite()) null else {
        val large = android.graphics.Path(path.asAndroidPath()).apply { transform(android.graphics.Matrix().apply { setScale(scale, scale) }) }
        val stroke = android.graphics.Paint().apply {
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = ink.strokeWidth * scale
            strokeCap = when (ink.cap) { "round" -> android.graphics.Paint.Cap.ROUND; "square" -> android.graphics.Paint.Cap.SQUARE; else -> android.graphics.Paint.Cap.BUTT }
            strokeJoin = android.graphics.Paint.Join.MITER
            strokeMiter = Stroke.DefaultMiter
            pathEffect = android.graphics.DashPathEffect(FloatArray(dash.size) { dash[it] * scale }, 0f)
        }
        val out = android.graphics.Path()
        if (!stroke.getFillPath(large, out)) null
        else out.apply { transform(android.graphics.Matrix().apply { setScale(1f / scale, 1f / scale) }) }.asComposePath()
    }
    synchronized(DASHED) { DASHED[key] = made }
    return made
}

private fun brush(p: PassportDesigns.Paint): Brush = when (p) {
    is PassportDesigns.Solid -> SolidColor(Color(p.argb))
    is PassportDesigns.Linear -> Brush.linearGradient(*p.stops.map { it.first to Color(it.second) }.toTypedArray(), start = Offset(p.x1, p.y1), end = Offset(p.x2, p.y2))
    is PassportDesigns.Radial -> Brush.radialGradient(*p.stops.map { it.first to Color(it.second) }.toTypedArray(), center = Offset(p.cx, p.cy), radius = p.r)
}

/**
 * [ink]'s fill, then its stroke, by [draw] (in the units of the transform in force), [alpha] times as opaque; nothing when
 * that leaves it see-through. A dashed stroke goes to [outline] when given (its dashes' outline, [dashed], filled).
 */
private fun DrawScope.paint(
    ink: PassportDesigns.Ink, alpha: Float, outline: ((List<Float>) -> Path?)? = null,
    draw: DrawScope.(Brush, Float, androidx.compose.ui.graphics.drawscope.DrawStyle) -> Unit,
) {
    val a = (ink.opacity * alpha).coerceIn(0f, 1f)
    if (a <= 0f) return
    ink.fill?.let { draw(brush(it), a, Fill) }
    ink.stroke?.let {
        val dash = ink.dash
        val filled = if (dash != null && outline != null) outline(dash) else null
        if (filled != null) {
            drawPath(filled, brush(it), alpha = a, style = Fill)
        } else {
            val cap = when (ink.cap) { "round" -> StrokeCap.Round; "square" -> StrokeCap.Square; else -> StrokeCap.Butt }
            draw(brush(it), a, Stroke(ink.strokeWidth, cap = cap, pathEffect = dash?.let { d -> PathEffect.dashPathEffect(d.toFloatArray()) }))
        }
    }
}

/**
 * [shapes] of a design's part, its units [sx] and [sy] pixels across and down: paths and rects under that scale, circles
 * and symbols keeping their proportions (sized by [sx]); [alpha] multiplies their opacity. The paper's rings go to [paper].
 */
internal fun DrawScope.drawArt(
    shapes: List<PassportDesigns.Shape>, symbols: Map<String, PassportDesigns.Symbol>, sx: Float, sy: Float = sx, alpha: Float = 1f,
) {
    // The pixels a unit of the part is drawn at (the larger way when scaled unevenly), as a stroke is dashed there.
    val drawn = maxOf(kotlin.math.abs(sx), kotlin.math.abs(sy))
    for (s in shapes) when (s) {
        is PassportDesigns.PathShape -> scale(sx, sy, pivot = Offset.Zero) {
            val path = pathOf(s.d)
            val outline = { dash: List<Float> -> dashed(path, s.d, s.ink, dash, drawn) }
            val m = s.move
            if (m == null) {
                paint(s.ink, alpha, outline) { b, a, style -> drawPath(path, b, alpha = a, style = style) }
            } else {
                // The year's place: designed round (atX, atY), moved to (toX, toY) and turned about it.
                translate(m.toX, m.toY) {
                    rotate(m.degrees, pivot = Offset.Zero) {
                        translate(-m.atX, -m.atY) { paint(s.ink, alpha, outline) { b, a, style -> drawPath(path, b, alpha = a, style = style) } }
                    }
                }
            }
        }
        is PassportDesigns.Rect -> scale(sx, sy, pivot = Offset.Zero) {
            val path = rectOf(s)
            paint(s.ink, alpha, { dash -> dashed(path, listOf(s.x, s.y, s.w, s.h, s.radius), s.ink, dash, drawn) }) { b, a, style ->
                drawPath(path, b, alpha = a, style = style)
            }
        }
        // Its center scaled both ways, its radius by sx; drawn in the part's units so a gradient's center is the circle's.
        is PassportDesigns.Circle -> translate(s.cx * sx, s.cy * sy) {
            scale(sx, sx, pivot = Offset.Zero) {
                translate(-s.cx, -s.cy) { paint(s.ink, alpha) { b, a, style -> drawCircle(b, s.r, Offset(s.cx, s.cy), a, style) } }
            }
        }
        is PassportDesigns.Use -> symbols[s.symbol]?.let { sym ->
            val width = s.width * sx
            val k = width / sym.width
            translate(s.x * sx, s.y * sy) {
                scale(if (s.flip) -1f else 1f, 1f, pivot = Offset(width / 2, 0f)) { drawArt(sym.shapes, symbols, k, k, alpha * s.opacity) }
            }
        }
        is PassportDesigns.Rings -> {}
    }
}

/**
 * A page's paper: the look's `paper` part, its 358 × 700 units laid from the page's top at its width, the rings going on
 * as far as the page does (a long page shows more of them, never stretched ones); a repeating paper's block again every
 * 700 units down to the page's foot.
 */
internal fun DrawScope.paper(look: PassportLook) {
    val unit = size.width / DESIGN_WIDTH
    for (s in look.art.paper) if (s is PassportDesigns.Rings) rings(s, unit)
    val block = DESIGN_HEIGHT * unit
    val blocks = if (look.art.paperRepeats) kotlin.math.ceil(size.height / block).toInt().coerceAtLeast(1) else 1
    for (i in 0 until blocks) translate(0f, i * block) { drawArt(look.art.paper, look.symbols, unit) }
}

private const val DESIGN_WIDTH = 358f
private const val DESIGN_HEIGHT = 700f

/**
 * [r]'s rings as CSS's `repeating-radial-gradient(ellipse at …)` draws them on the design's 358 × 700 page: each an
 * ellipse in the proportions of that page's farthest sides from the center (`farthest-corner`), [r]'s step apart; here
 * scaled by [unit] and going on outwards to this page's farthest corner.
 */
private fun DrawScope.rings(r: PassportDesigns.Rings, unit: Float) {
    val tall = maxOf(r.cy, DESIGN_HEIGHT - r.cy) / maxOf(r.cx, DESIGN_WIDTH - r.cx)
    val center = Offset(r.cx * unit, r.cy * unit)
    val farX = maxOf(center.x, size.width - center.x)
    val farY = maxOf(center.y, size.height - center.y) / tall
    val reach = sqrt(farX * farX + farY * farY)
    val line = Stroke(r.strokeWidth * unit)
    val color = Color(r.stroke)
    // Stretched as a whole, as CSS draws it: a line a little thicker where its ellipse runs across.
    scale(1f, tall, pivot = center) {
        var radius = line.width / 2
        while (radius < reach) {
            drawCircle(color, radius = radius, center = center, style = line)
            radius += r.step * unit
        }
    }
}

/**
 * The passport's cover in its design, [dark] or light (null: as the theme): its drawing and its lines of type, the
 * year's on a year's passport. 200 : 284, like a passport.
 */
@Composable
internal fun PassportCover(modifier: Modifier = Modifier, year: Int? = null, dark: Boolean? = null) {
    val look = passportLook(year, dark)
    val measurer = rememberTextMeasurer()
    Canvas(
        modifier.aspectRatio(200f / 284f).clip(RoundedCornerShape(topStart = 6.dp, bottomStart = 6.dp, topEnd = 12.dp, bottomEnd = 12.dp))
            .background(look.cover).semantics { contentDescription = if (year == null) "The all-time passport's cover" else "The $year passport's cover" },
    ) {
        val k = size.width / 200f
        drawArt(look.art.cover, look.symbols, k)
        for (t in look.art.coverTexts) {
            if (year == null && "{year}" in t.text) continue
            val style = TextStyle(
                color = t.color?.let { Color(it) } ?: look.coverText,
                fontSize = (t.size * k).toSp(), letterSpacing = (t.spacing * k).toSp(), fontWeight = FontWeight(t.weight),
                fontFamily = when (t.font) { "sans" -> FontFamily.SansSerif; "mono" -> FontFamily.Monospace; else -> FontFamily.Serif },
            )
            val layout = measurer.measure(t.text.replace("{year}", year.toString()), style)
            val width = layout.size.width.toFloat()
            val x = t.x * k - when (t.align) { "start" -> 0f; "end" -> width; else -> width / 2 }
            drawText(layout, topLeft = Offset(x, t.y * k - layout.firstBaseline))
        }
    }
}

/** The top of a passport page: its design's head, [title] and [subtitle]. */
@Composable
internal fun PassportPageHead(title: String, subtitle: String, look: PassportLook) {
    Box(Modifier.fillMaxWidth().height(56.dp)) {
        Canvas(Modifier.fillMaxSize().clipToBounds()) { drawArt(look.art.head, look.symbols, size.width / DESIGN_WIDTH, size.height / 56f) }
        Column(Modifier.align(Alignment.CenterStart).padding(horizontal = 14.dp), verticalArrangement = Arrangement.Center) {
            Text(title.uppercase(), color = look.title, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
            Text(subtitle, color = look.label, fontSize = 12.sp)
        }
    }
}
