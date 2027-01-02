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

        /**
         * The track's points, the file it came from (null: none kept) and its preview. The file is a copy in the
         * history's folder ([start]), not its text: a track file can be 32 MB, and several steps may keep one.
         */
        class Kept(val track: FlightTrack, val original: File?, val preview: TrackPreview?) : Track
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

    /**
     * Where the steps keep their copies of track files ([Track.Kept.original]): not in the app's cache, which Android may
     * clear while a step still needs them, and not in Android's backup.
     */
    @Volatile private var tracksDir: File? = null

    /** The cache file's writes and deletions, one at a time, outside [lock]: edits don't wait for a write. */
    private val writing = Mutex()
    private var asked = 0L // under [lock]: counts the states of the history asked to be written (or deleted)
    private var written = 0L // under [writing]: the newest of them written; an older one isn't written after it

    /**
     * At the app's start: the history is kept in [cacheFile] between runs, its copies of track files in [tracksDir]; what
     * is saved there is read back now, its flights as the logbook takes them ([Backup.flightFromJson]) with the
     * [reference] data, read for it: a history with a flight it doesn't take (an airport the app doesn't know, in one kept
     * over the update to 0.1.8) isn't read back at all, as a step without it would undo wrongly. Copies an older version
     * kept next to the cache file are moved to [tracksDir].
     */
    fun start(cacheFile: File, tracksDir: File, reference: suspend () -> ReferenceData? = { null }) {
        file = cacheFile
        this.tracksDir = tracksDir
        val olderDir = File(cacheFile.parentFile, "edit-history-tracks")
        scope.launch {
            lock.withLock {
                val text = runCatching { cacheFile.takeIf { it.exists() }?.readText() }.getOrNull()
                val ref = if (text != null) runCatching { reference() }.getOrNull() else null
                val saved = text?.let { runCatching { decode(it, tracksDir, ref, olderDir) }.getOrNull() }
                // Those an older version kept in the cache that no step took over.
                if (olderDir.absoluteFile != tracksDir.absoluteFile) {
                    olderDir.listFiles()?.forEach { it.delete() }
                    olderDir.delete()
                }
                if (saved == null) {
                    if (text != null) cacheFile.delete() // unreadable (from another version, say): start afresh
                    sweep() // copies of a history not read back
                    return@withLock
                }
                steps.import(saved.first, saved.second)
                sweep()
                publish()
            }
        }
    }

    /** The app went to the background: the history goes to the cache, in case Android closes the app meanwhile. */
    fun saveSoon() {
        val target = file ?: return
        scope.launch {
            // The steps as they are now, taken under the lock; encoded and written outside it, part by part.
            val (version, exported) = lock.withLock {
                sweep() // the copies of steps gone from the window meanwhile
                asked++
                asked to steps.export(System.currentTimeMillis())
            }
            val (done, undone) = exported
            writing.withLock {
                if (version <= written) return@withLock // a newer state is written already
                val part = File(target.path + ".part")
                val saved = try {
                    if (done.isEmpty() && undone.isEmpty()) {
                        target.delete()
                        true
                    } else {
                        part.bufferedWriter(Charsets.UTF_8).use { encodeTo(it, done, undone) }
                        part.renameTo(target)
                    }
                } catch (e: Exception) {
                    false // storage full, say
                } catch (e: OutOfMemoryError) {
                    false
                }
                written = version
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
            val landBefore = repo.allLandTravels().associateBy { it.id }
            val tracksBefore = trackIds.associateWith { track(repo, it) }
            // Only the flights the change writes are read, each just before its first write (FlightRepository keeps
            // them), and again after it: not the whole logbook twice.
            val (result, wrote) = repo.journaled { block() }
            val after = repo.getMany(wrote.keys + trackIds).associateBy { it.id }
            val landAfter = repo.allLandTravels().associateBy { it.id }
            val tracksAfter = trackIds.associateWith { track(repo, it) }
            // A flight listed for its track that the change didn't write is as it was.
            fun before(id: String): Flight? = if (id in wrote) wrote[id] else after[id]
            val sameTracks = withContext(Dispatchers.IO) { trackIds.filter { same(tracksBefore.getValue(it), tracksAfter.getValue(it)) }.toSet() }
            val ids = (changedFlights(wrote, after) + trackIds.filter { it !in sameTracks }).distinct()
            val landIds = (landBefore.keys + landAfter.keys).filter { landBefore[it] != landAfter[it] }
            val change = if (ids.isEmpty() && landIds.isEmpty()) null else Change(
                label,
                ids.map { Snapshot(it, before(it), tracksBefore[it] ?: Track.Untouched) },
                ids.map { Snapshot(it, after[it], tracksAfter[it] ?: Track.Untouched) },
                landIds.map { LandSnapshot(it, landBefore[it]) },
                landIds.map { LandSnapshot(it, landAfter[it]) },
            )
            // The copies of track files the step doesn't keep go now.
            val kept = change?.let { c -> (c.before + c.after).mapNotNullTo(HashSet()) { (it.track as? Track.Kept)?.original } }.orEmpty()
            val copies = (tracksBefore.values + tracksAfter.values).mapNotNull { (it as? Track.Kept)?.original }.filter { it !in kept }
            if (copies.isNotEmpty()) withContext(Dispatchers.IO) { copies.forEach { it.delete() } }
            if (change == null) return@withLock result to null
            steps.push(change, System.currentTimeMillis())
            publish()
            result to change
        }

    /**
     * The flights a change wrote ([written]: each as it was before, null when it wasn't there) that differ now ([after]:
     * those still there, by id), as a read of the whole logbook before and after listed them: those there before by
     * their flight date then, newest first, then those added, by theirs (a date's in the order first written).
     */
    internal fun changedFlights(written: Map<String, Flight?>, after: Map<String, Flight>): List<String> {
        val (had, added) = written.keys.filter { written[it] != after[it] }.partition { written[it] != null }
        return had.sortedByDescending { written.getValue(it)!!.flightDate } + added.sortedByDescending { after.getValue(it).flightDate }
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
        val version = ++asked
        withContext(Dispatchers.IO) {
            // Not to be read back after a crash, nor written again by a write of the steps before.
            writing.withLock {
                file?.delete()
                if (version > written) written = version
            }
            sweep() // every copy
        }
        publish()
    }

    /** A flight's track as a step keeps it: its original file copied to the history's folder ([keepOriginal]). */
    private suspend fun track(repo: FlightRepository, id: String): Track =
        repo.track(id)?.let { Track.Kept(it, keepOriginal(repo, id), repo.trackPreview(id)) } ?: Track.None

    /** A copy of the flight's original track file in [tracksDir]; null when it has none, or it can't be copied. */
    private suspend fun keepOriginal(repo: FlightRepository, id: String): File? {
        val dir = tracksDir ?: return null
        val copy = File(dir, "${java.util.UUID.randomUUID()}.track")
        return try {
            withContext(Dispatchers.IO) { dir.mkdirs() }
            copy.takeIf { repo.copyTrackFile(id, it) }
        } catch (e: java.io.IOException) {
            withContext(Dispatchers.IO) { copy.delete() }
            null // storage full, say: the step keeps the track without its file
        }
    }

    /** Whether two snapshots of a track are the same. Blocking (compares the files): call off the main thread. */
    private fun same(a: Track, b: Track): Boolean = when {
        a is Track.Kept && b is Track.Kept -> a.track == b.track && sameContent(a.original, b.original)
        else -> a == b
    }

    /** Whether two files (null: none) hold the same bytes. */
    internal fun sameContent(a: File?, b: File?): Boolean {
        if (a == null || b == null) return a == null && b == null
        if (a.length() != b.length()) return false
        val x = ByteArray(64 * 1024)
        val y = ByteArray(64 * 1024)
        a.inputStream().use { ia ->
            b.inputStream().use { ib ->
                while (true) {
                    val n = fill(ia, x)
                    if (n != fill(ib, y)) return false
                    if (n == 0) return true
                    for (i in 0 until n) if (x[i] != y[i]) return false
                }
            }
        }
    }

    /** Reads into [buffer] until it is full or the stream ends; how many bytes it read. */
    private fun fill(input: java.io.InputStream, buffer: ByteArray): Int {
        var n = 0
        while (n < buffer.size) {
            val r = input.read(buffer, n, buffer.size - n)
            if (r < 0) break
            n += r
        }
        return n
    }

    /**
     * Under [lock], off the main thread: deletes the copies of track files in [tracksDir] that no step keeps (steps gone
     * from the window, or copies of a history not read back).
     */
    private fun sweep() {
        val dir = tracksDir ?: return
        val (done, undone) = steps.export(System.currentTimeMillis())
        val held = HashSet<String>()
        for ((c, _) in done + undone) for (s in c.before + c.after) (s.track as? Track.Kept)?.original?.let { held += it.name }
        dir.listFiles()?.forEach { if (it.name !in held) it.delete() }
    }

    /**
     * Puts the flights (and tracks, where kept) and the land travels back as the snapshots have them: the flights to
     * delete in one transaction, those to put back in another, then the tracks, deleted and put back, each at once.
     */
    private suspend fun apply(repo: FlightRepository, snapshots: List<Snapshot>, land: List<LandSnapshot>) {
        land.filter { it.travel == null }.forEach { repo.deleteLandTravel(it.id) }
        val travels = land.mapNotNull { it.travel }
        if (travels.isNotEmpty()) repo.saveLandTravels(travels) // replaces each by its id
        repo.deleteAll(snapshots.filter { it.flight == null }.map { it.id }) // with their tracks
        val present = snapshots.filter { it.flight != null }
        if (present.isNotEmpty()) repo.addAll(present.map { it.flight!! }) // replaces each flight by its id
        repo.deleteTracks(present.filter { it.track == Track.None }.map { it.id })
        repo.putTracksFrom(present.mapNotNull { s ->
            (s.track as? Track.Kept)?.let { t -> Triple(t.track, t.original, t.preview ?: TrackPreview.of(Tracks.decode(t.track.points))) }
        })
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

    /** [encodeTo] as one text. */
    internal fun encode(done: List<Pair<Change, Long>>, undone: List<Pair<Change, Long>>): String =
        java.io.StringWriter().also { encodeTo(it, done, undone) }.toString()

    /**
     * Writes the steps as JSON for the cache file to [w], one snapshot at a time (never the whole history as one text):
     * each step with when it was made; flights and land travels as in a backup ([Backup.flightToJson],
     * [Backup.landTravelToJson]), the land travels only in steps that changed some; a kept track's original file by the
     * name of its copy in the history's folder (`originalFile`).
     */
    internal fun encodeTo(w: java.io.Writer, done: List<Pair<Change, Long>>, undone: List<Pair<Change, Long>>) {
        fun snapshot(s: Snapshot) = JSONObject()
            .put("id", s.id)
            .put("flight", s.flight?.let { Backup.flightToJson(it) } ?: JSONObject.NULL)
            .put("track", when (val t = s.track) {
                Track.Untouched -> JSONObject().put("kind", "untouched")
                Track.None -> JSONObject().put("kind", "none")
                is Track.Kept -> JSONObject().put("kind", "kept").put("name", t.track.name).put("points", t.track.points)
                    .put("originalFile", t.original?.name ?: JSONObject.NULL).put("preview", t.preview?.toJson() ?: JSONObject.NULL)
            })
        fun land(s: LandSnapshot) = JSONObject().put("id", s.id).put("travel", s.travel?.let { Backup.landTravelToJson(it) } ?: JSONObject.NULL)
        fun <T> array(key: String, items: List<T>, json: (T) -> JSONObject) {
            w.write(",")
            w.write(JSONObject.quote(key))
            w.write(":[")
            items.forEachIndexed { i, item ->
                if (i > 0) w.write(",")
                w.write(json(item).toString())
            }
            w.write("]")
        }
        fun steps(key: String, list: List<Pair<Change, Long>>) {
            w.write(",")
            w.write(JSONObject.quote(key))
            w.write(":[")
            list.forEachIndexed { i, (c, at) ->
                if (i > 0) w.write(",")
                w.write("{\"at\":$at,\"label\":")
                w.write(JSONObject.quote(c.label))
                array("before", c.before, ::snapshot)
                array("after", c.after, ::snapshot)
                if (c.landBefore.isNotEmpty() || c.landAfter.isNotEmpty()) {
                    array("landBefore", c.landBefore, ::land)
                    array("landAfter", c.landAfter, ::land)
                }
                w.write("}")
            }
            w.write("]")
        }
        w.write("{\"version\":1")
        steps("done", done)
        steps("undone", undone)
        w.write("}")
    }

    /**
     * The steps [encode] wrote; throws when the text isn't such a file. A kept track's original is its copy in [dir]
     * (none when that is gone), or in [olderDir], where an older version kept them, moved to [dir] now; one written into
     * the file itself (`original`, before copies) is copied there now. Its flights come in as the logbook takes them
     * with [ref] ([Backup.flightFromJson]); one it doesn't take makes the whole file unreadable.
     */
    internal fun decode(
        text: String, dir: File? = tracksDir, ref: ReferenceData? = null, olderDir: File? = null,
    ): Pair<List<Pair<Change, Long>>, List<Pair<Change, Long>>> {
        val root = JSONObject(text)
        require(root.getInt("version") == 1)
        // [old] moved (else copied) to [to]; null when neither can be done.
        fun moved(old: File, to: File): File? = try {
            to.parentFile?.mkdirs()
            if (old.renameTo(to)) to else old.copyTo(to, overwrite = true)
        } catch (e: java.io.IOException) {
            to.delete()
            null
        }
        fun original(t: JSONObject): File? = when {
            // Only a name in the folder: the file holds no path.
            !t.isNull("originalFile") -> dir?.let { d ->
                t.getString("originalFile").takeIf { it == File(it).name }?.let { name ->
                    File(d, name).takeIf { it.isFile } ?: olderDir?.let { File(it, name) }?.takeIf { it.isFile }?.let { moved(it, File(d, name)) }
                }
            }
            !t.isNull("original") -> dir?.let { d ->
                d.mkdirs()
                File(d, "${java.util.UUID.randomUUID()}.track").also { it.writeText(t.getString("original"), Charsets.UTF_8) }
            }
            else -> null
        }
        fun snapshot(o: JSONObject): Snapshot {
            val id = o.getString("id")
            val t = o.getJSONObject("track")
            val track = when (t.getString("kind")) {
                "none" -> Track.None
                "kept" -> Track.Kept(
                    FlightTrack(id, t.getString("name"), t.getString("points")),
                    original(t),
                    if (t.isNull("preview")) null else TrackPreview.parse(t.getString("preview")),
                )
                else -> Track.Untouched
            }
            val flight = if (o.isNull("flight")) null
            else Backup.flightFromJson(o.getJSONObject("flight"), ref).flight ?: throw IllegalStateException("A flight the logbook doesn't take")
            return Snapshot(id, flight, track)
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
