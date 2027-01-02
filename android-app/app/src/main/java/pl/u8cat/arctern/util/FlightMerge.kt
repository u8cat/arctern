package pl.u8cat.arctern.util

import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightTimes
import pl.u8cat.arctern.data.ReferenceData
import kotlin.math.abs

/**
 * Matches imported flights to entries already in the logbook (for "Add"). A match is the same flight in all
 * likelihood: same departure and arrival airport, same date, overlapping times. Matches that only add missing values
 * are merged silently; matches whose values disagree are conflicts for the user to decide.
 */
object FlightMerge {

    data class Conflict(val existing: Flight, val imported: Flight) {
        val fields: List<FlightFields.Field> get() = FlightFields.conflicting(existing, imported)
    }

    /** [merged]: existing entries updated with values only the import had; [added]: imported flights with no match. */
    /** [matched]: each imported flight that met an existing entry (merged or in conflict), by id, to that entry's id. */
    /** [unchanged] ([planAdd] only): existing entries the import had nothing to add to, as they are. */
    data class Plan(
        val merged: List<Flight>,
        val conflicts: List<Conflict>,
        val added: List<Flight>,
        val matched: Map<String, String> = emptyMap(),
        val unchanged: List<Flight> = emptyList(),
    )

    enum class Choice { KEEP_EXISTING, OVERRIDE, KEEP_BOTH }

    fun matches(a: Flight, b: Flight): Boolean = sameRoute(a, b) && a.flightDate == b.flightDate && timesOverlap(a, b)

    /**
     * Each existing entry takes at most one imported flight, the one departing closest to it. An imported flight that
     * names the entry's airline by another of its names ([FlightFields.sameAirline], by [ref]) takes the entry's name
     * first, so the stored name stays and is no conflict.
     */
    fun plan(existing: List<Flight>, imported: List<Flight>, ref: ReferenceData? = ReferenceData.loaded()): Plan {
        val taken = mutableSetOf<String>()
        val merged = mutableListOf<Flight>()
        val conflicts = mutableListOf<Conflict>()
        val added = mutableListOf<Flight>()
        val matched = mutableMapOf<String, String>()
        // A match has the flight's date ([matches]): only the entries of that date are looked at, in their order, so the
        // first of equally close ones is still taken.
        val byDate = existing.groupBy { it.flightDate }
        for (given in imported) {
            val old = byDate[given.flightDate].orEmpty().filter { it.id !in taken && matches(it, given) }
                .minByOrNull { abs((it.depUtc ?: 0L) - (given.depUtc ?: 0L)) }
            val new = if (old != null && ref != null && FlightFields.sameAirline(old, given, ref)) given.copy(airlineName = old.airlineName) else given
            when {
                old == null -> added += new
                FlightFields.conflicting(old, new).isEmpty() -> merged += keepExisting(old, new).also { taken += old.id }
                else -> conflicts += Conflict(old, new).also { taken += old.id }
            }
            if (old != null) matched[new.id] = old.id
        }
        return Plan(merged, conflicts, added, matched)
    }

    /**
     * [plan] for adding [imported] (each already [prepare]d as it goes in) to the logbook: an entry a merge fills in is
     * prepared again ([Plan.merged]: the values added change what follows from them, a duration say); one it leaves
     * exactly as it was is [Plan.unchanged], already there, with nothing to save, so that importing a logbook's own
     * flights changes and counts nothing. Airline names are judged by the reference data once read ([plan]).
     */
    fun planAdd(existing: List<Flight>, imported: List<Flight>, prepare: (Flight) -> Flight): Plan =
        planAdd(existing, imported, ReferenceData.loaded(), prepare)

    /** [planAdd] with airline names judged by [ref] ([plan]). */
    fun planAdd(existing: List<Flight>, imported: List<Flight>, ref: ReferenceData?, prepare: (Flight) -> Flight): Plan {
        val p = plan(existing, imported, ref)
        val before = existing.associateBy { it.id }
        val (filled, same) = p.merged.partition { it != before[it.id] }
        return p.copy(merged = filled.map(prepare), unchanged = same)
    }

    /** The existing values win; values only the import has are added. */
    fun keepExisting(old: Flight, new: Flight): Flight = FlightFields.fillGaps(old, new)

    /** The imported values win; values only the existing entry has are kept, and the trip it is in. */
    fun override(old: Flight, new: Flight): Flight =
        FlightFields.fillGaps(new.copy(id = old.id, confirmed = old.confirmed, trackDistance = old.trackDistance, grouped = old.grouped), old)

    /** The existing entry with the fields in [fromImported] taken from the import (the user's per-field choice). */
    fun choose(old: Flight, new: Flight, fromImported: Set<FlightFields.Key>): Flight =
        FlightFields.all.fold(old) { acc, field -> if (field.key in fromImported) FlightFields.take(acc, new, field) else acc }

    /** Gate to gate (actual when known). Without both flights' times an overlap can't be ruled out. */
    private fun timesOverlap(a: Flight, b: Flight): Boolean {
        val ad = FlightTimes.effectiveDeparture(a)
        val aa = FlightTimes.effectiveArrival(a)
        val bd = FlightTimes.effectiveDeparture(b)
        val ba = FlightTimes.effectiveArrival(b)
        return if (ad != null && aa != null && bd != null && ba != null) ad < ba && bd < aa else true
    }

    private fun sameRoute(a: Flight, b: Flight) =
        sameAirport(a.departureIata, a.departureIcao, b.departureIata, b.departureIcao) &&
            sameAirport(a.arrivalIata, a.arrivalIcao, b.arrivalIata, b.arrivalIcao)

    internal fun sameAirport(aIata: String, aIcao: String, bIata: String, bIcao: String) =
        (aIata.isNotEmpty() && aIata.equals(bIata, ignoreCase = true)) ||
            (aIcao.isNotEmpty() && aIcao.equals(bIcao, ignoreCase = true))
}
