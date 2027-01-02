package pl.u8cat.arctern.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Accessible
import androidx.compose.material.icons.filled.Checkroom
import androidx.compose.material.icons.filled.Crib
import androidx.compose.material.icons.filled.Curtains
import androidx.compose.material.icons.filled.EventSeat
import androidx.compose.material.icons.filled.Fastfood
import androidx.compose.material.icons.filled.HorizontalRule
import androidx.compose.material.icons.filled.LocalBar
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.Shower
import androidx.compose.material.icons.filled.Stairs
import androidx.compose.material.icons.filled.TableRestaurant
import androidx.compose.material.icons.filled.Wc
import androidx.compose.material.icons.filled.Weekend
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas as BitmapCanvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PaintingStyle
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.toPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pl.u8cat.arctern.data.SeatMap
import pl.u8cat.arctern.ui.isAppInDarkTheme
import pl.u8cat.arctern.util.SeatMaps
import pl.u8cat.arctern.util.SeatPlan
import kotlin.math.max
import kotlin.math.min

/** A cabin's seat colours: [fill], [edge] and the letter's [ink]. */
@Immutable
internal class SeatPaint(val fill: Color, val edge: Color, val ink: Color)

/** The seat map's colours, by day or by night. */
@Immutable
internal class SeatPalette(
    val background: Color,
    val body: Color,
    val outline: Color,
    val wing: Color,
    val flap: Color,
    val window: Color,
    val cockpit: Color,
    val label: Color,
    val cabins: Map<Char, SeatPaint>,
    /** A cabin's colour in the small drawing, and on its run of rows. */
    val cabinInk: Map<Char, Color>,
    val mine: SeatPaint,
    val glow: Color,
    val exit: Color,
    val onExit: Color,
    val lavatory: SeatPaint,
    val galley: Color,
    val onGalley: Color,
    val closet: Color,
    val onCloset: Color,
    val bar: Color,
    val onBar: Color,
    val snackBar: Color,
    val onSnackBar: Color,
    /** A box with no pictogram ([SeatMap.Kind.OTHER]). */
    val other: Color,
    /** A partition's line, and a curtain's (dashed). */
    val partition: Color,
    /** A jump seat, and its edge. */
    val jumpSeat: Color,
    val onJumpSeat: Color,
    /** A seat's side table. */
    val table: Color,
    val onTable: Color,
    /** An ottoman (a padded footrest), and its seam. */
    val ottoman: Color,
    val onOttoman: Color,
    val bassinet: Color,
    val select: Color,
    val selectFill: Color,
    val place: Color,
    val blocked: Color,
    val shade: Color,
)

private val LightSeats = SeatPalette(
    background = Color(0xFFE8EEF5), body = Color(0xFFFFFFFF), outline = Color(0xFF94A3B8), wing = Color(0xFFCBD5E1),
    flap = Color(0xFFB4C0CF), window = Color(0xFF93C5FD), cockpit = Color(0xFF334155), label = Color(0xFF334155),
    cabins = mapOf(
        'F' to SeatPaint(Color(0xFFDDD6FE), Color(0xFF6D28D9), Color(0xFF3B0764)),
        'C' to SeatPaint(Color(0xFFC7D2FE), Color(0xFF4338CA), Color(0xFF312E81)),
        'W' to SeatPaint(Color(0xFFA5F3FC), Color(0xFF0E7490), Color(0xFF164E63)),
        'Y' to SeatPaint(Color(0xFFF1F5F9), Color(0xFF64748B), Color(0xFF334155)),
    ),
    cabinInk = mapOf('F' to Color(0xFF6D28D9), 'C' to Color(0xFF4338CA), 'W' to Color(0xFF0E7490), 'Y' to Color(0xFF64748B)),
    mine = SeatPaint(Color(0xFF2563EB), Color(0xFF1E3A8A), Color.White), glow = Color(0x4D2563EB),
    exit = Color(0xFFB45309), onExit = Color.White,
    lavatory = SeatPaint(Color(0xFFBFDBFE), Color(0xFF1E40AF), Color(0xFF1E3A8A)),
    galley = Color(0xFF475569), onGalley = Color(0xFFF8FAFC),
    closet = Color(0xFF94A3B8), onCloset = Color(0xFF1E293B),
    bar = Color(0xFFBE185D), onBar = Color(0xFFFDF2F8),
    snackBar = Color(0xFF4D7C0F), onSnackBar = Color(0xFFF7FEE7),
    other = Color(0xFF6B6560),
    partition = Color(0xFF475569),
    jumpSeat = Color(0xFFE2E8F0), onJumpSeat = Color(0xFF64748B),
    table = Color(0xFFE2C196), onTable = Color(0xFF7C4A1E),
    ottoman = Color(0xFFD6D3D1), onOttoman = Color(0xFF78716C),
    bassinet = Color(0xFF0F766E),
    select = Color(0xFF2563EB), selectFill = Color(0x1A2563EB), place = Color(0xFFD97706),
    blocked = Color(0xFF94A3B8), shade = Color(0x2E0F172A),
)

private val DarkSeats = SeatPalette(
    background = Color(0xFF111A28), body = Color(0xFF1E293B), outline = Color(0xFF64748B), wing = Color(0xFF2C3D55),
    flap = Color(0xFF233248), window = Color(0xFF3B82F6), cockpit = Color(0xFF94A3B8), label = Color(0xFFCBD5E1),
    cabins = mapOf(
        'F' to SeatPaint(Color(0xFF4C1D95), Color(0xFFA78BFA), Color(0xFFEDE9FE)),
        'C' to SeatPaint(Color(0xFF312E81), Color(0xFF818CF8), Color(0xFFE0E7FF)),
        'W' to SeatPaint(Color(0xFF164E63), Color(0xFF22D3EE), Color(0xFFCFFAFE)),
        'Y' to SeatPaint(Color(0xFF334155), Color(0xFF94A3B8), Color(0xFFE2E8F0)),
    ),
    cabinInk = mapOf('F' to Color(0xFFA78BFA), 'C' to Color(0xFF818CF8), 'W' to Color(0xFF22D3EE), 'Y' to Color(0xFF94A3B8)),
    mine = SeatPaint(Color(0xFF3B82F6), Color(0xFFBFDBFE), Color.White), glow = Color(0x663B82F6),
    exit = Color(0xFFD97706), onExit = Color(0xFF0B1220),
    lavatory = SeatPaint(Color(0xFF1E3A8A), Color(0xFF93C5FD), Color(0xFFDBEAFE)),
    galley = Color(0xFF64748B), onGalley = Color(0xFFF8FAFC),
    closet = Color(0xFF475569), onCloset = Color(0xFFE2E8F0),
    bar = Color(0xFF9D174D), onBar = Color(0xFFFCE7F3),
    snackBar = Color(0xFF3F6212), onSnackBar = Color(0xFFECFCCB),
    other = Color(0xFF6B6560),
    partition = Color(0xFFA8B4C4),
    jumpSeat = Color(0xFF475569), onJumpSeat = Color(0xFFA8B4C4),
    table = Color(0xFF6B4A2B), onTable = Color(0xFFF3DDC0),
    ottoman = Color(0xFF57534E), onOttoman = Color(0xFFA8A29E),
    bassinet = Color(0xFF5EEAD4),
    select = Color(0xFF60A5FA), selectFill = Color(0x2660A5FA), place = Color(0xFFF59E0B),
    blocked = Color(0xFF475569), shade = Color(0x40000000),
)

/** The seat map's colours for the app's theme now. */
@Composable
internal fun seatPalette(): SeatPalette = if (isAppInDarkTheme()) DarkSeats else LightSeats

/** The pictogram of what stands in a place; none for [SeatMap.Kind.OTHER], a plain box. */
internal fun kindIcon(kind: SeatMap.Kind): ImageVector? = when (kind) {
    SeatMap.Kind.LAVATORY -> Icons.Filled.Wc
    SeatMap.Kind.ACCESSIBLE -> Icons.AutoMirrored.Filled.Accessible
    SeatMap.Kind.SHOWER -> Icons.Filled.Shower
    SeatMap.Kind.GALLEY -> Icons.Filled.Restaurant
    SeatMap.Kind.CLOSET -> Icons.Filled.Checkroom
    SeatMap.Kind.BAR -> Icons.Filled.LocalBar
    SeatMap.Kind.SNACK_BAR -> Icons.Filled.Fastfood
    SeatMap.Kind.STAIRS -> Icons.Filled.Stairs
    SeatMap.Kind.OTHER -> null
    SeatMap.Kind.PARTITION -> Icons.Filled.HorizontalRule
    SeatMap.Kind.CURTAIN -> Icons.Filled.Curtains
    SeatMap.Kind.JUMP_SEAT -> Icons.Filled.EventSeat
    SeatMap.Kind.TABLE -> Icons.Filled.TableRestaurant
    SeatMap.Kind.OTTOMAN -> Icons.Filled.Weekend
    SeatMap.Kind.BASSINET -> Icons.Filled.Crib
}

/** A kind's box colour and its pictogram's ([SeatMap.Kind.BASSINET] has no box). */
internal fun kindColors(kind: SeatMap.Kind, p: SeatPalette): Pair<Color, Color> = when (kind) {
    SeatMap.Kind.LAVATORY, SeatMap.Kind.ACCESSIBLE, SeatMap.Kind.SHOWER -> p.lavatory.fill to p.lavatory.ink
    SeatMap.Kind.GALLEY -> p.galley to p.onGalley
    SeatMap.Kind.CLOSET -> p.closet to p.onCloset
    SeatMap.Kind.BAR -> p.bar to p.onBar
    SeatMap.Kind.SNACK_BAR -> p.snackBar to p.onSnackBar
    SeatMap.Kind.STAIRS -> p.body to p.label
    SeatMap.Kind.OTHER -> p.other to p.other
    SeatMap.Kind.PARTITION, SeatMap.Kind.CURTAIN -> Color.Transparent to p.partition
    SeatMap.Kind.JUMP_SEAT -> p.jumpSeat to p.onJumpSeat
    SeatMap.Kind.TABLE -> p.table to p.onTable
    SeatMap.Kind.OTTOMAN -> p.ottoman to p.onOttoman
    SeatMap.Kind.BASSINET -> Color.Transparent to p.bassinet
}

/** The pictograms as paths on their 24-unit grid, drawn sharp at any scale (and on a bitmap). */
private val glyphs: Map<SeatMap.Kind, List<Path>> by lazy {
    SeatMap.Kind.entries.associateWith { kind ->
        val out = mutableListOf<Path>()
        fun walk(g: VectorGroup) {
            for (n in g) when (n) {
                is VectorPath -> out += n.pathData.toPath().apply { fillType = n.pathFillType }
                is VectorGroup -> walk(n)
            }
        }
        kindIcon(kind)?.let { walk(it.root) }
        out
    }
}

private fun DrawScope.glyph(kind: SeatMap.Kind, cx: Float, cy: Float, size: Float, color: Color) {
    withTransform({
        translate(cx - size / 2f, cy - size / 2f)
        scale(size / 24f, size / 24f, pivot = Offset.Zero)
    }) {
        glyphs.getValue(kind).forEach { drawPath(it, color) }
    }
}

/** What the drawing shows beyond the map: the user's seats, and the editor's picks. */
internal class SeatPlanMarks(
    val mine: Set<String> = emptySet(),
    /** A seat picked to read about it. */
    val seat: String? = null,
    /** The seats picked in the editor. */
    val picked: Set<String> = emptySet(),
    /** The facility picked in the editor (by index in the deck's). */
    val facility: Int? = null,
    /** Cells picked in the editor for something new: a box, a line, or the first cell of two taps. */
    val cells: SeatMap.Cells? = null,
    /** The deck's grid, for the editor: each metre, and with [fine] each 10 cm. */
    val grid: Boolean = false,
    val fine: Boolean = false,
    /** The door picked in the editor. */
    val door: SeatMap.Door? = null,
)

/** Text in the drawing at a fixed size (dp, not following the font scale: it has to fit the seats). */
private fun TextMeasurer.fixed(text: String, size: Float, color: Color, bold: Boolean = false): TextLayoutResult =
    measure(text, TextStyle(color = color, fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium), density = Density(1f))

private fun path(points: List<SeatPlan.Point>) = Path().apply {
    points.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) }
    close()
}

private fun roundRect(x: Float, y: Float, w: Float, h: Float, top: Float, bottom: Float) = Path().apply {
    addRoundRect(
        RoundRect(
            x, y, x + w, y + h, topLeftCornerRadius = CornerRadius(top), topRightCornerRadius = CornerRadius(top),
            bottomRightCornerRadius = CornerRadius(bottom), bottomLeftCornerRadius = CornerRadius(bottom),
        )
    )
}

/**
 * A seat's cushion ([roundRect]) with its top left at 0, 0, and its shading cut to it: the back's shadow and the sides'
 * strips ([back], [left], [right]), the parts of them inside the cushion.
 */
private class Cushion(val shape: Path, val back: Path, val left: Path, val right: Path)

/**
 * Seats' cushions ([Cushion]) by their size ([Float.toRawBits] of the width, then the height): each size cut once (a map's
 * seats come in few), so that no seat is drawn clipped to its cushion each time.
 */
private val cushions = object : LinkedHashMap<Long, Cushion?>(64, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Cushion?>?): Boolean = size > 512
}

/** The cushion of a seat [w] × [h] ([Cushion]); null for one that can't be cut so (none that large, or a cut failing). */
private fun cushionOf(w: Float, h: Float): Cushion? {
    if (!(w > 0f && h > 0f) || w.isInfinite() || h.isInfinite()) return null
    val key = (w.toRawBits().toLong() shl 32) or (h.toRawBits().toLong() and 0xFFFFFFFFL)
    synchronized(cushions) { if (key in cushions) return cushions[key] }
    val shape = roundRect(0f, 0f, w, h, min(w * 0.39f, 12f), min(w * 0.22f, 7f))
    // [x], [y], [cw] × [ch] as a rect is drawn, where it is inside the cushion.
    fun cut(x: Float, y: Float, cw: Float, ch: Float): Path? {
        val rect = Path().apply { addRect(Rect(x, y, x + cw, y + ch)) }
        return Path().takeIf { it.op(rect, shape, PathOperation.Intersect) }
    }
    val back = cut(0f, h - h * 0.25f, w, h * 0.25f)
    val left = cut(0f, 0f, 2f, h)
    val right = cut(w - 2f, 0f, 2f, h)
    val made = if (back != null && left != null && right != null) Cushion(shape, back, left, right) else null
    synchronized(cushions) { cushions[key] = made }
    return made
}

/** An "EXIT" sign with its left edge at [x], top at [y]. */
private fun DrawScope.exitSign(x: Float, y: Float, p: SeatPalette, text: TextMeasurer) {
    val t = text.fixed("EXIT", 9f, p.onExit, bold = true)
    drawRoundRect(p.exit, Offset(x, y), Size(t.size.width + 10f, 16f), CornerRadius(4f))
    drawText(t, topLeft = Offset(x + 5f, y + (16f - t.size.height) / 2f))
}

/** How wide an [exitSign] is. */
private fun exitSignWidth(p: SeatPalette, text: TextMeasurer): Float = text.fixed("EXIT", 9f, p.onExit, bold = true).size.width + 10f

/**
 * A small "EXIT" sign for a door beside a seat, centred on [cy]: its right edge at [right], or its left edge at [left].
 */
private fun DrawScope.smallExitSign(cy: Float, p: SeatPalette, text: TextMeasurer, left: Float? = null, right: Float? = null) {
    val t = text.fixed("EXIT", 7f, p.onExit, bold = true)
    val w = t.size.width + 6f
    val x = left ?: ((right ?: 0f) - w)
    drawRoundRect(p.exit, Offset(x, cy - 6f), Size(w, 12f), CornerRadius(3f))
    drawText(t, topLeft = Offset(x + 3f, cy - t.size.height / 2f))
}

/** [rects] as one outline. */
private fun union(rects: List<SeatPlan.Box>): Path =
    rects.map { r -> Path().apply { addRect(Rect(r.x, r.y, r.right, r.bottom)) } }.reduce { a, b -> Path.combine(PathOperation.Union, a, b) }

/** [path] filled, or stroked [stroke] wide, its corners rounded [radius]. */
private fun DrawScope.rounded(path: Path, color: Color, radius: Float, stroke: Float? = null) = drawIntoCanvas { c ->
    c.drawPath(path, Paint().apply {
        this.color = color
        pathEffect = PathEffect.cornerPathEffect(radius)
        if (stroke != null) {
            style = PaintingStyle.Stroke
            strokeWidth = stroke
        }
    })
}

/**
 * A facility: its shape in its kind's colour (none for a bassinet) with its pictogram; a side table a plain board, its
 * end under the seat it belongs to hidden by that seat, drawn after it. Where the walls come in and cut it, its edge (if
 * it has one) runs along the cut too: [along], the lines half a dp inside where they cut, down each wall.
 */
private fun DrawScope.shape(it: SeatPlan.Shape, p: SeatPalette, along: List<List<SeatPlan.Point>>? = null) {
    val (fill, ink) = kindColors(it.kind, p)
    // Its edge along the walls where they cut [area], so that it ends at them rather than running under them: the lines'
    // points beside it (a point every 4 down them) and the next ones.
    fun alongWalls(area: Path, color: Color) {
        if (along == null) return
        val r = area.getBounds()
        clipPath(area) {
            for (side in along) {
                val near = side.filter { pt -> pt.y >= r.top - 4f && pt.y <= r.bottom + 4f }
                if (near.size > 1) drawPath(Path().apply { near.forEachIndexed { i, pt -> if (i == 0) moveTo(pt.x, pt.y) else lineTo(pt.x, pt.y) } }, color, style = Stroke(1f))
            }
        }
    }
    fun box(x: Float, y: Float, w: Float, h: Float, radius: Float) = Path().apply { addRoundRect(RoundRect(x, y, x + w, y + h, CornerRadius(radius))) }
    val i = it.icon
    val cx = i.x + i.w / 2f
    val cy = i.y + i.h / 2f
    if (it.kind == SeatMap.Kind.BASSINET) {
        glyph(it.kind, cx, cy, min(14f, i.h - 3f), ink)
        return
    }
    if (it.kind.thin) {
        // Along its cells' edges: a partition a thin wall, a curtain dashed finely enough to show across a narrow aisle.
        val dash = PathEffect.dashPathEffect(floatArrayOf(3f, 2f))
        for (r in it.rects) {
            val across = r.h == 0f
            if (it.kind == SeatMap.Kind.PARTITION) {
                if (across) drawRoundRect(ink, Offset(r.x + 1f, r.y - 1.5f), Size(r.w - 2f, 3f), CornerRadius(1.5f))
                else drawRoundRect(ink, Offset(r.x - 1.5f, r.y + 1f), Size(3f, r.h - 2f), CornerRadius(1.5f))
            } else {
                if (across) drawLine(ink, Offset(r.x + 1f, r.y), Offset(r.right - 1f, r.y), strokeWidth = 2f, pathEffect = dash)
                else drawLine(ink, Offset(r.x, r.y + 1f), Offset(r.x, r.bottom - 1f), strokeWidth = 2f, pathEffect = dash)
            }
        }
        return
    }
    if (it.kind == SeatMap.Kind.JUMP_SEAT) {
        // A small fold-down seat in the middle of each of its boxes.
        for (r in it.rects) {
            val w = min(r.w * 0.6f, 14f)
            val h = min(r.h * 0.7f, 12f)
            val seat = roundRect(r.x + (r.w - w) / 2f, r.y + (r.h - h) / 2f, w, h, 3f, 2f)
            drawPath(seat, fill)
            clipPath(seat) { drawRect(p.shade, Offset(r.x, r.y + (r.h + h) / 2f - h * 0.3f), Size(r.w, h * 0.3f)) }
            drawPath(seat, ink, style = Stroke(1f))
        }
        return
    }
    val b = it.rects.first()
    if (it.kind == SeatMap.Kind.OTTOMAN) {
        // A padded cushion: a soft box with a seam just inside its edge, its boxes as one where there are several.
        val all = if (it.rects.size > 1) union(it.rects) else null
        if (all != null) {
            rounded(all, fill, 4f)
            rounded(all, ink.copy(alpha = 0.6f), 4f, stroke = 1f)
            alongWalls(all, ink.copy(alpha = 0.6f))
        } else {
            drawRoundRect(fill, Offset(b.x, b.y), Size(b.w, b.h), CornerRadius(4f))
            drawRoundRect(ink.copy(alpha = 0.6f), Offset(b.x + 0.5f, b.y + 0.5f), Size(b.w - 1f, b.h - 1f), CornerRadius(4f), style = Stroke(1f))
            alongWalls(box(b.x, b.y, b.w, b.h, 4f), ink.copy(alpha = 0.6f))
            val inset = min(2.5f, min(b.w, b.h) / 4f)
            if (b.w > 2 * inset + 2f && b.h > 2 * inset + 2f) {
                drawRoundRect(
                    ink.copy(alpha = 0.45f), Offset(b.x + inset, b.y + inset), Size(b.w - 2 * inset, b.h - 2 * inset), CornerRadius(2.5f),
                    style = Stroke(0.75f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(1.5f, 1.5f))),
                )
            }
        }
        return
    }
    if (it.kind == SeatMap.Kind.TABLE) {
        // A plain board: one box, or the outline of its boxes together (an L-shaped console).
        if (it.rects.size > 1) {
            val board = union(it.rects)
            rounded(board, fill, 3f)
            rounded(board, ink.copy(alpha = 0.35f), 3f, stroke = 1f)
            alongWalls(board, ink.copy(alpha = 0.35f))
        } else {
            drawRoundRect(fill, Offset(b.x, b.y + 1f), Size(b.w, b.h - 2f), CornerRadius(3f))
            drawRoundRect(ink.copy(alpha = 0.35f), Offset(b.x + 0.5f, b.y + 1.5f), Size(b.w - 1f, b.h - 3f), CornerRadius(3f), style = Stroke(1f))
            alongWalls(box(b.x, b.y + 1f, b.w, b.h - 2f, 3f), ink.copy(alpha = 0.35f))
        }
        return
    }
    // One box, or the outline of the boxes together.
    val outline = if (it.rects.size > 1) union(it.rects) else null
    if (outline == null) drawRoundRect(fill, Offset(b.x, b.y), Size(b.w, b.h), CornerRadius(5f)) else rounded(outline, fill, 5f)
    fun edge(color: Color) {
        if (outline == null) drawRoundRect(color, Offset(b.x + 0.5f, b.y + 0.5f), Size(b.w - 1f, b.h - 1f), CornerRadius(5f), style = Stroke(1f))
        else rounded(outline, color, 5f, stroke = 1f)
        alongWalls(outline ?: box(b.x, b.y, b.w, b.h, 5f), color)
    }
    when (it.kind) {
        SeatMap.Kind.LAVATORY, SeatMap.Kind.ACCESSIBLE, SeatMap.Kind.SHOWER -> edge(p.lavatory.edge)
        SeatMap.Kind.STAIRS -> {
            // Steps across the shape under its outline.
            val all = it.bounds
            fun steps() {
                var sy = all.y + 4f
                while (sy < all.bottom - 2f) {
                    drawLine(p.outline.copy(alpha = 0.5f), Offset(all.x + 3f, sy), Offset(all.right - 3f, sy), strokeWidth = 1f)
                    sy += 4f
                }
            }
            if (outline == null) steps() else clipPath(outline) { steps() }
            edge(p.outline)
        }
        else -> Unit
    }
    val size = it.iconSize
    if (size > 0f && kindIcon(it.kind) != null) {
        if (it.kind == SeatMap.Kind.STAIRS) drawCircle(p.body, size * 0.62f, Offset(cx, cy))
        glyph(it.kind, cx, cy, size, ink)
    }
}

/**
 * Draws [plan] in dp (scale the canvas by the density first): wings and tailplane under the fuselage, its windows and
 * (on the cockpit's deck) the cockpit's, each cabin's run of rows at the right edge, the seats with row numbers, what stands in the places with
 * their exit doors, and what [marks] adds.
 */
internal fun DrawScope.drawSeatPlan(plan: SeatPlan, p: SeatPalette, text: TextMeasurer, marks: SeatPlanMarks = SeatPlanMarks()) {
    val w = plan.width
    plan.wings.forEachIndexed { i, pts -> drawPath(path(pts), if (i < 2) p.wing else p.flap) }
    plan.tailplane.forEach { drawPath(path(it), p.wing) }
    val b = plan.body
    val back = if (plan.roundBack) CornerRadius(plan.fw / 2f, plan.tail) else CornerRadius(plan.fw * 0.22f, plan.tail)
    // Where the cabin narrows into the tail, its outline as laid out; else a box with a round nose and back.
    val bodyPath = plan.outline?.let { path(it) } ?: Path().apply {
        addRoundRect(
            RoundRect(
                b.x, b.y, b.right, b.bottom,
                topLeftCornerRadius = CornerRadius(plan.fw / 2f, plan.nose), topRightCornerRadius = CornerRadius(plan.fw / 2f, plan.nose),
                bottomRightCornerRadius = back, bottomLeftCornerRadius = back,
            )
        )
    }
    drawPath(bodyPath, p.body)
    drawPath(bodyPath, p.outline, style = Stroke(3f))
    // The windows down both walls (coming in with them where the cabin narrows), and the cockpit's on its deck.
    val dashes = PathEffect.dashPathEffect(floatArrayOf(6f, 11f))
    for (left in listOf(true, false)) {
        fun x(y: Float) = if (left) plan.fx + 8.5f + plan.inset(y) else plan.fx + plan.fw - 8.5f - plan.inset(y)
        val wall = Path().apply {
            var y = plan.windowTop
            moveTo(x(y), y)
            while (y < plan.cabinEnd) {
                y = if (plan.narrows) min(y + 4f, plan.cabinEnd) else plan.cabinEnd
                lineTo(x(y), y)
            }
        }
        drawPath(wall, p.window, style = Stroke(3f, pathEffect = dashes))
    }
    if (plan.cockpit) {
        val mid = plan.fx + plan.fw / 2f
        val cy = plan.cockpitY
        drawRoundRect(p.cockpit, Offset(mid - 7f, cy), Size(14f, 9f), CornerRadius(2.5f))
        rotate(-14f, Offset(mid - 17f, cy + 8.5f)) { drawRoundRect(p.cockpit, Offset(mid - 25f, cy + 4f), Size(16f, 9f), CornerRadius(3f)) }
        rotate(14f, Offset(mid + 17f, cy + 8.5f)) { drawRoundRect(p.cockpit, Offset(mid + 9f, cy + 4f), Size(16f, 9f), CornerRadius(3f)) }
    }
    // Each cabin's seats: a bar at the right edge, named when there is room, the name clear of the exit signs in the right
    // wall (as near the run's middle as it fits; left out where it can't).
    val signs = plan.doors.filter { it.right }.map { (it.y + it.h / 2f - 8f) to (it.y + it.h / 2f + 8f) }
    for (run in plan.runs) {
        val ink = p.cabinInk[run.cabin] ?: p.label
        drawRoundRect(ink, Offset(w - 10f, run.top), Size(3f, run.bottom - run.top), CornerRadius(1.5f))
        if (run.bottom - run.top > 60f) {
            val t = text.fixed(SeatMap.CABIN_NAMES[run.cabin].orEmpty(), 11f, ink)
            val half = t.size.width / 2f + 3f
            // The signs reach the name only where the frame leaves them too little room beside the fuselage.
            val near = if (plan.fx + plan.fw + 6f + 34f > w - 20f - t.size.height / 2f) signs else emptyList()
            fun clear(y: Float) = y - half >= run.top && y + half <= run.bottom && near.none { (a, b) -> y - half < b && y + half > a }
            val middle = (run.top + run.bottom) / 2f
            val at = (listOf(middle) + near.flatMap { (a, b) -> listOf(a - half, b + half) }).filter(::clear).minByOrNull { kotlin.math.abs(it - middle) }
            if (at != null) {
                val c = Offset(w - 20f, at)
                rotate(90f, c) { drawText(t, topLeft = Offset(c.x - t.size.width / 2f, c.y - t.size.height / 2f)) }
            }
        }
    }
    // For the editor: a line each metre from the deck's front and left wall, and zoomed in each 10 cm.
    if (marks.grid) {
        val faint = p.outline.copy(alpha = 0.16f)
        val strong = p.outline.copy(alpha = 0.4f)
        val c = SeatMap.CELL
        for (i in 0..plan.cells.width step 10) {
            if (i % 100 == 0 || marks.fine) drawLine(if (i % 100 == 0) strong else faint, Offset(plan.x(i), plan.y(0)), Offset(plan.x(i), plan.y(plan.cells.length)), strokeWidth = if (i % 100 == 0) 0.7f else 0.4f)
        }
        for (j in 0..plan.cells.length step 10) {
            if (j % 100 == 0 || marks.fine) drawLine(if (j % 100 == 0) strong else faint, Offset(plan.x(0), plan.y(j)), Offset(plan.x(plan.cells.width), plan.y(j)), strokeWidth = if (j % 100 == 0) 0.7f else 0.4f)
        }
        drawRect(strong, Offset(plan.x(0), plan.y(0)), Size(plan.cells.width * c, plan.cells.length * c), style = Stroke(1f))
    }
    // What stands in the cabin; where it narrows, cut along the walls (at their line's inner edge), its edge along them.
    val walls = if (!plan.narrows) null else {
        val mid = plan.fx + plan.fw / 2f
        fun line(inside: Float): List<SeatPlan.Point> {
            val edge = mutableListOf<SeatPlan.Point>()
            var y = 0f
            while (y < plan.height) {
                edge += SeatPlan.Point(min(plan.fx + plan.inset(y) + inside, mid), y)
                y += 4f
            }
            edge += SeatPlan.Point(min(plan.fx + plan.inset(plan.height) + inside, mid), plan.height)
            return edge
        }
        val edge = line(1.5f)
        // An edge 1 wide just inside the cut: its middle half a dp further in.
        val along = line(2f)
        val right = { pt: SeatPlan.Point -> SeatPlan.Point(2 * plan.fx + plan.fw - pt.x, pt.y) }
        path(edge + edge.reversed().map(right)) to listOf(along, along.map(right))
    }
    if (walls == null) plan.shapes.forEach { shape(it, p) } else clipPath(walls.first) { plan.shapes.forEach { shape(it, p, walls.second) } }
    // The glow round the user's seats and the ring round a picked seat stay in the cabin: cut where they would reach the
    // walls' line (at its inner edge, as what stands in the cabin).
    fun inCabin(block: DrawScope.() -> Unit) =
        if (walls != null) clipPath(walls.first, block = block) else clipRect(plan.fx + 1.5f, 0f, plan.fx + plan.fw - 1.5f, plan.height, block = block)
    // The seats, each a cushion with its back's shadow; each column's first seat lettered, and the user's seats. A seat's
    // width and length are its cushion's (its solid part), in its cells; a turned seat (toward an aisle, or round to face
    // backward) is that whole cushion turned about its middle by its angle; its letter stays upright.
    for (s in plan.seats) {
        val id = s.id
        val turned = s.turn % 360f != 0f
        val box = s.box
        val top = min(box.w * 0.39f, 12f)
        val bottom = min(box.w * 0.22f, 7f)
        // Its cushion with its shading cut to it, at its size ([cushionOf]); else drawn clipped to it here.
        val cut = cushionOf(box.w, box.h)
        val shape = if (cut == null) roundRect(box.x, box.y, box.w, box.h, top, bottom) else null
        val center = Offset(box.x + box.w / 2f, box.y + box.h / 2f)
        fun turned(block: DrawScope.() -> Unit) = if (!turned) block() else withTransform({ rotate(s.turn, center) }, block)
        val own = id in marks.mine
        val blocked = s.seat.blocked
        val paint = if (own) p.mine else p.cabins[s.cabin] ?: p.cabins.getValue('Y')
        val letter = s.labelled || own
        val picked = marks.seat == id || id in marks.picked
        fun around() = roundRect(box.x - 3f, box.y - 3f, box.w + 6f, box.h + 6f, top + 3f, bottom + 3f)
        if (own) inCabin { turned { drawPath(around(), p.glow) } }
        turned {
            if (cut != null) {
                withTransform({ translate(box.x, box.y) }) {
                    drawPath(cut.shape, if (blocked && !own) p.blocked else paint.fill)
                    drawPath(cut.back, p.shade)
                    drawPath(cut.left, p.shade.copy(alpha = p.shade.alpha * 0.4f))
                    drawPath(cut.right, p.shade.copy(alpha = p.shade.alpha * 0.4f))
                    drawPath(cut.shape, paint.edge, style = Stroke(1f))
                }
            } else if (shape != null) {
                drawPath(shape, if (blocked && !own) p.blocked else paint.fill)
                clipPath(shape) {
                    drawRect(p.shade, Offset(box.x, box.bottom - box.h * 0.25f), Size(box.w, box.h * 0.25f))
                    drawRect(p.shade.copy(alpha = p.shade.alpha * 0.4f), Offset(box.x, box.y), Size(2f, box.h))
                    drawRect(p.shade.copy(alpha = p.shade.alpha * 0.4f), Offset(box.right - 2f, box.y), Size(2f, box.h))
                }
                drawPath(shape, paint.edge, style = Stroke(1f))
            }
            if (blocked) {
                // Below the letter, when it has one.
                val from = box.y + if (letter && !turned) min(12f, box.h * 0.45f) else 4f
                drawLine(paint.edge, Offset(box.x + 4f, from), Offset(box.right - 4f, box.bottom - 6f), strokeWidth = 1.2f)
                drawLine(paint.edge, Offset(box.right - 4f, from), Offset(box.x + 4f, box.bottom - 6f), strokeWidth = 1.2f)
            }
        }
        if (picked) inCabin { turned { drawPath(around(), p.select, style = Stroke(2.5f)) } }
        if (letter) {
            val t = text.fixed(s.letter.toString(), min(11f, box.w * 0.45f), paint.ink, bold = true)
            // Upright: at the cushion's front edge, or in the middle of a turned seat.
            val y = if (!turned) box.y + 1.5f else center.y - t.size.height / 2f
            drawText(t, topLeft = Offset(center.x - t.size.width / 2f, y))
        }
    }
    // Row numbers front to back; one that would overlap the one before it (staggered blocks' rows close together) goes
    // left of it.
    var lastBottom = Float.NEGATIVE_INFINITY
    var lastLeft = 0f
    val numbers = mutableListOf<SeatPlan.Box>()
    for (r in plan.rowLabels.sortedBy { it.centerY }) {
        val t = text.fixed(r.row.toString(), 10f, p.label)
        val top = r.centerY - t.size.height / 2f
        val right = if (top < lastBottom - 1f) lastLeft - 4f else r.right
        drawText(t, topLeft = Offset(right - t.size.width, top))
        numbers += SeatPlan.Box(right - t.size.width, top, t.size.width.toFloat(), t.size.height.toFloat())
        lastBottom = top + t.size.height
        lastLeft = right - t.size.width
    }
    // Exit doors as bars on the walls' lines and outside them (covering nothing in the cabin) with the signs outside: a
    // small one beside seats (on the left beyond the row's number), else a big one; on the left, clear of the row numbers
    // they would meet.
    for (d in plan.doors) {
        val cy = d.y + d.h / 2f
        val inset = plan.inset(cy)
        val left = !d.right
        val picked = marks.door?.let { it.right == d.right && plan.y(it.y) == d.y } == true
        val bar = plan.doorBar(d)
        val line = Path().apply {
            moveTo(bar.first().x, bar.first().y)
            // A door too short for a line is a dot.
            if (bar.size == 1) lineTo(bar.first().x, bar.first().y)
            bar.drop(1).forEach { lineTo(it.x, it.y) }
        }
        drawPath(line, if (picked) p.select else p.exit, style = Stroke(SeatPlan.DOOR_BAR, cap = StrokeCap.Round, join = StrokeJoin.Round))
        when {
            d.beside && left -> {
                val number = d.row?.let { text.fixed(it.toString(), 10f, p.label).size.width.toFloat() } ?: 0f
                smallExitSign(cy, p, text, right = SeatPlan.leftOf(numbers, plan.fx - 8f - number - 3f, cy - 6f, cy + 6f))
            }
            d.beside -> smallExitSign(cy, p, text, left = plan.fx + plan.fw + 6f - inset)
            left -> {
                val w = exitSignWidth(p, text)
                exitSign(SeatPlan.leftOf(numbers, plan.fx - 44f + inset + w, cy - 8f, cy + 8f) - w, cy - 8f, p, text)
            }
            else -> exitSign(plan.fx + plan.fw + 6f - inset, cy - 8f, p, text)
        }
    }
    // The facility picked in the editor, and the cells picked for something new.
    marks.facility?.let { f ->
        for (s in plan.shapes.filter { it.index == f }) {
            val o = s.rects.map { SeatPlan.Box(it.x - 2f, it.y - 2f, it.w + 4f, it.h + 4f) }
            if (o.size == 1) drawRoundRect(p.select, Offset(o[0].x, o[0].y), Size(o[0].w, o[0].h), CornerRadius(6f), style = Stroke(2.5f))
            else rounded(union(o), p.select, 6f, stroke = 2.5f)
        }
    }
    marks.cells?.let { c ->
        val b = plan.box(c)
        if (c.line) drawLine(p.select, Offset(b.x, b.y), Offset(b.right, b.bottom), strokeWidth = 3f)
        else {
            drawRect(p.selectFill, Offset(b.x, b.y), Size(b.w, b.h))
            drawRect(p.select, Offset(b.x, b.y), Size(b.w, b.h), style = Stroke(2f))
        }
    }
}

/**
 * [plan] drawn [scale] times its size in dp; [onTap] gets where a tap landed, in the plan's dp. [description] tells
 * screen readers what it shows.
 */
@Composable
internal fun SeatPlanCanvas(
    plan: SeatPlan,
    text: TextMeasurer,
    description: String,
    modifier: Modifier = Modifier,
    scale: Float = 1f,
    marks: SeatPlanMarks = SeatPlanMarks(),
    onTap: ((Float, Float) -> Unit)? = null,
) {
    val palette = seatPalette()
    val density = LocalDensity.current.density
    val current by rememberUpdatedState(onTap)
    val tap = if (onTap == null) Modifier else Modifier.pointerInput(plan, scale) {
        detectTapGestures { o -> current?.invoke(o.x / (scale * density), o.y / (scale * density)) }
    }
    Canvas(modifier.size((plan.width * scale).dp, (plan.height * scale).dp).semantics { contentDescription = description }.then(tap)) {
        withTransform({ scale(scale * density, scale * density, pivot = Offset.Zero) }) {
            drawSeatPlan(plan, palette, text, marks)
        }
    }
}

/**
 * [map] small and sideways, nose at the left: its cabins filling the fuselage between the nose and the tail cone (a
 * double-decker's upper deck above its main deck, at the same scale), seats as dots (the user's, [mine], in their
 * colour), what stands in the cabin muted, exits as ticks beside the fuselage, and only the roots of the wing and the
 * tailplane, cut straight: for the aircraft page, new maps' choices and sharing.
 */
@Composable
internal fun SeatMapThumbnail(map: SeatMap, description: String, modifier: Modifier = Modifier, mine: Set<String> = emptySet()) {
    val p = seatPalette()
    val two = map.decks.size > 1
    val h = if (two) 124f else 84f
    Canvas(modifier.fillMaxWidth().height(h.dp).semantics { contentDescription = description }) {
        val d = density
        withTransform({ scale(d, d, pivot = Offset.Zero) }) {
            drawThumbnail(map, size.width / d, h, p, mine)
        }
    }
}

private fun DrawScope.drawThumbnail(map: SeatMap, w: Float, h: Float, p: SeatPalette, mine: Set<String>) {
    val decks = map.decks
    // The nose, the cabins at one scale (the longer deck fills the room up to the tail cone), the tail.
    val nose = 26f
    val tailCone = 40f
    val x0 = 2f + nose
    val longest = decks.maxOf { map.deck(it)?.length ?: 1 }.coerceAtLeast(1)
    val step = (w - 2f - tailCone - x0) / longest
    val shape = map.wingShape ?: SeatMaps.shapeOf(map.typeCode)?.wing ?: SeatMaps.USUAL_WING
    fun slope(degrees: Float) = kotlin.math.tan(Math.toRadians(degrees.toDouble())).toFloat()
    for (deck in decks) {
        val d = map.deck(deck) ?: continue
        val main = deck == SeatMap.MAIN
        val (mid, fh) = when {
            !main -> 22f to 26f
            decks.size > 1 -> 82f to 32f
            else -> h / 2f to 32f
        }
        val top = mid - fh / 2f
        val across = (fh - 4f) / d.width.coerceAtLeast(1)
        // Front to back along, the aircraft's right side (the deck's right) at the top.
        fun ax(cy: Int) = x0 + cy * step
        fun ay(cx: Int) = top + 2f + (d.width - cx) * across
        val cabinEnd = ax(d.length)
        /** A root of a wing or tailplane from [a] to [b] along the fuselage's edge at [edge], [out] long ([dir] −1 up, 1 down), cut straight. */
        fun root(a: Float, b: Float, edge: Float, out: Float, dir: Float, sweep: Float, trailing: Float) = Path().apply {
            val le = a + out * slope(sweep)
            val te = max(b + out * slope(trailing), le + 2f)
            moveTo(a, edge)
            lineTo(b, edge)
            lineTo(te, edge + dir * out)
            lineTo(le, edge + dir * out)
            close()
        }
        if (main) {
            d.wing?.let { range ->
                val a = ax(range.first)
                val b = ax(range.last + 1)
                val out = min(10f, top - 2f)
                drawPath(root(a, b, top, out, -1f, shape.sweep, shape.trailing), p.wing)
                drawPath(root(a, b, top + fh, out, 1f, shape.sweep, shape.trailing), p.wing)
            }
            val ta = w - 2f - tailCone * 0.8f
            val tb = w - 2f - tailCone * 0.3f
            drawPath(root(ta, tb, top, 7f, -1f, shape.sweep + 6f, shape.trailing + 6f), p.wing)
            drawPath(root(ta, tb, top + fh, 7f, 1f, shape.sweep + 6f, shape.trailing + 6f), p.wing)
        }
        val end = if (main) w - 2f else min(w - 2f, cabinEnd + 12f)
        val body = Path().apply {
            addRoundRect(
                RoundRect(
                    2f, top, end, top + fh, topLeftCornerRadius = CornerRadius(nose, fh / 2f),
                    topRightCornerRadius = if (main) CornerRadius(10f, 6f) else CornerRadius(14f, fh / 2f),
                    bottomRightCornerRadius = if (main) CornerRadius(10f, 6f) else CornerRadius(14f, fh / 2f),
                    bottomLeftCornerRadius = CornerRadius(nose, fh / 2f),
                )
            )
        }
        drawPath(body, p.body)
        drawPath(body, p.outline, style = Stroke(2f))
        // What stands in the cabin, muted, so that the seats sit in it as in the drawing.
        for (f in d.facilities) {
            if (f.kind.thin || f.kind == SeatMap.Kind.BASSINET) continue
            val fill = if (f.kind == SeatMap.Kind.STAIRS) p.outline else kindColors(f.kind, p).first
            for (b in f.boxes) drawRect(fill.copy(alpha = 0.7f), Offset(ax(b.y), ay(b.x + b.w)), Size(b.h * step, b.w * across))
        }
        // Exits as ticks beside the fuselage: the right wall's at the top.
        for (o in d.doors) drawRect(p.exit, Offset(ax(o.y) + (o.h * step - 3f) / 2f, if (o.right) top - 4f else top + fh - 1f), Size(3f, 5f))
        // Each seat a dot, a little inside its cells.
        for (s in d.seats) {
            val own = s.label in mine
            val sx = ax(s.y) + 0.4f
            val sw = (s.h * step - 1.2f).coerceAtLeast(1f)
            val sh = (s.w * across - 0.8f).coerceAtLeast(1f)
            val sy = ay(s.x + s.w) + 0.4f
            if (own) drawRoundRect(p.glow, Offset(sx - 2f, sy - 2f), Size(sw + 4f, sh + 4f), CornerRadius(2f))
            drawRoundRect(if (own) p.mine.fill else p.cabinInk[s.cabin] ?: p.label, Offset(sx, sy), Size(sw, sh), CornerRadius(1f))
        }
    }
}

/** The most pixels a picture of a seat map has ([seatMapPicture]), 64 MB in memory: only a very large map is drawn smaller for it. */
internal const val PICTURE_PIXELS = 16_000_000f

/**
 * [plans] (a deck each) as a picture side by side, [scale] pixels per dp (fewer for a very large map, to stay within
 * [PICTURE_PIXELS]), on the palette's background with a [title] above and, for two decks, each deck's name: for sharing.
 * [text] measures its labels.
 */
internal fun seatMapPicture(plans: List<SeatPlan>, title: String, p: SeatPalette, text: TextMeasurer, marks: SeatPlanMarks, scale: Float = 3f): ImageBitmap {
    val named = plans.size > 1
    val head = if (named) 70f else 44f
    val w = plans.sumOf { it.width.toDouble() }.toFloat()
    val h = plans.maxOf { it.height } + head
    val px = pictureScale(w, h, scale)
    val bitmap = ImageBitmap((w * px).toInt().coerceAtLeast(1), (h * px).toInt().coerceAtLeast(1))
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, BitmapCanvas(bitmap), Size(w * px, h * px)) {
        drawRect(p.background)
        withTransform({ scale(px, px, pivot = Offset.Zero) }) {
            val t = measure(text, title, w - 24f, p.label, 14f)
            drawText(t, topLeft = Offset(12f, (44f - t.size.height) / 2f))
            var x = 0f
            for (plan in plans) {
                if (named) {
                    val name = measure(text, SeatMap.DECK_NAMES[plan.deck].orEmpty(), plan.width - 24f, p.label, 12f)
                    drawText(name, topLeft = Offset(x + (plan.width - name.size.width) / 2f, 44f))
                }
                withTransform({ translate(x, head) }) { drawSeatPlan(plan, p, text, marks) }
                x += plan.width
            }
        }
    }
    return bitmap
}

/**
 * Pixels per dp for a picture [w] × [h] dp: [scale], or fewer when that would take more than [PICTURE_PIXELS]: a very
 * large map's picture would take memory a phone may not have, and long to write.
 */
internal fun pictureScale(w: Float, h: Float, scale: Float): Float =
    if (w * h * scale * scale <= PICTURE_PIXELS) scale else kotlin.math.sqrt(PICTURE_PIXELS / (w * h))

private fun measure(text: TextMeasurer, s: String, width: Float, color: Color, size: Float): TextLayoutResult =
    text.measure(
        s, TextStyle(color = color, fontSize = size.sp, fontWeight = FontWeight.SemiBold), density = Density(1f), maxLines = 1,
        constraints = androidx.compose.ui.unit.Constraints(maxWidth = width.toInt().coerceAtLeast(1)),
    )
