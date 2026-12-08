package pl.u8cat.arctern.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import pl.u8cat.arctern.util.Groups

@Database(entities = [Flight::class, FlightTrack::class], version = 3, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun flightDao(): FlightDao
    abstract fun trackDao(): TrackDao

    companion object {
        @Volatile
        private var instance: AppDatabase? = null

        /**
         * v2 (app 0.1.1): seat type and flight reason; times stored in UTC (existing local times stay in depHour/arrHour
         * until the view model converts them with the airports' time zones, see FlightTimes.resolve, which needs the
         * reference data); `confirmed`, the user's override of ⚠️ warnings; actual times, gates, terminals, runways, belt,
         * booking, price, status, codeshare, estimated scheduled times, the date of a scheduled arrival still waiting
         * for its time zone; GPX/KML tracks; `purchaseDate`; `grouped`, a flight connected to the one before it (see
         * util/Groups), set here by the connection rule for the flights already logged, after that only by the user.
         */
        internal val MIGRATION_1_2 = object : Migration(1, 2) {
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
                val legs = mutableListOf<Groups.Leg>()
                db.query(
                    "SELECT id, departureIata, departureIcao, arrivalIata, arrivalIcao, depUtc, arrUtc, actualDepUtc, " +
                        "actualArrUtc, bookingReference, cancelled, flightDate FROM flights"
                ).use { c ->
                    fun long(i: Int): Long? = if (c.isNull(i)) null else c.getLong(i)
                    while (c.moveToNext()) {
                        legs += Groups.Leg(
                            id = c.getString(0), fromIata = c.getString(1), fromIcao = c.getString(2),
                            toIata = c.getString(3), toIcao = c.getString(4),
                            dep = long(7) ?: long(5), arr = long(8) ?: long(6),
                            booking = c.getString(9), cancelled = c.getInt(10) != 0, flightDate = c.getLong(11),
                        )
                    }
                }
                for (id in Groups.connectedIds(legs)) db.execSQL("UPDATE flights SET grouped = 1 WHERE id = ?", arrayOf<Any>(id))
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

        fun get(context: Context): AppDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "arctern.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .build()
                    .also { instance = it }
            }
    }
}
