package dev.readonmob.reader

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** How thick the cover of a book is that fills the screen, and the cover of a drawn journal. */
internal val PAGE_BOARD = 6.dp
internal val JOURNAL_BOARD = 3.dp

/** The free edge of a turning cover: [face] is where its picture ends and [back] is where its other side ends, both from the top. */
internal class BoardEdge(val face: Pair<Offset, Offset>, val back: Pair<Offset, Offset>) {
    companion object {
        /** The same board, hinge and eye as in [turned]. Null while the cover lies flat or nearly flat, because its front hides the edge then. */
        fun of(room: Rect, degrees: Float, atLeft: Boolean, eye: Float, thick: Float): BoardEdge? {
            val angle = Math.toRadians(abs(degrees).toDouble())
            val up = sin(angle).toFloat()
            val along = cos(angle).toFloat()
            if (up < 0.01f || thick <= 0f) return null
            val away = room.width * eye
            fun corners(x: Float, near: Float): Pair<Offset, Offset> {
                val larger = away / (away - near)
                val across = if (atLeft) room.left + x * larger else room.right - x * larger
                val half = room.height / 2 * larger
                return Offset(across, room.center.y - half) to Offset(across, room.center.y + half)
            }
            val face = corners(room.width * along, room.width * up)
            val back = corners(room.width * along + thick * up, room.width * up - thick * along)
            val seen = if (atLeft) back.first.x > face.first.x else back.first.x < face.first.x
            return if (seen) BoardEdge(face, back) else null
        }
    }
}

/** Draws the edge in the color of the cover. It faces the reader while the cover stands, and gets darker as it lies down. */
internal fun DrawScope.boardEdge(room: Rect, degrees: Float, atLeft: Boolean, eye: Float, thick: Float, color: Color) {
    val edge = BoardEdge.of(room, degrees, atLeft, eye, thick) ?: return
    val side = Path().apply {
        moveTo(edge.face.first.x, edge.face.first.y)
        lineTo(edge.back.first.x, edge.back.first.y)
        lineTo(edge.back.second.x, edge.back.second.y)
        lineTo(edge.face.second.x, edge.face.second.y)
        close()
    }
    val up = sin(Math.toRadians(abs(degrees).toDouble())).toFloat()
    drawPath(side, color)
    drawPath(side, Color.Black, alpha = 0.12f + 0.4f * (1 - up))
    // Where the front bends into the edge, the cloth catches a little light.
    drawLine(Color.White, edge.face.first, edge.face.second, 1.dp.toPx(), alpha = 0.35f * up)
}
