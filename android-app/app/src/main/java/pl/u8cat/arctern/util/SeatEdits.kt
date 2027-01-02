package pl.u8cat.arctern.util

import pl.u8cat.arctern.data.SeatMap
import pl.u8cat.arctern.data.SeatMap.Cells
import pl.u8cat.arctern.data.SeatMap.Companion.CELL
import pl.u8cat.arctern.data.SeatMap.Deck
import pl.u8cat.arctern.data.SeatMap.Seat

/**
 * The seat map editor's changes, each to many seats at once where it can: a change that would put something outside
 * its deck or over another (a seat's solid part, a box's cells), put a seat where the walls as drawn cut it (where they
 * come in at the nose or into the tail, of the deck's type ([SeatPlan]): its solid part past them, or further past than
 * before), make the deck longer than its type's cabin ([longest]), or give two seats one number and letter, is refused
 * (null).
 */
object SeatEdits {
    /**
     * Whether [seats] (of [d], replacing [picked]) all fit: inside the deck, their solid parts over no other seat's or box
     * ([SeatMap.Deck.taken]), nor each other's. Each is tested only against the seats beside it front to back: all taken
     * by their solid parts' fronts, those from the tallest one's length ahead of its front to its back.
     */
    private fun fits(d: Deck, picked: Set<String>, seats: List<Seat>): Boolean {
        if (!seats.all { d.inside(it.cells) }) return false
        val others = d.seats.filter { it.label !in picked }.sortedBy { it.solidBounds[2] }
        val fronts = FloatArray(others.size) { others[it].solidBounds[2] }
        // A cell more, for the rounding of the lengths.
        val reach = (others.maxOfOrNull { it.solidBounds[3] - it.solidBounds[2] } ?: 0f) + 1f
        for (s in seats) {
            val b = s.solidBounds
            var i = firstFrom(fronts, b[2] - reach)
            while (i < others.size && fronts[i] < b[3]) {
                val o = others[i++]
                if (o.overlaps(s) && o.label != s.label) return false
            }
            if (d.facilities.any { f -> f.boxes.any { s.overlaps(it) } }) return false
        }
        val byFront = seats.sortedBy { it.solidBounds[2] }
        for (i in byFront.indices) {
            val back = byFront[i].solidBounds[3]
            var j = i + 1
            while (j < byFront.size && byFront[j].solidBounds[2] < back) if (byFront[i].overlaps(byFront[j++])) return false
        }
        return true
    }

    /** The first index of [sorted] (ascending) holding [from] or more; its size when none does. */
    private fun firstFrom(sorted: FloatArray, from: Float): Int {
        var lo = 0
        var hi = sorted.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (sorted[mid] < from) lo = mid + 1 else hi = mid
        }
        return lo
    }

    private fun replaced(d: Deck, picked: Set<String>, seats: List<Seat>): Deck =
        d.copy(seats = (d.seats.filter { it.label !in picked } + seats).sortedWith(compareBy({ it.row }, { it.x }, { it.letter })))

    /** How far a seat's solid part may reach past a wall's line, in dp: as good as touching it. */
    private const val TOUCH = 0.05f

    /**
     * The walls of [d] as drawn for [deck] of a [type] (blank: none): they depend only on its size, its own nose and tail,
     * and whether it has seats, so it is laid out with one of them and nothing else.
     */
    private fun walls(d: Deck, deck: Int, type: String): SeatPlan = SeatPlan(
        SeatMap().withDeck(deck, d.copy(seats = d.seats.take(1), facilities = emptyList(), doors = emptyList(), wing = null)),
        d.width * CELL + 100f, deck, type,
    )

    /** How far [s]'s solid part reaches past [plan]'s walls where they come in, in dp (0 or less: it doesn't). */
    private fun past(plan: SeatPlan, s: Seat): Float = s.cushion.maxOf { (x, y) ->
        val inset = plan.inset(plan.nose + y * CELL)
        maxOf(inset - x * CELL, x * CELL - (plan.fw - inset))
    }

    /**
     * Whether the walls of [after] ([deck], of a [type]) cut none of its seats further than those of [before] cut them
     * there (a seat new to it not at all): a seat left where it was keeps a cut its walls made before.
     */
    private fun clear(before: Deck, after: Deck, deck: Int, type: String): Boolean {
        val now = walls(after, deck, type)
        if (!now.narrows) return true
        val then = walls(before, deck, type)
        val was = before.seats.associateBy { it.label }
        return after.seats.all { s -> past(now, s) <= maxOf(0f, was[s.label]?.let { past(then, it) } ?: 0f) + TOUCH }
    }

    /**
     * The longest [d] ([deck] of a [type], blank: none) may be made: as its type's cabin when that is known
     * ([SeatMaps.cabinLength]; as it is when longer), else the longest a deck can be.
     */
    fun longest(d: Deck, deck: Int, type: String): Int =
        SeatMaps.cabinLength(type, deck)?.let { maxOf(it, d.length).coerceAtMost(SeatMap.MAX_LENGTH) } ?: SeatMap.MAX_LENGTH

    /**
     * [after], [before] with seats added (its walls as of [deck] of a [type]), or null when its walls cut a seat
     * ([clear]): rows added where the cabin narrows into the tail are refused, the deck isn't made longer for them.
     */
    private fun roomFor(before: Deck, after: Deck, deck: Int, type: String): Deck? =
        after.takeIf { clear(before, it, deck, type) }

    /** Half the width of the line the walls are drawn with, in dp: what stands at them is cut that far inside its middle. */
    private const val LINE = 1.5f

    /**
     * Whether [s]'s cells (its room beside its solid part too) stay off [plan]'s walls as drawn where they come in: inside
     * their line ([LINE] inside its middle), or, for a seat whose cells come nearer than that to the walls where they run
     * straight, as far inside as there.
     */
    private fun offWalls(plan: SeatPlan, s: Seat): Boolean {
        val reach = listOf(s.x to s.y, s.right to s.y, s.x to s.bottom, s.right to s.bottom).maxOf { (x, y) ->
            val inset = plan.inset(plan.nose + y * CELL)
            maxOf(inset - x * CELL, x * CELL - (plan.fw - inset))
        }
        return reach <= maxOf(-LINE, maxOf(-s.x * CELL, s.right * CELL - plan.fw)) + TOUCH
    }

    /**
     * The first cell from [from] on from which [seats] (laid out from a cell) stay off the walls coming in at the nose of
     * [d] ([deck], of a [type]) as drawn ([offWalls]: not only uncut, [clear], but off the walls' line), however long the
     * deck gets; [from] when they do there.
     */
    private fun pastNose(d: Deck, deck: Int, type: String, from: Int, seats: (Int) -> List<Seat>): Int {
        // The nose alone (the walls straight at the back), as far back as it reaches on the longest deck.
        val plan = walls(d.copy(length = SeatMap.MAX_LENGTH, seats = seats(from), tail = SeatMap.Taper(0, 1f)), deck, type)
        val end = plan.noseEnd ?: return from
        fun cut(top: Int) = seats(top).any { !offWalls(plan, it) }
        if (!cut(from)) return from
        var lo = from
        var hi = maxOf(from, kotlin.math.ceil((end - plan.nose) / CELL).toInt())
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (cut(mid)) lo = mid + 1 else hi = mid
        }
        return lo
    }

    /** [picked] seats of [d] ([deck] of a [type], for its walls) moved [dx] cells across and [dy] back. */
    fun moved(d: Deck, picked: Set<String>, dx: Int, dy: Int, deck: Int = SeatMap.MAIN, type: String = ""): Deck? {
        val seats = d.seats.filter { it.label in picked }.map { it.copy(x = it.x + dx, y = it.y + dy) }
        return if (seats.isEmpty() || !fits(d, picked, seats)) null else replaced(d, picked, seats).takeIf { clear(d, it, deck, type) }
    }

    /** [picked] seats of [d] ([deck] of a [type], for its walls) made [w] cells wide and [h] long (either null: as they are), from where they start. */
    fun resized(d: Deck, picked: Set<String>, w: Int?, h: Int?, deck: Int = SeatMap.MAIN, type: String = ""): Deck? {
        val seats = d.seats.filter { it.label in picked }.map { it.copy(w = w ?: it.w, h = h ?: it.h) }
        if (seats.any { it.w !in 1..SeatMap.MAX_SEAT || it.h !in 1..SeatMap.MAX_SEAT }) return null
        return if (seats.isEmpty() || !fits(d, picked, seats)) null else replaced(d, picked, seats).takeIf { clear(d, it, deck, type) }
    }

    /** [picked] seats of [d] changed by [change] where they stand (their cabin, angle, facing, marks), unchecked. */
    fun changed(d: Deck, picked: Set<String>, change: (Seat) -> Seat): Deck =
        d.copy(seats = d.seats.map { if (it.label in picked) change(it).copy(row = it.row, letter = it.letter, x = it.x, y = it.y, w = it.w, h = it.h) else it })

    /**
     * [picked] seats of [d] ([deck] of a [type], for its walls) turned or facing the other way by [change] where they
     * stand ([changed]); null when their solid parts would then stand over another seat's or a box, or the walls would
     * cut them ([clear]): saving would drop a seat standing over another.
     */
    fun turned(d: Deck, picked: Set<String>, deck: Int = SeatMap.MAIN, type: String = "", change: (Seat) -> Seat): Deck? {
        val next = changed(d, picked, change)
        val seats = next.seats.filter { it.label in picked }
        return next.takeIf { seats.isNotEmpty() && fits(d, picked, seats) && clear(d, it, deck, type) }
    }

    /** [picked] seats of [map]'s [deck] in rows [by] further on (back with less than 0); null when a number would be taken or out of bounds. */
    fun renumbered(map: SeatMap, deck: Int, picked: Set<String>, by: Int): SeatMap? {
        val d = map.deck(deck) ?: return null
        val seats = d.seats.filter { it.label in picked }.map { it.copy(row = it.row + by) }
        val others = map.seats.filter { it.label !in picked }.map { it.label }.toSet()
        if (seats.any { it.row !in 1..SeatMap.MAX_ROW || it.label in others }) return null
        return map.withDeck(deck, replaced(d, picked, seats))
    }

    /** Seat [label] of [map]'s [deck] given [letter]; null when the map has that seat already. */
    fun relettered(map: SeatMap, deck: Int, label: String, letter: Char): SeatMap? {
        val d = map.deck(deck) ?: return null
        val s = d.seats.firstOrNull { it.label == label } ?: return null
        val next = s.copy(letter = letter.uppercaseChar())
        if (next.letter !in 'A'..'Z' || (next.label != label && map.hasSeat(next.row, next.letter))) return null
        return map.withDeck(deck, replaced(d, setOf(label), listOf(next)))
    }

    /**
     * [picked] seats of [map]'s [deck] copied right behind them (as far back as they reach), numbered as many rows on as
     * they have (the deck made longer when they need it, but not past its type's cabin ([longest]); its walls those of a
     * [type], blank: the map's); the copies' seats, or null when they don't fit, the walls would cut them or a number is
     * taken.
     */
    fun copiedBehind(map: SeatMap, deck: Int, picked: Set<String>, type: String = ""): Pair<SeatMap, Set<String>>? {
        val d = map.deck(deck) ?: return null
        val seats = d.seats.filter { it.label in picked }
        if (seats.isEmpty()) return null
        val rows = seats.map { it.row }.distinct().sorted()
        val dy = seats.maxOf { it.y + it.h } - seats.minOf { it.y }
        val copies = seats.map { s -> s.copy(row = rows.last() + 1 + rows.indexOf(s.row), y = s.y + dy) }
        val taken = map.seats.map { it.label }.toSet()
        if (copies.any { it.row > SeatMap.MAX_ROW || it.label in taken }) return null
        val walled = type.ifBlank { map.typeCode }
        val longer = d.copy(length = maxOf(d.length, copies.maxOf { it.y + it.h }).coerceAtMost(longest(d, deck, walled)))
        if (!fits(longer, emptySet(), copies)) return null
        val next = roomFor(d, replaced(longer, emptySet(), copies), deck, walled) ?: return null
        return map.withDeck(deck, next) to copies.map { it.label }.toSet()
    }

    /** [d] without [picked] seats. */
    fun removed(d: Deck, picked: Set<String>): Deck = d.copy(seats = d.seats.filter { it.label !in picked })

    /** Seats of [d] whose cells lie within the box from seat [a]'s cells to seat [b]'s. */
    fun between(d: Deck, a: Seat, b: Seat): Set<String> {
        val x0 = minOf(a.x, b.x)
        val y0 = minOf(a.y, b.y)
        val x1 = maxOf(a.x + a.w, b.x + b.w)
        val y1 = maxOf(a.y + a.h, b.y + b.h)
        return d.seats.filter { it.x >= x0 && it.y >= y0 && it.x + it.w <= x1 && it.y + it.h <= y1 }.map { it.label }.toSet()
    }

    /** The box from cell [a] to cell [b] (either way round). */
    fun box(a: Pair<Int, Int>, b: Pair<Int, Int>): Cells =
        Cells(minOf(a.first, b.first), minOf(a.second, b.second), kotlin.math.abs(a.first - b.first) + 1, kotlin.math.abs(a.second - b.second) + 1)

    /** Rows to add: [count] of [cabin] from row [first] ([skip13]: no row 13), seats [letters] ("ABC DEF") [w] × [h] cells, aisles [aisle] cells. */
    data class Rows(val cabin: Char, val letters: String, val first: Int, val count: Int, val w: Int, val h: Int, val aisle: Int, val skip13: Boolean = true)

    /**
     * [r]'s rows on [map]'s [deck], from cell [y] back (null: behind all there is, from where the walls coming in at the
     * nose keep off all their cells, [pastNose]), each row centred across the deck (the deck made longer, but not past
     * its type's cabin ([longest]), and wider, when they need it; its walls those of a [type], blank: the map's); the map
     * and the new seats, or null when a number is taken, they would stand over something or past the deck's back, or the
     * walls would cut them.
     */
    fun addRows(map: SeatMap, deck: Int, r: Rows, y: Int?, type: String = ""): Pair<SeatMap, Set<String>>? {
        val d = map.deck(deck) ?: Deck()
        val walled = type.ifBlank { map.typeCode }
        val letters = SeatMap.parseLetters(r.letters) ?: return null
        val blocks = letters.split(' ')
        val across = blocks.sumOf { it.length } * r.w + (blocks.size - 1) * r.aisle
        val width = maxOf(d.width, across + 2 * SeatMap.SIDE).coerceAtMost(SeatMap.MAX_WIDTH)
        // Wider by both sides alike, what there is staying in the middle.
        val wide = if (width > d.width) shifted(d.copy(width = width), (width - d.width) / 2, 0) else d
        val numbers = generateSequence(r.first) { it + 1 }.filter { !(r.skip13 && it == 13) }.take(r.count).toList()
        if (numbers.any { it !in 1..SeatMap.MAX_ROW }) return null
        val x0 = (wide.width - across) / 2
        fun rowsFrom(top: Int) = numbers.mapIndexed { i, row ->
            var x = x0
            blocks.flatMapIndexed { b, block ->
                if (b > 0) x += r.aisle
                block.map { l -> Seat(row, l, r.cabin, x, top + i * r.h, r.w, r.h).also { x += r.w } }
            }
        }.flatten()
        val top = y ?: pastNose(wide, deck, walled, (wide.seats.map { it.y + it.h } + wide.facilities.flatMap { f -> f.boxes.map { it.y + it.h } }).maxOrNull() ?: 0, ::rowsFrom)
        val seats = rowsFrom(top)
        val taken = map.seats.map { it.label }.toSet()
        if (seats.any { it.label in taken }) return null
        val long = wide.copy(length = maxOf(wide.length, top + r.count * r.h).coerceAtMost(longest(wide, deck, walled)))
        if (!fits(long, emptySet(), seats)) return null
        val next = roomFor(d, replaced(long, emptySet(), seats), deck, walled) ?: return null
        return map.withDeck(deck, next) to seats.map { it.label }.toSet()
    }

    /** [d] with a new facility of [kind] over [c] (a line for a thin kind), or null when something stands there. */
    fun withFacility(d: Deck, kind: SeatMap.Kind, c: Cells): Deck? {
        if (!kind.thin && (c.line || !d.inside(c) || d.taken(c))) return null
        return d.copy(facilities = d.facilities + SeatMap.Facility(kind, listOf(c)))
    }

    /** [d] with facility [index] standing over [c] too, when that joins it and nothing else stands there; else null. */
    fun withBox(d: Deck, index: Int, c: Cells): Deck? {
        val f = d.facilities.getOrNull(index) ?: return null
        if (f.kind.thin != c.line || (!c.line && (!d.inside(c) || d.taken(c))) || f.boxes.none { it.joins(c) }) return null
        return d.copy(facilities = d.facilities.mapIndexed { i, o -> if (i == index) o.copy(boxes = o.boxes + c) else o })
    }

    /** Facility [index] of [d] moved [dx] cells across and [dy] back; null when it would stand over something or past the walls. */
    fun facilityMoved(d: Deck, index: Int, dx: Int, dy: Int): Deck? {
        val f = d.facilities.getOrNull(index) ?: return null
        val boxes = f.boxes.map { it.copy(x = it.x + dx, y = it.y + dy) }
        val ok = boxes.all { b -> b.x >= 0 && b.y >= 0 && b.right <= d.width && b.bottom <= d.length && (b.line || !d.taken(b, facility = index)) }
        return if (!ok) null else d.copy(facilities = d.facilities.mapIndexed { i, o -> if (i == index) o.copy(boxes = boxes) else o })
    }

    /** Facility [index] of [d], one box, made [w] × [h] from its front left corner; null when it would stand over something or past the walls. */
    fun facilityResized(d: Deck, index: Int, w: Int, h: Int): Deck? {
        val f = d.facilities.getOrNull(index) ?: return null
        val b = f.boxes.singleOrNull()?.copy(w = w, h = h) ?: return null
        if (w < 0 || h < 0 || (!f.kind.thin && (w < 1 || h < 1)) || (f.kind.thin && !b.line)) return null
        if (!d.inside(b) || (!b.line && d.taken(b, facility = index))) return null
        return d.copy(facilities = d.facilities.mapIndexed { i, o -> if (i == index) o.copy(boxes = listOf(b)) else o })
    }

    /** Everything on [d] moved [dx] cells across and [dy] back (the deck's size as it is). */
    fun shifted(d: Deck, dx: Int, dy: Int): Deck = d.copy(
        seats = d.seats.map { it.copy(x = it.x + dx, y = it.y + dy) },
        facilities = d.facilities.map { f -> f.copy(boxes = f.boxes.map { it.copy(x = it.x + dx, y = it.y + dy) }) },
        doors = d.doors.map { it.copy(y = it.y + dy) },
        wing = d.wing?.let { (it.first + dy)..(it.last + dy) },
        tail = d.tail?.let { it.copy(from = it.from + dy) },
        nose = d.nose?.let { it.copy(to = it.to + dy) },
    )

    /** Whether nothing stands on [d] (no seat, no box): its room is then measured to its middle ([margins]). */
    fun bare(d: Deck): Boolean = d.seats.isEmpty() && d.facilities.all { it.boxes.isEmpty() }

    /** The room between [d]'s walls and what is on it: at the left, right, front and back, in cells; on a [bare] deck, to its middle. */
    fun margins(d: Deck): List<Int> {
        val all = d.seats.map { it.cells } + d.facilities.flatMap { it.boxes }
        if (all.isEmpty()) return listOf(d.width / 2, d.width - d.width / 2, d.length / 2, d.length - d.length / 2)
        return listOf(all.minOf { it.x }, d.width - all.maxOf { it.x + it.w }, all.minOf { it.y }, d.length - all.maxOf { it.y + it.h })
    }

    /**
     * [d] with [side]'s room (0 left, 1 right, 2 front, 3 back) [by] cells more (less with less than 0), whatever size
     * that makes it; at the front and left, what is there moves with the wall, and what then reaches past the front or
     * back stops there ([clamped]). On a [bare] deck, whose room is measured to its middle, the opposite side's room
     * changes as much: the side changed has the room asked for, and the deck stays centered.
     */
    fun grownAt(d: Deck, side: Int, by: Int): Deck {
        val both = if (bare(d)) by else 0
        return clamped(
            when (side) {
                0 -> shifted(d.copy(width = d.width + by + both), by, 0)
                1 -> shifted(d.copy(width = d.width + by + both), both, 0)
                2 -> shifted(d.copy(length = d.length + by + both), 0, by)
                else -> shifted(d.copy(length = d.length + by + both), 0, both)
            },
        )
    }

    /**
     * [d]'s exit doors, wing, nose and tail kept on it after its front or back moved: a door or the wing reaching past
     * the front or back stops there (gone when none of it is left); walls reaching the full width ahead of the front, or
     * narrowing into the tail from behind the back, are straight walls; a nose reaching the full width behind the back
     * does so at its last cell, a narrowing starting ahead of the front at its first. Left as they were, saving would
     * move or drop them ([SeatMap.normalized]), and with a nose or tail of the map's own dropped (one set to straight
     * walls too), its type's would come back.
     */
    private fun clamped(d: Deck): Deck = d.copy(
        doors = d.doors.mapNotNull { o -> maxOf(o.y, 0).let { y -> SeatMap.Door(o.right, y, minOf(o.y + o.h, d.length) - y) }.takeIf { it.h > 0 } },
        wing = d.wing?.let { maxOf(it.first, 0)..minOf(it.last, d.length - 1) }?.takeIf { !it.isEmpty() },
        nose = d.nose?.let { if (it.to < 1) SeatMap.Nose(1, 1f) else it.copy(to = minOf(it.to, d.length - 1)) },
        tail = d.tail?.let { if (it.from >= d.length) SeatMap.Taper(d.length - 1, 1f) else it.copy(from = maxOf(it.from, 0)) },
    )

    /**
     * [d] with [side]'s room (0 left, 1 right, 2 front, 3 back) [by] cells more (less with less than 0) ([grownAt]); null
     * when that would cut into what is on it, make the deck smaller or larger than a deck can be, bring the walls where
     * they come in (as [deck]'s of a [type]) into a seat, or make the deck longer than its type's cabin ([longest]).
     */
    fun withMargin(d: Deck, side: Int, by: Int, deck: Int = SeatMap.MAIN, type: String = ""): Deck? {
        if (margins(d)[side] + by < 0) return null
        val next = grownAt(d, side, by)
        return next.takeIf { it.width in SeatMap.MIN_SIZE..SeatMap.MAX_WIDTH && it.length in SeatMap.MIN_SIZE..longest(d, deck, type) && clear(d, it, deck, type) }
    }
}
