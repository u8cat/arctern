package pl.u8cat.arctern.data

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow
import pl.u8cat.arctern.util.SeatPlan
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

/**
 * A seat map (DB v6), as the user drew it on a grid of cells ([CELL], 1 cm of the real cabin across and front to back
 * alike): each deck ([main], [upper]) a rectangle of cells between the fuselage's walls ([Deck.width] ×
 * [Deck.length], its front at the top), with its seats, each on its own ([Seat]: its row number and letter, cabin and
 * cells), its lavatories, galleys and more ([Deck.facilities], each over boxes of cells; partitions and curtains along
 * the cells' edges), its exit doors in the walls, the cells the wing's root spans and where its cabin narrows into the
 * tail; the wing's look ([wingShape]); what it is called ([airline] and [name]: "Emirates" "A388A", together its
 * [label]); and the aircraft type it is of ([typeCode]). Row numbers are the map's own across both decks; each seat
 * ("12F") is on one deck. A map stands on its own: any number of the user's aircraft use it ([Aircraft.seatMapId]),
 * none too.
 */
data class SeatMap(
    val id: Long = 0,
    val main: Deck = Deck(),
    val upper: Deck? = null,
    /** The airline it is a cabin of, as the user calls it; empty when not said. */
    val airline: String = "",
    /** The map's name among the airline's: the type and a letter ("A388A"), or the airline's own name for the cabin. */
    val name: String = "",
    /** The ICAO code of the aircraft type it is of ("A388"); empty when not known. */
    val typeCode: String = "",
    /** How the wing's edges sweep; null for its type's ([pl.u8cat.arctern.util.SeatMaps.shapeOf]). */
    val wingShape: WingShape? = null,
) {
    /** "Emirates A388A": its airline and name; empty when it has neither. */
    val label: String get() = listOf(airline.trim(), name.trim()).filter { it.isNotEmpty() }.joinToString(" ")

    /**
     * One deck: [width] × [length] cells between its walls, front to back, with its [seats], [facilities] and exit
     * [doors]; the cells its wing's root spans ([wing], front to back) and where its cabin starts narrowing into the
     * tail ([tail]; null for its type's), and how its front is in the nose ([nose]; null for its type's).
     */
    data class Deck(
        val width: Int = 370,
        val length: Int = 1000,
        val seats: List<Seat> = emptyList(),
        val facilities: List<Facility> = emptyList(),
        val doors: List<Door> = emptyList(),
        val wing: IntRange? = null,
        val tail: Taper? = null,
        val nose: Nose? = null,
    ) {
        /** Row numbers on the deck, in order. */
        val rows: List<Int> get() = seats.map { it.row }.distinct().sorted()

        /** The seat at cell [x], [y], if any: the one whose solid part is there, else whose cells are. */
        fun seatAt(x: Int, y: Int): Seat? =
            seats.firstOrNull { contains(it.cushion, x + 0.5f, y + 0.5f) } ?: seats.firstOrNull { it.cells.contains(x, y) }

        /** The facility (by index) with a box over cell [x], [y], if any; a line's cells are those it runs along, above or left of it. */
        fun facilityAt(x: Int, y: Int): Int? = facilities.indexOfLast { f -> f.boxes.any { it.covers(x, y) } }.takeIf { it >= 0 }

        /** Whether a seat's solid part or a facility's box (but lines) is over any of [c]'s cells, those of [seats] and facility [facility] aside. */
        fun taken(c: Cells, seats: Set<String> = emptySet(), facility: Int? = null): Boolean =
            this.seats.any { it.label !in seats && it.overlaps(c) } ||
                facilities.withIndex().any { (i, f) -> i != facility && f.boxes.any { it.overlaps(c) } }

        /** Whether another seat's solid part (but those of [seats]) or a facility's box (but lines) is over [s]'s solid part. */
        fun taken(s: Seat, seats: Set<String> = emptySet()): Boolean =
            this.seats.any { it.label !in seats && it.label != s.label && it.overlaps(s) } ||
                facilities.any { f -> f.boxes.any { s.overlaps(it) } }

        /** Whether [c] is within the deck's cells. */
        fun inside(c: Cells): Boolean = c.x >= 0 && c.y >= 0 && c.right <= width && c.bottom <= length
    }

    /**
     * A seat: [row] and [letter] ("12F", [label]), of [cabin] (F, C, W or Y), over [w] × [h] cells from [x], [y], the size
     * of its solid part (drawn a little smaller: [cushion]); turned [angle] degrees clockwise (−60 to 60), the whole of it
     * about its middle, and round when it [facesBack]; with its [marks].
     */
    data class Seat(
        val row: Int,
        val letter: Char,
        val cabin: Char,
        val x: Int,
        val y: Int,
        val w: Int,
        val h: Int,
        val angle: Int = 0,
        val facesBack: Boolean = false,
        val marks: Set<Mark> = emptySet(),
    ) {
        val label: String get() = seat(row, letter)
        val cells: Cells get() = Cells(x, y, w, h)
        val right: Int get() = x + w
        val bottom: Int get() = y + h

        /** Not sold: not counted among the aircraft's seats. */
        val blocked: Boolean get() = Mark.BLOCKED in marks

        /** Its [cushion] and that's [solidBounds], worked out once, when first needed (no part of the seat's equality). */
        private class Solid(val corners: List<Pair<Float, Float>>, val bounds: FloatArray)

        @Volatile
        private var solid: Solid? = null

        private fun solid(): Solid = solid ?: run {
            val side = minOf(CUSHION_SIDE, w / 4f)
            val back = minOf(CUSHION_BACK, h / 4f)
            val bw = w - 2 * side
            val bh = h - back
            val cx = x + side + bw / 2f
            val cy = (if (facesBack) y + back else y.toFloat()) + bh / 2f
            val a = Math.toRadians(angle.toDouble())
            val c = cos(a).toFloat()
            val s = sin(a).toFloat()
            val corners = listOf(-1f to -1f, 1f to -1f, 1f to 1f, -1f to 1f).map { (i, j) ->
                val dx = i * bw / 2f
                val dy = j * bh / 2f
                (cx + dx * c - dy * s) to (cy + dx * s + dy * c)
            }
            Solid(corners, boundsOf(corners))
        }.also { solid = it }

        /**
         * Its solid part as drawn, the corners in cells: its cells less [CUSHION_SIDE] at each side and [CUSHION_BACK]
         * behind its back (at the front of its cells when it faces backward; each a quarter of its cells at most),
         * turned clockwise about its middle by its [angle].
         */
        val cushion: List<Pair<Float, Float>> get() = solid().corners

        /** [cushion]'s bounding box ([boundsOf]): left, right, front, back. Not to be changed. */
        val solidBounds: FloatArray get() = solid().bounds

        /** Whether its solid part and [o]'s overlap (touching isn't); those whose bounding boxes don't are passed over at once. */
        fun overlaps(o: Seat): Boolean {
            val a = solidBounds
            val b = o.solidBounds
            // As [overlap] starts.
            if (a[1] <= b[0] || b[1] <= a[0] || a[3] <= b[2] || b[3] <= a[2]) return false
            return overlap(cushion, o.cushion)
        }

        /** Whether its solid part and the cells [c] overlap (a line never does). */
        fun overlaps(c: Cells): Boolean {
            if (c.line) return false
            val a = solidBounds
            // As [overlap] starts, with the cells' corners.
            val left = minOf(c.x, c.right).toFloat()
            val right = maxOf(c.x, c.right).toFloat()
            val front = minOf(c.y, c.bottom).toFloat()
            val back = maxOf(c.y, c.bottom).toFloat()
            if (a[1] <= left || right <= a[0] || a[3] <= front || back <= a[2]) return false
            return overlap(cushion, c.corners)
        }
    }

    /**
     * [w] × [h] cells from [x], [y]; a [line] along the cells' edges when one of them is 0: across from [x] to [right] at
     * [y], or down from [y] to [bottom] at [x].
     */
    data class Cells(val x: Int, val y: Int, val w: Int, val h: Int) {
        val right: Int get() = x + w
        val bottom: Int get() = y + h
        val line: Boolean get() = w == 0 || h == 0

        /** Whether the two share a cell (lines share none). */
        fun overlaps(o: Cells): Boolean = !line && !o.line && x < o.right && o.x < right && y < o.bottom && o.y < bottom

        /** Its corners, clockwise from the front left. */
        val corners: List<Pair<Float, Float>>
            get() = listOf(x.toFloat() to y.toFloat(), right.toFloat() to y.toFloat(), right.toFloat() to bottom.toFloat(), x.toFloat() to bottom.toFloat())

        /** Whether cell [cx], [cy] is one of these. */
        fun contains(cx: Int, cy: Int): Boolean = cx >= x && cx < right && cy >= y && cy < bottom

        /** Whether cell [cx], [cy] is one of these, or one a line runs along (the cells above or left of it). */
        fun covers(cx: Int, cy: Int): Boolean = when {
            h == 0 -> cx >= x && cx < right && (cy == y - 1 || cy == y)
            w == 0 -> cy >= y && cy < bottom && (cx == x - 1 || cx == x)
            else -> contains(cx, cy)
        }

        /** Whether the two meet along an edge (side by side or one behind the other), or a line touches or crosses the other. */
        fun joins(o: Cells): Boolean {
            val across = x < o.right && o.x < right
            val down = y < o.bottom && o.y < bottom
            return when {
                line || o.line -> x <= o.right && o.x <= right && y <= o.bottom && o.y <= bottom
                else -> (across && (bottom == o.y || o.bottom == y)) || (down && (right == o.x || o.right == x))
            }
        }
    }

    /**
     * What stands in the cabin as the user put it there: a [kind] over its [boxes] of cells, joined up, one item however
     * many: two lavatories side by side are two facilities. A [Kind.thin] one is lines along the cells' edges.
     */
    data class Facility(val kind: Kind, val boxes: List<Cells>)

    /** An exit door in the [right] wall (else the left), over cells [y] to `y + h`. */
    data class Door(val right: Boolean, val y: Int, val h: Int)

    /**
     * How far back the wing's leading and trailing edges sweep, in degrees: 0 square to the fuselage, less than 0
     * forward. Most airliners' wings sweep back about 25–35 degrees at the front, their trailing edge square at the root.
     */
    data class WingShape(val sweep: Float, val trailing: Float) {
        fun normalized() = WingShape(sweep.coerceIn(-10f, 60f), trailing.coerceIn(-30f, 45f))
    }

    /** A deck's cabin narrowing into the tail: from cell [from] (front to back) on, to [width] of its width at its back (0.3 to 1). */
    data class Taper(val from: Int, val width: Float)

    /**
     * A deck's front in the nose: its cabin [width] of its full width at its front (0.3 to 1; 1 straight walls), the
     * walls reaching the full width at cell [to] (front to back).
     */
    data class Nose(val to: Int, val width: Float)

    /**
     * What a [Facility] is; all but the bassinet, the jump seat and the [thin] ones are [monument]s, fixed to the floor;
     * [OTHER] is a plain box, nothing said.
     */
    enum class Kind(val key: String, val label: String, val noun: String) {
        LAVATORY("lavatory", "Lavatory", "a lavatory"),
        ACCESSIBLE("accessibleLavatory", "Accessible lavatory", "a lavatory"),
        SHOWER("shower", "Shower", "a shower"),
        GALLEY("galley", "Galley", "a galley"),
        CLOSET("closet", "Closet", "a closet"),
        BAR("bar", "Bar", "a bar"),
        SNACK_BAR("snackBar", "Snack bar", "a snack bar"),
        STAIRS("stairs", "Stairs", "the stairs"),
        OTHER("other", "Other", "a wall"),
        PARTITION("partition", "Partition", "a partition"),
        CURTAIN("curtain", "Curtain", "a curtain"),
        JUMP_SEAT("jumpSeat", "Jump seat", "a jump seat"),
        TABLE("table", "Table", "a table"),
        OTTOMAN("ottoman", "Ottoman", "an ottoman"),
        BASSINET("bassinet", "Bassinet", "a bassinet");

        val monument: Boolean get() = this != BASSINET && this != JUMP_SEAT && !thin

        /** A thin wall or a curtain: lines along the cells' edges, taking no room. */
        val thin: Boolean get() = this == PARTITION || this == CURTAIN

        companion object {
            fun of(key: String) = entries.firstOrNull { it.key == key }
        }
    }

    /** What a seat is marked; [EXTRA_LEGROOM] as its airline sells it, never worked out from the drawing. */
    enum class Mark(val key: String, val label: String) {
        NO_WINDOW("noWindow", "No window"), NO_RECLINE("noRecline", "Doesn't recline"), BLOCKED("blocked", "Blocked"),
        EXTRA_LEGROOM("extraLegroom", "Extra legroom");

        companion object {
            fun of(key: String) = entries.firstOrNull { it.key == key }
        }
    }

    enum class Position(val label: String) { WINDOW("Window"), AISLE("Aisle"), MIDDLE("Middle"), WINDOW_AISLE("Window and aisle") }

    /** Its decks: the main deck, and the upper deck when it has one. */
    val decks: List<Int> get() = if (upper != null) listOf(MAIN, UPPER) else listOf(MAIN)

    fun deck(d: Int): Deck? = if (d == MAIN) main else upper

    /** With deck [d] as [deck] (no upper deck for null). */
    fun withDeck(d: Int, deck: Deck?): SeatMap = if (d == MAIN) copy(main = deck ?: Deck()) else copy(upper = deck)

    /** Every seat, deck by deck. */
    val seats: List<Seat> get() = main.seats + upper?.seats.orEmpty()

    /** Every facility, deck by deck. */
    val facilities: List<Facility> get() = main.facilities + upper?.facilities.orEmpty()

    /** Seat [row][letter] and its deck; null when the map hasn't it. */
    fun find(row: Int, letter: Char): Pair<Int, Seat>? =
        decks.firstNotNullOfOrNull { d -> deck(d)?.seats?.firstOrNull { it.row == row && it.letter == letter }?.let { d to it } }

    fun hasSeat(row: Int, letter: Char): Boolean = find(row, letter) != null

    /** Seats per cabin, blocked ones (not sold) left out, in [Aircraft.CABINS] order. */
    val counts: Map<Char, Int>
        get() {
            val n = seats.filter { !it.blocked }.groupingBy { it.cabin }.eachCount()
            return Aircraft.CABINS.filter { (n[it] ?: 0) > 0 }.associateWith { n.getValue(it) }
        }

    val total: Int get() = counts.values.sum()

    /** The seats as an aircraft keeps them ([Aircraft.seats]): "C12 Y150". */
    val seatsText: String get() = counts.entries.joinToString(" ") { "${it.key}${it.value}" }

    /** Whether the map has exit doors. */
    val hasExits: Boolean get() = decks.any { deck(it)?.doors?.isNotEmpty() == true }

    /** [row]'s seats on deck [d], left to right. */
    private fun rowOf(d: Deck, row: Int): List<Seat> = d.seats.filter { it.row == row }.sortedBy { it.x }

    /**
     * Whether the floor between [a] and [b] (left to right) is an aisle: a strip of it at least [least] cm wide with
     * nothing standing in it (partitions and curtains across it aside), all along where the two stand side by side (front
     * to back), else from the front of the one further forward to the back of the other. A box beside them (a table, an
     * ottoman, a lavatory's corner) only narrows the floor.
     */
    private fun aisleBetween(d: Deck, a: Seat, b: Seat, least: Int = 30): Boolean {
        if (b.x - a.right < least) return false
        val beside = a.y < b.bottom && b.y < a.bottom
        val top = if (beside) maxOf(a.y, b.y) else minOf(a.y, b.y)
        val bottom = if (beside) minOf(a.bottom, b.bottom) else maxOf(a.bottom, b.bottom)
        return open(d, Cells(a.right, top, b.x - a.right, bottom - top), least)
    }

    /**
     * Whether the floor [gap] on [d] has a strip at least [least] cm wide with nothing standing in it (partitions and
     * curtains across it aside) all along it, front to back: a box in it only narrows the floor.
     */
    private fun open(d: Deck, gap: Cells, least: Int): Boolean {
        val standing = d.facilities.filter { !it.kind.thin }.flatMap { it.boxes }.filter { it.overlaps(gap) }.sortedBy { it.x }
        var from = gap.x
        for (c in standing) {
            if (c.x - from >= least) return true
            from = maxOf(from, c.right)
        }
        return gap.right - from >= least
    }

    /**
     * Each deck's walls as drawn for the map's own type (or its deck's nose and taper), where they come in at the nose and
     * into the tail ([SeatPlan.inset]); worked out once, when first needed.
     */
    private val walls: Map<Int, SeatPlan> by lazy { decks.associateWith { SeatPlan(this, 390f, it) } }

    /**
     * Whether the floor on [s]'s left (else right), where no seat of its row on deck [d] stands that way ([nextTo]), is
     * an aisle rather than the window's: between the seat and the walls' line as drawn (as far in as the walls come along
     * the seat, at the nose or into the tail), a strip of it 30 cm or more wide all along the seat ([open]), and beyond
     * it, beside the seat, a box (but a table, an ottoman, a jump seat or a bassinet), or a seat of its cabin from the
     * nearest row ahead or behind with one over that floor (across) that would stand there: its solid part as drawn
     * ([Seat.cushion]) clear of this one's and of the walls, moved in by as much as they come in further beside this one,
     * and 30 cm or more between their cells, or, as where a seat is left out of a row, in a row with a seat in line with
     * this one (over half of its cells across) where the walls come in no further. Floor beside a suite that no seat
     * would stand on (its room by the window), a staggered seat's room between those of the rows ahead and behind, and
     * floor left where the walls come in are the window's.
     */
    private fun aisleOut(d: Int, deck: Deck, s: Seat, left: Boolean): Boolean {
        if ((if (left) s.x else deck.width - s.right) < 30) return false
        val plan = walls[d] ?: return false
        // How far in the walls as drawn come along [t]'s cells, front to back, at most.
        fun walled(t: Seat) = ceil(maxOf(plan.inset(plan.y(t.y)), plan.inset(plan.y(t.bottom))) / CELL).toInt()
        val inset = walled(s)
        val space = if (left) Cells(inset, s.y, s.x - inset, s.h) else Cells(s.right, s.y, deck.width - inset - s.right, s.h)
        if (space.w < 30 || !open(deck, space, 30)) return false
        if (deck.facilities.any { f -> f.kind.monument && f.kind != Kind.TABLE && f.kind != Kind.OTTOMAN && f.boxes.any { it.overlaps(space) } }) return true
        // The nearest rows of its cabin ahead and behind with a seat over that floor (across): those of the nearest such seats.
        val cabin = deck.seats.filter { it.row != s.row && it.cabin == s.cabin }
        val over = cabin.filter { o -> boundsOf(o.cushion).let { it[1] > space.x && it[0] < space.right } }
        val near = listOfNotNull(over.filter { it.y <= s.y }.maxByOrNull { it.y }?.row, over.filter { it.y > s.y }.minByOrNull { it.y }?.row)
        val solid = boundsOf(s.cushion)
        // Whether [o] would stand there, moved in by as much as the walls come in further beside [s] than beside it; where
        // they do, a seat left out of the row ([inLine]) is left out for the walls.
        fun there(o: Seat, inLine: Boolean): Boolean {
            val b = boundsOf(o.cushion)
            val shift = inset - walled(o)
            val leftOut = inLine && shift <= 0
            return if (left) b[0] >= walled(o) && b[1] + shift <= solid[0] && (leftOut || s.x - o.right >= 30)
            else b[1] <= deck.width - walled(o) && b[0] - shift >= solid[1] && (leftOut || o.x - s.right >= 30)
        }
        return near.distinct().any { r ->
            val seats = cabin.filter { it.row == r }
            val inLine = seats.any { minOf(it.right, s.right) - maxOf(it.x, s.x) >= s.w / 2 }
            seats.any { there(it, inLine) }
        }
    }

    /**
     * Whether [a] and [b] (left to right, next to each other) have an aisle between them ([aisleBetween]): 30 cm of
     * floor, or 20 when the same two seats of the cabin (by their letters) have 30 between them in another of the deck's
     * rows, as where the walls coming in at the nose or into the tail have narrowed it.
     */
    private fun isAisle(d: Deck, a: Seat, b: Seat): Boolean {
        if (aisleBetween(d, a, b)) return true
        if (!aisleBetween(d, a, b, 20)) return false
        return d.seats.any { o ->
            o.row != a.row && o.letter == a.letter && o.cabin == a.cabin &&
                nextTo(d, o).second?.let { it.letter == b.letter && it.cabin == b.cabin && aisleBetween(d, o, it) } == true
        }
    }

    /**
     * The seats next to [seat] in its row on [d], left and right (null for none): the nearest standing beside it (front
     * to back), else the nearest; one whose middle isn't beyond the seat's side (as one behind another) is neither way.
     */
    private fun nextTo(d: Deck, seat: Seat): Pair<Seat?, Seat?> {
        val others = rowOf(d, seat.row).filter { it !== seat }
        fun beside(o: Seat) = o.y < seat.bottom && seat.y < o.bottom
        val left = others.filter { 2 * it.x + it.w <= 2 * seat.x }
        val right = others.filter { 2 * it.x + it.w >= 2 * seat.right }
        return left.filter(::beside).ifEmpty { left }.maxByOrNull { it.right } to right.filter(::beside).ifEmpty { right }.minByOrNull { it.x }
    }

    /**
     * Window, aisle or middle, by where [letter] sits among [row]'s seats there are: by a window when none of them is
     * further that way and the floor there isn't an aisle ([aisleOut]), beside an aisle ([isAisle]: 30 cm or more of open
     * floor, 20 where the walls narrowed one) to the next one ([nextTo]) or to what stands beyond that floor, else between
     * two seats; null when the map hasn't the seat.
     */
    fun position(row: Int, letter: Char): Position? {
        val (d, seat) = find(row, letter) ?: return null
        val deck = deck(d) ?: return null
        val (toLeft, toRight) = nextTo(deck, seat)
        val outLeft = toLeft == null && aisleOut(d, deck, seat, true)
        val outRight = toRight == null && aisleOut(d, deck, seat, false)
        val window = (toLeft == null && !outLeft) || (toRight == null && !outRight)
        val aisle = outLeft || outRight || (toLeft != null && isAisle(deck, toLeft, seat)) || (toRight != null && isAisle(deck, seat, toRight))
        return when {
            window && aisle -> Position.WINDOW_AISLE
            window -> Position.WINDOW
            aisle -> Position.AISLE
            else -> Position.MIDDLE
        }
    }

    /**
     * Whether an exit door is in a wall beside [row]'s seats on [deck] (null: the first deck with that row; a row number
     * may be on both decks, each its own row): an exit row. It has to stand beside [EXIT_BESIDE] cells or more (all of a
     * shorter one) of a seat's solid part as drawn ([Seat.cushion], front to back, within its cells), or reach its front
     * at all, as for the row right behind a door; not only beside the room behind its back or less of the back of it, as
     * for the row ahead of a door.
     */
    fun exitBeside(row: Int, deck: Int? = null): Boolean {
        val on = deck ?: decks.firstOrNull { this.deck(it)?.seats?.any { s -> s.row == row } == true } ?: return false
        val d = this.deck(on) ?: return false
        return rowOf(d, row).any { s ->
            val b = boundsOf(s.cushion)
            val top = maxOf(b[2], s.y.toFloat())
            val bottom = minOf(b[3], s.bottom.toFloat())
            d.doors.any {
                val beside = minOf((it.y + it.h).toFloat(), bottom) - maxOf(it.y.toFloat(), top)
                val front = if (s.facesBack) it.y + it.h >= bottom else it.y <= top
                beside >= minOf(EXIT_BESIDE.toFloat(), bottom - top) || (beside > 0 && front)
            }
        }
    }

    /**
     * What is in front of seat [s] on [d], across its cells (toward the nose, or the tail when it faces backward): the
     * floor up to the nearest seat or box there (and the lines and doors it passes): what it faces, a bassinet hanging
     * there, and an exit door in its walls.
     */
    private class Ahead(val facing: Kind?, val bassinet: Boolean, val exit: Boolean)

    private fun ahead(d: Deck, s: Seat): Ahead {
        fun across(c: Cells) = c.x < s.right && c.right > s.x
        // How far ahead of the seat's cells [c]'s near edge is (below 0 when [c] isn't all ahead), and its far edge.
        fun near(c: Cells) = if (s.facesBack) c.y - s.bottom else s.y - c.bottom
        fun far(c: Cells) = if (s.facesBack) c.bottom - s.bottom else s.y - c.y
        // The nearest seat or box ahead across the seat's cells (bassinets and lines aside); else the deck's end. A seat
        // ahead is one starting ahead over at least half of the seat's cells across, as when drawing its letter: its cells
        // may reach into this seat's (its solid part is short of their back), leaving no floor between.
        var open = if (s.facesBack) d.length - s.bottom else s.y
        var stopped = false
        var what: Kind? = null
        var seatAhead = false
        for (o in d.seats) {
            if (o === s || far(o.cells) <= 0 || minOf(o.right, s.right) - maxOf(o.x, s.x) < s.w / 2) continue
            val gap = maxOf(near(o.cells), 0)
            if (gap < open) {
                open = gap
                stopped = true
                seatAhead = true
            }
        }
        // A box only reaching over the side of the seat's cells (less than [BOX_ACROSS] across) ends the floor there too,
        // but the seat isn't behind it; one as near that is in front of more of the seat is what it is behind.
        var grazed = false
        for (f in d.facilities) if (f.kind != Kind.BASSINET && !f.kind.thin) for (b in f.boxes) {
            if (!across(b) || near(b) < 0) continue
            val graze = minOf(b.right, s.right) - maxOf(b.x, s.x) < minOf(BOX_ACROSS, s.w)
            if (near(b) < open || (near(b) == open && (seatAhead || (grazed && !graze)))) {
                open = near(b)
                stopped = true
                // A side table, an ottoman or a jump seat ahead is nothing to sit behind.
                what = f.kind.takeIf { !graze && it != Kind.TABLE && it != Kind.OTTOMAN && it != Kind.JUMP_SEAT }
                seatAhead = false
                grazed = graze
            }
        }
        // A partition or curtain across the floor ahead, the nearest.
        val line = d.facilities.filter { it.kind.thin }.flatMap { f -> f.boxes.filter { it.h == 0 && across(it) && near(it) in 0..open }.map { f.kind to near(it) } }
            .minByOrNull { it.second }
        // A bassinet over that floor, on the seat's side of that line (one beyond it is for the seats facing it).
        val bassinet = d.facilities.any { f ->
            f.kind == Kind.BASSINET && f.boxes.any { across(it) && near(it) >= 0 && far(it) <= open && (line == null || near(it) < line.second) }
        }
        // The open floor ahead, front to back: from cell [from], [open] cells.
        val from = if (s.facesBack) s.bottom else s.y - open
        val exit = stopped && d.doors.any { it.y < from + open && it.y + it.h > from }
        return Ahead(line?.first ?: what?.takeIf { open <= 40 }, bassinet, exit)
    }

    /** Whether the wing is out of seat [row][letter]'s window. */
    fun besideWing(row: Int, letter: Char): Boolean {
        val (d, s) = find(row, letter) ?: return false
        val wing = deck(d)?.wing ?: return false
        return s.y <= wing.last && s.bottom > wing.first
    }

    /**
     * What is in front of [row][letter], in order: "extra legroom" when it is marked so ([Mark.EXTRA_LEGROOM]; never
     * from the drawing, which isn't to scale everywhere) and not blocked (a blocked seat isn't sold: it keeps the mark
     * but never says it); what it is behind ("behind a lavatory": [ahead]) or, with extra legroom, "behind an exit" for
     * an exit door in a wall beside the floor ahead, when a seat or a box ends that floor (not the deck's end); and
     * "bassinet position".
     */
    fun aheadText(row: Int, letter: Char): List<String> {
        val (d, s) = find(row, letter) ?: return emptyList()
        val a = ahead(deck(d) ?: return emptyList(), s)
        val extra = Mark.EXTRA_LEGROOM in s.marks && !s.blocked
        return listOfNotNull(
            "extra legroom".takeIf { extra },
            a.facing?.let { "behind ${it.noun}" } ?: "behind an exit".takeIf { a.exit && extra },
            "bassinet position".takeIf { a.bassinet },
        )
    }

    /**
     * What [row][letter] is like, for a list of the user's seats: "Window · business · extra legroom, behind an exit",
     * "Aisle · upper deck"; the cabin only when it isn't economy (never without [cabin]), the deck only on a
     * double-decker's upper deck. Null when the map hasn't the seat.
     */
    fun describe(row: Int, letter: Char, cabin: Boolean = true): String? {
        val position = position(row, letter) ?: return null
        val (d, s) = find(row, letter) ?: return null
        val parts = mutableListOf(positionText(position, s.marks))
        if (cabin && s.cabin != 'Y') parts += CABIN_NAMES.getValue(s.cabin).lowercase(Locale.ROOT)
        if (d == UPPER) parts += "upper deck"
        // Its row on its own deck: the same number may be a row on the other deck too.
        val notes = (listOfNotNull("exit row".takeIf { exitBeside(row, d) }) + aheadText(row, letter)).toMutableList()
        if (s.facesBack) notes += "faces backward"
        if (Mark.NO_RECLINE in s.marks) notes += "doesn't recline"
        if (s.blocked) notes += "blocked"
        if (notes.isNotEmpty()) parts += notes.joinToString(", ")
        return parts.joinToString(" · ")
    }

    /** "Window", or "Window, no window" for one marked so. */
    fun positionText(position: Position, marks: Set<Mark>): String =
        if (Mark.NO_WINDOW in marks && (position == Position.WINDOW || position == Position.WINDOW_AISLE)) position.label + ", no window"
        else position.label

    /**
     * As kept: each deck's size within bounds; seats within it, of a cabin, at most [MAX_SEAT] cells each way, turned
     * −60 to 60 degrees, a seat ("12F") only once on the map (the first), none whose solid part ([Seat.cushion])
     * overlaps an earlier one's; facilities' boxes within the deck (lines for thin kinds, else at least a cell each way),
     * none over a seat's solid part or an earlier box's cells, each facility the parts that join up, those without boxes gone; doors within the walls, those meeting on
     * one side as one; the wing and the taper within the deck (or gone), the taper's width 0.3 to 1; names trimmed.
     */
    fun normalized(): SeatMap {
        val labels = HashSet<String>()
        fun deck(d: Deck): Deck {
            val width = d.width.coerceIn(MIN_SIZE, MAX_WIDTH)
            val length = d.length.coerceIn(MIN_SIZE, MAX_LENGTH)
            val sized = d.copy(width = width, length = length)
            val seats = mutableListOf<Seat>()
            val solids = mutableListOf<List<Pair<Float, Float>>>() // the seats' solid parts, worked out once
            val bounds = mutableListOf<FloatArray>() // and their bounding boxes, so only those that meet are compared
            // Whether [p] (bounding box [pb]) overlaps a seat's solid part kept so far: overlap() starts with the same box test.
            fun hits(p: List<Pair<Float, Float>>, pb: FloatArray) =
                solids.indices.any { i -> bounds[i].let { b -> b[1] > pb[0] && pb[1] > b[0] && b[3] > pb[2] && pb[3] > b[2] } && overlap(solids[i], p) }
            for (s in d.seats) {
                val t = s.copy(letter = s.letter.uppercaseChar(), angle = s.angle.coerceIn(-60, 60), marks = s.marks)
                if (t.row !in 1..MAX_ROW || t.letter !in 'A'..'Z' || t.cabin !in Aircraft.CABINS) continue
                if (t.w !in 1..MAX_SEAT || t.h !in 1..MAX_SEAT || !sized.inside(t.cells)) continue
                if (t.label in labels) continue
                val solid = t.cushion
                val box = boundsOf(solid)
                if (hits(solid, box)) continue
                labels += t.label
                seats += t
                solids += solid
                bounds += box
            }
            val placed = mutableListOf<Cells>()
            val things = d.facilities.flatMap { f ->
                val boxes = f.boxes.filter { b ->
                    val shape = if (f.kind.thin) b.line && (b.w > 0 || b.h > 0) && b.w >= 0 && b.h >= 0 else b.w > 0 && b.h > 0
                    val within = b.x >= 0 && b.y >= 0 && b.right <= width && b.bottom <= length
                    (shape && within && (b.line || b.corners.let { c -> !hits(c, boundsOf(c)) }) && placed.none { it.overlaps(b) })
                        .also { if (it && !b.line) placed += b }
                }.distinct()
                parts(boxes).map { Facility(f.kind, it) }
            }
            val doors = d.doors.mapNotNull { o ->
                val y = o.y.coerceIn(0, length - 1)
                Door(o.right, y, o.h.coerceIn(1, length - y)).takeIf { o.h > 0 }
            }.sortedWith(compareBy({ it.right }, { it.y })).fold(mutableListOf<Door>()) { out, o ->
                val last = out.lastOrNull()
                if (last != null && last.right == o.right && o.y <= last.y + last.h) out[out.lastIndex] = last.copy(h = maxOf(last.h, o.y + o.h - last.y))
                else out += o
                out
            }
            val wing = d.wing?.let { maxOf(it.first, 0)..minOf(it.last, length - 1) }?.takeIf { !it.isEmpty() }
            val tail = d.tail?.takeIf { it.from in 0 until length }?.let { Taper(it.from, it.width.coerceIn(0.3f, 1f)) }
            val nose = d.nose?.takeIf { it.to in 1 until length }?.let { Nose(it.to, it.width.coerceIn(0.3f, 1f)) }
            return Deck(width, length, seats.sortedWith(compareBy({ it.row }, { it.x }, { it.letter })), things, doors, wing, tail, nose)
        }
        return copy(
            main = deck(main), upper = upper?.let(::deck), wingShape = wingShape?.normalized(),
            airline = airline.trim(), name = name.trim(), typeCode = typeCode.trim().uppercase(Locale.ROOT),
        )
    }

    /** Why the map can't be kept, for the user; null when it can. */
    fun problem(): String? = if (seats.isEmpty()) "A seat map needs at least one seat." else null

    companion object {
        const val MAIN = 0
        const val UPPER = 1
        const val MAX_ROW = 998

        /** A cell of the grid, in dp: 1 cm of the real cabin (at [pl.u8cat.arctern.util.SeatPlan.DP_PER_M]). */
        const val CELL = 0.32f

        /** A deck's size, in cells: at least, and at most across and front to back. */
        const val MIN_SIZE = 40
        const val MAX_WIDTH = 1200
        const val MAX_LENGTH = 8000

        /** The most cells a seat spans either way (a first-class suite's 2.4 m). */
        const val MAX_SEAT = 400

        /**
         * A seat is drawn this many cells in from each side of its cells, and this many short of their back, so that
         * neighbours stand apart: [pl.u8cat.arctern.util.SeatPlan.GAP] / 2 and [pl.u8cat.arctern.util.SeatPlan.ROW_GAP]
         * at [CELL] dp a cell.
         */
        const val CUSHION_SIDE = 3.125f
        const val CUSHION_BACK = 15.625f

        /** [p]'s bounding box: left, right, front, back. */
        fun boundsOf(p: List<Pair<Float, Float>>): FloatArray =
            floatArrayOf(p.minOf { it.first }, p.maxOf { it.first }, p.minOf { it.second }, p.maxOf { it.second })

        /** Whether convex polygons [p] and [q] overlap by more than a hundredth of a cell (separating axes). */
        fun overlap(p: List<Pair<Float, Float>>, q: List<Pair<Float, Float>>): Boolean {
            if (p.maxOf { it.first } <= q.minOf { it.first } || q.maxOf { it.first } <= p.minOf { it.first } ||
                p.maxOf { it.second } <= q.minOf { it.second } || q.maxOf { it.second } <= p.minOf { it.second }) return false
            for (poly in listOf(p, q)) {
                for (i in poly.indices) {
                    val (x1, y1) = poly[i]
                    val (x2, y2) = poly[(i + 1) % poly.size]
                    val ax = y1 - y2
                    val ay = x2 - x1
                    val n = kotlin.math.sqrt(ax * ax + ay * ay)
                    if (n == 0f) continue
                    val pa = p.map { (it.first * ax + it.second * ay) / n }
                    val pb = q.map { (it.first * ax + it.second * ay) / n }
                    if (minOf(pa.max(), pb.max()) - maxOf(pa.min(), pb.min()) <= 0.01f) return false
                }
            }
            return true
        }

        /** Whether point [px], [py] is inside convex polygon [p] (its corners in order). */
        fun contains(p: List<Pair<Float, Float>>, px: Float, py: Float): Boolean {
            var sign = 0
            for (i in p.indices) {
                val (x1, y1) = p[i]
                val (x2, y2) = p[(i + 1) % p.size]
                val c = (x2 - x1) * (py - y1) - (y2 - y1) * (px - x1)
                val s = if (c > 0) 1 else if (c < 0) -1 else 0
                if (s != 0) {
                    if (sign != 0 && s != sign) return false
                    sign = s
                }
            }
            return true
        }

        /** A seat's usual cells by cabin, across and front to back (its room around it included): economy 50 cm by an 80 cm pitch. */
        val FOOTPRINTS = mapOf('F' to (80 to 130), 'C' to (70 to 100), 'W' to (60 to 100), 'Y' to (50 to 80))

        /** An aisle's usual cells, and the room left between the walls and the widest row. */
        const val AISLE = 50
        const val SIDE = 10

        /** How far across a seat's cells (at most all of them) a box ahead reaches for the seat to be behind it ([describe]). */
        const val BOX_ACROSS = 10

        /** How far front to back an exit door stands beside a seat as drawn, short of its front, for its row to be an exit row ([exitBeside]), in cells. */
        const val EXIT_BESIDE = 10

        /** The cabins' names, as the flights' classes are written ("Premium Economy"). */
        val CABIN_NAMES = mapOf('F' to "First", 'C' to "Business", 'W' to "Premium Economy", 'Y' to "Economy")
        val DECK_NAMES = mapOf(MAIN to "Main deck", UPPER to "Upper deck")

        /** [deck]'s name, with how many of the user's seats it has when any: "Main deck · 1 of mine". */
        fun deckLabel(deck: Int, yours: Int): String = DECK_NAMES.getValue(deck) + if (yours > 0) " · $yours of mine" else ""

        fun seat(row: Int, letter: Char) = "$row$letter"

        fun footprint(cabin: Char): Pair<Int, Int> = FOOTPRINTS[cabin] ?: FOOTPRINTS.getValue('Y')

        /** [boxes] by the parts that join up ([Cells.joins]), each in their order. */
        fun parts(boxes: List<Cells>): List<List<Cells>> {
            val left = boxes.toMutableList()
            val out = mutableListOf<List<Cells>>()
            while (left.isNotEmpty()) {
                val part = mutableListOf(left.removeAt(0))
                var i = 0
                while (i < part.size) {
                    val b = part[i++]
                    val joined = left.filter { it.joins(b) }
                    left.removeAll(joined)
                    part += joined
                }
                out += boxes.filter { it in part }
            }
            return out
        }

        /** A seat as written on a boarding pass ("12F", "012 f"): its row and letter; null otherwise. */
        fun parseSeat(text: String): Pair<Int, Char>? {
            val m = Regex("""0*(\d{1,3})\s*([A-Za-z])""").matchEntire(text.trim()) ?: return null
            val row = m.groupValues[1].toInt().takeIf { it in 1..MAX_ROW } ?: return null
            return row to m.groupValues[2][0].uppercaseChar()
        }

        /**
         * Seat letters as typed ("abc def", "ABC-DEF", "A|EF|K"), as kept: upper case, blocks between aisles split by one
         * space. Null when they can't be: other characters, a letter twice, more than 4 blocks or 12 seats, or a block
         * of more than 5.
         */
        fun parseLetters(text: String): String? {
            val blocks = text.uppercase(Locale.ROOT).split(Regex("[\\s\\-|/]+")).filter { it.isNotEmpty() }
            if (blocks.isEmpty() || blocks.size > 4 || blocks.any { b -> b.length > 5 || b.any { it !in 'A'..'Z' } }) return null
            val all = blocks.joinToString("")
            if (all.length > 12 || all.toSet().size != all.length) return null
            return blocks.joinToString(" ")
        }

        /**
         * Why [text] can't be seat letters ([parseLetters]), for the user: "Each letter only once: A repeats"; null when it
         * can.
         */
        fun lettersProblem(text: String): String? {
            if (parseLetters(text) != null) return null
            val blocks = text.uppercase(Locale.ROOT).split(Regex("[\\s\\-|/]+")).filter { it.isNotEmpty() }
            val all = blocks.joinToString("")
            val repeated = all.groupingBy { it }.eachCount().filterValues { it > 1 }.keys.sorted()
            return when {
                blocks.isEmpty() -> "Type the letters, a space for each aisle: ABC DEF"
                all.any { it !in 'A'..'Z' } -> "Only letters A to Z, a space for each aisle: ABC DEF"
                repeated.isNotEmpty() -> "Each letter only once: " + repeated.joinToString(", ") + if (repeated.size == 1) " repeats" else " repeat"
                blocks.size > 4 -> "${blocks.size} blocks of seats: 4 at most"
                blocks.any { it.length > 5 } -> "5 seats to a block at most"
                else -> "${all.length} seats across: 12 at most"
            }
        }

        /** The usual letters of each layout, for the editor's choices: 2-2 "AC DF", 3-3 "ABC DEF", … */
        val LAYOUTS = listOf(
            "A CD", "AC DF", "AC DEF", "ABC DEF", "A E K", "A EF K", "AC DG HK", "AC DEF HK", "AC DEFG HK", "AC DEFGH JK", "ABC DEF GHK",
            "ABC DEFG HJK",
        )
    }
}

/** A seat map's row ([SeatMap]): its airline, name and type, and its wing's look. */
@Entity(tableName = "seat_maps")
data class SeatMapRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val airline: String = "",
    val name: String = "",
    val typeCode: String = "",
    /** [SeatMap.wingShape]: degrees, both or neither. */
    val wingSweep: Float? = null,
    val wingTrailing: Float? = null,
)

/** One [SeatMap.Deck] of a map: its size, the cells its wing's root spans, where it narrows into the tail and how its front is in the nose (both or neither of each pair). */
@Entity(
    tableName = "seat_decks", primaryKeys = ["mapId", "deck"],
    foreignKeys = [ForeignKey(entity = SeatMapRow::class, parentColumns = ["id"], childColumns = ["mapId"], onDelete = ForeignKey.CASCADE)],
)
data class SeatDeckRow(
    val mapId: Long,
    val deck: Int,
    val width: Int,
    val length: Int,
    val wingFirst: Int? = null,
    val wingLast: Int? = null,
    val tailFrom: Int? = null,
    val tailWidth: Float? = null,
    val noseTo: Int? = null,
    val noseWidth: Float? = null,
)

/** One [SeatMap.Seat] of a map, on [deck]. */
@Entity(
    tableName = "seat_seats", primaryKeys = ["mapId", "rowNumber", "letter"],
    foreignKeys = [ForeignKey(entity = SeatMapRow::class, parentColumns = ["id"], childColumns = ["mapId"], onDelete = ForeignKey.CASCADE)],
)
data class SeatSeatRow(
    val mapId: Long,
    val rowNumber: Int,
    val letter: String,
    val deck: Int,
    val cabin: String,
    val x: Int,
    val y: Int,
    val w: Int,
    val h: Int,
    val angle: Int,
    val facesBack: Boolean,
)

/** One [SeatMap.Mark] of a seat ("12F"), by its key. */
@Entity(
    tableName = "seat_marks", primaryKeys = ["mapId", "seat", "mark"],
    foreignKeys = [ForeignKey(entity = SeatMapRow::class, parentColumns = ["id"], childColumns = ["mapId"], onDelete = ForeignKey.CASCADE)],
)
data class SeatMarkRow(val mapId: Long, val seat: String, val mark: String)

/** One [SeatMap.Facility] of a map's [deck], [facility] its place in the map's list (from 0, decks in order), by its kind's key. */
@Entity(
    tableName = "seat_facilities", primaryKeys = ["mapId", "facility"],
    foreignKeys = [ForeignKey(entity = SeatMapRow::class, parentColumns = ["id"], childColumns = ["mapId"], onDelete = ForeignKey.CASCADE)],
)
data class SeatFacilityRow(val mapId: Long, val facility: Int, val kind: String, val deck: Int)

/** One box ([SeatMap.Cells]) of a map's [facility]. */
@Entity(
    tableName = "seat_boxes", primaryKeys = ["mapId", "facility", "x", "y", "w", "h"],
    foreignKeys = [
        ForeignKey(entity = SeatFacilityRow::class, parentColumns = ["mapId", "facility"], childColumns = ["mapId", "facility"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["mapId", "facility"])],
)
data class SeatBoxRow(val mapId: Long, val facility: Int, val x: Int, val y: Int, val w: Int, val h: Int)

/** One [SeatMap.Door] of a map's [deck]: [side] 0 left, 1 right. */
@Entity(
    tableName = "seat_doors", primaryKeys = ["mapId", "deck", "side", "y"],
    foreignKeys = [ForeignKey(entity = SeatMapRow::class, parentColumns = ["id"], childColumns = ["mapId"], onDelete = ForeignKey.CASCADE)],
)
data class SeatDoorRow(val mapId: Long, val deck: Int, val side: Int, val y: Int, val h: Int)

/** A seat map as read: its row and its parts' rows; kinds and marks this version doesn't know are left out. */
data class SeatMapWithParts(
    @Embedded val map: SeatMapRow,
    @Relation(parentColumn = "id", entityColumn = "mapId") val decks: List<SeatDeckRow>,
    @Relation(parentColumn = "id", entityColumn = "mapId") val seats: List<SeatSeatRow>,
    @Relation(parentColumn = "id", entityColumn = "mapId") val marks: List<SeatMarkRow>,
    @Relation(parentColumn = "id", entityColumn = "mapId") val facilities: List<SeatFacilityRow>,
    @Relation(parentColumn = "id", entityColumn = "mapId") val boxes: List<SeatBoxRow>,
    @Relation(parentColumn = "id", entityColumn = "mapId") val doors: List<SeatDoorRow>,
) {
    fun toSeatMap(): SeatMap {
        val marksOf = marks.groupBy { it.seat }.mapValues { (_, rows) -> rows.mapNotNull { SeatMap.Mark.of(it.mark) }.toSet() }
        val boxesOf = boxes.groupBy { it.facility }
        fun deck(d: Int): SeatMap.Deck? {
            val row = decks.firstOrNull { it.deck == d } ?: return null
            return SeatMap.Deck(
                row.width, row.length,
                seats.filter { it.deck == d }.mapNotNull { s ->
                    val letter = s.letter.firstOrNull() ?: return@mapNotNull null
                    SeatMap.Seat(s.rowNumber, letter, s.cabin.firstOrNull() ?: 'Y', s.x, s.y, s.w, s.h, s.angle, s.facesBack, marksOf[SeatMap.seat(s.rowNumber, letter)].orEmpty())
                }.sortedWith(compareBy({ it.row }, { it.x }, { it.letter })),
                facilities.filter { it.deck == d }.sortedBy { it.facility }.mapNotNull { f ->
                    SeatMap.Kind.of(f.kind)?.let { kind -> SeatMap.Facility(kind, boxesOf[f.facility].orEmpty().map { SeatMap.Cells(it.x, it.y, it.w, it.h) }.sortedWith(compareBy({ it.y }, { it.x }))) }
                },
                doors.filter { it.deck == d }.map { SeatMap.Door(it.side == 1, it.y, it.h) }.sortedWith(compareBy({ it.right }, { it.y })),
                if (row.wingFirst != null && row.wingLast != null) row.wingFirst..row.wingLast else null,
                if (row.tailFrom != null && row.tailWidth != null) SeatMap.Taper(row.tailFrom, row.tailWidth) else null,
                if (row.noseTo != null && row.noseWidth != null) SeatMap.Nose(row.noseTo, row.noseWidth) else null,
            )
        }
        return SeatMap(
            id = map.id,
            main = deck(SeatMap.MAIN) ?: SeatMap.Deck(),
            upper = deck(SeatMap.UPPER),
            airline = map.airline,
            name = map.name,
            typeCode = map.typeCode,
            wingShape = if (map.wingSweep != null && map.wingTrailing != null) SeatMap.WingShape(map.wingSweep, map.wingTrailing) else null,
        )
    }
}

/**
 * One row of [SeatMapDao.observeSummaries]: a map's name and type, whether it has an upper deck, and its seats of one
 * [cabin] (none: a map without seats, [cabin] and [seats] null).
 */
data class SeatMapCabinRow(
    val id: Long,
    val airline: String,
    val name: String,
    val typeCode: String,
    val hasUpper: Boolean,
    val cabin: String?,
    val seats: Int?,
)

/**
 * What lists and choices of seat maps show of one without reading its seats: its name and type, whether it has an upper
 * deck, and its seats per cabin ([counts], as [SeatMap.counts]). [asMap] stands in for it where a title is worked out.
 */
class SeatMapSummary(val id: Long, val airline: String, val name: String, val typeCode: String, val hasUpper: Boolean, val counts: Map<Char, Int>) {
    val label: String get() = listOf(airline.trim(), name.trim()).filter { it.isNotEmpty() }.joinToString(" ")
    val total: Int get() = counts.values.sum()
    val seatsText: String get() = counts.entries.joinToString(" ") { "${it.key}${it.value}" }

    /** A map with its name and type but no seats: for [pl.u8cat.arctern.util.SeatMaps.title] and the like. */
    fun asMap(): SeatMap = SeatMap(id = id, airline = airline, name = name, typeCode = typeCode)

    companion object {
        /** The summaries in [rows] ([SeatMapDao.observeSummaries]), in the order of their first rows. */
        fun of(rows: List<SeatMapCabinRow>): List<SeatMapSummary> {
            val byMap = LinkedHashMap<Long, MutableList<SeatMapCabinRow>>()
            for (r in rows) byMap.getOrPut(r.id) { mutableListOf() } += r
            return byMap.values.map { parts -> of(parts.first(), parts.mapNotNull { r -> r.cabin?.firstOrNull()?.let { it to (r.seats ?: 0) } }) }
        }

        /** [head]'s map with [cabins] (a cabin and its seats, blocked ones aside): as [SeatMap.counts] has them. */
        fun of(head: SeatMapCabinRow, cabins: List<Pair<Char, Int>>): SeatMapSummary {
            val n = HashMap<Char, Int>()
            for ((cabin, seats) in cabins) n[cabin] = (n[cabin] ?: 0) + seats
            val counts = Aircraft.CABINS.filter { (n[it] ?: 0) > 0 }.associateWith { n.getValue(it) }
            return SeatMapSummary(head.id, head.airline, head.name, head.typeCode, head.hasUpper, counts)
        }
    }
}

/** Seat maps with their parts, and which aircraft use them ([Aircraft.seatMapId]). */
@Dao
interface SeatMapDao {
    @Transaction
    @Query("SELECT * FROM seat_maps")
    fun observeAll(): Flow<List<SeatMapWithParts>>

    @Transaction
    @Query("SELECT * FROM seat_maps")
    suspend fun getAll(): List<SeatMapWithParts>

    @Transaction
    @Query("SELECT * FROM seat_maps WHERE id = :id")
    suspend fun get(id: Long): SeatMapWithParts?

    /** Map [id] with its parts, read again after each change; null while there is none. */
    @Transaction
    @Query("SELECT * FROM seat_maps WHERE id = :id")
    fun observe(id: Long): Flow<SeatMapWithParts?>

    /** How many maps there are, without reading them. */
    @Query("SELECT COUNT(*) FROM seat_maps")
    fun observeCount(): Flow<Int>

    /**
     * Every map's name and type, whether it has an upper deck, and its seats per cabin as [SeatMapWithParts.toSeatMap]
     * reads them (on a deck it has, with a letter, the cabin's first letter or Y), blocked ones left out: one row per map
     * and cabin, a map without seats once, with no cabin ([SeatMapSummary.of] puts them together).
     */
    @Query(
        """
        SELECT m.id AS id, m.airline AS airline, m.name AS name, m.typeCode AS typeCode,
            EXISTS (SELECT 1 FROM seat_decks u WHERE u.mapId = m.id AND u.deck = 1) AS hasUpper,
            c.cabin AS cabin, c.seats AS seats
        FROM seat_maps m LEFT JOIN (
            SELECT s.mapId AS mapId, CASE WHEN s.cabin = '' THEN 'Y' ELSE substr(s.cabin, 1, 1) END AS cabin, COUNT(*) AS seats
            FROM seat_seats s
            WHERE s.letter != '' AND s.deck IN (0, 1)
                AND EXISTS (SELECT 1 FROM seat_decks d WHERE d.mapId = s.mapId AND d.deck = s.deck)
                AND NOT EXISTS (
                    SELECT 1 FROM seat_marks k
                    WHERE k.mapId = s.mapId AND k.seat = s.rowNumber || substr(s.letter, 1, 1) AND k.mark = 'blocked'
                )
            GROUP BY s.mapId, CASE WHEN s.cabin = '' THEN 'Y' ELSE substr(s.cabin, 1, 1) END
        ) c ON c.mapId = m.id
        ORDER BY m.id
        """,
    )
    fun observeSummaries(): Flow<List<SeatMapCabinRow>>

    @Insert
    suspend fun insertMap(row: SeatMapRow): Long

    /** 1 when the map was there to update, else 0. */
    @Update
    suspend fun updateMap(row: SeatMapRow): Int

    @Insert
    suspend fun insertDecks(rows: List<SeatDeckRow>)

    @Insert
    suspend fun insertSeats(rows: List<SeatSeatRow>)

    @Insert
    suspend fun insertMarks(rows: List<SeatMarkRow>)

    @Insert
    suspend fun insertFacilities(rows: List<SeatFacilityRow>)

    @Insert
    suspend fun insertBoxes(rows: List<SeatBoxRow>)

    @Insert
    suspend fun insertDoors(rows: List<SeatDoorRow>)

    @Query("DELETE FROM seat_decks WHERE mapId = :mapId")
    suspend fun deleteDecks(mapId: Long)

    @Query("DELETE FROM seat_seats WHERE mapId = :mapId")
    suspend fun deleteSeats(mapId: Long)

    @Query("DELETE FROM seat_marks WHERE mapId = :mapId")
    suspend fun deleteMarks(mapId: Long)

    /** The map's facilities, and with them their boxes. */
    @Query("DELETE FROM seat_facilities WHERE mapId = :mapId")
    suspend fun deleteFacilities(mapId: Long)

    @Query("DELETE FROM seat_doors WHERE mapId = :mapId")
    suspend fun deleteDoors(mapId: Long)

    /** Has [aircraft] use the map [mapId] (null: none). */
    @Query("UPDATE aircraft SET seatMapId = :mapId WHERE id IN (:aircraft)")
    suspend fun link(aircraft: List<Long>, mapId: Long?)

    /** Gives [aircraft] that have no seats ([Aircraft.seats] empty) the [seats]; those that have some keep them. */
    @Query("UPDATE aircraft SET seats = :seats WHERE id IN (:aircraft) AND seats = ''")
    suspend fun fillSeats(aircraft: List<Long>, seats: String)

    /** Deletes map [id] with its parts; the aircraft using it keep their seat counts. */
    @Query("DELETE FROM seat_maps WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM seat_maps")
    suspend fun clear()

    /**
     * Saves [map] with its parts: a new one with id 0, else the one with its id (made with that id when there is none,
     * as from a backup). Gives its id.
     */
    @Transaction
    suspend fun save(map: SeatMap): Long {
        val m = map.normalized()
        val row = SeatMapRow(m.id, m.airline, m.name, m.typeCode, m.wingShape?.sweep, m.wingShape?.trailing)
        val id = if (m.id == 0L) insertMap(row) else m.id.also { if (updateMap(row) == 0) insertMap(row) }
        deleteDecks(id)
        deleteSeats(id)
        deleteMarks(id)
        deleteFacilities(id)
        deleteDoors(id)
        val rows = SeatMapRows.of(id, m)
        insertDecks(rows.decks)
        insertSeats(rows.seats)
        insertMarks(rows.marks)
        insertFacilities(rows.facilities)
        insertBoxes(rows.boxes)
        insertDoors(rows.doors)
        return id
    }
}

/** A map's parts as the rows that keep them ([SeatMapDao.save], and the migration to v6). */
class SeatMapRows(
    val decks: List<SeatDeckRow>,
    val seats: List<SeatSeatRow>,
    val marks: List<SeatMarkRow>,
    val facilities: List<SeatFacilityRow>,
    val boxes: List<SeatBoxRow>,
    val doors: List<SeatDoorRow>,
) {
    companion object {
        /** [m]'s parts (normalized) as map [id]'s rows. */
        fun of(id: Long, m: SeatMap): SeatMapRows {
            val decks = m.decks.mapNotNull { d -> m.deck(d)?.let { d to it } }
            val facilities = decks.flatMap { (d, deck) -> deck.facilities.map { d to it } }
            return SeatMapRows(
                decks.map { (d, deck) -> SeatDeckRow(id, d, deck.width, deck.length, deck.wing?.first, deck.wing?.last, deck.tail?.from, deck.tail?.width, deck.nose?.to, deck.nose?.width) },
                decks.flatMap { (d, deck) -> deck.seats.map { s -> SeatSeatRow(id, s.row, s.letter.toString(), d, s.cabin.toString(), s.x, s.y, s.w, s.h, s.angle, s.facesBack) } },
                decks.flatMap { (_, deck) -> deck.seats.flatMap { s -> s.marks.map { SeatMarkRow(id, s.label, it.key) } } },
                facilities.mapIndexed { i, (d, f) -> SeatFacilityRow(id, i, f.kind.key, d) },
                facilities.flatMapIndexed { i, (_, f) -> f.boxes.distinct().map { SeatBoxRow(id, i, it.x, it.y, it.w, it.h) } },
                decks.flatMap { (d, deck) -> deck.doors.map { SeatDoorRow(id, d, if (it.right) 1 else 0, it.y, it.h) } },
            )
        }
    }
}
