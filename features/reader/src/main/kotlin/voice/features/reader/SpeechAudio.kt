package voice.features.reader

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Speech as 16 bit samples. */
class SpeechAudio(
  val sampleRate: Int,
  val channels: Int,
  val samples: ShortArray,
) {
  val frames: Int
    get() = samples.size / channels
}

/** Reads a WAV file with 16 bit samples, or returns null if [bytes] are something else. */
internal fun readWav(bytes: ByteArray): SpeechAudio? {
  val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
  if (bytes.size < 12 || buffer.tag(0) != "RIFF" || buffer.tag(8) != "WAVE") return null
  var sampleRate = 0
  var channels = 0
  var chunk = 12
  while (chunk + 8 <= bytes.size) {
    val content = chunk + 8
    val left = bytes.size - content
    // format: a length that was never filled in is 0 or -1 for the samples, which come last
    val length = buffer.getInt(chunk + 4).takeIf { it in 0..left } ?: left
    when (buffer.tag(chunk)) {
      "fmt " -> {
        if (length < 16) return null
        channels = buffer.getShort(content + 2).toInt()
        sampleRate = buffer.getInt(content + 4)
        if (buffer.getShort(content + 14).toInt() != 16) return null
      }
      "data" -> {
        if (channels !in 1..2 || sampleRate <= 0) return null
        val size = if (length == 0) left else length
        val samples = ShortArray(size / 2 / channels * channels)
        buffer.position(content)
        buffer.asShortBuffer().get(samples)
        return SpeechAudio(sampleRate, channels, samples)
      }
    }
    // format: a chunk of an odd length has a byte of padding
    chunk = content + length + length % 2
  }
  return null
}

private fun ByteBuffer.tag(at: Int): String = String(CharArray(4) { get(at + it).toInt().toChar() })
