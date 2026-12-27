package voice.core.freebooks.download

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.serialization.Serializable
import voice.core.store.Store
import voice.core.store.StoreFactory

@Serializable internal data class DownloadPreferences(val askedForNotifications: Boolean = false)

@BindingContainer
@ContributesTo(AppScope::class)
object DownloadPreferencesStoreModule {
  @Provides @IntoSet private fun store(store: DownloadPreferencesStore): Store<*> = store
}

@SingleIn(AppScope::class)
internal class DownloadPreferencesStore(store: Store<DownloadPreferences>) :
  Store<DownloadPreferences> by store {

  @Inject
  constructor(
    factory: StoreFactory,
  ) : this(
    factory.create(
      serializer = DownloadPreferences.serializer(),
      defaultValue = DownloadPreferences(),
      fileName = "freeBookDownloads",
    ),
  )
}
