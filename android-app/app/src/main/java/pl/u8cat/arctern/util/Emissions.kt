package pl.u8cat.arctern.util

import pl.u8cat.arctern.data.Flight
import java.util.Locale

/**
 * Per-passenger greenhouse gas estimates from the UK government's conversion factors for business air travel
 * (Department for Energy Security and Net Zero, "Greenhouse gas reporting: conversion factors 2026", Business
 * travel- air; kg per passenger-km). Contains public sector information licensed under the Open Government Licence
 * v3.0. The factors already include DESNZ's 8% uplift for routes longer than the great circle, so they apply to the
 * airport-to-airport distance. A distance measured along a track (in the air) already is the route flown: for it the
 * uplift comes off ([UPLIFT]).
 *
 * DESNZ sorts flights by country (UK domestic, Europe, rest of the world). Arctern sorts them by distance instead, so
 * the factors work anywhere: under [DOMESTIC_KM] the domestic factor, under [SHORT_HAUL_KM] (DESNZ's earlier
 * short/long-haul limit) the short-haul factors, beyond it the long-haul ones. The cabin class picks the factor when
 * DESNZ has one for it (short-haul: economy, business; long-haul: economy, premium economy, business, first), else the
 * average passenger's.
 *
 * Methane and nitrous oxide are given as CO2 equivalents, as DESNZ gives them. The climate total adds DESNZ's
 * allowance for non-CO2 effects at altitude (contrails, water vapour, NOx): CO2 × 1.7.
 */
object Emissions {
    const val DOMESTIC_KM = 500.0

    /** DESNZ's allowance for routes longer than the great circle, already in its factors. */
    const val UPLIFT = 1.08

    /**
     * The 100-year global warming potentials DESNZ gives methane and N2O as CO2 equivalents with (IPCC AR5; 2026
     * methodology paper, section 1.9). Dividing by them gives the gases' own masses. DESNZ rounds most methane factors
     * to 0.00001 kg CO2e, so methane's own mass is only a rough figure; N2O's is good to about half a percent.
     */
    const val GWP_CH4 = 28.0
    const val GWP_N2O = 265.0
    const val SHORT_HAUL_KM = 3700.0

    /** kg per passenger-km: CO2, CH4 (as CO2e), N2O (as CO2e), and the total with the non-CO2 allowance. */
    data class Factor(val co2: Double, val ch4: Double, val n2o: Double, val withNonCo2: Double)

    private val DOMESTIC = Factor(0.13395, 0.00022, 0.00134, 0.22928)
    private val SHORT_AVERAGE = Factor(0.07466, 0.00001, 0.00092, 0.12786)
    private val SHORT_ECONOMY = Factor(0.07344, 0.00001, 0.00090, 0.12576)
    private val SHORT_BUSINESS = Factor(0.11016, 0.00001, 0.00135, 0.18863)
    private val LONG_AVERAGE = Factor(0.08913, 0.00001, 0.00129, 0.15282)
    private val LONG_ECONOMY = Factor(0.06826, 0.00001, 0.00099, 0.11704)
    private val LONG_PREMIUM = Factor(0.10922, 0.00001, 0.00157, 0.18726)
    private val LONG_BUSINESS = Factor(0.19795, 0.00002, 0.00285, 0.33940)
    private val LONG_FIRST = Factor(0.27304, 0.00003, 0.00394, 0.46814)

    private enum class Cabin { ECONOMY, PREMIUM, BUSINESS, FIRST, UNKNOWN }

    private fun cabin(cabinClass: String): Cabin {
        val c = cabinClass.lowercase(Locale.ROOT)
        return when {
            c.contains("premium") -> Cabin.PREMIUM
            c.contains("econ") || c == "coach" -> Cabin.ECONOMY
            c.contains("business") -> Cabin.BUSINESS
            c.contains("first") -> Cabin.FIRST
            else -> Cabin.UNKNOWN
        }
    }

    fun factor(distanceKm: Double, cabinClass: String): Factor {
        val cabin = cabin(cabinClass)
        return when {
            distanceKm < DOMESTIC_KM -> DOMESTIC
            distanceKm < SHORT_HAUL_KM -> when (cabin) {
                Cabin.ECONOMY, Cabin.PREMIUM -> SHORT_ECONOMY
                Cabin.BUSINESS, Cabin.FIRST -> SHORT_BUSINESS
                Cabin.UNKNOWN -> SHORT_AVERAGE
            }
            else -> when (cabin) {
                Cabin.ECONOMY -> LONG_ECONOMY
                Cabin.PREMIUM -> LONG_PREMIUM
                Cabin.BUSINESS -> LONG_BUSINESS
                Cabin.FIRST -> LONG_FIRST
                Cabin.UNKNOWN -> LONG_AVERAGE
            }
        }
    }

    /** kg; methane and N2O as CO2 equivalents ([ch4Mass] and [n2oMass]: the gases' own masses). */
    data class Amount(val co2: Double, val ch4: Double, val n2o: Double, val withNonCo2: Double, val flights: Int) {
        val direct: Double get() = co2 + ch4 + n2o
        val ch4Mass: Double get() = ch4 / GWP_CH4
        val n2oMass: Double get() = n2o / GWP_N2O
        operator fun plus(o: Amount) = Amount(co2 + o.co2, ch4 + o.ch4, n2o + o.n2o, withNonCo2 + o.withNonCo2, flights + o.flights)
    }

    val NONE = Amount(0.0, 0.0, 0.0, 0.0, 0)

    /** One passenger's share of the flight's emissions; null without a distance. */
    fun of(f: Flight): Amount? {
        if (f.cancelled || f.distance <= 0) return null
        val km = if (f.trackDistance != null) f.distance / UPLIFT else f.distance // a track's distance is the route flown
        val k = factor(km, f.cabinClass) // the band too, by the distance the factors apply to
        return Amount(k.co2 * km, k.ch4 * km, k.n2o * km, k.withNonCo2 * km, 1)
    }

    fun total(flights: List<Flight>): Amount = flights.mapNotNull(::of).fold(NONE, Amount::plus)
}
