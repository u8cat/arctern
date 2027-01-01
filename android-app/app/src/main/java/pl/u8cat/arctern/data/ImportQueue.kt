package pl.u8cat.arctern.data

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

    /** A backup's track for an imported flight in a conflict: attached once the conflict is settled. */
    data class Track(val name: String, val text: String)

    private val _conflicts = MutableStateFlow<List<FlightMerge.Conflict>>(emptyList())
    val conflicts: StateFlow<List<FlightMerge.Conflict>> = _conflicts.asStateFlow()

    private val tracks = HashMap<String, Track>() // imported flight id → its track; guarded by `this`
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val saving = Mutex()
    @Volatile private var file: File? = null

    /** At the app's start: the queue is kept in [queueFile]; what an earlier run left there is read back now. */
    fun start(queueFile: File) {
        file = queueFile
        scope.launch {
            saving.withLock {
                val text = runCatching { queueFile.takeIf { it.exists() }?.readText() }.getOrNull() ?: return@withLock
                val saved = runCatching { decode(text) }.getOrNull()
                if (saved == null) {
                    queueFile.delete() // unreadable: nothing to bring back
                    return@withLock
                }
                synchronized(this@ImportQueue) {
                    // Conflicts queued meanwhile come after the ones from before.
                    _conflicts.update { now -> saved.first + now.filter { it !in saved.first } }
                    for ((id, t) in saved.second) tracks.putIfAbsent(id, t)
                }
            }
        }
    }

    /**
     * Queues [conflicts] with a backup's [tracks] for their imported flights (by id), at once: a conflict settled as
     * soon as it shows finds its track waiting.
     */
    fun add(conflicts: List<FlightMerge.Conflict>, tracks: Map<String, Track> = emptyMap()) {
        if (conflicts.isEmpty()) return
        synchronized(this) {
            this.tracks.putAll(tracks)
            _conflicts.update { it + conflicts }
        }
        saveSoon()
    }

    /** Takes [conflicts] off the queue, with the tracks waiting for them: the import that brought them was undone. */
    fun removeAll(conflicts: List<FlightMerge.Conflict>) {
        if (conflicts.isEmpty()) return
        val gone = conflicts.toSet()
        synchronized(this) {
            _conflicts.update { it.filterNot { c -> c in gone } }
            gone.forEach { tracks.remove(it.imported.id) }
        }
        saveSoon()
    }

    fun addTrack(flightId: String, track: Track) {
        synchronized(this) { tracks[flightId] = track }
        saveSoon()
    }

    /** Takes [conflict] off the queue, being settled; returns the track waiting for its imported flight, if any. */
    fun remove(conflict: FlightMerge.Conflict): Track? {
        val track = synchronized(this) {
            if (conflict !in _conflicts.value) return null // a track review, say: never queued
            _conflicts.update { it - conflict }
            tracks.remove(conflict.imported.id)
        }
        saveSoon()
        return track
    }

    /** Empties the queue: the logbook it was waiting for was deleted or replaced. */
    fun clear() {
        synchronized(this) {
            _conflicts.value = emptyList()
            tracks.clear()
        }
        saveSoon()
    }

    /**
     * Writes the queue as it is when the write starts, so the last write has the latest state. One that fails (storage
     * full, say) leaves the last file whole and the queue in memory, and is tried again a minute later, up to
     * [MAX_RETRIES] times; the queue's next change tries afresh. [again]: such a retry.
     */
    private fun saveSoon(again: Boolean = false) {
        val target = file ?: return
        scope.launch {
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
                            saveSoon(again = true)
                        }
                    }
                }
            }
        }
    }

    private var retry: Job? = null // under [saving]
    private var failures = 0 // writes failed in a row since the queue last changed; under [saving]
    private const val RETRY_MS = 60_000L
    private const val MAX_RETRIES = 3

    /** The queue as JSON; flights as in a backup ([Backup.flightToJson]). */
    internal fun encode(conflicts: List<FlightMerge.Conflict>, tracks: Map<String, Track>): String = JSONObject()
        .put("version", 1)
        .put("conflicts", JSONArray().apply {
            conflicts.forEach { put(JSONObject().put("existing", Backup.flightToJson(it.existing)).put("imported", Backup.flightToJson(it.imported))) }
        })
        .put("tracks", JSONArray().apply {
            tracks.forEach { (id, t) -> put(JSONObject().put("flightId", id).put("name", t.name).put("text", t.text)) }
        })
        .toString()

    internal fun decode(text: String): Pair<List<FlightMerge.Conflict>, Map<String, Track>>? {
        val o = JSONObject(text)
        if (o.optInt("version") != 1) return null
        val conflicts = o.getJSONArray("conflicts").let { a ->
            (0 until a.length()).map { i ->
                a.getJSONObject(i).let { FlightMerge.Conflict(Backup.flightFromJson(it.getJSONObject("existing")), Backup.flightFromJson(it.getJSONObject("imported"))) }
            }
        }
        val tracks = o.optJSONArray("tracks")?.let { a ->
            (0 until a.length()).associate { i -> a.getJSONObject(i).let { it.getString("flightId") to Track(it.getString("name"), it.getString("text")) } }
        }.orEmpty()
        return conflicts to tracks
    }
}
