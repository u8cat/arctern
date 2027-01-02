package pl.u8cat.arctern.util

import pl.u8cat.arctern.data.Airport
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.Payment
import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest
import java.util.IdentityHashMap

/**
 * Values as bytes, for the cache's files ([LogbookFiles]) and the flights' hashes ([FlightFacts.hash]): whole numbers as
 * zigzag varints, fractions by their bits (exactly, NaN and −0 too), text as its length in UTF-16 units and each unit in
 * 1–3 bytes (as Java's modified UTF-8, without its length limit), a value that may be missing after a flag, a list after
 * its length. One way to write each value, so equal values give equal bytes.
 */
internal abstract class Sink {
    private val buf = ByteArray(8192)
    private var n = 0

    /** Takes the first [count] bytes of [bytes]. */
    protected abstract fun drain(bytes: ByteArray, count: Int)

    protected fun flushBuffer() {
        if (n > 0) drain(buf, n)
        n = 0
    }

    protected fun clear() {
        n = 0
    }

    private fun room(k: Int) {
        if (n + k > buf.size) flushBuffer()
    }

    fun bool(v: Boolean) {
        room(1)
        buf[n++] = if (v) 1 else 0
    }

    fun long(v: Long) {
        room(10)
        var z = (v shl 1) xor (v shr 63)
        while (z and 0x7FL.inv() != 0L) {
            buf[n++] = (z.toInt() and 0x7F or 0x80).toByte()
            z = z ushr 7
        }
        buf[n++] = z.toByte()
    }

    fun int(v: Int) = long(v.toLong())

    fun double(v: Double) {
        room(8)
        val bits = java.lang.Double.doubleToLongBits(v)
        for (shift in 56 downTo 0 step 8) buf[n++] = (bits ushr shift).toByte()
    }

    fun bytes(v: ByteArray) {
        int(v.size)
        if (v.size > buf.size - n) {
            flushBuffer()
            if (v.size > buf.size) return drain(v, v.size)
        }
        System.arraycopy(v, 0, buf, n, v.size)
        n += v.size
    }

    fun string(v: String) {
        int(v.length)
        for (c in v) {
            room(3)
            val x = c.code
            when {
                x < 0x80 -> buf[n++] = x.toByte()
                x < 0x800 -> {
                    buf[n++] = (0xC0 or (x shr 6)).toByte()
                    buf[n++] = (0x80 or (x and 0x3F)).toByte()
                }
                else -> {
                    buf[n++] = (0xE0 or (x shr 12)).toByte()
                    buf[n++] = (0x80 or (x shr 6 and 0x3F)).toByte()
                    buf[n++] = (0x80 or (x and 0x3F)).toByte()
                }
            }
        }
    }

    inline fun <T : Any> opt(v: T?, put: Sink.(T) -> Unit) {
        bool(v != null)
        if (v != null) put(v)
    }

    inline fun <T> list(v: Collection<T>, put: Sink.(T) -> Unit) {
        int(v.size)
        for (x in v) put(x)
    }
}

/** Bytes into SHA-256. */
internal class DigestSink : Sink() {
    private val md = MessageDigest.getInstance("SHA-256")

    override fun drain(bytes: ByteArray, count: Int) = md.update(bytes, 0, count)

    /** The SHA-256 of what [put] writes. */
    inline fun digest(put: Sink.() -> Unit): ByteArray {
        reset()
        put()
        return finish()
    }

    fun reset() {
        clear()
        md.reset()
    }

    /** The SHA-256 of what was written since the last [reset] or [finish]. */
    fun finish(): ByteArray {
        flushBuffer()
        return md.digest()
    }
}

/** Bytes into a stream, a buffer at a time. */
internal class StreamSink(private val out: OutputStream) : Sink() {
    override fun drain(bytes: ByteArray, count: Int) = out.write(bytes, 0, count)

    fun flush() = flushBuffer()
}

/** Reads what a [Sink] wrote. Anything else fails with an [IOException]: never a count beyond the bytes there are. */
internal class Source(private val b: ByteArray) {
    private var i = 0

    /** Whether every byte was read. */
    val done: Boolean get() = i == b.size

    private fun next(): Int {
        if (i >= b.size) throw IOException("cut short")
        return b[i++].toInt() and 0xFF
    }

    fun bool(): Boolean = when (next()) {
        0 -> false
        1 -> true
        else -> throw IOException("not a flag")
    }

    fun long(): Long {
        var z = 0L
        var shift = 0
        while (true) {
            val x = next()
            z = z or ((x and 0x7F).toLong() shl shift)
            if (x < 0x80) break
            shift += 7
            if (shift > 63) throw IOException("not a number")
        }
        return (z ushr 1) xor -(z and 1)
    }

    fun int(): Int {
        val v = long()
        if (v < Int.MIN_VALUE || v > Int.MAX_VALUE) throw IOException("not an int")
        return v.toInt()
    }

    fun double(): Double {
        if (b.size - i < 8) throw IOException("cut short")
        var bits = 0L
        repeat(8) { bits = bits shl 8 or (b[i++].toLong() and 0xFF) }
        return java.lang.Double.longBitsToDouble(bits)
    }

    /** How many things follow, each written in a byte at least: no more than the bytes left. */
    fun count(): Int {
        val n = int()
        if (n < 0 || n > b.size - i) throw IOException("not a count")
        return n
    }

    fun bytes(): ByteArray {
        val n = count()
        return b.copyOfRange(i, i + n).also { i += n }
    }

    fun string(): String {
        val n = count()
        val c = CharArray(n)
        for (k in 0 until n) {
            val x = next()
            c[k] = when {
                x < 0x80 -> x
                x < 0xE0 -> (x and 0x1F shl 6) or (next() and 0x3F)
                else -> (x and 0x0F shl 12) or (next() and 0x3F shl 6) or (next() and 0x3F)
            }.toChar()
        }
        return String(c)
    }

    inline fun <T : Any> opt(read: Source.() -> T): T? = if (bool()) read() else null

    inline fun <T> list(read: Source.() -> T): List<T> {
        val n = count()
        val out = ArrayList<T>(n)
        repeat(n) { out.add(read()) }
        return out
    }
}

/**
 * The cache's files ([LogbookFiles]) as bytes: a passport, a Stats view, the flights' derived facts. Every field, so what
 * is read equals what was written. A file is about a list of flights the engine has (a passport's own, a view's year's,
 * in their order): a flight among them is written as its place there, one that isn't (a codeshare as flown) whole.
 */
internal object LogbookCodec {
    /** Every field of [f] (a new one goes here too: a test checks each changes the flight's hash). */
    fun flight(s: Sink, f: Flight) = with(s) {
        string(f.id); long(f.flightDate); string(f.flightNumber); string(f.airlineIata); string(f.airlineIcao); string(f.airlineName)
        string(f.departureIata); string(f.departureIcao); string(f.departureName); string(f.departureCity); string(f.departureCountry)
        string(f.arrivalIata); string(f.arrivalIcao); string(f.arrivalName); string(f.arrivalCity); string(f.arrivalCountry)
        string(f.aircraftType); string(f.aircraftName); string(f.registration); string(f.seatNumber); string(f.cabinClass); string(f.seatType)
        string(f.flightReason); string(f.notes); int(f.depHour); int(f.depMinute); int(f.arrHour); int(f.arrMinute)
        opt(f.depUtc) { long(it) }; opt(f.arrUtc) { long(it) }; opt(f.depUtcOffset) { int(it) }; opt(f.arrUtcOffset) { int(it) }
        int(f.durationMinutes); double(f.distance); bool(f.confirmed)
        opt(f.actualDepUtc) { long(it) }; opt(f.actualArrUtc) { long(it) }; opt(f.takeoffUtc) { long(it) }; opt(f.landingUtc) { long(it) }
        opt(f.actualDepLocal) { long(it) }; opt(f.actualArrLocal) { long(it) }; opt(f.takeoffLocal) { long(it) }; opt(f.landingLocal) { long(it) }
        string(f.depTerminal); string(f.depGate); string(f.depRunway); string(f.arrTerminal); string(f.arrGate); string(f.arrRunway)
        string(f.baggageBelt); string(f.bookingReference); bool(f.cancelled); string(f.divertedTo)
        string(f.operatingAirlineCode); string(f.operatingAirlineName); string(f.operatingFlightNumber); opt(f.trackDistance) { double(it) }
        bool(f.scheduledEstimated); opt(f.arrLocalDate) { long(it) }; bool(f.grouped); string(f.dataSource); opt(f.depLocalDate) { long(it) }
        opt(f.aircraftId) { long(it) }; bool(f.durationEstimated)
        list(f.payments) { p ->
            double(p.amount); string(p.currency); opt(p.method) { long(it) }; double(p.adjustment); opt(p.payee) { long(it) }; string(p.item)
            opt(p.date) { long(it) }
        }
    }

    fun flight(s: Source): Flight = with(s) {
        Flight(
            id = string(), flightDate = long(), flightNumber = string(), airlineIata = string(), airlineIcao = string(), airlineName = string(),
            departureIata = string(), departureIcao = string(), departureName = string(), departureCity = string(), departureCountry = string(),
            arrivalIata = string(), arrivalIcao = string(), arrivalName = string(), arrivalCity = string(), arrivalCountry = string(),
            aircraftType = string(), aircraftName = string(), registration = string(), seatNumber = string(), cabinClass = string(), seatType = string(),
            flightReason = string(), notes = string(), depHour = int(), depMinute = int(), arrHour = int(), arrMinute = int(),
            depUtc = opt { long() }, arrUtc = opt { long() }, depUtcOffset = opt { int() }, arrUtcOffset = opt { int() },
            durationMinutes = int(), distance = double(), confirmed = bool(),
            actualDepUtc = opt { long() }, actualArrUtc = opt { long() }, takeoffUtc = opt { long() }, landingUtc = opt { long() },
            actualDepLocal = opt { long() }, actualArrLocal = opt { long() }, takeoffLocal = opt { long() }, landingLocal = opt { long() },
            depTerminal = string(), depGate = string(), depRunway = string(), arrTerminal = string(), arrGate = string(), arrRunway = string(),
            baggageBelt = string(), bookingReference = string(), cancelled = bool(), divertedTo = string(),
            operatingAirlineCode = string(), operatingAirlineName = string(), operatingFlightNumber = string(), trackDistance = opt { double() },
            scheduledEstimated = bool(), arrLocalDate = opt { long() }, grouped = bool(), dataSource = string(), depLocalDate = opt { long() },
            aircraftId = opt { long() }, durationEstimated = bool(),
            payments = list {
                Payment(amount = double(), currency = string(), method = opt { long() }, adjustment = double(), payee = opt { long() }, item = string(), date = opt { long() })
            },
        )
    }

    fun book(s: Sink, b: Passport.Book) {
        val w = Out(s, b.flights)
        with(s) {
            opt(b.year) { int(it) }
            int(b.flights.size)
            int(b.number); double(b.km); long(b.airMinutes)
            list(b.airlines) { a ->
                string(a.name); int(a.flights); int(a.firstYear); int(a.lastYear); w.ref(a.sample); long(a.firstDate)
            }
            list(b.airports) { string(it.code); string(it.city); int(it.flights) }
            list(b.countries) { w.country(it) }
            list(b.newCountries) { w.country(it) }
            list(b.continents) { c -> string(c.code); string(c.name); int(c.total); list(c.countries) { w.country(it) } }
            opt(b.home) { string(it) }; opt(b.mostFlown) { string(it) }; opt(b.since) { long(it) }
            list(b.routes) { double(it.depLat); double(it.depLon); double(it.arrLat); double(it.arrLon); int(it.flown) }
            opt(b.north) { airport(this, it) }; opt(b.south) { airport(this, it) }
            double(b.mapMiddle)
            list(b.types) { string(it.name); int(it.flights); long(it.minutes) }
            list(b.makers) { string(it.first); int(it.second) }
            opt(b.tail) { t -> string(t.registration); string(t.type); w.refs(t.flights) }
            opt(b.oldest) { w.aged(it) }; opt(b.newest) { w.aged(it) }
            opt(b.favoriteSeat) { string(it) }; int(b.favoriteSeatTimes)
            ranked(this, b.positions); ranked(this, b.cabins); int(b.withoutSeat); int(b.seatWithoutType)
            w.delays(b.delays); w.groups(b.punctual)
            opt(b.spending) { p ->
                spend(this, p.spend); int(p.trips); int(p.flights)
                list(p.overTime) { int(it.first); double(it.second) }
                list(p.byCabin) { string(it.first); double(it.second) }
                opt(p.most) { (trip, cost) -> w.refs(trip); double(cost) }
            }
            amount(this, b.emissions)
            list(b.emissionsOverTime) { int(it.first); double(it.second) }
            list(b.emissionsByCabin) { string(it.first); double(it.second) }
            opt(b.mostEmissions) { (f, co2) -> w.ref(f); double(co2) }
            w.records(b.records)
            opt(b.farthest) { (a, km) -> airport(this, a); double(km) }
            list(b.days.entries) { int(it.key); int(it.value) }
            list(b.flightsOverTime) { int(it.first); int(it.second) }
            opt(b.busiestMonth) { string(it.label); int(it.flights) }; opt(b.busiestDay) { string(it.label); int(it.flights) }
            opt(b.longestGap) { (a, c) -> w.ref(a); w.ref(c) }
            list(b.milestones) { m -> w.ref(m.flight); string(m.kind.name); string(m.text) }
        }
    }

    /** The passport written by [book] whose own flights are [flights]. */
    fun book(s: Source, flights: List<Flight>): Passport.Book {
        val r = In(s, flights)
        return with(s) {
            val year = opt { int() }
            if (int() != flights.size) throw IOException("other flights")
            Passport.Book(
                year = year,
                flights = flights,
                number = int(), km = double(), airMinutes = long(),
                airlines = list { Passport.AirlineCount(string(), int(), int(), int(), r.ref(), long()) },
                airports = list { Passport.AirportCount(string(), string(), int()) },
                countries = list { r.country() },
                newCountries = list { r.country() },
                continents = list { Passport.Continent(string(), string(), int(), list { r.country() }) },
                home = opt { string() }, mostFlown = opt { string() }, since = opt { long() },
                routes = list { Passport.Route(double(), double(), double(), double(), int()) },
                north = opt { airport(this) }, south = opt { airport(this) },
                mapMiddle = double(),
                types = list { Passport.TypeCount(string(), int(), long()) },
                makers = list { string() to int() },
                tail = opt { Passport.Tail(string(), string(), r.refs()) },
                oldest = opt { r.aged() }, newest = opt { r.aged() },
                favoriteSeat = opt { string() }, favoriteSeatTimes = int(),
                positions = ranked(this), cabins = ranked(this), withoutSeat = int(), seatWithoutType = int(),
                delays = r.delays(), punctual = r.groups(),
                spending = opt {
                    Passport.Spending(
                        spend = spend(this), trips = int(), flights = int(),
                        overTime = list { int() to double() },
                        byCabin = list { string() to double() },
                        most = opt { r.refs() to double() },
                    )
                },
                emissions = amount(this),
                emissionsOverTime = list { int() to double() },
                emissionsByCabin = list { string() to double() },
                mostEmissions = opt { r.ref() to double() },
                records = r.records(),
                farthest = opt { airport(this) to double() },
                days = LinkedHashMap<Int, Int>().also { m -> repeat(count()) { m[int()] = int() } },
                flightsOverTime = list { int() to int() },
                busiestMonth = opt { Passport.Busiest(string(), int()) }, busiestDay = opt { Passport.Busiest(string(), int()) },
                longestGap = opt { r.ref() to r.ref() },
                milestones = list { Milestones.Milestone(r.ref(), Milestones.Kind.valueOf(string()), string()) },
            )
        }
    }

    /** A Stats view of [flights] (its year's, in the app's order). */
    fun view(s: Sink, v: StatsView, flights: List<Flight>) {
        val w = Out(s, flights)
        with(s) {
            int(v.year)
            int(flights.size)
            ranked(this, v.aircraft); ranked(this, v.airlines); ranked(this, v.routes); ranked(this, v.airports)
            ranked(this, v.registrations); ranked(this, v.countries)
            w.refs(v.early); w.refs(v.night); w.refs(v.wideBody)
            opt(v.busiestYear) { int(it.first); int(it.second) }; opt(v.topMonth) { int(it.first); int(it.second) }
            w.delays(v.delays); w.records(v.records)
            ranked(this, v.seatPositions); ranked(this, v.classes); ranked(this, v.reasons); ranked(this, v.scopes); ranked(this, v.continents)
            opt(v.spend) { spend(this, it) }
            w.groups(v.delaysByAirline); w.groups(v.delaysByRoute); w.groups(v.delaysByDeparture)
            list(v.yearCounts) { int(it.first); int(it.second) }
            list(v.monthlyCounts) { int(it) }
            list(v.weekdayCounts) { int(it) }
            v.overall.let {
                int(it.totalFlights); double(it.totalDistanceKm); int(it.totalDurationMinutes); int(it.uniqueAirlines); int(it.uniqueCountries)
                int(it.uniqueAirports)
            }
            v.airTotal.let { long(it.minutes); int(it.flights); int(it.estimatedFlights); int(it.withoutTime) }
        }
    }

    fun view(s: Source, flights: List<Flight>): StatsView {
        val r = In(s, flights)
        return with(s) {
            val year = int()
            if (int() != flights.size) throw IOException("other flights")
            StatsView(
                year = year,
                aircraft = ranked(this), airlines = ranked(this), routes = ranked(this), airports = ranked(this),
                registrations = ranked(this), countries = ranked(this),
                early = r.refs(), night = r.refs(), wideBody = r.refs(),
                busiestYear = opt { int() to int() }, topMonth = opt { int() to int() },
                delays = r.delays(), records = r.records(),
                seatPositions = ranked(this), classes = ranked(this), reasons = ranked(this), scopes = ranked(this), continents = ranked(this),
                spend = opt { spend(this) },
                delaysByAirline = r.groups(), delaysByRoute = r.groups(), delaysByDeparture = r.groups(),
                yearCounts = list { int() to int() },
                monthlyCounts = list { int() },
                weekdayCounts = list { int() },
                overall = OverallStats(int(), double(), int(), int(), int(), int()),
                airTotal = TimeStats.AirTotal(long(), int(), int(), int()),
            )
        }
    }

    /** A flight's facts as kept: its id, [FlightFacts.flightHash] and [FlightFacts.Derived]. */
    class Fact(val id: String, val flightHash: ByteArray, val derived: FlightFacts.Derived)

    /** The derived facts of [facts], each airport written once. */
    fun facts(s: Sink, facts: List<FlightFacts>) {
        val places = HashMap<Airport, Int>()
        fun place(a: Airport?) {
            if (a == null) return s.int(-1)
            val known = places[a]
            s.int(known ?: places.size)
            if (known == null) {
                places[a] = places.size
                airport(s, a)
            }
        }
        s.list(facts) { x ->
            string(x.flight.id)
            bytes(x.flightHash)
            val d = x.derived
            int(d.localHour); bool(d.wideBody); opt(d.airMinutes) { int(it) }; bool(d.airEstimated); opt(d.delayMinutes) { int(it) }
            bool(d.delayEstimated); bool(d.durationEstimated); opt(d.speedKmh) { double(it) }; bool(d.speedEstimated); opt(d.zones) { double(it) }
            place(d.dep); place(d.arr)
            string(d.scope); list(d.continents) { string(it) }; opt(d.depContinent) { string(it) }; opt(d.arrContinent) { string(it) }
            opt(d.typeName) { string(it) }; opt(d.emissions) { amount(this, it) }
        }
    }

    fun facts(s: Source): List<Fact> {
        val places = ArrayList<Airport>()
        fun place(): Airport? = when (val i = s.int()) {
            -1 -> null
            places.size -> airport(s).also { places += it }
            in places.indices -> places[i]
            else -> throw IOException("no such airport")
        }
        return s.list {
            Fact(
                string(), bytes(),
                FlightFacts.Derived(
                    localHour = int(), wideBody = bool(), airMinutes = opt { int() }, airEstimated = bool(), delayMinutes = opt { int() },
                    delayEstimated = bool(), durationEstimated = bool(), speedKmh = opt { double() }, speedEstimated = bool(), zones = opt { double() },
                    dep = place(), arr = place(),
                    scope = string(), continents = list { string() }, depContinent = opt { string() }, arrContinent = opt { string() },
                    typeName = opt { string() }, emissions = opt { amount(this) },
                ),
            )
        }
    }

    /** Flights as their place in [base], or whole when not among them. */
    private class Out(val s: Sink, base: List<Flight>) {
        private val index = IdentityHashMap<Flight, Int>(base.size * 2).apply { base.forEachIndexed { i, f -> putIfAbsent(f, i) } }

        fun ref(f: Flight) {
            val i = index[f]
            if (i != null) s.int(i) else {
                s.int(-1)
                flight(s, f)
            }
        }

        fun refs(list: List<Flight>) = s.list(list) { ref(it) }

        fun country(c: Passport.Country) {
            s.string(c.name); ref(c.first); s.string(c.iata); s.opt(c.continent) { string(it) }
        }

        fun aged(a: Passport.Aged) {
            s.string(a.type); s.int(a.months); ref(a.flight)
        }

        fun delays(d: TimeStats.Delays) = s.list(d.delays) { ref(it.flight); int(it.minutes); bool(it.estimated) }

        fun groups(list: List<TimeStats.DelayGroup>) = s.list(list) { string(it.label); delays(it.delays) }

        fun record(x: Records.FlightRecord?) = s.opt(x) { ref(it.flight); double(it.value); bool(it.estimated) }

        fun place(x: Records.AirportRecord?) = s.opt(x) { airport(this, it.airport); ref(it.flight) }

        fun records(x: Records.All) {
            record(x.longestDistance); record(x.shortestDistance); record(x.longestTime); record(x.shortestTime)
            record(x.fastest); record(x.slowest); place(x.northernmost); place(x.southernmost); record(x.mostTimeZones)
        }
    }

    private class In(val s: Source, val base: List<Flight>) {
        fun ref(): Flight = when (val i = s.int()) {
            -1 -> flight(s)
            in base.indices -> base[i]
            else -> throw IOException("no such flight")
        }

        fun refs(): List<Flight> = s.list { ref() }

        fun country() = Passport.Country(s.string(), ref(), s.string(), s.opt { string() })

        fun aged() = Passport.Aged(s.string(), s.int(), ref())

        fun delays() = TimeStats.Delays(s.list { TimeStats.Delay(ref(), int(), bool()) })

        fun groups() = s.list { TimeStats.DelayGroup(string(), delays()) }

        fun record() = s.opt { Records.FlightRecord(ref(), double(), bool()) }

        fun place() = s.opt { Records.AirportRecord(airport(this), ref()) }

        fun records() = Records.All(
            longestDistance = record(), shortestDistance = record(), longestTime = record(), shortestTime = record(),
            fastest = record(), slowest = record(), northernmost = place(), southernmost = place(), mostTimeZones = record(),
        )
    }

    private fun airport(s: Sink, a: Airport) = with(s) {
        string(a.iata); string(a.icao); string(a.name); string(a.city); string(a.country); double(a.lat); double(a.lon); string(a.tz)
        opt(a.tzOffset) { double(it) }; opt(a.validFrom) { long(it) }; opt(a.validTo) { long(it) }
    }

    private fun airport(s: Source) = with(s) {
        Airport(
            iata = string(), icao = string(), name = string(), city = string(), country = string(), lat = double(), lon = double(), tz = string(),
            tzOffset = opt { double() }, validFrom = opt { long() }, validTo = opt { long() },
        )
    }

    private fun ranked(s: Sink, list: List<Stats.Ranked>) = s.list(list) { string(it.label); int(it.count); double(it.distanceKm) }

    private fun ranked(s: Source): List<Stats.Ranked> = s.list { Stats.Ranked(string(), int(), double()) }

    private fun amount(s: Sink, x: Emissions.Amount) = with(s) {
        double(x.co2); double(x.ch4); double(x.n2o); double(x.withNonCo2); int(x.flights)
    }

    private fun amount(s: Source) = with(s) { Emissions.Amount(double(), double(), double(), double(), int()) }

    private fun spend(s: Sink, x: Money.Spend) = with(s) {
        list(x.byCurrency.entries) { string(it.key); double(it.value) }
        list(x.byPoints.entries) { string(it.key); double(it.value) }
        int(x.trips); string(x.target); opt(x.total) { double(it) }; opt(x.perTrip) { double(it) }; opt(x.perKm) { double(it) }
        list(x.unconverted) { string(it) }; bool(x.noCurrency); list(x.unvalued) { string(it) }; bool(x.converted)
    }

    // Sorted, as Money.spend keeps them: they are shown in this order.
    private fun spend(s: Source): Money.Spend = with(s) {
        fun map() = sortedMapOf<String, Double>().also { m -> repeat(count()) { m[string()] = double() } }
        fun set() = sortedSetOf<String>().also { m -> repeat(count()) { m += string() } }
        Money.Spend(
            byCurrency = map(), byPoints = map(), trips = int(), target = string(), total = opt { double() }, perTrip = opt { double() },
            perKm = opt { double() }, unconverted = set(), noCurrency = bool(), unvalued = set(), converted = bool(),
        )
    }
}
