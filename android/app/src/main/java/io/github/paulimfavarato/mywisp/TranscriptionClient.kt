package io.github.paulimfavarato.mywisp

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONException
import org.json.JSONObject

/** Talks to the my-wisp server. Every call blocks, so call it off the main thread. */
class TranscriptionClient(private val baseUrl: String, private val token: String) {
  /** Uploads a WAV recording and returns the transcript (empty when no speech was recognised). */
  @Throws(IOException::class)
  fun transcribe(wav: ByteArray): String {
    val connection = open("/transcribe", TRANSCRIBE_TIMEOUT_MILLIS)
    connection.requestMethod = "POST"
    connection.doOutput = true
    connection.setRequestProperty("Content-Type", "audio/wav")
    connection.setFixedLengthStreamingMode(wav.size)
    connection.outputStream.use { it.write(wav) }
    return readJson(connection).optString("text").trim()
  }

  /** Checks that the server answers and returns the VoxType version it reports. */
  @Throws(IOException::class)
  fun health(): String {
    val json = readJson(open("/health", HEALTH_TIMEOUT_MILLIS))
    if (!json.optBoolean("ok")) throw IOException("o servidor respondeu, mas o VoxType não está disponível")
    return json.optString("voxtype")
  }

  private fun open(path: String, readTimeoutMillis: Int): HttpURLConnection {
    val url = try {
      URL(baseUrl.trimEnd('/') + path)
    } catch (error: java.net.MalformedURLException) {
      throw IOException("endereço do servidor inválido", error)
    }
    val connection = url.openConnection() as? HttpURLConnection ?: throw IOException("endereço do servidor inválido")
    connection.connectTimeout = CONNECT_TIMEOUT_MILLIS
    connection.readTimeout = readTimeoutMillis
    connection.setRequestProperty("Accept", "application/json")
    if (token.isNotEmpty()) connection.setRequestProperty("Authorization", "Bearer $token")
    return connection
  }

  private fun readJson(connection: HttpURLConnection): JSONObject {
    // The stream is read to the end and closed, never disconnect()ed, so the connection is kept
    // alive and the next dictation skips the TLS handshake.
    val status = connection.responseCode
    val stream = if (status in 200..299) connection.inputStream else connection.errorStream
    val body = stream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
    val json = try {
      JSONObject(body)
    } catch (_: JSONException) {
      throw IOException("resposta inesperada do servidor (HTTP $status)")
    }
    if (status !in 200..299) throw IOException(json.optString("error").ifEmpty { "HTTP $status" })
    return json
  }

  companion object {
    private const val CONNECT_TIMEOUT_MILLIS = 8_000
    private const val HEALTH_TIMEOUT_MILLIS = 10_000
    private const val TRANSCRIBE_TIMEOUT_MILLIS = 120_000
  }
}
