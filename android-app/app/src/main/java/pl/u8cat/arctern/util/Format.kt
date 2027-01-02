package pl.u8cat.arctern.util

import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightTimes
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

object Format {

    /** Formatters by language, date style and weekday or not, made once each. */
    private val dateFormatters = java.util.concurrent.ConcurrentHashMap<Triple<Locale, DateStyle, Boolean>, DateTimeFormatter>()

    private fun dateFormatter(style: DateStyle, weekday: Boolean): DateTimeFormatter {
        val locale = Locale.getDefault()
        return dateFormatters.getOrPut(Triple(locale, style, weekday)) {
            DateTimeFormatter.ofPattern(if (weekday) style.withWeekday else style.pattern, locale)
        }
    }

    /** A date as the user chose ([Units.dates]): "Mar 14, 2025", "14 Mar 2025", "2025-03-14"… For files, [iso]. */
    fun date(millis: Long, style: DateStyle = Units.dates): String =
        dateFormatter(style, weekday = false).format(Instant.ofEpochMilli(millis).atOffset(ZoneOffset.UTC))

    /** A date's weekday, short and in capitals, and its day of the month, for a date block: "FRI", "14". */
    fun weekdayShort(millis: Long): String =
        DateTimeFormatter.ofPattern("EEE", Locale.getDefault()).format(Instant.ofEpochMilli(millis).atOffset(ZoneOffset.UTC)).uppercase(Locale.getDefault())

    fun dayOfMonth(millis: Long): String = Instant.ofEpochMilli(millis).atOffset(ZoneOffset.UTC).dayOfMonth.toString()

    /** A date with its weekday but not its year, in the order of the user's dates: "Wed, Dec 31" or "Wed 31 Dec". */
    fun dateShort(millis: Long): String {
        val monthFirst = Units.dates == DateStyle.MONTH_DAY_YEAR || Units.dates == DateStyle.MONTH_SLASH
        return DateTimeFormatter.ofPattern(if (monthFirst) "EEE, MMM d" else "EEE d MMM", Locale.getDefault())
            .format(Instant.ofEpochMilli(millis).atOffset(ZoneOffset.UTC))
    }

    /** A date with its weekday: "Fri, Mar 14, 2025", "Fri 14 Mar 2025"… */
    fun dateWithWeekday(millis: Long): String =
        dateFormatter(Units.dates, weekday = true).format(Instant.ofEpochMilli(millis).atOffset(ZoneOffset.UTC))

    /** The language and region numbers are written in ([Units.numbers]); files use plain fixed forms instead. */
    val numberLocale: Locale get() = Units.numbers.locale

    /** 1234.5 in [style], for showing the choices: "1,234.5", "1.234,5"… */
    fun sampleNumber(style: NumberStyle): String = "%,.1f".format(style.locale, 1234.5)

    /**
     * [dateWithWeekday] of every weekday in every month, each on a two-digit day ("Wed, Sep 23, 2026"): among them the
     * widest date this locale can write, for giving text a size at which any date fits.
     */
    fun everyWeekdayAndMonth(): List<String> = (1..12).flatMap { month ->
        (22..28).map { day -> dateWithWeekday(java.time.LocalDate.of(2026, month, day).toEpochDay() * 86_400_000L) }
    }

    fun iso(millis: Long): String = java.time.LocalDate.ofEpochDay(Math.floorDiv(millis, 86_400_000L)).toString()

    /** A date at the start of [dateStr], `yyyy-MM-dd`, as UTC-midnight millis; null if it doesn't start with a real one. */
    fun parseIso(dateStr: String): Long? {
        val m = ISO_DATE_START.find(dateStr) ?: return null
        return runCatching { java.time.LocalDate.parse(m.groupValues[1]).toEpochDay() * 86_400_000L }.getOrNull()
    }

    /** [parseIso]'s pattern, made once: it reads every row's date of an import. */
    private val ISO_DATE_START = Regex("""^\s*(\d{4}-\d{2}-\d{2})""")

    /**
     * The first moment of the Gregorian calendar, 1582-10-15 UTC: from it on, a [Calendar]'s year and month are the ISO
     * date's, worked out without making one; before it, a Calendar's (Julian dates, years counted in their era).
     */
    private const val GREGORIAN_START = -12_219_292_800_000L

    private fun utcCalendar(millis: Long): Calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = millis }

    fun year(millis: Long): Int =
        if (millis >= GREGORIAN_START) java.time.LocalDate.ofEpochDay(Math.floorDiv(millis, 86_400_000L)).year
        else utcCalendar(millis).get(Calendar.YEAR)

    /** The month of [millis]' UTC date, from 0 (January), as [Calendar.MONTH]. */
    fun month(millis: Long): Int =
        if (millis >= GREGORIAN_START) java.time.LocalDate.ofEpochDay(Math.floorDiv(millis, 86_400_000L)).monthValue - 1
        else utcCalendar(millis).get(Calendar.MONTH)

    /**
     * Between a number and its unit symbol: a sixth of an em, as SI style asks for a space there and siunitx sets a
     * narrow one ("6,197 km", "8 h 51 m", "37 %"). The six-per-em space (U+2006, 0.17 em in Roboto) is followed by a
     * word joiner so the line never breaks there. Not U+202F: Roboto draws that as wide as a normal space.
     */
    const val UNIT_SPACE = "\u2006\u2060"

    /** A distance in the user's unit (see [Units]), from kilometres; [plus] gives "10,000+ km". */
    fun distance(km: Double, plus: Boolean = false): String {
        if (km <= 0) return "—"
        val unit = Units.distance
        return "%,d%s%s%s".format(numberLocale, Math.round(km * unit.perKm), if (plus) "+" else "", UNIT_SPACE, unit.short)
    }

    /** A speed in the user's unit (see [Units]), from km/h. */
    fun speed(kmh: Double): String {
        if (kmh <= 0 || kmh.isNaN()) return "—"
        if (kmh.isInfinite()) return "\u221E$UNIT_SPACE${Units.speed.short}"
        val unit = Units.speed
        return "%,d%s%s".format(numberLocale, Math.round(kmh * unit.perKmh), UNIT_SPACE, unit.short)
    }

    fun duration(minutes: Int): String {
        if (minutes <= 0) return "—"
        val h = minutes / 60
        val m = minutes % 60
        val hours = "%,d".format(numberLocale, h)
        // "8 h 51 m": hours and minutes kept together on one line too.
        return if (h == 0) "$m${UNIT_SPACE}m" else if (m == 0) "$hours${UNIT_SPACE}h" else "$hours${UNIT_SPACE}h\u00A0$m${UNIT_SPACE}m"
    }

    /**
     * How long until a flight leaves, [minutes] from now:
       hours and minutes within 1 day ("In 12 h 47 m"),
       whole days otherwise ("In 12 days", "In 1,234 days"), each rounded down.
     */
    fun countdown(minutes: Long): String = when {
        minutes < 24 * 60 -> "In " + duration(minutes.coerceAtLeast(1).toInt())
        else -> inDays(minutes / (24 * 60))
    }

    /** A countdown to a flight with only a date, [days] from today: "Today", "In 1 day", "In 12 days". */
    fun countdownDays(days: Long): String = if (days <= 0) "Today" else inDays(days)

    /** "In 1 day", "In 1,234 days": the days in the user's number style. */
    private fun inDays(days: Long): String = "In " + "%,d".format(numberLocale, days) + " day" + if (days == 1L) "" else "s"

    /** Whether times are shown on a 24-hour clock ([Units.clock]). */
    fun uses24Hour(): Boolean = Units.clock == ClockStyle.H24

    /** A time as the user chose: "13:05" or "1:05 PM". */
    fun time(hour: Int, minute: Int): String = when {
        hour < 0 -> "—"
        uses24Hour() -> clock24(hour, minute)
        else -> "%d:%02d\u00A0%s".format(Locale.US, (hour + 11) % 12 + 1, minute, if (hour < 12) "AM" else "PM")
    }

    /** "13:05" whatever the user chose: for values kept or written, not shown. */
    fun clock24(hour: Int, minute: Int): String = "%02d:%02d".format(Locale.US, hour, minute)

    /** Departure (actual when known) in the user's time mode, for compact lists: "10:55", "~10:55", "09:55 UTC". */
    fun departureShort(f: Flight): String =
        if (FlightTimes.clock(f, FlightTimes.Kind.ACTUAL_DEPARTURE, false) != null) timeShort(f, FlightTimes.Kind.ACTUAL_DEPARTURE)
        else timeShort(f, FlightTimes.Kind.SCHEDULED_DEPARTURE)

    /** One of the flight's times with its zone (see [clockDetail]), "· estimated" when it is; "—" when unknown. */
    fun timeDetail(f: Flight, kind: FlightTimes.Kind): String {
        val text = clockDetail(FlightTimes.clock(f, kind, Units.time == TimeMode.UTC))
        return if (text != "—" && FlightTimes.isEstimated(f, kind)) "$text · estimated" else text
    }

    /** One of the flight's times, with "~" in front when it is an estimate. */
    fun timeShort(f: Flight, kind: FlightTimes.Kind): String {
        val text = clockShort(FlightTimes.clock(f, kind, Units.time == TimeMode.UTC))
        return if (text != "—" && FlightTimes.isEstimated(f, kind)) "~$text" else text
    }

    /** The flight's duration, with "~" in front when it is an estimate ([FlightTimes.durationEstimated]). */
    fun flightDuration(f: Flight): String {
        val text = duration(f.durationMinutes)
        return if (text != "—" && FlightTimes.durationEstimated(f)) "~$text" else text
    }

    /** "25 m late", "10 m early", "on time". */
    fun delay(minutes: Int): String = when {
        minutes > 0 -> duration(minutes) + " late"
        minutes < 0 -> duration(-minutes) + " early"
        else -> "on time"
    }

    fun arrivalShort(f: Flight): String =
        if (FlightTimes.clock(f, FlightTimes.Kind.ACTUAL_ARRIVAL, false) != null) timeShort(f, FlightTimes.Kind.ACTUAL_ARRIVAL)
        else timeShort(f, FlightTimes.Kind.SCHEDULED_ARRIVAL)

    /** "23:15 → 05:40+1": departure and arrival in the chosen time mode, the actual gate times when known. */
    fun departureArrival(f: Flight): String = departureShort(f) + " → " + arrivalShort(f)

    fun departureDetail(f: Flight): String = timeDetail(f, FlightTimes.Kind.SCHEDULED_DEPARTURE)

    fun arrivalDetail(f: Flight): String = timeDetail(f, FlightTimes.Kind.SCHEDULED_ARRIVAL)

    /** "07:15+1": the clock, plus the days after the flight date. */
    fun clock(c: FlightTimes.Clock): String {
        val shift = when {
            c.dayShift > 0 -> "+${c.dayShift}"
            c.dayShift < 0 -> "\u2212${-c.dayShift}"
            else -> ""
        }
        return time(c.hour, c.minute) + shift
    }

    /**
     * A time in the zone the user chose is shown bare. One that can't be: in local mode a UTC time ("09:55 UTC"), in
     * UTC mode a local one ("10:55 local"), when the airport's UTC offset is unknown.
     */
    private fun clockShort(c: FlightTimes.Clock?): String = when {
        c == null -> "—"
        c.utc == (Units.time == TimeMode.UTC) -> clock(c)
        c.utc -> clock(c) + " UTC"
        else -> clock(c) + " local"
    }

    /** With the zone: "10:55 · UTC+01:00", "07:15+1 · UTC", "10:55 · local, UTC offset unknown". */
    private fun clockDetail(c: FlightTimes.Clock?): String = when {
        c == null -> "—"
        c.utc -> clock(c) + " · UTC"
        c.offsetMinutes == null -> clock(c) + " · local, UTC offset unknown"
        else -> clock(c) + " · " + utcOffset(c.offsetMinutes)
    }

    /** Words that already name a terminal or a part of one: a terminal whose value contains one is shown as typed. */
    private val terminalWords = listOf(
        "terminal", "a\u00e9rogare", "aerogare", "\u822a\u7ad9\u697c", "\u822a\u53a6", "\u822a\u5ec8", "\u30bf\u30fc\u30df\u30ca\u30eb", "\ud130\ubbf8\ub110",
        "concourse", "pier", "satellite", "hall", "\u536b\u661f\u5385", "\u5ba2\u904b\u5eca",
    )
    private val terminalCode = Regex("T\\d+[A-Z]?", RegexOption.IGNORE_CASE)

    /** Words that name a parking stand rather than a gate: such a value in the gate field is shown as typed. */
    private val standWords = listOf("stand", "remote", "spot", "\u673a\u4f4d", "\u6a5f\u4f4d", "\u30b9\u30dd\u30c3\u30c8")

    /**
     * A terminal, gate, runway or belt for display: "Terminal 4", "Gate B7". A value that names itself is shown as
     * typed: terminals named after people or places ("Evans Terminal", "Marine Air Terminal"), "T2", "\u7b2c2\u30bf\u30fc\u30df\u30ca\u30eb",
     * parts of terminals ("Concourse D", "Pier East", "Satellite Hall"), and stands in the gate field ("Stand 53A").
     */
    fun labelled(label: String, value: String): String {
        val v = value.trim()
        val namesItself = v.contains(label, ignoreCase = true) ||
            label == "Terminal" && (terminalWords.any { v.contains(it, ignoreCase = true) } || terminalCode.matches(v)) ||
            label == "Gate" && standWords.any { v.contains(it, ignoreCase = true) }
        return if (namesItself) v else "$label $v"
    }

    /** "UTC+05:30", "UTC\u221203:00", "UTC+00:00". */
    fun utcOffset(minutes: Int): String {
        val sign = if (minutes < 0) "\u2212" else "+"
        val m = kotlin.math.abs(minutes)
        return "UTC%s%02d:%02d".format(Locale.US, sign, m / 60, m % 60)
    }

    fun code(iata: String, icao: String): String =
        if (iata.isNotEmpty()) iata else if (icao.isNotEmpty()) icao else "?"

    /**
     * "CNY 1,234.50": [amount] with the currency's usual number of decimals ("JPY 1,235"; [decimals] to override).
     * With [sign], a currency whose sign names it alone shows that instead of its code ("CN¥1,234.50", "US$12.40",
     * "€35.00"); the others keep the code ("CHF 12.40").
     */
    fun money(amount: Double, currency: String, decimals: Int? = null, sign: Boolean = false): String {
        val digits = decimals ?: runCatching { java.util.Currency.getInstance(currency).defaultFractionDigits }
            .getOrNull()?.takeIf { it >= 0 } ?: 2
        val number = java.text.NumberFormat.getNumberInstance(numberLocale)
            .apply { minimumFractionDigits = digits; maximumFractionDigits = digits }.format(amount)
        val symbol = if (sign) currencySigns[currency.uppercase(Locale.ROOT)] else null
        return when {
            symbol != null -> symbol + number
            currency.isEmpty() -> number
            else -> "$currency $number"
        }
    }

    /**
     * Currency signs written before the amount, for currencies that have a well-known one that no other shares: the
     * dollars and the yuan and yen with their country's letters, as in international English; pesos that have only
     * "$" keep their code.
     */
    private val currencySigns = mapOf(
        "USD" to "US$", "CAD" to "CA$", "AUD" to "A$", "NZD" to "NZ$", "HKD" to "HK$", "SGD" to "S$", "TWD" to "NT$",
        "MXN" to "MX$", "BRL" to "R$", "EUR" to "\u20AC", "GBP" to "\u00A3", "JPY" to "JP\u00A5", "CNY" to "CN\u00A5",
        "KRW" to "\u20A9", "INR" to "\u20B9", "RUB" to "\u20BD", "TRY" to "\u20BA", "THB" to "\u0E3F", "VND" to "\u20AB",
        "PHP" to "\u20B1", "ILS" to "\u20AA", "NGN" to "\u20A6", "UAH" to "\u20B4", "KZT" to "\u20B8", "IDR" to "Rp",
        "MYR" to "RM", "ZAR" to "R",
    )

    /** A mass from kg: "850 kg", "12.4 t". */
    fun mass(kg: Double): String = when {
        kg < 1000 -> "%,d${UNIT_SPACE}kg".format(numberLocale, Math.round(kg))
        kg < 100_000 -> "%,.1f${UNIT_SPACE}t".format(numberLocale, kg / 1000)
        else -> "%,d${UNIT_SPACE}t".format(numberLocale, Math.round(kg / 1000))
    }

    /**
     * A mass from kg with [significant] digits, in the unit that keeps it at 1 or more: "12 t", "1.2 kg", "573 g",
     * "54 g", "380 mg" (for small amounts such as a flight's methane).
     */
    fun mass(kg: Double, significant: Int): String {
        if (kg <= 0 || kg.isNaN()) return "0${UNIT_SPACE}g"
        val (value, unit) = when {
            kg >= 1000 -> kg / 1000 to "t"
            kg >= 1 -> kg to "kg"
            kg >= 0.001 -> kg * 1000 to "g"
            else -> kg * 1_000_000 to "mg"
        }
        val rounded = java.math.BigDecimal(value).round(java.math.MathContext(significant))
        val decimals = (significant - 1 - kotlin.math.floor(kotlin.math.log10(rounded.toDouble())).toInt()).coerceAtLeast(0)
        val number = java.text.NumberFormat.getNumberInstance(numberLocale)
            .apply { minimumFractionDigits = decimals; maximumFractionDigits = decimals }.format(rounded)
        return number + UNIT_SPACE + unit
    }

    /** A long duration from minutes: "312 h 5 m" style for under 2 days, else "18.4 days". */
    fun longDuration(minutes: Long): String =
        if (minutes < 2 * 1440) duration(minutes.toInt()) else "%,.1f days".format(numberLocale, minutes / 1440.0)

    /** The mean Gregorian year, in days; a month is a twelfth of it. */
    private const val DAYS_PER_YEAR = 365.2425

    /**
     * A total time in the air, to show in turn: in days, in hours and minutes, in months from a month on and in years
     * from a year on ("45.2 days", "1,084 h 48 m", "1.5 months"; "1.1 years" too from a year). Under two days, just
     * hours and minutes.
     */
    fun airTimes(minutes: Long): List<String> {
        if (minutes < 2 * 1440) return listOf(duration(minutes.toInt()))
        val days = minutes / 1440.0
        val months = days * 12 / DAYS_PER_YEAR
        val years = days / DAYS_PER_YEAR
        return listOfNotNull(
            longDuration(minutes),
            duration(minutes.toInt()),
            "%,.1f months".format(numberLocale, months).takeIf { months >= 1 },
            "%,.1f years".format(numberLocale, years).takeIf { years >= 1 },
        )
    }

    /** A share as a percentage: "37 %", "0.4 %", "<0.1 %". */
    fun percent(share: Double): String = when {
        share <= 0.0 -> "0$UNIT_SPACE%"
        share < 0.001 -> "<0.1$UNIT_SPACE%"
        share < 0.1 -> "%.1f$UNIT_SPACE%%".format(numberLocale, share * 100)
        else -> "%.0f$UNIT_SPACE%%".format(numberLocale, share * 100)
    }

    /** How many times, always as "×" with three significant digits: "×3.62", "×384", "×0.000937". */
    fun times(ratio: Double): String = if (ratio <= 0 || ratio.isNaN()) "×0" else "×" + significant(ratio)

    /** A positive number to three significant digits: "3.62", "384", "0.000937", "1,234". */
    private fun significant(x: Double): String {
        val decimals = (2 - kotlin.math.floor(kotlin.math.log10(x)).toInt()).coerceAtLeast(0)
        return java.text.NumberFormat.getNumberInstance(numberLocale)
            .apply { minimumFractionDigits = decimals; maximumFractionDigits = decimals }.format(x)
    }

    /** An amount as plain text for files: "1234.5", without grouping or trailing zeros. */
    fun plainAmount(amount: Double): String = java.math.BigDecimal.valueOf(amount).stripTrailingZeros().toPlainString()

    /** The decimal point of the user's number style ([Units.numbers]): "." or ",". */
    fun decimalPoint(): Char = java.text.DecimalFormatSymbols.getInstance(Units.numbers.locale).decimalSeparator

    /**
     * An amount to type in a field: [plainAmount] with the user's decimal point ("1234,5"), so that reading it back
     * ([parsePrice] with that point) gives the same amount: "12.345" would be read as 12,345 in a "1.234,5" style.
     */
    fun fieldAmount(amount: Double): String = plainAmount(amount).replace('.', decimalPoint())

    /**
     * A price as typed or imported: "1234.50", "1,234.50", "1.234,50", "1 234,50", "1’234.50", "CNY 1234", "1234 usd",
     * "€89". Gives the amount and the currency code found in the text ("" if none), or null when there is no amount.
     * Spaces and apostrophes between digits group them. A lone "." or "," is the decimal point when the part before it
     * is 0 ("0,125"); else, with the user's [decimal] point given, when it is that one or isn't followed by exactly 3
     * digits; without, a lone "," only when not followed by exactly 3 digits ("12,5" vs "1,234"), a lone "." always.
     */
    fun parsePrice(text: String, decimal: Char? = null): Pair<Double, String>? {
        val symbol = mapOf('€' to "EUR", '£' to "GBP")
        val code = Regex("(?<![A-Za-z])[A-Za-z]{3}(?![A-Za-z])").find(text)?.value?.uppercase(Locale.ROOT)
            ?.let { if (it == "RMB") "CNY" else it }
            ?: text.firstNotNullOfOrNull { symbol[it] }.orEmpty()
        val grouping = " \u00A0\u202F\u2009'’"
        val raw = Regex("\\d(?:[\\d.,]|[$grouping](?=\\d))*").find(text)?.value?.filterNot { it in grouping }?.trimEnd('.', ',')
            ?: return null
        val dot = raw.lastIndexOf('.')
        val comma = raw.lastIndexOf(',')
        // A separator alone of its kind: the decimal point, or grouping ("1,234"; "1.234" in a "1.234,5" style).
        fun lone(sep: Char, at: Int): Boolean {
            val after = raw.length - at - 1
            return when {
                raw.count { it == sep } != 1 -> false
                raw.substring(0, at).trimStart('0').isEmpty() -> true
                decimal != null -> sep == decimal || after != 3
                sep == ',' -> after != 3
                else -> true
            }
        }
        val point = when {
            dot >= 0 && comma >= 0 -> if (dot > comma) '.' else ','
            comma >= 0 -> if (lone(',', comma)) ',' else null
            dot >= 0 -> if (lone('.', dot)) '.' else null
            else -> null
        }
        val amount = raw.filter { it.isDigit() || it == point }.replace(',', '.').toDoubleOrNull() ?: return null
        return amount to code
    }
}
