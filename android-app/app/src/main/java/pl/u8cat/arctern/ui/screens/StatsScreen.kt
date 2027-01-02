package pl.u8cat.arctern.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AirlineSeatReclineExtra
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.FlightTakeoff
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.ui.ArcternViewModel
import pl.u8cat.arctern.ui.PanelCard
import pl.u8cat.arctern.ui.ScreenTopBar
import pl.u8cat.arctern.ui.SectionHeader
import pl.u8cat.arctern.ui.StatTile
import pl.u8cat.arctern.ui.TagChip
import pl.u8cat.arctern.util.CardSettings
import pl.u8cat.arctern.util.Format
import pl.u8cat.arctern.util.Stats
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import pl.u8cat.arctern.ui.YearChip
import pl.u8cat.arctern.util.ExchangeRates
import pl.u8cat.arctern.util.Money
import pl.u8cat.arctern.util.LogbookInputs
import pl.u8cat.arctern.util.StatsView
import pl.u8cat.arctern.util.Online
import pl.u8cat.arctern.util.Records
import pl.u8cat.arctern.util.TimeStats
import pl.u8cat.arctern.util.Units
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import pl.u8cat.arctern.util.ClockStyle

@Composable
private fun RankingRow(rank: Int, name: String, value: String, highlight: Boolean = false, onClick: (() -> Unit)? = null, flag: Boolean = false) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = onClick != null) { onClick?.invoke() }
            .padding(horizontal = 2.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "$rank",
            modifier = Modifier.width(26.dp),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = if (highlight) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (flag) CountryFlag(name, "", Modifier.padding(end = 8.dp), height = 13.dp)
        Text(
            name,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (highlight) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
        Text(
            value,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun RankingPanel(
    title: String,
    items: List<Stats.Ranked>,
    byDistance: Boolean = false,
    max: Int = 6,
    onItemClick: ((Stats.Ranked) -> Unit)? = null,
    flags: Boolean = false, // the items are countries: each with its flag
) {
    if (items.isEmpty()) return
    var showAll by rememberSaveable { mutableStateOf(false) }
    val visible = if (showAll) items else items.take(max)
    PanelCard {
        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            SectionHeader(title) {
                if (items.size > max) {
                    TextButton(onClick = { showAll = !showAll }) {
                        Text(if (showAll) "Show less" else "See all (${items.size})")
                    }
                }
            }
            Spacer(Modifier.height(2.dp))
            visible.forEachIndexed { i, it ->
                RankingRow(i + 1, it.label, if (byDistance) Format.distance(it.distanceKm) else "${it.count}", highlight = i == 0,
                    onClick = onItemClick?.let { click -> { click(it) } }, flag = flags)
            }
        }
    }
}

@Composable
private fun HighlightTile(
    icon: ImageVector,
    name: String,
    subtitle: String,
    tint: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(tint.copy(alpha = 0.12f))
            .clickable(enabled = onClick != null) { onClick?.invoke() }
            .padding(14.dp),
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.width(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 2)
            }
            Spacer(Modifier.height(4.dp))
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * A flight in a statistics list: route, date, airline, flight number and registration; with [times], its departure
 * and arrival times (in the chosen time mode) in place of the airline and registration (for the early and night flights).
 */
@Composable
private fun CompactFlightRow(flight: Flight, onClick: () -> Unit, times: Boolean = false) {
    PanelCard(onClick = onClick, contentPadding = PaddingValues(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        Format.code(flight.departureIata, flight.departureIcao),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(" → ", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        Format.code(flight.arrivalIata, flight.arrivalIcao),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
                Text(
                    buildString {
                        val shown = CardSettings.shown(flight) // a codeshare flight: the airline Settings → Flight card picks
                        append(Format.date(flight.flightDate))
                        if (!times && (shown.airlineName.isNotEmpty() || shown.airlineIata.isNotEmpty())) {
                            append(" · ").append(shown.airlineName.ifEmpty { shown.airlineIata })
                        }
                        if (shown.flightNumber.isNotEmpty()) append(" · ").append(shown.flightNumber)
                        if (times) append(" · ").append(Format.departureArrival(flight))
                        else if (flight.registration.isNotEmpty()) append(" · ").append(flight.registration)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(Format.distance(flight.distance), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                Text(Format.duration(flight.durationMinutes), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun RankingDetailScreen(
    title: String,
    flights: List<Flight>,
    listState: androidx.compose.foundation.lazy.LazyListState,
    onBack: () -> Unit,
    onFlightClick: (Flight) -> Unit,
    times: Boolean = false, // rows show departure and arrival times (see CompactFlightRow)
) {
    Scaffold(
        topBar = {
            ScreenTopBar(
                title = title,
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.size(32.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
            )
        },
        contentWindowInsets = WindowInsets(0),
    ) { pad ->
        if (flights.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
                Text("No flights", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            Column(Modifier.fillMaxSize().padding(pad)) {
                Text(
                    "${flights.size} flight${if (flights.size == 1) "" else "s"}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(flights, key = { it.id }) { f -> CompactFlightRow(f, onClick = { onFlightClick(f) }, times = times) }
                }
            }
        }
    }
}

/** What the flights cost: totals per currency and, with a currency chosen, converted totals and averages. */
@Composable
private fun SpendingPanel(spend: Money.Spend) {
    PanelCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionHeader("Spending")
            // Every amount names its currency, by a sign no other currency has ("NZ$412.00", "€344.00"), else its code
            // ("CHF 120.00"), with its usual decimals; per trip and per km in the total's.
            for ((code, sum) in spend.byCurrency) InfoRow(if (code == "?") "No currency given" else code, Format.money(sum, if (code == "?") "" else code, sign = true))
            for ((label, points) in spend.byPoints) {
                InfoRow(label, java.text.NumberFormat.getNumberInstance(Format.numberLocale).apply { maximumFractionDigits = 0 }.format(points))
            }
            if (spend.total != null) {
                val unit = Units.distance
                InfoRow("Total in ${spend.target}", Format.money(spend.total, spend.target, sign = true))
                spend.perTrip?.let { InfoRow("Per trip", Format.money(it, spend.target, sign = true)) }
                spend.perKm?.let { InfoRow("Per ${unit.short}", Format.money(it / unit.perKm, spend.target, sign = true)) }
            }
            FinePrint(buildString {
                append("${spend.trips} trip${if (spend.trips == 1) "" else "s"} with a price.")
                append(" Each payment counts with its fee or cashback.")
                // if (spend.converted) {
                //     append(" Other currencies are converted at the exchange rate of the day each payment was made (for one without a date, the trip's earliest payment date, else its flight date); points at the value set for them.")
                // }
                if (spend.unvalued.isNotEmpty()) append(" ${spend.unvalued.joinToString()} ${if (spend.unvalued.size == 1) "has" else "have"} no value: set one in Settings → Payments.")
                if (spend.noCurrency) append(" A trip with a payment without a currency is left out of the totals in ${spend.target}: give the payment one.")
                if (spend.unconverted.isNotEmpty()) {
                    if (spend.target !in ExchangeRates.CURRENCIES) {
                        append(" There are no exchange rates for ${spend.target}: choose another currency in Settings → Format & Units to see totals.")
                    } else {
                        append(" No exchange rate for ${spend.unconverted.joinToString()}.")
                        if (!Online.isOn(Online.Service.EXCHANGE_RATES) && spend.unconverted.any { it in ExchangeRates.CURRENCIES }) {
                            append(" Turn on Exchange rates in Settings → Online services.")
                        }
                    }
                }
                if (spend.target.isEmpty()) append(" Choose a currency in Settings → Format & Units to see totals in it.")
            })
        }
    }
}

/** Average delay per airline, route or airport, worst first. */
@Composable
private fun DelayGroupPanel(title: String, groups: List<TimeStats.DelayGroup>, onClick: (TimeStats.DelayGroup) -> Unit) {
    if (groups.size < 2) return
    var showAll by rememberSaveable { mutableStateOf(false) }
    val visible = if (showAll) groups else groups.take(5)
    PanelCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionHeader(title) {
                if (groups.size > 5) TextButton(onClick = { showAll = !showAll }) { Text(if (showAll) "Show less" else "See all (${groups.size})") }
            }
            for (g in visible) {
                InfoRow(
                    g.label,
                    Format.duration(g.delays.averageLateMinutes.roundToInt()).let { if (it == "—") "0${Format.UNIT_SPACE}m" else it } + " avg",
                    note = "${g.delays.count} flight${if (g.delays.count == 1) "" else "s"} · ${Format.percent(g.delays.onTimeShare)} on time · " +
                        Format.longDuration(g.delays.totalLateMinutes.toLong()).let { if (it == "—") "0${Format.UNIT_SPACE}m" else it } + " in all",
                    onClick = { onClick(g) },
                )
            }
        }
    }
}

@Composable
private fun RecordsPanel(r: Records.All, onFlightClick: (Flight) -> Unit) {
    PanelCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionHeader("Records")
            fun click(f: Flight): () -> Unit = { onFlightClick(f) }
            r.longestDistance?.let { InfoRow("Longest flight", Format.distance(it.value), flightLabel(it.flight), click(it.flight)) }
            r.shortestDistance?.let { InfoRow("Shortest flight", Format.distance(it.value), flightLabel(it.flight), click(it.flight)) }
            r.longestTime?.let { InfoRow("Longest in time", (if (it.estimated) "~" else "") + Format.duration(it.value.toInt()), flightLabel(it.flight), click(it.flight)) }
            r.shortestTime?.let { InfoRow("Shortest in time", (if (it.estimated) "~" else "") + Format.duration(it.value.toInt()), flightLabel(it.flight), click(it.flight)) }
            r.fastest?.let { InfoRow("Fastest", (if (it.estimated) "~" else "") + Format.speed(it.value), flightLabel(it.flight), click(it.flight)) }
            r.slowest?.let { InfoRow("Slowest", (if (it.estimated) "~" else "") + Format.speed(it.value), flightLabel(it.flight), click(it.flight)) }
            r.northernmost?.let { a ->
                InfoRow("Northernmost airport", "${Format.code(a.airport.iata, a.airport.icao)} · ${latitude(a.airport.lat)}", a.airport.city.ifEmpty { a.airport.name }, click(a.flight))
            }
            r.southernmost?.let { a ->
                InfoRow("Southernmost airport", "${Format.code(a.airport.iata, a.airport.icao)} · ${latitude(a.airport.lat)}", a.airport.city.ifEmpty { a.airport.name }, click(a.flight))
            }
            r.mostTimeZones?.let {
                val h = it.value
                InfoRow("Most time zones crossed", if (h % 1.0 == 0.0) "${h.toInt()}${Format.UNIT_SPACE}h" else "%.1f${Format.UNIT_SPACE}h".format(Format.numberLocale, h),
                    flightLabel(it.flight), click(it.flight))
            }
        }
    }
}

private fun latitude(lat: Double): String = "%.1f° %s".format(Format.numberLocale, kotlin.math.abs(lat), if (lat >= 0) "N" else "S")

private val WEEKDAYS = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
/**
 * The month (0 = January) of [flights] with the most of them, and how many, for one year's flights: 2 flights or more,
 * ties to the latest, as the passport's busiest month. Null when no month has more than one.
 */
internal fun busiestMonth(flights: List<Flight>): Pair<Int, Int>? =
    Stats.monthlyCountsAll(flights).withIndex().filter { it.value > 1 }
        .maxWithOrNull(compareBy({ it.value }, { it.index }))?.let { it.index to it.value }

/** The route Most Flown shows: the top one, only when it was flown more than once (else none is most flown). */
internal fun mostFlownRoute(routes: List<Stats.Ranked>): Stats.Ranked? = routes.firstOrNull()?.takeIf { it.count > 1 }

private val MONTHS = listOf("J", "F", "M", "A", "M", "J", "J", "A", "S", "O", "N", "D")
private val MONTH_NAMES = listOf("January", "February", "March", "April", "May", "June", "July", "August", "September",
    "October", "November", "December")
private val WEEKDAY_NAMES = listOf("Mondays", "Tuesdays", "Wednesdays", "Thursdays", "Fridays", "Saturdays", "Sundays")

@Composable
fun StatsScreen(vm: ArcternViewModel = viewModel()) {
    // The flights that have left, not cancelled; null until read, so whether they are read comes with them.
    val stored by vm.storedPastFlights.collectAsStateWithLifecycle()
    val taken = stored.orEmpty()
    val loaded = stored != null
    val all by vm.flights.collectAsStateWithLifecycle() // any flight a page opened from here may show
    val ref by vm.refData.collectAsStateWithLifecycle()
    val issues by vm.flightIssues.collectAsStateWithLifecycle()
    val milestones by vm.milestones.collectAsStateWithLifecycle()
    var year by rememberSaveable { mutableIntStateOf(0) } // 0 = all years
    var byDistance by rememberSaveable { mutableStateOf(false) }
    val years = remember(taken) { Stats.years(taken) }
    // A year whose flights are all gone (deleted, moved, cancelled) is no filter any more: its chip may be gone too. Not
    // before the flights are read, or a year kept while Android closed the app would be lost.
    if (loaded && year != 0 && year !in years) year = 0
    val flights = remember(taken, year) { if (year == 0) taken else Stats.flightsForYear(taken, year) }
    val ratesOn = Online.isOn(Online.Service.EXCHANGE_RATES)
    LaunchedEffect(Units.currency, ratesOn) { vm.refreshExchangeRatesIfNeeded() }

    // The statistics from the cache (LogbookCache): at once when nothing changed, else brought up to date off the main
    // thread; worked out afresh here only if that fails. Null while it isn't ready for what is now: nothing older shows.
    val inputs by vm.logbookInputs.collectAsStateWithLifecycle()
    var shown by remember { mutableStateOf<Pair<Map<Int, StatsView>, LogbookInputs>?>(null) }
    LaunchedEffect(inputs, year) {
        val given = inputs ?: return@LaunchedEffect
        val views = try {
            vm.logbookCache.result(given).views.takeIf { year in it }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } ?: withContext(Dispatchers.Default) { mapOf(year to StatsView.of(given.flights, year, given.ref, given.currency, given.rates, given.payments)) }
        shown = views to given
    }
    val view = remember(inputs, shown, year) {
        val given = inputs
        (shown?.takeIf { given != null && it.second.sameAs(given) }?.first ?: vm.logbookCache.latest?.takeIf { given != null && it.inputs.sameAs(given) }?.views)
            ?.get(year)
    }
    val aircraft = view?.aircraft.orEmpty()
    val airlines = view?.airlines.orEmpty()
    val routes = view?.routes.orEmpty()
    val airports = view?.airports.orEmpty()
    val registrations = view?.registrations.orEmpty()
    val countries = view?.countries.orEmpty()
    val early = view?.early.orEmpty()
    val night = view?.night.orEmpty()
    val wideBody = view?.wideBody.orEmpty()
    val busiestYear = view?.busiestYear
    val topMonth = view?.topMonth
    val delays = view?.delays ?: TimeStats.Delays(emptyList())
    val records = view?.records ?: Records.of(emptyList(), null)
    val seatPositions = view?.seatPositions.orEmpty()
    val classes = view?.classes.orEmpty()
    val reasons = view?.reasons.orEmpty()
    val scopes = view?.scopes.orEmpty()
    val continents = view?.continents.orEmpty()
    val spend = view?.spend

    var detail by remember { mutableStateOf<Pair<String, List<Flight>>?>(null) }
    // The pages opened from here, kept in saved state (a flight by id, found again once the flights are read), so a tab
    // switch or Android ending the app comes back to them, with an aircraft editor's unsaved changes.
    var flightDetailId by rememberSaveable { mutableStateOf<String?>(null) }
    val flightDetail = flightDetailId?.let { id -> all.firstOrNull { it.id == id } }
    var aircraftPage by rememberSaveable { mutableStateOf<String?>(null) } // a registration's aircraft page
    // The aircraft page's state while a flight opened from it shows, so Back finds the page as it was left.
    val aircraftStates = rememberSaveableStateHolder()
    // The statistics' state (lists opened with "See all") while a list, a flight or an aircraft page opened from them
    // shows, so Back finds them as they were left.
    val statsStates = rememberSaveableStateHolder()
    // Each list opened from the statistics starts at its top, and keeps its place while a flight opened from it shows.
    val rankingListState = rememberSaveable(detail?.first, saver = LazyListState.Saver) { LazyListState() }
    val scrollState = rememberScrollState()
    // The year picker slides away while scrolling down and comes back on a little scroll up, as the tab bar does.
    var pickerShown by remember { mutableStateOf(true) }
    val pickerThreshold = with(LocalDensity.current) { 24.dp.toPx() }
    val pickerScroll = remember(pickerThreshold) {
        object : NestedScrollConnection {
            private var accumulated = 0f

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                val delta = if (pickerShown) consumed.y else consumed.y + available.y
                if (delta == 0f) return Offset.Zero
                if (accumulated != 0f && (delta > 0f) != (accumulated > 0f)) accumulated = 0f
                accumulated += delta
                if (accumulated <= -pickerThreshold && pickerShown) {
                    pickerShown = false
                    accumulated = 0f
                } else if (accumulated >= pickerThreshold && !pickerShown) {
                    pickerShown = true
                    accumulated = 0f
                }
                return Offset.Zero
            }
        }
    }

    // A registration's aircraft page opened afresh starts at its top; one come back to keeps its state.
    fun openAircraft(registration: String) {
        aircraftStates.removeState(registration)
        aircraftPage = registration
    }

    fun closeAircraft() {
        aircraftPage?.let { aircraftStates.removeState(it) }
        aircraftPage = null
    }

    // System back gesture behaves like the in-app back arrow.
    BackHandler(enabled = flightDetail != null || aircraftPage != null || detail != null) {
        when {
            flightDetail != null -> flightDetailId = null
            aircraftPage != null -> closeAircraft()
            else -> detail = null
        }
    }

    // To look at only, as from the other tabs: flights are edited and deleted in My Flights.
    flightDetail?.let { f ->
        FlightDetailScreen(
            flight = f,
            taxi = ref?.taxiTimes,
            ref = ref,
            issues = issues[f.id].orEmpty(),
            milestones = milestones.filter { it.flight.id == f.id }.map { it.text },
            onBack = { flightDetailId = null },
        )
        return
    }

    aircraftPage?.let { registration ->
        aircraftStates.SaveableStateProvider(registration) {
            AircraftScreen(registration, onBack = ::closeAircraft, onFlight = { flightDetailId = it.id })
        }
        return
    }

    detail?.let { (title, list) ->
        // As the flights are now: one changed or gone meanwhile shows so on the way back.
        val current = remember(taken) { taken.associateBy { it.id } }
        // The early and night flights: what matters is when they left and landed.
        RankingDetailScreen(title, list.mapNotNull { current[it.id] }, rankingListState, onBack = { detail = null }, onFlightClick = { flightDetailId = it.id },
            times = list === early || list === night)
        return
    }

    fun ranked(items: List<Stats.Ranked>) = if (byDistance) items.sortedByDescending { it.distanceKm } else items

    statsStates.SaveableStateProvider("stats") {
        Scaffold(
            topBar = {
                // The year picker sits under the title, out of the scrolling statistics: hidden while scrolling down,
                // back on a little scroll up.
                Column(Modifier.background(MaterialTheme.colorScheme.background)) {
                    ScreenTopBar(title = "Stats")
                    AnimatedVisibility(
                        visible = years.size > 1 && pickerShown,
                        enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
                        exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
                    ) {
                        LazyRow(
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            items(listOf(0) + years) { y -> YearChip(if (y == 0) "All years" else "$y", selected = year == y, onClick = { year = y }) }
                        }
                    }
                }
            },
            contentWindowInsets = WindowInsets(0),
        ) { pad ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(pad)
                    .nestedScroll(pickerScroll)
                    .verticalScroll(scrollState)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (!loaded || view == null) return@Column // a moment, while the flights are read: no "Flights show up here…" meanwhile
                if (taken.isEmpty()) {
                    Text("Flights show up here once they have left.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    return@Column
                }
                // Most-flown highlights (tap to drill in): only those there are (flights without an aircraft or an
                // airline have none to show), the panel none without any.
                val topAircraft = aircraft.firstOrNull()
                val topAirline = airlines.firstOrNull()
                val topRoute = mostFlownRoute(routes)
                if (topAircraft != null || topAirline != null || topRoute != null) PanelCard {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SectionHeader("Most Flown")
                        Spacer(Modifier.height(2.dp))
                        topAircraft?.let { a ->
                            HighlightTile(
                                Icons.Default.FlightTakeoff, a.label,
                                "Aircraft · " + count(a.count, "flight"),
                                MaterialTheme.colorScheme.primary,
                                Modifier.fillMaxWidth(),
                                onClick = { detail = "Aircraft · ${a.label}" to Stats.flightsForAircraft(flights, a.label) },
                            )
                        }
                        topAirline?.let { a ->
                            HighlightTile(
                                Icons.Default.AirlineSeatReclineExtra, a.label,
                                "Airline · " + count(a.count, "flight"),
                                MaterialTheme.colorScheme.tertiary,
                                Modifier.fillMaxWidth(),
                                onClick = { detail = "Airline · ${a.label}" to Stats.flightsForAirline(flights, a.label) },
                            )
                        }
                        topRoute?.let { r ->
                            HighlightTile(
                                Icons.Default.Route, r.label,
                                "Route · " + count(r.count, "flight"),
                                MaterialTheme.colorScheme.secondary,
                                Modifier.fillMaxWidth(),
                                onClick = { detail = "Route · ${r.label}" to Stats.flightsForRoute(flights, r.label) },
                            )
                        }
                    }
                }

                // The totals, as on the dashboard, for the year picked.
                TotalsTiles(view.overall, view.airTotal)

                DelayPanel(delays, onFlightClick = { flightDetailId = it.id }, detailed = true, onFlightsClick = { title, list -> detail = title to list })
                if (delays.mostDelayed.isNotEmpty()) {
                    PanelCard {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            SectionHeader("Most delayed")
                            for (d in delays.mostDelayed.take(5)) {
                                InfoRow(flightLabel(d.flight), (if (d.estimated) "~" else "") + Format.duration(d.minutes), onClick = { flightDetailId = d.flight.id })
                            }
                        }
                    }
                }
                val groupClick = { title: String -> { g: TimeStats.DelayGroup -> detail = "$title · ${g.label}" to g.delays.delays.map { it.flight } } }
                DelayGroupPanel("Delays by airline", view.delaysByAirline, groupClick("Delays"))
                DelayGroupPanel("Delays by route", view.delaysByRoute, groupClick("Delays"))
                DelayGroupPanel("Delays by departure airport", view.delaysByDeparture, groupClick("Delays"))

                RecordsPanel(records, onFlightClick = { flightDetailId = it.id })

                BreakdownPanel("Seat", seatPositions, onItemClick = { r -> detail = "Seat · ${r.label}" to Stats.flightsForSeatType(flights, r.label) })
                BreakdownPanel("Class", classes, onItemClick = { r -> detail = "${r.label} class" to Stats.flightsForCabinClass(flights, r.label) })
                BreakdownPanel("Reason", reasons, onItemClick = { r -> detail = "Reason · ${r.label}" to Stats.flightsForReason(flights, r.label) })
                BreakdownPanel("Domestic or international", scopes, onItemClick = { r -> detail = r.label to Stats.flightsForScope(flights, r.label, ref) })
                BreakdownPanel("Continents", continents, note = "Flights from or to each continent; a flight between two counts for both.",
                    onItemClick = { r -> detail = "Continent · ${r.label}" to Stats.flightsForContinent(flights, r.label, ref) })

                if (year == 0 && years.size > 1) {
                    PanelCard {
                        SectionHeader("Flights by year")
                        Spacer(Modifier.height(14.dp))
                        val counts = view.yearCounts
                        // Many years scroll sideways rather than squeeze their bars, opening at the latest: a note says
                        // the earlier ones are there (every year from the first to the last, those without flights too).
                        ColumnChart(
                            counts.map { it.second }, counts.map { "'" + (it.first % 100).toString().padStart(2, '0') }, minColumnWidth = 32.dp,
                            scrollNote = counts.firstOrNull()?.let { "Every year from ${it.first} to ${counts.last().first}: swipe sideways for the earlier ones." },
                        ) { i ->
                            val y = counts[i].first
                            detail = "Flights in $y" to Stats.flightsForYear(flights, y)
                        }
                    }
                }
                PanelCard {
                    SectionHeader("Flights by month")
                    Spacer(Modifier.height(14.dp))
                    ColumnChart(view.monthlyCounts, MONTHS) { m ->
                        detail = "Flights in ${MONTH_NAMES[m]}${if (year == 0) "" else " $year"}" to Stats.flightsForMonth(flights, m)
                    }
                }
                PanelCard {
                    SectionHeader("Flights by weekday")
                    Spacer(Modifier.height(14.dp))
                    ColumnChart(view.weekdayCounts, WEEKDAYS) { d ->
                        detail = "Flights on ${WEEKDAY_NAMES[d]}${if (year == 0) "" else " in $year"}" to Stats.flightsForWeekday(flights, d)
                    }
                }

                spend?.let { SpendingPanel(it) }

                // Highlights (early/night, wide-body, busiest year or, for one year, month) — tap to see the flights
                PanelCard {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SectionHeader("Highlights")
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            StatTile("${early.size}", if (Units.clock == ClockStyle.H24) "Early (05–08)" else "Early (5–8am)", Icons.Default.Schedule, MaterialTheme.colorScheme.primary, Modifier.weight(1f),
                                onClick = { detail = (if (Units.clock == ClockStyle.H24) "Early flights (leaving 05–08)" else "Early flights (leaving 5–8am)") to early })
                            StatTile("${night.size}", if (Units.clock == ClockStyle.H24) "Night (22–05)" else "Night (10pm–5am)", Icons.Default.Schedule, MaterialTheme.colorScheme.tertiary, Modifier.weight(1f),
                                onClick = { detail = (if (Units.clock == ClockStyle.H24) "Night flights (leaving 22–05)" else "Night flights (leaving 10pm–5am)") to night })
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            StatTile("${wideBody.size}", "Wide-body", Icons.Default.FlightTakeoff, MaterialTheme.colorScheme.secondary, Modifier.weight(1f),
                                onClick = { detail = "Wide-body flights" to wideBody })
                            // One year's flights (a year picked, or all in one) have that year as the busiest: their
                            // busiest month instead.
                            val oneYear = if (year != 0) year else years.singleOrNull()
                            if (oneYear != null) {
                                topMonth?.let { (m, n) ->
                                    StatTile(MONTH_NAMES[m].take(3), "Busiest: ${count(n, "flight")}", Icons.Default.EmojiEvents, MaterialTheme.colorScheme.primary, Modifier.weight(1f),
                                        onClick = { detail = "Flights in ${MONTH_NAMES[m]} $oneYear" to Stats.flightsForMonth(flights, m) })
                                } ?: StatTile("—", "Busiest month", Icons.Default.EmojiEvents, MaterialTheme.colorScheme.primary, Modifier.weight(1f))
                            } else {
                                busiestYear?.let { (y, n) ->
                                    // Short: "Busiest year (23 flights)" would shrink to half size on a narrow phone.
                                    StatTile("$y", "Busiest: ${count(n, "flight")}", Icons.Default.EmojiEvents, MaterialTheme.colorScheme.primary, Modifier.weight(1f),
                                        onClick = { detail = "Flights in $y" to Stats.flightsForYear(flights, y) })
                                } ?: StatTile("—", "Busiest year", Icons.Default.EmojiEvents, MaterialTheme.colorScheme.primary, Modifier.weight(1f))
                            }
                        }
                    }
                }

                // Rankings, by number of flights or by distance
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Rank by", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    YearChip("Flights", selected = !byDistance, onClick = { byDistance = false })
                    YearChip("Distance", selected = byDistance, onClick = { byDistance = true })
                }
                RankingPanel("Aircraft", ranked(aircraft), byDistance, onItemClick = { r -> detail = "Aircraft · ${r.label}" to Stats.flightsForAircraft(flights, r.label) })
                RankingPanel("Routes", ranked(routes), byDistance, onItemClick = { r -> detail = "Route · ${r.label}" to Stats.flightsForRoute(flights, r.label) })
                RankingPanel("Airlines", ranked(airlines), byDistance, onItemClick = { r -> detail = "Airline · ${r.label}" to Stats.flightsForAirline(flights, r.label) })
                RankingPanel("Airports", ranked(airports), byDistance, onItemClick = { r -> detail = "Airport · ${r.label}" to Stats.flightsForAirport(flights, r.label) })
                RankingPanel("Registrations (Tails)", ranked(registrations), byDistance, onItemClick = { r -> openAircraft(r.label) })
                RankingPanel("Countries", ranked(countries), byDistance, onItemClick = { r -> detail = "Country · ${r.label}" to Stats.flightsForCountry(flights, r.label) }, flags = true)
            }
        }
    }
}
