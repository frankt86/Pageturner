package voice.features.reader

import androidx.datastore.core.DataStore
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.serialization.builtins.serializer
import voice.core.data.ReadingPace
import voice.core.datastore.VoiceDataStoreFactory

/** The name of the voice that reads aloud, empty for the first one of the phone's language. */
@SingleIn(AppScope::class)
class ReaderVoiceNameStore(store: DataStore<String>) : DataStore<String> by store {

  @Inject
  constructor(
    factory: VoiceDataStoreFactory,
  ) : this(
    factory.create(
      serializer = String.serializer(),
      defaultValue = "",
      fileName = "readerVoiceName",
    ),
  )
}

/** How fast reading aloud speaks, 1 being normal. */
@SingleIn(AppScope::class)
class ReaderSpeechRateStore(store: DataStore<Float>) : DataStore<Float> by store {

  @Inject
  constructor(
    factory: VoiceDataStoreFactory,
  ) : this(
    factory.create(
      serializer = Float.serializer(),
      defaultValue = 1F,
      fileName = "readerSpeechRate",
    ),
  )
}

/** How fast the reader reads, to tell the reading time left. */
@SingleIn(AppScope::class)
class ReadingPaceStore(store: DataStore<ReadingPace>) : DataStore<ReadingPace> by store {

  @Inject
  constructor(
    factory: VoiceDataStoreFactory,
  ) : this(
    factory.create(
      serializer = ReadingPace.serializer(),
      defaultValue = ReadingPace(),
      fileName = "readingPace",
    ),
  )
}
