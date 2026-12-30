package pl.u8cat.arctern.legacy

import pl.u8cat.arctern.data.SeatMap
import pl.u8cat.arctern.util.SeatMaps
import pl.u8cat.arctern.util.SeatPlan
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
 * partitions or curtains only; half a row and extra legroom rounded to cells; where the walls come in (as the deck is
 * drawn once on the grid, [SeatPlan]: its type's, or its taper), the outer blocks moved in by whole cells; [floor]
 * (dp, whole cells) empty in front of rows (and their places; the deck's front's for its first row) and before the
 * back's place ([OldSeatMap.BACK]), as [offWalls] finds it (there also to make the deck as long as asked). Positions are
 * in dp from the cabin's front ([nose]) and the fuselage's left wall ([fx]).
 */
class OldLayout(
    val map: OldSeatMap,
    val deck: Int = OldSeatMap.MAIN,
    private val typeCode: String = "",
    private val floor: Map<Int, Float> = emptyMap(),
) {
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

    /** The deck's walls as drawn once it is on the grid ([wallsOf]). */
    private val walls: SeatPlan

    /** Whether the walls come in anywhere: where the cabin narrows into the tail, or at its front in the nose. */
    val narrows: Boolean get() = walls.narrows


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
        val first = secs.firstOrNull()?.value?.first
        // Floor left empty in front of the first row: before the deck's front's place.
        var y = nose + (first?.let { floor[it] } ?: 0f)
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
                    // Floor left empty in front of the row: before its place.
                    floor[r]?.let { y += it }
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
        // Floor left empty behind the last row: before the back's place.
        y += floor[OldSeatMap.BACK] ?: 0f
        val back = layPlace(OldSeatMap.BACK, y, secs.lastOrNull()?.let { across[it.index] })
        y = back ?: y
        spots += Spot(OldSeatMap.BACK, backTop - ROW_GAP + 2f, y + 12f, if (back != null) (backTop + 4f + back) / 2f else backTop + (y - backTop) / 2f)
        cabinEnd = y
        val total = y + tail
        height = total + 4f
        // The walls where they come in: in the nose and into the tail as the deck is drawn once on the grid, of its size,
        // from its taper (from the map's row or line) else as its type's.
        walls = wallsOf(cy(cabinEnd), BOTH)
        if (narrows) narrow()
        layFacilities()

    }

    /** [v] (dp from the fuselage's tip, as [nose] is) in cells from the cabin's front, as [Regrid] puts it on the grid. */
    private fun cy(v: Float): Int = ((v - nose) / CELL).roundToInt()

    /**
     * This deck's walls as drawn once it is on the grid ([Regrid], [SeatPlan]), [length] cells long: as wide as the
     * fuselage, narrowing into the tail from the map's taper (its row's or line's front) else as its type's, its front in
     * its type's nose; only the nose with [only] [NOSE], only the narrowing into the tail with [TAIL].
     */
    private fun wallsOf(length: Int, only: Int): SeatPlan {
        val own = map.tailOf(deck)?.let { t -> topOf(t)?.let { SeatMap.Taper(cy(it), t.width) } }
        val d = SeatMap.Deck(
            width = (fw / CELL).roundToInt(),
            length = length,
            // With a seat, as the type's nose and tail are drawn only on a deck with seats.
            seats = listOf(SeatMap.Seat(1, 'A', 'Y', 0, 0, 1, 1)),
            tail = if (only == NOSE) SeatMap.Taper(0, 1f) else own,
            nose = if (only == TAIL) SeatMap.Nose(1, 1f) else null,
        )
        return SeatPlan(SeatMap().withDeck(deck, d), fw + 100f, deck, typeCode.ifBlank { map.typeCode })
    }

    /** How far [plan]'s walls (this deck's, [wallsOf]) have come in at [y] (dp, as [nose] is). */
    private fun insetOf(plan: SeatPlan, y: Float): Float = plan.inset(plan.nose + y - nose)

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
     * How far each wall has come in at [y] ([walls]): in the nose, as far as the cabin's front is in it; where the cabin
     * narrows into the tail, along an airliner's tail curve, then on into the tail; 0 elsewhere.
     */
    fun inset(y: Float): Float = insetOf(walls, y)

    /**
     * Where the walls come in: each row's seats with their outer blocks moved in as far as the wall has come in at their
     * narrower end ([narrowed]); the places' lines stay as they are, cut along the walls when drawn.
     */
    private fun narrow() {
        val moved = seats.groupBy { it.row }.flatMap { (_, inRow) -> narrowed(inRow, ::inset) }
        seats.clear()
        seats += moved
        moved.forEach { seatBoxes[it.id] = it.box }
        // The places' lines keep their aisles: what stands at their walls is cut along the walls when drawn.
    }

    /**
     * [inRow] (a row's seats), [dy] further back, its outer blocks moved in as far as the walls have come in ([wallAt], at
     * a y) at their seats' narrower end ([narrowed]).
     */
    private fun narrowed(inRow: List<Seat>, wallAt: (Float) -> Float, dy: Float = 0f): List<Seat> {
        val row = inRow.first().row
        val k = map.sections.indexOfFirst { row in it }
        val s = map.sections.getOrNull(k)
        val a = acrossOf[k]
        if (s == null || a == null) return inRow.map { st -> Seat(st.row, st.letter, st.cabin, Box(st.box.x, st.box.y + dy, st.box.w, st.box.h), st.labelled, st.turn) }
        val block = blockOf(s)
        val last = s.blocks.lastIndex
        val kinds = s.units
        fun depth(b: Int) = inRow.filter { block[kinds.indexOf(it.letter)] == b }.maxOfOrNull { max(wallAt(it.box.y + dy), wallAt(it.box.bottom + dy)) } ?: 0f
        val units = narrowed(a.units, s, depth(0), depth(last))
        return inRow.map { st ->
            val span = units[kinds.indexOf(st.letter)]
            Seat(st.row, st.letter, st.cabin, Box(span.left, st.box.y + dy, st.box.w, st.box.h), st.labelled, st.turn)
        }
    }

    /**
     * Whether the seats of [inRow] the map has (not missing, nor a facility's place) keep their cells off the walls' line
     * where the walls come in ([wallAt], at a y): [WALL_LINE] inside its middle.
     */
    private fun off(inRow: List<Seat>, wallAt: (Float) -> Float): Boolean = inRow.filter { map.hasSeat(it.row, it.letter) }.all { st ->
        val i = max(wallAt(st.box.y), wallAt(st.box.bottom)) + WALL_LINE - NEAR
        st.box.x - fx >= i && fx + fw - st.box.right >= i
    }

    /**
     * The floor the deck needs besides [floor] for its seats to keep off the walls' line ([off]) where their aisles can't
     * narrow enough for them: in front of each row the walls coming in at the nose would still reach (and its place), as
     * little as takes it back to where they don't, front to back; else, when no row needs that, behind its last row, as
     * little as lets the walls narrowing into the tail start that much further back. Empty when its seats keep off the
     * walls, or no floor within a deck's longest would keep them off.
     */
    private fun short(): Map<Int, Float> {
        if (!narrows) return emptyMap()
        val rows = seats.groupBy { it.row }.values.sortedBy { r -> r.minOf { it.box.y } }
        if (rows.all { off(it, ::inset) }) return emptyMap()
        val length = cy(cabinEnd)
        // The nose's walls alone: each row they reach moved back, with all behind it, until they leave it be (at the
        // latest where they reach the full width).
        val front = wallsOf(length, NOSE)
        val atNose = { y: Float -> insetOf(front, y) }
        val more = LinkedHashMap<Int, Float>()
        var added = 0
        val end = front.noseEnd
        if (end != null) for (inRow in rows) {
            fun clear(cells: Int) = off(narrowed(inRow, atNose, (added + cells) * CELL), atNose)
            if (clear(0)) continue
            var lo = 1
            var hi = kotlin.math.ceil((end - front.nose - (inRow.minOf { it.box.y } - nose)) / CELL).toInt() - added
            if (hi < 1) continue
            while (lo < hi) {
                val mid = (lo + hi) / 2
                if (clear(mid)) hi = mid else lo = mid + 1
            }
            more[inRow.first().row] = lo * CELL
            added += lo
        }
        if (more.isNotEmpty()) return if (length + added <= SeatMap.MAX_LENGTH) more else emptyMap()
        // The narrowing into the tail alone: the cabin's back, and the walls narrowing toward it, that much further back.
        fun clear(cells: Int): Boolean {
            val back = wallsOf(length + cells, TAIL)
            val atTail = { y: Float -> insetOf(back, y) }
            return rows.all { off(narrowed(it, atTail), atTail) }
        }
        val most = SeatMap.MAX_LENGTH - length
        if (most < 1 || !clear(most)) return emptyMap()
        var lo = 1
        var hi = most
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (clear(mid)) hi = mid else lo = mid + 1
        }
        return mapOf(OldSeatMap.BACK to lo * CELL)
    }

    /**
     * How far the seat in unit [u] of [s] turns: [OldSeatMap.Section.angle] toward its nearest aisle (clockwise toward one on
     * its right), none in the middle of a block between two or without an aisle; with [OldSeatMap.Section.pairs] toward the
     * middle of its block instead (none in it); turned round when it faces [backward].
     */
    private fun turnOf(s: OldSeatMap.Section, u: Int, backward: Boolean): Float {
        if (s.angle == 0) return if (backward) 180f else 0f
        val blocks = blockOf(s)
        val block = blocks[u]
        val units = s.units
        val start = units.indices.first { blocks[it] == block && units[it] != null }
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
        /**
         * [map]'s [deck] laid out (of [typeCode], else its own type) with as much floor in front of rows and behind its
         * last as its seats need to keep off the walls as drawn where their aisles can't narrow enough for them ([short]).
         * With a [length] (cells), a deck shorter than that is made that long by floor before the back's place, its walls
         * as drawn at that length; one whose seats need more stays as long as they need.
         */
        fun offWalls(map: OldSeatMap, deck: Int = OldSeatMap.MAIN, typeCode: String = "", length: Int? = null): OldLayout {
            // Laid out with [floor], and made [length] long when that is shorter.
            fun laid(floor: Map<Int, Float>): OldLayout {
                val l = OldLayout(map, deck, typeCode, floor)
                val by = (length ?: return l) - l.cy(l.cabinEnd)
                return if (by <= 0) l else OldLayout(map, deck, typeCode, floor + (OldSeatMap.BACK to (floor[OldSeatMap.BACK] ?: 0f) + by * CELL))
            }
            // The floor its seats need: in front of rows, out of what made the deck that long; behind its last row (the
            // walls narrowing into the tail as at that length), on top of it.
            var floor = emptyMap<Int, Float>()
            var l = laid(floor)
            repeat(TRIES) {
                val more = l.short()
                if (more.isEmpty()) return l
                val base = if (OldSeatMap.BACK in more) l.floor else floor
                floor = (base.keys + more.keys).associateWith { (base[it] ?: 0f) + (more[it] ?: 0f) }
                l = laid(floor)
            }
            return l
        }

        /** How many times [offWalls] lays a deck out at most: the floor it adds changes the walls a little each time. */
        private const val TRIES = 20

        /** The walls of [wallsOf]: both where they come in at the nose and into the tail, only the former, only the latter. */
        private const val BOTH = 0
        private const val NOSE = 1
        private const val TAIL = 2

        /** Half the width of the line the walls are drawn with, in dp: seats keep their cells that far inside its middle. */
        private const val WALL_LINE = 1.5f

        /** As good as there, in dp, for positions worked out in whole cells. */
        private const val NEAR = 0.01f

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
