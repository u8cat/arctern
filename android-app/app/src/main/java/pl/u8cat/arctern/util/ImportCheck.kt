package pl.u8cat.arctern.util

import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightTimes
import pl.u8cat.arctern.data.Incoming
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
        /** A backup's seat maps restored ("Replace all") or added. */
        val seatMaps: Int = 0,
        /** A backup's seat maps not added, as the user had them already ("Add"). */
        val seatMapsHad: Int = 0,
        /** What adding a seat map package did. */
        val seatMapPack: SeatMapPack? = null,
        /** Imported flights already in the logbook with nothing to add to them ([merged] counts those filled in). */
        val unchanged: Int = 0,
        /** A backup's land travels restored ("Replace all") or added, those already here left out ("Add"). */
        val landTravels: Int = 0,
        /** A backup's land travels not added, as the user had them already ("Add"). */
        val landTravelsHad: Int = 0,
        /** The file's flights left out: airports the app doesn't know ([Incoming]); not counted in [imported]. */
        val skipped: Incoming.Skipped = Incoming.Skipped(),
    ) {
        val added: Int get() = imported - merged - conflicts - unchanged
    }

    /**
     * A seat map package added: its maps [added] as new ones, the user's [replaced] with the package's, the user's the
     * same already ([same]) or kept though the package's differs ([kept]), and the package's that couldn't be used
     * ([skipped]: damaged files, maps without a seat, a second map of a name).
     */
    data class SeatMapPack(val added: Int, val replaced: Int, val same: Int, val kept: Int, val skipped: Int)

    /**
     * What a backup holds, for the question how to restore it: "71 flights, 3 tracks, 794 seat maps and settings". What
     * it has none of is left out; "no flights" when that is everything.
     */
    fun contents(flights: Int, tracks: Int, seatMaps: Int, settings: Boolean, iconAirlines: Int, landTravels: Int = 0): String =
        inWords(
            listOfNotNull(
                count(flights, "flight").takeIf { flights > 0 },
                count(tracks, "track").takeIf { tracks > 0 },
                count(landTravels, "land travel").takeIf { landTravels > 0 },
                count(seatMaps, "seat map").takeIf { seatMaps > 0 },
                "settings".takeIf { settings },
                (if (iconAirlines == 1) "an icon for 1 airline" else "icons for ${count(iconAirlines, "airline")}").takeIf { iconAirlines > 0 },
            ),
        ).ifEmpty { "no flights" }

    /**
     * The message once the flights of a CSV file or a [backup] are in: how many, and with [replace] ("Replace all") that
     * they and the backup's seat maps took the logbook's place, else how they went in; then the tracks attached, the
     * land travels restored or added and those the user had already, the seat maps likewise, the airlines given an icon,
     * the [settings] restored, the flights marked, and the flights left out with the airports the app doesn't know ("2
     * flights skipped: airports not recognized: ZZZ, QQQ."). What there is none of is left out.
     */
    fun summary(report: Report, replace: Boolean, backup: Boolean, settings: Boolean = false): String = buildString {
        val flights = count(report.imported, "flight")
        val maps = count(report.seatMaps, "seat map")
        when {
            report.imported == 0 && backup && replace && report.seatMaps > 0 -> append("Restored $maps; the backup has no flights")
            report.imported == 0 && backup -> append(if (replace) "Restored the backup, which has no flights" else "The backup has no flights to add")
            report.imported == 0 -> append(if (replace) "Replaced logbook with no flights" else "No flights were imported")
            replace && backup -> append("Restored $flights" + if (report.seatMaps > 0) " and $maps" else "")
            replace -> append("Replaced logbook with $flights")
            report.unchanged == report.imported -> append(if (report.imported == 1) "The flight was already here" else "All $flights were already here")
            else -> {
                append("Imported $flights: ")
                append(
                    listOfNotNull(
                        "${report.added} new".takeIf { report.added > 0 },
                        "${report.merged} merged with existing entries".takeIf { report.merged > 0 },
                        "${report.unchanged} already here".takeIf { report.unchanged > 0 },
                        "${report.conflicts} to decide".takeIf { report.conflicts > 0 },
                    ).joinToString(", "),
                )
            }
        }
        append(if (report.tracks > 0) "; ${count(report.tracks, "track")} attached." else ".")
        if (replace) {
            if (report.landTravels > 0) append(" Restored " + count(report.landTravels, "land travel") + ".")
        } else {
            added(count(report.landTravels, "land travel"), report.landTravels, report.landTravelsHad, "land travels")
            added(maps, report.seatMaps, report.seatMapsHad, "seat maps")
        }
        if (report.icons > 0) append(if (report.icons == 1) " An icon for 1 airline." else " Icons for ${count(report.icons, "airline")}.")
        if (settings) append(" Settings restored.")
        if (report.marked > 0) append(" ${count(report.marked, "flight")} ${if (report.marked == 1) "is" else "are"} marked as possibly wrong in My Flights.")
        skippedText(report.skipped)?.let { append(" ").append(it) }
    }

    /**
     * "2 flights skipped: airports not recognized: ZZZ, QQQ.", for flights left out as they came in ([Incoming]): up to
     * [MAX_CODES] codes, then "and 3 more"; "no airport given" for one without a code. Null when none were.
     */
    fun skippedText(skipped: Incoming.Skipped): String? {
        if (skipped.flights == 0) return null
        val codes = skipped.codes.map { it.ifEmpty { "no airport given" } }.distinct()
        val shown = codes.take(MAX_CODES).joinToString(", ") + if (codes.size > MAX_CODES) " and ${codes.size - MAX_CODES} more" else ""
        val head = "${count(skipped.flights, "flight")} skipped"
        return if (codes.isEmpty()) "$head: times that couldn't be read." else "$head: airports not recognized: $shown."
    }

    /** How many airport codes [skippedText] names. */
    private const val MAX_CODES = 8

    /**
     * What Add did with a backup's [things]: "Added 2 land travels; 1 was already here.", "Added 2 seat maps.", "No seat
     * maps were added; 794 were already here.", with [counted] ([added] of them) as said; nothing when there were none.
     */
    private fun StringBuilder.added(counted: String, added: Int, had: Int, things: String) {
        val already = "$had ${if (had == 1) "was" else "were"} already here"
        when {
            added > 0 && had > 0 -> append(" Added $counted; $already.")
            added > 0 -> append(" Added $counted.")
            had > 0 -> append(" No $things were added; $already.")
        }
    }

    /** "1 flight", "3 flights". */
    private fun count(n: Int, what: String) = "$n $what${if (n == 1) "" else "s"}"

    /** Items as words: "a", "a and b", "a, b and c". */
    private fun inWords(items: List<String>): String =
        if (items.size < 2) items.joinToString() else items.dropLast(1).joinToString(", ") + " and " + items.last()

    /** Flights whose file duration differs by more than a minute from their departure-to-arrival time. */
    fun durationMismatches(parsed: List<Flight>, enriched: List<Flight>): List<DurationMismatch> =
        parsed.zip(enriched).mapNotNull { (file, flight) ->
            val times = FlightTimes.minutesBetween(flight) ?: return@mapNotNull null
            val given = file.durationMinutes
            if (given > 0 && abs(given - times) > 1) DurationMismatch(flight, given, times) else null
        }
}
