package pl.u8cat.arctern.util

import pl.u8cat.arctern.data.SeatMap
import pl.u8cat.arctern.data.SeatMap.Companion.CELL
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

/**
 * Where everything of [map]'s [deck] goes when it is drawn as the aircraft from above, nose up, [width] wide (in dp; the
 * frame the wings run out of): its cells [CELL] dp each way, the fuselage as wide as the deck between its walls and
 * centred, the nose ahead of the deck's front and the tail (or, on an upper deck, a round back) behind it. Where the
 * cabin narrows into the tail (the deck's [SeatMap.Deck.tail], else its type's, [SeatMaps.shapeOf]) or its front is in
 * the nose (the deck's [SeatMap.Deck.nose], else its type's), the walls come in along an airliner's curves ([inset]); what stands at them is cut along them
 * when drawn. The wings spread from the cells the deck's wing spans, their edges swept as the map's
 * [SeatMap.wingShape] or its type's; the tailplane follows the main deck's cabin.
 */
class SeatPlan(val map: SeatMap, val width: Float, val deck: Int = SeatMap.MAIN, typeCode: String = "") {
    class Box(val x: Float, val y: Float, val w: Float, val h: Float) {
        val right: Float get() = x + w
        val bottom: Float get() = y + h
        fun contains(px: Float, py: Float) = px >= x && px <= right && py >= y && py <= bottom
    }

    class Point(val x: Float, val y: Float)

    /**
     * A seat: its [cells] and the cushion drawn in them ([box]: 1 in from each side, its room behind its back left free),
     * turned [turn] degrees clockwise when drawn (its angle, and round when it faces backward); [labelled] when its letter
     * shows (the column's seat ahead of it has another, or there is none, and it didn't move out or in with the walls
     * from the seat of its letter in the row ahead: [movedWithTheWalls]).
     */
    class Seat(val seat: SeatMap.Seat, val cells: Box, val box: Box, val labelled: Boolean) {
        val id: String get() = seat.label
        val row: Int get() = seat.row
        val letter: Char get() = seat.letter
        val cabin: Char get() = seat.cabin
        val turn: Float get() = seat.angle.toFloat() + if (seat.facesBack) 180f else 0f
    }

    /** A row's number, right-aligned at [right], centred on [centerY]. */
    class RowLabel(val row: Int, val right: Float, val centerY: Float)

    /**
     * A facility as drawn ([SeatMap.Deck.facilities] [index]): its boxes ([rects]: 1 inside its cells where no box of it
     * joins; a partition's or curtain's lines as boxes 0 high or wide), its pictogram in the middle of [icon], [iconSize]
     * across ([iconSizeIn]; 0 for none).
     */
    class Shape(val index: Int, val kind: SeatMap.Kind, val rects: List<Box>, val icon: Box) {
        val bounds: Box get() = Box(rects.minOf { it.x }, rects.minOf { it.y }, rects.maxOf { it.right } - rects.minOf { it.x }, rects.maxOf { it.bottom } - rects.minOf { it.y })
        val iconSize: Float get() = iconSizeIn(icon.w, icon.h)
    }

    /** An exit door in the [right] or left wall from [y], [h] long; [beside] seats (a small sign) or not. */
    class Door(val right: Boolean, val y: Float, val h: Float, val beside: Boolean, val row: Int?)

    /** Seats of one cabin together, from [top] to [bottom]. */
    class Run(val cabin: Char, val top: Float, val bottom: Float)

    /** The deck drawn. */
    val cells: SeatMap.Deck = map.deck(deck) ?: SeatMap.Deck()

    val fw: Float = cells.width * CELL
    val fx: Float = (width - fw) / 2f
    val nose: Float
    val tail: Float

    /** Whether the fuselage ends round behind the cabin (an upper deck) rather than in a tail. */
    val roundBack: Boolean = deck != SeatMap.MAIN

    /** Whether the cockpit's windows are in the deck's nose: on the deck the cockpit is on ([cockpitDeck]). */
    val cockpit: Boolean = deck == cockpitDeck(typeCode.ifBlank { map.typeCode })

    /** Where the cabin ends; the tail follows. */
    val cabinEnd: Float
    val height: Float

    /** Where the cabin starts narrowing into the tail; null when it doesn't. */
    val taperTop: Float?

    /** How far each wall has come in at the cabin's back where it narrows. */
    private val taperDepth: Float

    /** Where the walls reach the full width behind the nose, when the cabin's front is in the nose (the deck's own, else its type's); null when it isn't. */
    val noseEnd: Float?

    /** The nose's curve ([noseInset]): the larger, the blunter. */
    private val noseCurve: Float

    /** Whether the walls come in anywhere: where the cabin narrows into the tail, or at its front in the nose. */
    val narrows: Boolean get() = taperTop != null || noseEnd != null

    /** The fuselage's outline (nose, left wall and tail, right wall back up) where the cabin narrows; null when it doesn't ([body]). */
    val outline: List<Point>?

    /** How the wing's edges sweep: the map's, else its type's, else the usual. */
    val wingShape: SeatMap.WingShape

    val seats = mutableListOf<Seat>()
    val rowLabels = mutableListOf<RowLabel>()
    val shapes = mutableListOf<Shape>()
    val doors = mutableListOf<Door>()
    val runs = mutableListOf<Run>()

    /** The wings and their flaps (left wing, right wing, left flap, right flap); none without a wing. */
    val wings: List<List<Point>>

    /** The tailplane's halves; none on an upper deck. */
    val tailplane: List<List<Point>>

    /** Cell [cx]'s left edge, and cell [cy]'s top. */
    fun x(cx: Int): Float = fx + cx * CELL
    fun y(cy: Int): Float = nose + cy * CELL

    /** [c] in dp. */
    fun box(c: SeatMap.Cells): Box = Box(x(c.x), y(c.y), c.w * CELL, c.h * CELL)

    init {
        val body = min(max(fw, 1f), 200f)
        tail = if (roundBack) body * 0.45f else body * 1.25f
        val typeShape = SeatMaps.shapeOf(typeCode.ifBlank { map.typeCode })
        wingShape = map.wingShape ?: typeShape?.wing ?: SeatMaps.USUAL_WING
        val type = if (deck == SeatMap.MAIN) typeShape else typeShape?.upper
        val any = cells.seats.isNotEmpty()
        // The cabin's front in the nose: as the deck's own says (its width there, the full width from a cell on), else as
        // its type's (the full width that far behind the cabin's front, over its front 40% at most); the nose's curve
        // through its width at the cabin's front ([noseFit]).
        val ownNose = cells.nose
        val (front, reach) = when {
            ownNose != null -> ownNose.width.coerceIn(0.3f, 1f) to ownNose.to * CELL
            type != null && any && type.noseWidth < 1f && type.noseLength > 0f -> type.noseWidth to min(type.noseLength * DP_PER_M, cells.length * CELL * 0.4f)
            else -> 1f to 0f
        }
        val (tip, curve) = noseFit(body, front, reach)
        nose = tip
        noseEnd = if (front < 1f && reach > 0f) nose + reach else null
        noseCurve = curve
        cabinEnd = nose + cells.length * CELL
        height = cabinEnd + tail + 4f
        // The cabin narrowing into the tail: from the deck's own cell, else as far before the cabin's back as its type's
        // tail narrows (over the back 60% of the cabin at most), to the width at the cabin's back.
        val own = cells.tail
        val (start, narrowTo) = when {
            own != null -> y(own.from) to own.width
            type != null && any && type.tailLength > 0f -> max(cabinEnd - type.tailLength * DP_PER_M, nose + (cabinEnd - nose) * 0.4f) to type.tailWidth
            else -> null to 1f
        }
        taperTop = start?.takeIf { it < cabinEnd - 1f && narrowTo < 1f }
        taperDepth = if (taperTop != null) fw * (1f - narrowTo) / 2f else 0f
        outline = if (narrows) outlineOf() else null
        laySeats()
        layFacilities()
        val beside = cells.seats.map { it.y until it.y + it.h }
        for (d in cells.doors) {
            val by = cells.seats.filter { it.y < d.y + d.h && it.y + it.h > d.y }
            doors += Door(d.right, y(d.y), d.h * CELL, by.isNotEmpty() && beside.isNotEmpty(), by.minByOrNull { it.row }?.row)
        }

        // Wings swept as an airliner's: the leading edge curves out of the body, then sweeps back; the trailing edge as
        // its shape says; both run off the frame. The flaps follow the trailing edge.
        val wing = cells.wing
        wings = if (wing == null) emptyList() else {
            val wy = y(wing.first)
            val c = (wing.last + 1 - wing.first) * CELL
            val span = fx + 6f
            fun slope(degrees: Float) = tan(Math.toRadians(degrees.toDouble())).toFloat()
            val leTip = 23f + (span - 26f) * slope(wingShape.sweep)
            // The trailing edge at the frame's edge: as swept, the wing at least 12 deep there.
            val te = max(span * slope(wingShape.trailing), leTip + 12f - c)
            val flap = c * 0.14f
            fun teL(x: Float) = c + (span - x) / span * te
            fun teR(x: Float) = c + x / span * te
            fun at(left: Float, pts: List<Pair<Float, Float>>) = pts.map { (px, py) -> Point(left + px, wy + py) }
            val right = width - span
            // Each wing's root reaches under the middle of the fuselage, so that none shows where the walls come in.
            val root = fx + fw / 2f
            listOf(
                at(0f, listOf(root to 0f, span to 0f, span - 6f to 2f, span - 10f to 10f, span - 16f to 17f, span - 26f to 23f, 0f to leTip, 0f to c + te, span to c, root to c)),
                at(right, listOf(root - right to 0f, 0f to 0f, 6f to 2f, 10f to 10f, 16f to 17f, 26f to 23f, span to leTip, span to c + te, 0f to c, root - right to c)),
                at(0f, listOf(0f to c + te - flap, span - 8f to teL(span - 8f) - flap, span - 8f to teL(span - 8f) - 1f, 0f to c + te - 1f)),
                at(right, listOf(8f to teR(8f) - flap, span to c + te - flap, span to c + te - 1f, 8f to teR(8f) - 1f)),
            )
        }
        // The tailplane, swept a little more and tapering, also running off the frame.
        tailplane = if (roundBack) emptyList() else {
            val sy = cabinEnd + tail * 0.22f
            val sc = fw * 0.6f
            val sh = sc + max(fx, 0f) * 0.25f
            val sle = max(fx, 0f) * 0.6f
            val half = fx + 10f
            listOf(
                listOf(Point(half, sy), Point(half, sy + sc), Point(0f, sy + sh), Point(0f, sy + sle)),
                listOf(Point(width - half, sy), Point(width, sy + sle), Point(width, sy + sh), Point(width - half, sy + sc)),
            )
        }
    }

    /**
     * A deck's seats ([list]) front to back, to look through those ahead of one nearest first ([nearestAhead]) rather than
     * all of them for each; and each row's seats ([rows]), in [list]'s order.
     */
    private class Seats(val list: List<SeatMap.Seat>) {
        /** [list]'s indices by their seats' fronts, then as in [list]; and those fronts. */
        private val order = list.indices.sortedWith(compareBy({ list[it].y }, { it })).toIntArray()
        private val fronts = IntArray(order.size) { list[order[it]].y }
        val rows: Map<Int, List<SeatMap.Seat>> = list.groupBy { it.row }

        /**
         * Of [list]'s seats starting in front of [s] that pass [test], the nearest (of those as near, the first in [list]):
         * as `list.filter { it !== s && it.y < s.y && test(it) }.maxByOrNull { it.y }`.
         */
        fun nearestAhead(s: SeatMap.Seat, test: (SeatMap.Seat) -> Boolean): SeatMap.Seat? {
            var lo = 0
            var hi = fronts.size
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (fronts[mid] < s.y) lo = mid + 1 else hi = mid
            }
            var k = lo - 1
            while (k >= 0) {
                // Those starting at one front, looked through from the last in [list]: the one found last is its first.
                val y = fronts[k]
                var found: SeatMap.Seat? = null
                while (k >= 0 && fronts[k] == y) {
                    val o = list[order[k]]
                    if (o !== s && test(o)) found = o
                    k--
                }
                if (found != null) return found
            }
            return null
        }
    }

    /** [seats], [rowLabels] and the cabins' [runs]. */
    private fun laySeats() {
        val list = cells.seats
        val all = Seats(list)
        for (s in list) {
            val c = box(s.cells)
            // The column's seat ahead: the nearest starting in front of it over at least half of its cells across (a row
            // moved in a little where the walls come in stays in its column), though its cells may reach into this one's:
            // rows overlap a little where the cells behind a seat's cushion reach into the next row's.
            val ahead = all.nearestAhead(s) { minOf(it.x + it.w, s.x + s.w) - maxOf(it.x, s.x) >= s.w / 2 }
            val labelled = (ahead == null || ahead.letter != s.letter || ahead.cabin != s.cabin) && !movedWithTheWalls(s, all)
            seats += Seat(s, c, Box(c.x + GAP / 2f, if (s.facesBack) c.y + ROW_GAP else c.y, c.w - GAP, c.h - ROW_GAP), labelled)
        }
        // Each row's number beside its seats where most of them are.
        for ((row, inRow) in list.groupBy { it.row }) {
            val y = inRow.groupingBy { it.y }.eachCount().maxBy { it.value }.key
            val h = inRow.first { it.y == y }.h
            rowLabels += RowLabel(row, fx - 8f, y(y) + (h * CELL - ROW_GAP) / 2f)
        }
        for (s in seats.sortedBy { it.box.y }) {
            val last = runs.lastOrNull()
            if (last != null && last.cabin == s.cabin) runs[runs.lastIndex] = Run(s.cabin, last.top, max(last.bottom, s.box.bottom))
            else if (last != null && s.box.y < last.bottom - 0.5f && runs.any { it.cabin == s.cabin }) continue
            else runs += Run(s.cabin, s.box.y, s.box.bottom)
        }
    }

    /**
     * Whether [s] stays in the column of the seat of its letter and cabin in the row ahead, having moved out or in with
     * the walls: where they come in (at the nose, into the tail), the rows of seats by them widen or narrow, each a
     * little further out or in than the one ahead, by about as much as the walls. [s] has to be in a block by the walls
     * ([byTheWalls]); the row ahead is that of the nearest seat of [list] starting in front of [s] over at least a third
     * of the narrower one's cells across; its seat of [s]'s letter and cabin has to overlap [s] as much, and the walls
     * have to come in or go out between the two (at their middles) by at least [WALLS_SHARE] of how far [s] is moved
     * across from it. Rows laid out otherwise (an aisle moved, another number of seats in a block, seats staggered) move
     * further than the walls, or away from them, and start new columns.
     */
    private fun movedWithTheWalls(s: SeatMap.Seat, all: Seats): Boolean {
        if (!narrows) return false
        fun ahead(o: SeatMap.Seat) = o !== s && o.y < s.y && 3 * (minOf(o.x + o.w, s.x + s.w) - maxOf(o.x, s.x)) >= minOf(o.w, s.w)
        val row = all.nearestAhead(s, ::ahead)?.row ?: return false
        val same = all.rows[row]?.firstOrNull { ahead(it) && it.letter == s.letter && it.cabin == s.cabin } ?: return false
        val moved = abs(s.x + s.w / 2f - (same.x + same.w / 2f)) * CELL
        val walls = abs(inset(y(same.y) + same.h * CELL / 2f) - inset(y(s.y) + s.h * CELL / 2f))
        return walls > 0f && walls >= WALLS_SHARE * moved && byTheWalls(s, all)
    }

    /**
     * Whether [s] is in a block of seats by the walls: of its row's seats of [all] side by side with it, each less than
     * [BLOCK_GAP] cells from the next, one is less than [NEAR_WALLS] cells inside the walls' line at its middle.
     */
    private fun byTheWalls(s: SeatMap.Seat, all: Seats): Boolean {
        val row = all.rows.getValue(s.row).sortedBy { it.x }
        var first = row.indexOfFirst { it === s }
        var last = first
        while (first > 0 && row[first].x - (row[first - 1].x + row[first - 1].w) < BLOCK_GAP) first--
        while (last < row.lastIndex && row[last + 1].x - (row[last].x + row[last].w) < BLOCK_GAP) last++
        fun walls(t: SeatMap.Seat) = inset(y(t.y) + t.h * CELL / 2f) / CELL
        val (l, r) = row[first] to row[last]
        return l.x - walls(l) < NEAR_WALLS || cells.width - walls(r) - (r.x + r.w) < NEAR_WALLS
    }

    /**
     * How far each wall has come in at [y]: in the nose, as far as the cabin's front is in it ([noseInset]); where the
     * cabin narrows into the tail, along an airliner's tail curve from [taperTop] (0) to [taperDepth] at the cabin's back,
     * then on into the tail; 0 elsewhere.
     */
    fun inset(y: Float): Float {
        val atNose = noseInset(y)
        val top = taperTop ?: return atNose
        if (y <= top) return atNose
        val t = (y - top) / (cabinEnd - top)
        return max(atNose, if (t <= 1f) taperDepth * (0.45f * t + 0.55f * t * t) else tailInset(y - cabinEnd))
    }

    /** How far each wall is in at [y] in the nose, from its tip (0) to [noseEnd]: a half width of `√(1 − (1 − s)^k)`. */
    private fun noseInset(y: Float): Float {
        val end = noseEnd ?: return 0f
        if (y >= end) return 0f
        val s = (y / end).coerceIn(0f, 1f)
        return fw / 2f * (1f - kotlin.math.sqrt(1.0 - Math.pow(1.0 - s, noseCurve.toDouble())).toFloat())
    }

    /**
     * The nose's tip, how far ahead of the cabin's front, and its curve ([noseInset]'s `k`) for the cabin [front] of the
     * full width at its front and the full width [reach] behind it: the tip `0.95 ×` the [body] ahead, `k` what passes
     * the curve through that width; when that `k` isn't 1.5 to 6, the tip as far ahead (0.3 to 2 × the body) as the
     * nearest `k` of those needs, and the `k` for it (1.2 to 8).
     */
    private fun noseFit(body: Float, front: Float, reach: Float): Pair<Float, Float> {
        val tip = body * 0.95f
        if (front >= 1f || reach <= 0f) return tip to 2f
        val a = kotlin.math.ln(1.0 - front * front)
        fun k(t: Float) = (a / kotlin.math.ln(1.0 - t / (t + reach))).toFloat()
        val k = k(tip)
        if (k in 1.5f..6f) return tip to k
        val s = 1f - Math.pow(1.0 - front * front, 1.0 / k.coerceIn(1.5f, 6f)).toFloat()
        val t = (s * reach / (1f - s)).coerceIn(body * 0.3f, body * 2f)
        return t to k(t).coerceIn(1.2f, 8f)
    }

    /** The tail's flat end, how far in from each wall, when the cabin narrows into it: half way in from the cabin's back. */
    private val tipInset: Float get() = max(fw * 0.22f, taperDepth + (fw / 2f - taperDepth) * 0.5f)

    /**
     * How far each wall has come in [u] behind the cabin's back, over the tail's length ([tail]) to [tipInset]: going on
     * as it came and narrowing faster, or, when it came in fast, slowing down to the end; after a short steep start the
     * tip comes further in (to 4 from the middle at most), so that the tail goes on as steeply as it came, without a bend
     * or straight walls behind the cabin.
     */
    private fun tailInset(u: Float): Float {
        val slope = taperDepth * 1.55f / (cabinEnd - (taperTop ?: cabinEnd)).coerceAtLeast(1f)
        val x = (u / tail).coerceIn(0f, 1f)
        val rest = max(tipInset - taperDepth, min(slope * tail / 2.5f, fw / 2f - 4f - taperDepth))
        val p = slope * tail / rest
        return if (p <= 1f) taperDepth + slope * u + (rest - slope * tail) * x * x
        else taperDepth + rest * (1f - Math.pow((1f - x).toDouble(), min(p, 2.5f).toDouble()).toFloat())
    }

    /** The fuselage's outline where its walls come in: the nose, down the left wall, round the tail, up the right wall. */
    private fun outlineOf(): List<Point> {
        val cx = fx + fw / 2f
        val half = fw / 2f
        val left = mutableListOf<Point>()
        val front = noseEnd
        if (front != null) {
            var y = 0f
            while (y < front) {
                left += Point(fx + noseInset(y), y)
                y += 4f
            }
            left += Point(fx, front)
        } else for (i in 0..16) {
            val a = i / 16.0 * Math.PI / 2.0
            left += Point(cx - half * sin(a).toFloat(), nose * (1f - cos(a).toFloat()))
        }
        val top = taperTop
        if (top == null) {
            // Straight down to the cabin's back, then its usual end: round, or the tail's rounded corners.
            val r = if (roundBack) half else fw * 0.22f
            for (i in 0..16) {
                val a = i / 16.0 * Math.PI / 2.0
                left += Point(fx + r * (1f - cos(a).toFloat()), cabinEnd + tail * sin(a).toFloat())
            }
            if (!roundBack) left += Point(cx, cabinEnd + tail)
            return left + left.dropLast(1).reversed().map { Point(2 * cx - it.x, it.y) }
        }
        var y: Float = top
        left += Point(fx, y)
        while (y < cabinEnd) {
            y = min(y + 4f, cabinEnd)
            left += Point(fx + inset(y), y)
        }
        if (roundBack) {
            val hw = half - taperDepth
            for (i in 1..16) {
                val a = i / 16.0 * Math.PI / 2.0
                left += Point(cx - hw * cos(a).toFloat(), cabinEnd + tail * sin(a).toFloat())
            }
        } else {
            var u = 0f
            while (u < tail) {
                u = min(u + 4f, tail)
                left += Point(fx + tailInset(u), cabinEnd + u)
            }
            left += Point(cx, cabinEnd + tail)
        }
        return left + left.dropLast(1).reversed().map { Point(2 * cx - it.x, it.y) }
    }

    /** [shapes]: each facility's boxes, 1 inside their cells where no box of it joins them. */
    private fun layFacilities() {
        cells.facilities.forEachIndexed { index, f ->
            if (f.boxes.isEmpty()) return@forEachIndexed
            if (f.kind.thin) {
                val rects = f.boxes.map { box(it) }
                shapes += Shape(index, f.kind, rects, rects.first())
                return@forEachIndexed
            }
            val rects = f.boxes.map { b ->
                fun joined(test: (SeatMap.Cells) -> Boolean) = f.boxes.any { it !== b && test(it) }
                val across = { o: SeatMap.Cells -> o.x < b.right && o.right > b.x }
                val down = { o: SeatMap.Cells -> o.y < b.bottom && o.bottom > b.y }
                val r = box(b)
                val l = if (joined { it.right == b.x && down(it) }) 0f else 1f
                val rt = if (joined { it.x == b.right && down(it) }) 0f else 1f
                val t = if (joined { it.bottom == b.y && across(it) }) 0f else 1f
                val bt = if (joined { it.y == b.bottom && across(it) }) 0f else 1f
                Box(r.x + l, r.y + t, r.w - l - rt, r.h - t - bt)
            }
            val shape = Shape(index, f.kind, rects, rects.first())
            val bounds = shape.bounds
            // One box when they make a rectangle: they meet without overlapping, so their room adds up to its.
            val whole = kotlin.math.abs(f.boxes.sumOf { it.w * it.h } - f.boxes.let { bs -> (bs.maxOf { it.right } - bs.minOf { it.x }) * (bs.maxOf { it.bottom } - bs.minOf { it.y }) }) == 0
            val cx = bounds.x + bounds.w / 2f
            val cy = bounds.y + bounds.h / 2f
            // The pictogram in the middle when it fits in the shape there (its corners 8 out), else in the box inside the
            // shape where it is biggest.
            fun inside(x: Float, y: Float) = rects.any { it.contains(x, y) }
            val fits = listOf(-8f, 8f).all { dx -> listOf(-8f, 8f).all { dy -> inside(cx + dx, cy + dy) } }
            val box = if (whole || fits) bounds else biggest(rects)
            // Within the walls where they come in, so that a shape cut along a wall shows its pictogram whole.
            val iy = box.y + box.h / 2f
            val inLeft = max(box.x, fx + inset(iy) + WALL)
            val inRight = min(box.right, fx + fw - inset(iy) - WALL)
            val icon = if (inRight - inLeft >= 12f) Box(inLeft, box.y, inRight - inLeft, box.h) else box
            shapes += Shape(index, f.kind, if (whole) listOf(bounds) else rects, icon)
        }
    }

    /**
     * The box inside [rects] (a shape's, meeting where they join) where a pictogram is biggest ([iconSizeIn]), the
     * roomiest of those: e.g. the upright of an L whose foot is too low for one, or a U's bar.
     */
    private fun biggest(rects: List<Box>): Box {
        // The shape's edges across and down (those less than half a dp apart as one), and which of the cells between
        // them it covers.
        fun edges(at: List<Float>): List<Float> = at.sorted().fold(mutableListOf<Float>()) { out, v ->
            if (out.isEmpty() || v - out.last() >= 0.5f) out += v
            out
        }
        val xs = edges(rects.flatMap { listOf(it.x, it.right) })
        val ys = edges(rects.flatMap { listOf(it.y, it.bottom) })
        val covered = Array(max(xs.size - 1, 0)) { i ->
            BooleanArray(max(ys.size - 1, 0)) { j -> rects.any { it.contains((xs[i] + xs[i + 1]) / 2f, (ys[j] + ys[j + 1]) / 2f) } }
        }
        // From each covered cell, each box of covered cells reaching right, as far down as all its columns go.
        var best = rects.first()
        var bestSize = iconSizeIn(best.w, best.h)
        for (i in covered.indices) for (j in covered[i].indices) {
            var down = ys.size - 2
            for (k in i until covered.size) {
                if (!covered[k][j]) break
                var l = j
                while (l < down && covered[k][l + 1]) l++
                down = l
                val box = Box(xs[i], ys[j], xs[k + 1] - xs[i], ys[l + 1] - ys[j])
                val size = iconSizeIn(box.w, box.h)
                if (size > bestSize || (size == bestSize && box.w * box.h > best.w * best.h)) {
                    best = box
                    bestSize = size
                }
            }
        }
        return best
    }

    /** The fuselage's outline: the nose a half ellipse [nose] long, the tail tapering (or the back rounding) over [tail]. */
    val body: Box get() = Box(fx, 0f, fw, cabinEnd + tail)

    /** Where the windows run, down both walls. */
    val windowTop: Float get() = nose * 0.75f

    /** The middle of the cockpit windows. */
    val cockpitY: Float get() = nose * 0.42f

    /** The cell at [x], [y] (in dp), when it is one of the deck's. */
    fun cellAt(x: Float, y: Float): Pair<Int, Int>? {
        val cx = floor((x - fx) / CELL).toInt()
        val cy = floor((y - nose) / CELL).toInt()
        return if (cx in 0 until cells.width && cy in 0 until cells.length) cx to cy else null
    }

    /** The seat at [x], [y], if any: the one drawn there (turned), else the one whose cells are there. */
    fun seatAt(x: Float, y: Float): Seat? = seats.firstOrNull { s ->
        val b = s.box
        val a = Math.toRadians(-s.turn.toDouble())
        val dx = x - (b.x + b.w / 2f)
        val dy = y - (b.y + b.h / 2f)
        val u = (dx * kotlin.math.cos(a) - dy * kotlin.math.sin(a)).toFloat()
        val v = (dx * kotlin.math.sin(a) + dy * kotlin.math.cos(a)).toFloat()
        kotlin.math.abs(u) <= b.w / 2f && kotlin.math.abs(v) <= b.h / 2f
    } ?: seats.firstOrNull { it.cells.contains(x, y) }

    /** The facility (by index in the deck's) drawn at [x], [y], if any. */
    fun facilityAt(x: Float, y: Float): Int? =
        shapes.lastOrNull { s -> s.rects.any { r -> if (r.w == 0f || r.h == 0f) Box(r.x - 4f, r.y - 4f, r.w + 8f, r.h + 8f).contains(x, y) else r.contains(x, y) } }?.index

    /**
     * Where door [d] is drawn: the middle of a bar [DOOR_BAR] wide with round ends, from 2 inside each of its ends, on
     * its wall's line and outside it (following the wall where it comes in), so that it covers nothing in the cabin: a
     * point every 2 front to back (one for a door too short for a line).
     */
    fun doorBar(d: Door): List<Point> {
        fun x(y: Float) = if (d.right) fx + fw - inset(y) + DOOR_BAR / 2f else fx + inset(y) - DOOR_BAR / 2f
        val middle = d.y + d.h / 2f
        val top = min(d.y + 2f + DOOR_BAR / 2f, middle)
        val bottom = max(d.y + d.h - 2f - DOOR_BAR / 2f, middle)
        val points = mutableListOf(Point(x(top), top))
        var y = top
        while (y < bottom) {
            y = min(y + 2f, bottom)
            points += Point(x(y), y)
        }
        return points
    }

    companion object {
        /** A seat cushion's room in its cells: across (half at each side), and behind it. */
        const val GAP = 2f
        const val ROW_GAP = 5f

        /** How many dp a metre of a type's real length is ([SeatMaps.Shape.tailLength]): an economy row's 25 for its 0.78 m. */
        const val DP_PER_M = 32f

        /**
         * How much of a seat's move across, at least, the walls come in or go out between it and the seat of its letter
         * in the row ahead where it stays in that one's column ([movedWithTheWalls]).
         */
        const val WALLS_SHARE = 0.4f

        /** Cells between two seats side by side, fewer than which they are in one block ([byTheWalls]); an aisle is wider. */
        const val BLOCK_GAP = 20

        /** Cells inside the walls' line, fewer than which a block of seats is by the walls ([byTheWalls]): no room for an aisle. */
        const val NEAR_WALLS = 50

        /** The deck an aircraft of [typeCode] (ICAO) has its cockpit on: a 747's upper deck, else the main deck (an A380's too). */
        fun cockpitDeck(typeCode: String): Int =
            if (typeCode.trim().uppercase(Locale.ROOT).startsWith("B74")) SeatMap.UPPER else SeatMap.MAIN

        /** Where a facility's pictogram keeps clear of the walls. */
        const val WALL = 4f

        /** How wide an exit door is drawn ([doorBar]). */
        const val DOOR_BAR = 4f

        /** A facility's pictogram at its biggest, and the smallest drawn. */
        const val ICON = 16f
        const val MIN_ICON = 6f

        /**
         * How big a facility's pictogram is in a box [w] × [h]: with 4 above and below it and 3 at each side, [ICON] at
         * most; where that leaves less than 8, three quarters of the box's narrower side, up to 8; 0 (none) under
         * [MIN_ICON].
         */
        fun iconSizeIn(w: Float, h: Float): Float {
            val roomy = min(ICON, min(h - 8f, w - 6f))
            val size = if (roomy >= 8f) roomy else min(8f, min(w, h) * 0.75f)
            return if (size >= MIN_ICON) size else 0f
        }

        /**
         * Where something left of the fuselage from [top] to [bottom] (an exit sign) ends: at [right], or 3 left of the
         * [boxes] there it would meet (the row numbers).
         */
        fun leftOf(boxes: List<Box>, right: Float, top: Float, bottom: Float): Float =
            boxes.filter { it.y < bottom && it.bottom > top }.fold(right) { end, b -> min(end, b.x - 3f) }
    }
}
