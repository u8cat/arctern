package pl.u8cat.arctern.data

import androidx.room.Entity
import androidx.room.PrimaryKey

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
