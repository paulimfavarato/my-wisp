package io.github.paulimfavarato.mywisp

import android.content.Context
import android.content.SharedPreferences

/** The app's saved settings, shared by the setup screen and the dictation service. */
class Prefs(context: Context) {
  private val store: SharedPreferences =
    context.applicationContext.getSharedPreferences("mywisp", Context.MODE_PRIVATE)

  var serverUrl: String
    get() = store.getString(KEY_SERVER_URL, null) ?: BuildConfig.DEFAULT_SERVER_URL
    set(value) = store.edit().putString(KEY_SERVER_URL, value.trim().trimEnd('/')).apply()

  var token: String
    get() = store.getString(KEY_TOKEN, "").orEmpty()
    set(value) = store.edit().putString(KEY_TOKEN, value.trim()).apply()

  /** Show the bubble all the time instead of only while the keyboard is open. */
  var alwaysShow: Boolean
    get() = store.getBoolean(KEY_ALWAYS_SHOW, false)
    set(value) = store.edit().putBoolean(KEY_ALWAYS_SHOW, value).apply()

  var bubbleOnRight: Boolean
    get() = store.getBoolean(KEY_BUBBLE_RIGHT, true)
    set(value) = store.edit().putBoolean(KEY_BUBBLE_RIGHT, value).apply()

  /** Vertical position of the bubble as a fraction of the screen height. */
  var bubbleHeightFraction: Float
    get() = store.getFloat(KEY_BUBBLE_Y, 0.45f)
    set(value) = store.edit().putFloat(KEY_BUBBLE_Y, value.coerceIn(0f, 1f)).apply()

  fun onChange(listener: SharedPreferences.OnSharedPreferenceChangeListener) =
    store.registerOnSharedPreferenceChangeListener(listener)

  fun removeOnChange(listener: SharedPreferences.OnSharedPreferenceChangeListener) =
    store.unregisterOnSharedPreferenceChangeListener(listener)

  companion object {
    const val KEY_ALWAYS_SHOW = "always_show"
    private const val KEY_SERVER_URL = "server_url"
    private const val KEY_TOKEN = "token"
    private const val KEY_BUBBLE_RIGHT = "bubble_right"
    private const val KEY_BUBBLE_Y = "bubble_y"
  }
}
