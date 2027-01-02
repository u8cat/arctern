package pl.u8cat.arctern

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.u8cat.arctern.data.Aircraft
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightTimes
import pl.u8cat.arctern.data.SeatMap
import pl.u8cat.arctern.data.SeatMapCabinRow
import pl.u8cat.arctern.data.SeatMapSummary
import pl.u8cat.arctern.ui.screens.Listed
import pl.u8cat.arctern.ui.screens.listTrips
import pl.u8cat.arctern.ui.screens.listed
import pl.u8cat.arctern.ui.screens.listedMaps
import pl.u8cat.arctern.ui.screens.mapChoiceOrder
import pl.u8cat.arctern.ui.screens.mapChoices
import pl.u8cat.arctern.ui.screens.mapChoicesBy
import pl.u8cat.arctern.ui.screens.matchesQuery
import pl.u8cat.arctern.ui.screens.monthSections
import pl.u8cat.arctern.ui.screens.rankedSuggestions
import pl.u8cat.arctern.ui.screens.searchKey
import pl.u8cat.arctern.ui.screens.tripMinutes
import pl.u8cat.arctern.util.AirlineIcons
import pl.u8cat.arctern.util.Format
import pl.u8cat.arctern.util.SeatMaps
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.max
import kotlin.random.Random

/**
 * The faster screens (release 0.1.8's performance work) give what the code before them gave: each new piece is checked
 * against a copy of the old one, over many made-up inputs.
 */
class PerfScreens018Test {

    // --- Format.year / Format.month: no Calendar per call -------------------------------------------------------------

    /** The old way, as on Android (where a Calendar is always Gregorian): a UTC Calendar per call. */
    private fun oldYear(millis: Long) = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = millis }.get(Calendar.YEAR)
    private fun oldMonth(millis: Long) = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = millis }.get(Calendar.MONTH)

    @Test
    fun yearAndMonth_areTheCalendars_onEveryKindOfDate() {
        val locale = Locale.getDefault()
        Locale.setDefault(Locale.ROOT) // a Gregorian calendar, as Android always gives
        try {
            val day = 86_400_000L
            val cutover = -12_219_292_800_000L // 1582-10-15, the Gregorian calendar's first day
            val samples = ArrayList<Long>()
            // About 4800 BC to AD 4200, every fifth day, at times of day that go round.
            var d = -2_500_000L
            var k = 0
            while (d < 800_000L) {
                samples += d * day + (k++ % 24) * 3_600_000L + k % 61 * 1000L
                d += 5
            }
            for (t in listOf(cutover, cutover - 1, cutover + 1, cutover - day, cutover + day, 0L, -1L, 1L, day - 1, -day, Long.MAX_VALUE, Long.MIN_VALUE, Long.MIN_VALUE + 1, Long.MAX_VALUE - 1)) {
                samples += t
            }
            // Dates around each month's and year's turn, 1900 to 2100.
            for (y in 1900..2100) for (m in 1..12) {
                val first = java.time.LocalDate.of(y, m, 1).toEpochDay() * day
                samples += listOf(first - 1, first, first + 1)
            }
            val random = Random(18)
            repeat(50_000) { samples += random.nextLong() }
            repeat(50_000) { samples += random.nextLong(-100_000_000_000_000L, 100_000_000_000_000L) }
            for (t in samples) {
                assertEquals("year of $t", oldYear(t), Format.year(t))
                assertEquals("month of $t", oldMonth(t), Format.month(t))
            }
        } finally {
            Locale.setDefault(locale)
        }
    }

    // --- Suggestions: keys once per list, the best 8 kept while scanning ----------------------------------------------

    private class OldRanked(val label: String, val rank: Int, val words: Int, val length: Int)

    /** The old [rankedSuggestions]: every match ranked, all sorted, the first [max] taken. */
    private fun oldRanked(suggestions: List<String>, query: String, max: Int = 8): List<String> {
        val q = query.trim()
        if (q.isEmpty()) return suggestions.take(max)
        val upper = searchKey(q)
        return suggestions
            .mapNotNull { label ->
                val li = searchKey(label)
                if (!li.contains(upper)) {
                    null
                } else {
                    val code = li.substringBefore(" · ")
                    val name = li.substringAfter(" · ")
                    val rank = when {
                        code == upper -> 0
                        code.startsWith(upper) -> 1
                        li.startsWith(upper) -> 2
                        name == upper -> 3
                        name.startsWith(upper) -> 4
                        else -> 5
                    }
                    val words = if (rank == 4) name.split(' ').count { it.isNotEmpty() } else 0
                    val length = if (rank == 4) name.length else 0
                    OldRanked(label, rank, words, length)
                }
            }
            .sortedWith(compareBy({ it.rank }, { it.words }, { it.length }, { it.label }))
            .take(max)
            .map { it.label }
    }

    private val nameWords = listOf(
        "Air", "Airlines", "Airways", "Algérie", "Zürich", "Łódź", "Société", "Aérienne", "Express", "Jet", "easyJet",
        "Europe", "China", "United", "Regional", "São", "Paulo", "Straße", "Ørsta", "Volda", "Wings", "Cargo", "AIR", "air",
    )

    private fun madeUpLabels(random: Random, n: Int): List<String> = List(n) {
        val code = (1..random.nextInt(2, 5)).map { "ABCEJLUXZ129"[random.nextInt(12)] }.joinToString("")
        val name = (1..random.nextInt(1, 4)).joinToString(" ") { nameWords[random.nextInt(nameWords.size)] }
        when (random.nextInt(6)) {
            0 -> name // no code
            1 -> "$code · $name (${nameWords[random.nextInt(nameWords.size)]})"
            else -> "$code · $name"
        }
    } + listOf("AB · Air", "AB · Air", "ABC · Air Europe", "AIR · Air") // the same label twice, a code that is a word

    @Test
    fun suggestions_areTheBestOfTheOldRanking_inItsOrder() {
        val random = Random(8)
        repeat(30) { round ->
            val labels = madeUpLabels(random, 300 + round * 40)
            val queries = listOf("", " ", "a", "A", "air", " Air ", "air europe", "zurich", "ZÜRICH", "lodz", "strasse", "ab", "AB", "abc", "xyz", "e", "jet", "·", "1", "SAO P") +
                List(20) { labels[random.nextInt(labels.size)].let { l -> val from = random.nextInt(l.length); l.substring(from, minOf(l.length, from + random.nextInt(1, 6))) } }
            for (q in queries) for (max in listOf(0, 1, 2, 8, 30)) {
                assertEquals("“$q”, $max", oldRanked(labels, q, max), rankedSuggestions(labels, q, max))
            }
        }
    }

    // --- My Flights: sorted once, searched apart, a longer search refining the last one -------------------------------

    /** The old order of My Flights' trips ([pl.u8cat.arctern.ui.screens.FlightsScreen]'s sortTrips). */
    private fun oldSortTrips(trips: List<List<Flight>>, sortKey: String, soonestFirst: Boolean): List<List<Flight>> = when (sortKey) {
        "aircraft" -> trips.sortedBy { it.first().aircraftName.ifEmpty { it.first().aircraftType }.lowercase() }
        "airline" -> trips.sortedBy { it.first().airlineName.ifEmpty { it.first().airlineIata }.lowercase() }
        "distance" -> trips.sortedByDescending { t -> t.sumOf { it.distance } }
        "duration" -> trips.sortedByDescending { tripMinutes(it) ?: 0 }
        else -> if (soonestFirst) trips.sortedWith(compareBy({ it.first().flightDate }, { FlightTimes.departureOrDate(it.first()) }))
        else trips.sortedWith(compareByDescending<List<Flight>> { it.first().flightDate }.thenByDescending { FlightTimes.departureOrDate(it.first()) })
    }

    private fun madeUpFlights(random: Random, n: Int): List<Flight> {
        val codes = listOf("LHR", "SIN", "FRA", "JFK", "CDG", "PEK", "lhr", "AMS")
        val cities = listOf("London", "Singapore", "Frankfurt", "New York", "Paris", "Beijing", "Zürich", "São Paulo")
        val airlines = listOf("Lufthansa", "British Airways", "Air China", "Singapore Airlines", "KLM", "")
        val day = 86_400_000L
        return List(n) { i ->
            val date = (18_000 + random.nextInt(3_000)) * day
            Flight(
                id = "f$i",
                flightDate = date,
                flightNumber = listOf("LH400", "BA12", "CA937", "SQ317", "KL1001", "")[random.nextInt(6)],
                airlineName = airlines[random.nextInt(airlines.size)],
                airlineIata = listOf("LH", "BA", "CA", "SQ", "KL", "")[random.nextInt(6)],
                departureIata = codes[random.nextInt(codes.size)],
                arrivalIata = codes[random.nextInt(codes.size)],
                departureCity = cities[random.nextInt(cities.size)],
                arrivalCity = cities[random.nextInt(cities.size)],
                aircraftType = listOf("A320", "B77W", "A359", "", "a380")[random.nextInt(5)],
                aircraftName = listOf("Airbus A320", "", "Boeing 777-300ER")[random.nextInt(3)],
                registration = listOf("D-AIXA", "G-STBA", "B-1234", "")[random.nextInt(4)],
                seatNumber = listOf("12F", "1A", "", "33K")[random.nextInt(4)],
                depUtc = if (random.nextBoolean()) date + random.nextInt(24 * 60) * 60_000L else null,
                distance = random.nextInt(5_000).toDouble(),
                durationMinutes = random.nextInt(900),
                grouped = random.nextInt(4) == 0,
                cancelled = random.nextInt(15) == 0,
            )
        }
    }

    @Test
    fun myFlightsList_isTheOldSortedAndFilteredList_whateverIsTyped() {
        val random = Random(2027)
        val trips = listTrips(madeUpFlights(random, 700))
        // Typing, deleting and replacing a search, as the search box sees it.
        val typing = listOf("", "l", "lo", "lon", "lond", "London", "lon", "", "  LH ", "lh4", "LH40", "lh400", "x", "", "sin", "SINg", "zu", "zür", "12F", " ", "a")
        for (sortKey in listOf("date", "aircraft", "airline", "distance", "duration")) for (view in listOf(0, -1, -2)) {
            var last: Listed? = null
            var first: Listed? = null
            for (query in typing) {
                val next = listed(last, trips, sortKey, view, query, emptyList(), null)
                val display = oldSortTrips(trips, sortKey, soonestFirst = view == -1).filter { trip -> trip.any { matchesQuery(it, query) } }
                assertEquals("$sortKey $view “$query”", display, next.found)
                assertEquals(if (sortKey == "date") monthSections(display, emptyList(), soonestFirst = view == -1) else null, next.sections)
                // Typing never sorts again.
                if (first == null) first = next else assertSame(first.sorted, next.sorted)
                last = next
            }
            // The same trips again (other lists of the same objects): nothing is worked out again.
            assertSame(last, listed(last, ArrayList(trips), sortKey, view, typing.last(), emptyList(), null))
        }
    }

    @Test
    fun aSearchRefined_findsWhatTheWholeListGives() {
        val random = Random(5)
        val trips = listTrips(madeUpFlights(random, 500))
        val letters = "lonAIRsg1 2fhBkz"
        repeat(300) {
            // A search, then one containing it (case aside), as typing more does.
            val start = (1..random.nextInt(0, 3)).map { letters[random.nextInt(letters.length)] }.joinToString("")
            val longer = (1..random.nextInt(0, 3)).map { letters[random.nextInt(letters.length)] }.joinToString("") +
                (if (random.nextBoolean()) start.uppercase() else start) + (1..random.nextInt(0, 3)).map { letters[random.nextInt(letters.length)] }.joinToString("")
            val before = listed(null, trips, "date", 0, start, emptyList(), null)
            assertEquals("“$start” → “$longer”", listed(null, trips, "date", 0, longer, emptyList(), null).found, listed(before, trips, "date", 0, longer, emptyList(), null).found)
        }
    }

    // --- Seat map lists: titles once, search fields once, summaries for the maps ----------------------------------------

    private fun madeUpMaps(random: Random, n: Int): List<SeatMap> {
        val airlines = listOf("Example Air", "example air", "United Airlines", "China United Airlines", "Nordic Wings", "", " Example Air ")
        val types = listOf("A320", "A359", "", "B77W", "a359", "A388")
        val names = listOf("", "A320A", "73G", "Business Plus", "A359B", "a320a", "")
        return List(n) { i ->
            fun seats(rows: IntRange) = rows.flatMap { r ->
                "ACDF".map { l -> SeatMap.Seat(r, l, "FCWY"[random.nextInt(4)], 10 + "ACDF".indexOf(l) * 60, r * 80, 45, 60, marks = if (random.nextInt(9) == 0) setOf(SeatMap.Mark.BLOCKED) else emptySet()) }
            }
            SeatMap(
                id = (i + 1).toLong(),
                main = SeatMap.Deck(seats = if (random.nextInt(10) == 0) emptyList() else seats(1..random.nextInt(1, 30))),
                upper = if (random.nextInt(5) == 0) SeatMap.Deck(seats = seats(40..random.nextInt(41, 50))) else null,
                airline = airlines[random.nextInt(airlines.size)],
                name = names[random.nextInt(names.size)],
                typeCode = types[random.nextInt(types.size)],
            )
        }
    }

    /** A map's summary as the summary query's rows give it: one row per cabin of its seats not blocked. */
    private fun summaryOf(m: SeatMap): SeatMapSummary {
        val head = SeatMapCabinRow(m.id, m.airline, m.name, m.typeCode, m.upper != null, null, null)
        return SeatMapSummary.of(head, m.seats.filter { !it.blocked }.groupingBy { it.cabin }.eachCount().toList())
    }

    private fun madeUpAircraft(random: Random, maps: List<SeatMap>): List<Aircraft> = List(60) { i ->
        Aircraft(
            id = (i + 1).toLong(),
            registration = listOf("D-AI", "N", "B-", "G-")[i % 4] + (1000 + random.nextInt(9000)),
            typeCode = listOf("", "A320", "A359", "B77W")[random.nextInt(4)],
            airline = listOf("", "Example Air", "Nordic Wings")[random.nextInt(3)],
            seatMapId = if (random.nextInt(3) == 0) null else maps[random.nextInt(maps.size)].id,
        )
    }

    private fun flightsOn(random: Random, aircraft: List<Aircraft>): List<Flight> = List(200) { i ->
        val a = aircraft[random.nextInt(aircraft.size)]
        Flight(
            id = "s$i", flightDate = (19_000 + random.nextInt(2_000)) * 86_400_000L, aircraftId = a.id, registration = a.registration,
            airlineName = listOf("Example Air", "Nordic Wings", "")[random.nextInt(3)], aircraftType = listOf("A320", "A359", "")[random.nextInt(3)],
            seatNumber = listOf("12A", "3C", "41D", "")[random.nextInt(4)],
        )
    }

    @Test
    fun summaries_countTheSeatsAsTheMapDoes() {
        val maps = madeUpMaps(Random(3), 200)
        for (m in maps) {
            val s = summaryOf(m)
            assertEquals(m.total, s.total)
            assertEquals(m.seatsText, s.seatsText)
            assertEquals(m.label, s.label)
            assertEquals(m.decks.size > 1, s.hasUpper)
        }
        // The query's rows, one per map and cabin (none for a map without seats), put together in their order.
        val rows = maps.flatMap { m ->
            val cabins = m.seats.filter { !it.blocked }.groupingBy { it.cabin }.eachCount()
            if (cabins.isEmpty()) listOf(SeatMapCabinRow(m.id, m.airline, m.name, m.typeCode, m.upper != null, null, null))
            else cabins.map { (c, n) -> SeatMapCabinRow(m.id, m.airline, m.name, m.typeCode, m.upper != null, c.toString(), n) }
        }
        val summaries = SeatMapSummary.of(rows)
        assertEquals(maps.map { it.id }, summaries.map { it.id })
        assertEquals(maps.map { it.seatsText }, summaries.map { it.seatsText })
    }

    @Test
    fun settingsSeatMapList_hasTheOldOrder_andFindsWhatTheOldSearchFound() {
        val random = Random(11)
        val maps = madeUpMaps(random, 150)
        val all = madeUpAircraft(random, maps)
        val flights = flightsOn(random, all)
        val users = all.filter { it.seatMapId != null }.groupBy { it.seatMapId }
        // As Settings listed them: each map with its aircraft, by title, the title worked out at each comparison.
        val old = maps.map { m -> m to users[m.id].orEmpty().sortedBy { it.registration } }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { (m, planes) -> SeatMaps.title(m, planes.firstOrNull(), flights, null) })
        val listed = listedMaps(maps.map(::summaryOf), users, flights, null)
        assertEquals(old.map { it.first.id }, listed.map { it.map.id })
        assertEquals(old.map { it.second }, listed.map { it.planes })
        assertEquals(old.map { (m, planes) -> SeatMaps.title(m, planes.firstOrNull(), flights, null) }, listed.map { it.title })
        for (query in listOf("example", "Example Air", "  united   airlines ", "a359", "A3", "business plus", "D-AI", "n1", "73g", "nordic a320", "zzz", "air 7")) {
            val q = query.trim()
            val oldFound = old.map { (m, planes) ->
                val title = SeatMaps.title(m, planes.firstOrNull(), flights, null)
                m.id to SeatMaps.relevance(q, title, listOf(m.airline, m.name) + planes.map { it.registration }, m.typeCode, "")
            }.filter { it.second > 0.0 }.sortedByDescending { it.second }.map { it.first }
            val typed = SeatMaps.words(q)
            val found = listed.map { it to SeatMaps.relevance(typed, it.searched) }.filter { it.second > 0.0 }.sortedByDescending { it.second }.map { it.first.map.id }
            assertEquals("“$query”", oldFound, found)
        }
    }

    @Test
    fun aircraftEditorsMapChoice_hasTheOldOrder_andSearch() {
        val random = Random(77)
        val maps = madeUpMaps(random, 120)
        val all = madeUpAircraft(random, maps)
        val flights = flightsOn(random, all)
        val summaries = maps.map(::summaryOf)
        for (a in listOf(all[0], all[1].copy(seatMapId = null), Aircraft(id = 999, registration = "N999", typeCode = "A359", airline = "Example Air"))) {
            fun titleOf(m: SeatMap) = SeatMaps.title(m, all.firstOrNull { it.seatMapId == m.id } ?: a, flights, null)
            for (type in listOf("", "A320", "a359", "B77W")) for (airline in listOf("", "Example Air", " example air ", "Nordic Wings")) {
                // As the editor sorted them: every key worked out at each comparison.
                val old = maps.sortedWith(
                    compareBy(
                        { m -> type.isBlank() || !SeatMaps.typeOf(m, all.filter { it.seatMapId == m.id }, flights, null).equals(type, ignoreCase = true) },
                        { m -> airline.isBlank() || !m.airline.equals(airline.trim(), ignoreCase = true) },
                        { m -> titleOf(m).lowercase() },
                    ),
                )
                val order = mapChoiceOrder(summaries, all, flights, null, a, type, airline)
                assertEquals("$type/$airline", old.map { it.id }, order.map { it.map.id })
                assertEquals(old.map { titleOf(it) }, order.map { it.title })
                for (query in listOf("", "example", "a359", "united 73g", "D-AI", "zz")) for (chosen in listOf(null, maps[3].id, 9999L)) {
                    val q = query.trim()
                    val oldShown = mapChoices(old, chosen, q) { m ->
                        SeatMaps.relevance(q, titleOf(m), listOf(m.airline, m.name) + all.filter { it.seatMapId == m.id }.map { it.registration }, m.typeCode, "")
                    }
                    val typed = SeatMaps.words(q)
                    val shown = mapChoicesBy(order, chosen, q, { it.map.id }) { SeatMaps.relevance(typed, it.searched) }
                    assertEquals("$type/$airline “$query” $chosen", oldShown.map { it.id }, shown.map { it.map.id })
                }
            }
        }
    }

    // --- Airline icons' tones: the same numbers, none boxed -----------------------------------------------------------

    /** The old [AirlineIcons.tones], on boxed lists. */
    private fun oldTones(pixels: IntArray): AirlineIcons.Tones {
        val visible = pixels.filter { (it ushr 24) >= 200 }
        if (visible.isEmpty()) return AirlineIcons.Tones(FloatArray(0), 0, oneColour = false)
        val step = max(1, visible.size / 1024)
        val sample = visible.filterIndexed { i, _ -> i % step == 0 }
        fun channel(c: Int, shift: Int) = (c shr shift) and 0xFF
        val r = sample.sumOf { channel(it, 16) } / sample.size
        val g = sample.sumOf { channel(it, 8) } / sample.size
        val b = sample.sumOf { channel(it, 0) } / sample.size
        val distances = sample.map { maxOf(abs(channel(it, 16) - r), abs(channel(it, 8) - g), abs(channel(it, 0) - b)) }.sorted()
        val oneColour = distances[(distances.size * 9) / 10 - if (distances.size >= 10) 1 else 0] <= 32
        return AirlineIcons.Tones(sample.map { AirlineIcons.luminance(it) }.toFloatArray(), (0xFF shl 24) or (r shl 16) or (g shl 8) or b, oneColour)
    }

    @Test
    fun iconTones_areTheOldNumbers() {
        val random = Random(192)
        for (size in listOf(0, 1, 5, 9, 10, 11, 100, 1023, 1024, 1025, 2047, 2048, 4096, 36_864, 147_456)) repeat(4) { kind ->
            val base = random.nextInt(0x1000000)
            val pixels = IntArray(size) {
                val alpha = when (kind) {
                    0 -> 255
                    1 -> random.nextInt(256)
                    2 -> if (random.nextInt(3) == 0) 255 else 0
                    else -> 199 + random.nextInt(2)
                }
                val rgb = if (kind == 0 && random.nextInt(10) > 0) base else random.nextInt(0x1000000)
                (alpha shl 24) or rgb
            }
            val old = oldTones(pixels)
            val new = AirlineIcons.tones(pixels)
            assertArrayEquals("$size/$kind", old.luminances, new.luminances, 0f)
            assertEquals(old.average, new.average)
            assertEquals(old.oneColour, new.oneColour)
        }
        assertTrue(AirlineIcons.tones(IntArray(50) { 0xFF102030.toInt() }).oneColour)
    }
}
