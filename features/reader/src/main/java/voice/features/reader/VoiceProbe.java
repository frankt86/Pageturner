package voice.features.reader;

import com.google.mlkit.genai.texttospeech.VoiceInfo;
import java.util.Locale;

// platform: ML Kit hides the constructor of its voices from Kotlin
final class VoiceProbe {

  private VoiceProbe() {}

  /** A voice that doesn't exist. Its status says why the phone has no voices. */
  static VoiceInfo create(Locale locale) {
    return new VoiceInfo("probe", locale, VoiceInfo.Gender.FEMALE, "probe");
  }
}
