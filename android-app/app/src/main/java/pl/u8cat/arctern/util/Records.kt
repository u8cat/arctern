package pl.u8cat.arctern.util

import pl.u8cat.arctern.data.TaxiTimes
import pl.u8cat.arctern.data.Airport
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightTimes
import pl.u8cat.arctern.data.ReferenceData
import kotlin.math.abs

/**
 * Personal records. No easternmost or westernmost airport: on a sphere east and west have no end, so they would
 * only say where the date line was put.
 */
object Records {
    /** A flight's record value: km, minutes, km/h or hours of time difference. */
    data class FlightRecord(val flight: Flight, val value: Double, val estimated: Boolean = false)

    /** An airport record, with the first flight that used it. */
    data class AirportRecord(val airport: Airport, val flight: Flight)

    data class All(
        val longestDistance: FlightRecord?,
        val shortestDistance: FlightRecord?,
        val longestTime: FlightRecord?,
        val shortestTime: FlightRecord?,
        val fastest: FlightRecord?,
        val slowest: FlightRecord?,
        val northernmost: AirportRecord?,
        val southernmost: AirportRecord?,
        val mostTimeZones: FlightRecord?,
    )

    /**
     * Time difference crossed, in hours: the change in UTC offset from departure to arrival, the short way round
     * (a flight from UTC+10 to UTC−10 crosses 4 hours, not 20).
     */
    fun timeZonesCrossed(f: Flight): Double? {
        val a = f.depUtcOffset ?: return null
        val b = f.arrUtcOffset ?: return null
        var d = abs(b - a) % 1440
        if (d > 720) d = 1440 - d
        return d / 60.0
    }

    fun of(flights: List<Flight>, ref: ReferenceData?): All {
        val withDistance = flights.filter { it.distance > 0 }
        // Average speed in the air: over the time from takeoff to landing, else estimated from the actual or (unless they
        // are only estimates) planned times, as on each flight's details. Along a track, the distance flown; without
        // one, the displacement with DESNZ's 8% for the longer route, as for CO₂ — an estimate either way.
        val taxi = ref?.taxiTimes ?: TaxiTimes()
        val speeds = flights.mapNotNull { f ->
            val tracked = f.trackDistance != null
            val km = if (tracked) f.distance else f.distance * Emissions.UPLIFT
            // Not one the data checks call impossible (faster than Concorde): a typo's speed is no record.
            TimeStats.speed(f, taxi, km)?.takeIf { it.kmh < Connections.FLIGHT_ERROR_KMH }?.let { FlightRecord(f, it.kmh, it.estimated || !tracked) }
        }
        val zones = flights.mapNotNull { f -> timeZonesCrossed(f)?.takeIf { it > 0 }?.let { FlightRecord(f, it) } }
        var north: AirportRecord? = null
        var south: AirportRecord? = null
        if (ref != null) for (f in flights.sortedBy { FlightTimes.departureOrDate(it) }) {
            for ((iata, icao) in listOf(f.departureIata to f.departureIcao, f.arrivalIata to f.arrivalIcao)) {
                val code = iata.ifEmpty { icao }
                if (code.isEmpty()) continue
                val a = ref.airportOn(code, f.flightDate) ?: ref.airport(code) ?: continue
                if (a.lat == 0.0 && a.lon == 0.0) continue
                if (north == null || a.lat > north.airport.lat) north = AirportRecord(a, f)
                if (south == null || a.lat < south.airport.lat) south = AirportRecord(a, f)
            }
        }
        val distances = withDistance.map { FlightRecord(it, it.distance) }
        // Measured, else a file's, else estimated from the distance ("~"), as each flight shows it.
        val times = flights.mapNotNull { f -> FlightTimes.duration(f, taxi)?.takeIf { it.minutes > 0 }?.let { FlightRecord(f, it.minutes.toDouble(), it.estimated) } }
        return All(
            longestDistance = distances.top(most = true),
            shortestDistance = distances.top(most = false),
            longestTime = times.top(most = true),
            shortestTime = times.top(most = false),
            fastest = speeds.top(most = true),
            slowest = speeds.top(most = false),
            northernmost = north,
            southernmost = south,
            mostTimeZones = zones.top(most = true),
        )
    }

    /**
     * The highest ([most]) or lowest record; of equal ones, the flight of the latest date (then the latest departure),
     * whatever the order the flights come in (the passport's oldest first, the statistics' newest first).
     */
    private fun List<FlightRecord>.top(most: Boolean): FlightRecord? = maxWithOrNull { a, b ->
        (if (most) a.value.compareTo(b.value) else b.value.compareTo(a.value)).takeIf { it != 0 }
            ?: compareValuesBy(a, b, { it.flight.flightDate }, { FlightTimes.departureOrDate(it.flight) }, { it.flight.id })
    }
}
