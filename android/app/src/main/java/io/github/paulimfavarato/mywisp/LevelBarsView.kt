package io.github.paulimfavarato.mywisp

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View

/** A small scrolling meter: each bar is the loudness of one recent slice of audio. */
@SuppressLint("ViewConstructor") // Only ever built in code by BubbleOverlay.
class LevelBarsView(context: Context) : View(context) {
  private val levels = FloatArray(BARS)
  private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = Color.WHITE
    strokeCap = Paint.Cap.ROUND
  }
  private val density = resources.displayMetrics.density

  /** Adds the newest loudness (0..1) on the right and shifts the rest left. */
  fun push(level: Float) {
    System.arraycopy(levels, 1, levels, 0, BARS - 1)
    levels[BARS - 1] = level.coerceIn(0f, 1f)
    invalidate()
  }

  fun reset() {
    levels.fill(0f)
    invalidate()
  }

  override fun onDraw(canvas: Canvas) {
    val barWidth = BAR_WIDTH_DP * density
    val gap = BAR_GAP_DP * density
    val totalWidth = BARS * barWidth + (BARS - 1) * gap
    val minHeight = barWidth
    val maxHeight = height * MAX_HEIGHT_FRACTION
    val centerY = height / 2f
    var x = (width - totalWidth) / 2f + barWidth / 2f
    paint.strokeWidth = barWidth
    for (level in levels) {
      val half = (minHeight + (maxHeight - minHeight) * level) / 2f - barWidth / 2f
      canvas.drawLine(x, centerY - half.coerceAtLeast(0f), x, centerY + half.coerceAtLeast(0f), paint)
      x += barWidth + gap
    }
  }

  private companion object {
    const val BARS = 5
    const val BAR_WIDTH_DP = 3.5f
    const val BAR_GAP_DP = 3f
    const val MAX_HEIGHT_FRACTION = 0.6f
  }
}
