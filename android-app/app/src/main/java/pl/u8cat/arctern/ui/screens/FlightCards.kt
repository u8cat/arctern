package pl.u8cat.arctern.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightTimes
import pl.u8cat.arctern.data.TaxiTimes
import pl.u8cat.arctern.ui.FitText
import pl.u8cat.arctern.ui.statusColors
import pl.u8cat.arctern.util.Connections
import pl.u8cat.arctern.util.FlightMerge
import pl.u8cat.arctern.util.Format
import pl.u8cat.arctern.util.Groups
import pl.u8cat.arctern.util.TimeMode
import pl.u8cat.arctern.util.TimeStats
import pl.u8cat.arctern.util.Units
import java.time.LocalDate
import java.time.ZoneId

/*
 * My Flights' cards, drawn like boarding passes. A card is a trip: one flight, or connected flights (Groups), each
 * shown in full with the connection between them. Cancelled flights are cards of their own.
 */

/** The cards of My Flights: the trips, then each cancelled flight alone. */
internal fun listTrips(flights: List<Flight>): List<List<Flight>> =
    Groups.trips(flights) + flights.filter { it.cancelled }.map { listOf(it) }

/** Minutes from the trip's first departure to its last arrival (a flight's own duration), when known. */
internal fun tripMinutes(trip: List<Flight>): Int? =
    if (trip.size == 1) trip[0].durationMinutes.takeIf { it > 0 }
    else FlightTimes.span(FlightTimes.effectiveDeparture(trip.first()), FlightTimes.effectiveArrival(trip.last()))

/**
 * "Trip 19h 35m · EUR 1,240": the trip's time and its price, which is on its first flight (a price on a later flight
 * is marked ⚠️ there), or null when neither is known.
 */
private fun tripSummary(trip: List<Flight>): String? {
    val time = if (trip.size == 1) Format.flightDuration(trip[0]).takeIf { it != "—" }
    else tripMinutes(trip)?.let {
        val estimated = FlightTimes.departureEstimated(trip.first()) || FlightTimes.arrivalEstimated(trip.last())
        (if (estimated) "~" else "") + Format.duration(it)
    }
    val cost = Format.price(trip.first())
    if (time == null && cost.isEmpty()) return null
    return "Trip " + listOfNotNull(time, cost.ifEmpty { null }).joinToString(" · ")
}

private enum class PillKind { LATE, GOOD, BAD, SOON }

private class Pill(val text: String, val kind: PillKind)

/**
 * What the pill on a flight says: cancelled or diverted; for a flight still to come, when it leaves; otherwise how
 * late it arrived ("~" when estimated from its landing, as in the statistics).
 */
private fun pillFor(f: Flight, now: Long, taxi: TaxiTimes?): Pill? {
    if (f.cancelled) return Pill("Cancelled", PillKind.BAD)
    if (f.divertedTo.isNotEmpty()) return Pill("Diverted to ${f.divertedTo}", PillKind.LATE)
    if (!FlightTimes.departedBy(f, now)) return Pill(countdown(f, now), PillKind.SOON)
    val delay = taxi?.let { TimeStats.arrivalDelay(f, it) } ?: return null
    val sign = if (delay.estimated) "~" else ""
    return when {
        delay.minutes >= TimeStats.ON_TIME_MINUTES -> Pill(sign + Format.duration(delay.minutes) + " late", PillKind.LATE)
        delay.minutes < 0 -> Pill(sign + Format.duration(-delay.minutes) + " early", PillKind.GOOD)
        else -> Pill(sign + "On time", PillKind.GOOD)
    }
}

/** "In 3h 20m" within half a day, then "Today", "Tomorrow", "In 12 days" by the flight date. */
private fun countdown(f: Flight, now: Long): String {
    val minutes = ((FlightTimes.leavesAt(f) - now) / 60_000L).toInt()
    if (minutes < 12 * 60) return "In " + Format.duration(minutes.coerceAtLeast(1))
    val today = LocalDate.now(ZoneId.systemDefault()).toEpochDay()
    return when (val days = Math.floorDiv(f.flightDate, 86_400_000L) - today) {
        in Long.MIN_VALUE..0L -> "Today"
        1L -> "Tomorrow"
        else -> "In $days days"
    }
}

/**
 * One trip's card. A tap on a flight opens it, a long press selects it ([selected]: the selected flights; while any
 * are, a tap selects too). The row between two connected flights offers to split the trip there ([onSplit] with the
 * later flight).
 */
@Composable
internal fun TripCard(
    trip: List<Flight>,
    issues: Map<String, List<Connections.Issue>>,
    now: Long,
    taxi: TaxiTimes?,
    selected: Set<String>,
    onClick: (Flight) -> Unit,
    onLongClick: (Flight) -> Unit,
    onSplit: (Flight) -> Unit,
    modifier: Modifier = Modifier,
) {
    val upcoming = !FlightTimes.departedBy(trip.last(), now)
    val shape = RoundedCornerShape(16.dp)
    val colors = MaterialTheme.colorScheme
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface)
            .border(if (upcoming) 1.5.dp else 1.dp, if (upcoming) colors.primary else colors.outlineVariant, shape),
    ) {
        trip.forEachIndexed { i, f ->
            if (i > 0) ConnectionRow(trip[i - 1], f, onClick = { onSplit(f) })
            FlightSection(
                f,
                marker = Connections.marker(f, issues[f.id]),
                pill = pillFor(f, now, taxi),
                selecting = selected.isNotEmpty(),
                selected = f.id in selected,
                onClick = { onClick(f) },
                onLongClick = { onLongClick(f) },
            )
        }
        if (!trip.first().cancelled) tripSummary(trip)?.let { TripFooter(it) }
    }
}

/** One flight in full: date, flight and airline; the route; each end's city, times, terminal and gate. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FlightSection(
    f: Flight,
    marker: Connections.Level?,
    pill: Pill?,
    selecting: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongClick()
                },
                onLongClickLabel = if (selected) "Deselect" else "Select",
            )
            .background(if (selected) colors.primary.copy(alpha = 0.12f) else Color.Transparent)
            .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Header(f, marker, pill, selecting, selected)
        val faded = Modifier.alpha(if (f.cancelled) 0.55f else 1f)
        Route(f, faded)
        Row(faded.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            End(f, departure = true, Modifier.weight(1f))
            End(f, departure = false, Modifier.weight(1f))
        }
    }
}

private val headerStyle = TextStyle(fontSize = 13.sp)

/** The date with its weekday on a line of its own, then "LH400 · [icon] Lufthansa", the problem marker and the pill. */
@Composable
private fun Header(f: Flight, marker: Connections.Level?, pill: Pill?, selecting: Boolean, selected: Boolean) {
    val colors = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (selecting) {
            Icon(
                if (selected) Icons.Filled.CheckCircle else Icons.Outlined.Circle,
                contentDescription = if (selected) "Selected" else "Not selected",
                tint = if (selected) colors.primary else colors.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
        Text(Format.dateWithWeekday(f.flightDate), style = headerStyle, color = colors.onSurfaceVariant, maxLines = 1)
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        val airline = f.airlineName.ifEmpty { f.airlineIata }
        if (f.flightNumber.isNotEmpty()) {
            Text(
                if (airline.isEmpty()) f.flightNumber else "${f.flightNumber} ·",
                style = headerStyle,
                color = colors.onSurfaceVariant,
                maxLines = 1,
            )
        }
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            if (airline.isNotEmpty()) {
                AirlineIcon(f)
                Text(airline, style = headerStyle, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        marker?.let { IssueMarker(it, size = 18.dp) }
        pill?.let { StatusPill(it) }
    }
}

@Composable
private fun StatusPill(p: Pill) {
    val s = statusColors
    val c = MaterialTheme.colorScheme
    val (background, text) = when (p.kind) {
        PillKind.LATE -> s.lateContainer to s.onLateContainer
        PillKind.GOOD -> s.earlyContainer to s.onEarlyContainer
        PillKind.BAD -> c.errorContainer to c.onErrorContainer
        PillKind.SOON -> c.primary to c.onPrimary
    }
    Text(
        p.text,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(background).padding(horizontal = 8.dp, vertical = 3.dp),
        color = text,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
    )
}

private val codeStyle = TextStyle(fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp)

/** "FRA ---✈--- JFK" with the flight time and distance under the plane. */
@Composable
private fun Route(f: Flight, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(Format.code(f.departureIata, f.departureIcao), style = codeStyle, color = colors.onSurface)
        Column(
            Modifier.weight(1f).padding(top = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                DashedLine(colors.outline, Modifier.weight(1f))
                Icon(Icons.Filled.Flight, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp).rotate(90f))
                DashedLine(colors.outline, Modifier.weight(1f))
            }
            val middle = listOf(Format.flightDuration(f), if (f.distance > 0) Format.distance(f.distance) else "—")
                .filter { it != "—" }.joinToString(" · ")
            if (middle.isNotEmpty()) FitText(middle, TextStyle(fontSize = 12.sp, color = colors.onSurfaceVariant))
        }
        Text(Format.code(f.arrivalIata, f.arrivalIcao), style = codeStyle, color = colors.onSurface)
    }
}

@Composable
private fun DashedLine(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.height(1.5.dp)) {
        val y = size.height / 2
        drawLine(
            color, Offset(0f, y), Offset(size.width, y), strokeWidth = size.height,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())),
        )
    }
}

/** One end of the flight: the city, the times, terminal and gate. The arrival is aligned to the right. */
@Composable
private fun End(f: Flight, departure: Boolean, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val city = if (departure) f.departureCity.ifEmpty { f.departureName } else f.arrivalCity.ifEmpty { f.arrivalName }
    val place = if (departure) listOf("Terminal" to f.depTerminal, "Gate" to f.depGate)
    else listOf("Terminal" to f.arrTerminal, "Gate" to f.arrGate)
    val placeText = place.filter { it.second.isNotBlank() }.joinToString(" · ") { Format.labelled(it.first, it.second) }
    Column(
        modifier,
        horizontalAlignment = if (departure) Alignment.Start else Alignment.End,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (city.isNotEmpty()) {
            Text(city, style = headerStyle, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Times(f, departure)
        if (placeText.isNotEmpty()) {
            Text(placeText, style = TextStyle(fontSize = 12.sp), color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * The scheduled time and the actual one. When they differ, the scheduled time is struck through, before the actual
 * departure and after the actual arrival; the actual time is red when 15 minutes or more late and green when early.
 */
@Composable
private fun Times(f: Flight, departure: Boolean) {
    val inUtc = Units.time == TimeMode.UTC
    val scheduledKind = if (departure) FlightTimes.Kind.SCHEDULED_DEPARTURE else FlightTimes.Kind.SCHEDULED_ARRIVAL
    val scheduled = FlightTimes.clock(f, scheduledKind, inUtc)
    val actual = FlightTimes.clock(f, if (departure) FlightTimes.Kind.ACTUAL_DEPARTURE else FlightTimes.Kind.ACTUAL_ARRIVAL, inUtc)
    val delay = FlightTimes.delayMinutes(f, departure)
    val status = statusColors
    val colors = MaterialTheme.colorScheme
    val actualColor = when {
        delay == null -> colors.onSurface
        delay >= TimeStats.ON_TIME_MINUTES -> status.late
        delay < 0 -> status.early
        else -> colors.onSurface
    }
    val sameTime = scheduled != null && actual != null &&
        scheduled.hour == actual.hour && scheduled.minute == actual.minute && scheduled.dayShift == actual.dayShift
    val struck = scheduled.takeIf { actual != null && !sameTime }
    val main = actual ?: scheduled
    val big = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.Medium)
    val small = TextStyle(fontSize = 14.sp, color = colors.onSurfaceVariant, textDecoration = TextDecoration.LineThrough)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (departure && struck != null) Text(clockText(struck, false, inUtc), Modifier.alignByBaseline(), style = small)
        Text(
            if (main == null) AnnotatedString("—") else clockText(main, actual == null && FlightTimes.isEstimated(f, scheduledKind), inUtc),
            Modifier.alignByBaseline(),
            style = big,
            color = if (actual != null) actualColor else colors.onSurface,
        )
        if (!departure && struck != null) Text(clockText(struck, false, inUtc), Modifier.alignByBaseline(), style = small)
    }
}

/**
 * "11:07", "~10:15", "09:05" with a small raised "+1". Bare in the zone the user chose; a small "UTC" (local mode) or
 * "local" (UTC mode) when the airport's UTC offset is unknown, as Format.timeShort says.
 */
private fun clockText(c: FlightTimes.Clock, estimated: Boolean, inUtc: Boolean) = buildAnnotatedString {
    if (estimated) append("~")
    append(Format.time(c.hour, c.minute))
    val shift = when {
        c.dayShift > 0 -> "+${c.dayShift}"
        c.dayShift < 0 -> "−${-c.dayShift}"
        else -> ""
    }
    if (shift.isNotEmpty()) withStyle(SpanStyle(fontSize = 11.sp, baselineShift = BaselineShift.Superscript)) { append(shift) }
    val zone = when {
        c.utc == inUtc -> ""
        c.utc -> " UTC"
        else -> " local"
    }
    if (zone.isNotEmpty()) withStyle(SpanStyle(fontSize = 11.sp)) { append(zone) }
}

/**
 * Between two connected flights: "5h 27m at HEL · Helsinki". Flights that don't meet at one airport say so (a trip's
 * flights should). A tap offers to split the trip here.
 */
@Composable
private fun ConnectionRow(prev: Flight, next: Flight, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val meets = FlightMerge.sameAirport(prev.arrivalIata, prev.arrivalIcao, next.departureIata, next.departureIcao)
    val code = Format.code(next.departureIata, next.departureIcao)
    val city = next.departureCity.ifEmpty { next.departureName }
    val gap = FlightTimes.span(FlightTimes.effectiveArrival(prev), FlightTimes.effectiveDeparture(next))
    val text = when {
        !meets -> "Lands at ${Format.code(prev.arrivalIata, prev.arrivalIcao)}, but the next flight leaves from $code"
        else -> (if (gap != null) "${Format.duration(gap)} at $code" else "Change at $code") +
            if (city.isNotEmpty()) " · $city" else ""
    }
    val tint = if (meets) colors.onPrimaryContainer else colors.error
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clickable(onClickLabel = "Split the trip here", onClick = onClick)
            .background(if (meets) colors.primaryContainer.copy(alpha = 0.5f) else colors.error.copy(alpha = 0.08f))
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(if (meets) Icons.Outlined.Schedule else Icons.Outlined.WarningAmber, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
        Text(text, style = headerStyle, fontWeight = FontWeight.Medium, color = tint)
    }
}

@Composable
private fun TripFooter(text: String) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        DashedLine(colors.outlineVariant, Modifier.fillMaxWidth())
        Text(
            text,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            style = headerStyle,
            fontWeight = FontWeight.Medium,
            color = colors.onSurface.copy(alpha = 0.85f),
        )
    }
}
