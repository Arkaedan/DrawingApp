package app.drawingapp.canvas

import app.drawingapp.model.Bounds

/**
 * Which part of the infinite canvas is on screen.
 * screen = world * scale + offset
 */
data class Viewport(
    val scale: Float = 1f,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
) {
    fun toWorldX(screenX: Float) = (screenX - offsetX) / scale
    fun toWorldY(screenY: Float) = (screenY - offsetY) / scale
    fun toScreenX(worldX: Float) = worldX * scale + offsetX
    fun toScreenY(worldY: Float) = worldY * scale + offsetY

    fun panBy(dx: Float, dy: Float) = copy(offsetX = offsetX + dx, offsetY = offsetY + dy)

    /** Zoom by [factor], keeping the world point under the screen point (focusX, focusY) still. */
    fun zoomBy(factor: Float, focusX: Float, focusY: Float): Viewport {
        val newScale = (scale * factor).coerceIn(MIN_SCALE, MAX_SCALE)
        val applied = newScale / scale
        return Viewport(
            scale = newScale,
            offsetX = focusX - (focusX - offsetX) * applied,
            offsetY = focusY - (focusY - offsetY) * applied,
        )
    }

    companion object {
        const val MIN_SCALE = 0.05f
        const val MAX_SCALE = 40f

        /**
         * A viewport that shows [content] centred in a view of the given size,
         * with [padding] pixels around it, never zoomed in past 100%.
         */
        fun fit(content: Bounds, viewWidth: Float, viewHeight: Float, padding: Float): Viewport {
            val availW = (viewWidth - 2 * padding).coerceAtLeast(1f)
            val availH = (viewHeight - 2 * padding).coerceAtLeast(1f)
            val scale = minOf(
                availW / content.width.coerceAtLeast(1f),
                availH / content.height.coerceAtLeast(1f),
                1f,
            ).coerceIn(MIN_SCALE, MAX_SCALE)
            return Viewport(
                scale = scale,
                offsetX = viewWidth / 2f - content.centerX * scale,
                offsetY = viewHeight / 2f - content.centerY * scale,
            )
        }
    }
}
