package pl.u8cat.arctern

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import pl.u8cat.arctern.data.Aircraft
import pl.u8cat.arctern.data.Airport
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightTimes
import pl.u8cat.arctern.data.LandTravel
import pl.u8cat.arctern.data.Payment
import pl.u8cat.arctern.data.PaymentBook
import pl.u8cat.arctern.data.PaymentMethod
import pl.u8cat.arctern.data.Plane
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.data.TaxiTimes
import pl.u8cat.arctern.util.CardSettings
import pl.u8cat.arctern.util.Codeshare
import pl.u8cat.arctern.util.DateStyle
import pl.u8cat.arctern.util.ExchangeRates
import pl.u8cat.arctern.util.FlightFacts
import pl.u8cat.arctern.util.Format
import pl.u8cat.arctern.util.LogbookCache
import pl.u8cat.arctern.util.LogbookCodec
import pl.u8cat.arctern.util.LogbookEngine
import pl.u8cat.arctern.util.LogbookFiles
import pl.u8cat.arctern.util.LogbookInputs
import pl.u8cat.arctern.util.Passport
import pl.u8cat.arctern.util.Sink
import pl.u8cat.arctern.util.Source
import pl.u8cat.arctern.util.StatsView
import pl.u8cat.arctern.util.StreamSink
import pl.u8cat.arctern.util.Units
import java.io.ByteArrayOutputStream
import java.io.File
import java.lang.reflect.Modifier
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Random

/**
 * The statistics' and passports' cache (LogbookEngine): after any change, every passport and Stats view it keeps equals
 * Passport.Book.of and StatsView.of worked out afresh; what it keeps on the phone reads back the same, and files of
 * another format, cut short or of other data are worked out again; an edit redoes only the years it can change.
 */
class LogbookCache018Test {
    private val day = 86_400_000L
    private fun date(text: String) = LocalDate.parse(text).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    /** "Now": the middle of a year, so 2026 is the current year's passport. */
    private val now = date("2026-06-15") + 12 * 3_600_000L
    private val first = date("2022-01-01")
    private val span = ((date("2026-06-10") - first) / day).toInt()

    private class Ap(val iata: String, val icao: String, val city: String, val country: String, val lat: Double, val lon: Double)

    private val places = listOf(
        Ap("WAW", "EPWA", "Warsaw", "Poland", 52.1657, 20.9671),
        Ap("KRK", "EPKK", "Kraków", "Poland", 50.0777, 19.7848),
        Ap("FRA", "EDDF", "Frankfurt", "Germany", 50.0333, 8.5706),
        Ap("MUC", "EDDM", "Munich", "Germany", 48.3538, 11.7861),
        Ap("CDG", "LFPG", "Paris", "France", 49.0097, 2.5479),
        Ap("ORY", "LFPO", "Paris", "France", 48.7262, 2.3652),
        Ap("JFK", "KJFK", "New York", "United States", 40.6413, -73.7781),
        Ap("EWR", "KEWR", "Newark", "United States", 40.6895, -74.1745),
        Ap("NRT", "RJAA", "Tokyo", "Japan", 35.7720, 140.3929),
        Ap("GRU", "SBGR", "São Paulo", "Brazil", -23.4356, -46.4731),
        Ap("NBO", "HKJK", "Nairobi", "Kenya", -1.3192, 36.9278),
        Ap("AKL", "NZAA", "Auckland", "New Zealand", -37.0082, 174.7850),
        // Known only by its ICAO code, and one without coordinates.
        Ap("", "EPMO", "Warsaw", "Poland", 52.4511, 20.6518),
        Ap("ZZA", "ZZZA", "Nowhere", "Poland", 0.0, 0.0),
    )

    private val ref = ReferenceData(
        airports = places.flatMap { p ->
            val a = Airport(p.iata, p.icao, "${p.city} Airport", p.city, p.country, p.lat, p.lon, "UTC")
            listOfNotNull(p.iata.takeIf { it.isNotEmpty() }?.let { it to a }, p.icao to a)
        }.toMap(),
        airlines = emptyMap(),
        planes = listOf(Plane("320", "A320", "Airbus A320"), Plane("77W", "B77W", "Boeing 777-300ER"), Plane("E90", "E190", "Embraer E190"))
            .flatMap { listOf(it.iata to it, it.icao to it) }.toMap(),
        taxiTimes = TaxiTimes(),
        continents = mapOf(
            "Poland" to "EU", "Germany" to "EU", "France" to "EU", "United States" to "NA", "Japan" to "AS", "Brazil" to "SA",
            "Kenya" to "AF", "New Zealand" to "OC", "Norway" to "EU",
        ),
    )

    private fun ratesOf(bump: Double): ExchangeRates.History = ExchangeRates.parse(buildString {
        append("date,base,quote,rate\n")
        for (y in 2021..2026) for (m in 1..12) {
            val d = "%d-%02d-01".format(y, m)
            append("$d,USD,EUR,${0.85 + m / 100.0 + bump}\n")
            append("$d,USD,GBP,${0.75 + y % 7 / 100.0}\n")
            // PLN not quoted in some months: those payments stay unconverted.
            if (m % 5 != 0) append("$d,USD,PLN,${3.9 + m / 50.0}\n")
        }
    })!!

    private val methods = listOf(
        PaymentMethod(1, "Visa", PaymentMethod.Type.CREDIT_CARD, 0.01),
        PaymentMethod(2, "Miles & More", PaymentMethod.Type.POINTS, unit = "miles", pointValue = 0.012, pointCurrency = "EUR"),
        PaymentMethod(3, "Avios", PaymentMethod.Type.POINTS, unit = "Avios"),
    )

    private val airlines = listOf(Triple("LO", "LOT", "LOT Polish Airlines"), Triple("LH", "DLH", "Lufthansa"), Triple("AF", "AFR", "Air France"), Triple("", "", ""))

    private fun <T> Random.pick(list: List<T>): T = list[nextInt(list.size)]

    private fun randomFlight(r: Random, id: String, on: Long = first + r.nextInt(span) * day): Flight {
        val dep = r.pick(places)
        var arr = r.pick(places)
        if (arr === dep) arr = places[(places.indexOf(dep) + 1) % places.size]
        // Sometimes only the ICAO code of an airport that has both, or a code the data doesn't know.
        fun iata(p: Ap) = when (r.nextInt(8)) { 0 -> ""; 1 -> "QQQ"; else -> p.iata }
        fun icao(p: Ap, iata: String) = if (iata == "QQQ") "" else p.icao
        val depIata = iata(dep)
        val arrIata = iata(arr)
        val airline = r.pick(airlines)
        val offset = r.pick(listOf(-300, 0, 60, 120, 540))
        val arrOffset = r.pick(listOf(-240, 0, 60, 540, 780))
        val block = 45 + r.nextInt(700)
        var f = Flight(
            id = id, flightDate = on, flightNumber = airline.first + (100 + r.nextInt(900)),
            airlineIata = airline.first, airlineIcao = airline.second, airlineName = if (r.nextInt(4) == 0) "" else airline.third,
            departureIata = depIata, departureIcao = icao(dep, depIata), departureCity = if (r.nextInt(5) == 0) "" else dep.city, departureCountry = dep.country,
            arrivalIata = arrIata, arrivalIcao = icao(arr, arrIata), arrivalCity = if (r.nextInt(5) == 0) "" else arr.city,
            arrivalCountry = if (r.nextInt(12) == 0) "" else arr.country,
            aircraftType = r.pick(listOf("320", "77W", "E90", "B789", "")), aircraftName = r.pick(listOf("", "", "Airbus A320neo", "Boeing 787-9")),
            registration = r.pick(listOf("SP-LRA", "D-AIBA", "sp-lra ", "F-GKXA", "", "")),
            seatNumber = r.pick(listOf("12A", " 12a", "3C", "", "40K")), seatType = r.pick(listOf("Window", "Middle", "Aisle", "")),
            cabinClass = r.pick(listOf("Economy", "Business", "First", "Premium Economy", "")), flightReason = r.pick(listOf("Leisure", "Business", "")),
            durationMinutes = if (r.nextInt(4) == 0) 0 else block,
            distance = if (r.nextInt(10) == 0) 0.0 else 150 + r.nextDouble() * 9000,
            aircraftId = r.pick(listOf(null, 1L, 2L, 3L)),
            grouped = r.nextInt(4) == 0,
            payments = (0 until r.pick(listOf(0, 0, 1, 1, 2))).map {
                val method = r.pick(listOf(null, null, 1L, 2L, 3L))
                Payment(
                    amount = if (method != null && method > 1) 5000.0 + r.nextInt(40_000) else -50 + r.nextDouble() * 900,
                    currency = if (method != null && method > 1) "" else r.pick(listOf("EUR", "USD", "PLN", "GBP", "", "XYZ")),
                    method = method, adjustment = r.pick(listOf(0.0, 0.015, -0.01)),
                    item = r.pick(listOf(Payment.Item.TICKET, Payment.Item.SEAT, Payment.Item.TAXES)),
                    date = if (r.nextBoolean()) on - r.nextInt(90) * day else null,
                )
            },
        )
        if (r.nextInt(10) == 0) f = f.copy(operatingAirlineCode = "LH", operatingAirlineName = "Lufthansa", operatingFlightNumber = "LH" + r.nextInt(999))
        if (r.nextInt(10) == 0) f = f.copy(trackDistance = f.distance * 1.03)
        return times(r, f, offset, arrOffset, block)
    }

    /** Only a date, planned times, actual ones, runway times, or planned times that are estimates. */
    private fun times(r: Random, f: Flight, offset: Int, arrOffset: Int, block: Int): Flight {
        val depUtc = f.flightDate + (5 + r.nextInt(18)) * 3_600_000L + r.nextInt(60) * 60_000L - offset * 60_000L
        val arrUtc = depUtc + block * 60_000L
        val planned = f.copy(depUtc = depUtc, arrUtc = arrUtc, depUtcOffset = offset, arrUtcOffset = arrOffset)
        val late = (r.nextInt(120) - 20) * 60_000L
        return when (r.nextInt(6)) {
            0 -> f.copy(depUtc = null, arrUtc = null, depUtcOffset = null, arrUtcOffset = null)
            1 -> planned
            2 -> planned.copy(actualDepUtc = depUtc + late, actualArrUtc = arrUtc + late + (r.nextInt(30) - 15) * 60_000L)
            3 -> planned.copy(takeoffUtc = depUtc + late + 15 * 60_000L, landingUtc = arrUtc + late - 5 * 60_000L)
            4 -> planned.copy(actualDepUtc = depUtc + late, landingUtc = arrUtc + late)
            else -> planned.copy(scheduledEstimated = true)
        }
    }

    private fun randomLand(r: Random, id: String): LandTravel {
        val a = r.pick(places.take(12))
        val b = r.pick(places.take(12))
        val leaves = first + r.nextInt(span) * day + r.nextInt(24) * 3_600_000L
        return LandTravel(id, Math.floorDiv(leaves, day) * day, a.iata, a.icao, leaves, b.iata, b.icao, leaves + (2 + r.nextInt(20)) * 3_600_000L)
    }

    /** The app's state: what the engine is given, and what the passports and Stats are worked out from afresh. */
    private inner class State(seed: Long) {
        val r = Random(seed)
        var flights = (0 until 40).map { randomFlight(r, "f$it") }
        var land = (0 until 4).map { randomLand(r, "l$it") }
        var aircraft = listOf(
            Aircraft(id = 1, registration = "SP-LRA", model = "Boeing 787-8", built = "2013-11"),
            Aircraft(id = 2, registration = "D-AIBA", built = "2010"),
            Aircraft(id = 3, registration = "F-GKXA", model = "Airbus A320", built = "2024-02-03"),
        )
        var currency = "EUR"
        var rates: ExchangeRates.History? = ratesOf(0.0)
        var book = PaymentBook(methods = methods)
        var codeshare = Codeshare.TICKET
        var dates = DateStyle.MONTH_DAY_YEAR
        var next = 100

        /** As the app lists them: newest flight date first. */
        val taken get() = flights.sortedByDescending { it.flightDate }
        val landTaken get() = land.filter { it.departureUtc <= now }

        fun inputs(at: Long = now): LogbookInputs {
            CardSettings.codeshare = codeshare
            Units.dates = dates
            return LogbookInputs(taken, aircraft, ref, "test", currency, rates, book, codeshare, landTaken, at, dates, "en")
        }

        /** One random change, as a user makes them. */
        fun edit() {
            fun change(f: (Flight) -> Flight) {
                if (flights.isEmpty()) return
                val i = r.nextInt(flights.size)
                flights = flights.toMutableList().also { it[i] = f(it[i]) }
            }
            when (r.nextInt(16)) {
                0, 1 -> flights = flights + randomFlight(r, "f${next++}")
                2 -> if (flights.size > 3) flights = flights.toMutableList().also { it.removeAt(r.nextInt(it.size)) }
                3 -> change { it.copy(flightDate = first + r.nextInt(span) * day) }
                4 -> change { f -> randomFlight(r, f.id, f.flightDate).let { g -> f.copy(departureIata = g.departureIata, departureIcao = g.departureIcao, arrivalIata = g.arrivalIata, arrivalIcao = g.arrivalIcao, departureCountry = g.departureCountry, arrivalCountry = g.arrivalCountry) } }
                5 -> change { f -> times(r, f, r.pick(listOf(0, 60, 540)), r.pick(listOf(0, -240)), 60 + r.nextInt(600)) }
                6 -> change { f -> f.copy(payments = randomFlight(r, f.id, f.flightDate).payments) }
                7 -> change { it.copy(cabinClass = r.pick(listOf("Economy", "Business", "")), seatNumber = r.pick(listOf("1A", "12A", ""))) }
                8 -> change { it.copy(aircraftType = r.pick(listOf("320", "77W", "")), registration = r.pick(listOf("SP-LRA", "D-AIBA", "")), aircraftId = r.pick(listOf(null, 1L, 3L))) }
                9 -> aircraft = aircraft.map { if (it.id == 3L) it.copy(built = r.pick(listOf("2024-02-03", "2019", "2022-07"))) else it }
                10 -> land = if (land.isNotEmpty() && r.nextBoolean()) land.drop(1) else land + randomLand(r, "l${next++}")
                11 -> codeshare = if (codeshare == Codeshare.TICKET) Codeshare.OPERATING else Codeshare.TICKET
                12 -> currency = r.pick(listOf("EUR", "USD", "PLN", ""))
                13 -> book = PaymentBook(methods = methods.map { if (it.id == 3L) it.copy(pointValue = r.pick(listOf(null, 0.01))) else it })
                14 -> rates = if (r.nextInt(3) == 0) null else ratesOf(r.nextInt(5) / 100.0)
                else -> change { it.copy(grouped = !it.grouped, operatingAirlineCode = r.pick(listOf("", "AF")), operatingAirlineName = r.pick(listOf("", "Air France"))) }
            }
            if (r.nextInt(20) == 0) dates = r.pick(DateStyle.entries)
        }

        /** Every passport and Stats view, worked out afresh. */
        fun expected(at: Long = now): Pair<Map<Int?, Passport.Book>, Map<Int, StatsView>> {
            inputs(at)
            val list = taken
            val books = LinkedHashMap<Int?, Passport.Book>()
            books[null] = Passport.Book.of(list, aircraft, ref, ref.taxiTimes, null, currency, rates, book, at, landTaken)
            for (y in list.map { Passport.year(it.flightDate) }.distinct().sorted()) {
                books[y] = Passport.Book.of(list, aircraft, ref, ref.taxiTimes, y, currency, rates, book, at, landTaken)
            }
            val views = LinkedHashMap<Int, StatsView>()
            views[0] = StatsView.of(list, 0, ref, currency, rates, book)
            for (y in list.map { Format.year(it.flightDate) }.distinct()) views[y] = StatsView.of(list, y, ref, currency, rates, book)
            return books to views
        }
    }

    private val scratch = File("build/tmp/logbook-cache-test").apply { mkdirs() }

    @Before
    fun clean() {
        scratch.listFiles().orEmpty().forEach { it.delete() }
    }

    @After
    fun tearDown() {
        CardSettings.codeshare = Codeshare.TICKET
        Units.dates = DateStyle.MONTH_DAY_YEAR
        scratch.listFiles().orEmpty().forEach { it.delete() }
    }

    private fun assertMatches(expected: Pair<Map<Int?, Passport.Book>, Map<Int, StatsView>>, r: LogbookEngine.Result, step: String) {
        assertEquals("$step: passports", expected.first.keys, r.books.keys)
        for ((year, book) in expected.first) assertEquals("$step: passport ${year ?: "all time"}", book, r.books[year])
        assertEquals("$step: Stats views", expected.second.keys, r.views.keys)
        for ((year, view) in expected.second) assertEquals("$step: Stats ${if (year == 0) "all years" else year}", view, r.views[year])
    }

    @Test
    fun everyIncrementalUpdateEqualsTheBooksAndViewsWorkedOutAfresh() {
        for (seed in listOf(1L, 2L, 3L)) {
            val s = State(seed)
            val engine = LogbookEngine()
            assertMatches(s.expected(), engine.update(s.inputs()), "seed $seed, start")
            for (step in 1..120) {
                s.edit()
                assertMatches(s.expected(), engine.update(s.inputs()), "seed $seed, step $step")
            }
        }
    }

    @Test
    fun whatIsKeptOnThePhoneReadsBackTheSame() {
        val s = State(7)
        val files = LogbookFiles(scratch, "test")
        val engine = LogbookEngine()
        for (step in 0..40) {
            if (step > 0) s.edit()
            val r = engine.update(s.inputs(), files)
            files.write(r)
            // A new start: the facts and finished books and views are read back, and equal those worked out afresh.
            if (step % 8 == 0) {
                val again = LogbookEngine().update(s.inputs(), files)
                assertMatches(s.expected(), again, "start after step $step")
                assertTrue("nothing rebuilt: $step", again.bookPrints.isEmpty() && again.viewPrints.isEmpty() && again.facts.isEmpty())
            }
        }
    }

    private fun bytes(put: Sink.() -> Unit): ByteArray = ByteArrayOutputStream().also { out -> StreamSink(out).apply { put(); flush() } }.toByteArray()

    @Test
    fun booksAndViewsRoundTripThroughTheirFiles() {
        val s = State(11)
        repeat(10) { s.edit() }
        s.flights = s.flights + randomFlight(s.r, "codeshare", date("2025-04-04"))
            .copy(operatingAirlineCode = "KL", operatingAirlineName = "KLM", payments = listOf(Payment(100.0, "EUR")))
        // Codeshares shown as flown (KLM's sample): flights that aren't the book's own, written whole.
        s.codeshare = Codeshare.OPERATING
        val (books, views) = s.expected()
        for ((year, book) in books) {
            val src = Source(bytes { LogbookCodec.book(this, book) })
            assertEquals("passport $year", book, LogbookCodec.book(src, book.flights))
            assertTrue(src.done)
        }
        for ((year, view) in views) {
            val src = Source(bytes { LogbookCodec.view(this, view, s.taken) })
            assertEquals("Stats $year", view, LogbookCodec.view(src, s.taken))
            assertTrue(src.done)
        }
        // With payments, land travels and codeshares in it.
        assertTrue(books.getValue(null).spending != null && s.landTaken.isNotEmpty() && s.taken.any { CardSettings.isCodeshare(it) })
        assertTrue(books.getValue(null).airlines.any { a -> books.getValue(null).flights.none { it === a.sample } })
    }

    /** Sets each field of [x] in turn to another value; [check] gets the field's name and the changed copy. */
    private fun <T : Any> everyField(x: T, copy: (T) -> T, check: (String, T) -> Unit) {
        for (field in x.javaClass.declaredFields) {
            if (Modifier.isStatic(field.modifiers)) continue
            field.isAccessible = true
            val value = field.get(x)
            val other: Any? = when (field.type) {
                String::class.java -> "$value·é😀"
                Int::class.javaPrimitiveType -> value as Int + 1
                Long::class.javaPrimitiveType -> value as Long + 1
                Double::class.javaPrimitiveType -> value as Double + 0.5
                Boolean::class.javaPrimitiveType -> !(value as Boolean)
                Int::class.javaObjectType -> if (value == null) 7 else null
                Long::class.javaObjectType -> if (value == null) 7L else null
                Double::class.javaObjectType -> if (value == null) 7.5 else null
                List::class.java -> (value as List<*>) + Payment(1.0)
                else -> return fail("a field of ${x.javaClass.simpleName} the cache doesn't know: ${field.name} (${field.type})")
            }
            val changed = copy(x)
            field.set(changed, other)
            check(field.name, changed)
        }
    }

    private fun roundTrip(f: Flight): Flight = Source(bytes { LogbookCodec.flight(this, f) }).let { src -> LogbookCodec.flight(src).also { assertTrue(src.done) } }

    @Test
    fun aFlightsHashAndRecordHoldEveryField() {
        val payment = Payment(10.0, "EUR", method = 1, payee = 2, date = 5)
        val f = randomFlight(Random(3), "hash").copy(payments = listOf(payment), notes = "x".repeat(70_000) + "😀\u0000€")
        assertEquals(f, roundTrip(f))
        everyField(f, { it.copy() }) { name, g ->
            assertNotEquals(name, f, g)
            assertFalse(name, FlightFacts.hash(f).contentEquals(FlightFacts.hash(g)))
            assertEquals(name, g, roundTrip(g))
        }
        everyField(payment, { it.copy() }) { name, p ->
            val g = f.copy(payments = listOf(p))
            assertFalse("payment $name", FlightFacts.hash(f).contentEquals(FlightFacts.hash(g)))
            assertEquals("payment $name", g, roundTrip(g))
        }
        // Equal flights, equal hashes; −0 and NaN as the flight's equality takes them.
        assertTrue(FlightFacts.hash(f).contentEquals(FlightFacts.hash(f.copy())))
        assertFalse(FlightFacts.hash(f.copy(distance = 0.0)).contentEquals(FlightFacts.hash(f.copy(distance = -0.0))))
        assertEquals(f.copy(distance = Double.NaN), roundTrip(f.copy(distance = Double.NaN)))
        val otherNaN = Double.fromBits(0x7ff8000000000001L)
        assertEquals(f.copy(distance = Double.NaN), f.copy(distance = otherNaN))
        assertTrue(FlightFacts.hash(f.copy(distance = Double.NaN)).contentEquals(FlightFacts.hash(f.copy(distance = otherNaN))))
    }

    @Test
    fun filesOfAnotherKindCutShortOrOfOtherDataAreWorkedOutAgain() {
        val s = State(17)
        val files = LogbookFiles(scratch, "test")
        files.write(LogbookEngine().update(s.inputs(), files))
        val years = s.taken.map { Passport.year(it.flightDate) }.distinct().sorted()
        val (a, b) = years[0] to years[1]
        // The format before: JSON, the fingerprint on the first line.
        File(scratch, "passport-all.json").writeText("0123abcd\n{}")
        File(scratch, "facts-$a.json").writeText("env\n[]")
        // Cut short; of another kind (its name's length, the first byte, another: a zigzag varint, twice the number);
        // another year's under this year's name.
        File(scratch, "stats-all.bin").let { it.writeBytes(it.readBytes().copyOf(it.length().toInt() / 2)) }
        File(scratch, "passport-all.bin").let { it.writeBytes(it.readBytes().also { bytes -> bytes[0] = (2 * "stats".length).toByte() }) }
        File(scratch, "passport-$a.bin").copyTo(File(scratch, "passport-$b.bin"), overwrite = true)
        File(scratch, "facts-$a.bin").copyTo(File(scratch, "facts-$b.bin"), overwrite = true)
        File(scratch, "stats-$b.bin").let { it.writeBytes(it.readBytes() + 0) }
        val again = LogbookEngine().update(s.inputs(), files)
        assertMatches(s.expected(), again, "from damaged files")
        assertEquals(setOf(0, b), again.viewPrints.keys)
        assertEquals(setOf<Int?>(null, b), again.bookPrints.keys)
        assertTrue(b in again.facts.keys)
        files.write(again)
        assertFalse(File(scratch, "passport-all.json").exists() || File(scratch, "facts-$a.json").exists())
        assertTrue(scratch.listFiles().orEmpty().all { it.name.endsWith(".bin") || it.name == LogbookFiles.BUILD_FILE })
        // Written again, all of it reads back.
        val third = LogbookEngine().update(s.inputs(), files)
        assertTrue(third.bookPrints.isEmpty() && third.viewPrints.isEmpty() && third.facts.isEmpty())
        assertMatches(s.expected(), third, "after writing them again")
    }

    @Test
    fun anEditRedoesOnlyItsYearLaterYearsAndAllTime() {
        val s = State(5)
        val files = LogbookFiles(scratch, "test")
        val engine = LogbookEngine()
        files.write(engine.update(s.inputs(), files))
        val years = s.taken.map { Passport.year(it.flightDate) }.distinct().sorted()
        val edited = years[1]
        s.flights = s.flights + randomFlight(s.r, "new", date("$edited-03-03"))
        val r = engine.update(s.inputs(), files)
        assertEquals(setOf<Int?>(null) + years.filter { it >= edited }, r.bookPrints.keys)
        assertEquals(setOf(0, edited), r.viewPrints.keys)
        assertEquals(setOf(edited), r.facts.keys)
        files.write(r)
        // Equal inputs: the same fingerprints, so a new start reads every one back.
        val again = LogbookEngine().update(s.inputs(), files)
        assertTrue(again.bookPrints.isEmpty() && again.viewPrints.isEmpty())
        assertMatches(s.expected(), again, "after the edit")
    }

    @Test
    fun theCurrentYearAndAllTimeAreRedoneWithTheDay() {
        val s = State(9)
        s.flights = s.flights + randomFlight(s.r, "this year", date("2026-05-01"))
        val files = LogbookFiles(scratch, "test")
        files.write(LogbookEngine().update(s.inputs(), files))
        val engine = LogbookEngine()
        val sameDay = engine.update(s.inputs(now + 3_600_000L), files)
        assertTrue(sameDay.bookPrints.isEmpty())
        val nextDay = engine.update(s.inputs(now + day), files)
        assertEquals(setOf<Int?>(null, 2026), nextDay.bookPrints.keys)
        assertTrue(nextDay.viewPrints.isEmpty())
        assertMatches(s.expected(now + day), nextDay, "next day")
    }

    @Test
    fun noInputsUntilTheFlightsTheAircraftAndTheLandTravelsAreRead() = runBlocking {
        val s = State(17)
        s.inputs() // the settings the inputs read
        val flights = MutableStateFlow<List<Flight>?>(null)
        val aircraft = MutableStateFlow<List<Aircraft>?>(null)
        val land = MutableStateFlow<List<LandTravel>?>(null)
        val refs = MutableStateFlow<ReferenceData?>(null)
        val inputs = LogbookCache.inputsOf(flights, aircraft, refs, land, MutableStateFlow(now), "test")
        suspend fun current() = withTimeout(10_000) { inputs.first() }
        assertNull(current())
        // The reference data read first (as at a cold start onto Stats): still none, never an empty logbook, whose
        // update would delete every kept file.
        refs.value = ref
        assertNull(current())
        aircraft.value = s.aircraft
        land.value = s.land
        assertNull(current())
        flights.value = s.taken
        val given = current()!!
        assertEquals(s.taken, given.flights)
        assertEquals(s.aircraft, given.aircraft)
        assertEquals(s.landTaken, given.landTravels)
        // Read and empty, it is an empty logbook.
        flights.value = emptyList()
        assertEquals(emptyList<Flight>(), current()!!.flights)
    }

    @Test
    fun anUpdateWithoutFlights_leavesTheKeptFactsToBeReadByTheNext() {
        val s = State(19)
        val files = LogbookFiles(scratch, "test")
        files.write(LogbookEngine().update(s.inputs(), files))
        val engine = LogbookEngine()
        val flights = s.flights
        s.flights = emptyList()
        engine.update(s.inputs(), files) // not written
        s.flights = flights
        val r = engine.update(s.inputs(), files)
        assertMatches(s.expected(), r, "after an update without flights")
        assertTrue("nothing worked out again", r.facts.isEmpty() && r.bookPrints.isEmpty() && r.viewPrints.isEmpty())
    }

    @Test
    fun afterAnUpdateOfTheApp_theWholeFolderIsDeletedAndRebuilt() {
        val s = State(23)
        val files = LogbookFiles(scratch, "107-1000")
        files.write(LogbookEngine().update(s.inputs(), files))
        File(scratch, "facts-1999.json").writeText("a file of some other version")
        assertTrue(File(scratch, "passport-all.bin").isFile)
        // The same build, started again: everything kept reads back.
        val same = LogbookFiles(scratch, "107-1000")
        assertTrue(LogbookEngine().update(s.inputs(), same).let { it.bookPrints.isEmpty() && it.facts.isEmpty() })
        // Another build (a new version, or the same one installed again): nothing of the folder is read; it all goes
        // before the first read, whatever it holds, and the new build's is worked out and written afresh.
        val updated = LogbookFiles(scratch, "108-2000")
        assertEquals(emptyMap<String, Any>(), updated.facts(""))
        assertEquals(listOf(LogbookFiles.BUILD_FILE), scratch.listFiles().orEmpty().map { it.name })
        assertEquals("108-2000", File(scratch, LogbookFiles.BUILD_FILE).readText())
        val rebuilt = LogbookEngine().update(s.inputs(), updated)
        assertMatches(s.expected(), rebuilt, "after the update")
        assertTrue(rebuilt.bookPrints.isNotEmpty() && rebuilt.viewPrints.isNotEmpty() && rebuilt.facts.isNotEmpty())
        updated.write(rebuilt)
        assertTrue(File(scratch, "passport-all.bin").isFile)
    }

    @Test
    fun theEstimatedDuration_isAFactKeptOnThePhoneOnly() {
        // A flight without times or a duration given: its estimate from the distance is worked out into its facts.
        val f = Flight(id = "e", flightDate = date("2024-02-02"), departureIata = "WAW", arrivalIata = "CDG", distance = 800.0)
        val derived = FlightFacts.derive(f, ref, ref.taxiTimes)
        assertEquals(FlightTimes.duration(f, ref.taxiTimes)!!.minutes, derived.durationMinutes)
        assertTrue(derived.durationEstimated)
        assertEquals(0, f.durationMinutes) // the flight (the database, files) holds none
        // Kept with the facts, it reads back.
        val s = State(29)
        s.flights = s.flights + f
        val files = LogbookFiles(scratch, "test")
        files.write(LogbookEngine().update(s.inputs(), files))
        val kept = files.facts(LogbookEngine().update(s.inputs(), files).factsEnv).getValue("e")
        assertEquals(derived, kept.derived)
        // A duration given (a file's) is no estimate.
        assertEquals(125 to false, FlightFacts.derive(f.copy(durationMinutes = 125), ref, ref.taxiTimes).let { it.durationMinutes to it.durationEstimated })
    }

    @Test
    fun filesOfYearsWithoutFlightsAreDeleted() {
        val s = State(13)
        val files = LogbookFiles(scratch, "test")
        val engine = LogbookEngine()
        files.write(engine.update(s.inputs(), files))
        val gone = s.taken.minOf { Passport.year(it.flightDate) }
        assertTrue(listOf("passport", "stats", "facts").all { File(scratch, "$it-$gone.bin").isFile })
        s.flights = s.flights.filter { Passport.year(it.flightDate) != gone }
        files.write(engine.update(s.inputs(), files))
        assertTrue(listOf("passport", "stats", "facts").none { File(scratch, "$it-$gone.bin").exists() })
        assertTrue(File(scratch, "passport-all.bin").isFile && File(scratch, "stats-all.bin").isFile)
    }
}
