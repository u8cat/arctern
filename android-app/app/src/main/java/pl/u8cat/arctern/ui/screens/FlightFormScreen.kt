package pl.u8cat.arctern.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import pl.u8cat.arctern.ui.PanelCard
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Checkbox
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import pl.u8cat.arctern.data.Airline
import pl.u8cat.arctern.data.Airport
import pl.u8cat.arctern.data.Enricher
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightTimes
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.data.validOn
import pl.u8cat.arctern.data.Payment
import pl.u8cat.arctern.data.PaymentBook
import pl.u8cat.arctern.util.Payments
import pl.u8cat.arctern.ui.ScreenTopBar
import pl.u8cat.arctern.util.Csv
import java.time.ZoneId
import pl.u8cat.arctern.util.ExchangeRates
import pl.u8cat.arctern.util.Format
import pl.u8cat.arctern.util.TimeMode
import pl.u8cat.arctern.util.Units
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.Normalizer
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AutoCompleteField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    suggestions: List<String>,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isError: Boolean = false,
    supportingText: String? = null,
) {
    var expanded by remember { mutableStateOf(false) }
    var fieldWidth by remember { mutableStateOf(0.dp) }
    val density = LocalDensity.current
    // The text with the cursor where the user puts it; a text set from outside (an entry picked from the list, the
    // airports swapped) gets the cursor at its end while the field has focus, so that what is typed next goes after it,
    // not into its middle. A field without focus shows its start ("AMS · Amsterdam…", not "…dam (Netherlands)"): a
    // single line scrolls to its cursor, so the cursor goes to the start when the field loses focus.
    var focused by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf(TextFieldValue(value, TextRange.Zero)) }
    val shown = if (typed.text == value) typed else TextFieldValue(value, TextRange(if (focused) value.length else 0))
    // Open while typing, and on a tap on the field or its arrow, whatever its text (a code typed in full as well).
    val open = expanded && enabled
    ExposedDropdownMenuBox(
        expanded = open,
        onExpandedChange = { expanded = it && enabled },
        modifier = modifier,
    ) {
        OutlinedTextField(
            value = shown,
            onValueChange = {
                typed = it
                if (it.text != value) { // not the cursor moved
                    onChange(it.text)
                    expanded = it.text.isNotBlank()
                }
            },
            label = { Text(label) },
            singleLine = true,
            enabled = enabled,
            isError = isError,
            supportingText = supportingText?.let { { Text(it) } },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(MenuAnchorType.PrimaryEditable)
                .onFocusChanged {
                    if (focused && !it.isFocused) {
                        expanded = false
                        typed = TextFieldValue(value, TextRange.Zero)
                    }
                    focused = it.isFocused
                }
                .onSizeChanged { fieldWidth = with(density) { it.width.toDp() } },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = open) },
        )
        // As wide as the field, or wider for a suggestion that needs it, up to a menu's widest: a narrow field's
        // ("A332 · Airbus A330-200" under a type code) in full. One longer still takes two lines.
        ExposedDropdownMenu(
            expanded = open,
            onDismissRequest = { expanded = false },
            modifier = Modifier.widthIn(min = fieldWidth),
            matchTextFieldWidth = false,
        ) {
            val options = remember(suggestions, value) { rankedSuggestions(suggestions, value) }
            if (options.isEmpty()) {
                DropdownMenuItem(
                    text = { Text("No matches", color = MaterialTheme.colorScheme.onSurfaceVariant) },
                    onClick = { expanded = false },
                )
            } else {
                options.forEach { opt ->
                    DropdownMenuItem(
                        text = { Text(opt, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        onClick = {
                            onChange(opt)
                            expanded = false
                        },
                    )
                }
            }
        }
    }
}

/**
 * Code-first ranking for autocomplete suggestions like "FRA · Frankfurt (Germany)".
 * Exact code wins, then code prefix, then label prefix, then a name (what follows the code) equal to the query, then
 * names starting with it, those with the fewest words (then the shortest) first, so "easy" gives easyJet before
 * easyJet Europe; then any-substring matches. Typing a code surfaces the matching airport/airline instead of burying
 * it under countries/cities that merely contain the letters. Case and accents aside ([searchKey]): "air algerie" finds
 * Air Algérie.
 */
internal fun rankedSuggestions(suggestions: List<String>, query: String, max: Int = MAX_SUGGESTIONS): List<String> {
    val q = query.trim()
    if (q.isEmpty() || max <= 0) return suggestions.take(max)
    val upper = searchKey(q)
    val keys = SearchKeys.of(suggestions)
    // The best [max] so far, the best first: kept while going through the list, not every match sorted. One ranked the
    // same as another goes after it, as a stable sort would put it.
    val best = ArrayList<RankedSuggestion>(max + 1)
    for (i in suggestions.indices) {
        val li = keys[i]
        if (!li.contains(upper)) continue
        val code = li.substringBefore(" · ")
        val name = li.substringAfter(" · ")
        val rank = when {
            code == upper -> 0
            code.startsWith(upper) -> 1
            li.startsWith(upper) -> 2
            name == upper -> 3
            name.startsWith(upper) -> 4
            else -> 5
        }
        // Names starting with the query: the fewer words they add to it, the shorter, the sooner.
        val words = if (rank == 4) name.split(' ').count { it.isNotEmpty() } else 0
        val length = if (rank == 4) name.length else 0
        val r = RankedSuggestion(suggestions[i], rank, words, length)
        if (best.size == max && SUGGESTION_ORDER.compare(r, best[max - 1]) >= 0) continue
        var at = best.size
        while (at > 0 && SUGGESTION_ORDER.compare(r, best[at - 1]) < 0) at--
        best.add(at, r)
        if (best.size > max) best.removeAt(max)
    }
    return best.map { it.label }
}

/** A suggestion with what [rankedSuggestions] sorts it by. */
private class RankedSuggestion(val label: String, val rank: Int, val words: Int, val length: Int)

private val SUGGESTION_ORDER = compareBy<RankedSuggestion>({ it.rank }, { it.words }, { it.length }, { it.label })

/**
 * The [searchKey]s of the lists suggested from lately, by list (the same object, of the same size): each label's key is
 * worked out once, not at each letter typed. The lists made for the forms ([SuggestionLists]) have theirs made with them.
 */
internal object SearchKeys {
    private val lists = ArrayDeque<Pair<List<String>, Array<String>>>()

    @Synchronized
    fun of(labels: List<String>): Array<String> {
        for ((list, keys) in lists) if (list === labels && keys.size == labels.size) return keys
        val keys = Array(labels.size) { searchKey(labels[it]) }
        lists.addFirst(labels to keys)
        if (lists.size > 12) lists.removeLast()
        return keys
    }
}

/** Which of the reference data's lists a field suggests from ([SuggestionLists]). */
internal enum class Suggest { AIRPORTS, AIRLINES, TYPES }

/**
 * The lists the forms suggest from ([airportSuggestions], [airlineSuggestions], the aircraft types), made once per
 * reference data (the airlines once per flight date too; the last few kept), with their search keys ([SearchKeys]).
 */
internal object SuggestionLists {
    private var ref: ReferenceData? = null
    private val lists = object : LinkedHashMap<Pair<Suggest, Long?>, List<String>>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<Suggest, Long?>, List<String>>?): Boolean = size > 8
    }

    /** The list if made already, else null. */
    @Synchronized
    fun ready(kind: Suggest, ref: ReferenceData?, date: Long? = null): List<String>? =
        if (ref == null || ref !== this.ref) null else lists[kind to date]

    /** The list, made now if need be (a moment for the airports: call off the main thread). */
    fun of(kind: Suggest, ref: ReferenceData, date: Long? = null): List<String> {
        ready(kind, ref, date)?.let { return it }
        val list = when (kind) {
            Suggest.AIRPORTS -> airportSuggestions(ref)
            Suggest.AIRLINES -> airlineSuggestions(ref, date)
            Suggest.TYPES -> typeSuggestions(planeSuggestions(ref))
        }
        SearchKeys.of(list)
        synchronized(this) {
            if (this.ref !== ref) {
                this.ref = ref
                lists.clear()
            }
            return lists.getOrPut(kind to date) { list }
        }
    }
}

/**
 * A list of [kind] to suggest from for a flight on [date] (the airlines; null: today's), made off the main thread
 * ([SuggestionLists]): at once when made before, else empty for the moment it takes.
 */
@Composable
internal fun suggestionsOf(kind: Suggest, ref: ReferenceData?, date: Long? = null): List<String> {
    val list by produceState(SuggestionLists.ready(kind, ref, date) ?: emptyList(), kind, ref, date) {
        value = if (ref == null) emptyList()
        else SuggestionLists.ready(kind, ref, date) ?: withContext(Dispatchers.Default) { SuggestionLists.of(kind, ref, date) }
    }
    return list
}

/**
 * [text] as typed text is matched with it: in capitals, without accents or other marks, and letters that have none to
 * take off written as plain ones ("AIR ALGERIE" for "Air Algérie", "LODZ" for "Łódź", "SS" for "ß").
 */
internal fun searchKey(text: String): String {
    val upper = text.uppercase(Locale.ROOT)
    if (upper.all { it < '\u00C0' }) return upper // nothing to take off: most names, and "·"
    val bare = Normalizer.normalize(upper, Normalizer.Form.NFD).replace(MARKS, "")
    return buildString(bare.length) {
        for (c in bare) {
            val plain = PLAIN_LETTERS[c]
            if (plain != null) append(plain) else append(c)
        }
    }
}

/** Accents and other marks, apart from their letters once [Normalizer.Form.NFD] has taken them apart. */
private val MARKS = Regex("\\p{M}+")

/** Capital letters [Normalizer] can't take apart, as plain ones. */
private val PLAIN_LETTERS = mapOf(
    'Ł' to "L", 'Ø' to "O", 'Đ' to "D", 'Ð' to "D", 'Ħ' to "H", 'Ŧ' to "T", 'Æ' to "AE", 'Œ' to "OE", 'Þ' to "TH",
)

private const val MAX_SUGGESTIONS = 8

internal fun airportSuggestions(ref: ReferenceData): List<String> =
    ref.airports.values
        .map { a -> a to a.iata.ifEmpty { a.icao } }
        .filter { (_, code) -> code.isNotEmpty() }
        .distinctBy { (_, code) -> code }
        .map { (a, code) ->
            buildString {
                append(code)
                if (a.city.isNotEmpty()) {
                    append(" · ").append(a.city)
                    if (a.country.isNotEmpty()) append(" (").append(a.country).append(")")
                } else if (a.country.isNotEmpty()) {
                    append(" · ").append(a.country)
                }
            }
        }

/**
 * The airlines to pick from, "CODE · Name" (IATA, else ICAO). For a flight on [date] (UTC-midnight millis), every
 * airline whose record says it flew then, under the name it had then (ended and renamed airlines too), and today's
 * airline of a code no record gives for that date. Without a date, today's airlines, once per code.
 */
internal fun airlineSuggestions(ref: ReferenceData, date: Long? = null): List<String> {
    fun codeOf(a: Airline) = a.iata.ifEmpty { a.icao }
    if (date != null) {
        return ref.allAirlines
            .filter { a ->
                val code = codeOf(a)
                code.isNotEmpty() && (a.validOn(date) || (ref.airlineOn(code, date) == null && ref.airline(code) == a))
            }
            .map { a -> "${codeOf(a)} · ${a.name}" }
            .distinct()
    }
    return ref.airlines.values
        .map { a -> a to codeOf(a) }
        .filter { (_, code) -> code.isNotEmpty() }
        .distinctBy { (_, code) -> code }
        .map { (a, code) -> "$code · ${a.name}" }
}

internal fun planeSuggestions(ref: ReferenceData): List<String> =
    ref.planes.values
        .map { p -> p to p.icao.ifEmpty { p.iata } }
        .filter { (_, code) -> code.isNotEmpty() }
        .distinctBy { (_, code) -> code }
        .map { (p, code) -> "$code · ${p.name}" }

/**
 * A flight number's digits, and the letter after them if any, without the airline code before them: "400" of "LH400",
 * "8888" of "3U8888", "400A" of "LH400A".
 */
internal fun flightDigitsOf(flightNumber: String): String {
    val n = flightNumber.trim().uppercase(Locale.ROOT)
    return numberPart(n.removePrefix(Enricher.designator(n).orEmpty()))
}

/**
 * The airline code before a flight number's digits in the form: the stored number's ([kept]) while the airline field is
 * as it was ([unchanged]); else the code of the airline in the field (picked, or typed as a code), none for a name
 * without one. Never the earlier airline's: enriching would take the airline back from the number.
 */
internal fun numberDesignator(airline: String, unchanged: Boolean, kept: String): String =
    if (unchanged) kept else fieldCode(airline, 2, 3)

/**
 * The flight number field's text while no airline is set, [typed] over [before]: an airline code typed before the
 * digits ("XX901", "3U8888", "CSN1234", as [Enricher.designator] reads one) comes off as the airline's code, the rest
 * read as the number ([numberPart]); else letters typed before the digits (a code still being typed: "XX") stay in the
 * field, up to 3, and the digits are read as the number. Letters typed before digits already there ("X" before "901")
 * make no code with the first of them ("X9"): such a code is taken once its letters are typed. The code is null when
 * none was typed.
 */
internal fun numberWithCode(typed: String, before: String = ""): Pair<String?, String> {
    val clean = typed.uppercase(Locale.ROOT).filter { it in 'A'..'Z' || it in '0'..'9' }
    val letters = clean.takeWhile { it in 'A'..'Z' }.take(3)
    val t = letters + clean.dropWhile { it in 'A'..'Z' }
    val inserted = before.firstOrNull()?.isDigit() == true && t.length > before.length && t.endsWith(before)
    val code = Enricher.designator(t)?.takeUnless { inserted && it.any(Char::isDigit) }
    if (code != null) return code to numberPart(t.removePrefix(code))
    return null to letters + numberPart(t.drop(letters.length))
}

/**
 * Where the time picker of [kind] starts, in minutes after midnight: at its time, else at its side's planned time, else
 * at another time of that side, else at one of the other side (the planned one first), else at noon. [clocks]: the
 * form's times in FlightTimes.Kind order, null where there is none.
 */
internal fun pickerStart(kind: FlightTimes.Kind, clocks: List<Int?>): Int {
    fun sideOrder(departure: Boolean) = FlightTimes.Kind.entries.filter { it.departureSide == departure }
        .sortedBy { if (it == FlightTimes.Kind.SCHEDULED_DEPARTURE || it == FlightTimes.Kind.SCHEDULED_ARRIVAL) 0 else 1 }
    return (listOf(kind) + sideOrder(kind.departureSide) + sideOrder(!kind.departureSide))
        .firstNotNullOfOrNull { clocks.getOrNull(it.ordinal) } ?: (12 * 60)
}

/**
 * What a flight number field keeps of the text typed in it: up to four digits, then an optional letter ("400A"), in
 * capitals; anything else is left out.
 */
internal fun numberPart(typed: String): String {
    val out = StringBuilder()
    for (c in typed.uppercase(Locale.ROOT)) {
        if (c in '0'..'9' && out.length < 4) out.append(c)
        else if (c in 'A'..'Z' && out.isNotEmpty()) return out.append(c).toString() // the letter ends it
    }
    return out.toString()
}

/**
 * The code a code-and-name field stands for, [minLen] to [maxLen] characters, else "" (a name). An entry picked from
 * its list ("MCT · Muscat (Oman)", "B73J · Boeing BBJ (737)", "AU · Aigle Azur (1946)") by the code before " · ", never
 * the country, type or year in brackets after it; other text as an import reads it ([Csv.extractCode]). Airline codes
 * have 2 (IATA) or 3 (ICAO) characters: a longer word typed ("Wizz", "Jet2") is a name.
 */
internal fun fieldCode(text: String, minLen: Int = 3, maxLen: Int = 4): String {
    fun isCode(s: String) = s.length in minLen..maxLen && s.all { it.isLetterOrDigit() }
    val head = text.trim().substringBefore(" · ", missingDelimiterValue = "").trim()
    if (isCode(head)) return head.uppercase(Locale.ROOT)
    return Csv.extractCode(text, minLen, maxLen)
}

/**
 * The aircraft type an aircraft field stands for: as [fieldCode] reads one (2–4 characters), or a known type's longer
 * code ([ReferenceData.plane]: "P2012"), picked from the list ("P2012 · Tecnam P2012 Traveller") or typed alone.
 */
internal fun aircraftFieldCode(text: String, ref: ReferenceData?): String {
    val t = text.trim()
    val head = t.substringBefore(" · ", missingDelimiterValue = t).trim()
    if (head.length > 4 && head.all { it.isLetterOrDigit() } && ref?.plane(head) != null) return head.uppercase(Locale.ROOT)
    return fieldCode(text, 2)
}

/**
 * The airport an airport field stands for ([fieldCode]), except that a word of 4 letters typed not all in capitals that
 * is an airport's city or name ([ReferenceData.isPlaceName]: "Lima", "lima") is that name, no ICAO code ("LIMA" is
 * Turin's): no airport until one is picked from the list. "LIMA" typed in capitals and "lhr" stay codes.
 */
internal fun airportFieldCode(text: String, ref: ReferenceData?): String {
    val t = text.trim()
    if (t.length == 4 && t.all { it.isLetter() } && t != t.uppercase(Locale.ROOT) && ref?.isPlaceName(t) == true) return ""
    return fieldCode(text)
}

/** A list of texts kept in saved state: over a tab switch, a configuration change or the app being ended in the background. */
internal val TextListSaver = listSaver<SnapshotStateList<String>, String>(save = { it.toList() }, restore = { it.toMutableStateList() })

/** The same for dates, null where there is none. */
private val DateListSaver = listSaver<SnapshotStateList<Long?>, Long?>(save = { it.toList() }, restore = { it.toMutableStateList() })

/**
 * Every currency as "CNY · Chinese Yuan": those in [used] first (the logbook's, most used first), then the major ones
 * with exchange rates, then the rest by code.
 */
internal fun currencySuggestions(used: List<String>): List<String> {
    val all = java.util.Currency.getAvailableCurrencies().associateBy { it.currencyCode }
    return (used + ExchangeRates.CURRENCIES + all.keys.sorted()).distinct()
        .mapNotNull { code -> all[code]?.let { "$code · ${it.getDisplayName(Locale.ENGLISH)}" } }
}

/** The currency list last made ([currencySuggestions]) and the logbook's currencies it was made for. */
@Volatile
private var lastCurrencies: Pair<List<String>, List<String>>? = null

/** [currencySuggestions] of [used], made off the main thread: at once when made for the same currencies before. */
@Composable
private fun currencySuggestionsOf(used: List<String>): List<String> {
    val list by produceState(lastCurrencies?.takeIf { it.first == used }?.second ?: emptyList(), used) {
        value = lastCurrencies?.takeIf { it.first == used }?.second
            ?: withContext(Dispatchers.Default) { currencySuggestions(used).also { SearchKeys.of(it); lastCurrencies = used to it } }
    }
    return list
}

private val cabinClassOptions = listOf("Economy", "Premium Economy", "Business", "First", "Private")
private val seatTypeOptions = listOf("Window", "Middle", "Aisle")
private val flightReasonOptions = listOf("Leisure", "Business", "Crew", "Other")

private fun utcDateMillis(y: Int, m: Int, d: Int): Long =
    Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        set(y, m, d, 0, 0, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FlightFormScreen(
    ref: ReferenceData?,
    editing: Flight?,
    onSave: (flight: Flight) -> Unit,
    onCancel: () -> Unit,
    hasWarnings: Boolean = false, // the flight shows ⚠️, which the user may confirm away
    usedCurrencies: List<String> = emptyList(), // the logbook's, most used first: first in the currency list
    tripFirst: Flight? = null, // the first flight of the trip this one continues: its booking and price are the trip's
    book: PaymentBook = Payments.book, // the payment methods and payees
    actions: PaymentActions? = null, // makes new ones from the payments editor
) {
    // A new flight is on today's date where the user is.
    val today = java.time.LocalDate.now()

    // Everything typed is kept in saved state (rememberSaveable), so that a tab switch, a configuration change or the
    // app being ended in the background leaves the form as it was.
    var flightDate by rememberSaveable { mutableLongStateOf(editing?.flightDate ?: utcDateMillis(today.year, today.monthValue - 1, today.dayOfMonth)) }
    // The flight number as typed: its digits (and a letter after them). The airline's code goes before them (see `designator`).
    val digitsShown = remember(editing) { editing?.flightNumber?.let { flightDigitsOf(it) } ?: "" }
    var flightDigits by rememberSaveable { mutableStateOf(digitsShown) }
    // What the airline, airport and aircraft fields start with: left as they are, the flight keeps its codes, names and
    // what goes with them (read anew only once changed), so a short name ("KLM") isn't taken for a code.
    val airlineShown = remember(editing) { editing?.let { it.airlineName.ifEmpty { it.airlineIata } } ?: "" }
    val depShown = remember(editing) { editing?.let { Format.code(it.departureIata, it.departureIcao) } ?: "" }
    val arrShown = remember(editing) { editing?.let { Format.code(it.arrivalIata, it.arrivalIcao) } ?: "" }
    val aircraftShown = remember(editing) { editing?.let { it.aircraftName.ifEmpty { it.aircraftType } } ?: "" }
    var airline by rememberSaveable { mutableStateOf(airlineShown) }
    var dep by rememberSaveable { mutableStateOf(depShown) }
    var arr by rememberSaveable { mutableStateOf(arrShown) }
    var aircraft by rememberSaveable { mutableStateOf(aircraftShown) }
    var registration by rememberSaveable { mutableStateOf(editing?.registration ?: "") }
    var seat by rememberSaveable { mutableStateOf(editing?.seatNumber ?: "") }
    var cabinClass by rememberSaveable { mutableStateOf(editing?.cabinClass ?: "") }
    var seatType by rememberSaveable { mutableStateOf(editing?.seatType ?: "") }
    var flightReason by rememberSaveable { mutableStateOf(editing?.flightReason ?: "") }
    var notes by rememberSaveable { mutableStateOf(editing?.notes ?: "") }
    var dataSource by rememberSaveable { mutableStateOf(editing?.dataSource ?: "") }
    var confirmed by rememberSaveable { mutableStateOf(editing?.confirmed ?: false) }
    // Times are typed in the user's time mode, unless this flight's stored times can only be shown the other way: a
    // UTC time whose airport's offset isn't known yet (the reference data still being read). Kept, so a mode changed in
    // Settings meanwhile doesn't read the times typed the other way.
    val timeInUtc = rememberSaveable {
        val inUtc = Units.time == TimeMode.UTC
        val stored = editing?.let { f -> FlightTimes.Kind.entries.mapNotNull { FlightTimes.clock(f, it, inUtc) } }
        stored?.firstOrNull { it.utc != inUtc }?.utc ?: inUtc
    }
    // One "HH:MM" text per time, in FlightTimes.Kind order: as the flight had them, and as typed.
    val timesAtStart = remember {
        FlightTimes.Kind.entries.map { kind ->
            editing?.let { FlightTimes.clock(it, kind, timeInUtc) }?.let { Format.clock24(it.hour, it.minute) } ?: ""
        }
    }
    val times = rememberSaveable(saver = TextListSaver) { timesAtStart.toMutableStateList() }
    var depTerminal by rememberSaveable { mutableStateOf(editing?.depTerminal ?: "") }
    var depGate by rememberSaveable { mutableStateOf(editing?.depGate ?: "") }
    var depRunway by rememberSaveable { mutableStateOf(editing?.depRunway ?: "") }
    var arrTerminal by rememberSaveable { mutableStateOf(editing?.arrTerminal ?: "") }
    var arrGate by rememberSaveable { mutableStateOf(editing?.arrGate ?: "") }
    var arrRunway by rememberSaveable { mutableStateOf(editing?.arrRunway ?: "") }
    var baggageBelt by rememberSaveable { mutableStateOf(editing?.baggageBelt ?: "") }
    var booking by rememberSaveable { mutableStateOf(editing?.bookingReference ?: "") }
    // How it was paid: one payment in the plain Price, Currency and Paid on fields, or every payment in full
    // ("Advanced"), which a flight opens with when its payments say more than one amount, currency and date can.
    val simplePayment = editing?.payments?.singleOrNull()?.takeIf { !it.hasDetails }
    var advanced by rememberSaveable { mutableStateOf(editing?.payments.orEmpty().let { it.size > 1 || it.any { p -> p.hasDetails } }) }
    var drafts by rememberSaveable(stateSaver = PaymentDraftsSaver) {
        mutableStateOf(if (advanced) editing?.payments.orEmpty().map(PaymentDraft::of) else emptyList())
    }
    var price by rememberSaveable { mutableStateOf(simplePayment?.let { Format.fieldAmount(it.amount) } ?: "") }
    var priceCurrency by rememberSaveable { mutableStateOf(simplePayment?.currency.orEmpty().ifEmpty { Units.currency }) } // else the setting's
    var priceDate by rememberSaveable { mutableStateOf(simplePayment?.date) }
    var cancelled by rememberSaveable { mutableStateOf(editing?.cancelled ?: false) }
    // Continues the trip of the flight before it; split and merged in My Flights, set by the rule for a new flight.
    val grouped = editing?.grouped ?: false
    // In a trip, after its first flight: its booking and price are the trip's. A cancelled flight may keep `grouped`,
    // but is no part of a trip: ticking Cancelled here frees them at once.
    val inTrip = tripFirst != null && !cancelled
    var estimated by rememberSaveable { mutableStateOf(editing?.scheduledEstimated ?: false) }
    // Each time's date as picked (UTC-midnight millis of the date in the zone the times are typed in), in
    // FlightTimes.Kind order, or null: automatic, following the flight date and the other times (FlightTimes.formDates).
    // An existing flight starts with its stored dates, which turn automatic below where the rules give them anyway, so
    // that they move along with later changes.
    val datesAtStart = remember {
        FlightTimes.Kind.entries.map { kind ->
            editing?.let { f -> FlightTimes.clock(f, kind, timeInUtc)?.let { f.flightDate + it.dayShift * DAY_MS } }
        }
    }
    val pickedDates = rememberSaveable(saver = DateListSaver) { datesAtStart.toMutableStateList() }
    var datesChecked by rememberSaveable { mutableStateOf(editing == null) }
    var divertedTo by rememberSaveable { mutableStateOf(editing?.divertedTo ?: "") }
    val operatingShown = remember(editing) { editing?.let { it.operatingAirlineCode.ifEmpty { it.operatingAirlineName } } ?: "" }
    var operatingAirline by rememberSaveable { mutableStateOf(operatingShown) }
    // Its digits (and letter) only, as the flight number's: the operating airline's code goes before them (see
    // `operatingDesignator`).
    val operatingDigitsShown = remember(editing) { editing?.operatingFlightNumber?.let { flightDigitsOf(it) } ?: "" }
    var operatingDigits by rememberSaveable { mutableStateOf(operatingDigitsShown) }

    // The lists to pick from, made off the main thread (once per reference data: [SuggestionLists]).
    val airportOpts = suggestionsOf(Suggest.AIRPORTS, ref)
    // The airlines of the flight's date: ended ones too, under the name they had then.
    val airlineOpts = suggestionsOf(Suggest.AIRLINES, ref, flightDate)
    val currencyOpts = currencySuggestionsOf(usedCurrencies)
    // The airline code before the flight number's digits: while the airline field is as it was, the one the flight
    // number had, else the flight's airline code; once changed, the airline's picked (or typed as a code), none for a
    // name without one.
    val keptDesignator = remember(editing) {
        editing?.let { Enricher.designator(it.flightNumber) ?: it.airlineIata.ifEmpty { it.airlineIcao } }.orEmpty()
    }
    val designator = numberDesignator(airline, editing != null && airline == airlineShown, keptDesignator)
    // The same for the operating flight number: the code its number had, else the operating airline's code; once the
    // operating airline is changed, its own.
    val keptOperatingDesignator = remember(editing) {
        editing?.let { Enricher.designator(it.operatingFlightNumber) ?: it.operatingAirlineCode }.orEmpty()
    }
    val operatingDesignator = numberDesignator(operatingAirline, editing != null && operatingAirline == operatingShown, keptOperatingDesignator)
    // No operating flight number without an operating airline: clearing the airline drops it.
    val operatingNumber = if (operatingDigits.isEmpty() || operatingAirline.isBlank()) "" else operatingDesignator + operatingDigits
    // The price's currency as a code: picked from the list, or typed ("eur"); blank when what is typed isn't one.
    fun currencyCode(): String = priceCurrency.trim().uppercase(Locale.ROOT).takeIf { it.matches(Regex("[A-Z]{3}")) }.orEmpty()
    val planeOpts = suggestionsOf(Suggest.TYPES, ref)

    /** The airport a field's [text] stands for, as on the flight date (else today's); null while it isn't a known one. */
    fun airportOf(text: String): Airport? {
        val code = airportFieldCode(text, ref).takeIf { it.isNotEmpty() } ?: return null
        return ref?.let { r -> r.airportOn(code, flightDate) ?: r.airport(code) }
    }

    fun zoneOf(text: String): ZoneId? = FlightTimes.zoneOf(airportOf(text))

    /** Every time's date: as picked, else from the flight date and the other times (null without a time or date). */
    fun datesFor(picked: List<Long?>): List<Long?> {
        val auto = FlightTimes.formDates(flightDate, times.map { parseClock(it) }, picked, timeInUtc, zoneOf(dep), zoneOf(arr))
        return picked.mapIndexed { i, d -> d ?: auto[i] }
    }
    LaunchedEffect(ref) {
        if (!datesChecked && ref != null) {
            for (i in pickedDates.indices) {
                val stored = pickedDates[i] ?: continue
                if (datesFor(pickedDates.toMutableList().also { it[i] = null })[i] == stored) pickedDates[i] = null
            }
            datesChecked = true
        }
    }
    val shownDates = datesFor(pickedDates)
    // The flight date: an anchor, as the date field sets it. Each time has its own date around it.
    val shownFlightDate = flightDate

    /** A new flight date moves the whole flight: picked dates move along. */
    fun setFlightDate(picked: Long) {
        val delta = picked - shownFlightDate
        for (i in pickedDates.indices) pickedDates[i] = pickedDates[i]?.plus(delta)
        flightDate = picked
    }

    fun save() {
        val depCode = airportFieldCode(dep, ref)
        val arrCode = airportFieldCode(arr, ref)
        val airlineCode = fieldCode(airline, 2, 3) // airline IATA can be 2 chars (LH, AC, W6), ICAO 3; longer is a name
        val aircraftCode = aircraftFieldCode(aircraft, ref)
        // Only airports the app knows, each with its time zone: every time is saved in UTC.
        val depZone = zoneOf(dep) ?: return
        val arrZone = zoneOf(arr) ?: return
        if (divertedTo.isNotBlank() && airportOf(divertedTo) == null) return
        val paid = parseAmount(price) // the amount, and a currency code if one was typed with it
        val payments = if (advanced) drafts.mapNotNull { it.toPayment(book) }
        else paid?.let { listOf(Payment(it.first, currencyCode().ifEmpty { it.second }, date = priceDate)) }.orEmpty()
        // Each time with its date, as an instant: typed in UTC, or in local time at its airport, converted with its zone
        // (a time the clocks skipped is read as late as the gap).
        val clocks = times.map { parseClock(it) } // minutes after midnight, in FlightTimes.Kind order
        fun day(kind: FlightTimes.Kind) = shownDates[kind.ordinal] ?: shownFlightDate
        fun clock(kind: FlightTimes.Kind) = clocks[kind.ordinal]
        fun utc(kind: FlightTimes.Kind) = clock(kind)?.let { c ->
            if (timeInUtc) day(kind) + c * 60_000L
            else FlightTimes.wallToInstant(FlightTimes.wall(day(kind), c), if (kind.departureSide) depZone else arrZone)
        }
        val operatingCode = fieldCode(operatingAirline, 2, 3)
        val digits = numberPart(flightDigits) // without a code still being typed in it ("XX", no digits yet)

        val flight = Flight(
            id = editing?.id ?: UUID.randomUUID().toString(),
            flightDate = shownFlightDate,
            flightNumber = if (digits.isEmpty()) "" else designator + digits,
            airlineIata = airlineCode,
            airlineName = if (airlineCode.isEmpty()) airline.trim() else "",
            departureIata = depCode,
            arrivalIata = arrCode,
            aircraftType = aircraftCode,
            aircraftName = if (aircraftCode.isEmpty()) aircraft.trim() else "",
            registration = registration.trim().uppercase(),
            seatNumber = seat.trim().uppercase(Locale.ROOT),
            cabinClass = cabinClass.trim(),
            seatType = seatType,
            flightReason = flightReason,
            notes = notes.trim(),
            dataSource = dataSource.trim(),
            depUtc = utc(FlightTimes.Kind.SCHEDULED_DEPARTURE),
            arrUtc = utc(FlightTimes.Kind.SCHEDULED_ARRIVAL),
            actualDepUtc = utc(FlightTimes.Kind.ACTUAL_DEPARTURE),
            actualArrUtc = utc(FlightTimes.Kind.ACTUAL_ARRIVAL),
            takeoffUtc = utc(FlightTimes.Kind.TAKEOFF),
            landingUtc = utc(FlightTimes.Kind.LANDING),
            depTerminal = depTerminal.trim(),
            depGate = depGate.trim().uppercase(Locale.ROOT),
            depRunway = depRunway.trim().uppercase(Locale.ROOT),
            arrTerminal = arrTerminal.trim(),
            arrGate = arrGate.trim().uppercase(Locale.ROOT),
            arrRunway = arrRunway.trim().uppercase(Locale.ROOT),
            baggageBelt = baggageBelt.trim(),
            bookingReference = booking.trim().uppercase(Locale.ROOT),
            payments = payments,
            cancelled = cancelled,
            divertedTo = airportFieldCode(divertedTo, ref), // a known airport's code, or none
            operatingAirlineCode = operatingCode,
            operatingAirlineName = if (operatingCode.isEmpty()) operatingAirline.trim() else "",
            operatingFlightNumber = operatingNumber,
            confirmed = confirmed,
            trackDistance = editing?.trackDistance, // the track stays attached
            scheduledEstimated = estimated,
            grouped = grouped,
        ).let { f ->
            if (editing == null) return@let f
            var kept = f
            if (airline == airlineShown) kept = kept.copy(airlineIata = editing.airlineIata, airlineIcao = editing.airlineIcao, airlineName = editing.airlineName)
            if (dep == depShown) kept = kept.copy(
                departureIata = editing.departureIata, departureIcao = editing.departureIcao, departureName = editing.departureName,
                departureCity = editing.departureCity, departureCountry = editing.departureCountry, depUtcOffset = editing.depUtcOffset,
            )
            if (arr == arrShown) kept = kept.copy(
                arrivalIata = editing.arrivalIata, arrivalIcao = editing.arrivalIcao, arrivalName = editing.arrivalName,
                arrivalCity = editing.arrivalCity, arrivalCountry = editing.arrivalCountry, arrUtcOffset = editing.arrUtcOffset,
            )
            if (dep == depShown && arr == arrShown) kept = kept.copy(distance = editing.distance)
            if (aircraft == aircraftShown) kept = kept.copy(aircraftType = editing.aircraftType, aircraftName = editing.aircraftName)
            // A number whose airline and digits are as they were stays exactly as stored: more than four digits, its
            // spacing ("LH 400").
            if (airline == airlineShown && flightDigits == digitsShown) kept = kept.copy(flightNumber = editing.flightNumber)
            if (operatingAirline == operatingShown) {
                kept = kept.copy(operatingAirlineCode = editing.operatingAirlineCode, operatingAirlineName = editing.operatingAirlineName)
                if (operatingDigits == operatingDigitsShown) kept = kept.copy(operatingFlightNumber = editing.operatingFlightNumber)
            }
            // A time left as it was, at an airport left as it was, keeps exactly its UTC instant (read again from its
            // clock it could move by an hour across a daylight-saving change).
            fun same(kind: FlightTimes.Kind) = flightDate == editing.flightDate &&
                times[kind.ordinal] == timesAtStart[kind.ordinal] && shownDates[kind.ordinal] == datesAtStart[kind.ordinal] &&
                (if (kind.departureSide) dep == depShown else arr == arrShown)
            if (same(FlightTimes.Kind.SCHEDULED_DEPARTURE)) kept = kept.copy(depUtc = editing.depUtc)
            if (same(FlightTimes.Kind.SCHEDULED_ARRIVAL)) kept = kept.copy(arrUtc = editing.arrUtc)
            if (same(FlightTimes.Kind.ACTUAL_DEPARTURE)) kept = kept.copy(actualDepUtc = editing.actualDepUtc)
            if (same(FlightTimes.Kind.ACTUAL_ARRIVAL)) kept = kept.copy(actualArrUtc = editing.actualArrUtc)
            if (same(FlightTimes.Kind.TAKEOFF)) kept = kept.copy(takeoffUtc = editing.takeoffUtc)
            if (same(FlightTimes.Kind.LANDING)) kept = kept.copy(landingUtc = editing.landingUtc)
            // A given duration (a file's; the app's estimate isn't kept) stays while the date, the airports and every
            // time are as they were: the form has no field for it, so it would otherwise be gone.
            if (editing.durationMinutes > 0 && FlightTimes.Kind.entries.all { same(it) }) {
                kept = kept.copy(durationMinutes = editing.durationMinutes)
            }
            kept
        }
        onSave(flight)
    }

    // The date or time being picked, if any.
    var pickingDate by remember { mutableStateOf<DateTarget?>(null) }
    var pickingTime by remember { mutableStateOf<FlightTimes.Kind?>(null) }
    // The sections folded away until opened.
    val open = rememberSaveable(saver = TextListSaver) { mutableStateListOf<String>() }
    fun toggle(section: String) { if (section in open) open.remove(section) else open.add(section) }

    /**
     * "Frankfurt · UTC+1": an end's airport, and in local time its offset from UTC: at the first of that side's times
     * ([departure] side or not; the planned one first) on its date, so a clock-change day shows the offset they have,
     * else at noon on the flight date.
     */
    fun placeLabel(text: String, fallback: String, departure: Boolean? = null): String {
        val code = airportFieldCode(text, ref)
        val airport = if (code.isEmpty()) null else ref?.let { r -> r.airportOn(code, flightDate) ?: r.airport(code) }
        val city = airport?.city?.ifEmpty { airport.name }.orEmpty().ifEmpty { code.ifEmpty { fallback } }
        if (timeInUtc) return city
        val zone = FlightTimes.zoneOf(airport) ?: return city
        val at = departure?.let { side ->
            FlightTimes.Kind.entries.filter { it.departureSide == side }
                .sortedBy { if (it == FlightTimes.Kind.SCHEDULED_DEPARTURE || it == FlightTimes.Kind.SCHEDULED_ARRIVAL) 0 else 1 }
                .firstNotNullOfOrNull { k ->
                    val c = parseClock(times[k.ordinal]) ?: return@firstNotNullOfOrNull null
                    val d = shownDates[k.ordinal] ?: return@firstNotNullOfOrNull null
                    java.time.LocalDateTime.of(java.time.LocalDate.ofEpochDay(Math.floorDiv(d, DAY_MS)), java.time.LocalTime.of(c / 60, c % 60))
                }
        }
        // atZone: a clock the clocks skipped is read an hour later, as it is saved ([skippedNote]), with that hour's offset.
        val offset = (if (at != null) at.atZone(zone).offset else zone.rules.getOffset(java.time.Instant.ofEpochMilli(flightDate + DAY_MS / 2)))
            .totalSeconds / 60
        return "$city · ${utcLabel(offset)}"
    }

    /**
     * A local time that the clocks skipped on its day (they went forward), said as it will be saved: an hour later,
     * as the airport's clocks read then. Null for a time that exists, or in UTC.
     */
    fun skippedNote(kind: FlightTimes.Kind): String? {
        if (timeInUtc) return null
        val c = parseClock(times[kind.ordinal]) ?: return null
        val d = shownDates[kind.ordinal] ?: return null
        val code = airportFieldCode(if (kind.departureSide) dep else arr, ref)
        val airport = if (code.isEmpty()) null else ref?.let { r -> r.airportOn(code, flightDate) ?: r.airport(code) }
        val zone = FlightTimes.zoneOf(airport) ?: return null
        val local = java.time.LocalDateTime.of(java.time.LocalDate.ofEpochDay(Math.floorDiv(d, DAY_MS)), java.time.LocalTime.of(c / 60, c % 60))
        if (zone.rules.getValidOffsets(local).isNotEmpty()) return null
        val saved = local.atZone(zone).toLocalTime()
        return "${timeTitles.getValue(kind)}: there was no ${Format.time(c / 60, c % 60)} there that day, as the clocks went forward. " +
            "It's saved as ${Format.time(saved.hour, saved.minute)}."
    }

    /** Days after the flight date of the time of [kind] (0 without a date). */
    fun dayOf(kind: FlightTimes.Kind): Int = shownDates[kind.ordinal]?.let { Math.floorDiv(it - shownFlightDate, DAY_MS).toInt() } ?: 0

    // What the form holds, to tell a change before leaving: taken at once, from the flight as it was (its stored dates
    // show the same before and after they turn automatic, so the reference data needn't be there yet), and kept in saved
    // state with the form. Plain values only (payments as their fields), as saved state takes them.
    val formNow = listOf(
        flightDate, flightDigits, airline, dep, arr, aircraft, registration, seat, cabinClass, seatType, flightReason, notes,
        dataSource, confirmed, times.toList(), shownDates, depTerminal, depGate, depRunway, arrTerminal, arrGate, arrRunway,
        baggageBelt, booking, advanced, draftValues(drafts), price, priceCurrency, priceDate, cancelled, estimated, divertedTo,
        operatingAirline, operatingDigits,
    )
    val formAtStart = rememberSaveable { ArrayList(formNow) }
    var leaving by remember { mutableStateOf(false) }
    // Read when leaving, not captured: Back's handler can be one from an earlier composition, which saw the form unchanged.
    val changed = rememberUpdatedState(formAtStart != formNow)
    fun leave() {
        if (changed.value) leaving = true else onCancel()
    }
    BackHandler { leave() }
    if (leaving) {
        AlertDialog(
            onDismissRequest = { leaving = false },
            title = { Text("Discard the changes?") },
            text = { Text(if (editing == null) "This flight won't be added." else "The flight stays as it was.") },
            confirmButton = { TextButton(onClick = { leaving = false; onCancel() }) { Text("Discard") } },
            dismissButton = { TextButton(onClick = { leaving = false }) { Text("Keep editing") } },
        )
    }

    pickingDate?.let { target ->
        DateDialog(
            initial = if (target == DateTarget.FLIGHT) shownFlightDate else paymentPickerStart(priceDate, emptyList(), shownFlightDate),
            onPicked = { if (target == DateTarget.FLIGHT) setFlightDate(it) else priceDate = it },
            onDismiss = { pickingDate = null },
        )
    }
    pickingTime?.let { kind ->
        val i = kind.ordinal
        val day = dayOf(kind)
        TimeDialog(
            title = timeTitles.getValue(kind) + " · " + placeLabel(if (kind.departureSide) dep else arr, if (kind.departureSide) "Departure" else "Arrival").substringBefore(" · "),
            // An empty time opens near the times there are, not at noon.
            initial = pickerStart(kind, times.map { parseClock(it) }),
            day = day,
            flightDate = shownFlightDate,
            onSet = { minutes, chosen ->
                times[i] = Format.clock24(minutes / 60, minutes % 60)
                // A day picked here is kept; otherwise the time's date keeps following the flight date and the times before it.
                if (chosen != null && chosen != day) pickedDates[i] = shownFlightDate + chosen * DAY_MS
            },
            onClear = if (times[i].isNotBlank()) ({ times[i] = ""; pickedDates[i] = null }) else null,
            onDismiss = { pickingTime = null },
        )
    }

    // A price, currency or payment that can't be read isn't dropped quietly: the field says so, and Save waits.
    val currencyBad = { c: String -> c.isNotBlank() && !c.trim().matches(Regex("[A-Za-z]{3}")) }
    val paymentsOk = when {
        inTrip -> true
        advanced -> drafts.none { d ->
            adjustmentError(d.adjustment) || // no cashback over 100 %
                (d.amount.isNotBlank() && parseAmount(d.amount) == null) ||
                (book.method(d.method)?.isPoints != true && currencyBad(d.currency))
        }
        else -> (price.isBlank() || parseAmount(price) != null) && (priceCurrency.isBlank() || currencyCode().isNotEmpty())
    }
    // Only airports the app knows (each with its time zone); until the reference data is read, none is.
    val depKnown = airportOf(dep) != null
    val arrKnown = airportOf(arr) != null
    val divertedKnown = divertedTo.isBlank() || airportOf(divertedTo) != null
    val canSave = depKnown && arrKnown && divertedKnown && paymentsOk
    Scaffold(
        topBar = {
            ScreenTopBar(
                title = if (editing == null) "Add flight" else "Edit flight",
                navigationIcon = {
                    IconButton(onClick = ::leave) { Icon(Icons.Default.Close, contentDescription = "Close without saving") }
                },
                actions = {
                    Button(onClick = { save() }, enabled = canSave, modifier = Modifier.padding(end = 8.dp)) { Text("Save") }
                },
            )
        },
        contentWindowInsets = WindowInsets(0),
    ) { pad ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                // Above the keyboard, so the field being typed in scrolls into view.
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Always open: the flight and its times.
            FormSection("Flight") {
                // The flight number as wide as its label needs on one line (at most half the row), the date taking the
                // rest: on a phone 411 dp wide even the widest date fits on one line beside it. A date on two lines
                // makes the flight number as tall.
                BoxWithConstraints {
                    val numberLabel = "Flight number"
                    val labelStyle = MaterialTheme.typography.bodyLarge // the label's in the empty field
                    val measurer = rememberTextMeasurer()
                    val labelWidth = remember(measurer, labelStyle) { measurer.measure(numberLabel, labelStyle, maxLines = 1, softWrap = false).size.width }
                    // The field's padding on either side of its label (16 dp), and a hair to spare.
                    val numberWidth = minOf(with(LocalDensity.current) { labelWidth.toDp() } + 33.dp, (maxWidth - 10.dp) / 2)
                    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        // Below the room an outlined field keeps above its box for the label (8 dp), so that the two boxes line up.
                        PickerField("Date", Format.dateWithWeekday(shownFlightDate), onClick = { pickingDate = DateTarget.FLIGHT }, Modifier.weight(1f).padding(top = 8.dp).fillMaxHeight())
                        // Digits (and a letter after them) only; the airline's code stands before them.
                        OutlinedTextField(
                            value = flightDigits,
                            onValueChange = { typed ->
                                // With no airline, an airline code typed before the digits ("XX901") becomes the
                                // airline's, shown before them.
                                if (airline.isBlank() && designator.isEmpty()) {
                                    val (code, number) = numberWithCode(typed, flightDigits)
                                    if (code != null) airline = code
                                    flightDigits = number
                                } else {
                                    flightDigits = numberPart(typed)
                                }
                            },
                            label = { Text(numberLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            prefix = if (designator.isEmpty()) null else { { Text(designator) } },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, capitalization = KeyboardCapitalization.Characters),
                            modifier = Modifier.width(numberWidth).fillMaxHeight(),
                        )
                    }
                }
                AutoCompleteField("Airline", airline, { airline = it }, airlineOpts, Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        val unknown = "Not a known airport code"
                        AutoCompleteField("From", dep, { dep = it }, airportOpts,
                            isError = ref != null && dep.isNotBlank() && !depKnown, supportingText = unknown.takeIf { ref != null && dep.isNotBlank() && !depKnown })
                        AutoCompleteField("To", arr, { arr = it }, airportOpts,
                            isError = ref != null && arr.isNotBlank() && !arrKnown, supportingText = unknown.takeIf { ref != null && arr.isNotBlank() && !arrKnown })
                    }
                    IconButton(onClick = { val d = dep; dep = arr; arr = d }) {
                        Icon(Icons.Default.SwapVert, contentDescription = "Swap the airports", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            FormSection("Times", trailing = if (timeInUtc) "Times in UTC" else "Local time at each airport") {
                // Each arrival time under its departure counterpart: planned, gate, runway.
                for ((side, kinds) in listOf(
                    true to listOf(FlightTimes.Kind.SCHEDULED_DEPARTURE, FlightTimes.Kind.ACTUAL_DEPARTURE, FlightTimes.Kind.TAKEOFF),
                    false to listOf(FlightTimes.Kind.SCHEDULED_ARRIVAL, FlightTimes.Kind.ACTUAL_ARRIVAL, FlightTimes.Kind.LANDING),
                )) {
                    Text(
                        placeLabel(if (side) dep else arr, if (side) "Departure" else "Arrival", departure = side),
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        kinds.forEach { kind ->
                            TimeSlot(timeLabels.getValue(kind), times[kind.ordinal], dayOf(kind), onClick = { pickingTime = kind }, Modifier.weight(1f))
                        }
                    }
                    kinds.mapNotNull { skippedNote(it) }.forEach { note ->
                        Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                CheckRow("Planned times are estimates", estimated, { estimated = it },
                    info = "The scheduled times are estimates, for example for an old flight added from memory.")
            }

            // Folded until opened, each with what it holds.
            FoldedSection("Gates and runways", gatesSummary(depTerminal, depGate, depRunway, arrTerminal, arrGate, arrRunway, baggageBelt), "gates" in open, { toggle("gates") }) {
                Text("Departure", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TerminalField(depTerminal) { depTerminal = it }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SmallField("Gate", depGate, { depGate = it }, Modifier.weight(1f))
                    SmallField("Runway", depRunway, { depRunway = it }, Modifier.weight(1f))
                }
                Text("Arrival", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TerminalField(arrTerminal) { arrTerminal = it }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SmallField("Gate", arrGate, { arrGate = it }, Modifier.weight(1f))
                    SmallField("Runway", arrRunway, { arrRunway = it }, Modifier.weight(1f))
                }
                SmallField("Baggage belt", baggageBelt, { baggageBelt = it }, Modifier.fillMaxWidth())
            }
            FoldedSection("Aircraft", summaryOf(aircraft, registration), "aircraft" in open, { toggle("aircraft") }) {
                AutoCompleteField("Aircraft", aircraft, { aircraft = it }, planeOpts)
                SmallField("Registration", registration, { registration = it }, Modifier.fillMaxWidth())
            }
            FoldedSection("Seat", summaryOf(seat, cabinClass, seatType, flightReason), "seat" in open, { toggle("seat") }) {
                SmallField("Seat", seat, { seat = it }, Modifier.fillMaxWidth())
                ChipChoice("Class", cabinClass, cabinClassOptions) { cabinClass = it }
                ChipChoice("Seat type", seatType, seatTypeOptions) { seatType = it }
                ChipChoice("Reason", flightReason, flightReasonOptions) { flightReason = it }
            }
            // A flight that continues a trip has no booking or price of its own: the trip's are on its first flight,
            // shown here in grey. One that has its own shows them in grey too, with a button to clear them.
            val ownPayment = booking.isNotBlank() || price.isNotBlank() || drafts.isNotEmpty()
            val tripPayment = tripFirst?.takeIf { inTrip && !ownPayment }
            val shownBooking = tripPayment?.bookingReference ?: booking
            // When it was bought: the earliest payment date.
            val shownPurchase = when {
                tripPayment != null -> Payments.boughtOn(tripPayment.payments)
                advanced -> drafts.mapNotNull { it.date }.minOrNull()
                else -> priceDate?.takeIf { price.isNotBlank() }
            }
            // What the payments come to, in the first one's currency (or in parts), as the details will show it.
            val draftTotal = if (advanced) {
                Payments.price(Flight(id = "", flightDate = shownFlightDate, payments = drafts.mapNotNull { it.toPayment(book) }), book)
            } else null
            val priceText = when {
                tripPayment != null -> Payments.price(tripPayment, book)
                draftTotal != null -> draftTotal
                else -> parseAmount(price)?.let { (amount, currency) -> Format.money(amount, currencyCode().ifBlank { currency }) }
            }
            FoldedSection(
                "Booking and price",
                summaryOf(shownBooking, priceText.orEmpty(), shownPurchase?.let { "bought " + Format.date(it) }.orEmpty()),
                "booking" in open, { toggle("booking") },
            ) {
                if (inTrip) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (ownPayment) "This flight continues a trip, but has a booking or price of its own. The trip's go on its first flight."
                            else "This flight continues a trip. Its booking and price are the trip's, from its first flight.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        if (ownPayment) {
                            TextButton(onClick = {
                                booking = ""
                                price = ""
                                drafts = emptyList()
                                advanced = false
                                priceDate = null
                            }) { Text("Clear") }
                        }
                    }
                }
                // Only letters (of any alphabet), digits and "-", in capitals, as the Dashboard takes it ([bookingTyped]).
                OutlinedTextField(
                    value = shownBooking, onValueChange = { booking = bookingTyped(it) }, label = { Text("Booking reference") },
                    singleLine = true, enabled = !inTrip,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (inTrip) {
                    // The trip's price (or this flight's own, to clear): shown, not edited here.
                    OutlinedTextField(
                        value = priceText.orEmpty(), onValueChange = {}, label = { Text("Price") }, singleLine = true, enabled = false,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else if (!advanced) {
                    // Picked from the list like an airline or airport (by code or name); only the code stays in the field.
                    AutoCompleteField(
                        "Currency", priceCurrency, { priceCurrency = it.substringBefore(" · ") }, currencyOpts, Modifier.fillMaxWidth(),
                        isError = priceCurrency.isNotBlank() && currencyCode().isEmpty(),
                    )
                    OutlinedTextField(
                        value = price,
                        onValueChange = { price = it },
                        label = { Text("Price") },
                        singleLine = true,
                        isError = price.isNotBlank() && parseAmount(price) == null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    PickerField(
                        "Paid on", priceDate?.let { Format.dateWithWeekday(it) }.orEmpty(),
                        onClick = { pickingDate = DateTarget.PAYMENT }, Modifier.fillMaxWidth(),
                        onClear = priceDate?.let { { priceDate = null } },
                    )
                    TextButton(onClick = {
                        drafts = draftsFromPrice(price, priceCurrency, priceDate)
                        advanced = true
                    }) { Text("Advanced: payment methods, payees, several payments") }
                } else {
                    // The airlines the built-in payees stand for, as typed in this form; no operating one when it is
                    // the ticketing airline (a code counts as the airline it names), so it isn't offered twice.
                    fun airlineName(text: String) = text.substringAfter(" · ").substringBefore(" (").trim()
                    fun named(text: String) = fieldCode(text, 2, 3).let { code -> ref?.airlineOn(code, flightDate) ?: ref?.airline(code) }?.name ?: airlineName(text)
                    val operating = operatingAirline.takeIf { it.isNotBlank() && !named(it).equals(named(airline), ignoreCase = true) }
                    PaymentsEditor(
                        drafts, { drafts = it }, book, airlineName(airline), operating?.let(::airlineName).orEmpty(), currencyOpts,
                        currencyCode().ifEmpty { Units.currency }, actions ?: PaymentActions({ _, _ -> }, { _, _ -> }),
                        flightDate = shownFlightDate,
                    )
                    val plain = drafts.size <= 1 && drafts.none { d ->
                        d.method != null || d.payee != null || d.adjustment.isNotBlank() || d.item != Payment.Item.TICKET
                    }
                    if (plain) {
                        TextButton(onClick = {
                            drafts.firstOrNull()?.let { d -> price = d.amount; priceCurrency = d.currency.ifEmpty { priceCurrency }; priceDate = d.date }
                            if (drafts.isEmpty()) { price = ""; priceDate = null }
                            drafts = emptyList()
                            advanced = false
                        }) { Text("Back to a single price") }
                    }
                    if (draftTotal?.isNotEmpty() == true) {
                        Text("In all: $draftTotal", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    }
                }
            }
            FoldedSection(
                "Codeshare, cancellation, diversion",
                when {
                    cancelled -> "Cancelled"
                    divertedTo.isNotBlank() -> "Diverted to ${fieldCode(divertedTo).ifEmpty { divertedTo.trim() }}"
                    operatingAirline.isNotBlank() || operatingNumber.isNotBlank() -> "Operated by " + summaryOf(operatingAirline, operatingNumber)
                    else -> "Flown as booked"
                },
                "status" in open, { toggle("status") },
            ) {
                // Clearing the operating airline clears its number with it, at once: it isn't saved without one.
                AutoCompleteField(
                    "Operating airline (codeshare)", operatingAirline,
                    { operatingAirline = it; if (it.isBlank()) operatingDigits = "" }, airlineOpts,
                )
                // Digits (and a letter) only; the operating airline's code stands before them, as on the flight number.
                // Only with an operating airline: without one, the field takes no number but can still be emptied (a
                // stored number without an airline, from an import, which stays while left as it is).
                OutlinedTextField(
                    value = operatingDigits,
                    onValueChange = { operatingDigits = numberPart(it) },
                    label = { Text("Operating flight number") },
                    prefix = if (operatingDesignator.isEmpty()) null else { { Text(operatingDesignator) } },
                    enabled = operatingAirline.isNotBlank() || operatingDigits.isNotEmpty(),
                    supportingText = if (operatingAirline.isNotBlank()) null else { { Text("Needs the operating airline") } },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, capitalization = KeyboardCapitalization.Characters),
                    modifier = Modifier.fillMaxWidth(),
                )
                CheckRow("Cancelled", cancelled, { cancelled = it },
                    info = "Cancelled flights stay in the list but are left out of statistics and the map.")
                AutoCompleteField("Diverted to", divertedTo, { divertedTo = it }, airportOpts,
                    isError = ref != null && !divertedKnown, supportingText = "Not a known airport code".takeIf { ref != null && !divertedKnown })
            }
            FoldedSection(
                "Notes and data source",
                notes.trim().lineSequence().firstOrNull().orEmpty().ifEmpty { if (dataSource.isNotBlank()) "Data source recorded" else "" },
                "notes" in open, { toggle("notes") },
            ) {
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Notes") },
                    minLines = 3, // and grows with the text
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = dataSource,
                    onValueChange = { dataSource = it },
                    label = { Text("Data source") },
                    supportingText = { Text("Where this flight's details came from. The flight's page shows it from its menu only.") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (hasWarnings || confirmed) {
                CheckRow("Confirm data is accurate", confirmed, { confirmed = it },
                    info = "Hides this flight's ⚠️ warnings. Errors can't be hidden; fix the data instead.")
            }
        }
    }
}

/** "10:55", "1055", "955", "10.55" or "10h55" as minutes after midnight; null when empty or not a time. */
internal fun parseClock(text: String): Int? {
    val m = Regex("""^\s*(\d{1,2})\s*[:.h]?\s*(\d{2})\s*$""").find(text) ?: return null
    val h = m.groupValues[1].toInt()
    val min = m.groupValues[2].toInt()
    return if (h in 0..23 && min in 0..59) h * 60 + min else null
}

/** A checkbox with its label; the (i) button next to it explains it in a dialog. */
@Composable
private fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit, info: String) {
    var showInfo by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).toggleable(value = checked, onValueChange = onChange, role = Role.Checkbox),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = checked, onCheckedChange = null)
            Text(label, modifier = Modifier.padding(start = 8.dp))
        }
        IconButton(onClick = { showInfo = true }) {
            Icon(Icons.Outlined.Info, contentDescription = "About \"$label\"", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (showInfo) {
        AlertDialog(
            onDismissRequest = { showInfo = false },
            title = { Text(label) },
            text = { Text(info) },
            confirmButton = { TextButton(onClick = { showInfo = false }) { Text("OK") } },
        )
    }
}

@Composable
internal fun SmallField(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    OutlinedTextField(value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true, enabled = enabled, modifier = modifier)
}

/**
 * A terminal: a number or letter ("4", "B", shown as "Terminal 4") or a name of its own, shown as typed ("Evans
 * Terminal", "T2"). Full width, as such names are long.
 */
@Composable
private fun TerminalField(value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text("Terminal") },
        placeholder = { Text("e.g. 4, B, T2 or Evans Terminal") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
        modifier = Modifier.fillMaxWidth(),
    )
}

private const val DAY_MS = 86_400_000L

private enum class DateTarget { FLIGHT, PAYMENT } // the flight date, or the single price's payment date

/** The times as the form's slots name them, and as the time picker's title does. */
private val timeLabels = mapOf(
    FlightTimes.Kind.SCHEDULED_DEPARTURE to "Planned",
    FlightTimes.Kind.ACTUAL_DEPARTURE to "Gate out",
    FlightTimes.Kind.TAKEOFF to "Takeoff",
    FlightTimes.Kind.LANDING to "Landing",
    FlightTimes.Kind.ACTUAL_ARRIVAL to "Gate in",
    FlightTimes.Kind.SCHEDULED_ARRIVAL to "Planned",
)
private val timeTitles = mapOf(
    FlightTimes.Kind.SCHEDULED_DEPARTURE to "Planned departure",
    FlightTimes.Kind.ACTUAL_DEPARTURE to "Gate out",
    FlightTimes.Kind.TAKEOFF to "Takeoff",
    FlightTimes.Kind.LANDING to "Landing",
    FlightTimes.Kind.ACTUAL_ARRIVAL to "Gate in",
    FlightTimes.Kind.SCHEDULED_ARRIVAL to "Planned arrival",
)

/** The days a time can be on, around the flight date. */
private val DAY_CHOICES = listOf(-2, -1, 0, 1, 2)

/** "+1", "−2", "0". */
private fun dayLabel(day: Int): String = when {
    day > 0 -> "+$day"
    day < 0 -> "−${-day}"
    else -> "0"
}

/** "UTC+1", "UTC+5:30", "UTC−4", "UTC". */
internal fun utcLabel(minutes: Int): String {
    if (minutes == 0) return "UTC"
    val a = kotlin.math.abs(minutes)
    return "UTC" + (if (minutes > 0) "+" else "−") + (a / 60) + if (a % 60 != 0) ":%02d".format(Locale.ROOT, a % 60) else ""
}

/** The values that are given, " · " between them. */
private fun summaryOf(vararg parts: String): String = parts.map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" · ")

/** "T1 · Gate Z25 · 25C → T1 · Gate 7 · 04L · Belt 12". */
private fun gatesSummary(depT: String, depG: String, depR: String, arrT: String, arrG: String, arrR: String, belt: String): String {
    fun end(t: String, g: String, r: String) = summaryOf(terminalAndGate(t, g), r)
    val d = end(depT, depG, depR)
    val a = end(arrT, arrG, arrR)
    return summaryOf(if (d.isEmpty() && a.isEmpty()) "" else "${d.ifEmpty { "—" }} → ${a.ifEmpty { "—" }}", belt.trim().takeIf { it.isNotEmpty() }?.let { "Belt $it" }.orEmpty())
}

private val fieldShape = RoundedCornerShape(4.dp) // as the outlined text fields

/** A section that is always open. */
@Composable
internal fun FormSection(title: String, trailing: String? = null, content: @Composable ColumnScope.() -> Unit) {
    PanelCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
            trailing?.let { Text(it, style = TextStyle(fontSize = 12.sp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

/** A section folded to one line, its title and what it holds, until a tap opens it. */
@Composable
private fun FoldedSection(title: String, summary: String, open: Boolean, onToggle: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    PanelCard(contentPadding = PaddingValues(0.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 60.dp)
                .clickable(onClickLabel = if (open) "Fold $title" else "Open $title", onClick = onToggle)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                if (!open) {
                    Text(summary.ifEmpty { "None" }, style = TextStyle(fontSize = 13.sp), color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Icon(if (open) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, contentDescription = null, tint = colors.onSurfaceVariant)
        }
        if (open) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
        }
    }
}

/** A date, shown like a text field; a tap opens the date picker. [onClear], when given, empties it. */
@Composable
internal fun PickerField(
    label: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClear: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier
            .heightIn(min = 56.dp)
            .clip(fieldShape)
            .border(1.dp, if (enabled) colors.outline else colors.outline.copy(alpha = 0.4f), fieldShape)
            .clickable(enabled = enabled, onClickLabel = "Pick the ${label.lowercase()}", onClick = onClick)
            .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = TextStyle(fontSize = 12.sp), color = colors.onSurfaceVariant)
            Text(
                value.ifEmpty { "—" }, style = MaterialTheme.typography.bodyLarge,
                color = if (value.isEmpty() || !enabled) colors.onSurfaceVariant else colors.onSurface,
            )
        }
        if (onClear != null && enabled) {
            IconButton(onClick = onClear) { Icon(Icons.Default.Close, contentDescription = "Clear the ${label.lowercase()}") }
        } else {
            Icon(Icons.Default.DateRange, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.padding(end = 12.dp))
        }
    }
}

/**
 * One time ([time]: "13:05", as the form keeps it): its name, the time on the chosen clock and, on another day than the
 * flight date, "+1"; a tap opens the time picker.
 */
@Composable
internal fun TimeSlot(label: String, time: String, day: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val shown = parseClock(time)?.let { Format.time(it / 60, it % 60) }.orEmpty()
    Column(
        modifier
            .heightIn(min = 56.dp)
            .clip(fieldShape)
            .border(1.dp, colors.outline, fieldShape)
            .clickable(onClickLabel = "Pick the time: $label", onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(label, style = TextStyle(fontSize = 12.sp), color = colors.onSurfaceVariant, maxLines = 1)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                shown.ifEmpty { "—" }, style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (shown.isEmpty()) FontWeight.Normal else FontWeight.Medium,
                color = if (shown.isEmpty()) colors.onSurfaceVariant else colors.onSurface,
            )
            if (shown.isNotEmpty() && day != 0) {
                Text(dayLabel(day), Modifier.padding(start = 3.dp, bottom = 2.dp), style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = colors.primary)
            }
        }
    }
}

/**
 * Picks a time on the dial and, when [day] is given, its day: −2 to +2 days from [flightDate], with the date it makes.
 * [onSet] gets the minutes after midnight and the day (null without the day choice). [onClear] empties the time.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TimeDialog(
    title: String,
    initial: Int?,
    day: Int?,
    flightDate: Long,
    onSet: (minutes: Int, day: Int?) -> Unit,
    onClear: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val state = rememberTimePickerState(initialHour = (initial ?: 12 * 60) / 60, initialMinute = (initial ?: 0) % 60, is24Hour = Format.uses24Hour())
    var chosen by remember { mutableStateOf(day) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TimePicker(state)
                if (day != null) {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        DAY_CHOICES.forEachIndexed { i, d ->
                            SegmentedButton(
                                selected = chosen == d,
                                onClick = { chosen = d },
                                shape = SegmentedButtonDefaults.itemShape(i, DAY_CHOICES.size),
                                icon = {},
                            ) { Text(dayLabel(d)) }
                        }
                    }
                    Text(
                        Format.dateWithWeekday(flightDate + (chosen ?: 0) * DAY_MS),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSet(state.hour * 60 + state.minute, chosen); onDismiss() }) { Text("OK") }
        },
        dismissButton = {
            Row {
                if (onClear != null) TextButton(onClick = { onClear(); onDismiss() }) { Text("Clear") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

/** Picks a date ([initial] and the result as UTC-midnight millis, as flight dates are kept). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DateDialog(initial: Long, onPicked: (Long) -> Unit, onDismiss: () -> Unit) {
    val state = rememberDatePickerState(initialSelectedDateMillis = initial)
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = { state.selectedDateMillis?.let(onPicked); onDismiss() }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    ) {
        DatePicker(
            state,
            // The date picked as the app writes dates (the picker's own heading follows the phone's language instead).
            headline = {
                state.selectedDateMillis?.let {
                    Text(Format.date(it), style = MaterialTheme.typography.headlineLarge, modifier = Modifier.padding(start = 24.dp, end = 12.dp, bottom = 12.dp))
                }
            },
        )
    }
}

/** One of [options] as buttons; a tap on the chosen one clears it. A value from elsewhere shows as an option too. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChipChoice(label: String, value: String, options: List<String>, onChange: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val shown = if (value.isBlank() || options.any { it.equals(value, ignoreCase = true) }) options else options + value
            shown.forEach { option ->
                val selected = option.equals(value, ignoreCase = true)
                FilterChip(selected = selected, onClick = { onChange(if (selected) "" else option) }, label = { Text(option) })
            }
        }
    }
}
