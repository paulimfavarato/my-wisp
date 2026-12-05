package io.github.paulimfavarato.mywisp

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Puts dictated text into whatever field has input focus, trying the cleanest way first:
 *
 * 1. Commit it like a keyboard would (Android 13+), which works in every editor.
 * 2. Rewrite the focused field's text through accessibility.
 * 3. Paste it from the clipboard.
 * 4. Leave it on the clipboard for the user to paste.
 */
class TextInserter(private val service: AccessibilityService) {
  enum class Outcome { INSERTED, COPIED }

  fun insert(dictated: String): Outcome {
    if (commitLikeAKeyboard(dictated)) return Outcome.INSERTED

    val field = focusedField()
    if (field != null && rewriteField(field, dictated)) return Outcome.INSERTED

    copyToClipboard(dictated)
    if (field != null && field.performAction(AccessibilityNodeInfo.ACTION_PASTE)) return Outcome.INSERTED
    return Outcome.COPIED
  }

  private fun commitLikeAKeyboard(dictated: String): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
    val inputMethod = service.inputMethod ?: return false
    if (!inputMethod.currentInputStarted) return false
    val connection = inputMethod.currentInputConnection ?: return false
    val before = connection.getSurroundingText(1, 0, 0)?.let { it.text.subSequence(0, it.selectionStart.coerceIn(0, it.text.length)) }
    val text = Dictation.joinTo(before, dictated)
    if (text.isEmpty()) return true
    connection.commitText(text, 1, null)
    return true
  }

  private fun focusedField(): AccessibilityNodeInfo? =
    service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }

  private fun rewriteField(field: AccessibilityNodeInfo, dictated: String): Boolean {
    // A password field reports dots, not its real text, so rewriting it would destroy the value.
    if (field.isPassword) return false
    val current = if (field.isShowingHintText) "" else field.text
    val splice = Dictation.splice(current, field.textSelectionStart, field.textSelectionEnd, dictated)
    val setText = Bundle().apply {
      putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, splice.text)
    }
    if (!field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, setText)) return false
    val setCursor = Bundle().apply {
      putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, splice.cursor)
      putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, splice.cursor)
    }
    field.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, setCursor)
    return true
  }

  private fun copyToClipboard(text: String) {
    val clipboard = service.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("my-wisp", text))
  }
}
