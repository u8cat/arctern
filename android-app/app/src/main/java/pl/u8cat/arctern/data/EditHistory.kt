package pl.u8cat.arctern.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import pl.u8cat.arctern.util.Backup
import pl.u8cat.arctern.util.Tracks
import java.io.File

/**
 * Undo and redo steps, each usable for [windowMs] after it was made. Undo takes the newest step; redo takes back the
 * one undone last, so steps are redone in the order they were made. A new step ends what could be redone.
 */
class Steps<T>(private val windowMs: Long) {
    private class Step<T>(val item: T, val at: Long)

    private val done = ArrayDeque<Step<T>>()
    private val undone = ArrayDeque<Step<T>>()

    fun push(item: T, at: Long) {
        done.addLast(Step(item, at))
        undone.clear()
        prune(at)
    }

    /** The step [undo] would take, with when it was made; null when there is none. */
    fun nextUndo(now: Long): Pair<T, Long>? = prune(now).let { done.lastOrNull()?.let { it.item to it.at } }

    fun nextRedo(now: Long): Pair<T, Long>? = prune(now).let { undone.lastOrNull()?.let { it.item to it.at } }

    fun undo(now: Long): T? {
        prune(now)
        val step = done.removeLastOrNull() ?: return null
        undone.addLast(step)
        return step.item
    }

    fun redo(now: Long): T? {
        prune(now)
        val step = undone.removeLastOrNull() ?: return null
        done.addLast(step)
        return step.item
    }

    fun clear() {
        done.clear()
        undone.clear()
    }

    /** Every step still within the window, oldest first: those to undo, then those to redo (the next redo last). */
    fun export(now: Long): Pair<List<Pair<T, Long>>, List<Pair<T, Long>>> {
        prune(now)
        return done.map { it.item to it.at } to undone.map { it.item to it.at }
    }

    /**
     * Steps saved by [export], read back. Steps made before they were read (the app was in use already) stay the
     * newest; the saved ones go before them, and nothing saved can be redone after a newer step.
     */
    fun import(done: List<Pair<T, Long>>, undone: List<Pair<T, Long>>) {
        if (this.done.isEmpty() && this.undone.isEmpty()) {
            done.forEach { this.done.addLast(Step(it.first, it.second)) }
            undone.forEach { this.undone.addLast(Step(it.first, it.second)) }
        } else {
            done.asReversed().forEach { this.done.addFirst(Step(it.first, it.second)) }
        }
    }

    /**
     * Steps older than the window go. The next redo is the oldest step undone: once it has gone, the ones made after
     * it can't be redone either.
     */
    private fun prune(now: Long) {
        while (done.firstOrNull()?.let { now - it.at > windowMs } == true) done.removeFirst()
        if (undone.lastOrNull()?.let { now - it.at > windowMs } == true) undone.clear()
    }
}

/**
 * The logbook's edit history: every change the user makes to their flights (adding, editing, deleting, merging and
 * splitting trips, tracks, imports that add flights) and land travels is one step that can be undone and redone, as
 * often as wanted, for [WINDOW_MS] after it was made. A step holds the flights and land travels it changed as they were
 * before and after it, and the flights' tracks when it changed tracks. Replacing or restoring the whole logbook starts the history afresh. It is kept in the app's
 * cache while the app is in the background ([saveSoon]), so it outlasts Android closing the app ([start]).
 */
object EditHistory {
    const val WINDOW_MS = 30 * 60_000L

    /** A flight before or after a change: [flight] is null when it wasn't (or no longer was) in the logbook. */
    class Snapshot(val id: String, val flight: Flight?, val track: Track)

    /** A land travel before or after a change: [travel] is null when it wasn't (or no longer was) there. */
    class LandSnapshot(val id: String, val travel: LandTravel?)

    /** A flight's track in a snapshot. */
    sealed interface Track {
        /** The change didn't touch tracks: undoing it leaves the track as it is. */
        data object Untouched : Track

        data object None : Track

        /** The track's points, the file it came from (null: none kept) and its preview. */
        class Kept(val track: FlightTrack, val original: String?, val preview: TrackPreview?) : Track
    }

    /**
     * One step: [label] says what it did, e.g. "Deleted XQ123"; the flights and land travels it changed, as they were
     * [before] ([landBefore]) and [after] ([landAfter]) it; an import's [queued] conflicts, taken off the queue when it is
     * undone and put back when redone (kept while the app runs).
     */
    class Change(
        val label: String,
        val before: List<Snapshot>,
        val after: List<Snapshot>,
        val landBefore: List<LandSnapshot> = emptyList(),
        val landAfter: List<LandSnapshot> = emptyList(),
    ) {
        var queued: List<pl.u8cat.arctern.util.FlightMerge.Conflict> = emptyList()
    }

    /** What Undo and Redo would do now, and when those steps were made (their 30 minutes run from then). */
    data class State(val undo: String? = null, val undoAt: Long = 0, val redo: String? = null, val redoAt: Long = 0) {
        fun canUndo(now: Long) = undo != null && now - undoAt <= WINDOW_MS
        fun canRedo(now: Long) = redo != null && now - redoAt <= WINDOW_MS
    }

    private val lock = Mutex() // one change at a time, whichever screen makes it
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var file: File? = null

    /** At the app's start: the history is kept in [cacheFile] between runs; what is saved there is read back now. */
    fun start(cacheFile: File) {
        file = cacheFile
        scope.launch {
            lock.withLock {
                val text = runCatching { cacheFile.takeIf { it.exists() }?.readText() }.getOrNull() ?: return@withLock
                val saved = runCatching { decode(text) }.getOrNull()
                if (saved == null) {
                    cacheFile.delete() // unreadable (from another version, say): start afresh
                    return@withLock
                }
                steps.import(saved.first, saved.second)
                publish()
            }
        }
    }

    /** The app went to the background: the history goes to the cache, in case Android closes the app meanwhile. */
    fun saveSoon() {
        val target = file ?: return
        scope.launch {
            lock.withLock {
                val part = File(target.path + ".part")
                val saved = try {
                    val (done, undone) = steps.export(System.currentTimeMillis())
                    if (done.isEmpty() && undone.isEmpty()) {
                        target.delete()
                        true
                    } else {
                        part.writeText(encode(done, undone))
                        part.renameTo(target)
                    }
                } catch (e: Exception) {
                    false // storage full, say
                } catch (e: OutOfMemoryError) {
                    false
                }
                if (!saved) {
                    // An older file would bring back steps without the newer ones after them: the history stays in
                    // memory only until it can be written, tried again a minute later.
                    part.delete()
                    target.delete()
                    retry?.cancel()
                    retry = scope.launch {
                        delay(RETRY_MS)
                        saveSoon()
                    }
                }
            }
        }
    }

    /**
     * Runs [block], a change that isn't a step (a start-up pass), between edits: none is made meanwhile, so it never
     * writes back a flight as read before one.
     */
    suspend fun <T> between(block: suspend () -> T): T = lock.withLock { block() }

    /**
     * Runs [block], a change after which earlier steps no longer fit the logbook (a backup restore, a Replace import,
     * sample data, deleting every flight), with no edit, undo or redo meanwhile (they wait for it), then starts afresh,
     * also when it fails halfway: an undo landing between the change and the clearing would write old flights back, and
     * no step may hold a copy of the logbook from halfway through. [block] mustn't use the history itself.
     */
    suspend fun <T> startingAfresh(block: suspend () -> T): T = lock.withLock {
        try {
            block()
        } finally {
            withContext(NonCancellable) { clearLocked() }
        }
    }

    private val steps = Steps<Change>(WINDOW_MS)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /**
     * Runs [block], a change to the logbook, as one step labelled [label]: the flights and land travels it changes are
     * kept as they were and became; with [trackIds], those flights' tracks too. The step and [block]'s result are
     * returned; no step when nothing changed.
     */
    suspend fun <T> record(repo: FlightRepository, label: String, trackIds: Set<String> = emptySet(), block: suspend () -> T): Pair<T, Change?> =
        lock.withLock {
            val before = repo.getAll().associateBy { it.id }
            val landBefore = repo.allLandTravels().associateBy { it.id }
            val tracksBefore = trackIds.associateWith { track(repo, it) }
            val result = block()
            val after = repo.getAll().associateBy { it.id }
            val landAfter = repo.allLandTravels().associateBy { it.id }
            val tracksAfter = trackIds.associateWith { track(repo, it) }
            val ids = ((before.keys + after.keys).filter { before[it] != after[it] } +
                trackIds.filter { !same(tracksBefore.getValue(it), tracksAfter.getValue(it)) }).distinct()
            val landIds = (landBefore.keys + landAfter.keys).filter { landBefore[it] != landAfter[it] }
            if (ids.isEmpty() && landIds.isEmpty()) return@withLock result to null
            val change = Change(
                label,
                ids.map { Snapshot(it, before[it], tracksBefore[it] ?: Track.Untouched) },
                ids.map { Snapshot(it, after[it], tracksAfter[it] ?: Track.Untouched) },
                landIds.map { LandSnapshot(it, landBefore[it]) },
                landIds.map { LandSnapshot(it, landAfter[it]) },
            )
            steps.push(change, System.currentTimeMillis())
            publish()
            result to change
        }

    /** Undoes the newest step within the last 30 minutes; returns it, or null when there is none. */
    suspend fun undo(repo: FlightRepository): Change? = lock.withLock {
        val change = steps.undo(System.currentTimeMillis())
        change?.let { apply(repo, it.before, it.landBefore) }
        publish()
        change
    }

    /** Undoes [change] only if it is still the newest step: a snackbar's Undo, shown for that change. */
    suspend fun undoIfLatest(repo: FlightRepository, change: Change): Boolean = lock.withLock {
        val now = System.currentTimeMillis()
        if (steps.nextUndo(now)?.first !== change) return@withLock false
        steps.undo(now)
        apply(repo, change.before, change.landBefore)
        publish()
        true
    }

    /** Redoes the step undone last; returns it, or null when there is none. */
    suspend fun redo(repo: FlightRepository): Change? = lock.withLock {
        val change = steps.redo(System.currentTimeMillis())
        change?.let { apply(repo, it.after, it.landAfter) }
        publish()
        change
    }

    /** Starts afresh: after the whole logbook was replaced or restored, earlier steps no longer fit it. */
    suspend fun clear() = lock.withLock { clearLocked() }

    /** Under [lock]: [clear]. */
    private suspend fun clearLocked() {
        steps.clear()
        withContext(Dispatchers.IO) { file?.delete() } // not to be read back after a crash
        publish()
    }

    private suspend fun track(repo: FlightRepository, id: String): Track =
        repo.track(id)?.let { Track.Kept(it, repo.trackFile(id), repo.trackPreview(id)) } ?: Track.None

    private fun same(a: Track, b: Track): Boolean = when {
        a is Track.Kept && b is Track.Kept -> a.track == b.track && a.original == b.original
        else -> a == b
    }

    /** Puts the flights (and tracks, where kept) and the land travels back as the snapshots have them. */
    private suspend fun apply(repo: FlightRepository, snapshots: List<Snapshot>, land: List<LandSnapshot>) {
        land.filter { it.travel == null }.forEach { repo.deleteLandTravel(it.id) }
        val travels = land.mapNotNull { it.travel }
        if (travels.isNotEmpty()) repo.saveLandTravels(travels) // replaces each by its id
        snapshots.filter { it.flight == null }.forEach { repo.delete(it.id) } // with its track
        val present = snapshots.mapNotNull { it.flight }
        if (present.isNotEmpty()) repo.addAll(present) // replaces each flight by its id
        for (s in snapshots) {
            if (s.flight == null) continue
            when (val t = s.track) {
                Track.Untouched -> Unit
                Track.None -> repo.deleteTrack(s.id)
                is Track.Kept -> repo.putTrack(t.track, t.original, t.preview ?: TrackPreview.of(Tracks.decode(t.track.points)))
            }
        }
    }

    private var expiry: Job? = null
    private var saving: Job? = null
    private var retry: Job? = null
    private const val SAVE_DELAY_MS = 2_000L
    private const val RETRY_MS = 60_000L

    /** Under [lock]: the state now, and again when its next step leaves the window, so Undo and Redo turn off then. */
    private fun publish() {
        val now = System.currentTimeMillis()
        val undo = steps.nextUndo(now)
        val redo = steps.nextRedo(now)
        _state.value = State(undo?.first?.label, undo?.second ?: 0, redo?.first?.label, redo?.second ?: 0)
        // To the cache a moment after each change, so it outlasts the app being stopped, a crash too.
        saving?.cancel()
        saving = scope.launch {
            delay(SAVE_DELAY_MS)
            saveSoon()
        }
        expiry?.cancel()
        val made = listOfNotNull(undo?.second, redo?.second).minOrNull() ?: return
        expiry = scope.launch {
            delay(made + WINDOW_MS + 1 - System.currentTimeMillis())
            lock.withLock { publish() }
        }
    }

    /**
     * The steps as JSON for the cache file: each with when it was made; flights and land travels as in a backup
     * ([Backup.flightToJson], [Backup.landTravelToJson]), the land travels only in steps that changed some.
     */
    internal fun encode(done: List<Pair<Change, Long>>, undone: List<Pair<Change, Long>>): String {
        fun snapshot(s: Snapshot) = JSONObject()
            .put("id", s.id)
            .put("flight", s.flight?.let { Backup.flightToJson(it) } ?: JSONObject.NULL)
            .put("track", when (val t = s.track) {
                Track.Untouched -> JSONObject().put("kind", "untouched")
                Track.None -> JSONObject().put("kind", "none")
                is Track.Kept -> JSONObject().put("kind", "kept").put("name", t.track.name).put("points", t.track.points)
                    .put("original", t.original ?: JSONObject.NULL).put("preview", t.preview?.toJson() ?: JSONObject.NULL)
            })
        fun land(s: LandSnapshot) = JSONObject().put("id", s.id).put("travel", s.travel?.let { Backup.landTravelToJson(it) } ?: JSONObject.NULL)
        fun stepsJson(list: List<Pair<Change, Long>>) = JSONArray(list.map { (c, at) ->
            JSONObject().put("at", at).put("label", c.label)
                .put("before", JSONArray(c.before.map(::snapshot))).put("after", JSONArray(c.after.map(::snapshot)))
                .apply {
                    if (c.landBefore.isNotEmpty() || c.landAfter.isNotEmpty()) {
                        put("landBefore", JSONArray(c.landBefore.map(::land))).put("landAfter", JSONArray(c.landAfter.map(::land)))
                    }
                }
        })
        return JSONObject().put("version", 1).put("done", stepsJson(done)).put("undone", stepsJson(undone)).toString()
    }

    /** The steps [encode] wrote; throws when the text isn't such a file. */
    internal fun decode(text: String): Pair<List<Pair<Change, Long>>, List<Pair<Change, Long>>> {
        val root = JSONObject(text)
        require(root.getInt("version") == 1)
        fun snapshot(o: JSONObject): Snapshot {
            val id = o.getString("id")
            val t = o.getJSONObject("track")
            val track = when (t.getString("kind")) {
                "none" -> Track.None
                "kept" -> Track.Kept(
                    FlightTrack(id, t.getString("name"), t.getString("points")),
                    if (t.isNull("original")) null else t.getString("original"),
                    if (t.isNull("preview")) null else TrackPreview.parse(t.getString("preview")),
                )
                else -> Track.Untouched
            }
            return Snapshot(id, if (o.isNull("flight")) null else Backup.flightFromJson(o.getJSONObject("flight")), track)
        }
        fun list(a: JSONArray) = List(a.length()) { a.getJSONObject(it) }
        fun land(o: JSONObject) = LandSnapshot(o.getString("id"), if (o.isNull("travel")) null else Backup.landTravelFromJson(o.getJSONObject("travel")))
        // Steps without land travels (all of them, from before there were any) have no such lists.
        fun lands(o: JSONObject, key: String) = o.optJSONArray(key)?.let { list(it).map(::land) }.orEmpty()
        fun stepsOf(key: String) = list(root.getJSONArray(key)).map { o ->
            Change(
                o.getString("label"), list(o.getJSONArray("before")).map(::snapshot), list(o.getJSONArray("after")).map(::snapshot),
                lands(o, "landBefore"), lands(o, "landAfter"),
            ) to o.getLong("at")
        }
        return stepsOf("done") to stepsOf("undone")
    }
}
