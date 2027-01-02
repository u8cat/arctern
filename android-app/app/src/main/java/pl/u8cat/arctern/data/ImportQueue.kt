package pl.u8cat.arctern.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import pl.u8cat.arctern.util.Backup
import pl.u8cat.arctern.util.FlightMerge
import java.io.File

/**
 * Imported flights that match an existing entry but disagree with it, waiting for the user's decision, and the backup
 * tracks waiting for them. One queue for the whole app, kept in a file so it survives leaving Settings and restarts.
 */
object ImportQueue {

    /**
     * A backup's track for an imported flight in a conflict: attached once the conflict is settled. Its text waits in
     * [file] ([keep]), not in memory: a backup can hold many tracks of up to 32 MB.
     */
    data class Track(val name: String, val file: File) {
        /** The track file's text; null when it can't be read (gone, or too large for the memory the app has). */
        fun text(): String? = try {
            file.readText(Charsets.UTF_8)
        } catch (e: Exception) {
            null
        } catch (e: OutOfMemoryError) {
            null
        }
    }

    private val _conflicts = MutableStateFlow<List<FlightMerge.Conflict>>(emptyList())
    val conflicts: StateFlow<List<FlightMerge.Conflict>> = _conflicts.asStateFlow()

    private val tracks = HashMap<String, Track>() // imported flight id → its track; guarded by `this`
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val saving = Mutex()
    @Volatile private var file: File? = null

    /** Where the waiting tracks' files are ([keep]), next to the queue's file. */
    @Volatile private var tracksDir: File? = null

    /**
     * Done once what an earlier run left was read back ([start]): the queue is written only after, so a write never
     * leaves out the conflicts from before.
     */
    @Volatile private var loaded: CompletableDeferred<Unit>? = null

    /**
     * At the app's start: the queue is kept in [queueFile]; what an earlier run left there is read back now, its flights
     * as the logbook takes them ([Backup.flightFromJson]) with the [reference] data, read for it: a conflict with a flight
     * it doesn't take (an airport the app doesn't know, in a queue kept over the update to 0.1.8) is left out.
     */
    fun start(queueFile: File, reference: suspend () -> ReferenceData? = { null }) {
        file = queueFile
        val dir = File(queueFile.parentFile, "import-conflict-tracks")
        tracksDir = dir
        val started = System.currentTimeMillis()
        val done = CompletableDeferred<Unit>()
        loaded = done
        val clearedBefore = synchronized(this) { cleared }
        scope.launch {
            try {
                saving.withLock {
                    val text = runCatching { queueFile.takeIf { it.exists() }?.readText() }.getOrNull()
                    val ref = if (text != null) runCatching { reference() }.getOrNull() else null
                    val saved = text?.let { runCatching { decode(it, dir, ref) }.getOrNull() }
                    if (text != null && saved == null) queueFile.delete() // unreadable: nothing to bring back
                    synchronized(this@ImportQueue) {
                        // Not after the queue was emptied meanwhile (the logbook replaced): those were for the old one.
                        if (saved != null && cleared == clearedBefore) {
                            // Conflicts queued meanwhile come after the ones from before.
                            _conflicts.update { now -> saved.first + now.filter { it !in saved.first } }
                            for ((id, t) in saved.second) tracks.putIfAbsent(id, t)
                        }
                        // Track files no conflict waits for any more: left by a run that ended before it deleted them
                        // (or wrote the queue naming them). Those the queue holds now stay, and those kept in this run,
                        // newer than its start.
                        val held = tracks.values.mapTo(HashSet()) { it.file.name }
                        dir.listFiles()?.forEach { if (it.name !in held && it.lastModified() < started) it.delete() }
                    }
                }
            } finally {
                done.complete(Unit)
            }
        }
    }

    /**
     * A backup's track file [text] for a flight in conflict, written to the queue's folder to wait there ([add]); null
     * when it can't be written (storage full, say).
     */
    fun keep(name: String, text: String): Track? {
        val dir = tracksDir ?: return null
        val f = File(dir, "${java.util.UUID.randomUUID()}.track")
        return try {
            dir.mkdirs()
            f.writeText(text, Charsets.UTF_8)
            Track(name, f)
        } catch (e: java.io.IOException) {
            f.delete()
            null
        }
    }

    /** Deletes the file of a [track] taken off the queue ([remove]) once it is attached, or can't be. */
    fun discard(track: Track?) {
        track?.file?.delete()
    }

    /**
     * Queues [conflicts] with a backup's [tracks] for their imported flights (by id), at once: a conflict settled as
     * soon as it shows finds its track waiting. Written at once ([saveNow]): the flights are in, and their conflicts
     * mustn't go if the app ends a moment later.
     */
    fun add(conflicts: List<FlightMerge.Conflict>, tracks: Map<String, Track> = emptyMap()) {
        if (conflicts.isEmpty()) return
        synchronized(this) {
            this.tracks.putAll(tracks)
            _conflicts.update { it + conflicts }
        }
        saveNow()
    }

    /** Takes [conflicts] off the queue, with the tracks waiting for them: the import that brought them was undone. */
    fun removeAll(conflicts: List<FlightMerge.Conflict>) {
        if (conflicts.isEmpty()) return
        val gone = conflicts.toSet()
        synchronized(this) {
            _conflicts.update { it.filterNot { c -> c in gone } }
            gone.forEach { discard(tracks.remove(it.imported.id)) }
        }
        saveSoon()
    }

    fun addTrack(flightId: String, track: Track) {
        synchronized(this) { tracks[flightId] = track }
        saveNow()
    }

    /**
     * Takes [conflict] off the queue, being settled; returns the track waiting for its imported flight, if any, whose
     * file the caller [discard]s once done with it.
     */
    fun remove(conflict: FlightMerge.Conflict): Track? {
        val track = synchronized(this) {
            if (conflict !in _conflicts.value) return null // a track review, say: never queued
            _conflicts.update { it - conflict }
            tracks.remove(conflict.imported.id)
        }
        saveSoon()
        return track
    }

    /** Empties the queue: the logbook it was waiting for was deleted or replaced. Written at once ([saveNow]). */
    fun clear() {
        synchronized(this) {
            cleared++
            _conflicts.value = emptyList()
            tracks.values.forEach { discard(it) }
            tracks.clear()
        }
        saveNow()
    }

    /**
     * Writes the queue [SAVE_DELAY_MS] after the last change that took conflicts or tracks off it (settling many
     * conflicts in a row writes it once), as it is when the write starts, so the last write has the latest state.
     */
    private fun saveSoon() {
        if (file == null) return
        synchronized(this) {
            pending?.cancel()
            pending = scope.launch {
                delay(SAVE_DELAY_MS)
                save(again = false)
            }
        }
    }

    /** Writes the queue now, as it is when the write starts: a write waiting ([saveSoon]) is done by this one. */
    private fun saveNow() {
        if (file == null) return
        synchronized(this) {
            pending?.cancel()
            pending = null
            scope.launch { save(again = false) }
        }
    }

    /**
     * Writes the queue as it is now. One that fails (storage full, say) leaves the last file whole and the queue in
     * memory, and is tried again a minute later, up to [MAX_RETRIES] times; the queue's next change tries afresh.
     * [again]: such a retry.
     */
    private suspend fun save(again: Boolean) {
        val target = file ?: return
        loaded?.await()
        saving.withLock {
            if (!again) failures = 0
            val part = File(target.path + ".part")
            val saved = try {
                val (conflicts, waiting) = synchronized(this@ImportQueue) { _conflicts.value to tracks.toMap() }
                if (conflicts.isEmpty()) {
                    target.delete()
                    true
                } else {
                    part.writeText(encode(conflicts, waiting))
                    part.renameTo(target)
                }
            } catch (e: Exception) {
                false
            } catch (e: OutOfMemoryError) {
                false
            }
            retry?.cancel()
            if (saved) {
                failures = 0
            } else {
                part.delete()
                if (++failures <= MAX_RETRIES) {
                    retry = scope.launch {
                        delay(RETRY_MS)
                        save(again = true)
                    }
                }
            }
        }
    }

    private var pending: Job? = null // the write after the last change; guarded by `this`
    private var cleared = 0 // how many times the queue was emptied ([clear]); guarded by `this`
    private var retry: Job? = null // under [saving]
    private var failures = 0 // writes failed in a row since the queue last changed; under [saving]
    private const val SAVE_DELAY_MS = 1_000L
    private const val RETRY_MS = 60_000L
    private const val MAX_RETRIES = 3

    /** The queue as JSON; flights as in a backup ([Backup.flightToJson]), a waiting track by its file's name in the queue's folder. */
    internal fun encode(conflicts: List<FlightMerge.Conflict>, tracks: Map<String, Track>): String = JSONObject()
        .put("version", 1)
        .put("conflicts", JSONArray().apply {
            conflicts.forEach { put(JSONObject().put("existing", Backup.flightToJson(it.existing)).put("imported", Backup.flightToJson(it.imported))) }
        })
        .put("tracks", JSONArray().apply {
            tracks.forEach { (id, t) -> put(JSONObject().put("flightId", id).put("name", t.name).put("file", t.file.name)) }
        })
        .toString()

    /**
     * The queue [encode] wrote; null for another version. A waiting track is its file in [dir] (left out when that is
     * gone); one written into the queue's file itself (`text`, before the files) is written to [dir] now. Its flights
     * come in as the logbook takes them with [ref] ([Backup.flightFromJson]); a conflict one of whose flights it doesn't
     * take is left out (its track with it).
     */
    internal fun decode(text: String, dir: File? = tracksDir, ref: ReferenceData? = null): Pair<List<FlightMerge.Conflict>, Map<String, Track>>? {
        val o = JSONObject(text)
        if (o.optInt("version") != 1) return null
        val conflicts = o.getJSONArray("conflicts").let { a ->
            (0 until a.length()).mapNotNull { i ->
                a.getJSONObject(i).let {
                    val existing = Backup.flightFromJson(it.getJSONObject("existing"), ref).flight ?: return@mapNotNull null
                    val imported = Backup.flightFromJson(it.getJSONObject("imported"), ref).flight ?: return@mapNotNull null
                    FlightMerge.Conflict(existing, imported)
                }
            }
        }
        val kept = conflicts.mapTo(HashSet()) { it.imported.id }
        val tracks = LinkedHashMap<String, Track>()
        o.optJSONArray("tracks")?.let { a ->
            for (i in 0 until a.length()) {
                val t = a.getJSONObject(i)
                val name = t.getString("name")
                val waiting = when {
                    dir == null -> null
                    // Only a name in the folder: the file holds no path.
                    !t.isNull("file") -> t.getString("file").takeIf { it == File(it).name }?.let { File(dir, it) }?.takeIf { it.isFile }?.let { Track(name, it) }
                    !t.isNull("text") -> {
                        dir.mkdirs()
                        Track(name, File(dir, "${java.util.UUID.randomUUID()}.track").also { it.writeText(t.getString("text"), Charsets.UTF_8) })
                    }
                    else -> null
                }
                val id = t.getString("flightId")
                // The track of a conflict left out goes with it.
                if (waiting != null) {
                    if (id in kept) tracks[id] = waiting else waiting.file.delete()
                }
            }
        }
        return conflicts to tracks
    }
}
