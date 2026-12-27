plugins { id("voice.feature") }

dependencies {
  implementation(projects.core.data.api)
  implementation(projects.core.ebook)
  implementation(projects.core.initializer)
  implementation(projects.core.opds)
  implementation(projects.core.playback.api)
  implementation(projects.core.sleeptimer.api)

  implementation(libs.lifecycle.compose)
  implementation(libs.navigation3.ui)
  implementation(libs.fragment)
  implementation(libs.mlkit.textToSpeech)
  implementation(libs.readium.shared)
  implementation(libs.readium.streamer)
  implementation(libs.readium.navigator) {
    // only its EPUB navigator is used, its audio parts would move the player to another media3
    // version
    exclude(group = "androidx.media3")
  }

  testImplementation(projects.core.store.impl)
}
