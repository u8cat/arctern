package pl.u8cat.arctern.util

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import org.json.JSONObject
import java.util.Locale

/** One choice of a display unit. A new kind of value adds its own enum, a field in [Units] and a row in Settings. */
interface UnitChoice {
    val label: String  // full name, e.g. "Kilometres"
    val short: String  // segmented-button text, e.g. "km"
}

/**
 * Distances are geodesic distances on the WGS-84 ellipsoid between airport reference points. Those points are not
 * where a flight starts and ends, and flights don't fly the shortest path, so there is no metre option.
 */
enum class DistanceUnit(override val label: String, override val short: String, val perKm: Double) : UnitChoice {
    KM("Kilometres", "km", 1.0),
    MI("Miles", "mi", 1 / 1.609344),
    NM("Nautical miles", "nm", 1 / 1.852),
}

enum class SpeedUnit(override val label: String, override val short: String, val perKmh: Double) : UnitChoice {
    KMH("Kilometres per hour", "km/h", 1.0),
    MPH("Miles per hour", "mph", 1 / 1.609344),
    KN("Knots", "kn", 1 / 1.852),
}

/** How departure and arrival times are shown. Storage is always UTC. */
enum class TimeMode(override val label: String, override val short: String) : UnitChoice {
    LOCAL("Local time", "Local"),
    UTC("UTC", "UTC"),
}

/**
 * How dates are written: [pattern], and [withWeekday] with the day of the week; month and day names in the phone's
 * language. The first launch picks the one nearest the phone's language and region ([of]).
 */
enum class DateStyle(val pattern: String, val withWeekday: String) {
    MONTH_DAY_YEAR("MMM d, yyyy", "EEE, MMM d, yyyy"),
    DAY_MONTH_YEAR("d MMM yyyy", "EEE d MMM yyyy"),
    ISO("yyyy-MM-dd", "EEE yyyy-MM-dd"),
    DAY_SLASH("dd/MM/yyyy", "EEE dd/MM/yyyy"),
    MONTH_SLASH("MM/dd/yyyy", "EEE MM/dd/yyyy"),
    DAY_DOT("dd.MM.yyyy", "EEE dd.MM.yyyy");

    companion object {
        /** The style nearest the way [locale] writes a date: its field order, and names or numbers. */
        fun of(locale: Locale): DateStyle {
            val p = java.time.format.DateTimeFormatterBuilder.getLocalizedDateTimePattern(
                java.time.format.FormatStyle.MEDIUM, null, java.time.chrono.IsoChronology.INSTANCE, locale,
            )
            val first = p.firstOrNull { it in "dMLy" }
            return when {
                first == 'y' -> ISO // year first: 2026-03-14 (Chinese, Japanese, Korean, Swedish…)
                "MMM" in p || "LLL" in p -> if (first == 'M' || first == 'L') MONTH_DAY_YEAR else DAY_MONTH_YEAR
                '.' in p -> DAY_DOT
                '/' in p -> if (first == 'M') MONTH_SLASH else DAY_SLASH
                else -> DAY_MONTH_YEAR
            }
        }
    }
}

/** The clock: 24-hour or 12-hour. The first launch takes the phone's setting. */
enum class ClockStyle(override val label: String, override val short: String) : UnitChoice {
    H24("24-hour", "13:05"),
    H12("12-hour", "1:05 PM"),
}

/**
 * How numbers group thousands and mark decimals, as [locale] does. The first launch picks the one nearest the phone's
 * language and region ([of]).
 */
enum class NumberStyle(val locale: Locale) {
    COMMA_POINT(Locale.US),                       // 1,234.5
    POINT_COMMA(Locale.GERMANY),                  // 1.234,5
    SPACE_COMMA(Locale.FRANCE),                   // 1 234,5
    APOSTROPHE_POINT(Locale.forLanguageTag("de-CH")); // 1’234.5

    companion object {
        /** The style nearest the separators [locale] uses. */
        fun of(locale: Locale): NumberStyle {
            val symbols = java.text.DecimalFormatSymbols.getInstance(locale)
            val group = symbols.groupingSeparator
            return when {
                symbols.decimalSeparator == ',' && group == '.' -> POINT_COMMA
                symbols.decimalSeparator == ',' -> SPACE_COMMA // a space of some width between thousands
                group == '’' || group == '\'' -> APOSTROPHE_POINT
                else -> COMMA_POINT
            }
        }
    }
}

/**
 * The user's display units. Backed by Compose state, so composables that read them update when they change; values
 * computed inside `remember` need the unit as a key.
 */
object Units {
    private const val PREFS = "unit_prefs"

    var distance by mutableStateOf(DistanceUnit.KM)
    var speed by mutableStateOf(SpeedUnit.KMH)
    var time by mutableStateOf(TimeMode.LOCAL)

    /** ISO 4217 code that statistics convert prices into ("" = none: totals per currency). */
    var currency by mutableStateOf("")

    /**
     * How dates, the clock and numbers are written on screen (files always use fixed formats). Picked from the phone's
     * language, region and clock setting at the first launch, then as the user sets them.
     */
    var dates by mutableStateOf(DateStyle.MONTH_DAY_YEAR)
    var clock by mutableStateOf(ClockStyle.H24)
    var numbers by mutableStateOf(NumberStyle.COMMA_POINT)

    /** What the phone suggests for each of these settings. */
    data class Suggested(
        val distance: DistanceUnit,
        val speed: SpeedUnit,
        val time: TimeMode,
        val currency: String,
        val dates: DateStyle,
        val clock: ClockStyle,
        val numbers: NumberStyle,
    )

    /** Countries that give road distances and speeds in miles. */
    private val MILES = setOf("US", "GB", "LR", "MM")

    /**
     * The settings as a phone with [locale], a 24-hour clock or not, an automatic time zone or not, and [zone] suggests
     * them: units and currency from its region; UTC only when its time zone is set by hand to UTC, else local time;
     * dates, clock and numbers as it writes them.
     */
    fun suggested(locale: Locale, uses24Hour: Boolean, autoTimeZone: Boolean, zone: java.time.ZoneId): Suggested {
        val miles = locale.country in MILES
        return Suggested(
            distance = if (miles) DistanceUnit.MI else DistanceUnit.KM,
            speed = if (miles) SpeedUnit.MPH else SpeedUnit.KMH,
            time = if (!autoTimeZone && zone.normalized() == java.time.ZoneOffset.UTC) TimeMode.UTC else TimeMode.LOCAL,
            currency = runCatching { java.util.Currency.getInstance(locale).currencyCode }.getOrNull()
                ?.takeIf { it.length == 3 && it != "XXX" }.orEmpty(),
            dates = DateStyle.of(locale),
            clock = if (uses24Hour) ClockStyle.H24 else ClockStyle.H12,
            numbers = NumberStyle.of(locale),
        )
    }

    /** What this phone suggests (see [suggested]). */
    fun suggested(context: Context): Suggested = suggested(
        Locale.getDefault(),
        android.text.format.DateFormat.is24HourFormat(context),
        android.provider.Settings.Global.getInt(context.contentResolver, android.provider.Settings.Global.AUTO_TIME_ZONE, 1) != 0,
        java.time.ZoneId.systemDefault(),
    )

    /** The user's settings; one never set (as at the first launch) is what the phone suggests, kept from then on. */
    fun load(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val s = suggested(context)
        fun saved(key: String) = prefs.getString(key, null)
        distance = DistanceUnit.entries.find { it.name == saved("distance") } ?: s.distance
        speed = SpeedUnit.entries.find { it.name == saved("speed") } ?: s.speed
        time = TimeMode.entries.find { it.name == saved("time") } ?: s.time
        currency = saved("currency") ?: s.currency // "" saved: none chosen on purpose
        dates = DateStyle.entries.find { it.name == saved("dates") } ?: s.dates
        clock = ClockStyle.entries.find { it.name == saved("clock") } ?: s.clock
        numbers = NumberStyle.entries.find { it.name == saved("numbers") } ?: s.numbers
        if (listOf("distance", "speed", "time", "currency", "dates", "clock", "numbers").any { saved(it) == null }) save(context)
    }

    /** Back to what the phone suggests, for every setting here (Settings → Format & Units → Reset). */
    fun reset(context: Context) {
        val s = suggested(context)
        distance = s.distance
        speed = s.speed
        time = s.time
        currency = s.currency
        dates = s.dates
        clock = s.clock
        numbers = s.numbers
        save(context)
    }

    fun save(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            putString("distance", distance.name)
            putString("speed", speed.name)
            putString("time", time.name)
            putString("currency", currency)
            putString("dates", dates.name)
            putString("clock", clock.name)
            putString("numbers", numbers.name)
        }
    }

    /** These settings for a backup. */
    fun toJson(): JSONObject = JSONObject()
        .put("distance", distance.name)
        .put("speed", speed.name)
        .put("time", time.name)
        .put("currency", currency)
        .put("dates", dates.name)
        .put("clock", clock.name)
        .put("numbers", numbers.name)

    /** Takes the settings a backup holds; one missing or unknown stays as it is. Not saved: see [save]. */
    fun fromJson(o: JSONObject) {
        fun <E : Enum<E>> pick(entries: List<E>, key: String, now: E) = entries.find { it.name == o.optString(key) } ?: now
        distance = pick(DistanceUnit.entries, "distance", distance)
        speed = pick(SpeedUnit.entries, "speed", speed)
        time = pick(TimeMode.entries, "time", time)
        if (o.has("currency")) o.optString("currency").takeIf { it.isEmpty() || Regex("[A-Z]{3}").matches(it) }?.let { currency = it }
        dates = pick(DateStyle.entries, "dates", dates)
        clock = pick(ClockStyle.entries, "clock", clock)
        numbers = pick(NumberStyle.entries, "numbers", numbers)
    }
}
