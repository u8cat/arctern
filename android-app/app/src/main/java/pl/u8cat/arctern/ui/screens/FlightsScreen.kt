package pl.u8cat.arctern.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Commute
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FlightTakeoff
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import pl.u8cat.arctern.data.FlightTimes
import pl.u8cat.arctern.data.TrackPreview
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.snapshotFlow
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.EditHistory
import pl.u8cat.arctern.data.LandTravel
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.ui.ArcternViewModel
import pl.u8cat.arctern.ui.PanelCard
import pl.u8cat.arctern.ui.ScreenTopBar
import pl.u8cat.arctern.ui.SectionHeader
import pl.u8cat.arctern.ui.Undo
import pl.u8cat.arctern.ui.YearChip
import pl.u8cat.arctern.util.AirlineIcons
import pl.u8cat.arctern.util.Attention
import pl.u8cat.arctern.util.CardSettings
import pl.u8cat.arctern.util.Connections
import pl.u8cat.arctern.util.Groups
import pl.u8cat.arctern.util.Format
import pl.u8cat.arctern.util.LandTravels
import pl.u8cat.arctern.util.TimeMode
import pl.u8cat.arctern.util.Units

private val sortOptions = listOf(
    "date" to "Date",
    "aircraft" to "Aircraft",
    "airline" to "Airline",
    "distance" to "Distance",
    "duration" to "Duration",
)

/** My Flights' views: the trips that are over ("Past"), those with a flight still to leave, and those needing attention. */
private const val PAST = 0
private const val UPCOMING = -1

/** Trips with a flight that has a problem marker or lacks a detail. */
private const val ATTENTION = -2

/** The trips (cards) in the chosen order; by date, the latest first, or the soonest first for flights to come. */
private fun sortTrips(trips: List<List<Flight>>, sortKey: String, soonestFirst: Boolean): List<List<Flight>> = when (sortKey) {
    "aircraft" -> trips.sortedBy { it.first().aircraftName.ifEmpty { it.first().aircraftType }.lowercase() }
    "airline" -> trips.sortedBy { it.first().airlineName.ifEmpty { it.first().airlineIata }.lowercase() }
    "distance" -> trips.sortedByDescending { t -> t.sumOf { it.distance } }
    "duration" -> trips.sortedByDescending { tripMinutes(it) ?: 0 }
    // By flight date (as the months go), then departure within a date.
    else -> if (soonestFirst) trips.sortedWith(compareBy({ it.first().flightDate }, { FlightTimes.departureOrDate(it.first()) }))
    else trips.sortedWith(compareByDescending<List<Flight>> { it.first().flightDate }.thenByDescending { FlightTimes.departureOrDate(it.first()) })
}

internal fun matchesQuery(f: Flight, query: String): Boolean {
    val q = query.trim()
    if (q.isEmpty()) return true
    fun m(vararg fields: String) = fields.any { it.contains(q, ignoreCase = true) }
    return m(
        f.registration, f.bookingReference,
        f.airlineName, f.airlineIata, f.airlineIcao,
        f.departureIata, f.departureIcao, f.departureName, f.departureCity, f.departureCountry,
        f.arrivalIata, f.arrivalIcao, f.arrivalName, f.arrivalCity, f.arrivalCountry,
        f.aircraftName, f.aircraftType,
        f.flightNumber,
        f.seatNumber,
    )
}

/**
 * What My Flights lists in a [view]: its [trips] in [sortKey]'s order ([sorted]), those a search for [query] finds
 * among them ([found]: a trip by any of its flights), the view's [land] travels it finds ([landFound]) and, in date
 * order, the months they fall in ([sections]).
 */
internal class Listed(
    val trips: List<List<Flight>>,
    val sortKey: String,
    val view: Int,
    val sorted: List<List<Flight>>,
    val query: String,
    val found: List<List<Flight>>,
    val land: List<LandTravel>,
    val ref: ReferenceData?,
    val landFound: List<LandTravel>,
    val sections: List<MonthSection>?,
)

/** Whether [a] and [b] hold the same objects in the same order. */
private fun <T> sameItems(a: List<T>, b: List<T>): Boolean = a === b || a.size == b.size && a.indices.all { a[it] === b[it] }

/** The trips of [trips] a search for [q] (trimmed) finds, in their order; [check] is called now and then, to stop early. */
private fun foundTrips(trips: List<List<Flight>>, q: String, check: () -> Unit): List<List<Flight>> {
    if (q.isEmpty()) return trips
    val out = ArrayList<List<Flight>>()
    trips.forEachIndexed { i, trip ->
        if (i % 256 == 0) check()
        if (trip.any { matchesQuery(it, q) }) out += trip
    }
    return out
}

/**
 * My Flights' list for [view], [sortKey] and [query] ([Listed]), taking what [prev] worked out where it holds: the
 * order while the view's trips (the same objects) and the order are, and, for a search that contains the last one
 * (case aside), only the trips that one found, as no other can match. Typing never sorts again. [check] is called now
 * and then, to stop early.
 */
internal fun listed(
    prev: Listed?, trips: List<List<Flight>>, sortKey: String, view: Int, query: String, land: List<LandTravel>,
    ref: ReferenceData?, check: () -> Unit = {},
): Listed {
    val sorted = if (prev != null && prev.sortKey == sortKey && prev.view == view && sameItems(prev.trips, trips)) prev.sorted
    else sortTrips(trips, sortKey, soonestFirst = view == UPCOMING)
    val q = query.trim()
    val before = prev?.takeIf { it.sorted === sorted }
    val beforeQ = before?.query?.trim()
    val found = when {
        before == null -> foundTrips(sorted, q, check)
        q == beforeQ -> before.found
        q.contains(beforeQ!!, ignoreCase = true) -> foundTrips(before.found, q, check)
        else -> foundTrips(sorted, q, check)
    }
    val landFound = if (prev != null && prev.query.trim() == q && prev.ref === ref && sameItems(prev.land, land)) prev.landFound
    else land.filter { LandTravels.matches(it, q, ref) }
    val sections = when {
        sortKey != "date" -> null
        prev != null && prev.sortKey == sortKey && prev.view == view && prev.found === found && prev.landFound === landFound -> prev.sections
        else -> monthSections(found, landFound, soonestFirst = view == UPCOMING)
    }
    if (prev != null && prev.sorted === sorted && prev.query == query && prev.found === found && prev.landFound === landFound && prev.sections === sections) return prev
    return Listed(trips, sortKey, view, sorted, query, found, land, ref, landFound, sections)
}

/** The list My Flights last showed: shown again at once when it opens again (another tab, say) on the same trips. */
@Volatile
private var lastListed: Listed? = null

@OptIn(ExperimentalFoundationApi::class) // LazyListScope.stickyHeader
@Composable
fun FlightsScreen(
    vm: ArcternViewModel = viewModel(),
    openForm: Boolean = false,
    onFormOpened: () -> Unit = {},
    snackbar: SnackbarHostState? = null,
    onUndoable: (String, Undo) -> Unit = { _, _ -> },
) {
    // The flights and their cards (trips), worked out together off the main thread; null until the flights are read.
    val flightTrips by vm.flightTrips.collectAsStateWithLifecycle()
    val flights = flightTrips?.flights.orEmpty()
    val loaded = flightTrips != null
    val ref by vm.refData.collectAsStateWithLifecycle()
    val issues by vm.flightIssues.collectAsStateWithLifecycle()
    // Null until read: an editor kept open finds its land travel once they are.
    val storedLand by vm.storedLandTravels.collectAsStateWithLifecycle()
    val landTravels = storedLand.orEmpty()
    // The flights and the land travels are read apart, in either order: the list waits for both.
    val allRead = loaded && storedLand != null
    val landIssues by vm.landIssues.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    // The form and the flights open over the list are kept over a tab switch, a configuration change or the app being
    // ended in the background: in saved state by id ([editingId], [pileIds]), found again among the flights once they
    // are read.
    var showForm by rememberSaveable { mutableStateOf(openForm) } // opened at once when the welcome screen asks for it
    LaunchedEffect(Unit) { if (openForm) onFormOpened() }
    var editing by remember { mutableStateOf<Flight?>(null) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var detail by remember { mutableStateOf<Flight?>(null) }
    // The flights under it, each left for a flight opened from its aircraft page: Back goes to them in turn, each as it
    // was left (its screen's state kept under its place in the pile, [detailStates]), before the list.
    var below by remember { mutableStateOf(emptyList<Flight>()) }
    val pileIds = rememberSaveable(saver = TextListSaver) { mutableStateListOf<String>() } // [below], then [detail]
    val detailStates = rememberSaveableStateHolder()
    // The order, the year, the search and the place in the list are kept while another tab is open.
    var sortKey by rememberSaveable { mutableStateOf("date") }
    var view by rememberSaveable { mutableIntStateOf(PAST) }
    var sortMenuOpen by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var searchVisible by rememberSaveable { mutableStateOf(true) }
    var searchFocused by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(emptySet<String>()) } // flights picked by a long press
    var mergeProblem by remember { mutableStateOf<Groups.MergeProblem?>(null) }
    // The land travel form, for a new one or the one with [landEditingId]; kept as the flight form is.
    var landForm by rememberSaveable { mutableStateOf(false) }
    var landEditingId by rememberSaveable { mutableStateOf<String?>(null) }
    var addMenuOpen by remember { mutableStateOf(false) }

    val now by vm.now.collectAsStateWithLifecycle()
    val history by vm.history.collectAsStateWithLifecycle()
    // What Undo or Redo did, in the snackbar.
    fun tell(change: EditHistory.Change?, done: String) {
        if (change == null) return
        scope.launch {
            snackbar?.currentSnackbarData?.dismiss()
            snackbar?.showSnackbar("$done: ${change.label.replaceFirstChar { it.lowercase() }}", withDismissAction = true)
        }
    }
    val milestones by vm.milestones.collectAsStateWithLifecycle()
    // One card per trip. "Past" lists the trips that are over; "Upcoming" those with a flight still to leave, soonest
    // first when sorted by date. A trip goes under the month of its first flight; a search finds a trip by any of its
    // flights.
    val trips = flightTrips?.trips.orEmpty()
    val (upcomingTrips, pastTrips) = remember(trips, now) { trips.partition { !FlightTimes.departedBy(it.last(), now) } }
    // Land travels are upcoming until they leave, as flights are.
    val (upcomingLand, pastLand) = remember(landTravels, now) { landTravels.partition { !LandTravels.departedBy(it, now) } }
    val attentionTrips = remember(trips, issues) { trips.filter { trip -> trip.any { Attention.needed(it, issues[it.id]) } } }
    // Land travels that don't connect the legs around them need attention too, each counted as a flight is.
    val attentionLand = remember(landTravels, landIssues) { landTravels.filter { !landIssues[it.id].isNullOrEmpty() } }
    val attentionCount = remember(attentionTrips, issues, attentionLand) {
        attentionTrips.sumOf { trip -> trip.count { Attention.needed(it, issues[it.id]) } } + attentionLand.size
    }
    // "Upcoming" with nothing left in it (e.g. after a restore), or a year kept from an older version, goes back to
    // "Past", once the flights and land travels are read. "Needs attention" stays when nothing is left in it, saying so.
    val viewIsEmpty = when (view) {
        UPCOMING -> upcomingTrips.isEmpty() && upcomingLand.isEmpty()
        ATTENTION, PAST -> false
        else -> true
    }
    if (allRead && (trips.isNotEmpty() || landTravels.isNotEmpty()) && viewIsEmpty) {
        view = PAST
    }
    val viewTrips = when (view) {
        UPCOMING -> upcomingTrips
        ATTENTION -> attentionTrips
        else -> pastTrips
    }
    // Land travels show among the trips in date order, in Upcoming and Past by when they leave, found by a search of
    // their airports; another order shows none. Needs attention has those with an error, in any order (after the trips
    // when not by date).
    val viewLand = when {
        view == ATTENTION -> attentionLand
        sortKey != "date" -> emptyList()
        view == UPCOMING -> upcomingLand
        view == PAST -> pastLand
        else -> emptyList()
    }
    val selection = remember(selected, flights) { flights.mapTo(HashSet()) { it.id }.let { ids -> selected.filter { it in ids }.toSet() } }
    val listState = rememberLazyListState()
    // The view's trips in order and what the search finds, with the months in date order ([listed]): worked out off the
    // main thread, so typing in the search box never waits for it; at once when the screen comes back to the same trips.
    val listedAtStart = remember { if (allRead) listed(lastListed, viewTrips, sortKey, view, query, viewLand, ref).also { lastListed = it } else null }
    val shownList by produceState(listedAtStart, viewTrips, viewLand, sortKey, view, query, ref, allRead) {
        if (!allRead) return@produceState
        val before = value
        val next = withContext(Dispatchers.Default) { listed(before, viewTrips, sortKey, view, query, viewLand, ref) { ensureActive() } }
        lastListed = next
        // Back to the top for a new order, view or search, on the layout that shows it: scrolled earlier, the list would
        // keep the old first trip in place.
        if (before != null && (before.sortKey != next.sortKey || before.view != next.view || before.query != next.query)) listState.requestScrollToItem(0)
        value = next
    }
    val display = shownList?.found.orEmpty()
    val shownLand = shownList?.landFound.orEmpty()
    // In date order, the trips under a header for each month (and over a long list, a scrubber through the years).
    val sections = shownList?.sections
    // The view and search the list shows, a moment behind those chosen while it is worked out.
    val listedView = shownList?.view ?: view
    val listedQuery = shownList?.query ?: query
    val focusManager = LocalFocusManager.current
    // The search box and the chips under it hide while the list scrolls down and come back when it scrolls up; not
    // while the search box has the focus or holds a search.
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
                // Dragging the list is done with typing: the search box lets go of the focus and the keyboard closes.
                if (searchFocused && source == NestedScrollSource.UserInput) focusManager.clearFocus()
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

    // Jump to the top when the order, year or search changes (as the new list is shown, above), so the new order is
    // immediately visible; coming back from another tab, or a split, merge or edit, keeps the place in the list.
    LaunchedEffect(Unit) {
        snapshotFlow { Triple(sortKey, view, query) }.drop(1).collect { searchVisible = true }
    }

    LaunchedEffect(keepSearchVisible) {
        if (keepSearchVisible) searchVisible = true
    }

    BackHandler(enabled = selection.isNotEmpty() && !showForm && !landForm && detail == null) { selected = emptySet() }
    BackHandler(enabled = searchFocused && !showForm && !landForm && detail == null) { focusManager.clearFocus() }

    fun setPile(under: List<Flight>, shown: Flight?) {
        below = under
        detail = shown
        pileIds.clear()
        pileIds.addAll((under + listOfNotNull(shown)).map { it.id })
    }

    // A flight opened from the list, or over the one shown (from its aircraft page): its screen starts afresh, nothing
    // kept from a flight that was in its place before.
    fun openDetail(f: Flight) {
        val under = below + listOfNotNull(detail)
        detailStates.removeState(under.size)
        setPile(under, f)
    }

    // Back from a flight: to the one it was opened over, as it was left, else to the list.
    fun closeDetail() {
        detailStates.removeState(below.size)
        setPile(below.dropLast(1), below.lastOrNull())
    }

    fun startForm(f: Flight?) {
        editing = f
        editingId = f?.id
        showForm = true
    }

    fun closeForm() {
        showForm = false
        editing = null
        editingId = null
    }

    // System back gesture behaves like the in-app back arrow.
    BackHandler(enabled = showForm || detail != null) {
        if (showForm) closeForm() else closeDetail()
    }

    // Come back to (or the app started again after Android ended it), the flights open and the one in the form are
    // found again by id once the flights are read: nothing shows meanwhile. Those deleted since are left out, and the
    // form of a deleted flight closes.
    val pileLost = detail == null && pileIds.isNotEmpty()
    val formLost = showForm && editingId != null && editing == null
    // The list can come a moment after the flag saying the flights are read: an empty one is given a second before
    // the flights sought count as gone (the logbook emptied meanwhile), so that the form isn't closed for nothing.
    val emptyAtStart = (pileLost || formLost) && loaded && flights.isEmpty()
    var emptyWaited by remember { mutableStateOf(false) }
    LaunchedEffect(emptyAtStart) {
        emptyWaited = false
        if (emptyAtStart) {
            delay(1_000)
            emptyWaited = true
        }
    }
    if (pileLost || formLost) {
        if (!loaded || (flights.isEmpty() && !emptyWaited)) return
        val byId = flights.associateBy { it.id }
        if (pileLost) {
            val pile = pileIds.mapNotNull { byId[it] }
            setPile(pile.dropLast(1), pile.lastOrNull())
        }
        if (formLost) {
            val found = editingId?.let { byId[it] }
            if (found == null) closeForm() else editing = found
        }
    }

    if (showForm) {
        FlightFormScreen(
            ref = ref,
            editing = editing,
            hasWarnings = issues[editing?.id].orEmpty().any { it.level == Connections.Level.WARNING },
            tripFirst = editing?.let { e -> trips.firstOrNull { trip -> trip.any { it.id == e.id } }?.first()?.takeIf { it.id != e.id } },
            actions = remember(vm) { PaymentActions.of(vm) },
            usedCurrencies = remember(flights) {
                flights.flatMap { f -> f.payments.map { it.currency } }.filter { it.isNotBlank() }.groupingBy { it }.eachCount()
                    .entries.sortedByDescending { it.value }.map { it.key }
            },
            onSave = { f ->
                if (editing == null) vm.addFlight(f) else vm.updateFlight(f)
                closeForm()
                while (detail != null) closeDetail()
            },
            onCancel = ::closeForm,
        )
        return
    }

    fun closeLandForm() {
        landForm = false
        landEditingId = null
    }
    if (landForm) {
        val id = landEditingId
        val editingLand = id?.let { i -> landTravels.find { it.id == i } }
        // It waits for the airports' time zones, and for the land travels to be read; one deleted meanwhile (undone, say)
        // closes its form. Back closes it while it waits.
        if (ref == null || id != null && storedLand == null) {
            BackHandler(onBack = ::closeLandForm)
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return
        }
        if (id != null && editingLand == null) {
            closeLandForm()
        } else {
            LandTravelFormScreen(
                ref = ref!!,
                editing = editingLand,
                flights = flights,
                others = landTravels,
                now = now,
                onSave = { t ->
                    vm.saveLandTravel(t, added = editingLand == null)
                    closeLandForm()
                },
                onDelete = editingLand?.let { t ->
                    {
                        closeLandForm()
                        vm.deleteLandTravel(t.id, onUndoable)
                    }
                },
                onCancel = ::closeLandForm,
            )
            return
        }
    }

    detail?.let { shown ->
        val flight = flights.find { it.id == shown.id } ?: shown // stays current after an edit or a track change
        // The track's preview, worked out when it was attached: opening the flight needn't read the track file.
        var trackPreview by remember(flight.id) { mutableStateOf<TrackPreview?>(null) }
        LaunchedEffect(flight.id, flight.trackDistance) { trackPreview = vm.trackPreview(flight.id) }
        // Attaching a track and Flightera's update, with what they report ([FlightActionsHost]).
        FlightActionsHost(flight, vm) { actions ->
            // Its own state for each flight in the pile: one opened from the aircraft page goes over it.
            detailStates.SaveableStateProvider(below.size) {
                FlightDetailScreen(
                    flight = flight,
                    trip = trips.firstOrNull { trip -> trip.any { it.id == flight.id } } ?: listOf(flight),
                    now = now,
                    taxi = ref?.taxiTimes,
                    ref = ref,
                    issues = issues[flight.id].orEmpty(),
                    milestones = milestones.filter { it.flight.id == flight.id }.map { it.text },
                    trackPreview = trackPreview,
                    onAttachTrack = actions.attach,
                    onRemoveTrack = { vm.removeTrack(flight.id) },
                    onUpdateOnline = actions.updateOnline,
                    onOpenFlight = { setPile(below, it) },
                    onAircraftFlight = ::openDetail,
                    onBack = ::closeDetail,
                    onEdit = { startForm(flight) },
                    onDelete = {
                        vm.deleteFlight(flight.id)
                        // Back past it, wherever it was opened.
                        do {
                            closeDetail()
                        } while (detail?.id == flight.id)
                    },
                )
            }
        }
        return
    }

    @Composable
    fun LandItem(travel: LandTravel) {
        val problems = landIssues[travel.id].orEmpty()
        Column {
            // In "Needs attention", why, as above a trip.
            if (listedView == ATTENTION && problems.isNotEmpty()) {
                Column(Modifier.padding(start = 4.dp, end = 4.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    problems.forEach {
                        Text(LandTravels.issueText(it, ref, Units.time == TimeMode.UTC), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            // Not selectable: flights' actions (merge, delete) aren't for it.
            LandTravelRow(travel, ref, enabled = selection.isEmpty(), error = problems.isNotEmpty()) {
                landEditingId = travel.id
                landForm = true
            }
        }
    }

    @Composable
    fun TripItem(trip: List<Flight>) {
        Column {
            if (listedView == ATTENTION) AttentionNote(trip, issues)
            TripCard(
                trip = trip,
                issues = issues,
                now = now,
                taxi = ref?.taxiTimes,
                selected = selection,
                onClick = { f -> if (selection.isEmpty()) openDetail(f) else selected = selection.toggled(f.id) },
                onLongClick = { f -> selected = selection.toggled(f.id) },
                onSplit = { f -> vm.splitTrip(f.id) },
            )
        }
    }

    Scaffold(
        topBar = {
            if (selection.isEmpty()) {
                ScreenTopBar(
                    title = "My Flights",
                    // The edit history: any edit of the last 30 minutes can be undone and redone.
                    actions = {
                        IconButton(onClick = { vm.undo { tell(it, "Undone") } }, enabled = history.canUndo(now)) {
                            Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Undo")
                        }
                        IconButton(onClick = { vm.redo { tell(it, "Redone") } }, enabled = history.canRedo(now)) {
                            Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = "Redo")
                        }
                    },
                )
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
                                val merged = trips.count { trip -> trip.any { it.id in selection } }
                                vm.mergeTrips(selection) { onUndoable("Merged $merged trips", it) }
                                selected = emptySet()
                            } else {
                                mergeProblem = problem
                            }
                        }) { Text("Merge trips") }
                        IconButton(onClick = {
                            vm.deleteFlights(selection)
                            selected = emptySet()
                        }) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error)
                        }
                    },
                )
            }
        },
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { snackbar?.let { SnackbarHost(it) } },
        floatingActionButton = {
            // A flight or a land travel, picked from a menu over the button.
            if (selection.isEmpty()) Box {
                FloatingActionButton(onClick = { addMenuOpen = true }) {
                    Icon(Icons.Default.Add, contentDescription = "Add a flight or land travel")
                }
                DropdownMenu(expanded = addMenuOpen, onDismissRequest = { addMenuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("Flight") },
                        leadingIcon = { Icon(Icons.Default.Flight, contentDescription = null) },
                        onClick = {
                            addMenuOpen = false
                            setPile(emptyList(), null)
                            startForm(null)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Land travel") },
                        leadingIcon = { Icon(Icons.Default.Commute, contentDescription = null) },
                        onClick = {
                            addMenuOpen = false
                            setPile(emptyList(), null)
                            landEditingId = null
                            landForm = true
                        },
                    )
                }
            }
        },
    ) { pad ->
        // A moment, while the flights and land travels are read: not "No flights yet" meanwhile, and the list's place kept
        // is applied to the whole list.
        if (!allRead || shownList == null) return@Scaffold
        if (flights.isEmpty() && landTravels.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.FlightTakeoff, contentDescription = null, modifier = Modifier.height(40.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    Text("No flights yet", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("Tap + to add the first flight", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            Column(Modifier.fillMaxSize().padding(pad)) {
                AnimatedVisibility(
                    visible = searchVisible || keepSearchVisible,
                    enter = fadeIn() + expandVertically(expandFrom = Alignment.Top),
                    exit = fadeOut() + shrinkVertically(shrinkTowards = Alignment.Top),
                ) {
                    Column {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = { Text("Search reg, airline, airport…") },
                            singleLine = true,
                            // The keyboard's search key closes it; the list already follows each letter typed.
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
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
                            // The years are in the list itself: under month headers, with the scrubber to go through them.
                            val attention = if (attentionCount > 0 || view == ATTENTION) listOf(ATTENTION) else emptyList()
                            val upcoming = upcomingTrips.isNotEmpty() || upcomingLand.isNotEmpty()
                            val views = attention + (if (upcoming) listOf(UPCOMING) else emptyList()) + listOf(PAST)
                            // The chosen view's chip in sight whenever the row shows ("Past" comes after the others, so it
                            // may start beyond the edge), and when the view or the chips change.
                            val chipRow = rememberLazyListState(initialFirstVisibleItemIndex = views.indexOf(view).coerceAtLeast(0))
                            LaunchedEffect(view, views) {
                                val i = views.indexOf(view)
                                if (i < 0) return@LaunchedEffect
                                val row = snapshotFlow { chipRow.layoutInfo }.first { it.totalItemsCount == views.size }
                                val chip = row.visibleItemsInfo.firstOrNull { it.index == i }
                                if (chip == null || chip.offset < row.viewportStartOffset || chip.offset + chip.size > row.viewportEndOffset) {
                                    chipRow.scrollToItem(i)
                                }
                            }
                            LazyRow(state = chipRow, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(views) { v ->
                                    val label = when (v) {
                                        ATTENTION -> "Needs attention ($attentionCount)"
                                        // What it lists: land travels only in date order.
                                        UPCOMING -> "Upcoming (${upcomingTrips.sumOf { it.size } + if (sortKey == "date") upcomingLand.size else 0})"
                                        else -> "Past"
                                    }
                                    YearChip(label, selected = view == v, onClick = { view = v })
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline)

                Text(
                    listedCount(display.sumOf { it.size }, flights.size, shownLand.size, landTravels.size),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )

                if (display.isEmpty() && shownLand.isEmpty()) {
                    Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                        Text(
                            when {
                                listedQuery.isNotBlank() -> "No matches for “${listedQuery.trim()}”"
                                listedView == ATTENTION -> "Nothing needs attention"
                                else -> "No flights here"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    Box(Modifier.fillMaxSize()) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .fillMaxSize()
                                .nestedScroll(searchScrollConnection),
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 90.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (sections == null) {
                                items(display, key = { it.first().id }, contentType = { "trip" }) { TripItem(it) }
                                // Only in "Needs attention": the land travels with an error, the latest first.
                                items(shownLand.sortedByDescending { it.departureUtc }, key = { "land-" + it.id }, contentType = { "land" }) { LandItem(it) }
                            } else {
                                // The counts clear of the scrubber's tab, which shows while the list scrolls.
                                val scrubbed = wantsScrubber(sections)
                                sections.forEach { s ->
                                    stickyHeader(key = "month-${s.year}-${s.month}", contentType = "month") { MonthHeader(s, scrubbed) }
                                    items(s.rows, key = { it.key }, contentType = { if (it is ListRow.Land) "land" else "trip" }) { row ->
                                        when (row) {
                                            is ListRow.Trip -> TripItem(row.flights)
                                            is ListRow.Land -> LandItem(row.travel)
                                        }
                                    }
                                }
                            }
                        }
                        if (sections != null && wantsScrubber(sections)) {
                            // Clear of the add button at the bottom.
                            YearScrubber(listState, sections, Modifier.fillMaxSize().padding(top = 4.dp, bottom = 88.dp))
                        }
                    }
                }
            }
        }
    }

    mergeProblem?.let { p ->
        AlertDialog(
            onDismissRequest = { mergeProblem = null },
            title = { Text("Can't merge these trips") },
            text = { Text(mergeProblemText(p, selection.size)) },
            confirmButton = { TextButton(onClick = { mergeProblem = null }) { Text("OK") } },
        )
    }
}

private fun Set<String>.toggled(id: String): Set<String> = if (id in this) this - id else this + id

/**
 * Above the list: the [shown] flights of all [flights], and the [landShown] land travels when some are listed ("3 of 72
 * flights · 1 land travel"); a logbook of land travels alone counts those of all [land] ("1 of 2 land travels").
 */
internal fun listedCount(shown: Int, flights: Int, landShown: Int, land: Int): String {
    val counted = "$shown of " + count(flights, "flight")
    return when {
        flights == 0 -> "$landShown of " + count(land, "land travel")
        landShown == 0 -> counted
        else -> counted + " · " + count(landShown, "land travel")
    }
}

/**
 * Above a trip in "Needs attention": why, one line per flight that needs it ("XQ123: No departure time"), its problems
 * first, the way its flight details word them.
 */
@Composable
private fun AttentionNote(trip: List<Flight>, issues: Map<String, List<Connections.Issue>>) {
    val lines = trip.mapNotNull { f ->
        val why = Attention.problems(f, issues[f.id]).map(::issueText) + Attention.missing(f).map { it.text }
        if (why.isEmpty()) return@mapNotNull null
        val who = CardSettings.shown(f).flightNumber.ifEmpty {
            "${Format.code(f.departureIata, f.departureIcao)} → ${Format.code(f.arrivalIata, f.arrivalIcao)}"
        }
        (if (trip.size > 1) "$who: " else "") + why.joinToString(" · ")
    }
    Column(Modifier.padding(start = 4.dp, end = 4.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        lines.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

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
            if (i.distanceKm <= 0) "${if (i.gapMinutes <= 0) "No time" else "Only $gap"} to connect at ${i.from} ($other); allow at least ${Format.duration(i.neededMinutes)}."
            else "${if (i.gapMinutes <= 0) "No time" else "Only $gap"} to get from ${i.from} to ${i.to} (${Format.distance(i.distanceKm)}, $other); with check-in it takes about ${Format.duration(i.neededMinutes)}."
        Connections.Kind.TRIP_PAYMENT ->
            "A connection flight with its own price or booking reference: these belong to the trip's first flight."
        Connections.Kind.TIME_ORDER -> {
            val later = i.to.replaceFirstChar { it.uppercase() }
            if (i.gapMinutes > 0) "$later is ${Format.duration(i.gapMinutes.toInt())} before ${i.from}." else "$later is no later than ${i.from}."
        }
        Connections.Kind.TAXI -> "Taxiing ${i.from} takes ${Format.duration(i.gapMinutes.toInt())}: check the gate and runway times."
        Connections.Kind.OFF_SCHEDULE ->
            if (i.gapMinutes < 0) "Left ${Format.duration(-i.gapMinutes.toInt())} before its planned departure: check the times."
            else "Left ${Format.duration(i.gapMinutes.toInt())} after its planned departure: check the dates."
        Connections.Kind.FLIGHT_LONG -> "Takes ${Format.duration(i.gapMinutes.toInt())} gate to gate: check its dates and times."
        Connections.Kind.FLIGHT_SLOW -> "Averages ${Format.speed(i.kmh)} in the air over ${Format.distance(i.distanceKm)}: check its times."
        Connections.Kind.CANCELLED_FLOWN -> "Marked cancelled, but has actual times or a track."
        Connections.Kind.CANCELLED_DIVERTED -> "Marked both cancelled and diverted."
        Connections.Kind.DIVERTED_HOME -> "Diverted to its own destination, ${i.to}."
        Connections.Kind.SAME_AIRPORT -> "Leaves from and lands at the same airport, ${i.from}."
        Connections.Kind.PAID_AFTER -> {
            val days = (i.gapMinutes / (24 * 60)).toInt().coerceAtLeast(1)
            val date = Format.parseIso(i.to)?.let { Format.date(it) } ?: i.to
            val after = if (i.other != null) "the trip's last flight (${flightLabel(i.other)})" else "the flight date"
            "${i.from} paid on $date, $days day${if (days == 1) "" else "s"} after $after."
        }
        Connections.Kind.CASHBACK_OVER -> "${i.from} paid with an adjustment of ${i.to}: cashback can't be over 100%."
        Connections.Kind.SEAT_TYPE -> "Seat ${i.from} is a window seat on almost every aircraft, not ${if (i.to == "aisle") "an" else "a"} ${i.to} seat."
        Connections.Kind.TRIP_BREAK ->
            if (i.other == null) "Marked as a connection flight, but there is no flight before it."
            else "Marked as a connection flight, but the flight before it (${flightLabel(i.other)}) lands at ${i.from}, not ${i.to}."
        Connections.Kind.FUTURE_TIME -> "${i.from.replaceFirstChar { it.uppercase() }} is in the future: check its date and time."
        Connections.Kind.DUPLICATE -> "The same flight twice: another flight has the same number, date and airports."
    }
    return text
}

/** "Cancelled", "Diverted to MAN", or "". */
internal fun statusText(f: Flight): String = when {
    f.cancelled -> "Cancelled"
    f.divertedTo.isNotEmpty() -> "Diverted to ${f.divertedTo}"
    else -> ""
}
