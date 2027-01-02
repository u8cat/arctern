package pl.u8cat.arctern.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightTimes
import pl.u8cat.arctern.data.TaxiTimes
import pl.u8cat.arctern.ui.statusColors
import pl.u8cat.arctern.util.AirlineNames
import pl.u8cat.arctern.util.CardSettings
import pl.u8cat.arctern.util.Connections
import pl.u8cat.arctern.util.FlightMerge
import pl.u8cat.arctern.util.Format
import pl.u8cat.arctern.util.Payments
import pl.u8cat.arctern.util.Groups
import pl.u8cat.arctern.util.TimeMode
import pl.u8cat.arctern.util.TimeStats
import pl.u8cat.arctern.util.Units

/*
 * My Flights' cards, drawn like boarding passes. A card is a trip: one flight, or connected flights (Groups), each
 * shown in full with the connection between them. Cancelled flights are cards of their own.
 */

/** The cards of My Flights: the trips, then each cancelled flight alone. */
internal fun listTrips(flights: List<Flight>): List<List<Flight>> =
    Groups.trips(flights) + flights.filter { it.cancelled }.map { listOf(it) }

/** [flights] with their [trips] ([listTrips]), worked out together, so a screen never shows one without the other. */
internal class FlightTrips(val flights: List<Flight>, val trips: List<List<Flight>>) {
    /** The trip of the flight with [id], as [Groups.trips] has it (a cancelled flight is in none); null when none. */
    fun tripOf(id: String): List<Flight>? = trips.firstOrNull { t -> t.any { it.id == id && !it.cancelled } }
}

/**
 * Minutes from the trip's first departure to its last arrival (a flight's own duration), when known: both actual, else
 * both planned ([FlightTimes.gates]), never an actual time against a planned one.
 */
internal fun tripMinutes(trip: List<Flight>): Int? =
    if (trip.size == 1) trip[0].durationMinutes.takeIf { it > 0 }
    else FlightTimes.gates(trip.first(), trip.last()).let { FlightTimes.span(it.departure, it.arrival) }

/**
 * "Trip 19 h 35 m · EUR 1,240 · ABC123": the trip's time, then, when Settings → Flight card shows them ([price],
 * [confirmation]), its price in the currency it was bought in and its confirmation code, both on its first flight (one
 * on a later flight is marked ⚠️ there); null when there is nothing to show.
 */
internal fun tripSummary(
    trip: List<Flight>,
    price: Boolean = CardSettings.showPrice,
    confirmation: Boolean = CardSettings.showConfirmation,
): String? {
    val time = if (trip.size == 1) Format.flightDuration(trip[0]).takeIf { it != "—" }
    else tripMinutes(trip)?.let {
        val estimated = FlightTimes.gates(trip.first(), trip.last()).estimated
        (if (estimated) "~" else "") + Format.duration(it)
    }
    val parts = listOfNotNull(
        time?.let { "Trip $it" },
        Payments.price(trip.first()).takeIf { price && it.isNotEmpty() },
        trip.first().bookingReference.trim().takeIf { confirmation && it.isNotEmpty() },
    )
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

internal enum class PillKind { LATE, GOOD, BAD, SOON }

/** Equal when it says the same: a card whose pill is unchanged at the minute's tick isn't drawn again. */
internal data class Pill(val text: String, val kind: PillKind)

/**
 * What the pill on a flight says: cancelled or diverted; for a flight still to come, when it leaves; otherwise how
 * late it arrived ("~" when estimated from its landing, as in the statistics, but never "~On time").
 */
internal fun pillFor(f: Flight, now: Long, taxi: TaxiTimes?): Pill? {
    if (f.cancelled) return Pill("Cancelled", PillKind.BAD)
    if (f.divertedTo.isNotEmpty()) return Pill("Diverted to ${f.divertedTo}", PillKind.LATE)
    if (!FlightTimes.departedBy(f, now)) return Pill(countdown(f, now), PillKind.SOON)
    val delay = taxi?.let { TimeStats.arrivalDelay(f, it) } ?: return null
    val sign = if (delay.estimated) "~" else ""
    return when {
        delay.minutes >= TimeStats.ON_TIME_MINUTES -> Pill(sign + Format.duration(delay.minutes) + " late", PillKind.LATE)
        delay.minutes < 0 -> Pill(sign + Format.duration(-delay.minutes) + " early", PillKind.GOOD)
        else -> Pill("On time", PillKind.GOOD) // never "~On time", estimated or not
    }
}

/** How long until [f] leaves ([Format.countdown]). */
private fun countdown(f: Flight, now: Long): String = countdownTo(f, FlightTimes.leavesAt(f), now, FlightTimes.hasDepartureTime(f))

/**
 * How long until [f] leaves at [departs]: hours and minutes, or days ([Format.countdown]); when nothing [timed] it, only
 * its date, in days from today ([Format.countdownDays]), not hours from its midnight. Its date is read as UTC, as when
 * it leaves ([FlightTimes.leavesAt]), so the days count from [now]'s UTC date: "Today" lasts until it has left.
 */
internal fun countdownTo(f: Flight, departs: Long, now: Long, timed: Boolean): String {
    if (timed) return Format.countdown((departs - now) / 60_000L)
    val day = 86_400_000L
    return Format.countdownDays(Math.floorDiv(f.depLocalDate ?: f.flightDate, day) - Math.floorDiv(now, day))
}

/**
 * One trip's card. A tap on a flight opens it, a long press selects it ([selected]: the selected flights; while any
 * are, a tap selects too). While flights are being selected, the row between two connected flights has an unlink
 * button that splits the trip there ([onSplit] with the later flight).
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
            if (i > 0) ConnectionRow(trip[i - 1], f, selecting = selected.isNotEmpty(), onSplit = { onSplit(f) })
            FlightSection(
                f,
                marker = Connections.marker(f, issues[f.id]),
                pill = pillFor(f, now, taxi),
                taxi = taxi,
                selecting = selected.isNotEmpty(),
                selected = f.id in selected,
                onClick = { onClick(f) },
                onLongClick = { onLongClick(f) },
            )
        }
        if (!trip.first().cancelled) tripSummary(trip)?.let { TripFooter(it) }
    }
}

/** One flight in full: date, flight and airline; the route and cities; each end's times, terminal and gate. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FlightSection(
    f: Flight,
    marker: Connections.Level?,
    pill: Pill?,
    taxi: TaxiTimes?,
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
        Column(
            Modifier.alpha(if (f.cancelled) 0.55f else 1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Route(f)
            Cities(f)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                End(f, departure = true, taxi, Modifier.weight(1f))
                End(f, departure = false, taxi, Modifier.weight(1f))
            }
        }
    }
}

private val headerStyle = TextStyle(fontSize = 13.sp)

/**
 * The airline's icon, two lines tall, beside the date with its weekday (and, on its right, the problem marker and the
 * pill) and "Lufthansa · LH400" below it. A codeshare flight shows the airline Settings → Flight card picks.
 */
@Composable
private fun Header(flight: Flight, marker: Connections.Level?, pill: Pill?, selecting: Boolean, selected: Boolean) {
    val colors = MaterialTheme.colorScheme
    // The same flight object while the flight and the setting are, so the icon isn't made again when the pill changes.
    val f = remember(flight, CardSettings.codeshare) { CardSettings.shown(flight) }
    val airline = AirlineNames.short(f.airlineName.ifEmpty { f.airlineIata }) // "China Southern", not "… Airlines"
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (selecting) {
            Icon(
                if (selected) Icons.Filled.CheckCircle else Icons.Outlined.Circle,
                contentDescription = if (selected) "Selected" else "Not selected",
                tint = if (selected) colors.primary else colors.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
        AirlineIcon(f, size = 36.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    Format.dateWithWeekday(f.flightDate), Modifier.weight(1f),
                    style = headerStyle, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                marker?.let { IssueMarker(it, size = 18.dp) }
                pill?.let { StatusPill(it) }
            }
            // "Airline · LH400": the name gives way ("…") before the flight number does.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                if (airline.isNotEmpty()) {
                    Text(
                        airline, Modifier.weight(1f, fill = false),
                        style = headerStyle, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (f.flightNumber.isNotEmpty()) {
                    Text(
                        if (airline.isEmpty()) f.flightNumber else "· ${f.flightNumber}",
                        style = headerStyle, color = colors.onSurfaceVariant, maxLines = 1,
                    )
                }
            }
        }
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

// The codes' line is no taller than the letters, so the city sits right under its code.
private val codeStyle = TextStyle(
    fontSize = 30.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp,
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both),
)

/** "FRA ---✈--- JFK". */
@Composable
private fun Route(f: Flight) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(Format.code(f.departureIata, f.departureIcao), style = codeStyle, color = colors.onSurface)
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            DashedLine(colors.outline, Modifier.weight(1f))
            Icon(Icons.Filled.Flight, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp).rotate(90f))
            DashedLine(colors.outline, Modifier.weight(1f))
        }
        Text(Format.code(f.arrivalIata, f.arrivalIcao), style = codeStyle, color = colors.onSurface)
    }
}

/** Each code's city right under it, and the flight time and distance between them, under the plane. */
@Composable
private fun Cities(f: Flight) {
    val colors = MaterialTheme.colorScheme
    val middle = listOf(Format.flightDuration(f), if (f.distance > 0) Format.distance(f.distance) else "—")
        .filter { it != "—" }.joinToString(" · ")
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text(
            f.departureCity.ifEmpty { f.departureName },
            Modifier.weight(1f),
            style = headerStyle, color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        if (middle.isNotEmpty()) {
            Text(middle, Modifier.padding(horizontal = 8.dp), style = TextStyle(fontSize = 12.sp), color = colors.onSurfaceVariant, maxLines = 1)
        }
        Text(
            f.arrivalCity.ifEmpty { f.arrivalName },
            Modifier.weight(1f),
            style = headerStyle.copy(textAlign = TextAlign.End), color = colors.onSurfaceVariant, maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun DashedLine(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.height(1.5.dp)) {
        val y = size.height / 2
        drawLine(
            color, Offset(0f, y), Offset(size.width, y), strokeWidth = size.height,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())),
        )
    }
}

/** One end of the flight: the times, terminal and gate. The arrival is aligned to the right. */
@Composable
private fun End(f: Flight, departure: Boolean, taxi: TaxiTimes?, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val place = if (departure) listOf("Terminal" to f.depTerminal, "Gate" to f.depGate)
    else listOf("Terminal" to f.arrTerminal, "Gate" to f.arrGate)
    val placeText = place.filter { it.second.isNotBlank() }.joinToString(" · ") { Format.labelled(it.first, it.second) }
    Column(
        modifier,
        horizontalAlignment = if (departure) Alignment.Start else Alignment.End,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Times(f, departure, taxi)
        if (placeText.isNotEmpty()) {
            Text(placeText, style = TextStyle(fontSize = 12.sp), color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** How an actual gate time compares with the schedule: 15 minutes or more late, early, or neither. */
internal enum class Tone { PLAIN, LATE, EARLY }

/**
 * One end's times as shown: [main], the actual time, or the scheduled one without it, and [struck], the scheduled time
 * when an actual one differs from it, with [tone] for the actual time's colour. Without the actual gate time, it is
 * estimated from the takeoff or landing with the airport's usual taxi time and shown with "~" (one that comes out at the
 * scheduled time shows just the schedule). [actual]: an actual or estimated gate time is known.
 */
internal class EndTimes(val main: AnnotatedString?, val struck: AnnotatedString?, val tone: Tone, val actual: Boolean)

internal fun endTimes(f: Flight, departure: Boolean, taxi: TaxiTimes?, inUtc: Boolean): EndTimes {
    val scheduledKind = if (departure) FlightTimes.Kind.SCHEDULED_DEPARTURE else FlightTimes.Kind.SCHEDULED_ARRIVAL
    val gateKind = if (departure) FlightTimes.Kind.ACTUAL_DEPARTURE else FlightTimes.Kind.ACTUAL_ARRIVAL
    val scheduled = FlightTimes.clock(f, scheduledKind, inUtc)
    val known = FlightTimes.clock(f, gateKind, inUtc)
    val estimatedGate = if (known == null && taxi != null) estimatedGateTime(f, departure, taxi) else null
    // The flight as if the estimate were its gate time, so it is shown and compared like one.
    val timed = estimatedGate?.let { if (departure) f.copy(actualDepUtc = it) else f.copy(actualArrUtc = it) } ?: f
    val actual = FlightTimes.clock(timed, gateKind, inUtc)
    val delay = FlightTimes.delayMinutes(timed, departure)
    val sameTime = scheduled != null && actual != null &&
        scheduled.hour == actual.hour && scheduled.minute == actual.minute && scheduled.dayShift == actual.dayShift
    val estimated = estimatedGate != null && !sameTime
    val main = if (estimatedGate != null && sameTime) scheduled else actual ?: scheduled
    val tone = when {
        actual == null || sameTime || delay == null -> Tone.PLAIN
        delay >= TimeStats.ON_TIME_MINUTES -> Tone.LATE
        delay < 0 -> Tone.EARLY
        else -> Tone.PLAIN
    }
    return EndTimes(
        main = main?.let { clockText(it, estimated || (actual == null && FlightTimes.isEstimated(f, scheduledKind)), inUtc) },
        struck = scheduled.takeIf { actual != null && !sameTime }?.let { clockText(it, false, inUtc) },
        tone = tone,
        actual = actual != null,
    )
}

/** The colour of an actual time of [tone]. */
@Composable
internal fun toneColor(tone: Tone): Color = when (tone) {
    Tone.LATE -> statusColors.late
    Tone.EARLY -> statusColors.early
    Tone.PLAIN -> MaterialTheme.colorScheme.onSurface
}

/**
 * The scheduled time and the actual one ([endTimes]). When they differ, the scheduled time is struck through, before
 * the actual departure and after the actual arrival; the actual time is red when 15 minutes or more late and green when
 * early.
 */
@Composable
private fun Times(f: Flight, departure: Boolean, taxi: TaxiTimes?) {
    val times = endTimes(f, departure, taxi, Units.time == TimeMode.UTC)
    val colors = MaterialTheme.colorScheme
    val big = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.Medium)
    val small = TextStyle(fontSize = 14.sp, color = colors.onSurfaceVariant, textDecoration = TextDecoration.LineThrough)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (departure && times.struck != null) Text(times.struck, Modifier.alignByBaseline(), style = small)
        Text(times.main ?: AnnotatedString("—"), Modifier.alignByBaseline(), style = big, color = toneColor(times.tone))
        if (!departure && times.struck != null) Text(times.struck, Modifier.alignByBaseline(), style = small)
    }
}

/**
 * The gate time estimated from the takeoff (less the usual taxi-out) or the landing (plus the usual taxi-in), as the
 * delay statistics estimate it; null without those, or for a cancelled or diverted flight's arrival.
 */
private fun estimatedGateTime(f: Flight, departure: Boolean, taxi: TaxiTimes): Long? = when {
    f.cancelled -> null
    departure -> f.takeoffUtc?.let { it - taxi.outMinutes(f.departureIata.ifEmpty { f.departureIcao }) * 60_000L }
    f.divertedTo.isNotEmpty() -> null
    else -> f.landingUtc?.let { it + taxi.inMinutes(f.arrivalIata.ifEmpty { f.arrivalIcao }) * 60_000L }
}

/**
 * "11:07", "~10:15", "09:05" with a small raised "+1". Bare in the zone the user chose; a small "UTC" (local mode) or
 * "local" (UTC mode) when the airport's UTC offset is unknown, as Format.timeShort says.
 */
internal fun clockText(c: FlightTimes.Clock, estimated: Boolean, inUtc: Boolean) = buildAnnotatedString {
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
 * Between two connected flights: "5 h 27 m at HEL · Helsinki". Flights that don't meet at one airport say so (a trip's
 * flights should). While flights are being selected ([selecting]), an unlink button at its end splits the trip here:
 * only there, so a stray tap on the row can't split a trip.
 */
@Composable
private fun ConnectionRow(prev: Flight, next: Flight, selecting: Boolean, onSplit: () -> Unit) {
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
            .background(if (meets) colors.primaryContainer.copy(alpha = 0.5f) else colors.error.copy(alpha = 0.08f))
            .padding(start = 16.dp, end = if (selecting) 4.dp else 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(if (meets) Icons.Outlined.Schedule else Icons.Outlined.WarningAmber, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
        Text(text, Modifier.weight(1f).padding(vertical = 8.dp), style = headerStyle, fontWeight = FontWeight.Medium, color = tint)
        if (selecting) {
            IconButton(onClick = onSplit) {
                Icon(Icons.Filled.LinkOff, contentDescription = "Split the trip at $code", tint = tint)
            }
        }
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
