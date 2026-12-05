package io.github.paulimfavarato.mywisp

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The floating dictation button: a small pill drawn over other apps.
 *
 * It only draws and reports gestures; [Callbacks] decide what they mean. Gestures on the button:
 * a quick touch is a tap, a touch kept down is a hold, and a touch that moves drags the bubble.
 */
// The bubble docks to a physical screen edge, so left and right are meant literally. Touches on
// the button are reported through Callbacks rather than performClick.
@SuppressLint("RtlHardcoded", "ClickableViewAccessibility")
class BubbleOverlay(
  private val context: Context,
  private val prefs: Prefs,
  private val callbacks: Callbacks,
) {
  interface Callbacks {
    /** A finger landed on the button. Every press ends in [onTap], [onRelease] or [onDrag]. */
    fun onPress()

    /** The finger left quickly without moving. */
    fun onTap()

    /** The finger has stayed down long enough to count as a hold. */
    fun onHold()

    /** The finger left after a hold. */
    fun onRelease()

    /** The press turned into moving the bubble around. */
    fun onDrag()

    fun onConfirm()

    fun onCancel()
  }

  enum class Look { IDLE, LISTENING, HANDS_FREE, WORKING, ERROR }

  private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
  private val handler = Handler(Looper.getMainLooper())
  private val density = context.resources.displayMetrics.density
  private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop * 1.5f

  private val background = GradientDrawable().apply {
    shape = GradientDrawable.RECTANGLE
    cornerRadius = dp(64).toFloat()
    setStroke(dp(1), Color.argb(40, 255, 255, 255))
  }
  private val micIcon = icon(R.drawable.ic_mic)
  private val bars = LevelBarsView(context)
  private val spinner = ProgressBar(context, null, android.R.attr.progressBarStyleSmall).apply {
    indeterminateTintList = ColorStateList.valueOf(Color.WHITE)
  }
  private val button = FrameLayout(context).apply {
    addView(micIcon, centered(dp(24)))
    addView(bars, FrameLayout.LayoutParams(dp(BUTTON_DP), dp(BUTTON_DP)))
    addView(spinner, centered(dp(22)))
    contentDescription = context.getString(R.string.bubble_dictate)
  }
  private val cancelButton = roundButton(R.drawable.ic_close, Color.argb(60, 255, 255, 255), Color.WHITE, R.string.bubble_cancel)
  private val confirmButton = roundButton(R.drawable.ic_check, Color.WHITE, COLOR_PILL, R.string.bubble_confirm)
  private val root = LinearLayout(context).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
    background = this@BubbleOverlay.background
    val padding = dp(PADDING_DP)
    setPadding(padding, padding, padding, padding)
    elevation = dp(6).toFloat()
    addView(cancelButton, LinearLayout.LayoutParams(dp(SIDE_BUTTON_DP), dp(SIDE_BUTTON_DP)).apply { marginStart = dp(4) })
    addView(button, LinearLayout.LayoutParams(dp(BUTTON_DP), dp(BUTTON_DP)))
    addView(confirmButton, LinearLayout.LayoutParams(dp(SIDE_BUTTON_DP), dp(SIDE_BUTTON_DP)).apply { marginEnd = dp(4) })
  }

  private val layout = WindowManager.LayoutParams(
    WindowManager.LayoutParams.WRAP_CONTENT,
    WindowManager.LayoutParams.WRAP_CONTENT,
    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
    PixelFormat.TRANSLUCENT,
  ).apply {
    // Position in whole-screen coordinates; clamping against the bars is done by hand below.
    fitInsetsTypes = 0
    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
    title = "my-wisp"
  }

  private var attached = false
  private var look = Look.IDLE

  init {
    button.setOnTouchListener(ButtonTouch())
    cancelButton.setOnClickListener {
      it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
      callbacks.onCancel()
    }
    confirmButton.setOnClickListener {
      it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
      callbacks.onConfirm()
    }
    applyLook()
  }

  fun show() {
    if (attached) return
    dock()
    windowManager.addView(root, layout)
    attached = true
  }

  fun hide() {
    if (!attached) return
    windowManager.removeView(root)
    attached = false
  }

  fun setLook(newLook: Look) {
    if (look == newLook) return
    look = newLook
    if (newLook != Look.LISTENING && newLook != Look.HANDS_FREE) bars.reset()
    applyLook()
  }

  fun setLevel(level: Float) = bars.push(level)

  /** Re-docks the bubble after the screen changed size, e.g. on rotation. */
  fun onScreenChanged() {
    if (!attached) return
    dock()
    windowManager.updateViewLayout(root, layout)
  }

  private fun applyLook() {
    micIcon.visibility = visibleIf(look == Look.IDLE || look == Look.ERROR)
    bars.visibility = visibleIf(look == Look.LISTENING || look == Look.HANDS_FREE)
    spinner.visibility = visibleIf(look == Look.WORKING)
    cancelButton.visibility = if (look == Look.HANDS_FREE) View.VISIBLE else View.GONE
    confirmButton.visibility = if (look == Look.HANDS_FREE) View.VISIBLE else View.GONE
    background.setColor(
      when (look) {
        Look.ERROR -> COLOR_ERROR
        Look.LISTENING -> COLOR_LISTENING
        else -> COLOR_PILL
      },
    )
    root.alpha = if (look == Look.IDLE) 0.9f else 1f
  }

  /** Sticks the bubble to its saved screen edge and height. */
  private fun dock() {
    val screen = windowManager.currentWindowMetrics
    val insets = screen.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
    val pillHeight = dp(BUTTON_DP + 2 * PADDING_DP)
    val top = insets.top + dp(EDGE_MARGIN_DP)
    val bottom = (screen.bounds.height() - insets.bottom - dp(EDGE_MARGIN_DP) - pillHeight).coerceAtLeast(top)
    layout.gravity = Gravity.TOP or if (prefs.bubbleOnRight) Gravity.RIGHT else Gravity.LEFT
    layout.x = dp(EDGE_MARGIN_DP) + if (prefs.bubbleOnRight) insets.right else insets.left
    layout.y = (prefs.bubbleHeightFraction * screen.bounds.height()).roundToInt().coerceIn(top, bottom)
  }

  private inner class ButtonTouch : View.OnTouchListener {
    private var downX = 0f
    private var downY = 0f
    private var grabX = 0f
    private var grabY = 0f
    private var dragging = false
    private var holding = false
    private val holdTimer = Runnable {
      holding = true
      root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
      callbacks.onHold()
    }

    override fun onTouch(view: View, event: MotionEvent): Boolean {
      when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
          downX = event.rawX
          downY = event.rawY
          dragging = false
          holding = false
          handler.postDelayed(holdTimer, HOLD_MILLIS)
          root.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
          callbacks.onPress()
        }
        MotionEvent.ACTION_MOVE -> {
          // Once a hold has begun the finger may wobble freely; it no longer starts a drag.
          if (!dragging && !holding && (abs(event.rawX - downX) > touchSlop || abs(event.rawY - downY) > touchSlop)) {
            handler.removeCallbacks(holdTimer)
            dragging = true
            beginDrag()
            callbacks.onDrag()
          }
          if (dragging) dragTo(event.rawX, event.rawY)
        }
        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
          handler.removeCallbacks(holdTimer)
          when {
            dragging -> endDrag()
            holding -> callbacks.onRelease()
            event.actionMasked == MotionEvent.ACTION_UP -> callbacks.onTap()
            else -> callbacks.onDrag() // A cancelled touch abandons the press, like a drag does.
          }
        }
      }
      return true
    }

    private fun beginDrag() {
      val location = IntArray(2)
      root.getLocationOnScreen(location)
      grabX = downX - location[0]
      grabY = downY - location[1]
      layout.gravity = Gravity.TOP or Gravity.LEFT
    }

    private fun dragTo(rawX: Float, rawY: Float) {
      val bounds = windowManager.currentWindowMetrics.bounds
      layout.x = (rawX - grabX).roundToInt().coerceIn(0, (bounds.width() - root.width).coerceAtLeast(0))
      layout.y = (rawY - grabY).roundToInt().coerceIn(0, (bounds.height() - root.height).coerceAtLeast(0))
      windowManager.updateViewLayout(root, layout)
    }

    private fun endDrag() {
      val bounds = windowManager.currentWindowMetrics.bounds
      prefs.bubbleOnRight = layout.x + root.width / 2 > bounds.width() / 2
      prefs.bubbleHeightFraction = layout.y.toFloat() / bounds.height()
      dock()
      windowManager.updateViewLayout(root, layout)
    }
  }

  private fun icon(drawable: Int) = ImageView(context).apply {
    setImageResource(drawable)
    imageTintList = ColorStateList.valueOf(Color.WHITE)
  }

  private fun roundButton(drawable: Int, fill: Int, tint: Int, description: Int) = ImageView(context).apply {
    setImageResource(drawable)
    imageTintList = ColorStateList.valueOf(tint)
    background = GradientDrawable().apply {
      shape = GradientDrawable.OVAL
      setColor(fill)
    }
    val padding = dp(9)
    setPadding(padding, padding, padding, padding)
    contentDescription = context.getString(description)
  }

  private fun centered(size: Int) = FrameLayout.LayoutParams(size, size, Gravity.CENTER)

  private fun visibleIf(condition: Boolean) = if (condition) View.VISIBLE else View.INVISIBLE

  private fun dp(value: Int) = (value * density).roundToInt()

  private companion object {
    const val BUTTON_DP = 48
    const val SIDE_BUTTON_DP = 40
    const val PADDING_DP = 4
    const val EDGE_MARGIN_DP = 8
    const val HOLD_MILLIS = 300L
    val COLOR_PILL = Color.argb(235, 28, 28, 30)
    val COLOR_LISTENING = Color.argb(245, 124, 92, 255)
    val COLOR_ERROR = Color.argb(245, 215, 58, 49)
  }
}
