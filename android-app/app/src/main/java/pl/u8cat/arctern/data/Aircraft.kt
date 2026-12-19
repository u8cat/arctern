package pl.u8cat.arctern.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow
import java.util.Locale

/**
 * An aircraft (DB v4; [seats] and [seatMapId] since v5), as a flight tracker's aircraft page describes it: [registration] (trimmed and upper-cased,
 * [key]), [model] ("Airbus A320-214"), ICAO [typeCode] ("A320"), manufacturer [serialNumber] (MSN, as text: "1234"),
 * [built] (a partial date: "2007", "2007-11" or "2007-11-15"), [modeS] (ICAO 24-bit address in hex, "A1B2C3"), its
 * [seats] per cabin ("F8 C78 W52 Y371": first, business, premium economy, economy; see [parseSeats]), the
 * [airline] it flies for and its [operator] when another (with their codes), the [country] of registration, and a
 * [photo] (a file in app storage, see FlightRepository) with its [photoCredit], and its [SeatMap] ([seatMapId], which
 * other aircraft may share). The airline, operator, Mode S and country are as the user looked them up, not as on each
 * flight's date.
 *
 * Flights link to an aircraft by their registration ([Flight.aircraftId]), each flight keeping the registration it
 * flew under: for now one aircraft per registration. One without flights or details is removed.
 */
@Entity(
    tableName = "aircraft", indices = [Index("registration"), Index("seatMapId")],
    foreignKeys = [ForeignKey(entity = SeatMapRow::class, parentColumns = ["id"], childColumns = ["seatMapId"], onDelete = ForeignKey.SET_NULL)],
)
data class Aircraft(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val registration: String,
    val model: String = "",
    val typeCode: String = "",
    val serialNumber: String = "",
    val built: String = "",
    val modeS: String = "",
    val airline: String = "",
    val airlineCode: String = "",
    val operator: String = "",
    val operatorCode: String = "",
    val country: String = "",
    val photo: String = "",
    val photoCredit: String = "",
    val seats: String = "",
    val seatMapId: Long? = null,
) {
    /** Whether it holds anything beyond its registration. */
    val hasDetails: Boolean
        get() = seatMapId != null ||
            listOf(model, typeCode, serialNumber, built, modeS, airline, airlineCode, operator, operatorCode, country, photo, photoCredit, seats)
                .any { it.isNotBlank() }

    companion object {
        /** How registrations are compared and stored here: trimmed and upper-cased, as the registration rankings do. */
        fun key(registration: String): String = registration.trim().uppercase(Locale.ROOT)

        /** The cabins seats are counted in, front to back: first, business, premium economy, economy. */
        val CABINS = listOf('F', 'C', 'W', 'Y')

        /**
         * Seats as typed or as a source gives them ("C78 Y371", "y371, c 78", "J30/Y150"), in the form kept: the cabins
         * in [CABINS] order, each its letter and count, no cabin without seats ("C78 Y371"); J counts as business. ""
         * for nothing typed; null when it can't be read (another letter, a cabin twice, stray text).
         */
        fun parseSeats(text: String): String? {
            val rest = text.uppercase(Locale.ROOT).replace(Regex("[\\s,/;·]+"), " ").replace(Regex("([A-Z]) (\\d)"), "$1$2").trim()
            if (rest.isEmpty()) return ""
            val counts = mutableMapOf<Char, Int>()
            for (token in rest.split(' ')) {
                val m = Regex("([A-Z])(\\d{1,4})").matchEntire(token) ?: return null
                val cabin = m.groupValues[1][0].let { if (it == 'J') 'C' else it }
                if (cabin !in CABINS || cabin in counts) return null
                counts[cabin] = m.groupValues[2].toInt()
            }
            return CABINS.filter { (counts[it] ?: 0) > 0 }.joinToString(" ") { "$it${counts[it]}" }
        }

        /** The seats per cabin of a [seats] value as kept. */
        fun seatCounts(seats: String): Map<Char, Int> =
            Regex("([A-Z])(\\d+)").findAll(seats).associate { it.groupValues[1][0] to it.groupValues[2].toInt() }

        /** A [built] date as typed: "2007", "2007-11" or "2007-11-15" (a month or day of 1–9 may lack its 0), else null. */
        fun parseBuilt(text: String): String? {
            val m = Regex("""(\d{4})(?:-(\d{1,2})(?:-(\d{1,2}))?)?""").matchEntire(text.trim()) ?: return null
            val (y, mo, d) = m.destructured
            if (mo.isEmpty()) return y
            val month = mo.toInt().takeIf { it in 1..12 } ?: return null
            if (d.isEmpty()) return "%s-%02d".format(Locale.ROOT, y, month)
            val day = d.toInt()
            return runCatching { java.time.LocalDate.of(y.toInt(), month, day) }.getOrNull()?.toString()
        }
    }
}

@Dao
interface AircraftDao {
    @Query("SELECT * FROM aircraft ORDER BY registration")
    fun observeAll(): Flow<List<Aircraft>>

    @Query("SELECT * FROM aircraft")
    suspend fun getAll(): List<Aircraft>

    @Query("SELECT * FROM aircraft WHERE id = :id")
    suspend fun get(id: Long): Aircraft?

    @Update
    suspend fun update(a: Aircraft)

    @androidx.room.Insert
    suspend fun insert(a: Aircraft): Long

    @Query("DELETE FROM aircraft")
    suspend fun clear()
}
