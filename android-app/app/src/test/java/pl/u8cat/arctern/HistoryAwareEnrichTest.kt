package pl.u8cat.arctern

import pl.u8cat.arctern.data.Airline
import pl.u8cat.arctern.data.Airport
import pl.u8cat.arctern.data.Enricher
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.Plane
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.util.Csv
import pl.u8cat.arctern.util.Format
import pl.u8cat.arctern.util.Stats
import org.junit.Assert.assertEquals
import org.junit.Test

/** Names come from a record that clearly applied on the flight date; the import file's names are only a fallback. */
class HistoryAwareEnrichTest {

    private fun day(iso: String) = Format.parseIso(iso)!!

    private val nlu = Airport("NLU", "MMSM", "Felipe Ángeles International Airport", "Mexico City", "Mexico", 19.74, -99.02, "America/Mexico_City")
    private val mex = Airport("MEX", "MMMX", "Mexico City International Airport", "Mexico City", "Mexico", 19.44, -99.07, "America/Mexico_City")
    private val hkg = Airport("HKG", "VHHH", "Hong Kong International Airport", "Hong Kong", "Hong Kong", 22.31, 113.91, "Asia/Hong_Kong")
    private val kaiTak = Airport("HKG", "", "Kai Tak Airport", "Hong Kong", "Hong Kong", 22.32, 114.20, "Asia/Hong_Kong", validTo = day("1998-07-06"))
    private val bonza = Airline("AB", "BNZ", "Bonza", validFrom = day("2021-01-01"))
    private val airBerlin = Airline("AB", "BER", "Air Berlin", validTo = day("2017-10-28"))
    private val vivaAerobus = Airline("VB", "VIV", "Viva Aerobus")
    // Renamed at the same site: the old name is a dated copy of today's entry.
    private val zhangjiajie = Airport("DYG", "ZGDY", "Zhangjiajie Hehua International Airport", "Zhangjiajie", "China", 29.10, 110.44, "Asia/Shanghai")
    // It opened in 1994 as Dayong Zhangjiajie Airport, in the city already renamed Zhangjiajie.
    private val dayong = zhangjiajie.copy(name = "Dayong Zhangjiajie Airport", validTo = day("1995-10-31"))

    private fun ref(withAirBerlin: Boolean = false) = ReferenceData(
        airports = listOf(nlu, mex, hkg, zhangjiajie).flatMap { a -> listOf(a.iata to a, a.icao to a) }.toMap(),
        airlines = mapOf("AB" to bonza, "BNZ" to bonza, "VB" to vivaAerobus, "VIV" to vivaAerobus),
        planes = mapOf("B73X" to Plane("737", "B73X", "Boeing 737")),
        airportHistory = mapOf("HKG" to listOf(kaiTak), "DYG" to listOf(dayong), "ZGDY" to listOf(dayong)),
        airlineHistory = if (withAirBerlin) mapOf("AB" to listOf(airBerlin), "BER" to listOf(airBerlin)) else emptyMap(),
    )

    private val header = "Date,Flight number,From,To,Dep time,Arr time,Duration,Airline,Aircraft\n"

    @Test
    fun clearRecordOverridesOutdatedNamesFromTheFile() {
        val csv = header + "2024-05-01,VB1234,Reyes Acozac / Santa Lucia Air Force Base (NLU/MMSM)," +
                "Mexico City / Benito Juarez Intl (MEX/MMMX),10:00:00,11:00:00,01:00:00,Vivaaerobus (VB/VIV),Boeing 737 (B73X)\n"
        val parsed = Csv.parseFlights(csv).single()
        assertEquals("Santa Lucia Air Force Base", parsed.departureName) // kept as a fallback only
        assertEquals("MMSM", parsed.departureIcao)
        assertEquals("VIV", parsed.airlineIcao)
        val f = Enricher.enrich(parsed, ref())
        assertEquals("Felipe Ángeles International Airport", f.departureName)
        assertEquals("Mexico City", f.departureCity)
        assertEquals("Viva Aerobus", f.airlineName)
        assertEquals("Boeing 737", f.aircraftName)
    }

    @Test
    fun withoutAClearRecordTheFileNameIsKept() {
        // AB belongs to Bonza only since 2021, and the database knows nothing about AB in 2015.
        val csv = header + "2015-05-01,AB6200,Mexico City / Benito Juarez Intl (MEX/MMMX)," +
                "Mexico City / Santa Lucia (NLU/MMSM),10:00:00,11:00:00,01:00:00,Air Berlin (AB/BER),Mystery Jet (ZZZZ)\n"
        val f = Enricher.enrich(Csv.parseFlights(csv).single(), ref())
        assertEquals("Air Berlin", f.airlineName)
        assertEquals("AB", f.airlineIata)
        assertEquals("BER", f.airlineIcao)
        assertEquals("Mystery Jet", f.aircraftName)
    }

    @Test
    fun historicalAirlineRecordWinsForOldFlights() {
        val old = Enricher.enrich(Csv.parseFlights(header + "2015-05-01,AB1,MEX,NLU,,,,airberlin (AB/BER),\n").single(), ref(withAirBerlin = true))
        assertEquals("Air Berlin", old.airlineName)
        val recent = Enricher.enrich(Csv.parseFlights(header + "2024-05-01,AB1,MEX,NLU,,,,Bonza (AB/BNZ),\n").single(), ref(withAirBerlin = true))
        assertEquals("Bonza", recent.airlineName)
    }

    @Test
    fun conflictingCodesAreNotAClearRecord() {
        // IATA AB is Bonza (ICAO BNZ) in 2024, but the file says ICAO XYZ: trust neither, keep the file's name.
        val f = Enricher.enrich(Csv.parseFlights(header + "2024-05-01,AB1,MEX,NLU,,,,Some Charter (AB/XYZ),\n").single(), ref())
        assertEquals("Some Charter", f.airlineName)
    }

    @Test
    fun oldFlightsUseTheAirportOfTheirTime() {
        val f = Enricher.enrich(Csv.parseFlights(header + "1995-05-01,CX1,HKG,MEX,,,,,\n").single(), ref())
        assertEquals("Kai Tak Airport", f.departureName)
        val route = Stats.mapRoutes(listOf(f), ref()).single()
        assertEquals(kaiTak.lon, route.depLon, 1e-9)
        val modern = Enricher.enrich(Csv.parseFlights(header + "2005-05-01,CX1,HKG,MEX,,,,,\n").single(), ref())
        assertEquals("Hong Kong International Airport", modern.departureName)
        assertEquals(hkg.lon, Stats.mapRoutes(listOf(modern), ref()).single().depLon, 1e-9)
    }

    @Test
    fun renamedAirportsShowTheNameOfTheirTime() {
        val old = Enricher.enrich(Csv.parseFlights(header + "1995-05-01,CZ1,DYG,HKG,,,,,\n").single(), ref())
        assertEquals("Dayong Zhangjiajie Airport", old.departureName)
        assertEquals("Zhangjiajie", old.departureCity)
        assertEquals("China", old.departureCountry)
        val later = Enricher.enrich(Csv.parseFlights(header + "1995-10-31,CZ1,HKG,ZGDY,,,,,\n").single(), ref())
        assertEquals("Zhangjiajie Hehua International Airport", later.arrivalName)
        assertEquals("Zhangjiajie", later.arrivalCity)
    }

    @Test
    fun refreshTakesStoredNamesFromTheRecordOfTheFlightDate() {
        // Saved before the reference data knew about the rename: both flights carry the name they were enriched with.
        val stale = Flight(id = "1", flightDate = day("2024-05-01"), departureIata = "DYG", arrivalIata = "HKG",
            departureName = "Dayong Airport", departureCity = "Dayong", departureCountry = "",
            arrivalName = "Hong Kong International Airport", arrivalCity = "Hong Kong", arrivalCountry = "Hong Kong")
        val refreshed = Enricher.refreshDerived(stale, ref())
        assertEquals("Zhangjiajie Hehua International Airport", refreshed.departureName)
        assertEquals("Zhangjiajie", refreshed.departureCity)
        assertEquals("China", refreshed.departureCountry)
        assertEquals(stale.arrivalName, refreshed.arrivalName)
        assertEquals(refreshed, Enricher.refreshDerived(refreshed, ref())) // nothing more to do

        val old = stale.copy(id = "2", flightDate = day("1995-05-01"), departureName = zhangjiajie.name, departureCity = zhangjiajie.city)
        assertEquals("Dayong Zhangjiajie Airport", Enricher.refreshDerived(old, ref()).departureName)
        assertEquals("Zhangjiajie", Enricher.refreshDerived(old, ref()).departureCity)
    }

    @Test
    fun refreshKeepsStoredNamesWithoutAClearRecord() {
        // NLU's entry has no end date, so it is a clear record; an unknown code is not.
        val f = Flight(id = "1", flightDate = day("2024-05-01"), departureIata = "ZZZ", arrivalIata = "NLU",
            departureName = "Somewhere Field", departureCity = "Somewhere", departureCountry = "Nowhere",
            arrivalName = "Santa Lucia Air Force Base", arrivalCity = "Mexico City", arrivalCountry = "Mexico")
        val refreshed = Enricher.refreshDerived(f, ref())
        assertEquals("Somewhere Field", refreshed.departureName)
        assertEquals("Somewhere", refreshed.departureCity)
        assertEquals("Nowhere", refreshed.departureCountry)
        assertEquals("Felipe Ángeles International Airport", refreshed.arrivalName)
    }

    @Test
    fun theFlightNumberNamesTheAirline_onTheFlightDate_andFillsItsCodes() {
        assertEquals("UO", Enricher.designator("UO123"))
        assertEquals("3U", Enricher.designator("3U1234"))
        assertEquals("CSN", Enricher.designator("CSN1234"))
        assertEquals(null, Enricher.designator("12345"))
        assertEquals(null, Enricher.designator(""))
        // Saved with only a flight number (and an outdated name): codes and name come from the number.
        val f = Flight(id = "1", flightDate = day("2024-05-01"), flightNumber = "VB1234", airlineName = "Vivaaerobus",
            departureIata = "MEX", arrivalIata = "NLU")
        val enriched = Enricher.enrich(f, ref())
        assertEquals(listOf("VB", "VIV", "Viva Aerobus"), listOf(enriched.airlineIata, enriched.airlineIcao, enriched.airlineName))
        // AB was Air Berlin's until 2017, Bonza's from 2021.
        val old = Flight(id = "2", flightDate = day("2015-05-01"), flightNumber = "AB6200")
        assertEquals("BER", Enricher.enrich(old, ref(withAirBerlin = true)).airlineIcao)
        assertEquals("BNZ", Enricher.enrich(old.copy(flightDate = day("2023-05-01")), ref(withAirBerlin = true)).airlineIcao)
        // The refresh at start-up fills the codes of flights saved without them; the stored name stays.
        val refreshed = Enricher.refreshDerived(f, ref())
        assertEquals(listOf("VB", "VIV", "Vivaaerobus"), listOf(refreshed.airlineIata, refreshed.airlineIcao, refreshed.airlineName))
        // The CSV export keeps the codes, so importing it again finds the airline by code.
        val again = Csv.parseFlights(Csv.serialize(listOf(enriched))).single()
        assertEquals(listOf("VB", "VIV", "Viva Aerobus"), listOf(again.airlineIata, again.airlineIcao, again.airlineName))
    }

    @Test
    fun theRefreshClearsCodesSavedAsTheTextNull() {
        val f = Flight(id = "1", flightDate = day("1995-05-01"), departureIata = "HKG", departureIcao = "null",
            arrivalIata = "MEX", arrivalIcao = "MMMX", airlineIata = "VB", airlineIcao = "NULL")
        val refreshed = Enricher.refreshDerived(f, ref())
        assertEquals("", refreshed.departureIcao) // Kai Tak has no ICAO code in the data
        assertEquals("VIV", refreshed.airlineIcao) // cleared, then filled from the IATA code
        assertEquals("MMMX", refreshed.arrivalIcao)
    }
}
