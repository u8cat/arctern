package pl.u8cat.arctern.data

import android.content.Context
import androidx.core.content.edit
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import pl.u8cat.arctern.util.SeatMaps
import pl.u8cat.arctern.util.Tracks
import java.io.File

/**
 * Flights with their payments, the aircraft they link to (with their seat maps), the user's land travels, and the flights' tracks: track positions in the database, the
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
    private val landDao: LandTravelDao,
    private val files: TrackFiles,
    private val previews: TrackFiles,
    private val photos: File,
    private val logbookReplaced: () -> Unit = {},
) {

    /** Every flight with its payments, as one consistent read whenever either changes. */
    val allFlights: Flow<List<Flight>> = dao.observeAll().map { list -> list.map { it.toFlight() } }

    suspend fun getAll(): List<Flight> = dao.getAll().map { it.toFlight() }

    /** The flight with [id], or null. */
    suspend fun get(id: String): Flight? = dao.get(id)?.toFlight()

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

    /** Deletes every flight, and every land travel with them (one transaction, so neither stays without the other): a new logbook. */
    suspend fun clear() {
        db.withTransaction {
            dao.clearAll()
            landDao.clear()
        }
        tracks.clear()
        io { files.clear(); previews.clear(); logbookReplaced() }
    }

    /**
     * Every flight becomes one of [flights]. The land travels stay (a CSV file holds flights only), unless [landTravels]
     * are given (a backup's, restored with Replace): then they become those, in the flights' transaction.
     */
    suspend fun replaceAll(flights: List<Flight>, landTravels: List<LandTravel>? = null) {
        db.withTransaction {
            dao.replaceAll(flights)
            landTravels?.let { landDao.replaceAll(it) }
        }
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

    // Land travels.

    /** Every land travel, in the order they left. */
    val landTravels: Flow<List<LandTravel>> = landDao.observeAll()

    suspend fun allLandTravels(): List<LandTravel> = landDao.getAll()

    /** Adds land travels, or replaces those with their ids. */
    suspend fun saveLandTravels(travels: List<LandTravel>) = landDao.upsert(travels)

    suspend fun deleteLandTravel(id: String) = landDao.delete(id)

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
     * Replaces the whole logbook with a backup's: its flights, payment methods, payees, aircraft, seat maps (all with
     * their ids; the built-in payees stay) and [landTravels] (none from a backup without them), in one transaction.
     * Tracks go; the backup's are restored after. Gives how many seat maps it stored.
     */
    suspend fun replaceLogbook(
        flights: List<Flight>, book: PaymentBook, aircraft: List<Aircraft>, seatMaps: List<SeatMap> = emptyList(),
        landTravels: List<LandTravel> = emptyList(),
    ): Int {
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
            landDao.replaceAll(landTravels)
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
     * A backup's aircraft and seat maps added to the user's, in one transaction: each aircraft fills in what the user's
     * aircraft with its registration lacks (one made when there is none, linked to the flights with that registration),
     * its seat map too (one of [seatMaps], by the backup's ids; aircraft sharing one there share one here). Every map of
     * [seatMaps] is added once: one the user has already, or the backup has twice (the same in all but its id), not
     * again; one named as a map of its airline is already gets the first free name ([SeatMaps.freeName]), as a seat map
     * file opened in Settings is offered. [photo] reads an aircraft's photo from the backup (null: none or unreadable),
     * used only where the user's has none, after the transaction. Gives how many of the maps were added, and how many
     * the user had already.
     */
    suspend fun addAircraft(list: List<Aircraft>, seatMaps: List<SeatMap> = emptyList(), photo: suspend (Aircraft) -> ByteArray?): Pair<Int, Int> {
        val maps = seatMaps.filter { it.problem() == null }.associateBy { it.id }
        val photos = mutableListOf<Pair<Long, Aircraft>>() // the aircraft's id here, and the backup's aircraft
        val saved = db.withTransaction {
            val mine = aircraftDao.getAll().associateBy { Aircraft.key(it.registration) }
            val stored = allSeatMaps().toMutableList() // the user's maps and those added since, for their names
            val have = HashMap<SeatMap, Long>() // a map's content (id 0) → the id of the map that has it
            for (m in stored) have.putIfAbsent(m.normalized().copy(id = 0), m.id)
            val added = HashMap<Long, Long>()
            var count = 0
            suspend fun mapFor(map: SeatMap): Long = added.getOrPut(map.id) {
                val content = map.normalized().copy(id = 0)
                have[content]?.let { return@getOrPut it }
                val clash = map.name.isNotBlank() && SeatMaps.withName(map.airline, map.name, stored) != null
                // Its name taken: the airline's map that is the same under another name, if any (added under a free
                // name by an earlier Add of this backup, say), so adding the backup again adds it no more.
                if (clash) sameButName(map, stored)?.let { return@getOrPut it.id }
                val m = map.copy(id = 0, name = if (clash) SeatMaps.freeName(map.airline, map.name, stored) else map.name)
                seatMapDao.save(m).also { id ->
                    stored += m.copy(id = id)
                    have[content] = id
                    count++
                }
            }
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
                if ((local == null || local.photo.isEmpty()) && a.photo.isNotEmpty()) photos += id to a
            }
            // The maps no aircraft took, and those of aircraft that kept their own.
            maps.values.forEach { mapFor(it) }
            // Linked now, not at the next save: the flights with those registrations are saved as they are. Aircraft
            // of nothing but a registration stay until their photos are in.
            dao.save(
                dao.getAll().map { it.toFlight() }.filter { f -> Aircraft.key(f.registration).let { it.isNotEmpty() && f.aircraftId == null } },
                insert = false, keepBare = true,
            )
            count
        }
        // Read from the backup and written outside the transaction, which holds up every other write meanwhile.
        for ((id, a) in photos) photo(a)?.let { setPhoto(id, it, a.photoCredit) }
        dao.deleteBareUnusedAircraft() // after the photos, which keep an aircraft of nothing else
        return saved to maps.size - saved
    }

    // Seat maps.

    val seatMaps: Flow<List<SeatMap>> = seatMapDao.observeAll().map { list -> list.map { it.toSeatMap() } }

    suspend fun allSeatMaps(): List<SeatMap> = seatMapDao.getAll().map { it.toSeatMap() }

    /**
     * Saves [map] (a new one with id 0), for the aircraft [aircraftId] to use when given. With [fillSeats] (by default
     * for a new map, one saved new from the aircraft's page) that aircraft gets the map's seats ([SeatMap.seatsText])
     * only when it has none; a map changed or renamed changes no seats. No other aircraft's seats change: a wrong map
     * mustn't overwrite the seats the user has. Gives its id.
     */
    suspend fun saveSeatMap(map: SeatMap, aircraftId: Long?, fillSeats: Boolean = map.id == 0L): Long = db.withTransaction {
        val id = seatMapDao.save(map)
        if (aircraftId != null) {
            seatMapDao.link(listOf(aircraftId), id)
            if (fillSeats) seatMapDao.fillSeats(listOf(aircraftId), map.seatsText)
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

        /**
         * The map of [stored] of [map]'s airline (case and spaces around it aside) that is the same as [map] but for its
         * name ([SeatMaps.sameMap]); null when none is.
         */
        internal fun sameButName(map: SeatMap, stored: List<SeatMap>): SeatMap? = stored.firstOrNull { s ->
            s.airline.trim().equals(map.airline.trim(), ignoreCase = true) && SeatMaps.sameMap(s.copy(airline = map.airline, name = map.name), map)
        }

        fun get(context: Context): FlightRepository =
            instance ?: synchronized(this) {
                instance ?: AppDatabase.get(context).let {
                    FlightRepository(
                        it, it.flightDao(), it.trackDao(), it.paymentDao(), it.aircraftDao(), it.seatMapDao(), it.landTravelDao(),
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
