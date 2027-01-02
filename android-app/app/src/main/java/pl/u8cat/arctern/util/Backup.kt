package pl.u8cat.arctern.util

import pl.u8cat.arctern.data.Aircraft
import pl.u8cat.arctern.data.DashboardNotes
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightNote
import pl.u8cat.arctern.data.Incoming
import pl.u8cat.arctern.data.LandTravel
import pl.u8cat.arctern.data.LocalTimes
import pl.u8cat.arctern.data.Payee
import pl.u8cat.arctern.data.Payment
import pl.u8cat.arctern.data.PaymentBook
import pl.u8cat.arctern.data.PaymentMethod
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.data.SeatMap
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.Reader
import java.io.Writer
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
 * The manifest's `landTravels` (since 0.1.8) holds the user's land travels; older versions ignore them, and a backup
 * without them has none.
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
    const val PASSPORT_PHOTO = "passport-photo.jpg"

    /**
     * Largest file read from a backup, against damaged or hostile archives: its manifest. A track is read only up to
     * [Tracks.MAX_FILE_BYTES], as large as a track file attached can be (a 15 h GPX track is ~10 MB).
     */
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

    /**
     * Writes the backup to [out] (and closes it). Tracks of flights not in [flights] are left out. On a failure [out] is
     * closed with the ZIP unfinished, so that what was written is never taken for a backup. [local]: flights' local
     * times as an older version kept them ([LocalTimes]), written as it wrote them (the flights 0.1.8's update took out).
     */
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
        dashboard: Map<String, FlightNote> = emptyMap(),
        passportPhoto: (() -> ByteArray)? = null,
        landTravels: List<LandTravel> = emptyList(),
        local: Map<String, LocalTimes> = emptyMap(),
    ) {
        val ids = flights.map { it.id }.toSet()
        val notes = dashboard.filterKeys { it in ids }
        val kept = tracks.filter { it.flightId in ids }
        val paths = kept.mapIndexed { i, t -> "tracks/${i + 1}-${safeName(t.fileName)}" }
        val photoPaths = aircraft.map { a -> if (a.photo != null) "aircraft-photos/${a.aircraft.id}.jpg" else "" }
        // Written part by part ([writeManifest]): each flight, aircraft and seat map made into JSON as it is written.
        val manifest: List<Pair<String, Any>> = listOfNotNull(
            "format" to FORMAT,
            "version" to VERSION,
            "app" to appVersion,
            "exported" to Instant.ofEpochMilli(now).toString(),
            "flights" to flights.asSequence().map { f -> flightToJson(f).also { o -> local[f.id]?.putInto(o) } },
            "tracks" to kept.asSequence().mapIndexed { i, t -> JSONObject().put("flightId", t.flightId).put("name", t.name).put("file", paths[i]) },
            "airlineIcons" to icons.asSequence().map { JSONObject().put("airline", it.key).put("file", iconPath(it.key, it.file)) },
            "paymentMethods" to book.methods.asSequence().map { methodToJson(it) },
            "payees" to book.payees.asSequence().filter { !it.builtIn }.map { JSONObject().put("id", it.id).put("name", it.name).put("type", it.type) },
            "aircraft" to aircraft.asSequence().mapIndexed { i, a -> aircraftToJson(a.aircraft, photoPaths[i]) },
            "seatMaps" to seatMaps.asSequence().map { SeatMaps.toJson(it).put("id", it.id) },
            // Only when there are some: a backup without them has none.
            landTravels.takeIf { it.isNotEmpty() }?.let { list -> "landTravels" to list.asSequence().map { landTravelToJson(it) } },
            settings?.let { "settings" to it },
        )
        val zip = Zip(out.buffered())
        try {
            val text = zip.bufferedWriter() // flushed at the end of each entry; closing it would close the ZIP
            fun entry(name: String, write: (Writer) -> Unit) {
                zip.putNextEntry(ZipEntry(name))
                write(text)
                text.flush()
                zip.closeEntry()
            }
            entry(MANIFEST) { writeManifest(it, manifest) }
            entry(CSV) { Csv.serializeTo(it, flights, book) } // row by row, not one text
            kept.forEachIndexed { i, t -> t.text().let { track -> entry(paths[i]) { it.write(track) } } }
            // The Dashboard's notes: a part of their own, never mixed into the flights.
            if (notes.isNotEmpty()) entry(DashboardNotes.FILE) { it.write(DashboardNotes.toJson(notes).toString()) }
            passportPhoto?.let { photo ->
                zip.putNextEntry(ZipEntry(PASSPORT_PHOTO))
                zip.write(photo())
                zip.closeEntry()
            }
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
            zip.close()
        } catch (e: Throwable) {
            // Without the ZIP's directory at its end, what was written can't be opened as a backup: the ZIP is let go
            // unfinished (closing it would write its directory), its compressor's memory freed.
            runCatching { zip.abandon() }
            runCatching { out.close() }
            throw e
        }
    }

    /** A ZIP being written that can be let go unfinished ([abandon]), without its directory. */
    private class Zip(out: OutputStream) : ZipOutputStream(out) {
        /** Frees the compressor, which only [close] would, after writing the directory. Nothing is written after this. */
        fun abandon() = def.end()
    }

    /**
     * Writes a manifest's [fields] to [w] as one JSON object, without spaces, one part at a time: a string, a number, a
     * JSON object, or an array as a sequence of objects, each made, written and let go in turn. A backup of many seat
     * maps is never one text or one JSON object in memory, which could take more than the app may have.
     */
    private fun writeManifest(w: Writer, fields: List<Pair<String, Any>>) {
        w.write("{")
        fields.forEachIndexed { i, (key, value) ->
            if (i > 0) w.write(",")
            w.write(JSONObject.quote(key))
            w.write(":")
            when (value) {
                is String -> w.write(JSONObject.quote(value))
                is Sequence<*> -> {
                    w.write("[")
                    value.forEachIndexed { j, item ->
                        if (j > 0) w.write(",")
                        w.write(item.toString())
                    }
                    w.write("]")
                }
                else -> w.write(value.toString())
            }
        }
        w.write("}")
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
        /** The Dashboard's notes on the backup's flights (backups from 0.1.7 on). */
        val dashboard: Map<String, FlightNote> = emptyMap(),
        private val passportPhotoEntry: ZipEntry? = null,
        /** The land travels (backups from 0.1.8 on; none in older ones). */
        val landTravels: List<LandTravel> = emptyList(),
        /** The flights left out: airports the reference data doesn't know, or times that can't be converted ([Incoming]). */
        val skipped: Incoming.Skipped = Incoming.Skipped(),
    ) : Closeable {
        /** The photo of the passport's data page, or null (none, or too large to be one). */
        fun passportPhoto(): ByteArray? = passportPhotoEntry?.let { runCatching { readBytes(zip, it, MAX_PHOTO_BYTES) }.getOrNull() }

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
     * names the types of the flights of aircraft using seat maps from before the grid without a type of their own, and
     * takes the flights in as the logbook takes them ([flightsFromJson]): those with an airport it doesn't know are left
     * out ([Archive.skipped]). Without it, the flights are read as written, but for those with local times, left out.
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
            val manifest = try {
                Capped(zip.getInputStream(entry), maxEntryBytes, entry.name).reader(Charsets.UTF_8).use { readManifest(it) }
            } catch (e: org.json.JSONException) {
                throw Invalid(DAMAGED)
            }
            val json = manifest.fields
            val format = json.optString("format")
            if (format != FORMAT && format != ICON_PACK_FORMAT && format != SEAT_MAP_PACK_FORMAT) throw Invalid(notOurs)
            val iconsOnly = format == ICON_PACK_FORMAT
            val mapsOnly = format == SEAT_MAP_PACK_FORMAT
            val version = json.optInt("version", 0)
            if (version > VERSION) {
                throw Invalid(if (mapsOnly) "This seat map package was made for a newer version of Arctern. Update the app to add it." else "This backup was made by a newer version of Arctern. Update the app to restore it.")
            }
            if (version < 1) throw Invalid("This backup is damaged: it has no valid version.")
            fun list(key: String) = manifest.objects(key).toList()
            if (mapsOnly) {
                // Only the seat maps' files, each listed once, read when the maps are added.
                val files = list("seatMaps").mapNotNull { o -> zip.getEntry(o.optString("file"))?.takeIf { !it.isDirectory } }.distinctBy { it.name }
                if (files.isEmpty()) throw Invalid("This seat map package has no seat maps.")
                return Archive(zip, emptyList(), emptyList(), seatMapsOnly = true, mapFiles = files)
            }
            var connectionsKnown = true
            val (flights, skipped) = flightsFromJson((if (iconsOnly) emptySequence() else manifest.objects("flights")).onEach { o ->
                if (!o.has("grouped")) connectionsKnown = false
            }, ref)
            val ids = flights.map { it.id }.toSet()
            val tracks = list("tracks").mapNotNull { t ->
                val flightId = t.optString("flightId")
                val path = t.optString("file")
                val trackEntry = zip.getEntry(path)?.takeIf { !it.isDirectory }
                if (flightId !in ids || trackEntry == null) return@mapNotNull null
                val name = t.optString("name").ifBlank { path.substringAfterLast('/') }
                // No larger than a track file can be attached: a bigger one is skipped unread.
                Track(flightId, name, path.substringAfterLast('/')) { read(zip, trackEntry, minOf(maxEntryBytes, Tracks.MAX_FILE_BYTES)) }
            }
            val icons = list("airlineIcons").mapNotNull { o ->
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
            // Each map's JSON read as it is reached, and let go once it is a map.
            val seatMaps = manifest.objects("seatMaps").mapNotNull { o ->
                o.optLong("id").takeIf { it > 0 }?.let { id -> SeatMaps.fromJson(o, id, SeatMaps.usersType(aircraft.filter { it.seatMapId == id }, linked, ref)) }
            }.toList()
            // The Dashboard's notes, a part of their own; one that can't be read is left out.
            val dashboard = zip.getEntry(DashboardNotes.FILE)?.takeIf { !it.isDirectory }?.let { e ->
                runCatching { DashboardNotes.fromJson(JSONObject(read(zip, e, MAX_ICON_BYTES))).filterKeys { it in ids } }.getOrNull()
            }.orEmpty()
            // Only between airports the app knows, as every one it keeps.
            val landTravels = if (iconsOnly) emptyList() else list("landTravels").map(::landTravelFromJson).filter { t ->
                ref == null || listOf(t.departureIata.ifEmpty { t.departureIcao }, t.arrivalIata.ifEmpty { t.arrivalIcao }).all { code ->
                    code.isNotBlank() && (ref.airportOn(code, t.travelDate) ?: ref.airport(code)) != null
                }
            }
            return Archive(
                zip, paid, tracks, connectionsKnown, icons, iconsOnly, settings, book, aircraft, photos, seatMaps,
                hasBook = manifest.has("paymentMethods") || manifest.has("aircraft"),
                dashboard = dashboard,
                passportPhotoEntry = zip.getEntry(PASSPORT_PHOTO)?.takeIf { !it.isDirectory },
                landTravels = landTravels,
                skipped = skipped,
            )
        } catch (e: Throwable) {
            // Whatever went wrong, running out of memory too, the file is let go.
            runCatching { zip.close() }
            throw when (e) {
                is Invalid -> e
                is Exception -> Invalid("This backup is damaged: ${e.message}")
                else -> e
            }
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

    private const val DAMAGED = "This backup is damaged: its $MANIFEST can't be read."

    /** [input], refusing more than [max] bytes of it whatever the archive claims; [name] is its entry's. */
    private class Capped(input: InputStream, private val max: Long, private val name: String) : FilterInputStream(input) {
        private var total = 0L

        override fun read(): Int = super.read().also { if (it >= 0) count(1) }

        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) count(it) }

        private fun count(n: Int) {
            total += n
            if (total > max) throw Invalid("A file in this backup is too large: $name")
        }
    }

    /**
     * A manifest as read ([readManifest]): its [fields] but the arrays, and each array's elements as their JSON text,
     * made into objects one at a time as they are used ([objects]). All of a backup's seat maps as JSON objects at once
     * would take many times the memory of their text.
     */
    private class Manifest(val fields: JSONObject, private val arrays: Map<String, List<String>>) {
        fun has(key: String) = fields.has(key) || key in arrays

        /** The objects of the array [key] (none when it has no such array), each made as it is reached. */
        fun objects(key: String): Sequence<JSONObject> = arrays[key].orEmpty().asSequence().map { text ->
            try {
                JSONObject(text)
            } catch (e: JSONException) {
                throw Invalid(DAMAGED)
            }
        }
    }

    /**
     * Reads a manifest from [input] as it comes, never all of its text at once: a JSON object whose values are kept as
     * [Manifest] has them. Throws a JSON exception where it isn't one.
     */
    private fun readManifest(input: Reader): Manifest {
        val json = JsonText(input)
        val fields = JSONObject()
        val arrays = HashMap<String, List<String>>()
        json.take('{')
        if (!json.takes('}')) {
            do {
                val key = JSONTokener(json.value()).nextValue() as? String ?: throw JSONException("A name expected")
                json.take(':')
                if (json.takes('[')) {
                    val items = ArrayList<String>()
                    if (!json.takes(']')) {
                        do {
                            items += json.value()
                        } while (json.takes(','))
                        json.take(']')
                    }
                    arrays[key] = items
                } else {
                    fields.put(key, JSONTokener(json.value()).nextValue())
                }
            } while (json.takes(','))
            json.take('}')
        }
        return Manifest(fields, arrays)
    }

    /** JSON text read from [input] as it comes, a value's text at a time, through a buffer of its own. */
    private class JsonText(private val input: Reader) {
        private val buffer = CharArray(1 shl 16)
        private var length = 0
        private var at = 0
        private val text = StringBuilder()

        /** The next character, -1 at the end; not taken. */
        private fun peek(): Int {
            if (at == length) {
                length = maxOf(input.read(buffer), 0)
                at = 0
                if (length == 0) return -1
            }
            return buffer[at].code
        }

        private fun space() {
            while (peek().let { it == ' '.code || it == '\n'.code || it == '\r'.code || it == '\t'.code }) at++
        }

        /** Whether [c] comes next, past any white space; taken if so. */
        fun takes(c: Char): Boolean {
            space()
            return (peek() == c.code).also { if (it) at++ }
        }

        /** Takes [c], which must come next past any white space. */
        fun take(c: Char) {
            if (!takes(c)) throw JSONException("'$c' expected")
        }

        /**
         * The text of the next value, past any white space, as written: an object or an array to its closing bracket, a
         * string to its closing quote, anything else (a number, true, false, null) up to what ends it.
         */
        fun value(): String {
            space()
            text.setLength(0)
            var depth = 0
            var quoted = false
            while (true) {
                val c = peek()
                if (c < 0) throw JSONException("The text ends within a value")
                val ch = c.toChar()
                if (!quoted && depth == 0 && (ch == ',' || ch == ':' || ch == '}' || ch == ']')) break
                at++
                text.append(ch)
                if (quoted) {
                    if (ch == '\\') {
                        if (peek() < 0) throw JSONException("The text ends within a string")
                        text.append(buffer[at++])
                    } else if (ch == '"') {
                        quoted = false
                        if (depth == 0) break
                    }
                } else when (ch) {
                    '"' -> quoted = true
                    '{', '[' -> depth++
                    '}', ']' -> if (--depth == 0) break
                }
            }
            if (text.isEmpty()) throw JSONException("A value expected")
            return text.toString()
        }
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
        put("dataSource", f.dataSource)
        putIfKnown("aircraftId", f.aircraftId)
        // Its duration is one given (the app's estimates aren't kept): a file from before, without this, is judged by value.
        put("durationEstimated", false)
        if (f.payments.isNotEmpty()) put("payments", JSONArray().apply { f.payments.forEach { put(paymentToJson(it)) } })
    }

    /**
     * The flight [flightToJson] (or an older version) wrote, as the logbook takes it with [ref] ([Incoming.admit]): its
     * airports known, its local times (older versions kept them while a zone was unknown) in UTC, its duration kept only
     * as given (`durationEstimated`: true for the app's estimate, false for one given; without it, as older files are,
     * judged by value). Without [ref], as written; one with local times is left out then. A backup, the import conflict
     * queue and the edit history read their flights by this.
     */
    fun flightFromJson(o: JSONObject, ref: ReferenceData?): Incoming.Admitted {
        val f = flightFromJson(o)
        val local = LocalTimes.fromJson(o)
        val mark = if (o.has("durationEstimated") && !o.isNull("durationEstimated")) o.optBoolean("durationEstimated") else null
        if (ref == null) return Incoming.Admitted(f.takeIf { local.isEmpty }, emptyList())
        return Incoming.admit(f, local, mark, ref)
    }

    /** [flightFromJson] of each of [objects], in order: the flights taken in, and those left out. */
    fun flightsFromJson(objects: Sequence<JSONObject>, ref: ReferenceData?): Pair<List<Flight>, Incoming.Skipped> {
        var skipped = Incoming.Skipped()
        val flights = objects.mapNotNull { o -> flightFromJson(o, ref).also { skipped += it }.flight }.toList()
        return flights to skipped
    }

    /** The flight [flightToJson] wrote, as written (no local times: [LocalTimes.fromJson]); fields missing from the file get the defaults. */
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
            grouped = o.optBoolean("grouped"),
            dataSource = str("dataSource"),
            aircraftId = long("aircraftId"),
            // Backups before 0.1.4 have one price and its currency instead. Their purchase date is the date of the
            // payments that have none.
            payments = (o.optJSONArray("payments")?.let { a -> (0 until a.length()).map { paymentFromJson(a.getJSONObject(it)) } }
                ?: double("price")?.let { listOf(Payment(it, str("priceCurrency"))) }.orEmpty())
                .map { p -> if (p.date == null) p.copy(date = long("purchaseDate")) else p },
        )
    }

    /** Every field of [t]. */
    fun landTravelToJson(t: LandTravel): JSONObject = JSONObject()
        .put("id", t.id).put("travelDate", t.travelDate)
        .put("departureIata", t.departureIata).put("departureIcao", t.departureIcao).put("departureUtc", t.departureUtc)
        .put("arrivalIata", t.arrivalIata).put("arrivalIcao", t.arrivalIcao).put("arrivalUtc", t.arrivalUtc)

    /**
     * The land travel [landTravelToJson] wrote: `id` and both times required; codes missing are empty, a missing
     * `travelDate` the departure's UTC date.
     */
    fun landTravelFromJson(o: JSONObject): LandTravel {
        fun str(key: String) = if (o.has(key) && !o.isNull(key)) o.getString(key) else ""
        val departure = o.getLong("departureUtc")
        return LandTravel(
            id = o.getString("id"),
            travelDate = if (o.has("travelDate") && !o.isNull("travelDate")) o.getLong("travelDate") else Math.floorDiv(departure, DAY_MS) * DAY_MS,
            departureIata = str("departureIata"),
            departureIcao = str("departureIcao"),
            departureUtc = departure,
            arrivalIata = str("arrivalIata"),
            arrivalIcao = str("arrivalIcao"),
            arrivalUtc = o.getLong("arrivalUtc"),
        )
    }

    private const val DAY_MS = 86_400_000L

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
