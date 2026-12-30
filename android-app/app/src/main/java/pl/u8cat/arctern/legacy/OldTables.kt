package pl.u8cat.arctern.legacy

import android.database.Cursor
import pl.u8cat.arctern.data.Aircraft
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.data.SeatMap
import pl.u8cat.arctern.data.SeatMapRows
import pl.u8cat.arctern.util.SeatMaps

/** Something to run SQL on: Room's database in a migration, or the database file itself before Room opens it. */
interface Sql {
    fun exec(sql: String, args: Array<Any?> = emptyArray())
    fun query(sql: String, args: Array<Any?> = emptyArray()): Cursor

    /** The columns of [table]; none when there is no such table. */
    fun columns(table: String): Set<String> = query("PRAGMA table_info(`$table`)").use { c -> buildSet { while (c.moveToNext()) add(c.getString(1)) } }
}

/**
 * Seat maps kept as sections of rows: as 0.1.5 kept them (DB v5: `seat_sections`, `seat_lines`, `seat_items`, kinds
 * among `seat_marks`), or with facilities over `seat_spots` and `seat_legroom` (the late columns or not), turned into
 * today's ([Regrid]; one without a type given that of the aircraft using it, as it is drawn) and kept in today's tables
 * ([SeatMapRows]), each with its id, so that aircraft keep theirs.
 */
object OldTables {
    /** Today's tables of seat maps' parts, as Room makes them. */
    val CREATE = listOf(
        "CREATE TABLE IF NOT EXISTS `seat_decks` (`mapId` INTEGER NOT NULL, `deck` INTEGER NOT NULL, `width` INTEGER NOT NULL, `length` INTEGER NOT NULL, `wingFirst` INTEGER, `wingLast` INTEGER, `tailFrom` INTEGER, `tailWidth` REAL, `noseTo` INTEGER, `noseWidth` REAL, PRIMARY KEY(`mapId`, `deck`), FOREIGN KEY(`mapId`) REFERENCES `seat_maps`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE TABLE IF NOT EXISTS `seat_seats` (`mapId` INTEGER NOT NULL, `rowNumber` INTEGER NOT NULL, `letter` TEXT NOT NULL, `deck` INTEGER NOT NULL, `cabin` TEXT NOT NULL, `x` INTEGER NOT NULL, `y` INTEGER NOT NULL, `w` INTEGER NOT NULL, `h` INTEGER NOT NULL, `angle` INTEGER NOT NULL, `facesBack` INTEGER NOT NULL, PRIMARY KEY(`mapId`, `rowNumber`, `letter`), FOREIGN KEY(`mapId`) REFERENCES `seat_maps`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE TABLE IF NOT EXISTS `seat_marks` (`mapId` INTEGER NOT NULL, `seat` TEXT NOT NULL, `mark` TEXT NOT NULL, PRIMARY KEY(`mapId`, `seat`, `mark`), FOREIGN KEY(`mapId`) REFERENCES `seat_maps`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE TABLE IF NOT EXISTS `seat_facilities` (`mapId` INTEGER NOT NULL, `facility` INTEGER NOT NULL, `kind` TEXT NOT NULL, `deck` INTEGER NOT NULL, PRIMARY KEY(`mapId`, `facility`), FOREIGN KEY(`mapId`) REFERENCES `seat_maps`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE TABLE IF NOT EXISTS `seat_boxes` (`mapId` INTEGER NOT NULL, `facility` INTEGER NOT NULL, `x` INTEGER NOT NULL, `y` INTEGER NOT NULL, `w` INTEGER NOT NULL, `h` INTEGER NOT NULL, PRIMARY KEY(`mapId`, `facility`, `x`, `y`, `w`, `h`), FOREIGN KEY(`mapId`, `facility`) REFERENCES `seat_facilities`(`mapId`, `facility`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE INDEX IF NOT EXISTS `index_seat_boxes_mapId_facility` ON `seat_boxes` (`mapId`, `facility`)",
        "CREATE TABLE IF NOT EXISTS `seat_doors` (`mapId` INTEGER NOT NULL, `deck` INTEGER NOT NULL, `side` INTEGER NOT NULL, `y` INTEGER NOT NULL, `h` INTEGER NOT NULL, PRIMARY KEY(`mapId`, `deck`, `side`, `y`), FOREIGN KEY(`mapId`) REFERENCES `seat_maps`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    )

    private const val CREATE_MAPS = "CREATE TABLE IF NOT EXISTS `seat_maps` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `airline` TEXT NOT NULL, `name` TEXT NOT NULL, `typeCode` TEXT NOT NULL, `wingSweep` REAL, `wingTrailing` REAL)"

    /** The old tables, children first. */
    private val OLD = listOf("seat_spots", "seat_facilities", "seat_items", "seat_legroom", "seat_lines", "seat_sections", "seat_marks")

    /** Whether [db] keeps its seat maps the old way (sections of rows). */
    fun old(db: Sql): Boolean = db.columns("seat_sections").isNotEmpty()

    /** Every map in [db]'s old tables, by id; null for one that can't be read. */
    fun read(db: Sql): List<Pair<Long, OldSeatMap?>> {
        val mapCols = db.columns("seat_maps")
        val secCols = db.columns("seat_sections")
        val hasItems = db.columns("seat_items").isNotEmpty()
        val hasSpots = db.columns("seat_spots").isNotEmpty()
        val hasLegroom = db.columns("seat_legroom").isNotEmpty()
        val kinds = OldSeatMap.Kind.entries.associateBy { it.key }
        fun col(c: Cursor, name: String): Int = c.getColumnIndex(name)
        fun int(c: Cursor, name: String): Int? = col(c, name).takeIf { it >= 0 && !c.isNull(it) }?.let { c.getInt(it) }
        fun float(c: Cursor, name: String): Float? = col(c, name).takeIf { it >= 0 && !c.isNull(it) }?.let { c.getFloat(it) }
        fun text(c: Cursor, name: String): String = col(c, name).takeIf { it >= 0 && !c.isNull(it) }?.let { c.getString(it) }.orEmpty()
        val rows = db.query("SELECT * FROM seat_maps").use { c ->
            buildList {
                while (c.moveToNext()) {
                    val id = c.getLong(col(c, "id"))
                    fun range(a: String, b: String) = int(c, a)?.let { x -> int(c, b)?.let { y -> x..y } }
                    fun taper(from: String, width: String, line: String) =
                        int(c, from)?.let { f -> float(c, width)?.let { w -> OldSeatMap.Taper(f, w, int(c, line)) } }
                    val shape = float(c, "wingSweep")?.let { s -> float(c, "wingTrailing")?.let { t -> OldSeatMap.WingShape(s, t) } }
                    add(
                        OldSeatMap(
                            id, wing = range("wingFirst", "wingLast"), upperWing = range("upperWingFirst", "upperWingLast"),
                            airline = text(c, "airline"), name = text(c, "name"), typeCode = text(c, "typeCode"), wingShape = shape,
                            tail = taper("tailFrom", "tailWidth", "tailLine"), upperTail = taper("upperTailFrom", "upperTailWidth", "upperTailLine"),
                        ),
                    )
                }
            }
        }
        if (mapCols.isEmpty()) return emptyList()
        return rows.map { base ->
            val args = arrayOf<Any?>(base.id)
            base.id to runCatching {
                val sections = db.query("SELECT * FROM seat_sections WHERE mapId = ?", args).use { c ->
                    buildList {
                        while (c.moveToNext()) {
                            val bits = int(c, "halfBack") ?: 0
                            add(
                                OldSeatMap.Section(
                                    text(c, "cabin").firstOrNull() ?: 'Y', int(c, "firstRow")!!, int(c, "lastRow")!!, text(c, "letters"), int(c, "deck") ?: 0,
                                    (0 until 31).filter { bits and (1 shl it) != 0 }.toSet(),
                                    if ("angle" in secCols) int(c, "angle") ?: 0 else 0, if ("pairs" in secCols) (int(c, "pairs") ?: 0) != 0 else false,
                                ),
                            )
                        }
                    }
                }
                val lines = db.query("SELECT deck, beforeRow, line, doorLeft, doorRight FROM seat_lines WHERE mapId = ?", args).use { c ->
                    buildList { while (c.moveToNext()) add(Triple(c.getInt(0) to c.getInt(1), c.getInt(2), OldSeatMap.Line(c.getInt(3) != 0, c.getInt(4) != 0))) }
                }
                val places = lines.groupBy { it.first }.map { (key, ls) -> OldSeatMap.Place(key.first, key.second, ls.sortedBy { it.second }.map { it.third }) }
                val taken = HashMap<String, OldSeatMap.Kind>()
                val marks = HashMap<String, MutableSet<OldSeatMap.Mark>>()
                db.query("SELECT seat, mark FROM seat_marks WHERE mapId = ?", args).use { c ->
                    while (c.moveToNext()) {
                        val seat = c.getString(0)
                        val key = c.getString(1)
                        kinds[key]?.takeIf { it.monument }?.let { taken[seat] = it }
                        OldSeatMap.Mark.of(key)?.let { marks.getOrPut(seat) { mutableSetOf() } += it }
                    }
                }
                val legroom = if (!hasLegroom) emptyMap() else db.query("SELECT rowNumber, extra FROM seat_legroom WHERE mapId = ?", args).use { c ->
                    buildMap { while (c.moveToNext()) put(c.getInt(0), c.getFloat(1)) }
                }
                val m = base.copy(sections = sections, places = places, marks = marks, legroom = legroom)
                when {
                    hasSpots -> {
                        val spots = db.query("SELECT facility, seat, deck, beforeRow, line, unit FROM seat_spots WHERE mapId = ?", args).use { c ->
                            buildList {
                                while (c.moveToNext()) {
                                    val seat = c.getString(1)
                                    add(c.getInt(0) to if (seat.isNotEmpty()) OldSeatMap.Spot.Seat(seat) else OldSeatMap.Spot.Square(c.getInt(2), c.getInt(3), c.getInt(4), c.getInt(5)))
                                }
                            }
                        }.groupBy({ it.first }, { it.second })
                        val facilities = db.query("SELECT facility, kind FROM seat_facilities WHERE mapId = ? ORDER BY facility", args).use { c ->
                            buildList { while (c.moveToNext()) kinds[c.getString(1)]?.let { add(OldSeatMap.Facility(it, spots[c.getInt(0)].orEmpty())) } }
                        }
                        m.copy(facilities = facilities)
                    }
                    hasItems -> {
                        val items = db.query("SELECT deck, beforeRow, line, fromUnit, toUnit, kind FROM seat_items WHERE mapId = ?", args).use { c ->
                            buildList { while (c.moveToNext()) kinds[c.getString(5)]?.let { add(OldSeatMap.LegacyItem(c.getInt(0), c.getInt(1), c.getInt(2), it, c.getInt(3), c.getInt(4))) } }
                        }
                        m.withLegacy(items, taken)
                    }
                    else -> m
                }
            }.getOrNull()?.takeIf { it.problem() == null }
        }
    }

    /**
     * The type each map of [db] without one is drawn with, by map: that of the aircraft using it ([SeatMaps.usersType],
     * their flights' types named by [ref]).
     */
    private fun usersTypes(db: Sql, ref: ReferenceData?): Map<Long, String> {
        if ("seatMapId" !in db.columns("aircraft")) return emptyMap()
        val users = db.query("SELECT id, registration, typeCode, seatMapId FROM aircraft WHERE seatMapId IS NOT NULL").use { c ->
            buildList {
                while (c.moveToNext()) add(Aircraft(id = c.getLong(0), registration = c.getString(1).orEmpty(), typeCode = c.getString(2).orEmpty(), seatMapId = c.getLong(3)))
            }
        }
        if (users.isEmpty()) return emptyMap()
        val flights = if ("aircraftId" !in db.columns("flights")) emptyList() else db.query(
            "SELECT id, flightDate, aircraftType, aircraftName, aircraftId FROM flights WHERE aircraftId IN (SELECT id FROM aircraft WHERE seatMapId IS NOT NULL)",
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(Flight(c.getString(0), c.getLong(1), aircraftType = c.getString(2).orEmpty(), aircraftName = c.getString(3).orEmpty(), aircraftId = c.getLong(4)))
                }
            }
        }
        return users.groupBy { it.seatMapId ?: 0L }.mapValues { (_, list) -> SeatMaps.usersType(list, flights, ref) }
    }

    /**
     * Turns [db]'s old tables into today's: each map read ([read]) and converted ([Regrid]; one without a type given that
     * of the aircraft using it, [usersTypes], their flights' types named by [ref]), kept with its id (one that can't be
     * read with its name only, no seats), the old tables dropped. Foreign keys must be off.
     */
    fun regrid(db: Sql, ref: ReferenceData? = null) {
        val types = usersTypes(db, ref)
        val maps = read(db).map { (id, old) ->
            id to (old?.let { runCatching { Regrid.convert(it, type = types[id].orEmpty()) }.getOrNull() } ?: SeatMap())
        }
        val names = db.query("SELECT id, airline, name, typeCode FROM seat_maps").use { c ->
            buildMap { while (c.moveToNext()) put(c.getLong(0), Triple(c.getString(1).orEmpty(), c.getString(2).orEmpty(), c.getString(3).orEmpty())) }
        }
        for (t in OLD) db.exec("DROP TABLE IF EXISTS `$t`")
        db.exec(CREATE_MAPS.replace("`seat_maps`", "`seat_maps_new`"))
        for ((id, m) in maps) {
            val (airline, name, type) = names[id] ?: Triple(m.airline, m.name, m.typeCode)
            db.exec(
                "INSERT INTO seat_maps_new (id, airline, name, typeCode, wingSweep, wingTrailing) VALUES (?, ?, ?, ?, ?, ?)",
                arrayOf<Any?>(id, airline, name, type.ifBlank { m.typeCode }, m.wingShape?.sweep, m.wingShape?.trailing),
            )
        }
        db.exec("DROP TABLE seat_maps")
        db.exec("ALTER TABLE seat_maps_new RENAME TO seat_maps")
        for (sql in CREATE) db.exec(sql)
        for ((id, m) in maps) {
            val r = SeatMapRows.of(id, m.normalized())
            for (d in r.decks) db.exec("INSERT INTO seat_decks VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", arrayOf<Any?>(d.mapId, d.deck, d.width, d.length, d.wingFirst, d.wingLast, d.tailFrom, d.tailWidth, d.noseTo, d.noseWidth))
            for (s in r.seats) db.exec("INSERT INTO seat_seats VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", arrayOf<Any?>(s.mapId, s.rowNumber, s.letter, s.deck, s.cabin, s.x, s.y, s.w, s.h, s.angle, if (s.facesBack) 1 else 0))
            for (k in r.marks) db.exec("INSERT OR IGNORE INTO seat_marks VALUES (?, ?, ?)", arrayOf<Any?>(k.mapId, k.seat, k.mark))
            for (f in r.facilities) db.exec("INSERT INTO seat_facilities VALUES (?, ?, ?, ?)", arrayOf<Any?>(f.mapId, f.facility, f.kind, f.deck))
            for (b in r.boxes) db.exec("INSERT OR IGNORE INTO seat_boxes VALUES (?, ?, ?, ?, ?, ?)", arrayOf<Any?>(b.mapId, b.facility, b.x, b.y, b.w, b.h))
            for (o in r.doors) db.exec("INSERT OR IGNORE INTO seat_doors VALUES (?, ?, ?, ?, ?)", arrayOf<Any?>(o.mapId, o.deck, o.side, o.y, o.h))
        }
    }
}
