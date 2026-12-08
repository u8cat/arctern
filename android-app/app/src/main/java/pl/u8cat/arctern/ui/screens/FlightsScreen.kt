package pl.u8cat.arctern.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FlightTakeoff
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import pl.u8cat.arctern.util.FlightMerge
import pl.u8cat.arctern.util.OpenStreetMap
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import pl.u8cat.arctern.util.Tracks
import pl.u8cat.arctern.data.FlightTimes
import pl.u8cat.arctern.data.FlightTrack
import android.provider.OpenableColumns
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import pl.u8cat.arctern.R
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.ui.ArcternViewModel
import pl.u8cat.arctern.ui.PanelCard
import pl.u8cat.arctern.ui.ScreenTopBar
import pl.u8cat.arctern.ui.SectionHeader
import pl.u8cat.arctern.ui.YearChip
import pl.u8cat.arctern.util.AirlineIcons
import pl.u8cat.arctern.util.Connections
import pl.u8cat.arctern.util.Groups
import pl.u8cat.arctern.util.Format

private val sortOptions = listOf(
    "date" to "Date",
    "aircraft" to "Aircraft",
    "airline" to "Airline",
    "distance" to "Distance",
    "duration" to "Duration",
)

/** The year selector's "Upcoming" choice (0 = all years). */
private const val UPCOMING = -1

/** The trips (cards) in the chosen order; by date, the latest first, or the soonest first for flights to come. */
private fun sortTrips(trips: List<List<Flight>>, sortKey: String, soonestFirst: Boolean): List<List<Flight>> = when (sortKey) {
    "aircraft" -> trips.sortedBy { it.first().aircraftName.ifEmpty { it.first().aircraftType }.lowercase() }
    "airline" -> trips.sortedBy { it.first().airlineName.ifEmpty { it.first().airlineIata }.lowercase() }
    "distance" -> trips.sortedByDescending { t -> t.sumOf { it.distance } }
    "duration" -> trips.sortedByDescending { tripMinutes(it) ?: 0 }
    else -> if (soonestFirst) trips.sortedBy { FlightTimes.departureOrDate(it.first()) }
    else trips.sortedByDescending { FlightTimes.departureOrDate(it.first()) }
}

private fun matchesQuery(f: Flight, query: String): Boolean {
    val q = query.trim()
    if (q.isEmpty()) return true
    fun m(vararg fields: String) = fields.any { it.contains(q, ignoreCase = true) }
    return m(
        f.registration,
        f.airlineName, f.airlineIata, f.airlineIcao,
        f.departureIata, f.departureIcao, f.departureName, f.departureCity, f.departureCountry,
        f.arrivalIata, f.arrivalIcao, f.arrivalName, f.arrivalCity, f.arrivalCountry,
        f.aircraftName, f.aircraftType,
        f.flightNumber,
        f.seatNumber,
    )
}

@Composable
private fun DetailRow(label: String, value: String) {
    if (value.isBlank()) return
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text(
            label,
            modifier = Modifier.width(120.dp),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}

@Composable
internal fun FlightDetailScreen(
    flight: Flight,
    onBack: () -> Unit,
    onEdit: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    issues: List<Connections.Issue> = emptyList(),
    track: FlightTrack? = null,
    onAttachTrack: (() -> Unit)? = null,
    onRemoveTrack: (() -> Unit)? = null,
    milestones: List<String> = emptyList(),
) {
    var iconSheet by remember { mutableStateOf(false) }
    if (iconSheet) AirlineIconSheet(flight, onDismiss = { iconSheet = false })
    Scaffold(
        topBar = {
            ScreenTopBar(
                title = "Flight Details",
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.size(32.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                actions = {
                    if (onEdit != null) {
                        IconButton(onClick = onEdit, modifier = Modifier.size(32.dp)) { Icon(Icons.Default.Edit, contentDescription = "Edit") }
                    }
                    if (onDelete != null) {
                        IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) { Icon(Icons.Default.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error) }
                    }
                },
            )
        },
        contentWindowInsets = WindowInsets(0),
    ) { pad ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            // Route header
            PanelCard {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            Format.code(flight.departureIata, flight.departureIcao),
                            style = MaterialTheme.typography.displaySmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text("  →  ", style = MaterialTheme.typography.titleLarge)
                        Text(
                            Format.code(flight.arrivalIata, flight.arrivalIcao),
                            style = MaterialTheme.typography.displaySmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        buildString {
                            append(Format.date(flight.flightDate))
                            if (flight.airlineName.isNotEmpty() || flight.airlineIata.isNotEmpty()) {
                                append(" · ").append(flight.airlineName.ifEmpty { flight.airlineIata })
                            }
                            if (flight.flightNumber.isNotEmpty()) append(" · ").append(flight.flightNumber)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            if (issues.isNotEmpty()) {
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
                                "You confirmed this flight's data is accurate, so My Flights doesn't show its \u26A0\uFE0F.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }

            // Departure / Arrival
            PanelCard {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionHeader("Route")
                    Spacer(Modifier.height(2.dp))
                    Text("DEPARTURE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        buildString {
                            append(flight.departureName.ifEmpty { Format.code(flight.departureIata, flight.departureIcao) })
                            if (flight.departureCity.isNotEmpty()) append(", ").append(flight.departureCity)
                            if (flight.departureCountry.isNotEmpty()) append(", ").append(flight.departureCountry)
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        "${Format.code(flight.departureIata, flight.departureIcao)}${if (flight.departureIcao.isNotEmpty()) " / ${flight.departureIcao}" else ""} · ${Format.departureShort(flight)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    airportInfo("Terminal" to flight.depTerminal, "Gate" to flight.depGate, "Runway" to flight.depRunway)?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    Text("ARRIVAL", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        buildString {
                            append(flight.arrivalName.ifEmpty { Format.code(flight.arrivalIata, flight.arrivalIcao) })
                            if (flight.arrivalCity.isNotEmpty()) append(", ").append(flight.arrivalCity)
                            if (flight.arrivalCountry.isNotEmpty()) append(", ").append(flight.arrivalCountry)
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        "${Format.code(flight.arrivalIata, flight.arrivalIcao)}${if (flight.arrivalIcao.isNotEmpty()) " / ${flight.arrivalIcao}" else ""} · ${Format.arrivalShort(flight)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    airportInfo(
                        "Terminal" to flight.arrTerminal, "Gate" to flight.arrGate, "Runway" to flight.arrRunway,
                        "Belt" to flight.baggageBelt,
                    )?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // Details
            PanelCard {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionHeader("Details")
                    Spacer(Modifier.height(2.dp))
                    DetailRow("Status", statusText(flight))
                    if (flight.grouped) DetailRow("Trip", "Connection flight: continues the trip of the flight before it")
                    AirlineDetailRow(flight, onClick = if (AirlineIcons.key(flight) != null) ({ iconSheet = true }) else null)
                    DetailRow("Flight No.", flight.flightNumber)
                    DetailRow(
                        "Operated by",
                        listOf(flight.operatingAirlineName.ifEmpty { flight.operatingAirlineCode }, flight.operatingFlightNumber)
                            .filter { it.isNotBlank() }.joinToString(" "),
                    )
                    DetailRow("Aircraft", flight.aircraftName.ifEmpty { flight.aircraftType })
                    DetailRow("Registration", flight.registration)
                    DetailRow("Flight date", Format.date(flight.flightDate))
                    TimeRow("Scheduled dep.", flight, FlightTimes.Kind.SCHEDULED_DEPARTURE)
                    TimeRow("Actual dep.", flight, FlightTimes.Kind.ACTUAL_DEPARTURE, FlightTimes.delayMinutes(flight, departure = true))
                    TimeRow("Takeoff", flight, FlightTimes.Kind.TAKEOFF)
                    TimeRow("Landing", flight, FlightTimes.Kind.LANDING)
                    TimeRow("Scheduled arr.", flight, FlightTimes.Kind.SCHEDULED_ARRIVAL)
                    TimeRow("Actual arr.", flight, FlightTimes.Kind.ACTUAL_ARRIVAL, FlightTimes.delayMinutes(flight, departure = false))
                    FlightTimes.span(flight.actualDepUtc, flight.takeoffUtc)?.let { DetailRow("Taxi out", Format.duration(it)) }
                    FlightTimes.span(flight.takeoffUtc, flight.landingUtc)?.let { DetailRow("Air time", Format.duration(it)) }
                    FlightTimes.span(flight.landingUtc, flight.actualArrUtc)?.let { DetailRow("Taxi in", Format.duration(it)) }
                    DetailRow("Duration", Format.flightDuration(flight))
                    DetailRow("Distance", Format.distance(flight.distance) + if (flight.trackDistance != null) " (track)" else "")
                    DetailRow("Seat", flight.seatNumber)
                    DetailRow("Seat Type", flight.seatType)
                    DetailRow("Class", flight.cabinClass)
                    DetailRow("Reason", flight.flightReason)
                    DetailRow("Booking ref.", flight.bookingReference)
                    DetailRow("Price", Format.price(flight))
                    DetailRow("Purchased", flight.purchaseDate?.let { Format.date(it) }.orEmpty())
                    if (flight.notes.isNotBlank()) {
                        DetailRow("Notes", flight.notes)
                    }
                    DetailRow("Milestones", milestones.joinToString("\n"))
                }
            }

            if (onAttachTrack != null) {
                Spacer(Modifier.height(12.dp))
                PanelCard {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionHeader("Track")
                        val points = remember(track) { track?.let { Tracks.decode(it.points).size } ?: 0 }
                        Text(
                            if (track == null) "Attach a GPX or KML recording of this flight; its length becomes the flight's distance."
                            else "${track.name} · $points points · ${Format.distance(flight.trackDistance ?: 0.0)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = onAttachTrack) { Text(if (track == null) "Attach GPX/KML" else "Replace") }
                            if (track != null && onRemoveTrack != null) {
                                OutlinedButton(onClick = onRemoveTrack) { Text("Remove") }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun FlightsScreen(vm: ArcternViewModel = viewModel()) {
    val flights by vm.flights.collectAsStateWithLifecycle()
    val ref by vm.refData.collectAsStateWithLifecycle()
    val issues by vm.flightIssues.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showForm by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Flight?>(null) }
    var detail by remember { mutableStateOf<Flight?>(null) }
    // The order, the year, the search and the place in the list are kept while another tab is open.
    var sortKey by rememberSaveable { mutableStateOf("date") }
    var selectedYear by rememberSaveable { mutableIntStateOf(0) }
    var sortMenuOpen by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var searchVisible by rememberSaveable { mutableStateOf(true) }
    var searchFocused by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(emptySet<String>()) } // flights picked by a long press
    var splitAt by remember { mutableStateOf<Flight?>(null) } // asked: split its trip before this flight?
    var mergeProblem by remember { mutableStateOf<Groups.MergeProblem?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    val now by vm.now.collectAsStateWithLifecycle()
    val milestones by vm.milestones.collectAsStateWithLifecycle()
    // One card per trip. "All" and the years list the trips that are over; "Upcoming" those with a flight still to
    // leave, soonest first when sorted by date. A trip counts in the year of its first flight; a search finds a trip
    // by any of its flights.
    val trips = remember(flights) { listTrips(flights) }
    val (upcomingTrips, pastTrips) = remember(trips, now) { trips.partition { !FlightTimes.departedBy(it.last(), now) } }
    val years = remember(pastTrips) { pastTrips.map { Format.year(it.first().flightDate) }.toSet().sortedDescending() }
    // A chosen year or "Upcoming" with nothing left in it (e.g. after a restore) goes back to "All"; not before the
    // flights have loaded.
    if (trips.isNotEmpty() && (if (selectedYear == UPCOMING) upcomingTrips.isEmpty() else selectedYear != 0 && selectedYear !in years)) {
        selectedYear = 0
    }
    val display = remember(pastTrips, upcomingTrips, sortKey, selectedYear, query) {
        val shown = when (selectedYear) {
            UPCOMING -> sortTrips(upcomingTrips, sortKey, soonestFirst = true)
            0 -> sortTrips(pastTrips, sortKey, soonestFirst = false)
            else -> sortTrips(pastTrips.filter { Format.year(it.first().flightDate) == selectedYear }, sortKey, soonestFirst = false)
        }
        shown.filter { trip -> trip.any { matchesQuery(it, query) } }
    }
    val selection = remember(selected, flights) { flights.mapTo(HashSet()) { it.id }.let { ids -> selected.filter { it in ids }.toSet() } }
    val listState = rememberLazyListState()
    val searchScrollThreshold = with(LocalDensity.current) { 12.dp.toPx() }
    val keepSearchVisible = searchFocused || query.isNotEmpty()
    val searchScrollConnection = remember(searchScrollThreshold, keepSearchVisible) {
        object : NestedScrollConnection {
            private var accumulatedScroll = 0f

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (keepSearchVisible) return Offset.Zero

                val delta = if (searchVisible) consumed.y else consumed.y + available.y
                if (delta == 0f) return Offset.Zero

                if (accumulatedScroll != 0f && (delta > 0f) != (accumulatedScroll > 0f)) {
                    accumulatedScroll = 0f
                }
                accumulatedScroll += delta

                if (accumulatedScroll <= -searchScrollThreshold && searchVisible) {
                    searchVisible = false
                    accumulatedScroll = 0f
                } else if (accumulatedScroll >= searchScrollThreshold && !searchVisible) {
                    searchVisible = true
                    accumulatedScroll = 0f
                }
                return Offset.Zero
            }
        }
    }

    // Jump to the top when the order, year or search changes, so the new order is immediately visible; coming back
    // from another tab, or a split, merge or edit, keeps the place in the list.
    LaunchedEffect(Unit) {
        snapshotFlow { Triple(sortKey, selectedYear, query) }.drop(1).collect {
            listState.scrollToItem(0)
            searchVisible = true
        }
    }

    LaunchedEffect(keepSearchVisible) {
        if (keepSearchVisible) searchVisible = true
    }

    BackHandler(enabled = selection.isNotEmpty() && !showForm && detail == null) { selected = emptySet() }

    // System back gesture behaves like the in-app back arrow.
    BackHandler(enabled = showForm || detail != null) {
        if (showForm) {
            showForm = false
            editing = null
        } else {
            detail = null
        }
    }

    if (showForm) {
        FlightFormScreen(
            ref = ref,
            editing = editing,
            hasWarnings = issues[editing?.id].orEmpty().any { it.level == Connections.Level.WARNING },
            onSave = { f ->
                if (editing == null) vm.addFlight(f) else vm.updateFlight(f)
                showForm = false
                editing = null
                detail = null
            },
            onCancel = {
                showForm = false
                editing = null
            },
        )
        return
    }

    detail?.let { shown ->
        val flight = flights.find { it.id == shown.id } ?: shown // stays current after an edit or a track change
        var track by remember(flight.id) { mutableStateOf<FlightTrack?>(null) }
        LaunchedEffect(flight.id, flight.trackDistance) { track = vm.track(flight.id) }
        var trackResult by remember(flight.id) { mutableStateOf<ArcternViewModel.TrackResult?>(null) }
        var trackReview by remember(flight.id) { mutableStateOf<FlightMerge.Conflict?>(null) }
        fun attach(name: String, text: String) {
            scope.launch {
                val result = vm.attachTrack(flight.id, name, text, online = OpenStreetMap.allowed)
                trackReview = result.review // values that differ from the user's: decide them first
                trackResult = result
            }
        }
        // The track disagrees with values already in the flight: compare and choose, field by field.
        BackHandler(enabled = trackReview != null) { trackReview = null }
        trackReview?.let { review ->
            ConflictScreen(
                conflict = review,
                otherLabel = "From track",
                onSave = { keys ->
                    vm.resolveConflict(review, keys)
                    trackReview = null
                },
                onCancel = { trackReview = null },
            )
            return
        }
        val trackPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            scope.launch {
                val (name, text) = withContext(Dispatchers.IO) {
                    val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: uri.lastPathSegment ?: "track"
                    name to context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
                }
                attach(name, text)
            }
        }
        trackResult?.let { r ->
            AlertDialog(
                onDismissRequest = { trackResult = null },
                title = { Text(if (r.points == 0) "No track found" else "Track attached") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (r.points == 0) {
                            Text("The file has no GPX or KML track points.")
                        } else {
                            Text("${r.points} points. The track's length is now the flight's distance.")
                            if (r.filled.isNotEmpty()) {
                                Text("Filled in from the track", style = MaterialTheme.typography.labelLarge)
                                r.filled.forEach { (label, value) -> Text("$label: $value", style = MaterialTheme.typography.bodySmall) }
                            }
                            if (r.review != null) {
                                Text(
                                    "Values that differed from yours: " + r.review.fields.joinToString { it.label.lowercase() } + ".",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            r.notes.forEach {
                                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { trackResult = null }) { Text("OK") } },
            )
        }
        FlightDetailScreen(
            flight = flight,
            issues = issues[flight.id].orEmpty(),
            milestones = milestones.filter { it.flight.id == flight.id }.map { it.text },
            track = track,
            onAttachTrack = { trackPicker.launch("*/*") },
            onRemoveTrack = { vm.removeTrack(flight.id) },
            onBack = { detail = null },
            onEdit = {
                editing = flight
                showForm = true
            },
            onDelete = {
                vm.deleteFlight(flight.id)
                detail = null
            },
        )
        return
    }

    Scaffold(
        topBar = {
            if (selection.isEmpty()) {
                ScreenTopBar(title = "My Flights")
            } else {
                ScreenTopBar(
                    title = "${selection.size} selected",
                    navigationIcon = {
                        IconButton(onClick = { selected = emptySet() }) { Icon(Icons.Default.Close, contentDescription = "Clear selection") }
                    },
                    actions = {
                        TextButton(onClick = {
                            val problem = Groups.merge(flights, selection).first
                            if (problem == null) {
                                vm.mergeTrips(selection)
                                selected = emptySet()
                            } else {
                                mergeProblem = problem
                            }
                        }) { Text("Merge trips") }
                        IconButton(onClick = { confirmDelete = true }) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error)
                        }
                    },
                )
            }
        },
        contentWindowInsets = WindowInsets(0),
        floatingActionButton = {
            if (selection.isEmpty()) FloatingActionButton(onClick = {
                editing = null
                detail = null
                showForm = true
            }) {
                Icon(Icons.Default.Add, contentDescription = "Add flight")
            }
        },
    ) { pad ->
        if (flights.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.FlightTakeoff, contentDescription = null, modifier = Modifier.height(40.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    Text("No flights yet", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("Tap + to add your first flight", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            Column(Modifier.fillMaxSize().padding(pad)) {
                AnimatedVisibility(
                    visible = searchVisible || keepSearchVisible,
                    enter = fadeIn() + expandVertically(expandFrom = Alignment.Top),
                    exit = fadeOut() + shrinkVertically(shrinkTowards = Alignment.Top),
                ) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text("Search reg, airline, airport…") },
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                        trailingIcon = {
                            if (query.isNotEmpty()) {
                                IconButton(onClick = { query = "" }) { Icon(Icons.Default.Close, contentDescription = "Clear") }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                            .onFocusChanged {
                                searchFocused = it.isFocused
                                if (it.isFocused) searchVisible = true
                            },
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box {
                        YearChip(
                            label = "Sort: ${sortOptions.first { it.first == sortKey }.second}",
                            selected = false,
                            onClick = { sortMenuOpen = true },
                        )
                        DropdownMenu(expanded = sortMenuOpen, onDismissRequest = { sortMenuOpen = false }) {
                            sortOptions.forEach { (key, label) ->
                                DropdownMenuItem(
                                    text = { Text(if (key == sortKey) "✓ $label" else label) },
                                    onClick = {
                                        sortKey = key
                                        sortMenuOpen = false
                                    },
                                )
                            }
                        }
                    }
                    if (years.isNotEmpty() || upcomingTrips.isNotEmpty()) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items((if (upcomingTrips.isEmpty()) emptyList() else listOf(UPCOMING)) + listOf(0) + years) { y ->
                                val label = when (y) {
                                    UPCOMING -> "Upcoming (${upcomingTrips.sumOf { it.size }})"
                                    0 -> "All"
                                    else -> "$y"
                                }
                                YearChip(label, selected = selectedYear == y, onClick = { selectedYear = y })
                            }
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline)

                Text(
                    "${display.sumOf { it.size }} of ${flights.size} flights",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )

                if (display.isEmpty()) {
                    Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                        Text(
                            if (query.isBlank()) "No flights here" else "No matches for \"${query.trim()}\"",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .nestedScroll(searchScrollConnection),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 90.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(display, key = { it.first().id }, contentType = { "trip" }) { trip ->
                            TripCard(
                                trip = trip,
                                issues = issues,
                                now = now,
                                taxi = ref?.taxiTimes,
                                selected = selection,
                                onClick = { f -> if (selection.isEmpty()) detail = f else selected = selection.toggled(f.id) },
                                onLongClick = { f -> selected = selection.toggled(f.id) },
                                onSplit = { f -> if (selection.isEmpty()) splitAt = f },
                            )
                        }
                    }
                }
            }
        }
    }

    splitAt?.let { f ->
        val code = Format.code(f.departureIata, f.departureIcao)
        AlertDialog(
            onDismissRequest = { splitAt = null },
            title = { Text("Split the trip at $code?") },
            text = { Text("The flights before and after $code become separate trips. To join trips, touch and hold a flight in each and choose Merge trips.") },
            confirmButton = {
                TextButton(onClick = {
                    vm.splitTrip(f.id)
                    splitAt = null
                }) { Text("Split") }
            },
            dismissButton = { TextButton(onClick = { splitAt = null }) { Text("Cancel") } },
        )
    }
    mergeProblem?.let { p ->
        AlertDialog(
            onDismissRequest = { mergeProblem = null },
            title = { Text("Can't merge these trips") },
            text = { Text(mergeProblemText(p, selection.size)) },
            confirmButton = { TextButton(onClick = { mergeProblem = null }) { Text("OK") } },
        )
    }
    if (confirmDelete) {
        val n = selection.size
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(if (n == 1) "Delete this flight?" else "Delete $n flights?") },
            text = { Text("${if (n == 1) "It is" else "They are"} removed from your logbook, with any track attached.") },
            confirmButton = {
                TextButton(onClick = {
                    vm.deleteFlights(selection)
                    selected = emptySet()
                    confirmDelete = false
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

private fun Set<String>.toggled(id: String): Set<String> = if (id in this) this - id else this + id

/** Why the selected trips can't be merged, for the user. */
private fun mergeProblemText(p: Groups.MergeProblem, selectedCount: Int): String {
    val flight = p.flight?.let(::flightLabel).orEmpty()
    return when (p.kind) {
        Groups.MergeProblem.Kind.ONE_TRIP ->
            if (selectedCount < 2) "Select a flight in each of the trips to merge." else "These flights are one trip already."
        Groups.MergeProblem.Kind.CANCELLED -> "$flight was cancelled, so it isn't part of a trip."
        Groups.MergeProblem.Kind.BETWEEN -> "Another trip comes between them: $flight. Select it too, or trips that follow one another."
        Groups.MergeProblem.Kind.AIRPORT -> {
            val prev = p.flight!!
            val next = p.next!!
            "$flight lands at ${Format.code(prev.arrivalIata, prev.arrivalIcao)}, but ${flightLabel(next)} leaves from " +
                "${Format.code(next.departureIata, next.departureIcao)}. A trip's flights connect at the same airport."
        }
        Groups.MergeProblem.Kind.RETURN -> {
            val prev = p.flight!!
            val next = p.next!!
            "${flightLabel(next)} flies back to ${Format.code(prev.departureIata, prev.departureIcao)}, where $flight " +
                "came from. A return flight starts a trip of its own."
        }
    }
}

/** The error marker (red circle with a white cross) or ⚠️. */
@Composable
internal fun IssueMarker(level: Connections.Level, modifier: Modifier = Modifier, size: Dp = 20.dp) {
    if (level == Connections.Level.ERROR) {
        Icon(painterResource(R.drawable.ic_error_marker), contentDescription = "Error", tint = Color.Unspecified, modifier = modifier.size(size))
    } else {
        Text("\u26A0\uFE0F", modifier = modifier, fontSize = (size.value * 0.8f).sp)
    }
}

/** One line about a flight problem, e.g. "Overlaps with Mar 9, 2024 · XQ124 SIN → LHR." */
internal fun issueText(i: Connections.Issue): String {
    val gap = if (i.gapMinutes <= 0) "no time" else Format.duration(i.gapMinutes.toInt())
    val speed = Format.speed(i.kmh)
    val other = i.other?.let { (if (i.otherIsEarlier) "after " else "before ") + flightLabel(it) }.orEmpty()
    val text = when (i.kind) {
        Connections.Kind.FLIGHT_SPEED ->
            if (i.gapMinutes <= 0) "Arrives no later than it departs."
            else "Averages $speed: ${Format.distance(i.distanceKm)} in $gap."
        Connections.Kind.OVERLAP -> "Overlaps with ${i.other?.let(::flightLabel).orEmpty()}."
        Connections.Kind.TOO_FAST ->
            "Connection $other: ${Format.distance(i.distanceKm)} from ${i.from} to ${i.to} in $gap would need $speed."
        Connections.Kind.TOO_SHORT ->
            if (i.distanceKm <= 0) "Only $gap to connect at ${i.from} ($other); allow at least ${Format.duration(i.neededMinutes)}."
            else "Only $gap to get from ${i.from} to ${i.to} (${Format.distance(i.distanceKm)}, $other); with check-in it takes about ${Format.duration(i.neededMinutes)}."
        Connections.Kind.TRIP_PAYMENT ->
            "A connection flight with its own price or booking reference: these belong to the trip's first flight."
        Connections.Kind.TRIP_BREAK ->
            if (i.other == null) "Marked as a connection flight, but there is no flight before it."
            else "Marked as a connection flight, but the flight before it (${flightLabel(i.other)}) lands at ${i.from}, not ${i.to}."
    }
    return text
}

/** "Cancelled", "Diverted to MAN", or "". */
internal fun statusText(f: Flight): String = when {
    f.cancelled -> "Cancelled"
    f.divertedTo.isNotEmpty() -> "Diverted to ${f.divertedTo}"
    else -> ""
}

/** "Terminal 1 · Gate A12 · Runway 27L" (or "Evans Terminal · Gate D10"), or null when none is known. */
private fun airportInfo(vararg parts: Pair<String, String>): String? =
    parts.filter { it.second.isNotBlank() }.joinToString(" · ") { Format.labelled(it.first, it.second) }.ifEmpty { null }

/** One of the flight's times, with how late or early it was when [delay] is given; nothing when unknown. */
@Composable
private fun TimeRow(label: String, flight: Flight, kind: FlightTimes.Kind, delay: Int? = null) {
    val text = Format.timeDetail(flight, kind)
    if (text == "—") return
    DetailRow(label, if (delay != null) "$text · ${Format.delay(delay)}" else text)
}
