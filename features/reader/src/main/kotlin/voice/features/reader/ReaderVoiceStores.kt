package voice.features.reader

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.serialization.builtins.serializer
import voice.core.data.ReadingPace
import voice.core.store.Store
import voice.core.store.StoreFactory

/** The name of the voice that reads aloud, empty for the first one of the phone's language. */
@SingleIn(AppScope::class)
@ContributesIntoSet(AppScope::class, binding = binding<Store<*>>())
class ReaderVoiceNameStore(store: Store<String>) : Store<String> by store {

  @Inject
  constructor(
    factory: StoreFactory,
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
@ContributesIntoSet(AppScope::class, binding = binding<Store<*>>())
class ReaderSpeechRateStore(store: Store<Float>) : Store<Float> by store {

  @Inject
  constructor(
    factory: StoreFactory,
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
@ContributesIntoSet(AppScope::class, binding = binding<Store<*>>())
class ReadingPaceStore(store: Store<ReadingPace>) : Store<ReadingPace> by store {

  @Inject
  constructor(
    factory: StoreFactory,
  ) : this(
    factory.create(
      serializer = ReadingPace.serializer(),
      defaultValue = ReadingPace(),
      fileName = "readingPace",
    ),
  )
}
