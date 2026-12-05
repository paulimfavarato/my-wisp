package io.github.paulimfavarato.mywisp

/** Text rules for dropping a dictated phrase into text that is already there. */
object Dictation {
  private const val NO_SPACE_AFTER = "([{\"'“‘¿¡/-"
  private const val NO_SPACE_BEFORE = ".,;:!?)]}…"

  /**
   * Returns [dictated] ready to insert after [before], the text left of the cursor.
   * A separating space is added when the phrase would otherwise glue onto the previous word.
   */
  fun joinTo(before: CharSequence?, dictated: String): String {
    val phrase = dictated.trim()
    if (phrase.isEmpty()) return ""
    val previous = before?.lastOrNull() ?: return phrase
    val needsSpace = !previous.isWhitespace() && previous !in NO_SPACE_AFTER && phrase.first() !in NO_SPACE_BEFORE
    return if (needsSpace) " $phrase" else phrase
  }

  /** The result of replacing a selection inside a field's text. */
  data class Splice(val text: String, val cursor: Int)

  /**
   * Replaces the selection [start, end) of [current] with [dictated]. A missing or invalid
   * selection means the cursor is unknown, so the phrase goes at the end.
   */
  fun splice(current: CharSequence?, start: Int, end: Int, dictated: String): Splice {
    val text = current?.toString().orEmpty()
    val known = start in 0..text.length && end in 0..text.length
    val from = if (known) minOf(start, end) else text.length
    val to = if (known) maxOf(start, end) else text.length
    val inserted = joinTo(text.substring(0, from), dictated)
    return Splice(text.substring(0, from) + inserted + text.substring(to), from + inserted.length)
  }
}
