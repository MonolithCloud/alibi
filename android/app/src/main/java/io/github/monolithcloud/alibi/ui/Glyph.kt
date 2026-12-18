package io.github.monolithcloud.alibi.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The desktop's line icons (src/Glyph.qml, from Folio): drawn on a 24-unit
 * grid with one stroke, square ends and corners unless the desktop rounds
 * its windows.
 */
@Composable
fun Glyph(name: String, color: Color, modifier: Modifier = Modifier, size: Dp = 18.dp) {
    val rounded = LocalChrome.current.rounding > 0
    val path = remember(name, rounded) { PathParser().parsePathString(glyphPath(name, rounded)).toPath() }
    Canvas(modifier.size(size)) {
        val unit = this.size.minDimension / 24f
        scale(unit, unit, pivot = androidx.compose.ui.geometry.Offset.Zero) {
            drawPath(
                path, color,
                style = Stroke(
                    // The path is scaled, not the stroke: 1.6 dp at any size, as on the desktop.
                    width = 1.6.dp.toPx() / unit,
                    cap = if (rounded) StrokeCap.Round else StrokeCap.Square,
                    join = if (rounded) StrokeJoin.Round else StrokeJoin.Miter,
                ),
            )
        }
    }
}

private fun glyphPath(name: String, rounded: Boolean): String {
    val r = if (rounded) 2f else 0f
    fun box(x: Float, y: Float, w: Float, h: Float, rad: Float): String {
        if (rad <= 0) return "M$x ${y}h${w}v${h}h${-w}z"
        val x2 = x + w
        val y2 = y + h
        return "M${x + rad} ${y}H${x2 - rad}Q$x2 $y $x2 ${y + rad}V${y2 - rad}Q$x2 $y2 ${x2 - rad} ${y2}" +
            "H${x + rad}Q$x $y2 $x ${y2 - rad}V${y + rad}Q$x $y ${x + rad} ${y}Z"
    }
    fun page() = if (!rounded) "M6 3h8l4 4v14H6zM14 3v4h4" else "M8 3H14L18 7V19Q18 21 16 21H8Q6 21 6 19V5Q6 3 8 3ZM14 3v4h4"
    fun folderBox() = if (!rounded) "M3 6h7l2 2h9v11H3z" else "M3 8Q3 6 5 6H10L12 8H19Q21 8 21 10V17Q21 19 19 19H5Q3 19 3 17Z"
    return when (name) {
        "note-new" -> page() + "M12 11v6M9 14h6"
        "folder-new" -> folderBox() + "M12 10.5v6M9 13.5h6"
        "folder" -> folderBox()
        "warning" -> "M12 4l9 16H3zM12 10v4M12 16.5v1.5"
        "down" -> "M6 9l6 6 6-6"
        "forward" -> "M9 6l6 6-6 6"
        "back" -> "M15 6l-6 6 6 6"
        "panel-right" -> box(3f, 4f, 18f, 16f, r) + "M15 4v16"
        "panel-left" -> box(3f, 4f, 18f, 16f, r) + "M9 4v16"
        "list" -> "M4 6h16M4 12h16M4 18h16"
        "settings" -> "M4 7h9M17 7h3M4 17h3M11 17h9" + circle(15f, 7f, 2f) + circle(9f, 17f, 2f)
        "sync" -> "M19.5 9A8 8 0 0 0 5.2 7.5M4.5 15a8 8 0 0 0 14.3 1.5M5 3.5v4h4M19 20.5v-4h-4"
        "sync-off" -> "M19.5 9A8 8 0 0 0 5.2 7.5M4.5 15a8 8 0 0 0 14.3 1.5M5 3.5v4h4M19 20.5v-4h-4M4 4l16 16"
        "trash" -> "M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13"
        "close" -> "M6 6l12 12M18 6L6 18"
        // The bar over the keyboard.
        "bullets" -> circle(5f, 7f, 1f) + circle(5f, 12f, 1f) + circle(5f, 17f, 1f) + "M9 7h11M9 12h11M9 17h11"
        "numbers" -> "M4 5h1.5v4M4 9h3M4 14.5q0-1 1.25-1t1.25 1q0 .8-2.5 2.5h2.5M10 7h10M10 12h10M10 17h10"
        "todo" -> box(4f, 4f, 16f, 16f, r) + "M8 12l3 3 5-6"
        "quote" -> "M5 5v14M9 7h10M9 12h10M9 17h7"
        "code" -> "M8 8l-4 4 4 4M16 8l4 4-4 4M13.5 6l-3 12"
        "plus" -> "M12 5v14M5 12h14"
        "wiki-link" -> "M8 5H5v14h3M16 5h3v14h-3M10 5H8v14h2M14 5h2v14h-2"
        "web-link" -> "M10 14a4 4 0 0 0 5.66 0l3-3a4 4 0 0 0-5.66-5.66l-1 1M14 10a4 4 0 0 0-5.66 0l-3 3a4 4 0 0 0 5.66 5.66l1-1"
        "up" -> "M6 15l6-6 6 6"
        "keyboard-down" -> box(3f, 4f, 18f, 11f, r) + "M7 8h1M11 8h2M16 8h1M7 11.5h10M9 18.5l3 2.5 3-2.5"
        "check" -> "M5 12l5 5 9-10"
        else -> page()
    }
}

private fun circle(cx: Float, cy: Float, r: Float) =
    "M${cx - r} ${cy}a$r $r 0 1 0 ${2 * r} 0a$r $r 0 1 0 ${-2 * r} 0"
