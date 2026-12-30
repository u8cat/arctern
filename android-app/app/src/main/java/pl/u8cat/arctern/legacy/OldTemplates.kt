package pl.u8cat.arctern.legacy

import pl.u8cat.arctern.data.Aircraft
import pl.u8cat.arctern.util.SeatMaps
import java.util.Locale
import kotlin.math.ceil

/** The cabins a new map can start from ([SeatMaps.templates]), laid out as rows and places and then put on the grid ([Regrid]). */
object OldTemplates {
    /** [kind] over each of [blocks] (by index, [s]'s blocks): its units, one item each. */
    fun over(s: OldSeatMap.Section, blocks: List<Int>, kind: OldSeatMap.Kind): List<OldSeatMap.Item> {
        val sizes = s.blocks.map { it.length }
        return blocks.distinct().filter { it in sizes.indices }.map { b ->
            val from = (0 until b).sumOf { sizes[it] + 1 }
            OldSeatMap.Item(kind, from, from + sizes[b] - 1)
        }
    }

    /** Facilities of [items] in line [line] of the place [before] a row of [deck], each over its squares. */
    fun lineFacilities(deck: Int, before: Int, line: Int, items: List<OldSeatMap.Item>): List<OldSeatMap.Facility> =
        items.map { i -> OldSeatMap.Facility(i.kind, (i.from..i.to).map { OldSeatMap.Spot.Square(deck, before, line, it) }) }

    /**
     * A usual cabin of [counts] seats per cabin, with [usual]'s seats across, [upperCabins] upstairs when there are others
     * too; of a [typeCode] (blank: none) when known, so that its seats keep off that type's walls as drawn and each deck is
     * as long as the type's cabin ([SeatMaps.cabinLength]) when it fits in it ([Regrid.convert]).
     */
    fun build(counts: Map<Char, Int>, usual: SeatMaps.Usual, upperCabins: Set<Char>, typeCode: String = ""): SeatMaps.Template? {
        val sections = mutableListOf<OldSeatMap.Section>()
        val marks = HashMap<String, Set<OldSeatMap.Mark>>()
        val parts = mutableMapOf<Int, MutableList<String>>()
        val decks = if (counts.keys.any { it in upperCabins } && counts.keys.any { it !in upperCabins }) listOf(OldSeatMap.MAIN, OldSeatMap.UPPER) else listOf(OldSeatMap.MAIN)
        var row = 1
        for (deck in decks) for (cabin in Aircraft.CABINS) {
            val count = counts[cabin] ?: continue
            if (decks.size > 1 && (cabin in upperCabins) != (deck == OldSeatMap.UPPER)) continue
            val letters = usual.letters(cabin)
            val across = letters.count { it != ' ' }
            val rows = ceil(count.toDouble() / across).toInt()
            if (row + rows > OldSeatMap.MAX_ROW) return null
            parts.getOrPut(deck) { mutableListOf() } += "$rows row${if (rows == 1) "" else "s"} of ${OldSeatMap.Section(cabin, 1, 1, letters).layout}"
            var left = rows
            var lastRow = row
            while (left > 0) {
                if (row == 13) row++
                val end = minOf(row + left - 1, if (row < 13) 12 else OldSeatMap.MAX_ROW)
                sections += OldSeatMap.Section(cabin, row, end, letters, deck)
                left -= end - row + 1
                lastRow = end
                row = end + 1
            }
            // A part row at the back of the cabin: its last seats aren't there.
            val spare = rows * across - count
            letters.filter { it != ' ' }.takeLast(spare).forEach { marks[OldSeatMap.seat(lastRow, it)] = setOf(OldSeatMap.Mark.MISSING) }
        }
        if (sections.isEmpty()) return null
        val places = mutableListOf<OldSeatMap.Place>()
        val facilities = mutableListOf<OldSeatMap.Facility>()
        val wings = HashMap<Int, IntRange>()
        for (deck in decks) {
            val on = sections.filter { it.deck == deck }
            val front = on.first()
            val back = on.last()
            val lastBlock = front.blocks.lastIndex
            places += OldSeatMap.Place(deck, OldSeatMap.FRONT, listOf(OldSeatMap.Line(doorLeft = true, doorRight = true)))
            facilities += lineFacilities(deck, OldSeatMap.FRONT, 0, over(front, listOf(0), OldSeatMap.Kind.LAVATORY) + over(front, listOf(lastBlock).filter { it > 0 }, OldSeatMap.Kind.GALLEY))
            places += OldSeatMap.Place(deck, OldSeatMap.BACK, listOf(OldSeatMap.Line(), OldSeatMap.Line(doorLeft = true, doorRight = true)))
            facilities += lineFacilities(deck, OldSeatMap.BACK, 0, over(back, listOf(0, back.blocks.lastIndex), OldSeatMap.Kind.LAVATORY))
            facilities += lineFacilities(deck, OldSeatMap.BACK, 1, listOf(OldSeatMap.Item(OldSeatMap.Kind.GALLEY, 0, back.units.lastIndex)))
            val all = on.flatMap { it.first..it.last }
            wings[deck] = all[all.size / 3]..all[(all.size * 3 / 5).coerceAtMost(all.lastIndex)]
        }
        val map = OldSeatMap(
            sections = sections, places = places, marks = marks, wing = wings[OldSeatMap.MAIN], upperWing = wings[OldSeatMap.UPPER], facilities = facilities,
            typeCode = typeCode,
        ).normalized()
        val names = counts.keys.map { OldSeatMap.CABIN_NAMES.getValue(it).lowercase(Locale.ROOT) }
        val title = when (names.size) {
            1 -> if (counts.keys.single() == 'Y') "All economy" else "All " + names.single()
            else -> (names.dropLast(1).joinToString(", ") + " and " + names.last()).replaceFirstChar { it.uppercase() }
        }
        val laid = if (decks.size == 1) parts.getValue(OldSeatMap.MAIN).joinToString(", then ")
        else decks.joinToString("; ") { OldSeatMap.DECK_NAMES.getValue(it).lowercase(Locale.ROOT) + ": " + parts.getValue(it).joinToString(", then ") }
            .replaceFirstChar { it.uppercase() }
        val note = laid + (if (row > 14) "; no row 13" else "")
        val grid = Regrid.convert(map, decks.mapNotNull { d -> SeatMaps.cabinLength(typeCode, d)?.let { d to it } }.toMap())
        return SeatMaps.Template(title, grid.seatsText, note, grid)
    }
}
