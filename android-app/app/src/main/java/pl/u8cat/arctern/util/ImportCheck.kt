package pl.u8cat.arctern.util

import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightTimes
import kotlin.math.abs

/** What an import did, and entries worth a second look. Connection problems show as markers in My Flights. */
object ImportCheck {

    /** The file's duration and the one the UTC times give, in minutes. */
    data class DurationMismatch(val flight: Flight, val fileMinutes: Int, val timesMinutes: Int)

    data class Report(
        val imported: Int,
        val merged: Int,
        val conflicts: Int,
        val durationMismatches: List<DurationMismatch>,
        /** Imported flights now marked with an error or ⚠️ in My Flights. */
        val marked: Int,
        /** Tracks restored from a backup. */
        val tracks: Int = 0,
        /** Airlines given an icon from a backup or an icon pack. */
        val icons: Int = 0,
        /** What adding a seat map package did. */
        val seatMapPack: SeatMapPack? = null,
    ) {
        val added: Int get() = imported - merged - conflicts
    }

    /**
     * A seat map package added: its maps [added] as new ones, the user's [replaced] with the package's, the user's the
     * same already ([same]) or kept though the package's differs ([kept]), and the package's that couldn't be used
     * ([skipped]: damaged files, maps without a seat, a second map of a name).
     */
    data class SeatMapPack(val added: Int, val replaced: Int, val same: Int, val kept: Int, val skipped: Int)

    /** Flights whose file duration differs by more than a minute from their departure-to-arrival time. */
    fun durationMismatches(parsed: List<Flight>, enriched: List<Flight>): List<DurationMismatch> =
        parsed.zip(enriched).mapNotNull { (file, flight) ->
            val times = FlightTimes.minutesBetween(flight) ?: return@mapNotNull null
            val given = file.durationMinutes
            if (given > 0 && abs(given - times) > 1) DurationMismatch(flight, given, times) else null
        }
}
