package pl.u8cat.arctern.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Commute
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import pl.u8cat.arctern.data.Airport
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightTimes
import pl.u8cat.arctern.data.LandTravel
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.ui.ScreenTopBar
import pl.u8cat.arctern.util.Connections
import pl.u8cat.arctern.util.Format
import pl.u8cat.arctern.util.LandTravels
import pl.u8cat.arctern.util.TimeMode
import pl.u8cat.arctern.util.Units
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

private const val DAY_MS = 86_400_000L

/** Which end of the journey a picker is for. */
private enum class End { DEPARTURE, ARRIVAL }

/**
 * Adds a land travel, or edits [editing]: its two airports, and when it left and arrived, each a date and a time typed
 * in the time mode as a flight's are: local at that end's airport, or UTC ([LandTravels.zone]). [flights] and [now]
 * give where the pickers start for a new one ([LandTravels.startNear]); with the [others] land travels, they also tell
 * whether it connects the legs around it as the form holds it ([Connections.landIssues]), an error shown but not
 * stopping Save, as a flight's. [onDelete], for one being edited, deletes it once the user confirms. Everything typed is kept in saved state, and leaving with changes asks first, as the flight
 * form does. Needs the reference data ([ref]) for the airports' time zones.
 */
@Composable
internal fun LandTravelFormScreen(
    ref: ReferenceData,
    editing: LandTravel?,
    flights: List<Flight>,
    others: List<LandTravel>,
    now: Long,
    onSave: (LandTravel) -> Unit,
    onDelete: (() -> Unit)?,
    onCancel: () -> Unit,
) {
    // Typed in the time mode of when the form opened: a mode changed in Settings meanwhile doesn't read them the other way.
    val timeInUtc = rememberSaveable { Units.time == TimeMode.UTC }
    val today = remember { LocalDate.now().toEpochDay() * DAY_MS }
    val fromShown = remember(editing) { editing?.let { LandTravels.code(it.departureIata, it.departureIcao) }.orEmpty() }
    val toShown = remember(editing) { editing?.let { LandTravels.code(it.arrivalIata, it.arrivalIcao) }.orEmpty() }
    // Each end's date (UTC-midnight millis) and time ("HH:MM") as the travel had them, in the zone they are typed in.
    val depAtStart = remember(editing) {
        editing?.let { LandTravels.wall(it.departureUtc, LandTravels.zone(LandTravels.airport(ref, fromShown, it.travelDate), timeInUtc)) }
    }
    val arrAtStart = remember(editing) {
        editing?.let { LandTravels.wall(it.arrivalUtc, LandTravels.zone(LandTravels.airport(ref, toShown, it.travelDate), timeInUtc)) }
    }
    fun clockText(minutes: Int?) = minutes?.let { Format.clock24(it / 60, it % 60) }.orEmpty()
    var from by rememberSaveable { mutableStateOf(fromShown) }
    var to by rememberSaveable { mutableStateOf(toShown) }
    var depDate by rememberSaveable { mutableStateOf(depAtStart?.first) }
    var depTime by rememberSaveable { mutableStateOf(clockText(depAtStart?.second)) }
    var arrDate by rememberSaveable { mutableStateOf(arrAtStart?.first) }
    var arrTime by rememberSaveable { mutableStateOf(clockText(arrAtStart?.second)) }
    // Whether the arrival's date was picked for it in this edit: until then it follows the departure's ([arrivalDateAfter]).
    var arrDatePicked by rememberSaveable { mutableStateOf(false) }

    val airportOpts = suggestionsOf(Suggest.AIRPORTS, ref) // made off the main thread, once per reference data
    val fromCode = airportFieldCode(from, ref)
    val toCode = airportFieldCode(to, ref)
    // Airports as on the travel's date (codes move between airports over the years).
    val fromAirport = LandTravels.airport(ref, fromCode, depDate ?: editing?.travelDate ?: today)
    val toAirport = LandTravels.airport(ref, toCode, arrDate ?: depDate ?: editing?.travelDate ?: today)
    val depZone = LandTravels.zone(fromAirport, timeInUtc)
    val arrZone = LandTravels.zone(toAirport, timeInUtc)
    fun instant(date: Long?, time: String, zone: ZoneId): Long? {
        val minutes = parseClock(time) ?: return null
        return date?.let { LandTravels.instant(it, minutes, zone) }
    }
    // An airport left as it was: its code, however the field shows it (picked again from the list, typed in lower case).
    val fromSame = editing != null && fromCode == fromShown
    val toSame = editing != null && toCode == toShown
    // An end left as it was, at an airport left as it was, keeps exactly its stored instant (read again from its clock,
    // a time in the hour the clocks went back could move).
    val depSame = fromSame && depDate == depAtStart?.first && depTime == clockText(depAtStart?.second)
    val arrSame = toSame && arrDate == arrAtStart?.first && arrTime == clockText(arrAtStart?.second)
    val departure = if (depSame) editing!!.departureUtc else instant(depDate, depTime, depZone)
    val arrival = if (arrSame) editing!!.arrivalUtc else instant(arrDate, arrTime, arrZone)
    val problem = LandTravels.problem(fromAirport, toAirport, departure, arrival)

    // A new one's id, kept with the form: the check below and the save see the same travel.
    val newId = rememberSaveable { UUID.randomUUID().toString() }

    /** The land travel as the form holds it; null while it can't be saved. */
    fun draft(): LandTravel? {
        val dep = departure ?: return null
        val arr = arrival ?: return null
        val a = fromAirport ?: return null
        val b = toAirport ?: return null
        return LandTravel(
            id = editing?.id ?: newId,
            // The departure's local date, whatever the time mode (UTC only where the airport's zone is unknown).
            travelDate = if (depSame) editing!!.travelDate else LandTravels.travelDate(dep, LandTravels.zone(a, utc = false)),
            departureIata = if (fromSame) editing!!.departureIata else a.iata,
            departureIcao = if (fromSame) editing!!.departureIcao else a.icao,
            departureUtc = dep,
            arrivalIata = if (toSame) editing!!.arrivalIata else b.iata,
            arrivalIcao = if (toSame) editing!!.arrivalIcao else b.icao,
            arrivalUtc = arr,
        )
    }

    fun save() {
        if (problem == null) draft()?.let(onSave)
    }

    // Whether it connects the legs around it, as it would be saved: checked off the main thread (it goes through every
    // flight), the last answer kept meanwhile.
    val current = if (problem == null) draft() else null
    val issues by produceState(emptyList<Connections.LandIssue>(), current, flights, others, ref) {
        value = withContext(Dispatchers.Default) {
            current?.let { t -> Connections.landIssues(flights, others.filter { it.id != t.id } + t, ref)[t.id] }.orEmpty()
        }
    }

    // What the form holds, to tell a change before leaving; kept in saved state with the form. The airports by their
    // codes: one picked again, or typed otherwise, is no change.
    val formNow = listOf(fromCode, toCode, depDate, depTime, arrDate, arrTime)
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
            text = { Text(if (editing == null) "This land travel won't be added." else "The land travel stays as it was.") },
            confirmButton = { TextButton(onClick = { leaving = false; onCancel() }) { Text("Discard") } },
            dismissButton = { TextButton(onClick = { leaving = false }) { Text("Keep editing") } },
        )
    }
    var deleting by remember { mutableStateOf(false) }
    if (deleting && editing != null && onDelete != null) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text("Delete this land travel?") },
            text = {
                Text(
                    "${Format.code(editing.departureIata, editing.departureIcao)} → ${Format.code(editing.arrivalIata, editing.arrivalIcao)}, " +
                        Format.dateWithWeekday(editing.travelDate) + ".",
                )
            },
            confirmButton = {
                TextButton(onClick = { deleting = false; onDelete() }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
        )
    }

    // Where the pickers start for an empty field: the end's own value, else the departure's, else the latest arrival of a
    // flight (at the departure airport, when one arrived there), else today at noon.
    val near = remember(flights, fromCode, now) { LandTravels.startNear(flights, fromCode, now) }
    fun nearWall(zone: ZoneId) = near?.let { LandTravels.wall(it, zone) }
    var pickingDate by remember { mutableStateOf<End?>(null) }
    var pickingTime by remember { mutableStateOf<End?>(null) }
    pickingDate?.let { end ->
        val departing = end == End.DEPARTURE
        DateDialog(
            initial = (if (departing) depDate else arrDate ?: depDate) ?: nearWall(if (departing) depZone else arrZone)?.first ?: today,
            onPicked = { picked ->
                if (departing) {
                    // The arrival's date follows until one is picked for it in this edit: most journeys by land arrive
                    // the same day, and a stored one keeps its length.
                    if (!arrDatePicked) arrDate = arrivalDateAfter(depDate, arrDate, picked)
                    depDate = picked
                } else {
                    arrDate = picked
                    arrDatePicked = true
                }
            },
            onDismiss = { pickingDate = null },
        )
    }
    pickingTime?.let { end ->
        val departing = end == End.DEPARTURE
        val zone = if (departing) depZone else arrZone
        val text = if (departing) depTime else arrTime
        TimeDialog(
            title = (if (departing) "Departure" else "Arrival") + placeName(if (departing) fromAirport else toAirport, if (departing) fromCode else toCode),
            initial = parseClock(text)
                ?: (if (departing) null else departure?.let { LandTravels.wall(it, zone).second } ?: parseClock(depTime))
                ?: nearWall(zone)?.second ?: (12 * 60),
            day = null,
            flightDate = 0L,
            onSet = { minutes, _ -> if (departing) depTime = Format.clock24(minutes / 60, minutes % 60) else arrTime = Format.clock24(minutes / 60, minutes % 60) },
            onClear = if (text.isNotBlank()) ({ if (departing) depTime = "" else arrTime = "" }) else null,
            onDismiss = { pickingTime = null },
        )
    }

    Scaffold(
        topBar = {
            ScreenTopBar(
                title = if (editing == null) "Add land travel" else "Edit land travel",
                navigationIcon = {
                    IconButton(onClick = ::leave) { Icon(Icons.Default.Close, contentDescription = "Close without saving") }
                },
                actions = {
                    if (onDelete != null && editing != null) {
                        IconButton(onClick = { deleting = true }) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete the land travel", tint = MaterialTheme.colorScheme.error)
                        }
                    }
                    Button(onClick = { save() }, enabled = problem == null, modifier = Modifier.padding(end = 8.dp)) { Text("Save") }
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
            if (issues.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IssueMarker(Connections.Level.ERROR, Modifier.padding(top = 1.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        issues.forEach { Text(LandTravels.issueText(it, ref, timeInUtc), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
            Text(
                "A journey by train, car, bus or boat from one airport's city to another's. It isn't a flight and counts in no " +
                    "statistics; the passport uses it to tell where the time between flights was spent.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FormSection("Journey") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        val unknown = "Not a known airport code"
                        AutoCompleteField(
                            "From", from, { from = it }, airportOpts,
                            isError = from.isNotBlank() && fromAirport == null,
                            supportingText = unknown.takeIf { from.isNotBlank() && fromAirport == null },
                        )
                        AutoCompleteField(
                            "To", to, { to = it }, airportOpts,
                            isError = to.isNotBlank() && toAirport == null,
                            supportingText = unknown.takeIf { to.isNotBlank() && toAirport == null },
                        )
                    }
                    IconButton(onClick = { val d = from; from = to; to = d }) {
                        Icon(Icons.Default.SwapVert, contentDescription = "Swap the airports", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            FormSection("Times", trailing = if (timeInUtc) "Times in UTC" else "Local time at each airport") {
                for (end in End.entries) {
                    val departing = end == End.DEPARTURE
                    val airport = if (departing) fromAirport else toAirport
                    val date = if (departing) depDate else arrDate
                    val time = if (departing) depTime else arrTime
                    val zone = if (departing) depZone else arrZone
                    Text(
                        zoneLabel(if (departing) "Departure" else "Arrival", airport, date, parseClock(time), zone, timeInUtc),
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PickerField("Date", date?.let { Format.dateWithWeekday(it) }.orEmpty(), onClick = { pickingDate = end }, Modifier.weight(1.6f))
                        TimeSlot("Time", time, 0, onClick = { pickingTime = end }, Modifier.weight(1f))
                    }
                    val minutes = parseClock(time)
                    if (!timeInUtc && date != null && minutes != null && LandTravels.skipped(date, minutes, zone)) {
                        val saved = LandTravels.wall(LandTravels.instant(date, minutes, zone), zone).second
                        Text(
                            "There was no ${Format.time(minutes / 60, minutes % 60)} there that day, as the clocks went forward. " +
                                "It's saved as ${Format.time(saved / 60, saved % 60)}.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (departure != null && arrival != null && arrival >= departure) {
                    val minutes = ((arrival - departure) / 60_000L).toInt()
                    Text("Takes " + if (minutes > 0) Format.duration(minutes) else "no time", style = MaterialTheme.typography.bodyMedium)
                }
            }
            // What Save still waits for; the arrival before the departure as an error.
            problem?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (departure != null && arrival != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * The arrival's date once the departure's moves from [depDate] to [picked], while no date was picked for the arrival in
 * this edit: [arrDate] moved by as many days (a stored land travel keeps its length in days), else [picked] (a new one
 * arrives the day it leaves until told otherwise).
 */
internal fun arrivalDateAfter(depDate: Long?, arrDate: Long?, picked: Long): Long =
    if (depDate != null && arrDate != null) arrDate + (picked - depDate) else picked

/** " · Paris": an end's airport in a picker's title, by its city (else name, else code); nothing without one. */
private fun placeName(airport: Airport?, code: String): String =
    (airport?.city?.ifEmpty { airport.name } ?: code).takeIf { it.isNotEmpty() }?.let { " · $it" }.orEmpty()

/**
 * "Departure · Paris · UTC+1": an end, its airport, and the zone its times are typed in: in local time the airport's
 * offset at the time typed (else at noon on its date, or today), "UTC, time zone unknown" without one; in UTC nothing
 * more, the section saying so.
 */
private fun zoneLabel(end: String, airport: Airport?, date: Long?, minutes: Int?, zone: ZoneId, utc: Boolean): String {
    val place = airport?.let { it.city.ifEmpty { it.name }.ifEmpty { it.iata.ifEmpty { it.icao } } }
    val head = listOfNotNull(end, place).joinToString(" · ")
    if (utc || airport == null) return head
    if (FlightTimes.zoneOf(airport) == null) return "$head · UTC, time zone unknown"
    val at = if (date != null) LandTravels.instant(date, minutes ?: (12 * 60), zone) else System.currentTimeMillis()
    val offset = zone.rules.getOffset(java.time.Instant.ofEpochMilli(at)).totalSeconds / 60
    return "$head · ${utcLabel(offset)}"
}

/**
 * A land travel in My Flights, slimmer than a flight's card: its airports, date and times in the time mode
 * ([LandTravels.times]), how long it took, and the error marker when it has an [error] ([Connections.landIssues]). A tap
 * opens it; not while flights are being selected ([enabled] false, dimmed): it takes no part in what is done with them.
 */
@Composable
internal fun LandTravelRow(travel: LandTravel, ref: ReferenceData?, enabled: Boolean, error: Boolean = false, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    val utc = Units.time == TimeMode.UTC
    val times = remember(travel, ref, utc, Units.clock) { LandTravels.times(travel, ref, utc) }
    Row(
        Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.5f)
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.outline, shape)
            .clickable(enabled = enabled, onClickLabel = "Edit the land travel", onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Default.Commute, contentDescription = "Land travel", tint = colors.onSurfaceVariant, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f)) {
            Text(
                "${Format.code(travel.departureIata, travel.departureIcao)} → ${Format.code(travel.arrivalIata, travel.arrivalIcao)}",
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
            )
            // The date as a flight's card has it, with its year.
            Text("${Format.dateWithWeekday(travel.travelDate)} · $times", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        Text(Format.duration(LandTravels.minutes(travel)), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
        if (error) IssueMarker(Connections.Level.ERROR)
    }
}
