package voice.core.freebooks.ebooks

import android.content.Context
import android.net.Uri
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.uuid.Uuid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import okhttp3.OkHttpClient
import okhttp3.Request
import voice.core.data.Ebook
import voice.core.data.EbookFormat
import voice.core.data.OpdsSource
import voice.core.data.store.EbooksStore
import voice.core.logging.api.Logger
import voice.core.store.Store
import voice.core.store.StoreFactory

const val FREE_EBOOKS_CATALOG = "free-ebooks-gutenberg"

val Ebook.isFreeEbook: Boolean
  get() = opdsSource?.catalogId == FREE_EBOOKS_CATALOG

@SingleIn(AppScope::class)
@ContributesIntoSet(AppScope::class, binding = binding<Store<*>>())
class RemovedFreeEbooksStore(store: Store<List<Ebook>>) : Store<List<Ebook>> by store {

  @Inject
  constructor(
    factory: StoreFactory,
  ) : this(
    factory.create(
      serializer = ListSerializer(Ebook.serializer()),
      defaultValue = emptyList(),
      fileName = "removedFreeEbooks",
    ),
  )
}

@SingleIn(AppScope::class)
class FreeEbookLibrary
internal constructor(
  private val ebooksStore: EbooksStore,
  private val removedStore: RemovedFreeEbooksStore,
  okHttpClient: OkHttpClient,
  private val bookFolder: File,
  private val coverFolder: File,
) {

  @Inject
  constructor(
    ebooksStore: EbooksStore,
    removedStore: RemovedFreeEbooksStore,
    okHttpClient: OkHttpClient,
    context: Context,
  ) : this(
    ebooksStore = ebooksStore,
    removedStore = removedStore,
    okHttpClient = okHttpClient,
    bookFolder = File(context.filesDir, "freeEbooks"),
    // mirror: the cover folder of EbookScanner
    coverFolder = File(context.filesDir, "ebookCovers"),
  )

  private val fetching = Mutex()

  private val client: OkHttpClient by lazy {
    okHttpClient
      .newBuilder()
      .connectTimeout(10, TimeUnit.SECONDS)
      .readTimeout(30, TimeUnit.SECONDS)
      .build()
  }

  /** The Gutenberg numbers of the free ebooks in the library. */
  val ids: Flow<Set<String>> =
    ebooksStore.data
      .map { ebooks ->
        ebooks.filter { it.isFreeEbook }.mapNotNull { it.opdsSource?.entryId }.toSet()
      }
      .distinctUntilChanged()

  val hasBooks: Flow<Boolean> = ids.map { it.isNotEmpty() }.distinctUntilChanged()

  /** Adds the book to the library and returns where it is. */
  @Throws(IOException::class)
  suspend fun add(detail: FreeEbookDetail): Uri {
    val id = detail.book.id
    ebooksStore.data
      .first()
      .firstOrNull { it.isFreeEbook && it.opdsSource?.entryId == id }
      ?.let {
        val _ = fetchMissing(it, detail.epubUrl)
        return it.uri
      }
    restoreRemoved(id)?.let {
      return it
    }
    val file = File(bookFolder, "$id.epub")
    val _ = fetch(detail.epubUrl, file)
    val cover = withContext(Dispatchers.IO) { cover(detail.coverUrl ?: detail.book.coverUrl) }
    val ebook =
      Ebook(
        uri = Uri.fromFile(file),
        name = detail.book.title.ifBlank { "Book" },
        format = EbookFormat.Epub,
        author = detail.book.author,
        cover = cover?.absolutePath,
        // product: without a cover from Gutenberg, the next scan takes the one in the book
        metadataRead = cover != null,
        opdsSource =
          OpdsSource(
            catalogId = FREE_EBOOKS_CATALOG,
            entryId = id,
            acquisitionUrl = detail.epubUrl,
          ),
      )
    ebooksStore.updateData { ebooks -> ebooks.filterNot { it.uri == ebook.uri } + ebook }
    return ebook.uri
  }

  /**
   * Downloads the books whose files are gone, as a cloud backup brings back the places in them but
   * not the files. Returns whether a book came back.
   */
  suspend fun downloadMissing(): Boolean {
    var cameBack = false
    ebooksStore.data
      .first()
      .filter { it.isFreeEbook }
      .forEach { ebook ->
        val url = ebook.opdsSource?.acquisitionUrl ?: return@forEach
        try {
          if (fetchMissing(ebook, url)) cameBack = true
        } catch (e: IOException) {
          Logger.w(e, "Could not download a missing book again")
        }
      }
    return cameBack
  }

  private suspend fun fetchMissing(
    ebook: Ebook,
    url: String,
  ): Boolean {
    val file = ebook.uri.path?.let(::File) ?: return false
    if (!fetch(url, file)) return false
    ebooksStore.updateData { ebooks ->
      ebooks.map { if (it.uri == ebook.uri) it.copy(available = true) else it }
    }
    return true
  }

  /** Returns false if [file] is there already. */
  private suspend fun fetch(
    url: String,
    file: File,
  ): Boolean =
    withContext(Dispatchers.IO) {
      fetching.withLock {
        if (file.exists()) return@withLock false
        bookFolder.mkdirs()
        val partial = File(bookFolder, "${file.nameWithoutExtension}.part")
        try {
          download(url, partial)
          if (!partial.renameTo(file)) throw IOException("Could not move the book")
        } finally {
          partial.delete()
        }
        true
      }
    }

  /**
   * Takes the book out of the library. The file and the place in the book stay, so [restore] or a
   * new add brings the book back as it was.
   */
  suspend fun remove(uri: Uri): Ebook? {
    val ebook =
      ebooksStore.data.first().firstOrNull { it.uri == uri && it.isFreeEbook } ?: return null
    // order: kept first, so a stop of the app between the two steps doesn't lose the book
    removedStore.updateData { removed -> removed.filterNot { it.uri == uri } + ebook }
    ebooksStore.updateData { ebooks -> ebooks.filterNot { it.uri == uri } }
    return ebook
  }

  suspend fun restore(uri: Uri) {
    val ebook = removedStore.data.first().firstOrNull { it.uri == uri } ?: return
    ebooksStore.updateData { ebooks -> ebooks.filterNot { it.uri == uri } + ebook }
    removedStore.updateData { removed -> removed.filterNot { it.uri == uri } }
  }

  private suspend fun restoreRemoved(id: String): Uri? {
    val ebook =
      removedStore.data.first().firstOrNull { it.opdsSource?.entryId == id } ?: return null
    val exists = withContext(Dispatchers.IO) { ebook.uri.path?.let(::File)?.exists() == true }
    if (!exists) {
      removedStore.updateData { removed -> removed.filterNot { it.uri == ebook.uri } }
      return null
    }
    restore(ebook.uri)
    return ebook.uri
  }

  private fun download(
    url: String,
    target: File,
  ) {
    client.newCall(Request.Builder().url(url).build()).execute().use { response ->
      if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
      // guard: an error page in place of the book must not go into the library as a book
      val type = response.body.contentType()
      if (type != null && (type.subtype == "html" || type.subtype == "json")) {
        throw IOException("Got $type instead of a book")
      }
      response.body.byteStream().use { input ->
        target.outputStream().use { output -> input.copyTo(output) }
      }
    }
  }

  private fun cover(url: String): File? {
    val file = File(coverFolder.apply { mkdirs() }, Uuid.random().toString())
    return try {
      client.newCall(Request.Builder().url(url).build()).execute().use { response ->
        val type = response.body.contentType()
        if (!response.isSuccessful || type?.type != "image") return null
        file.outputStream().use { output -> response.body.byteStream().copyTo(output) }
        file
      }
    } catch (e: IOException) {
      Logger.w(e, "Could not download a cover")
      file.delete()
      null
    }
  }
}
