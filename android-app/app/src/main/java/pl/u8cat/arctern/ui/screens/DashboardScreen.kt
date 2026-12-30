package pl.u8cat.arctern.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.TaxiTimes
import pl.u8cat.arctern.ui.ArcternViewModel
import pl.u8cat.arctern.ui.ScreenTopBar
import pl.u8cat.arctern.util.Emissions
import pl.u8cat.arctern.util.TimeStats

/** The overview: totals, how far that is, delays, emissions and milestones. Flights taken only. */
@Composable
fun DashboardScreen(vm: ArcternViewModel = viewModel()) {
    val flights by vm.pastFlights.collectAsStateWithLifecycle() // flights that have left, not cancelled
    val loaded by vm.flightsLoaded.collectAsStateWithLifecycle()
    val ref by vm.refData.collectAsStateWithLifecycle()
    val issues by vm.flightIssues.collectAsStateWithLifecycle()
    val milestones by vm.milestones.collectAsStateWithLifecycle()
    var detail by remember { mutableStateOf<Flight?>(null) }
    var list by remember { mutableStateOf<Pair<String, List<Flight>>?>(null) } // the flights behind a count
    val listState = rememberLazyListState()
    // Kept while a flight or a list shows instead: the scroll, and what its panels have open.
    val scroll = rememberScrollState()
    val states = rememberSaveableStateHolder()

    BackHandler(enabled = detail != null || list != null) { if (detail != null) detail = null else list = null }
    detail?.let { f ->
        FlightDetailScreen(
            flight = f,
            taxi = ref?.taxiTimes,
            ref = ref,
            issues = issues[f.id].orEmpty(),
            milestones = milestones.filter { it.flight.id == f.id }.map { it.text },
            onBack = { detail = null },
        )
        return
    }
    list?.let { (title, flights) ->
        RankingDetailScreen(title, flights, listState, onBack = { list = null }, onFlightClick = { detail = it })
        return
    }

    val taxi = ref?.taxiTimes ?: TaxiTimes()
    val delays = remember(flights, taxi) { TimeStats.delays(flights, taxi) }
    val emissions = remember(flights) { Emissions.total(flights) }

    states.SaveableStateProvider("dashboard") {
        Scaffold(
            topBar = { ScreenTopBar(title = "Arctern") },
            contentWindowInsets = WindowInsets(0),
        ) { pad ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(pad)
                    .verticalScroll(scroll)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (!loaded) return@Column // a moment, while the flights are read: no zeros meanwhile
                TotalsTiles(flights, taxi)

                if (flights.isEmpty()) {
                    FinePrint("Flights you have taken show up here once they have left. Add one in My Flights, or import a file in Settings → Backup & Restore.")
                } else {
                    DelayPanel(delays, onFlightClick = { detail = it }, onFlightsClick = { title, flights -> list = title to flights })
                    EmissionsPanel(emissions, flights.size)
                }

                MilestoneList(milestones, max = 6, onFlightClick = { detail = it })
            }
        }
    }
}
