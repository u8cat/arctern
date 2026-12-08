package pl.u8cat.arctern.util

import pl.u8cat.arctern.data.Flight

/**
 * The flights that need the user's attention, for the "Needs attention" view of My Flights: those with a problem
 * marker (an error, or a warning the user hasn't confirmed; see [Connections.marker]) and those missing a detail the
 * logbook relies on: a scheduled time or an airport it recognises. A cancelled flight needs no details.
 */
object Attention {

    enum class Missing(val text: String) {
        DEPARTURE_TIME("No departure time"),
        ARRIVAL_TIME("No arrival time"),
        AIRPORT("Airport not recognised"),
    }

    /** The details [f] lacks, in the order the user would fill them in. */
    fun missing(f: Flight): List<Missing> {
        if (f.cancelled) return emptyList()
        return buildList {
            if (f.depUtc == null && f.depHour < 0) add(Missing.DEPARTURE_TIME)
            if (f.arrUtc == null && f.arrHour < 0) add(Missing.ARRIVAL_TIME)
            if (f.departureName.isBlank() || f.arrivalName.isBlank()) add(Missing.AIRPORT)
        }
    }

    /** The problems shown by [f]'s marker: every error, and the warnings unless the user confirmed the flight. */
    fun problems(f: Flight, issues: List<Connections.Issue>?): List<Connections.Issue> =
        if (Connections.marker(f, issues) == null) emptyList()
        else issues.orEmpty().filter { it.level == Connections.Level.ERROR || !f.confirmed }

    fun needed(f: Flight, issues: List<Connections.Issue>?): Boolean =
        Connections.marker(f, issues) != null || missing(f).isNotEmpty()
}
