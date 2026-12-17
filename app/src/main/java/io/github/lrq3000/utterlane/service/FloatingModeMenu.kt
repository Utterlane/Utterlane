package io.github.lrq3000.utterlane.service

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import io.github.lrq3000.utterlane.R

internal enum class FloatingMode(val label: Int, val glyph: Int) {
    TRANSCRIBE(R.string.floating_mode_transcribe, R.drawable.ic_mic),
    ASSISTANT(R.string.floating_mode_assistant, R.drawable.ic_assistant)
}

/** A visual-only window: the microphone retains the entire pointer stream. */
internal class FloatingModeMenu(
    private val context: Context,
    private val windows: WindowManager
) {
    private var window: FrameLayout? = null
    private val bounds = RectF()
    private var mic: FloatingControlGeometry.ModeTarget? = null
    private var targets = emptyList<FloatingControlGeometry.ModeTarget>()
    private var buttons = emptyList<ImageView>()

    fun show(geometry: FloatingControlGeometry, micX: Int, micY: Int, micRadius: Int) {
        hide()
        val positions = geometry.modeTargets(micX, micY, micRadius, context.resources.displayMetrics.density)
        if (positions.size != FloatingMode.entries.size) return
        val radius = positions.first().radius
        val left = minOf(micX, positions.minOf { it.x } - radius)
        val top = minOf(micY, positions.minOf { it.y } - radius)
        val width = maxOf(micX, positions.maxOf { it.x } + radius) - left
        val height = maxOf(micY, positions.maxOf { it.y } + radius) - top
        val container = FrameLayout(context).apply { clipChildren = false; clipToPadding = false }
        val options = FloatingMode.entries.zip(positions).map { (mode, target) ->
            ImageView(context).apply {
                contentDescription = context.getString(mode.label)
                setImageResource(mode.glyph)
                setColorFilter(Color.WHITE)
                scaleType = ImageView.ScaleType.FIT_CENTER
                val padding = radius / 2
                setPadding(padding, padding, padding, padding)
                background = circle(false)
                alpha = 0f
                translationX = (micX - target.x).toFloat()
                translationY = (micY - target.y).toFloat()
                container.addView(this, FrameLayout.LayoutParams(2 * radius, 2 * radius, Gravity.TOP or Gravity.LEFT).apply {
                    leftMargin = target.x - radius - left
                    topMargin = target.y - radius - top
                })
            }
        }
        val params = WindowManager.LayoutParams(width, height, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            x = left
            y = top
            if (Build.VERSION.SDK_INT >= 30) {
                setFitInsetsTypes(0)
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= 28) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        try { windows.addView(container, params) } catch (_: WindowManager.BadTokenException) { return }
        window = container
        bounds.set(left.toFloat(), top.toFloat(), (left + width).toFloat(), (top + height).toFloat())
        mic = FloatingControlGeometry.ModeTarget(micX, micY, micRadius)
        targets = positions
        buttons = options
        for (button in buttons) {
            button.animate().alpha(1f).translationX(0f).translationY(0f).setDuration(150L)
                .setInterpolator(DecelerateInterpolator()).start()
        }
    }

    fun highlight(x: Float, y: Float) {
        val index = hit(x, y)
        for ((position, button) in buttons.withIndex()) {
            val selected = position == index
            if (button.isSelected == selected) continue
            button.isSelected = selected
            button.background = circle(selected)
        }
    }

    fun finish(x: Float?, y: Float?): FloatingMode? {
        val index = if (x != null && y != null) hit(x, y) else -1
        hide()
        return FloatingMode.entries.getOrNull(index)
    }

    private fun hit(x: Float, y: Float): Int {
        if (!bounds.contains(x, y) || mic?.contains(x, y) != false) return -1
        // Use the animation's current position and the topmost visible circle when they overlap.
        return buttons.indices.reversed().firstOrNull { index ->
            val button = buttons[index]
            button.alpha > 0f && targets[index].contains(x - button.translationX, y - button.translationY)
        } ?: -1
    }

    private fun hide() {
        val container = window ?: return
        for (button in buttons) button.animate().cancel()
        window = null
        bounds.setEmpty()
        mic = null
        targets = emptyList()
        buttons = emptyList()
        try { windows.removeViewImmediate(container) } catch (_: IllegalArgumentException) { /* Already detached. */ }
    }

    private fun circle(selected: Boolean) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(if (selected) 0xFF006871.toInt() else 0xFF28385A.toInt())
        if (selected) setStroke((2 * context.resources.displayMetrics.density).toInt().coerceAtLeast(1), Color.WHITE)
    }
}
