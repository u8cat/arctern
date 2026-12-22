package pl.u8cat.arctern.legacy

import org.json.JSONArray
import org.json.JSONObject
import pl.u8cat.arctern.util.SeatMaps

/** Seat maps as 0.1.5 wrote them (files of version 1), read to be turned into today's ([Regrid]). */
object OldJson {
    private const val UPPER = "upper"

    /**
     * A map from [toJson]'s JSON, with [id]; null when it isn't one this version can use (see [OldSeatMap.problem]). Kinds,
     * marks and places it doesn't know are left out. One without `facilities` (as 0.1.5 wrote them) has its lines' `items`
     * [{kind, across: [from, to]}] and the kinds' keys among its seats' marks as facilities ([OldSeatMap.withLegacy]); one
     * without `places` but with `features`, as the first 0.1.5 builds wrote them, has those turned into places
     * ([featurePlaces]).
     */
    fun fromJson(o: JSONObject, id: Long = 0): OldSeatMap? {
        fun deck(x: JSONObject) = if (x.optString("deck") == UPPER) OldSeatMap.UPPER else OldSeatMap.MAIN
        fun range(key: String) = o.optJSONArray(key)?.takeIf { it.length() == 2 }?.let { it.optInt(0)..it.optInt(1) }?.takeIf { !it.isEmpty() }
        val sections = o.optJSONArray("sections") ?: return null
        val list = (0 until sections.length()).map { i ->
            val s = sections.optJSONObject(i) ?: return null
            val rows = s.optJSONArray("rows") ?: return null
            if (rows.length() != 2) return null
            val letters = OldSeatMap.parseLetters(s.optString("seats")) ?: return null
            val back = s.optJSONArray("halfBack")?.let { a -> (0 until a.length()).map { a.optInt(it, -1) }.filter { it >= 0 }.toSet() }.orEmpty()
            OldSeatMap.Section(s.optString("cabin").firstOrNull()?.uppercaseChar() ?: return null, rows.optInt(0), rows.optInt(1), letters, deck(s), back, s.optInt("angle", 0), s.optBoolean("pairs", false))
        }
        val legacy = mutableListOf<OldSeatMap.LegacyItem>()
        val places = o.optJSONArray("places")?.let { a ->
            (0 until a.length()).mapNotNull { i ->
                val p = a.optJSONObject(i) ?: return@mapNotNull null
                val before = before(p.opt("before")) ?: return@mapNotNull null
                val lines = p.optJSONArray("lines") ?: return@mapNotNull null
                OldSeatMap.Place(deck(p), before, (0 until lines.length()).mapNotNull { j ->
                    val l = lines.optJSONObject(j) ?: return@mapNotNull null
                    val doors = l.optString("doors")
                    l.optJSONArray("items")?.let { its ->
                        for (k in 0 until its.length()) {
                            val item = its.optJSONObject(k) ?: continue
                            val kind = OldSeatMap.Kind.of(item.optString("kind"))?.takeIf { it.inLines } ?: continue
                            val across = item.optJSONArray("across")?.takeIf { it.length() == 2 } ?: continue
                            legacy += OldSeatMap.LegacyItem(deck(p), before, j, kind, across.optInt(0), across.optInt(1))
                        }
                    }
                    OldSeatMap.Line(doorLeft = doors == "left" || doors == "both", doorRight = doors == "right" || doors == "both")
                })
            }
        } ?: featurePlaces(o.optJSONArray("features"), list, legacy)
        val taken = HashMap<String, OldSeatMap.Kind>()
        val marks = o.optJSONArray("marks")?.let { a ->
            (0 until a.length()).mapNotNull { i ->
                val m = a.optJSONObject(i) ?: return@mapNotNull null
                val seat = OldSeatMap.parseSeat(m.optString("seat"))?.let { (r, l) -> OldSeatMap.seat(r, l) } ?: return@mapNotNull null
                val keys = m.optJSONArray("marks") ?: return@mapNotNull null
                (0 until keys.length()).forEach { k -> OldSeatMap.Kind.of(keys.optString(k))?.takeIf { it.monument }?.let { taken[seat] = it } }
                seat to (0 until keys.length()).mapNotNull { OldSeatMap.Mark.of(keys.optString(it)) }.toSet()
            }.toMap()
        }.orEmpty()
        val facilities = o.optJSONArray("facilities")?.let { a ->
            (0 until a.length()).mapNotNull { i ->
                val f = a.optJSONObject(i) ?: return@mapNotNull null
                val kind = OldSeatMap.Kind.of(f.optString("kind")) ?: return@mapNotNull null
                val spots = f.optJSONArray("spots") ?: return@mapNotNull null
                OldSeatMap.Facility(kind, (0 until spots.length()).flatMap { k -> spots(spots.opt(k)) })
            }
        }
        val map = OldSeatMap(
            id, list, places, marks.filterValues { it.isNotEmpty() }, range("wing"), range("upperWing"), facilities.orEmpty(),
            airline = o.optString("airline").take(SeatMaps.MAX_NAME), name = o.optString("name").take(SeatMaps.MAX_NAME),
            typeCode = o.optString("typeCode").take(SeatMaps.MAX_TYPE),
            wingShape = o.optJSONObject("wingShape")?.let { w ->
                val sweep = w.optDouble("sweep")
                val trailing = w.optDouble("trailing")
                if (sweep.isNaN() || trailing.isNaN()) null else OldSeatMap.WingShape(sweep.toFloat(), trailing.toFloat())
            },
            tail = taper(o.optJSONObject("tail")), upperTail = taper(o.optJSONObject("upperTail")),
            legroom = o.optJSONArray("legroom")?.let { a ->
                (0 until a.length()).mapNotNull { i ->
                    val r = a.optJSONObject(i) ?: return@mapNotNull null
                    val extra = r.optDouble("extra").takeIf { !it.isNaN() } ?: return@mapNotNull null
                    r.optInt("row", -1).takeIf { it > 0 }?.let { it to extra.toFloat() }
                }.toMap()
            }.orEmpty(),
        )
        if (map.problem() != null) return null
        return (if (facilities == null) map.withLegacy(legacy, taken) else map).normalized()
    }

    /** A `tail` or `upperTail` ({from: row | "back", line (when from a line), width}); null when it can't be read. */
    private fun taper(x: JSONObject?): OldSeatMap.Taper? {
        x ?: return null
        val line = if (x.has("line")) x.optInt("line", -1).takeIf { it >= 0 } ?: return null else null
        val from = (if (line != null && x.optString("from") == "back") OldSeatMap.BACK else x.optInt("from", -1)).takeIf { it > 0 } ?: return null
        val width = x.optDouble("width").takeIf { !it.isNaN() } ?: return null
        return OldSeatMap.Taper(from, width.toFloat(), line)
    }

    /** The spots one entry of a facility's `spots` stands for: a seat ("14E"), or squares of a line; none when it can't be read. */
    private fun spots(x: Any?): List<OldSeatMap.Spot> = when (x) {
        is String -> listOfNotNull(OldSeatMap.parseSeat(x)?.let { (r, l) -> OldSeatMap.Spot.Seat(OldSeatMap.seat(r, l)) })
        is JSONObject -> {
            val before = before(x.opt("before"))
            val across = x.optJSONArray("across")?.takeIf { it.length() == 2 }
            val line = x.optInt("line", -1)
            if (before == null || across == null || line !in 0 until OldSeatMap.MAX_LINES) emptyList()
            else {
                val deck = if (x.optString("deck") == UPPER) OldSeatMap.UPPER else OldSeatMap.MAIN
                (across.optInt(0).coerceAtLeast(0)..across.optInt(1).coerceAtMost(MAX_UNIT)).map { OldSeatMap.Spot.Square(deck, before, line, it) }
            }
        }
        else -> emptyList()
    }

    /** The last unit a line can have: 12 seats and 3 aisles. */
    private const val MAX_UNIT = 14

    /** A place's `before`: "front", a row or "back"; null when it is none of them. */
    private fun before(b: Any?): Int? = when (b) {
        "front" -> OldSeatMap.FRONT
        "back" -> OldSeatMap.BACK
        is Number -> b.toInt().takeIf { it in 1..OldSeatMap.MAX_ROW }
        else -> null
    }

    /**
     * The places of a map the first 0.1.5 builds wrote: [features] [{before, kind: "exit" | "galley" | "lavatory"}], all
     * on the main deck of [sections]. Each place is one line, laid out as those builds drew it: lavatories over the
     * outer blocks of seats and a galley over the blocks between them, or across when there are none (with two blocks,
     * a lavatory over the first and a galley over the second; with one, a line for each), and exit doors in both walls.
     */
    private fun featurePlaces(features: JSONArray?, sections: List<OldSeatMap.Section>, items: MutableList<OldSeatMap.LegacyItem>): List<OldSeatMap.Place> {
        if (features == null) return emptyList()
        val kinds = LinkedHashMap<Int, MutableSet<String>>()
        for (i in 0 until features.length()) {
            val f = features.optJSONObject(i) ?: continue
            kinds.getOrPut(before(f.opt("before")) ?: continue) { mutableSetOf() } += f.optString("kind")
        }
        val shape = OldSeatMap(sections = sections)
        return kinds.mapNotNull { (before, set) ->
            val s = shape.sectionFor(OldSeatMap.MAIN, before) ?: return@mapNotNull null
            val last = s.blocks.lastIndex
            val lavatory = "lavatory" in set
            val galley = "galley" in set
            // The galley over the blocks between the outer ones, or across.
            val between = if (last >= 2) span(s, 1, last - 1, OldSeatMap.Kind.GALLEY) else OldSeatMap.Item(OldSeatMap.Kind.GALLEY, 0, s.units.lastIndex)
            val lines = when {
                lavatory && galley && last >= 2 -> listOf(over(s, listOf(0, last), OldSeatMap.Kind.LAVATORY) + between)
                lavatory && galley && last == 1 -> listOf(over(s, listOf(0), OldSeatMap.Kind.LAVATORY) + over(s, listOf(1), OldSeatMap.Kind.GALLEY))
                else -> listOfNotNull(over(s, listOf(0, last), OldSeatMap.Kind.LAVATORY).takeIf { lavatory }, listOf(between).takeIf { galley })
            }.ifEmpty { if ("exit" in set) listOf(emptyList()) else return@mapNotNull null }
            val doors = "exit" in set
            lines.forEachIndexed { i, its -> its.forEach { items += OldSeatMap.LegacyItem(OldSeatMap.MAIN, before, i, it.kind, it.from, it.to) } }
            OldSeatMap.Place(OldSeatMap.MAIN, before, lines.indices.map { i -> OldSeatMap.Line(doorLeft = i == 0 && doors, doorRight = i == 0 && doors) })
        }
    }

    /** An item of [kind] over [s]'s blocks [first] to [last] (by index), and the aisles between them. */
    private fun span(s: OldSeatMap.Section, first: Int, last: Int, kind: OldSeatMap.Kind): OldSeatMap.Item {
        val sizes = s.blocks.map { it.length }
        fun start(b: Int) = (0 until b).sumOf { sizes[it] + 1 }
        return OldSeatMap.Item(kind, start(first), start(last) + sizes[last] - 1)
    }

    /** [kind] over each of [blocks] (by index, [s]'s blocks): its units, one item each. */
    private fun over(s: OldSeatMap.Section, blocks: List<Int>, kind: OldSeatMap.Kind): List<OldSeatMap.Item> {
        val sizes = s.blocks.map { it.length }
        return blocks.distinct().filter { it in sizes.indices }.map { b ->
            val from = (0 until b).sumOf { sizes[it] + 1 }
            OldSeatMap.Item(kind, from, from + sizes[b] - 1)
        }
    }

}
