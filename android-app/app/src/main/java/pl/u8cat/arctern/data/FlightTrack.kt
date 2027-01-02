package pl.u8cat.arctern.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * A recorded track attached to a flight (from a GPX or KML file), kept apart from the flights table so the flight
 * list doesn't load it. [points] is "lat,lon;lat,lon;…" (see util/Tracks); the flight stores the length as
 * Flight.trackDistance.
 */
@Entity(tableName = "tracks")
data class FlightTrack(
    @PrimaryKey val flightId: String,
    val name: String,
    val points: String,
)

/** A track's flight and file name, without its points. */
data class TrackInfo(val flightId: String, val name: String)

@Dao
interface TrackDao {
    /**
     * The whole row: only for tracks whose points fit Android's cursor window (2 MB); FlightRepository.track reads them
     * in parts ([pointsPart]) instead.
     */
    @Query("SELECT * FROM tracks WHERE flightId = :flightId")
    suspend fun get(flightId: String): FlightTrack?

    @Query("SELECT flightId, name FROM tracks")
    suspend fun list(): List<TrackInfo>

    /** A track's flight and file name, without its points; null without a track. */
    @Query("SELECT flightId, name FROM tracks WHERE flightId = :flightId")
    suspend fun info(flightId: String): TrackInfo?

    /** How many characters a track's points have. */
    @Query("SELECT length(points) FROM tracks WHERE flightId = :flightId")
    suspend fun pointsLength(flightId: String): Int?

    /** [count] characters of a track's points from the [start]th (1 being the first). */
    @Query("SELECT substr(points, :start, :count) FROM tracks WHERE flightId = :flightId")
    suspend fun pointsPart(flightId: String, start: Int, count: Int): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(track: FlightTrack)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putAll(tracks: List<FlightTrack>)

    @Query("DELETE FROM tracks WHERE flightId = :flightId")
    suspend fun delete(flightId: String)

    /** Deletes the tracks of these flights (at most FlightRepository.ID_CHUNK). */
    @Query("DELETE FROM tracks WHERE flightId IN (:flightIds)")
    suspend fun deleteIds(flightIds: List<String>)

    @Query("DELETE FROM tracks")
    suspend fun clear()
}
