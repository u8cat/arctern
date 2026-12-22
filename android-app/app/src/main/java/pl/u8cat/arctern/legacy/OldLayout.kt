package pl.u8cat.arctern.legacy

import pl.u8cat.arctern.util.SeatMaps
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

/**
 * Where an old map's ([OldSeatMap]) [deck] put everything, laid out as such maps were drawn but on today's grid
 * ([CELL], 1 cm), so that [Regrid] can keep it: seats in whole cells (by cabin, wider where a row has room, one size for
 * a cabin on the deck), aisles of whole cells, no gaps; the fuselage as wide as its type's cabin (or its widest row); a
 * place's lines 1 m deep with a lavatory, galley or the like, 80 cm with doors, 40 cm with bassinets or empty, none with
 * partitions or curtains only; half a row and extra legroom rounded to cells; where the walls come in (as its type's, or
 * its taper), the outer blocks moved in by whole cells. Positions are in dp from the cabin's front ([nose]) and the
 * fuselage's left wall ([fx]).
 */
class OldLayout(val map: OldSeatMap, val deck: Int = OldSeatMap.MAIN, typeCode: String = "") {
    private val width = 0f
    private val rowGaps = false

    class Box(val x: Float, val y: Float, val w: Float, val h: Float) {
        val right: Float get() = x + w
        val bottom: Float get() = y + h
        fun contains(px: Float, py: Float) = px >= x && px <= right && py >= y && py <= bottom
    }

    /** From [left] to [right] across. */
    class Span(val left: Float, val right: Float)

    /** A seat in [box], turned [turn] degrees clockwise when drawn (toward an aisle; 180 facing backward). */
    class Seat(val row: Int, val letter: Char, val cabin: Char, val box: Box, val labelled: Boolean, val turn: Float = 0f) {
        val id: String get() = OldSeatMap.seat(row, letter)
    }

    /** A row's number, right-aligned at [right], centred on [centerY]. */
    class RowLabel(val row: Int, val right: Float, val centerY: Float)

    /**
     * A facility as drawn ([OldSeatMap.facilities] [index]; a part of it when its spots here don't all join up): its spots'
     * boxes ([rects]: a square's 1 inside its line and unit where nothing of it joins, all reaching halfway to the
     * spots of it they join, so that they meet; one box when they make a rectangle), its pictogram in [icon].
     */
    class Shape(val index: Int, val kind: OldSeatMap.Kind, val rects: List<Box>, val icon: Box, val front: Boolean = false) {
        val bounds: Box get() = Box(rects.minOf { it.x }, rects.minOf { it.y }, rects.maxOf { it.right } - rects.minOf { it.x }, rects.maxOf { it.bottom } - rects.minOf { it.y })
    }

    /** An exit door in the [left] or right wall beside a seat of [row], from [y], [h] high. */
    class Door(val row: Int, val left: Boolean, val y: Float, val h: Float)

    /** A line of a place, from [y], [h] high, and its doors. */
    class LineBox(val y: Float, val h: Float, val doorLeft: Boolean, val doorRight: Boolean)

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

    /** A section's seats across: their size, and each unit's span ([OldSeatMap.Section.units]: seats and aisles). */
    private class Across(val w: Float, val h: Float, val units: List<Span>)

    val fw: Float
    val fx: Float
    val nose: Float
    val tail: Float

    /** Whether the fuselage ends round behind the cabin (an upper deck) rather than in a tail. */
    val roundBack: Boolean = deck != OldSeatMap.MAIN

    /** Where the cabin ends; the tail follows. */
    val cabinEnd: Float
    val height: Float

    /** Where the cabin starts narrowing into the tail; null when it doesn't. */
    val taperTop: Float?

    /** How far each wall has come in at the cabin's back where it narrows. */
    private val taperDepth: Float

    /** Where the walls reach the full width behind the nose, when the cabin's front is in the nose (its type's); null when it isn't. */
    val noseEnd: Float?

    /** The nose's curve ([noseInset]): the larger, the blunter. */
    private val noseCurve: Float

    /** Whether the walls come in anywhere: where the cabin narrows into the tail, or at its front in the nose. */
    val narrows: Boolean get() = taperTop != null || noseEnd != null


    /** Each section's seats across, by its index in the map. */
    private val acrossOf = HashMap<Int, Across>()
    val seats = mutableListOf<Seat>()
    val rowLabels = mutableListOf<RowLabel>()
    val placed = mutableListOf<PlaceBox>()

    /**
     * What stands on this deck ([OldSeatMap.facilities]), each one shape over its spots. A side table, as long as a seat,
     * reaches under the seat beside it in its row ([TABLE_REACH]) on either side so that the two join, as a seat's console.
     */
    val shapes = mutableListOf<Shape>()

    /** Exit doors beside seats ([OldSeatMap.Mark.EXIT]), in the wall beside each, as long as the seat. */
    val doors = mutableListOf<Door>()
    val spots = mutableListOf<Spot>()
    val sections = mutableListOf<SectionBox>()
    val runs = mutableListOf<Run>()
    val skips = mutableListOf<Skip>()

    private val rowTop = HashMap<Int, Float>()

    /** Each seat's box, by seat ("14E"). */
    private val seatBoxes = HashMap<String, Box>()
    private val rowBottom = HashMap<Int, Float>()

    init {
        val secs = map.sections.withIndex().filter { it.value.deck == deck }.sortedBy { it.value.first }
        // As wide as the type's cabin, or as the widest row and a cell at each side when that is wider.
        val real = SeatMaps.cabinWidth(typeCode.ifBlank { map.typeCode }, deck)?.let { it * CELL }
        val usual = SeatMaps.usualRow(typeCode.ifBlank { map.typeCode }, deck)?.let { sectionWidth(OldSeatMap.Section('Y', 1, 1, it)) + 2 * SIDE }
        fw = listOfNotNull((secs.maxOfOrNull { sectionWidth(it.value) } ?: 120f) + 2 * SIDE, real ?: usual).max()
        fx = (width - fw) / 2f
        val body = min(fw, 200f)
        nose = body * 0.95f
        tail = if (roundBack) body * 0.45f else body * 1.25f
        // A cabin's seats are one size on the deck: as its rows with the least room let them grow.
        val grown = secs.groupBy { it.value.cabin }.mapValues { (_, list) -> list.minOf { across(it.value).w } }
        val across = secs.associate { it.index to across(it.value, grown.getValue(it.value.cabin)) }
        acrossOf.putAll(across)
        var y = nose
        val first = secs.firstOrNull()?.value?.first
        val frontTop = y
        val front = layPlace(OldSeatMap.FRONT, y, secs.firstOrNull()?.let { across[it.index] })
        y = front ?: y
        spots += Spot(OldSeatMap.FRONT, frontTop - 12f, y - 2f, if (front != null) (frontTop + front) / 2f else frontTop + (y - frontTop) / 2f - 4f)
        var previous: Int? = null
        for ((k, s) in secs) {
            val a = across.getValue(k)
            val top = y
            // Each column lettered on its first seat there is, unless the run ahead (of its cabin, maybe past skipped row
            // numbers) has it in the same place: in a block of as many seats, as many from its start.
            val ahead = secs.lastOrNull { it.value.last < s.first }?.value?.takeIf { it.cabin == s.cabin }
            fun placeOf(t: OldSeatMap.Section, l: Char) = t.blocks.withIndex().firstOrNull { l in it.value }?.let { Triple(it.index, it.value.length, it.value.indexOf(l)) }
            val lettered = s.letters.filter { it != ' ' }.filter { l -> ahead == null || placeOf(ahead, l) != placeOf(s, l) }
                .associateWith { l -> (s.first..s.last).firstOrNull { map.hasSeat(it, l) } }
            // Blocks half a row back ([OldSeatMap.Section.halfBack]): their seats, and what stands in their places, that much lower.
            val half = snap((a.h + ROW_GAP) / 2f)
            var block = 0
            val back = s.units.map { l -> if (l == null) { block++; false } else block in s.halfBack }
            fun off(u: Int) = if (back[u]) half else 0f

            /**
             * Whether the place [before] a row, right behind [row], has to stand clear of the half-back blocks' places in
             * [row]: a seat stands in one, or a facility does and another one stands under it in the place's lines beside
             * the half row (those starting within it), across the place's [units].
             */
            fun heldBack(row: Int, before: Int, units: List<Span>): Boolean {
                val p = map.place(deck, before) ?: return false
                for (u in s.units.indices) {
                    val l = s.units[u] ?: continue
                    if (!back[u]) continue
                    if (map.hasSeat(row, l)) return true
                    val f = map.facilityAt(OldSeatMap.Spot.Seat(OldSeatMap.seat(row, l))) ?: continue
                    val span = a.units[u]
                    val under = units.indices.filter { v -> units[v].left < span.right - 0.5f && units[v].right > span.left + 0.5f }
                    var lineTop = LINE_PAD
                    for ((i, line) in p.lines.withIndex()) {
                        if (lineTop >= half) break
                        if (under.any { v -> map.facilityAt(OldSeatMap.Spot.Square(deck, before, i, v)).let { it != null && it != f } }) return true
                        lineTop += lineHeight(line, units.indices.mapNotNull { map.kindAt(deck, before, i, it) })
                    }
                }
                return false
            }
            for (r in s.first..s.last) {
                if (r != first) {
                    val gapTop = y - ROW_GAP
                    if (rowGaps && previous != null && r > previous + 1) {
                        skips += Skip(previous + 1, r - 1, y)
                        y += SKIP
                    }
                    // A place inside a run with blocks half a row back stands clear of their seats in the row ahead; when
                    // they have none there, it starts right behind the other blocks, what stands in their places beside
                    // it, unless something else of the place would stand under that ([heldBack]).
                    if (r != s.first && s.halfBack.isNotEmpty() && map.place(deck, r) != null && heldBack(previous ?: (r - 1), r, a.units)) y += half
                    val placeTop = y
                    val bottom = layPlace(r, y, a)
                    if (bottom != null) y = bottom + ROW_GAP
                    val lineY = when {
                        bottom != null -> (placeTop + bottom) / 2f
                        y - gapTop > ROW_GAP + 1f -> gapTop + (y - gapTop) / 2f
                        else -> gapTop + 1f
                    }
                    spots += Spot(r, gapTop - 4f, y + 2f, lineY)
                }
                // Extra legroom in front of the row.
                map.legroom[r]?.let { y += snap(it * (a.h + ROW_GAP)) }
                val units = s.units
                a.units.forEachIndexed { u, span ->
                    units[u]?.let { l ->
                        val turn = turnOf(s, u, OldSeatMap.Mark.FACES_BACK in map.marksOf(OldSeatMap.seat(r, l)))
                        seats += Seat(r, l, s.cabin, Box(span.left, y + off(u), a.w, a.h), labelled = r == lettered[l], turn = turn).also { seatBoxes[it.id] = it.box }
                        if ((u == 0 || u == units.lastIndex) && OldSeatMap.Mark.EXIT in map.marksOf(OldSeatMap.seat(r, l))) doors += Door(r, u == 0, y + off(u), a.h)
                    }
                }
                rowLabels += RowLabel(r, fx - 8f, y + a.h / 2f)
                rowTop[r] = y
                rowBottom[r] = y + a.h
                y += a.h + ROW_GAP
                previous = r
            }
            // The run ends clear of its half-back blocks too, except before a place right behind it (no row numbers
            // labelled skipped between) when they have no seat in its last row, as above; and before a run of rows right
            // behind it whose seats under its half-back blocks are half a row back as much (a row of fewer seats there).
            val following = secs.firstOrNull { it.value.first > s.last }
            val next = following?.value?.first
            val placeNext = if (next == null) map.place(deck, OldSeatMap.BACK) != null else map.place(deck, next) != null && !(rowGaps && next > s.last + 1)
            val nextUnits = following?.let { across.getValue(it.index).units } ?: a.units
            val flush = following != null && next != null && !placeNext && !(rowGaps && next > s.last + 1) && run {
                val n = following.value
                val na = across.getValue(following.index)
                var nb = 0
                val nBack = n.units.map { l -> if (l == null) { nb++; false } else nb in n.halfBack }
                kotlin.math.abs((na.h + ROW_GAP) / 2f - half) < 0.5f && s.units.indices.filter { back[it] }.all { u ->
                    n.units.indices.none { v -> n.units[v] != null && !nBack[v] && na.units[v].left < a.units[u].right - 0.5f && na.units[v].right > a.units[u].left + 0.5f }
                }
            }
            if (s.halfBack.isNotEmpty() && !flush && (!placeNext || heldBack(s.last, next ?: OldSeatMap.BACK, nextUnits))) y += half
            val end = y - ROW_GAP
            sections += SectionBox(k, top, end)
            val last = runs.lastOrNull()
            if (last != null && last.cabin == s.cabin) runs[runs.lastIndex] = Run(s.cabin, last.top, end)
            else runs += Run(s.cabin, top, end)
        }
        val backTop = y
        val back = layPlace(OldSeatMap.BACK, y, secs.lastOrNull()?.let { across[it.index] })
        y = back ?: y
        spots += Spot(OldSeatMap.BACK, backTop - ROW_GAP + 2f, y + 12f, if (back != null) (backTop + 4f + back) / 2f else backTop + (y - backTop) / 2f)
        cabinEnd = y
        val total = y + tail
        height = total + 4f
        // The cabin narrowing into the tail: from the map's row, else as far before the cabin's back as its type's tail
        // narrows (over the back 60% of the cabin at most), to the width at the cabin's back.
        val typeShape = SeatMaps.shapeOf(typeCode.ifBlank { map.typeCode })
        // The deck's own: the main deck's, or the upper deck's when its type has one.
        val type = if (deck == OldSeatMap.MAIN) typeShape else typeShape?.upper
        val own = map.tailOf(deck)
        val (start, narrowTo) = when {
            own != null -> topOf(own) to own.width
            type != null && secs.isNotEmpty() && type.tailLength > 0f ->
                max(cabinEnd - type.tailLength * DP_PER_M, nose + (cabinEnd - nose) * 0.4f) to type.tailWidth
            else -> null to 1f
        }
        taperTop = start?.takeIf { it < cabinEnd - 1f && narrowTo < 1f }
        taperDepth = if (taperTop != null) fw * (1f - narrowTo) / 2f else 0f
        // The cabin's front in the nose (the main deck, as its type's): the walls reach the full width that far behind it
        // (over the front 40% of the cabin at most), the nose's curve through its width at the cabin's front.
        val inNose = type?.takeIf { secs.isNotEmpty() && it.noseWidth < 1f && it.noseLength > 0f }
        noseEnd = inNose?.let { min(nose + it.noseLength * DP_PER_M, nose + (cabinEnd - nose) * 0.4f) }
        noseCurve = if (inNose != null && noseEnd != null) {
            val w = inNose.noseWidth
            (kotlin.math.ln(1.0 - w * w) / kotlin.math.ln(1.0 - nose / noseEnd)).toFloat().coerceIn(1.2f, 6f)
        } else 2f
        if (narrows) narrow()
        layFacilities()

    }

    /**
     * [s]'s seats across the fuselage: wider than their cabin's size when there is room (up to [MAX_WIDTHS], and [most]),
     * a little longer with it, the rest of the room going to the aisles; a row of one block stays in the middle.
     */
    private fun across(s: OldSeatMap.Section, most: Float = Float.MAX_VALUE): Across {
        val (w0, h0) = size(s.cabin)
        val blocks = s.blocks
        val n = s.across
        val gaps = blocks.sumOf { it.length - 1 } * GAP
        val aisles = blocks.size - 1
        val room = fw - 2 * SIDE
        val w = max(w0, minOf(floor((room - gaps - aisles * AISLE) / n / CELL) * CELL, MAX_WIDTHS[s.cabin] ?: w0, most))
        val h = h0
        val aisle = if (aisles > 0) max(AISLE, floor((room - gaps - n * w) / aisles / CELL) * CELL) else 0f
        var x = fx + floor((fw - n * w - gaps - aisles * aisle) / 2f / CELL) * CELL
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
        val lines = p.lines.mapIndexed { i, line ->
            val h = lineHeight(line, units.indices.mapNotNull { map.kindAt(deck, before, i, it) })
            LineBox(y, h, line.doorLeft, line.doorRight).also { y += h }
        }
        y += LINE_PAD
        placed += PlaceBox(before, top, y, lines, units)
        return y
    }

    /** The box of [spot] on this deck, before joining: a seat's, or a square of a line (reaching the wall at either end for a monument); null when not here. */
    private fun spotBox(spot: OldSeatMap.Spot, kind: OldSeatMap.Kind): Box? = when (spot) {
        is OldSeatMap.Spot.Seat -> seatBoxes[spot.seat]
        is OldSeatMap.Spot.Square -> if (spot.deck != deck) null else placed.firstOrNull { it.before == spot.before }?.let { pb ->
            val line = pb.lines.getOrNull(spot.line)
            val units = pb.units
            val span = units.getOrNull(spot.unit)
            if (line == null || span == null) null
            else {
                // Where the cabin narrows, the drawing clips these to the walls ([inset]).
                val walled = kind.monument || kind.thin
                val left = if (walled && spot.unit == 0) fx + WALL else span.left
                val right = if (walled && spot.unit == units.lastIndex) fx + fw - WALL else span.right
                Box(left, line.y, right - left, line.h)
            }
        }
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

    /** The tail's flat end, how far in from each wall, when the cabin narrows into it: half way in from the cabin's back. */
    private val tipInset: Float get() = max(fw * 0.22f, taperDepth + (fw / 2f - taperDepth) * 0.5f)

    /**
     * How far each wall has come in [u] behind the cabin's back, over the tail's length ([tail]) to [tipInset]: going on
     * as it came and narrowing faster, or, when it came in fast, slowing down to the end (but still narrowing to its end,
     * not straight behind a short steep start).
     */
    private fun tailInset(u: Float): Float {
        val slope = taperDepth * 1.55f / (cabinEnd - (taperTop ?: cabinEnd)).coerceAtLeast(1f)
        val x = (u / tail).coerceIn(0f, 1f)
        val rest = tipInset - taperDepth
        val p = slope * tail / rest
        return if (p <= 1f) taperDepth + slope * u + (rest - slope * tail) * x * x
        else taperDepth + rest * (1f - Math.pow((1f - x).toDouble(), min(p, 2.5f).toDouble()).toFloat())
    }

    /**
     * Where the walls come in: each row's seats with their outer blocks moved in as far as the wall has come in at their
     * narrower end ([narrowed]); the places' lines stay as they are, cut along the walls when drawn.
     */
    private fun narrow() {
        val moved = seats.groupBy { it.row }.flatMap { (row, inRow) ->
            val k = map.sections.indexOfFirst { row in it }
            val s = map.sections.getOrNull(k)
            val a = acrossOf[k]
            if (s == null || a == null) return@flatMap inRow
            val block = blockOf(s)
            val last = s.blocks.lastIndex
            fun depth(b: Int) = inRow.filter { block[s.units.indexOf(it.letter)] == b }.maxOfOrNull { max(inset(it.box.y), inset(it.box.bottom)) } ?: 0f
            val units = narrowed(a.units, s, depth(0), depth(last))
            inRow.map { st ->
                val span = units[s.units.indexOf(st.letter)]
                Seat(st.row, st.letter, st.cabin, Box(span.left, st.box.y, st.box.w, st.box.h), st.labelled, st.turn)
            }
        }
        seats.clear()
        seats += moved
        moved.forEach { seatBoxes[it.id] = it.box }
        // The places' lines keep their aisles: what stands at their walls is cut along the walls when drawn.
    }

    /**
     * How far the seat in unit [u] of [s] turns: [OldSeatMap.Section.angle] toward its nearest aisle (clockwise toward one on
     * its right), none in the middle of a block between two or without an aisle; with [OldSeatMap.Section.pairs] toward the
     * middle of its block instead (none in it); turned round when it faces [backward].
     */
    private fun turnOf(s: OldSeatMap.Section, u: Int, backward: Boolean): Float {
        val blocks = blockOf(s)
        val block = blocks[u]
        val start = s.units.indices.first { blocks[it] == block && s.units[it] != null }
        val size = s.blocks.getOrNull(block)?.length ?: 1
        val i = u - start
        val left = block > 0
        val right = block < s.blocks.lastIndex
        val toward = when {
            s.pairs -> (i.compareTo(size - 1 - i)).let { if (it < 0) 1 else if (it > 0) -1 else 0 }
            left && right -> (i.compareTo(size - 1 - i)).let { if (it < 0) -1 else if (it > 0) 1 else 0 }
            right -> 1
            left -> -1
            else -> 0
        }
        val angle = toward * s.angle.toFloat()
        return if (backward) 180f - angle else angle
    }

    /** Each unit's block in [s] ([OldSeatMap.Section.units]), an aisle the block before it. */
    private fun blockOf(s: OldSeatMap.Section): List<Int> {
        var b = 0
        return s.units.map { if (it == null) b++ else b }
    }

    /**
     * [units] across [s] with its first block moved [first] to the right and its last [last] to the left, the aisles
     * beside them narrowing as much (to [MIN_AISLE] at the least, the blocks then moving less); a row of one block as it is.
     */
    private fun narrowed(units: List<Span>, s: OldSeatMap.Section, first: Float, last: Float): List<Span> {
        val kinds = s.units
        val blocks = s.blocks.size
        if (blocks < 2 || units.size != kinds.size || (first <= 0f && last <= 0f)) return units
        val a0 = kinds.indexOf(null).let { units[it].right - units[it].left }
        val aL = kinds.lastIndexOf(null).let { units[it].right - units[it].left }
        var a = first
        var b = last
        if (blocks == 2) {
            val room = max(0f, a0 - MIN_AISLE)
            if (a + b > room) {
                val f = room / (a + b)
                a *= f
                b *= f
            }
        } else {
            a = min(a, max(0f, a0 - MIN_AISLE))
            b = min(b, max(0f, aL - MIN_AISLE))
        }
        a = floor(a / CELL + 0.5f) * CELL
        b = floor(b / CELL + 0.5f) * CELL
        var block = 0
        return units.mapIndexed { u, span ->
            if (kinds[u] == null) {
                val left = span.left + if (block == 0) a else 0f
                block++
                Span(left, span.right - if (block == blocks - 1) b else 0f)
            } else {
                val dx = when (block) {
                    0 -> a
                    blocks - 1 -> -b
                    else -> 0f
                }
                Span(span.left + dx, span.right + dx)
            }
        }
    }

    /** [shapes]: each facility's spots on this deck, by the parts that join up. */
    private fun layFacilities() {
        map.facilities.forEachIndexed { index, f ->
            val here = f.spots.filter { spotBox(it, f.kind) != null }
            for (part in map.parts(here)) {
                if (f.kind == OldSeatMap.Kind.TABLE) {
                    part.forEach { table(index, it) }
                    continue
                }
                val set = part.toSet()
                val base = part.associateWith { spotBox(it, f.kind)!! }
                val rects = part.map { spot ->
                    val b = base.getValue(spot)
                    var left = b.x
                    var top = b.y
                    var right = b.right
                    var bottom = b.bottom
                    // A square stands 1 inside its line and unit where nothing of the facility joins it.
                    for (n in map.neighbours(spot)) {
                        if (n !in set) continue
                        val c = base[n] ?: continue
                        when {
                            c.y + c.h / 2f > b.bottom -> bottom = b.bottom + (c.y - b.bottom) / 2f
                            c.y + c.h / 2f < b.y -> top = b.y - (b.y - c.bottom) / 2f
                            c.x + c.w / 2f > b.x + b.w / 2f -> right = b.right + (c.x - b.right) / 2f
                            else -> left = b.x - (b.x - c.right) / 2f
                        }
                    }
                    Box(left, top, right - left, bottom - top)
                }
                val shape = Shape(index, f.kind, rects, rects.first())
                val bounds = shape.bounds
                // One box when they make a rectangle: they meet without overlapping, so their room adds up to its.
                val whole = kotlin.math.abs(rects.sumOf { (it.w * it.h).toDouble() } - bounds.w.toDouble() * bounds.h) < 0.5
                val cx = bounds.x + bounds.w / 2f
                val cy = bounds.y + bounds.h / 2f
                // The pictogram in the middle when it fits in the shape there (its corners 8 out), else in its biggest box.
                fun inside(x: Float, y: Float) = rects.any { it.contains(x, y) }
                val fits = listOf(-8f, 8f).all { dx -> listOf(-8f, 8f).all { dy -> inside(cx + dx, cy + dy) } }
                val box = if (whole || fits) bounds else biggest(rects)
                // Within the walls where they come in, so that a shape cut along a wall shows its pictogram whole.
                val iy = box.y + box.h / 2f
                val inLeft = max(box.x, fx + inset(iy) + WALL)
                val inRight = min(box.right, fx + fw - inset(iy) - WALL)
                val icon = if (inRight - inLeft >= 12f) Box(inLeft, box.y, inRight - inLeft, box.h) else box
                // A partition or curtain in a line with doors stands at its front, clear of the door frames.
                val front = f.kind.thin && part.any { spot ->
                    spot is OldSeatMap.Spot.Square && placed.firstOrNull { it.before == spot.before }?.lines?.getOrNull(spot.line)?.let { it.doorLeft || it.doorRight } == true
                }
                shapes += Shape(index, f.kind, if (whole) listOf(bounds) else rects, icon, front)
            }
        }
    }

    /**
     * The biggest box [rects] (a shape's, meeting where they join) make together: those side by side at about one
     * height as one (as high as all of them are), then those of one span one above the other as one (e.g. a U's bar, or
     * a leg when it is bigger).
     */
    private fun biggest(rects: List<Box>): Box {
        fun meet(a: Float, b: Float) = kotlin.math.abs(a - b) < 0.5f
        fun level(a: Box, b: Box) = min(a.bottom, b.bottom) - max(a.y, b.y) > min(a.h, b.h) / 2f
        val runs = mutableListOf<Box>()
        for (r in rects.sortedBy { it.x }) {
            val i = runs.indexOfLast { meet(it.right, r.x) && level(it, r) }
            if (i >= 0) {
                val top = max(runs[i].y, r.y)
                runs[i] = Box(runs[i].x, top, r.right - runs[i].x, min(runs[i].bottom, r.bottom) - top)
            } else runs += r
        }
        val stacks = mutableListOf<Box>()
        for (r in runs.sortedWith(compareBy({ it.x }, { it.w }, { it.y }))) {
            val i = stacks.indexOfLast { meet(it.x, r.x) && meet(it.w, r.w) && meet(it.bottom, r.y) }
            if (i >= 0) stacks[i] = Box(stacks[i].x, stacks[i].y, stacks[i].w, r.bottom - stacks[i].y) else stacks += r
        }
        return stacks.maxBy { it.w * it.h }
    }

    /** A side table in [spot]'s place, a seat's: reaching under a seat beside it in its row on either side. */
    private fun table(index: Int, spot: OldSeatMap.Spot) {
        val id = (spot as? OldSeatMap.Spot.Seat)?.seat ?: return
        val (row, letter) = OldSeatMap.parseSeat(id) ?: return
        val units = map.section(row)?.units ?: return
        val box = seatBoxes[id] ?: return
        val u = units.indexOf(letter)
        fun seatAt(i: Int) = units.getOrNull(i)?.takeIf { map.hasSeat(row, it) }?.let { seatBoxes[OldSeatMap.seat(row, it)] }
        val left = seatAt(u - 1)?.let { it.right - TABLE_REACH } ?: box.x
        val right = seatAt(u + 1)?.let { it.x + TABLE_REACH } ?: box.right
        val b = Box(left, box.y, right - left, box.h)
        shapes += Shape(index, OldSeatMap.Kind.TABLE, listOf(b), b)
    }

    fun rowTop(row: Int): Float? = rowTop[row]

    /** Where [t] starts: the front of its row, or of its line of the place in front of that row (behind the last: BACK). */
    fun topOf(t: OldSeatMap.Taper): Float? =
        if (t.line == null) rowTop[t.from] else placed.firstOrNull { it.before == t.from }?.lines?.getOrNull(t.line)?.y
    fun rowBottom(row: Int): Float? = rowBottom[row]

    companion object {
        /** A cell of the grid: 1 cm, in dp at [DP_PER_M]. */
        const val CELL = 0.32f

        /** [v] in whole cells. */
        fun snap(v: Float): Float = (v / CELL).roundToInt() * CELL

        /** Seat width and length by cabin, at least, with the room around them, in cm: 80 × 130, 70 × 100, 60 × 100, 50 × 80. */
        val SIZES = mapOf('F' to (80 * CELL to 130 * CELL), 'C' to (70 * CELL to 100 * CELL), 'W' to (60 * CELL to 100 * CELL), 'Y' to (50 * CELL to 80 * CELL))

        /** How wide a cabin's seats grow when its rows have room. */
        val MAX_WIDTHS = mapOf('F' to 120 * CELL, 'C' to 100 * CELL, 'W' to 60 * CELL, 'Y' to 50 * CELL)
        const val GAP = 0f
        const val AISLE = 50 * CELL
        const val ROW_GAP = 0f
        const val TABLE_REACH = 0f

        /** Room between the walls and the widest row. */
        const val SIDE = 10 * CELL

        /** How many dp a metre of a type's real length is: an economy row's 25 for its 0.78 m. */
        const val DP_PER_M = 32f
        const val MIN_AISLE = 20 * CELL
        const val WALL = 0f

        /** Lines' depths: with a monument, with doors, with bassinets (and partitions or curtains), with partitions or curtains only, and empty. */
        const val LINE = 100 * CELL
        const val DOOR_LINE = 80 * CELL
        const val BASSINET_LINE = 40 * CELL
        const val THIN_LINE = 0f
        const val EMPTY_LINE = 40 * CELL
        const val LINE_PAD = 0f
        const val SKIP = 0f

        fun size(cabin: Char): Pair<Float, Float> = SIZES[cabin] ?: SIZES.getValue('Y')

        /** A line's height, by what stands in it ([kinds]) and its doors. */
        fun lineHeight(line: OldSeatMap.Line, kinds: List<OldSeatMap.Kind>): Float = when {
            kinds.any { it.monument } -> LINE
            line.doors -> DOOR_LINE
            kinds.any { !it.thin } -> BASSINET_LINE
            kinds.isNotEmpty() -> THIN_LINE
            else -> EMPTY_LINE
        }

        /** A section's rows at their cabin's seat size, aisles at their least. */
        fun sectionWidth(s: OldSeatMap.Section): Float {
            val sw = size(s.cabin).first
            val blocks = s.blocks
            return blocks.sumOf { (it.length * sw + (it.length - 1) * GAP).toDouble() }.toFloat() + (blocks.size - 1) * AISLE
        }
    }
}
