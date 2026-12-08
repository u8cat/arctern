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
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AirlineSeatReclineNormal
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.ConfirmationNumber
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Link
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
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightTimes
import pl.u8cat.arctern.data.FlightTrack
import pl.u8cat.arctern.data.TaxiTimes
import pl.u8cat.arctern.ui.PanelCard
import pl.u8cat.arctern.ui.ScreenTopBar
import pl.u8cat.arctern.ui.statusColors
import pl.u8cat.arctern.util.AirlineIcons
import pl.u8cat.arctern.util.Connections
import pl.u8cat.arctern.util.DistanceUnit
import pl.u8cat.arctern.util.Emissions
import pl.u8cat.arctern.util.Format
import pl.u8cat.arctern.util.TimeMode
import pl.u8cat.arctern.util.Tracks
import pl.u8cat.arctern.util.Units

/*
 * A flight's details: the timeline first (the airline and how the flight went; the departure, takeoff, landing,
 * arrival and baggage belt, with the taxi and flying times between them), then the trip it belongs to, the seat,
 * aircraft, booking and price, the flight in numbers, its track and notes.
 */

@Composable
internal fun FlightDetailScreen(
    flight: Flight,
    onBack: () -> Unit,
    trip: List<Flight> = listOf(flight),
    now: Long = System.currentTimeMillis(),
    taxi: TaxiTimes? = null,
    onEdit: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    onOpenFlight: ((Flight) -> Unit)? = null,
    onAttachTrack: (() -> Unit)? = null, // null: no track card (opened from a tab that can't change the flight)
    onRemoveTrack: (() -> Unit)? = null,
    issues: List<Connections.Issue> = emptyList(),
    track: FlightTrack? = null,
    altitudes: List<Double> = emptyList(),
    milestones: List<String> = emptyList(),
) {
    var iconSheet by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var showSource by remember { mutableStateOf(false) }
    if (showSource) DataSourceDialog(flight.dataSource, onDismiss = { showSource = false })
    if (iconSheet) AirlineIconSheet(flight, onDismiss = { iconSheet = false })
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this flight?") },
            text = { Text("${listOf(flight.flightNumber, Format.dateWithWeekday(flight.flightDate)).filter { it.isNotEmpty() }.joinToString(" on ")} goes from your logbook, with its track.") },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; onDelete?.invoke() }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
    Scaffold(
        topBar = {
            ScreenTopBar(
                // "Fri 14 Mar 2025 · LH400"
                title = listOf(Format.dateWithWeekday(flight.flightDate), flight.flightNumber).filter { it.isNotEmpty() }.joinToString(" · "),
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                actions = {
                    if (onEdit != null) IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, contentDescription = "Edit") }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, contentDescription = "More") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            if (flight.dataSource.isNotBlank()) {
                                DropdownMenuItem(text = { Text("View data source") }, onClick = { menu = false; showSource = true })
                            }
                            if (AirlineIcons.key(flight) != null) {
                                DropdownMenuItem(text = { Text("Airline icon") }, onClick = { menu = false; iconSheet = true })
                            }
                            if (onDelete != null) {
                                DropdownMenuItem(
                                    text = { Text("Delete flight", color = MaterialTheme.colorScheme.error) },
                                    onClick = { menu = false; confirmDelete = true },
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
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (issues.isNotEmpty()) IssuesCard(flight, issues)
            TimelineCard(flight, now, taxi)
            TripLink(flight, trip, onOpenFlight)
            Tiles(flight, trip)
            NumbersCard(flight, milestones)
            if (onAttachTrack != null) TrackCard(flight, track, altitudes, onAttachTrack, onRemoveTrack)
            if (flight.notes.isNotBlank()) {
                PanelCard {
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

@Composable
private fun IssuesCard(flight: Flight, issues: List<Connections.Issue>) {
    PanelCard {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            issues.forEach { issue ->
                Row(verticalAlignment = Alignment.Top) {
                    IssueMarker(issue.level, Modifier.padding(top = 1.dp), size = 16.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(issueText(issue), style = MaterialTheme.typography.bodySmall)
                }
            }
            if (flight.confirmed && issues.any { it.level == Connections.Level.WARNING }) {
                Text(
                    "You confirmed this flight's data is accurate, so My Flights doesn't show its ⚠️.",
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
        else -> FlightTimes.minutesBetween(f)?.takeIf { it > 0 }?.let {
            Leg("Flight time " + (if (FlightTimes.durationEstimated(f)) "~" else "") + Format.duration(it))
        }
    }
    rows += toArrival to Stop(
        arrival.main, arrival.struck, arrival.tone, code = Format.code(f.arrivalIata, f.arrivalIcao),
        city = f.arrivalCity.ifEmpty { f.arrivalName }, country = f.arrivalCountry, iata = f.arrivalIata,
        detail = terminalAndGate(f.arrTerminal, f.arrGate), happened = arrival.actual, big = true,
    )
    if (f.baggageBelt.isNotBlank()) rows += null to Stop(null, title = "Baggage", detail = "Belt ${f.baggageBelt.trim()}", happened = false)

    PanelCard {
        // The airline's full name, and how the flight went.
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                f.airlineName.ifEmpty { f.airlineIata }, Modifier.weight(1f),
                style = TextStyle(fontSize = 13.sp), color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            pillFor(f, now, taxi)?.let { StatusText(it) }
        }
        val operator = listOf(f.operatingAirlineName.ifEmpty { f.operatingAirlineCode }, f.operatingFlightNumber).filter { it.isNotBlank() }
        if (operator.isNotEmpty()) {
            Text("Operated by " + operator.joinToString(" "), style = TextStyle(fontSize = 12.sp), color = colors.onSurfaceVariant)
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

private val timeColumn = 58.dp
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
 * "Flight 1 of 2 to San Francisco · Then UA1416 to SFO, after 2 h 47 m at JFK": the trip this flight is part of, with
 * a tap to the next flight (or, from the last one, the one before).
 */
@Composable
private fun TripLink(f: Flight, trip: List<Flight>, onOpenFlight: ((Flight) -> Unit)?) {
    if (trip.size < 2) return
    val i = trip.indexOfFirst { it.id == f.id }.takeIf { it >= 0 } ?: return
    val colors = MaterialTheme.colorScheme
    val end = trip.last()
    val destination = end.arrivalCity.ifEmpty { Format.code(end.arrivalIata, end.arrivalIcao) }
    val other = if (i < trip.lastIndex) trip[i + 1] else trip[i - 1]
    val (earlier, later) = if (i < trip.lastIndex) f to other else other to f
    val at = Format.code(earlier.arrivalIata, earlier.arrivalIcao)
    val gap = FlightTimes.span(FlightTimes.effectiveArrival(earlier), FlightTimes.effectiveDeparture(later))
    val wait = if (gap != null) "${Format.duration(gap)} at $at" else "a change at $at"
    val number = other.flightNumber.ifEmpty { "the flight" }
    val text = if (i < trip.lastIndex) "Then $number to ${Format.code(other.arrivalIata, other.arrivalIcao)}, after $wait"
    else "After $number from ${Format.code(other.departureIata, other.departureIcao)}, $wait"
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surfaceVariant)
            .then(
                if (onOpenFlight == null) Modifier
                else Modifier.clickable(onClickLabel = "Open ${other.flightNumber.ifEmpty { "that flight" }}") { onOpenFlight(other) },
            )
            .padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Outlined.Link, contentDescription = null, tint = colors.primary, modifier = Modifier.size(20.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Flight ${i + 1} of ${trip.size} to $destination", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(text, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        if (onOpenFlight != null) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = colors.onSurfaceVariant)
    }
}

// ------------------------------------------------------------------------------------------------------------- tiles

private class Tile(val icon: ImageVector, val label: String, val value: String, val sub: String, val copy: Boolean = false)

/** Seat, aircraft, booking and price, two by two; a tile only where there is something to show. */
@Composable
private fun Tiles(f: Flight, trip: List<Flight>) {
    val tiles = buildList {
        if (f.seatNumber.isNotBlank() || f.cabinClass.isNotBlank() || f.seatType.isNotBlank()) {
            val value = f.seatNumber.ifBlank { f.cabinClass.ifBlank { f.seatType } }
            val sub = listOf(f.cabinClass, f.seatType).filter { it.isNotBlank() && it != value }.joinToString(" · ")
            add(Tile(Icons.Filled.AirlineSeatReclineNormal, "Seat", value, sub))
        }
        val aircraft = f.aircraftName.ifBlank { f.aircraftType }
        if (aircraft.isNotBlank() || f.registration.isNotBlank()) {
            add(Tile(Icons.Filled.Flight, "Aircraft", aircraft.ifBlank { f.registration }, if (aircraft.isBlank()) "" else f.registration))
        }
        if (f.bookingReference.isNotBlank()) add(Tile(Icons.Outlined.ConfirmationNumber, "Booking", f.bookingReference, f.flightReason, copy = true))
        else if (f.flightReason.isNotBlank()) add(Tile(Icons.Outlined.ConfirmationNumber, "Reason", f.flightReason, ""))
        if (f.price != null) {
            val ahead = f.purchaseDate?.let { Math.floorDiv(f.flightDate - it, 86_400_000L) }?.takeIf { it >= 0 }
            val sub = listOfNotNull(
                "for the trip".takeIf { trip.size > 1 },
                ahead?.let { if (it == 0L) "bought the same day" else "bought $it day${if (it == 1L) "" else "s"} ahead" },
            ).joinToString(" · ")
            add(Tile(Icons.Outlined.Payments, "Price", Format.price(f), sub))
        }
    }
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
    PanelCard(modifier, contentPadding = androidx.compose.foundation.layout.PaddingValues(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(tile.icon, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(15.dp))
            Text(tile.label, style = TextStyle(fontSize = 12.sp), color = colors.onSurfaceVariant)
        }
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                tile.value, Modifier.weight(1f, fill = false),
                style = if (tile.copy) TextStyle(fontFamily = FontFamily.Monospace, fontSize = 18.sp, fontWeight = FontWeight.Medium, letterSpacing = 1.sp)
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

/** Distance, gate to gate, in the air and this seat's CO₂, two by two, and the flight's milestones. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NumbersCard(f: Flight, milestones: List<String>) {
    val colors = MaterialTheme.colorScheme
    val numbers = buildList {
        if (f.distance > 0) add(Format.distance(f.distance) to "Distance")
        FlightTimes.minutesBetween(f)?.takeIf { it > 0 }?.let {
            add((if (FlightTimes.durationEstimated(f)) "~" else "") + Format.duration(it) to "Gate to gate")
        }
        FlightTimes.span(f.takeoffUtc, f.landingUtc)?.takeIf { it > 0 }?.let { add(Format.duration(it) to "In the air") }
        Emissions.of(f)?.let { add("~" + Format.mass(it.co2) to "CO₂ for your seat") } // an estimate, always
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

@Composable
private fun TrackCard(f: Flight, track: FlightTrack?, altitudes: List<Double>, onAttach: () -> Unit, onRemove: (() -> Unit)?) {
    val colors = MaterialTheme.colorScheme
    PanelCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Track", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
            if (track != null) {
                val points = remember(track) { Tracks.decode(track.points).size }
                Text("${"%,d".format(points)} points", style = TextStyle(fontSize = 12.sp), color = colors.onSurfaceVariant, maxLines = 1)
            }
        }
        Spacer(Modifier.height(8.dp))
        if (track == null) {
            Text(
                "Attach a GPX or KML recording of this flight; its length becomes the flight's distance.",
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
            )
        } else {
            if (altitudes.size >= 2 && altitudes.max() > 0) {
                AltitudeProfile(altitudes, Modifier.fillMaxWidth().height(64.dp))
                Spacer(Modifier.height(6.dp))
            }
            Row {
                if (altitudes.size >= 2 && altitudes.max() > 0) {
                    Text("Altitude, up to ${altitude(altitudes.max())}", Modifier.weight(1f), style = TextStyle(fontSize = 12.sp), color = colors.onSurfaceVariant)
                } else {
                    Spacer(Modifier.weight(1f))
                }
                f.trackDistance?.let { Text("Recorded ${Format.distance(it)}", style = TextStyle(fontSize = 12.sp), color = colors.onSurfaceVariant) }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onAttach) { Text(if (track == null) "Attach GPX/KML" else "Replace") }
            if (track != null && onRemove != null) OutlinedButton(onClick = onRemove) { Text("Remove") }
        }
    }
}

/** An altitude in feet with miles and nautical miles, in metres with kilometres: "39,000 ft", "11,900 m". */
private fun altitude(metres: Double): String =
    if (Units.distance == DistanceUnit.KM) "%,d${Format.UNIT_SPACE}m".format(Math.round(metres / 100.0) * 100)
    else "%,d${Format.UNIT_SPACE}ft".format(Math.round(metres / 0.3048 / 1000.0) * 1000)

/** The track's altitude from first point to last, filled below the line. */
@Composable
private fun AltitudeProfile(altitudes: List<Double>, modifier: Modifier, lineWidth: Dp = 2.dp) {
    val color = MaterialTheme.colorScheme.primary
    val top = altitudes.max().coerceAtLeast(1.0)
    Canvas(modifier) {
        val step = size.width / (altitudes.size - 1)
        fun y(a: Double) = (size.height - (a.coerceAtLeast(0.0) / top * (size.height - lineWidth.toPx()))).toFloat()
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
