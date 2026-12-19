package pl.u8cat.arctern.data

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow
import java.util.Locale

/**
 * A seat map (DB v5), as the user drew it: [sections] of rows, front to back on their deck, each one cabin
 * with the same seats across ([Section.letters]: the blocks between aisles, "ABC DEF"); what stands at the front of a
 * deck, before a row or at its back ([places]: lines across the cabin of lavatories, galleys and more, with exit doors);
 * seats marked ([marks], by seat, "12F", exit doors beside seats among them); seat places something else stands in
 * ([taken]: stairs where rows' middle seats would be); the rows the wing spans on each deck ([wing], [upperWing]); what
 * it is called ([airline] and [name]: "Emirates Airline" "A388A", together its [label]); and the aircraft type it is of
 * ([typeCode]). Row numbers are the map's own across both decks and may skip one (no row 13): a section ends before the
 * gap. A map stands on its own: any number of the user's aircraft use it ([Aircraft.seatMapId]), none too.
 */
data class SeatMap(
    val id: Long = 0,
    val sections: List<Section> = emptyList(),
    val places: List<Place> = emptyList(),
    val marks: Map<String, Set<Mark>> = emptyMap(),
    val wing: IntRange? = null,
    val upperWing: IntRange? = null,
    /** Seat places (by seat, "41D") a monument stands in instead of a seat: no seat there, the kind drawn. */
    val taken: Map<String, Kind> = emptyMap(),
    /** The airline whose cabin it is, as the user named it. */
    val airline: String = "",
    /** The user's name for it among the airline's maps, "A388A". */
    val name: String = "",
    /** The aircraft type it is of, an ICAO type code ("A388"); empty when not known (maps from before types). */
    val typeCode: String = "",
) {
    /** "Emirates Airline A388A": its airline and name; empty when it has neither (maps from before names). */
    val label: String get() = listOf(airline.trim(), name.trim()).filter { it.isNotEmpty() }.joinToString(" ")

    /**
     * Rows [first] to [last] of one [cabin] (F, C, W or Y) on [deck], with [letters] across, blocks split by spaces;
     * the blocks in [halfBack] (by index) sit half a row back, as the middle pair of staggered first class suites.
     */
    data class Section(
        val cabin: Char,
        val first: Int,
        val last: Int,
        val letters: String,
        val deck: Int = MAIN,
        val halfBack: Set<Int> = emptySet(),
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

    /** What can stand across a line of a [Place]; all but the bassinet are [monument]s, fixed to the floor. */
    enum class Kind(val key: String, val label: String, val noun: String) {
        LAVATORY("lavatory", "Lavatory", "a lavatory"),
        ACCESSIBLE("accessibleLavatory", "Accessible lavatory", "a lavatory"),
        SHOWER("shower", "Shower", "a shower"),
        GALLEY("galley", "Galley", "a galley"),
        CLOSET("closet", "Closet", "a closet"),
        BAR("bar", "Bar", "a bar"),
        STAIRS("stairs", "Stairs", "the stairs"),
        TABLE("table", "Table", "a table"),
        BASSINET("bassinet", "Bassinet", "a bassinet");

        val monument: Boolean get() = this != BASSINET

        /** Whether it stands in a line of a place; a [TABLE] stands only in a seat's place, beside its seat. */
        val inLines: Boolean get() = this != TABLE

        companion object {
            fun of(key: String) = entries.firstOrNull { it.key == key }
        }
    }

    /** A [kind] across units [from] to [to] of a line ([Section.units] of the rows it stands before). */
    data class Item(val kind: Kind, val from: Int, val to: Int) {
        fun covers(unit: Int) = unit in from..to
    }

    /** One line across the cabin: what stands in it ([items], apart and left to right) and exit doors in either wall. */
    data class Line(val items: List<Item> = emptyList(), val doorLeft: Boolean = false, val doorRight: Boolean = false) {
        val doors: Boolean get() = doorLeft || doorRight
        fun at(unit: Int): Item? = items.firstOrNull { it.covers(unit) }
    }

    /** What stands [before] a row of [deck] ([FRONT], a row number, or [BACK]): its [lines], front to back. */
    data class Place(val deck: Int, val before: Int, val lines: List<Line>)

    /** What a seat is marked; [EXIT], an exit door in the wall beside it, only on a seat at either wall ([atWall]). */
    enum class Mark(val key: String, val label: String) {
        MISSING("missing", "No seat here"), NO_WINDOW("noWindow", "No window"), NO_RECLINE("noRecline", "Doesn't recline"),
        BLOCKED("blocked", "Blocked"), EXIT("exit", "Exit beside it");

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
     * What [row][letter] faces: the nearest monument in front of it in the place ahead, past bassinets; none when the
     * floor in front of it is open in a line between; else what stands in its seat's place in the row ahead ([taken]),
     * in the same run of rows.
     */
    fun facing(row: Int, letter: Char): Kind? {
        val s = section(row) ?: return null
        val unit = s.units.indexOf(letter).takeIf { it >= 0 } ?: return null
        for (line in placeAhead(row)?.lines.orEmpty().asReversed()) {
            val item = line.at(unit) ?: return null
            if (item.kind.monument) return item.kind
        }
        // A table in the place ahead is a seat's side table, not something to sit behind.
        return if (row > s.first) taken[seat(row - 1, letter)]?.takeIf { it != Kind.TABLE } else null
    }

    /** Whether a bassinet hangs in front of [row][letter], in the place ahead. */
    fun bassinet(row: Int, letter: Char): Boolean {
        val unit = section(row)?.units?.indexOf(letter)?.takeIf { it >= 0 } ?: return false
        return placeAhead(row)?.lines?.any { it.at(unit)?.kind == Kind.BASSINET } == true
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
        facing(row, letter)?.let { "behind ${it.noun}" } ?: "extra legroom, behind an exit".takeIf { exitBefore(row) },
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

    /** With the place [before] a row of [deck] having [lines]; none takes it away. */
    fun withPlace(deck: Int, before: Int, lines: List<Line>): SeatMap {
        val others = places.filterNot { it.deck == deck && it.before == before }
        return copy(places = if (lines.isEmpty()) others else others + Place(deck, before, lines))
    }

    /** With [seat] marked [mark] ([on]) or not. */
    fun withMark(seat: String, mark: Mark, on: Boolean): SeatMap {
        val now = marksOf(seat).let { if (on) it + mark else it - mark }
        val next = copy(marks = if (now.isEmpty()) marks - seat else marks + (seat to now))
        return if (on && mark == Mark.MISSING) next.copy(taken = taken - seat) else next
    }

    /** With [kind] standing in [seat]'s place (no seat there, so not missing either), or a seat there again (null). */
    fun withTaken(seat: String, kind: Kind?): SeatMap {
        if (kind == null) return copy(taken = taken - seat)
        val left = marksOf(seat) - Mark.MISSING
        return copy(taken = taken + (seat to kind), marks = if (left.isEmpty()) marks - seat else marks + (seat to left))
    }

    /**
     * Sections by deck, in row order; places only at the front or back of a deck with rows, or before a row there is
     * (one before a deck's first row is at its front, unless the front has one; one before a row takes the row's deck),
     * each with at least one line, its items within the units across and apart; marks only of seats there are, an exit
     * only beside a seat at a wall; each wing within its deck's rows (gone without any).
     */
    fun normalized(): SeatMap {
        // Blocks half a row back only among those there are; a name without spaces around it.
        val sorted = sections.map { s -> s.copy(halfBack = s.halfBack.filter { it in s.blocks.indices }.toSet()) }
            .sortedWith(compareBy({ it.deck }, { it.first }))
        val m = copy(sections = sorted)
        val decks = sorted.map { it.deck }.toSet()
        val kept = LinkedHashMap<Pair<Int, Int>, Place>()
        // The front and back first, so that one moved there from before a first row doesn't replace them.
        for (p in places.sortedBy { if (it.before == FRONT || it.before == BACK) 0 else 1 }) {
            val key = when (p.before) {
                FRONT, BACK -> if (p.deck in decks) p.deck to p.before else null
                else -> m.section(p.before)?.let { s -> s.deck to if (p.before == m.sectionsOf(s.deck).first().first) FRONT else p.before }
            } ?: continue
            if (key in kept || p.lines.isEmpty()) continue
            val units = m.unitsFor(key.first, key.second).size
            kept[key] = Place(key.first, key.second, p.lines.take(MAX_LINES).map { it.copy(items = tidy(it.items, units)) })
        }
        fun there(seat: String) = parseSeat(seat)?.let { (r, l) -> sorted.any { r in it && l in it.letters } } == true
        val inPlace = taken.filter { (seat, kind) -> kind.monument && there(seat) }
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
        return m.copy(
            places = kept.values.sortedWith(compareBy({ it.deck }, { it.before })), marks = seats,
            wing = within(wing, MAIN), upperWing = within(upperWing, UPPER), taken = inPlace,
            airline = airline.trim(), name = name.trim(), typeCode = typeCode.trim().uppercase(Locale.ROOT),
        )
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

        /** [items] sorted, each within [units] units across, and those overlapping one before them left out. */
        fun tidy(items: List<Item>, units: Int): List<Item> {
            val out = mutableListOf<Item>()
            for (i in items.sortedBy { it.from }) {
                val item = i.copy(to = minOf(i.to, units - 1))
                if (item.from < 0 || item.from > item.to) continue
                if (out.lastOrNull()?.let { it.to >= item.from } == true) continue
                out += item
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
            "A CD", "AC DF", "AC DEF", "ABC DEF", "A E K", "A EF K", "AC DG HK", "AC DEF HK", "AC DEFG HK", "ABC DEF GHK",
            "ABC DEFG HJK",
        )
    }
}

/** A seat map's row ([SeatMap]): the rows the wing spans on the main deck, and on the upper deck; its airline, name and type. */
@Entity(tableName = "seat_maps")
data class SeatMapRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val wingFirst: Int? = null,
    val wingLast: Int? = null,
    val upperWingFirst: Int? = null,
    val upperWingLast: Int? = null,
    val airline: String = "",
    val name: String = "",
    val typeCode: String = "",
)

/** One [SeatMap.Section] of a map. */
@Entity(
    tableName = "seat_sections", primaryKeys = ["mapId", "firstRow"],
    foreignKeys = [ForeignKey(entity = SeatMapRow::class, parentColumns = ["id"], childColumns = ["mapId"], onDelete = ForeignKey.CASCADE)],
)
data class SeatSectionRow(
    val mapId: Long,
    val firstRow: Int,
    val lastRow: Int,
    val cabin: String,
    val letters: String,
    val deck: Int,
    /** [SeatMap.Section.halfBack] as bits: block i half a row back when bit i is set. */
    val halfBack: Int = 0,
)

/**
 * One [SeatMap.Line] of a map's place before a row of [deck] ([SeatMap.FRONT], [SeatMap.BACK] or a row number), [line]
 * counted from the front, with its doors.
 */
@Entity(
    tableName = "seat_lines", primaryKeys = ["mapId", "deck", "beforeRow", "line"],
    foreignKeys = [ForeignKey(entity = SeatMapRow::class, parentColumns = ["id"], childColumns = ["mapId"], onDelete = ForeignKey.CASCADE)],
)
data class SeatLineRow(val mapId: Long, val deck: Int, val beforeRow: Int, val line: Int, val doorLeft: Boolean, val doorRight: Boolean)

/** One [SeatMap.Item] of a line, by its kind's key, across units [fromUnit] to [toUnit]. */
@Entity(
    tableName = "seat_items", primaryKeys = ["mapId", "deck", "beforeRow", "line", "fromUnit"],
    foreignKeys = [
        ForeignKey(
            entity = SeatLineRow::class, parentColumns = ["mapId", "deck", "beforeRow", "line"],
            childColumns = ["mapId", "deck", "beforeRow", "line"], onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class SeatItemRow(val mapId: Long, val deck: Int, val beforeRow: Int, val line: Int, val fromUnit: Int, val toUnit: Int, val kind: String)

/** One [SeatMap.Mark] of a seat ("12F"), by its key; or the [SeatMap.Kind] key of what stands in its place ([SeatMap.taken]). */
@Entity(
    tableName = "seat_marks", primaryKeys = ["mapId", "seat", "mark"],
    foreignKeys = [ForeignKey(entity = SeatMapRow::class, parentColumns = ["id"], childColumns = ["mapId"], onDelete = ForeignKey.CASCADE)],
)
data class SeatMarkRow(val mapId: Long, val seat: String, val mark: String)

/**
 * A seat map as read: its row and its parts' rows. A mark that is a monument's [SeatMap.Kind.key] is what stands in the
 * seat's place ([SeatMap.taken]); kinds and marks this version doesn't know are left out.
 */
data class SeatMapWithParts(
    @Embedded val map: SeatMapRow,
    @Relation(parentColumn = "id", entityColumn = "mapId") val sections: List<SeatSectionRow>,
    @Relation(parentColumn = "id", entityColumn = "mapId") val lines: List<SeatLineRow>,
    @Relation(parentColumn = "id", entityColumn = "mapId") val items: List<SeatItemRow>,
    @Relation(parentColumn = "id", entityColumn = "mapId") val marks: List<SeatMarkRow>,
) {
    fun toSeatMap(): SeatMap {
        val itemsOf = items.groupBy { Triple(it.deck, it.beforeRow, it.line) }
        val places = lines.groupBy { it.deck to it.beforeRow }.map { (key, rows) ->
            SeatMap.Place(key.first, key.second, rows.sortedBy { it.line }.map { l ->
                val its = itemsOf[Triple(l.deck, l.beforeRow, l.line)].orEmpty().mapNotNull { i ->
                    SeatMap.Kind.of(i.kind)?.let { SeatMap.Item(it, i.fromUnit, i.toUnit) }
                }
                SeatMap.Line(its.sortedBy { it.from }, l.doorLeft, l.doorRight)
            })
        }
        return SeatMap(
            id = map.id,
            sections = sections.sortedWith(compareBy({ it.deck }, { it.firstRow }))
                .map { r ->
                    val back = (0 until 31).filter { r.halfBack and (1 shl it) != 0 }.toSet()
                    SeatMap.Section(r.cabin.firstOrNull() ?: 'Y', r.firstRow, r.lastRow, r.letters, r.deck, back)
                },
            places = places.sortedWith(compareBy({ it.deck }, { it.before })),
            marks = marks.groupBy { it.seat }.mapValues { (_, rows) -> rows.mapNotNull { SeatMap.Mark.of(it.mark) }.toSet() }.filterValues { it.isNotEmpty() },
            taken = marks.mapNotNull { r -> SeatMap.Kind.of(r.mark)?.takeIf { it.monument }?.let { r.seat to it } }.toMap(),
            wing = if (map.wingFirst != null && map.wingLast != null) map.wingFirst..map.wingLast else null,
            upperWing = if (map.upperWingFirst != null && map.upperWingLast != null) map.upperWingFirst..map.upperWingLast else null,
            airline = map.airline,
            name = map.name,
            typeCode = map.typeCode,
        )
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

    @Insert
    suspend fun insertMap(row: SeatMapRow): Long

    /** 1 when the map was there to update, else 0. */
    @Update
    suspend fun updateMap(row: SeatMapRow): Int

    @Insert
    suspend fun insertSections(rows: List<SeatSectionRow>)

    @Insert
    suspend fun insertLines(rows: List<SeatLineRow>)

    @Insert
    suspend fun insertItems(rows: List<SeatItemRow>)

    @Insert
    suspend fun insertMarks(rows: List<SeatMarkRow>)

    @Query("DELETE FROM seat_sections WHERE mapId = :mapId")
    suspend fun deleteSections(mapId: Long)

    /** The map's lines, and with them their items. */
    @Query("DELETE FROM seat_lines WHERE mapId = :mapId")
    suspend fun deleteLines(mapId: Long)

    @Query("DELETE FROM seat_marks WHERE mapId = :mapId")
    suspend fun deleteMarks(mapId: Long)

    /** Has [aircraft] use the map [mapId] (null: none). */
    @Query("UPDATE aircraft SET seatMapId = :mapId WHERE id IN (:aircraft)")
    suspend fun link(aircraft: List<Long>, mapId: Long?)

    /** Sets the seats of every aircraft using the map [mapId] ([Aircraft.seats]). */
    @Query("UPDATE aircraft SET seats = :seats WHERE seatMapId = :mapId")
    suspend fun setSeats(mapId: Long, seats: String)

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
        val row = SeatMapRow(m.id, m.wing?.first, m.wing?.last, m.upperWing?.first, m.upperWing?.last, m.airline, m.name, m.typeCode)
        val id = if (m.id == 0L) insertMap(row) else m.id.also { if (updateMap(row) == 0) insertMap(row) }
        deleteSections(id)
        deleteLines(id)
        deleteMarks(id)
        insertSections(m.sections.map { s -> SeatSectionRow(id, s.first, s.last, s.cabin.toString(), s.letters, s.deck, s.halfBack.sumOf { 1 shl it }) })
        insertLines(m.places.flatMap { p -> p.lines.mapIndexed { i, l -> SeatLineRow(id, p.deck, p.before, i, l.doorLeft, l.doorRight) } })
        insertItems(
            m.places.flatMap { p ->
                p.lines.flatMapIndexed { i, l -> l.items.map { SeatItemRow(id, p.deck, p.before, i, it.from, it.to, it.kind.key) } }
            }
        )
        insertMarks(m.marks.flatMap { (seat, set) -> set.map { SeatMarkRow(id, seat, it.key) } } + m.taken.map { (seat, kind) -> SeatMarkRow(id, seat, kind.key) })
        return id
    }
}
