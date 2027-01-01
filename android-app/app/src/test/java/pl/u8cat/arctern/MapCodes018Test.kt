package pl.u8cat.arctern

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import pl.u8cat.arctern.ui.map.MapAirport
import pl.u8cat.arctern.ui.map.MapData
import pl.u8cat.arctern.ui.map.MapPalette
import pl.u8cat.arctern.ui.map.MapStyle
import kotlin.math.abs
import kotlin.math.floor

/**
 * Airports' codes keep off every airport's dot: each dot's room takes part in MapLibre's label placement, and a code
 * takes the first side of its dot with room. Checked on the style as MapLibre reads and places it.
 */
class MapCodes018Test {
    // MapLibre's own: the em its offsets count in (its glyphs' size), how much nearer it puts a code above or below a
    // point than its offset says, and a line's height in ems (text-line-height, left as it is).
    private val oneEm = 24.0
    private val baselineOffset = 7.0
    private val lineHeight = 1.2

    private fun layersOf(style: String) = JSONObject(style).getJSONArray("layers").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }

    private val layers = layersOf(MapStyle.build(MapPalette.DARK, globe = false))

    private fun layer(id: String) = layers.single { it.getString("id") == id }

    /** Dots' `r` ([MapData.airports]): the smallest (one flight on a map of over 150 airports) to the largest, and some between. */
    private val rs: List<Double> by lazy {
        fun rOf(count: Int, flights: Int) =
            JSONObject(MapData.airports(List(count) { MapAirport(null, "A$it", it * 0.1, 0.0, flights, emptyList()) }, 0))
                .getJSONArray("features").getJSONObject(0).getJSONObject("properties").getDouble("r")
        listOf(rOf(151, 1), 2.5, 3.1, 4.0, rOf(1, 100))
    }

    private val zooms = (0..48).map { it * 0.25 }

    /** The zoom MapLibre lays out a GeoJSON tile at, for the map at [zoom]: it sizes icons one zoom level up from it. */
    private fun tileZoom(zoom: Double) = floor(zoom).coerceAtLeast(0.0)

    /**
     * Checks [e] as MapLibre reads an expression: known operators in their shapes; an interpolation's stops literal
     * numbers, ascending; `["zoom"]` only as the input of the outermost interpolation; a literal only of numbers.
     */
    private fun checkExpression(e: Any, outermost: Boolean = true) {
        if (e !is JSONArray) {
            assertTrue("$e", e is Number)
            return
        }
        when (val op = e.getString(0)) {
            "get" -> {
                assertEquals(2, e.length())
                assertTrue(e.get(1) is String)
            }
            "literal" -> {
                assertEquals(2, e.length())
                val a = e.getJSONArray(1)
                assertTrue("$e", a.length() > 0 && (0 until a.length()).all { a.get(it) is Number })
            }
            "+", "*" -> {
                assertTrue("$e", e.length() >= 3)
                (1 until e.length()).forEach { checkExpression(e.get(it), false) }
            }
            "-" -> {
                assertTrue("$e", e.length() in 2..3)
                (1 until e.length()).forEach { checkExpression(e.get(it), false) }
            }
            "/" -> {
                assertEquals("$e", 3, e.length())
                (1 until e.length()).forEach { checkExpression(e.get(it), false) }
            }
            "interpolate" -> {
                assertEquals("[\"linear\"]", e.getJSONArray(1).toString())
                val input = e.get(2)
                if (input is JSONArray && input.getString(0) == "zoom") {
                    assertTrue("zoom only in the outermost interpolation: $e", outermost)
                    assertEquals(1, input.length())
                } else {
                    checkExpression(input, false)
                }
                assertTrue("$e", e.length() >= 7 && (e.length() - 3) % 2 == 0)
                val stops = (3 until e.length() step 2).map { assertTrue("$e", e.get(it) is Number); e.getDouble(it) }
                assertTrue("ascending: $stops", stops.zipWithNext().all { (a, b) -> a < b })
                (4 until e.length() step 2).forEach { checkExpression(e.get(it), false) }
            }
            else -> fail("unknown operator $op in $e")
        }
    }

    /** [e] for a dot of `r` [r] at [zoom]: a number, or a list of numbers. */
    private fun eval(e: Any, zoom: Double, r: Double): Any = when (e) {
        is Number -> e.toDouble()
        is JSONArray -> when (val op = e.getString(0)) {
            "get" -> r.also { assertEquals("r", e.getString(1)) }
            "zoom" -> zoom
            "literal" -> e.getJSONArray(1).let { a -> (0 until a.length()).map { a.getDouble(it) } }
            "+" -> (1 until e.length()).sumOf { num(e.get(it), zoom, r) }
            "*" -> (1 until e.length()).fold(1.0) { product, i -> product * num(e.get(i), zoom, r) }
            "/" -> num(e.get(1), zoom, r) / num(e.get(2), zoom, r)
            "interpolate" -> {
                val at = num(e.get(2), zoom, r)
                val stops = (3 until e.length() step 2).map { e.getDouble(it) to eval(e.get(it + 1), zoom, r) }
                val i = stops.indexOfLast { it.first <= at }
                when (i) {
                    -1 -> stops.first().second
                    stops.lastIndex -> stops.last().second
                    else -> mix(stops[i].second, stops[i + 1].second, (at - stops[i].first) / (stops[i + 1].first - stops[i].first))
                }
            }
            else -> throw AssertionError("unexpected $op")
        }
        else -> throw AssertionError("unexpected $e")
    }

    private fun num(e: Any, zoom: Double, r: Double) = eval(e, zoom, r) as Double

    private fun pair(e: Any, zoom: Double, r: Double) = (eval(e, zoom, r) as List<*>).map { it as Double }.also { assertEquals(2, it.size) }

    private fun mix(a: Any, b: Any, t: Double): Any =
        if (a is Double) a + (b as Double - a) * t
        else (a as List<*>).indices.map { val x = a[it] as Double; x + ((b as List<*>)[it] as Double - x) * t }

    /** A box, dp from the dot's middle (y down). */
    private data class Box(val left: Double, val top: Double, val right: Double, val bottom: Double) {
        fun clearOf(o: Box, by: Double) = left >= o.right + by || right <= o.left - by || top >= o.bottom + by || bottom <= o.top - by

        fun grownBy(d: Double) = Box(left - d, top - d, right + d, bottom + d)

        /** How far it starts from the middle, along the side it lies on. */
        val start get() = maxOf(left, top, -right, -bottom)
    }

    /** A dot's room at [zoom] (the map's): the room layer's icon, as MapLibre sizes it for placement. */
    private fun roomAt(zoom: Double, r: Double): Box {
        val room = layer(MapStyle.DOT_ROOM_LAYER).getJSONObject("layout")
        val half = num(room.getJSONArray("icon-size"), tileZoom(zoom) + 1, r) * MapStyle.DOT_ROOM_IMAGE_SIZE / 2 + room.getDouble("icon-padding")
        return Box(-half, -half, half, half)
    }

    /**
     * A code's box in placement, its padding included, at [anchor] of a side MapLibre chooses ([MapStyle.CODE_ANCHORS]):
     * [offset] its text-offset in ems, MapLibre taking the signs by the side; the code [width] dp wide, [size] dp high.
     */
    private fun chosenSideBox(anchor: String, offset: List<Double>, width: Double, size: Double, padding: Double): Box {
        val ox = abs(offset[0]) * oneEm
        val oy = abs(offset[1]) * oneEm
        val x = when {
            anchor.endsWith("left") -> ox
            anchor.endsWith("right") -> -ox
            else -> 0.0
        }
        val y = when {
            anchor.startsWith("top") -> oy - baselineOffset
            anchor.startsWith("bottom") -> -oy + baselineOffset
            else -> 0.0
        }
        val horizontal = if (anchor.endsWith("left")) 0.0 else if (anchor.endsWith("right")) 1.0 else 0.5
        val vertical = if (anchor.startsWith("top")) 0.0 else if (anchor.startsWith("bottom")) 1.0 else 0.5
        // The code is shaped around the point, then moved by its padded box's size and its offset.
        val w = width + 2 * padding
        val h = lineHeight * size + 2 * padding
        val cx = -(horizontal - 0.5) * w + x * size / oneEm
        val cy = -(vertical - 0.5) * h + y * size / oneEm
        return Box(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
    }

    /** A code's box in placement, its padding included, on a fixed side ("left": the code right of the point) by a radial offset. */
    private fun fixedSideBox(anchor: String, radial: Double, width: Double, size: Double, padding: Double): Box {
        val x = radial * size
        val h = lineHeight * size / 2 + padding
        return if (anchor == "left") Box(x - padding, -h, x + width + padding, h) else Box(-x - width - padding, -h, -x + padding, h)
    }

    /** The codes' layout as a flight's map turns it ([MapStyle.codesOnOneSide], as FlightDetails does). */
    private fun oneSideLayout(): Pair<JSONObject, JSONArray> {
        val layout = JSONObject(layer(MapStyle.CODE_LAYER).getJSONObject("layout").toString())
        val anchor = JSONArray(listOf("case", JSONArray(listOf("==", JSONArray(listOf("get", "left")), true)), "right", "left"))
        MapStyle.codesOnOneSide(layout, anchor)
        return layout to anchor
    }

    @Test
    fun everyDotsRoom_isPlacedFirst_always_andCoversTheDotAndItsRing() {
        for (palette in listOf(MapPalette.DARK, MapPalette.LIGHT)) for (globe in listOf(false, true)) {
            val all = layersOf(MapStyle.build(palette, globe))
            val ids = all.map { it.getString("id") }
            // Topmost: MapLibre places labels from the top layer down, so every room is in before any code or place name.
            assertEquals(MapStyle.DOT_ROOM_LAYER, ids.last())
            assertTrue(ids.indexOf(MapStyle.AIRPORT_LAYER) < ids.indexOf(MapStyle.CODE_LAYER))
            val room = all.last()
            assertEquals("symbol", room.getString("type"))
            assertEquals(MapStyle.AIRPORTS, room.getString("source"))
            assertFalse(room.has("filter") || room.has("minzoom") || room.has("maxzoom") || room.has("paint"))
            val layout = room.getJSONObject("layout")
            assertEquals(MapStyle.DOT_ROOM_IMAGE, layout.getString("icon-image"))
            assertTrue(layout.getBoolean("icon-allow-overlap")) // placed whatever is there
            assertFalse(layout.optBoolean("icon-ignore-placement", false)) // and kept clear by what comes after
            assertEquals(0.0, layout.getDouble("icon-padding"), 0.0)
            assertFalse(layout.has("text-field") || layout.has("visibility"))
            checkExpression(layout.getJSONArray("icon-size"))
        }
        assertTrue(MapStyle.DOT_ROOM_IMAGE_SIZE > 0)
        val dot = layer(MapStyle.AIRPORT_LAYER).getJSONObject("paint")
        for (r in rs) for (zoom in zooms) {
            // MapLibre sizes the room one zoom level above the tile's: never smaller than the dot and its ring as drawn.
            val drawn = num(dot.getJSONArray("circle-radius"), zoom, r) + dot.getDouble("circle-stroke-width")
            val half = roomAt(zoom, r).right
            assertTrue("r $r at zoom $zoom: room $half dp, dot $drawn dp", half >= drawn - 1e-9 && half <= drawn + 0.5)
        }
    }

    @Test
    fun aCode_triesEverySideOfItsDot_busiestFirst_eachClearOfItsOwnDot() {
        val codes = layer(MapStyle.CODE_LAYER)
        val layout = codes.getJSONObject("layout")
        assertEquals(MapStyle.CODE_ANCHORS, layout.getJSONArray("text-variable-anchor").let { a -> (0 until a.length()).map { a.getString(it) } })
        assertEquals(
            setOf("left", "right", "top", "bottom", "top-left", "top-right", "bottom-left", "bottom-right"),
            MapStyle.CODE_ANCHORS.toSet(),
        )
        assertEquals(8, MapStyle.CODE_ANCHORS.size)
        assertEquals(listOf("left", "right"), MapStyle.CODE_ANCHORS.take(2)) // right of the dot first, then left, as on a flight's map
        // The offset is text-offset alone: a radial offset would win over it, and MapLibre ignores text-anchor here.
        for (key in listOf("text-anchor", "text-radial-offset", "text-variable-anchor-offset", "text-line-height", "text-optional")) {
            assertFalse(key, layout.has(key))
        }
        assertFalse(layout.optBoolean("text-allow-overlap", false) || layout.optBoolean("text-ignore-placement", false))
        assertEquals("[\"-\",[\"get\",\"flights\"]]", layout.getJSONArray("symbol-sort-key").toString()) // busiest placed first
        val size = layout.getDouble("text-size")
        val padding = layout.getDouble("text-padding")
        val halo = codes.getJSONObject("paint").getDouble("text-halo-width")
        assertTrue("a code's halo stays within its room", padding >= halo)

        val offset = layout.getJSONArray("text-offset")
        checkExpression(offset)
        // Pairs by `r`, exact only for the dots' `r` within the stops.
        for (i in 4 until offset.length() step 2) {
            val byR = offset.getJSONArray(i)
            assertEquals("[\"get\",\"r\"]", byR.getJSONArray(2).toString())
            assertTrue(rs.min() >= byR.getDouble(3) && rs.max() <= byR.getDouble(byR.length() - 2))
            for (j in 4 until byR.length() step 2) assertEquals("literal", byR.getJSONArray(j).getString(0))
        }

        val radial = oneSideLayout().first.getJSONArray("text-radial-offset")
        for (r in rs) for (zoom in zooms) {
            // MapLibre lays a tile's codes out at the tile's zoom; it might as well take the map's.
            for (laidOut in listOf(tileZoom(zoom), zoom)) {
                val at = pair(offset, laidOut, r)
                val beside = num(radial, laidOut, r) * size
                for (width in listOf(14.0, 22.0, 30.0)) for (anchor in MapStyle.CODE_ANCHORS) {
                    val box = chosenSideBox(anchor, at, width, size, padding)
                    val what = "r $r at zoom $zoom (laid out at $laidOut), $anchor, $width dp"
                    assertTrue("$what: $box on its dot's room ${roomAt(zoom, r)}", box.clearOf(roomAt(zoom, r), 0.25))
                    // The code itself (without its padding) starts as far from its dot as beside it on a flight's map,
                    // exactly so right or left of it.
                    val code = box.grownBy(-padding)
                    assertTrue("$what: ${code.start} dp, beside $beside dp", code.start >= beside - 1e-9)
                    if (anchor == "left" || anchor == "right") assertEquals(what, beside, code.start, 1e-9)
                }
            }
        }
    }

    @Test
    fun aFlightsMap_keepsOneSidePerCode_asFarAsBesideItsDotOnTheMapTab() {
        val (layout, anchor) = oneSideLayout()
        assertFalse(layout.has("text-variable-anchor") || layout.has("text-offset"))
        assertEquals(anchor.toString(), layout.getJSONArray("text-anchor").toString())
        // The rest as on the Map tab.
        val mapTab = layer(MapStyle.CODE_LAYER).getJSONObject("layout")
        for (key in listOf("text-field", "text-font", "text-size", "text-padding", "symbol-sort-key")) {
            assertEquals(key, mapTab.get(key).toString(), layout.get(key).toString())
        }
        val radial = layout.getJSONArray("text-radial-offset")
        checkExpression(radial)
        val size = layout.getDouble("text-size")
        val padding = layout.getDouble("text-padding")
        val halo = layer(MapStyle.CODE_LAYER).getJSONObject("paint").getDouble("text-halo-width")
        val dot = layer(MapStyle.AIRPORT_LAYER).getJSONObject("paint")
        for (r in rs) for (zoom in zooms) {
            for (laidOut in listOf(tileZoom(zoom), zoom)) for (side in listOf("left", "right")) {
                val box = fixedSideBox(side, num(radial, laidOut, r), 22.0, size, padding)
                assertTrue("r $r at zoom $zoom, $side: $box", box.clearOf(roomAt(zoom, r), 0.25))
            }
            // Clear of the dot's ring and the code's halo, with a gap.
            val gap = num(radial, zoom, r) * size - num(dot.getJSONArray("circle-radius"), zoom, r) - dot.getDouble("circle-stroke-width")
            assertTrue("r $r at zoom $zoom: $gap dp", gap >= halo + 2)
        }
    }

    @Test
    fun theAirportsLayers_readAsMapLibreExpressions_inEveryLook() {
        for (palette in listOf(MapPalette.DARK, MapPalette.LIGHT)) for (globe in listOf(false, true)) {
            val all = layersOf(MapStyle.build(palette, globe))
            fun of(id: String) = all.single { it.getString("id") == id }
            checkExpression(of(MapStyle.AIRPORT_LAYER).getJSONObject("paint").getJSONArray("circle-radius"))
            val codes = of(MapStyle.CODE_LAYER).getJSONObject("layout")
            checkExpression(codes.getJSONArray("text-offset"))
            checkExpression(codes.getJSONArray("symbol-sort-key"))
            checkExpression(of(MapStyle.DOT_ROOM_LAYER).getJSONObject("layout").getJSONArray("icon-size"))
            // The same style as any other look: only colours and the projection differ.
            assertEquals(layers.map { it.getString("id") }, all.map { it.getString("id") })
            assertEquals(layer(MapStyle.CODE_LAYER).getJSONObject("layout").toString(), codes.toString())
        }
    }
}
