package voice.features.reader

import android.app.Application
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import java.io.File
import voice.core.data.ReaderSettings
import voice.core.store.Store
import voice.core.store.StoreFactory
import voice.core.store.StoreMigration

/**
 * How the ebook reader shows the pages: text, colors, brightness and turning pages with the volume
 * keys.
 */
@SingleIn(AppScope::class)
@ContributesIntoSet(AppScope::class, binding = binding<Store<*>>())
class ReaderSettingsStore(store: Store<ReaderSettings>) : Store<ReaderSettings> by store {

  @Inject
  constructor(
    factory: StoreFactory,
    application: Application,
  ) : this(
    factory.create(
      serializer = ReaderSettings.serializer(),
      defaultValue = ReaderSettings(),
      fileName = "readerSettings",
      migrations = listOf(ReaderTextSizeMigration(application)),
    ),
  )
}

// the text size had a store of its own before the other reader settings came
internal class ReaderTextSizeMigration(application: Application) : StoreMigration<ReaderSettings> {

  private val oldFile = File(application.filesDir, "datastore/readerTextSize")

  override suspend fun shouldMigrate(currentData: ReaderSettings): Boolean = oldFile.exists()

  override suspend fun migrate(currentData: ReaderSettings): ReaderSettings {
    val textSize = oldFile.readText().trim().toFloatOrNull() ?: return currentData
    return currentData.copy(textSize = textSize)
  }

  override suspend fun cleanUp() {
    oldFile.delete()
  }
}
