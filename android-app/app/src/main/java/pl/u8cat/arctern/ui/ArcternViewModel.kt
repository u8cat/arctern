package pl.u8cat.arctern.ui

import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import androidx.compose.runtime.snapshotFlow
import androidx.core.content.edit
import androidx.core.graphics.scale
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import pl.u8cat.arctern.data.Aircraft
import pl.u8cat.arctern.data.AppDatabase
import pl.u8cat.arctern.data.DashboardNotes
import pl.u8cat.arctern.data.EditHistory
import pl.u8cat.arctern.data.Enricher
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightRepository
import pl.u8cat.arctern.data.FlightTimes
import pl.u8cat.arctern.data.FlightTrack
import pl.u8cat.arctern.data.ImportQueue
import pl.u8cat.arctern.data.Incoming
import pl.u8cat.arctern.data.LandTravel
import pl.u8cat.arctern.data.Payee
import pl.u8cat.arctern.data.PaymentBook
import pl.u8cat.arctern.data.PaymentMethod
import pl.u8cat.arctern.data.TrackPreview
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.data.RemovedFlights
import pl.u8cat.arctern.data.SeatMap
import pl.u8cat.arctern.data.SeatMapSummary
import pl.u8cat.arctern.ui.screens.MapPrefs
import pl.u8cat.arctern.ui.screens.FlightTrips
import pl.u8cat.arctern.ui.screens.listTrips
import pl.u8cat.arctern.util.AircraftLookup
import pl.u8cat.arctern.util.AirlineIcons
import pl.u8cat.arctern.util.Backup
import pl.u8cat.arctern.util.PassportSettings
import pl.u8cat.arctern.util.CardSettings
import pl.u8cat.arctern.util.Connections
import pl.u8cat.arctern.util.Csv
import pl.u8cat.arctern.util.FlightFields
import pl.u8cat.arctern.util.FlightMerge
import pl.u8cat.arctern.util.Flightera
import pl.u8cat.arctern.util.ExchangeRates
import pl.u8cat.arctern.util.Groups
import pl.u8cat.arctern.util.LandTravels
import pl.u8cat.arctern.util.Milestones
import pl.u8cat.arctern.util.Online
import pl.u8cat.arctern.util.SeatMaps
import pl.u8cat.arctern.util.Units
import pl.u8cat.arctern.util.ImportCheck
import pl.u8cat.arctern.util.Format
import pl.u8cat.arctern.util.OpenStreetMap
import pl.u8cat.arctern.util.TrackAnalysis
import pl.u8cat.arctern.util.Tracks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt
import org.json.JSONObject

/** How far a backup's restore, or a seat map package's adding ([seatMapPack]), has come, shown while it runs. */
data class RestoreProgress(
    val flights: Int,
    val tracks: Int,
    /** It puts settings back: a backup that has some, restored with Replace all. */
    val settings: Boolean,
    val flightsDone: Boolean = false,
    val settingsDone: Boolean = false,
    val tracksDone: Int = 0,
    /** A seat map package's maps are being added: [seatMaps] files in it, [seatMapsDone] of them read, compared and saved. */
    val seatMapPack: Boolean = false,
    val seatMaps: Int = 0,
    val seatMapsDone: Int = 0,
) {
    /** The flights count as one step, the settings as one, and each track as one; a package's maps one each. */
    val fraction: Float
        get() = if (seatMapPack) seatMapsDone.toFloat() / seatMaps.coerceAtLeast(1)
        else ((if (flightsDone) 1 else 0) + (if (settingsDone) 1 else 0) + tracksDone).toFloat() /
            (1 + (if (settings) 1 else 0) + tracks)
}

/** Puts back what a change replaced: the Undo of a deleted flight or land travel, a merge or a split. */
typealias Undo = suspend () -> Unit

/** In [AppDatabase.DATA_UPDATES]: tracks were measured in the air (app 0.1.2). */
private const val TRACKS_IN_THE_AIR = "tracksInTheAir"

/**
 * The view model brings the stored data up to date when it starts, once per process ([startupDone]): one made again
 * (the activity started anew) finds it done, and one starting meanwhile waits for it, so none writes a flight back from
 * a copy read before another one changed it. A restore brings its flights up to date itself.
 */
private val startupUpdates = Mutex()

/** The start-up pass ran in this process; under [startupUpdates]. */
private var startupDone = false

/**
 * How many seat maps there were when a view model last counted (or read) them; null until one has since the app
 * started. A new view model counts them afresh: until then, it counts them as this.
 */
private val seatMapsLastCounted = MutableStateFlow<Int?>(null)

class ArcternViewModel(application: Application) : AndroidViewModel(application) {

    private val repo = FlightRepository.get(application)

    /** The seat maps' queries that read less than every map: a count, one map, their summaries. */
    private val seatMapDao = AppDatabase.get(application).seatMapDao()

    /**
     * Every flight as stored, null until they have been read: a screen that shows no empty logbook ("No flights yet",
     * zeros) meanwhile tells so from the list it shows (this, [storedFlownFlights], [storedPastFlights]), never from
     * another flow, which can come a moment before or after it.
     */
    val storedFlights: StateFlow<List<Flight>?> = repo.allFlights
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /**
     * All flights. Their date is the flight date (local date of the scheduled departure) in either time mode, so
     * lists, sorting and statistics by date stay the same when the user switches between local time and UTC.
     */
    val flights: StateFlow<List<Flight>> = storedFlights.map { it.orEmpty() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /**
     * Flights that took place, null until the flights have been read: cancelled ones stay in My Flights but are left out
     * of statistics and the map.
     */
    val storedFlownFlights: StateFlow<List<Flight>?> = storedFlights.map { list -> list?.filter { !it.cancelled } }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /** The flights with My Flights' cards ([listTrips]), worked out off the main thread; null until the flights are read. */
    internal val flightTrips: StateFlow<FlightTrips?> = storedFlights.map { list -> list?.let { FlightTrips(it, listTrips(it)) } }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /** The current time, updated every minute, so flights move from upcoming to past while the app is open. */
    val now: StateFlow<Long> = flow {
        while (true) {
            emit(System.currentTimeMillis())
            delay(60_000)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), System.currentTimeMillis())

    /** [pastFlights], null until the flights have been read. */
    val storedPastFlights: StateFlow<List<Flight>?> =
        combine(storedFlownFlights, now) { list, t -> list?.filter { FlightTimes.departedBy(it, t) } }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /**
     * Flights that have left ([FlightTimes.departedBy]) and weren't cancelled: what the dashboard and statistics count.
     * Upcoming flights are listed apart in My Flights.
     */
    val pastFlights: StateFlow<List<Flight>> = storedPastFlights.map { it.orEmpty() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _refData = MutableStateFlow<ReferenceData?>(null)
    val refData: StateFlow<ReferenceData?> = _refData

    /** What [removedFlights] gives, set once the start-up passes are through (declared before the init that sets it). */
    private val _removedFlights = MutableStateFlow<RemovedFlights?>(null)

    /**
     * Every land travel as stored, in the order they left; null until they have been read, so that an editor kept open
     * over a restart tells one not read yet from one deleted meanwhile.
     */
    val storedLandTravels: StateFlow<List<LandTravel>?> = repo.landTravels
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /** The user's land travels, in the order they left: only My Flights and the passport's home airport use them. */
    val landTravels: StateFlow<List<LandTravel>> = storedLandTravels.map { it.orEmpty() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** The user's payment methods (points programs among them) and payees. */
    val paymentBook: StateFlow<PaymentBook> = repo.paymentBook
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), PaymentBook())

    /** Every aircraft as stored, null until they have been read. */
    private val storedAircraft: StateFlow<List<Aircraft>?> = repo.aircraft
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /** Every aircraft, by registration. */
    val aircraft: StateFlow<List<Aircraft>> = storedAircraft.map { it.orEmpty() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** Every seat map as stored, null until they have been read (off the main thread: there can be hundreds). */
    private val storedSeatMaps: StateFlow<List<SeatMap>?> = repo.seatMaps
        .onEach { seatMapsLastCounted.value = it.size }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /** Every seat map, whether aircraft use it ([Aircraft.seatMapId]) or not. */
    val seatMaps: StateFlow<List<SeatMap>> = storedSeatMaps.map { it.orEmpty() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /**
     * How many seat maps there are, counted without reading them: until counted, as many as when last counted
     * ([seatMapsLastCounted]), so the count shows at once; null before they have been counted once, so that "None" isn't
     * shown meanwhile.
     */
    val seatMapCount: StateFlow<Int?> = seatMapDao.observeCount().onEach { seatMapsLastCounted.value = it }.map<Int, Int?> { it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), seatMapsLastCounted.value)

    /** Every seat map's name, type and seats per cabin, without its seats ([SeatMapSummary]); null until read. */
    val seatMapSummaries: StateFlow<List<SeatMapSummary>?> = seatMapDao.observeSummaries().map { SeatMapSummary.of(it) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /** Seat map [id], read again after each change; null while there is none. */
    fun seatMap(id: Long): kotlinx.coroutines.flow.Flow<SeatMap?> = seatMapDao.observe(id).map { it?.toSeatMap() }.flowOn(Dispatchers.Default)

    /** Seat map [id] as stored now; null when there is none. */
    suspend fun loadSeatMap(id: Long): SeatMap? = seatMapDao.get(id)?.let { withContext(Dispatchers.Default) { it.toSeatMap() } }

    /**
     * Saves [map], as aircraft [aircraftId]'s seat map when given. With [fillSeats] (by default for a new map: one saved
     * new from the aircraft's page), that aircraft gets the map's seats per cabin when it has none; a map changed or
     * renamed there changes no seats. [onSaved] gets its id.
     */
    fun saveSeatMap(aircraftId: Long?, map: SeatMap, fillSeats: Boolean = map.id == 0L, onSaved: (Long) -> Unit = {}) {
        viewModelScope.launch { onSaved(repo.saveSeatMap(map, aircraftId, fillSeats)) }
    }

    /** Deletes the seat map [id]; the aircraft using it have none then, their seats per cabin kept. */
    fun deleteSeatMap(id: Long) {
        viewModelScope.launch { repo.deleteSeatMap(id) }
    }

    /** Has [aircraftIds] use the seat map [mapId] too; later changes show on every one. */
    fun useSeatMap(aircraftIds: List<Long>, mapId: Long) {
        viewModelScope.launch { repo.useSeatMap(aircraftIds, mapId) }
    }

    /** Aircraft [aircraftId] has no seat map any more (the map stays); its seats stay. */
    fun removeSeatMap(aircraftId: Long) {
        viewModelScope.launch { repo.useSeatMap(listOf(aircraftId), null) }
    }

    /** Adds a payment method (id 0) or updates one; [onSaved] gets its id. */
    fun saveMethod(m: PaymentMethod, onSaved: (Long) -> Unit = {}) {
        viewModelScope.launch { onSaved(repo.saveMethod(m)) }
    }

    fun savePayee(p: Payee, onSaved: (Long) -> Unit = {}) {
        viewModelScope.launch { onSaved(repo.savePayee(p)) }
    }

    /** How many payments use it. */
    suspend fun methodUses(id: Long): Int = repo.methodUses(id)
    suspend fun payeeUses(id: Long): Int = repo.payeeUses(id)

    /** Deletes it if nothing uses it ([onDone] gets whether it went), else leaves it. */
    fun deleteMethod(id: Long, onDone: (Boolean) -> Unit = {}) { viewModelScope.launch { onDone(repo.deleteMethod(id)) } }
    fun deletePayee(id: Long, onDone: (Boolean) -> Unit = {}) { viewModelScope.launch { onDone(repo.deletePayee(id)) } }

    /** Moves everything that uses [from] to [into], then deletes [from]. Not part of the edit history, like Settings. */
    fun mergeMethod(from: Long, into: Long) { viewModelScope.launch { repo.mergeMethod(from, into) } }
    fun mergePayee(from: Long, into: Long) { viewModelScope.launch { repo.mergePayee(from, into) } }

    /** Saves what the user typed about an aircraft, and its new photo ([photo]) or its removal ([removePhoto]). */
    fun saveAircraft(a: Aircraft, photo: ByteArray? = null, removePhoto: Boolean = false) {
        viewModelScope.launch {
            repo.updateAircraft(a)
            // After the details, so they don't put the old photo back.
            if (photo != null || removePhoto) repo.setPhoto(a.id, photo, a.photoCredit)
        }
    }

    /** An aircraft photo's file. */
    fun photoFile(name: String): File = repo.photoFile(name)

    /** Sets an aircraft's photo (a JPEG already scaled down; null removes it). */
    fun setAircraftPhoto(aircraftId: Long, jpeg: ByteArray?, credit: String? = null) {
        viewModelScope.launch { repo.setPhoto(aircraftId, jpeg, credit) }
    }

    init {
        viewModelScope.launch {
            val ref = ReferenceData.get(application)
            _refData.value = ref
            startupUpdates.withLock {
                if (startupDone) return@withLock
                // Between edits (and restores), so neither pass writes back a flight as read before one changed it.
                EditHistory.between {
                    refreshStored(ref)
                    judgeConnections()
                }
                repo.prepareTrackPreviews()
                measureTracksInTheAir(ref)
                startupDone = true
            }
            // Once the database is open (its update noted them), in every view model: the flights 0.1.8 took out.
            _removedFlights.value = withContext(Dispatchers.IO) { RemovedFlights.read(application) }
        }
    }

    /**
     * Once after the v2 migration: the connection rule for the flights logged before it, which the migration couldn't
     * judge while their times were local clocks. They are in UTC by now (since v7, [pl.u8cat.arctern.data.UtcUpgrade]
     * converts any left).
     */
    private suspend fun judgeConnections() {
        val prefs = getApplication<Application>().getSharedPreferences(AppDatabase.DATA_UPDATES, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(AppDatabase.CONNECTIONS_PENDING, false)) return
        applyConnectionRule()
        prefs.edit { remove(AppDatabase.CONNECTIONS_PENDING) }
    }

    /** The connection rule ([Groups.applyRule]) over the whole logbook as stored; the flights whose flag changes are saved. */
    private suspend fun applyConnectionRule() {
        val all = repo.getAll()
        val changed = withContext(Dispatchers.Default) {
            val before = all.associateBy { it.id }
            Groups.applyRule(all).filter { it != before[it.id] }
        }
        if (changed.isNotEmpty()) repo.updateAll(changed)
    }

    /**
     * Once: a track's distance is its length in the air since app 0.1.2, no longer its whole length with the taxiing.
     * Tracks attached before are measured again from their files (one without a file keeps its distance).
     */
    private suspend fun measureTracksInTheAir(ref: ReferenceData) {
        val prefs = getApplication<Application>().getSharedPreferences(AppDatabase.DATA_UPDATES, Context.MODE_PRIVATE)
        if (prefs.getBoolean(TRACKS_IN_THE_AIR, false)) return
        for (info in repo.trackList()) {
            val text = repo.trackFile(info.flightId) ?: continue
            val km = withContext(Dispatchers.Default) { Tracks.airLengthKm(Tracks.parse(text)) }
            if (km <= 0) continue
            val air = Math.round(km * 1000) / 1000.0
            // The flight read just before it is written, between edits: one made meanwhile is never written over.
            EditHistory.between {
                repo.get(info.flightId)?.takeIf { it.trackDistance != air }?.let { repo.update(Enricher.enrich(it.copy(trackDistance = air), ref)) }
            }
        }
        prefs.edit { putBoolean(TRACKS_IN_THE_AIR, true) }
    }

    /**
     * Brings the stored flights up to date with the reference data ([Enricher.refreshDerived]): the times' UTC offsets,
     * distances (WGS-84 geodesic since app 0.1.1, airports since moved) and missing airline codes; names stay as stored.
     * A no-op for flights that are already up to date.
     */
    private suspend fun refreshStored(ref: ReferenceData) {
        val changed = withContext(Dispatchers.Default) {
            repo.getAll().mapNotNull { f -> Enricher.refreshDerived(f, ref).takeIf { it != f } }
        }
        if (changed.isNotEmpty()) repo.updateAll(changed)
    }

    /**
     * The flights 0.1.8's update took out (airports the app doesn't know) and their backup, until the one-time message
     * about them is closed ([closeRemovedFlights]); null when there are none, or once it is.
     */
    val removedFlights: StateFlow<RemovedFlights?> = _removedFlights

    /** The message about the flights taken out is closed: it isn't shown again (their backup stays in the app's files). */
    fun closeRemovedFlights() {
        _removedFlights.value = null
        viewModelScope.launch(Dispatchers.IO) { RemovedFlights.close(getApplication()) }
    }

    /**
     * A copy of the backup of the flights taken out in the exports folder, to share or save ([file]: the app's own, which
     * stays); null when it can't be made.
     */
    suspend fun removedFlightsCopy(removed: RemovedFlights, exports: File): File? = withContext(Dispatchers.IO) {
        runCatching { removed.file.copyTo(File(exports, removed.file.name), overwrite = true) }.getOrNull()
    }

    private suspend fun ensureRef(): ReferenceData =
        _refData.value ?: ReferenceData.get(getApplication())

    /** Adds a flight typed in by hand, connected to its neighbours by the connection rule ([Groups.onAdded]). */
    fun addFlight(flight: Flight) {
        viewModelScope.launch {
            val f = Enricher.enrich(flight, ensureRef())
            EditHistory.record(repo, "Added ${short(f)}") {
                val (added, next) = withContext(Dispatchers.Default) { Groups.onAdded(repo.getAll(), f, keepAddedFlag = false) }
                repo.add(added)
                next?.let { repo.update(it) }
            }
        }
    }

    fun updateFlight(flight: Flight) {
        viewModelScope.launch {
            val f = Enricher.enrich(flight, ensureRef())
            EditHistory.record(repo, "Edited ${short(f)}") { repo.update(f) }
        }
    }

    /** Adds a land travel, or saves one edited: a step of the edit history, as a flight's change is. */
    fun saveLandTravel(travel: LandTravel, added: Boolean) {
        viewModelScope.launch {
            EditHistory.record(repo, (if (added) "Added " else "Edited ") + short(travel)) { repo.saveLandTravels(listOf(travel)) }
        }
    }

    /** Deletes a land travel; [onUndo] gets the step's label ("Deleted LHR → CDG by land") and what undoes it (a snackbar's Undo). */
    fun deleteLandTravel(id: String, onUndo: (String, Undo) -> Unit = { _, _ -> }) {
        viewModelScope.launch {
            val gone = repo.allLandTravels().find { it.id == id } ?: return@launch
            val (_, change) = EditHistory.record(repo, "Deleted ${short(gone)}") { repo.deleteLandTravel(id) }
            change?.let { c -> onUndo(c.label) { EditHistory.undoIfLatest(repo, c) } }
        }
    }

    /** A land travel in a few characters, for the edit history: "LHR → CDG by land". */
    private fun short(t: LandTravel): String =
        "${Format.code(t.departureIata, t.departureIcao)} → ${Format.code(t.arrivalIata, t.arrivalIcao)} by land"

    /** What Undo and Redo would do now ([EditHistory]). */
    val history: StateFlow<EditHistory.State> = EditHistory.state

    /** Undoes the newest edit of the last 30 minutes; [onDone] gets it, or null when there was none. */
    fun undo(onDone: (EditHistory.Change?) -> Unit = {}) {
        viewModelScope.launch { onDone(EditHistory.undo(repo)?.also { ImportQueue.removeAll(it.queued) }) }
    }

    /** Redoes the edit undone last; [onDone] gets it, or null when there was none. */
    fun redo(onDone: (EditHistory.Change?) -> Unit = {}) {
        viewModelScope.launch { onDone(EditHistory.redo(repo)?.also { ImportQueue.add(it.queued) }) }
    }

    /** Every flight as stored now (not the screen's copy, which may not be read yet). */
    suspend fun allFlights(): List<Flight> = repo.getAll()

    /** A flight in a few characters, for the edit history: its flight number, else its route. */
    private fun short(f: Flight): String = CardSettings.shown(f).flightNumber.ifEmpty {
        "${Format.code(f.departureIata, f.departureIcao)} → ${Format.code(f.arrivalIata, f.arrivalIcao)}"
    }

    /** The track attached to a flight, if any. */
    suspend fun track(flightId: String): FlightTrack? = repo.track(flightId)

    /** What the details show of a flight's track (worked out once, kept in app data); null without a track. */
    suspend fun trackPreview(flightId: String): TrackPreview? = repo.trackPreview(flightId)

    /**
     * What attaching a track did: its points, the empty fields it filled in (label to value), notes on what it
     * couldn't do, and [review]: the saved flight against the track's values where they differ from the user's.
     */
    data class TrackResult(
        val points: Int,
        val filled: List<Pair<String, String>> = emptyList(),
        val notes: List<String> = emptyList(),
        val review: FlightMerge.Conflict? = null,
    )

    /**
     * Attaches a GPX/KML track to a flight: its length becomes the flight's distance, and from a timed track the
     * actual times are estimated ([TrackAnalysis]); with [online], also the runways and gates from OpenStreetMap.
     * Empty fields are filled in; values that differ from what the user entered come back as [TrackResult.review]
     * for the user to decide. 0 points (nothing saved) when the file has fewer than two.
     */
    suspend fun attachTrack(flightId: String, fileName: String, text: String, online: Boolean): TrackResult = viewModelScope.async {
        val points = withContext(Dispatchers.Default) { Tracks.parse(text) }
        if (points.size < 2) return@async TrackResult(0)
        val stored = repo.get(flightId) ?: return@async TrackResult(0)
        val ref = ensureRef()
        val estimate = withContext(Dispatchers.Default) { TrackAnalysis.analyze(points) }
        // The flight's distance: the track's length in the air, without the taxiing.
        val km = withContext(Dispatchers.Default) { Tracks.airLengthKm(points, estimate) }
        var f = stored.copy(trackDistance = Math.round(km * 1000) / 1000.0)
        var proposed = f // f plus the track's values where they differ from the user's
        val notes = mutableListOf<String>()
        val filledKinds = mutableListOf<Pair<String, FlightTimes.Kind>>()
        val filledText = mutableListOf<Pair<String, String>>()
        if (estimate == null) {
            notes += "The track has no times, so only its distance is used."
        } else {
            // A track from another day or another flight would give nonsense: check it fits the schedule.
            val scheduled = f.depUtc ?: (f.flightDate + 12 * 3_600_000L)
            val fits = (estimate.takeoff ?: estimate.stops.firstOrNull()?.end)?.let { kotlin.math.abs(it - scheduled) < 18 * 3_600_000L } ?: true
            if (!fits) notes += "The track's times don't match this flight's date, so nothing was taken from it but its distance."
            // The stops around each airport: the last few before takeoff and the first few after landing.
            val depStops = estimate.stops.filter { s -> estimate.takeoff.let { it == null || s.end <= it } }.takeLast(6)
            val arrStops = estimate.stops.filter { s -> estimate.landing.let { it == null || s.start >= it } }.take(6)
            // Where the track starts and ends: often at the stand, even when it stood there less than a minute.
            val timed = points.filter { it.time != null }.sortedBy { it.time }
            val trackStart = timed.firstOrNull()
            val trackEnd = timed.lastOrNull()
            var depFeatures: OpenStreetMap.Features? = null
            var arrFeatures: OpenStreetMap.Features? = null
            if (online && fits) {
                val dep = ref.airportOn(f.departureIata.ifEmpty { f.departureIcao }, f.flightDate) ?: ref.airport(f.departureIata.ifEmpty { f.departureIcao })
                val arr = ref.airportOn(f.arrivalIata.ifEmpty { f.arrivalIcao }, f.flightDate) ?: ref.airport(f.arrivalIata.ifEmpty { f.arrivalIcao })
                fun near(p: Tracks.Point?, a: pl.u8cat.arctern.data.Airport?) =
                    p != null && (a == null || TrackAnalysis.metres(p, Tracks.Point(a.lat, a.lon)) < 15_000)
                val depPoint = estimate.takeoffPoint ?: depStops.lastOrNull()?.point
                val arrPoint = estimate.landingPoint ?: arrStops.firstOrNull()?.point
                val depOk = near(depPoint, dep)
                val arrOk = near(arrPoint, arr)
                if (!depOk && depPoint != null) notes += "The track doesn't start at the departure airport."
                if (!arrOk && arrPoint != null) notes += "The track doesn't end at the arrival airport."
                withContext(Dispatchers.IO) {
                    // Only points at the airport are sent: a recording may start or end somewhere private.
                    fun atAirport(points: List<Tracks.Point>, a: pl.u8cat.arctern.data.Airport?) =
                        if (a == null) emptyList() else points.filter { TrackAnalysis.metres(it, Tracks.Point(a.lat, a.lon)) < 6_000 }
                    if (depOk) depFeatures = OpenStreetMap.fetch(estimate.takeoffPoint, atAirport(depStops.map { it.point } + listOfNotNull(trackStart), dep))
                    if (arrOk) arrFeatures = OpenStreetMap.fetch(estimate.landingPoint, atAirport(arrStops.map { it.point } + listOfNotNull(trackEnd), arr))
                }
                if ((depOk && depFeatures == null) || (arrOk && arrFeatures == null)) {
                    notes += "OpenStreetMap was busy or unreachable, so some runways and gates are missing. Attach the track again later to retry."
                }
            }
            if (fits) {
                // Gate times: with OpenStreetMap, from the stops that were at a gate (not in a taxi queue), else from a
                // track that starts or ends at a stand however short the stop; without it, from standing still at the
                // very start or end of the track.
                val depGateStop = depFeatures?.let { TrackAnalysis.gateDeparture(depStops, estimate.takeoff, it) }
                val arrGateStop = arrFeatures?.let { TrackAnalysis.gateArrival(arrStops, estimate.landing, it) }
                val depAtStand = depFeatures?.takeIf { depGateStop == null }?.let { TrackAnalysis.departureFromStand(timed, estimate.takeoff, it) }
                val arrAtStand = arrFeatures?.takeIf { arrGateStop == null }?.let { TrackAnalysis.arrivalAtStand(timed, estimate.landing, it) }
                val gateOut = if (depFeatures != null) depGateStop?.end ?: depAtStand?.first else estimate.gateOut
                val gateIn = if (arrFeatures != null) arrGateStop?.start ?: arrAtStand?.first else estimate.gateIn
                val depStand = depGateStop?.point ?: depAtStand?.second
                val arrStand = arrGateStop?.point ?: arrAtStand?.second

                // Empty: filled in. Set and more than 3 minutes off: proposed for the user to decide.
                fun take(label: String, kind: FlightTimes.Kind, current: Long?, value: Long?, set: Flight.(Long) -> Flight) {
                    if (value == null) return
                    if (current == null) {
                        f = f.set(value)
                        proposed = proposed.set(value)
                        filledKinds += label to kind
                    } else if (kotlin.math.abs(current - value) > 3 * 60_000L) {
                        proposed = proposed.set(value)
                    }
                }
                take("Actual departure", FlightTimes.Kind.ACTUAL_DEPARTURE, f.actualDepUtc, gateOut) { copy(actualDepUtc = it) }
                take("Takeoff", FlightTimes.Kind.TAKEOFF, f.takeoffUtc, estimate.takeoff) { copy(takeoffUtc = it) }
                take("Landing", FlightTimes.Kind.LANDING, f.landingUtc, estimate.landing) { copy(landingUtc = it) }
                take("Actual arrival", FlightTimes.Kind.ACTUAL_ARRIVAL, f.actualArrUtc, gateIn) { copy(actualArrUtc = it) }
                if (gateOut == null && gateIn == null) {
                    notes += if (depFeatures != null || arrFeatures != null)
                        "The track starts after the aircraft left its stand and ends before it reached one, so gate times couldn't be estimated."
                    else "The track doesn't start or end standing still, so gate times couldn't be estimated."
                }

                fun fill(label: String, current: String, value: String?, set: Flight.(String) -> Flight) {
                    if (value.isNullOrBlank()) return
                    if (current.isBlank()) {
                        f = f.set(value)
                        proposed = proposed.set(value)
                        filledText += label to value
                    } else if (!current.trim().equals(value, ignoreCase = true)) {
                        proposed = proposed.set(value)
                    }
                }
                depFeatures?.let { osm ->
                    val runway = estimate.takeoffPoint?.let { p -> TrackAnalysis.runwayFor(p, estimate.takeoffBearing!!, osm.runways) }
                    fill("Departure runway", f.depRunway, runway) { copy(depRunway = it) }
                    fill("Departure gate", f.depGate, depStand?.let { TrackAnalysis.gateFor(it, osm.stands) }) { copy(depGate = it) }
                }
                arrFeatures?.let { osm ->
                    val runway = estimate.landingPoint?.let { p -> TrackAnalysis.runwayFor(p, estimate.landingBearing!!, osm.runways) }
                    fill("Arrival runway", f.arrRunway, runway) { copy(arrRunway = it) }
                    fill("Arrival gate", f.arrGate, arrStand?.let { TrackAnalysis.gateFor(it, osm.stands) }) { copy(arrGate = it) }
                }
            }
        }
        val saved = Enricher.enrich(f, ref)
        // The track and what it filled in: one step of the edit history.
        EditHistory.record(repo, "Attached a track to ${short(stored)}", setOf(flightId)) {
            repo.putTrack(FlightTrack(flightId, fileName, Tracks.encode(points)), text, TrackPreview.of(points))
            repo.update(saved)
        }
        val times = filledKinds.map { (label, kind) -> label to Format.timeDetail(saved, kind) }
        val review = if (proposed != f) FlightMerge.Conflict(saved, Enricher.enrich(proposed, ref)) else null
        TrackResult(points.size, times + filledText, notes, review)
    }.await()

    /**
     * What updating a flight from Flightera did: the values it filled in (labels), notes on what it left out, and
     * [review]: the saved flight against Flightera's values where they differ from the user's; or why it [failed].
     */
    data class OnlineUpdate(
        val filled: List<String> = emptyList(),
        val notes: List<String> = emptyList(),
        val review: FlightMerge.Conflict? = null,
        val failed: String? = null,
    )

    /**
     * Asks Flightera for a flight by its number and date (the [Online.Service.FLIGHTERA] service, with the user's key).
     * Empty values are filled in, as one step of the edit history, with Flightera added to the data source; values that
     * differ from the user's come back as [OnlineUpdate.review] for the user to decide ([Flightera.found],
     * [Flightera.merge]).
     */
    suspend fun updateFromFlightera(flightId: String): OnlineUpdate = viewModelScope.async {
        val stored = repo.get(flightId) ?: return@async OnlineUpdate(failed = "This flight is no longer in the logbook.")
        val number = Flightera.code(stored.flightNumber)
        if (number.isEmpty()) return@async OnlineUpdate(failed = "Add the flight number first: Flightera finds a flight by its number and date.")
        val day = Format.date(stored.flightDate)
        val none = "Flightera has no flight $number on $day."
        val answer = withContext(Dispatchers.IO) {
            Flightera.get("/flight/info", mapOf("flnr" to number, "date" to Flightera.date(stored.flightDate)), Online.flighteraKey, none)
        }
        val json = when (answer) {
            is Flightera.Answer.Ok -> answer.json
            is Flightera.Answer.Failed -> return@async OnlineUpdate(failed = answer.message)
        }
        val legs = runCatching { Flightera.parseLegs(json) }.getOrElse {
            return@async OnlineUpdate(failed = "Flightera's answer for $number on $day couldn't be read.")
        }
        if (legs.isEmpty()) return@async OnlineUpdate(failed = none)
        val leg = Flightera.pick(legs, stored) ?: return@async OnlineUpdate(
            failed = "Flightera's $number on $day flew " + legs.joinToString(" and ") {
                "${it.departureIata.ifEmpty { it.departureIcao }} → ${it.arrivalIata.ifEmpty { it.arrivalIcao }}"
            } + ", not this flight's route.",
        )
        val found = Flightera.found(stored, leg)
        val merge = Flightera.merge(stored, found.flight)
        val changed = merge.saved != stored || merge.proposed != stored
        fun sourced(f: Flight) =
            if (!changed || f.dataSource.contains("Flightera", ignoreCase = true)) f
            else f.copy(dataSource = listOf(f.dataSource.trim(), "Flightera").filter { it.isNotEmpty() }.joinToString("; "))
        val ref = ensureRef()
        val saved = Enricher.enrich(sourced(merge.saved), ref)
        if (changed) EditHistory.record(repo, "Updated ${short(stored)} from Flightera", setOf(flightId)) { repo.update(saved) }
        val filled = Flightera.filled(stored, merge.saved)
        val review = if (merge.proposed != merge.saved) FlightMerge.Conflict(saved, Enricher.enrich(sourced(merge.proposed), ref)) else null
        OnlineUpdate(filled, found.notes, review)
    }.await()

    /**
     * Looks an aircraft up by its registration where Settings → Online services says. The airline's code becomes the
     * one the app keeps (IATA, else ICAO, as today's airlines have them), and its name fills in when the source gave none.
     */
    suspend fun lookUpAircraft(registration: String): AircraftLookup.Result {
        val result = withContext(Dispatchers.IO) { AircraftLookup.lookUp(registration, Online.aircraftLookup, Online.flighteraKey) }
        if (result !is AircraftLookup.Result.Ok || result.found.airlineCode.isEmpty()) return result
        val ref = ensureRef()
        val code = result.found.airlineCode
        val today = java.time.LocalDate.now(java.time.ZoneOffset.UTC).toEpochDay() * 86_400_000L
        val airline = ref.airlineOn(code, today) ?: ref.airline(code)
        val found = result.found.copy(
            airlineCode = airline?.iata?.ifEmpty { airline.icao } ?: code,
            airline = result.found.airline.ifEmpty { airline?.name.orEmpty() },
        )
        return AircraftLookup.Result.Ok(found, result.source)
    }

    /** Removes a flight's track; the distance goes back to the one between the airports. */
    fun removeTrack(flightId: String) {
        viewModelScope.launch {
            val flight = repo.get(flightId) ?: return@launch
            val ref = ensureRef()
            EditHistory.record(repo, "Removed the track of ${short(flight)}", setOf(flightId)) {
                repo.deleteTrack(flightId)
                repo.get(flightId)?.let { repo.update(Enricher.enrich(it.copy(trackDistance = null), ref)) }
            }
        }
    }

    fun deleteFlight(id: String, onUndo: (String, Undo) -> Unit = { _, _ -> }) = deleteFlights(setOf(id), onUndo)

    /**
     * Deletes flights, with their tracks; a flight that continued the trip of a deleted one starts a trip of its own.
     * One step of the edit history; [onUndo] gets its label ("Deleted EX101") and what undoes it while it is still the
     * newest step (a snackbar's Undo).
     */
    fun deleteFlights(ids: Set<String>, onUndo: (String, Undo) -> Unit = { _, _ -> }) {
        viewModelScope.launch {
            val gone = repo.getMany(ids)
            if (gone.isEmpty()) return@launch
            val label = gone.singleOrNull()?.let { "Deleted ${short(it)}" } ?: "Deleted ${gone.size} flights"
            val (_, change) = EditHistory.record(repo, label, gone.mapTo(HashSet()) { it.id }) {
                val starts = Groups.afterDeleting(repo.getAll(), ids)
                repo.deleteAll(ids) // in one transaction
                if (starts.isNotEmpty()) repo.updateAll(starts)
            }
            change?.let { c -> onUndo(c.label) { EditHistory.undoIfLatest(repo, c) } }
        }
    }

    /** Merges the trips holding [ids] into one, when [Groups.merge] allows it; [onUndo] gets what undoes it (a snackbar's Undo). */
    fun mergeTrips(ids: Set<String>, onUndo: (Undo) -> Unit = {}) {
        viewModelScope.launch {
            val (problem, joining) = Groups.merge(repo.getAll(), ids)
            if (problem != null || joining.isEmpty()) return@launch
            val (_, change) = EditHistory.record(repo, "Merged ${joining.size + 1} trips") {
                val (again, changed) = Groups.merge(repo.getAll(), ids)
                if (again == null && changed.isNotEmpty()) repo.updateAll(changed)
            }
            change?.let { onUndo { EditHistory.undoIfLatest(repo, it) } }
        }
    }

    /** Splits a trip before [flightId]: that flight starts a trip of its own. */
    fun splitTrip(flightId: String) {
        viewModelScope.launch {
            val flight = repo.get(flightId)?.takeIf { it.grouped } ?: return@launch
            EditHistory.record(repo, "Split the trip at ${Format.code(flight.departureIata, flight.departureIcao)}") {
                repo.get(flightId)?.takeIf { it.grouped }?.let { repo.update(it.copy(grouped = false)) }
            }
        }
    }

    fun clearAll() {
        viewModelScope.launch {
            EditHistory.startingAfresh { repo.clear() } // a new logbook
        }
    }

    /**
     * Flight problems shown as markers (error/⚠️) in My Flights: overlaps, impossible connections and flight speeds
     * (see [Connections]), recomputed whenever the logbook or the reference data change, and with the minute ([now])
     * while an actual time recorded is still to come ([Connections.Kind.FUTURE_TIME]), so that error clears in time.
     */
    val flightIssues: StateFlow<Map<String, List<Connections.Issue>>> = combine(flights, refData, now) { list, ref, t ->
        // Only actual times after now depend on the time: once the latest one recorded is at most FUTURE_MINUTES ahead,
        // every later minute gives the same issues, so the time checked stops there and the check isn't run again.
        val latest = list.maxOfOrNull { f ->
            maxOf(maxOf(f.actualDepUtc ?: Long.MIN_VALUE, f.takeoffUtc ?: Long.MIN_VALUE), maxOf(f.landingUtc ?: Long.MIN_VALUE, f.actualArrUtc ?: Long.MIN_VALUE))
        } ?: Long.MIN_VALUE
        val checkedAt = if (latest == Long.MIN_VALUE) 0L else minOf(t, latest - Connections.FUTURE_MINUTES * 60_000L)
        Triple(list, ref, checkedAt)
    }.distinctUntilChanged { a, b -> a.first === b.first && a.second === b.second && a.third == b.third }
        .map { (list, ref, t) -> if (ref == null) emptyMap() else Connections.check(list, ref, t) }
        .flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    /**
     * The land travels that don't connect the legs around them, by id ([Connections.landIssues]): errors each. None until
     * the reference data is read, as [flightIssues]: without the airports' places, a city's other airport would be one.
     */
    val landIssues: StateFlow<Map<String, List<Connections.LandIssue>>> =
        combine(flights, landTravels, refData) { f, l, ref -> if (ref == null) emptyMap() else Connections.landIssues(f, l, ref) }
            .flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    /** Milestones of the flights taken, oldest first (see [Milestones]); again when the codeshare setting changes. */
    val milestones: StateFlow<List<Milestones.Milestone>> =
        combine(pastFlights, refData, snapshotFlow { CardSettings.codeshare }) { list, ref, codeshare -> Milestones.of(list, ref, codeshare) }
        .flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /**
     * The Map tab's routes, airports and routes' GeoJSON ([pl.u8cat.arctern.ui.map.MapData.layers]), worked out off the
     * main thread again only when the flights, the reference data or which flights are still to come change (not each
     * minute); null until the reference data and the flights ([storedFlownFlights]) are read.
     */
    internal val mapLayers: StateFlow<pl.u8cat.arctern.ui.map.MapLayers?> = combine(storedFlownFlights, refData, now) { list, ref, t ->
        Triple(list, ref, list?.filterNot { FlightTimes.departedBy(it, t) }?.mapTo(HashSet()) { it.id })
    }.distinctUntilChanged { a, b -> a.first === b.first && a.second === b.second && a.third == b.third }
        .map { (list, ref, upcoming) -> if (list == null || upcoming == null) null else ref?.let { pl.u8cat.arctern.ui.map.MapData.layers(list, it, upcoming) } }
        .flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    init {
        // The passports' designs read ahead of the Dashboard's covers, off the main thread.
        viewModelScope.launch(Dispatchers.Default) { pl.u8cat.arctern.ui.screens.preloadPassportDesigns(application) }
    }

    /** The statistics' and passports' cache, kept up to date in the background after each change ([LogbookCache]). */
    val logbookCache = pl.u8cat.arctern.util.LogbookCache(application)

    /**
     * What the statistics and passports are worked out from now; null until the reference data, the flights, the
     * aircraft and the land travels are read (never an empty logbook meanwhile).
     */
    val logbookInputs: StateFlow<pl.u8cat.arctern.util.LogbookInputs?> =
        logbookCache.inputsOf(storedPastFlights, storedAircraft, refData, storedLandTravels, now).stateIn(viewModelScope, SharingStarted.Eagerly, null)

    init {
        logbookCache.follow(viewModelScope, logbookInputs)
    }

    /**
     * Loads the kept exchange rates when prices are converted, and downloads new ones when the service is on and the
     * last download is old.
     */
    fun refreshExchangeRatesIfNeeded() {
        if (Units.currency.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            ExchangeRates.load(app)
            if (Online.isOn(Online.Service.EXCHANGE_RATES) && ExchangeRates.stale(app, System.currentTimeMillis())) ExchangeRates.refresh(app)
        }
    }

    /** Imported flights that match an existing entry but disagree with it, waiting for the user's decision. */
    val importConflicts: StateFlow<List<FlightMerge.Conflict>> = ImportQueue.conflicts

    /**
     * Adds the flights read from a file, or with [replace] replaces the logbook with them. When adding, a flight that
     * matches an existing entry is merged if it only adds missing values, and queued in [importConflicts] if the values
     * disagree (see [FlightMerge]). Runs in the view model's scope, so the import completes even if the screen goes
     * away.
     */
    suspend fun importFlights(file: Csv.Imported, replace: Boolean, connectionsKnown: Boolean = false): ImportCheck.Report =
        viewModelScope.async {
            val ref = ensureRef()
            // Those with an airport the app doesn't know are left out (and said so); local times are in UTC from here on.
            val (admitted, skipped) = withContext(Dispatchers.Default) { Incoming.admitAll(file.flights, file.local, ref) }
            // Their payments refer to the user's payment methods and payees from now on, made where the user has none.
            val parsed = repo.adopt(admitted, file.book)
            if (replace) {
                EditHistory.startingAfresh { importNow(parsed, replace = true, ref, connectionsKnown).first }.copy(skipped = skipped) // a new logbook
            } else {
                val count = if (parsed.size == 1) "1 flight" else "${parsed.size} flights"
                var queued = emptyList<FlightMerge.Conflict>()
                val (report, change) = EditHistory.record(repo, "Imported $count") {
                    importNow(parsed, replace = false, ref, connectionsKnown).let { (report, plan) ->
                        ImportQueue.add(plan.conflicts)
                        queued = plan.conflicts
                        report
                    }
                }
                change?.queued = queued // undone, the import's questions go too
                report.copy(skipped = skipped)
            }
        }.await()

    /**
     * A CSV file's [text] (times in UTC when [utc]) read and imported ([importFlights]), all in the view model's scope,
     * so leaving the screen doesn't stop it halfway. [parsed]: the file as the screen read it already, with [utc].
     */
    suspend fun importCsv(text: String, utc: Boolean, replace: Boolean, parsed: Csv.Imported? = null): ImportCheck.Report = viewModelScope.async {
        val (file, connections) = withContext(Dispatchers.Default) { (parsed ?: Csv.read(text, utc)) to Csv.declaresConnections(text) }
        importFlights(file, replace, connectionsKnown = connections)
    }.await()

    /**
     * [importFlights], also giving the merge plan (for a backup's tracks). Call in the view model's scope. Unless the
     * file says which flights are connections ([connectionsKnown]), the added flights get [Flight.grouped] by the
     * connection rule ([Groups]), judged against the whole logbook; flights already logged keep theirs. Conflicts are
     * left for the caller to queue ([ImportQueue.add]): a backup's with their tracks. A backup's flights ([stored]) are
     * flights as stored, brought up to date as the logbook's own are ([Enricher.refreshDerived]: names kept, as a
     * Replace restore keeps them), so that a logbook's own backup finds its flights already there; a file's are enriched.
     */
    private suspend fun importNow(
        parsed: List<Flight>, replace: Boolean, ref: ReferenceData, connectionsKnown: Boolean, stored: Boolean = false,
    ): Pair<ImportCheck.Report, FlightMerge.Plan> {
        val prepare: (Flight) -> Flight = { f -> if (stored) Enricher.refreshDerived(f, ref) else Enricher.enrich(f, ref) }
        val enriched = withContext(Dispatchers.Default) { parsed.map(prepare) }
        val existing = if (replace) emptyList() else repo.getAll()
        val plan = withContext(Dispatchers.Default) {
            val p = if (replace) FlightMerge.Plan(emptyList(), emptyList(), enriched)
            else FlightMerge.planAdd(existing, enriched, prepare)
            if (connectionsKnown) p
            else {
                val mergedIds = p.merged.map { it.id }.toSet()
                val addedIds = p.added.map { it.id }.toSet()
                val logbook = Groups.applyRule(existing.filter { it.id !in mergedIds } + p.merged + p.added, addedIds)
                p.copy(added = logbook.filter { it.id in addedIds })
            }
        }
        if (replace) {
            repo.replaceAll(plan.added) // the conflicts queued for the old logbook go with it
        } else {
            repo.updateAll(plan.merged)
            repo.addAll(plan.added)
        }
        return withContext(Dispatchers.Default) {
            val mergedIds = plan.merged.map { it.id }.toSet()
            val logbook = existing.filter { it.id !in mergedIds } + plan.merged + plan.added
            val issues = Connections.check(logbook, ref)
            val touched = mergedIds + plan.unchanged.map { it.id } + plan.added.map { it.id } + plan.conflicts.map { it.existing.id }
            val marked = logbook.count { it.id in touched && Connections.marker(it, issues[it.id]) != null }
            ImportCheck.Report(enriched.size, plan.merged.size, plan.conflicts.size,
                ImportCheck.durationMismatches(parsed, enriched), marked, unchanged = plan.unchanged.size) to plan
        }
    }

    /** Whether the logbook has any flight yet (the welcome screen asks once, as it opens). */
    suspend fun hasFlights(): Boolean = repo.count().first() > 0

    /** Writes a full backup to [out] (see [Backup]): every flight and land travel exactly as stored, and every attached track. */
    suspend fun writeBackup(out: OutputStream) {
        val app = getApplication<Application>()
        val info = if (Build.VERSION.SDK_INT >= 33) app.packageManager.getPackageInfo(app.packageName, PackageManager.PackageInfoFlags.of(0))
        else @Suppress("DEPRECATION") app.packageManager.getPackageInfo(app.packageName, 0)
        val flights = repo.getAll()
        val book = repo.paymentBook()
        val aircraft = repo.allAircraft().map { a ->
            Backup.AircraftEntry(a, a.photo.takeIf { it.isNotEmpty() && repo.photoFile(it).exists() }?.let { name -> { repo.photoFile(name).readBytes() } })
        }
        val tracks = repo.trackList().map { t ->
            // The original file when it was kept; tracks attached before that have only their positions.
            if (repo.hasTrackFile(t.flightId)) Backup.Track(t.flightId, t.name) { repo.trackFile(t.flightId).orEmpty() }
            else Backup.Track(t.flightId, t.name, t.name.substringBeforeLast('.') + ".gpx") {
                Backup.gpx(t.name, repo.track(t.flightId)?.points?.let(Tracks::decode).orEmpty())
            }
        }
        val icons = AirlineIcons.files(app).map { (key, file) -> Backup.Icon(key, file.name) { file.readBytes() } }
        val seatMaps = repo.allSeatMaps()
        val notes = DashboardNotes.notes // read here: Compose state
        val photo = PassportSettings.photoFile(app).takeIf { it.exists() }
        val land = repo.allLandTravels()
        withContext(Dispatchers.IO) {
            Backup.write(
                out, flights, tracks, info.versionName.orEmpty(), icons = icons, settings = settings(), book = book, aircraft = aircraft,
                seatMaps = seatMaps, dashboard = notes, passportPhoto = photo?.let { f -> { f.readBytes() } }, landTravels = land,
            )
        }
    }

    /** The settings a backup keeps: the theme, Format & Units, Flight card, Online services and the map's view, style and colours. */
    private fun settings(): JSONObject = JSONObject()
        .put("appearance", Appearance.toJson())
        .put("units", Units.toJson())
        .put("card", CardSettings.toJson())
        .put("online", Online.toJson())
        .put("map", MapPrefs.toJson(getApplication()))
        .put("passport", PassportSettings.toJson())

    /** Puts back the settings a backup holds (see [settings]); a group it lacks stays as it is. */
    private fun restoreSettings(o: JSONObject) {
        val app = getApplication<Application>()
        o.optJSONObject("appearance")?.let { Appearance.fromJson(it); Appearance.save(app) }
        o.optJSONObject("units")?.let { Units.fromJson(it); Units.save(app) }
        o.optJSONObject("card")?.let { CardSettings.fromJson(it); CardSettings.save(app) }
        o.optJSONObject("online")?.let { Online.restore(app, it) }
        o.optJSONObject("map")?.let { MapPrefs.restore(app, it) }
        o.optJSONObject("passport")?.let { PassportSettings.fromJson(it); PassportSettings.save(app) }
    }

    /**
     * Restores a backup, an airline icon pack or a seat map package. [replace] replaces what the file holds: a backup's
     * flights and tracks (and the airline icons, if it has some), an icon pack's icons only, the user's seat maps that a
     * package has by name ([SeatMaps.planPack]). Otherwise a backup's flights are added like a CSV import
     * ([importFlights]), though as the stored flights they are ([importNow]), and each track follows its flight: onto a matching existing entry only if that has no track, and
     * for a flight in conflict once the user decides; icons go to airlines without one of the user's, a package's maps
     * only where the user has none of their names.
     */
    suspend fun restoreBackup(file: File, replace: Boolean): ImportCheck.Report = viewModelScope.async {
        // Opened, read and deleted here, so leaving the screen midway doesn't close the file under the restore.
        try {
            val ref = ensureRef() // for the types of old seat maps' aircraft
            withContext(Dispatchers.IO) { Backup.open(file, ref = ref) }.use { restore(it, replace) }
        } finally {
            _restoreProgress.value = null
            withContext(NonCancellable + Dispatchers.IO) { file.delete() }
        }
    }.await()

    private val _restoreProgress = MutableStateFlow<RestoreProgress?>(null)

    /** How far the backup being restored has come; null when none is. */
    val restoreProgress: StateFlow<RestoreProgress?> = _restoreProgress

    private fun restoreStep(change: RestoreProgress.() -> RestoreProgress) = _restoreProgress.update { it?.change() }

    private suspend fun restore(archive: Backup.Archive, replace: Boolean): ImportCheck.Report {
        if (archive.seatMapsOnly) return addSeatMapPack(archive, replace)
        val ref = ensureRef()
        val icons = restoreIcons(archive, replace)
        // An icon pack holds only icons: even "Replace all" replaces only the icons.
        if (archive.iconsOnly) return ImportCheck.Report(0, 0, 0, emptyList(), 0, icons = icons)
        // Flights, tracks and settings come in at once: edits wait for the restore, and the edit history starts afresh
        // after it.
        return EditHistory.startingAfresh { restoreLogbook(archive, replace, ref, icons) }
    }

    /**
     * [restore] of a backup's flights, tracks, aircraft, seat maps, notes, land travels and (with [replace]) settings.
     * Replace makes the land travels the backup's (none from a backup without them); Add adds those not here already
     * ([LandTravels.toAdd]).
     */
    private suspend fun restoreLogbook(archive: Backup.Archive, replace: Boolean, ref: ReferenceData, icons: Int): ImportCheck.Report {
        _restoreProgress.value = RestoreProgress(archive.flights.size, archive.tracks.size, settings = replace && archive.settings != null)
        if (replace) {
            // Stored as the backup has them; the connection rule, for a backup without the flags, once their times are
            // resolved (below).
            val flights = archive.flights
            // A backup from before 0.1.4 has prices but no payment methods or aircraft: those of the user's are kept.
            // The land travels in the flights' transaction: the logbook is all the backup's, or left as it was.
            val maps = if (!archive.hasBook) {
                repo.replaceAll(repo.adopt(flights, archive.book), archive.landTravels)
                0
            } else {
                val stored = repo.replaceLogbook(flights, archive.book, archive.aircraft, archive.seatMaps, archive.landTravels)
                for (a in archive.aircraft) if (a.photo.isNotEmpty()) withContext(Dispatchers.IO) { archive.photo(a) }?.let { repo.setPhoto(a.id, it, a.photoCredit) }
                repo.deleteBareAircraft() // after the photos, which keep an aircraft of nothing else
                stored
            }
            refreshStored(ref) // codes, offsets and distances brought up to date now, not at the next start
            // Judged on UTC times: a backup from before 0.1.1 holds local ones, which only now are converted.
            if (!archive.connectionsKnown) applyConnectionRule()
            DashboardNotes.replace(getApplication(), archive.dashboard) // the flights' ids are kept
            restoreStep { copy(flightsDone = true) }
            archive.settings?.let {
                restoreSettings(it) // on the main thread: they are Compose state
                // The passport's photo goes with its settings: the backup's, or none.
                if (it.has("passport")) {
                    val app = getApplication<Application>()
                    withContext(Dispatchers.IO) { writePassportPhoto(app, archive.passportPhoto()) }
                    PassportSettings.photoVersion++ // Compose state, so on the main thread
                }
                restoreStep { copy(settingsDone = true) }
            }
            var restored = 0
            // The distances the tracks give their flights, saved together after the tracks (also when one fails): one
            // write of the flights, which every screen showing them reads again, not one per track.
            val distances = LinkedHashMap<String, Flight>()
            try {
                for (t in archive.tracks) {
                    if (restoreTrack(t.flightId, t.name, read(t), onlyIfNone = false, ref, distances)) restored++
                    restoreStep { copy(tracksDone = tracksDone + 1) }
                }
            } finally {
                if (distances.isNotEmpty()) withContext(NonCancellable) { repo.updateAll(distances.values.toList()) }
            }
            val logbook = repo.getAll()
            val issues = withContext(Dispatchers.Default) { Connections.check(logbook, ref) }
            val marked = logbook.count { Connections.marker(it, issues[it.id]) != null }
            return ImportCheck.Report(
                flights.size, 0, 0, emptyList(), marked, restored, icons, seatMaps = maps, landTravels = archive.landTravels.size, skipped = archive.skipped,
            )
        }
        // The backup's ids may be in use already (restored before, or the flight edited since): those get new ones.
        val used = repo.ids().toSet()
        val newIds = archive.flights.associate { it.id to if (it.id in used) UUID.randomUUID().toString() else it.id }
        val adopted = repo.adopt(archive.flights.map { it.copy(id = newIds.getValue(it.id)) }, archive.book)
        val (report, plan) = importNow(adopted, replace = false, ref, archive.connectionsKnown, stored = true)
        val waiting = HashMap<String, ImportQueue.Track>() // the tracks of flights in conflict, by flight id
        try {
            val land = LandTravels.toAdd(repo.allLandTravels(), archive.landTravels)
            if (land.isNotEmpty()) repo.saveLandTravels(land)
            val (mapsAdded, mapsHad) = repo.addAircraft(archive.aircraft, archive.seatMaps) { a -> withContext(Dispatchers.IO) { archive.photo(a) } }
            val conflicted = plan.conflicts.map { it.imported.id }.toSet()
            // The Dashboard's notes follow their flights, onto a matching one only when it has none; a flight in conflict's go.
            val notes = DashboardNotes.notes.toMutableMap()
            archive.dashboard.forEach { (old, n) ->
                val id = newIds[old] ?: return@forEach
                val to = when (id) {
                    in conflicted -> null
                    in plan.matched -> plan.matched.getValue(id)
                    else -> id
                }
                if (to != null && to !in notes) notes[to] = n
            }
            DashboardNotes.replace(getApplication(), notes)
            restoreStep { copy(flightsDone = true) }
            var restored = 0
            for (t in archive.tracks) {
                val id = newIds.getValue(t.flightId)
                val text = read(t)
                if (text != null) {
                    when (id) {
                        // Written to the queue's folder to wait there, not kept in memory.
                        in conflicted -> withContext(Dispatchers.IO) { ImportQueue.keep(t.name, text) }?.let { waiting[id] = it }
                        in plan.matched -> if (restoreTrack(plan.matched.getValue(id), t.name, text, onlyIfNone = true, ref)) restored++
                        else -> if (restoreTrack(id, t.name, text, onlyIfNone = false, ref)) restored++
                    }
                }
                restoreStep { copy(tracksDone = tracksDone + 1) }
            }
            return report.copy(
                tracks = restored, icons = icons, seatMaps = mapsAdded, seatMapsHad = mapsHad, skipped = archive.skipped,
                // Those not added were here already (or twice in the backup, once added).
                landTravels = land.size, landTravelsHad = archive.landTravels.size - land.size,
            )
        } finally {
            // Only now, each with its track: a conflict settled while the tracks were still being read would lose its
            // track. Also when the rest failed (storage full, say): the flights are in, and their conflicts mustn't go.
            ImportQueue.add(plan.conflicts, waiting)
        }
    }

    /** A seat map package's maps added to the user's ([SeatMaps.planPack]); flights, icons and the edit history stay. */
    private suspend fun addSeatMapPack(archive: Backup.Archive, replace: Boolean): ImportCheck.Report {
        val files = archive.seatMapFiles
        _restoreProgress.value = RestoreProgress(0, 0, settings = false, seatMapPack = true, seatMaps = files)
        val planner = SeatMaps.PackPlanner(repo.allSeatMaps(), replace)
        var added = 0
        var replaced = 0
        var unreadable = 0
        // Each map read, compared with the user's and saved before the next, so the sheet counts from the first.
        repo.addPackMaps(files, next = { i ->
            val m = archive.packMap(i)
            if (m == null) { unreadable++; null } else planner.next(m)?.also { if (it.id == 0L) added++ else replaced++ }
        }) { n -> restoreStep { copy(seatMapsDone = n) } }
        val result = ImportCheck.SeatMapPack(added, replaced, planner.same, planner.kept, planner.skipped + unreadable)
        return ImportCheck.Report(0, 0, 0, emptyList(), 0, seatMapPack = result)
    }

    /**
     * The backup's (or icon pack's) airline icons. With [replace] they take the place of the user's icons, but only
     * when it has some: replacing with a backup of flights alone keeps them. Otherwise they are added for airlines
     * without an icon of the user's. Returns how many airlines got one (one per file).
     */
    private suspend fun restoreIcons(archive: Backup.Archive, replace: Boolean): Int = withContext(Dispatchers.IO) {
        val app = getApplication<Application>()
        if (replace && archive.icons.isNotEmpty()) AirlineIcons.clear(app)
        val restored = mutableSetOf<String>()
        for (icon in archive.icons) {
            val png = try {
                icon.png()
            } catch (e: Exception) {
                continue // damaged or too large: the others are still restored
            }
            val ext = icon.file.substringAfterLast('.', "png")
            if (AirlineIcons.restore(app, icon.key, png, overwrite = replace, ext = ext)) restored += icon.file.ifEmpty { icon.key }
        }
        restored.size
    }

    /** A track file's text from a backup, or null when it can't be read (damaged or too large). */
    private suspend fun read(t: Backup.Track): String? =
        try {
            withContext(Dispatchers.IO) { t.text() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }

    /**
     * Saves a track file onto a flight, its length becoming the flight's distance if it had none; with [onlyIfNone],
     * not over a track the flight already has. False when nothing was saved. With [later], the flight with its new
     * distance goes there, for the caller to save with the others ([FlightRepository.updateAll]), instead of at once.
     */
    private suspend fun restoreTrack(
        flightId: String, name: String, text: String?, onlyIfNone: Boolean, ref: ReferenceData, later: MutableMap<String, Flight>? = null,
    ): Boolean {
        if (text == null || (onlyIfNone && repo.track(flightId) != null)) return false
        val points = withContext(Dispatchers.Default) { Tracks.parse(text) }
        if (points.size < 2) return false
        repo.putTrack(FlightTrack(flightId, name, Tracks.encode(points)), text, TrackPreview.of(points))
        val flight = later?.get(flightId) ?: repo.get(flightId) ?: return true
        // Worked out from the file: a backup from before 0.1.2 holds the whole length, with the taxiing.
        val km = withContext(Dispatchers.Default) { Tracks.airLengthKm(points) }
        val air = Math.round(km * 1000) / 1000.0
        if (flight.trackDistance != air) {
            val measured = Enricher.enrich(flight.copy(trackDistance = air), ref)
            if (later != null) later[flightId] = measured else repo.update(measured)
        }
        return true
    }

    /** Settles a queued conflict with one of the dialog's buttons. */
    fun resolveConflict(conflict: FlightMerge.Conflict, choice: FlightMerge.Choice) {
        val track = ImportQueue.remove(conflict)
        viewModelScope.launch {
            val label = "Settled the import of ${short(conflict.existing)}"
            try {
                EditHistory.record(repo, label, setOf(conflict.existing.id, conflict.imported.id)) { settle(conflict, choice, track) }
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { ImportQueue.discard(track) } // attached (the flight keeps its own copy), or not to be
            }
        }
    }

    private suspend fun settle(conflict: FlightMerge.Conflict, choice: FlightMerge.Choice, track: ImportQueue.Track?) {
        // The flight as it is now, not as it was when the file came (it may have been edited, or deleted, since).
        val existing = repo.get(conflict.existing.id)
        val target = when {
            choice == FlightMerge.Choice.KEEP_BOTH || existing == null && choice == FlightMerge.Choice.OVERRIDE -> {
                repo.add(conflict.imported)
                conflict.imported.id
            }
            existing == null -> null // kept as it was: gone
            choice == FlightMerge.Choice.KEEP_EXISTING -> existing.id.also { saveResolved(FlightMerge.keepExisting(existing, conflict.imported)) }
            else -> existing.id.also { saveResolved(FlightMerge.override(existing, conflict.imported)) }
        }
        // A backup's track for this flight goes with the imported entry if both are kept, else onto the existing one.
        if (target != null) track?.let { restoreTrack(target, it.name, withContext(Dispatchers.IO) { it.text() }, onlyIfNone = true, ensureRef()) }
    }

    /** Settles a queued conflict with the user's per-field choice from the conflict screen. */
    fun resolveConflict(conflict: FlightMerge.Conflict, fromImported: Set<FlightFields.Key>) {
        val track = ImportQueue.remove(conflict) // none for a track's review, which isn't queued
        viewModelScope.launch {
            try {
                EditHistory.record(repo, "Chose values for ${short(conflict.existing)}", setOf(conflict.existing.id)) {
                    settle(conflict, fromImported, track)
                }
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { ImportQueue.discard(track) }
            }
        }
    }

    private suspend fun settle(conflict: FlightMerge.Conflict, fromImported: Set<FlightFields.Key>, track: ImportQueue.Track?) {
        val existing = repo.get(conflict.existing.id) ?: return // deleted since: nothing to choose for
        saveResolved(FlightMerge.choose(existing, conflict.imported, fromImported))
        track?.let { restoreTrack(existing.id, it.name, withContext(Dispatchers.IO) { it.text() }, onlyIfNone = true, ensureRef()) }
    }

    private suspend fun saveResolved(flight: Flight) = repo.update(Enricher.enrich(flight, ensureRef()))

    fun replaceAllFlights(file: Csv.Imported) {
        viewModelScope.launch {
            val ref = ensureRef()
            val (admitted, _) = withContext(Dispatchers.Default) { Incoming.admitAll(file.flights, file.local, ref) }
            val flights = repo.adopt(admitted, file.book)
            val enriched = withContext(Dispatchers.Default) {
                Groups.applyRule(flights.map { Enricher.enrich(it, ref) })
            }
            EditHistory.startingAfresh { repo.replaceAll(enriched) } // a new logbook
        }
    }
}

/** The passport's photo at most this many pixels on its longer side, as an aircraft photo is made. */
private const val PASSPORT_PHOTO_MAX_PX = 2048

/**
 * Makes [jpeg] (a backup's; null: none) the passport's photo, written whole or not at all: one that can't be written
 * (storage full, say) leaves the photo as it was. Blocking: call off the main thread.
 */
private fun writePassportPhoto(context: Context, jpeg: ByteArray?) {
    val file = PassportSettings.photoFile(context)
    if (jpeg == null) {
        file.delete()
        return
    }
    val part = File(file.path + ".part")
    try {
        part.writeBytes(scaledPhoto(jpeg))
        if (!part.renameTo(file)) part.delete()
    } catch (e: java.io.IOException) {
        part.delete()
    }
}

/** [jpeg] scaled down to [PASSPORT_PHOTO_MAX_PX] when larger; as it is when it isn't, or can't be decoded. */
private fun scaledPhoto(jpeg: ByteArray): ByteArray = try {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
    val longer = max(bounds.outWidth, bounds.outHeight)
    var sample = 1
    while (longer / (sample * 2) >= PASSPORT_PHOTO_MAX_PX) sample *= 2
    val decoded = if (longer <= PASSPORT_PHOTO_MAX_PX) null
    else BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply { inSampleSize = sample })
    if (decoded == null) jpeg
    else {
        val scale = PASSPORT_PHOTO_MAX_PX.toDouble() / max(decoded.width, decoded.height)
        val bitmap = if (scale < 1) decoded.scale((decoded.width * scale).roundToInt(), (decoded.height * scale).roundToInt()) else decoded
        ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    }
} catch (e: Exception) {
    jpeg
} catch (e: OutOfMemoryError) {
    jpeg // too large to decode even sampled: kept as it is
}
