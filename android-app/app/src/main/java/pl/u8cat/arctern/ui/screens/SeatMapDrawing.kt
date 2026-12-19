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
import androidx.compose.material.icons.filled.LocalBar
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.Shower
import androidx.compose.material.icons.filled.Stairs
import androidx.compose.material.icons.filled.TableRestaurant
import androidx.compose.material.icons.filled.Wc
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas as BitmapCanvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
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
import pl.u8cat.arctern.util.SeatPlan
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
    /** A seat's side table. */
    val table: Color,
    val onTable: Color,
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
    table = Color(0xFFE2C196), onTable = Color(0xFF7C4A1E),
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
    table = Color(0xFF6B4A2B), onTable = Color(0xFFF3DDC0),
    bassinet = Color(0xFF5EEAD4),
    select = Color(0xFF60A5FA), selectFill = Color(0x2660A5FA), place = Color(0xFFF59E0B),
    blocked = Color(0xFF475569), shade = Color(0x40000000),
)

/** The seat map's colours for the app's theme now. */
@Composable
internal fun seatPalette(): SeatPalette = if (isAppInDarkTheme()) DarkSeats else LightSeats

/** The pictogram of what stands in a place. */
internal fun kindIcon(kind: SeatMap.Kind): ImageVector = when (kind) {
    SeatMap.Kind.LAVATORY -> Icons.Filled.Wc
    SeatMap.Kind.ACCESSIBLE -> Icons.AutoMirrored.Filled.Accessible
    SeatMap.Kind.SHOWER -> Icons.Filled.Shower
    SeatMap.Kind.GALLEY -> Icons.Filled.Restaurant
    SeatMap.Kind.CLOSET -> Icons.Filled.Checkroom
    SeatMap.Kind.BAR -> Icons.Filled.LocalBar
    SeatMap.Kind.STAIRS -> Icons.Filled.Stairs
    SeatMap.Kind.TABLE -> Icons.Filled.TableRestaurant
    SeatMap.Kind.BASSINET -> Icons.Filled.Crib
}

/** A kind's box colour and its pictogram's ([SeatMap.Kind.BASSINET] has no box). */
internal fun kindColors(kind: SeatMap.Kind, p: SeatPalette): Pair<Color, Color> = when (kind) {
    SeatMap.Kind.LAVATORY, SeatMap.Kind.ACCESSIBLE, SeatMap.Kind.SHOWER -> p.lavatory.fill to p.lavatory.ink
    SeatMap.Kind.GALLEY -> p.galley to p.onGalley
    SeatMap.Kind.CLOSET -> p.closet to p.onCloset
    SeatMap.Kind.BAR -> p.bar to p.onBar
    SeatMap.Kind.STAIRS -> p.body to p.label
    SeatMap.Kind.TABLE -> p.table to p.onTable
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
        walk(kindIcon(kind).root)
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

/** What the drawing shows beyond the map: the user's seats, and the editor's picks and places. */
internal class SeatPlanMarks(
    val mine: Set<String> = emptySet(),
    val section: Int? = null,
    val seat: String? = null,
    /** Where places can be, for the editor to pick one. */
    val spots: Boolean = false,
    /** The place picked in the editor (before a row, or the front or back). */
    val place: Int? = null,
    /** Units [Cells.from] to [Cells.to] of the picked place's line [Cells.line]. */
    val cells: Cells? = null,
    /** Seats marked as missing as dashed outlines, for the editor (otherwise they aren't drawn). */
    val missing: Boolean = false,
)

/** Units [from] to [to] of a place's [line]. */
internal data class Cells(val line: Int, val from: Int, val to: Int)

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

/** An "EXIT" sign with its left edge at [x], top at [y]. */
private fun DrawScope.exitSign(x: Float, y: Float, p: SeatPalette, text: TextMeasurer) {
    val t = text.fixed("EXIT", 9f, p.onExit, bold = true)
    drawRoundRect(p.exit, Offset(x, y), Size(t.size.width + 10f, 16f), CornerRadius(4f))
    drawText(t, topLeft = Offset(x + 5f, y + (16f - t.size.height) / 2f))
}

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

/**
 * What stands in a line or a seat's place: a box in its kind's colour (none for a bassinet) with its pictogram; a side
 * table a plain board, its end under the seat it belongs to hidden by that seat, drawn after it.
 */
private fun DrawScope.item(it: SeatPlan.ItemBox, p: SeatPalette) {
    val b = it.box
    val (fill, ink) = kindColors(it.kind, p)
    val cx = b.x + b.w / 2f
    val cy = b.y + b.h / 2f
    if (it.kind == SeatMap.Kind.BASSINET) {
        glyph(it.kind, cx, cy, min(14f, b.h), ink)
        return
    }
    if (it.kind == SeatMap.Kind.TABLE) {
        drawRoundRect(fill, Offset(b.x, b.y + 1f), Size(b.w, b.h - 2f), CornerRadius(3f))
        drawRoundRect(ink.copy(alpha = 0.35f), Offset(b.x + 0.5f, b.y + 1.5f), Size(b.w - 1f, b.h - 3f), CornerRadius(3f), style = Stroke(1f))
        return
    }
    drawRoundRect(fill, Offset(b.x, b.y), Size(b.w, b.h), CornerRadius(5f))
    when (it.kind) {
        SeatMap.Kind.LAVATORY, SeatMap.Kind.ACCESSIBLE, SeatMap.Kind.SHOWER ->
            drawRoundRect(p.lavatory.edge, Offset(b.x + 0.5f, b.y + 0.5f), Size(b.w - 1f, b.h - 1f), CornerRadius(5f), style = Stroke(1f))
        SeatMap.Kind.STAIRS -> {
            // Steps across the box under its outline.
            var sy = b.y + 4f
            while (sy < b.bottom - 2f) {
                drawLine(p.outline.copy(alpha = 0.5f), Offset(b.x + 3f, sy), Offset(b.right - 3f, sy), strokeWidth = 1f)
                sy += 4f
            }
            drawRoundRect(p.outline, Offset(b.x + 0.5f, b.y + 0.5f), Size(b.w - 1f, b.h - 1f), CornerRadius(5f), style = Stroke(1f))
        }
        else -> Unit
    }
    val size = min(16f, min(b.h - 8f, b.w - 6f))
    if (size >= 8f) {
        if (it.kind == SeatMap.Kind.STAIRS) drawCircle(p.body, size * 0.62f, Offset(cx, cy))
        glyph(it.kind, cx, cy, size, ink)
    }
}

/**
 * Draws [plan] in dp (scale the canvas by the density first): wings and tailplane under the fuselage, its windows and
 * cockpit, each cabin's run of rows at the right edge, the seats with row numbers, what stands in the places with
 * their exit doors, and what [marks] adds.
 */
internal fun DrawScope.drawSeatPlan(plan: SeatPlan, p: SeatPalette, text: TextMeasurer, marks: SeatPlanMarks = SeatPlanMarks()) {
    val map = plan.map
    val w = plan.width
    plan.wings.forEachIndexed { i, pts -> drawPath(path(pts), if (i < 2) p.wing else p.flap) }
    plan.tailplane.forEach { drawPath(path(it), p.wing) }
    val b = plan.body
    val back = if (plan.roundBack) CornerRadius(plan.fw / 2f, plan.tail) else CornerRadius(plan.fw * 0.22f, plan.tail)
    val bodyPath = Path().apply {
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
    // The windows down both walls, and the cockpit's.
    val dashes = PathEffect.dashPathEffect(floatArrayOf(6f, 11f))
    for (x in listOf(plan.fx + 8.5f, plan.fx + plan.fw - 8.5f)) {
        drawLine(p.window, Offset(x, plan.windowTop), Offset(x, plan.cabinEnd), strokeWidth = 3f, pathEffect = dashes)
    }
    val mid = plan.fx + plan.fw / 2f
    val cy = plan.cockpitY
    drawRoundRect(p.cockpit, Offset(mid - 7f, cy), Size(14f, 9f), CornerRadius(2.5f))
    rotate(-14f, Offset(mid - 17f, cy + 8.5f)) { drawRoundRect(p.cockpit, Offset(mid - 25f, cy + 4f), Size(16f, 9f), CornerRadius(3f)) }
    rotate(14f, Offset(mid + 17f, cy + 8.5f)) { drawRoundRect(p.cockpit, Offset(mid + 9f, cy + 4f), Size(16f, 9f), CornerRadius(3f)) }
    // Each cabin's rows: a bar at the right edge, named when there is room, the name clear of the exit signs in the right
    // wall (as near the run's middle as it fits; left out where it can't).
    val signs = plan.placed.flatMap { pb -> pb.lines.filter { it.doorRight }.map { (it.y + it.h / 2f - 8f) to (it.y + it.h / 2f + 8f) } } +
        plan.doors.filter { !it.left }.map { (it.y + it.h / 2f - 6f) to (it.y + it.h / 2f + 6f) }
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
    // The section or place picked in the editor.
    marks.section?.let { k ->
        plan.sections.firstOrNull { it.index == k }?.let { s ->
            drawRoundRect(p.selectFill, Offset(plan.fx - 4f, s.top - 5f), Size(plan.fw + 8f, s.bottom - s.top + 10f), CornerRadius(12f))
        }
    }
    val picked = marks.place?.let { before -> plan.placed.firstOrNull { it.before == before } }
    picked?.let { pb -> drawRoundRect(p.selectFill, Offset(plan.fx - 4f, pb.top - 1f), Size(plan.fw + 8f, pb.bottom - pb.top + 2f), CornerRadius(10f)) }
    if (marks.spots) {
        val dash = PathEffect.dashPathEffect(floatArrayOf(5f, 4f))
        for (spot in plan.spots) {
            if (plan.placed.any { it.before == spot.before }) continue
            val on = spot.before == marks.place
            drawLine(
                if (on) p.select else p.place, Offset(plan.fx + 8f, spot.lineY), Offset(plan.fx + plan.fw - 8f, spot.lineY),
                strokeWidth = if (on) 3f else 2f, pathEffect = if (on) null else dash,
            )
        }
    }
    // What stands in seats' places, where those seats would be.
    plan.standing.forEach { item(it, p) }
    // The seats, each a cushion with its back's shadow; each column's first seat lettered, and the user's seats.
    for (s in plan.seats) {
        val id = s.id
        val missing = SeatMap.Mark.MISSING in map.marksOf(id)
        val box = s.box
        val top = min(box.w * 0.39f, 12f)
        val bottom = min(box.w * 0.22f, 7f)
        val shape = roundRect(box.x, box.y, box.w, box.h, top, bottom)
        if (id in map.taken) {
            if (marks.seat == id) drawPath(roundRect(box.x - 3f, box.y - 3f, box.w + 6f, box.h + 6f, top + 3f, bottom + 3f), p.select, style = Stroke(2.5f))
            continue
        }
        if (missing) {
            if (marks.missing) drawPath(shape, p.outline, style = Stroke(1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 3f))))
            continue
        }
        val own = id in marks.mine
        val blocked = SeatMap.Mark.BLOCKED in map.marksOf(id)
        val paint = when {
            own -> p.mine
            else -> p.cabins[s.cabin] ?: p.cabins.getValue('Y')
        }
        if (own) drawPath(roundRect(box.x - 3f, box.y - 3f, box.w + 6f, box.h + 6f, top + 3f, bottom + 3f), p.glow)
        drawPath(shape, if (blocked && !own) p.blocked else paint.fill)
        clipPath(shape) {
            drawRect(p.shade, Offset(box.x, box.bottom - box.h * 0.25f), Size(box.w, box.h * 0.25f))
            drawRect(p.shade.copy(alpha = p.shade.alpha * 0.4f), Offset(box.x, box.y), Size(2f, box.h))
            drawRect(p.shade.copy(alpha = p.shade.alpha * 0.4f), Offset(box.right - 2f, box.y), Size(2f, box.h))
        }
        drawPath(shape, paint.edge, style = Stroke(1f))
        if (blocked) {
            drawLine(paint.edge, Offset(box.x + 4f, box.y + 4f), Offset(box.right - 4f, box.bottom - 6f), strokeWidth = 1.2f)
            drawLine(paint.edge, Offset(box.right - 4f, box.y + 4f), Offset(box.x + 4f, box.bottom - 6f), strokeWidth = 1.2f)
        }
        if (s.labelled || own) {
            val t = text.fixed(s.letter.toString(), min(11f, box.w * 0.45f), paint.ink, bold = true)
            drawText(t, topLeft = Offset(box.x + (box.w - t.size.width) / 2f, box.y + 1.5f))
        }
        if (marks.seat == id) {
            drawPath(roundRect(box.x - 3f, box.y - 3f, box.w + 6f, box.h + 6f, top + 3f, bottom + 3f), p.select, style = Stroke(2.5f))
        }
    }
    for (r in plan.rowLabels) {
        val t = text.fixed(r.row.toString(), 10f, p.label)
        drawText(t, topLeft = Offset(r.right - t.size.width, r.centerY - t.size.height / 2f))
    }
    for (s in plan.skips) {
        val label = if (s.from == s.to) "No row ${s.from}" else "No rows ${s.from}–${s.to}"
        val t = text.fixed(label, 10f, p.label)
        val pw = t.size.width + 18f
        val x = plan.fx + (plan.fw - pw) / 2f
        drawRoundRect(p.outline, Offset(x, s.y + 2f), Size(pw, 18f), CornerRadius(9f), style = Stroke(1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 2f))))
        drawText(t, topLeft = Offset(x + 9f, s.y + 2f + (18f - t.size.height) / 2f))
    }
    // The places' lines: what stands in them, and exit doors as frames in the walls with the signs outside.
    fun frame(left: Boolean, y: Float, h: Float) =
        drawRoundRect(p.exit, Offset(if (left) plan.fx - 1f else plan.fx + plan.fw - 5f, y + 2f), Size(6f, h - 4f), CornerRadius(2f))
    for (pb in plan.placed) for (line in pb.lines) {
        line.items.forEach { item(it, p) }
        val signY = line.y + line.h / 2f - 8f
        if (line.doorLeft) {
            frame(true, line.y, line.h)
            exitSign(plan.fx - 44f, signY, p, text)
        }
        if (line.doorRight) {
            frame(false, line.y, line.h)
            exitSign(plan.fx + plan.fw + 6f, signY, p, text)
        }
    }
    // Doors beside seats the same, as long as the seat, with small signs: on the left beyond the row's number.
    for (d in plan.doors) {
        frame(d.left, d.y, d.h)
        val cy = d.y + d.h / 2f
        if (d.left) smallExitSign(cy, p, text, right = plan.fx - 8f - text.fixed(d.row.toString(), 10f, p.label).size.width - 3f)
        else smallExitSign(cy, p, text, left = plan.fx + plan.fw + 6f)
    }
    picked?.let { pb ->
        drawRoundRect(
            p.select, Offset(plan.fx - 4f, pb.top - 1f), Size(plan.fw + 8f, pb.bottom - pb.top + 2f), CornerRadius(10f),
            style = Stroke(2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(7f, 5f))),
        )
        marks.cells?.let { c ->
            val line = pb.lines.getOrNull(c.line)
            val from = pb.units.getOrNull(c.from)
            val to = pb.units.getOrNull(c.to)
            if (line != null && from != null && to != null) {
                drawRoundRect(p.select, Offset(from.left - 1f, line.y), Size(to.right - from.left + 2f, line.h), CornerRadius(5f), style = Stroke(2.5f))
            }
        }
    }
    marks.section?.let { k ->
        plan.sections.firstOrNull { it.index == k }?.let { s ->
            val dash = PathEffect.dashPathEffect(floatArrayOf(7f, 5f))
            drawRoundRect(p.select, Offset(plan.fx - 4f, s.top - 5f), Size(plan.fw + 8f, s.bottom - s.top + 10f), CornerRadius(12f), style = Stroke(3f, pathEffect = dash))
            for (y in listOf(s.top - 4f, s.bottom + 5f)) {
                drawCircle(p.body, 9f, Offset(mid, y))
                drawCircle(p.select, 6f, Offset(mid, y))
            }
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
 * [map] small and sideways, nose at the left, its seats as dots (the user's, [mine], in their colour) and exits as ticks
 * beside the fuselage; a double-decker's upper deck above its main deck, as long as its rows: for the aircraft page, new
 * maps' choices and sharing.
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
    if (decks.isEmpty()) return
    // Where each row's seats go, places taking a little room before theirs; one step for both decks.
    fun gap(r: Int) = if (map.exitBefore(r)) 5f else if (map.placeAhead(r) != null && r != map.rowsOf(map.section(r)!!.deck).first()) 3f else 0f
    val longest = decks.maxOf { d -> map.rowsOf(d).size }
    val extra = decks.maxOf { d -> map.rowsOf(d).sumOf { gap(it).toDouble() }.toFloat() }
    val step = min(8f, (w - 70f - extra) / longest)
    for (deck in decks) {
        val rows = map.rowsOf(deck)
        val xs = HashMap<Int, Float>()
        var x = 30f
        for (r in rows) {
            x += gap(r)
            xs[r] = x
            x += step
        }
        val main = deck == SeatMap.MAIN
        val (mid, fh) = when {
            !main -> 22f to 26f
            decks.size > 1 -> 82f to 32f
            else -> h / 2f to 32f
        }
        val top = mid - fh / 2f
        if (main) {
            map.wing?.let { range ->
                val inside = rows.filter { it in range }
                if (inside.isNotEmpty()) {
                    val wx = xs.getValue(inside.first()) - 4f
                    val ww = (xs.getValue(inside.last()) - xs.getValue(inside.first()) + 10f) / 0.86f
                    val outer = min(top, 26f)
                    fun wing(y0: Float, y1: Float, f: (Float) -> Float) = Path().apply {
                        moveTo(wx, y1); lineTo(wx + 0.86f * ww, y1); lineTo(wx + ww, y0); lineTo(wx + 0.24f * ww, y0)
                        lineTo(wx + 0.11f * ww, f(0.8f)); lineTo(wx + 0.05f * ww, f(0.88f)); close()
                    }
                    drawPath(wing(top - outer, top) { top - outer * it }, p.wing)
                    drawPath(wing(top + fh + outer, top + fh) { top + fh + outer * it }, p.wing)
                }
            }
            val tx = w - 44f
            drawPath(Path().apply { moveTo(tx, top); lineTo(tx + 21f, top); lineTo(tx + 30f, top - 18f); lineTo(tx + 11.1f, top - 18f); close() }, p.wing)
            drawPath(Path().apply { moveTo(tx, top + fh); lineTo(tx + 21f, top + fh); lineTo(tx + 30f, top + fh + 18f); lineTo(tx + 11.1f, top + fh + 18f); close() }, p.wing)
        }
        val end = if (main) w - 2f else min(w - 2f, x + 14f)
        val body = Path().apply {
            addRoundRect(
                RoundRect(
                    2f, top, end, top + fh, topLeftCornerRadius = CornerRadius(22f, fh / 2f),
                    topRightCornerRadius = if (main) CornerRadius(10f, 6f) else CornerRadius(14f, fh / 2f),
                    bottomRightCornerRadius = if (main) CornerRadius(10f, 6f) else CornerRadius(14f, fh / 2f),
                    bottomLeftCornerRadius = CornerRadius(22f, fh / 2f),
                )
            )
        }
        drawPath(body, p.body)
        drawPath(body, p.outline, style = Stroke(2f))
        for (r in rows) {
            val rx = xs.getValue(r)
            if (map.exitBefore(r)) {
                drawRect(p.exit, Offset(rx - 5f, top - 4f), Size(3f, 5f))
                drawRect(p.exit, Offset(rx - 5f, top + fh - 1f), Size(3f, 5f))
            }
            val s = map.section(r) ?: continue
            // Exits beside the row's seats at the walls: the right wall's at the top.
            val walls = s.letters.filter { it != ' ' }
            if (SeatMap.Mark.EXIT in map.marksOf(SeatMap.seat(r, walls.last()))) drawRect(p.exit, Offset(rx, top - 4f), Size(3f, 5f))
            if (SeatMap.Mark.EXIT in map.marksOf(SeatMap.seat(r, walls.first()))) drawRect(p.exit, Offset(rx, top + fh - 1f), Size(3f, 5f))
            val big = s.cabin == 'C' || s.cabin == 'F'
            val blocks = s.blocks
            val across = s.across
            var size = if (big) 4f else 3f
            var gap = if (big) 2f else 1f
            var aisle = 4f
            // Wide rows shrink to fit the fuselage.
            val colH = across * size + blocks.sumOf { it.length - 1 } * gap + (blocks.size - 1) * aisle
            val k = min(1f, (fh - 6f) / colH)
            size *= k; gap *= k; aisle *= k
            var yy = mid - colH * k / 2f
            // Nose at the left: the aircraft's right side (the last letters) is at the top.
            for (block in blocks.reversed()) {
                for ((i, l) in block.reversed().withIndex()) {
                    val id = SeatMap.seat(r, l)
                    if (map.hasSeat(r, l)) {
                        val own = id in mine
                        if (own) drawRoundRect(p.glow, Offset(rx - 2f, yy - 2f), Size(size + 4f, size + 4f), CornerRadius(2f))
                        drawRoundRect(if (own) p.mine.fill else p.cabinInk[s.cabin] ?: p.label, Offset(rx, yy), Size(size, size), CornerRadius(1f))
                    }
                    yy += size + if (i < block.lastIndex) gap else 0f
                }
                yy += aisle
            }
        }
    }
}

/**
 * [plans] (a deck each) as a picture side by side, [scale] pixels per dp, on the palette's background with a [title]
 * above and, for two decks, each deck's name: for sharing. [text] measures its labels.
 */
internal fun seatMapPicture(plans: List<SeatPlan>, title: String, p: SeatPalette, text: TextMeasurer, marks: SeatPlanMarks, scale: Float = 3f): ImageBitmap {
    val named = plans.size > 1
    val head = if (named) 70f else 44f
    val w = plans.sumOf { it.width.toDouble() }.toFloat()
    val h = plans.maxOf { it.height } + head
    val bitmap = ImageBitmap((w * scale).toInt(), (h * scale).toInt())
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, BitmapCanvas(bitmap), Size(w * scale, h * scale)) {
        drawRect(p.background)
        withTransform({ scale(scale, scale, pivot = Offset.Zero) }) {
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

private fun measure(text: TextMeasurer, s: String, width: Float, color: Color, size: Float): TextLayoutResult =
    text.measure(
        s, TextStyle(color = color, fontSize = size.sp, fontWeight = FontWeight.SemiBold), density = Density(1f), maxLines = 1,
        constraints = androidx.compose.ui.unit.Constraints(maxWidth = width.toInt().coerceAtLeast(1)),
    )
