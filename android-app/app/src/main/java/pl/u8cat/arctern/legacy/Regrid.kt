package pl.u8cat.arctern.legacy

import pl.u8cat.arctern.data.SeatMap
import kotlin.math.roundToInt

/**
 * Old seat maps ([OldSeatMap]: rows in sections with places between them) as today's, on the grid: each deck as
 * [OldLayout] lays it out in whole cells. Each seat there is (not one marked missing, nor one a facility stands in)
 * keeps its cells, cabin, turn and marks, one facing backward turned round; each facility its boxes (a partition's or a
 * curtain's squares a line across the middle of their line, at its front when it has doors); the doors of the places'
 * lines and those beside seats are doors over their line's or seat's cells; the wing's rows its cells from 50 cm before
 * its first row to 20 cm behind its last; a taper of the map's own starts where its row or line does.
 */
object Regrid {
    fun convert(old: OldSeatMap): SeatMap {
        val m = old.normalized()
        fun deck(d: Int): SeatMap.Deck? {
            if (m.sectionsOf(d).isEmpty()) return null
            val l = OldLayout(m, d, m.typeCode)
            fun cx(v: Float) = ((v - l.fx) / OldLayout.CELL).roundToInt()
            fun cy(v: Float) = ((v - l.nose) / OldLayout.CELL).roundToInt()
            fun n(v: Float) = (v / OldLayout.CELL).roundToInt()
            val seats = l.seats.filter { m.hasSeat(it.row, it.letter) }.map { st ->
                val marks = m.marksOf(st.id)
                val back = OldSeatMap.Mark.FACES_BACK in marks
                // Drawn turned as old maps drew them: toward an aisle, or round less that when facing backward.
                val angle = (if (back) st.turn - 180f else st.turn).roundToInt().coerceIn(-60, 60)
                SeatMap.Seat(
                    st.row, st.letter, st.cabin, cx(st.box.x), cy(st.box.y), n(st.box.w), n(st.box.h), angle, back,
                    marks.mapNotNull { SeatMap.Mark.of(it.key) }.toSet(),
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
