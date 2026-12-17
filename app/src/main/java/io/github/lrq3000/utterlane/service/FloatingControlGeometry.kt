package io.github.lrq3000.utterlane.service

import io.github.lrq3000.utterlane.settings.FloatingButtonSize
import kotlin.math.roundToInt

/** Full-display coordinates, with safe insets applied exactly once by the overlay owner. */
internal class FloatingControlGeometry(
    private val width: Int,
    private val height: Int,
    private val left: Int = 0,
    private val top: Int = 0,
    private val right: Int = 0,
    private val bottom: Int = 0
) {
    fun diameterPx(dp: Int, density: Float, horizontalPadding: Int, verticalPadding: Int): Int {
        val available = minOf(width - left - right - horizontalPadding, height - top - bottom - verticalPadding)
        // Tiny/transient displays may not fit even the minimum preset. Fit the view
        // now, retaining the preferred dp value for when normal bounds return.
        return (FloatingButtonSize.bounded(dp) * density).roundToInt().coerceIn(1, available.coerceAtLeast(1))
    }

    fun clampPosition(x: Int, y: Int, windowWidth: Int, windowHeight: Int, rtl: Boolean): Pair<Int, Int> {
        // LayoutParams.x is measured from START, not necessarily the physical left.
        val start = if (rtl) right else left
        val end = if (rtl) left else right
        return x.coerceIn(start, (width - end - windowWidth).coerceAtLeast(start)) to
            y.coerceIn(top, (height - bottom - windowHeight).coerceAtLeast(top))
    }

    fun physicalLeft(start: Int, windowWidth: Int, rtl: Boolean): Int =
        if (rtl) width - start - windowWidth else start

    fun bottomTarget(size: Int, margin: Int): Triple<Int, Int, Int> {
        val diameter = size.coerceIn(1, minOf(width - left - right, height - top - bottom).coerceAtLeast(1))
        return Triple(left + (width - left - right - diameter).coerceAtLeast(0) / 2,
            (height - bottom - diameter - margin).coerceAtLeast(top), diameter)
    }

    data class ModeTarget(val x: Int, val y: Int, val radius: Int) {
        fun contains(px: Float, py: Float): Boolean =
            (px - x) * (px - x) + (py - y) * (py - y) <= radius * radius
    }

    /** Fan in toward available space and shift the pair together, so targets never overlap. */
    fun modeTargets(x: Int, y: Int, micRadius: Int, density: Float): List<ModeTarget> {
        val radius = (23 * density).roundToInt().coerceAtLeast(1)
        val gap = (8 * density).roundToInt().coerceAtLeast(1)
        val spread = radius + gap / 2
        val distance = micRadius + radius + gap
        val safeRight = width - right
        val safeBottom = height - bottom
        val rooms = listOf(y - top, safeBottom - y, x - left, safeRight - x)
        for (direction in rooms.indices.sortedByDescending(rooms::get)) {
            if (rooms[direction] < distance + radius) continue
            val vertical = direction < 2
            val lower = (if (vertical) left else top) + radius + spread
            val upper = (if (vertical) safeRight else safeBottom) - radius - spread
            if (upper < lower) continue
            val middle = (if (vertical) x else y).coerceIn(lower, upper)
            val fixed = (if (vertical) y else x) + if (direction % 2 == 0) -distance else distance
            return listOf(-spread, spread).map {
                if (vertical) ModeTarget(middle + it, fixed, radius) else ModeTarget(fixed, middle + it, radius)
            }
        }
        return emptyList()
    }
}
