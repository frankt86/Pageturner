package voice.core.freebooks

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import java.util.Locale
import kotlinx.serialization.Serializable
import voice.core.store.Store
import voice.core.store.StoreFactory

// mirror: the codes of scripts/build_free_books_catalog.ts
@Serializable
enum class FreeBookLanguage(val code: String) {
  English("en"),
  German("de"),
  Spanish("es"),
  French("fr"),
  Dutch("nl"),
  Portuguese("pt"),
  Italian("it"),
  Greek("el"),
  Russian("ru"),
  Japanese("ja"),
  Polish("pl"),
  Chinese("zh"),
  Hebrew("he");

  companion object {

    fun of(locale: Locale): FreeBookLanguage =
      // platform: Java reads some codes as their old form, like "iw" for Hebrew, so both sides go
      // through it
      entries.find { Locale.forLanguageTag(it.code).language == locale.language } ?: English
  }
}

@SingleIn(AppScope::class)
@ContributesIntoSet(AppScope::class, binding = binding<Store<*>>())
class FreeBookLanguageStore(store: Store<FreeBookLanguage>) : Store<FreeBookLanguage> by store {

  @Inject
  constructor(
    factory: StoreFactory,
  ) : this(
    factory.create(
      serializer = FreeBookLanguage.serializer(),
      defaultValue = FreeBookLanguage.of(Locale.getDefault()),
      fileName = "freeBookLanguage",
    ),
  )
}
