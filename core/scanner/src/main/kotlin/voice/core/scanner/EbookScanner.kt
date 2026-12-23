package voice.core.scanner

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import dev.zacsweers.metro.Inject
import java.io.File
import java.io.IOException
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.first
import voice.core.data.BookId
import voice.core.data.Ebook
import voice.core.data.EbookFormat
import voice.core.data.ebookFormat
import voice.core.data.repo.ListeningStatsRepo
import voice.core.data.store.EbooksStore
import voice.core.data.syncKey
import voice.core.documentfile.CachedDocumentFile
import voice.core.documentfile.nameWithoutExtension
import voice.core.documentfile.walk
import voice.core.ebook.mobi.deleteStaleKindleEpubs
import voice.core.ebook.mobi.readKindleMetadata
import voice.core.ebook.parseEpub
import voice.core.ebook.renderPdfCover
import voice.core.logging.api.Logger
import voice.core.playback.EbookPlayback

@Inject
internal class EbookScanner(
  private val store: EbooksStore,
  private val context: Context,
  private val stats: ListeningStatsRepo,
  private val ebookPlayback: EbookPlayback,
) {

  suspend fun scan(folders: List<CachedDocumentFile>) {
    keepCustomCovers()
    val files =
      folders
        .asSequence()
        .flatMap { it.walk() }
        .mapNotNull { file ->
          file.ebookFormat()?.let { format ->
            Ebook(
              uri = file.uri,
              name = file.nameWithoutExtension(),
              format = format,
              fileSize = file.length,
            )
          }
        }
        .distinctBy { it.uri }
        .toList()
    val (deferred, moves) =
      movedBooks(store.data.first(), files)
        .entries
        // guard: the voice still writes its place to the old file, so a later scan moves the book
        .partition { it.value == ebookPlayback.state.value?.book }
        .let { (deferred, moves) -> deferred.map { it.key } to moves.associate { it.toPair() } }
    val found = files.filter { it.uri !in deferred }
    // order: the reading time first, a scan that is cut short here finds the move again
    moves.forEach { (to, from) -> stats.moveEbook(from = BookId(from), to = BookId(to)) }
    store.updateData { all ->
      // older downloads from a catalog live in the app's storage, outside of every folder. Newer
      // ones are in a folder
      // of the library and found there.
      val (downloaded, previous) = all.partition { it.isInAppStorage() }
      val previousByUri = previous.associateBy { it.uri }
      val foundUris = found.mapTo(mutableSetOf()) { it.uri }
      val moved = moves.values.toSet()
      val gone =
        previous
          .filter { it.uri !in foundUris && it.uri !in moved }
          .map { it.copy(available = false) }
      found.map { ebook ->
        val known = previousByUri[ebook.uri] ?: moves[ebook.uri]?.let(previousByUri::get)
        // once read from the book or taken from a catalog, its own title wins over the file name
        val keepName = known != null && (known.metadataRead || known.opdsSource != null)
        known?.copy(
          uri = ebook.uri,
          name = if (keepName) known.name else ebook.name,
          available = true,
          fileSize = ebook.fileSize,
        ) ?: ebook
      } + gone + downloaded.map { it.copy(available = it.uri.path?.let(::File)?.exists() == true) }
    }
    store.updateData { ebooks -> ebooks.map { it.withoutMissingCover() } }
    store.data
      .first()
      .filter {
        it.available &&
          (!it.metadataRead ||
            (it.format == EbookFormat.Epub && (!it.seriesRead || !it.chaptersRead)))
      }
      .forEach { ebook ->
        val metadata = readMetadata(ebook, withCover = !ebook.metadataRead)
        store.updateData { ebooks ->
          ebooks.map { if (it.uri == ebook.uri) it.withMetadata(metadata) else it }
        }
      }
    val kindleBooks =
      store.data.first().filter { it.format.isKindle && it.available && !it.hidden }.map { it.uri }
    deleteStaleKindleEpubs(context, keep = kindleBooks)
  }

  /** The old uri by the new one, for the books whose file is found elsewhere now. */
  // platform: like for audiobooks, documents stay the same across folders, files across moves
  private fun movedBooks(
    stored: List<Ebook>,
    found: List<Ebook>,
  ): Map<Uri, Uri> {
    val foundUris = found.mapTo(mutableSetOf()) { it.uri }
    val storedUris = stored.mapTo(mutableSetOf()) { it.uri }
    // product: of copies with the same file, the one read last wins
    val gone =
      stored
        .filter { it.uri !in foundUris && !it.isInAppStorage() }
        .sortedBy { maxOf(it.positionModified, it.lastOpened) }
    if (gone.isEmpty()) return emptyMap()
    val byDocument = gone.associate { it.uri.documentKey() to it.uri }
    val byFile = gone.mapNotNull { book -> book.syncKey()?.let { it to book.uri } }.toMap()
    val new = found.filter { it.uri !in storedUris }
    val moves = mutableMapOf<Uri, Uri>()
    fun claim(source: (Ebook) -> Uri?) {
      new.forEach { book ->
        val from = source(book)
        if (book.uri !in moves && from != null && from !in moves.values) moves[book.uri] = from
      }
    }
    claim { byDocument[it.uri.documentKey()] }
    claim { byFile[it.syncKey() ?: return@claim null] }
    return moves
  }

  private fun Ebook.isInAppStorage(): Boolean =
    opdsSource != null && uri.scheme == ContentResolver.SCHEME_FILE

  // compat: covers picked in test 118 or earlier are in the folder that stays out of the backup
  private suspend fun keepCustomCovers() {
    store.data.first().forEach { ebook ->
      val old = ebook.customCover?.let(::File) ?: return@forEach
      val kept =
        when {
          !old.exists() -> null
          old.parentFile?.name == EXTRACTED_EBOOK_COVERS ->
            try {
              old.copyTo(File(customEbookCoversFolder(context), old.name), overwrite = true)
            } catch (e: IOException) {
              Logger.w(e, "Can't move a picked cover")
              return@forEach
            }
          else -> return@forEach
        }
      store.updateData { ebooks ->
        ebooks.map {
          if (it.uri == ebook.uri && it.customCover == ebook.customCover) {
            it.copy(customCover = kept?.absolutePath)
          } else {
            it
          }
        }
      }
      old.delete()
    }
  }

  private fun Ebook.withoutMissingCover(): Ebook {
    val missing = available && cover?.let { File(it).exists() } == false
    return if (missing) copy(cover = null, metadataRead = false) else this
  }

  private data class Metadata(
    val title: String?,
    val author: String?,
    val cover: String?,
    val series: String? = null,
    val seriesPart: String? = null,
    val chapterNames: List<String> = emptyList(),
    val coverFailed: Boolean = false,
  )

  private fun Ebook.withMetadata(metadata: Metadata?): Ebook {
    if (metadataRead) {
      // a book read before series or chapter names were, gets only those
      return metadata?.let {
        copy(
          series = it.series,
          seriesPart = it.seriesPart,
          chapterNames = it.chapterNames,
          seriesRead = true,
          chaptersRead = true,
        )
      } ?: copy(seriesRead = true, chaptersRead = true)
    }
    if (metadata == null) {
      return copy(metadataRead = true, seriesRead = true, chaptersRead = true)
    }
    // like a name the listener gave, what the catalog said wins over the file
    val fromCatalog = opdsSource != null
    return copy(
      name = if (fromCatalog) name else metadata.title ?: name,
      author = if (fromCatalog && author != null) author else metadata.author,
      cover = metadata.cover,
      series = metadata.series,
      seriesPart = metadata.seriesPart,
      chapterNames = metadata.chapterNames,
      // a cover that couldn't be saved, like on a full phone, is tried again on a later scan
      metadataRead = !metadata.coverFailed,
      seriesRead = true,
      chaptersRead = true,
    )
  }

  private fun readMetadata(
    ebook: Ebook,
    withCover: Boolean,
  ): Metadata? {
    var coverFailed = false
    fun saveCover(write: (File) -> Unit): String? {
      val file = newCoverFile()
      return try {
        write(file)
        file.absolutePath
      } catch (e: IOException) {
        Logger.w(e, "Can't save the cover of a ${ebook.format}")
        file.delete()
        coverFailed = true
        null
      }
    }
    val metadata =
      try {
        when (ebook.format) {
          EbookFormat.Epub ->
            context.contentResolver
              .openInputStream(ebook.uri)
              ?.use { parseEpub(it, withText = false) }
              ?.let { epub ->
                Metadata(
                  title = epub.title,
                  author = epub.author,
                  cover =
                    epub.cover
                      ?.takeIf { withCover }
                      ?.let { bytes -> saveCover { it.writeBytes(bytes) } },
                  series = epub.series,
                  seriesPart = epub.seriesPart,
                  chapterNames = epub.tocNames,
                )
              }
          EbookFormat.Pdf ->
            renderPdfCover(context, ebook.uri, width = 600)?.let { bitmap ->
              Metadata(title = null, author = null, cover = saveCover { bitmap.saveJpeg(it) })
            }
          EbookFormat.Mobi,
          EbookFormat.Azw3 ->
            context.contentResolver
              .openInputStream(ebook.uri)
              ?.use { readKindleMetadata(it, withCover) }
              ?.let { kindle ->
                Metadata(
                  title = kindle.title,
                  author = kindle.author,
                  cover = kindle.cover?.let { bytes -> saveCover { it.writeBytes(bytes) } },
                )
              }
        }
      } catch (e: Exception) {
        Logger.w(e, "Could not read the metadata of a ${ebook.format}")
        null
      }
    return if (coverFailed) metadata?.copy(coverFailed = true) else metadata
  }

  private fun Bitmap.saveJpeg(file: File) {
    file.outputStream().use { compress(Bitmap.CompressFormat.JPEG, 85, it) }
  }

  private fun newCoverFile(): File {
    return File(context.filesDir, EXTRACTED_EBOOK_COVERS)
      .apply { mkdirs() }
      .resolve(Uuid.random().toString())
  }
}
