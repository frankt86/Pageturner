plugins { id("voice.feature") }

dependencies {
  implementation(projects.core.data.api)
  implementation(projects.core.datastore)
  implementation(projects.core.initializer)

  implementation(libs.coil)
  implementation(libs.navigation3.ui)
}
