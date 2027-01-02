package pl.u8cat.arctern.util

import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightTimes
import pl.u8cat.arctern.data.Payment
import pl.u8cat.arctern.data.PaymentBook
import pl.u8cat.arctern.data.ReferenceData
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

/**
 * Minimal RFC-4180-ish CSV reader/writer for import/export.
 */
object Csv {
    /** Flights read from a file, and the payment methods and payees their payments name (ids from 1). */
    data class Imported(val flights: List<Flight>, val book: PaymentBook = PaymentBook())

    /**
     * The flight date (the local date of the scheduled departure, as flight trackers show it), and every time in UTC
     * with its UTC date ("2026-05-27 08:55"), so a re-import needs no time zones. A local time still waiting for its
     * airport's time zone is written with its local date as "2026-05-27 10:55 local". Price and Price Currency hold
     * what the flight's payments cost in all, in the first payment's currency (empty when they can't be added up);
     * "Payment breakdown" lists each payment ([Payments.breakdown]); "Purchase Date" is when it was bought, the earliest
     * payment date ([Payments.boughtOn]).
     */
    fun serialize(
        flights: List<Flight>,
        book: PaymentBook = Payments.book,
        rates: ExchangeRates.History? = ExchangeRates.current,
        ref: ReferenceData? = ReferenceData.loaded(),
    ): String = buildString { serializeTo(this, flights, book, rates, ref) }

    /** [serialize], written to [sb] row by row (a backup's CSV part goes straight into the ZIP, never one text). */
    fun serializeTo(
        sb: Appendable,
        flights: List<Flight>,
        book: PaymentBook = Payments.book,
        rates: ExchangeRates.History? = ExchangeRates.current,
        ref: ReferenceData? = ReferenceData.loaded(),
    ) {
        sb.appendLine(
            "Flight Date,Flight Number,Airline,From,To,Aircraft,Seat,Class,Notes,Distance,Registration," +
                "Scheduled Dep Time (UTC),Scheduled Arr Time (UTC),Seat Type,Flight Reason," +
                "Actual Dep Time (UTC),Actual Arr Time (UTC),Takeoff Time (UTC),Landing Time (UTC)," +
                "Dep Terminal,Dep Gate,Dep Runway,Arr Terminal,Arr Gate,Arr Runway,Baggage Belt," +
                "Booking Reference,Price,Price Currency,Payment Breakdown,Purchase Date,Cancelled,Diverted To,Operating Airline,Operating Flight Number," +
                "Scheduled Times Estimated,Connection Flight,Data Source"
        )
        for (f in flights) {
            val total = Money.total(f, book, rates)?.takeIf { it.amount != null }
            val row = listOf(
                Format.iso(f.flightDate),
                f.flightNumber,
                airlineCell(f),
                Format.code(f.departureIata, f.departureIcao),
                Format.code(f.arrivalIata, f.arrivalIcao),
                aircraftCell(f, ref),
                f.seatNumber,
                f.cabinClass,
                f.notes,
                Math.round(f.distance).toString(),
                f.registration,
                timeCell(f, FlightTimes.Kind.SCHEDULED_DEPARTURE),
                timeCell(f, FlightTimes.Kind.SCHEDULED_ARRIVAL),
                f.seatType,
                f.flightReason,
                timeCell(f, FlightTimes.Kind.ACTUAL_DEPARTURE),
                timeCell(f, FlightTimes.Kind.ACTUAL_ARRIVAL),
                timeCell(f, FlightTimes.Kind.TAKEOFF),
                timeCell(f, FlightTimes.Kind.LANDING),
                f.depTerminal,
                f.depGate,
                f.depRunway,
                f.arrTerminal,
                f.arrGate,
                f.arrRunway,
                f.baggageBelt,
                f.bookingReference,
                total?.let { plainMoney(it.amount!!, it.currency) }.orEmpty(),
                total?.currency.orEmpty(),
                Payments.breakdown(f.payments, book),
                Payments.boughtOn(f.payments)?.let { Format.iso(it) }.orEmpty(),
                if (f.cancelled) "yes" else "",
                f.divertedTo,
                f.operatingAirlineCode.ifEmpty { f.operatingAirlineName },
                f.operatingFlightNumber,
                if (f.scheduledEstimated) "yes" else "",
                if (f.grouped) "yes" else "",
                f.dataSource,
            )
            sb.appendLine(row.joinToString(",") { field(it) })
        }
    }

    /** [amount] rounded to [currency]'s usual decimals, without trailing zeros: "925.97", "899". */
    private fun plainMoney(amount: Double, currency: String): String {
        val digits = runCatching { java.util.Currency.getInstance(currency).defaultFractionDigits }.getOrNull()?.takeIf { it >= 0 } ?: 2
        return java.math.BigDecimal.valueOf(amount).setScale(digits, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
    }

    private val UTC_DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US).withZone(ZoneOffset.UTC)

    /** A time in UTC with its UTC date, or a local time still waiting for its zone with its local date and "local". */
    private fun timeCell(f: Flight, kind: FlightTimes.Kind): String {
        FlightTimes.utc(f, kind)?.let { return UTC_DATE_TIME.format(Instant.ofEpochMilli(it)) }
        return FlightTimes.localWall(f, kind)?.let { UTC_DATE_TIME.format(Instant.ofEpochMilli(it)) + " local" }.orEmpty()
    }

    private fun field(value: String): String {
        if (value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
            return "\"" + value.replace("\"", "\"\"") + "\""
        }
        return value
    }

    /**
     * Parses CSV text into a list of [StringArray]. Handles quoted fields: a quote opens one only at a field's start
     * (after spaces at most), as in RFC 4180; elsewhere it is part of the text (`17" screen`), so a stray quote can't
     * swallow the rows after it.
     */
    fun parse(raw: String): List<List<String>> {
        val text = raw.removePrefix("\uFEFF") // a byte-order mark, as spreadsheet apps write it
        val rows = mutableListOf<List<String>>()
        val current = mutableListOf<String>()
        val sb = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                inQuotes -> {
                    when {
                        c == '"' && i + 1 < text.length && text[i + 1] == '"' -> {
                            sb.append('"'); i++
                        }
                        c == '"' -> inQuotes = false
                        else -> sb.append(c)
                    }
                }
                c == '"' && sb.isBlank() -> inQuotes = true
                c == ',' -> {
                    current.add(sb.toString()); sb.setLength(0)
                }
                c == '\n' || c == '\r' -> {
                    if (c == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
                    current.add(sb.toString()); sb.setLength(0)
                    if (current.any { it.isNotEmpty() }) rows.add(current.toList())
                    current.clear()
                }
                else -> sb.append(c)
            }
            i++
        }
        if (sb.isNotEmpty() || current.isNotEmpty()) {
            current.add(sb.toString())
            if (current.any { it.isNotEmpty() }) rows.add(current.toList())
        }
        return rows
    }

    fun toJson(flights: List<Flight>, book: PaymentBook = Payments.book, rates: ExchangeRates.History? = ExchangeRates.current): String {
        val sb = StringBuilder()
        sb.append("[\n")
        flights.forEachIndexed { index, f ->
            sb.append("  {")
            sb.append("\"id\":\"").append(esc(f.id)).append("\"")
            sb.append(",\"flightDate\":\"").append(Format.iso(f.flightDate)).append("\"")
            sb.append(",\"flightNumber\":\"").append(esc(f.flightNumber)).append("\"")
            sb.append(",\"airlineIata\":\"").append(esc(f.airlineIata)).append("\"")
            sb.append(",\"airlineName\":\"").append(esc(f.airlineName)).append("\"")
            sb.append(",\"departureIata\":\"").append(esc(f.departureIata)).append("\"")
            sb.append(",\"arrivalIata\":\"").append(esc(f.arrivalIata)).append("\"")
            sb.append(",\"aircraftType\":\"").append(esc(f.aircraftType)).append("\"")
            sb.append(",\"seatNumber\":\"").append(esc(f.seatNumber)).append("\"")
            sb.append(",\"cabinClass\":\"").append(esc(f.cabinClass)).append("\"")
            sb.append(",\"seatType\":\"").append(esc(f.seatType)).append("\"")
            sb.append(",\"flightReason\":\"").append(esc(f.flightReason)).append("\"")
            sb.append(",\"notes\":\"").append(esc(f.notes)).append("\"")
            sb.append(",\"distance\":").append(f.distance)
            sb.append(",\"depTimeUtc\":").append(jsonString(f.depUtc?.let { Instant.ofEpochMilli(it).toString() }))
            sb.append(",\"arrTimeUtc\":").append(jsonString(f.arrUtc?.let { Instant.ofEpochMilli(it).toString() }))
            // local dates and times still waiting for the airport's time zone
            fun local(kind: FlightTimes.Kind) = jsonString(FlightTimes.localWall(f, kind)?.let { UTC_DATE_TIME.format(Instant.ofEpochMilli(it)) })
            sb.append(",\"depTimeLocal\":").append(local(FlightTimes.Kind.SCHEDULED_DEPARTURE))
            sb.append(",\"arrTimeLocal\":").append(local(FlightTimes.Kind.SCHEDULED_ARRIVAL))
            fun iso(u: Long?) = jsonString(u?.let { Instant.ofEpochMilli(it).toString() })
            sb.append(",\"actualDepTimeUtc\":").append(iso(f.actualDepUtc))
            sb.append(",\"actualArrTimeUtc\":").append(iso(f.actualArrUtc))
            sb.append(",\"takeoffTimeUtc\":").append(iso(f.takeoffUtc))
            sb.append(",\"landingTimeUtc\":").append(iso(f.landingUtc))
            for ((key, value) in listOf(
                "depTerminal" to f.depTerminal, "depGate" to f.depGate, "depRunway" to f.depRunway,
                "arrTerminal" to f.arrTerminal, "arrGate" to f.arrGate, "arrRunway" to f.arrRunway,
                "baggageBelt" to f.baggageBelt, "bookingReference" to f.bookingReference, "divertedTo" to f.divertedTo,
                "operatingAirline" to f.operatingAirlineCode.ifEmpty { f.operatingAirlineName },
                "operatingFlightNumber" to f.operatingFlightNumber,
            )) sb.append(",\"").append(key).append("\":\"").append(esc(value)).append("\"")
            val total = Money.total(f, book, rates)?.takeIf { it.amount != null }
            sb.append(",\"price\":").append(total?.let { plainMoney(it.amount!!, it.currency) } ?: "null")
            sb.append(",\"priceCurrency\":\"").append(esc(total?.currency.orEmpty())).append("\"")
            sb.append(",\"paymentBreakdown\":\"").append(esc(Payments.breakdown(f.payments, book))).append("\"")
            sb.append(",\"purchaseDate\":").append(jsonString(Payments.boughtOn(f.payments)?.let { Format.iso(it) }))
            sb.append(",\"cancelled\":").append(f.cancelled)
            sb.append(",\"scheduledTimesEstimated\":").append(f.scheduledEstimated)
            sb.append(",\"connectionFlight\":").append(f.grouped)
            sb.append("}")
            if (index < flights.size - 1) sb.append(",")
            sb.append("\n")
        }
        sb.append("]")
        return sb.toString()
    }

    private fun jsonString(s: String?): String = if (s == null) "null" else "\"" + esc(s) + "\""

    /** A JSON string's content (RFC 8259): quotes, backslashes and every control character escaped. */
    private fun esc(s: String): String = buildString {
        for (c in s) when (c) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            '\b' -> append("\\b")
            '\u000C' -> append("\\f")
            else -> if (c < ' ') append("\\u").append(c.code.toString(16).padStart(4, '0')) else append(c)
        }
    }

    /**
     * Exports the serialized CSV to a file and returns the File.
     */
    fun writeToFile(dir: File, name: String, content: String): File {
        val file = File(dir, name)
        file.writeText(content)
        return file
    }

    /**
     * Extracts a code from a variety of formats:
     *   "LYS", "GKA/AYGA", "Name (LYS/LFLL)", "LYON / LYON SAINT-EXUPERY (LYS/LFLL)",
     *   "LYS · Lyon (France)", "Montreal (YUL)", "A21N", "AC", "W6"
     * @param minLen minimum code length (airlines use 2, airports/aircraft use 3)
     * @param maxLen maximum code length (airlines use 3, others 4)
     */
    fun extractCode(value: String, minLen: Int = 3, maxLen: Int = 4): String {
        val v = value.trim()
        if (v.isEmpty()) return ""
        val isCode = { s: String -> s.length in minLen..maxLen && s.all { it.isLetterOrDigit() } }

        // 1. bare code
        if (isCode(v)) return v.uppercase()

        // 2. parenthesized code groups, e.g. "Name (LYS/LFLL)" or "Name (221)"
        for (m in PARENTHESIZED.findAll(v)) {
            val inner = m.groupValues[1].trim()
            for (part in inner.split('/', '·')) {
                val code = part.trim()
                if (isCode(code)) return code.uppercase()
            }
        }

        // 3. leading code before a separator, e.g. "LYS · Lyon" or "LYS/LFLL"
        val head = v.split(CODE_SEPARATOR).firstOrNull()?.trim()
        if (head != null && isCode(head)) return head.uppercase()

        // 4. first token of a slash pair, e.g. "GKA/AYGA"
        val slashed = v.split('/').firstOrNull()?.trim()
        if (slashed != null && isCode(slashed)) return slashed.uppercase()

        return ""
    }

    /**
     * An airline's code in [value]: 2 (IATA) or 3 (ICAO) characters, as the flight form reads it; "" when there is
     * none, so a short name ("Azul", "Wizz", "Jet2") stays a name.
     */
    fun airlineCodeOf(value: String): String = extractCode(value, minLen = 2, maxLen = 3)

    /** The longest duration a cell is read as, in minutes (a week): no flight is longer, and larger numbers overflow. */
    private const val MAX_DURATION_MINUTES = 7 * 24 * 60L

    /**
     * Parses a duration value into minutes. Accepts "2:30", "2:30:00", "2h 30m", or a bare number (minutes). 0 when
     * it isn't one, or is negative or longer than [MAX_DURATION_MINUTES].
     */
    fun parseDurationMinutes(value: String): Int {
        val v = value.trim().lowercase()
        if (v.isEmpty()) return 0
        // Digits too many for a number are no duration either (a damaged or hostile file must not crash the import).
        fun minutes(hours: String?, mins: String?): Int {
            val h = hours?.let { it.toLongOrNull() ?: return 0 } ?: 0L
            val m = mins?.let { it.toLongOrNull() ?: return 0 } ?: 0L
            if (h > MAX_DURATION_MINUTES || m > MAX_DURATION_MINUTES) return 0
            return (h * 60 + m).takeIf { it <= MAX_DURATION_MINUTES }?.toInt() ?: 0
        }
        val hm = HOURS_MINUTES.find(v)
        if (hm != null) return minutes(hm.groupValues[1], hm.groupValues[2])
        val hours = HOURS.find(v)
        val mins = MINUTES.find(v)
        if (hours != null || mins != null) return minutes(hours?.groupValues?.get(1), mins?.groupValues?.get(1))
        return v.toDoubleOrNull()?.takeIf { it in 0.0..MAX_DURATION_MINUTES.toDouble() }?.toInt() ?: 0
    }

    /**
     * Parses a time-of-day "HH:MM" or "HH:MM:SS" into (hour, minute), or null.
     */
    fun parseTimeOfDay(value: String): Pair<Int, Int>? {
        val m = TIME_OF_DAY.find(value.trim())
        if (m == null) return null
        val h = m.groupValues[1].toInt()
        val min = m.groupValues[2].toInt()
        if (h in 0..23 && min in 0..59) return h to min
        return null
    }

    /**
     * The Aircraft cell: the type's name, with its code after it in brackets as Flightradar24 writes it ("Boeing
     * 767-300ER (B763)") when the name alone wouldn't be read back as that type ([aircraftOf]); the code alone without a
     * name.
     */
    private fun aircraftCell(f: Flight, ref: ReferenceData?): String {
        val name = f.aircraftName.trim()
        val type = f.aircraftType.trim()
        if (name.isEmpty() || type.isEmpty()) return name.ifEmpty { type }
        return if (aircraftOf(name, ref).first.equals(type, ignoreCase = true)) name else "$name ($type)"
    }

    /**
     * The Airline cell: "Hong Kong Express Airways (UO/HKE)", as Flightradar24 writes it, so the codes come back on
     * import; just the name (or code) when the ICAO code isn't known.
     */
    private fun airlineCell(f: Flight): String {
        val name = f.airlineName.ifEmpty { f.airlineIata }
        return if (f.airlineIcao.length == 3) "$name (${f.airlineIata}/${f.airlineIcao})".trim() else name
    }

    private val FR24_AIRLINE = Regex("""^(.*?)\s*\(([0-9A-Z]{0,2})/([A-Z]{3})\)$""")

    // Made once: they are used for cells of every row of a file (and on each key typed in the flight form).
    private val PARENTHESIZED = Regex("\\(([^)]*)\\)")
    private val CODE_SEPARATOR = Regex("\\s*(/|·)\\s*")
    private val HOURS_MINUTES = Regex("(\\d+):(\\d{1,2})")
    private val HOURS = Regex("(\\d+)\\s*h")
    private val MINUTES = Regex("(\\d+)\\s*m")
    private val TIME_OF_DAY = Regex("(\\d{1,2}):(\\d{1,2})")
    private val AM_PM = Regex("""\s*([AaPp])\.?\s*[Mm]\.?$""")

    /** Trailing "(IATA/ICAO)" of a Flightradar24 airport cell. */
    private val AIRPORT_CODES = Regex("""\(([A-Z0-9]{3})/([A-Z0-9]{4})\)\s*$""")

    /**
     * The name written before the "(code…)" group, e.g. "Boeing 737" from "Boeing 737 (B73X)"; "" when [raw] is just
     * codes. Kept only as a fallback: Enricher prefers the reference data's name for the flight's date, since
     * exported names are often outdated.
     */
    private fun nameBeforeCode(raw: String, code: String): String {
        val v = raw.trim()
        if (code.isEmpty()) return v
        val i = v.indexOf("($code", ignoreCase = true)
        return if (i > 0) v.substring(0, i).trim() else ""
    }

    /**
     * An Aircraft cell's type code and name. A cell that is a type's whole name as the app names it ([ref]'s
     * [ReferenceData.planeByName], case aside) is that type, its ICAO code (else IATA) and the cell as its name, so a
     * name holding a code-like part in brackets ("Boeing BBJ (737)", B73J) comes back as the type it was written for;
     * else a code in its last brackets ([TRAILING_TYPE]) is the type and the text before it the name; else the code in it
     * ([extractCode], 2 to 4 characters) is the type and the text before the code the name.
     */
    internal fun aircraftOf(raw: String, ref: ReferenceData?): Pair<String, String> {
        val cell = raw.trim()
        ref?.planeByName(cell)?.let { p -> p.icao.ifEmpty { p.iata }.takeIf { it.isNotEmpty() }?.let { return it.uppercase(Locale.ROOT) to cell } }
        TRAILING_TYPE.find(cell)?.let { m ->
            val code = m.groupValues[2].uppercase(Locale.ROOT)
            if (code.length <= 4 || ref?.plane(code) != null) return code to m.groupValues[1].trim()
        }
        val code = extractCode(raw, 2)
        return code to nameBeforeCode(raw, code)
    }

    /**
     * "Name (CODE)", a type code in the last brackets, as the export writes a name and code: 2–4 letters or digits, or
     * a longer code [ReferenceData.plane] knows ("P2012").
     */
    private val TRAILING_TYPE = Regex("""^(.*?)\s*\(([A-Za-z0-9]{2,8})\)$""")

    /** Flightradar24 exports a missing airline as "(/)" and a missing aircraft as "()". */
    private fun missingIfPlaceholder(value: String): String =
        if (value.any { it.isLetterOrDigit() }) value else ""

    private val HEADER_ALIASES = mapOf(
        "date" to "date",
        "flight date" to "date",
        "flight date (utc)" to "date",
        "departure date" to "date",
        "departure date (utc)" to "date",
        "origin" to "from",
        "destination" to "to",
        "departure_time" to "depTime",
        "arrival_time" to "arrTime",
        "flight number" to "flightNumber",
        "number" to "flightNumber",
        "flight" to "flightNumber",
        "flight no" to "flightNumber",
        "flight no." to "flightNumber",
        "airline" to "airline",
        "from" to "from",
        "departure" to "from",
        "to" to "to",
        "arrival" to "to",
        "aircraft" to "aircraft",
        "aircraft type" to "aircraft",
        "type" to "aircraft",
        "registration" to "registration",
        "reg" to "registration",
        "seat" to "seat",
        "seat number" to "seat",
        "class" to "cabinClass",
        "cabin class" to "cabinClass",
        "flight class" to "cabinClass",
        "seat type" to "seatType",
        "flight reason" to "flightReason",
        "reason" to "flightReason",
        "notes" to "notes",
        "note" to "notes",
        "distance" to "distance",
        "duration" to "duration",
        "flight time" to "duration",
        "duration (min)" to "duration",
        "dep time" to "depTime",
        "departure time" to "depTime",
        "time out" to "depTime",
        "arr time" to "arrTime",
        "arrival time" to "arrTime",
        "time in" to "arrTime",
        "dep time (utc)" to "depTimeUtc",
        "departure time (utc)" to "depTimeUtc",
        "arr time (utc)" to "arrTimeUtc",
        "arrival time (utc)" to "arrTimeUtc",
        "scheduled dep time (utc)" to "depTimeUtc",
        "scheduled arr time (utc)" to "arrTimeUtc",
        "scheduled dep time" to "depTime",
        "scheduled arr time" to "arrTime",
        "gate departure (scheduled)" to "depTime",
        "gate arrival (scheduled)" to "arrTime",
        "actual dep time (utc)" to "actualDepTimeUtc",
        "actual arr time (utc)" to "actualArrTimeUtc",
        "takeoff time (utc)" to "takeoffTimeUtc",
        "landing time (utc)" to "landingTimeUtc",
        "actual dep time" to "actualDepTime",
        "actual departure" to "actualDepTime",
        "gate departure (actual)" to "actualDepTime",
        "actual arr time" to "actualArrTime",
        "actual arrival" to "actualArrTime",
        "gate arrival (actual)" to "actualArrTime",
        "takeoff time" to "takeoffTime",
        "takeoff" to "takeoffTime",
        "take off (actual)" to "takeoffTime",
        "landing time" to "landingTime",
        "landing" to "landingTime",
        "landing (actual)" to "landingTime",
        "dep terminal" to "depTerminal",
        "departure terminal" to "depTerminal",
        "dep gate" to "depGate",
        "departure gate" to "depGate",
        "dep runway" to "depRunway",
        "departure runway" to "depRunway",
        "arr terminal" to "arrTerminal",
        "arrival terminal" to "arrTerminal",
        "arr gate" to "arrGate",
        "arrival gate" to "arrGate",
        "arr runway" to "arrRunway",
        "arrival runway" to "arrRunway",
        "baggage belt" to "baggageBelt",
        "baggage claim" to "baggageBelt",
        "booking reference" to "booking",
        "booking code" to "booking",
        "pnr" to "booking",
        "price" to "price",
        "ticket price" to "price",
        "fare" to "price",
        "cost" to "price",
        "price currency" to "currency",
        "payment breakdown" to "payments",
        "payments" to "payments",
        "currency" to "currency",
        "purchase date" to "purchaseDate",
        "purchased" to "purchaseDate",
        "booking date" to "purchaseDate",
        "booked on" to "purchaseDate",
        "date booked" to "purchaseDate",
        "cancelled" to "cancelled",
        "canceled" to "cancelled",
        "diverted to" to "divertedTo",
        "operating airline" to "operatingAirline",
        "operated by" to "operatingAirline",
        "operating flight number" to "operatingFlightNumber",
        "arrival date" to "arrDate",
        "arr date" to "arrDate",
        "arrival_date" to "arrDate",
        "arrival date (utc)" to "arrDate",
        "scheduled times estimated" to "estimated",
        "times estimated" to "estimated",
        "estimated" to "estimated",
        "connection flight" to "connection",
        "connecting flight" to "connection",
        "connection" to "connection",
        "grouped" to "connection",
        "data source" to "dataSource",
        "data sources" to "dataSource",
    )

    private fun truthy(value: String) = value.trim().lowercase(Locale.ROOT) in setOf("yes", "y", "true", "1", "x", "cancelled", "canceled")

    /**
     * True when the file has a column saying which flights are connections (Arctern's own export does). Otherwise the
     * importer sets [Flight.grouped] by the connection rule (see [Groups]).
     */
    fun declaresConnections(text: String): Boolean {
        val header = text.lineSequence().firstOrNull { it.isNotBlank() } ?: return false
        return parse(header).firstOrNull().orEmpty().any { HEADER_ALIASES[it.trim().lowercase()] == "connection" }
    }

    /** True when the file's time columns say they are UTC (as Arctern's own export does). */
    fun declaresUtc(text: String): Boolean {
        val header = text.lineSequence().firstOrNull { it.isNotBlank() } ?: return false
        return parse(header).firstOrNull().orEmpty().any { HEADER_ALIASES[it.trim().lowercase()]?.endsWith("Utc") == true }
    }

    /**
     * One time cell: a wall clock in UTC or local time; an exact UTC instant when a UTC cell has a date; a local cell's
     * date (UTC-midnight millis) when it has one.
     */
    private class TimeCell(val hour: Int, val minute: Int, val utc: Boolean, val instant: Long? = null, val date: Long? = null)

    private val DATE_TIME = Regex("""^(\d{4}-\d{2}-\d{2})[T ](\d{1,2}):(\d{2})(?::\d{2}(?:\.\d+)?)?\s*(Z|[+-]\d{2}(?::?\d{2})?)?$""")

    /** Minutes east of UTC of an ISO 8601 offset: "Z", "+02:00", "+0200" or "+02"; null for none or a malformed one. */
    private fun offsetMinutes(offset: String): Int? {
        if (offset.isEmpty()) return null
        if (offset == "Z") return 0
        val digits = offset.drop(1).replace(":", "")
        val h = digits.take(2).toIntOrNull() ?: return null
        val m = if (digits.length > 2) digits.drop(2).toIntOrNull() ?: return null else 0
        if (h > 18 || m > 59) return null
        return (if (offset[0] == '-') -1 else 1) * (h * 60 + m)
    }

    /**
     * Reads a time cell. A cell ending in "local" is always local time; one with a date and a UTC offset ("Z",
     * "+02:00") is that exact instant; otherwise the cell is UTC when its column says so or the user chose UTC for the
     * file. A date in the cell is kept.
     */
    private fun parseTimeCell(raw: String, utc: Boolean): TimeCell? {
        var v = raw.trim()
        val local = v.endsWith("local", ignoreCase = true)
        if (local) v = v.dropLast(5).trim()
        // A 12-hour clock: "8:55 PM", "08:55 a.m."
        val half = AM_PM.find(v)
        if (half != null) v = v.substring(0, half.range.first).trim()
        val pm = half?.groupValues?.get(1)?.equals("p", ignoreCase = true)
        fun hour(h: Int): Int = when (pm) {
            null -> h
            else -> if (h in 1..12) h % 12 + (if (pm) 12 else 0) else -1
        }
        DATE_TIME.find(v)?.let { m ->
            val day = Format.parseIso(m.groupValues[1]) ?: return null
            val h = hour(m.groupValues[2].toInt())
            val min = m.groupValues[3].toInt()
            if (h !in 0..23 || min !in 0..59) return null
            val offset = m.groupValues[4]
            val east = offsetMinutes(offset)
            if (offset.isNotEmpty() && east == null) return null
            if (local || (east == null && !utc)) return TimeCell(h, min, utc = false, date = day)
            val instant = FlightTimes.utcOnFlightDate(day, h, min) - (east ?: 0) * 60_000L
            val clock = Math.floorMod(instant / 60_000L, 1440L).toInt()
            return TimeCell(clock / 60, clock % 60, utc = true, instant = instant)
        }
        val (h, m) = parseTimeOfDay(v)?.let { (h, m) -> hour(h) to m }?.takeIf { it.first >= 0 } ?: return null
        return TimeCell(h, m, utc && !local)
    }

    /**
     * Parses CSV text into Flight objects. Header-aware (matches our export format
     * and the web app's export), falling back to positional columns when needed.
     */
    /**
     * Only the flights of [read]: their payments' methods and payees are the file's own ids, so they must not be
     * saved like this (importing goes through [read] and FlightRepository.adopt).
     */
    fun parseFlights(text: String, timesAreUtc: Boolean = false, ref: ReferenceData? = ReferenceData.loaded()): List<Flight> =
        read(text, timesAreUtc, ref).flights

    /**
     * The flights in a CSV file, with the payment methods and payees their payments name. [ref] knows the aircraft
     * types' names ([aircraftOf]).
     */
    fun read(text: String, timesAreUtc: Boolean = false, ref: ReferenceData? = ReferenceData.loaded()): Imported {
        val rows = parse(text)
        if (rows.isEmpty()) return Imported(emptyList())
        val fileBook = Payments.FileBook()

        var start = 0
        var colDate = 0
        var colNumber = 1
        var colAirline = 2
        var colFrom = 3
        var colTo = 4
        var colAircraft = 5
        var colSeat = 6
        var colClass = 7
        var colNotes = 8
        var colDistance = 9
        var colDuration = -1
        var colDepTime = -1
        var colArrTime = -1
        var depTimeIsUtc = timesAreUtc
        var arrTimeIsUtc = timesAreUtc
        var colRegistration = -1
        var colSeatType = -1
        var colReason = -1
        // actual departure, actual arrival, takeoff, landing: column and whether it holds UTC
        val colExtraTime = IntArray(4) { -1 }
        val extraTimeIsUtc = BooleanArray(4) { timesAreUtc }
        val extra = mutableMapOf<String, Int>()

        // Detect header row
        if (rows[0].any { HEADER_ALIASES.containsKey(it.trim().lowercase()) }) {
            start = 1
            val map = mutableMapOf<String, Int>()
            rows[0].forEachIndexed { i, h -> map[HEADER_ALIASES[h.trim().lowercase()] ?: ""] = i }
            fun col(name: String) = map[name] ?: -1
            // With a header, a column is found by its name only: a column the file doesn't have stays empty.
            colDate = col("date")
            colNumber = col("flightNumber")
            colAirline = col("airline")
            colFrom = col("from")
            colTo = col("to")
            colAircraft = col("aircraft")
            colSeat = col("seat")
            colClass = col("cabinClass")
            colNotes = col("notes")
            colDistance = col("distance")
            colDuration = col("duration")
            colDepTime = col("depTime")
            colArrTime = col("arrTime")
            if (col("depTimeUtc") >= 0) {
                colDepTime = col("depTimeUtc")
                depTimeIsUtc = true
            }
            if (col("arrTimeUtc") >= 0) {
                colArrTime = col("arrTimeUtc")
                arrTimeIsUtc = true
            }
            colRegistration = col("registration")
            colSeatType = col("seatType")
            colReason = col("flightReason")
            listOf("actualDepTime", "actualArrTime", "takeoffTime", "landingTime").forEachIndexed { k, key ->
                colExtraTime[k] = col(key)
                if (col(key + "Utc") >= 0) {
                    colExtraTime[k] = col(key + "Utc")
                    extraTimeIsUtc[k] = true
                }
            }
            for (key in listOf("depTerminal", "depGate", "depRunway", "arrTerminal", "arrGate", "arrRunway", "baggageBelt",
                "booking", "price", "currency", "payments", "purchaseDate", "cancelled", "divertedTo", "operatingAirline", "operatingFlightNumber",
                "estimated", "arrDate", "connection", "dataSource")) {
                extra[key] = col(key)
            }
        }

        val out = mutableListOf<Flight>()
        for (i in start until rows.size) {
            val r = rows[i]
            if (r.size < 2) continue
            val get = { idx: Int -> if (idx in 0 until r.size) r[idx].trim() else "" }
            val date = Format.parseIso(get(colDate)) ?: continue
            val fromRaw = get(colFrom)
            val toRaw = get(colTo)
            val dep = extractCode(fromRaw)
            val arr = extractCode(toRaw)
            if (dep.isEmpty() || arr.isEmpty()) continue
            // "City / Airport name (IATA/ICAO)" in Flightradar24 exports
            fun icaoOf(raw: String, iata: String) =
                AIRPORT_CODES.find(raw)?.takeIf { it.groupValues[1] == iata }?.groupValues?.get(2) ?: ""
            fun cityOf(label: String) = if (" / " in label) label.substringBefore(" / ").trim() else ""
            fun nameOf(label: String) = if (" / " in label) label.substringAfter(" / ").trim() else label
            val depLabel = nameBeforeCode(fromRaw, dep)
            val arrLabel = nameBeforeCode(toRaw, arr)
            val airlineRaw = missingIfPlaceholder(get(colAirline))
            val aircraftRaw = missingIfPlaceholder(get(colAircraft))
            val fr24Airline = FR24_AIRLINE.find(airlineRaw.trim())
            // IATA can be 2 chars (AC, W6); 4 or more is a name, as the export writes a name ("Azul")
            val airlineCode = fr24Airline?.groupValues?.get(2) ?: airlineCodeOf(airlineRaw)
            val airlineIcao = fr24Airline?.groupValues?.get(3) ?: ""
            val airlineName = fr24Airline?.groupValues?.get(1)?.trim() ?: nameBeforeCode(airlineRaw, airlineCode)
            val (aircraftCode, aircraftName) = aircraftOf(aircraftRaw, ref)
            val durationMinutes = if (colDuration >= 0) parseDurationMinutes(get(colDuration)) else 0
            val depTime = if (colDepTime >= 0) parseTimeCell(get(colDepTime), depTimeIsUtc) else null
            val arrTime = if (colArrTime >= 0) parseTimeCell(get(colArrTime), arrTimeIsUtc) else null
            val extraTimes = (0 until 4).map { k -> if (colExtraTime[k] >= 0) parseTimeCell(get(colExtraTime[k]), extraTimeIsUtc[k]) else null }
            val cells = listOf(depTime, arrTime) + extraTimes // in FlightTimes.Clocks/Instants order
            // UTC cells with a date are exact; UTC clocks are placed relative to each other and the flight date
            // (FlightTimes.place). Local clocks wait until FlightTimes.resolve knows the airports' time zones.
            fun exact(i: Int) = cells[i]?.instant
            fun utcClock(i: Int) = cells[i]?.takeIf { it.utc && it.instant == null }?.let { it.hour * 60 + it.minute }
            fun extraField(key: String) = extra[key]?.takeIf { it >= 0 }?.let { get(it) }.orEmpty()
            val arrDate = Format.parseIso(extraField("arrDate")) // older files: the arrival's date, for times without one
            val placed = FlightTimes.placeUtc(
                date,
                FlightTimes.Clocks(utcClock(0), utcClock(1), utcClock(2), utcClock(3), utcClock(4), utcClock(5),
                    arrDate?.let { ((it - date) / 86_400_000L).toInt() }),
                FlightTimes.Instants(exact(0), exact(1), exact(2), exact(3), exact(4), exact(5)),
            )
            val depLocal = depTime?.takeIf { !it.utc }
            val arrLocal = arrTime?.takeIf { !it.utc }
            // The flight date is the file's date column, an anchor; a local departure cell with a date of its own keeps it
            // as the departure's date (depLocalDate).
            val flightDate = date
            // Local actual times and takeoff/landing keep their date; one without a date gets it from the local
            // scheduled times and the flight date by the usual rules, reckoned in wall-clock time.
            fun localWall(i: Int) = cells[i]?.takeIf { !it.utc && it.date != null }?.let { FlightTimes.wall(it.date!!, it.hour * 60 + it.minute) }
            fun localUndated(i: Int) = cells[i]?.takeIf { !it.utc && it.date == null }?.let { it.hour * 60 + it.minute }
            val walls = FlightTimes.placeUtc(
                flightDate,
                FlightTimes.Clocks(localUndated(0), localUndated(1), localUndated(2), localUndated(3), localUndated(4), localUndated(5),
                    arrDate?.let { ((it - flightDate) / 86_400_000L).toInt() }),
                FlightTimes.Instants(localWall(0), localWall(1), localWall(2), localWall(3), localWall(4), localWall(5)),
            )
            val operatingRaw = missingIfPlaceholder(extraField("operatingAirline"))
            val price = Format.parsePrice(extraField("price"))?.takeIf { it.first.isFinite() } // not hundreds of digits
            // How it was paid: the breakdown when the file has one (its Price is the total it makes, its Purchase Date
            // the earliest of its dates), else the price, paid on the purchase date.
            val breakdown = extraField("payments")
            val payments = if (breakdown.isNotBlank()) Payments.parseBreakdown(breakdown, fileBook)
            else price?.let {
                listOf(Payment(it.first, extraField("currency").trim().uppercase(Locale.ROOT).ifEmpty { it.second },
                    date = Format.parseIso(extraField("purchaseDate").trim().take(10))))
            }.orEmpty()
            val operatingFr24 = FR24_AIRLINE.find(operatingRaw)
            val operatingCode = operatingFr24?.groupValues?.get(2)?.ifEmpty { operatingFr24.groupValues[3] } ?: airlineCodeOf(operatingRaw)
            out += Flight(
                id = UUID.randomUUID().toString(),
                flightDate = flightDate,
                flightNumber = get(colNumber),
                airlineIata = airlineCode,
                airlineIcao = airlineIcao,
                airlineName = airlineName,
                departureIata = dep,
                departureIcao = icaoOf(fromRaw, dep),
                departureName = nameOf(depLabel),
                departureCity = cityOf(depLabel),
                arrivalIata = arr,
                arrivalIcao = icaoOf(toRaw, arr),
                arrivalName = nameOf(arrLabel),
                arrivalCity = cityOf(arrLabel),
                aircraftType = aircraftCode,
                aircraftName = aircraftName,
                registration = get(colRegistration),
                seatNumber = get(colSeat),
                cabinClass = get(colClass),
                seatType = get(colSeatType),
                flightReason = get(colReason),
                notes = get(colNotes),
                // Only a finite number: "NaN", "Infinity" and "1e999" are read by toDoubleOrNull too.
                distance = get(colDistance).toDoubleOrNull()?.takeIf { it.isFinite() } ?: 0.0,
                durationMinutes = durationMinutes,
                depHour = depLocal?.hour ?: -1,
                depMinute = depLocal?.minute ?: 0,
                arrHour = arrLocal?.hour ?: -1,
                arrMinute = arrLocal?.minute ?: 0,
                depUtc = placed.schedDep,
                arrUtc = placed.schedArr,
                actualDepUtc = placed.actualDep,
                actualArrUtc = placed.actualArr,
                takeoffUtc = placed.takeoff,
                landingUtc = placed.landing,
                actualDepLocal = walls.actualDep,
                actualArrLocal = walls.actualArr,
                takeoffLocal = walls.takeoff,
                landingLocal = walls.landing,
                depTerminal = extraField("depTerminal"),
                depGate = extraField("depGate"),
                depRunway = extraField("depRunway"),
                arrTerminal = extraField("arrTerminal"),
                arrGate = extraField("arrGate"),
                arrRunway = extraField("arrRunway"),
                baggageBelt = extraField("baggageBelt"),
                bookingReference = extraField("booking"),
                payments = payments,
                cancelled = truthy(extraField("cancelled")),
                divertedTo = extractCode(extraField("divertedTo")).ifEmpty { extraField("divertedTo") },
                operatingAirlineCode = operatingCode,
                operatingAirlineName = operatingFr24?.groupValues?.get(1)?.trim() ?: if (operatingCode.isEmpty()) operatingRaw else nameBeforeCode(operatingRaw, operatingCode),
                operatingFlightNumber = extraField("operatingFlightNumber"),
                scheduledEstimated = truthy(extraField("estimated")),
                arrLocalDate = arrLocal?.let { it.date ?: arrDate },
                depLocalDate = depLocal?.date?.takeIf { it != flightDate },
                grouped = truthy(extraField("connection")),
                dataSource = extraField("dataSource"),
            )
        }
        return Imported(out, fileBook.toBook())
    }
}
