package pl.u8cat.arctern.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow
import java.util.Locale

/**
 * An aircraft (DB v4), as a flight tracker's aircraft page describes it: [registration] (trimmed and upper-cased,
 * [key]), [model] ("Airbus A320-214"), ICAO [typeCode] ("A320"), manufacturer [serialNumber] (MSN, as text: "1234"),
 * [built] (a partial date: "2007", "2007-11" or "2007-11-15"), [modeS] (ICAO 24-bit address in hex, "A1B2C3"), the
 * [airline] it flies for and its [operator] when another (with their codes), the [country] of registration, and a
 * [photo] (a file in app storage, see FlightRepository) with its [photoCredit]. The airline, operator, Mode S and country
 * are as the user looked them up, not as on each flight's date.
 *
 * Flights link to an aircraft by their registration ([Flight.aircraftId]), each flight keeping the registration it
 * flew under: for now one aircraft per registration. One without flights or details is removed.
 */
@Entity(tableName = "aircraft", indices = [Index("registration")])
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
) {
    /** Whether it holds anything beyond its registration. */
    val hasDetails: Boolean
        get() = listOf(model, typeCode, serialNumber, built, modeS, airline, airlineCode, operator, operatorCode, country, photo, photoCredit)
            .any { it.isNotBlank() }

    companion object {
        /** How registrations are compared and stored here: trimmed and upper-cased, as the registration rankings do. */
        fun key(registration: String): String = registration.trim().uppercase(Locale.ROOT)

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
