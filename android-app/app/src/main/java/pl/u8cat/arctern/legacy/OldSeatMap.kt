package pl.u8cat.arctern.legacy

import pl.u8cat.arctern.data.Aircraft
import java.util.Locale

/**
 * A seat map as rows in sections, as 0.1.5 kept it (DB v5, files of version 1; also a v6 database or a file without the grid), kept only to
 * turn such maps into today's ([Regrid]), as the user drew it: [sections] of rows, front to back on their deck, each one cabin
 * with the same seats across ([Section.letters]: the blocks between aisles, "ABC DEF"); what stands at the front of a
 * deck, before a row or at its back ([places]: lines across the cabin, with exit doors); seats marked ([marks], by seat,
 * "12F", exit doors beside seats among them); lavatories, galleys and more ([facilities]), each over its spots: seats'
 * places and squares of the places' lines; the rows the wing spans on each deck ([wing], [upperWing]) and its look
 * ([wingShape]); where each deck's cabin narrows into the tail ([tail], [upperTail]); what it is called
 * ([airline] and [name]: "Emirates Airline" "A388A", together its [label]); and the aircraft type it is of
 * ([typeCode]). Row numbers are the map's own across both decks and may skip one (no row 13): a section ends before the
 * gap. A map stands on its own: any number of the user's aircraft use it ([Aircraft.seatMapId]), none too.
 */
data class OldSeatMap(
    val id: Long = 0,
    val sections: List<Section> = emptyList(),
    val places: List<Place> = emptyList(),
    val marks: Map<String, Set<Mark>> = emptyMap(),
    val wing: IntRange? = null,
    val upperWing: IntRange? = null,
    /** What stands in the cabin, each one item over its spots, in the order they were put there. */
    val facilities: List<Facility> = emptyList(),
    /** The airline whose cabin it is, as the user named it. */
    val airline: String = "",
    /** The user's name for it among the airline's maps, "A388A". */
    val name: String = "",
    /** The aircraft type it is of, an ICAO type code ("A388"); empty when not known (maps from before types). */
    val typeCode: String = "",
    /** How the wing's edges sweep; null for its type's ([SeatMaps.shapeOf]). */
    val wingShape: WingShape? = null,
    /** Where the main deck's cabin narrows into the tail, and how much; null for its type's ([SeatMaps.shapeOf]). */
    val tail: Taper? = null,
    /** The same for the upper deck's; null for none. */
    val upperTail: Taper? = null,
    /** Extra legroom in front of a row (as at exit rows), by row: a share of the row's pitch (0.05 to 2). */
    val legroom: Map<Int, Float> = emptyMap(),
) {
    /** "Emirates Airline A388A": its airline and name; empty when it has neither (maps from before names). */
    val label: String get() = listOf(airline.trim(), name.trim()).filter { it.isNotEmpty() }.joinToString(" ")

    /**
     * Rows [first] to [last] of one [cabin] (F, C, W or Y) on [deck], with [letters] across, blocks split by spaces;
     * the blocks in [halfBack] (by index) sit half a row back, as the middle pair of staggered first class suites; the
     * seats turned [angle] degrees toward their nearest aisle (less: away from it, −60 to 60), as herringbone seats, or,
     * with [pairs], toward the middle of their block, as pairs facing each other.
     */
    data class Section(
        val cabin: Char,
        val first: Int,
        val last: Int,
        val letters: String,
        val deck: Int = MAIN,
        val halfBack: Set<Int> = emptySet(),
        val angle: Int = 0,
        val pairs: Boolean = false,
    ) {
        val blocks: List<String> get() = letters.split(' ').filter { it.isNotEmpty() }
        val across: Int get() = letters.count { it != ' ' }
        val rowCount: Int get() = last - first + 1

        /** Seats per block, "3-3". */
        val layout: String get() = blocks.joinToString("-") { it.length.toString() }

        /** What a line across these rows is made of, left to right: each seat's letter, and null for each aisle. */
        val units: List<Char?> get() = blocks.flatMapIndexed { i, b -> (if (i > 0) listOf(null) else emptyList()) + b.toList() }
        operator fun contains(row: Int) = row in first..last
    }

    /**
     * What a [Facility] is; all but the bassinet and the [thin] ones are [monument]s, fixed to the floor; [OTHER] is a
     * plain box, nothing said.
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
        BASSINET("bassinet", "Bassinet", "a bassinet");

        val monument: Boolean get() = this != BASSINET && this != JUMP_SEAT && !thin

        /** A thin wall or a curtain across a line, between rows: only in lines, drawn as a line across it. */
        val thin: Boolean get() = this == PARTITION || this == CURTAIN

        /** Whether it stands in squares of lines; a [TABLE] stands only in one seat's place, beside its seat. */
        val inLines: Boolean get() = this != TABLE

        /** Whether it stands in seats' places; a [BASSINET] hangs only in lines, before a row, as [thin] ones stand. */
        val inSeats: Boolean get() = this != BASSINET && !thin

        companion object {
            fun of(key: String) = entries.firstOrNull { it.key == key }
        }
    }

    /**
     * What stands in the cabin as the user put it there: a [kind] over its [spots] (seats' places and squares of lines,
     * each joined to another, [joined]), one item however many: two lavatories side by side are two facilities.
     */
    data class Facility(val kind: Kind, val spots: List<Spot>)

    /** Where a [Facility] stands: a seat's place, or a square of a line of a place. */
    sealed interface Spot {
        /** The place of [seat] ("14E"): no seat there. */
        data class Seat(val seat: String) : Spot

        /** Unit [unit] ([Section.units]) of line [line] (from the front, from 0) of the place [before] a row of [deck]. */
        data class Square(val deck: Int, val before: Int, val line: Int, val unit: Int) : Spot
    }

    /** A facility's ([facility], by index) squares in one line: units [from] to [to], of its [kind]. */
    data class Item(val kind: Kind, val from: Int, val to: Int, val facility: Int = -1) {
        fun covers(unit: Int) = unit in from..to
    }

    /** One line across the cabin, with exit doors in either wall; what stands in its squares are [facilities]. */
    data class Line(val doorLeft: Boolean = false, val doorRight: Boolean = false) {
        val doors: Boolean get() = doorLeft || doorRight
    }

    /** What stands [before] a row of [deck] ([FRONT], a row number, or [BACK]): its [lines], front to back. */
    data class Place(val deck: Int, val before: Int, val lines: List<Line>)

    /** What a seat is marked; [EXIT], an exit door in the wall beside it, only on a seat at either wall ([atWall]). */
    enum class Mark(val key: String, val label: String) {
        MISSING("missing", "No seat here"), NO_WINDOW("noWindow", "No window"), NO_RECLINE("noRecline", "Doesn't recline"),
        BLOCKED("blocked", "Blocked"), EXIT("exit", "Exit beside it"), FACES_BACK("facesBack", "Faces backward");

        companion object {
            fun of(key: String) = entries.firstOrNull { it.key == key }
        }
    }

    enum class Position(val label: String) { WINDOW("Window"), AISLE("Aisle"), MIDDLE("Middle"), WINDOW_AISLE("Window and aisle") }

    /** Every row number, deck by deck, front to back. */
    val rows: List<Int> get() = sections.flatMap { it.first..it.last }

    /** The decks with rows: [MAIN], and [UPPER] on a double-decker. */
    val decks: List<Int> get() = sections.map { it.deck }.distinct().sorted()

    fun sectionsOf(deck: Int): List<Section> = sections.filter { it.deck == deck }.sortedBy { it.first } // front to back, as drawn
    fun rowsOf(deck: Int): List<Int> = sectionsOf(deck).flatMap { it.first..it.last }
    fun wingOf(deck: Int): IntRange? = if (deck == MAIN) wing else upperWing
    fun tailOf(deck: Int): Taper? = if (deck == MAIN) tail else upperTail

    /**
     * How the wing looks from above: its leading edge swept back [sweep] degrees, its trailing edge [trailing] degrees (0
     * square to the fuselage, less swept forward), as far as the drawing shows it.
     */
    data class WingShape(val sweep: Float, val trailing: Float) {
        fun normalized() = WingShape(sweep.coerceIn(-10f, 60f), trailing.coerceIn(-30f, 45f))
    }

    /**
     * A deck's cabin narrowing into the tail: [from] the front of a row on, or, with [line], from the front of that line
     * of the place in front of row [from] ([BACK]: of the place behind the deck's last row); to [width] of its full width
     * at the cabin's back (0.3 to 1), along the curve of an airliner's tail ([SeatPlan]).
     */
    data class Taper(val from: Int, val width: Float, val line: Int? = null)

    fun section(row: Int): Section? = sections.firstOrNull { row in it }

    fun marksOf(seat: String): Set<Mark> = marks[seat].orEmpty()

    fun place(deck: Int, before: Int): Place? = places.firstOrNull { it.deck == deck && it.before == before }

    /** The place just before [row]: the front of its deck for the deck's first row. */
    fun placeAhead(row: Int): Place? {
        val s = section(row) ?: return null
        return place(s.deck, if (row == sectionsOf(s.deck).first().first) FRONT else row)
    }

    /** The section a place [before] a row of [deck] stands across: the row's, or the deck's first or last. */
    fun sectionFor(deck: Int, before: Int): Section? = when (before) {
        FRONT -> sectionsOf(deck).firstOrNull()
        BACK -> sectionsOf(deck).lastOrNull()
        else -> section(before)
    }

    /** The units a line of the place [before] a row of [deck] is made of ([Section.units]). */
    fun unitsFor(deck: Int, before: Int): List<Char?> = sectionFor(deck, before)?.units.orEmpty()

    /** Which facility (by index) stands at each spot; one doesn't take a spot an earlier one has. */
    private val standingAt: Map<Spot, Int> by lazy {
        val out = HashMap<Spot, Int>()
        facilities.forEachIndexed { i, f -> f.spots.forEach { out.putIfAbsent(it, i) } }
        out
    }

    /** The facility (by index in [facilities]) standing at [spot], if any. */
    fun facilityAt(spot: Spot): Int? = standingAt[spot]

    /** What stands in seats' places, by seat ("41D"): no seat there, the kind drawn. */
    val taken: Map<String, Kind> by lazy {
        standingAt.entries.mapNotNull { (s, i) -> (s as? Spot.Seat)?.let { it.seat to facilities[i].kind } }.toMap()
    }

    /** What stands at unit [unit] of line [line] of the place [before] a row of [deck], if anything. */
    fun kindAt(deck: Int, before: Int, line: Int, unit: Int): Kind? = standingAt[Spot.Square(deck, before, line, unit)]?.let { facilities[it].kind }

    /** What stands in line [line] of the place [before] a row of [deck]: each facility's run of squares there, left to right. */
    fun itemsOf(deck: Int, before: Int, line: Int): List<Item> {
        val units = unitsFor(deck, before).size
        val out = mutableListOf<Item>()
        var u = 0
        while (u < units) {
            val f = standingAt[Spot.Square(deck, before, line, u)]
            if (f == null) {
                u++
                continue
            }
            var v = u
            while (v + 1 < units && standingAt[Spot.Square(deck, before, line, v + 1)] == f) v++
            out += Item(facilities[f].kind, u, v, f)
            u = v + 1
        }
        return out
    }

    /**
     * The spots next to [spot], which a facility over both joins: seats side by side in a block; a seat and the one with
     * its letter in the deck's row before or after it, when no place stands between them; squares side by side, or one
     * behind the other, in a place; and a square of a place's first line and the seat with its letter in the deck's row
     * just before the place (of its last line, in the row just after it: the deck's first row for its front).
     */
    fun neighbours(spot: Spot): List<Spot> {
        val out = mutableListOf<Spot>()
        when (spot) {
            is Spot.Seat -> {
                val (row, letter) = parseSeat(spot.seat) ?: return out
                val s = section(row)?.takeIf { letter in it.letters } ?: return out
                val deck = s.deck
                s.blocks.firstOrNull { letter in it }?.let { b ->
                    val i = b.indexOf(letter)
                    if (i > 0) out += Spot.Seat(seat(row, b[i - 1]))
                    if (i < b.lastIndex) out += Spot.Seat(seat(row, b[i + 1]))
                }
                val rows = rowsOf(deck)
                val k = rows.indexOf(row)
                val ahead = placeAhead(row)
                if (ahead != null) {
                    if (ahead.lines.isNotEmpty()) out += Spot.Square(deck, ahead.before, ahead.lines.lastIndex, s.units.indexOf(letter))
                } else if (k > 0 && section(rows[k - 1])?.letters?.contains(letter) == true) {
                    out += Spot.Seat(seat(rows[k - 1], letter))
                }
                val next = rows.getOrNull(k + 1)
                val behind = place(deck, next ?: BACK)
                if (behind != null) {
                    val u = unitsFor(deck, behind.before).indexOf(letter)
                    if (u >= 0 && behind.lines.isNotEmpty()) out += Spot.Square(deck, behind.before, 0, u)
                } else if (next != null && section(next)?.letters?.contains(letter) == true) {
                    out += Spot.Seat(seat(next, letter))
                }
            }
            is Spot.Square -> {
                val p = place(spot.deck, spot.before) ?: return out
                val units = unitsFor(spot.deck, spot.before)
                if (spot.unit > 0) out += spot.copy(unit = spot.unit - 1)
                if (spot.unit < units.lastIndex) out += spot.copy(unit = spot.unit + 1)
                if (spot.line > 0) out += spot.copy(line = spot.line - 1)
                if (spot.line < p.lines.lastIndex) out += spot.copy(line = spot.line + 1)
                val letter = units.getOrNull(spot.unit) ?: return out
                val rows = rowsOf(spot.deck)
                fun seatThere(row: Int?) = row?.takeIf { section(it)?.letters?.contains(letter) == true }?.let { out += Spot.Seat(seat(it, letter)) }
                if (spot.line == 0) seatThere(
                    when (spot.before) {
                        FRONT -> null
                        BACK -> rows.lastOrNull()
                        else -> rows.lastOrNull { it < spot.before }
                    }
                )
                if (spot.line == p.lines.lastIndex) seatThere(
                    when (spot.before) {
                        FRONT -> rows.firstOrNull()
                        BACK -> null
                        else -> spot.before
                    }
                )
            }
        }
        return out
    }

    /** [spots] in the parts that join up ([neighbours]), each part's spots in the order given. */
    fun parts(spots: List<Spot>): List<List<Spot>> {
        val left = LinkedHashSet(spots)
        val out = mutableListOf<List<Spot>>()
        while (left.isNotEmpty()) {
            val seen = linkedSetOf(left.first())
            val todo = ArrayDeque(seen)
            while (todo.isNotEmpty()) for (n in neighbours(todo.removeFirst())) if (n in left && seen.add(n)) todo += n
            left -= seen
            out += spots.filter { it in seen }.distinct()
        }
        return out
    }

    /** Whether [spots] join up as one facility's ([neighbours]). */
    fun joined(spots: Collection<Spot>): Boolean = spots.isNotEmpty() && parts(spots.toList()).size == 1

    /** Whether the map has [row][letter] and it isn't marked as missing. */
    fun hasSeat(row: Int, letter: Char): Boolean =
        letter != ' ' && section(row)?.letters?.contains(letter) == true && Mark.MISSING !in marksOf(seat(row, letter)) &&
            seat(row, letter) !in taken

    /** Seats per cabin, those marked missing, blocked (not sold) or taken left out. */
    val counts: Map<Char, Int>
        get() {
            val out = LinkedHashMap<Char, Int>()
            for (s in sections) {
                var n = s.rowCount * s.across
                for (r in s.first..s.last) for (l in s.letters) {
                    val m = marksOf(seat(r, l))
                    if (l != ' ' && (Mark.MISSING in m || Mark.BLOCKED in m || seat(r, l) in taken)) n--
                }
                out[s.cabin] = (out[s.cabin] ?: 0) + n
            }
            return Aircraft.CABINS.filter { (out[it] ?: 0) > 0 }.associateWith { out.getValue(it) }
        }

    val total: Int get() = counts.values.sum()

    /** The seats as an aircraft keeps them ([Aircraft.seats]): "C12 Y150". */
    val seatsText: String get() = counts.entries.joinToString(" ") { "${it.key}${it.value}" }

    /** Whether exit doors are in the place just before [row] (not the first of its deck: that is the front). */
    fun exitBefore(row: Int): Boolean {
        val s = section(row) ?: return false
        return row != sectionsOf(s.deck).first().first && place(s.deck, row)?.lines?.any { it.doors } == true
    }

    /** Whether [letter] is the first or the last of [row]'s letters: its seat's place is by the left or the right wall. */
    fun atWall(row: Int, letter: Char): Boolean {
        val letters = section(row)?.letters?.filter { it != ' ' } ?: return false
        return letters.isNotEmpty() && (letter == letters.first() || letter == letters.last())
    }

    /** Whether an exit door is in a wall beside [row] ([Mark.EXIT] on a seat at either wall): an exit row. */
    fun exitBeside(row: Int): Boolean {
        val letters = section(row)?.letters?.filter { it != ' ' } ?: return false
        return letters.isNotEmpty() && listOf(letters.first(), letters.last()).any { Mark.EXIT in marksOf(seat(row, it)) }
    }

    /** Whether the map has exit doors: in a line of a place, or beside a seat. */
    val hasExits: Boolean get() = places.any { p -> p.lines.any { it.doors } } || marks.values.any { Mark.EXIT in it }

    /**
     * What [row][letter] faces: the nearest monument, partition or curtain in front of it in the place ahead, past bassinets; none when the
     * floor in front of it is open in a line between; else what stands in its seat's place in the row ahead ([taken]),
     * in the same run of rows.
     */
    fun facing(row: Int, letter: Char): Kind? {
        val s = section(row) ?: return null
        val unit = s.units.indexOf(letter).takeIf { it >= 0 } ?: return null
        placeAhead(row)?.let { p ->
            for (line in p.lines.indices.reversed()) {
                val kind = kindAt(p.deck, p.before, line, unit) ?: return null
                if (kind.monument || kind.thin) return kind
            }
        }
        // A table in the place ahead is a seat's side table, not something to sit behind.
        return if (row > s.first) taken[seat(row - 1, letter)]?.takeIf { it != Kind.TABLE } else null
    }

    /** Whether a bassinet hangs in front of [row][letter], in the place ahead. */
    fun bassinet(row: Int, letter: Char): Boolean {
        val unit = section(row)?.units?.indexOf(letter)?.takeIf { it >= 0 } ?: return false
        return placeAhead(row)?.let { p -> p.lines.indices.any { kindAt(p.deck, p.before, it, unit) == Kind.BASSINET } } == true
    }

    /**
     * Window, aisle or middle, by where [letter] sits in its row, among its block's seats there are (in a staggered or
     * part row, a seat whose neighbor is missing is by the window or the aisle); null when the row hasn't it.
     */
    fun position(row: Int, letter: Char): Position? {
        val blocks = section(row)?.blocks ?: return null
        val b = blocks.indexOfFirst { letter in it }.takeIf { it >= 0 } ?: return null
        val block = blocks[b].filter { it == letter || hasSeat(row, it) }
        val i = block.indexOf(letter)
        val window = (b == 0 && i == 0) || (b == blocks.lastIndex && i == block.lastIndex)
        val aisle = (i == 0 && b > 0) || (i == block.lastIndex && b < blocks.lastIndex)
        return when {
            window && aisle -> Position.WINDOW_AISLE
            window -> Position.WINDOW
            aisle -> Position.AISLE
            else -> Position.MIDDLE
        }
    }

    /** Whether the wing is out of [row]'s windows. */
    fun besideWing(row: Int): Boolean = section(row)?.let { wingOf(it.deck)?.contains(row) } == true

    /** What is in front of [row][letter]: "behind a lavatory", or "extra legroom, behind an exit"; and a bassinet. */
    fun aheadText(row: Int, letter: Char): List<String> = listOfNotNull(
        facing(row, letter)?.let { "behind ${it.noun}" } ?: "extra legroom, behind an exit".takeIf { exitBefore(row) }
            ?: "extra legroom".takeIf { (legroom[row] ?: 0f) > 0f },
        "bassinet position".takeIf { bassinet(row, letter) },
    )

    /**
     * What [row][letter] is like, for a list of the user's seats: "Window · business · extra legroom, behind an exit",
     * "Aisle · upper deck"; the cabin only when it isn't economy, the deck only on a double-decker's upper deck. Null
     * when the map hasn't the seat.
     */
    fun describe(row: Int, letter: Char): String? {
        val position = position(row, letter) ?: return null
        val s = section(row) ?: return null
        val marks = marksOf(seat(row, letter))
        val parts = mutableListOf(positionText(position, marks))
        if (s.cabin != 'Y') parts += CABIN_NAMES.getValue(s.cabin).lowercase(Locale.ROOT)
        if (s.deck == UPPER) parts += "upper deck"
        val notes = (listOfNotNull("exit row".takeIf { exitBeside(row) }) + aheadText(row, letter)).toMutableList()
        if (Mark.FACES_BACK in marks) notes += "faces backward"
        if (Mark.NO_RECLINE in marks) notes += "doesn't recline"
        if (Mark.BLOCKED in marks) notes += "blocked"
        if (Mark.MISSING in marks || seat(row, letter) in taken) notes += "not a seat on this map"
        if (notes.isNotEmpty()) parts += notes.joinToString(", ")
        return parts.joinToString(" · ")
    }

    /** "Window", or "Window, no window" for one marked so. */
    fun positionText(position: Position, marks: Set<Mark>): String =
        if (Mark.NO_WINDOW in marks && (position == Position.WINDOW || position == Position.WINDOW_AISLE)) position.label + ", no window"
        else position.label

    /**
     * With the place [before] a row of [deck] having [lines], line i being the one that was line [origin][i] (null for a
     * new one), the facilities' squares going with their lines; those of lines gone go too, and what no longer joins up
     * stands apart ([parts]). No lines take the place away.
     */
    fun withPlace(deck: Int, before: Int, lines: List<Line>, origin: List<Int?> = lines.indices.toList()): OldSeatMap {
        val others = places.filterNot { it.deck == deck && it.before == before }
        val now = origin.withIndex().mapNotNull { (i, o) -> o?.let { it to i } }.toMap()
        val next = copy(places = if (lines.isEmpty()) others else others + Place(deck, before, lines))
        return next.copy(
            facilities = next.split(
                facilities.map { f ->
                    f.copy(spots = f.spots.mapNotNull { s -> if (s is Spot.Square && s.deck == deck && s.before == before) now[s.line]?.let { s.copy(line = it) } else s })
                }
            )
        )
    }

    /** [list] without facilities left with no spots, each in the parts that join up ([parts]); a side table each alone. */
    private fun split(list: List<Facility>): List<Facility> = list.filter { it.spots.isNotEmpty() }.flatMap { f ->
        if (f.kind == Kind.TABLE) f.spots.map { Facility(f.kind, listOf(it)) } else parts(f.spots).map { Facility(f.kind, it) }
    }

    /** With [seat] marked [mark] ([on]) or not; no seat there ([Mark.MISSING]) takes what stands there away. */
    fun withMark(seat: String, mark: Mark, on: Boolean): OldSeatMap {
        val now = marksOf(seat).let { if (on) it + mark else it - mark }
        val next = copy(marks = if (now.isEmpty()) marks - seat else marks + (seat to now))
        return if (on && mark == Mark.MISSING) next.withoutSpot(Spot.Seat(seat)) else next
    }

    /** With [kind] standing in [seat]'s place, as a facility of its own, or a seat there again (null). */
    fun withTaken(seat: String, kind: Kind?): OldSeatMap =
        if (kind == null) withoutSpot(Spot.Seat(seat)) else withFacility(kind, listOf(Spot.Seat(seat)))

    /**
     * With a facility of [kind] over [spots], added last: they leave the facilities they were in (which keep their other
     * spots, apart where those no longer join up), and seats there aren't missing any more.
     */
    fun withFacility(kind: Kind, spots: List<Spot>): OldSeatMap {
        val set = spots.toSet()
        val seats = spots.mapNotNull { (it as? Spot.Seat)?.seat }.toSet()
        val left = marks.mapValues { (seat, m) -> if (seat in seats) m - Mark.MISSING else m }.filterValues { it.isNotEmpty() }
        return copy(facilities = split(facilities.map { f -> f.copy(spots = f.spots.filterNot { it in set }) }) + Facility(kind, spots.distinct()), marks = left)
    }

    /** With nothing at [spot] (a seat there again for a seat's place); what stood there keeps its other spots. */
    fun withoutSpot(spot: Spot): OldSeatMap = if (facilityAt(spot) == null) this else copy(facilities = split(facilities.map { f -> f.copy(spots = f.spots - spot) }))

    /** Without facility [index]: seats in its places again. */
    fun withoutFacility(index: Int): OldSeatMap = copy(facilities = facilities.filterIndexed { i, _ -> i != index })

    /** With facility [index] of [kind], a table only in one seat's place, a bassinet only in squares. */
    fun withKind(index: Int, kind: Kind): OldSeatMap = copy(facilities = facilities.mapIndexed { i, f -> if (i == index) f.copy(kind = kind) else f })

    /**
     * Why a facility of [kind] can't stand over [spots] (for the user); null when it can: they join up ([neighbours]), a
     * table in one seat's place, a bassinet, partition or curtain in squares only.
     */
    fun facilityProblem(kind: Kind, spots: Collection<Spot>): String? = when {
        spots.isEmpty() -> "Pick where it stands."
        kind == Kind.TABLE && (spots.size > 1 || spots.single() !is Spot.Seat) -> "A table stands in one seat's place, beside a seat."
        kind == Kind.BASSINET && spots.any { it is Spot.Seat } -> "A bassinet hangs in front of a row: pick squares of a line."
        kind.thin && spots.any { it is Spot.Seat } -> "A ${kind.label.lowercase(Locale.ROOT)} stands across a line between rows: pick squares of a line."
        !joined(spots) -> "These don't join up: pick spots side by side, or one behind the other."
        else -> null
    }

    /**
     * Sections by deck, in row order; places only at the front or back of a deck with rows, or before a row there is
     * (one before a deck's first row is at its front, unless the front has one; one before a row takes the row's deck),
     * each with at least one line and at most [MAX_LINES]; facilities only over spots there are (squares going with their
     * places), a spot in one only (the first), a table in one seat's place and a bassinet in squares, and each in the
     * parts that join up, its spots in order (seats by row and letter, then squares); marks only of seats there are, none
     * missing where something stands, an exit only beside a seat at a wall; each wing within its deck's rows (gone without
     * any).
     */
    fun normalized(): OldSeatMap {
        // Blocks half a row back only among those there are; a name without spaces around it.
        val sorted = sections.map { s -> s.copy(halfBack = s.halfBack.filter { it in s.blocks.indices }.toSet(), angle = s.angle.coerceIn(-60, 60)) }
            .sortedWith(compareBy({ it.deck }, { it.first }))
        val m = copy(sections = sorted)
        val decks = sorted.map { it.deck }.toSet()
        val kept = LinkedHashMap<Pair<Int, Int>, Place>()
        // Where each place went (its deck and before), for its squares.
        val moved = HashMap<Pair<Int, Int>, Pair<Int, Int>>()
        // The front and back first, so that one moved there from before a first row doesn't replace them.
        for (p in places.sortedBy { if (it.before == FRONT || it.before == BACK) 0 else 1 }) {
            val key = when (p.before) {
                FRONT, BACK -> if (p.deck in decks) p.deck to p.before else null
                else -> m.section(p.before)?.let { s -> s.deck to if (p.before == m.sectionsOf(s.deck).first().first) FRONT else p.before }
            } ?: continue
            if (key in kept || p.lines.isEmpty()) continue
            kept[key] = Place(key.first, key.second, p.lines.take(MAX_LINES))
            moved[p.deck to p.before] = key
        }
        fun there(seat: String) = parseSeat(seat)?.let { (r, l) -> sorted.any { r in it && l in it.letters } } == true
        val placed = m.copy(places = kept.values.sortedWith(compareBy({ it.deck }, { it.before })))
        fun spotThere(s: Spot): Spot? = when (s) {
            is Spot.Seat -> parseSeat(s.seat)?.let { (r, l) -> Spot.Seat(seat(r, l)) }?.takeIf { there(it.seat) }
            is Spot.Square -> moved[s.deck to s.before]?.let { (d, b) ->
                Spot.Square(d, b, s.line, s.unit).takeIf { s.line in kept.getValue(d to b).lines.indices && s.unit in placed.unitsFor(d, b).indices }
            }
        }
        val used = HashSet<Spot>()
        val things = placed.split(
            facilities.map { f ->
                val spots = f.spots.mapNotNull(::spotThere).filter { if (it is Spot.Seat) f.kind.inSeats else f.kind.inLines }.filter { used.add(it) }
                f.copy(spots = spots)
            }
        ).map { f -> f.copy(spots = f.spots.sortedWith(SPOT_ORDER)) }
        val inPlace = things.flatMap { f -> f.spots.mapNotNull { (it as? Spot.Seat)?.seat } }.toSet()
        val seats = marks.mapNotNull { (seat, set) ->
            // A seat's place something stands in is no seat, missing or not; an exit only beside a seat at a wall.
            val walled = if (parseSeat(seat)?.let { (r, l) -> m.atWall(r, l) } == true) set else set - Mark.EXIT
            val left = if (seat in inPlace) walled - Mark.MISSING else walled
            (seat to left).takeIf { left.isNotEmpty() && there(seat) }
        }.toMap()
        fun within(range: IntRange?, deck: Int): IntRange? = range?.let {
            val inside = m.rowsOf(deck).filter { r -> r in it }
            if (inside.isEmpty()) null else inside.min()..inside.max()
        }
        // A taper from a row of its deck (the first there is from it on), or from a line of a place there (one of its
        // lines; without that place, from the row behind it, or the last row for the back's), its width within bounds.
        fun taper(t: Taper?, deck: Int): Taper? {
            t ?: return null
            val width = t.width.coerceIn(0.3f, 1f)
            val rows = m.rowsOf(deck)
            val lines = if (t.line != null && t.from != FRONT) placed.place(deck, t.from)?.lines?.size ?: 0 else 0
            return when {
                t.line != null && lines > 0 -> Taper(t.from, width, t.line.coerceIn(0, lines - 1))
                t.from == BACK -> rows.lastOrNull()?.let { Taper(it, width) }
                else -> rows.firstOrNull { r -> r >= t.from }?.let { Taper(it, width) }
            }
        }
        return placed.copy(
            marks = seats, facilities = things,
            wing = within(wing, MAIN), upperWing = within(upperWing, UPPER),
            wingShape = wingShape?.normalized(), tail = taper(tail, MAIN), upperTail = taper(upperTail, UPPER),
            legroom = legroom.filter { (r, extra) -> m.section(r) != null && extra > 0f }.mapValues { it.value.coerceIn(0.05f, 2f) },
            airline = airline.trim(), name = name.trim(), typeCode = typeCode.trim().uppercase(Locale.ROOT),
        )
    }

    /**
     * What earlier versions kept instead of facilities, as them: each item of a line (a [kind] over units [from] to [to]
     * of line [line] of the place [before] a row of [deck]) one facility over its squares; and the kinds in seats' places
     * ([taken], by seat) joined as those versions drew them: neighbouring seats of a block with one kind as one, the same
     * seats in the rows after them as one while no place stands between, a side table alone.
     */
    data class LegacyItem(val deck: Int, val before: Int, val line: Int, val kind: Kind, val from: Int, val to: Int)

    /** With [items] and [taken] as facilities ([LegacyItem]), after those it has. */
    fun withLegacy(items: List<LegacyItem>, taken: Map<String, Kind>): OldSeatMap {
        val out = mutableListOf<Facility>()
        for (i in items) {
            val to = minOf(i.to, unitsFor(i.deck, i.before).lastIndex)
            if (i.from < 0 || i.from > to || place(i.deck, i.before)?.lines?.indices?.contains(i.line) != true) continue
            out += Facility(i.kind, (i.from..to).map { Spot.Square(i.deck, i.before, i.line, it) })
        }
        for (deck in decks) {
            val first = sectionsOf(deck).first().first
            for (s in sectionsOf(deck)) {
                val units = s.units
                val open = LinkedHashMap<Triple<Kind, Int, Int>, MutableList<Spot>>()
                fun close(keep: Set<Triple<Kind, Int, Int>> = emptySet()) {
                    for (k in open.keys.toList()) if (k !in keep) out += Facility(k.first, open.remove(k)!!)
                }
                for (r in s.first..s.last) {
                    if (r != first && place(deck, r) != null) close()
                    val here = mutableListOf<Triple<Kind, Int, Int>>()
                    var u = 0
                    while (u < units.size) {
                        val kind = units[u]?.let { taken[seat(r, it)] }?.takeIf { it.inSeats }
                        if (kind == null) {
                            u++
                            continue
                        }
                        if (kind == Kind.TABLE) {
                            out += Facility(kind, listOf(Spot.Seat(seat(r, units[u]!!))))
                            u++
                            continue
                        }
                        var v = u
                        while (v + 1 < units.size && units[v + 1]?.let { taken[seat(r, it)] } == kind) v++
                        here += Triple(kind, u, v)
                        u = v + 1
                    }
                    close(here.toSet())
                    for (k in here) open.getOrPut(k) { mutableListOf() } += (k.second..k.third).map { Spot.Seat(seat(r, units[it]!!)) }
                }
                close()
            }
        }
        return copy(facilities = facilities + out.map { f -> f.copy(spots = f.spots.sortedWith(SPOT_ORDER)) })
    }

    /** Why the map can't be kept, for the user; null when it can. */
    fun problem(): String? {
        if (sections.isEmpty()) return "A seat map needs at least one row."
        val sorted = sections.sortedBy { it.first }
        for (s in sorted) {
            if (s.cabin !in Aircraft.CABINS) return "Rows ${s.first}–${s.last} have no cabin."
            if (s.first < 1 || s.last > MAX_ROW || s.first > s.last) return "Rows are numbered from 1 to $MAX_ROW."
            if (parseLetters(s.letters) != s.letters) return "Rows ${s.first}–${s.last}: the seat letters can't be read."
            if (s.deck != MAIN && s.deck != UPPER) return "Rows ${s.first}–${s.last} are on no deck."
        }
        for (i in 1 until sorted.size) {
            val (a, b) = sorted[i - 1] to sorted[i]
            if (b.first <= a.last) {
                val end = minOf(a.last, b.last)
                val rows = if (b.first == end) "Row ${b.first} is" else "Rows ${b.first}–$end are"
                return "$rows in two runs of rows: number one of them differently."
            }
        }
        return null
    }

    companion object {
        /** [Place.before] at the front of a deck, and at its back. */
        const val FRONT = 0
        const val BACK = 999
        const val MAX_ROW = 998

        const val MAIN = 0
        const val UPPER = 1

        /** Most lines in one place. */
        const val MAX_LINES = 8

        val CABIN_NAMES = mapOf('F' to "First", 'C' to "Business", 'W' to "Premium economy", 'Y' to "Economy")
        val DECK_NAMES = mapOf(MAIN to "Main deck", UPPER to "Upper deck")

        fun seat(row: Int, letter: Char) = "$row$letter"

        /** Spots in order: seats by row and letter, then squares by deck, place, line and unit. */
        val SPOT_ORDER: Comparator<Spot> = compareBy<Spot>(
            { if (it is Spot.Seat) 0 else 1 },
            { (it as? Spot.Seat)?.let { s -> parseSeat(s.seat)?.first } ?: (it as Spot.Square).deck },
            { (it as? Spot.Seat)?.seat?.last() ?: ' ' },
            { (it as? Spot.Square)?.before ?: 0 },
            { (it as? Spot.Square)?.line ?: 0 },
            { (it as? Spot.Square)?.unit ?: 0 },
        )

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
            "A CD", "AC DF", "AC DEF", "ABC DEF", "A E K", "A EF K", "AC DG HK", "AC DEF HK", "AC DEFG HK", "ABC DEF GHK",
            "ABC DEFG HJK",
        )
    }
}
