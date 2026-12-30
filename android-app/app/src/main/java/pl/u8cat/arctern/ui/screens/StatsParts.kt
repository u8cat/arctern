package pl.u8cat.arctern.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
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
import pl.u8cat.arctern.ui.FitText
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import pl.u8cat.arctern.data.Flight
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AirlineSeatReclineExtra
import androidx.compose.material.icons.filled.FlightTakeoff
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Timeline
import pl.u8cat.arctern.data.TaxiTimes
import pl.u8cat.arctern.ui.CyclingStatTile
import pl.u8cat.arctern.ui.StatTile
import pl.u8cat.arctern.ui.rememberBeat
import pl.u8cat.arctern.ui.PanelCard
import pl.u8cat.arctern.ui.SectionHeader
import pl.u8cat.arctern.util.CardSettings
import pl.u8cat.arctern.util.Emissions
import pl.u8cat.arctern.util.Format
import pl.u8cat.arctern.util.Milestones
import pl.u8cat.arctern.util.Stats
import pl.u8cat.arctern.util.TimeStats
import kotlin.math.roundToInt

/**
 * Bars with the count above and a label below each (months, weekdays, years). The bars stand on one baseline in an
 * area [height] tall, the tallest reaching its top under its count; counts and labels shrink to fit narrow columns.
 */
@Composable
internal fun ColumnChart(
    counts: List<Int>,
    labels: List<String>,
    height: Dp = 128.dp,
    minColumnWidth: Dp = 0.dp,
    onClick: ((Int) -> Unit)? = null,
) {
    val max = counts.maxOrNull()?.coerceAtLeast(1) ?: 1
    val colors = MaterialTheme.colorScheme
    val gradient = Brush.verticalGradient(listOf(colors.primary, colors.primary.copy(alpha = 0.35f)))
    val textStyle = MaterialTheme.typography.labelSmall.copy(textAlign = TextAlign.Center)
    // Room left for the tallest bar: the area less its count (at the user's font size) and the gap under it.
    val countHeight = with(LocalDensity.current) { textStyle.lineHeight.toDp() }
    val barSpace = (height - countHeight - 3.dp).coerceAtLeast(12.dp)
    // Columns narrower than [minColumnWidth]: the chart gets wider than its panel and scrolls sideways, opening at
    // the last column (the latest year).
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val scroll = rememberScrollState()
        val wide = minColumnWidth * counts.size > maxWidth
        LaunchedEffect(wide, scroll.maxValue) { if (wide) scroll.scrollTo(scroll.maxValue) }
        Column(if (wide) Modifier.horizontalScroll(scroll).width(minColumnWidth * counts.size) else Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().height(height), verticalAlignment = Alignment.Bottom) {
                counts.forEachIndexed { i, count ->
                    Column(
                        Modifier
                            .weight(1f)
                            .clickable(enabled = onClick != null && count > 0, onClickLabel = "Show the flights") { onClick?.invoke(i) },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        FitText(
                            "$count",
                            textStyle.copy(
                                color = if (count > 0) colors.onSurface else colors.onSurfaceVariant,
                                fontWeight = if (count > 0) FontWeight.SemiBold else FontWeight.Normal,
                            ),
                            Modifier.fillMaxWidth(),
                        )
                        Box(
                            Modifier
                                .padding(top = 3.dp)
                                .fillMaxWidth(0.75f)
                                .height(if (count > 0) (barSpace * (count.toFloat() / max)).coerceAtLeast(6.dp) else 3.dp)
                                .clip(RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp))
                                .background(gradient),
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                counts.indices.forEach { i ->
                    FitText(
                        labels.getOrElse(i) { "" },
                        textStyle.copy(color = colors.onSurfaceVariant),
                        Modifier
                            .weight(1f)
                            .clickable(enabled = onClick != null && counts[i] > 0, onClickLabel = "Show the flights") { onClick?.invoke(i) },
                    )
                }
            }
        }
    }
}

/** A label and its value on one line, with an optional note under it; tappable when [onClick] is given. */
@Composable
internal fun InfoRow(label: String, value: String, note: String? = null, onClick: (() -> Unit)? = null) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = onClick != null) { onClick?.invoke() }
            .padding(vertical = 2.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text(
                value,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (onClick != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
        }
        if (!note.isNullOrBlank()) {
            Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Small print under a panel's figures (sources, what was estimated). */
@Composable
internal fun FinePrint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Shares of a whole: each item with its count, percentage and a bar. */
@Composable
internal fun BreakdownPanel(
    title: String,
    items: List<Stats.Ranked>,
    note: String? = null,
    max: Int = 7,
    onItemClick: ((Stats.Ranked) -> Unit)? = null,
) {
    if (items.isEmpty()) return
    var showAll by rememberSaveable { mutableStateOf(false) }
    val total = items.sumOf { it.count }.coerceAtLeast(1)
    val visible = if (showAll) items else items.take(max)
    PanelCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionHeader(title) {
                if (items.size > max) TextButton(onClick = { showAll = !showAll }) { Text(if (showAll) "Show less" else "See all (${items.size})") }
            }
            for (item in visible) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = onItemClick != null) { onItemClick?.invoke(item) }
                        .padding(vertical = 2.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(item.label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                        Text(
                            "${item.count} · ${Format.percent(item.count.toDouble() / total)}",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Spacer(Modifier.height(3.dp))
                    Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                        Box(
                            Modifier.fillMaxWidth(item.count.toFloat() / total).height(5.dp)
                                .clip(RoundedCornerShape(3.dp)).background(MaterialTheme.colorScheme.primary),
                        )
                    }
                }
            }
            note?.let { FinePrint(it) }
        }
    }
}

/** The astronomical unit (IAU 2012), in km: the Earth's mean distance from the Sun. */
internal const val SUN_KM = 149_597_870.7

/**
 * The six totals of [flights]: flights; distance, then round the Earth, to the Moon and to the Sun, in turn (as
 * myFlightradar24 shows it); time in the air in days, then hours and minutes, months and years (once there is one of them), in turn; airlines,
 * countries and airports; and a note on what was estimated. The two cycling tiles turn together. The Dashboard shows
 * them for every flight taken, Stats for the year picked.
 */
@Composable
internal fun TotalsTiles(flights: List<Flight>, taxi: TaxiTimes) {
    val stats = remember(flights, CardSettings.codeshare) { Stats.overall(flights) } // airlines: as Settings → Flight card picks
    val air = remember(flights, taxi) { TimeStats.airTotal(flights, taxi) }
    val beat by rememberBeat()
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatTile("${stats.totalFlights}", "Flights", Icons.Default.FlightTakeoff, colors.primary, Modifier.weight(1f))
            val km = stats.totalDistanceKm
            CyclingStatTile(
                listOf(
                    Format.distance(km) to "Distance",
                    Format.times(km / Milestones.EARTH_KM) to "round the Earth",
                    Format.times(km / Milestones.MOON_KM) to "to the Moon",
                    Format.times(km / SUN_KM) to "to the Sun",
                ),
                { beat },
                Icons.Default.Timeline, colors.tertiary, Modifier.weight(1f),
            )
        }
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            // Totals carry no "~"; the note below says what was estimated.
            CyclingStatTile(Format.airTimes(air.minutes).map { it to "in the air" }, { beat }, Icons.Default.Schedule, colors.secondary, Modifier.weight(1f))
            // A seat, as for the airline flown most on Stats; the globe is the countries'.
            StatTile("${stats.uniqueAirlines}", "Airlines", Icons.Default.AirlineSeatReclineExtra, colors.primary, Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatTile("${stats.uniqueCountries}", "Countries", Icons.Default.Public, colors.primary, Modifier.weight(1f))
            StatTile("${stats.uniqueAirports}", "Airports", Icons.Default.Place, colors.primary, Modifier.weight(1f))
        }
        if (air.estimatedFlights > 0 || air.withoutTime > 0) {
            FinePrint(
                listOfNotNull(
                    if (air.estimatedFlights > 0) "Time in the air is estimated for ${air.estimatedFlights} flight${if (air.estimatedFlights == 1) "" else "s"}." else null,
                    if (air.withoutTime > 0) {
                        if (air.withoutTime == 1) "1 flight without times is left out." else "${air.withoutTime} flights without times are left out."
                    } else null,
                ).joinToString(" ")
            )
        }
    }
}

/** Air time, delays: the time figures. */
@Composable
internal fun DelayPanel(
    delays: TimeStats.Delays,
    onFlightClick: ((Flight) -> Unit)? = null,
    detailed: Boolean = false,
    onFlightsClick: ((String, List<Flight>) -> Unit)? = null,
) {
    // A count opens its flights: the late ones most late first, the early ones most early first.
    fun opens(title: String, flights: List<Flight>): (() -> Unit)? =
        onFlightsClick?.takeIf { flights.isNotEmpty() }?.let { { it(title, flights) } }
    PanelCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionHeader("Delays")
            if (delays.count == 0) {
                FinePrint("Add the actual arrival or landing time to your flights to see their delays.")
                return@Column
            }
            InfoRow("Average delay", Format.duration(delays.averageLateMinutes.roundToInt()).let { if (it == "—") "0${Format.UNIT_SPACE}m" else it })
            InfoRow("Total delay", Format.longDuration(delays.totalLateMinutes.toLong()).let { if (it == "—") "0${Format.UNIT_SPACE}m" else it },
                onClick = opens("Late arrivals", delays.mostDelayed.map { it.flight }))
            InfoRow("On time", "${Format.percent(delays.onTimeShare)} (${delays.onTimeCount} of ${delays.count})",
                note = "Arrived less than ${TimeStats.ON_TIME_MINUTES} minutes late",
                onClick = opens("On time", delays.delays.filter { it.minutes < TimeStats.ON_TIME_MINUTES }.map { it.flight }))
            delays.worst?.let { w ->
                InfoRow("Worst delay", "${if (w.estimated) "~" else ""}${Format.duration(w.minutes)}",
                    note = flightLabel(w.flight), onClick = onFlightClick?.let { { it(w.flight) } })
            }
            if (detailed) {
                InfoRow("Early arrivals", "${delays.early.size}", note = if (delays.early.isEmpty()) null else "${Format.longDuration(delays.earlyMinutes.toLong())} early in all",
                    onClick = opens("Early arrivals", delays.early.sortedBy { it.minutes }.map { it.flight }))
                delays.bestEarly?.let { b ->
                    InfoRow("Most early", "${if (b.estimated) "~" else ""}${Format.duration(-b.minutes)}", note = flightLabel(b.flight),
                        onClick = onFlightClick?.let { { it(b.flight) } })
                }
            }
            FinePrint(
                "From ${delays.count} flight${if (delays.count == 1) "" else "s"}" +
                    (if (delays.estimatedCount > 0) ", ${delays.estimatedCount} of them estimated (~)" else "") +
                    ". Early arrivals count as no delay."
            )
        }
    }
}

/** The passenger's share of the flights' greenhouse gases. */
@Composable
internal fun EmissionsPanel(amount: Emissions.Amount, flights: Int) {
    PanelCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionHeader("Emissions")
            if (amount.flights == 0) {
                FinePrint("No flight with a distance yet.")
                return@Column
            }
            InfoRow("Carbon dioxide (CO₂)", Format.mass(amount.co2))
            // The gases' own masses (methane's is rough: two digits); the climate impact adds them all up as CO₂e.
            InfoRow("Methane (CH₄)", Format.mass(amount.ch4Mass, significant = 2))
            InfoRow("Nitrous oxide (N₂O)", Format.mass(amount.n2oMass, significant = 3))
            InfoRow("Climate impact", Format.mass(amount.withNonCo2) + " CO₂e",
                note = "CO₂e: the CO₂ that would warm the climate as much. Includes the warming effect of contrails " +
                    "and other emissions at altitude")
            FinePrint(
                "Your share as a passenger, by distance and class, estimated with the UK government's emission factors" +
                    (if (amount.flights < flights) "; " + (flights - amount.flights).let { n -> if (n == 1) "1 flight without a distance is left out" else "$n flights without a distance are left out" } else "") + "."
            )
        }
    }
}

/** Milestones, newest first. */
@Composable
internal fun MilestoneList(items: List<Milestones.Milestone>, max: Int, onFlightClick: (Flight) -> Unit) {
    if (items.isEmpty()) return
    var showAll by rememberSaveable { mutableStateOf(false) }
    val newest = items.asReversed()
    val visible = if (showAll) newest else newest.take(max)
    PanelCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionHeader("Milestones") {
                if (items.size > max) TextButton(onClick = { showAll = !showAll }) { Text(if (showAll) "Show less" else "See all (${items.size})") }
            }
            for (m in visible) InfoRow(m.text, Format.date(m.flight.flightDate), note = flightLabel(m.flight), onClick = { onFlightClick(m.flight) })
        }
    }
}

