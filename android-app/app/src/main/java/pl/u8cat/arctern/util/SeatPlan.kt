package pl.u8cat.arctern.util

import pl.u8cat.arctern.data.SeatMap
import kotlin.math.max
import kotlin.math.min

/**
 * Where everything of [map]'s [deck] goes when it is drawn as the aircraft from above, nose up, [width] wide (in dp;
 * the frame the wings run out of). The fuselage is as wide as the deck's widest row, or its type's usual economy row
 * there ([typeCode], [SeatMaps.usualRow]) when that is wider, and centred; each row's seats spread
 * across it by blocks, seats of roomier cabins growing (up to a size by cabin) and aisles widening so that the outer
 * seats sit by the walls; the lines of a place stand across the cabin before their row, each item over the seats and
 * aisles of the row behind it (to the wall at either end), with exit doors in the walls; the wings spread from the rows
 * the wing spans, swept back, and the tailplane behind the cabin. An upper deck ends round behind its cabin, without a
 * tail. With [rowGaps], skipped row numbers get a labelled space ("No row 13").
 */
class SeatPlan(val map: SeatMap, val width: Float, rowGaps: Boolean = false, val deck: Int = SeatMap.MAIN, typeCode: String = "") {
    class Box(val x: Float, val y: Float, val w: Float, val h: Float) {
        val right: Float get() = x + w
        val bottom: Float get() = y + h
        fun contains(px: Float, py: Float) = px >= x && px <= right && py >= y && py <= bottom
    }

    /** From [left] to [right] across. */
    class Span(val left: Float, val right: Float)

    class Seat(val row: Int, val letter: Char, val cabin: Char, val box: Box, val labelled: Boolean) {
        val id: String get() = SeatMap.seat(row, letter)
    }

    /** A row's number, right-aligned at [right], centred on [centerY]. */
    class RowLabel(val row: Int, val right: Float, val centerY: Float)

    /** An item of a line, over units [from] to [to]. */
    class ItemBox(val kind: SeatMap.Kind, val from: Int, val to: Int, val box: Box)

    /** An exit door in the [left] or right wall beside a seat of [row], from [y], [h] high. */
    class Door(val row: Int, val left: Boolean, val y: Float, val h: Float)

    /** A line of a place, from [y], [h] high: its items and doors. */
    class LineBox(val y: Float, val h: Float, val doorLeft: Boolean, val doorRight: Boolean, val items: List<ItemBox>)

    /** The place [before] a row (or the front or back), from [top] to [bottom]: its lines across [units]. */
    class PlaceBox(val before: Int, val top: Float, val bottom: Float, val lines: List<LineBox>, val units: List<Span>)

    /** Where a place can be [before] a row (or at the front or back): tapped between [top] and [bottom], marked at [lineY]. */
    class Spot(val before: Int, val top: Float, val bottom: Float, val lineY: Float)

    /** Section [index] of the map, its rows from [top] to [bottom]. */
    class SectionBox(val index: Int, val top: Float, val bottom: Float)

    /** Rows of one cabin together, from [top] to [bottom]. */
    class Run(val cabin: Char, val top: Float, val bottom: Float)

    /** Row numbers [from] to [to] skipped, labelled at [y]. */
    class Skip(val from: Int, val to: Int, val y: Float)

    class Point(val x: Float, val y: Float)

    /** A section's seats across: their size, and each unit's span ([SeatMap.Section.units]: seats and aisles). */
    private class Across(val w: Float, val h: Float, val units: List<Span>)

    val fw: Float
    val fx: Float
    val nose: Float
    val tail: Float

    /** Whether the fuselage ends round behind the cabin (an upper deck) rather than in a tail. */
    val roundBack: Boolean = deck != SeatMap.MAIN

    /** Where the cabin ends; the tail follows. */
    val cabinEnd: Float
    val height: Float
    val seats = mutableListOf<Seat>()
    val rowLabels = mutableListOf<RowLabel>()
    val placed = mutableListOf<PlaceBox>()

    /**
     * What stands in seats' places ([SeatMap.taken]): neighbouring places of one kind in a block of seats as one item,
     * and the same across rows in a run of rows with nothing between them. A side table is its own item, as long as a
     * seat, reaching under the seat beside it ([TABLE_REACH]) on either side so that the two join, as a seat's console.
     */
    val standing = mutableListOf<ItemBox>()

    /** Exit doors beside seats ([SeatMap.Mark.EXIT]), in the wall beside each, as long as the seat. */
    val doors = mutableListOf<Door>()
    val spots = mutableListOf<Spot>()
    val sections = mutableListOf<SectionBox>()
    val runs = mutableListOf<Run>()
    val skips = mutableListOf<Skip>()

    /** The wings and their flaps (left wing, right wing, left flap, right flap); none without a wing. */
    val wings: List<List<Point>>

    /** The tailplane's halves; none on an upper deck. */
    val tailplane: List<List<Point>>
    private val rowTop = HashMap<Int, Float>()
    private val rowBottom = HashMap<Int, Float>()

    init {
        val secs = map.sections.withIndex().filter { it.value.deck == deck }.sortedBy { it.value.first }
        val usual = SeatMaps.usualRow(typeCode, deck)?.let { sectionWidth(SeatMap.Section('Y', 1, 1, it)) }
        fw = (listOfNotNull(secs.maxOfOrNull { sectionWidth(it.value) }, usual).maxOrNull() ?: 120f) + 2 * SIDE
        fx = (width - fw) / 2f
        val body = min(fw, 200f)
        nose = body * 0.95f
        tail = if (roundBack) body * 0.45f else body * 1.25f
        val across = secs.associate { it.index to across(it.value) }
        var y = nose
        val first = secs.firstOrNull()?.value?.first
        val frontTop = y
        val front = layPlace(SeatMap.FRONT, y, secs.firstOrNull()?.let { across[it.index] })
        y = (front ?: y) + 8f
        spots += Spot(SeatMap.FRONT, frontTop - 12f, y - 2f, if (front != null) (frontTop + front) / 2f else frontTop + (y - frontTop) / 2f - 4f)
        var previous: Int? = null
        for ((k, s) in secs) {
            val a = across.getValue(k)
            val top = y
            // Each column lettered on its first seat there is.
            val lettered = s.letters.filter { it != ' ' }.associateWith { l -> (s.first..s.last).firstOrNull { map.hasSeat(it, l) } }
            // Blocks half a row back ([SeatMap.Section.halfBack]): their seats, and what stands in their places, that much lower.
            val half = (a.h + ROW_GAP) / 2f
            var block = 0
            val back = s.units.map { l -> if (l == null) { block++; false } else block in s.halfBack }
            fun off(u: Int) = if (back[u]) half else 0f
            val open = LinkedHashMap<Triple<SeatMap.Kind, Int, Int>, Float>()
            var lastBottom = y
            fun close(keep: Set<Triple<SeatMap.Kind, Int, Int>> = emptySet()) {
                for ((key, from) in open.entries.toList()) {
                    if (key in keep) continue
                    val left = a.units[key.second].left
                    standing += ItemBox(key.first, key.second, key.third, Box(left, from + off(key.second), a.units[key.third].right - left, lastBottom - from))
                    open.remove(key)
                }
            }
            for (r in s.first..s.last) {
                if (r != first) {
                    val gapTop = y - ROW_GAP
                    if (rowGaps && previous != null && r > previous + 1) {
                        skips += Skip(previous + 1, r - 1, y)
                        y += SKIP
                    }
                    // A place inside a run with blocks half a row back stands clear of them.
                    if (r != s.first && s.halfBack.isNotEmpty() && map.place(deck, r) != null) y += half
                    val placeTop = y
                    val bottom = layPlace(r, y, a)
                    if (bottom != null) {
                        y = bottom + ROW_GAP
                        close()
                    }
                    val lineY = when {
                        bottom != null -> (placeTop + bottom) / 2f
                        y - gapTop > ROW_GAP + 1f -> gapTop + (y - gapTop) / 2f
                        else -> gapTop + 1f
                    }
                    spots += Spot(r, gapTop - 4f, y + 2f, lineY)
                }
                val units = s.units
                a.units.forEachIndexed { u, span ->
                    units[u]?.let { l ->
                        seats += Seat(r, l, s.cabin, Box(span.left, y + off(u), a.w, a.h), labelled = r == lettered[l])
                        if ((u == 0 || u == units.lastIndex) && SeatMap.Mark.EXIT in map.marksOf(SeatMap.seat(r, l))) doors += Door(r, u == 0, y + off(u), a.h)
                    }
                }
                // What stands in this row's seats' places, by kind over neighbouring seats of a block; a side table
                // alone, joined to the seat beside it.
                fun seatAt(i: Int) = i in units.indices && units[i]?.let { map.hasSeat(r, it) } == true
                val here = mutableListOf<Triple<SeatMap.Kind, Int, Int>>()
                var u = 0
                while (u < units.size) {
                    val kind = units[u]?.let { map.taken[SeatMap.seat(r, it)] }
                    if (kind == null) { u++; continue }
                    if (kind == SeatMap.Kind.TABLE) {
                        val left = if (seatAt(u - 1)) a.units[u - 1].right - TABLE_REACH else a.units[u].left
                        val right = if (seatAt(u + 1)) a.units[u + 1].left + TABLE_REACH else a.units[u].right
                        standing += ItemBox(kind, u, u, Box(left, y + off(u), right - left, a.h))
                        u++
                        continue
                    }
                    var v = u
                    while (v + 1 < units.size && units[v + 1]?.let { map.taken[SeatMap.seat(r, it)] } == kind) v++
                    here += Triple(kind, u, v)
                    u = v + 1
                }
                close(here.toSet())
                for (key in here) open.getOrPut(key) { y }
                rowLabels += RowLabel(r, fx - 8f, y + a.h / 2f)
                rowTop[r] = y
                rowBottom[r] = y + a.h
                lastBottom = y + a.h
                y += a.h + ROW_GAP
                previous = r
            }
            close()
            if (s.halfBack.isNotEmpty()) y += half
            val end = y - ROW_GAP
            sections += SectionBox(k, top, end)
            val last = runs.lastOrNull()
            if (last != null && last.cabin == s.cabin) runs[runs.lastIndex] = Run(s.cabin, last.top, end)
            else runs += Run(s.cabin, top, end)
        }
        val backTop = y
        y += 4f
        val back = layPlace(SeatMap.BACK, y, secs.lastOrNull()?.let { across[it.index] })
        y = (back ?: y) + 8f
        spots += Spot(SeatMap.BACK, backTop - ROW_GAP + 2f, y + 12f, if (back != null) (backTop + 4f + back) / 2f else backTop + (y - backTop) / 2f)
        cabinEnd = y
        val total = y + tail
        height = total + 4f

        // Wings swept as an airliner's: the leading edge curves out of the body, then moves back about half a dp for each
        // dp out; the trailing edge sweeps back a little; both run off the frame, the span being far wider than the
        // drawing. The flaps follow the trailing edge.
        val wing = map.wingOf(deck)?.let { range ->
            val inside = rowTop.keys.filter { it in range }
            if (inside.isEmpty()) null else inside.min() to inside.max()
        }
        wings = if (wing == null) emptyList() else {
            val wy = rowTop.getValue(wing.first) - 16f
            val c = rowBottom.getValue(wing.second) - wy + 6f
            val span = fx + 6f
            val te = span * 0.25f
            val leTip = 23f + (span - 26f) * 0.55f
            val flap = c * 0.14f
            fun teL(x: Float) = c + (span - x) / span * te
            fun teR(x: Float) = c + x / span * te
            fun at(left: Float, pts: List<Pair<Float, Float>>) = pts.map { (px, py) -> Point(left + px, wy + py) }
            val right = width - span
            listOf(
                at(0f, listOf(span to 0f, span - 6f to 2f, span - 10f to 10f, span - 16f to 17f, span - 26f to 23f, 0f to leTip, 0f to c + te, span to c)),
                at(right, listOf(0f to 0f, 6f to 2f, 10f to 10f, 16f to 17f, 26f to 23f, span to leTip, span to c + te, 0f to c)),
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
     * [s]'s seats across the fuselage: wider than their cabin's size when there is room (up to [MAX_WIDTHS]), a little
     * longer with it, the rest of the room going to the aisles; a row of one block stays in the middle.
     */
    private fun across(s: SeatMap.Section): Across {
        val (w0, h0) = size(s.cabin)
        val blocks = s.blocks
        val n = s.across
        val gaps = blocks.sumOf { it.length - 1 } * GAP
        val aisles = blocks.size - 1
        val room = fw - 2 * SIDE
        val w = max(w0, min((room - gaps - aisles * AISLE) / n, MAX_WIDTHS[s.cabin] ?: w0))
        val h = h0 + (w - w0) * GROW_LENGTH
        val aisle = if (aisles > 0) max(AISLE, (room - gaps - n * w) / aisles) else 0f
        var x = if (aisles > 0) fx + SIDE else fx + (fw - n * w - gaps) / 2f
        val units = mutableListOf<Span>()
        blocks.forEachIndexed { i, block ->
            if (i > 0) {
                units += Span(x, x + aisle)
                x += aisle
            }
            block.forEachIndexed { j, _ ->
                units += Span(x, x + w)
                x += w + if (j < block.lastIndex) GAP else 0f
            }
        }
        return Across(w, h, units)
    }

    /** Lays out the place [before] a row from [top], across [a]'s units; gives where it ends, or null without one. */
    private fun layPlace(before: Int, top: Float, a: Across?): Float? {
        val p = map.place(deck, before) ?: return null
        val units = a?.units.orEmpty()
        var y = top + LINE_PAD
        val lines = p.lines.map { line ->
            val h = lineHeight(line)
            val items = line.items.mapNotNull { item ->
                if (item.from >= units.size) return@mapNotNull null
                val to = min(item.to, units.lastIndex)
                var left = units[item.from].left
                var right = units[to].right
                if (item.kind.monument) {
                    if (item.from == 0) left = fx + WALL
                    if (to == units.lastIndex) right = fx + fw - WALL
                }
                ItemBox(item.kind, item.from, to, Box(left + 1f, y + 1.5f, right - left - 2f, h - 3f))
            }
            LineBox(y, h, line.doorLeft, line.doorRight, items).also { y += h }
        }
        y += LINE_PAD
        placed += PlaceBox(before, top, y, lines, units)
        return y
    }

    /** The fuselage's outline: the nose a half ellipse [nose] long, the tail tapering (or the back rounding) over [tail]. */
    val body: Box get() = Box(fx, 0f, fw, cabinEnd + tail)

    /** Where the windows run, down both walls. */
    val windowTop: Float get() = nose * 0.75f

    /** The middle of the cockpit windows. */
    val cockpitY: Float get() = nose * 0.42f

    fun rowTop(row: Int): Float? = rowTop[row]
    fun rowBottom(row: Int): Float? = rowBottom[row]

    /** The seat at [x], [y], if any. */
    fun seatAt(x: Float, y: Float): Seat? = seats.firstOrNull { it.box.contains(x, y) }

    /** The section whose rows are at [x], [y], if any. */
    fun sectionAt(x: Float, y: Float): Int? =
        if (x < fx - 6f || x > fx + fw + 6f) null else sections.firstOrNull { y >= it.top - 4f && y <= it.bottom + 4f }?.index

    /** The place drawn at [x], [y], if any. */
    fun placedAt(x: Float, y: Float): PlaceBox? =
        if (x < fx - 50f || x > fx + fw + 50f) null else placed.firstOrNull { y >= it.top && y <= it.bottom }

    /** The spot for a place nearest [y], within reach. */
    fun spotAt(x: Float, y: Float): Spot? =
        if (x < fx - 50f || x > fx + fw + 50f) null else spots.filter { y >= it.top && y <= it.bottom }.minByOrNull { kotlin.math.abs(it.lineY - y) }

    companion object {
        /** Seat width and length by cabin, at least. */
        val SIZES = mapOf('F' to (34f to 36f), 'C' to (28f to 30f), 'W' to (22f to 24f), 'Y' to (18f to 20f))

        /** How wide a cabin's seats grow when its rows have room. */
        val MAX_WIDTHS = mapOf('F' to 52f, 'C' to 44f, 'W' to 28f, 'Y' to 22f)

        /** How much longer a seat gets for each dp it grows wider. */
        const val GROW_LENGTH = 0.6f
        const val GAP = 3f
        const val AISLE = 16f
        const val ROW_GAP = 5f

        /** How far a side table reaches under the seat beside it, drawn over it, so that the two join. */
        const val TABLE_REACH = 3f

        /** Room between the walls and the widest row. */
        const val SIDE = 18f

        /** Where an item standing at either end of a line meets the wall. */
        const val WALL = 7f

        /** Lines' heights: with a monument, with doors only, with bassinets only, and empty. */
        const val LINE = 30f
        const val DOOR_LINE = 22f
        const val BASSINET_LINE = 18f
        const val EMPTY_LINE = 12f
        const val LINE_PAD = 3f
        const val SKIP = 28f

        fun size(cabin: Char): Pair<Float, Float> = SIZES[cabin] ?: SIZES.getValue('Y')

        fun lineHeight(line: SeatMap.Line): Float = when {
            line.items.any { it.kind.monument } -> LINE
            line.doors -> DOOR_LINE
            line.items.isNotEmpty() -> BASSINET_LINE
            else -> EMPTY_LINE
        }

        /** A section's rows at their cabin's seat size, aisles at their least. */
        fun sectionWidth(s: SeatMap.Section): Float {
            val sw = size(s.cabin).first
            val blocks = s.blocks
            return blocks.sumOf { (it.length * sw + (it.length - 1) * GAP).toDouble() }.toFloat() + (blocks.size - 1) * AISLE
        }
    }
}
