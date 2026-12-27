package voice.core.data.store

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.serialization.builtins.ListSerializer
import voice.core.data.Ebook
import voice.core.store.Store
import voice.core.store.StoreFactory

/** The EPUB and PDF files found in the library folders, with where the reader left off. */
@SingleIn(AppScope::class)
@ContributesIntoSet(AppScope::class, binding = binding<Store<*>>())
public class EbooksStore(store: Store<List<Ebook>>) : Store<List<Ebook>> by store {

  @Inject
  public constructor(
    factory: StoreFactory,
  ) : this(
    factory.create(
      serializer = ListSerializer(Ebook.serializer()),
      defaultValue = emptyList(),
      fileName = "ebooks",
    ),
  )
}
