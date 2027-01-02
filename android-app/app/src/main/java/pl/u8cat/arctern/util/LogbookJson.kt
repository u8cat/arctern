package pl.u8cat.arctern.util

import org.json.JSONArray
import org.json.JSONObject
import pl.u8cat.arctern.data.Airport
import pl.u8cat.arctern.data.Flight

/**
 * The cache's files ([LogbookFiles]) as JSON: a passport, a Stats view, a flight's derived facts. Every field, so what is
 * read equals what was written: each flight once (as a backup writes it) and referred to by its place in the list,
 * numbers with fractions as text (exactly, whatever the JSON library makes of numbers), no value left out but nulls.
 */
internal object LogbookJson {
    fun book(b: Passport.Book): JSONObject {
        val w = Out()
        val o = JSONObject()
        o.putIfKnown("year", b.year)
        o.put("flights", w.flights(b.flights))
        o.put("number", b.number)
        o.put("km", d(b.km))
        o.put("airMinutes", b.airMinutes)
        o.put("airlines", arr(b.airlines) { a ->
            JSONObject().put("name", a.name).put("flights", a.flights).put("firstYear", a.firstYear).put("lastYear", a.lastYear)
                .put("sample", w.flight(a.sample)).put("firstDate", a.firstDate)
        })
        o.put("airports", arr(b.airports) { JSONObject().put("code", it.code).put("city", it.city).put("flights", it.flights) })
        o.put("countries", arr(b.countries) { country(it, w) })
        o.put("newCountries", arr(b.newCountries) { country(it, w) })
        o.put("continents", arr(b.continents) { c ->
            JSONObject().put("code", c.code).put("name", c.name).put("total", c.total).put("countries", arr(c.countries) { country(it, w) })
        })
        o.putIfKnown("home", b.home)
        o.putIfKnown("mostFlown", b.mostFlown)
        o.putIfKnown("since", b.since)
        o.put("routes", arr(b.routes) { r ->
            JSONObject().put("depLat", d(r.depLat)).put("depLon", d(r.depLon)).put("arrLat", d(r.arrLat)).put("arrLon", d(r.arrLon)).put("flown", r.flown)
        })
        b.north?.let { o.put("north", airport(it)) }
        b.south?.let { o.put("south", airport(it)) }
        o.put("mapMiddle", d(b.mapMiddle))
        o.put("types", arr(b.types) { JSONObject().put("name", it.name).put("flights", it.flights).put("minutes", it.minutes) })
        o.put("makers", arr(b.makers) { JSONArray().put(it.first).put(it.second) })
        b.tail?.let { t -> o.put("tail", JSONObject().put("registration", t.registration).put("type", t.type).put("flights", w.flights(t.flights))) }
        b.oldest?.let { o.put("oldest", aged(it, w)) }
        b.newest?.let { o.put("newest", aged(it, w)) }
        o.putIfKnown("favoriteSeat", b.favoriteSeat)
        o.put("favoriteSeatTimes", b.favoriteSeatTimes)
        o.put("positions", ranked(b.positions))
        o.put("cabins", ranked(b.cabins))
        o.put("withoutSeat", b.withoutSeat)
        o.put("delays", delays(b.delays, w))
        o.put("punctual", groups(b.punctual, w))
        b.spending?.let { s ->
            o.put("spending", JSONObject().put("spend", spend(s.spend)).put("trips", s.trips).put("flights", s.flights)
                .put("overTime", arr(s.overTime) { JSONArray().put(it.first).put(d(it.second)) })
                .put("byCabin", arr(s.byCabin) { JSONArray().put(it.first).put(d(it.second)) })
                .apply { s.most?.let { (trip, cost) -> put("most", JSONObject().put("flights", w.flights(trip)).put("cost", d(cost))) } })
        }
        o.put("emissions", amount(b.emissions))
        o.put("emissionsOverTime", arr(b.emissionsOverTime) { JSONArray().put(it.first).put(d(it.second)) })
        o.put("emissionsByCabin", arr(b.emissionsByCabin) { JSONArray().put(it.first).put(d(it.second)) })
        b.mostEmissions?.let { (f, co2) -> o.put("mostEmissions", JSONObject().put("flight", w.flight(f)).put("co2", d(co2))) }
        o.put("records", records(b.records, w))
        b.farthest?.let { (a, km) -> o.put("farthest", JSONObject().put("airport", airport(a)).put("km", d(km))) }
        o.put("days", arr(b.days.entries.toList()) { JSONArray().put(it.key).put(it.value) })
        o.put("flightsOverTime", arr(b.flightsOverTime) { JSONArray().put(it.first).put(it.second) })
        b.busiestMonth?.let { o.put("busiestMonth", JSONObject().put("label", it.label).put("flights", it.flights)) }
        b.busiestDay?.let { o.put("busiestDay", JSONObject().put("label", it.label).put("flights", it.flights)) }
        b.longestGap?.let { (a, c) -> o.put("longestGap", JSONArray().put(w.flight(a)).put(w.flight(c))) }
        o.put("milestones", arr(b.milestones) { m -> JSONObject().put("flight", w.flight(m.flight)).put("kind", m.kind.name).put("text", m.text) })
        o.put("flightTable", w.table)
        return o
    }

    fun book(o: JSONObject): Passport.Book {
        val r = In(o.getJSONArray("flightTable"))
        return Passport.Book(
            year = o.intOrNull("year"),
            flights = r.flights(o.getJSONArray("flights")),
            number = o.getInt("number"),
            km = o.num("km"),
            airMinutes = o.getLong("airMinutes"),
            airlines = o.getJSONArray("airlines").objects().map {
                Passport.AirlineCount(it.getString("name"), it.getInt("flights"), it.getInt("firstYear"), it.getInt("lastYear"), r.flight(it.getInt("sample")), it.getLong("firstDate"))
            },
            airports = o.getJSONArray("airports").objects().map { Passport.AirportCount(it.getString("code"), it.getString("city"), it.getInt("flights")) },
            countries = o.getJSONArray("countries").objects().map { country(it, r) },
            newCountries = o.getJSONArray("newCountries").objects().map { country(it, r) },
            continents = o.getJSONArray("continents").objects().map { c ->
                Passport.Continent(c.getString("code"), c.getString("name"), c.getInt("total"), c.getJSONArray("countries").objects().map { country(it, r) })
            },
            home = o.stringOrNull("home"),
            mostFlown = o.stringOrNull("mostFlown"),
            since = o.longOrNull("since"),
            routes = o.getJSONArray("routes").objects().map { Passport.Route(it.num("depLat"), it.num("depLon"), it.num("arrLat"), it.num("arrLon"), it.getInt("flown")) },
            north = o.optJSONObject("north")?.let { airport(it) },
            south = o.optJSONObject("south")?.let { airport(it) },
            mapMiddle = o.num("mapMiddle"),
            types = o.getJSONArray("types").objects().map { Passport.TypeCount(it.getString("name"), it.getInt("flights"), it.getLong("minutes")) },
            makers = o.getJSONArray("makers").arrays().map { it.getString(0) to it.getInt(1) },
            tail = o.optJSONObject("tail")?.let { Passport.Tail(it.getString("registration"), it.getString("type"), r.flights(it.getJSONArray("flights"))) },
            oldest = o.optJSONObject("oldest")?.let { aged(it, r) },
            newest = o.optJSONObject("newest")?.let { aged(it, r) },
            favoriteSeat = o.stringOrNull("favoriteSeat"),
            favoriteSeatTimes = o.getInt("favoriteSeatTimes"),
            positions = ranked(o.getJSONArray("positions")),
            cabins = ranked(o.getJSONArray("cabins")),
            withoutSeat = o.getInt("withoutSeat"),
            delays = delays(o.getJSONArray("delays"), r),
            punctual = groups(o.getJSONArray("punctual"), r),
            spending = o.optJSONObject("spending")?.let { s ->
                Passport.Spending(
                    spend = spend(s.getJSONObject("spend")),
                    trips = s.getInt("trips"),
                    flights = s.getInt("flights"),
                    overTime = s.getJSONArray("overTime").arrays().map { it.getInt(0) to it.getString(1).toDouble() },
                    byCabin = s.getJSONArray("byCabin").arrays().map { it.getString(0) to it.getString(1).toDouble() },
                    most = s.optJSONObject("most")?.let { r.flights(it.getJSONArray("flights")) to it.num("cost") },
                )
            },
            emissions = amount(o.getJSONObject("emissions")),
            emissionsOverTime = o.getJSONArray("emissionsOverTime").arrays().map { it.getInt(0) to it.getString(1).toDouble() },
            emissionsByCabin = o.getJSONArray("emissionsByCabin").arrays().map { it.getString(0) to it.getString(1).toDouble() },
            mostEmissions = o.optJSONObject("mostEmissions")?.let { r.flight(it.getInt("flight")) to it.num("co2") },
            records = records(o.getJSONObject("records"), r),
            farthest = o.optJSONObject("farthest")?.let { airport(it.getJSONObject("airport")) to it.num("km") },
            days = LinkedHashMap<Int, Int>().apply { o.getJSONArray("days").arrays().forEach { put(it.getInt(0), it.getInt(1)) } },
            flightsOverTime = o.getJSONArray("flightsOverTime").arrays().map { it.getInt(0) to it.getInt(1) },
            busiestMonth = o.optJSONObject("busiestMonth")?.let { Passport.Busiest(it.getString("label"), it.getInt("flights")) },
            busiestDay = o.optJSONObject("busiestDay")?.let { Passport.Busiest(it.getString("label"), it.getInt("flights")) },
            longestGap = o.optJSONArray("longestGap")?.let { r.flight(it.getInt(0)) to r.flight(it.getInt(1)) },
            milestones = o.getJSONArray("milestones").objects().map {
                Milestones.Milestone(r.flight(it.getInt("flight")), Milestones.Kind.valueOf(it.getString("kind")), it.getString("text"))
            },
        )
    }

    fun view(v: StatsView): JSONObject {
        val w = Out()
        val o = JSONObject()
        o.put("year", v.year)
        o.put("aircraft", ranked(v.aircraft))
        o.put("airlines", ranked(v.airlines))
        o.put("routes", ranked(v.routes))
        o.put("airports", ranked(v.airports))
        o.put("registrations", ranked(v.registrations))
        o.put("countries", ranked(v.countries))
        o.put("early", w.flights(v.early))
        o.put("night", w.flights(v.night))
        o.put("wideBody", w.flights(v.wideBody))
        v.busiestYear?.let { o.put("busiestYear", JSONArray().put(it.first).put(it.second)) }
        v.topMonth?.let { o.put("topMonth", JSONArray().put(it.first).put(it.second)) }
        o.put("delays", delays(v.delays, w))
        o.put("records", records(v.records, w))
        o.put("seatPositions", ranked(v.seatPositions))
        o.put("classes", ranked(v.classes))
        o.put("reasons", ranked(v.reasons))
        o.put("scopes", ranked(v.scopes))
        o.put("continents", ranked(v.continents))
        v.spend?.let { o.put("spend", spend(it)) }
        o.put("delaysByAirline", groups(v.delaysByAirline, w))
        o.put("delaysByRoute", groups(v.delaysByRoute, w))
        o.put("delaysByDeparture", groups(v.delaysByDeparture, w))
        o.put("yearCounts", arr(v.yearCounts) { JSONArray().put(it.first).put(it.second) })
        o.put("monthlyCounts", JSONArray().apply { v.monthlyCounts.forEach { put(it) } })
        o.put("weekdayCounts", JSONArray().apply { v.weekdayCounts.forEach { put(it) } })
        v.overall.let {
            o.put("overall", JSONObject().put("totalFlights", it.totalFlights).put("totalDistanceKm", d(it.totalDistanceKm))
                .put("totalDurationMinutes", it.totalDurationMinutes).put("uniqueAirlines", it.uniqueAirlines)
                .put("uniqueCountries", it.uniqueCountries).put("uniqueAirports", it.uniqueAirports))
        }
        v.airTotal.let {
            o.put("airTotal", JSONObject().put("minutes", it.minutes).put("flights", it.flights).put("estimatedFlights", it.estimatedFlights)
                .put("withoutTime", it.withoutTime))
        }
        o.put("flightTable", w.table)
        return o
    }

    fun view(o: JSONObject): StatsView {
        val r = In(o.getJSONArray("flightTable"))
        fun pair(key: String) = o.optJSONArray(key)?.let { it.getInt(0) to it.getInt(1) }
        fun ints(key: String) = o.getJSONArray(key).let { a -> (0 until a.length()).map { a.getInt(it) } }
        return StatsView(
            year = o.getInt("year"),
            aircraft = ranked(o.getJSONArray("aircraft")),
            airlines = ranked(o.getJSONArray("airlines")),
            routes = ranked(o.getJSONArray("routes")),
            airports = ranked(o.getJSONArray("airports")),
            registrations = ranked(o.getJSONArray("registrations")),
            countries = ranked(o.getJSONArray("countries")),
            early = r.flights(o.getJSONArray("early")),
            night = r.flights(o.getJSONArray("night")),
            wideBody = r.flights(o.getJSONArray("wideBody")),
            busiestYear = pair("busiestYear"),
            topMonth = pair("topMonth"),
            delays = delays(o.getJSONArray("delays"), r),
            records = records(o.getJSONObject("records"), r),
            seatPositions = ranked(o.getJSONArray("seatPositions")),
            classes = ranked(o.getJSONArray("classes")),
            reasons = ranked(o.getJSONArray("reasons")),
            scopes = ranked(o.getJSONArray("scopes")),
            continents = ranked(o.getJSONArray("continents")),
            spend = o.optJSONObject("spend")?.let { spend(it) },
            delaysByAirline = groups(o.getJSONArray("delaysByAirline"), r),
            delaysByRoute = groups(o.getJSONArray("delaysByRoute"), r),
            delaysByDeparture = groups(o.getJSONArray("delaysByDeparture"), r),
            yearCounts = o.getJSONArray("yearCounts").arrays().map { it.getInt(0) to it.getInt(1) },
            monthlyCounts = ints("monthlyCounts"),
            weekdayCounts = ints("weekdayCounts"),
            overall = o.getJSONObject("overall").let {
                OverallStats(it.getInt("totalFlights"), it.num("totalDistanceKm"), it.getInt("totalDurationMinutes"), it.getInt("uniqueAirlines"),
                    it.getInt("uniqueCountries"), it.getInt("uniqueAirports"))
            },
            airTotal = o.getJSONObject("airTotal").let {
                TimeStats.AirTotal(it.getLong("minutes"), it.getInt("flights"), it.getInt("estimatedFlights"), it.getInt("withoutTime"))
            },
        )
    }

    fun derived(x: FlightFacts.Derived): JSONObject = JSONObject().apply {
        put("localHour", x.localHour)
        put("wideBody", x.wideBody)
        putIfKnown("airMinutes", x.airMinutes)
        put("airEstimated", x.airEstimated)
        putIfKnown("delayMinutes", x.delayMinutes)
        put("delayEstimated", x.delayEstimated)
        put("durationEstimated", x.durationEstimated)
        x.speedKmh?.let { put("speedKmh", d(it)) }
        put("speedEstimated", x.speedEstimated)
        x.zones?.let { put("zones", d(it)) }
        x.dep?.let { put("dep", airport(it)) }
        x.arr?.let { put("arr", airport(it)) }
        put("scope", x.scope)
        put("continents", JSONArray().apply { x.continents.forEach { put(it) } })
        putIfKnown("depContinent", x.depContinent)
        putIfKnown("arrContinent", x.arrContinent)
        putIfKnown("typeName", x.typeName)
        x.emissions?.let { put("emissions", amount(it)) }
    }

    fun derived(o: JSONObject): FlightFacts.Derived = FlightFacts.Derived(
        localHour = o.getInt("localHour"),
        wideBody = o.getBoolean("wideBody"),
        airMinutes = o.intOrNull("airMinutes"),
        airEstimated = o.getBoolean("airEstimated"),
        delayMinutes = o.intOrNull("delayMinutes"),
        delayEstimated = o.getBoolean("delayEstimated"),
        durationEstimated = o.getBoolean("durationEstimated"),
        speedKmh = o.numOrNull("speedKmh"),
        speedEstimated = o.getBoolean("speedEstimated"),
        zones = o.numOrNull("zones"),
        dep = o.optJSONObject("dep")?.let { airport(it) },
        arr = o.optJSONObject("arr")?.let { airport(it) },
        scope = o.getString("scope"),
        continents = o.getJSONArray("continents").let { a -> (0 until a.length()).map { a.getString(it) } },
        depContinent = o.stringOrNull("depContinent"),
        arrContinent = o.stringOrNull("arrContinent"),
        typeName = o.stringOrNull("typeName"),
        emissions = o.optJSONObject("emissions")?.let { amount(it) },
    )

    /** The flights a file refers to, each written once. */
    private class Out {
        val table = JSONArray()
        private val index = HashMap<Flight, Int>()

        fun flight(f: Flight): Int = index.getOrPut(f) { table.put(Backup.flightToJson(f)); table.length() - 1 }

        fun flights(list: List<Flight>): JSONArray = JSONArray().apply { list.forEach { put(flight(it)) } }
    }

    private class In(table: JSONArray) {
        private val flights = (0 until table.length()).map { Backup.flightFromJson(table.getJSONObject(it)) }

        fun flight(i: Int): Flight = flights[i]

        fun flights(a: JSONArray): List<Flight> = (0 until a.length()).map { flights[a.getInt(it)] }
    }

    /** A number with a fraction, as text: read back exactly, and NaN and −0 too. */
    private fun d(x: Double): String = x.toString()

    private fun JSONObject.num(key: String): Double = getString(key).toDouble()

    private fun JSONObject.numOrNull(key: String): Double? = if (has(key) && !isNull(key)) getString(key).toDouble() else null

    private fun JSONObject.intOrNull(key: String): Int? = if (has(key) && !isNull(key)) getInt(key) else null

    private fun JSONObject.longOrNull(key: String): Long? = if (has(key) && !isNull(key)) getLong(key) else null

    private fun JSONObject.stringOrNull(key: String): String? = if (has(key) && !isNull(key)) getString(key) else null

    /** Puts [value] unless it is null. */
    private fun JSONObject.putIfKnown(key: String, value: Any?) {
        if (value != null) put(key, value)
    }

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }

    private fun JSONArray.arrays(): List<JSONArray> = (0 until length()).map { getJSONArray(it) }

    private fun <T> arr(list: List<T>, one: (T) -> Any): JSONArray = JSONArray().apply { list.forEach { put(one(it)) } }

    private fun airport(a: Airport): JSONObject = JSONObject().put("iata", a.iata).put("icao", a.icao).put("name", a.name).put("city", a.city)
        .put("country", a.country).put("lat", d(a.lat)).put("lon", d(a.lon)).put("tz", a.tz).apply {
            a.tzOffset?.let { put("tzOffset", d(it)) }
            a.validFrom?.let { put("validFrom", it) }
            a.validTo?.let { put("validTo", it) }
        }

    private fun airport(o: JSONObject): Airport = Airport(
        iata = o.getString("iata"), icao = o.getString("icao"), name = o.getString("name"), city = o.getString("city"),
        country = o.getString("country"), lat = o.num("lat"), lon = o.num("lon"), tz = o.getString("tz"), tzOffset = o.numOrNull("tzOffset"),
        validFrom = o.longOrNull("validFrom"), validTo = o.longOrNull("validTo"),
    )

    private fun country(c: Passport.Country, w: Out): JSONObject =
        JSONObject().put("name", c.name).put("first", w.flight(c.first)).put("iata", c.iata).apply { c.continent?.let { put("continent", it) } }

    private fun country(o: JSONObject, r: In) = Passport.Country(o.getString("name"), r.flight(o.getInt("first")), o.getString("iata"), o.stringOrNull("continent"))

    private fun aged(a: Passport.Aged, w: Out): JSONObject = JSONObject().put("type", a.type).put("months", a.months).put("flight", w.flight(a.flight))

    private fun aged(o: JSONObject, r: In) = Passport.Aged(o.getString("type"), o.getInt("months"), r.flight(o.getInt("flight")))

    private fun ranked(list: List<Stats.Ranked>): JSONArray = arr(list) { JSONObject().put("label", it.label).put("count", it.count).put("km", d(it.distanceKm)) }

    private fun ranked(a: JSONArray): List<Stats.Ranked> = a.objects().map { Stats.Ranked(it.getString("label"), it.getInt("count"), it.num("km")) }

    private fun delays(d: TimeStats.Delays, w: Out): JSONArray =
        arr(d.delays) { JSONObject().put("flight", w.flight(it.flight)).put("minutes", it.minutes).put("estimated", it.estimated) }

    private fun delays(a: JSONArray, r: In) =
        TimeStats.Delays(a.objects().map { TimeStats.Delay(r.flight(it.getInt("flight")), it.getInt("minutes"), it.getBoolean("estimated")) })

    private fun groups(list: List<TimeStats.DelayGroup>, w: Out): JSONArray = arr(list) { JSONObject().put("label", it.label).put("delays", delays(it.delays, w)) }

    private fun groups(a: JSONArray, r: In) = a.objects().map { TimeStats.DelayGroup(it.getString("label"), delays(it.getJSONArray("delays"), r)) }

    private fun amount(x: Emissions.Amount): JSONObject =
        JSONObject().put("co2", d(x.co2)).put("ch4", d(x.ch4)).put("n2o", d(x.n2o)).put("withNonCo2", d(x.withNonCo2)).put("flights", x.flights)

    private fun amount(o: JSONObject) = Emissions.Amount(o.num("co2"), o.num("ch4"), o.num("n2o"), o.num("withNonCo2"), o.getInt("flights"))

    private fun pairs(map: Map<String, Double>): JSONArray = arr(map.entries.toList()) { JSONArray().put(it.key).put(d(it.value)) }

    private fun texts(set: Set<String>): JSONArray = JSONArray().apply { set.forEach { put(it) } }

    private fun spend(s: Money.Spend): JSONObject = JSONObject().put("byCurrency", pairs(s.byCurrency)).put("byPoints", pairs(s.byPoints))
        .put("trips", s.trips).put("target", s.target).put("unconverted", texts(s.unconverted)).put("noCurrency", s.noCurrency)
        .put("unvalued", texts(s.unvalued)).put("converted", s.converted).apply {
            s.total?.let { put("total", d(it)) }
            s.perTrip?.let { put("perTrip", d(it)) }
            s.perKm?.let { put("perKm", d(it)) }
        }

    // Sorted, as Money.spend keeps them: they are shown in this order.
    private fun spend(o: JSONObject): Money.Spend {
        fun map(key: String) = sortedMapOf<String, Double>().apply { o.getJSONArray(key).arrays().forEach { put(it.getString(0), it.getString(1).toDouble()) } }
        fun set(key: String) = sortedSetOf<String>().apply { o.getJSONArray(key).let { a -> (0 until a.length()).forEach { add(a.getString(it)) } } }
        return Money.Spend(
            byCurrency = map("byCurrency"),
            byPoints = map("byPoints"),
            trips = o.getInt("trips"),
            target = o.getString("target"),
            total = o.numOrNull("total"),
            perTrip = o.numOrNull("perTrip"),
            perKm = o.numOrNull("perKm"),
            unconverted = set("unconverted"),
            noCurrency = o.getBoolean("noCurrency"),
            unvalued = set("unvalued"),
            converted = o.getBoolean("converted"),
        )
    }

    private fun flightRecord(x: Records.FlightRecord?, w: Out): Any = x?.let {
        JSONObject().put("flight", w.flight(it.flight)).put("value", d(it.value)).put("estimated", it.estimated)
    } ?: JSONObject.NULL

    private fun flightRecord(o: JSONObject, key: String, r: In): Records.FlightRecord? =
        o.optJSONObject(key)?.let { Records.FlightRecord(r.flight(it.getInt("flight")), it.num("value"), it.getBoolean("estimated")) }

    private fun airportRecord(x: Records.AirportRecord?, w: Out): Any = x?.let {
        JSONObject().put("airport", airport(it.airport)).put("flight", w.flight(it.flight))
    } ?: JSONObject.NULL

    private fun airportRecord(o: JSONObject, key: String, r: In): Records.AirportRecord? =
        o.optJSONObject(key)?.let { Records.AirportRecord(airport(it.getJSONObject("airport")), r.flight(it.getInt("flight"))) }

    private fun records(x: Records.All, w: Out): JSONObject = JSONObject()
        .put("longestDistance", flightRecord(x.longestDistance, w)).put("shortestDistance", flightRecord(x.shortestDistance, w))
        .put("longestTime", flightRecord(x.longestTime, w)).put("shortestTime", flightRecord(x.shortestTime, w))
        .put("fastest", flightRecord(x.fastest, w)).put("slowest", flightRecord(x.slowest, w))
        .put("northernmost", airportRecord(x.northernmost, w)).put("southernmost", airportRecord(x.southernmost, w))
        .put("mostTimeZones", flightRecord(x.mostTimeZones, w))

    private fun records(o: JSONObject, r: In) = Records.All(
        longestDistance = flightRecord(o, "longestDistance", r),
        shortestDistance = flightRecord(o, "shortestDistance", r),
        longestTime = flightRecord(o, "longestTime", r),
        shortestTime = flightRecord(o, "shortestTime", r),
        fastest = flightRecord(o, "fastest", r),
        slowest = flightRecord(o, "slowest", r),
        northernmost = airportRecord(o, "northernmost", r),
        southernmost = airportRecord(o, "southernmost", r),
        mostTimeZones = flightRecord(o, "mostTimeZones", r),
    )
}
