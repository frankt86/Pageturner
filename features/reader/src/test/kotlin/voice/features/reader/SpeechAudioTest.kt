package voice.features.reader

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SpeechAudioTest {

  private val samples = shortArrayOf(1, -2, 300, Short.MIN_VALUE)

  @Test
  fun `read the samples of a file`() {
    val audio = assertNotNull(readWav(wav(samples)))

    assertEquals(expected = 24_000, actual = audio.sampleRate)
    assertEquals(expected = 4, actual = audio.frames)
    assertContentEquals(expected = samples, actual = audio.samples)
  }

  @Test
  fun `two channels have half as many frames`() {
    assertEquals(expected = 2, actual = readWav(wav(samples, channels = 2))?.frames)
  }

  @Test
  fun `other chunks before the samples are skipped, also with an odd length`() {
    val audio = assertNotNull(readWav(wav(samples, extraChunk = 5)))

    assertContentEquals(expected = samples, actual = audio.samples)
  }

  @Test
  fun `a length that was never filled in means all the rest`() {
    listOf(0, -1).forEach { length ->
      val audio = assertNotNull(readWav(wav(samples, dataLength = length)))
      assertContentEquals(expected = samples, actual = audio.samples)
    }
  }

  @Test
  fun `something else isn't speech`() {
    assertNull(readWav(ByteArray(0)))
    assertNull(readWav(ByteArray(100)))
    assertNull(readWav(wav(samples, bits = 8)))
    assertNull(readWav(wav(samples).copyOf(36)))
  }
}

internal fun wav(
  samples: ShortArray,
  channels: Int = 1,
  bits: Int = 16,
  extraChunk: Int = 0,
  dataLength: Int = samples.size * 2,
): ByteArray {
  val extra = if (extraChunk > 0) 8 + extraChunk + extraChunk % 2 else 0
  val buffer =
    ByteBuffer.allocate(44 + extra + samples.size * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
      put("RIFF".toByteArray()).putInt(capacity() - 8).put("WAVE".toByteArray())
      put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(channels.toShort())
      putInt(24_000).putInt(24_000 * channels * bits / 8)
      putShort((channels * bits / 8).toShort()).putShort(bits.toShort())
      if (extraChunk > 0) {
        put("LIST".toByteArray()).putInt(extraChunk).put(ByteArray(extraChunk + extraChunk % 2))
      }
      put("data".toByteArray()).putInt(dataLength)
      samples.forEach { putShort(it) }
    }
  return buffer.array()
}
