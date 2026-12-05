package io.github.paulimfavarato.mywisp

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class WavTest {
  @Test fun `header describes 16 kHz mono 16-bit PCM`() {
    val pcm = ByteArray(3200) { it.toByte() }
    val wav = Wav.encode(pcm)
    val header = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)

    assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
    assertEquals(wav.size - 8, header.getInt(4))
    assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
    assertEquals(1, header.getShort(20).toInt()) // PCM
    assertEquals(1, header.getShort(22).toInt()) // mono
    assertEquals(16_000, header.getInt(24))
    assertEquals(32_000, header.getInt(28)) // bytes per second
    assertEquals(16, header.getShort(34).toInt())
    assertEquals(pcm.size, header.getInt(40))
    assertArrayEquals(pcm, wav.copyOfRange(44, wav.size))
  }

  @Test fun `duration follows the byte count`() {
    assertEquals(1000, Wav.durationMillis(32_000))
    assertEquals(250, Wav.durationMillis(8_000))
  }
}
