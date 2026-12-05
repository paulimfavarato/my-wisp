package io.github.paulimfavarato.mywisp

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Wraps raw 16-bit mono PCM in a WAV container, the format the server expects. */
object Wav {
  const val SAMPLE_RATE = 16_000
  private const val HEADER_BYTES = 44
  private const val BYTES_PER_SAMPLE = 2

  fun encode(pcm: ByteArray, sampleRate: Int = SAMPLE_RATE): ByteArray {
    val buffer = ByteBuffer.allocate(HEADER_BYTES + pcm.size).order(ByteOrder.LITTLE_ENDIAN)
    buffer.put("RIFF".toByteArray(Charsets.US_ASCII))
    buffer.putInt(HEADER_BYTES - 8 + pcm.size)
    buffer.put("WAVE".toByteArray(Charsets.US_ASCII))
    buffer.put("fmt ".toByteArray(Charsets.US_ASCII))
    buffer.putInt(16) // PCM format chunk size
    buffer.putShort(1) // PCM
    buffer.putShort(1) // mono
    buffer.putInt(sampleRate)
    buffer.putInt(sampleRate * BYTES_PER_SAMPLE)
    buffer.putShort(BYTES_PER_SAMPLE.toShort())
    buffer.putShort(16) // bits per sample
    buffer.put("data".toByteArray(Charsets.US_ASCII))
    buffer.putInt(pcm.size)
    buffer.put(pcm)
    return buffer.array()
  }

  fun durationMillis(pcmBytes: Int, sampleRate: Int = SAMPLE_RATE): Long =
    pcmBytes.toLong() * 1000 / (sampleRate * BYTES_PER_SAMPLE)
}
