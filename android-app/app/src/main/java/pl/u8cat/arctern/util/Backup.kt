package pl.u8cat.arctern.util

import pl.u8cat.arctern.data.Aircraft
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.Payee
import pl.u8cat.arctern.data.Payment
import pl.u8cat.arctern.data.PaymentBook
import pl.u8cat.arctern.data.PaymentMethod
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.data.SeatMap
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.OutputStream
import java.time.Instant
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Arctern's full backup, a ZIP holding:
 * - `arctern.json`: every flight exactly as stored (all fields, times as epoch millis), the list of tracks, and the
 *   app's settings (`settings`, put back only when a restore replaces everything; older versions ignore them);
 * - `flights.csv`: the same flights in Arctern's CSV format, for spreadsheets and other apps (not read back);
 * - `tracks/…`: each attached track file, the original GPX/KML when Arctern kept it, else a GPX of the stored
 *   positions (tracks attached before the originals were kept);
 * - `airline-icons/…`: the icons the user chose for airlines, as PNG (listed in the manifest's `airlineIcons`; older
 *   versions of the app ignore them);
 * - `aircraft-photos/…`: the aircraft's photos (since 0.1.4, with the manifest's `aircraft`, `paymentMethods`, `payees`
 *   and `points`, which the flights' payments refer to by id; since 0.1.5 with `seatMaps`, which aircraft refer to).
 *
 * An airline icon pack is the same kind of ZIP holding only icons: its manifest's format is [ICON_PACK_FORMAT], with
 * `airlineIcons` and no flights. Several keys of one airline (its ICAO and IATA codes) may share one file.
 *
 * A seat map package is the same kind of ZIP holding only seat maps: its manifest's format is [SEAT_MAP_PACK_FORMAT],
 * with `seatMaps` listing their entries (`[{file}]`), each a seat map file as the app shares one ([SeatMaps.readFile]).
 */
object Backup {
    const val FORMAT = "arctern-backup"
    const val ICON_PACK_FORMAT = "arctern-airline-icons"
    const val SEAT_MAP_PACK_FORMAT = "arctern-seat-maps"
    const val VERSION = 1
    const val MANIFEST = "arctern.json"
    const val CSV = "flights.csv"

    /** Largest file read from a backup, against damaged or hostile archives (a 15 h GPX track is ~10 MB). */
    const val MAX_ENTRY_BYTES = 256L shl 20

    /**
     * One attached track: [name] is its file name as shown in the app, [fileName] the name inside the ZIP. [text] is
     * read only while the track is written or restored, as track files can be large.
     */
    class Track(val flightId: String, val name: String, val fileName: String = name, val text: suspend () -> String)

    /** Largest airline icon read from a backup (they are written at 192 × 192 pixels). */
    const val MAX_ICON_BYTES = 1L shl 20

    /**
     * An icon for the airline with [key] (see AirlineIcons.key): its file's bytes, a PNG, a vector icon (JSON in the
     * bundled icons' format) or an SVG. [file] is its path or name, whose extension tells which (one airline's keys may
     * share a file in an icon pack).
     */
    class Icon(val key: String, val file: String = "", val png: () -> ByteArray)

    /** Largest aircraft photo read from a backup (they are saved at most 2048 pixels wide). */
    const val MAX_PHOTO_BYTES = 16L shl 20

    /** An aircraft, with its photo's bytes when it has one. */
    class AircraftEntry(val aircraft: Aircraft, val photo: (() -> ByteArray)? = null)

    /** The file isn't a usable Arctern backup; the message says why, for the user. */
    class Invalid(message: String) : Exception(message)

    /** Whether a file starts like a ZIP archive ("PK\u0003\u0004"). */
    fun isZip(head: ByteArray): Boolean =
        head.size >= 4 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte() && head[2] == 3.toByte() && head[3] == 4.toByte()

    /** Writes the backup to [out] (and closes it). Tracks of flights not in [flights] are left out. */
    suspend fun write(
        out: OutputStream,
        flights: List<Flight>,
        tracks: List<Track>,
        appVersion: String,
        now: Long = System.currentTimeMillis(),
        icons: List<Icon> = emptyList(),
        settings: JSONObject? = null,
        book: PaymentBook = PaymentBook(),
        aircraft: List<AircraftEntry> = emptyList(),
        seatMaps: List<SeatMap> = emptyList(),
    ) {
        val ids = flights.map { it.id }.toSet()
        val kept = tracks.filter { it.flightId in ids }
        val paths = kept.mapIndexed { i, t -> "tracks/${i + 1}-${safeName(t.fileName)}" }
        val photoPaths = aircraft.map { a -> if (a.photo != null) "aircraft-photos/${a.aircraft.id}.jpg" else "" }
        val manifest = JSONObject()
            .put("format", FORMAT)
            .put("version", VERSION)
            .put("app", appVersion)
            .put("exported", Instant.ofEpochMilli(now).toString())
            .put("flights", JSONArray().apply { flights.forEach { put(flightToJson(it)) } })
            .put("tracks", JSONArray().apply {
                kept.forEachIndexed { i, t -> put(JSONObject().put("flightId", t.flightId).put("name", t.name).put("file", paths[i])) }
            })
            .put("airlineIcons", JSONArray().apply {
                icons.forEach { put(JSONObject().put("airline", it.key).put("file", iconPath(it.key, it.file))) }
            })
            .put("paymentMethods", JSONArray().apply { book.methods.forEach { put(methodToJson(it)) } })
            .put("payees", JSONArray().apply { book.payees.filter { !it.builtIn }.forEach { put(JSONObject().put("id", it.id).put("name", it.name).put("type", it.type)) } })
            .put("aircraft", JSONArray().apply { aircraft.forEachIndexed { i, a -> put(aircraftToJson(a.aircraft, photoPaths[i])) } })
            .put("seatMaps", JSONArray().apply { seatMaps.forEach { put(SeatMaps.toJson(it).put("id", it.id)) } })
        if (settings != null) manifest.put("settings", settings)
        ZipOutputStream(out.buffered()).use { zip ->
            fun entry(name: String, text: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            entry(MANIFEST, manifest.toString(1))
            entry(CSV, Csv.serialize(flights, book))
            kept.forEachIndexed { i, t -> entry(paths[i], t.text()) }
            icons.forEach {
                zip.putNextEntry(ZipEntry(iconPath(it.key, it.file)))
                zip.write(it.png())
                zip.closeEntry()
            }
            aircraft.forEachIndexed { i, a ->
                val photo = a.photo ?: return@forEachIndexed
                zip.putNextEntry(ZipEntry(photoPaths[i]))
                zip.write(photo())
                zip.closeEntry()
            }
        }
    }

    /** Where an icon goes in the ZIP: as the kind its [file] is (a vector icon as .json, an SVG as .svg), else PNG. */
    private fun iconPath(key: String, file: String) =
        "airline-icons/${safeName(key)}." + file.substringAfterLast('.', "").lowercase(Locale.ROOT).takeIf { it == "json" || it == "svg" }.orEmpty().ifEmpty { "png" }

    /** An opened backup: its flights, and its tracks to read while it is open. */
    class Archive internal constructor(
        private val zip: ZipFile,
        val flights: List<Flight>,
        val tracks: List<Track>,
        /** The backup says which flights are connections (made by app 0.1.1 or later); else the importer sets them. */
        val connectionsKnown: Boolean = true,
        val icons: List<Icon> = emptyList(),
        /** An airline icon pack: icons only, no flights. */
        val iconsOnly: Boolean = false,
        /** The app's settings, as written (backups from 0.1.2 on). */
        val settings: JSONObject? = null,
        /** The payment methods and payees the flights' payments refer to (backups from 0.1.4 on). */
        val book: PaymentBook = PaymentBook(),
        /** The aircraft (backups from 0.1.4 on); [photo] reads one's photo. */
        val aircraft: List<Aircraft> = emptyList(),
        private val photos: Map<Long, ZipEntry> = emptyMap(),
        /** The seat maps the aircraft use, with the backup's ids (backups from 0.1.5 on). */
        val seatMaps: List<SeatMap> = emptyList(),
        /** It has payment methods, payees and aircraft, empty or not (backups from 0.1.4 on). */
        val hasBook: Boolean = false,
        /** A seat map package: seat maps only, read with [packMaps]. */
        val seatMapsOnly: Boolean = false,
        private val mapFiles: List<ZipEntry> = emptyList(),
    ) : Closeable {
        /** An aircraft's photo from the backup, or null (none, or too large to be one). */
        fun photo(a: Aircraft): ByteArray? = photos[a.id]?.let { runCatching { readBytes(zip, it, MAX_PHOTO_BYTES) }.getOrNull() }

        /** How many seat map files a seat map package lists (that it has). */
        val seatMapFiles: Int get() = mapFiles.size

        /**
         * A seat map package's maps, from its files in their order: those that can be used, and how many can't (damaged,
         * larger than a seat map file can be, or not a seat map).
         */
        fun packMaps(): PackMaps {
            val maps = mapFiles.indices.mapNotNull(::packMap)
            return PackMaps(maps, mapFiles.size - maps.size)
        }

        /** A seat map package's map file [i] (of [seatMapFiles], in their order) as a map, or null when it can't be used. */
        fun packMap(i: Int): SeatMap? {
            val text = runCatching { read(zip, mapFiles[i], SeatMaps.MAX_FILE_BYTES) }.getOrNull()
            return (text?.let(SeatMaps::readFile) as? SeatMaps.Read.Ok)?.map
        }

        /** How many airlines the icons are for: one file each. */
        val iconAirlines: Int get() = icons.map { it.file.ifEmpty { it.key } }.toSet().size

        override fun close() = zip.close()
    }

    /** A seat map package's [maps] that can be used, and how many of its files can't ([unreadable]). */
    class PackMaps(val maps: List<SeatMap>, val unreadable: Int)

    /**
     * Opens a backup ZIP, an airline icon pack or a seat map package, checking it is one this version understands. [ref]
     * names the types of the flights of aircraft using seat maps from before the grid without a type of their own.
     */
    fun open(file: File, maxEntryBytes: Long = MAX_ENTRY_BYTES, ref: ReferenceData? = null): Archive {
        val zip = try {
            ZipFile(file)
        } catch (e: Exception) {
            throw Invalid("This file isn't a readable ZIP archive.")
        }
        try {
            val notOurs = "This ZIP isn't an Arctern backup, icon pack or seat map package."
            val entry = zip.getEntry(MANIFEST) ?: throw Invalid(notOurs)
            val json = try {
                JSONObject(read(zip, entry, maxEntryBytes))
            } catch (e: org.json.JSONException) {
                throw Invalid("This backup is damaged: its $MANIFEST can't be read.")
            }
            val format = json.optString("format")
            if (format != FORMAT && format != ICON_PACK_FORMAT && format != SEAT_MAP_PACK_FORMAT) throw Invalid(notOurs)
            val iconsOnly = format == ICON_PACK_FORMAT
            val mapsOnly = format == SEAT_MAP_PACK_FORMAT
            val version = json.optInt("version", 0)
            if (version > VERSION) {
                throw Invalid(if (mapsOnly) "This seat map package was made for a newer version of Arctern. Update the app to add it." else "This backup was made by a newer version of Arctern. Update the app to restore it.")
            }
            if (version < 1) throw Invalid("This backup is damaged: it has no valid version.")
            fun list(key: String) = json.optJSONArray(key)?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.orEmpty()
            if (mapsOnly) {
                // Only the seat maps' files, each listed once, read when the maps are added.
                val files = list("seatMaps").mapNotNull { o -> zip.getEntry(o.optString("file"))?.takeIf { !it.isDirectory } }.distinctBy { it.name }
                if (files.isEmpty()) throw Invalid("This seat map package has no seat maps.")
                return Archive(zip, emptyList(), emptyList(), seatMapsOnly = true, mapFiles = files)
            }
            val flightsJson = (if (iconsOnly) null else json.optJSONArray("flights")) ?: JSONArray()
            val flights = (0 until flightsJson.length()).map { flightFromJson(flightsJson.getJSONObject(it)) }
            val ids = flights.map { it.id }.toSet()
            val tracksJson = json.optJSONArray("tracks") ?: JSONArray()
            val tracks = (0 until tracksJson.length()).mapNotNull { i ->
                val t = tracksJson.getJSONObject(i)
                val flightId = t.optString("flightId")
                val path = t.optString("file")
                val trackEntry = zip.getEntry(path)?.takeIf { !it.isDirectory }
                if (flightId !in ids || trackEntry == null) return@mapNotNull null
                val name = t.optString("name").ifBlank { path.substringAfterLast('/') }
                Track(flightId, name, path.substringAfterLast('/')) { read(zip, trackEntry, maxEntryBytes) }
            }
            val connectionsKnown = (0 until flightsJson.length()).all { flightsJson.getJSONObject(it).has("grouped") }
            val iconsJson = json.optJSONArray("airlineIcons") ?: JSONArray()
            val icons = (0 until iconsJson.length()).mapNotNull { i ->
                val o = iconsJson.getJSONObject(i)
                val path = o.optString("file")
                val iconEntry = zip.getEntry(path)?.takeIf { !it.isDirectory } ?: return@mapNotNull null
                Icon(o.optString("airline"), path) { readBytes(zip, iconEntry, MAX_ICON_BYTES) }
            }
            if (iconsOnly && icons.isEmpty()) throw Invalid("This icon pack has no icons.")
            val settings = if (iconsOnly) null else json.optJSONObject("settings")
            // Early 0.1.4 backups keep points programs apart, which the methods spending them take in, and have payees
            // that are airlines, which are the ticketing airline now.
            val programs = list("points").associateBy { it.optLong("id") }
            val payees = list("payees").map { Payee(it.getLong("id"), it.optString("name"), it.optString("type")) }.filter { !it.builtIn }
            val airlines = payees.filter { it.type == Payee.Type.AIRLINE }.map { it.id }.toSet()
            val book = PaymentBook(
                methods = list("paymentMethods").map { methodFromJson(it, if (it.has("points")) programs[it.optLong("points")] else null) },
                payees = Payee.BUILT_IN + payees.filter { it.id !in airlines },
            )
            val paid = if (airlines.isEmpty()) flights else flights.map { f ->
                f.copy(payments = f.payments.map { if (it.payee in airlines) it.copy(payee = Payee.TICKET_AIRLINE) else it })
            }
            val aircraftJson = list("aircraft")
            val aircraft = aircraftJson.map(::aircraftFromJson)
            val photos = aircraftJson.mapIndexedNotNull { i, o ->
                zip.getEntry(o.optString("photoFile"))?.takeIf { !it.isDirectory }?.let { aircraft[i].id to it }
            }.toMap()
            // A map from before the grid without a type is put on it of the type of the aircraft using it, as they draw it
            // ([SeatMaps.usersType]): their flights theirs by registration, as restoring links them.
            val byRegistration = aircraft.associateBy { it.registration }
            val linked = flights.map { f -> f.copy(aircraftId = byRegistration[Aircraft.key(f.registration)]?.id) }
            val seatMaps = list("seatMaps").mapNotNull { o ->
                o.optLong("id").takeIf { it > 0 }?.let { id -> SeatMaps.fromJson(o, id, SeatMaps.usersType(aircraft.filter { it.seatMapId == id }, linked, ref)) }
            }
            return Archive(
                zip, paid, tracks, connectionsKnown, icons, iconsOnly, settings, book, aircraft, photos, seatMaps,
                hasBook = json.has("paymentMethods") || json.has("aircraft"),
            )
        } catch (e: Exception) {
            zip.close()
            throw e as? Invalid ?: Invalid("This backup is damaged: ${e.message}")
        }
    }

    /** An entry's text, refusing more than [max] bytes whatever the archive claims. */
    private fun read(zip: ZipFile, entry: ZipEntry, max: Long): String = readBytes(zip, entry, max).toString(Charsets.UTF_8)

    /** An entry's bytes, refusing more than [max] whatever the archive claims. */
    private fun readBytes(zip: ZipFile, entry: ZipEntry, max: Long): ByteArray =
        zip.getInputStream(entry).use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                total += n
                if (total > max) throw Invalid("A file in this backup is too large: ${entry.name}")
                out.write(buffer, 0, n)
            }
            out.toByteArray()
        }

    /** A file name safe on any system: no folders, no characters Windows refuses. */
    private fun safeName(name: String): String =
        name.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[:*?\"<>|\\p{Cntrl}]"), "_")
            .trim().take(100).ifBlank { "track.gpx" }

    /** A GPX track of [points], for a track whose original file wasn't kept. */
    fun gpx(name: String, points: List<Tracks.Point>): String = buildString {
        fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        append("<gpx version=\"1.1\" creator=\"Arctern\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
        append("<trk><name>").append(esc(name)).append("</name><trkseg>\n")
        for (p in points) {
            append("<trkpt lat=\"%.6f\" lon=\"%.6f\">".format(Locale.US, p.lat, p.lon))
            p.alt?.let { append("<ele>%.1f</ele>".format(Locale.US, it)) }
            p.time?.let { append("<time>").append(Instant.ofEpochMilli(it)).append("</time>") }
            append("</trkpt>\n")
        }
        append("</trkseg></trk>\n</gpx>\n")
    }

    /** Every field of [f]; unknown values (null) are left out. */
    fun flightToJson(f: Flight): JSONObject = JSONObject().apply {
        fun putIfKnown(key: String, value: Any?) {
            if (value != null) put(key, value)
        }
        put("id", f.id)
        put("flightDate", f.flightDate)
        put("flightNumber", f.flightNumber)
        put("airlineIata", f.airlineIata)
        put("airlineIcao", f.airlineIcao)
        put("airlineName", f.airlineName)
        put("departureIata", f.departureIata)
        put("departureIcao", f.departureIcao)
        put("departureName", f.departureName)
        put("departureCity", f.departureCity)
        put("departureCountry", f.departureCountry)
        put("arrivalIata", f.arrivalIata)
        put("arrivalIcao", f.arrivalIcao)
        put("arrivalName", f.arrivalName)
        put("arrivalCity", f.arrivalCity)
        put("arrivalCountry", f.arrivalCountry)
        put("aircraftType", f.aircraftType)
        put("aircraftName", f.aircraftName)
        put("registration", f.registration)
        put("seatNumber", f.seatNumber)
        put("cabinClass", f.cabinClass)
        put("seatType", f.seatType)
        put("flightReason", f.flightReason)
        put("notes", f.notes)
        put("depHour", f.depHour)
        put("depMinute", f.depMinute)
        put("arrHour", f.arrHour)
        put("arrMinute", f.arrMinute)
        putIfKnown("depUtc", f.depUtc)
        putIfKnown("arrUtc", f.arrUtc)
        putIfKnown("depUtcOffset", f.depUtcOffset)
        putIfKnown("arrUtcOffset", f.arrUtcOffset)
        put("durationMinutes", f.durationMinutes)
        put("distance", f.distance)
        put("confirmed", f.confirmed)
        putIfKnown("actualDepUtc", f.actualDepUtc)
        putIfKnown("actualArrUtc", f.actualArrUtc)
        putIfKnown("takeoffUtc", f.takeoffUtc)
        putIfKnown("landingUtc", f.landingUtc)
        putIfKnown("actualDepLocal", f.actualDepLocal)
        putIfKnown("actualArrLocal", f.actualArrLocal)
        putIfKnown("takeoffLocal", f.takeoffLocal)
        putIfKnown("landingLocal", f.landingLocal)
        put("depTerminal", f.depTerminal)
        put("depGate", f.depGate)
        put("depRunway", f.depRunway)
        put("arrTerminal", f.arrTerminal)
        put("arrGate", f.arrGate)
        put("arrRunway", f.arrRunway)
        put("baggageBelt", f.baggageBelt)
        put("bookingReference", f.bookingReference)
        put("cancelled", f.cancelled)
        put("divertedTo", f.divertedTo)
        put("operatingAirlineCode", f.operatingAirlineCode)
        put("operatingAirlineName", f.operatingAirlineName)
        put("operatingFlightNumber", f.operatingFlightNumber)
        putIfKnown("trackDistance", f.trackDistance)
        put("scheduledEstimated", f.scheduledEstimated)
        put("grouped", f.grouped)
        putIfKnown("arrLocalDate", f.arrLocalDate)
        put("dataSource", f.dataSource)
        putIfKnown("depLocalDate", f.depLocalDate)
        putIfKnown("aircraftId", f.aircraftId)
        if (f.payments.isNotEmpty()) put("payments", JSONArray().apply { f.payments.forEach { put(paymentToJson(it)) } })
    }

    /** The flight [flightToJson] wrote; fields missing from the file get the defaults. */
    fun flightFromJson(o: JSONObject): Flight {
        fun str(key: String) = if (o.has(key) && !o.isNull(key)) o.getString(key) else ""
        fun long(key: String) = if (o.has(key) && !o.isNull(key)) o.getLong(key) else null
        fun int(key: String) = if (o.has(key) && !o.isNull(key)) o.getInt(key) else null
        fun double(key: String) = if (o.has(key) && !o.isNull(key)) o.getDouble(key) else null
        return Flight(
            id = o.getString("id"),
            flightDate = o.getLong("flightDate"),
            flightNumber = str("flightNumber"),
            airlineIata = str("airlineIata"),
            airlineIcao = str("airlineIcao"),
            airlineName = str("airlineName"),
            departureIata = str("departureIata"),
            departureIcao = str("departureIcao"),
            departureName = str("departureName"),
            departureCity = str("departureCity"),
            departureCountry = str("departureCountry"),
            arrivalIata = str("arrivalIata"),
            arrivalIcao = str("arrivalIcao"),
            arrivalName = str("arrivalName"),
            arrivalCity = str("arrivalCity"),
            arrivalCountry = str("arrivalCountry"),
            aircraftType = str("aircraftType"),
            aircraftName = str("aircraftName"),
            registration = str("registration"),
            seatNumber = str("seatNumber"),
            cabinClass = str("cabinClass"),
            seatType = str("seatType"),
            flightReason = str("flightReason"),
            notes = str("notes"),
            depHour = int("depHour") ?: -1,
            depMinute = int("depMinute") ?: -1,
            arrHour = int("arrHour") ?: -1,
            arrMinute = int("arrMinute") ?: -1,
            depUtc = long("depUtc"),
            arrUtc = long("arrUtc"),
            depUtcOffset = int("depUtcOffset"),
            arrUtcOffset = int("arrUtcOffset"),
            durationMinutes = int("durationMinutes") ?: 0,
            distance = double("distance") ?: 0.0,
            confirmed = o.optBoolean("confirmed"),
            actualDepUtc = long("actualDepUtc"),
            actualArrUtc = long("actualArrUtc"),
            takeoffUtc = long("takeoffUtc"),
            landingUtc = long("landingUtc"),
            actualDepLocal = long("actualDepLocal"),
            actualArrLocal = long("actualArrLocal"),
            takeoffLocal = long("takeoffLocal"),
            landingLocal = long("landingLocal"),
            depTerminal = str("depTerminal"),
            depGate = str("depGate"),
            depRunway = str("depRunway"),
            arrTerminal = str("arrTerminal"),
            arrGate = str("arrGate"),
            arrRunway = str("arrRunway"),
            baggageBelt = str("baggageBelt"),
            bookingReference = str("bookingReference"),
            cancelled = o.optBoolean("cancelled"),
            divertedTo = str("divertedTo"),
            operatingAirlineCode = str("operatingAirlineCode"),
            operatingAirlineName = str("operatingAirlineName"),
            operatingFlightNumber = str("operatingFlightNumber"),
            trackDistance = double("trackDistance"),
            scheduledEstimated = o.optBoolean("scheduledEstimated"),
            arrLocalDate = long("arrLocalDate"),
            grouped = o.optBoolean("grouped"),
            dataSource = str("dataSource"),
            depLocalDate = long("depLocalDate"),
            aircraftId = long("aircraftId"),
            // Backups before 0.1.4 have one price and its currency instead. Their purchase date is the date of the
            // payments that have none.
            payments = (o.optJSONArray("payments")?.let { a -> (0 until a.length()).map { paymentFromJson(a.getJSONObject(it)) } }
                ?: double("price")?.let { listOf(Payment(it, str("priceCurrency"))) }.orEmpty())
                .map { p -> if (p.date == null) p.copy(date = long("purchaseDate")) else p },
        )
    }

    fun paymentToJson(p: Payment): JSONObject = JSONObject().apply {
        put("amount", p.amount)
        put("currency", p.currency)
        p.method?.let { put("method", it) }
        put("adjustment", p.adjustment)
        p.payee?.let { put("payee", it) }
        put("item", p.item)
        p.date?.let { put("date", it) }
    }

    fun paymentFromJson(o: JSONObject): Payment = Payment(
        amount = o.optDouble("amount", 0.0),
        currency = o.optString("currency"),
        method = if (o.has("method") && !o.isNull("method")) o.getLong("method") else null,
        adjustment = o.optDouble("adjustment", 0.0),
        payee = if (o.has("payee") && !o.isNull("payee")) o.getLong("payee") else null,
        item = o.optString("item").ifBlank { Payment.Item.TICKET },
        date = if (o.has("date") && !o.isNull("date")) o.getLong("date") else null,
    )

    private fun methodToJson(m: PaymentMethod): JSONObject = JSONObject().put("id", m.id).put("name", m.name).put("type", m.type)
        .put("defaultAdjustment", m.defaultAdjustment).apply {
            if (m.isPoints) {
                put("unit", m.unit).put("pointCurrency", m.pointCurrency)
                m.pointValue?.let { put("pointValue", it) }
            }
        }

    /** A method; a points one from an early 0.1.4 backup takes its unit and value from its [program]. */
    private fun methodFromJson(o: JSONObject, program: JSONObject? = null): PaymentMethod {
        val points = o.optString("type") == PaymentMethod.Type.POINTS
        fun number(j: JSONObject, key: String) = if (j.has(key) && !j.isNull(key)) j.getDouble(key) else null
        return PaymentMethod(
            o.getLong("id"), o.optString("name"), o.optString("type"), o.optDouble("defaultAdjustment", 0.0),
            unit = if (!points) "" else program?.optString("unit") ?: o.optString("unit"),
            pointValue = if (!points) null else program?.let { number(it, "value") } ?: number(o, "pointValue"),
            pointCurrency = if (!points) "" else program?.optString("valueCurrency") ?: o.optString("pointCurrency"),
        )
    }

    private fun aircraftToJson(a: Aircraft, photoFile: String): JSONObject = JSONObject()
        .put("id", a.id).put("registration", a.registration).put("model", a.model).put("typeCode", a.typeCode)
        .put("serialNumber", a.serialNumber).put("built", a.built).put("modeS", a.modeS).put("airline", a.airline)
        .put("airlineCode", a.airlineCode).put("operator", a.operator).put("operatorCode", a.operatorCode)
        .put("country", a.country).put("seats", a.seats).put("photoCredit", a.photoCredit)
        .apply { if (photoFile.isNotEmpty()) put("photoFile", photoFile) }
        .apply { a.seatMapId?.let { put("seatMapId", it) } }

    private fun aircraftFromJson(o: JSONObject) = Aircraft(
        id = o.getLong("id"), registration = Aircraft.key(o.optString("registration")), model = o.optString("model"),
        typeCode = o.optString("typeCode"), serialNumber = o.optString("serialNumber"), built = o.optString("built"),
        modeS = o.optString("modeS"), airline = o.optString("airline"), airlineCode = o.optString("airlineCode"),
        operator = o.optString("operator"), operatorCode = o.optString("operatorCode"), country = o.optString("country"),
        seats = Aircraft.parseSeats(o.optString("seats")).orEmpty(),
        seatMapId = if (o.has("seatMapId") && !o.isNull("seatMapId")) o.optLong("seatMapId").takeIf { it > 0 } else null,
        // Here the photo's path in the backup (empty: none); restored, it becomes a file of the user's.
        photo = o.optString("photoFile"), photoCredit = o.optString("photoCredit"),
    )
}
