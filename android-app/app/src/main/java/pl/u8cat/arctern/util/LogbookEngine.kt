package pl.u8cat.arctern.util

import pl.u8cat.arctern.data.Aircraft
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.LandTravel
import pl.u8cat.arctern.data.PaymentBook
import pl.u8cat.arctern.data.PaymentMethod
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.data.TaxiTimes
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale

/**
 * What the statistics and passports are worked out from: the flights taken ([flights]: past, not cancelled, in the order
 * the app lists them), their aircraft, the reference data ([refId] names it for the copy kept on the phone: the app's
 * build, which bundles it), the money settings, the codeshare setting, the land travels that have left by [now], and the
 * date format and locale the busiest day's label is written in.
 */
class LogbookInputs(
    val flights: List<Flight>,
    val aircraft: List<Aircraft>,
    val ref: ReferenceData?,
    val refId: String,
    val currency: String,
    val rates: ExchangeRates.History?,
    val payments: PaymentBook,
    val codeshare: Codeshare,
    val landTravels: List<LandTravel>,
    val now: Long,
    val dates: DateStyle,
    val locale: String,
) {
    /** The UTC day of [now]: the all-time and current year's passports are redone once a day (their stays run until now). */
    val day: Long get() = Math.floorDiv(now, DAY_MS)

    /** Whether these give the same statistics and passports as [o]: the same data and settings, on the same day. */
    fun sameAs(o: LogbookInputs): Boolean =
        same(flights, o.flights) && same(aircraft, o.aircraft) && ref === o.ref && refId == o.refId && currency == o.currency &&
            rates === o.rates && payments == o.payments && codeshare == o.codeshare && same(landTravels, o.landTravels) && day == o.day &&
            dates == o.dates && locale == o.locale

    private fun <T> same(a: List<T>, b: List<T>) = a === b || a == b

    private companion object {
        const val DAY_MS = 86_400_000L
    }
}

/**
 * What the cache keeps on the phone ([LogbookFiles]): each flight's [FlightFacts.Derived], and the finished passports and
 * Stats views, each found only by the fingerprint of everything it was worked out from.
 */
interface LogbookStore {
    /** A flight's kept facts: its passport year, the hash of its record ([FlightFacts.flightHash]) and what was derived. */
    class StoredFact(val year: Int, val flightHash: String, val derived: FlightFacts.Derived)

    /** The facts kept for [env] (the reference data and settings they were derived with), by flight id. */
    fun facts(env: String): Map<String, StoredFact>

    /** The passport of [year] (null: all time) kept with [print], if any. */
    fun book(year: Int?, print: String): Passport.Book?

    /** The Stats view of [year] (0: all years) kept with [print], if any. */
    fun view(year: Int, print: String): StatsView?
}

/**
 * The statistics' and passports' cache, updated incrementally (pure; [LogbookCache] runs it on the phone):
 * - Level 1: each flight's [FlightFacts], worked out again only for a flight that changed (or whose aircraft, payment
 *   settings or reference data did); on the phone by flight id and the hash of its record.
 * - Level 2: each year's Stats view and passport, built from that year's facts and redone only when one of them
 *   changed; a later year's passport only takes the new counts, first dates, countries seen and milestones.
 * - Level 3: all years' Stats and the all-time passport, from the years' (added up, joined, the records' tops) and from
 *   the facts where the order decides; the home airport again only for a book whose legs changed, the milestones once
 *   for all books, the map's middle only for a new set of routes.
 * Every book equals [Passport.Book.of] and every view [StatsView.of] worked out afresh from the same inputs.
 */
class LogbookEngine {
    /**
     * An update's outcome: every passport (null: all time) and Stats view (0: all years); the fingerprints of those to
     * write to the phone (new or changed); the facts to write, by passport year ([factsEnv]: what they depend on).
     */
    class Result(
        val inputs: LogbookInputs,
        val books: Map<Int?, Passport.Book>,
        val views: Map<Int, StatsView>,
        val bookPrints: Map<Int?, String>,
        val viewPrints: Map<Int, String>,
        val factsEnv: String,
        val facts: Map<Int, List<FlightFacts>>,
    )

    private class StatsEntry(val facts: List<FlightFacts>, val env: String, val view: StatsView)

    /** What a year's own part depends on besides its flights: the settings, its land travels, the day while it lasts. */
    private data class Own(val env: String, val land: List<LandTravel>, val day: Long?)

    /** A year's airlines' first flight dates and the countries reached: what later years take from it. */
    private class Summary(val firstDates: Map<String, Long>, val countries: Set<String>)

    private class BookEntry(val facts: List<FlightFacts>, val own: Own, val summary: Summary, val book: Passport.Book, val print: String)

    private data class MoneyEnv(val to: String, val rates: ExchangeRates.History?, val methods: List<PaymentMethod>)

    private var ref: ReferenceData? = null
    private var core: String? = null
    private var money: MoneyEnv? = null
    private var facts = HashMap<String, FlightFacts>()
    private var memo = PassportBuild.Memo(null)
    private var homes = HashMap<String, String?>()
    private var statsYears = HashMap<Int, StatsEntry>()
    private var statsAll: StatsEntry? = null
    private var books = HashMap<Int, BookEntry>()
    private var bookAll: BookEntry? = null
    private var milestones: Pair<List<FlightFacts>, List<Milestones.Milestone>>? = null
    private var storeRead = false

    /**
     * Brings the cache up to [inputs], reading what [store] kept when this engine has nothing yet; [check] is called
     * between steps (it throws to stop: nothing is changed then).
     */
    fun update(inputs: LogbookInputs, store: LogbookStore? = null, check: () -> Unit = {}): Result {
        val ref = inputs.ref
        val core = listOf(FORMAT, inputs.refId, ref != null, inputs.codeshare, inputs.locale).joinToString("|")
        val fresh = ref !== this.ref || core != this.core
        // A new reference data or setting: nothing kept in memory holds.
        val oldFacts = if (fresh) HashMap<String, FlightFacts>() else facts
        val memo = if (fresh) PassportBuild.Memo(ref) else this.memo
        val homesBefore = if (fresh) HashMap<String, String?>() else homes
        val statsYearsBefore = if (fresh) HashMap<Int, StatsEntry>() else statsYears
        val statsAllBefore = if (fresh) null else statsAll
        val booksBefore = if (fresh) HashMap<Int, BookEntry>() else books
        val bookAllBefore = if (fresh) null else bookAll
        val milestonesBefore = if (fresh) null else milestones

        // Level 1: the facts, worked out again only where a flight or what it depends on changed.
        val to = inputs.currency.uppercase(Locale.ROOT)
        val moneyEnv = MoneyEnv(to, inputs.rates, inputs.payments.methods)
        val moneyChanged = fresh || moneyEnv != money
        // What the phone kept, read once (and again for other settings).
        val stored = if ((fresh || !storeRead) && store != null) store.facts(core) else emptyMap<String, LogbookStore.StoredFact>()
        val planes = inputs.aircraft.associateBy { it.id }
        val taxi = ref?.taxiTimes ?: TaxiTimes()
        val nextFacts = HashMap<String, FlightFacts>(inputs.flights.size * 2)
        val derivedNow = HashSet<String>()
        val input = inputs.flights.map { f ->
            val old = oldFacts[f.id]?.takeIf { it.flight == f }
            val plane = f.aircraftId?.let { planes[it] }
            val x = if (old != null && old.aircraft == plane && (!moneyChanged || f.payments.isEmpty())) old else {
                val derived = old?.derived
                    ?: stored[f.id]?.takeIf { it.flightHash == FlightFacts.hex(FlightFacts.sha256(Backup.flightToJson(f).toString())) }?.derived
                    ?: FlightFacts.derive(f, ref, taxi).also { derivedNow += f.id }
                val payments = if (old != null && !moneyChanged) old.payments else FlightFacts.payments(f, to, inputs.rates, inputs.payments)
                FlightFacts(f, derived, plane, FlightFacts.age(f, plane, derived.typeName), payments, inputs.codeshare)
            }
            nextFacts[f.id] = x
            x
        }
        check()

        // Departure order, as Book.of sorts the flights (stably: equal times keep the app's order).
        val all = input.sortedBy { it.departureOrDate }
        val place = HashMap<String, Int>(all.size * 2).also { m -> all.forEachIndexed { i, x -> m[x.flight.id] = i } }
        val rank: (Flight) -> Int = { place[it.id] ?: Int.MAX_VALUE }

        // Stats: each year's view again only when its flights' facts changed; all years' when any did.
        val statsEnv = "$core|$to"
        val byStatsYear = LinkedHashMap<Int, MutableList<FlightFacts>>()
        for (x in input) byStatsYear.getOrPut(x.statsYear) { ArrayList() }.add(x)
        var contiguous = true
        run {
            val met = HashSet<Int>()
            var last: Int? = null
            for (x in input) if (x.statsYear != last) {
                if (!met.add(x.statsYear)) contiguous = false
                last = x.statsYear
            }
        }
        val statsYearsNext = HashMap<Int, StatsEntry>()
        val viewPrints = HashMap<Int, String>()
        for ((y, list) in byStatsYear) {
            check()
            val old = statsYearsBefore[y]
            statsYearsNext[y] = if (old != null && old.env == statsEnv && same(old.facts, list)) old else {
                val print = fingerprint("stats", y, statsEnv, list)
                val kept = store?.view(y, print)
                if (kept == null) viewPrints[y] = print
                StatsEntry(list, statsEnv, kept ?: StatsViews.year(y, list, ref, inputs.currency))
            }
        }
        val statsAllNext = statsAllBefore?.takeIf { it.env == statsEnv && same(it.facts, input) } ?: run {
            check()
            val print = fingerprint("stats", 0, statsEnv, input)
            val kept = store?.view(0, print)
            if (kept == null) viewPrints[0] = print
            StatsEntry(input, statsEnv, kept ?: StatsViews.all(input, byStatsYear.keys.map { statsYearsNext.getValue(it).view }, contiguous, rank, ref, inputs.currency))
        }

        // Passports, by the years of departure order.
        val env = "$statsEnv|${inputs.dates}"
        val byYear = LinkedHashMap<Int, MutableList<FlightFacts>>()
        for (x in all) byYear.getOrPut(x.year) { ArrayList() }.add(x)
        val years = byYear.keys.sorted()
        val since = all.firstOrNull()?.flight?.flightDate
        val landByYear = inputs.landTravels.groupBy { Passport.year(it.travelDate) }
        // The milestones of all flights, once; a year takes its own from them where they are the same (milestoneYears).
        val allMilestones = milestonesBefore?.takeIf { same(it.first, all) }?.second
            ?: Milestones.of(all.map { it.flight }, ref, inputs.codeshare)
        val milestonesByYear = allMilestones.groupBy { Passport.year(it.flight.flightDate) }
        val shortcut = milestoneYears(all, years, byYear)
        check()
        val homesNext = HashMap<String, String?>()
        fun home(year: Int?, taken: List<FlightFacts>, land: List<LandTravel>, current: Boolean): String? {
            val key = homeKey(year, taken, land, if (current) inputs.day else null)
            if (key in homesNext) return homesNext[key]
            val home = if (key in homesBefore) homesBefore[key] else Passport.home(taken.map { it.flight }, ref, year, inputs.now, land)
            homesNext[key] = home
            return home
        }
        val booksNext = HashMap<Int, BookEntry>()
        val bookPrints = HashMap<Int?, String>()
        val factYears = HashMap<Int, List<FlightFacts>>()
        var upTo = 0
        val firstDates = HashMap<String, Long>()
        val seen = HashSet<String>()
        for (y in years) {
            check()
            val taken = byYear.getValue(y)
            val land = landByYear[y].orEmpty()
            val current = yearStart(y + 1) > inputs.now
            val own = Own(env, land, if (current) inputs.day else null)
            val old = booksBefore[y]?.takeIf { same(it.facts, taken) }
            val summary = old?.summary ?: summary(taken)
            upTo += taken.size
            for ((name, date) in summary.firstDates) firstDates.merge(name, date, ::minOf)
            // Everything the book is worked out from, its flights up to the year's end among them: unchanged, it is too.
            val print = bookPrint(y.toString(), env, all.filter { it.year <= y }, land, own.day, since)
            val next = if (old != null && old.own == own && old.print == print) old.book else {
                val ms = if (y in shortcut) milestonesByYear[y].orEmpty()
                else Milestones.of(all.filter { it.year <= y }.map { it.flight }, ref, inputs.codeshare).filter { Passport.year(it.flight.flightDate) == y }
                val cross = PassportBuild.Cross(upTo, { firstDates[it] }, seen, since, ms)
                // Its own flights the same: only what it takes from earlier years is new. Written again either way, so the
                // copy on the phone holds for the new fingerprint.
                val patched = if (old != null && old.own == own) PassportBuild.patch(old.book, cross) else null
                bookPrints[y] = print
                patched ?: store?.book(y, print)?.also { bookPrints.remove(y) }
                    ?: PassportBuild.book(y, taken, cross, home(y, taken, land, current), ref, inputs.currency, memo)
            }
            booksNext[y] = BookEntry(taken, own, summary, next, print)
            seen.addAll(summary.countries)
            // The year's facts go to the phone when any changed, or when they were kept for other flights.
            val kept = stored.values.count { it.year == y }
            if (booksBefore[y]?.facts?.let { same(it, taken) } != true && (taken.any { it.flight.id in derivedNow } || kept != taken.size || stored.isEmpty())) {
                factYears[y] = taken
            }
        }
        check()
        val allOwn = Own(env, inputs.landTravels, inputs.day)
        val bookAllNext = bookAllBefore?.takeIf { it.own == allOwn && same(it.facts, all) } ?: run {
            val print = bookPrint("all", env, all, inputs.landTravels, inputs.day, since)
            val kept = store?.book(null, print)
            val book = kept ?: PassportBuild.book(
                null, all, PassportBuild.Cross(all.size, { firstDates[it] }, emptySet(), since, allMilestones),
                home(null, all, inputs.landTravels, current = true), ref, inputs.currency, memo,
                merged = merged(years, byYear, booksNext, rank),
            )
            if (kept == null) bookPrints[null] = print
            BookEntry(all, allOwn, Summary(emptyMap(), emptySet()), book, print)
        }
        check()

        // Nothing was changed until here: a stopped update leaves the cache as it was.
        this.ref = ref
        this.core = core
        this.money = moneyEnv
        this.facts = nextFacts
        this.memo = memo
        this.homes = homesNext.also { h -> homesBefore.forEach { (k, v) -> if (k !in h && h.size < 64) h[k] = v } }
        this.statsYears = statsYearsNext
        this.statsAll = statsAllNext
        this.books = booksNext
        this.bookAll = bookAllNext
        this.milestones = all to allMilestones
        this.storeRead = this.storeRead || store != null
        val bookMap = LinkedHashMap<Int?, Passport.Book>().apply {
            put(null, bookAllNext.book)
            years.forEach { put(it, booksNext.getValue(it).book) }
        }
        val viewMap = LinkedHashMap<Int, StatsView>().apply {
            put(0, statsAllNext.view)
            byStatsYear.keys.forEach { put(it, statsYearsNext.getValue(it).view) }
        }
        return Result(inputs, bookMap, viewMap, bookPrints, viewPrints, core, factYears)
    }

    /** The all-time passport's sums from the years' books: each what Book.of adds up over all the flights. */
    private fun merged(years: List<Int>, byYear: Map<Int, List<FlightFacts>>, books: Map<Int, BookEntry>, rank: (Flight) -> Int): PassportBuild.Merged {
        val range = if (years.isEmpty()) emptyList() else (years.first()..years.last()).toList()
        val days = LinkedHashMap<Int, Int>()
        years.forEach { y -> books.getValue(y).book.days.forEach { (d, n) -> days[d] = (days[d] ?: 0) + n } }
        return PassportBuild.Merged(
            airMinutes = years.sumOf { books.getValue(it).book.airMinutes },
            // A year's CO₂ is its book's: the same flights, added up in the same order.
            emissionsOverTime = range.map { y -> y to (books[y]?.book?.emissions?.co2 ?: Emissions.NONE.co2) },
            flightsOverTime = range.map { y -> y to (byYear[y]?.size ?: 0) },
            days = days,
            records = LogbookFolds.mergeRecords(years.map { books.getValue(it).book.records }, rank),
        )
    }

    /** A year's airlines' first flight dates (as Book.of's over the flights up to a year) and its countries reached. */
    private fun summary(taken: List<FlightFacts>): Summary {
        val first = HashMap<String, Long>()
        val countries = HashSet<String>()
        for (x in taken) {
            if (x.airline.isNotEmpty()) first.merge(x.airline, x.flight.flightDate, ::minOf)
            if (x.flight.departureCountry.isNotBlank()) countries += x.flight.departureCountry
            if (x.flight.arrivalCountry.isNotBlank()) countries += x.flight.arrivalCountry
        }
        return Summary(first, countries)
    }

    /**
     * The years whose milestones are those of all flights ([all], in departure order) on their own flights: those whose
     * flights up to the year's end come first ([Milestones.of] of them then runs as over all, up to there), with no
     * airport of theirs known only by its ICAO code that a later flight gives an IATA code ([Stats.AirportNames] of them
     * names every airport as all flights' does). For the others, the milestones are worked out from their flights.
     */
    private fun milestoneYears(all: List<FlightFacts>, years: List<Int>, byYear: Map<Int, List<FlightFacts>>): Set<Int> {
        if (all.isEmpty()) return emptySet()
        val lastAt = HashMap<Int, Int>()
        val firstAt = HashMap<Int, Int>()
        all.forEachIndexed { i, x ->
            lastAt[x.year] = i
            firstAt.putIfAbsent(x.year, i)
        }
        val firstAfter = IntArray(years.size + 1).also { a ->
            a[years.size] = Int.MAX_VALUE
            for (k in years.indices.reversed()) a[k] = minOf(a[k + 1], firstAt.getValue(years[k]))
        }
        // Where each such year's flights end in departure order.
        val ends = HashMap<Int, Int>()
        var lastBefore = -1
        var count = 0
        years.forEachIndexed { k, y ->
            lastBefore = maxOf(lastBefore, lastAt.getValue(y))
            count += byYear.getValue(y).size
            if (lastBefore < firstAfter[k + 1]) ends[count] = y
        }
        // As Stats.AirportNames: an ICAO code takes the IATA code the first flight with both gives it.
        fun norm(code: String) = code.trim().uppercase(Locale.ROOT)
        val iataOf = HashMap<String, String>()
        val used = HashSet<String>()
        val pending = HashMap<Int, Set<String>>()
        all.forEachIndexed { i, x ->
            val f = x.flight
            for ((iata, icao) in listOf(f.departureIata to f.departureIcao, f.arrivalIata to f.arrivalIcao)) {
                val code = norm(iata)
                if (code.length == 3) {
                    if (icao.isNotBlank()) iataOf.putIfAbsent(norm(icao), code)
                } else used += norm(icao).ifEmpty { code }
            }
            ends[i + 1]?.let { y -> pending[y] = used.filterTo(HashSet()) { it !in iataOf } }
        }
        return pending.filter { (_, codes) -> codes.none { it in iataOf } }.keys
    }

    /** What a book's home airport is worked out from ([Passport.home]): its legs' airports and times, its year and day. */
    private fun homeKey(year: Int?, taken: List<FlightFacts>, land: List<LandTravel>, day: Long?): String {
        val md = MessageDigest.getInstance("SHA-256")
        fun put(s: String) = md.update(s.toByteArray(Charsets.UTF_8))
        put("$year|$day|")
        for (x in taken) {
            val f = x.flight
            put("${f.departureIata}|${f.departureIcao}|${f.arrivalIata}|${f.arrivalIcao}|${x.departureOrDate}|${f.actualArrUtc}|${f.landingUtc}|${f.arrUtc}|${f.durationMinutes}\n")
        }
        for (t in land) put("$t\n")
        return FlightFacts.hex(md.digest())
    }

    private fun bookPrint(key: String, env: String, facts: List<FlightFacts>, land: List<LandTravel>, day: Long?, since: Long?) =
        fingerprint("passport", key, "$env|$land|$day|$since", facts)

    /** The fingerprint of a book or view: everything it is worked out from, the flights by their facts' digests. */
    private fun fingerprint(kind: String, key: Any, env: String, facts: List<FlightFacts>): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update("$FORMAT|$kind|$key|$env|".toByteArray(Charsets.UTF_8))
        for (x in facts) md.update(x.digest)
        return FlightFacts.hex(md.digest())
    }

    private fun same(a: List<FlightFacts>, b: List<FlightFacts>): Boolean = a.size == b.size && a.indices.all { a[it] === b[it] }

    private fun yearStart(year: Int): Long = LocalDate.of(year, 1, 1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    companion object {
        /** The layout of what is kept: a new one makes the kept facts and views of no use. */
        const val FORMAT = 1
    }
}
