package io.github.paulimfavarato.mywisp

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Captures microphone audio as 16 kHz mono 16-bit PCM on its own thread.
 *
 * Callbacks run on the capture thread. A recorder is used once: [start], then [stop] or [cancel].
 */
class Recorder(private val listener: Listener) {
  interface Listener {
    /** Loudness of the latest chunk, 0..1. */
    fun onLevel(level: Float)

    /** The microphone could not be opened or stopped delivering audio. */
    fun onFailure()

    /** The recording reached [MAX_MILLIS] and stopped by itself. */
    fun onLimitReached()
  }

  @Volatile private var cancelled = false
  @Volatile private var stopAt = Long.MAX_VALUE
  private val capturing: Boolean get() = !cancelled && SystemClock.elapsedRealtime() < stopAt
  private val pcm = ByteArrayOutputStream()
  private var peak = 0
  private var thread: Thread? = null

  fun start() {
    thread = Thread(::capture, "mywisp-recorder").also { it.start() }
  }

  /**
   * Stops capturing and returns what was recorded. Blocks for a moment: the microphone keeps
   * running for [TAIL_MILLIS] so the end of the last word is not clipped.
   */
  fun stop(): Recording {
    stopAt = SystemClock.elapsedRealtime() + TAIL_MILLIS
    thread?.join(STOP_TIMEOUT_MILLIS)
    cancelled = true
    return synchronized(pcm) { Recording(pcm.toByteArray(), peak) }
  }

  fun cancel() {
    cancelled = true
  }

  @SuppressLint("MissingPermission") // The service checks RECORD_AUDIO before starting a recorder.
  private fun capture() {
    val minBuffer = AudioRecord.getMinBufferSize(Wav.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
    val record = try {
      AudioRecord(
        MediaRecorder.AudioSource.VOICE_RECOGNITION,
        Wav.SAMPLE_RATE,
        AudioFormat.CHANNEL_IN_MONO,
        AudioFormat.ENCODING_PCM_16BIT,
        maxOf(minBuffer, CHUNK_SAMPLES * 2 * 4),
      )
    } catch (_: RuntimeException) {
      null
    }
    if (record == null || record.state != AudioRecord.STATE_INITIALIZED) {
      record?.release()
      if (capturing) listener.onFailure()
      return
    }

    try {
      record.startRecording()
      if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
        if (capturing) listener.onFailure()
        return
      }
      val chunk = ShortArray(CHUNK_SAMPLES)
      val bytes = ByteArray(CHUNK_SAMPLES * 2)
      var total = 0
      while (capturing) {
        val read = record.read(chunk, 0, chunk.size)
        if (read < 0) {
          if (capturing) listener.onFailure()
          return
        }
        if (read == 0) continue

        var sumSquares = 0.0
        var chunkPeak = 0
        for (i in 0 until read) {
          val sample = chunk[i].toInt()
          bytes[i * 2] = sample.toByte()
          bytes[i * 2 + 1] = (sample shr 8).toByte()
          sumSquares += sample.toDouble() * sample
          chunkPeak = maxOf(chunkPeak, abs(sample))
        }
        synchronized(pcm) {
          pcm.write(bytes, 0, read * 2)
          peak = maxOf(peak, chunkPeak)
        }
        total += read * 2
        listener.onLevel(loudness(sqrt(sumSquares / read)))

        if (Wav.durationMillis(total) >= MAX_MILLIS && capturing) {
          listener.onLimitReached()
          break
        }
      }
    } catch (_: RuntimeException) {
      if (capturing) listener.onFailure()
    } finally {
      try {
        record.stop()
      } catch (_: IllegalStateException) {
        // Never started; nothing to stop.
      }
      record.release()
    }
  }

  /** Maps an RMS amplitude onto 0..1 so that normal speech fills most of the meter. */
  private fun loudness(rms: Double): Float = (sqrt(rms / FULL_SCALE_RMS)).coerceIn(0.0, 1.0).toFloat()

  /** Raw PCM plus the loudest sample seen; a peak of zero means the microphone delivered silence. */
  class Recording(val pcm: ByteArray, val peak: Int) {
    val millis: Long get() = Wav.durationMillis(pcm.size)
  }

  companion object {
    const val MAX_MILLIS = 5 * 60 * 1000L
    private const val CHUNK_SAMPLES = 800 // 50 ms
    private const val FULL_SCALE_RMS = 6000.0
    private const val TAIL_MILLIS = 150L
    private const val STOP_TIMEOUT_MILLIS = 1500L
  }
}
