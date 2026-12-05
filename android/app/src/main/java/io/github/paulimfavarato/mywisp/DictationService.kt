package io.github.paulimfavarato.mywisp

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Toast
import java.io.IOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Runs the floating dictation button.
 *
 * It is an accessibility service because that is what lets an app draw over the keyboard, use the
 * microphone while another app is on screen, and type into that app's focused field.
 *
 * A dictation moves through [Phase]: a press starts recording at once (PENDING) and then becomes
 * either hands-free (tap: record until confirmed or cancelled) or push-to-talk (hold: record until
 * released). Either way the audio goes to the server and the transcript is typed into the field.
 */
class DictationService : AccessibilityService(), BubbleOverlay.Callbacks {
  private enum class Phase { IDLE, PENDING, HANDS_FREE, PUSH_TO_TALK, TRANSCRIBING }

  private val main = Handler(Looper.getMainLooper())
  private lateinit var network: ExecutorService
  private lateinit var prefs: Prefs
  private lateinit var bubble: BubbleOverlay
  private lateinit var inserter: TextInserter

  private var phase = Phase.IDLE
  private var recorder: Recorder? = null
  private var keyboardOpen = false
  private var showingError = false

  private val visibilityCheck = Runnable {
    keyboardOpen = windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
    updateVisibility()
  }
  private val clearError = Runnable {
    showingError = false
    if (phase == Phase.IDLE) bubble.setLook(BubbleOverlay.Look.IDLE)
    updateVisibility()
  }
  private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
    if (key == Prefs.KEY_ALWAYS_SHOW) updateVisibility()
  }

  override fun onServiceConnected() {
    network = Executors.newSingleThreadExecutor()
    prefs = Prefs(this)
    bubble = BubbleOverlay(this, prefs, this)
    inserter = TextInserter(this)
    prefs.onChange(prefsListener)
    visibilityCheck.run()
  }

  override fun onUnbind(intent: Intent?): Boolean {
    main.removeCallbacksAndMessages(null)
    recorder?.cancel()
    recorder = null
    phase = Phase.IDLE
    prefs.removeOnChange(prefsListener)
    bubble.hide()
    network.shutdownNow()
    return super.onUnbind(intent)
  }

  override fun onAccessibilityEvent(event: AccessibilityEvent) {
    // Any window change may be the keyboard opening or closing; look again once things settle.
    main.removeCallbacks(visibilityCheck)
    main.postDelayed(visibilityCheck, VISIBILITY_DEBOUNCE_MILLIS)
  }

  override fun onInterrupt() = Unit

  override fun onConfigurationChanged(newConfig: Configuration) {
    super.onConfigurationChanged(newConfig)
    bubble.onScreenChanged()
  }

  // ---- Bubble gestures -------------------------------------------------------------------------

  override fun onPress() {
    if (phase != Phase.IDLE) return
    if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
      openSetup(R.string.error_no_microphone_permission)
      return
    }
    if (prefs.serverUrl.isBlank()) {
      openSetup(R.string.error_no_server)
      return
    }
    startRecording()
  }

  override fun onTap() {
    when (phase) {
      Phase.PENDING -> {
        phase = Phase.HANDS_FREE
        bubble.setLook(BubbleOverlay.Look.HANDS_FREE)
      }
      Phase.HANDS_FREE -> finishRecording()
      else -> Unit
    }
  }

  override fun onHold() {
    if (phase == Phase.PENDING) phase = Phase.PUSH_TO_TALK
  }

  override fun onRelease() {
    if (phase == Phase.PUSH_TO_TALK) finishRecording()
  }

  override fun onDrag() {
    // Moving the bubble was not a request to dictate; a hands-free recording carries on.
    if (phase == Phase.PENDING) discardRecording()
  }

  override fun onConfirm() {
    if (phase == Phase.HANDS_FREE) finishRecording()
  }

  override fun onCancel() {
    if (phase == Phase.HANDS_FREE) discardRecording()
  }

  // ---- Recording -------------------------------------------------------------------------------

  private fun startRecording() {
    main.removeCallbacks(clearError)
    showingError = false
    phase = Phase.PENDING
    bubble.setLook(BubbleOverlay.Look.LISTENING)

    lateinit var started: Recorder
    started = Recorder(object : Recorder.Listener {
      override fun onLevel(level: Float) = onRecorder(started) { bubble.setLevel(level) }
      override fun onFailure() = onRecorder(started) {
        Log.w(TAG, "microphone failed")
        discardRecording()
        fail(getString(R.string.error_microphone))
      }
      override fun onLimitReached() = onRecorder(started) { finishRecording() }
    })
    recorder = started
    started.start()

    // Open the connection while the user is still talking, and warn early if the server is away.
    val client = client()
    network.execute {
      try {
        client.health()
      } catch (error: IOException) {
        main.post { if (recorder === started) toast(getString(R.string.error_server_unreachable)) }
      }
    }
  }

  /** Runs [action] on the main thread unless [source] has been replaced or dropped meanwhile. */
  private fun onRecorder(source: Recorder, action: () -> Unit) {
    main.post { if (recorder === source) action() }
  }

  private fun discardRecording() {
    recorder?.cancel()
    recorder = null
    phase = Phase.IDLE
    bubble.setLook(BubbleOverlay.Look.IDLE)
    updateVisibility()
  }

  private fun finishRecording() {
    val finished = recorder ?: return
    recorder = null
    phase = Phase.TRANSCRIBING
    bubble.setLook(BubbleOverlay.Look.WORKING)

    val client = client()
    network.execute {
      val recording = finished.stop()
      Log.i(TAG, "recorded ${recording.millis} ms, peak ${recording.peak}")
      val result: Result<String?> = when {
        recording.millis < MIN_RECORDING_MILLIS -> Result.success(null)
        recording.peak == 0 -> Result.failure(IOException(getString(R.string.error_silent_microphone)))
        else -> runCatching { client.transcribe(Wav.encode(recording.pcm)) }
      }
      main.post { deliver(result) }
    }
  }

  /** Ends a dictation: [result] holds the transcript, or null when the recording was too short. */
  private fun deliver(result: Result<String?>) {
    if (phase != Phase.TRANSCRIBING) return
    phase = Phase.IDLE
    bubble.setLook(BubbleOverlay.Look.IDLE)
    result.fold(
      onSuccess = { text ->
        // The transcript itself stays out of the log: it is whatever the user dictated.
        when {
          text == null -> Log.i(TAG, "recording too short, dropped")
          text.isEmpty() -> toast(getString(R.string.nothing_recognised))
          else -> {
            val outcome = inserter.insert(text)
            Log.i(TAG, "transcript of ${text.length} chars: $outcome")
            if (outcome == TextInserter.Outcome.COPIED) toast(getString(R.string.copied_instead))
          }
        }
      },
      onFailure = { error ->
        Log.w(TAG, "dictation failed: $error")
        fail(getString(R.string.error_transcription, error.message ?: error.javaClass.simpleName))
      },
    )
    updateVisibility()
  }

  // ---- Helpers ---------------------------------------------------------------------------------

  private fun client() = TranscriptionClient(prefs.serverUrl, prefs.token)

  private fun updateVisibility() {
    if (prefs.alwaysShow || keyboardOpen || phase != Phase.IDLE || showingError) bubble.show() else bubble.hide()
  }

  private fun fail(message: String) {
    toast(message)
    showingError = true
    bubble.setLook(BubbleOverlay.Look.ERROR)
    main.removeCallbacks(clearError)
    main.postDelayed(clearError, ERROR_FLASH_MILLIS)
    updateVisibility()
  }

  private fun openSetup(reason: Int) {
    toast(getString(reason))
    startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
  }

  private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

  private companion object {
    const val TAG = "mywisp"
    const val VISIBILITY_DEBOUNCE_MILLIS = 150L
    const val MIN_RECORDING_MILLIS = 350L
    const val ERROR_FLASH_MILLIS = 1800L
  }
}
