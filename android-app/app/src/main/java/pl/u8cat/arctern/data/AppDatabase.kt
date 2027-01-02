package pl.u8cat.arctern.data

import android.content.Context
import androidx.core.content.edit
import androidx.core.database.sqlite.transaction
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import pl.u8cat.arctern.legacy.OldTables
import pl.u8cat.arctern.legacy.Sql

@Database(
    entities = [
        Flight::class, FlightTrack::class, PriceRow::class, PaymentMethod::class, Payee::class, Aircraft::class,
        SeatMapRow::class, SeatDeckRow::class, SeatSeatRow::class, SeatMarkRow::class, SeatFacilityRow::class, SeatBoxRow::class,
        SeatDoorRow::class, LandTravel::class,
    ],
    version = 7,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun flightDao(): FlightDao
    abstract fun trackDao(): TrackDao
    abstract fun paymentDao(): PaymentDao
    abstract fun aircraftDao(): AircraftDao
    abstract fun seatMapDao(): SeatMapDao
    abstract fun landTravelDao(): LandTravelDao

    companion object {
        @Volatile
        private var instance: AppDatabase? = null

        /** Preferences of one-time updates of the stored data: which are still to do, or done. */
        internal const val DATA_UPDATES = "data-updates"

        /** In [DATA_UPDATES]: the connection rule waits for the times of the flights logged before v2 to be in UTC. */
        internal const val CONNECTIONS_PENDING = "connectionsPending"

        /**
         * In [DATA_UPDATES], set by an earlier 0.1.8 build: its flags of the durations it estimated were still to be set by
         * judging the older ones by value. The update ([UtcUpgrade]) then judges every duration by value, and removes it.
         */
        internal const val DURATIONS_PENDING = "durationsPending"

        /**
         * In [DATA_UPDATES], from 0.1.8's update ([UtcUpgrade]) until the one-time message about it is closed: how many
         * flights it took out, the name of their backup in `filesDir/`[UtcUpgrade.REMOVED_DIR], and their airports' codes
         * the reference data doesn't know (", "-separated).
         */
        internal const val REMOVED_COUNT = "removedFlights"
        internal const val REMOVED_FILE = "removedFlightsFile"
        internal const val REMOVED_CODES = "removedFlightsAirports"

        /** In [DATA_UPDATES]: the ids of the flights [UtcUpgrade] took out whose track files go once the database is open. */
        internal const val REMOVED_TRACKS = "removedFlightsTracks"

        /**
         * v2 (app 0.1.1): seat type and flight reason; times stored in UTC (existing local times stayed in depHour/arrHour
         * until the view model converted them with the airports' time zones, which needs the reference data; since v7
         * [UtcUpgrade] does); `confirmed`, the user's override of ⚠️ warnings; actual times, gates, terminals, runways, belt,
         * booking, price, status, codeshare, estimated scheduled times, the date of a scheduled arrival still waiting
         * for its time zone; GPX/KML tracks; `purchaseDate`; `grouped`, a flight connected to the one before it (see
         * util/Groups). The connection rule needs the times in UTC, which they aren't yet, so the flights already logged
         * are left for the view model to judge once it has converted them ([CONNECTIONS_PENDING]); after that only the
         * user changes the flag.
         */
        private fun migration1To2(context: Context) = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE flights ADD COLUMN seatType TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE flights ADD COLUMN flightReason TEXT NOT NULL DEFAULT ''")
                for (column in listOf("depUtc", "arrUtc", "depUtcOffset", "arrUtcOffset")) {
                    db.execSQL("ALTER TABLE flights ADD COLUMN $column INTEGER")
                }
                db.execSQL("ALTER TABLE flights ADD COLUMN confirmed INTEGER NOT NULL DEFAULT 0")
                val nullableIntegers = listOf("actualDepUtc", "actualArrUtc", "takeoffUtc", "landingUtc",
                    "actualDepLocal", "actualArrLocal", "takeoffLocal", "landingLocal")
                for (column in nullableIntegers) db.execSQL("ALTER TABLE flights ADD COLUMN $column INTEGER")
                val texts = listOf("depTerminal", "depGate", "depRunway", "arrTerminal", "arrGate", "arrRunway", "baggageBelt",
                    "bookingReference", "priceCurrency", "divertedTo", "operatingAirlineCode", "operatingAirlineName",
                    "operatingFlightNumber")
                for (column in texts) db.execSQL("ALTER TABLE flights ADD COLUMN $column TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE flights ADD COLUMN cancelled INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE flights ADD COLUMN scheduledEstimated INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE flights ADD COLUMN trackDistance REAL")
                db.execSQL("ALTER TABLE flights ADD COLUMN price REAL")
                db.execSQL("ALTER TABLE flights ADD COLUMN arrLocalDate INTEGER")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `tracks` (`flightId` TEXT NOT NULL, `name` TEXT NOT NULL, " +
                        "`points` TEXT NOT NULL, PRIMARY KEY(`flightId`))"
                )
                db.execSQL("ALTER TABLE flights ADD COLUMN purchaseDate INTEGER")
                db.execSQL("ALTER TABLE flights ADD COLUMN grouped INTEGER NOT NULL DEFAULT 0")
                context.getSharedPreferences(DATA_UPDATES, Context.MODE_PRIVATE).edit(commit = true) {
                    putBoolean(CONNECTIONS_PENDING, true)
                }
            }
        }

        /**
         * v3 (app 0.1.2): `dataSource`, where a flight's data came from, apart from its notes; `depLocalDate`, the local
         * date of a scheduled departure still waiting for its time zone, when it isn't the flight date.
         */
        internal val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE flights ADD COLUMN dataSource TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE flights ADD COLUMN depLocalDate INTEGER")
            }
        }

        /**
         * v4 (app 0.1.4): how prices are paid (`prices`, `payment_methods`, points programs among them, `payees` with the
         * two built-in ones) and the aircraft flown (`aircraft`, linked by `flights.aircraftId`). Each flight's price
         * becomes one Ticket payment, dated the flight's purchase date; each registration (trimmed, upper-cased) one
         * aircraft. `flights` loses `price`, `priceCurrency` and `purchaseDate` (a purchase date without a price goes
         * with them: when a flight was bought is now its payments' earliest date), which SQLite on Android 8 can't drop,
         * so it is built anew (foreign keys are off during migrations). The statements are Room's own for this schema.
         */
        internal val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `payment_methods` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `type` TEXT NOT NULL, `defaultAdjustment` REAL NOT NULL, `unit` TEXT NOT NULL, `pointValue` REAL, `pointCurrency` TEXT NOT NULL)")
                db.execSQL("CREATE TABLE IF NOT EXISTS `payees` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `type` TEXT NOT NULL)")
                db.execSQL("CREATE TABLE IF NOT EXISTS `aircraft` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `registration` TEXT NOT NULL, `model` TEXT NOT NULL, `typeCode` TEXT NOT NULL, `serialNumber` TEXT NOT NULL, `built` TEXT NOT NULL, `modeS` TEXT NOT NULL, `airline` TEXT NOT NULL, `airlineCode` TEXT NOT NULL, `operator` TEXT NOT NULL, `operatorCode` TEXT NOT NULL, `country` TEXT NOT NULL, `photo` TEXT NOT NULL, `photoCredit` TEXT NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_aircraft_registration` ON `aircraft` (`registration`)")
                Payee.INSERT_BUILT_IN.forEach(db::execSQL)
                db.execSQL(
                    "INSERT INTO aircraft (registration, model, typeCode, serialNumber, built, modeS, airline, airlineCode, " +
                        "operator, operatorCode, country, photo, photoCredit) SELECT DISTINCT UPPER(TRIM(registration)), " +
                        "'', '', '', '', '', '', '', '', '', '', '', '' FROM flights WHERE TRIM(registration) <> ''"
                )
                db.execSQL("CREATE TABLE IF NOT EXISTS `flights_new` (`id` TEXT NOT NULL, `flightDate` INTEGER NOT NULL, `flightNumber` TEXT NOT NULL, `airlineIata` TEXT NOT NULL, `airlineIcao` TEXT NOT NULL, `airlineName` TEXT NOT NULL, `departureIata` TEXT NOT NULL, `departureIcao` TEXT NOT NULL, `departureName` TEXT NOT NULL, `departureCity` TEXT NOT NULL, `departureCountry` TEXT NOT NULL, `arrivalIata` TEXT NOT NULL, `arrivalIcao` TEXT NOT NULL, `arrivalName` TEXT NOT NULL, `arrivalCity` TEXT NOT NULL, `arrivalCountry` TEXT NOT NULL, `aircraftType` TEXT NOT NULL, `aircraftName` TEXT NOT NULL, `registration` TEXT NOT NULL, `seatNumber` TEXT NOT NULL, `cabinClass` TEXT NOT NULL, `seatType` TEXT NOT NULL, `flightReason` TEXT NOT NULL, `notes` TEXT NOT NULL, `depHour` INTEGER NOT NULL, `depMinute` INTEGER NOT NULL, `arrHour` INTEGER NOT NULL, `arrMinute` INTEGER NOT NULL, `depUtc` INTEGER, `arrUtc` INTEGER, `depUtcOffset` INTEGER, `arrUtcOffset` INTEGER, `durationMinutes` INTEGER NOT NULL, `distance` REAL NOT NULL, `confirmed` INTEGER NOT NULL, `actualDepUtc` INTEGER, `actualArrUtc` INTEGER, `takeoffUtc` INTEGER, `landingUtc` INTEGER, `actualDepLocal` INTEGER, `actualArrLocal` INTEGER, `takeoffLocal` INTEGER, `landingLocal` INTEGER, `depTerminal` TEXT NOT NULL, `depGate` TEXT NOT NULL, `depRunway` TEXT NOT NULL, `arrTerminal` TEXT NOT NULL, `arrGate` TEXT NOT NULL, `arrRunway` TEXT NOT NULL, `baggageBelt` TEXT NOT NULL, `bookingReference` TEXT NOT NULL, `cancelled` INTEGER NOT NULL, `divertedTo` TEXT NOT NULL, `operatingAirlineCode` TEXT NOT NULL, `operatingAirlineName` TEXT NOT NULL, `operatingFlightNumber` TEXT NOT NULL, `trackDistance` REAL, `scheduledEstimated` INTEGER NOT NULL, `arrLocalDate` INTEGER, `grouped` INTEGER NOT NULL, `dataSource` TEXT NOT NULL, `depLocalDate` INTEGER, `aircraftId` INTEGER, PRIMARY KEY(`id`), FOREIGN KEY(`aircraftId`) REFERENCES `aircraft`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )")
                val columns = "`id`, `flightDate`, `flightNumber`, `airlineIata`, `airlineIcao`, `airlineName`, `departureIata`, `departureIcao`, `departureName`, `departureCity`, `departureCountry`, `arrivalIata`, `arrivalIcao`, `arrivalName`, `arrivalCity`, `arrivalCountry`, `aircraftType`, `aircraftName`, `registration`, `seatNumber`, `cabinClass`, `seatType`, `flightReason`, `notes`, `depHour`, `depMinute`, `arrHour`, `arrMinute`, `depUtc`, `arrUtc`, `depUtcOffset`, `arrUtcOffset`, `durationMinutes`, `distance`, `confirmed`, `actualDepUtc`, `actualArrUtc`, `takeoffUtc`, `landingUtc`, `actualDepLocal`, `actualArrLocal`, `takeoffLocal`, `landingLocal`, `depTerminal`, `depGate`, `depRunway`, `arrTerminal`, `arrGate`, `arrRunway`, `baggageBelt`, `bookingReference`, `cancelled`, `divertedTo`, `operatingAirlineCode`, `operatingAirlineName`, `operatingFlightNumber`, `trackDistance`, `scheduledEstimated`, `arrLocalDate`, `grouped`, `dataSource`, `depLocalDate`"
                db.execSQL(
                    "INSERT INTO flights_new ($columns, `aircraftId`) SELECT $columns, " +
                        "(SELECT a.id FROM aircraft a WHERE a.registration = UPPER(TRIM(flights.registration))) FROM flights"
                )
                db.execSQL("CREATE TABLE IF NOT EXISTS `prices` (`flightId` TEXT NOT NULL, `seq` INTEGER NOT NULL, `amount` REAL NOT NULL, `currency` TEXT NOT NULL, `method` INTEGER, `adjustment` REAL NOT NULL, `payee` INTEGER, `item` TEXT NOT NULL, `date` INTEGER, PRIMARY KEY(`flightId`, `seq`), FOREIGN KEY(`flightId`) REFERENCES `flights`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`method`) REFERENCES `payment_methods`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION , FOREIGN KEY(`payee`) REFERENCES `payees`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION )")
                db.execSQL(
                    "INSERT INTO prices (flightId, seq, amount, currency, method, adjustment, payee, item, date) " +
                        "SELECT id, 1, price, priceCurrency, NULL, 0.0, NULL, '${Payment.Item.TICKET}', purchaseDate FROM flights WHERE price IS NOT NULL"
                )
                db.execSQL("DROP TABLE flights")
                db.execSQL("ALTER TABLE flights_new RENAME TO flights")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_flights_aircraftId` ON `flights` (`aircraftId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_prices_method` ON `prices` (`method`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_prices_payee` ON `prices` (`payee`)")
            }
        }

        /**
         * v5 (app 0.1.5): an aircraft's `seats` per cabin, and seat maps (`seat_maps` with their `seat_sections`,
         * `seat_lines` with their `seat_items`, and `seat_marks`), which aircraft use by `aircraft.seatMapId`. The statements are Room's own for
         * this schema; SQLite adds a column with its foreign key as Room declares it.
         */
        internal val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE aircraft ADD COLUMN seats TEXT NOT NULL DEFAULT ''")
                db.execSQL("CREATE TABLE IF NOT EXISTS `seat_maps` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `wingFirst` INTEGER, `wingLast` INTEGER, `upperWingFirst` INTEGER, `upperWingLast` INTEGER, `airline` TEXT NOT NULL, `name` TEXT NOT NULL, `typeCode` TEXT NOT NULL)")
                db.execSQL("CREATE TABLE IF NOT EXISTS `seat_sections` (`mapId` INTEGER NOT NULL, `firstRow` INTEGER NOT NULL, `lastRow` INTEGER NOT NULL, `cabin` TEXT NOT NULL, `letters` TEXT NOT NULL, `deck` INTEGER NOT NULL, `halfBack` INTEGER NOT NULL, PRIMARY KEY(`mapId`, `firstRow`), FOREIGN KEY(`mapId`) REFERENCES `seat_maps`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
                db.execSQL("CREATE TABLE IF NOT EXISTS `seat_lines` (`mapId` INTEGER NOT NULL, `deck` INTEGER NOT NULL, `beforeRow` INTEGER NOT NULL, `line` INTEGER NOT NULL, `doorLeft` INTEGER NOT NULL, `doorRight` INTEGER NOT NULL, PRIMARY KEY(`mapId`, `deck`, `beforeRow`, `line`), FOREIGN KEY(`mapId`) REFERENCES `seat_maps`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
                db.execSQL("CREATE TABLE IF NOT EXISTS `seat_items` (`mapId` INTEGER NOT NULL, `deck` INTEGER NOT NULL, `beforeRow` INTEGER NOT NULL, `line` INTEGER NOT NULL, `fromUnit` INTEGER NOT NULL, `toUnit` INTEGER NOT NULL, `kind` TEXT NOT NULL, PRIMARY KEY(`mapId`, `deck`, `beforeRow`, `line`, `fromUnit`), FOREIGN KEY(`mapId`, `deck`, `beforeRow`, `line`) REFERENCES `seat_lines`(`mapId`, `deck`, `beforeRow`, `line`) ON UPDATE NO ACTION ON DELETE CASCADE )")
                db.execSQL("CREATE TABLE IF NOT EXISTS `seat_marks` (`mapId` INTEGER NOT NULL, `seat` TEXT NOT NULL, `mark` TEXT NOT NULL, PRIMARY KEY(`mapId`, `seat`, `mark`), FOREIGN KEY(`mapId`) REFERENCES `seat_maps`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
                db.execSQL("ALTER TABLE aircraft ADD COLUMN `seatMapId` INTEGER REFERENCES `seat_maps`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_aircraft_seatMapId` ON `aircraft` (`seatMapId`)")
            }
        }

        /**
         * v6 (app 0.1.6): seat maps on a grid of cells, each seat on its own: `seat_maps` (now `airline`, `name`,
         * `typeCode`, `wingSweep`, `wingTrailing`, ids kept), `seat_decks`, `seat_seats`, `seat_marks` (anew),
         * `seat_facilities` over `seat_boxes`, and `seat_doors`, instead of sections of rows with places between them
         * (`seat_sections`, `seat_lines`, `seat_items`, dropped): each map turned into today's as it was drawn
         * ([OldTables.regrid]; one without a type given that of the aircraft using it, their flights' types named by
         * [planes]). The statements are Room's own for this schema.
         */
        private fun migration5To6(context: Context) = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                OldTables.regrid(supportSql(db), planes(context))
            }
        }

        /**
         * v7 (app 0.1.8): `land_travels`, the journeys by land the user records (see [LandTravel]); every flight's times in
         * UTC, its airports known, a duration kept only as given, and `flights` built anew without the local times'
         * columns ([UtcUpgrade], which waits for the reference data). Any other change to the schema in 0.1.8 goes in here
         * too: one database version per app version. The statements are Room's own.
         */
        private fun migration6To7(context: Context) = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(CREATE_LAND_TRAVELS)
                UtcUpgrade.upgrade(context, supportSql(db))
            }
        }

        /** The `land_travels` table as Room makes it (a test compares it with Room's generated code). */
        internal const val CREATE_LAND_TRAVELS = "CREATE TABLE IF NOT EXISTS `land_travels` (`id` TEXT NOT NULL, `travelDate` INTEGER NOT NULL, " +
            "`departureIata` TEXT NOT NULL, `departureIcao` TEXT NOT NULL, `departureUtc` INTEGER NOT NULL, `arrivalIata` TEXT NOT NULL, " +
            "`arrivalIcao` TEXT NOT NULL, `arrivalUtc` INTEGER NOT NULL, PRIMARY KEY(`id`))"

        /** The aircraft types of `planes.json`, to name the types of old seat maps' aircraft by; none when it can't be read. */
        private fun planes(context: Context): ReferenceData? = runCatching {
            ReferenceData(emptyMap(), emptyMap(), ReferenceData.parsePlanes(context.assets.open("planes.json").bufferedReader(Charsets.UTF_8).use { it.readText() }))
        }.getOrNull()

        private fun supportSql(db: SupportSQLiteDatabase) = object : Sql {
            override fun exec(sql: String, args: Array<Any?>) = if (args.isEmpty()) db.execSQL(sql) else db.execSQL(sql, args)
            override fun query(sql: String, args: Array<Any?>) = db.query(sql, args)
        }

        /**
         * A v6 database still keeping its seat maps as sections of rows ([OldTables.old]) gets them on the grid as
         * [migration5To6] does; one with them on the grid but its decks without a nose of their own gets the columns for
         * it; either way Room then checks its schema anew instead of its recorded identity. Any other database is left as
         * it is.
         */
        private fun upgradeV6(context: Context) {
            val file = context.getDatabasePath("arctern.db")
            if (!file.exists()) return
            runCatching {
                android.database.sqlite.SQLiteDatabase.openDatabase(file.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READWRITE).use { db ->
                    if (db.version != 6) return@use
                    val sql = object : Sql {
                        override fun exec(sql: String, args: Array<Any?>) = if (args.isEmpty()) db.execSQL(sql) else db.execSQL(sql, args)
                        override fun query(sql: String, args: Array<Any?>) = db.rawQuery(sql, args.map { it?.toString() }.toTypedArray())
                    }
                    val decks = sql.columns("seat_decks")
                    val noseless = decks.isNotEmpty() && "noseTo" !in decks
                    if (!OldTables.old(sql) && !noseless) return@use
                    db.beginTransaction()
                    try {
                        if (OldTables.old(sql)) OldTables.regrid(sql, planes(context))
                        else {
                            db.execSQL("ALTER TABLE seat_decks ADD COLUMN noseTo INTEGER")
                            db.execSQL("ALTER TABLE seat_decks ADD COLUMN noseWidth REAL")
                        }
                        db.execSQL("DROP TABLE IF EXISTS room_master_table")
                        db.setTransactionSuccessful()
                    } finally {
                        db.endTransaction()
                    }
                }
            }
        }

        /**
         * A v7 database of an earlier 0.1.8 build, whose flights still have the columns of local times (and maybe the
         * duration's flag), gets [UtcUpgrade] as [migration6To7] gives it (`land_travels` too, should it lack them); Room
         * then checks its schema anew instead of its recorded identity. Any other database is left as it is. True when
         * the database is v7 without those columns (now or already).
         */
        private fun upgradeV7(context: Context): Boolean {
            val file = context.getDatabasePath("arctern.db")
            if (!file.exists()) return false
            return runCatching {
                android.database.sqlite.SQLiteDatabase.openDatabase(file.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READWRITE).use { db ->
                    if (db.version != 7) return@use false
                    val sql = object : Sql {
                        override fun exec(sql: String, args: Array<Any?>) = if (args.isEmpty()) db.execSQL(sql) else db.execSQL(sql, args)
                        override fun query(sql: String, args: Array<Any?>) = db.rawQuery(sql, args.map { it?.toString() }.toTypedArray())
                    }
                    if (sql.columns("flights").isEmpty()) return@use false
                    if (!UtcUpgrade.needed(sql)) return@use true
                    db.transaction {
                        execSQL(CREATE_LAND_TRAVELS)
                        UtcUpgrade.upgrade(context, sql)
                        execSQL("DROP TABLE IF EXISTS room_master_table")
                    }
                    true
                }
            }.getOrDefault(false)
        }

        /**
         * In [DATA_UPDATES]: [upgradeV6] and [upgradeV7] found the database v7 with today's flights, so they aren't run
         * again (each opens the database): it never goes back. Not the key of earlier 0.1.8 builds ("schemaChecked7"), set
         * before their flights lost the local times.
         */
        private const val SCHEMA_CHECKED = "schemaChecked7Utc"

        fun get(context: Context): AppDatabase =
            instance ?: synchronized(this) {
                instance ?: run {
                    val prefs = context.applicationContext.getSharedPreferences(DATA_UPDATES, Context.MODE_PRIVATE)
                    if (!prefs.getBoolean(SCHEMA_CHECKED, false)) {
                        upgradeV6(context.applicationContext)
                        if (upgradeV7(context.applicationContext)) prefs.edit { putBoolean(SCHEMA_CHECKED, true); remove("schemaChecked7") }
                    }
                    Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "arctern.db")
                        .addMigrations(
                            migration1To2(context.applicationContext), MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5,
                            migration5To6(context.applicationContext), migration6To7(context.applicationContext),
                        )
                        .addCallback(object : Callback() {
                            override fun onCreate(db: SupportSQLiteDatabase) {
                                Payee.INSERT_BUILT_IN.forEach(db::execSQL)
                            }

                            // After the update has taken flights out, their track files go (the backup keeps them).
                            override fun onOpen(db: SupportSQLiteDatabase) {
                                runCatching { UtcUpgrade.deleteRemovedTracks(context.applicationContext) }
                            }
                        })
                        .build()
                        .also { instance = it }
                }
            }
    }
}
