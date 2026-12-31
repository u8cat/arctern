package pl.u8cat.arctern

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.TaxiTimes
import pl.u8cat.arctern.ui.screens.passportYears
import pl.u8cat.arctern.util.Passport
import pl.u8cat.arctern.util.PassportDesigns
import pl.u8cat.arctern.util.PassportDesigns.placed
import pl.u8cat.arctern.util.PassportDesigns.turned

/** 0.1.7: a passport for each year, and the passport designs kept as files. */
class PassportYearsTest {
    private fun day(text: String) = LocalDate.parse(text).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    private fun flight(id: String, date: String, from: String, to: String, airline: String) =
        Flight(id = id, flightDate = day(date), airlineName = airline, departureCountry = from, arrivalCountry = to, distance = 1000.0)

    private val flights = listOf(
        flight("a", "2023-03-01", "Poland", "Germany", "LOT"),
        flight("b", "2023-09-01", "Germany", "Poland", "LOT"),
        flight("c", "2024-02-10", "Poland", "Japan", "LOT"),
        flight("d", "2024-05-20", "Japan", "Poland", "ANA"),
        flight("e", "2024-12-31", "Poland", "Germany", "Lufthansa"),
        flight("f", "2025-01-01", "Germany", "Poland", "Lufthansa"),
    )

    private fun book(year: Int?) = Passport.Book.of(flights, emptyList(), null, TaxiTimes(), year)

    @Test
    fun aYearsBook_holdsThatYearsFlights_numberedAmongAll() {
        val y = book(2024)
        assertEquals(listOf("c", "d", "e"), y.flights.map { it.id })
        assertEquals(5, y.number) // its last is the 5th flight
        assertEquals(6, book(null).number)
        assertEquals(day("2023-03-01"), y.since) // flying since: the first flight of all
        assertEquals(listOf(2025 to 1, 2024 to 3, 2023 to 2), passportYears(flights))
    }

    @Test
    fun whatCameFirst_isJudgedByAllEarlierFlights() {
        val y = book(2024)
        assertEquals(listOf("Japan"), y.newCountries.map { it.name }) // Poland and Germany were reached in 2023
        assertTrue(book(null).newCountries.isEmpty())
        val lot = y.airlines.first { it.name == "LOT" }
        assertEquals(2023, lot.firstYear) // flown with since 2023
        assertEquals(2024, lot.lastYear)
        assertEquals("Lufthansa", y.airlines.maxByOrNull { it.firstDate }?.name) // the newest
        // The year's milestones only, counted over all flights: Japan first reached in 2024.
        assertTrue(y.milestones.all { Passport.year(it.flight.flightDate) == 2024 })
        assertTrue(y.milestones.any { it.text == "First time in Japan" })
        assertTrue(book(2023).milestones.none { it.text == "First time in Japan" })
    }

    @Test
    fun aYearsBook_countsByMonth() {
        val y = book(2024)
        assertEquals((1..12).toList(), y.flightsOverTime.map { it.first })
        assertEquals(listOf(0, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0, 1), y.flightsOverTime.map { it.second })
        assertEquals(12, y.emissionsOverTime.size)
        assertEquals(listOf(2023, 2024, 2025), book(null).flightsOverTime.map { it.first }) // all time: by year
    }

    private val assets = File("src/main/assets/${PassportDesigns.DIR}")

    @Test
    fun everyDesignNamed_isAFileOfTheFormat() {
        val choice = PassportDesigns.choice(File(assets, PassportDesigns.CHOICE).readText())
        for (id in choice.ids) {
            val design = PassportDesigns.parse(File(assets, "$id.json").readText())
            assertEquals(id, design.id)
            for (look in listOf(design.light, design.dark)) {
                assertEquals(PassportDesigns.TOKENS.toSet(), look.colors.keys)
                assertTrue("$id has a cover", look.cover.isNotEmpty() || look.coverTexts.isNotEmpty())
            }
        }
    }

    @Test
    fun aYearWithoutADesign_takesTheGenericOne_madeThatYears() {
        val generic = PassportDesigns.Generic("gen", 2024, 8, 3, 4)
        val choice = PassportDesigns.Choice("all", mapOf(2025 to "y25"), generic)
        assertEquals("all" to null, choice.of(null))
        assertEquals("y25" to null, choice.of(2025))
        assertEquals("gen" to 2019, choice.of(2019))
        assertEquals(0.0, generic.hueTurn(2024), 0.0)
        assertEquals(135.0, generic.hueTurn(2025), 0.0) // neighbors three hues apart
        assertEquals(225.0, generic.hueTurn(2023), 0.0)
        assertEquals(4, generic.layout(2025, 15))
        assertEquals(11, generic.layout(2023, 15))
        assertEquals(120, generic.cycle(15))
    }

    @Test
    fun theGenericDesign_neverLooksTheSame_fromTheFirstAirlineOn() {
        val choice = PassportDesigns.choice(File(assets, PassportDesigns.CHOICE).readText())
        val g = choice.generic
        val layouts = PassportDesigns.parse(File(assets, "${g.design}.json").readText()).terrain?.layouts ?: 1
        // 1914: the first scheduled airline. Every year from then to the first with a design of its own has its own
        // color and layout (later years each get a design).
        val first = choice.years.keys.min()
        val looks = (1914 until first).map { g.hueTurn(it) to g.layout(it, layouts) }
        assertEquals(looks.size, looks.toSet().size)
    }

    @Test
    fun terrain_goesToTheYearsSpot_turnedByItsAngle() {
        val json = File(assets, "pole-to-pole.json").readText()
            .replaceFirst("\"format\"", "\"terrain\": {\"spots\": 2, \"turns\": 3}, \"format\"")
        val o = org.json.JSONObject(json)
        for (mode in listOf("light", "dark")) {
            val cover = o.getJSONObject(mode).getJSONObject("cover")
            cover.put("terrain", org.json.JSONObject("{\"at\": [100, 100], \"spots\": [[100, 100], [50, 150]]}"))
            cover.getJSONArray("shapes").put(org.json.JSONObject("{\"path\": \"M0 0 L10 10\", \"stroke\": \"#000000\", \"terrain\": true}"))
        }
        val design = PassportDesigns.parse(o.toString())
        assertEquals(6, design.terrain?.layouts)
        fun move(layout: Int) = design.placed(layout).light.cover.filterIsInstance<PassportDesigns.PathShape>().single { it.terrain }.move
        assertEquals(PassportDesigns.Move(100f, 100f, 100f, 100f, 0f), move(0))
        assertEquals(PassportDesigns.Move(100f, 100f, 50f, 150f, 0f), move(1))
        assertEquals(PassportDesigns.Move(100f, 100f, 50f, 150f, 240f), move(5))
    }

    @Test
    fun turningAHue_keepsGreysAlphaAndAFullTurn() {
        assertEquals(0xFF808080L, PassportDesigns.turn(0xFF808080L, 137.5)) // neutral: as it was
        assertEquals(0x14000000L, PassportDesigns.turn(PassportDesigns.color("#0E5E8C14"), 90.0) and 0xFF000000L) // alpha kept
        val navy = PassportDesigns.color("#0B3A5B")
        assertEquals(navy, PassportDesigns.turn(navy, 360.0))
        assertNotEquals(navy, PassportDesigns.turn(navy, 120.0))
        val design = PassportDesigns.parse(File(assets, "pole-to-pole.json").readText())
        assertEquals(design, design.turned(0.0))
        assertNotEquals(design.light.colors["accent"], design.turned(120.0).light.colors["accent"])
    }

    @Test
    fun colors_areCssHex() {
        assertEquals(0xFF0B3A5BL, PassportDesigns.color("#0B3A5B"))
        assertEquals(0x140E5E8CL, PassportDesigns.color("#0E5E8C14"))
    }
}
