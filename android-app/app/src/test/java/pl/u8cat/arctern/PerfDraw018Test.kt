package pl.u8cat.arctern

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.u8cat.arctern.data.Aircraft
import pl.u8cat.arctern.data.Airport
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.data.SeatMap
import pl.u8cat.arctern.data.SeatMap.Cells
import pl.u8cat.arctern.data.SeatMap.Deck
import pl.u8cat.arctern.data.SeatMap.Facility
import pl.u8cat.arctern.data.SeatMap.Kind
import pl.u8cat.arctern.data.SeatMap.Seat
import pl.u8cat.arctern.data.TaxiTimes
import pl.u8cat.arctern.ui.map.MapAirport
import pl.u8cat.arctern.ui.map.MapData
import pl.u8cat.arctern.ui.map.MapPalette
import pl.u8cat.arctern.ui.map.MapStyle
import pl.u8cat.arctern.util.FlightRoute
import pl.u8cat.arctern.util.Passport
import pl.u8cat.arctern.util.PassportMap
import pl.u8cat.arctern.util.RouteColors
import pl.u8cat.arctern.util.SeatEdits
import pl.u8cat.arctern.util.SeatMaps
import pl.u8cat.arctern.util.SeatPlan
import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.zip.ZipFile
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * The 0.1.8 drawing speed-ups give what the code before them gave, to the bit: the passport map's great circles, a
 * seat's solid part and its overlaps, the seat map editor's fit test, the drawing's letters, the passport map's routes
 * by band, and the Map tab's routes (their colors now the style's). The code before is copied here to compare with.
 * All data is made up, but the seat map package's maps, when it is at hand.
 */
class PerfDraw018Test {

    // ---------- the passport map's great circles ----------

    /** [PassportMap.greatCircle] as it was, in boxed pairs and lists. */
    private fun oldGreatCircle(lat1: Double, lon1: Double, lat2: Double, lon2: Double, steps: Int = 48, middle: Double = 0.0): List<FloatArray> {
        fun v(lat: Double, lon: Double): DoubleArray {
            val p = Math.toRadians(lat)
            val l = Math.toRadians(lon)
            return doubleArrayOf(cos(p) * cos(l), cos(p) * sin(l), sin(p))
        }
        val a = v(lat1, lon1)
        val b = v(lat2, lon2)
        val angle = acos((a[0] * b[0] + a[1] * b[1] + a[2] * b[2]).coerceIn(-1.0, 1.0))
        val points = (0..steps).map { i ->
            val t = i.toDouble() / steps
            val (ka, kb) = if (angle < 1e-9) 1.0 - t to t else sin((1 - t) * angle) / sin(angle) to sin(t * angle) / sin(angle)
            val px = ka * a[0] + kb * b[0]
            val py = ka * a[1] + kb * b[1]
            val pz = ka * a[2] + kb * b[2]
            Math.toDegrees(atan2(pz, hypot(px, py))) to Math.toDegrees(atan2(py, px))
        }
        val lines = mutableListOf<MutableList<Float>>(mutableListOf())
        val across = points.map { (_, lon) -> PassportMap.wrap(lon - middle) }
        points.forEachIndexed { i, (lat, _) ->
            if (i > 0 && abs(across[i] - across[i - 1]) > 180) lines += mutableListOf<Float>()
            lines.last() += ((across[i] + 180.0) / 360.0).toFloat()
            lines.last() += PassportMap.y(lat)
        }
        return lines.filter { it.size >= 4 }.map { it.toFloatArray() }
    }

    private fun assertSameCircle(lat1: Double, lon1: Double, lat2: Double, lon2: Double, steps: Int, middle: Double) {
        val old = oldGreatCircle(lat1, lon1, lat2, lon2, steps, middle)
        val now = PassportMap.greatCircle(lat1, lon1, lat2, lon2, steps, middle)
        val what = "$lat1, $lon1 → $lat2, $lon2 in $steps, middle $middle"
        assertEquals(what, old.size, now.size)
        for (i in old.indices) assertTrue("$what, line $i", old[i].contentEquals(now[i]))
    }

    @Test
    fun greatCircles_givePointForPoint_whatTheyGaveBefore() {
        val r = Random(18)
        repeat(20_000) {
            assertSameCircle(
                r.nextDouble(-90.0, 90.0), r.nextDouble(-180.0, 180.0), r.nextDouble(-90.0, 90.0), r.nextDouble(-180.0, 180.0),
                if (r.nextInt(10) == 0) r.nextInt(1, 100) else 48, if (r.nextBoolean()) 0.0 else r.nextDouble(-180.0, 180.0),
            )
        }
        // Over the poles, along meridians, opposite points, one point twice, right by the map's edge.
        val cases = listOf(
            doubleArrayOf(10.0, 20.0, 10.0, 20.0), doubleArrayOf(0.0, 0.0, 0.0, 180.0), doubleArrayOf(90.0, 0.0, -90.0, 0.0),
            doubleArrayOf(60.0, 10.0, 60.0, -170.0), doubleArrayOf(35.77, 140.39, 37.62, -122.38), doubleArrayOf(-33.9, 151.2, 51.47, -0.45),
            doubleArrayOf(0.0, 179.99, 0.0, -179.99), doubleArrayOf(45.0, -180.0, 45.0, 180.0), doubleArrayOf(89.9, 45.0, 89.9, -135.0),
        )
        for (c in cases) for (middle in listOf(0.0, 180.0, -180.0, 90.0, 179.99, -0.01, 12.5)) for (steps in listOf(1, 2, 48)) {
            assertSameCircle(c[0], c[1], c[2], c[3], steps, middle)
        }
    }

    // ---------- seats' solid parts and their overlaps ----------

    /** [Seat.cushion] as it was worked out, each time asked. */
    private fun oldCushion(s: Seat): List<Pair<Float, Float>> {
        val side = minOf(SeatMap.CUSHION_SIDE, s.w / 4f)
        val back = minOf(SeatMap.CUSHION_BACK, s.h / 4f)
        val bw = s.w - 2 * side
        val bh = s.h - back
        val cx = s.x + side + bw / 2f
        val cy = (if (s.facesBack) s.y + back else s.y.toFloat()) + bh / 2f
        val a = Math.toRadians(s.angle.toDouble())
        val c = cos(a).toFloat()
        val sn = sin(a).toFloat()
        return listOf(-1f to -1f, 1f to -1f, 1f to 1f, -1f to 1f).map { (i, j) ->
            val dx = i * bw / 2f
            val dy = j * bh / 2f
            (cx + dx * c - dy * sn) to (cy + dx * sn + dy * c)
        }
    }

    private fun randomSeat(r: Random, row: Int, letter: Char, near: Seat? = null): Seat {
        val w = if (r.nextInt(8) == 0) r.nextInt(1, 12) else r.nextInt(20, 200)
        val h = if (r.nextInt(8) == 0) r.nextInt(1, 12) else r.nextInt(30, 220)
        val x = near?.let { it.x + r.nextInt(-w - 5, it.w + 5) } ?: r.nextInt(0, 1000)
        val y = near?.let { it.y + r.nextInt(-h - 20, it.h + 20) } ?: r.nextInt(0, 3000)
        val angle = if (r.nextBoolean()) 0 else r.nextInt(-60, 61)
        return Seat(row, letter, "FCWY"[r.nextInt(4)], x, y, w, h, angle, r.nextInt(4) == 0)
    }

    @Test
    fun aSeatsSolidPart_andItsOverlaps_areAsBefore() {
        val r = Random(1018)
        var overlapping = 0
        repeat(40_000) { n ->
            val a = randomSeat(r, 1, 'A')
            val b = randomSeat(r, 2, 'B', near = a)
            val old = oldCushion(a)
            assertEquals(old, a.cushion)
            assertSame(a.cushion, a.cushion) // worked out once
            assertTrue(SeatMap.boundsOf(old).contentEquals(a.solidBounds))
            val was = SeatMap.overlap(old, oldCushion(b))
            assertEquals("$a, $b", was, a.overlaps(b))
            assertEquals("$b, $a", SeatMap.overlap(oldCushion(b), old), b.overlaps(a))
            if (was) overlapping++
            // Cells near it, lines among them.
            val c = Cells(a.x + r.nextInt(-60, a.w + 10), a.y + r.nextInt(-60, a.h + 10), r.nextInt(0, 80), if (n % 5 == 0) 0 else r.nextInt(0, 80))
            assertEquals("$a, $c", !c.line && SeatMap.overlap(old, c.corners), a.overlaps(c))
        }
        assertTrue("some overlap, some don't: $overlapping", overlapping in 2_000..38_000)
        // A copy is a seat of its own, its solid part its own.
        val s = Seat(3, 'C', 'Y', 100, 200, 50, 80, 15)
        assertEquals(oldCushion(s.copy(x = 140)), s.copy(x = 140).cushion)
        assertEquals(s, s.copy().also { it.cushion }) // no part of its equality
    }

    // ---------- the editor's fit test ----------

    /** Whether [seats] (replacing [picked] on [d]) fit, as the editor tested it before, each seat against every other. */
    private fun oldFits(d: Deck, picked: Set<String>, seats: List<Seat>): Boolean {
        fun taken(s: Seat) = d.seats.any { it.label !in picked && it.label != s.label && SeatMap.overlap(oldCushion(it), oldCushion(s)) } ||
            d.facilities.any { f -> f.boxes.any { !it.line && SeatMap.overlap(oldCushion(s), it.corners) } }
        return seats.all { s -> d.inside(s.cells) && !taken(s) } &&
            seats.indices.all { i -> (i + 1 until seats.size).none { j -> SeatMap.overlap(oldCushion(seats[i]), oldCushion(seats[j])) } }
    }

    @Test
    fun movingAndResizingSeats_areRefusedAsBefore() {
        val r = Random(2018)
        var fitted = 0
        var refused = 0
        repeat(1_500) { n ->
            // Seats anywhere on the deck (overlapping ones too, as a map being drawn may have), boxes among them: many
            // seats and many picked, fewer, or a few seats and one to three picked.
            val (most, picks) = when (n % 3) { 0 -> 400 to 60; 1 -> 80 to 10; else -> 20 to 3 }
            val count = r.nextInt(1, most)
            val seats = List(count) { i -> randomSeat(r, i / 10 + 1, 'A' + i % 10).let { it.copy(x = it.x % 900, y = it.y % 2800) } }
            val boxes = List(r.nextInt(0, 6)) { Facility(Kind.entries[r.nextInt(Kind.entries.size)], listOf(Cells(r.nextInt(0, 900), r.nextInt(0, 2800), r.nextInt(0, 100), r.nextInt(0, 100)))) }
            val d = Deck(1000, 3000, seats, boxes)
            val picked = seats.shuffled(r).take(r.nextInt(1, minOf(count, picks) + 1)).map { it.label }.toSet()
            val dx = r.nextInt(-40, 41)
            val dy = r.nextInt(-40, 41)
            val moved = d.seats.filter { it.label in picked }.map { it.copy(x = it.x + dx, y = it.y + dy) }
            // No type and no nose or tail of its own: the walls never come in, so only the fit decides.
            val was = oldFits(d, picked, moved)
            assertEquals(was, SeatEdits.moved(d, picked, dx, dy) != null)
            if (was) fitted++ else refused++
            val w = r.nextInt(1, 150)
            val h = r.nextInt(1, 150)
            assertEquals(oldFits(d, picked, d.seats.filter { it.label in picked }.map { it.copy(w = w, h = h) }), SeatEdits.resized(d, picked, w, h) != null)
        }
        assertTrue("both outcomes: $fitted fitted, $refused refused", fitted > 100 && refused > 100)
    }

    // ---------- the drawing's letters ----------

    /** Which of [plan]'s seats have their letter shown, worked out as before: each seat against every other. */
    private fun oldLabelled(plan: SeatPlan): List<Boolean> {
        val list = plan.cells.seats
        fun byTheWalls(s: Seat): Boolean {
            val row = list.filter { it.row == s.row }.sortedBy { it.x }
            var first = row.indexOfFirst { it === s }
            var last = first
            while (first > 0 && row[first].x - (row[first - 1].x + row[first - 1].w) < SeatPlan.BLOCK_GAP) first--
            while (last < row.lastIndex && row[last + 1].x - (row[last].x + row[last].w) < SeatPlan.BLOCK_GAP) last++
            fun walls(t: Seat) = plan.inset(plan.y(t.y) + t.h * SeatMap.CELL / 2f) / SeatMap.CELL
            val (l, rt) = row[first] to row[last]
            return l.x - walls(l) < SeatPlan.NEAR_WALLS || plan.cells.width - walls(rt) - (rt.x + rt.w) < SeatPlan.NEAR_WALLS
        }
        fun movedWithTheWalls(s: Seat): Boolean {
            if (!plan.narrows) return false
            val ahead = list.filter { it !== s && it.y < s.y && 3 * (minOf(it.x + it.w, s.x + s.w) - maxOf(it.x, s.x)) >= minOf(it.w, s.w) }
            val row = ahead.maxByOrNull { it.y }?.row ?: return false
            val same = ahead.firstOrNull { it.row == row && it.letter == s.letter && it.cabin == s.cabin } ?: return false
            val moved = abs(s.x + s.w / 2f - (same.x + same.w / 2f)) * SeatMap.CELL
            val walls = abs(plan.inset(plan.y(same.y) + same.h * SeatMap.CELL / 2f) - plan.inset(plan.y(s.y) + s.h * SeatMap.CELL / 2f))
            return walls > 0f && walls >= SeatPlan.WALLS_SHARE * moved && byTheWalls(s)
        }
        return list.map { s ->
            val ahead = list.filter { it !== s && it.y < s.y && minOf(it.x + it.w, s.x + s.w) - maxOf(it.x, s.x) >= s.w / 2 }.maxByOrNull { it.y }
            (ahead == null || ahead.letter != s.letter || ahead.cabin != s.cabin) && !movedWithTheWalls(s)
        }
    }

    private fun assertLettersAsBefore(map: SeatMap, type: String = "", what: String = map.label) {
        for (deck in map.decks) {
            val plan = SeatPlan(map, 390f, deck = deck, typeCode = type)
            assertEquals("$what, deck $deck", oldLabelled(plan), plan.seats.map { it.labelled })
            assertEquals(plan.cells.seats, plan.seats.map { it.seat })
        }
    }

    /** [map] with its seats shuffled about: some moved across or back, some taken away, some lettered or in a cabin anew. */
    private fun stirred(map: SeatMap, r: Random): SeatMap = map.withDeck(
        SeatMap.MAIN,
        map.main.copy(
            seats = map.main.seats.mapNotNull { s ->
                when (r.nextInt(12)) {
                    0 -> null
                    1 -> s.copy(x = s.x + r.nextInt(-30, 31))
                    2 -> s.copy(y = s.y + r.nextInt(-40, 41))
                    3 -> s.copy(letter = 'A' + r.nextInt(10))
                    4 -> s.copy(cabin = "FCWY"[r.nextInt(4)])
                    5 -> s.copy(w = maxOf(1, s.w + r.nextInt(-20, 21)))
                    else -> s
                }
            }.shuffled(r),
        ),
    )

    @Test
    fun aPlansLetters_areAsBefore_onUsualCabinsAndStirredOnes() {
        val r = Random(3018)
        // Cabins laid out as new maps are, of types whose walls come in at the nose and into the tail.
        for (type in listOf("A320", "A21N", "B738", "B763", "A333", "A359", "B77W", "B789", "A388", "B744", "E190", "AT76", "CRJ9", "BCS3", "")) {
            val usual = SeatMaps.empty(Aircraft(registration = "TEST", typeCode = type), rows = 45)
            assertLettersAsBefore(usual, type, type)
            repeat(12) { assertLettersAsBefore(stirred(usual, r), type, "$type stirred") }
        }
        // Seats anywhere, by types' walls.
        repeat(300) { n ->
            val seats = List(r.nextInt(1, 250)) { i -> randomSeat(r, r.nextInt(1, 40), 'A' + r.nextInt(8)).let { it.copy(x = it.x % 500, y = (it.y % 2500) / 10 * 10) } }
            val type = listOf("", "A320", "B744", "A388")[n % 4]
            assertLettersAsBefore(SeatMap(main = Deck(600, 3000, seats), typeCode = type), type, "random $n")
        }
    }

    /** The seat map package's maps, when it is at hand (it isn't in this repository): a deck's letters as before on each. */
    @Test
    fun aPlansLetters_areAsBefore_onThePackagesMaps() {
        val zip = File("../../../arctern-nonfree/dist/arctern-seat-maps.zip").takeIf { it.isFile } ?: return
        var maps = 0
        ZipFile(zip).use { z ->
            for (e in z.entries().asSequence().filter { it.name.startsWith("seat-maps/") && it.name.endsWith(".json") }) {
                val read = SeatMaps.readFile(z.getInputStream(e).bufferedReader().use { it.readText() }) as? SeatMaps.Read.Ok ?: continue
                assertLettersAsBefore(read.map, read.map.typeCode, e.name)
                maps++
            }
        }
        assertTrue(maps > 100)
    }

    // ---------- the passport map's routes by band ----------

    private fun day(text: String) = LocalDate.parse(text).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    @Test
    fun aBooksRoutes_comeBandByBand_soDrawingEachBandInTurnDrawsThemInTheirOrder() {
        // A band never goes down as the flights on a route go up: routes in order of flights are in order of bands.
        val bands = (0..80).map { RouteColors.band(it).ordinal }
        assertEquals(bands.sorted(), bands)
        val places = listOf(
            Airport("WAW", "EPWA", "Warsaw", "Warsaw", "Poland", 52.17, 20.97), Airport("FRA", "EDDF", "Frankfurt", "Frankfurt", "Germany", 50.03, 8.57),
            Airport("JFK", "KJFK", "Kennedy", "New York", "United States", 40.64, -73.78), Airport("NRT", "RJAA", "Narita", "Tokyo", "Japan", 35.77, 140.39),
            Airport("SYD", "YSSY", "Sydney", "Sydney", "Australia", -33.95, 151.18), Airport("GRU", "SBGR", "Guarulhos", "São Paulo", "Brazil", -23.43, -46.47),
        )
        val ref = ReferenceData(places.associateBy { it.iata }, emptyMap(), emptyMap())
        val r = Random(4018)
        var n = 0
        val flights = places.indices.flatMap { i -> (i + 1 until places.size).map { j -> i to j } }.flatMap { (i, j) ->
            List(r.nextInt(0, 14)) {
                val (a, b) = if (r.nextBoolean()) places[i] to places[j] else places[j] to places[i]
                Flight(id = "f${n++}", flightDate = day("2024-01-01") + n * 86_400_000L, departureIata = a.iata, arrivalIata = b.iata)
            }
        }
        val routes = Passport.Book.of(flights, emptyList(), ref, TaxiTimes(), null).routes
        assertTrue(routes.size > 5)
        assertEquals(routes.map { it.flown }.sorted(), routes.map { it.flown })
        val inOrder = routes.map { RouteColors.band(it.flown).ordinal }
        assertEquals(inOrder.sorted(), inOrder)
    }

    // ---------- the Map tab's routes and style ----------

    /** "#RRGGBB", as the routes' features carried their color. */
    private fun hex(color: Int) = "#%06X".format(color and 0xFFFFFF)

    @Test
    fun theStyle_parses_andColorsEachBandAsItsFeaturesWere() {
        for (palette in listOf(MapPalette.LIGHT, MapPalette.DARK)) for (globe in listOf(false, true)) {
            val style = JSONObject(MapStyle.build(palette, globe))
            val layers = style.getJSONArray("layers").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
            // Every layer's expressions as MapLibre reads a match: its input, then label and output pairs, then what else.
            fun check(v: Any) {
                if (v !is JSONArray) return
                if (v.length() > 0 && v.opt(0) == "match") {
                    assertTrue("$v", v.length() >= 5 && v.length() % 2 == 1)
                    val labels = (2 until v.length() - 1 step 2).map { v.get(it) }
                    assertEquals("$v", labels.size, labels.toSet().size)
                }
                for (i in 0 until v.length()) check(v.get(i))
            }
            for (l in layers) for (part in listOf("paint", "layout")) l.optJSONObject(part)?.let { o -> o.keys().forEach { check(o.get(it)) } }
            val routes = layers.single { it.getString("id") == MapStyle.ROUTE_LAYER }
            val color = routes.getJSONObject("paint").getJSONArray("line-color")
            assertEquals("match", color.getString(0))
            assertEquals("[\"get\",\"band\"]", color.getJSONArray(1).toString())
            val pairs = (2 until color.length() - 1 step 2).map { color.getInt(it) to color.getString(it + 1) }
            assertEquals(RouteColors.Band.entries.map { it.ordinal }, pairs.map { it.first })
            for ((band, c) in pairs) assertEquals(hex(RouteColors.Band.entries[band].color(palette.dark)), c)
            assertTrue(Regex("#[0-9A-F]{6}").matches(color.getString(color.length() - 1)))
            assertEquals(MapStyle.ROUTES, routes.getString("source"))
        }
    }

    /** [MapData.routes] as it was (without the color, now the style's), in org.json. */
    private fun oldRoutes(routes: List<FlightRoute>, airports: List<MapAirport>): JSONObject {
        fun round(v: Double) = Math.round(v * 1e5) / 1e5
        val codes = airports.associate { (it.lat to it.lon) to it.code }
        val uses = RouteColors.uses(routes)
        val opacity = (0.9 * sqrt(60.0 / maxOf(uses.size, 1))).coerceIn(0.35, 0.9)
        val features = JSONArray()
        for ((k, entry) in uses.entries.withIndex()) {
            val (key, use) = entry
            val (a, b) = key
            val parts = MapData.greatCircle(a.first, a.second, b.first, b.second)
            fun coords(part: List<DoubleArray>) = JSONArray().apply { part.forEach { put(JSONArray().put(round(it[0])).put(round(it[1]))) } }
            val line = if (parts.size == 1) JSONObject().put("type", "LineString").put("coordinates", coords(parts[0]))
            else JSONObject().put("type", "MultiLineString").put("coordinates", JSONArray().apply { parts.forEach { put(coords(it)) } })
            features.put(
                JSONObject().put("type", "Feature").put("geometry", line).put(
                    "properties",
                    JSONObject().put("band", use.band.ordinal).put("width", 1.2 + maxOf(use.band.ordinal, 1) * 0.35).put("opacity", opacity)
                        .put("k", k).put("from", codes[a] ?: "?").put("to", codes[b] ?: "?").put("flown", use.flown).put("upcoming", use.upcoming),
                ),
            )
        }
        return JSONObject().put("type", "FeatureCollection").put("features", features)
    }

    /** The keys of [o] (Android's org.json has no keySet()). */
    private fun keysOf(o: JSONObject): Set<String> = o.keys().asSequence().toSet()

    /** Whether [a] and [b] hold the same, numbers by value. */
    private fun same(a: Any?, b: Any?): Boolean = when {
        a is JSONObject && b is JSONObject -> keysOf(a) == keysOf(b) && keysOf(a).all { same(a.get(it), b.get(it)) }
        a is JSONArray && b is JSONArray -> a.length() == b.length() && (0 until a.length()).all { same(a.get(it), b.get(it)) }
        a is Number && b is Number -> a.toDouble() == b.toDouble()
        else -> a == b
    }

    @Test
    fun theRoutesGeoJson_holdsWhatItHeld() {
        val r = Random(5018)
        repeat(60) {
            val spots = List(r.nextInt(2, 30)) { r.nextDouble(-80.0, 80.0) to r.nextDouble(-180.0, 180.0) }
            val routes = List(r.nextInt(1, 200)) {
                val a = spots[r.nextInt(spots.size)]
                val b = spots[r.nextInt(spots.size)]
                FlightRoute(a.first, a.second, b.first, b.second, upcoming = r.nextInt(5) == 0)
            }
            val airports = MapData.airports(routes, null)
            val now = JSONObject(MapData.routes(routes, airports))
            assertTrue(same(oldRoutes(routes, airports), now))
        }
        // Across the date line, the two parts of one line.
        val pacific = listOf(FlightRoute(35.77, 140.39, 37.62, -122.38))
        val json = JSONObject(MapData.routes(pacific, MapData.airports(pacific, null)))
        assertEquals("MultiLineString", json.getJSONArray("features").getJSONObject(0).getJSONObject("geometry").getString("type"))
        assertTrue(same(oldRoutes(pacific, MapData.airports(pacific, null)), json))
    }
}
