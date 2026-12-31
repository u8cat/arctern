package pl.u8cat.arctern.legacy

import pl.u8cat.arctern.data.SeatMap
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Old seat maps ([OldSeatMap]: rows in sections with places between them) as today's, on the grid: each deck as
 * [OldLayout] lays it out in whole cells, its seats off the walls as drawn ([OldLayout.offWalls]). Each seat there is
 * (not one marked missing, nor one a facility stands in) keeps its cells, cabin, turn and marks, one facing backward
 * turned round (a turned one's cells those of its cushion as old maps drew it, [asDrawn]), marked extra legroom where
 * the old map said it had it (its row's [OldSeatMap.legroom], or behind an exit with nothing ahead to sit behind:
 * [OldSeatMap.aheadText]); each facility its boxes (a partition's or a curtain's squares a line across the middle of
 * their line, at its front when it has doors); the doors of the places' lines and those beside seats are doors over
 * their line's or seat's cells; the wing's rows its cells from 50 cm before its first row to 20 cm behind its last; a
 * taper of the map's own starts where its row or line does.
 */
object Regrid {
    /**
     * A turned seat's (by [angle], or round when [back]) cells [c] as old maps drew it, now that a seat's cells are its
     * solid part turned whole: a cushion of a seat's proportions (as deep as wide to 1.6 times as deep) in the middle of
     * its cells less their room (as [SeatMap.Seat.cushion]), smaller where it reached out of its cells when turned; its
     * cells a cm smaller each way, in whole cells, so that no two such seats come to overlap. Others as they are.
     */
    internal fun asDrawn(c: SeatMap.Cells, angle: Int, back: Boolean): SeatMap.Cells {
        if (angle == 0 && !back) return c
        val bw = c.w - 2 * SeatMap.CUSHION_SIDE
        val bh = c.h - SeatMap.CUSHION_BACK
        if (bw <= 0f || bh <= 0f) return c
        val r = (bh / bw).coerceIn(1f, 1.6f)
        val cw = minOf(bw, bh / r)
        val ch = cw * r
        val a = Math.toRadians((angle + if (back) 180 else 0).toDouble())
        val co = abs(cos(a)).toFloat()
        val si = abs(sin(a)).toFloat()
        val fit = minOf(1f, c.w / (cw * co + ch * si), c.h / (cw * si + ch * co))
        val w = (floor(cw * fit + 2 * SeatMap.CUSHION_SIDE).toInt() - 1).coerceAtLeast(1)
        val h = (floor(ch * fit + SeatMap.CUSHION_BACK).toInt() - 1).coerceAtLeast(1)
        val room = minOf(SeatMap.CUSHION_BACK, h / 4f)
        val mx = c.x + c.w / 2f
        val my = c.y + bh / 2f
        return SeatMap.Cells((mx - w / 2f).roundToInt(), (my - (if (back) room else 0f) - (h - room) / 2f).roundToInt(), w, h)
    }

    /**
     * [old] on the grid, a deck shorter than [lengths] says for it (cells, by deck) made that long ([OldLayout.offWalls]);
     * one without a type of its own of [type] (that of the aircraft using it, as it is drawn with:
     * [pl.u8cat.arctern.util.SeatMaps.usersType]), its seats off that type's walls, keeping it.
     */
    fun convert(old: OldSeatMap, lengths: Map<Int, Int> = emptyMap(), type: String = ""): SeatMap {
        val m = old.copy(typeCode = old.typeCode.ifBlank { type }).normalized()
        fun deck(d: Int): SeatMap.Deck? {
            if (m.sectionsOf(d).isEmpty()) return null
            val l = OldLayout.offWalls(m, d, m.typeCode, lengths[d])
            fun cx(v: Float) = ((v - l.fx) / OldLayout.CELL).roundToInt()
            fun cy(v: Float) = ((v - l.nose) / OldLayout.CELL).roundToInt()
            fun n(v: Float) = (v / OldLayout.CELL).roundToInt()
            val seats = l.seats.filter { m.hasSeat(it.row, it.letter) }.map { st ->
                val marks = m.marksOf(st.id)
                val back = OldSeatMap.Mark.FACES_BACK in marks
                // Drawn turned as old maps drew them: toward an aisle, or round less that when facing backward.
                val angle = (if (back) st.turn - 180f else st.turn).roundToInt().coerceIn(-60, 60)
                val c = asDrawn(SeatMap.Cells(cx(st.box.x), cy(st.box.y), n(st.box.w), n(st.box.h)), angle, back)
                // Extra legroom where old maps said so: the row's own, or behind an exit with nothing ahead to be behind.
                val extra = (m.legroom[st.row] ?: 0f) > 0f || (m.exitBefore(st.row) && m.facing(st.row, st.letter) == null)
                SeatMap.Seat(
                    st.row, st.letter, st.cabin, c.x, c.y, c.w, c.h, angle, back,
                    marks.mapNotNull { SeatMap.Mark.of(it.key) }.toSet() + listOfNotNull(SeatMap.Mark.EXTRA_LEGROOM.takeIf { extra }),
                )
            }
            val facilities = l.shapes.mapNotNull { sh ->
                val kind = SeatMap.Kind.of(sh.kind.key) ?: return@mapNotNull null
                val boxes = sh.rects.map { r ->
                    if (kind.thin) SeatMap.Cells(cx(r.x), if (sh.front) cy(r.y) else cy(r.y + r.h / 2f), cx(r.right) - cx(r.x), 0)
                    else SeatMap.Cells(cx(r.x), cy(r.y), cx(r.right) - cx(r.x), cy(r.bottom) - cy(r.y))
                }
                SeatMap.Facility(kind, boxes)
            }
            val doors = l.doors.map { SeatMap.Door(!it.left, cy(it.y), maxOf(1, n(it.h))) } +
                l.placed.flatMap { p ->
                    p.lines.flatMap { line ->
                        listOfNotNull(
                            SeatMap.Door(false, cy(line.y), maxOf(1, n(line.h))).takeIf { line.doorLeft },
                            SeatMap.Door(true, cy(line.y), maxOf(1, n(line.h))).takeIf { line.doorRight },
                        )
                    }
                }
            val wing = m.wingOf(d)?.let { range ->
                val rows = m.rowsOf(d).filter { it in range }
                val top = rows.firstOrNull()?.let { l.rowTop(it) }
                val bottom = rows.lastOrNull()?.let { l.rowBottom(it) }
                if (top == null || bottom == null) null else (cy(top) - 50)..(cy(bottom) + 19)
            }
            val tail = m.tailOf(d)?.let { t -> l.topOf(t)?.let { SeatMap.Taper(cy(it), t.width) } }
            return SeatMap.Deck(n(l.fw), cy(l.cabinEnd), seats, facilities, doors, wing, tail)
        }
        return SeatMap(
            id = m.id,
            main = deck(OldSeatMap.MAIN) ?: SeatMap.Deck(),
            upper = deck(OldSeatMap.UPPER),
            airline = m.airline,
            name = m.name,
            typeCode = m.typeCode,
            wingShape = m.wingShape?.let { SeatMap.WingShape(it.sweep, it.trailing) },
        ).normalized()
    }
}
