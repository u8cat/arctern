package pl.u8cat.arctern.util

/**
 * Route colours on the globe and the map, as Flightradar24 colours a logbook's routes: by how many flights have gone
 * between the two airports, either way, from orange for one to the strongest colour for eleven or more; a route
 * with only upcoming flights stands apart, white (gray on light backgrounds, where white would vanish). Each band has
 * a colour for light backgrounds (Flightradar24's own) and one for dark backgrounds, where its dark blue and black
 * would vanish: there the most flown routes are the brightest.
 */
object RouteColors {

    enum class Band(val label: String, val light: Int, val dark: Int) {
        UPCOMING("Upcoming", 0xFF8E98A6.toInt(), 0xFFFFFFFF.toInt()),
        ONE("1", 0xFFF89800.toInt(), 0xFFFFA00D.toInt()),
        TWO("2", 0xFFE90000.toInt(), 0xFFFF3B30.toInt()),
        THREE_FOUR("3–4", 0xFFC6005D.toInt(), 0xFFF2357F.toInt()),
        FIVE_SIX("5–6", 0xFFBF00B9.toInt(), 0xFFE046DA.toInt()),
        SEVEN_EIGHT("7–8", 0xFF9000BA.toInt(), 0xFFB060FF.toInt()),
        NINE_TEN("9–10", 0xFF000B97.toInt(), 0xFF5C6CFF.toInt()),
        MORE("11+", 0xFF000000.toInt(), 0xFF9FB4FF.toInt());

        fun color(dark: Boolean): Int = if (dark) this.dark else light
    }

    /** The band of a route [flown] times (flights that have left); 0 = only upcoming flights. */
    fun band(flown: Int): Band = when {
        flown <= 0 -> Band.UPCOMING
        flown == 1 -> Band.ONE
        flown == 2 -> Band.TWO
        flown <= 4 -> Band.THREE_FOUR
        flown <= 6 -> Band.FIVE_SIX
        flown <= 8 -> Band.SEVEN_EIGHT
        flown <= 10 -> Band.NINE_TEN
        else -> Band.MORE
    }

    /** How a route between two airports is used: flights that have left and flights still to come, both ways. */
    data class Use(val flown: Int, val upcoming: Int) {
        val band: Band get() = band(flown)
    }

    /** Each pair of airports' [Use], one entry for A→B and B→A, keyed by the pair's positions, south-west end first. */
    fun uses(routes: List<FlightRoute>): Map<Pair<Pair<Double, Double>, Pair<Double, Double>>, Use> {
        val out = LinkedHashMap<Pair<Pair<Double, Double>, Pair<Double, Double>>, Use>()
        for (r in routes) {
            val key = pairKey(r.depLat to r.depLon, r.arrLat to r.arrLon)
            val use = out[key] ?: Use(0, 0)
            out[key] = if (r.upcoming) use.copy(upcoming = use.upcoming + 1) else use.copy(flown = use.flown + 1)
        }
        return out
    }

    /** The same key for both directions: the end with the lower latitude (then longitude) first. */
    fun pairKey(a: Pair<Double, Double>, b: Pair<Double, Double>): Pair<Pair<Double, Double>, Pair<Double, Double>> =
        if (compareValuesBy(a, b, { it.first }, { it.second }) <= 0) a to b else b to a
}
