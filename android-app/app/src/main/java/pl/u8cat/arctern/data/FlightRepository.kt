package pl.u8cat.arctern.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import pl.u8cat.arctern.util.Tracks
import java.io.File

/**
 * Flights and their tracks: track positions in the database, the original track files in [files], and each track's
 * [TrackPreview] in [previews] (app data only, never exported; kept in step with the tracks here). [logbookReplaced]
 * runs when every flight is deleted or replaced.
 */
class FlightRepository(
    private val dao: FlightDao,
    private val tracks: TrackDao,
    private val files: TrackFiles,
    private val previews: TrackFiles,
    private val logbookReplaced: () -> Unit = {},
) {

    val allFlights: Flow<List<Flight>> = dao.observeAll()

    suspend fun getAll(): List<Flight> = dao.getAll()

    suspend fun add(flight: Flight) = dao.insert(flight)

    suspend fun addAll(flights: List<Flight>) = dao.insertAll(flights)

    suspend fun update(flight: Flight) = dao.update(flight)

    suspend fun updateAll(flights: List<Flight>) = dao.updateAll(flights)

    suspend fun delete(id: String) {
        dao.delete(id)
        tracks.delete(id)
        io { files.delete(id); previews.delete(id) }
    }

    suspend fun clear() {
        dao.clear()
        tracks.clear()
        io { files.clear(); previews.clear(); logbookReplaced() }
    }

    suspend fun replaceAll(flights: List<Flight>) {
        dao.replaceAll(flights)
        tracks.clear()
        io { files.clear(); previews.clear(); logbookReplaced() }
    }

    suspend fun track(flightId: String): FlightTrack? = tracks.get(flightId)

    suspend fun trackList(): List<TrackInfo> = tracks.list()

    /**
     * Saves a track with its [preview]; [original] is the file it came from, kept for backups (null: none kept).
     */
    suspend fun putTrack(track: FlightTrack, original: String?, preview: TrackPreview) {
        tracks.put(track)
        io {
            if (original != null) files.save(track.flightId, original) else files.delete(track.flightId)
            previews.save(track.flightId, preview.toJson())
        }
    }

    suspend fun deleteTrack(flightId: String) {
        tracks.delete(flightId)
        io { files.delete(flightId); previews.delete(flightId) }
    }

    /**
     * The preview of a flight's track, or null without a track. One missing (a track attached before previews, or a
     * preview from another version) is worked out from the original file, else the stored positions, and saved.
     */
    suspend fun trackPreview(flightId: String): TrackPreview? {
        io { previews.read(flightId) }?.let { TrackPreview.parse(it) }?.let { return it }
        val preview = withContext(Dispatchers.Default) {
            io { files.read(flightId) }?.let { TrackPreview.of(Tracks.parse(it)) }
                ?: tracks.get(flightId)?.let { TrackPreview.of(Tracks.decode(it.points)) }
        } ?: return null
        io { previews.save(flightId, preview.toJson()) }
        return preview
    }

    /** Works out the previews that are missing, ahead of time (at start-up, for tracks attached before previews). */
    suspend fun prepareTrackPreviews() {
        for (info in tracks.list()) {
            if (io { previews.read(info.flightId) }?.let { TrackPreview.parse(it) } == null) trackPreview(info.flightId)
        }
    }

    suspend fun hasTrackFile(flightId: String): Boolean = io { files.has(flightId) }

    suspend fun trackFile(flightId: String): String? = io { files.read(flightId) }

    fun count(): Flow<Int> = dao.count()

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    companion object {
        @Volatile
        private var instance: FlightRepository? = null

        fun get(context: Context): FlightRepository =
            instance ?: synchronized(this) {
                instance ?: AppDatabase.get(context).let {
                    FlightRepository(
                        it.flightDao(), it.trackDao(), TrackFiles(File(context.filesDir, "tracks")),
                        // Worked out from the tracks, so out of the device's own backups too.
                        TrackFiles(File(context.noBackupFilesDir, "track-previews")),
                        // What waits for the old logbook goes with it: the connection rule for the flights from before
                        // v2, and import conflicts.
                        logbookReplaced = {
                            context.applicationContext.getSharedPreferences(AppDatabase.DATA_UPDATES, Context.MODE_PRIVATE)
                                .edit { remove(AppDatabase.CONNECTIONS_PENDING) }
                            ImportQueue.clear()
                        },
                    )
                }.also { instance = it }
            }
    }
}
