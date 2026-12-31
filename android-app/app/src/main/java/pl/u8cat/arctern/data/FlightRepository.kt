package pl.u8cat.arctern.data

import android.content.Context
import androidx.core.content.edit
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import pl.u8cat.arctern.util.Tracks
import java.io.File

/**
 * Flights with their payments, the aircraft they link to (with their seat maps), and their tracks: track positions in the database, the
 * original track files in [files], and each track's [TrackPreview] in [previews] (app data only, never exported; kept
 * in step with the tracks here). Aircraft photos are files in [photos]. [logbookReplaced] runs when every flight is
 * deleted or replaced.
 */
class FlightRepository(
    private val db: AppDatabase,
    private val dao: FlightDao,
    private val tracks: TrackDao,
    private val paymentDao: PaymentDao,
    private val aircraftDao: AircraftDao,
    private val seatMapDao: SeatMapDao,
    private val files: TrackFiles,
    private val previews: TrackFiles,
    private val photos: File,
    private val logbookReplaced: () -> Unit = {},
) {

    /** Every flight with its payments, as one consistent read whenever either changes. */
    val allFlights: Flow<List<Flight>> = dao.observeAll().map { list -> list.map { it.toFlight() } }

    suspend fun getAll(): List<Flight> = dao.getAll().map { it.toFlight() }

    /** The flight with [id], or null. */
    suspend fun get(id: String): Flight? = getAll().firstOrNull { it.id == id }

    /** Deletes aircraft no flight links to that have nothing but their registration. */
    suspend fun deleteBareAircraft() = dao.deleteBareUnusedAircraft()

    /** Adds a flight, or replaces the one with its id (payments included). */
    suspend fun add(flight: Flight) = dao.save(listOf(flight), insert = true)

    suspend fun addAll(flights: List<Flight>) = dao.save(flights, insert = true)

    /** Updates a flight still in the logbook, payments included; one deleted meanwhile stays deleted. */
    suspend fun update(flight: Flight) = dao.save(listOf(flight), insert = false)

    suspend fun updateAll(flights: List<Flight>) = dao.save(flights, insert = false)

    suspend fun delete(id: String) {
        dao.deleteFlight(id) // with its payments
        tracks.delete(id)
        io { files.delete(id); previews.delete(id) }
    }

    suspend fun clear() {
        dao.clearAll()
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

    // Payment methods (points programs among them) and payees.

    val paymentBook: Flow<PaymentBook> =
        combine(paymentDao.observeMethods(), paymentDao.observePayees()) { m, p -> PaymentBook(m, p) }

    suspend fun paymentBook(): PaymentBook = PaymentBook(paymentDao.methods(), paymentDao.payees())

    /** Adds a method (id 0) or updates it; gives its id. */
    suspend fun saveMethod(m: PaymentMethod): Long = if (m.id == 0L) paymentDao.insertMethod(m) else m.id.also { paymentDao.updateMethod(m) }

    /** Adds a payee (id 0) or updates it; the built-in ones stay as they are. Gives its id. */
    suspend fun savePayee(p: Payee): Long = when {
        p.builtIn -> p.id
        p.id == 0L -> paymentDao.insertPayee(p)
        else -> p.id.also { paymentDao.updatePayee(p) }
    }

    /** How many payments use a method or payee: one in use can't be deleted, only merged. */
    suspend fun methodUses(id: Long): Int = paymentDao.methodUses(id)
    suspend fun payeeUses(id: Long): Int = paymentDao.payeeUses(id)

    /** Deletes a method or payee no longer used; false when it is. */
    suspend fun deleteMethod(id: Long): Boolean = (paymentDao.methodUses(id) == 0).also { if (it) paymentDao.deleteMethod(id) }
    suspend fun deletePayee(id: Long): Boolean = (paymentDao.payeeUses(id) == 0).also { if (it) paymentDao.deletePayee(id) }

    /** Moves everything that uses [from] to [into], and deletes [from]. */
    suspend fun mergeMethod(from: Long, into: Long) = paymentDao.mergeMethod(from, into)
    suspend fun mergePayee(from: Long, into: Long) = paymentDao.mergePayee(from, into)

    /**
     * [flights] whose payments refer to [book]'s ids (a backup's, or a CSV file's), referring to the user's instead:
     * methods and payees matched by type and name, and made when the user has none (a points method with the file's
     * unit and value). The built-in payees stay themselves.
     */
    suspend fun adopt(flights: List<Flight>, book: PaymentBook): List<Flight> {
        if (flights.none { it.payments.isNotEmpty() }) return flights
        return db.withTransaction {
            val mine = paymentBook()
            val methods = HashMap<Long, Long>()
            val payees = HashMap<Long, Long>()
            suspend fun adoptMethod(id: Long?): Long? {
                val m = book.method(id) ?: return null
                methods[m.id]?.let { return it }
                val local = mine.findMethod(m.name, m.type)?.id ?: paymentDao.insertMethod(m.copy(id = 0))
                return local.also { methods[m.id] = it }
            }
            suspend fun adoptPayee(id: Long?): Long? {
                val p = book.payee(id) ?: return null
                payees[p.id]?.let { return it }
                val local = when (p.type) {
                    Payee.Type.TICKET_AIRLINE -> Payee.TICKET_AIRLINE
                    Payee.Type.OPERATING_AIRLINE -> Payee.OPERATING_AIRLINE
                    else -> mine.findPayee(p.name, p.type)?.id ?: paymentDao.insertPayee(p.copy(id = 0))
                }
                return local.also { payees[p.id] = it }
            }
            flights.map { f ->
                if (f.payments.isEmpty()) f
                else f.copy(payments = f.payments.map { it.copy(method = adoptMethod(it.method), payee = adoptPayee(it.payee)) })
            }
        }
    }

    /**
     * Replaces the whole logbook with a backup's: its flights, payment methods, payees, aircraft and seat maps (all with
     * their ids; the built-in payees stay). Tracks go; the backup's are restored after. Gives how many seat maps it stored.
     */
    suspend fun replaceLogbook(flights: List<Flight>, book: PaymentBook, aircraft: List<Aircraft>, seatMaps: List<SeatMap> = emptyList()): Int {
        val stored = db.withTransaction {
            dao.clear() // with every payment
            paymentDao.clearMethods()
            paymentDao.clearPayees()
            aircraftDao.clear()
            seatMapDao.clear() // with their parts
            book.methods.forEach { paymentDao.insertMethod(it) }
            book.payees.filter { !it.builtIn }.forEach { paymentDao.insertPayee(it) }
            // Each map of the type of an aircraft using it when it has none (backups from before types).
            val maps = seatMaps.filter { it.id != 0L && it.problem() == null }
                .map { m -> seatMapDao.save(m.copy(typeCode = m.typeCode.ifBlank { aircraft.firstOrNull { it.seatMapId == m.id && it.typeCode.isNotBlank() }?.typeCode.orEmpty() })) }
                .toSet()
            // Photos come after, with [setPhoto].
            aircraft.forEach { aircraftDao.insert(it.copy(photo = "", seatMapId = it.seatMapId?.takeIf { id -> id in maps })) }
            dao.save(flights, insert = true, keepBare = true) // the photos come after: see deleteBareAircraft
            maps.size
        }
        tracks.clear()
        io {
            files.clear(); previews.clear()
            photos.listFiles()?.forEach { it.delete() }
            logbookReplaced()
        }
        return stored
    }

    // Aircraft.

    val aircraft: Flow<List<Aircraft>> = aircraftDao.observeAll()

    suspend fun allAircraft(): List<Aircraft> = aircraftDao.getAll()

    suspend fun updateAircraft(a: Aircraft) = aircraftDao.update(a)

    /** An aircraft photo's file ([Aircraft.photo]). */
    fun photoFile(name: String): File = File(photos, name)

    /**
     * Sets an aircraft's photo to [jpeg] (null: none), under a new file name so screens showing the old one notice;
     * the old file goes.
     */
    suspend fun setPhoto(aircraftId: Long, jpeg: ByteArray?, credit: String? = null) {
        val a = aircraftDao.get(aircraftId) ?: return
        val name = if (jpeg == null) "" else "$aircraftId-${System.currentTimeMillis()}.jpg"
        io {
            if (jpeg != null) {
                photos.mkdirs()
                File(photos, name).writeBytes(jpeg)
            }
            if (a.photo.isNotEmpty()) File(photos, a.photo).delete()
        }
        aircraftDao.update(a.copy(photo = name, photoCredit = credit ?: if (jpeg == null) "" else a.photoCredit))
    }

    /**
     * A backup's aircraft and seat maps added to the user's: each aircraft fills in what the user's aircraft with its
     * registration lacks (one made when there is none, linked to the flights with that registration when they are saved
     * next), its seat map too (one of [seatMaps], by the backup's ids; aircraft sharing one there share one here). Every
     * map of [seatMaps] is added, one the user has already (the same in all but its id) not again. [photo] reads an
     * aircraft's photo from the backup (null: none or unreadable), used only where the user's has none. Gives how many
     * of the maps were added, and how many the user had already.
     */
    suspend fun addAircraft(list: List<Aircraft>, seatMaps: List<SeatMap> = emptyList(), photo: suspend (Aircraft) -> ByteArray?): Pair<Int, Int> {
        val mine = aircraftDao.getAll().associateBy { Aircraft.key(it.registration) }
        val maps = seatMaps.filter { it.problem() == null }.associateBy { it.id }
        val have = allSeatMaps().associateBy { it.normalized().copy(id = 0) }
        val added = HashMap<Long, Long>()
        var saved = 0
        suspend fun mapFor(map: SeatMap): Long =
            added.getOrPut(map.id) { have[map.normalized().copy(id = 0)]?.id ?: seatMapDao.save(map.copy(id = 0)).also { saved++ } }
        suspend fun mapFor(a: Aircraft): Long? {
            val map = maps[a.seatMapId ?: return null] ?: return null
            return mapFor(map)
        }
        for (a in list) {
            val key = Aircraft.key(a.registration).ifEmpty { continue }
            val local = mine[key]
            fun pick(m: String, b: String) = m.ifBlank { b }
            val merged = if (local == null) a.copy(id = 0, registration = key, photo = "", photoCredit = "", seatMapId = mapFor(a))
            else local.copy(
                model = pick(local.model, a.model), typeCode = pick(local.typeCode, a.typeCode),
                serialNumber = pick(local.serialNumber, a.serialNumber), built = pick(local.built, a.built),
                modeS = pick(local.modeS, a.modeS), airline = pick(local.airline, a.airline),
                airlineCode = pick(local.airlineCode, a.airlineCode), operator = pick(local.operator, a.operator),
                operatorCode = pick(local.operatorCode, a.operatorCode), country = pick(local.country, a.country),
                seats = pick(local.seats, a.seats), seatMapId = local.seatMapId ?: mapFor(a),
            )
            val id = if (local == null) aircraftDao.insert(merged) else merged.id.also { aircraftDao.update(merged) }
            if ((local == null || local.photo.isEmpty()) && a.photo.isNotEmpty()) {
                photo(a)?.let { setPhoto(id, it, a.photoCredit) }
            }
        }
        // The maps no aircraft took, and those of aircraft that kept their own.
        maps.values.forEach { mapFor(it) }
        // Linked now, not at the next save: the flights with those registrations are saved as they are.
        dao.save(dao.getAll().map { it.toFlight() }.filter { f -> Aircraft.key(f.registration).let { it.isNotEmpty() && f.aircraftId == null } }, insert = false)
        return saved to maps.size - saved
    }

    // Seat maps.

    val seatMaps: Flow<List<SeatMap>> = seatMapDao.observeAll().map { list -> list.map { it.toSeatMap() } }

    suspend fun allSeatMaps(): List<SeatMap> = seatMapDao.getAll().map { it.toSeatMap() }

    /**
     * Saves [map] (a new one with id 0), for the aircraft [aircraftId] to use when given, which gets the map's seats
     * ([SeatMap.seatsText]) only when it has none. No other aircraft's seats change: a wrong map mustn't overwrite the
     * seats the user has. Gives its id.
     */
    suspend fun saveSeatMap(map: SeatMap, aircraftId: Long?): Long = db.withTransaction {
        val id = seatMapDao.save(map)
        if (aircraftId != null) {
            seatMapDao.link(listOf(aircraftId), id)
            seatMapDao.fillSeats(listOf(aircraftId), map.seatsText)
        }
        id
    }

    /**
     * A seat map package's [count] maps, one at a time in one transaction (so screens showing the maps load them once):
     * [next] reads and plans map i and gives what to save for it, or null, then it is saved before the next is read: a
     * map with id 0 as a new map, else in place of the user's with that id (the aircraft using it keep their seats).
     * [done] gets how many of the [count] are through.
     */
    suspend fun addPackMaps(count: Int, next: (Int) -> SeatMap?, done: (Int) -> Unit = {}) = db.withTransaction {
        for (i in 0 until count) {
            next(i)?.let { seatMapDao.save(it) }
            done(i + 1)
        }
    }

    /**
     * Has [aircraft] use the map [mapId] (null: none, their seats kept); those without seats get the map's. A map stays
     * when no aircraft uses it.
     */
    suspend fun useSeatMap(aircraft: List<Long>, mapId: Long?) = db.withTransaction {
        seatMapDao.link(aircraft, mapId)
        if (mapId != null) seatMapDao.get(mapId)?.let { seatMapDao.fillSeats(aircraft, it.toSeatMap().seatsText) }
    }

    /** Deletes the map [id]; the aircraft using it have none then, their seats kept. */
    suspend fun deleteSeatMap(id: Long) = seatMapDao.delete(id)

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    companion object {
        @Volatile
        private var instance: FlightRepository? = null

        fun get(context: Context): FlightRepository =
            instance ?: synchronized(this) {
                instance ?: AppDatabase.get(context).let {
                    FlightRepository(
                        it, it.flightDao(), it.trackDao(), it.paymentDao(), it.aircraftDao(), it.seatMapDao(),
                        TrackFiles(File(context.filesDir, "tracks")),
                        // Worked out from the tracks, so out of the device's own backups too.
                        TrackFiles(File(context.noBackupFilesDir, "track-previews")),
                        File(context.filesDir, "aircraft-photos"),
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
