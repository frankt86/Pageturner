package voice.features.bookOverview.freeBooks

import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import voice.core.data.store.EbooksStore
import voice.core.opds.OpdsCatalogStore
import voice.navigation.Destination
import voice.navigation.Origin

/**
 * The ebook catalogs that books in the library came from. They are to ebooks what feeds are to
 * audio.
 */
@Inject
class EbookCatalogSources(
  private val catalogs: OpdsCatalogStore,
  private val ebooks: EbooksStore,
) {

  /** The names by id, only of the catalogs with a book in the library. */
  internal val sources: Flow<Map<String, String>> =
    combine(catalogs.data, ebooks.data) { catalogs, ebooks ->
        val used =
          ebooks.filter { it.available }.mapNotNullTo(mutableSetOf()) { it.opdsSource?.catalogId }
        catalogs.filter { it.id in used }.associate { it.id to it.name }
      }
      .distinctUntilChanged()

  internal fun name(catalogId: String): Flow<String?> =
    catalogs.data.map { all -> all.firstOrNull { it.id == catalogId }?.name }.distinctUntilChanged()

  /** Opens the catalog or the RSS feed with this id. */
  internal suspend fun destination(sourceId: String): Destination =
    if (catalogs.data.first().any { it.id == sourceId }) Destination.OpdsFeed(sourceId)
    else Destination.AddRssFeed(Origin.Default, sourceId = sourceId)
}
