package pl.u8cat.arctern.util

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import pl.u8cat.arctern.data.Aircraft
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.data.SeatMap
import pl.u8cat.arctern.legacy.OldJson
import pl.u8cat.arctern.legacy.OldSeatMap
import pl.u8cat.arctern.legacy.OldTemplates
import pl.u8cat.arctern.legacy.Regrid
import java.util.Locale

/**
 * Seat maps as JSON (in backups, and as a file to share: [fileText], [readFile]), and the cabins a new one can start
 * from ([templates]).
 */
object SeatMaps {
    const val FILE_FORMAT = "arctern-seat-map"
    /** 2 since 0.1.6, on the grid; files of version 1 (and any without `decks`) are still read, turned onto the grid ([Regrid]). */
    const val FILE_VERSION = 2

    /** Largest seat map file read. */
    const val MAX_FILE_BYTES = 1L shl 20

    /** Longest airline or name of a map kept. */
    const val MAX_NAME = 60

    /** Longest type code of a map kept. */
    const val MAX_TYPE = 8

    /** One airline's line in Settings' list of maps: its [key], the [title] shown, and its [items] in the list's order. */
    class AirlineGroup<T>(val key: String, val title: String, val items: List<T>)

    /**
     * [items] by airline ([airline] gives each one's, as its map has it), as Settings lists them: one group per airline
     * code where [ref] knows the name ([ReferenceData.airlineCodeByName]: "HK Express" and its earlier "Hong Kong Express
     * Airways" are UO), headed by the name the app's airline list gives that code ([ReferenceData.airlineListName]);
     * else one per name, case and surrounding spaces aside, headed by the first item's. Alphabetically by heading, case
     * aside; those without an airline last, headed "". Items keep their order within a group.
     */
    fun <T> airlineGroups(items: List<T>, ref: ReferenceData?, airline: (T) -> String): List<AirlineGroup<T>> {
        val codes = HashMap<String, String?>() // each name looked up once
        fun keyOf(name: String): String {
            val n = name.trim()
            if (n.isEmpty()) return ""
            val code = ref?.let { r -> codes.getOrPut(n.lowercase(Locale.ROOT)) { r.airlineCodeByName(n) } }
            return if (code != null) "code:$code" else "name:" + n.lowercase(Locale.ROOT)
        }
        return items.groupBy { keyOf(airline(it)) }.map { (key, inGroup) ->
            val title = when {
                key.isEmpty() -> ""
                key.startsWith("code:") -> ref?.airlineListName(key.removePrefix("code:")) ?: airline(inGroup.first()).trim()
                else -> airline(inGroup.first()).trim()
            }
            AirlineGroup(key, title, inGroup)
        }.sortedWith(compareBy<AirlineGroup<T>>({ it.key.isEmpty() }).thenBy(String.CASE_INSENSITIVE_ORDER) { it.title })
    }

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

    /**
     * How well a search for [query] finds a map called [title] that has [named] (its airline, name and the registrations
     * of aircraft using it), type [typeCode] and that type's [model]: 0 when one of the query's words is in none of them,
     * else 0.6 × how well its words are found + 0.4 × how the whole query stands in the title, at most 1. A word found
     * scores, at its best place, 1 in the title or [named], 0.8 in the type code and 0.6 in the model, times 1 as a whole
     * word, 0.75 at a word's start and 0.5 inside one ([placed]); the words' scores are averaged. The query scores 1 when
     * it is the title, 0.75 when the title starts with it (ending where a word does), 0.5 when it is whole words
     * elsewhere in the title, else 0.25 when the title starts with its first word: "United Airlines 73G" finds that map
     * before "China United Airlines 73G". Case and runs of spaces don't count.
     */
    fun relevance(query: String, title: String, named: List<String>, typeCode: String, model: String): Double =
        relevance(words(query), Searched(title, named, typeCode, model))

    /** Runs of spaces, between the words of a search or a title. */
    private val SPACES = Regex("\\s+")

    /** [text]'s words, in lower case, for [relevance]. */
    fun words(text: String): List<String> = text.lowercase(Locale.ROOT).split(SPACES).filter { it.isNotEmpty() }

    /**
     * What [relevance] looks in for a map called [title] that has [named], type [typeCode] and that type's [model], made
     * once for a list searched letter by letter.
     */
    class Searched(title: String, named: List<String>, typeCode: String, model: String) {
        internal val title: String = SeatMaps.words(title).joinToString(" ")
        internal val places: List<Pair<String, Double>> = (listOf(this.title) + named.map { it.lowercase(Locale.ROOT) }).map { it to 1.0 } +
            listOf(typeCode.lowercase(Locale.ROOT) to 0.8, model.lowercase(Locale.ROOT) to 0.6)
    }

    /** [relevance] of a search of the words [typed] ([words]) for a map with [searched]. */
    fun relevance(typed: List<String>, searched: Searched): Double {
        if (typed.isEmpty()) return 0.0
        val t = searched.title
        val places = searched.places
        var found = 0.0
        for (word in typed) {
            val best = places.maxOf { (text, weight) -> weight * placed(word, text) }
            if (best == 0.0) return 0.0
            found += best
        }
        val phrase = typed.joinToString(" ")
        val stands = when {
            t == phrase -> 1.0
            t.startsWith(phrase) && !t[phrase.length].isLetterOrDigit() -> 0.75
            placed(phrase, t) == 1.0 -> 0.5
            t.startsWith(typed.first()) -> 0.25
            else -> 0.0
        }
        return 0.6 * found / typed.size + 0.4 * stands
    }

    /** How [word] stands in [text] at its best place: 1 as a whole word, 0.75 at a word's start, 0.5 inside one, else 0. */
    private fun placed(word: String, text: String): Double {
        var best = 0.0
        var at = text.indexOf(word)
        while (at >= 0) {
            val starts = at == 0 || !text[at - 1].isLetterOrDigit()
            val ends = at + word.length == text.length || !text[at + word.length].isLetterOrDigit()
            best = maxOf(best, if (starts && ends) 1.0 else if (starts) 0.75 else 0.5)
            at = text.indexOf(word, at + 1)
        }
        return best
    }

    /**
     * An aircraft's seats ([Aircraft.seats], [current] as typed) once it uses [map]: the map's counts only when it has
     * none, else its own, so a map picked by mistake doesn't overwrite seats the user has.
     */
    fun seatsWith(current: String, map: SeatMap): String = if (current.isBlank()) map.seatsText else current

    /** What choosing [map] does to an aircraft's seats ([current]); null when they are the map's already. */
    fun seatsNote(current: String, map: SeatMap): String? {
        val mine = Aircraft.parseSeats(current)
        return when {
            current.isBlank() -> if (map.total > 0) "Its seats become ${map.seatsText}." else null
            mine == map.seatsText -> null
            else -> "Its seats stay ${mine ?: current.trim()}; the map has ${map.seatsText.ifEmpty { "none" }}."
        }
    }

    /** [map]'s type: its own ([SeatMap.typeCode]), else that of the first of [users] (aircraft using it) with one ([typeCode]). */
    fun typeOf(map: SeatMap, users: List<Aircraft>, flights: List<Flight>, ref: ReferenceData?): String =
        map.typeCode.ifBlank { users.firstNotNullOfOrNull { a -> typeCode(a, flights, ref).takeIf { it.isNotBlank() } }.orEmpty() }

    /**
     * The type an old map without one is drawn with, so put on the grid with and given ([Regrid.convert]): that of the
     * aircraft using it, [users] ([typeCode]); when theirs differ, the one most of them have, of those as many the first
     * by registration's; "" when none has one.
     */
    fun usersType(users: List<Aircraft>, flights: List<Flight>, ref: ReferenceData?): String =
        users.sortedBy { it.registration }.map { typeCode(it, flights, ref).trim().uppercase(Locale.ROOT) }.filter { it.isNotEmpty() }
            .groupingBy { it }.eachCount().maxByOrNull { it.value }?.key.orEmpty()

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

    /**
     * What adding a seat map package does: its maps to add ([added], new ones), the user's maps to replace with the
     * package's ([replaced], with the user's ids, airlines and names), and how many of the user's are the same as the
     * package's already ([same]), kept as they are though the package's differs ([kept]), and of the package's maps
     * are left out ([skipped]: without a seat, or a second one of a name).
     */
    class PackPlan(val added: List<SeatMap>, val replaced: List<SeatMap>, val same: Int, val kept: Int, val skipped: Int)

    /**
     * Adding a seat map package's [maps] to the user's, [mine]: each named as in its file (without a name, as a new map
     * would be, [defaultName]) is added unless one of the user's maps has its airline and name ([withName]); then the
     * user's stays as it is when they are the same in all but their names' case, else it is replaced with the package's
     * when [replace], else kept.
     */
    fun planPack(maps: List<SeatMap>, mine: List<SeatMap>, replace: Boolean): PackPlan {
        val added = mutableListOf<SeatMap>()
        val replaced = mutableListOf<SeatMap>()
        val planner = PackPlanner(mine, replace)
        for (m in maps) planner.next(m)?.let { if (it.id == 0L) added += it else replaced += it }
        return PackPlan(added, replaced, planner.same, planner.kept, planner.skipped)
    }

    /**
     * [planPack] one map at a time, so each can be saved as soon as it is read: [next] gives what to save for the
     * package's next map (a new one with id 0, or one replacing the user's with its id), or null when nothing is saved
     * for it, counted in [same], [kept] or [skipped].
     */
    class PackPlanner(mine: List<SeatMap>, private val replace: Boolean) {
        private val names = mine.toMutableList() // and the package's added so far, with id 0
        private val taken = HashSet<Long>() // the user's maps the package has, so a second one of a name doesn't count again
        var same = 0
            private set
        var kept = 0
            private set
        var skipped = 0
            private set

        fun next(m: SeatMap): SeatMap? {
            if (m.problem() != null) { skipped++; return null }
            val named = m.copy(id = 0, name = m.name.ifBlank { defaultName(m.typeCode, "", m.airline, names) })
            val have = withName(named.airline, named.name, names)
            return when {
                have == null -> named.also { names += it }
                have.id == 0L || !taken.add(have.id) -> { skipped++; null }
                sameMap(have, named) -> { same++; null }
                replace -> named.copy(id = have.id, airline = have.airline, name = have.name, typeCode = named.typeCode.ifBlank { have.typeCode })
                else -> { kept++; null }
            }
        }
    }

    /** Whether [a] and [b] are the same map in all but their ids and their airlines' and names' case. */
    fun sameMap(a: SeatMap, b: SeatMap): Boolean {
        // Its parts in one order, as the database gives them back may differ from the file's.
        fun deck(d: SeatMap.Deck) = d.copy(
            facilities = d.facilities.map { f -> f.copy(boxes = f.boxes.sortedWith(compareBy({ it.y }, { it.x }, { it.w }, { it.h }))) }
                .sortedWith(compareBy({ it.kind.ordinal }, { it.boxes.first().y }, { it.boxes.first().x })),
        )
        fun content(m: SeatMap) = m.normalized().let { n ->
            n.copy(id = 0, airline = n.airline.lowercase(Locale.ROOT), name = n.name.lowercase(Locale.ROOT), main = deck(n.main), upper = n.upper?.let(::deck))
        }
        return content(a) == content(b)
    }

    /**
     * Whether a seat map file's [file] is the user's map [mine] ([sameMap]), also when [mine] has no type or no airline
     * and the file has that of an aircraft using it, one of [users] (its type, [typeCode]; its airline, else its airline
     * code), as sharing [mine] gives it them ([typeOf], [fileText]).
     */
    fun sameAsShared(mine: SeatMap, file: SeatMap, users: List<Aircraft>, flights: List<Flight>, ref: ReferenceData?): Boolean {
        if (sameMap(mine, file)) return true
        val type = file.typeCode.trim()
        val airline = file.airline.trim()
        val typed = mine.typeCode.isBlank() && type.isNotEmpty() && users.any { typeCode(it, flights, ref).trim().equals(type, ignoreCase = true) }
        val named = mine.airline.isBlank() && airline.isNotEmpty() &&
            users.any { it.airline.ifBlank { it.airlineCode }.trim().equals(airline, ignoreCase = true) }
        return (typed || named) &&
            sameMap(mine.copy(typeCode = if (typed) type else mine.typeCode, airline = if (named) file.airline else mine.airline), file)
    }

    /** A new map's airline for [a]: its own, else that of its latest flight with one ([Flight.airlineName]), else its code. */
    fun defaultAirline(a: Aircraft, flights: List<Flight>): String =
        a.airline.trim().ifBlank {
            flights.filter { it.aircraftId == a.id && it.airlineName.isNotBlank() }.maxByOrNull { it.flightDate }?.airlineName?.trim().orEmpty()
        }.ifBlank { a.airlineCode.trim() }

    /**
     * A map as JSON: `airline` and `name` (when named), `typeCode` (when known), `wingShape` {sweep, trailing} (degrees;
     * when set), `decks` [{deck: "main" | "upper", width, length (cells), wing: [first, last] (its cells front to back,
     * when drawn), tail: {from, width} (when set), rows: [{row, cabin, y, size: [w, h], angle (when not 0), facesBack
     * (true, when so), seats: "A3 B6 C9" (each seat's letter and the cell it starts at across)}], facilities: [{kind,
     * boxes: [[x, y, w, h], …]}] (with any), doors: [{side: "left" | "right", y, length}] (with any)}], and `marks`
     * [{seat, marks: [key, …]}] (with any). A row's seats alike in all but where they start across are together.
     */
    fun toJson(m: SeatMap): JSONObject = JSONObject().apply {
        if (m.airline.isNotBlank()) put("airline", m.airline)
        if (m.name.isNotBlank()) put("name", m.name)
        if (m.typeCode.isNotBlank()) put("typeCode", m.typeCode)
        m.wingShape?.let { put("wingShape", JSONObject().put("sweep", it.sweep.toDouble()).put("trailing", it.trailing.toDouble())) }
        put(
            "decks",
            JSONArray().apply {
                for (d in m.decks) {
                    val deck = m.deck(d) ?: continue
                    put(
                        JSONObject().apply {
                            put("deck", if (d == SeatMap.UPPER) UPPER else MAIN)
                            put("width", deck.width)
                            put("length", deck.length)
                            deck.wing?.let { put("wing", JSONArray().put(it.first).put(it.last)) }
                            deck.nose?.let { put("nose", JSONObject().put("to", it.to).put("width", it.width.toDouble())) }
                            deck.tail?.let { put("tail", JSONObject().put("from", it.from).put("width", it.width.toDouble())) }
                            put(
                                "rows",
                                JSONArray().apply {
                                    deck.seats.groupBy { listOf(it.row, it.cabin, it.y, it.w, it.h, it.angle, it.facesBack) }.values.forEach { list ->
                                        val s = list.first()
                                        put(
                                            JSONObject().put("row", s.row).put("cabin", s.cabin.toString()).put("y", s.y).put("size", JSONArray().put(s.w).put(s.h)).apply {
                                                if (s.angle != 0) put("angle", s.angle)
                                                if (s.facesBack) put("facesBack", true)
                                            }.put("seats", list.sortedBy { it.x }.joinToString(" ") { "${it.letter}${it.x}" }),
                                        )
                                    }
                                },
                            )
                            if (deck.facilities.isNotEmpty()) put(
                                "facilities",
                                JSONArray().apply {
                                    deck.facilities.forEach { f ->
                                        put(JSONObject().put("kind", f.kind.key).put("boxes", JSONArray().apply { f.boxes.forEach { b -> put(JSONArray().put(b.x).put(b.y).put(b.w).put(b.h)) } }))
                                    }
                                },
                            )
                            if (deck.doors.isNotEmpty()) put(
                                "doors",
                                JSONArray().apply { deck.doors.forEach { put(JSONObject().put("side", if (it.right) "right" else "left").put("y", it.y).put("length", it.h)) } },
                            )
                        },
                    )
                }
            },
        )
        val marked = m.seats.filter { it.marks.isNotEmpty() }.sortedWith(compareBy({ it.row }, { it.letter }))
        if (marked.isNotEmpty()) put("marks", JSONArray().apply { marked.forEach { s -> put(JSONObject().put("seat", s.label).put("marks", JSONArray().apply { s.marks.sortedBy { it.ordinal }.forEach { put(it.key) } })) } })
    }

    private const val MAIN = "main"
    private const val UPPER = "upper"

    /**
     * A map from [toJson]'s JSON, with [id]; null when it isn't one this version can use (see [SeatMap.problem]). Kinds,
     * marks and parts it doesn't know or can't read are left out. One without `decks` (files of version 1, backups of
     * 0.1.5) is read as it was written ([OldJson]) and put on the grid as it was drawn ([Regrid]): without a type, as
     * [type] (that of the aircraft it is for, [usersType]).
     */
    fun fromJson(o: JSONObject, id: Long = 0, type: String = ""): SeatMap? {
        val decks = o.optJSONArray("decks") ?: return OldJson.fromJson(o, id)?.let { runCatching { Regrid.convert(it, type = type) }.getOrNull() }?.copy(id = id)
            ?.takeIf { it.problem() == null }
        val marks = HashMap<String, Set<SeatMap.Mark>>()
        o.optJSONArray("marks")?.let { a ->
            for (i in 0 until a.length()) {
                val m = a.optJSONObject(i) ?: continue
                val seat = SeatMap.parseSeat(m.optString("seat"))?.let { (r, l) -> SeatMap.seat(r, l) } ?: continue
                val keys = m.optJSONArray("marks") ?: continue
                marks[seat] = (0 until keys.length()).mapNotNull { SeatMap.Mark.of(keys.optString(it)) }.toSet()
            }
        }
        fun ints(a: JSONArray?, n: Int): List<Int>? = a?.takeIf { it.length() == n }?.let { x -> (0 until n).map { x.optInt(it, Int.MIN_VALUE) } }?.takeIf { Int.MIN_VALUE !in it }
        var main: SeatMap.Deck? = null
        var upper: SeatMap.Deck? = null
        for (i in 0 until decks.length()) {
            val d = decks.optJSONObject(i) ?: continue
            val seats = mutableListOf<SeatMap.Seat>()
            d.optJSONArray("rows")?.let { rows ->
                for (k in 0 until rows.length()) {
                    val r = rows.optJSONObject(k) ?: continue
                    val row = r.optInt("row", -1)
                    val cabin = r.optString("cabin").firstOrNull()?.uppercaseChar() ?: continue
                    val size = ints(r.optJSONArray("size"), 2) ?: continue
                    val y = r.optInt("y", -1)
                    for (part in r.optString("seats").split(' ').filter { it.length >= 2 }) {
                        val letter = part[0].uppercaseChar()
                        val x = part.substring(1).toIntOrNull() ?: continue
                        seats += SeatMap.Seat(row, letter, cabin, x, y, size[0], size[1], r.optInt("angle", 0), r.optBoolean("facesBack", false), marks[SeatMap.seat(row, letter)].orEmpty())
                    }
                }
            }
            val facilities = d.optJSONArray("facilities")?.let { a ->
                (0 until a.length()).mapNotNull { k ->
                    val f = a.optJSONObject(k) ?: return@mapNotNull null
                    val kind = SeatMap.Kind.of(f.optString("kind")) ?: return@mapNotNull null
                    val boxes = f.optJSONArray("boxes") ?: return@mapNotNull null
                    SeatMap.Facility(kind, (0 until boxes.length()).mapNotNull { b -> ints(boxes.optJSONArray(b), 4)?.let { (x, y, w, h) -> SeatMap.Cells(x, y, w, h) } })
                }
            }.orEmpty()
            val doors = d.optJSONArray("doors")?.let { a ->
                (0 until a.length()).mapNotNull { k ->
                    val o2 = a.optJSONObject(k) ?: return@mapNotNull null
                    val side = o2.optString("side").takeIf { it == "left" || it == "right" } ?: return@mapNotNull null
                    SeatMap.Door(side == "right", o2.optInt("y", -1), o2.optInt("length", 0))
                }
            }.orEmpty()
            val deck = SeatMap.Deck(
                d.optInt("width", 0), d.optInt("length", 0), seats, facilities, doors,
                ints(d.optJSONArray("wing"), 2)?.let { (a, b) -> a..b },
                d.optJSONObject("tail")?.let { t -> t.optDouble("width").takeIf { !it.isNaN() }?.let { SeatMap.Taper(t.optInt("from", -1), it.toFloat()) } },
                d.optJSONObject("nose")?.let { n -> n.optDouble("width").takeIf { !it.isNaN() }?.let { SeatMap.Nose(n.optInt("to", -1), it.toFloat()) } },
            )
            if (d.optString("deck") == UPPER) { if (upper == null) upper = deck } else if (main == null) main = deck
        }
        val map = SeatMap(
            id, main ?: SeatMap.Deck(), upper,
            airline = o.optString("airline").take(MAX_NAME), name = o.optString("name").take(MAX_NAME),
            typeCode = o.optString("typeCode").take(MAX_TYPE),
            wingShape = o.optJSONObject("wingShape")?.let { w ->
                val sweep = w.optDouble("sweep")
                val trailing = w.optDouble("trailing")
                if (sweep.isNaN() || trailing.isNaN()) null else SeatMap.WingShape(sweep.toFloat(), trailing.toFloat())
            },
        ).normalized()
        return map.takeIf { it.problem() == null }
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

    /**
     * A seat map file's map (see [fileText]), or why it can't be used. An old map without a type (version 1) is put on
     * the grid as of the file's type, else [type] (the aircraft's it is opened for), as it is then drawn ([fromJson]).
     */
    fun readFile(text: String, type: String = ""): Read {
        val o = try {
            JSONObject(text)
        } catch (e: JSONException) {
            return Read.Failed("This file isn't a seat map from Arctern.")
        }
        if (o.optString("format") != FILE_FORMAT) return Read.Failed("This file isn't a seat map from Arctern.")
        if (o.optInt("version", 0) > FILE_VERSION) return Read.Failed("This seat map was made by a newer version of Arctern. Update the app to open it.")
        val fileType = o.optString("typeCode").trim().uppercase(Locale.ROOT).take(MAX_TYPE)
        val map = o.optJSONObject("seatMap")?.let { fromJson(it, type = fileType.ifBlank { type }) } ?: return Read.Failed("This seat map is damaged.")
        val from = map.label.ifBlank { listOf(o.optString("airline"), o.optString("model").ifBlank { o.optString("typeCode") }).filter { it.isNotBlank() }.joinToString(" · ") }
        // Named after the file's airline, and of its type, when the map itself has none.
        return Read.Ok(
            map.copy(
                airline = map.airline.ifBlank { o.optString("airline").trim().take(MAX_NAME) },
                typeCode = map.typeCode.ifBlank { fileType },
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
    private val WIDE_9_252 = Usual("A EF K", "A EF K", "AC DEFG HK", "AC DEFGH JK", 40)
    private val WIDE_10 = Usual("A EF K", "A EF K", "AC DEFG HK", "ABC DEFG HJK", 45)

    /** By ICAO type code prefix, longest first; anything else as an A320. */
    private val USUAL = listOf(
        "E135" to REGIONAL_3, "E145" to REGIONAL_3, "E35L" to REGIONAL_3,
        "BCS" to NARROW_5, "B712" to NARROW_5, "MD8" to NARROW_5, "DC9" to NARROW_5, "SU95" to NARROW_5, "AJ27" to NARROW_5,
        "E17" to REGIONAL, "E19" to REGIONAL, "E75" to REGIONAL, "E29" to REGIONAL, "CRJ" to REGIONAL, "AT4" to REGIONAL,
        "AT7" to REGIONAL, "DH8" to REGIONAL, "SF34" to REGIONAL, "MA60" to REGIONAL,
        "B76" to WIDE_7,
        "A30" to WIDE_8, "A31" to WIDE_8, "A33" to WIDE_8, "A34" to WIDE_8,
        "MD11" to WIDE_9_252, "DC10" to WIDE_9_252, "L101" to WIDE_9_252,
        "A35" to WIDE_9, "B78" to WIDE_9, "IL86" to WIDE_9, "IL96" to WIDE_9,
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
     * How an aircraft type looks from above, as far as a seat map shows it: its wing's edges ([SeatMap.WingShape]); its
     * main deck's cabin narrowing into the tail over its last [tailLength] metres, to [tailWidth] of its full width at the
     * cabin's back; and its front in the nose, [noseWidth] of the full width at the cabin's front, the full width
     * [noseLength] metres behind it; [upper] the same for its upper deck (none without one).
     */
    class Shape(
        val wing: SeatMap.WingShape, val tailLength: Float, val tailWidth: Float, val noseLength: Float, val noseWidth: Float,
        val upper: Shape? = null,
    )

    private fun shape(sweep: Float, trailing: Float, tailLength: Float, tailWidth: Float, noseLength: Float, noseWidth: Float) =
        Shape(SeatMap.WingShape(sweep, trailing), tailLength, tailWidth, noseLength, noseWidth)

    /** The wing of a type without a [Shape]: swept back as most airliners', its trailing edge square to the fuselage. */
    val USUAL_WING = SeatMap.WingShape(29f, 0f)

    /**
     * By ICAO type code prefix, the first that fits: measured on scale drawings of the types, close relatives alike; the
     * wings' angles the average of the types' scale drawings where they show them.
     */
    private val SHAPES = listOf(
        "A318" to shape(26.1f, 0f, 3.7f, 0.74f, 2.1f, 0.92f), "A319" to shape(26.1f, 0f, 3.7f, 0.74f, 2.1f, 0.92f),
        "A32" to shape(26.1f, 0f, 3.7f, 0.74f, 2.1f, 0.92f), "A19N" to shape(26.1f, 0f, 3.7f, 0.74f, 2.1f, 0.92f),
        "A20N" to shape(26.1f, 0f, 3.7f, 0.74f, 2.1f, 0.92f), "A21N" to shape(26.1f, 0f, 3.7f, 0.74f, 2.1f, 0.92f),
        "C919" to shape(26.2f, 0f, 3.8f, 0.76f, 1.9f, 0.915f),
        "B73" to shape(36.7f, 0f, 4.2f, 0.775f, 4f, 0.775f), "B37M" to shape(36.7f, 0f, 4.2f, 0.775f, 4f, 0.775f),
        "B38M" to shape(36.7f, 0f, 4.2f, 0.775f, 4f, 0.775f), "B39M" to shape(36.7f, 0f, 4.4f, 0.775f, 4f, 0.775f),
        "B3XM" to shape(36.7f, 0f, 4.4f, 0.775f, 4f, 0.775f), "B75" to shape(34.8f, 0.1f, 4f, 0.785f, 3.2f, 0.84f),
        "B76" to shape(34.4f, 5f, 3.4f, 0.78f, 2.3f, 0.785f), "B77" to shape(36f, 0f, 6.6f, 0.65f, 5.35f, 0.66f),
        "B78" to shape(33.7f, 4f, 6.45f, 0.7f, 4.45f, 0.775f), "B74" to Shape(SeatMap.WingShape(40f, 5f), 8.1f, 0.65f, 10.85f, 0.25f, upper = shape(40f, 5f, 5.7f, 0.56f, 4.3f, 0.79f)),
        "MD11" to shape(35f, 5f, 9f, 0.65f, 4.5f, 0.75f), "DC10" to shape(35f, 5f, 9f, 0.65f, 4.5f, 0.75f),
        "A30" to shape(30f, 5f, 9f, 0.65f, 4.5f, 0.76f), "A31" to shape(30f, 5f, 9f, 0.65f, 4.5f, 0.76f),
        "A33" to shape(28.7f, 4.2f, 9.8f, 0.6f, 4.7f, 0.695f), "A34" to shape(28.7f, 4.2f, 9.8f, 0.6f, 4.7f, 0.695f),
        "A35" to shape(38.3f, 4.8f, 6.2f, 0.685f, 5.3f, 0.695f), "A38" to Shape(SeatMap.WingShape(41.7f, 10f), 5.3f, 0.745f, 6.55f, 0.7f, upper = shape(41.7f, 10f, 5f, 0.72f, 5.1f, 0.67f)),
        "E17" to shape(26.3f, 0f, 2.5f, 0.83f, 2.3f, 0.935f), "E19" to shape(26.3f, 0f, 2.5f, 0.83f, 2.3f, 0.935f),
        "E75" to shape(26.3f, 0f, 2.5f, 0.83f, 2.3f, 0.935f), "E29" to shape(28.1f, 0f, 2.5f, 0.83f, 2.3f, 0.935f),
        "E13" to shape(26f, -4.8f, 0f, 1f, 0f, 1f), "E14" to shape(26f, -4.8f, 0f, 1f, 0f, 1f),
        "BCS" to shape(28.9f, 0.2f, 2.4f, 0.83f, 1.8f, 0.9f),
        "CRJ1" to shape(19.1f, 3.3f, 0f, 1f, 0f, 1f), "CRJ2" to shape(19.1f, 3.3f, 0f, 1f, 0f, 1f), "CRJ" to shape(29.1f, 4.4f, 0f, 1f, 0f, 1f),
        "SU95" to shape(32f, 0f, 2.6f, 0.85f, 2f, 0.9f), "AJ27" to shape(27f, 0.3f, 1.65f, 0.935f, 3.7f, 0.875f),
        "MD8" to shape(25f, 0f, 3f, 0.8f, 3f, 0.8f), "MD9" to shape(25f, 0f, 3f, 0.8f, 3f, 0.8f),
        "DC9" to shape(25f, 0f, 3f, 0.8f, 3f, 0.8f), "B712" to shape(26.8f, 1.6f, 1.6f, 0.93f, 2.7f, 0.9f),
        "AT4" to shape(3f, 0f, 1.95f, 0.79f, 0f, 1f), "AT7" to shape(0f, 0f, 1.95f, 0.79f, 0f, 1f),
        "DH8A" to shape(0f, 0f, 0f, 1f, 0f, 1f), "DH8B" to shape(0f, 0f, 0f, 1f, 0f, 1f), "DH8C" to shape(0f, 0f, 0f, 1f, 0f, 1f),
        "DH8" to shape(4.9f, 0f, 0f, 1f, 0f, 1f),
        "F70" to shape(28.7f, 4.1f, 0f, 1f, 0f, 1f), "F100" to shape(28.7f, 4.1f, 0f, 1f, 0f, 1f),
        "T20" to shape(30f, 0f, 0f, 1f, 0f, 1f), "T21" to shape(30f, 0f, 0f, 1f, 0f, 1f),
    )

    /**
     * Where a type's wing root spans front to back (its first to its last cell, cm from the cabin's front), the main
     * deck's and the upper deck's for a type with one, by ICAO type code prefix, the first that fits: the average of the
     * type's scale drawings (seat maps of one type share their cabin's length), close relatives alike; for types without
     * one (737 Classic, 767-200, Fokker 70/100, Tu-204/214, Superjet, Dash 8-100/300/400), from the maker's drawings, placed
     * by the doors nearest the wing.
     */
    private val WINGS = listOf(
        "A319" to (689..1318 to null), "A19N" to (689..1318 to null), "A320" to (870..1500 to null), "A20N" to (870..1500 to null),
        "A321" to (1234..1866 to null), "A21N" to (1234..1866 to null), "C919" to (985..1660 to null),
        "A332" to (1392..2612 to null), "A333" to (1743..2954 to null), "A339" to (1743..2954 to null), "A343" to (1743..2954 to null),
        "A346" to (2373..3585 to null), "A359" to (1691..3068 to null), "A35K" to (2094..3474 to null), "A388" to (1432..3826 to 999..3270),
        "B712" to (1166..1649 to null), "B733" to (820..1498 to null), "B734" to (1095..1784 to null), "B735" to (699..1405 to null),
        "B737" to (799..1493 to null), "B738" to (1040..1734 to null), "B38M" to (1040..1734 to null),
        "B739" to (1196..1891 to null), "B39M" to (1196..1891 to null), "B752" to (1384..2271 to null), "B753" to (1738..2626 to null),
        "B762" to (1090..2150 to null), "B763" to (1472..2529 to null), "B764" to (1835..2889 to null), "B744" to (1893..3452 to 1265..1842), "B748" to (2236..3795 to 1600..2215),
        "B772" to (1713..3080 to null), "B77L" to (1713..3080 to null), "B77W" to (2200..3564 to null), "B773" to (2200..3564 to null),
        "B788" to (1408..2753 to null), "B789" to (1740..3086 to null), "B78X" to (2061..3369 to null),
        "BCS1" to (716..1382 to null), "BCS3" to (925..1590 to null), "E170" to (718..1232 to null), "E75L" to (807..1386 to null),
        "E190" to (980..1559 to null), "E195" to (1061..1640 to null), "E290" to (820..1547 to null), "E295" to (1144..1871 to null),
        "E145" to (930..1380 to null), "CRJ2" to (630..1044 to null), "CRJ7" to (1010..1534 to null), "CRJ9" to (1191..1751 to null),
        "CRJX" to (1404..1933 to null), "AJ27" to (852..1344 to null), "AT72" to (756..1004 to null), "AT76" to (756..1004 to null),
        "DH8A" to (437..690 to null), "DH8C" to (626..879 to null), "DH8D" to (965..1263 to null),
        "F70" to (941..1466 to null), "F100" to (1154..1679 to null), "T204" to (1223..2042 to null), "T214" to (1223..2042 to null),
        "SU95" to (666..1200 to null),
    )

    /** The cells [typeCode]'s wing root spans on its [deck] ([WINGS]); null when not known. */
    fun wingOf(typeCode: String, deck: Int): IntRange? {
        val code = typeCode.trim().uppercase(Locale.ROOT)
        if (code.isEmpty()) return null
        val (main, upper) = WINGS.firstOrNull { code.startsWith(it.first) }?.second ?: return null
        return if (deck == SeatMap.MAIN) main else upper
    }

    /** [d]'s wing where [typeCode]'s is ([wingOf]) when [d] reaches that far, else [otherwise]. */
    fun usualWing(typeCode: String, deck: Int, d: SeatMap.Deck, otherwise: IntRange?): IntRange? =
        wingOf(typeCode, deck)?.takeIf { it.last < d.length } ?: otherwise

    /** [typeCode]'s [Shape]; null when not known. */
    fun shapeOf(typeCode: String): Shape? {
        val code = typeCode.trim().uppercase(Locale.ROOT)
        if (code.isEmpty()) return null
        return SHAPES.firstOrNull { code.startsWith(it.first) }?.second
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

    /**
     * Cabins' widths in metres by ICAO type code prefix, the first that fits: the main deck's, and the upper deck's for a
     * type with one (from the makers' figures; a 747's upper deck as scale drawings show it, its seats as wide as the main deck's).
     */
    private val WIDTHS = listOf(
        "A38" to (6.54f to 5.80f), "B74" to (6.10f to 4.13f), "B77" to (5.87f to null), "A35" to (5.61f to null),
        "B78" to (5.49f to null), "A33" to (5.28f to null), "A34" to (5.28f to null), "A30" to (5.28f to null),
        "A310" to (5.28f to null), "B76" to (4.72f to null), "C919" to (3.90f to null), "A318" to (3.70f to null),
        "A319" to (3.70f to null), "A31N" to (3.70f to null), "A32" to (3.70f to null), "A20N" to (3.70f to null),
        "A21N" to (3.70f to null), "B73" to (3.53f to null), "B3" to (3.53f to null), "B75" to (3.53f to null),
        "BCS" to (3.28f to null), "SU95" to (3.24f to null), "MD8" to (3.14f to null), "MD9" to (3.14f to null),
        "B712" to (3.14f to null), "AJ27" to (3.14f to null), "E17" to (2.74f to null), "E19" to (2.74f to null),
        "E29" to (2.74f to null), "E75" to (2.74f to null), "CRJ" to (2.57f to null), "AT4" to (2.57f to null),
        "AT7" to (2.57f to null), "DH8" to (2.51f to null), "T20" to (3.57f to null), "T21" to (3.57f to null),
        "F70" to (3.10f to null), "F100" to (3.10f to null), "E13" to (2.10f to null), "E14" to (2.10f to null),
    )

    /** [typeCode]'s [deck]'s cabin width in cells (cm); null when not known. */
    fun cabinWidth(typeCode: String, deck: Int): Int? {
        val code = typeCode.trim().uppercase(Locale.ROOT)
        if (code.isEmpty()) return null
        val (main, upper) = WIDTHS.firstOrNull { code.startsWith(it.first) }?.second ?: return null
        val m = if (deck == SeatMap.MAIN) main else upper ?: return null
        return kotlin.math.round(m * 100f).toInt()
    }

    /**
     * Cabins' lengths in cells (cm) by ICAO type code, the main deck's, and the upper deck's for a type with one: as the
     * seat map package's maps of the type have them (each deck of a type one length there).
     */
    private val LENGTHS = mapOf(
        "A20N" to (2730 to null), "A21N" to (3417 to null), "A319" to (2353 to null), "A320" to (2729 to null),
        "A321" to (3418 to null), "A332" to (4525 to null), "A333" to (5075 to null), "A339" to (5076 to null),
        "A343" to (5073 to null), "A346" to (6129 to null), "A359" to (4985 to null), "A35K" to (5625 to null),
        "A388" to (5226 to 4615), "AJ27" to (1795 to null), "AT72" to (1784 to null), "AT76" to (1784 to null),
        "B38M" to (2922 to null), "B39M" to (3184 to null), "B712" to (2248 to null), "B733" to (2400 to null),
        "B734" to (2828 to null), "B735" to (2240 to null), "B737" to (2400 to null), "B738" to (2922 to null),
        "B739" to (3184 to null), "B744" to (5738 to 1843), "B748" to (6248 to 2216), "B752" to (3592 to null),
        "B753" to (4296 to null), "B762" to (3460 to null), "B763" to (4168 to null), "B764" to (4821 to null),
        "B772" to (4949 to null), "B773" to (5868 to null), "B77L" to (4948 to null), "B77W" to (5882 to null),
        "B788" to (4290 to null), "B789" to (4889 to null), "B78X" to (5450 to null), "BCS1" to (2437 to null),
        "BCS3" to (2754 to null), "C919" to (2943 to null), "CRJ2" to (1197 to null), "CRJ7" to (1900 to null),
        "CRJ9" to (2245 to null), "CRJX" to (2521 to null), "DH8A" to (940 to null), "DH8C" to (1222 to null),
        "DH8D" to (1871 to null), "DHC6" to (612 to null), "E145" to (1719 to null), "E170" to (1942 to null),
        "E190" to (2557 to null), "E195" to (2799 to null), "E290" to (2558 to null), "E295" to (3112 to null),
        "E75L" to (2104 to null), "F100" to (2275 to null), "F70" to (1768 to null), "SU95" to (1925 to null),
        "T204" to (3517 to null), "T214" to (3517 to null),
    )

    /** [typeCode]'s [deck]'s cabin length in cells (cm), by its exact code ([LENGTHS]); null when not known. */
    fun cabinLength(typeCode: String, deck: Int): Int? {
        val (main, upper) = LENGTHS[typeCode.trim().uppercase(Locale.ROOT)] ?: return null
        return if (deck == SeatMap.MAIN) main else upper
    }

    /** A cabin a new map can start from: what it is ([title], [split]), how it is laid out ([note]), and the [map]. */
    class Template(val title: String, val split: String, val note: String, val map: SeatMap)

    /**
     * The cabins a new map for [a] can start from: one from its seats per cabin when known ([Aircraft.seats]), and one of
     * economy only (as many seats, else its type's usual rows, [usualRows]), each with its type's usual seats across
     * ([usual]); an A380's business is on its upper deck. Rows are numbered from 1 without a row 13, deck after deck, the
     * last row of a cabin keeping only the seats its count leaves; each deck's front has exit doors, a lavatory and a
     * galley, its back two lavatories and then a galley between exit doors. Laid out for its type's walls, its seats off
     * them as drawn; a deck of a type whose cabin length is known ([cabinLength]) is that long when its cabin fits in it,
     * its back at the deck's back, the floor between it and the last row empty ([OldTemplates.build]); one that doesn't
     * fit is as long as its seats need, its note saying so. The wing goes where its type's is ([wingOf]) when the deck
     * reaches that far, else over the rows from about a third to three fifths of the way back.
     */
    fun templates(a: Aircraft): List<Template> {
        val usual = usual(a.typeCode)
        val upper = if (a.typeCode.trim().uppercase(Locale.ROOT).startsWith("A38")) setOf('C') else emptySet()
        val out = mutableListOf<Template>()
        val counts = Aircraft.seatCounts(a.seats).filterValues { it > 0 }
        if (counts.isNotEmpty()) OldTemplates.build(counts, usual, upper, a.typeCode)?.let { out += it }
        val economy = counts.values.sum().takeIf { it > 0 } ?: (usualRows(a.typeCode, usual, upper) * usual.economy.count { it != ' ' })
        OldTemplates.build(mapOf('Y' to economy), usual, upper, a.typeCode)?.let { t -> if (out.none { it.split == t.split }) out += t }
        return out.map { t ->
            var map = t.map
            var tooLong = false
            for (deck in listOf(SeatMap.MAIN, SeatMap.UPPER)) {
                val d = map.deck(deck) ?: continue
                if (cabinLength(a.typeCode, deck)?.let { d.length > it } == true) tooLong = true
                map = map.withDeck(deck, d.copy(wing = usualWing(a.typeCode, deck, d, d.wing)))
            }
            val note = if (tooLong) t.note + "; longer than the ${a.typeCode.trim().uppercase(Locale.ROOT)}'s cabin" else t.note
            Template(t.title, t.split, note, map)
        }
    }

    /**
     * How many rows a cabin of economy only of [typeCode] starts with when its seats aren't known: its [usual] rows, fewer
     * when its cabin's length is known ([cabinLength]) and they wouldn't fit in it as a usual cabin lays them out
     * ([OldTemplates.build], with [upper]'s cabins upstairs, for its type's walls); at least one.
     */
    private fun usualRows(typeCode: String, usual: Usual, upper: Set<Char>): Int {
        val length = cabinLength(typeCode, SeatMap.MAIN) ?: return usual.rows
        val d = OldTemplates.build(mapOf('Y' to usual.rows * usual.economy.count { it != ' ' }), usual, upper, typeCode)?.map?.main ?: return usual.rows
        // Each row of economy as long as the next.
        val pitch = d.seats.maxOfOrNull { it.h } ?: return usual.rows
        val over = d.length - length
        return if (over <= 0) usual.rows else (usual.rows - (over + pitch - 1) / pitch).coerceAtLeast(1)
    }

    /**
     * An empty start: [rows] rows of economy with [a]'s type's usual seats across, nothing else. For a type whose cabin
     * length is known ([cabinLength]), on a deck of its cabin's size (as wide as [cabinWidth] says, else as the rows
     * need), the rows going behind all from where the walls coming in at the nose, as drawn, keep off all their cells
     * ([SeatEdits.addRows]): as many of them as the cabin holds. For another type, laid out as a usual cabin is, its
     * seats off its walls as drawn, on a deck long enough for the walls to narrow into the tail behind them
     * ([clearOfTheTail]).
     */
    fun empty(a: Aircraft, rows: Int = 10): SeatMap {
        val old = OldSeatMap(sections = listOf(OldSeatMap.Section('Y', 1, rows, usual(a.typeCode).economy)), typeCode = a.typeCode)
        val built = Regrid.convert(old)
        val length = cabinLength(a.typeCode, SeatMap.MAIN) ?: return clearOfTheTail(old, built)
        val start = SeatMap(main = SeatMap.Deck(width = cabinWidth(a.typeCode, SeatMap.MAIN) ?: built.main.width, length = length))
        val (w, h) = SeatMap.footprint('Y')
        return (rows downTo 1).firstNotNullOfOrNull { n ->
            SeatEdits.addRows(start, SeatMap.MAIN, SeatEdits.Rows('Y', usual(a.typeCode).economy, 1, n, w, h, SeatMap.AISLE), null, a.typeCode)?.first
        } ?: built
    }

    /**
     * [built], [old] on the grid, made as much longer (floor left empty behind its last row) as it takes for its type's
     * walls, as drawn ([SeatPlan.taperTop]), to start narrowing into the tail behind its last row, its seats off the walls
     * as drawn at that length; as it is when they don't narrow, or would only on a deck longer than any.
     */
    private fun clearOfTheTail(old: OldSeatMap, built: SeatMap): SeatMap {
        var map = built
        // Longer, the deck's nose and tail are drawn longer too, and the rows may have to move back: a few times over.
        repeat(LENGTHENINGS) {
            val plan = SeatPlan(map, 390f)
            val top = plan.taperTop ?: return map
            val back = map.main.seats.maxOfOrNull { it.y + it.h } ?: return map
            val by = kotlin.math.ceil(back - (top - plan.nose) / SeatMap.CELL).toInt()
            if (by <= 0 || map.main.length + by > SeatMap.MAX_LENGTH) return map
            map = Regrid.convert(old, mapOf(OldSeatMap.MAIN to map.main.length + by))
        }
        return map
    }

    /** How many times [clearOfTheTail] makes a deck longer at most. */
    private const val LENGTHENINGS = 10
}
