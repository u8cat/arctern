package pl.u8cat.arctern.util

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import pl.u8cat.arctern.data.Aircraft
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.data.SeatMap
import java.util.Locale
import kotlin.math.ceil

/**
 * Seat maps as JSON (in backups, and as a file to share: [fileText], [readFile]), and the cabins a new one can start
 * from ([templates]).
 */
object SeatMaps {
    const val FILE_FORMAT = "arctern-seat-map"
    const val FILE_VERSION = 1

    /** Largest seat map file read. */
    const val MAX_FILE_BYTES = 1L shl 20

    /** Longest airline or name of a map kept. */
    const val MAX_NAME = 60

    /** Longest type code of a map kept. */
    const val MAX_TYPE = 8

    /**
     * A new map's name: its type ([typeCode], else [model]) and the first letter from A that no map of [maps] with the
     * same [airline] has after it ("A388A", "A388B", …); "Seat map A" without either.
     */
    fun defaultName(typeCode: String, model: String, airline: String, maps: List<SeatMap>): String {
        val base = typeCode.trim().ifBlank { model.trim() }.ifBlank { "Seat map " }
        val taken = maps.filter { it.airline.trim().equals(airline.trim(), ignoreCase = true) }.map { it.name.trim().uppercase(Locale.ROOT) }.toSet()
        val letter = ('A'..'Z').firstOrNull { (base + it).uppercase(Locale.ROOT) !in taken } ?: 'A'
        return base + letter
    }

    /**
     * What [map] is called: its [SeatMap.label] when it has a name; else by its airline and type ([SeatMap.typeCode]), else
     * by those of an aircraft using it, [a], as a new map would take them ([defaultAirline], [typeCode]): "Emirates
     * A388", never the registration.
     */
    fun title(map: SeatMap, a: Aircraft?, flights: List<Flight>, ref: ReferenceData?): String =
        map.label.takeIf { map.name.isNotBlank() } ?: (
            listOf(
                map.airline.ifBlank { a?.let { defaultAirline(it, flights) }.orEmpty() },
                map.typeCode.ifBlank { a?.let { typeCode(it, flights, ref) }.orEmpty() },
            ).filter { it.isNotBlank() }.joinToString(" ")
        ).ifBlank { "Seat map" }

    /** [map]'s type: its own ([SeatMap.typeCode]), else that of the first of [users] (aircraft using it) with one ([typeCode]). */
    fun typeOf(map: SeatMap, users: List<Aircraft>, flights: List<Flight>, ref: ReferenceData?): String =
        map.typeCode.ifBlank { users.firstNotNullOfOrNull { a -> typeCode(a, flights, ref).takeIf { it.isNotBlank() } }.orEmpty() }

    /** The map of [maps] (but [except], by id) with [airline] and [name], case and spaces around them aside; null when none has them. */
    fun withName(airline: String, name: String, maps: List<SeatMap>, except: Long? = null): SeatMap? =
        maps.firstOrNull { it.id != except && it.airline.trim().equals(airline.trim(), ignoreCase = true) && it.name.trim().equals(name.trim(), ignoreCase = true) }

    /**
     * A name like [name] that no map of [maps] with the same [airline] has: as it is, else with the first number from 2
     * after it ("A388L 2").
     */
    fun freeName(airline: String, name: String, maps: List<SeatMap>): String {
        val base = name.trim()
        return (sequenceOf(base) + generateSequence(2) { it + 1 }.map { "$base $it" }).first { withName(airline, it, maps) == null }
    }

    /** A new map's airline for [a]: its own, else that of its latest flight with one ([Flight.airlineName]), else its code. */
    fun defaultAirline(a: Aircraft, flights: List<Flight>): String =
        a.airline.trim().ifBlank {
            flights.filter { it.aircraftId == a.id && it.airlineName.isNotBlank() }.maxByOrNull { it.flightDate }?.airlineName?.trim().orEmpty()
        }.ifBlank { a.airlineCode.trim() }

    /**
     * A map as JSON: `airline` and `name` (when named), `typeCode` (when known), `wing` and `upperWing` [first, last] (when drawn), `sections`
     * [{cabin, rows: [first, last], seats: "ABC DEF", deck: "upper" (on the upper deck only), halfBack: [block, …] (only
     * with any)}], `places` [{deck: "upper" (only there), before: "front" | row |
     * "back", lines: [{doors: "left" | "right" | "both" (with any), items: [{kind, across: [from, to]}]}]}], `marks`
     * [{seat, marks: [key, …]}] (a kind's key for what stands in the seat's place, [SeatMap.taken]).
     */
    fun toJson(m: SeatMap): JSONObject = JSONObject().apply {
        if (m.airline.isNotBlank()) put("airline", m.airline)
        if (m.name.isNotBlank()) put("name", m.name)
        if (m.typeCode.isNotBlank()) put("typeCode", m.typeCode)
        m.wing?.let { put("wing", JSONArray().put(it.first).put(it.last)) }
        m.upperWing?.let { put("upperWing", JSONArray().put(it.first).put(it.last)) }
        put("sections", JSONArray().apply {
            m.sections.forEach { s ->
                put(JSONObject().put("cabin", s.cabin.toString()).put("rows", JSONArray().put(s.first).put(s.last)).put("seats", s.letters)
                    .apply {
                        if (s.deck == SeatMap.UPPER) put("deck", UPPER)
                        if (s.halfBack.isNotEmpty()) put("halfBack", JSONArray(s.halfBack.sorted()))
                    })
            }
        })
        put("places", JSONArray().apply {
            m.places.forEach { p ->
                val before: Any = when (p.before) { SeatMap.FRONT -> "front"; SeatMap.BACK -> "back"; else -> p.before }
                put(JSONObject().apply {
                    if (p.deck == SeatMap.UPPER) put("deck", UPPER)
                    put("before", before)
                    put("lines", JSONArray().apply {
                        p.lines.forEach { l ->
                            put(JSONObject().apply {
                                when {
                                    l.doorLeft && l.doorRight -> put("doors", "both")
                                    l.doorLeft -> put("doors", "left")
                                    l.doorRight -> put("doors", "right")
                                }
                                put("items", JSONArray().apply {
                                    l.items.forEach { put(JSONObject().put("kind", it.kind.key).put("across", JSONArray().put(it.from).put(it.to))) }
                                })
                            })
                        }
                    })
                })
            }
        })
        put("marks", JSONArray().apply {
            // A seat's marks, and the kind standing in its place (the marks kept for when the seat is put back).
            val keys = (m.marks.keys + m.taken.keys).associateWith { seat ->
                m.marksOf(seat).sortedBy { it.ordinal }.map { it.key } + listOfNotNull(m.taken[seat]?.key)
            }
            keys.entries.sortedWith(compareBy({ SeatMap.parseSeat(it.key)?.first ?: 0 }, { it.key })).forEach { (seat, list) ->
                put(JSONObject().put("seat", seat).put("marks", JSONArray(list)))
            }
        })
    }

    private const val UPPER = "upper"

    /**
     * A map from [toJson]'s JSON, with [id]; null when it isn't one this version can use (see [SeatMap.problem]). Kinds,
     * marks and places it doesn't know are left out. One without `places` but with `features`, as the first 0.1.5 builds
     * wrote them, has those turned into places ([featurePlaces]).
     */
    fun fromJson(o: JSONObject, id: Long = 0): SeatMap? {
        fun deck(x: JSONObject) = if (x.optString("deck") == UPPER) SeatMap.UPPER else SeatMap.MAIN
        fun range(key: String) = o.optJSONArray(key)?.takeIf { it.length() == 2 }?.let { it.optInt(0)..it.optInt(1) }?.takeIf { !it.isEmpty() }
        val sections = o.optJSONArray("sections") ?: return null
        val list = (0 until sections.length()).map { i ->
            val s = sections.optJSONObject(i) ?: return null
            val rows = s.optJSONArray("rows") ?: return null
            if (rows.length() != 2) return null
            val letters = SeatMap.parseLetters(s.optString("seats")) ?: return null
            val back = s.optJSONArray("halfBack")?.let { a -> (0 until a.length()).map { a.optInt(it, -1) }.filter { it >= 0 }.toSet() }.orEmpty()
            SeatMap.Section(s.optString("cabin").firstOrNull()?.uppercaseChar() ?: return null, rows.optInt(0), rows.optInt(1), letters, deck(s), back)
        }
        val places = o.optJSONArray("places")?.let { a ->
            (0 until a.length()).mapNotNull { i ->
                val p = a.optJSONObject(i) ?: return@mapNotNull null
                val before = before(p.opt("before")) ?: return@mapNotNull null
                val lines = p.optJSONArray("lines") ?: return@mapNotNull null
                SeatMap.Place(deck(p), before, (0 until lines.length()).mapNotNull { j ->
                    val l = lines.optJSONObject(j) ?: return@mapNotNull null
                    val doors = l.optString("doors")
                    val items = l.optJSONArray("items")?.let { its ->
                        (0 until its.length()).mapNotNull { k ->
                            val item = its.optJSONObject(k) ?: return@mapNotNull null
                            val kind = SeatMap.Kind.of(item.optString("kind")) ?: return@mapNotNull null
                            val across = item.optJSONArray("across")?.takeIf { it.length() == 2 } ?: return@mapNotNull null
                            SeatMap.Item(kind, across.optInt(0), across.optInt(1))
                        }
                    }.orEmpty()
                    SeatMap.Line(items, doorLeft = doors == "left" || doors == "both", doorRight = doors == "right" || doors == "both")
                })
            }
        } ?: featurePlaces(o.optJSONArray("features"), list)
        val taken = HashMap<String, SeatMap.Kind>()
        val marks = o.optJSONArray("marks")?.let { a ->
            (0 until a.length()).mapNotNull { i ->
                val m = a.optJSONObject(i) ?: return@mapNotNull null
                val seat = SeatMap.parseSeat(m.optString("seat"))?.let { (r, l) -> SeatMap.seat(r, l) } ?: return@mapNotNull null
                val keys = m.optJSONArray("marks") ?: return@mapNotNull null
                (0 until keys.length()).forEach { k -> SeatMap.Kind.of(keys.optString(k))?.takeIf { it.monument }?.let { taken[seat] = it } }
                seat to (0 until keys.length()).mapNotNull { SeatMap.Mark.of(keys.optString(it)) }.toSet()
            }.toMap()
        }.orEmpty()
        val map = SeatMap(
            id, list, places, marks.filterValues { it.isNotEmpty() }, range("wing"), range("upperWing"), taken,
            airline = o.optString("airline").take(MAX_NAME), name = o.optString("name").take(MAX_NAME),
            typeCode = o.optString("typeCode").take(MAX_TYPE),
        )
        if (map.problem() != null) return null
        return map.normalized()
    }

    /** A place's `before`: "front", a row or "back"; null when it is none of them. */
    private fun before(b: Any?): Int? = when (b) {
        "front" -> SeatMap.FRONT
        "back" -> SeatMap.BACK
        is Number -> b.toInt().takeIf { it in 1..SeatMap.MAX_ROW }
        else -> null
    }

    /**
     * The places of a map the first 0.1.5 builds wrote: [features] [{before, kind: "exit" | "galley" | "lavatory"}], all
     * on the main deck of [sections]. Each place is one line, laid out as those builds drew it: lavatories over the
     * outer blocks of seats and a galley over the blocks between them, or across when there are none (with two blocks,
     * a lavatory over the first and a galley over the second; with one, a line for each), and exit doors in both walls.
     */
    private fun featurePlaces(features: JSONArray?, sections: List<SeatMap.Section>): List<SeatMap.Place> {
        if (features == null) return emptyList()
        val kinds = LinkedHashMap<Int, MutableSet<String>>()
        for (i in 0 until features.length()) {
            val f = features.optJSONObject(i) ?: continue
            kinds.getOrPut(before(f.opt("before")) ?: continue) { mutableSetOf() } += f.optString("kind")
        }
        val shape = SeatMap(sections = sections)
        return kinds.mapNotNull { (before, set) ->
            val s = shape.sectionFor(SeatMap.MAIN, before) ?: return@mapNotNull null
            val last = s.blocks.lastIndex
            val lavatory = "lavatory" in set
            val galley = "galley" in set
            // The galley over the blocks between the outer ones, or across.
            val between = if (last >= 2) span(s, 1, last - 1, SeatMap.Kind.GALLEY) else SeatMap.Item(SeatMap.Kind.GALLEY, 0, s.units.lastIndex)
            val lines = when {
                lavatory && galley && last >= 2 -> listOf(line(s, listOf(0, last), SeatMap.Kind.LAVATORY).let { it.copy(items = it.items + between) })
                lavatory && galley && last == 1 -> listOf(SeatMap.Line(line(s, listOf(0), SeatMap.Kind.LAVATORY).items + line(s, listOf(1), SeatMap.Kind.GALLEY).items))
                else -> listOfNotNull(
                    line(s, listOf(0, last), SeatMap.Kind.LAVATORY).takeIf { lavatory },
                    SeatMap.Line(listOf(between)).takeIf { galley },
                )
            }.ifEmpty { if ("exit" in set) listOf(SeatMap.Line()) else return@mapNotNull null }
            val doors = "exit" in set
            SeatMap.Place(SeatMap.MAIN, before, lines.mapIndexed { i, l -> if (i == 0 && doors) l.copy(doorLeft = true, doorRight = true) else l })
        }
    }

    /** An item of [kind] over [s]'s blocks [first] to [last] (by index), and the aisles between them. */
    private fun span(s: SeatMap.Section, first: Int, last: Int, kind: SeatMap.Kind): SeatMap.Item {
        val sizes = s.blocks.map { it.length }
        fun start(b: Int) = (0 until b).sumOf { sizes[it] + 1 }
        return SeatMap.Item(kind, start(first), start(last) + sizes[last] - 1)
    }

    /**
     * A seat map file for [map]: its airline and type, else those of [a], an aircraft using it (with its model), to say
     * what it is, but not its registration.
     */
    fun fileText(map: SeatMap, a: Aircraft?): String = JSONObject()
        .put("format", FILE_FORMAT)
        .put("version", FILE_VERSION)
        .put("airline", map.airline.ifBlank { a?.airline?.ifBlank { a.airlineCode }.orEmpty() })
        .put("model", a?.model.orEmpty())
        .put("typeCode", map.typeCode.ifBlank { a?.typeCode.orEmpty() })
        .put("seatMap", toJson(map))
        .toString(1) + "\n"

    /**
     * A file name for seat [map]: "Example Air A320A seat map.json", by its [SeatMap.label] when it has a name, else its
     * airline and type, or those of [a], an aircraft using it.
     */
    fun fileName(map: SeatMap, a: Aircraft?): String =
        (
            (
                map.label.takeIf { map.name.isNotBlank() }
                    ?: listOf(map.airline.ifBlank { a?.airline?.ifBlank { a.airlineCode }.orEmpty() }, map.typeCode.ifBlank { a?.typeCode?.ifBlank { a.model }.orEmpty() })
                        .filter { it.isNotBlank() }.joinToString(" ")
            ) + " seat map"
        ).trim().replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), "_") + ".json"

    sealed interface Read {
        /** A map from a file, with what the file says it is of ("Example Air · Airbus A320-214"). */
        class Ok(val map: SeatMap, val from: String) : Read
        class Failed(val message: String) : Read
    }

    /** A seat map file's map (see [fileText]), or why it can't be used. */
    fun readFile(text: String): Read {
        val o = try {
            JSONObject(text)
        } catch (e: JSONException) {
            return Read.Failed("This file isn't a seat map from Arctern.")
        }
        if (o.optString("format") != FILE_FORMAT) return Read.Failed("This file isn't a seat map from Arctern.")
        if (o.optInt("version", 0) > FILE_VERSION) return Read.Failed("This seat map was made by a newer version of Arctern. Update the app to open it.")
        val map = o.optJSONObject("seatMap")?.let { fromJson(it) } ?: return Read.Failed("This seat map is damaged.")
        val from = map.label.ifBlank { listOf(o.optString("airline"), o.optString("model").ifBlank { o.optString("typeCode") }).filter { it.isNotBlank() }.joinToString(" · ") }
        // Named after the file's airline, and of its type, when the map itself has none.
        return Read.Ok(
            map.copy(
                airline = map.airline.ifBlank { o.optString("airline").trim().take(MAX_NAME) },
                typeCode = map.typeCode.ifBlank { o.optString("typeCode").trim().uppercase(Locale.ROOT).take(MAX_TYPE) },
            ),
            from,
        )
    }

    /** The usual letters of an aircraft type's cabins, and about how many rows of economy it has with no other. */
    class Usual(val first: String, val business: String, val premium: String, val economy: String, val rows: Int) {
        fun letters(cabin: Char) = when (cabin) {
            'F' -> first
            'C' -> business
            'W' -> premium
            else -> economy
        }
    }

    private val NARROW = Usual("AC DF", "AC DF", "ABC DEF", "ABC DEF", 30)
    private val NARROW_5 = Usual("AC DF", "AC DF", "AC DEF", "AC DEF", 25)
    private val REGIONAL = Usual("A CD", "A CD", "AC DF", "AC DF", 20)
    private val REGIONAL_3 = Usual("A CD", "A CD", "A CD", "A CD", 17)
    private val WIDE_7 = Usual("A EF K", "A EF K", "AC DEF HK", "AC DEF HK", 35)
    private val WIDE_8 = Usual("A EF K", "A EF K", "AC DEF HK", "AC DEFG HK", 40)
    private val WIDE_9 = Usual("A EF K", "A EF K", "AC DEFG HK", "ABC DEF GHK", 40)
    private val WIDE_10 = Usual("A EF K", "A EF K", "AC DEFG HK", "ABC DEFG HJK", 45)

    /** By ICAO type code prefix, longest first; anything else as an A320. */
    private val USUAL = listOf(
        "E135" to REGIONAL_3, "E145" to REGIONAL_3, "E35L" to REGIONAL_3,
        "BCS" to NARROW_5, "B712" to NARROW_5, "MD8" to NARROW_5, "DC9" to NARROW_5, "SU95" to NARROW_5, "AJ27" to NARROW_5,
        "E17" to REGIONAL, "E19" to REGIONAL, "E75" to REGIONAL, "E29" to REGIONAL, "CRJ" to REGIONAL, "AT4" to REGIONAL,
        "AT7" to REGIONAL, "DH8" to REGIONAL, "SF34" to REGIONAL, "MA60" to REGIONAL,
        "B76" to WIDE_7,
        "A30" to WIDE_8, "A31" to WIDE_8, "A33" to WIDE_8, "A34" to WIDE_8, "MD11" to WIDE_8,
        "A35" to WIDE_9, "B78" to WIDE_9,
        "B77" to WIDE_10, "B74" to WIDE_10, "A38" to WIDE_10,
    )

    /**
     * The type code [a]'s seat map goes by: its own, else that of its latest flight with one ([Flight.aircraftType], or
     * the type [Flight.aircraftName] names), as an ICAO code when [ref] knows it.
     */
    fun typeCode(a: Aircraft, flights: List<Flight>, ref: ReferenceData?): String {
        if (a.typeCode.isNotBlank()) return a.typeCode
        for (f in flights.filter { it.aircraftId == a.id }.sortedByDescending { it.flightDate }) {
            val code = ref?.plane(f.aircraftType)?.icao?.takeIf { it.isNotBlank() }
                ?: ref?.planeByName(f.aircraftName.trim())?.icao?.takeIf { it.isNotBlank() }
                ?: f.aircraftType.trim().uppercase(Locale.ROOT)
            if (code.isNotBlank()) return code
        }
        return ""
    }

    fun usual(typeCode: String): Usual {
        val code = typeCode.trim().uppercase(Locale.ROOT)
        // A310 is a widebody, A318/A319 are not: those two start like the A31 family's narrow members.
        if (code == "A318" || code == "A319") return NARROW
        return USUAL.firstOrNull { code.startsWith(it.first) }?.second ?: NARROW
    }

    /**
     * The usual economy row of [typeCode]'s [deck], which its fuselage is at least as wide as when drawn: an A380's
     * upper deck 2-4-2, a 747's 3-3, none for other upper decks or no type.
     */
    fun usualRow(typeCode: String, deck: Int): String? {
        val code = typeCode.trim().uppercase(Locale.ROOT)
        if (code.isEmpty()) return null
        return when {
            deck == SeatMap.MAIN -> usual(code).economy
            code.startsWith("A38") -> "AC DEFG HK"
            code.startsWith("B74") -> "ABC DEF"
            else -> null
        }
    }

    /** A cabin a new map can start from: what it is ([title], [split]), how it is laid out ([note]), and the [map]. */
    class Template(val title: String, val split: String, val note: String, val map: SeatMap)

    /**
     * The cabins a new map for [a] can start from: one from its seats per cabin when known ([Aircraft.seats]), and one of
     * economy only, each with its type's usual seats across ([usual]); an A380's business is on its upper deck. Rows are
     * numbered from 1 without a row 13, deck after deck, the last row of a cabin keeping only the seats its count leaves;
     * each deck's front has exit doors, a lavatory and a galley, its back two lavatories and then a galley between exit
     * doors; the wing spans the rows from about a third to three fifths of the way back.
     */
    fun templates(a: Aircraft): List<Template> {
        val usual = usual(a.typeCode)
        val upper = if (a.typeCode.trim().uppercase(Locale.ROOT).startsWith("A38")) setOf('C') else emptySet()
        val out = mutableListOf<Template>()
        val counts = Aircraft.seatCounts(a.seats).filterValues { it > 0 }
        if (counts.isNotEmpty()) build(counts, usual, upper)?.let { out += it }
        val economy = counts.values.sum().takeIf { it > 0 } ?: (usual.rows * SeatMap.Section('Y', 1, 1, usual.economy).across)
        build(mapOf('Y' to economy), usual, upper)?.let { t -> if (out.none { it.split == t.split }) out += t }
        return out
    }

    /** An empty start: [rows] rows of economy with [a]'s type's usual seats across, nothing else. */
    fun empty(a: Aircraft, rows: Int = 10): SeatMap = SeatMap(sections = listOf(SeatMap.Section('Y', 1, rows, usual(a.typeCode).economy)))

    /** A line with [kind] over each of [blocks] (by index, [s]'s blocks), and doors in both walls if [doors]. */
    private fun line(s: SeatMap.Section, blocks: List<Int>, kind: SeatMap.Kind, doors: Boolean = false): SeatMap.Line {
        val sizes = s.blocks.map { it.length }
        val items = blocks.distinct().filter { it in sizes.indices }.map { b ->
            val from = (0 until b).sumOf { sizes[it] + 1 }
            SeatMap.Item(kind, from, from + sizes[b] - 1)
        }
        return SeatMap.Line(items, doors, doors)
    }

    private fun build(counts: Map<Char, Int>, usual: Usual, upperCabins: Set<Char>): Template? {
        val sections = mutableListOf<SeatMap.Section>()
        val marks = HashMap<String, Set<SeatMap.Mark>>()
        val parts = mutableMapOf<Int, MutableList<String>>()
        val decks = if (counts.keys.any { it in upperCabins } && counts.keys.any { it !in upperCabins }) listOf(SeatMap.MAIN, SeatMap.UPPER) else listOf(SeatMap.MAIN)
        var row = 1
        for (deck in decks) for (cabin in Aircraft.CABINS) {
            val count = counts[cabin] ?: continue
            if (decks.size > 1 && (cabin in upperCabins) != (deck == SeatMap.UPPER)) continue
            val letters = usual.letters(cabin)
            val across = letters.count { it != ' ' }
            val rows = ceil(count.toDouble() / across).toInt()
            if (row + rows > SeatMap.MAX_ROW) return null
            parts.getOrPut(deck) { mutableListOf() } += "$rows row${if (rows == 1) "" else "s"} of ${SeatMap.Section(cabin, 1, 1, letters).layout}"
            var left = rows
            var lastRow = row
            while (left > 0) {
                if (row == 13) row++
                val end = minOf(row + left - 1, if (row < 13) 12 else SeatMap.MAX_ROW)
                sections += SeatMap.Section(cabin, row, end, letters, deck)
                left -= end - row + 1
                lastRow = end
                row = end + 1
            }
            // A part row at the back of the cabin: its last seats aren't there.
            val spare = rows * across - count
            letters.filter { it != ' ' }.takeLast(spare).forEach { marks[SeatMap.seat(lastRow, it)] = setOf(SeatMap.Mark.MISSING) }
        }
        if (sections.isEmpty()) return null
        val places = mutableListOf<SeatMap.Place>()
        val wings = HashMap<Int, IntRange>()
        for (deck in decks) {
            val on = sections.filter { it.deck == deck }
            val front = on.first()
            val back = on.last()
            val lastBlock = front.blocks.lastIndex
            places += SeatMap.Place(deck, SeatMap.FRONT, listOf(line(front, listOf(0), SeatMap.Kind.LAVATORY, doors = true).let { l ->
                l.copy(items = l.items + line(front, listOf(lastBlock).filter { it > 0 }, SeatMap.Kind.GALLEY).items)
            }))
            val galley = SeatMap.Line(listOf(SeatMap.Item(SeatMap.Kind.GALLEY, 0, back.units.lastIndex)), doorLeft = true, doorRight = true)
            places += SeatMap.Place(deck, SeatMap.BACK, listOf(line(back, listOf(0, back.blocks.lastIndex), SeatMap.Kind.LAVATORY), galley))
            val all = on.flatMap { it.first..it.last }
            wings[deck] = all[all.size / 3]..all[(all.size * 3 / 5).coerceAtMost(all.lastIndex)]
        }
        val map = SeatMap(sections = sections, places = places, marks = marks, wing = wings[SeatMap.MAIN], upperWing = wings[SeatMap.UPPER]).normalized()
        val names = counts.keys.map { SeatMap.CABIN_NAMES.getValue(it).lowercase(Locale.ROOT) }
        val title = when (names.size) {
            1 -> if (counts.keys.single() == 'Y') "All economy" else "All " + names.single()
            else -> (names.dropLast(1).joinToString(", ") + " and " + names.last()).replaceFirstChar { it.uppercase() }
        }
        val laid = if (decks.size == 1) parts.getValue(SeatMap.MAIN).joinToString(", then ")
        else decks.joinToString("; ") { SeatMap.DECK_NAMES.getValue(it).lowercase(Locale.ROOT) + ": " + parts.getValue(it).joinToString(", then ") }
            .replaceFirstChar { it.uppercase() }
        val note = laid + (if (row > 14) "; no row 13" else "")
        return Template(title, map.seatsText, note, map)
    }
}
