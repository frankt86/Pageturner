package voice.core.freebooks.download

import androidx.datastore.core.DataStore
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.serialization.Serializable
import voice.core.datastore.VoiceDataStoreFactory

@Serializable internal data class DownloadPreferences(val askedForNotifications: Boolean = false)

@SingleIn(AppScope::class)
internal class DownloadPreferencesStore(store: DataStore<DownloadPreferences>) :
  DataStore<DownloadPreferences> by store {

  @Inject
  constructor(
    factory: VoiceDataStoreFactory,
  ) : this(
    factory.create(
      serializer = DownloadPreferences.serializer(),
      defaultValue = DownloadPreferences(),
      fileName = "freeBookDownloads",
    ),
  )
}
