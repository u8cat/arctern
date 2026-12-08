package pl.u8cat.arctern.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FlightTakeoff
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.TaxiTimes
import pl.u8cat.arctern.ui.ArcternViewModel
import pl.u8cat.arctern.ui.PanelCard
import pl.u8cat.arctern.ui.ScreenTopBar
import pl.u8cat.arctern.ui.SectionHeader
import pl.u8cat.arctern.ui.CyclingStatTile
import pl.u8cat.arctern.ui.rememberBeat
import pl.u8cat.arctern.ui.StatTile
import pl.u8cat.arctern.ui.YearChip
import pl.u8cat.arctern.util.Emissions
import pl.u8cat.arctern.util.Format
import pl.u8cat.arctern.util.Milestones
import pl.u8cat.arctern.util.Stats
import pl.u8cat.arctern.util.TimeStats

private val MONTHS = listOf("J", "F", "M", "A", "M", "J", "J", "A", "S", "O", "N", "D")

/** The overview: totals, how far that is, delays, emissions, flights by month and milestones. Flights taken only. */
@Composable
fun DashboardScreen(vm: ArcternViewModel = viewModel()) {
    val flights by vm.pastFlights.collectAsStateWithLifecycle() // flights that have left, not cancelled
    val ref by vm.refData.collectAsStateWithLifecycle()
    val issues by vm.flightIssues.collectAsStateWithLifecycle()
    val milestones by vm.milestones.collectAsStateWithLifecycle()
    var selectedYear by remember { mutableIntStateOf(0) } // 0 = All
    var detail by remember { mutableStateOf<Flight?>(null) }

    BackHandler(enabled = detail != null) { detail = null }
    detail?.let { f ->
        FlightDetailScreen(
            flight = f,
            taxi = ref?.taxiTimes,
            issues = issues[f.id].orEmpty(),
            milestones = milestones.filter { it.flight.id == f.id }.map { it.text },
            onBack = { detail = null },
        )
        return
    }

    val taxi = ref?.taxiTimes ?: TaxiTimes()
    val stats = remember(flights) { Stats.overall(flights) }
    val air = remember(flights, taxi) { TimeStats.airTotal(flights, taxi) }
    val delays = remember(flights, taxi) { TimeStats.delays(flights, taxi) }
    val emissions = remember(flights) { Emissions.total(flights) }
    val years = remember(flights) { Stats.years(flights) }
    val yearToUse = if (selectedYear == 0) years.firstOrNull() ?: 0 else selectedYear
    val monthly = remember(flights, selectedYear, yearToUse) {
        if (selectedYear == 0) Stats.monthlyCountsAll(flights) else Stats.monthlyCounts(flights, yearToUse)
    }

    Scaffold(
        topBar = { ScreenTopBar(title = "Arctern") },
        contentWindowInsets = WindowInsets(0),
    ) { pad ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // The cycling tiles turn together, on one beat.
            val beat by rememberBeat()
            Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatTile("${stats.totalFlights}", "Flights", Icons.Default.FlightTakeoff, MaterialTheme.colorScheme.primary, Modifier.weight(1f))
                // As myFlightradar24 shows it: the distance, then round the Earth, to the Moon and to the Sun, in turn.
                val km = stats.totalDistanceKm
                CyclingStatTile(
                    listOf(
                        Format.distance(km) to "Distance",
                        Format.times(km / Milestones.EARTH_KM) to "round the Earth",
                        Format.times(km / Milestones.MOON_KM) to "to the Moon",
                        Format.times(km / SUN_KM) to "to the Sun",
                    ),
                    { beat },
                    Icons.Default.Timeline, MaterialTheme.colorScheme.tertiary, Modifier.weight(1f),
                )
            }
            Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                // In days, then hours and minutes, months and years, in turn. Totals carry no "~"; the note below says
                // what was estimated.
                CyclingStatTile(
                    Format.airTimes(air.minutes).map { it to "in the air" },
                    { beat },
                    Icons.Default.Schedule, MaterialTheme.colorScheme.secondary, Modifier.weight(1f),
                )
                StatTile("${stats.uniqueAirlines}", "Airlines", Icons.Default.Public, MaterialTheme.colorScheme.primary, Modifier.weight(1f))
            }
            Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatTile("${stats.uniqueCountries}", "Countries", Icons.Default.Public, MaterialTheme.colorScheme.primary, Modifier.weight(1f))
                StatTile("${stats.uniqueAirports}", "Airports", Icons.Default.Place, MaterialTheme.colorScheme.primary, Modifier.weight(1f))
            }
            if (air.estimatedFlights > 0 || air.withoutTime > 0) {
                FinePrint(
                    listOfNotNull(
                        if (air.estimatedFlights > 0) "Time in the air is estimated for ${air.estimatedFlights} flights." else null,
                        if (air.withoutTime > 0) "${air.withoutTime} flights without times are left out." else null,
                    ).joinToString(" ")
                )
            }

            if (flights.isEmpty()) {
                FinePrint("Flights you have taken show up here once they have left. Add one in My Flights, or import a file in Settings.")
            } else {
                DelayPanel(delays, onFlightClick = { detail = it })
                EmissionsPanel(emissions, flights.size)
            }

            PanelCard {
                SectionHeader("Flights by month") {
                    if (years.isNotEmpty()) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(listOf(0) + years) { y ->
                                YearChip(if (y == 0) "All" else "$y", selected = selectedYear == y, onClick = { selectedYear = y })
                            }
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                ColumnChart(monthly, MONTHS)
            }

            MilestoneList(milestones, max = 6, onFlightClick = { detail = it })
        }
    }
}
