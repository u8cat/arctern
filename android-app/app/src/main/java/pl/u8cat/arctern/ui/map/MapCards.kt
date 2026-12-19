package pl.u8cat.arctern.ui.map

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.util.CardSettings
import pl.u8cat.arctern.util.Format

/** Card for a tapped airport; tap it to list the flights that used the airport. */
@Composable
internal fun AirportCard(
    airport: MapAirport,
    expanded: Boolean,
    onToggle: () -> Unit,
    onFlightClick: (Flight) -> Unit,
    modifier: Modifier = Modifier,
) {
    val a = airport
    val canExpand = a.flightList.isNotEmpty()
    MapCard(modifier, onClick = onToggle, enabled = canExpand) {
        Column(Modifier.animateContentSize()) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f, fill = expanded)) {
                    Text(
                        listOfNotNull(a.code, a.airport?.name?.takeIf { it.isNotEmpty() }).joinToString(" · "),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    val place = listOfNotNull(
                        a.airport?.city?.takeIf { it.isNotEmpty() },
                        a.airport?.country?.takeIf { it.isNotEmpty() },
                    ).joinToString(", ")
                    Text(
                        listOf(place, flights(a.flights)).filter { it.isNotEmpty() }.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (canExpand) {
                    Icon(
                        if (expanded) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp,
                        contentDescription = if (expanded) "Hide flights" else "Show flights",
                        modifier = Modifier.padding(start = 12.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (expanded && canExpand) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 260.dp)) {
                    items(a.flightList, key = { it.id }) { f -> AirportFlightRow(f) { onFlightClick(f) } }
                }
            }
        }
    }
}

/**
 * Card for a tapped route: its two airports and how often it was flown, and is still to be; tap it to list the flights
 * between them, either way.
 */
@Composable
internal fun RouteCard(
    route: MapRoute,
    expanded: Boolean,
    onToggle: () -> Unit,
    onFlightClick: (Flight) -> Unit,
    modifier: Modifier = Modifier,
) {
    val canExpand = route.flightList.isNotEmpty()
    MapCard(modifier, onClick = onToggle, enabled = canExpand) {
        Column(Modifier.animateContentSize()) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f, fill = expanded)) {
                    Text("${route.from} – ${route.to}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        listOfNotNull(
                            route.use.flown.takeIf { it > 0 }?.let { flights(it) },
                            route.use.upcoming.takeIf { it > 0 }?.let { "$it upcoming" },
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (canExpand) {
                    Icon(
                        if (expanded) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp,
                        contentDescription = if (expanded) "Hide flights" else "Show flights",
                        modifier = Modifier.padding(start = 12.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (expanded && canExpand) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 260.dp)) {
                    items(route.flightList, key = { it.id }) { f -> AirportFlightRow(f) { onFlightClick(f) } }
                }
            }
        }
    }
}

@Composable
private fun MapCard(modifier: Modifier, onClick: () -> Unit = {}, enabled: Boolean = false, content: @Composable () -> Unit) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.widthIn(max = 420.dp),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        shadowElevation = 6.dp,
        content = content,
    )
}

private fun flights(n: Int) = "$n flight${if (n == 1) "" else "s"}"

@Composable
private fun AirportFlightRow(f: Flight, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                "${Format.code(f.departureIata, f.departureIcao)} → ${Format.code(f.arrivalIata, f.arrivalIcao)}",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                CardSettings.shown(f).let { shown -> listOf(Format.date(f.flightDate), shown.flightNumber, shown.airlineName.ifEmpty { shown.airlineIata }) }
                    .filter { it.isNotEmpty() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val trip = listOf(Format.duration(f.durationMinutes), Format.distance(f.distance)).filter { it != "—" }
        if (trip.isNotEmpty()) {
            Text(
                trip.joinToString(" · "),
                modifier = Modifier.padding(start = 12.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
