package pl.u8cat.arctern.data

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** A flight as read: its row and its payments' rows. */
data class FlightWithPrices(
    @Embedded val flight: Flight,
    @Relation(parentColumn = "id", entityColumn = "flightId") val prices: List<PriceRow>,
) {
    fun toFlight(): Flight = flight.copy(payments = prices.sortedBy { it.seq }.map { it.toPayment() })
}

/**
 * Flights with their payments (`prices`) and the aircraft they link to. Flights are never written with "INSERT OR
 * REPLACE": SQLite replaces by deleting, which would delete their payments too (cascade).
 */
@Dao
interface FlightDao {
    @Transaction
    @Query("SELECT * FROM flights ORDER BY flightDate DESC")
    fun observeAll(): Flow<List<FlightWithPrices>>

    @Transaction
    @Query("SELECT * FROM flights ORDER BY flightDate DESC")
    suspend fun getAll(): List<FlightWithPrices>

    @Transaction
    @Query("SELECT * FROM flights WHERE id = :id")
    suspend fun get(id: String): FlightWithPrices?

    /** The flights with these ids (at most [FlightRepository.ID_CHUNK] of them: SQLite's limit of 999 arguments). */
    @Transaction
    @Query("SELECT * FROM flights WHERE id IN (:ids)")
    suspend fun getMany(ids: List<String>): List<FlightWithPrices>

    /** Every flight's id, without reading the flights. */
    @Query("SELECT id FROM flights")
    suspend fun ids(): List<String>

    @Upsert
    suspend fun upsert(flight: Flight)

    /** 1 when the flight was there to update, else 0. */
    @Update
    suspend fun update(flight: Flight): Int

    @Query("DELETE FROM flights WHERE id = :id")
    suspend fun delete(id: String)

    /** Deletes these flights (at most [FlightRepository.ID_CHUNK]), with their payments. */
    @Query("DELETE FROM flights WHERE id IN (:ids)")
    suspend fun deleteIds(ids: List<String>)

    @Query("DELETE FROM flights")
    suspend fun clear()

    @Query("SELECT COUNT(*) FROM flights")
    fun count(): Flow<Int>

    @Query("DELETE FROM prices WHERE flightId = :flightId")
    suspend fun deletePrices(flightId: String)

    @Insert
    suspend fun insertPrices(rows: List<PriceRow>)

    @Query("SELECT id FROM payment_methods")
    suspend fun methodIds(): List<Long>

    @Query("SELECT id FROM payees")
    suspend fun payeeIds(): List<Long>

    @Query("SELECT id FROM aircraft WHERE registration = :registration ORDER BY id LIMIT 1")
    suspend fun aircraftWith(registration: String): Long?

    @Insert
    suspend fun insertAircraft(aircraft: Aircraft): Long

    /** Aircraft no flight links to and with nothing but their registration (no seat map either). */
    @Query(
        "DELETE FROM aircraft WHERE id NOT IN (SELECT aircraftId FROM flights WHERE aircraftId IS NOT NULL) AND " +
            "model = '' AND typeCode = '' AND serialNumber = '' AND built = '' AND modeS = '' AND airline = '' AND " +
            "airlineCode = '' AND operator = '' AND operatorCode = '' AND country = '' AND photo = '' AND photoCredit = '' AND " +
            "seats = '' AND seatMapId IS NULL"
    )
    suspend fun deleteBareUnusedAircraft()

    /**
     * Saves flights with their payments, each linked to the aircraft of its registration (made if new). With [insert]
     * they are added or replace the flight with their id; otherwise only flights still there are updated. Payment ids
     * of methods or payees that no longer exist are dropped (an old step of the edit history, say). Aircraft left with
     * nothing go, unless [keepBare] (their photos still to come).
     */
    @Transaction
    suspend fun save(flights: List<Flight>, insert: Boolean, keepBare: Boolean = false) {
        val methods = methodIds().toHashSet()
        val payees = payeeIds().toHashSet()
        // Each registration's aircraft looked up (or made) once per save: nothing else changes aircraft meanwhile.
        val aircraft = HashMap<String, Long>()
        for (f in flights) {
            val key = Aircraft.key(f.registration)
            val aircraftId = if (key.isEmpty()) null else aircraft.getOrPut(key) { aircraftWith(key) ?: insertAircraft(Aircraft(registration = key)) }
            val row = f.copy(aircraftId = aircraftId)
            if (insert) upsert(row) else if (update(row) == 0) continue
            deletePrices(f.id)
            if (f.payments.isNotEmpty()) {
                insertPrices(f.payments.mapIndexed { i, p ->
                    PriceRow.of(f.id, i + 1, p.copy(method = p.method?.takeIf { it in methods }, payee = p.payee?.takeIf { it in payees }))
                })
            }
        }
        if (!keepBare) deleteBareUnusedAircraft()
    }

    @Transaction
    suspend fun replaceAll(flights: List<Flight>) {
        clear()
        save(flights, insert = true)
    }

    @Transaction
    suspend fun deleteFlight(id: String) {
        delete(id)
        deleteBareUnusedAircraft()
    }

    @Transaction
    suspend fun clearAll() {
        clear()
        deleteBareUnusedAircraft()
    }
}
