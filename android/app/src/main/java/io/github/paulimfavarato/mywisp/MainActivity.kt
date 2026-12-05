package io.github.paulimfavarato.mywisp

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.EditText
import android.widget.Switch
import android.widget.TextView
import kotlin.concurrent.thread

/** The setup screen: permissions, the server address, and a field to try dictation in. */
class MainActivity : Activity() {
  private lateinit var prefs: Prefs
  private lateinit var microphoneStatus: TextView
  private lateinit var microphoneButton: Button
  private lateinit var accessibilityStatus: TextView
  private lateinit var accessibilityButton: Button
  private lateinit var testButton: Button
  private lateinit var testResult: TextView

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    setContentView(R.layout.activity_main)
    prefs = Prefs(this)

    // The window draws edge to edge, so keep the content clear of the system bars and keyboard.
    findViewById<View>(R.id.scroll).setOnApplyWindowInsetsListener { view, insets ->
      val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
      view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
      // The keyboard just changed the visible area; bring the field being typed in back into it.
      view.post { currentFocus?.let { it.requestRectangleOnScreen(Rect(0, 0, it.width, it.height)) } }
      WindowInsets.CONSUMED
    }

    microphoneStatus = findViewById(R.id.microphone_status)
    microphoneButton = findViewById(R.id.microphone_button)
    accessibilityStatus = findViewById(R.id.accessibility_status)
    accessibilityButton = findViewById(R.id.accessibility_button)
    testButton = findViewById(R.id.test_button)
    testResult = findViewById(R.id.test_result)

    microphoneButton.setOnClickListener { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), MICROPHONE_REQUEST) }
    accessibilityButton.setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }

    findViewById<EditText>(R.id.server_url).apply {
      setText(prefs.serverUrl)
      afterTextChanged { prefs.serverUrl = it }
    }
    findViewById<EditText>(R.id.token).apply {
      setText(prefs.token)
      afterTextChanged { prefs.token = it }
    }
    testButton.setOnClickListener { testConnection() }

    findViewById<Switch>(R.id.always_show).apply {
      isChecked = prefs.alwaysShow
      setOnCheckedChangeListener { _, checked -> prefs.alwaysShow = checked }
    }
  }

  override fun onResume() {
    super.onResume()
    refreshPermissions()
  }

  override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
    super.onRequestPermissionsResult(requestCode, permissions, grantResults)
    if (requestCode != MICROPHONE_REQUEST) return
    refreshPermissions()
    // After a "don't ask again" the system shows no dialog; the app's settings page is the way in.
    if (!hasMicrophone() && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
      startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
    }
  }

  private fun refreshPermissions() {
    val microphone = hasMicrophone()
    microphoneStatus.setStatus(microphone, R.string.setup_granted, R.string.setup_not_granted)
    microphoneButton.visibility = if (microphone) View.GONE else View.VISIBLE

    val service = isServiceEnabled()
    accessibilityStatus.setStatus(service, R.string.setup_enabled, R.string.setup_disabled)
    accessibilityButton.visibility = if (service) View.GONE else View.VISIBLE
  }

  private fun hasMicrophone() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

  private fun isServiceEnabled(): Boolean {
    val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
    val service = ComponentName(this, DictationService::class.java)
    return enabled.split(':').any { ComponentName.unflattenFromString(it) == service }
  }

  private fun testConnection() {
    val client = TranscriptionClient(prefs.serverUrl, prefs.token)
    testButton.isEnabled = false
    testResult.setTextColor(getColor(android.R.color.darker_gray))
    testResult.setText(R.string.setup_testing)
    thread(name = "mywisp-test") {
      val result = runCatching { client.health() }
      runOnUiThread {
        testButton.isEnabled = true
        result.fold(
          onSuccess = { version ->
            testResult.setTextColor(getColor(R.color.ok))
            testResult.text = getString(R.string.setup_test_ok, version)
          },
          onFailure = { error ->
            testResult.setTextColor(getColor(R.color.warning))
            testResult.text = getString(R.string.setup_test_failed, error.message ?: error.javaClass.simpleName)
          },
        )
      }
    }
  }

  private fun TextView.setStatus(ok: Boolean, okText: Int, notOkText: Int) {
    setText(if (ok) okText else notOkText)
    setTextColor(getColor(if (ok) R.color.ok else R.color.warning))
  }

  private fun EditText.afterTextChanged(save: (String) -> Unit) {
    addTextChangedListener(object : TextWatcher {
      override fun beforeTextChanged(text: CharSequence?, start: Int, count: Int, after: Int) = Unit
      override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) = Unit
      override fun afterTextChanged(text: Editable?) = save(text?.toString().orEmpty())
    })
  }

  private companion object {
    const val MICROPHONE_REQUEST = 1
  }
}
