package pl.u8cat.arctern.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import pl.u8cat.arctern.data.DashboardNotes
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightNote
import pl.u8cat.arctern.data.FlightTimes
import pl.u8cat.arctern.data.TrackPreview
import pl.u8cat.arctern.ui.ArcternTheme
import pl.u8cat.arctern.ui.ArcternViewModel
import pl.u8cat.arctern.ui.PanelCard
import pl.u8cat.arctern.ui.ScreenTopBar
import pl.u8cat.arctern.ui.SectionHeader
import pl.u8cat.arctern.ui.Undo
import pl.u8cat.arctern.ui.isAppInDarkTheme
import pl.u8cat.arctern.util.AirlineNames
import pl.u8cat.arctern.util.CardSettings
import pl.u8cat.arctern.util.Connections
import pl.u8cat.arctern.util.Format
import pl.u8cat.arctern.util.Passport
import pl.u8cat.arctern.util.TimeMode
import pl.u8cat.arctern.util.Units

/**
 * The Dashboard: the flight on top (one on the way, else the next to leave) with quick ways to fill in what it lacks and to
 * stamp its times as they happen; the flight just taken, to finish its record; the other flights leaving within a week.
 * The times the user expects ([DashboardNotes]) are kept apart from the flights. A flight deleted from its details here
 * can be taken back with [onUndoable]'s snackbar.
 */
@Composable
fun DashboardScreen(vm: ArcternViewModel = viewModel(), onUndoable: (String, Undo) -> Unit = { _, _ -> }) {
    // Null until read, so whether they are read comes with them: no note is let go for a list not read yet.
    val stored by vm.storedFlights.collectAsStateWithLifecycle()
    val flights = stored.orEmpty()
    val loaded = stored != null
    val ref by vm.refData.collectAsStateWithLifecycle()
    val issues by vm.flightIssues.collectAsStateWithLifecycle()
    val milestones by vm.milestones.collectAsStateWithLifecycle()
    val now by vm.now.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val notes = DashboardNotes.notes
    var detailId by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<Edit?>(null) }
    var estimating by remember { mutableStateOf<String?>(null) } // a flight's id
    val taken by vm.pastFlights.collectAsStateWithLifecycle()
    val years = remember(taken) { passportYears(taken) }
    // The passport open: a year, or ALL_TIME; and whether the list of them is.
    var passport by rememberSaveable { mutableStateOf<Int?>(null) }
    var passports by rememberSaveable { mutableStateOf(false) }
    val scroll = rememberScrollState()
    // The list of passports' place, kept while a passport opened from it is open (it leaves the screen meanwhile); opened
    // anew from here, it starts at the top (onMore).
    val passportsGrid = rememberLazyGridState()

    // Notes of flights gone from the logbook, or that arrived more than two days ago, are let go.
    LaunchedEffect(loaded, flights, now) {
        if (loaded) DashboardNotes.replace(context, DashboardNotes.pruned(DashboardNotes.notes, flights.associateBy { it.id }, now))
    }

    // A year's passport (open, or kept to come back to) whose year has no flight that counts any more, its last one
    // deleted, closes: its pages would be empty. Only once the flights are read, else every year would look empty; and
    // for an empty list only after a second (the logbook emptied meanwhile), as My Flights waits.
    val yearGone = loaded && passport.let { p ->
        p != null && p != ALL_TIME && flights.none { !it.cancelled && Passport.year(it.flightDate) == p && FlightTimes.departedBy(it, now) }
    }
    val emptyAtStart = yearGone && flights.isEmpty()
    var emptyWaited by remember { mutableStateOf(false) }
    LaunchedEffect(emptyAtStart) {
        emptyWaited = false
        if (emptyAtStart) {
            delay(1_000)
            emptyWaited = true
        }
    }
    val passportEmpty = yearGone && (flights.isNotEmpty() || emptyWaited)
    LaunchedEffect(passportEmpty) { if (passportEmpty) passport = null }
    passport?.takeIf { !passportEmpty }?.let { p ->
        PassportScreen(vm, p.takeIf { it != ALL_TIME }, onBack = { passport = null })
        return
    }
    if (passports) {
        PassportsScreen(years, taken.size, passportsGrid, onOpen = { passport = it ?: ALL_TIME }, onBack = { passports = false })
        return
    }

    // Editing the flight opened from here, in the same form as My Flights.
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    // The flight as it was when the form opened (as My Flights does): a change saved meanwhile doesn't move what it began with.
    val editingFlight = remember(editingId, flights.isNotEmpty()) { flights.firstOrNull { it.id == editingId } }
    editingFlight?.let { editing ->
        // My Flights' cards as worked out off the main thread, once ready for these flights; until then found here.
        val flightTrips by vm.flightTrips.collectAsStateWithLifecycle()
        val ready = flightTrips?.takeIf { it.flights === flights }
        val trips = if (ready != null) ready.trips else remember(flights) { listTrips(flights) }
        FlightFormScreen(
            ref = ref,
            editing = editing,
            hasWarnings = issues[editing.id].orEmpty().any { it.level == Connections.Level.WARNING },
            tripFirst = trips.firstOrNull { trip -> trip.any { it.id == editing.id } }?.first()?.takeIf { it.id != editing.id },
            actions = remember(vm) { PaymentActions.of(vm) },
            usedCurrencies = remember(flights) {
                flights.flatMap { f -> f.payments.map { it.currency } }.filter { it.isNotBlank() }.groupingBy { it }.eachCount()
                    .entries.sortedByDescending { it.value }.map { it.key }
            },
            onSave = { f -> vm.updateFlight(f); editingId = null },
            onCancel = { editingId = null },
        )
        return
    }

    val detail = detailId?.let { id -> flights.firstOrNull { it.id == id } }
    BackHandler(enabled = detail != null) { detailId = null }
    if (detail != null) {
        // The track's preview, worked out when it was attached: opening the flight needn't read the track file.
        var trackPreview by remember(detail.id) { mutableStateOf<TrackPreview?>(null) }
        LaunchedEffect(detail.id, detail.trackDistance) { trackPreview = vm.trackPreview(detail.id) }
        FlightActionsHost(detail, vm) { actions ->
            FlightDetailScreen(
                flight = detail,
                onBack = { detailId = null },
                now = now,
                taxi = ref?.taxiTimes,
                ref = ref,
                issues = issues[detail.id].orEmpty(),
                milestones = milestones.filter { it.flight.id == detail.id }.map { it.text },
                trackPreview = trackPreview,
                onAttachTrack = actions.attach,
                onRemoveTrack = { vm.removeTrack(detail.id) },
                onUpdateOnline = actions.updateOnline,
                onOpenFlight = { detailId = it.id },
                onEdit = { editingId = detail.id },
                // As from My Flights: a step of the edit history, and back to the Dashboard, where a snackbar offers to
                // undo it (Undo on My Flights is a tab away). Its note goes with the flight (notes are pruned to the
                // logbook's flights), so the Undo puts that back too.
                onDelete = {
                    val id = detail.id
                    val note = DashboardNotes.notes[id]
                    vm.deleteFlight(id) { label, undo ->
                        onUndoable(label, note?.let { withNoteBack(undo, id, it, vm.flights) { n -> DashboardNotes.set(context, id, n) } } ?: undo)
                    }
                    detailId = null
                },
            )
        }
        return
    }

    val view = remember(flights, notes, now) { DashboardNotes.view(flights, notes, now) }
    fun stamp(f: Flight, step: Step) {
        val at = Math.floorDiv(System.currentTimeMillis(), MINUTE) * MINUTE
        // Never before a time recorded ahead of it (Now shows so: [nowBlockedBy]; this holds should the clock go back).
        if (nowBlockedBy(f, step, at) == null) vm.updateFlight(step.into(f, at))
    }
    val body: @Composable (FlightActions?) -> Unit = { actions ->
        Scaffold(
            topBar = { ScreenTopBar(title = "Arctern") },
            contentWindowInsets = WindowInsets(0),
        ) { pad ->
            Column(
                Modifier.fillMaxSize().padding(pad).verticalScroll(scroll).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (!loaded) return@Column // a moment, while the flights are read
                view.top?.let { f ->
                    TopCard(
                        f, notes[f.id], view.topOnTheWay, now,
                        onOpen = { detailId = f.id },
                        onEdit = { editing = it },
                        onStamp = { stamp(f, it) },
                        onEstimate = { estimating = f.id },
                    )
                }
                val landed = view.landed
                if (landed != null && actions != null) {
                    LandedCard(
                        landed,
                        onOpen = { detailId = landed.id },
                        onEdit = { editing = it },
                        onAttach = actions.attach,
                        onUpdate = actions.updateOnline,
                        onDismiss = { DashboardNotes.set(context, landed.id, (notes[landed.id] ?: FlightNote()).copy(dismissed = true)) },
                    )
                }
                if (view.coming.isNotEmpty()) {
                    SectionHeader("Also this week")
                    view.coming.forEach { f -> ComingRow(f, notes[f.id], now) { detailId = f.id } }
                }
                if (view.top == null && landed == null) {
                    PanelCard {
                        Text("No flights coming up", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Upcoming flights added in My Flights show here.",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                MyPassports(years, onOpen = { passport = it ?: ALL_TIME }, onMore = { passportsGrid.requestScrollToItem(0); passports = true })
            }
        }
    }
    val landed = view.landed
    if (landed != null) FlightActionsHost(landed, vm) { body(it) } else body(null)

    editing?.let { e ->
        val f = flights.firstOrNull { it.id == e.flightId }
        when {
            f == null -> {}
            e is FieldEdit -> FieldSheet(f, e.field, onSave = { vm.updateFlight(it) }, onDismiss = { editing = null })
            e is TimeEdit -> StepTimeSheet(f, e.step, notes[f.id], onSave = { vm.updateFlight(it) }, onDismiss = { editing = null })
        }
    }
    estimating?.let { id ->
        val f = flights.firstOrNull { it.id == id }
        if (f != null) EstimateSheet(f, notes[id], onSave = { DashboardNotes.set(context, id, it) }, onDismiss = { estimating = null })
    }
}

private const val MINUTE = 60_000L
private const val DAY = 24 * 60 * MINUTE

/** How long an Undo of a deletion waits for the flight to be back before it gives up putting back its note. */
private const val NOTE_BACK_WAIT_MS = 10_000L

/**
 * [undo] of deleting flight [id] from the Dashboard, then its [note] put back ([restore]) once the flight is in [flights]
 * again: put back sooner, the notes' pruning would drop it while the list still lacks the flight. An Undo that came too
 * late (another change since) brings back neither: after [wait] the note is given up.
 */
internal fun withNoteBack(
    undo: Undo, id: String, note: FlightNote, flights: Flow<List<Flight>>, wait: Long = NOTE_BACK_WAIT_MS, restore: (FlightNote) -> Unit,
): Undo = {
    undo()
    if (withTimeoutOrNull(wait) { flights.first { list -> list.any { it.id == id } } } != null) restore(note)
}

/** A detail of a flight to fill in or change from the Dashboard: one of its fields, or one of its four times. */
private sealed interface Edit { val flightId: String }
private data class FieldEdit(override val flightId: String, val field: Field) : Edit
private data class TimeEdit(override val flightId: String, val step: Step) : Edit

/** The details the Dashboard offers to fill in, each with its longest value and how its chip reads once filled. */
private enum class Field(val label: String, val maxLength: Int, val chip: (String) -> String) {
    TERMINAL("Terminal", 20, { "Terminal $it" }),
    GATE("Gate", 12, { "Gate $it" }),
    SEAT("Seat", 12, { "Seat $it" }),
    AIRCRAFT("Registration", 10, { "Registration $it" }),
    BOOKING("Booking reference", 12, { "Booking $it" }),
    RUNWAY("Runway", 12, { "Runway $it" }),
    ARRIVAL_TERMINAL("Arrival terminal", 20, { "Arrival terminal $it" }),
    ARRIVAL_GATE("Arrival gate", 12, { "Arrival gate $it" }),
    BELT("Baggage belt", 12, { "Belt $it" }),
    LANDING_RUNWAY("Landing runway", 12, { "Landed on $it" });

    /**
     * [text] as it can be typed: a registration only letters A–Z, digits and "-" ([registrationTyped]), a booking reference
     * letters of any alphabet too ([bookingTyped]), in capitals; none longer than [maxLength].
     */
    fun typed(text: String): String = when (this) {
        AIRCRAFT -> registrationTyped(text)
        BOOKING -> bookingTyped(text)
        else -> text
    }.take(maxLength)

    fun value(f: Flight): String = when (this) {
        TERMINAL -> f.depTerminal
        GATE -> f.depGate
        SEAT -> f.seatNumber
        AIRCRAFT -> f.registration
        BOOKING -> f.bookingReference
        RUNWAY -> f.depRunway
        ARRIVAL_TERMINAL -> f.arrTerminal
        ARRIVAL_GATE -> f.arrGate
        BELT -> f.baggageBelt
        LANDING_RUNWAY -> f.arrRunway
    }

    /** [f] with [text] as this detail: seats, registrations, booking references, gates and runways in capitals. */
    fun into(f: Flight, text: String): Flight {
        val v = text.trim()
        return when (this) {
            TERMINAL -> f.copy(depTerminal = v)
            GATE -> f.copy(depGate = v.uppercase())
            SEAT -> f.copy(seatNumber = v.uppercase())
            AIRCRAFT -> f.copy(registration = v.uppercase())
            BOOKING -> f.copy(bookingReference = v.uppercase())
            RUNWAY -> f.copy(depRunway = v.uppercase())
            ARRIVAL_TERMINAL -> f.copy(arrTerminal = v)
            ARRIVAL_GATE -> f.copy(arrGate = v.uppercase())
            BELT -> f.copy(baggageBelt = v)
            LANDING_RUNWAY -> f.copy(arrRunway = v.uppercase())
        }
    }
}

/** [text] with only what a registration holds: letters A–Z, digits and "-", in capitals, as the Dashboard takes it. */
internal fun registrationTyped(text: String): String = text.filter { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '-' }.uppercase()

/**
 * [text] with only what a booking reference holds: letters of any alphabet (Russia's Sirena system gives Cyrillic ones),
 * digits and "-", in capitals. The Dashboard's field and the flight form's take what is typed through it.
 */
internal fun bookingTyped(text: String): String = text.filter { it.isLetter() || it in '0'..'9' || it == '-' }.uppercase()

/** A flight's four times, as they happen: stamped with Now, or typed. */
private enum class Step(val label: String, val departing: Boolean) {
    LEFT("Left the gate", true),
    TOOK_OFF("Took off", true),
    LANDED("Landed", false),
    AT_GATE("At the gate", false);

    fun time(f: Flight): Long? = when (this) {
        LEFT -> f.actualDepUtc
        TOOK_OFF -> f.takeoffUtc
        LANDED -> f.landingUtc
        AT_GATE -> f.actualArrUtc
    }

    /** [f] with [t] as this time (null: none), its local clock waiting for a zone cleared. */
    fun into(f: Flight, t: Long?): Flight = when (this) {
        LEFT -> f.copy(actualDepUtc = t, actualDepLocal = null)
        TOOK_OFF -> f.copy(takeoffUtc = t, takeoffLocal = null)
        LANDED -> f.copy(landingUtc = t, landingLocal = null)
        AT_GATE -> f.copy(actualArrUtc = t, actualArrLocal = null)
    }

    /** The UTC offset of the airport where it happens ([offsetOf]). */
    fun offset(f: Flight): Int? = offsetOf(f, departing)

    /**
     * When it was expected, to place a typed time on the right day: as the Dashboard expects it, or for a flight with only a
     * date ([DashboardNotes.timed]) the middle of that date at the airport, so a time typed falls on it.
     */
    fun expected(f: Flight, n: FlightNote?): Long {
        val leaves = if (DashboardNotes.timed(f, n)) DashboardNotes.departs(f, n) else middayOf(f, departing)
        return if (departing) leaves else DashboardNotes.arrives(f, n) ?: leaves
    }
}

/**
 * The UTC offset of [f]'s departure ([departing]) or arrival airport: the one stored with the flight, else (none is stored
 * without a time at that airport) its time zone's at noon on the flight date, from the reference data, as the flight form
 * takes it; null when unknown.
 */
private fun offsetOf(f: Flight, departing: Boolean): Int? =
    (if (departing) f.depUtcOffset else f.arrUtcOffset)
        ?: FlightTimes.zoneFor(f, departing)?.rules?.getOffset(java.time.Instant.ofEpochMilli(f.flightDate + DAY / 2))?.totalSeconds?.div(60)

/** Noon on [f]'s date on its departure ([departing]) or arrival airport's clock. */
private fun middayOf(f: Flight, departing: Boolean): Long = f.flightDate + DAY / 2 - (offsetOf(f, departing) ?: 0) * MINUTE

/** The step to stamp next: the one after the last stamped. */
private fun nextStep(f: Flight): Step? = Step.entries.getOrNull((Step.entries.lastOrNull { it.time(f) != null }?.ordinal ?: -1) + 1)

/**
 * The step recorded ahead of [step] at a time later than [at] (the minute now, seconds dropped): one with seconds in this
 * very minute, or typed ahead; for a landing, also a takeoff in this minute ([strictlyAfter]). Now on [step] would put it
 * out of order; null when Now can stamp it.
 */
private fun nowBlockedBy(f: Flight, step: Step, at: Long): Step? =
    Step.entries.take(step.ordinal).lastOrNull { s -> s.time(f)?.let { it > at || (strictlyAfter(s, step) && landsTooSoon(it, at)) } == true }

/**
 * Whether [later] must be in a later minute than [earlier] ([landsTooSoon]): a landing after its takeoff; other steps may
 * share a minute (a gate time may round to the runway's).
 */
private fun strictlyAfter(earlier: Step, later: Step): Boolean = earlier == Step.TOOK_OFF && later == Step.LANDED

/**
 * Whether a landing at [landing] is out of order after a takeoff at [takeoff]: in the takeoff's minute or before it, which
 * the data check counts as out of order too.
 */
internal fun landsTooSoon(takeoff: Long, landing: Long): Boolean = Math.floorDiv(landing, MINUTE) <= Math.floorDiv(takeoff, MINUTE)

/**
 * [instant] on the clock of the airport [offsetMinutes] from UTC, "+1" for each day after [f]'s flight date; on UTC's in
 * UTC mode or when its offset is unknown (then "09:55 UTC" in local mode).
 */
private fun clockAt(instant: Long, offsetMinutes: Int?, f: Flight): String {
    val utc = Units.time == TimeMode.UTC || offsetMinutes == null
    val offset = if (utc) 0 else offsetMinutes
    val days = (Math.floorDiv(instant + (offset ?: 0) * MINUTE, DAY) - Math.floorDiv(f.flightDate, DAY)).toInt()
    val m = DashboardNotes.minutesOfDay(instant, offset)
    val text = Format.clock(FlightTimes.Clock(m / 60, m % 60, days, utc, offsetMinutes))
    return if (utc && Units.time != TimeMode.UTC) "$text UTC" else text
}

/** "EX101 · Example Air": a codeshare flight with the airline Settings → Flight card picks, as on My Flights' cards. */
internal fun flightLine(f: Flight): String = CardSettings.shown(f).let { s ->
    listOf(s.flightNumber, AirlineNames.short(s.airlineName.ifEmpty { s.airlineIata })).filter { it.isNotBlank() }.joinToString(" · ")
}

private fun code(f: Flight, departing: Boolean): String =
    if (departing) Format.code(f.departureIata, f.departureIcao) else Format.code(f.arrivalIata, f.arrivalIcao)

/** [passport]'s value for the all-time passport (a year's is the year). */
private const val ALL_TIME = 0

/** The card on top: the colors of the passport's look (navy, white type). */
private class HeroColors(val background: Color, val muted: Color, val line: Color)

@Composable
private fun heroColors(): HeroColors =
    if (isAppInDarkTheme()) HeroColors(Color(0xFF12305A), Color(0xFFBFD6E6), Color(0xFF5F86A6))
    else HeroColors(Color(0xFF0B3A5B), Color(0xFFBFD6E6), Color(0xFF5F86A6))

/**
 * The flight on top: how long until it leaves (or, [onTheWay], lands), when it's expected to leave (changed with
 * [onEstimate]), its route, its details as chips to fill in, and from an hour before it leaves its four times to stamp.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TopCard(
    f: Flight,
    note: FlightNote?,
    onTheWay: Boolean,
    now: Long,
    onOpen: () -> Unit,
    onEdit: (Edit) -> Unit,
    onStamp: (Step) -> Unit,
    onEstimate: () -> Unit,
) {
    val c = heroColors()
    val departs = DashboardNotes.departs(f, note)
    val arrives = DashboardNotes.arrives(f, note)
    // Without a time it leaves (only a date), no clock is made up for it: its date, its countdown in days.
    val timed = DashboardNotes.timed(f, note)
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.background).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClickLabel = "Open the flight", onClick = onOpen),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // On white, so a dark logo shows on the navy card; drawn as on a light page (the icon judges its colors by the
            // theme), so a dark theme doesn't turn a navy logo light on the white tile.
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(Color.White), contentAlignment = Alignment.Center) {
                ArcternTheme(dark = false) { AirlineIcon(CardSettings.shown(f), size = 30.dp) }
            }
            Column(Modifier.weight(1f)) {
                Text(if (onTheWay) "ON THE WAY" else "NEXT FLIGHT", color = c.muted, fontSize = 12.sp, letterSpacing = 1.5.sp)
                Text(
                    listOf(flightLine(f), Format.dateShort(f.flightDate)).filter { it.isNotBlank() }.joinToString(" · "),
                    color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Color.White)
        }
        if (onTheWay) {
            Column {
                // The time left is to the gate, so not "Lands in".
                Text(if (f.landingUtc != null) "At the gate in" else "Arrives in", color = c.muted, fontSize = 13.sp)
                Text(
                    arrives?.let { Format.duration(((it - now) / MINUTE).toInt().coerceAtLeast(1)) } ?: "—",
                    color = Color.White, fontSize = 40.sp, fontWeight = FontWeight.Bold,
                )
            }
            Progress(f, departs, arrives, DashboardNotes.progress(f, note, now), c)
        } else {
            Text(
                countdownTo(f, departs, now, timed).removePrefix("In "),
                color = Color.White, fontSize = 40.sp, fontWeight = FontWeight.Bold,
            )
            Departs(f, note, departs.takeIf { timed }, c, onEstimate)
            Route(f, departs.takeIf { timed }, arrives, c)
        }
        val fields = when {
            // Once landed, the landing runway; the departure's gate and runway are past.
            onTheWay && f.landingUtc != null -> listOf(Field.SEAT, Field.LANDING_RUNWAY)
            onTheWay -> listOf(Field.GATE, Field.SEAT, Field.RUNWAY)
            else -> listOf(Field.TERMINAL, Field.GATE, Field.SEAT, Field.AIRCRAFT, Field.BOOKING)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            fields.forEach { field -> HeroChip(field, field.value(f)) { onEdit(FieldEdit(f.id, field)) } }
        }
        if (DashboardNotes.stepsShown(f, note, now)) Steps(f, now, c, onStamp = onStamp, onEdit = { onEdit(TimeEdit(f.id, it)) })
    }
}

/**
 * "Departs 15:20 · 1 h 30 m late", with Change for the estimated departure; "Departs Sat, Jan 2" when no time tells when
 * it leaves ([departs] null).
 */
@Composable
private fun Departs(f: Flight, note: FlightNote?, departs: Long?, c: HeroColors, onEstimate: () -> Unit) {
    val planned = f.depUtc
    val shift = if (note?.departs != null && planned != null) ((note.departs - planned) / MINUTE).toInt() else 0
    val late = shift != 0
    val tint = if (late) Color(0xFFFDE68A) else c.muted
    val text = when {
        departs == null -> "Departs " + Format.dateShort(f.depLocalDate ?: f.flightDate)
        late -> "Departs ${clockAt(departs, offsetOf(f, true), f)} · " + Format.delay(shift)
        // A time only the user gave, with none planned: expected, not "as planned".
        planned == null && note?.departs != null -> "Departs ${clockAt(departs, offsetOf(f, true), f)} · expected"
        else -> "Departs ${clockAt(departs, offsetOf(f, true), f)} · as planned"
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Icons.Outlined.Schedule, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
        Text(text, Modifier.weight(1f), color = tint, fontSize = 14.sp)
        OutlinedButton(onClick = onEstimate, modifier = Modifier.heightIn(min = 36.dp)) { Text("Change", color = Color.White) }
    }
}

/** "JFK 15:20 ---✈--- LAX 18:45", the times as expected; only the codes where no time tells ([departs], [arrives] null). */
@Composable
private fun Route(f: Flight, departs: Long?, arrives: Long?, c: HeroColors) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            code(f, true) + (departs?.let { " " + clockAt(it, offsetOf(f, true), f) } ?: ""),
            color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold,
        )
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            DashedLine(c.line, Modifier.weight(1f))
            Icon(Icons.Filled.Flight, contentDescription = null, tint = c.muted, modifier = Modifier.size(18.dp).rotate(90f))
            DashedLine(c.line, Modifier.weight(1f))
        }
        Text(
            code(f, false) + (arrives?.let { " " + clockAt(it, offsetOf(f, false), f) } ?: ""),
            color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold,
        )
    }
}

/**
 * How far along a flight on the way is ([share], [DashboardNotes.progress]: all the way once landed), with when it left and
 * when it's expected at the gate.
 */
@Composable
private fun Progress(f: Flight, departs: Long, arrives: Long?, share: Float, c: HeroColors) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(code(f, true), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Box(Modifier.weight(1f).height(22.dp), contentAlignment = Alignment.CenterStart) {
                Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(Color.White.copy(alpha = 0.2f)))
                Box(Modifier.fillMaxWidth(share).height(6.dp).clip(RoundedCornerShape(3.dp)).background(Color(0xFF99F6E4)))
            }
            Text(code(f, false), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        }
        val left = f.landingUtc?.let { "Landed " + clockAt(it, offsetOf(f, false), f) }
            ?: f.takeoffUtc?.let { "Took off " + clockAt(it, offsetOf(f, true), f) } ?: "Left " + clockAt(departs, offsetOf(f, true), f)
        Row(Modifier.fillMaxWidth()) {
            Text(left, Modifier.weight(1f), color = c.muted, fontSize = 12.5.sp)
            arrives?.let { Text("Expected at the gate " + clockAt(it, offsetOf(f, false), f), color = c.muted, fontSize = 12.5.sp) }
        }
    }
}

/** A detail on the card on top: its value to change, or, dashed, to add. */
@Composable
private fun HeroChip(field: Field, value: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    val base = Modifier.heightIn(min = 36.dp).clip(shape)
    Row(
        (if (value.isEmpty()) base.border(1.5.dp, Color.White.copy(alpha = 0.55f), shape) else base.background(Color.White.copy(alpha = 0.14f)))
            .clickable(onClickLabel = if (value.isEmpty()) "Add ${field.label.lowercase()}" else "Change ${field.label.lowercase()}", onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (value.isEmpty()) Icon(Icons.Filled.Add, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
        Text(if (value.isEmpty()) field.label else field.chip(value), color = Color.White, fontSize = 13.sp)
    }
}

/**
 * Left the gate · Took off · Landed · At the gate: the time when stamped (a tap changes it), Now on the next one, unless
 * the minute [now] would put it before a time recorded ahead of it, or a landing in its takeoff's minute ([nowBlockedBy]):
 * then "—" to type it, and a line says why.
 */
@Composable
private fun Steps(f: Flight, now: Long, c: HeroColors, onStamp: (Step) -> Unit, onEdit: (Step) -> Unit) {
    val next = nextStep(f)
    // The real minute, not the Dashboard's once-a-minute clock, which can lag a stamp just made (Now would hide for a minute).
    val nowMinute = Math.floorDiv(maxOf(now, System.currentTimeMillis()), MINUTE) * MINUTE
    val blockedBy = next?.let { nowBlockedBy(f, it, nowMinute) }
    Column {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.18f)))
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Step.entries.forEach { step ->
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(step.label, color = c.muted, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val t = step.time(f)
                    when {
                        t != null -> Row(
                            Modifier.heightIn(min = 36.dp).clickable(onClickLabel = "Change the time") { onEdit(step) },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                            Text(clockAt(t, step.offset(f), f), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        }
                        step == next && blockedBy == null -> Text(
                            "Now",
                            Modifier.clip(RoundedCornerShape(18.dp)).background(Color.White).clickable(onClickLabel = "${step.label} now") { onStamp(step) }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            color = c.background, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                        )
                        else -> Text(
                            "—", Modifier.heightIn(min = 36.dp).clickable(onClickLabel = "Add the time") { onEdit(step) }.padding(top = 6.dp),
                            color = c.muted, fontSize = 16.sp,
                        )
                    }
                }
            }
        }
        blockedBy?.let { b ->
            val t = b.time(f)!!
            Spacer(Modifier.height(8.dp))
            Text(
                "Now would be ${if (t > nowMinute) "before" else "in the same minute as"} ${b.label} ${clockAt(t, b.offset(f), f)}.",
                color = c.muted, fontSize = 12.5.sp,
            )
        }
    }
}

/**
 * The flight just taken, while its record can be finished: its four times, its gates, belt and runway as chips, a
 * track to attach (while it has none), Flightera's update ([onUpdate], when on), and ✕ to put the card away.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LandedCard(
    f: Flight,
    onOpen: () -> Unit,
    onEdit: (Edit) -> Unit,
    onAttach: () -> Unit,
    onUpdate: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    PanelCard {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable(onClickLabel = "Open the flight", onClick = onOpen),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    // A codeshare flight as Settings → Flight card picks, as on My Flights' cards.
                    val shown = CardSettings.shown(f)
                    AirlineIcon(shown, size = 32.dp)
                    Column {
                        Text("JUST LANDED", color = colors.onSurfaceVariant, fontSize = 12.sp, letterSpacing = 1.5.sp)
                        Text(
                            listOf(shown.flightNumber, "${code(f, true)} → ${code(f, false)}").filter { it.isNotBlank() }.joinToString(" · "),
                            fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, contentDescription = "Done with this flight") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Step.entries.forEach { step ->
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(step.label, color = colors.onSurfaceVariant, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val t = step.time(f)
                        if (t != null) {
                            Row(
                                Modifier.heightIn(min = 36.dp).clickable(onClickLabel = "Change the time") { onEdit(TimeEdit(f.id, step)) },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(14.dp))
                                Text(clockAt(t, step.offset(f), f), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            }
                        } else {
                            AddChip("Time", "Add the time: ${step.label.lowercase()}") { onEdit(TimeEdit(f.id, step)) }
                        }
                    }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(Field.ARRIVAL_TERMINAL, Field.ARRIVAL_GATE, Field.BELT, Field.LANDING_RUNWAY).forEach { field ->
                    val v = field.value(f)
                    if (v.isEmpty()) AddChip(field.label, "Add ${field.label.lowercase()}") { onEdit(FieldEdit(f.id, field)) }
                    else Text(
                        field.chip(v),
                        Modifier.heightIn(min = 36.dp).clip(RoundedCornerShape(16.dp)).background(colors.surfaceVariant)
                            .clickable(onClickLabel = "Change ${field.label.lowercase()}") { onEdit(FieldEdit(f.id, field)) }
                            .wrapContentHeight(Alignment.CenterVertically).padding(horizontal = 12.dp),
                        fontSize = 13.sp,
                    )
                }
            }
            // A track only while it has none, told as the details tell it (by its distance along it); one attached is
            // replaced there. No row when there is nothing to offer.
            val attach = f.trackDistance == null
            if (attach || onUpdate != null) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (attach) OutlinedButton(onClick = onAttach) { Text("Attach a track") }
                    onUpdate?.let { OutlinedButton(onClick = it) { Text("Update from Flightera") } }
                }
            }
        }
    }
}

/** A dashed "+ Gate" to add a detail. */
@Composable
private fun AddChip(text: String, description: String, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier.heightIn(min = 36.dp).clip(shape).border(1.5.dp, colors.outline, shape)
            .clickable(onClickLabel = description, onClick = onClick).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(Icons.Filled.Add, contentDescription = null, tint = colors.primary, modifier = Modifier.size(16.dp))
        Text(text, color = colors.primary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

/** Another flight leaving this week: its day, route, flight and times, and how long until it leaves. */
@Composable
private fun ComingRow(f: Flight, note: FlightNote?, now: Long, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val departs = DashboardNotes.departs(f, note)
    val arrives = DashboardNotes.arrives(f, note)
    val timed = DashboardNotes.timed(f, note)
    // Only a date: no departure time is made up (its day is on the left), the arrival only when one is expected.
    val times = when {
        timed -> clockAt(departs, offsetOf(f, true), f) + (arrives?.let { " – " + clockAt(it, offsetOf(f, false), f) } ?: "")
        else -> arrives?.let { "arrives " + clockAt(it, offsetOf(f, false), f) }
    }
    PanelCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.width(48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(Format.weekdayShort(f.flightDate), color = colors.onSurfaceVariant, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp)
                Text(Format.dayOfMonth(f.flightDate), fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }
            Column(Modifier.weight(1f)) {
                Text("${code(f, true)} → ${code(f, false)}", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                // A codeshare flight's number as Settings → Flight card picks, as on My Flights' cards.
                val line = listOfNotNull(CardSettings.shown(f).flightNumber.takeIf { it.isNotBlank() }, times).joinToString(" · ")
                if (line.isNotEmpty()) Text(line, color = colors.onSurfaceVariant, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(
                countdownTo(f, departs, now, timed),
                Modifier.clip(RoundedCornerShape(50)).background(colors.secondaryContainer).padding(horizontal = 10.dp, vertical = 4.dp),
                color = colors.onSecondaryContainer, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium, maxLines = 1,
            )
        }
    }
}

/**
 * A sheet for one quick change on the Dashboard: [title], [subtitle], then [content], whose buttons call `close`; the sheet
 * slides away, then [onDismiss]. Open all the way: one Back closes it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QuickSheet(title: String, subtitle: String, onDismiss: () -> Unit, content: @Composable ColumnScope.(close: () -> Unit) -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val close: () -> Unit = { scope.launch { state.hide() }.invokeOnCompletion { onDismiss() } }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state) {
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Column {
                Text(title, style = MaterialTheme.typography.titleLarge)
                if (subtitle.isNotEmpty()) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            content(close)
        }
    }
}

/** A sheet's buttons: [extra] at the start (Clear, Back to planned), then Cancel and the main one. */
@Composable
private fun SheetButtons(confirm: String, onConfirm: () -> Unit, enabled: Boolean = true, onCancel: (() -> Unit)? = null, extra: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        extra?.invoke()
        Spacer(Modifier.weight(1f))
        onCancel?.let { TextButton(onClick = it) { Text("Cancel") } }
        Button(onClick = onConfirm, enabled = enabled) { Text(confirm) }
    }
}

/**
 * A time typed on the Dashboard as minutes after midnight: "17:22", "1722", "17.22" ([parseClock]), or on a 12-hour clock
 * "5:22 PM", "5:22pm", "5 p.m."; null when it isn't one.
 */
internal fun parseTypedClock(text: String): Int? {
    val t = text.replace('\u00A0', ' ').trim()
    val half = Regex("""^(.*?)\s*([AaPp])\.?\s*[Mm]\.?$""").find(t) ?: return parseClock(t)
    val (clock, ap) = half.destructured
    val hm = Regex("""^(\d{1,2})(?:\s*[:.h]?\s*(\d{2}))?$""").find(clock.trim()) ?: return null
    val h = hm.groupValues[1].toInt()
    val min = hm.groupValues[2].ifEmpty { "0" }.toInt()
    if (h !in 1..12 || min !in 0..59) return null
    return (h % 12 + if (ap.equals("p", ignoreCase = true)) 12 else 0) * 60 + min
}

/** A typed time's text to start from: [instant] on the clock [offsetMinutes] from UTC, as the user writes times. */
private fun clockField(instant: Long, offsetMinutes: Int?): String =
    DashboardNotes.minutesOfDay(instant, offsetMinutes).let { Format.time(it / 60, it % 60).replace('\u00A0', ' ') }

/** The clock times are typed on: the airport's, UTC's in UTC mode or when its offset is unknown. */
private fun typingOffset(offsetMinutes: Int?): Int? = if (Units.time == TimeMode.UTC) 0 else offsetMinutes

/** "local time at LHR", or "UTC" (in UTC mode, or when the airport's time zone isn't known). */
private fun clockNote(f: Flight, departing: Boolean): String {
    val offset = offsetOf(f, departing)
    return when {
        Units.time == TimeMode.UTC -> "UTC"
        offset == null -> "UTC: ${code(f, departing)}'s time zone isn't known"
        else -> "local time at ${code(f, departing)}"
    }
}

/** A field for a time typed as the user writes times ("17:22", "1722", "5:22 PM"), focused with its text selected. */
@Composable
private fun TimeField(label: String, value: TextFieldValue, onValue: (TextFieldValue) -> Unit, modifier: Modifier, onDone: () -> Unit, focus: FocusRequester? = null) {
    OutlinedTextField(
        value = value, onValueChange = onValue, singleLine = true, label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        isError = value.text.isNotBlank() && parseTypedClock(value.text) == null,
        textStyle = MaterialTheme.typography.headlineSmall,
        // Digits are enough on a 24-hour clock ("1722"); a 12-hour one needs AM or PM.
        keyboardOptions = KeyboardOptions(keyboardType = if (Format.uses24Hour()) KeyboardType.Number else KeyboardType.Text, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        modifier = modifier.then(if (focus != null) Modifier.focusRequester(focus) else Modifier),
    )
}

/** One detail of [f] to type in or change, saved with [onSave] (Save, or Done on the keyboard). */
@Composable
private fun FieldSheet(f: Flight, field: Field, onSave: (Flight) -> Unit, onDismiss: () -> Unit) {
    // Its value selected, so typing replaces it.
    var text by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(field.value(f).let { TextFieldValue(it, TextRange(0, it.length)) })
    }
    val focus = remember { FocusRequester() }
    val subtitle = listOf(flightLine(f), "${code(f, true)} → ${code(f, false)}").filter { it.isNotBlank() }.joinToString(" · ")
    QuickSheet(field.label, subtitle, onDismiss) { close ->
        val save = { onSave(field.into(f, text.text)); close() }
        OutlinedTextField(
            value = text,
            onValueChange = { v ->
                // What can't be typed in it is left out ([Field.typed]); the cursor stays after what was typed.
                val t = field.typed(v.text)
                text = if (t == v.text) v else v.copy(text = t, selection = TextRange((v.selection.end - (v.text.length - t.length)).coerceIn(0, t.length)))
            },
            singleLine = true, label = { Text(field.label) },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { save() }),
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
        )
        LaunchedEffect(Unit) { focus.requestFocus() }
        SheetButtons("Save", save, onCancel = close)
    }
}

/**
 * One of [f]'s four times, typed on its airport's clock and taken on the day nearest when it was expected (the day before
 * or after can be picked), with the time before it for a check; Clear removes it.
 */
@Composable
private fun StepTimeSheet(f: Flight, step: Step, note: FlightNote?, onSave: (Flight) -> Unit, onDismiss: () -> Unit) {
    val offset = typingOffset(step.offset(f))
    // Its time, else the one expected; none for a flight with only a date, whose noon only places a time typed on its day.
    val shown = remember {
        step.time(f) ?: when {
            DashboardNotes.timed(f, note) -> step.expected(f, note)
            step.departing -> null
            else -> DashboardNotes.arrives(f, note)
        }
    }
    val near = remember { shown ?: step.expected(f, note) }
    var text by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(shown?.let { clockField(it, offset) }.orEmpty().let { TextFieldValue(it, TextRange(0, it.length)) })
    }
    var shift by rememberSaveable { mutableIntStateOf(0) } // days from the nearest
    val minutes = parseTypedClock(text.text)
    val base = minutes?.let { DashboardNotes.nearest(it, offset, near) }
    val at = base?.plus(shift * DAY)
    val before = Step.entries.take(step.ordinal).lastOrNull { it.time(f) != null }?.let { b -> b to b.time(f)!! }
    val after = Step.entries.drop(step.ordinal + 1).firstOrNull { it.time(f) != null }?.let { a -> a to a.time(f)!! }
    // A time that has happened (a minute's grace for a clock behind), typed or by the date picked; and the four times
    // keep their order: none before the one recorded ahead of it, none after the one recorded behind it, and a landing in
    // a later minute than its takeoff ([strictlyAfter]).
    val outOfOrder = when {
        at == null -> null
        at - System.currentTimeMillis() > MINUTE -> "Can't be later than now."
        before != null && at < before.second -> "Can't be before ${before.first.label} ${clockAt(before.second, before.first.offset(f), f)}."
        before != null && strictlyAfter(before.first, step) && landsTooSoon(before.second, at) ->
            "Can't be at or before ${before.first.label} ${clockAt(before.second, before.first.offset(f), f)}."
        after != null && at > after.second -> "Can't be after ${after.first.label} ${clockAt(after.second, after.first.offset(f), f)}."
        after != null && strictlyAfter(step, after.first) && landsTooSoon(at, after.second) ->
            "Can't be at or after ${after.first.label} ${clockAt(after.second, after.first.offset(f), f)}."
        else -> null
    }
    val focus = remember { FocusRequester() }
    val place = if (step.departing) f.departureCity.ifBlank { code(f, true) } else f.arrivalCity.ifBlank { code(f, false) }
    val title = when (step) {
        Step.LEFT -> "Left the gate in $place"
        Step.TOOK_OFF -> "Took off from $place"
        Step.LANDED -> "Landed in $place"
        Step.AT_GATE -> "At the gate in $place"
    }
    QuickSheet(title, listOf(CardSettings.shown(f).flightNumber, clockNote(f, step.departing)).filter { it.isNotBlank() }.joinToString(" · "), onDismiss) { close ->
        val save = { if (at != null && outOfOrder == null) { onSave(step.into(f, at)); close() } }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TimeField("Time", text, { text = it }, Modifier.weight(1f), onDone = save, focus = focus)
            DayField(base ?: near, offset, shift, { shift = it }, Modifier.weight(1.4f))
        }
        LaunchedEffect(Unit) { focus.requestFocus() }
        // The last time before it and how long between, to see a typo at once: "Landed 17:09 · 13 m taxiing".
        val context = when {
            before != null -> {
                val (b, t) = before
                // Between the minutes the two clocks show (a recorded time may have seconds).
                val gap = at?.let { Math.floorDiv(it, MINUTE) - Math.floorDiv(t, MINUTE) }?.takeIf { it >= 0 }
                val doing = when {
                    b.ordinal != step.ordinal - 1 -> "later"
                    step == Step.LANDED -> "in the air"
                    else -> "taxiing"
                }
                "${b.label} ${clockAt(t, b.offset(f), f)}" + (gap?.let { " · ${if (it == 0L) "0${Format.UNIT_SPACE}m" else Format.duration(it.toInt())} $doing" } ?: "")
            }
            step == Step.LEFT -> f.depUtc?.let { "Planned ${clockAt(it, offsetOf(f, true), f)}" }
            else -> DashboardNotes.arrives(f, note)?.let { "Expected at the gate ${clockAt(it, offsetOf(f, false), f)}" }
        }
        context?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        outOfOrder?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
        SheetButtons(
            "Save", save, enabled = at != null && outOfOrder == null, onCancel = close,
            extra = if (step.time(f) == null) null else { { TextButton(onClick = { onSave(step.into(f, null)); close() }) { Text("Clear") } } },
        )
    }
}

/** The day of a typed time: the one nearest when it was expected ([base]), or the day before or after it. */
@Composable
private fun DayField(base: Long, offsetMinutes: Int?, shift: Int, onShift: (Int) -> Unit, modifier: Modifier) {
    val day = localDay(base, offsetMinutes)
    DateMenu(day + shift, (day - 1..day + 1).toList(), { onShift((it - day).toInt()) }, modifier)
}

/** [instant]'s day on the clock [offsetMinutes] from UTC, as days since 1970. */
internal fun localDay(instant: Long, offsetMinutes: Int?): Long = Math.floorDiv(instant + (offsetMinutes ?: 0) * MINUTE, DAY)

/** [instant]'s time of day on the clock [offsetMinutes] from UTC, on [day] instead. */
internal fun onDay(instant: Long, offsetMinutes: Int?, day: Long): Long =
    day * DAY + DashboardNotes.minutesOfDay(instant, offsetMinutes) * MINUTE - (offsetMinutes ?: 0) * MINUTE

/** A date picked from [days] (days since 1970, on the airport's clock), [selected] shown. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateMenu(selected: Long, days: List<Long>, onPick: (Long) -> Unit, modifier: Modifier) {
    var open by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(open, { open = it }, modifier) {
        OutlinedTextField(
            value = Format.dateShort(selected * DAY), onValueChange = {}, readOnly = true, singleLine = true, label = { Text("Date") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
            modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth(),
        )
        ExposedDropdownMenu(open, { open = false }) {
            days.forEach { d -> DropdownMenuItem(text = { Text(Format.dateShort(d * DAY)) }, onClick = { onPick(d); open = false }) }
        }
    }
}

/**
 * The days an estimate can fall on: from the day before [planned]'s to [DELAY_DAYS] after it, and [current]'s when
 * outside them (on the clock [offsetMinutes] from UTC).
 */
internal fun estimateDays(planned: Long, current: Long, offsetMinutes: Int?): List<Long> {
    val p = localDay(planned, offsetMinutes)
    val c = localDay(current, offsetMinutes)
    return (minOf(p - 1, c)..maxOf(p + DELAY_DAYS, c)).toList()
}

/** How many days after the planned one an estimated time's date can be picked (a flight can be late by days). */
private const val DELAY_DAYS = 6

/**
 * The times the user expects for [f], kept on the Dashboard only ([DashboardNotes]): its departure (before it leaves),
 * which moves the arrival by as much, and its arrival. Quick steps move the departure; Back to planned forgets both.
 */
@Composable
private fun EstimateSheet(f: Flight, initial: FlightNote?, onSave: (FlightNote) -> Unit, onDismiss: () -> Unit) {
    var note by remember { mutableStateOf(initial ?: FlightNote()) }
    val left = f.actualDepUtc != null || f.takeoffUtc != null
    val depOffset = typingOffset(offsetOf(f, true))
    val arrOffset = typingOffset(offsetOf(f, false))
    // A flight with only a date ([DashboardNotes.timed]) starts with an empty departure (and an empty arrival unless one is
    // expected): no time is made up, and Done without typing saves none. A time typed for it falls on its date.
    fun timed() = DashboardNotes.timed(f, note)
    fun depText() = if (timed()) clockField(DashboardNotes.departs(f, note), depOffset) else ""
    fun arrText() = DashboardNotes.arrives(f, note)?.let { clockField(it, arrOffset) }.orEmpty()
    var dep by remember { mutableStateOf(depText().let { TextFieldValue(it, TextRange(0, it.length)) }) }
    var arr by remember { mutableStateOf(TextFieldValue(arrText())) }
    // A time typed is taken nearest the one before typing began: the digits typed on the way don't move it.
    var depNear by remember { mutableLongStateOf(if (timed()) DashboardNotes.departs(f, note) else middayOf(f, true)) }
    var arrNear by remember {
        mutableLongStateOf(DashboardNotes.arrives(f, note) ?: if (timed()) DashboardNotes.departs(f, note) else middayOf(f, false))
    }
    // The note as it was when typing in the departure began: each departure typed moves the arrival from it, so the digits
    // typed on the way ("130" before "1305") move nothing. Taken anew after a quick step, a date picked or an arrival set.
    var depFrom by remember { mutableStateOf<FlightNote?>(null) }
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    // Saved only as a time that can be: typed times readable, a set departure not already past (a flight that has left
    // is stamped, not estimated), the arrival after the departure (when a departure tells).
    val badText = (!left && dep.text.isNotBlank() && parseTypedClock(dep.text) == null) || (arr.text.isNotBlank() && parseTypedClock(arr.text) == null)
    val departs = DashboardNotes.departs(f, note)
    val problem = when {
        badText -> null // the field in red says it
        !left && note.departs != null && departs < System.currentTimeMillis() -> "That departure has already passed: pick another date."
        timed() && DashboardNotes.arrives(f, note)?.let { it <= departs } == true -> "It would arrive before it leaves."
        else -> null
    }
    val canSave = !badText && problem == null
    val planned = listOfNotNull(f.depUtc?.let { clockAt(it, offsetOf(f, true), f) }, f.arrUtc?.let { clockAt(it, offsetOf(f, false), f) }).joinToString(" → ")
    val times = if (Units.time == TimeMode.UTC) "UTC" else "local times"
    QuickSheet(
        "Estimated times",
        listOf(CardSettings.shown(f).flightNumber, if (planned.isEmpty()) "" else "planned $planned, $times").filter { it.isNotBlank() }.joinToString(" · "),
        onDismiss,
    ) { close ->
        val done = { if (canSave) { onSave(note); close() } }
        // Each time with its date: a typed time is taken on the nearest day, and another day can be picked.
        if (!left) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TimeField("Departs, ${code(f, true)}", dep, { v ->
                    val typed = v.text != dep.text // not the cursor moved
                    dep = v
                    if (typed) {
                        val from = depFrom ?: note
                        depFrom = from
                        parseTypedClock(v.text)?.let { m ->
                            note = DashboardNotes.withDeparture(f, from, DashboardNotes.nearest(m, depOffset, depNear))
                            arr = TextFieldValue(arrText())
                            arrNear = DashboardNotes.arrives(f, note) ?: DashboardNotes.departs(f, note)
                        }
                    }
                }, Modifier.weight(1f), onDone = done, focus = focus)
                // Without a departure yet (only a date), a day picked is where the time typed will fall.
                val at = if (timed()) DashboardNotes.departs(f, note) else depNear
                val plannedDeparture = if (DashboardNotes.timed(f, null)) DashboardNotes.departs(f, null) else middayOf(f, true)
                DateMenu(localDay(at, depOffset), estimateDays(plannedDeparture, at, depOffset), { d ->
                    if (timed()) {
                        note = DashboardNotes.withDeparture(f, note, onDay(at, depOffset, d))
                        depFrom = null
                        arr = TextFieldValue(arrText())
                        depNear = DashboardNotes.departs(f, note)
                        arrNear = DashboardNotes.arrives(f, note) ?: depNear
                    } else {
                        depNear = onDay(at, depOffset, d)
                    }
                }, Modifier.weight(1.4f))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TimeField("Arrives, ${code(f, false)}", arr, { v ->
                val typed = v.text != arr.text // not the cursor moved
                arr = v
                parseTypedClock(v.text)?.let { m ->
                    note = DashboardNotes.withArrival(note, DashboardNotes.nearest(m, arrOffset, arrNear))
                    if (typed) depFrom = null
                }
            }, Modifier.weight(1f), onDone = done, focus = if (left) focus else null)
            val at = DashboardNotes.arrives(f, note)
            if (at == null) {
                Spacer(Modifier.weight(1.4f))
            } else {
                val plannedArrival = DashboardNotes.arrives(f, null)
                    ?: if (DashboardNotes.timed(f, null)) DashboardNotes.departs(f, null) else middayOf(f, false)
                DateMenu(localDay(at, arrOffset), estimateDays(plannedArrival, at, arrOffset), { d ->
                    note = DashboardNotes.withArrival(note, onDay(at, arrOffset, d))
                    depFrom = null
                    arrNear = DashboardNotes.arrives(f, note) ?: arrNear
                }, Modifier.weight(1.4f))
            }
        }
        LaunchedEffect(Unit) { focus.requestFocus() }
        // Quick steps move a departure there is: none for a flight with only a date until one is typed.
        if (!left && timed()) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(15 to "+15 m", 30 to "+30 m", 60 to "+1 h", 120 to "+2 h").forEach { (m, label) ->
                    OutlinedButton(
                        onClick = {
                            note = DashboardNotes.withDeparture(f, note, DashboardNotes.departs(f, note) + m * MINUTE)
                            depFrom = null
                            // Selected, so a time typed next replaces it rather than going in front of it.
                            dep = depText().let { TextFieldValue(it, TextRange(0, it.length)) }
                            arr = TextFieldValue(arrText())
                            depNear = DashboardNotes.departs(f, note)
                            arrNear = DashboardNotes.arrives(f, note) ?: depNear
                            // The button doesn't stay looking picked: nothing keeps the focus after a step.
                            focusManager.clearFocus()
                        },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 0.dp),
                    ) { Text(label, maxLines = 1) }
                }
            }
        }
        Text(
            (if (left) "" else "A later departure moves the arrival by as much; the arrival can be set too. ") +
                "For the Dashboard only: the flight keeps its planned times.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // Its room kept while typing, so the sheet doesn't jump as a half-typed time comes and goes.
        Text(problem.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error, minLines = 2)
        SheetButtons(
            "Done", done, enabled = canSave,
            extra = { TextButton(onClick = { onSave(note.copy(departs = null, arrives = null)); close() }) { Text("Back to planned") } },
        )
    }
}
