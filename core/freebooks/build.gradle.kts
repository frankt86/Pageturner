plugins {
  id("voice.library")
}

dependencies {
  api(projects.core.data.api)
  api(projects.core.store.api)
  implementation(projects.core.common)
  implementation(projects.core.playback.api)
  implementation(projects.core.analytics.api)
  implementation(projects.core.initializer)
  implementation(projects.core.opds)
  implementation(projects.core.scanner)
  implementation(projects.core.strings)

  implementation(libs.bundles.retrofit)
  implementation(libs.coil.core)
  implementation(libs.coil.network)
  implementation(libs.okhttp)
  implementation(libs.media3.exoplayer)
  implementation(libs.media3.datasource.okhttp)

  testImplementation(libs.okhttp.mockwebserver)
}
