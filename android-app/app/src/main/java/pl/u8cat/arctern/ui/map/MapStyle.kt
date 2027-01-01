package pl.u8cat.arctern.ui.map

import org.json.JSONArray
import org.json.JSONObject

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
                .put("paint", JSONObject().put("line-color", get("color")).put("line-width", get("width")).put("line-opacity", get("opacity"))),
        )
        put(
            JSONObject().put("id", AIRPORT_LAYER).put("type", "circle").put("source", AIRPORTS)
                .put("layout", JSONObject().put("circle-sort-key", get("flights")))
                .put(
                    "paint",
                    JSONObject().put("circle-color", get("color"))
                        .put("circle-radius", byDotRadius { it })
                        .put("circle-stroke-color", p.ring).put("circle-stroke-width", 1),
                ),
        )

        // Labels: places from the world map, then OpenFreeMap's, airports' codes on top.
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
        // A code beside its dot, from the dot's middle by its radius at that zoom and [CODE_GAP] more (in ems of the code's
        // size), so that it clears a dot of any size.
        put(
            JSONObject().put("id", "airport-codes").put("type", "symbol").put("source", AIRPORTS)
                .put(
                    "layout",
                    JSONObject().put("text-field", get("code")).put("text-font", JSONArray(listOf(MEDIUM)))
                        .put("text-size", CODE_SIZE).put("text-anchor", "left")
                        .put("text-radial-offset", byDotRadius { radius -> listOf("/", listOf("+", radius, CODE_GAP), CODE_SIZE) })
                        .put("symbol-sort-key", JSONArray(listOf("-", get("flights")))),
                )
                .put("paint", JSONObject().put("text-color", p.label).put("text-halo-color", p.labelHalo).put("text-halo-width", 1.4)),
        )
    }

    /** The airports' codes' size, dp. */
    private const val CODE_SIZE = 11

    /** From an airport dot's edge to its code, dp: the dot's 1 dp ring, the code's halo and a gap. */
    private const val CODE_GAP = 5

    /**
     * An airport dot's radius by zoom, in dp: its feature's `r` ([MapData.airports]) at zoom 1, 1.5 × `r` by zoom 8, each
     * through [of] (the radius itself, or what follows from it).
     */
    private fun byDotRadius(of: (radius: Any) -> Any) = JSONArray(
        listOf("interpolate", listOf("linear"), listOf("zoom"), 1, of(listOf("get", "r")), 8, of(listOf("*", 1.5, listOf("get", "r")))),
    )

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
