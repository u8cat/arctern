package pl.u8cat.arctern.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.Reader
import java.io.StringReader
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale

/**
 * Codes are reused over time (an airport moves but keeps its code, an airline code passes to a new carrier),
 * so reference entries may carry the period their codes applied: [validFrom] inclusive, [validTo] exclusive,
 * as UTC-midnight epoch millis like Flight.flightDate. Null means open-ended.
 */
interface Dated {
    val validFrom: Long?
    val validTo: Long?
}

fun Dated.validOn(date: Long): Boolean =
    (validFrom == null || date >= validFrom!!) && (validTo == null || date < validTo!!)

data class Airport(
    val iata: String,
    val icao: String,
    val name: String,
    val city: String,
    val country: String,
    val lat: Double,
    val lon: Double,
    val tz: String = "",
    val tzOffset: Double? = null,
    override val validFrom: Long? = null,
    override val validTo: Long? = null,
) : Dated

data class Airline(
    val iata: String,
    val icao: String,
    val name: String,
    override val validFrom: Long? = null,
    override val validTo: Long? = null,
) : Dated

data class Plane(
    val iata: String,
    val icao: String,
    val name: String,
)

class ReferenceData(
    /** Current entries (no end date), by IATA and ICAO. */
    val airports: Map<String, Airport>,
    val airlines: Map<String, Airline>,
    val planes: Map<String, Plane>,
    /** Entries whose codes stopped applying (they have a validTo), by IATA and ICAO. */
    private val airportHistory: Map<String, List<Airport>> = emptyMap(),
    private val airlineHistory: Map<String, List<Airline>> = emptyMap(),
    /** Typical taxi times by airport, for estimating gate times from takeoff and landing. */
    val taxiTimes: TaxiTimes = TaxiTimes(),
    /** Continent code (AF, AN, AS, EU, NA, OC, SA) by country name as in airports.json. */
    private val continents: Map<String, String> = emptyMap(),
    /** Country by aircraft nationality mark ("D", "B-H", "B-#####"), named as in airports.json. */
    private val registrationPrefixes: Map<String, String> = emptyMap(),
) {
    /**
     * Every country's name as airports.json gives it, and those aircraft are registered in (Kosovo, San Marino): the
     * names flags are found by, in order.
     */
    val countries: List<String> by lazy { (continents.keys + registrationPrefixes.values).distinct().sorted() }

    /**
     * The country an aircraft is registered in, by the nationality mark its [registration] starts with: the longest
     * that fits, a mark with a dash ("B-H" Hong Kong, "B-#####" Taiwan, # a digit) as it is, one without followed by a
     * dash ("D-ABCD" Germany). Typed without a dash ("DABCD", "N123AB"), the longest mark that leaves something after it
     * (a pattern may take all of it). Null when no mark fits.
     */
    fun registrationCountry(registration: String): String? {
        val reg = Aircraft.key(registration)
        fun fits(mark: String) = reg.length >= mark.length &&
            mark.indices.all { i -> if (mark[i] == '#') reg[i].isDigit() else reg[i] == mark[i] }
        return registrationPrefixes.entries.filter { (mark, _) ->
            when {
                '-' !in reg -> mark.replace("-", "").let { m -> fits(m) && (reg.length > m.length || '#' in m) }
                '-' in mark -> fits(mark)
                else -> fits("$mark-")
            }
        }.maxByOrNull { it.key.length }?.value
    }

    /**
     * The continent of [airport]: its country's, except that Russia east of the Urals (60° E) is Asia and the
     * European side of Istanbul (west of 29° E) is Europe. Null when the country is unknown.
     */
    fun continent(airport: Airport): String? = when {
        airport.country == "Russia" -> if (airport.lon > 60.0) "AS" else "EU"
        airport.country == "Turkey" -> if (airport.lon < 29.0) "EU" else "AS"
        else -> continents[airport.country]
    }

    /** The continent of a [country] as a whole (named as in airports.json): Russia's and Turkey's is Europe's. */
    fun continentOf(country: String): String? = continents[country]

    /** How many countries each continent has (by [continentOf]). */
    val countriesPerContinent: Map<String, Int> by lazy { continents.values.groupingBy { it }.eachCount() }

    /** Today's entry for [code], ignoring dates (or its most recent past one if the code has since moved on). */
    fun airport(code: String?): Airport? =
        code?.uppercase(Locale.ROOT)?.let { airports[it] ?: airportHistory[it]?.maxByOrNull { a -> a.validTo ?: 0L } }

    fun airline(code: String?): Airline? =
        code?.let { airlines[it.uppercase(Locale.ROOT)] }

    /** The entry [code] clearly referred to on [date] (UTC-midnight millis), or null if there is no clear record. */
    fun airportOn(code: String?, date: Long): Airport? = on(code, date, airports, airportHistory)

    fun airlineOn(code: String?, date: Long): Airline? = on(code, date, airlines, airlineHistory)

    /** Every airport, historical ones first, for matching map positions back to airports. */
    val allAirports: List<Airport> by lazy {
        (airportHistory.values.flatten() + airports.values).distinct()
    }

    /** Whether [text] is the city or the name of an airport (historical ones too), case aside ([nameKey]). */
    fun isPlaceName(text: String): Boolean = nameKey(text.trim()) in placeNames

    /** [allAirports]' cities and names by [nameKey]. */
    private val placeNames: Set<String> by lazy {
        HashSet<String>().also { out ->
            for (a in allAirports) {
                if (a.city.isNotBlank()) out += nameKey(a.city.trim())
                if (a.name.isNotBlank()) out += nameKey(a.name.trim())
            }
        }
    }

    /** Every airline, historical ones first, for offering those that flew on a flight's date. */
    val allAirlines: List<Airline> by lazy {
        (airlineHistory.values.flatten() + airlines.values).distinct()
    }

    /**
     * The names the airline of [record] went by: those of the records with both its codes whose periods follow one
     * another without a gap, back and forward from its own (a rename; a code passed on to another airline the same day
     * looks alike). Only its own name when it lacks either code, as codes alone don't tell such airlines apart.
     */
    fun airlineNames(record: Airline): Set<String> {
        if (record.iata.isEmpty() || record.icao.isEmpty()) return setOf(record.name)
        val line = allAirlines.filter { it.iata.equals(record.iata, ignoreCase = true) && it.icao.equals(record.icao, ignoreCase = true) }
        val chain = mutableSetOf(record)
        fun follow(next: (Airline) -> Airline?) {
            var at = record
            while (true) at = next(at)?.takeIf { chain.add(it) } ?: return
        }
        follow { at -> at.validFrom?.let { from -> line.firstOrNull { it.validTo == from } } }
        follow { at -> at.validTo?.let { to -> line.firstOrNull { it.validFrom == to } } }
        return chain.mapTo(mutableSetOf()) { it.name }
    }

    private fun <T : Dated> on(code: String?, date: Long, current: Map<String, T>, history: Map<String, List<T>>): T? {
        val key = code?.takeIf { it.isNotEmpty() }?.uppercase(Locale.ROOT) ?: return null
        return history[key]?.firstOrNull { it.validOn(date) } ?: current[key]?.takeIf { it.validOn(date) }
    }

    fun plane(code: String?): Plane? =
        code?.let { planes[it.uppercase(Locale.ROOT)] }

    fun airlineByName(name: String?): Airline? =
        name?.takeIf { it.isNotEmpty() }?.let { n -> airlinesByName[nameKey(n)] }

    /**
     * [airlines] by name, case aside ([nameKey]): for each name the first in [airlines]' order, the one a search through
     * them all found first.
     */
    private val airlinesByName: Map<String, Airline> by lazy {
        HashMap<String, Airline>().also { out -> for (a in airlines.values) out.putIfAbsent(nameKey(a.name), a) }
    }

    /**
     * The code (IATA, else ICAO) of the airline called [name], case and surrounding spaces aside: a current airline's
     * ([airlineByName]); else, for an earlier name, its code when the code's airline today is the same one renamed (it
     * took the code over the day that name ended, or [airlineNames] has both names). Null when neither.
     */
    fun airlineCodeByName(name: String): String? {
        val n = name.trim().takeIf { it.isNotEmpty() } ?: return null
        airlineByName(n)?.let { a -> return a.iata.ifEmpty { a.icao }.takeIf { it.isNotEmpty() }?.uppercase(Locale.ROOT) }
        for (old in allAirlinesByName[nameKey(n)].orEmpty()) {
            val code = old.iata.ifEmpty { old.icao }.takeIf { it.isNotEmpty() }?.uppercase(Locale.ROOT) ?: continue
            val now = airline(code) ?: continue
            if ((old.validTo != null && now.validFrom == old.validTo) || now.name in airlineNames(old)) return code
        }
        return null
    }

    /** [allAirlines] by name ([nameKey], surrounding spaces aside). */
    private val allAirlinesByName: Map<String, List<Airline>> by lazy { allAirlines.groupBy { nameKey(it.name.trim()) } }

    /**
     * The name the app's list of today's airlines gives [code] (one airline per code, IATA else ICAO, as the aircraft
     * editor and seat maps offer them); null for a code it doesn't have.
     */
    fun airlineListName(code: String): String? = airlineListNames[code.trim().uppercase(Locale.ROOT)]

    private val airlineListNames: Map<String, String> by lazy {
        HashMap<String, String>().also { out ->
            for (a in airlines.values) a.iata.ifEmpty { a.icao }.takeIf { it.isNotEmpty() }?.let { out.putIfAbsent(it.uppercase(Locale.ROOT), a.name) }
        }
    }

    /** The type named [name], case aside: the first in [planes]' order with that name (a type's name as the app gives it). */
    fun planeByName(name: String?): Plane? =
        name?.takeIf { it.isNotEmpty() }?.let { n -> planesByName[nameKey(n)] }

    /** [planes] by name, case aside ([nameKey]): for each name the first in [planes]' order. */
    private val planesByName: Map<String, Plane> by lazy {
        HashMap<String, Plane>().also { out -> for (p in planes.values) out.putIfAbsent(nameKey(p.name), p) }
    }

    companion object {
        @Volatile
        private var instance: ReferenceData? = null

        /** The reference data once read ([get]), else null. */
        fun loaded(): ReferenceData? = instance

        /**
         * [s] with each character as `String.equals(ignoreCase = true)` compares them (upper case, then that lower
         * case): two names are equal so exactly when their keys are.
         */
        internal fun nameKey(s: String): String {
            val out = CharArray(s.length)
            for (i in s.indices) out[i] = Character.toLowerCase(Character.toUpperCase(s[i]))
            return String(out)
        }

        /** Taken while the assets are read, so view models starting together read them once. */
        private val loading = Mutex()

        suspend fun get(context: Context): ReferenceData =
            instance ?: loading.withLock {
                instance ?: withContext(Dispatchers.IO) { load(context) }.also { instance = it }
            }

        /**
         * A text field, "" when missing or JSON null. Android's org.json returns the text "null" from optString for a
         * JSON null (the JVM library used in unit tests returns the fallback), which would make "null" an airport code.
         */
        private fun JSONObject.text(key: String): String = if (isNull(key)) "" else optString(key, "")

        /** Adds [item] under its non-empty codes: to [history] if it has an end date, else to [current]. */
        private fun <T : Dated> index(item: T, codes: List<String>, current: HashMap<String, T>, history: HashMap<String, MutableList<T>>) {
            for (code in codes.filter { it.isNotEmpty() }) {
                val key = code.uppercase(Locale.ROOT)
                if (item.validTo != null) history.getOrPut(key) { mutableListOf() } += item else current[key] = item
            }
        }

        /** When past periods overlap, the one that started most recently is the more specific record. */
        private fun <T : Dated> HashMap<String, MutableList<T>>.sortedByStart() =
            mapValues { (_, list) -> list.sortedByDescending { it.validFrom ?: Long.MIN_VALUE } }

        internal fun parseAirports(json: String): Map<String, Airport> = parseAirportsWithHistory(json).first

        internal fun parseAirportsWithHistory(json: String): Pair<Map<String, Airport>, Map<String, List<Airport>>> =
            parseAirportsWithHistory(StringReader(json))

        /**
         * airports.json read as it streams in, one airport at a time ([FlatJsonArray]): the 4 MB file is never one text
         * or one tree of JSON objects in memory.
         */
        internal fun parseAirportsWithHistory(json: Reader): Pair<Map<String, Airport>, Map<String, List<Airport>>> {
            val map = HashMap<String, Airport>()
            val history = HashMap<String, MutableList<Airport>>()
            FlatJsonArray(json).forEachObject { o ->
                val iata = o.text("iata")
                val icao = o.text("icao")
                if (iata.isEmpty() && icao.isEmpty()) return@forEachObject
                val a = Airport(
                    iata = iata,
                    icao = icao,
                    name = o.text("name"),
                    city = o.text("city"),
                    country = o.text("country"),
                    lat = o.number("latitude", 0.0),
                    lon = o.number("longitude", 0.0),
                    tz = o.text("tzDatabase"),
                    tzOffset = o.number("timezone", Double.NaN).takeIf { !it.isNaN() },
                    validFrom = o.dateMillis("validFrom"),
                    validTo = o.dateMillis("validTo"),
                )
                index(a, listOf(iata, icao), map, history)
            }
            return map to history.sortedByStart()
        }

        internal fun parseAirlines(json: String): Pair<Map<String, Airline>, Map<String, List<Airline>>> = parseAirlines(StringReader(json))

        /** airlines.json read as it streams in, as airports.json is ([parseAirportsWithHistory]). */
        internal fun parseAirlines(json: Reader): Pair<Map<String, Airline>, Map<String, List<Airline>>> {
            val map = HashMap<String, Airline>()
            val history = HashMap<String, MutableList<Airline>>()
            FlatJsonArray(json).forEachObject { o ->
                val iata = o.text("iata")
                val icao = o.text("icao")
                if (iata.isEmpty() && icao.isEmpty()) return@forEachObject
                val a = Airline(
                    iata = iata, icao = icao, name = o.text("name"),
                    validFrom = o.dateMillis("validFrom"), validTo = o.dateMillis("validTo"),
                )
                index(a, listOf(iata, icao), map, history)
            }
            return map to history.sortedByStart()
        }

        /** A text field of a streamed object, "" when missing or JSON null (as [JSONObject.text] has it). */
        private fun Map<String, Any?>.text(key: String): String = when (val v = this[key]) {
            null -> ""
            is String -> v
            else -> v.toString()
        }

        /** A number field of a streamed object, [fallback] when missing, null or not a number (as `optDouble`). */
        private fun Map<String, Any?>.number(key: String, fallback: Double): Double = when (val v = this[key]) {
            is FlatJsonArray.NumberLiteral -> try { v.literal.toDouble() } catch (e: NumberFormatException) { fallback }
            is String -> v.trim().toDoubleOrNull() ?: fallback
            else -> fallback
        }

        private fun Map<String, Any?>.dateMillis(key: String): Long? =
            text(key).takeIf { it.isNotEmpty() && it != "null" }
                ?.let { LocalDate.parse(it).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() }

        /**
         * Aircraft by IATA and ICAO type code. A code shared by several variants (A320: A320-100, A320-200, ACJ320;
         * B763: 767-300, 767-300ER, 767-300F) gets one default named after what the variants share ("Airbus A320",
         * "Boeing 767-300"), leaving out corporate versions; a name given by the user or a file is kept anyway (see
         * Enricher).
         */
        internal fun parsePlanes(json: String): Map<String, Plane> {
            val all = mutableListOf<Plane>()
            val arr = JSONArray(json)
            for (i in 0 until arr.length()) {
                val o: JSONObject = arr.getJSONObject(i)
                val iata = o.text("iata")
                val icao = o.text("icao")
                if (iata.isEmpty() && icao.isEmpty()) continue
                all += Plane(iata = iata, icao = icao, name = o.text("name"))
            }
            val map = HashMap<String, Plane>()
            for ((code, planes) in all.filter { it.iata.isNotEmpty() }.groupBy { it.iata.uppercase(Locale.ROOT) }) {
                map[code] = planes.first().copy(name = familyName(planes.map { it.name }) ?: planes.first().name)
            }
            for ((code, planes) in all.filter { it.icao.isNotEmpty() }.groupBy { it.icao.uppercase(Locale.ROOT) }) {
                map[code] = planes.first().copy(name = familyName(planes.map { it.name }) ?: planes.first().name)
            }
            return map
        }

        /** What several variant names share, cut at a word or dash ("Airbus A320-1…", "…-2…" → "Airbus A320"); null if nothing useful. */
        internal fun familyName(names: List<String>): String? {
            if (names.size < 2) return names.singleOrNull()
            val pool = names.filterNot { Regex("\\b(ACJ|BBJ)", RegexOption.IGNORE_CASE).containsMatchIn(it) }.ifEmpty { names }
            if (pool.size == 1) return pool.single()
            var prefix = pool.reduce { a, b -> a.commonPrefixWith(b) }
            if (prefix !in pool) { // cut back to a whole word unless it is one of the names itself
                val cut = prefix.indexOfLast { it == ' ' || it == '-' }
                prefix = if (pool.all { it.length == prefix.length || !it[prefix.length].isLetterOrDigit() }) prefix
                else if (cut > 0) prefix.substring(0, cut) else ""
            }
            prefix = prefix.trimEnd(' ', '-', '/')
            return prefix.takeIf { p -> p.any { it.isDigit() } }
        }

        private fun load(context: Context): ReferenceData {
            val (airports, airportHistory) = context.assets.open("airports.json").bufferedReader(Charsets.UTF_8).use { parseAirportsWithHistory(it) }
            val (airlines, airlineHistory) = context.assets.open("airlines.json").bufferedReader(Charsets.UTF_8).use { parseAirlines(it) }
            val planes = parsePlanes(readAsset(context, "planes.json"))
            val taxi = TaxiTimes.parse(readAsset(context, "taxi-times.json"))
            val continents = parseContinents(readAsset(context, "continents.json"))
            val prefixes = parseRegistrationPrefixes(readAsset(context, "registration-prefixes.json"))
            return ReferenceData(airports, airlines, planes, airportHistory, airlineHistory, taxi, continents, prefixes)
        }

        /** continents.json: {"countries": {"France": "EU", …}}. */
        internal fun parseContinents(json: String): Map<String, String> {
            val o = JSONObject(json).optJSONObject("countries") ?: return emptyMap()
            return o.keys().asSequence().associateWith { o.getString(it) }
        }

        /** registration-prefixes.json: {"prefixes": {"D": "Germany", "B-H": "Hong Kong", …}}. */
        internal fun parseRegistrationPrefixes(json: String): Map<String, String> {
            val o = JSONObject(json).optJSONObject("prefixes") ?: return emptyMap()
            return o.keys().asSequence().associateWith { o.getString(it) }
        }

        private fun readAsset(context: Context, name: String): String =
            context.assets.open(name).bufferedReader(Charsets.UTF_8).use { it.readText() }
    }
}

/**
 * A JSON array of objects read from [reader] as it streams in, one object at a time ([forEachObject]): each as its fields
 * by name, a text as a [String], a number as its [NumberLiteral], true and false as [Boolean], JSON null as null, and an
 * object or array in it as [NESTED] (not read). For the reference data's large files, which are such arrays: no text of
 * the whole file, no tree of JSON objects. Throws [JSONException] when the text isn't such an array.
 */
internal class FlatJsonArray(private val reader: Reader) {
    /** A number as written, read as `optDouble` would read it. */
    class NumberLiteral(val literal: String) {
        override fun toString() = literal
    }

    private val buffer = CharArray(64 * 1024)
    private var pos = 0
    private var end = 0
    private val text = StringBuilder()

    /** Calls [each] with every object's fields, in order; the map is [each]'s only while it runs. */
    fun forEachObject(each: (Map<String, Any?>) -> Unit) {
        val fields = HashMap<String, Any?>()
        expect('[')
        if (space() == ']'.code) {
            pos++
            return
        }
        while (true) {
            fields.clear()
            readObject(fields)
            each(fields)
            when (space()) {
                ','.code -> pos++
                ']'.code -> { pos++; return }
                else -> throw JSONException("Expected , or ] in the array")
            }
        }
    }

    /** The next character, or -1 at the end, without taking it. */
    private fun peek(): Int {
        if (pos == end) {
            val n = reader.read(buffer, 0, buffer.size)
            if (n <= 0) return -1
            pos = 0
            end = n
        }
        return buffer[pos].code
    }

    private fun take(): Int = peek().also { if (it >= 0) pos++ }

    /** Skips white space; the next character, not taken. */
    private fun space(): Int {
        while (true) {
            val c = peek()
            if (c == ' '.code || c == '\n'.code || c == '\r'.code || c == '\t'.code) pos++ else return c
        }
    }

    private fun expect(c: Char) {
        if (space() != c.code) throw JSONException("Expected $c")
        pos++
    }

    private fun readObject(into: HashMap<String, Any?>) {
        expect('{')
        if (space() == '}'.code) {
            pos++
            return
        }
        while (true) {
            if (space() != '"'.code) throw JSONException("Expected a name")
            pos++
            val name = readString()
            expect(':')
            into[name] = readValue()
            when (space()) {
                ','.code -> pos++
                '}'.code -> { pos++; return }
                else -> throw JSONException("Expected , or } in an object")
            }
        }
    }

    private fun readValue(): Any? = when (val c = space()) {
        '"'.code -> { pos++; readString() }
        '{'.code, '['.code -> { skipNested(); NESTED }
        't'.code -> word("true", true)
        'f'.code -> word("false", false)
        'n'.code -> word("null", null)
        else -> if (c == '-'.code || c in '0'.code..'9'.code) readNumber() else throw JSONException("Unexpected value")
    }

    private fun word(w: String, value: Any?): Any? {
        for (ch in w) if (take() != ch.code) throw JSONException("Expected $w")
        return value
    }

    private fun readNumber(): NumberLiteral {
        text.setLength(0)
        while (true) {
            val c = peek()
            if (c == '-'.code || c == '+'.code || c == '.'.code || c == 'e'.code || c == 'E'.code || c in '0'.code..'9'.code) {
                text.append(c.toChar())
                pos++
            } else return NumberLiteral(text.toString())
        }
    }

    /** A string's text, its opening quote taken already. */
    private fun readString(): String {
        text.setLength(0)
        while (true) {
            val c = take()
            when (c) {
                -1 -> throw JSONException("Unterminated string")
                '"'.code -> return text.toString()
                '\\'.code -> when (val e = take()) {
                    '"'.code, '\\'.code, '/'.code -> text.append(e.toChar())
                    'b'.code -> text.append('\b')
                    'f'.code -> text.append('\u000c')
                    'n'.code -> text.append('\n')
                    'r'.code -> text.append('\r')
                    't'.code -> text.append('\t')
                    'u'.code -> {
                        var v = 0
                        repeat(4) {
                            val h = take()
                            val d = Character.digit(h, 16)
                            if (h < 0 || d < 0) throw JSONException("Bad \\u escape")
                            v = v * 16 + d
                        }
                        text.append(v.toChar())
                    }
                    else -> throw JSONException("Bad escape")
                }
                else -> text.append(c.toChar())
            }
        }
    }

    /** Skips an object or array, strings in it too. */
    private fun skipNested() {
        var depth = 0
        while (true) {
            when (take()) {
                -1 -> throw JSONException("Unterminated value")
                '{'.code, '['.code -> depth++
                '}'.code, ']'.code -> if (--depth == 0) return
                '"'.code -> readString()
            }
        }
    }

    companion object {
        /** An object or array inside an object, not read. */
        val NESTED = Any()
    }
}
