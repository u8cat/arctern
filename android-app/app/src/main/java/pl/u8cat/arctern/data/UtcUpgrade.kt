package pl.u8cat.arctern.data

import android.content.Context
import android.database.Cursor
import androidx.core.content.edit
import kotlinx.coroutines.runBlocking
import pl.u8cat.arctern.legacy.Sql
import pl.u8cat.arctern.util.Backup
import pl.u8cat.arctern.util.Groups
import pl.u8cat.arctern.util.Tracks
import java.io.File
import java.time.Instant
import java.time.ZoneOffset

/**
 * 0.1.8's one-time update of the stored flights, in the 6 → 7 migration and for a v7 database of an earlier 0.1.8 build
 * ([AppDatabase]): from now on every airport a flight names is a known one with a time zone, every time is kept in UTC,
 * and a duration only as given ([Incoming]). A flight's local times kept while its airport's zone was unknown are
 * converted; a flight with an airport the reference data doesn't know (or a time that can't be converted) is taken out,
 * after it was saved, with its payments and track, into a backup in the app's own storage ([removedFile]), which the app
 * then offers once to share or save. `flights` is built anew without the columns of the local times and the duration's
 * flag ([DROPPED]): SQLite on Android 8 can't drop a column.
 */
internal object UtcUpgrade {
    /** `flights` as Room makes it now, under the name it is built under ([rebuild]); a test compares it with Room's. */
    const val CREATE_FLIGHTS = "CREATE TABLE IF NOT EXISTS `flights_new` (`id` TEXT NOT NULL, `flightDate` INTEGER NOT NULL, `flightNumber` TEXT NOT NULL, `airlineIata` TEXT NOT NULL, `airlineIcao` TEXT NOT NULL, `airlineName` TEXT NOT NULL, `departureIata` TEXT NOT NULL, `departureIcao` TEXT NOT NULL, `departureName` TEXT NOT NULL, `departureCity` TEXT NOT NULL, `departureCountry` TEXT NOT NULL, `arrivalIata` TEXT NOT NULL, `arrivalIcao` TEXT NOT NULL, `arrivalName` TEXT NOT NULL, `arrivalCity` TEXT NOT NULL, `arrivalCountry` TEXT NOT NULL, `aircraftType` TEXT NOT NULL, `aircraftName` TEXT NOT NULL, `registration` TEXT NOT NULL, `seatNumber` TEXT NOT NULL, `cabinClass` TEXT NOT NULL, `seatType` TEXT NOT NULL, `flightReason` TEXT NOT NULL, `notes` TEXT NOT NULL, `depUtc` INTEGER, `arrUtc` INTEGER, `depUtcOffset` INTEGER, `arrUtcOffset` INTEGER, `durationMinutes` INTEGER NOT NULL, `distance` REAL NOT NULL, `confirmed` INTEGER NOT NULL, `actualDepUtc` INTEGER, `actualArrUtc` INTEGER, `takeoffUtc` INTEGER, `landingUtc` INTEGER, `depTerminal` TEXT NOT NULL, `depGate` TEXT NOT NULL, `depRunway` TEXT NOT NULL, `arrTerminal` TEXT NOT NULL, `arrGate` TEXT NOT NULL, `arrRunway` TEXT NOT NULL, `baggageBelt` TEXT NOT NULL, `bookingReference` TEXT NOT NULL, `cancelled` INTEGER NOT NULL, `divertedTo` TEXT NOT NULL, `operatingAirlineCode` TEXT NOT NULL, `operatingAirlineName` TEXT NOT NULL, `operatingFlightNumber` TEXT NOT NULL, `trackDistance` REAL, `scheduledEstimated` INTEGER NOT NULL, `grouped` INTEGER NOT NULL, `dataSource` TEXT NOT NULL, `aircraftId` INTEGER, PRIMARY KEY(`id`), FOREIGN KEY(`aircraftId`) REFERENCES `aircraft`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )"

    /** The index Room gives `flights`, made again once it is built anew. */
    const val INDEX_FLIGHTS = "CREATE INDEX IF NOT EXISTS `index_flights_aircraftId` ON `flights` (`aircraftId`)"

    /** The columns `flights` keeps, in Room's order: every one of [CREATE_FLIGHTS]. */
    val COLUMNS: List<String> = Regex("`(\\w+)` (?:TEXT|INTEGER|REAL)").findAll(CREATE_FLIGHTS).map { it.groupValues[1] }.toList()

    /** The columns `flights` had before that it loses: the local times kept while a zone was unknown, an early 0.1.8 build's flag. */
    val DROPPED = listOf(
        "depHour", "depMinute", "arrHour", "arrMinute", "depLocalDate", "arrLocalDate",
        "actualDepLocal", "actualArrLocal", "takeoffLocal", "landingLocal", "durationEstimated",
    )

    /** What the update took out: the [flights] (durations judged), their local [times] as they were, their [tracks], and the airports' [codes]. */
    class Removed(val flights: List<Flight>, val times: Map<String, LocalTimes>, val tracks: List<TrackInfo>, val codes: List<String>)

    /** Whether [sql]'s `flights` still has a column it loses ([DROPPED]): the update is still to do. */
    fun needed(sql: Sql): Boolean = sql.columns("flights").any { it in DROPPED }

    /**
     * Updates [sql]'s `flights` (within the caller's transaction, foreign keys off): converts the flights' local times
     * with [ref]'s zones and judges their durations ([Incoming.admit]; [marksHold]: an early 0.1.8 build's flags say
     * which durations the app estimated, else all are judged by value), takes out those [Incoming] won't take in after
     * [save] has kept them (it throws to stop: nothing changes then), deletes their payments and tracks and the aircraft
     * left with nothing (a flight that continued one's trip starts its own), and builds the table anew without the
     * [DROPPED] columns, its data and index kept. Returns what it took out (no flights: none).
     */
    fun run(sql: Sql, ref: ReferenceData, marksHold: Boolean, save: (Removed) -> Unit): Removed {
        val columns = sql.columns("flights")
        val rows = sql.query("SELECT * FROM flights").use { c -> buildList { while (c.moveToNext()) add(read(c, columns, marksHold)) } }
        val removed = ArrayList<Flight>()
        val kept = ArrayList<Flight>()
        val times = HashMap<String, LocalTimes>()
        val codes = LinkedHashSet<String>()
        for ((stored, local, mark) in rows) {
            val admitted = Incoming.admit(stored, local, mark, ref)
            val f = admitted.flight
            if (f == null) {
                // Kept as it was, but for its duration: judged as if it came in, so the backup says which were given.
                val (dep, arr) = Incoming.airports(stored, ref)
                removed += stored.copy(durationMinutes = Incoming.givenDuration(stored, stored, local, mark, dep, arr, ref.taxiTimes))
                if (!local.isEmpty) times[stored.id] = local
                codes += admitted.unknown
                continue
            }
            kept += f
            if (f != stored) {
                sql.exec(
                    "UPDATE flights SET depUtc = ?, arrUtc = ?, actualDepUtc = ?, actualArrUtc = ?, takeoffUtc = ?, landingUtc = ?, " +
                        "depUtcOffset = ?, arrUtcOffset = ?, durationMinutes = ? WHERE id = ?",
                    arrayOf<Any?>(f.depUtc, f.arrUtc, f.actualDepUtc, f.actualArrUtc, f.takeoffUtc, f.landingUtc, f.depUtcOffset, f.arrUtcOffset, f.durationMinutes, f.id),
                )
            }
        }
        val ids = removed.map { it.id }
        val tracks = ArrayList<TrackInfo>()
        var out = Removed(emptyList(), emptyMap(), emptyList(), emptyList())
        if (ids.isNotEmpty()) {
            val payments = HashMap<String, MutableList<Payment>>()
            for (chunk in ids.chunked(FlightRepository.ID_CHUNK)) {
                val marks = chunk.joinToString(",") { "?" }
                val args = chunk.toTypedArray<Any?>()
                sql.query("SELECT flightId, amount, currency, method, adjustment, payee, item, date FROM prices WHERE flightId IN ($marks) ORDER BY flightId, seq", args).use { c ->
                    while (c.moveToNext()) {
                        payments.getOrPut(c.getString(0)) { ArrayList() } += Payment(
                            c.getDouble(1), c.getString(2), c.longOrNull(3), c.getDouble(4), c.longOrNull(5), c.getString(6), c.longOrNull(7),
                        )
                    }
                }
                sql.query("SELECT flightId, name FROM tracks WHERE flightId IN ($marks)", args).use { c ->
                    while (c.moveToNext()) tracks += TrackInfo(c.getString(0), c.getString(1))
                }
            }
            out = Removed(removed.map { it.copy(payments = payments[it.id].orEmpty()) }, times, tracks, codes.toList())
            save(out)
            for (chunk in ids.chunked(FlightRepository.ID_CHUNK)) {
                val marks = chunk.joinToString(",") { "?" }
                val args = chunk.toTypedArray<Any?>()
                sql.exec("DELETE FROM prices WHERE flightId IN ($marks)", args)
                sql.exec("DELETE FROM tracks WHERE flightId IN ($marks)", args)
                sql.exec("DELETE FROM flights WHERE id IN ($marks)", args)
            }
            sql.exec(DELETE_BARE_AIRCRAFT)
            // A flight that continued the trip of one taken out starts a trip of its own, as after a deletion.
            for (f in Groups.afterDeleting(kept + removed, ids.toSet())) sql.exec("UPDATE flights SET grouped = 0 WHERE id = ?", arrayOf<Any?>(f.id))
        }
        rebuild(sql)
        return out
    }

    /** As [FlightDao.deleteBareUnusedAircraft]. */
    private const val DELETE_BARE_AIRCRAFT =
        "DELETE FROM aircraft WHERE id NOT IN (SELECT aircraftId FROM flights WHERE aircraftId IS NOT NULL) AND " +
            "model = '' AND typeCode = '' AND serialNumber = '' AND built = '' AND modeS = '' AND airline = '' AND " +
            "airlineCode = '' AND operator = '' AND operatorCode = '' AND country = '' AND photo = '' AND photoCredit = '' AND " +
            "seats = '' AND seatMapId IS NULL"

    /** `flights` built anew as Room makes it ([CREATE_FLIGHTS]), every kept column's data copied, its index made again. */
    fun rebuild(sql: Sql) {
        val list = COLUMNS.joinToString(", ") { "`$it`" }
        sql.exec("DROP TABLE IF EXISTS `flights_new`")
        sql.exec(CREATE_FLIGHTS)
        sql.exec("INSERT INTO `flights_new` ($list) SELECT $list FROM `flights`")
        sql.exec("DROP TABLE `flights`")
        sql.exec("ALTER TABLE `flights_new` RENAME TO `flights`")
        sql.exec(INDEX_FLIGHTS)
    }

    /** A row of the old `flights` ([columns]): the flight, its local times, and its duration's flag when [marksHold] (else null). */
    private fun read(c: Cursor, columns: Set<String>, marksHold: Boolean): Triple<Flight, LocalTimes, Boolean?> {
        fun at(name: String) = if (name in columns) c.getColumnIndex(name).takeIf { it >= 0 } else null
        fun str(name: String) = at(name)?.takeIf { !c.isNull(it) }?.let { c.getString(it) }.orEmpty()
        fun long(name: String) = at(name)?.takeIf { !c.isNull(it) }?.let { c.getLong(it) }
        fun int(name: String) = at(name)?.takeIf { !c.isNull(it) }?.let { c.getInt(it) }
        fun double(name: String) = at(name)?.takeIf { !c.isNull(it) }?.let { c.getDouble(it) }
        fun bool(name: String) = (int(name) ?: 0) != 0
        val f = Flight(
            id = str("id"), flightDate = long("flightDate") ?: 0L, flightNumber = str("flightNumber"),
            airlineIata = str("airlineIata"), airlineIcao = str("airlineIcao"), airlineName = str("airlineName"),
            departureIata = str("departureIata"), departureIcao = str("departureIcao"), departureName = str("departureName"),
            departureCity = str("departureCity"), departureCountry = str("departureCountry"),
            arrivalIata = str("arrivalIata"), arrivalIcao = str("arrivalIcao"), arrivalName = str("arrivalName"),
            arrivalCity = str("arrivalCity"), arrivalCountry = str("arrivalCountry"),
            aircraftType = str("aircraftType"), aircraftName = str("aircraftName"), registration = str("registration"),
            seatNumber = str("seatNumber"), cabinClass = str("cabinClass"), seatType = str("seatType"), flightReason = str("flightReason"),
            notes = str("notes"),
            depUtc = long("depUtc"), arrUtc = long("arrUtc"), depUtcOffset = int("depUtcOffset"), arrUtcOffset = int("arrUtcOffset"),
            durationMinutes = int("durationMinutes") ?: 0, distance = double("distance") ?: 0.0, confirmed = bool("confirmed"),
            actualDepUtc = long("actualDepUtc"), actualArrUtc = long("actualArrUtc"), takeoffUtc = long("takeoffUtc"), landingUtc = long("landingUtc"),
            depTerminal = str("depTerminal"), depGate = str("depGate"), depRunway = str("depRunway"),
            arrTerminal = str("arrTerminal"), arrGate = str("arrGate"), arrRunway = str("arrRunway"),
            baggageBelt = str("baggageBelt"), bookingReference = str("bookingReference"), cancelled = bool("cancelled"),
            divertedTo = str("divertedTo"), operatingAirlineCode = str("operatingAirlineCode"),
            operatingAirlineName = str("operatingAirlineName"), operatingFlightNumber = str("operatingFlightNumber"),
            trackDistance = double("trackDistance"), scheduledEstimated = bool("scheduledEstimated"), grouped = bool("grouped"),
            dataSource = str("dataSource"), aircraftId = long("aircraftId"),
        )
        val local = LocalTimes(
            int("depHour") ?: -1, int("depMinute") ?: -1, long("depLocalDate"), int("arrHour") ?: -1, int("arrMinute") ?: -1, long("arrLocalDate"),
            long("actualDepLocal"), long("actualArrLocal"), long("takeoffLocal"), long("landingLocal"),
        ).takeIf { !it.isEmpty } ?: LocalTimes.NONE
        val mark = if (marksHold && "durationEstimated" in columns) bool("durationEstimated") else null
        return Triple(f, local, mark)
    }

    private fun Cursor.longOrNull(i: Int): Long? = if (isNull(i)) null else getLong(i)

    /** Where the backup of the flights taken out is kept: in the app's own files, not the exports folder (emptied after a day). */
    fun removedFile(context: Context, now: Long = System.currentTimeMillis()): File =
        File(File(context.filesDir, REMOVED_DIR), "arctern-removed-flights-${Instant.ofEpochMilli(now).atOffset(ZoneOffset.UTC).toLocalDate()}.zip")

    /** The folder of [removedFile]. */
    const val REMOVED_DIR = "removed-flights"

    /**
     * [run] on the app's database ([sql]) with the bundled reference data, read for it (the app waits for it). The flights
     * taken out go into a backup ([removedFile]: written whole, else nothing changes), and [AppDatabase.DATA_UPDATES]
     * gets what the one-time message about them says and the flights whose track files go once the database is open.
     * The flags of an early 0.1.8 build hold unless it left their judging to do ([AppDatabase.DURATIONS_PENDING]).
     */
    fun upgrade(context: Context, sql: Sql) {
        if (!needed(sql)) return
        val ref = runBlocking { ReferenceData.get(context) }
        val prefs = context.getSharedPreferences(AppDatabase.DATA_UPDATES, Context.MODE_PRIVATE)
        val marksHold = !prefs.getBoolean(AppDatabase.DURATIONS_PENDING, false)
        run(sql, ref, marksHold) { removed ->
            val file = removedFile(context)
            val version = runCatching {
                if (android.os.Build.VERSION.SDK_INT >= 33) context.packageManager.getPackageInfo(context.packageName, android.content.pm.PackageManager.PackageInfoFlags.of(0))
                else @Suppress("DEPRECATION") context.packageManager.getPackageInfo(context.packageName, 0)
            }.getOrNull()?.versionName.orEmpty()
            writeBackup(File(context.filesDir, "tracks"), version, sql, removed, file)
            prefs.edit(commit = true) {
                putInt(AppDatabase.REMOVED_COUNT, removed.flights.size)
                putString(AppDatabase.REMOVED_FILE, file.name)
                putString(AppDatabase.REMOVED_CODES, removed.codes.filter { it.isNotEmpty() }.joinToString(", "))
                putStringSet(AppDatabase.REMOVED_TRACKS, removed.tracks.map { it.flightId }.toSet())
            }
        }
        prefs.edit(commit = true) { remove(AppDatabase.DURATIONS_PENDING) }
    }

    /**
     * The backup of [removed] flights, as the app's own backups are ([Backup.write]): their local times as older versions
     * wrote them, so that a restore in a version that knows their airports converts them; each track as its original
     * file, else a GPX of its positions; the payment methods and payees their payments name; their Dashboard notes.
     * Written next to [file] and then put in its place, so a write that fails leaves nothing that looks like a backup.
     * [tracksDir]: the original track files ([TrackFiles]); [version]: the app's, as a backup names it.
     */
    internal fun writeBackup(tracksDir: File, version: String, sql: Sql, removed: Removed, file: File) {
        file.parentFile?.mkdirs()
        val part = File(file.path + ".part")
        val originals = TrackFiles(tracksDir)
        val book = PaymentBook(
            sql.query("SELECT id, name, type, defaultAdjustment, unit, pointValue, pointCurrency FROM payment_methods").use { c ->
                buildList { while (c.moveToNext()) add(PaymentMethod(c.getLong(0), c.getString(1), c.getString(2), c.getDouble(3), c.getString(4), if (c.isNull(5)) null else c.getDouble(5), c.getString(6))) }
            },
            sql.query("SELECT id, name, type FROM payees").use { c -> buildList { while (c.moveToNext()) add(Payee(c.getLong(0), c.getString(1), c.getString(2))) } },
        )
        val tracks = removed.tracks.map { t ->
            if (originals.has(t.flightId)) Backup.Track(t.flightId, t.name) { originals.read(t.flightId).orEmpty() }
            else Backup.Track(t.flightId, t.name, t.name.substringBeforeLast('.') + ".gpx") { Backup.gpx(t.name, Tracks.decode(points(sql, t.flightId))) }
        }
        try {
            runBlocking {
                Backup.write(part.outputStream(), removed.flights, tracks, version, book = book, dashboard = DashboardNotes.notes, local = removed.times)
            }
            if (!part.renameTo(file)) throw java.io.IOException("The backup of the flights taken out couldn't be kept")
        } catch (e: Throwable) {
            part.delete()
            throw e
        }
    }

    /** A track's positions, read in parts: a long track's are more than Android's cursor window holds in one row. */
    private fun points(sql: Sql, flightId: String): String {
        val length = sql.query("SELECT length(points) FROM tracks WHERE flightId = ?", arrayOf<Any?>(flightId)).use { c -> if (c.moveToNext() && !c.isNull(0)) c.getInt(0) else 0 }
        return FlightRepository.readInParts(length, FlightRepository.POINTS_PART) { start, count ->
            sql.query("SELECT substr(points, ?, ?) FROM tracks WHERE flightId = ?", arrayOf<Any?>(start, count, flightId)).use { c -> if (c.moveToNext() && !c.isNull(0)) c.getString(0) else "" }
        }
    }

    /**
     * Once the database is open after the update: the track files (originals and previews) of the flights it took out
     * are deleted ([AppDatabase.REMOVED_TRACKS]), as deleting a flight deletes them; the backup keeps the originals.
     */
    fun deleteRemovedTracks(context: Context) {
        val prefs = context.getSharedPreferences(AppDatabase.DATA_UPDATES, Context.MODE_PRIVATE)
        val ids = prefs.getStringSet(AppDatabase.REMOVED_TRACKS, null) ?: return
        val originals = TrackFiles(File(context.filesDir, "tracks"))
        val previews = TrackFiles(File(context.noBackupFilesDir, "track-previews"))
        for (id in ids) {
            originals.delete(id)
            previews.delete(id)
        }
        prefs.edit(commit = true) { remove(AppDatabase.REMOVED_TRACKS) }
    }
}
