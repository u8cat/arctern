package pl.u8cat.arctern

import pl.u8cat.arctern.data.Airport
import pl.u8cat.arctern.data.Enricher
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.util.Format
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.ZoneId

/** Checks the bundled reference data (assets), not a hand-made fixture. */
class ReferenceDataTest {

    private fun asset(name: String) =
        listOf("src/main/assets/$name", "app/src/main/assets/$name").map(::File).first { it.exists() }.readText()

    private val ref by lazy {
        val (airports, airportHistory) = ReferenceData.parseAirportsWithHistory(asset("airports.json"))
        val (airlines, airlineHistory) = ReferenceData.parseAirlines(asset("airlines.json"))
        ReferenceData(airports, airlines, ReferenceData.parsePlanes(asset("planes.json")), airportHistory, airlineHistory)
    }

    private fun day(iso: String) = Format.parseIso(iso)!!

    @Test
    fun recentlyOpenedAirportsResolve() {
        val nlu = ref.airport("NLU")!!
        assertEquals("MMSM", nlu.icao)
        assertEquals("Mexico", nlu.country)
        assertEquals("America/Mexico_City", nlu.tz)
        assertEquals("NLU", ref.airport("MMSM")!!.iata)
        assertNotNull(ref.airport("BER"))
        assertNotNull(ref.airport("GOX"))
    }

    @Test
    fun airportCodesResolveByFlightDate() {
        assertEquals("Kai Tak Airport", ref.airportOn("HKG", day("1995-06-01"))!!.name)
        assertEquals("Hong Kong International Airport", ref.airportOn("HKG", day("2000-06-01"))!!.name)
        assertEquals("Atatürk Airport", ref.airportOn("IST", day("2015-06-01"))!!.name)
        assertEquals("Istanbul Airport", ref.airportOn("IST", day("2020-06-01"))!!.name)
        assertEquals("Berlin-Schönefeld Airport", ref.airportOn("EDDB", day("2015-06-01"))!!.name)
        assertEquals("BER", ref.airportOn("EDDB", day("2021-06-01"))!!.iata)
        assertEquals("Qingdao Jiaodong International Airport", ref.airportOn("TAO", day("2022-06-01"))!!.name)
        assertEquals("Berlin-Tegel Airport", ref.airport("TXL")!!.name) // closed airports stay for old flights
        // Renamed at the same site: the old name and city until the rename (1995-10-31).
        assertEquals("Dayong Zhangjiajie Airport", ref.airportOn("DYG", day("1995-06-01"))!!.name)
        assertEquals("Zhangjiajie Hehua International Airport", ref.airportOn("ZGDY", day("1995-10-31"))!!.name)
        assertEquals("Zhangjiajie", ref.airport("DYG")!!.city)
    }

    @Test
    fun airportsShowTheCityTheyAreSoldUnder() {
        // A city with several airports (IATA city code): every airport shows that city.
        assertEquals("New York", ref.airport("EWR")!!.city)             // NYC: JFK, LGA, EWR
        assertEquals("New York", ref.airport("JFK")!!.city)
        assertEquals("Reykjavik", ref.airport("KEF")!!.city)            // REK: KEF, RKV
        assertEquals("Reykjavik", ref.airport("RKV")!!.city)
        assertEquals("Paris", ref.airport("BVA")!!.city)
        assertEquals("Newark Liberty International Airport", ref.airport("EWR")!!.name) // names stay
        // Left alone: an airport with its own city code that is also listed under another city.
        assertEquals("Fort Lauderdale", ref.airport("FLL")!!.city)      // FLL and MIA
        assertEquals("Ontario", ref.airport("ONT")!!.city)              // ONT and LAX
        assertEquals("Baltimore", ref.airport("BWI")!!.city)            // a big city's own airport, also under WAS
    }

    @Test
    fun airportsAreListedWhereTheyAre() {
        // These carried another place's city and country with their own name and position.
        listOf(
            Triple("BPE", "Qinhuangdao", "China"),          // was Bagan, Burma (Bagan is NYU)
            Triple("EMP", "Emporia", "United States"),
            Triple("LND", "Lander", "United States"),
            Triple("AMN", "Alma", "United States"),
            Triple("HLE", "Jamestown", "Saint Helena"),
            Triple("OEL", "Oryol", "Russia"),
            Triple("OCN", "Oceanside", "United States"),
            Triple("FTX", "Owando", "Congo (Brazzaville)"),
            Triple("OUE", "Ouesso", "Congo (Brazzaville)"),
            Triple("TZR", "Taszár", "Hungary"),
            Triple("MAK", "Malakal", "South Sudan"),
            Triple("NMT", "Namtu", "Burma"),
            Triple("KSLI", "Los Alamitos", "United States"),  // no IATA code: found by ICAO
            Triple("PABV", "Chugiak", "United States"),
            Triple("EGCS", "Gainsborough", "United Kingdom"),
        ).forEach { (code, city, country) ->
            val a = ref.airport(code)!!
            assertEquals(code, city to country, a.city to a.country)
        }
        assertEquals("America/Detroit" to -5.0, ref.airport("AMN")!!.let { it.tz to it.tzOffset })
        assertEquals("VYNU", ref.airport("NMT")!!.icao)
        // These had another airfield's name and position: now the airport their codes belong to.
        assertNear(ref.airport("TDK")!!, 45.12, 78.44)    // Taldykorgan, not an airfield in Kyrgyzstan
        assertNear(ref.airport("LGR")!!, -47.24, -72.59)  // Cochrane, Chile, not a field in Arkansas
        assertNear(ref.airport("IAQ")!!, 29.84, 50.27)    // Bahregan, not Bastak
        assertEquals("Iran", ref.airport("IAQ")!!.country)
    }

    @Test
    fun codesPassedToNewAirportsResolveByFlightDate() {
        // code, a date and country of its old holder, a date and country of its holder since
        listOf(
            listOf("AVR", "2020-06-01", "Portugal", "2025-06-01", "India"),
            listOf("ACF", "2020-06-01", "Australia", "2023-06-01", "China"),
            listOf("HEW", "2010-06-01", "Greece", "2020-06-01", "China"),
            listOf("CGX", "2000-06-01", "United States", "2024-06-01", "Zambia"),
            listOf("KTI", "2020-06-01", "Cambodia", "2025-10-01", "Cambodia"),
            listOf("AAP", "1995-06-01", "United States", "2020-06-01", "Indonesia"),
            listOf("BOR", "2020-06-01", "France", "2024-06-01", "Laos"),
            listOf("BTZ", "2020-06-01", "Turkey", "2023-06-01", "Thailand"),
            listOf("HGI", "2020-06-01", "South Sudan", "2023-06-01", "India"),
            listOf("BKA", "2005-06-01", "Russia", "2024-06-01", "Russia"),
        ).forEach { (code, oldDate, oldCountry, newDate, newCountry) ->
            assertEquals("$code on $oldDate", oldCountry, ref.airportOn(code, day(oldDate))!!.country)
            assertEquals("$code on $newDate", newCountry, ref.airportOn(code, day(newDate))!!.country)
            assertEquals("$code today", newCountry, ref.airport(code)!!.country)
        }
        assertEquals("Kratie Airport", ref.airportOn("KTI", day("2020-06-01"))!!.name)
        assertEquals("Techo International Airport", ref.airport("KTI")!!.name)
        assertEquals("Bykovo Airport", ref.airportOn("BKA", day("2005-06-01"))!!.name)
        assertEquals("Baykit Airport", ref.airport("BKA")!!.name)
        // The old airport keeps its ICAO code.
        assertEquals("Brisbane Archerfield Airport", ref.airportOn("YBAF", day("2024-06-01"))!!.name)
        assertEquals("Brisbane Archerfield Airport", ref.airportOn("ACF", day("2020-06-01"))!!.name)
        // GYO was never Padang's Tabing (WIMG).
        assertEquals("Blangkejeren" to "Indonesia", ref.airport("GYO")!!.let { it.city to it.country })
        assertEquals("Tabing Airport", ref.airport("WIMG")!!.name)
        // Humera's airport moved in July 2009 and kept its code.
        assertNear(ref.airportOn("HUE", day("2005-06-01"))!!, 14.25, 36.58)
        assertNear(ref.airport("HUE")!!, 13.83, 36.88)
    }

    private fun assertNear(a: Airport, lat: Double, lon: Double) =
        assertTrue("${a.name} at ${a.lat}, ${a.lon}", Enricher.haversine(a.lat, a.lon, lat, lon) < 5.0)

    @Test
    fun airlineCodesResolveByFlightDate() {
        assertEquals("Air Berlin", ref.airlineOn("AB", day("2015-06-01"))!!.name)
        assertEquals("Bonza", ref.airlineOn("AB", day("2024-06-01"))!!.name)
        assertEquals("Alitalia", ref.airlineOn("AZ", day("2019-06-01"))!!.name)
        assertEquals("ITA Airways", ref.airlineOn("AZ", day("2023-06-01"))!!.name)
        assertEquals("Czech Airlines", ref.airlineOn("CSA", day("2024-06-01"))!!.name)
        assertEquals("China Southern Airlines", ref.airlineOn("CSN", day("2024-06-01"))!!.name)
    }

    @Test
    fun airlinesHaveTheirOwnCodes_whenTheyFlew() {
        fun codes(code: String, date: String) = ref.airlineOn(code, day(date))!!.let { "${it.name} ${it.iata}/${it.icao}" }
        assertEquals("American Airlines AA/AAL", codes("AAL", "2010-06-01")) // not US Airways
        assertEquals("US Airways US/USA", codes("US", "2005-06-01"))
        assertEquals("US Airways US/AWE", codes("US", "2012-06-01")) // America West's code after the merger
        assertEquals("Qantas QF/QFA", codes("QF", "1995-06-01"))
        assertEquals("Jambojet JM/JMA", codes("JM", "2024-06-01"))
        assertEquals("Kenya Airways KQ/KQA", codes("KQA", "2024-06-01"))
        assertEquals("Tiger Airways TR/TGW", codes("TR", "2015-06-01"))
        assertEquals("Scoot TZ/SCO", codes("TZ", "2015-06-01"))
        assertEquals("Scoot TR/TGW", codes("TGW", "2019-06-01")) // Tigerair's codes since the 2017 merger
    }

    @Test
    fun genericBoeing737() {
        assertEquals("Boeing 737", ref.plane("B73X")!!.name)
    }

    @Test
    fun everyTimeZoneIsValid() {
        ref.allAirports.map { it.tz }.filter { it.isNotEmpty() }.distinct().forEach { ZoneId.of(it) }
    }

    @Test
    fun aTypeCodeSharedByVariants_getsTheFamilyName_notTheLastVariant() {
        assertEquals("Airbus A320", ref.plane("A320")!!.name)        // not "Airbus ACJ320"
        assertEquals("Airbus A321", ref.plane("A321")!!.name)        // not "Airbus ACJ321"
        assertEquals("Boeing 767-300", ref.plane("B763")!!.name)     // not "Boeing 767-300F"
        assertEquals("Boeing 767-300ER", ref.plane("76W")!!.name)    // the IATA code still names the variant
        assertEquals("Airbus A220-300", ref.plane("BCS3")!!.name)    // not "Bombardier CS300"
        assertEquals("Airbus A350-900", ref.plane("A359")!!.name)    // single variant: unchanged
    }

    @Test
    fun importedAircraftNames_areKept_andMissingOnesFilled() {
        val csv = "Date,Flight number,From,To,Aircraft\n" +
            "2025-04-12,XY10,JFK,LHR,Boeing 767-300ER (B763)\n" +
            "2025-05-03,XY20,LIS,EWR,Airbus A321LR (A21N)\n" +
            "2024-02-20,XY30,CDG,NCE,A320\n" +
            "2019-09-14,XY40,HKG,YVR,Airbus A330-300\n"
        val f = pl.u8cat.arctern.util.Csv.parseFlights(csv).map { pl.u8cat.arctern.data.Enricher.enrich(it, ref) }
        assertEquals(listOf("Boeing 767-300ER", "Airbus A321LR", "Airbus A320", "Airbus A330-300"), f.map { it.aircraftName })
        assertEquals(listOf("B763", "A21N", "A320", "A333"), f.map { it.aircraftType })
    }

    @Test
    fun jsonNull_isNoCode() {
        // Android's org.json gives the text "null" for JSON null; it must not become an airport code or name.
        val (airports, _) = ReferenceData.parseAirportsWithHistory(
            """[{"name":"Somewhere Field","city":null,"country":"Nowhere","iata":null,"icao":"ZZZZ","latitude":1.0,"longitude":2.0}]"""
        )
        val a = airports.getValue("ZZZZ")
        assertEquals("" to "", a.iata to a.city)
        assertEquals(setOf("ZZZZ"), airports.keys)
    }

    @Test
    fun registrationsGiveTheirCountry() {
        val marks = ReferenceData(emptyMap(), emptyMap(), emptyMap(),
            registrationPrefixes = ReferenceData.parseRegistrationPrefixes(asset("registration-prefixes.json")))
        // All made up.
        for ((reg, country) in listOf(
            "D-ABCD" to "Germany", "DABCD" to "Germany", "N123AB" to "United States", "JA123X" to "Japan",
            "C-FXYZ" to "Canada", "CC-AXY" to "Chile", "XA-ABC" to "Mexico", "HB-JXY" to "Switzerland", "9VAXY" to "Singapore",
            "B-1234" to "China", "b-99xz" to "China", "B1234" to "China", "B-HXA" to "Hong Kong", "B-12345" to "Taiwan",
            "B12345" to "Taiwan", "VP-BXY" to "Bermuda", "3A-MXY" to "Monaco", "T7-XYZ" to "San Marino",
        )) assertEquals(reg, country, marks.registrationCountry(reg))
        for (reg in listOf("VP-XYZ", "", "N", "QQ-ABC")) assertEquals(reg, null, marks.registrationCountry(reg))
    }

    @Test
    fun registrationCountriesAreOffered() {
        val marks = ReferenceData(emptyMap(), emptyMap(), emptyMap(), continents = mapOf("Germany" to "EU"),
            registrationPrefixes = mapOf("D" to "Germany", "Z6" to "Kosovo", "T7" to "San Marino"))
        assertEquals(listOf("Germany", "Kosovo", "San Marino"), marks.countries)
    }
}
