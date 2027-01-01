package pl.u8cat.arctern.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * A journey by land (train, car, bus…) the user recorded: from an airport to an airport (codes as a flight's; an
 * airport stands for its city), when it left and arrived. Not a flight: it counts in no statistics, only in where the
 * time between flights was spent (the passport's home airport).
 */
@Entity(tableName = "land_travels")
data class LandTravel(
    @PrimaryKey val id: String,
    /** The departure's local date, as a flight's flightDate (epoch ms of that date at 00:00 UTC): its passport year. */
    val travelDate: Long,
    val departureIata: String = "",
    val departureIcao: String = "",
    /** When it left, epoch milliseconds (UTC). */
    val departureUtc: Long,
    val arrivalIata: String = "",
    val arrivalIcao: String = "",
    /** When it arrived, epoch milliseconds (UTC); not before [departureUtc]. */
    val arrivalUtc: Long,
)

/** The land travels, in the order they left. */
@Dao
interface LandTravelDao {
    @Query("SELECT * FROM land_travels ORDER BY departureUtc")
    fun observeAll(): Flow<List<LandTravel>>

    @Query("SELECT * FROM land_travels ORDER BY departureUtc")
    suspend fun getAll(): List<LandTravel>

    /** Adds each, or replaces the one with its id. */
    @Upsert
    suspend fun upsert(travels: List<LandTravel>)

    @Query("DELETE FROM land_travels WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM land_travels")
    suspend fun clear()

    /** Every land travel becomes one of [travels]: a backup's, restored with Replace. */
    @Transaction
    suspend fun replaceAll(travels: List<LandTravel>) {
        clear()
        upsert(travels)
    }
}
