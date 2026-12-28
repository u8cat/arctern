package pl.u8cat.arctern.util

import pl.u8cat.arctern.data.SeatMap
import pl.u8cat.arctern.data.SeatMap.Cells
import pl.u8cat.arctern.data.SeatMap.Deck
import pl.u8cat.arctern.data.SeatMap.Seat

/**
 * The seat map editor's changes, each to many seats at once where it can: a change that would put something outside
 * its deck or over another (a seat's solid part, a box's cells), or give two seats one number and letter, is refused
 * (null).
 */
object SeatEdits {
    /** Whether [seats] (of [d], replacing [picked]) all fit: inside the deck, their solid parts over no other seat's or box. */
    private fun fits(d: Deck, picked: Set<String>, seats: List<Seat>): Boolean =
        seats.all { s -> d.inside(s.cells) && !d.taken(s, picked) } &&
            seats.indices.all { i -> (i + 1 until seats.size).none { j -> seats[i].overlaps(seats[j]) } }

    private fun replaced(d: Deck, picked: Set<String>, seats: List<Seat>): Deck =
        d.copy(seats = (d.seats.filter { it.label !in picked } + seats).sortedWith(compareBy({ it.row }, { it.x }, { it.letter })))

    /** [picked] seats of [d] moved [dx] cells across and [dy] back. */
    fun moved(d: Deck, picked: Set<String>, dx: Int, dy: Int): Deck? {
        val seats = d.seats.filter { it.label in picked }.map { it.copy(x = it.x + dx, y = it.y + dy) }
        return if (seats.isEmpty() || !fits(d, picked, seats)) null else replaced(d, picked, seats)
    }

    /** [picked] seats of [d] made [w] cells wide and [h] long (either null: as they are), from where they start. */
    fun resized(d: Deck, picked: Set<String>, w: Int?, h: Int?): Deck? {
        val seats = d.seats.filter { it.label in picked }.map { it.copy(w = w ?: it.w, h = h ?: it.h) }
        if (seats.any { it.w !in 1..SeatMap.MAX_SEAT || it.h !in 1..SeatMap.MAX_SEAT }) return null
        return if (seats.isEmpty() || !fits(d, picked, seats)) null else replaced(d, picked, seats)
    }

    /** [picked] seats of [d] changed by [change] where they stand (their cabin, angle, facing, marks). */
    fun changed(d: Deck, picked: Set<String>, change: (Seat) -> Seat): Deck =
        d.copy(seats = d.seats.map { if (it.label in picked) change(it).copy(row = it.row, letter = it.letter, x = it.x, y = it.y, w = it.w, h = it.h) else it })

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
     * they have; the copies' seats, or null when they don't fit or a number is taken.
     */
    fun copiedBehind(map: SeatMap, deck: Int, picked: Set<String>): Pair<SeatMap, Set<String>>? {
        val d = map.deck(deck) ?: return null
        val seats = d.seats.filter { it.label in picked }
        if (seats.isEmpty()) return null
        val rows = seats.map { it.row }.distinct().sorted()
        val dy = seats.maxOf { it.y + it.h } - seats.minOf { it.y }
        val copies = seats.map { s -> s.copy(row = rows.last() + 1 + rows.indexOf(s.row), y = s.y + dy) }
        val taken = map.seats.map { it.label }.toSet()
        if (copies.any { it.row > SeatMap.MAX_ROW || it.label in taken }) return null
        val longer = d.copy(length = maxOf(d.length, copies.maxOf { it.y + it.h }).coerceAtMost(SeatMap.MAX_LENGTH))
        if (!fits(longer, emptySet(), copies)) return null
        return map.withDeck(deck, replaced(longer, emptySet(), copies)) to copies.map { it.label }.toSet()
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
     * [r]'s rows on [map]'s [deck], from cell [y] back (null: behind all there is), each row centred across the deck
     * (the deck made longer, and wider, when they need it); the map and the new seats, or null when a number is taken or
     * they would stand over something.
     */
    fun addRows(map: SeatMap, deck: Int, r: Rows, y: Int?): Pair<SeatMap, Set<String>>? {
        val d = map.deck(deck) ?: Deck()
        val letters = SeatMap.parseLetters(r.letters) ?: return null
        val blocks = letters.split(' ')
        val across = blocks.sumOf { it.length } * r.w + (blocks.size - 1) * r.aisle
        val width = maxOf(d.width, across + 2 * SeatMap.SIDE).coerceAtMost(SeatMap.MAX_WIDTH)
        // Wider by both sides alike, what there is staying in the middle.
        val wide = if (width > d.width) shifted(d.copy(width = width), (width - d.width) / 2, 0) else d
        val numbers = generateSequence(r.first) { it + 1 }.filter { !(r.skip13 && it == 13) }.take(r.count).toList()
        if (numbers.any { it !in 1..SeatMap.MAX_ROW }) return null
        val top = y ?: (wide.seats.map { it.y + it.h } + wide.facilities.flatMap { f -> f.boxes.map { it.y + it.h } }).maxOrNull() ?: 0
        val x0 = (wide.width - across) / 2
        val seats = numbers.mapIndexed { i, row ->
            var x = x0
            blocks.flatMapIndexed { b, block ->
                if (b > 0) x += r.aisle
                block.map { l -> Seat(row, l, r.cabin, x, top + i * r.h, r.w, r.h).also { x += r.w } }
            }
        }.flatten()
        val taken = map.seats.map { it.label }.toSet()
        if (seats.any { it.label in taken }) return null
        val long = wide.copy(length = maxOf(wide.length, top + r.count * r.h).coerceAtMost(SeatMap.MAX_LENGTH))
        if (!fits(long, emptySet(), seats)) return null
        return map.withDeck(deck, replaced(long, emptySet(), seats)) to seats.map { it.label }.toSet()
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

    /** The room between [d]'s walls and what is on it: at the left, right, front and back, in cells. */
    fun margins(d: Deck): List<Int> {
        val all = d.seats.map { it.cells } + d.facilities.flatMap { it.boxes }
        if (all.isEmpty()) return listOf(d.width / 2, d.width - d.width / 2, d.length / 2, d.length - d.length / 2)
        return listOf(all.minOf { it.x }, d.width - all.maxOf { it.x + it.w }, all.minOf { it.y }, d.length - all.maxOf { it.y + it.h })
    }

    /** [d] with [side]'s room (0 left, 1 right, 2 front, 3 back) [by] cells more (less with less than 0); null when that would cut into what is on it. */
    fun withMargin(d: Deck, side: Int, by: Int): Deck? {
        if (margins(d)[side] + by < 0) return null
        val next = when (side) {
            0 -> shifted(d.copy(width = d.width + by), by, 0)
            1 -> d.copy(width = d.width + by)
            2 -> shifted(d.copy(length = d.length + by), 0, by)
            else -> d.copy(length = d.length + by)
        }
        return next.takeIf { it.width in SeatMap.MIN_SIZE..SeatMap.MAX_WIDTH && it.length in SeatMap.MIN_SIZE..SeatMap.MAX_LENGTH }
    }
}
