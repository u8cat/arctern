package pl.u8cat.arctern.ui.map

import org.json.JSONArray
import org.json.JSONObject
import pl.u8cat.arctern.util.RouteColors
import java.util.Locale

/** The base map's colours, as "#RRGGBB". */
internal data class MapPalette(
    val dark: Boolean,
    val land: String,
    val water: String,
    val border: String,
    val road: String,
    val runway: String,
    val label: String,
    val labelHalo: String,
    /** Around airport dots and white upcoming routes. */
    val ring: String,
    /** A flight's track in its details. */
    val track: String,
) {
    companion object {
        val LIGHT = MapPalette(
            dark = false, land = "#EEF0F3", water = "#C6D9EE", border = "#A3ADBC", road = "#FFFFFF",
            runway = "#CDD3DB", label = "#4B5567", labelHalo = "#F7F8FA", ring = "#FFFFFF", track = "#1D4ED8",
        )
        val DARK = MapPalette(
            dark = true, land = "#1B2534", water = "#0D1626", border = "#435572", road = "#2C3A50",
            runway = "#33425A", label = "#A7B4C7", labelHalo = "#0B1220", ring = "#0B1220", track = "#60A5FA",
        )
    }
}

/**
 * The map's style (MapLibre style JSON): the bundled world map (`map/world.pmtiles`, zoom 0–4, drawn on up to where
 * its detail runs out), OpenFreeMap's tiles for zoom 5 and closer when they can be had (online, or cached from an
 * earlier visit), then the app's own layers fed by GeoJSON sources the screens fill in: [ROUTES], [AIRPORTS] and,
 * for a flight's details, [PATH] (the great circle, dashed) and [TRACK]. Labels use English or Latin names, so the
 * bundled Latin glyph ranges cover them.
 */
internal object MapStyle {
    const val ROUTES = "routes"
    const val AIRPORTS = "airports"
    const val PATH = "path"
    const val TRACK = "track"
    const val AIRPORT_LAYER = "airports"
    const val ROUTE_LAYER = "routes"

    /** The airports' codes. */
    const val CODE_LAYER = "airport-codes"

    /**
     * Each airport dot's room in label placement, which MapLibre otherwise leaves out (its collisions ignore circle
     * layers): an invisible icon over the dot and its ring, so codes and place names keep off the dots.
     */
    const val DOT_ROOM_LAYER = "airport-dot-room"

    /** The image [DOT_ROOM_LAYER] draws: see-through, [DOT_ROOM_IMAGE_SIZE] dp square. Each map adds it to its style. */
    const val DOT_ROOM_IMAGE = "airport-dot-room"
    const val DOT_ROOM_IMAGE_SIZE = 8

    /**
     * Where a code may go, first to last, as MapLibre names them (the code's point that sits there): right of its dot,
     * else left, above-right, below-right, above-left, below-left, above, below.
     */
    val CODE_ANCHORS = listOf("left", "right", "bottom-left", "top-left", "bottom-right", "top-right", "bottom", "top")

    /** The world map's detail ends at zoom 4; from here OpenFreeMap's layers take over. */
    private const val DETAIL_ZOOM = 5

    private const val REGULAR = "NotoSans-Regular"
    private const val MEDIUM = "NotoSans-Medium"
    private const val DEVANAGARI = "NotoSansDevanagari-Regular-v1"

    fun build(palette: MapPalette, globe: Boolean): String {
        val style = JSONObject()
            .put("version", 8)
            .put("name", if (palette.dark) "Arctern dark" else "Arctern light")
            .put("glyphs", "asset://map/fonts/{fontstack}/{range}.pbf")
            .put("sources", sources())
            .put("layers", layers(palette))
        if (globe) style.put("projection", JSONObject().put("type", "globe"))
        return style.toString()
    }

    private fun sources() = JSONObject()
        .put(
            "world",
            JSONObject().put("type", "vector").put("url", "pmtiles://asset://map/world.pmtiles")
                .put("attribution", "<a href=\"https://protomaps.com\">Protomaps</a> © <a href=\"https://www.openstreetmap.org/copyright\">OpenStreetMap</a>"),
        )
        .put("openfreemap", JSONObject().put("type", "vector").put("url", "https://tiles.openfreemap.org/planet"))
        .put(ROUTES, emptyGeoJson())
        .put(AIRPORTS, emptyGeoJson())
        .put(PATH, emptyGeoJson())
        .put(TRACK, emptyGeoJson())

    private fun emptyGeoJson() = JSONObject().put("type", "geojson")
        .put("data", JSONObject().put("type", "FeatureCollection").put("features", JSONArray()))

    private fun layers(p: MapPalette) = JSONArray().apply {
        put(JSONObject().put("id", "background").put("type", "background").put("paint", JSONObject().put("background-color", p.land)))

        // The bundled world map: its water fades out where its coarse coastline would stray from OpenFreeMap's.
        put(
            layer("world-water", "fill", "world", "water")
                .put("paint", JSONObject().put("fill-color", p.water).put("fill-opacity", interpolate(6, 1, 8, 0))),
        )
        put(
            layer("world-borders", "line", "world", "boundaries").put("maxzoom", DETAIL_ZOOM + 1)
                .put("filter", eq("kind", "country"))
                .put("paint", JSONObject().put("line-color", p.border).put("line-width", interpolate(0, 0.5, 5, 1.2))),
        )

        // OpenFreeMap, from zoom 5.
        put(
            layer("ofm-water", "fill", "openfreemap", "water").put("minzoom", DETAIL_ZOOM)
                .put("paint", JSONObject().put("fill-color", p.water)),
        )
        put(
            layer("ofm-waterway", "line", "openfreemap", "waterway").put("minzoom", 8)
                .put("paint", JSONObject().put("line-color", p.water).put("line-width", interpolate(8, 0.5, 14, 2))),
        )
        put(
            layer("ofm-aeroway-area", "fill", "openfreemap", "aeroway").put("minzoom", 10)
                .put("filter", JSONArray(listOf("all", listOf("==", listOf("geometry-type"), "Polygon"), match("class", listOf("runway", "taxiway", "apron")))))
                .put("paint", JSONObject().put("fill-color", p.runway)),
        )
        put(
            layer("ofm-aeroway-line", "line", "openfreemap", "aeroway").put("minzoom", 9)
                .put("filter", JSONArray(listOf("all", listOf("==", listOf("geometry-type"), "LineString"), match("class", listOf("runway", "taxiway")))))
                .put(
                    "paint",
                    JSONObject().put("line-color", p.runway)
                        .put("line-width", JSONArray(listOf("interpolate", listOf("exponential", 2), listOf("zoom"), 9, 1, 16, listOf("match", listOf("get", "class"), "runway", 80, 25)))),
                ),
        )
        put(road("ofm-roads-major", listOf("motorway", "trunk"), 6, 0.6, 2.5, p))
        put(road("ofm-roads-primary", listOf("primary"), 8, 0.5, 2.0, p))
        put(road("ofm-roads-minor", listOf("secondary", "tertiary"), 10, 0.4, 1.5, p))
        put(
            layer("ofm-borders", "line", "openfreemap", "boundary").put("minzoom", DETAIL_ZOOM + 1)
                .put("filter", JSONArray(listOf("all", listOf("==", listOf("get", "admin_level"), 2), listOf("!=", listOf("get", "maritime"), 1))))
                .put("paint", JSONObject().put("line-color", p.border).put("line-width", interpolate(6, 1.2, 12, 2))),
        )

        // The app's own: a flight's great circle and track, routes (the most flown on top), airports.
        put(
            JSONObject().put("id", "path").put("type", "line").put("source", PATH)
                .put("layout", JSONObject().put("line-cap", "round"))
                .put("paint", JSONObject().put("line-color", p.label).put("line-width", 1.6).put("line-dasharray", JSONArray(listOf(2, 2)))),
        )
        put(
            JSONObject().put("id", "track").put("type", "line").put("source", TRACK)
                .put("layout", JSONObject().put("line-cap", "round").put("line-join", "round"))
                .put("paint", JSONObject().put("line-color", p.track).put("line-width", 2.6)),
        )
        put(
            JSONObject().put("id", ROUTE_LAYER).put("type", "line").put("source", ROUTES)
                .put("layout", JSONObject().put("line-sort-key", get("band")).put("line-cap", "round"))
                .put("paint", JSONObject().put("line-color", routeColor(p.dark)).put("line-width", get("width")).put("line-opacity", get("opacity"))),
        )
        put(
            JSONObject().put("id", AIRPORT_LAYER).put("type", "circle").put("source", AIRPORTS)
                .put("layout", JSONObject().put("circle-sort-key", get("flights")))
                .put(
                    "paint",
                    JSONObject().put("circle-color", get("color"))
                        .put("circle-radius", byDotRadius { it })
                        .put("circle-stroke-color", p.ring).put("circle-stroke-width", RING),
                ),
        )

        // Labels: places from the world map, then OpenFreeMap's, airports' codes on top, then the dots' room.
        put(
            layer("world-countries", "symbol", "world", "places").put("maxzoom", DETAIL_ZOOM + 1).put("minzoom", 1.5)
                .put("filter", eq("kind", "country"))
                .put("layout", label(MEDIUM, interpolate(1.5, 10, 5, 13)).put("symbol-sort-key", JSONArray(listOf("-", get("population_rank")))))
                .put("paint", labelPaint(p)),
        )
        put(
            layer("world-places", "symbol", "world", "places").put("maxzoom", DETAIL_ZOOM + 1).put("minzoom", 3)
                .put("filter", eq("kind", "locality"))
                .put("layout", label(REGULAR, interpolate(3, 10, 6, 12)).put("symbol-sort-key", JSONArray(listOf("-", get("population_rank")))))
                .put("paint", labelPaint(p)),
        )
        put(
            layer("ofm-places", "symbol", "openfreemap", "place").put("minzoom", DETAIL_ZOOM + 1)
                .put("filter", match("class", listOf("country", "city", "town")))
                .put("layout", label(REGULAR, interpolate(6, 11, 12, 15)).put("symbol-sort-key", get("rank")))
                .put("paint", labelPaint(p)),
        )
        // A code beside its dot, busiest first: at the first of [CODE_ANCHORS] where it clears every dot's room and the
        // codes placed before it, else left out. Its box starts [CODE_GAP] from the dot's edge on each side it takes.
        put(
            JSONObject().put("id", CODE_LAYER).put("type", "symbol").put("source", AIRPORTS)
                .put(
                    "layout",
                    JSONObject().put("text-field", get("code")).put("text-font", JSONArray(listOf(MEDIUM)))
                        .put("text-size", CODE_SIZE).put("text-padding", CODE_PADDING)
                        .put("text-variable-anchor", JSONArray(CODE_ANCHORS))
                        .put("text-offset", codeOffset())
                        .put("symbol-sort-key", JSONArray(listOf("-", get("flights")))),
                )
                .put("paint", JSONObject().put("text-color", p.label).put("text-halo-color", p.labelHalo).put("text-halo-width", 1.4)),
        )
        // Each dot's room: always placed, and kept clear by the labels placed after it. Topmost, as MapLibre places
        // labels from the top layer down, so every dot's room is there before any code or place name.
        put(
            JSONObject().put("id", DOT_ROOM_LAYER).put("type", "symbol").put("source", AIRPORTS)
                .put(
                    "layout",
                    JSONObject().put("icon-image", DOT_ROOM_IMAGE)
                        .put("icon-size", byDotRadius { radius -> listOf("/", listOf("*", 2, listOf("+", radius, RING)), DOT_ROOM_IMAGE_SIZE) })
                        .put("icon-padding", 0).put("icon-allow-overlap", true).put("icon-ignore-placement", false),
                ),
        )
    }

    /**
     * Turns the codes' layer's [layout] ([CODE_LAYER]) to one side per code, the one [anchor] (an expression giving
     * `left`, the code right of its dot, or `right`) names, in place of the first free one of [CODE_ANCHORS]. The code
     * stays as far from its dot as beside it on the Map tab: a fixed side takes MapLibre's radial offset, to the code
     * itself, without the padding MapLibre adds to a side it chooses.
     */
    fun codesOnOneSide(layout: JSONObject, anchor: Any) {
        layout.remove("text-variable-anchor")
        layout.remove("text-offset")
        layout.put("text-anchor", anchor)
            .put("text-radial-offset", byDotRadius { radius -> listOf("/", listOf("+", radius, CODE_GAP), CODE_SIZE) })
    }

    /** The airports' codes' size, dp. */
    private const val CODE_SIZE = 11

    /** From an airport dot's edge to its code, dp: the dot's 1 dp ring, the code's halo and a gap. */
    private const val CODE_GAP = 5

    /** Kept clear around a code in label placement (MapLibre's usual), dp: more than the code's halo. */
    private const val CODE_PADDING = 2

    /** The ring around an airport dot, dp. */
    private const val RING = 1

    /**
     * How much nearer than its `text-offset` MapLibre puts a code above or below a point, in ems (7/24: the room its
     * line keeps above the letters).
     */
    private const val BASELINE_SHIFT = 7.0 / 24

    /** Beyond any dot's `r` ([MapData.airports]: at most 4.9): the last stop of [pairByDotRadius]. */
    private const val MAX_R = 10.0

    /** A dot's radius is its `r` × this at each of these zooms, and in between in proportion. */
    private val DOT_GROWTH = listOf(1 to 1.0, 8 to 1.5)

    /**
     * A code's `text-offset` for [CODE_ANCHORS], in ems: across and up or down, MapLibre taking the signs by the side.
     * Where MapLibre chooses the side, it puts the code's box with its [CODE_PADDING] that far from the dot's middle,
     * and above or below [BASELINE_SHIFT] nearer; so the offset is the dot's radius and [CODE_GAP] less the padding,
     * and up and down the shift more: the code's box starts where it does beside its dot on a flight's map
     * ([codesOnOneSide]), on every side, clear of the dot's room ([DOT_ROOM_LAYER]).
     */
    private fun codeOffset() = pairByDotRadius { radius ->
        val across = (radius + CODE_GAP - CODE_PADDING) / CODE_SIZE
        listOf(across, across + BASELINE_SHIFT)
    }

    /**
     * An airport dot's radius by zoom, in dp: its feature's `r` ([MapData.airports]) at zoom 1, 1.5 × `r` by zoom 8, each
     * through [of] (the radius itself, or what follows from it).
     */
    private fun byDotRadius(of: (radius: Any) -> Any) = JSONArray(
        listOf<Any>("interpolate", listOf("linear"), listOf("zoom")) + DOT_GROWTH.flatMap { (zoom, scale) ->
            listOf(zoom, of(if (scale == 1.0) listOf("get", "r") else listOf("*", scale, listOf("get", "r"))))
        },
    )

    /**
     * A pair of numbers by zoom as [byDotRadius], [of] an airport dot's radius (dp), which it must follow linearly: at
     * each zoom, MapLibre interpolates between the pairs for `r` 0 and [MAX_R], as it builds no array from numbers.
     */
    private fun pairByDotRadius(of: (radius: Double) -> List<Double>) = JSONArray(
        listOf<Any>("interpolate", listOf("linear"), listOf("zoom")) + DOT_GROWTH.flatMap { (zoom, scale) ->
            listOf(
                zoom,
                listOf("interpolate", listOf("linear"), listOf("get", "r"), 0, listOf("literal", of(0.0)), MAX_R, listOf("literal", of(scale * MAX_R))),
            )
        },
    )

    /**
     * A route's color by its feature's `band` ([MapData.routes], [RouteColors.Band] by ordinal), on a [dark] map or a
     * light one: here, not in the routes' GeoJSON, so a switch of theme only restyles them. One not of a band (none is)
     * takes the last band's.
     */
    fun routeColor(dark: Boolean) = JSONArray(
        listOf<Any>("match", listOf("get", "band")) +
            RouteColors.Band.entries.flatMap { listOf(it.ordinal, hex(it.color(dark))) } +
            hex(RouteColors.Band.entries.last().color(dark)),
    )

    /** [color] as "#RRGGBB". */
    private fun hex(color: Int) = String.format(Locale.ROOT, "#%06X", color and 0xFFFFFF)

    private fun layer(id: String, type: String, source: String, sourceLayer: String) =
        JSONObject().put("id", id).put("type", type).put("source", source).put("source-layer", sourceLayer)

    private fun road(id: String, classes: List<String>, minZoom: Int, from: Double, to: Double, p: MapPalette) =
        layer(id, "line", "openfreemap", "transportation").put("minzoom", minZoom)
            .put("filter", match("class", classes))
            .put("layout", JSONObject().put("line-cap", "round").put("line-join", "round"))
            .put("paint", JSONObject().put("line-color", p.road).put("line-width", interpolate(minZoom, from, 14, to * 3)))

    /**
     * A place's name: in English, else in Latin letters (OpenFreeMap's), else its own. Where the name shown is in
     * Devanagari, the world map also holds it shaped in advance ("pgf:" + the field), drawn in the matching font.
     */
    private fun label(font: String, size: JSONArray): JSONObject {
        fun shaped(field: String, then: Any, otherwise: Any) = listOf("case", listOf("has", "pgf:$field"), then, otherwise)
        val text = listOf(
            "case",
            listOf("has", "name:en"), shaped("name:en", listOf("get", "pgf:name:en"), listOf("get", "name:en")),
            listOf("has", "name:latin"), listOf("get", "name:latin"),
            shaped("name", listOf("get", "pgf:name"), listOf("get", "name")),
        )
        val plain = listOf("literal", listOf(font))
        val devanagari = listOf("literal", listOf(DEVANAGARI))
        val fonts = listOf(
            "case",
            listOf("has", "name:en"), shaped("name:en", devanagari, plain),
            listOf("has", "name:latin"), plain,
            // A name in its own script: Regular holds every bundled script, Medium only Latin.
            shaped("name", devanagari, listOf("literal", listOf(REGULAR))),
        )
        return JSONObject()
            .put("text-field", JSONArray(text))
            .put("text-font", JSONArray(fonts))
            .put("text-size", size)
            .put("text-max-width", 8)
    }

    private fun labelPaint(p: MapPalette) =
        JSONObject().put("text-color", p.label).put("text-halo-color", p.labelHalo).put("text-halo-width", 1.2)

    private fun get(key: String) = JSONArray(listOf("get", key))

    private fun eq(key: String, value: String) = JSONArray(listOf("==", listOf("get", key), value))

    private fun match(key: String, values: List<String>) = JSONArray(listOf("match", listOf("get", key), values, true, false))

    private fun interpolate(z1: Number, v1: Number, z2: Number, v2: Number) =
        JSONArray(listOf("interpolate", listOf("linear"), listOf("zoom"), z1, v1, z2, v2))
}
