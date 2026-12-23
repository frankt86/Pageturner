package voice.core.foldersync

import android.net.Uri
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import voice.core.data.BookId
import voice.core.data.Ebook
import voice.core.data.isIn
import voice.core.data.repo.BookRepository
import voice.core.data.store.EbooksStore
import voice.core.data.syncKey

@Inject
internal class EbookSync(
  private val ebooksStore: EbooksStore,
  private val bookRepository: BookRepository,
) {

  val changes: Flow<List<Ebook>> = ebooksStore.data

  suspend fun ebooksIn(folder: Uri): Map<String, List<Ebook>> =
    ebooksStore.data
      .first()
      .filter { it.available && BookId(it.uri).isIn(folder) }
      .mapNotNull { ebook -> ebook.syncKey()?.let { it to ebook } }
      .groupBy({ it.first }, { it.second })

  suspend fun sync(
    ebooks: Map<String, List<Ebook>>,
    ownFile: SyncFile?,
    others: Collection<SyncFile>,
    now: Long,
  ): Map<String, SyncedEbook>? {
    val own = ownFile?.ebooks
    if (ebooks.isEmpty()) return own
    val audiobooks = bookRepository.all()
    val updates = mutableMapOf<Uri, (Ebook) -> Ebook>()
    val synced = ebooks.mapValues { (key, copies) ->
      val mine =
        copies.toSyncedEbook(own?.get(key), synced = own != null, now = now) { id ->
          audiobooks.find { it.id.value == id }?.chapters?.syncKey()
        }
      val latest = others.mapNotNull { it.ebooks?.get(key) }.fold(mine, SyncedEbook::with)
      val pairKey = latest.audiobook?.key?.takeIf { latest.audiobook != mine.audiobook }
      val audiobook = pairKey?.let { audiobooks.find { book -> book.chapters.syncKey() == it } }
      // guard: without the audiobook here the pair would look like it was taken apart on this
      // device,
      // so it waits until the audiobook is here too
      val newest =
        if (pairKey != null && audiobook == null) latest.copy(audiobook = mine.audiobook)
        else latest
      if (newest != mine) {
        copies.forEach { copy ->
          updates[copy.uri] = { it.takeOver(copy, mine, newest, audiobook?.id?.value) }
        }
      }
      newest.withoutFilesNames(copies)
    }
    if (updates.isNotEmpty()) {
      ebooksStore.updateData { all -> all.map { updates[it.uri]?.invoke(it) ?: it } }
    }
    return (own.orEmpty() + synced)
      .filterValues { it != SyncedEbook() }
      .takeUnless { it.isEmpty() && ownFile == null }
  }
}
