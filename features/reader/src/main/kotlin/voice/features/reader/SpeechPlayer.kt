package voice.features.reader

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import voice.core.logging.api.Logger

interface SpeechPlayer {

  /**
   * Returns once [audio] was played, or false if the phone couldn't play it. [volume] is read while
   * it plays, so the voice can fade out.
   */
  suspend fun play(
    audio: SpeechAudio,
    speed: Float,
    volume: () -> Float,
  ): Boolean
}

@ContributesBinding(AppScope::class)
@Inject
class AudioTrackSpeechPlayer : SpeechPlayer {

  override suspend fun play(
    audio: SpeechAudio,
    speed: Float,
    volume: () -> Float,
  ): Boolean {
    if (audio.frames == 0) return true
    return withContext(Dispatchers.IO) {
      val track = track(audio)
      try {
        val samples = audio.samples
        if (speed != 1F) track.playbackParams = track.playbackParams.setSpeed(speed)
        val playing = TimeSource.Monotonic.markNow()
        track.setVolume(volume())
        track.play()
        var offset = 0
        while (offset < samples.size) {
          ensureActive()
          track.setVolume(volume())
          val written =
            track.write(
              samples,
              offset,
              minOf(4096, samples.size - offset),
              AudioTrack.WRITE_BLOCKING,
            )
          if (written <= 0) {
            Logger.w("Could not play the voice, error $written")
            return@withContext false
          }
          offset += written
        }
        // platform: the last samples only play once there is a buffer's worth, silence fills it
        val silence = ShortArray(track.bufferSizeInFrames * audio.channels)
        val _ = track.write(silence, 0, silence.size, AudioTrack.WRITE_BLOCKING)
        val duration = (audio.frames * 1000L / audio.sampleRate / speed).toLong().milliseconds
        while (
          track.playbackHeadPosition < audio.frames && playing.elapsedNow() < duration + 2.seconds
        ) {
          track.setVolume(volume())
          delay(20)
        }
        true
      } finally {
        track.stop()
        track.release()
      }
    }
  }

  private fun track(audio: SpeechAudio): AudioTrack {
    val channelMask =
      if (audio.channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
    val smallestBuffer =
      AudioTrack.getMinBufferSize(audio.sampleRate, channelMask, AudioFormat.ENCODING_PCM_16BIT)
    return AudioTrack.Builder()
      .setAudioAttributes(
        AudioAttributes.Builder()
          .setUsage(AudioAttributes.USAGE_MEDIA)
          .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
          .build(),
      )
      .setAudioFormat(
        AudioFormat.Builder()
          .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
          .setSampleRate(audio.sampleRate)
          .setChannelMask(channelMask)
          .build(),
      )
      .setTransferMode(AudioTrack.MODE_STREAM)
      // platform: playing faster empties the buffer faster, the smallest one is for normal speed
      .setBufferSizeInBytes(smallestBuffer * 2)
      .build()
  }
}
