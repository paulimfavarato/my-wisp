package io.github.paulimfavarato.mywisp

import org.junit.Assert.assertEquals
import org.junit.Test

class DictationTest {
  @Test fun `phrase starts an empty field as is`() {
    assertEquals("Olá mundo.", Dictation.joinTo("", " Olá mundo. "))
    assertEquals("Olá mundo.", Dictation.joinTo(null, "Olá mundo."))
  }

  @Test fun `phrase is separated from the previous word`() {
    assertEquals(" tudo bem?", Dictation.joinTo("Oi.", "tudo bem?"))
  }

  @Test fun `no extra space after whitespace or an opening bracket`() {
    assertEquals("tudo bem?", Dictation.joinTo("Oi. ", "tudo bem?"))
    assertEquals("tudo bem?", Dictation.joinTo("Oi.\n", "tudo bem?"))
    assertEquals("nota", Dictation.joinTo("texto (", "nota"))
  }

  @Test fun `no space before closing punctuation`() {
    assertEquals(", certo", Dictation.joinTo("Oi", ", certo"))
  }

  @Test fun `blank dictation inserts nothing`() {
    assertEquals("", Dictation.joinTo("Oi", "   "))
  }

  @Test fun `splice inserts at the cursor`() {
    assertEquals(Dictation.Splice("Oi mundo aí", 8), Dictation.splice("Oi aí", 2, 2, "mundo"))
  }

  @Test fun `splice replaces the selection, even a reversed one`() {
    assertEquals(Dictation.Splice("Oi mundo", 8), Dictation.splice("Oi você", 3, 7, "mundo"))
    assertEquals(Dictation.Splice("Oi mundo", 8), Dictation.splice("Oi você", 7, 3, "mundo"))
  }

  @Test fun `splice appends when the cursor is unknown`() {
    assertEquals(Dictation.Splice("Oi mundo", 8), Dictation.splice("Oi", -1, -1, "mundo"))
    assertEquals(Dictation.Splice("mundo", 5), Dictation.splice(null, -1, -1, "mundo"))
    assertEquals(Dictation.Splice("Oi mundo", 8), Dictation.splice("Oi", 5, 9, "mundo"))
  }
}
