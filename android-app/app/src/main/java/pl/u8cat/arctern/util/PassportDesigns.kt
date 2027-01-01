package pl.u8cat.arctern.util

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sin

/**
 * The passport's designs, kept as files and drawn at run time: one design a file (`assets/passport/<id>.json`, format
 * [FORMAT]), each with a light and a dark look, and which passport uses which ([CHOICE]). A year without a design of its
 * own takes the generic one made that year's ([Generic], [forYear]): its colors' hues turned and its terrain moved, so
 * no two years in [Generic.cycle] in a row look the same. Pure: the passport screens draw them.
 */
object PassportDesigns {
    const val FORMAT = "arctern-passport-design"
    const val VERSION = 1

    /** The folder in the app's assets. */
    const val DIR = "passport"

    /** Which design each passport uses, in [DIR]. */
    const val CHOICE = "designs.json"

    /** The color tokens every look names (besides its `parts` and `shades`). */
    val TOKENS = listOf(
        "page", "pageEdge", "title", "bandText", "text", "label", "accent", "highlight", "track", "bar", "line", "land", "dot",
        "mrzBackground", "mrzText", "photo", "board", "boardText", "flap", "flapText", "flapEdge", "cover", "coverText",
    )
    const val PARTS = 5
    const val SHADES = 4

    sealed interface Paint
    /** A color, [argb] as 0xAARRGGBB. */
    data class Solid(val argb: Long) : Paint
    data class Linear(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val stops: List<Pair<Float, Long>>) : Paint
    data class Radial(val cx: Float, val cy: Float, val r: Float, val stops: List<Pair<Float, Long>>) : Paint

    /** How a shape is painted: its fill, its stroke ([strokeWidth], [dash], [cap]) and how opaque. */
    data class Ink(val fill: Paint?, val stroke: Paint?, val strokeWidth: Float, val dash: List<Float>?, val cap: String, val opacity: Float)

    sealed interface Shape
    /** A path; one of the [terrain], drawn moved by [move] (the year's place for it). */
    data class PathShape(val d: String, val ink: Ink, val terrain: Boolean = false, val move: Move? = null) : Shape

    /** Drawn as designed round ([atX], [atY]), then that point moved to ([toX], [toY]) and turned [degrees] about it. */
    data class Move(val atX: Float, val atY: Float, val toX: Float, val toY: Float, val degrees: Float)

    /** Where a part's terrain was drawn ([atX], [atY]) and the [spots] it can go to, in the part's units. */
    data class Spots(val atX: Float, val atY: Float, val spots: List<Pair<Float, Float>>)

    /** The generic design's terrain: how many [spots] each part has for it, and how many [turns] (equal angles). */
    data class Terrain(val spots: Int, val turns: Int) {
        val layouts get() = spots * turns
    }
    data class Circle(val cx: Float, val cy: Float, val r: Float, val ink: Ink) : Shape
    data class Rect(val x: Float, val y: Float, val w: Float, val h: Float, val radius: Float, val ink: Ink) : Shape
    /** A symbol, its top left at ([x], [y]), [width] wide, mirrored left–right when [flip]. */
    data class Use(val symbol: String, val x: Float, val y: Float, val width: Float, val flip: Boolean, val opacity: Float) : Shape
    /** The paper's web: ellipses round ([cx], [cy]) every [step], as CSS's `repeating-radial-gradient` draws them. */
    data class Rings(val cx: Float, val cy: Float, val step: Float, val stroke: Long, val strokeWidth: Float) : Shape

    data class Symbol(val width: Float, val height: Float, val shapes: List<Shape>)

    /** A cover's line of type; one with `{year}` only on a year's passport. [y] is its baseline. */
    data class Text(
        val text: String, val x: Float, val y: Float, val size: Float, val font: String, val weight: Int, val spacing: Float,
        val align: String, val color: Long?,
    )

    data class Look(
        val colors: Map<String, Long>, val parts: List<Long>, val shades: List<Long>,
        val cover: List<Shape>, val coverTexts: List<Text>, val band: List<Shape>, val head: List<Shape>, val paper: List<Shape>,
        /** Each part's terrain spots, by part name ("cover", "band", "head", "paper"). */
        val spots: Map<String, Spots> = emptyMap(),
        /** Whether the paper's block repeats down a long page. */
        val paperRepeats: Boolean = false,
    )

    data class Design(
        val id: String, val name: String, val symbols: Map<String, Symbol>, val light: Look, val dark: Look, val terrain: Terrain? = null,
    )

    /**
     * The design for the years without one, made each year's by two dials of k = year − [yearZero]: its hue index
     * k × [hueEvery] mod [hues] (each a turn of 360 / [hues] degrees) and its terrain's layout k × [layoutEvery] mod the
     * design's [Terrain.layouts].
     */
    data class Generic(val design: String, val yearZero: Int, val hues: Int, val hueEvery: Int, val layoutEvery: Int) {
        /** Degrees [year]'s colors turn by. */
        fun hueTurn(year: Int): Double = Math.floorMod((year - yearZero) * hueEvery, hues) * 360.0 / hues

        /** [year]'s layout of a terrain with [layouts] of them. */
        fun layout(year: Int, layouts: Int): Int = Math.floorMod((year - yearZero) * layoutEvery, layouts)

        /** Years in a row before a color and layout come again, for a terrain of [layouts] ([hues] × [layouts] when the dials are coprime as they must be). */
        fun cycle(layouts: Int): Int = (1..hues * layouts).first { n -> hueTurn(yearZero + n) == 0.0 && layout(yearZero + n, layouts) == 0 }
    }

    data class Choice(val allTime: String, val years: Map<Int, String>, val generic: Generic) {
        /** The design of [year]'s passport (null: the all-time one), and the year to make the generic one for (null: none). */
        fun of(year: Int?): Pair<String, Int?> = when {
            year == null -> allTime to null
            year in years -> years.getValue(year) to null
            else -> generic.design to year
        }

        /** Every design named. */
        val ids: Set<String> get() = setOf(allTime, generic.design) + years.values
    }

    /** Reads [CHOICE]. */
    fun choice(json: String): Choice {
        val o = JSONObject(json)
        val years = o.getJSONObject("years").let { y -> y.keys().asSequence().associate { it.toInt() to y.getString(it) } }
        val g = o.getJSONObject("generic")
        return Choice(
            o.getString("allTime"), years,
            Generic(g.getString("design"), g.getInt("yearZero"), g.getInt("hues"), g.getInt("hueEvery"), g.getInt("layoutEvery")),
        )
    }

    /** This (generic) design made [year]'s by [g]: hues turned ([turned]), terrain moved to its layout ([placed]). */
    fun Design.forYear(year: Int, g: Generic): Design =
        turned(g.hueTurn(year)).let { d -> d.terrain?.let { d.placed(g.layout(year, it.layouts)) } ?: d }

    /** The terrain of every part at [layout]: spot layout mod spots, turned (layout / spots) × 360 / turns degrees. */
    fun Design.placed(layout: Int): Design {
        val t = terrain ?: return this
        val degrees = (layout / t.spots % t.turns) * 360f / t.turns
        fun part(look: Look, name: String, shapes: List<Shape>): List<Shape> {
            val at = look.spots[name] ?: return shapes
            val (x, y) = at.spots[layout % t.spots]
            return shapes.map { if (it is PathShape && it.terrain) it.copy(move = Move(at.atX, at.atY, x, y, degrees)) else it }
        }
        fun look(l: Look) = l.copy(cover = part(l, "cover", l.cover), band = part(l, "band", l.band), head = part(l, "head", l.head), paper = part(l, "paper", l.paper))
        return copy(light = look(light), dark = look(dark))
    }

    /** Reads a design file; a file not of this format, or missing a color, is refused (IllegalArgumentException). */
    fun parse(json: String): Design {
        val o = JSONObject(json)
        require(o.optString("format") == FORMAT) { "Not a passport design" }
        require(o.optInt("version") == VERSION) { "Passport design version ${o.optInt("version")}" }
        val symbols = o.optJSONObject("symbols")?.let { s ->
            s.keys().asSequence().associateWith { k ->
                val sym = s.getJSONObject(k)
                val size = sym.getJSONArray("size")
                Symbol(size.getDouble(0).toFloat(), size.getDouble(1).toFloat(), shapes(sym.optJSONArray("shapes")))
                    .also { require(it.width > 0 && it.height > 0) { "Symbol $k needs a size" } }
            }
        }.orEmpty()
        val terrain = o.optJSONObject("terrain")?.let { Terrain(it.getInt("spots"), it.getInt("turns")) }
            ?.also { require(it.spots > 0 && it.turns > 0) { "Terrain needs spots and turns" } }
        val design = Design(o.getString("id"), o.optString("name"), symbols, look(o.getJSONObject("light")), look(o.getJSONObject("dark")), terrain)
        for (l in listOf(design.light, design.dark)) {
            (l.cover + l.band + l.head + l.paper + symbols.values.flatMap { it.shapes }).filterIsInstance<Use>().forEach {
                require(it.symbol in symbols) { "No symbol ${it.symbol}" }
            }
            for ((name, shapes) in listOf("cover" to l.cover, "band" to l.band, "head" to l.head, "paper" to l.paper)) {
                if (shapes.none { it is PathShape && it.terrain }) continue
                requireNotNull(terrain) { "Terrain without its spots and turns" }
                require(l.spots[name]?.spots?.size == terrain.spots) { "The $name needs ${terrain.spots} terrain spots" }
            }
        }
        return design
    }

    private fun look(o: JSONObject): Look {
        val c = o.getJSONObject("colors")
        val colors = TOKENS.associateWith { k -> color(c.optString(k).ifEmpty { throw IllegalArgumentException("No color $k") }) }
        val parts = colors(c.getJSONArray("parts")).also { require(it.size == PARTS) { "$PARTS parts" } }
        val shades = colors(c.getJSONArray("shades")).also { require(it.size == SHADES) { "$SHADES shades" } }
        val cover = o.optJSONObject("cover")
        val spots = listOf("cover", "band", "head", "paper").mapNotNull { name ->
            o.optJSONObject(name)?.optJSONObject("terrain")?.let { t ->
                val at = t.getJSONArray("at").floats()
                val list = t.getJSONArray("spots").let { a -> (0 until a.length()).map { a.getJSONArray(it).floats().let { p -> p[0] to p[1] } } }
                name to Spots(at[0], at[1], list)
            }
        }.toMap()
        return Look(
            colors, parts, shades,
            shapes(cover?.optJSONArray("shapes")),
            cover?.optJSONArray("texts")?.let { a -> (0 until a.length()).map { text(a.getJSONObject(it)) } }.orEmpty(),
            shapes(o.optJSONObject("band")?.optJSONArray("shapes")),
            shapes(o.optJSONObject("head")?.optJSONArray("shapes")),
            shapes(o.optJSONObject("paper")?.optJSONArray("shapes")),
            spots,
            o.optJSONObject("paper")?.optBoolean("repeat") == true,
        )
    }

    private fun colors(a: JSONArray): List<Long> = (0 until a.length()).map { color(a.getString(it)) }

    private fun JSONArray.floats(): List<Float> = (0 until length()).map { getDouble(it).toFloat() }

    private fun shapes(a: JSONArray?): List<Shape> = a?.let { (0 until it.length()).map { i -> shape(it.getJSONObject(i)) } }.orEmpty()

    private fun shape(o: JSONObject): Shape {
        fun ink() = Ink(
            o.opt("fill")?.let(::paint), o.opt("stroke")?.let(::paint), o.optDouble("strokeWidth", 1.0).toFloat(),
            o.optJSONArray("dash")?.floats()?.also { d -> require(d.isNotEmpty() && d.size % 2 == 0 && d.all { it >= 0 } && d.any { it > 0 }) { "A dash needs on and off lengths" } },
            o.optString("cap", "butt"), o.optDouble("opacity", 1.0).toFloat(),
        )
        return when {
            o.has("path") -> PathShape(o.getString("path"), ink(), terrain = o.optBoolean("terrain"))
            o.has("circle") -> o.getJSONArray("circle").floats().let { Circle(it[0], it[1], it[2], ink()) }
            o.has("rect") -> o.getJSONArray("rect").floats().let { Rect(it[0], it[1], it[2], it[3], o.optDouble("radius", 0.0).toFloat(), ink()) }
            o.has("use") -> o.getJSONArray("at").floats().let {
                Use(o.getString("use"), it[0], it[1], o.getDouble("width").toFloat(), o.optBoolean("flip"), o.optDouble("opacity", 1.0).toFloat())
            }
            o.has("rings") -> o.getJSONArray("rings").floats().let {
                Rings(it[0], it[1], o.getDouble("step").toFloat().also { s -> require(s > 0) { "Rings need a step" } }, color(o.getString("stroke")), o.optDouble("strokeWidth", 1.0).toFloat())
            }
            else -> throw IllegalArgumentException("Unknown shape ${o.keys().asSequence().toList()}")
        }.also { require(it is PathShape || !o.optBoolean("terrain")) { "Only paths can be terrain" } }
    }

    private fun paint(v: Any): Paint = when (v) {
        is String -> Solid(color(v))
        is JSONObject -> {
            val stops = v.getJSONArray("stops").let { a -> (0 until a.length()).map { a.getJSONArray(it).let { s -> s.getDouble(0).toFloat() to color(s.getString(1)) } } }
            require(stops.size >= 2 && stops.all { it.first in 0f..1f }) { "A gradient needs two stops or more, at 0 to 1" }
            when {
                v.has("linear") -> v.getJSONArray("linear").floats().let { Linear(it[0], it[1], it[2], it[3], stops) }
                v.has("radial") -> v.getJSONArray("radial").floats().let { Radial(it[0], it[1], it[2], stops) }
                else -> throw IllegalArgumentException("Unknown paint")
            }
        }
        else -> throw IllegalArgumentException("Unknown paint")
    }

    private fun text(o: JSONObject) = Text(
        o.getString("text"), o.getDouble("x").toFloat(), o.getDouble("y").toFloat(), o.getDouble("size").toFloat(),
        o.optString("font", "serif"), o.optInt("weight", 400), o.optDouble("spacing", 0.0).toFloat(), o.optString("align", "center"),
        o.optString("color").ifEmpty { null }?.let(::color),
    )

    /** CSS hex, `#RRGGBB` or `#RRGGBBAA`, as 0xAARRGGBB. */
    fun color(s: String): Long {
        require(s.length in setOf(7, 9) && s[0] == '#') { "Not a color: $s" }
        val v = s.substring(1).toLong(16)
        return if (s.length == 7) 0xFF000000L or v else ((v and 0xFF) shl 24) or (v shr 8)
    }

    /** This design with every color's hue turned by [degrees] (see [turn]). */
    fun Design.turned(degrees: Double): Design {
        if (degrees.mod(360.0) == 0.0) return this
        fun t(c: Long) = turn(c, degrees)
        fun p(p: Paint): Paint = when (p) {
            is Solid -> Solid(t(p.argb))
            is Linear -> p.copy(stops = p.stops.map { it.first to t(it.second) })
            is Radial -> p.copy(stops = p.stops.map { it.first to t(it.second) })
        }
        fun i(i: Ink) = i.copy(fill = i.fill?.let(::p), stroke = i.stroke?.let(::p))
        fun s(list: List<Shape>): List<Shape> = list.map { s ->
            when (s) {
                is PathShape -> s.copy(ink = i(s.ink))
                is Circle -> s.copy(ink = i(s.ink))
                is Rect -> s.copy(ink = i(s.ink))
                is Rings -> s.copy(stroke = t(s.stroke))
                is Use -> s
            }
        }
        fun l(l: Look) = l.copy(
            colors = l.colors.mapValues { t(it.value) }, parts = l.parts.map(::t), shades = l.shades.map(::t),
            cover = s(l.cover), coverTexts = l.coverTexts.map { it.copy(color = it.color?.let(::t)) }, band = s(l.band), head = s(l.head), paper = s(l.paper),
        )
        return copy(symbols = symbols.mapValues { (_, v) -> v.copy(shapes = s(v.shapes)) }, light = l(light), dark = l(dark))
    }

    /**
     * [argb] with its hue turned by [degrees] in OKLCH, its lightness and chroma kept: when that leaves sRGB, the chroma
     * is lowered (bisection, 24 steps) to the most that fits. Alpha stays; neutral colors stay as they are.
     */
    fun turn(argb: Long, degrees: Double): Long {
        fun linear(c: Double) = if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        fun encode(c: Double) = if (c <= 0.0031308) 12.92 * c else 1.055 * c.pow(1 / 2.4) - 0.055
        val r = linear((argb shr 16 and 0xFF) / 255.0)
        val g = linear((argb shr 8 and 0xFF) / 255.0)
        val b = linear((argb and 0xFF) / 255.0)
        val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
        val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
        val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
        val lightness = 0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s
        val a0 = 1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s
        val b0 = 0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s
        val chroma = hypot(a0, b0)
        val hue = atan2(b0, a0) + Math.toRadians(degrees)
        fun rgb(c: Double): DoubleArray {
            val aa = c * cos(hue)
            val bb = c * sin(hue)
            val l3 = (lightness + 0.3963377774 * aa + 0.2158037573 * bb).pow(3)
            val m3 = (lightness - 0.1055613458 * aa - 0.0638541728 * bb).pow(3)
            val s3 = (lightness - 0.0894841775 * aa - 1.2914855480 * bb).pow(3)
            return doubleArrayOf(
                4.0767416621 * l3 - 3.3077115913 * m3 + 0.2309699292 * s3,
                -1.2684380046 * l3 + 2.6097574011 * m3 - 0.3413193965 * s3,
                -0.0041960863 * l3 - 0.7034186147 * m3 + 1.7076147010 * s3,
            )
        }
        fun fits(c: Double) = rgb(c).all { it in -0.0001..1.0001 }
        var out = chroma
        if (!fits(chroma)) {
            var lo = 0.0
            var hi = chroma
            repeat(24) { val mid = (lo + hi) / 2; if (fits(mid)) lo = mid else hi = mid }
            out = lo
        }
        val (r2, g2, b2) = rgb(out).map { (encode(it.coerceIn(0.0, 1.0)) * 255).roundToLong().coerceIn(0, 255) }
        return (argb and 0xFF000000L) or (r2 shl 16) or (g2 shl 8) or b2
    }
}
