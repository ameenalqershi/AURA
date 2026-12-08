package dev.aura.player

import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import kotlin.math.abs
import kotlin.math.min

internal class DesignRenderer(private val paths: List<Path>) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glyphMatrix = Matrix()
    private val sizedGlyphs = mutableMapOf<Pair<Int, Float>, Path>()

    private fun glyphPath(glyph: Glyph): Path = sizedGlyphs.getOrPut(glyph.path to glyph.size) {
        // Older hardware canvases cache a normalized glyph at roughly one pixel.
        // Expand its contour before submitting it, and invert Figma's baseline axis.
        glyphMatrix.setScale(glyph.size, -glyph.size)
        Path().also { paths[glyph.path].transform(glyphMatrix, it) }
    }

    fun draw(canvas: Canvas, layer: Layer, viewWidth: Float, viewHeight: Float) {
        val scale = min(viewWidth / layer.width, viewHeight / layer.height)
        val saved = canvas.save()
        canvas.translate((viewWidth - layer.width * scale) / 2, (viewHeight - layer.height * scale) / 2)
        canvas.scale(scale, scale)
        drawLayer(canvas, layer)
        canvas.restoreToCount(saved)
    }

    private fun drawLayer(canvas: Canvas, layer: Layer) {
        if (!layer.visible) return
        drawGeometry(canvas, layer.fill)
        layer.fill.color?.let { color ->
            paint.color = color
            for (glyph in layer.glyphs) {
                val saved = canvas.save()
                canvas.translate(glyph.x, glyph.y)
                canvas.drawPath(glyphPath(glyph), paint)
                canvas.restoreToCount(saved)
            }
        }
        if (layer.children.isNotEmpty()) {
            val saved = canvas.save()
            if (layer.clipsChildren) {
                val outline = layer.fill.paths.firstOrNull()
                if (outline == null) canvas.clipRect(0f, 0f, layer.width, layer.height)
                else canvas.clipPath(paths[outline])
            }
            for (child in layer.children) {
                val origin = canvas.save()
                canvas.concat(child.matrix)
                drawLayer(canvas, child)
                canvas.restoreToCount(origin)
            }
            canvas.restoreToCount(saved)
        }
        // The stroke geometry already contains the expanded cap and join contours.
        drawGeometry(canvas, layer.stroke)
    }

    private fun drawGeometry(canvas: Canvas, geometry: Geometry) {
        paint.color = geometry.color ?: return
        for (path in geometry.paths) canvas.drawPath(paths[path], paint)
    }
}

internal fun Layer.previewTarget(viewX: Float, viewY: Float, viewWidth: Int, viewHeight: Int): String? {
    val scale = min(viewWidth / width, viewHeight / height)
    val px = (viewX - (viewWidth - width * scale) / 2) / scale
    val py = (viewY - (viewHeight - height * scale) / 2) / scale
    val hit = children.lastOrNull { px >= it.x && px < it.x + it.width && py >= it.y && py < it.y + it.height } ?: return null
    if (hit.name == "Bottom navigation" || hit.name == "RTL navigation") {
        val tab = hit.children.filter { it.name.startsWith("Icon/") }
            .minByOrNull { abs(px - hit.x - it.x - it.width / 2) } ?: return null
        return when (tab.name) {
            "Icon/video" -> "1:6"
            "Icon/music" -> "3:6"
            "Icon/list" -> "3:495"
            "Icon/lock" -> "3:803"
            "Icon/settings" -> "3:1609"
            else -> null
        }
    }
    if (id != "1:6") return null
    return when {
        hit.name == "Icon/more" -> "index"
        hit.name == "Icon/search" -> "1:402"
        hit.name == "Icon/sort" -> "1:477"
        hit.name == "Chip/Folders" -> "1:113"
        hit.name == "Featured playback" || hit.name.startsWith("Video / ") -> "1:723"
        else -> null
    }
}
