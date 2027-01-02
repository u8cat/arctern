package pl.u8cat.arctern.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AirlineSeatReclineNormal
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.ConfirmationNumber
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pl.u8cat.arctern.data.Enricher
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightTimes
import pl.u8cat.arctern.data.TrackPreview
import pl.u8cat.arctern.data.TaxiTimes
import pl.u8cat.arctern.ui.PanelCard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import pl.u8cat.arctern.data.Airport
import pl.u8cat.arctern.ui.isAppInDarkTheme
import pl.u8cat.arctern.ui.map.ArcternMap
import pl.u8cat.arctern.ui.map.MapAirport
import pl.u8cat.arctern.ui.map.MapCamera
import pl.u8cat.arctern.ui.map.MapData
import pl.u8cat.arctern.ui.map.MapPalette
import pl.u8cat.arctern.ui.map.MapStyle
import pl.u8cat.arctern.ui.ScreenTopBar
import pl.u8cat.arctern.ui.statusColors
import pl.u8cat.arctern.util.TimeStats
import pl.u8cat.arctern.util.CardSettings
import pl.u8cat.arctern.util.AirlineIcons
import pl.u8cat.arctern.util.Attention
import pl.u8cat.arctern.util.Codeshare
import pl.u8cat.arctern.util.Connections
import pl.u8cat.arctern.util.DistanceUnit
import pl.u8cat.arctern.util.Emissions
import pl.u8cat.arctern.util.Format
import pl.u8cat.arctern.util.Payments
import pl.u8cat.arctern.util.TimeMode
import pl.u8cat.arctern.util.Units
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import pl.u8cat.arctern.ui.ArcternViewModel
import pl.u8cat.arctern.util.Groups
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.tan
import org.json.JSONArray
import org.json.JSONObject

/*
 * A flight's details: the timeline first (the airline and how the flight went; the departure, takeoff, landing,
 * arrival and baggage belt, with the taxi and flying times between them), then the trip it belongs to, the seat,
 * aircraft, booking and price, the flight in numbers, its track and notes.
 */

/** As wide as a flight number gets: an ICAO airline code and four digits. */
private const val WIDEST_FLIGHT_NUMBER = "MMM2222"

/** The widest titles a flight's details can have, for the language and date style they were made for: made once each. */
@Volatile
private var widestTitles: Triple<Locale, pl.u8cat.arctern.util.DateStyle, List<String>>? = null

/** Every date's title with a long flight number ([Format.everyWeekdayAndMonth]): the same list while the language and date style are. */
private fun widestTitles(): List<String> {
    val locale = Locale.getDefault()
    val style = Units.dates
    widestTitles?.let { (l, s, titles) -> if (l == locale && s == style) return titles }
    return Format.everyWeekdayAndMonth().map { "$it · $WIDEST_FLIGHT_NUMBER" }.also { widestTitles = Triple(locale, style, it) }
}

@Composable
internal fun FlightDetailScreen(
    flight: Flight,
    onBack: () -> Unit,
    trip: List<Flight>? = null, // the trip it belongs to, in order; null: found among all flights
    now: Long = System.currentTimeMillis(),
    taxi: TaxiTimes? = null,
    ref: ReferenceData? = null, // for the displacement between the airports
    onEdit: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    onOpenFlight: ((Flight) -> Unit)? = null,
    // Opens a flight from the aircraft page over this screen, whose saved state the caller keeps: Back then finds the page
    // as it was left. Null: the page's flights don't open.
    onAircraftFlight: ((Flight) -> Unit)? = null,
    onAttachTrack: (() -> Unit)? = null, // null: no track card (opened from a tab that can't change the flight)
    onRemoveTrack: (() -> Unit)? = null,
    onUpdateOnline: (() -> Unit)? = null, // Flightera's update; null when that service is off or the tab can't change the flight
    issues: List<Connections.Issue> = emptyList(),
    trackPreview: TrackPreview? = null,
    milestones: List<String> = emptyList(),
    vm: ArcternViewModel = viewModel(),
) {
    val allFlights by vm.flights.collectAsStateWithLifecycle()
    // The trips worked out for My Flights' cards, once ready for these flights; until then found here.
    val flightTrips by vm.flightTrips.collectAsStateWithLifecycle()
    val ready = flightTrips?.takeIf { it.flights === allFlights }
    val tripShown = trip ?: if (ready != null) remember(ready, flight.id) { ready.tripOf(flight.id) ?: listOf(flight) }
    else remember(allFlights, flight.id) {
        Groups.trips(allFlights).firstOrNull { t -> t.any { it.id == flight.id } } ?: listOf(flight)
    }
    var iconSheet by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var showSource by remember { mutableStateOf(false) }
    // The aircraft's page, from the aircraft tile. Saved when its flights open over this screen, so it shows again on the
    // way back from one; else not, or a tab's saved state could open it on the next flight shown.
    var aircraftPage by if (onAircraftFlight != null) rememberSaveable { mutableStateOf(false) } else remember { mutableStateOf(false) }
    // Where the page is scrolled to: taken before the aircraft page can show instead, so Back from it finds the page there.
    val scroll = rememberScrollState()
    if (aircraftPage && flight.registration.isNotBlank()) {
        AircraftScreen(flight.registration, onBack = { aircraftPage = false }, onFlight = onAircraftFlight)
        return
    }
    if (showSource) DataSourceDialog(flight.dataSource, onDismiss = { showSource = false })
    if (iconSheet) AirlineIconSheet(CardSettings.shown(flight), onDismiss = { iconSheet = false })
    Scaffold(
        topBar = {
            ScreenTopBar(
                // "Fri 14 Mar 2025 · LH400"
                title = listOf(Format.dateWithWeekday(flight.flightDate), CardSettings.shown(flight).flightNumber).filter { it.isNotEmpty() }.joinToString(" · "),
                small = true,
                // One size for every flight: the widest date this locale writes with a long flight number fits.
                widest = remember(Locale.getDefault(), Units.dates) { widestTitles() },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                actions = {
                    if (onEdit != null) IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, contentDescription = "Edit") }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, contentDescription = "More") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            if (onUpdateOnline != null) {
                                DropdownMenuItem(text = { Text("Update from Flightera") }, onClick = { menu = false; onUpdateOnline() })
                            }
                            if (flight.dataSource.isNotBlank()) {
                                DropdownMenuItem(text = { Text("View data source") }, onClick = { menu = false; showSource = true })
                            }
                            if (AirlineIcons.key(flight) != null) {
                                DropdownMenuItem(text = { Text("Airline icon") }, onClick = { menu = false; iconSheet = true })
                            }
                            if (onDelete != null) {
                                DropdownMenuItem(
                                    text = { Text("Delete flight", color = MaterialTheme.colorScheme.error) },
                                    onClick = { menu = false; onDelete() },
                                )
                            }
                        }
                    }
                },
            )
        },
        contentWindowInsets = WindowInsets(0),
    ) { pad ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(pad)
                .verticalScroll(scroll)
                .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Every issue, and the details Needs attention asks for ("Airport not recognized").
            val missing = Attention.missing(flight)
            if (issues.isNotEmpty() || missing.isNotEmpty()) IssuesCard(flight, issues, missing)
            TimelineCard(flight, now, taxi)
            TripLink(flight, tripShown, onOpenFlight)
            RouteMapCard(flight, ref, trackPreview)
            Tiles(flight, tripShown, onAircraft = { aircraftPage = true })
            val displacement = remember(flight, ref) {
                ref?.let { Enricher.displacementKm(flight, it) } ?: flight.distance.takeIf { flight.trackDistance == null && it > 0 }
            }
            NumbersCard(flight, milestones, taxi, displacement)
            if (onAttachTrack != null) TrackCard(flight, trackPreview, onAttachTrack, onRemoveTrack)
            if (flight.notes.isNotBlank()) {
                PanelCard(Modifier.fillMaxWidth()) {
                    Text("Notes", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(6.dp))
                    Text(flight.notes, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

/** Where the flight's data came from, as recorded: only here, never on the page itself. Selectable, to copy. */
@Composable
private fun DataSourceDialog(text: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Data source") },
        text = {
            SelectionContainer(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text(text, style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/** The flight's problems, as My Flights words them, then the details it lacks (with ⚠️: they need attention too). */
@Composable
private fun IssuesCard(flight: Flight, issues: List<Connections.Issue>, missing: List<Attention.Missing>) {
    val lines = issues.map { it.level to issueText(it) } + missing.map { Connections.Level.WARNING to "${it.text}." }
    PanelCard {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            lines.forEach { (level, text) ->
                Row(verticalAlignment = Alignment.Top) {
                    IssueMarker(level, Modifier.padding(top = 1.dp), size = 16.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(text, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (flight.confirmed && issues.any { it.level == Connections.Level.WARNING }) {
                Text(
                    "This flight's data is confirmed as accurate, so My Flights doesn't show its ⚠️.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------------------- timeline

/** One stop on the timeline: an airport (with [code]) or an event ([title]), at [at] when that time is known. */
private class Stop(
    val time: AnnotatedString?,
    val struck: AnnotatedString? = null,
    val tone: Tone = Tone.PLAIN,
    val code: String = "",
    val city: String = "",
    val country: String = "",
    val iata: String = "",
    val title: String = "",
    val detail: String = "",
    val happened: Boolean = true,
    val big: Boolean = false,
)

/** A line between two stops: "Taxi 21 m", "In the air 7 h 47 m". */
private class Leg(val text: String)

/**
 * "T1 · Gate Z25": a short terminal ("1", "T1", "2E") as T and its code, a longer name as it is, then the gate. As
 * flight card design B writes them.
 */
internal fun terminalAndGate(terminal: String, gate: String): String {
    val t = terminal.trim()
    val short = Regex("""(?i)(?:T|Terminal\s*)?([0-9][0-9A-Z]{0,2}|[A-Z])""").matchEntire(t)?.groupValues?.get(1)
    val terminalText = when {
        t.isEmpty() -> ""
        short != null -> "T" + short.uppercase()
        else -> Format.labelled("Terminal", t)
    }
    return listOf(terminalText, gate.trim().takeIf { it.isNotEmpty() }?.let { Format.labelled("Gate", it) }.orEmpty())
        .filter { it.isNotEmpty() }.joinToString(" · ")
}

@Composable
private fun TimelineCard(f: Flight, now: Long, taxi: TaxiTimes?) {
    val inUtc = Units.time == TimeMode.UTC
    val colors = MaterialTheme.colorScheme
    val departure = endTimes(f, departure = true, taxi, inUtc)
    val arrival = endTimes(f, departure = false, taxi, inUtc)
    val takeoff = FlightTimes.clock(f, FlightTimes.Kind.TAKEOFF, inUtc)
    val landing = FlightTimes.clock(f, FlightTimes.Kind.LANDING, inUtc)
    // The stops, and the line before each (after the first).
    val rows = mutableListOf<Pair<Leg?, Stop>>()
    fun leg(from: Long?, to: Long?, label: String) = FlightTimes.span(from, to)?.takeIf { it > 0 }?.let { Leg("$label ${Format.duration(it)}") }
    rows += null to Stop(
        departure.main, departure.struck, departure.tone, code = Format.code(f.departureIata, f.departureIcao),
        city = f.departureCity.ifEmpty { f.departureName }, country = f.departureCountry, iata = f.departureIata,
        detail = terminalAndGate(f.depTerminal, f.depGate), happened = departure.actual, big = true,
    )
    if (takeoff != null) {
        rows += leg(f.actualDepUtc, f.takeoffUtc, "Taxi") to Stop(
            clockText(takeoff, false, inUtc), title = "Took off",
            detail = f.depRunway.trim().takeIf { it.isNotEmpty() }?.let { "Runway $it" }.orEmpty(),
        )
    }
    if (landing != null) {
        rows += (if (takeoff != null) leg(f.takeoffUtc, f.landingUtc, "In the air") else null) to Stop(
            clockText(landing, false, inUtc), title = "Landed",
            detail = f.arrRunway.trim().takeIf { it.isNotEmpty() }?.let { "Runway $it" }.orEmpty(),
        )
    }
    val toArrival = when {
        landing != null -> leg(f.landingUtc, f.actualArrUtc, "Taxi")
        takeoff != null -> null
        else -> flightMinutes(f)?.let { Leg("Flight time " + (if (FlightTimes.durationEstimated(f)) "~" else "") + Format.duration(it)) }
    }
    rows += toArrival to Stop(
        arrival.main, arrival.struck, arrival.tone, code = Format.code(f.arrivalIata, f.arrivalIcao),
        city = f.arrivalCity.ifEmpty { f.arrivalName }, country = f.arrivalCountry, iata = f.arrivalIata,
        detail = terminalAndGate(f.arrTerminal, f.arrGate), happened = arrival.actual, big = true,
    )
    if (f.baggageBelt.isNotBlank()) rows += null to Stop(null, title = "Baggage", detail = "Belt ${f.baggageBelt.trim()}", happened = false)

    PanelCard {
        // The airline's full name, and how the flight went. A codeshare flight: the airline Settings → Flight card picks,
        // and the other one below it.
        val codeshare = CardSettings.isCodeshare(f)
        val operating = codeshare && CardSettings.codeshare == Codeshare.OPERATING
        val ticket = f.airlineName.ifEmpty { f.airlineIata }
        val operator = f.operatingAirlineName.ifEmpty { f.operatingAirlineCode }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                if (operating) operator else ticket, Modifier.weight(1f),
                style = TextStyle(fontSize = 13.sp), color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            pillFor(f, now, taxi)?.let { StatusText(it) }
        }
        val other = when {
            !codeshare -> ""
            operating -> "Ticketed as " + listOf(ticket, f.flightNumber).filter { it.isNotBlank() }.joinToString(" ")
            else -> "Operated by " + listOf(operator, f.operatingFlightNumber).filter { it.isNotBlank() }.joinToString(" ")
        }
        if (other.isNotEmpty()) {
            Text(other, style = TextStyle(fontSize = 12.sp), color = colors.onSurfaceVariant)
        }
        Spacer(Modifier.height(14.dp))
        rows.forEachIndexed { i, (leg, stop) ->
            if (leg != null) LegRow(leg)
            StopRow(stop, first = i == 0, last = i == rows.lastIndex)
        }
    }
}

/** "12 m early" in green, "13 m late", "Cancelled", "In 3 days": the status, as a word rather than a pill. */
@Composable
private fun StatusText(p: Pill) {
    val s = statusColors
    val c = MaterialTheme.colorScheme
    val color = when (p.kind) {
        PillKind.LATE -> s.onLateContainer
        PillKind.GOOD -> s.onEarlyContainer
        PillKind.BAD -> c.error
        PillKind.SOON -> c.primary
    }
    Text(p.text, style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium), color = color, maxLines = 1)
}

/** The timeline's time column: wider for a 12-hour clock ("10:18 PM"). */
private val timeColumn: Dp get() = if (Format.uses24Hour()) 58.dp else 82.dp
private val railColumn = 14.dp

@Composable
private fun StopRow(stop: Stop, first: Boolean, last: Boolean) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.width(timeColumn), horizontalAlignment = Alignment.End) {
            stop.time?.let {
                Text(
                    it, style = TextStyle(fontSize = if (stop.big) 17.sp else 16.sp, fontWeight = FontWeight.Medium, lineHeight = 22.sp),
                    color = toneColor(stop.tone), maxLines = 1,
                )
            }
            stop.struck?.let {
                Text(it, style = TextStyle(fontSize = 12.sp, textDecoration = TextDecoration.LineThrough), color = colors.onSurfaceVariant, maxLines = 1)
            }
        }
        Column(Modifier.width(railColumn).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.width(2.dp).height(6.dp).background(if (first) Color.Transparent else colors.outline))
            Box(
                Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(if (stop.happened) colors.primary else colors.surface)
                    .border(2.dp, colors.primary, CircleShape),
            )
            Box(Modifier.width(2.dp).weight(1f).background(if (last) Color.Transparent else colors.outline))
        }
        Column(Modifier.weight(1f).padding(bottom = if (last) 0.dp else 10.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            if (stop.code.isNotEmpty()) {
                // "[flag] FRA Frankfurt"
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CountryFlag(stop.country, stop.iata, height = 13.dp)
                    Text(
                        buildAnnotatedString {
                            withStyle(SpanStyle(fontSize = 17.sp, fontWeight = FontWeight.Bold)) { append(stop.code) }
                            if (stop.city.isNotEmpty()) {
                                append(" ")
                                withStyle(SpanStyle(fontSize = 14.sp, color = colors.onSurfaceVariant)) { append(stop.city) }
                            }
                        },
                        style = TextStyle(lineHeight = 22.sp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                Text(stop.title, style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium, lineHeight = 22.sp))
            }
            if (stop.detail.isNotEmpty()) {
                Text(stop.detail, style = TextStyle(fontSize = if (stop.code.isNotEmpty()) 12.sp else 13.sp), color = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun LegRow(leg: Leg) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().heightIn(min = 28.dp).height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Spacer(Modifier.width(timeColumn))
        Box(Modifier.width(railColumn).fillMaxHeight(), contentAlignment = Alignment.Center) {
            Box(Modifier.width(2.dp).fillMaxHeight().background(colors.outline))
        }
        Text(
            leg.text, Modifier.weight(1f).align(Alignment.CenterVertically).padding(bottom = 6.dp),
            style = TextStyle(fontSize = 12.sp), color = colors.onSurfaceVariant,
        )
    }
}

// -------------------------------------------------------------------------------------------------------------- trip

/**
 * "Flight 2 of 3 to San Francisco · Then UA1416 to SFO, after 2 h 47 m at JFK": the trip this flight is part of. A tap
 * on its left half opens the flight before, on its right half the flight after; an arrow fades where there is none.
 */
@Composable
private fun TripLink(f: Flight, trip: List<Flight>, onOpenFlight: ((Flight) -> Unit)?) {
    if (trip.size < 2) return
    val i = trip.indexOfFirst { it.id == f.id }.takeIf { it >= 0 } ?: return
    val colors = MaterialTheme.colorScheme
    val end = trip.last()
    val destination = end.arrivalCity.ifEmpty { Format.code(end.arrivalIata, end.arrivalIcao) }
    val previous = trip.getOrNull(i - 1)
    val next = trip.getOrNull(i + 1)
    fun wait(earlier: Flight, later: Flight): String {
        val at = Format.code(earlier.arrivalIata, earlier.arrivalIcao)
        val gap = FlightTimes.span(FlightTimes.effectiveArrival(earlier), FlightTimes.effectiveDeparture(later))
        return if (gap != null) "${Format.duration(gap)} at $at" else "a change at $at"
    }
    val text = when {
        next != null -> "Then ${CardSettings.shown(next).flightNumber.ifEmpty { "the next flight" }} to ${Format.code(next.arrivalIata, next.arrivalIcao)}, after ${wait(f, next)}"
        previous != null -> "After ${CardSettings.shown(previous).flightNumber.ifEmpty { "the flight before" }} from ${Format.code(previous.departureIata, previous.departureIcao)}, ${wait(previous, f)}"
        else -> ""
    }
    val shape = RoundedCornerShape(14.dp)
    Box(Modifier.fillMaxWidth().clip(shape).background(colors.surfaceVariant)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (onOpenFlight != null) TripArrow(Icons.AutoMirrored.Filled.KeyboardArrowLeft, enabled = previous != null)
            Column(Modifier.weight(1f).padding(horizontal = if (onOpenFlight == null) 8.dp else 0.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Flight ${i + 1} of ${trip.size} to $destination", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                if (text.isNotEmpty()) Text(text, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            if (onOpenFlight != null) TripArrow(Icons.AutoMirrored.Filled.KeyboardArrowRight, enabled = next != null)
        }
        if (onOpenFlight != null) {
            // The two halves, over the text: back to the flight before, on to the flight after.
            Row(Modifier.matchParentSize()) {
                Box(
                    Modifier.weight(1f).fillMaxHeight().clickable(
                        enabled = previous != null,
                        onClickLabel = "Open the flight before${previous?.let { CardSettings.shown(it).flightNumber }?.takeIf { it.isNotEmpty() }?.let { ", $it" }.orEmpty()}",
                    ) { previous?.let(onOpenFlight) },
                )
                Box(
                    Modifier.weight(1f).fillMaxHeight().clickable(
                        enabled = next != null,
                        onClickLabel = "Open the flight after${next?.let { CardSettings.shown(it).flightNumber }?.takeIf { it.isNotEmpty() }?.let { ", $it" }.orEmpty()}",
                    ) { next?.let(onOpenFlight) },
                )
            }
        }
    }
}

/** The trip link's arrow to the flight before or after, faded when there is none. */
@Composable
private fun TripArrow(icon: ImageVector, enabled: Boolean) {
    val colors = MaterialTheme.colorScheme
    Icon(icon, contentDescription = null, tint = if (enabled) colors.primary else colors.onSurfaceVariant.copy(alpha = 0.3f), modifier = Modifier.size(24.dp))
}

// ------------------------------------------------------------------------------------------------------------- tiles

/**
 * A detail tile: [icon] and [label] over [value] (in a fixed-width face when [copy], with a copy button, or [mono]),
 * [leading] drawn before the value with its own spacing (a flag), and [sub] under it; [onClick] opens something.
 */
internal class Tile(
    val icon: ImageVector,
    val label: String,
    val value: String,
    val sub: String,
    val copy: Boolean = false,
    val onClick: (() -> Unit)? = null,
    val mono: Boolean = false,
    val leading: (@Composable () -> Unit)? = null,
)

/** Seat, aircraft, booking and price, two by two; a tile only where there is something to show. */
@Composable
private fun Tiles(f: Flight, trip: List<Flight>, onAircraft: () -> Unit) {
    val tiles = buildList {
        if (f.seatNumber.isNotBlank() || f.cabinClass.isNotBlank() || f.seatType.isNotBlank()) {
            val value = f.seatNumber.ifBlank { f.cabinClass.ifBlank { f.seatType } }
            val sub = listOf(f.cabinClass, f.seatType).filter { it.isNotBlank() && it != value }.joinToString(" · ")
            add(Tile(Icons.Filled.AirlineSeatReclineNormal, "Seat", value, sub))
        }
        val aircraft = f.aircraftName.ifBlank { f.aircraftType }
        if (aircraft.isNotBlank() || f.registration.isNotBlank()) {
            // With a registration, a tap opens the aircraft's page.
            add(Tile(Icons.Filled.Flight, "Aircraft", aircraft.ifBlank { f.registration }, if (aircraft.isBlank()) "" else f.registration,
                onClick = onAircraft.takeIf { f.registration.isNotBlank() }))
        }
        // A flight that continues a trip shows the trip's booking and price, from its first flight, as the form does,
        // unless it has a booking or price of its own.
        val booked = trip.firstOrNull()?.takeIf { f.grouped && it.id != f.id && f.bookingReference.isBlank() && f.payments.isEmpty() } ?: f
        if (booked.bookingReference.isNotBlank()) add(Tile(Icons.Outlined.ConfirmationNumber, "Booking", booked.bookingReference, f.flightReason, copy = true))
        else if (f.flightReason.isNotBlank()) add(Tile(Icons.Outlined.ConfirmationNumber, "Reason", f.flightReason, ""))
        if (booked.payments.isNotEmpty()) {
            val ahead = Payments.boughtOn(booked.payments)?.let { Math.floorDiv(booked.flightDate - it, 86_400_000L) }?.takeIf { it >= 0 }
            val sub = listOfNotNull(
                "for the trip".takeIf { trip.size > 1 },
                ahead?.let { if (it == 0L) "bought the same day" else "bought $it day${if (it == 1L) "" else "s"} ahead" },
            ).joinToString(" · ")
            add(Tile(Icons.Outlined.Payments, "Price", Payments.price(booked), sub))
        }
    }
    TileRows(tiles)
}

/** [tiles] two by two, each row as tall as its taller tile. */
@Composable
internal fun TileRows(tiles: List<Tile>) {
    tiles.chunked(2).forEach { pair ->
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            pair.forEach { TileCard(it, Modifier.weight(1f).fillMaxHeight()) }
            if (pair.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun TileCard(tile: Tile, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val clipboard = LocalClipboardManager.current
    val tappable = tile.onClick?.let { Modifier.clickable(onClickLabel = "Open the ${tile.label.lowercase()}", onClick = it) } ?: Modifier
    PanelCard(modifier.then(tappable), contentPadding = androidx.compose.foundation.layout.PaddingValues(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(tile.icon, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(15.dp))
            Text(tile.label, style = TextStyle(fontSize = 12.sp), color = colors.onSurfaceVariant)
        }
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            tile.leading?.invoke()
            Text(
                tile.value, Modifier.weight(1f, fill = false),
                style = if (tile.copy || tile.mono) TextStyle(fontFamily = FontFamily.Monospace, fontSize = 18.sp, fontWeight = FontWeight.Medium, letterSpacing = 1.sp)
                else TextStyle(fontSize = if (tile.label == "Seat") 22.sp else 17.sp, fontWeight = if (tile.label == "Seat") FontWeight.Bold else FontWeight.Medium),
            )
            if (tile.copy) {
                IconButton(onClick = { clipboard.setText(AnnotatedString(tile.value)) }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy ${tile.label.lowercase()} reference", tint = colors.onSurfaceVariant, modifier = Modifier.size(16.dp))
                }
            }
        }
        if (tile.sub.isNotEmpty()) Text(tile.sub, style = TextStyle(fontSize = 13.sp), color = colors.onSurfaceVariant)
    }
}

// ----------------------------------------------------------------------------------------------------------- numbers

/**
 * A flight's time gate to gate in its details: between its times ([FlightTimes.minutesBetween]), else its duration as
 * its card shows it (a file's, or the app's estimate, "~" then: [FlightTimes.durationEstimated]); null when neither.
 */
internal fun flightMinutes(f: Flight): Int? =
    FlightTimes.minutesBetween(f)?.takeIf { it > 0 } ?: f.durationMinutes.takeIf { it > 0 }

/**
 * The flight in numbers, two by two: with a track, its distance and average speed along it in the air beside the
 * displacement and average velocity (straight from airport to airport); without, only those. Then gate to gate, in the
 * air, this seat's CO₂ and the flight's milestones.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NumbersCard(f: Flight, milestones: List<String>, taxi: TaxiTimes?, displacement: Double?) {
    val colors = MaterialTheme.colorScheme
    val tracked = f.trackDistance != null && f.distance > 0
    fun speed(km: Double) = TimeStats.speed(f, taxi ?: TaxiTimes(), km)?.let { (if (it.estimated) "~" else "") + Format.speed(it.kmh) }
    val numbers = buildList {
        if (tracked) add(Format.distance(f.distance) to "Distance")
        displacement?.let { add(Format.distance(it) to "Displacement") }
        if (tracked) speed(f.distance)?.let { add(it to "Average speed") }
        displacement?.let { d -> speed(d)?.let { add(it to "Average velocity") } }
        flightMinutes(f)?.let { add((if (FlightTimes.durationEstimated(f)) "~" else "") + Format.duration(it) to "Gate to gate") }
        FlightTimes.span(f.takeoffUtc, f.landingUtc)?.takeIf { it > 0 }?.let { add(Format.duration(it) to "In the air") }
        Emissions.of(f)?.let { add("~" + Format.mass(it.co2) to "CO₂ for my seat") } // an estimate, always
    }
    if (numbers.isEmpty() && milestones.isEmpty()) return
    PanelCard {
        Text("In numbers", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(10.dp))
        numbers.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                pair.forEach { (value, label) ->
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(value, style = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.Medium))
                        Text(label, style = TextStyle(fontSize = 12.sp), color = colors.onSurfaceVariant)
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        if (tracked && displacement != null) {
            Text(
                "Distance and speed follow the track, in the air; displacement and velocity are the straight line between the airports.",
                modifier = Modifier.padding(bottom = 10.dp),
                style = TextStyle(fontSize = 12.sp),
                color = colors.onSurfaceVariant,
            )
        }
        if (milestones.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                milestones.forEach { text ->
                    Row(
                        Modifier.clip(RoundedCornerShape(50)).background(colors.primaryContainer).padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Outlined.Star, contentDescription = null, tint = colors.onPrimaryContainer, modifier = Modifier.size(14.dp))
                        Text(text, style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium), color = colors.onPrimaryContainer)
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------------------- track

/**
 * The track: its points and altitude profile from its [preview] (worked out when it was attached), the length recorded,
 * and buttons to attach, replace or remove it. A flight has a track when it has a recorded distance.
 */
@Composable
private fun TrackCard(f: Flight, preview: TrackPreview?, onAttach: () -> Unit, onRemove: (() -> Unit)?) {
    val colors = MaterialTheme.colorScheme
    val hasTrack = f.trackDistance != null
    val profile = preview?.profile?.takeIf { it.size >= 2 && (preview.maxAltitude ?: 0.0) > 0 }
    PanelCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Track", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
            if (hasTrack && preview != null) {
                Text("${"%,d".format(Format.numberLocale, preview.points)} points", style = TextStyle(fontSize = 12.sp), color = colors.onSurfaceVariant, maxLines = 1)
            }
        }
        Spacer(Modifier.height(8.dp))
        if (!hasTrack) {
            Text(
                "Attach a GPX or KML recording of this flight; its length becomes the flight's distance.",
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
            )
        } else {
            if (profile != null) {
                AltitudeProfile(profile, Modifier.fillMaxWidth().height(64.dp))
                Spacer(Modifier.height(6.dp))
            }
            Row {
                val top = preview?.maxAltitude
                if (profile != null && top != null) {
                    Text("Altitude, up to ${altitude(top)}", Modifier.weight(1f), style = TextStyle(fontSize = 12.sp), color = colors.onSurfaceVariant)
                } else {
                    Spacer(Modifier.weight(1f))
                }
                f.trackDistance?.let { Text("${Format.distance(it)} in the air", style = TextStyle(fontSize = 12.sp), color = colors.onSurfaceVariant) }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onAttach) { Text(if (hasTrack) "Replace" else "Attach GPX/KML") }
            if (hasTrack && onRemove != null) OutlinedButton(onClick = onRemove) { Text("Remove") }
        }
    }
}

/** An altitude in feet with miles and nautical miles, in metres with kilometres: "39,000 ft", "11,900 m". */
private fun altitude(metres: Double): String =
    if (Units.distance == DistanceUnit.KM) "%,d${Format.UNIT_SPACE}m".format(Format.numberLocale, Math.round(metres / 100.0) * 100)
    else "%,d${Format.UNIT_SPACE}ft".format(Format.numberLocale, Math.round(metres / 0.3048 / 1000.0) * 1000)

/** The track's altitude from first point to last, filled below the line. */
@Composable
private fun AltitudeProfile(altitudes: List<Float>, modifier: Modifier, lineWidth: Dp = 2.dp) {
    val color = MaterialTheme.colorScheme.primary
    val top = altitudes.max().coerceAtLeast(1f)
    Canvas(modifier) {
        val step = size.width / (altitudes.size - 1)
        fun y(a: Float) = size.height - a.coerceAtLeast(0f) / top * (size.height - lineWidth.toPx())
        val line = Path().apply {
            altitudes.forEachIndexed { i, a -> if (i == 0) moveTo(0f, y(a)) else lineTo(i * step, y(a)) }
        }
        val area = Path().apply {
            addPath(line)
            lineTo(size.width, size.height)
            lineTo(0f, size.height)
            close()
        }
        drawPath(area, color.copy(alpha = 0.16f))
        drawPath(line, color, style = Stroke(width = lineWidth.toPx()))
        drawLine(color.copy(alpha = 0.3f), Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1f)
    }
}

/**
 * The flight on a flat map: the great circle between its airports, dashed, and its track, drawn from the [preview],
 * solid; framed so both airports and the track show, with as much of the circle as fits ([MapCamera.flight]), again
 * for each flight it shows. Left out when either airport's place is unknown. It holds still, so the page scrolls
 * over it.
 */
@Composable
private fun RouteMapCard(f: Flight, ref: ReferenceData?, preview: TrackPreview?) {
    val ends = remember(f, ref) {
        ref?.let { r ->
            fun at(iata: String, icao: String): Airport? = iata.ifEmpty { icao }.takeIf { it.isNotEmpty() }
                ?.let { code -> r.airportOn(code, f.flightDate) ?: r.airport(code) }
                ?.takeIf { it.lat != 0.0 || it.lon != 0.0 }
            val dep = at(f.departureIata, f.departureIcao)
            val arr = at(f.arrivalIata, f.arrivalIcao)
            if (dep != null && arr != null) dep to arr else null
        }
    } ?: return
    val (dep, arr) = ends
    val context = LocalContext.current
    val dark = isAppInDarkTheme()
    val style = remember(dark) { codesEitherSide(MapStyle.build(if (dark) MapPalette.DARK else MapPalette.LIGHT, globe = false)) }
    val track = preview?.path?.takeIf { it.size >= 4 }
    val circle = remember(dep, arr) { MapData.greatCircle(dep.lat, dep.lon, arr.lat, arr.lon).flatten() }
    val trackPoints = remember(track) { track?.let { t -> (0 until t.size / 2).map { doubleArrayOf(t[it * 2 + 1], t[it * 2]) } } ?: emptyList() }
    val data = remember(dep, arr, track) {
        val code = { a: Airport -> a.iata.ifEmpty { a.icao } }
        mapOf(
            MapStyle.PATH to MapData.path(dep.lat, dep.lon, arr.lat, arr.lon),
            MapStyle.TRACK to MapData.track(track ?: DoubleArray(0)),
            MapStyle.AIRPORTS to codesOnTheLeft(
                MapData.airports(
                    listOf(MapAirport(dep, code(dep), dep.lat, dep.lon, 1, emptyList()), MapAirport(arr, code(arr), arr.lat, arr.lon, 1, emptyList())),
                    MapPrefs.markerColor(context),
                ),
                codeSides(circle),
            ),
        )
    }
    PanelCard(contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
        ArcternMap(
            style = style,
            data = data,
            modifier = Modifier.fillMaxWidth().height(200.dp).clip(RoundedCornerShape(16.dp)),
            interactive = false,
            cameraKey = circle to trackPoints,
            placeCamera = { map, width, height ->
                // Framed as if narrower by the codes' room on each side, so a code beside a dot near the side edges
                // still shows whole; the codes reach no further up or down than the dots' margin.
                val framed = maxOf(width - 2 * CODE_ROOM, width / 2)
                val view = MapCamera.flight(circle, trackPoints, framed, height, padding = 28.0, maxZoom = 9.0)
                map.moveCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder().target(LatLng(view.lat, view.lon)).zoom(view.zoom).build()))
            },
        )
    }
}

/** Room beside the flight map's side edges for an airport's code, on top of the dots' margin (dp). */
private const val CODE_ROOM = 16.0

/**
 * Whether each end of a flight's great [circle] ([longitude, latitude] points from departure to arrival) has its code
 * on the left of its dot (departure, arrival): one the line leaves to the right, nearer level than upright on the flat
 * map, would have the line run through a code on the usual right side.
 */
internal fun codeSides(circle: List<DoubleArray>): Pair<Boolean, Boolean> {
    fun mercator(lat: Double) = ln(tan(PI / 4 + Math.toRadians(lat.coerceIn(-85.05, 85.05)) / 2))
    fun leavesRight(end: DoubleArray, along: List<DoubleArray>): Boolean {
        val next = along.firstOrNull { it[0] != end[0] || it[1] != end[1] } ?: return false
        val dx = Math.toRadians(((next[0] - end[0] + 540.0) % 360.0) - 180.0) // the short way across the date line
        val dy = mercator(next[1]) - mercator(end[1])
        return dx > abs(dy)
    }
    if (circle.size < 2) return false to false
    return leavesRight(circle.first(), circle.drop(1)) to leavesRight(circle.last(), circle.asReversed().drop(1))
}

/** The [airports]' GeoJSON ([MapData.airports]: the departure, then the arrival) with `left` on those [sides] put left. */
private fun codesOnTheLeft(airports: String, sides: Pair<Boolean, Boolean>): String {
    val json = JSONObject(airports)
    val features = json.getJSONArray("features")
    for (i in 0 until features.length()) {
        if (if (i == 0) sides.first else sides.second) features.getJSONObject(i).getJSONObject("properties").put("left", true)
    }
    return json.toString()
}

/**
 * The flight map's [style] with each airport's code on the side its dot asks for (`left`, [codesOnTheLeft]), else on
 * the right as first on the Map tab; as far from the dot as the Map tab puts it beside the dot
 * ([MapStyle.codesOnOneSide]), rather than on whichever side has room.
 */
private fun codesEitherSide(style: String): String {
    val json = JSONObject(style)
    val layers = json.getJSONArray("layers")
    for (i in 0 until layers.length()) {
        val layer = layers.getJSONObject(i)
        if (layer.optString("id") != MapStyle.CODE_LAYER) continue
        val left = JSONArray(listOf("==", JSONArray(listOf("get", "left")), true))
        MapStyle.codesOnOneSide(layer.getJSONObject("layout"), JSONArray(listOf("case", left, "right", "left")))
    }
    return json.toString()
}
