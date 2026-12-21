package voice.features.reader

import android.app.Application
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.services.content.Content
import org.readium.r2.shared.publication.services.content.content
import org.readium.r2.shared.publication.services.locateProgression
import voice.core.common.DispatcherProvider
import voice.core.data.Ebook
import voice.core.data.EbookFormat
import voice.core.data.EbookPosition
import voice.core.ebook.openPdf
import voice.core.logging.api.Logger

internal interface ReadAloudBook {

  val sectionCount: Int

  suspend fun section(index: Int): ReadAloudSection

  suspend fun place(
    ebook: Ebook,
    from: Locator?,
  ): EbookPosition

  fun save(
    ebook: Ebook,
    section: ReadAloudSection,
    range: IntRange,
  ): Ebook

  suspend fun close()
}

internal class ReadAloudSection(
  val index: Int,
  val title: String?,
  val text: String,
  val locate: (IntRange) -> Locator? = { null },
)

@Inject
class ReadAloudBooks(
  private val application: Application,
  private val readiumBooks: ReadiumBooks,
  private val dispatcherProvider: DispatcherProvider,
) {

  internal suspend fun open(ebook: Ebook): ReadAloudBook? =
    try {
      withContext(dispatcherProvider.io) {
        if (ebook.format == EbookFormat.Pdf) {
          PdfReadAloudBook(PdfFile(openPdf(application, ebook.uri, ebook.pdfPassword)))
        } else {
          ReadiumReadAloudBook(readiumBooks.open(ebook).book, dispatcherProvider)
        }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Logger.w(e, "Could not open a ${ebook.format} to read it aloud")
      null
    }
}

internal class PdfReadAloudBook(private val pdf: PdfFile) : ReadAloudBook {

  override val sectionCount: Int = pdf.pageCount

  override suspend fun section(index: Int) =
    ReadAloudSection(index, title = null, text = pdf.text(index))

  override suspend fun place(
    ebook: Ebook,
    from: Locator?,
  ): EbookPosition = ebook.position

  override fun save(
    ebook: Ebook,
    section: ReadAloudSection,
    range: IntRange,
  ): Ebook =
    ebook.copy(
      position = EbookPosition(section.index, range.first),
      progress = section.index.toFloat() / (sectionCount - 1).coerceAtLeast(1),
    )

  override suspend fun close() = pdf.close()
}

@OptIn(ExperimentalReadiumApi::class)
internal class ReadiumReadAloudBook(
  private val book: ReadiumBook,
  private val dispatcherProvider: DispatcherProvider,
) : ReadAloudBook {

  private val publication = book.publication
  private val files = publication.readingOrder.map { it.url().removeFragment() }

  // perf: a skip in the same chapter doesn't parse it again
  private var latest: Pair<ReadAloudSection, List<Paragraph>>? = null

  override val sectionCount: Int = files.size

  override suspend fun section(index: Int): ReadAloudSection = read(index).first

  private suspend fun read(index: Int): Pair<ReadAloudSection, List<Paragraph>> {
    latest
      ?.takeIf { it.first.index == index }
      ?.let {
        return it
      }
    val paragraphs = withContext(dispatcherProvider.default) { paragraphs(index) }
    val text = paragraphs.joinToString("\n") { it.text }
    val title =
      publication.locatorFromLink(publication.readingOrder[index])?.let(book::chapterTitle)
    val section =
      ReadAloudSection(
        index = index,
        title = title,
        text = text,
        locate = { range -> locate(index, paragraphs, text, range)?.copy(title = title) },
      )
    return (section to paragraphs).also { latest = it }
  }

  private suspend fun paragraphs(index: Int): List<Paragraph> {
    val start = publication.locatorFromLink(publication.readingOrder[index]) ?: return emptyList()
    val iterator = publication.content(start)?.iterator() ?: return emptyList()
    val paragraphs = mutableListOf<Paragraph>()
    var offset = 0
    while (iterator.hasNext()) {
      val element = iterator.next()
      if (element.locator.href.removeFragment() != files[index]) break
      // format: a line break in the text of a section ends a paragraph
      val text = (element as? Content.TextElement)?.text?.replace('\n', ' ') ?: continue
      if (text.isBlank()) continue
      paragraphs += Paragraph(text, offset, element.locator)
      offset += text.length + 1
    }
    return paragraphs
  }

  private fun locate(
    index: Int,
    paragraphs: List<Paragraph>,
    text: String,
    range: IntRange,
  ): Locator? {
    val paragraph = paragraphs.lastOrNull { it.start <= range.first } ?: return null
    val first = range.first - paragraph.start
    val end = (range.last + 1 - paragraph.start).coerceAtMost(paragraph.text.length)
    val progression = range.first.toDouble() / text.length.coerceAtLeast(1)
    val start = totalProgressionOf(index)
    val total = start + progression * (totalProgressionOf(index + 1) - start)
    return paragraph.locator
      .copyWithLocations(
        progression = progression,
        position =
          book.positions
            .indexOfLast { (it.locations.totalProgression ?: 0.0) <= total }
            .coerceAtLeast(0) + 1,
        totalProgression = total,
      )
      .copy(
        // platform: Readium finds by the text around it the part of the paragraph to highlight
        text =
          Locator.Text(
            before =
              paragraph.text.substring((first - 40).coerceAtLeast(0), first).ifEmpty { null },
            highlight = paragraph.text.substring(first, end),
            after =
              paragraph.text
                .substring(end, (end + 40).coerceAtMost(paragraph.text.length))
                .ifEmpty { null },
          ),
      )
  }

  private fun totalProgressionOf(index: Int): Double {
    val file = files.getOrNull(index) ?: return 1.0
    return book.positions
      .firstOrNull { it.href.removeFragment() == file }
      ?.locations
      ?.totalProgression ?: 1.0
  }

  override suspend fun place(
    ebook: Ebook,
    from: Locator?,
  ): EbookPosition {
    val locator =
      from
        ?: ebook.readiumLocator?.takeUnless { ebook.hasOldPlace }?.toLocator()
        ?: ebook.progress.takeIf { it > 0F }?.let { publication.locateProgression(it.toDouble()) }
        ?: return EbookPosition()
    val index = files.indexOf(locator.href.removeFragment())
    if (index == -1) return EbookPosition()
    val (section, paragraphs) = read(index)
    return EbookPosition(index, offsetOf(locator, section, paragraphs))
  }

  private suspend fun offsetOf(
    locator: Locator,
    section: ReadAloudSection,
    paragraphs: List<Paragraph>,
  ): Int {
    val atPage = ((locator.locations.progression ?: 0.0) * section.text.length).toInt()
    val paragraph = paragraphAt(locator, paragraphs)
    if (paragraph == null) {
      // compat: a place of the old plain text reader has its words but no paragraph
      val words = locator.text.highlight?.let { section.text.indexOf(it, atPage - WORDS_BEFORE) }
      return words?.takeIf { it >= 0 } ?: sentenceStart(section.text, atPage)
    }
    val spoken =
      locator.text.highlight?.let { highlight ->
        paragraph.text
          .indexOf(locator.text.before.orEmpty() + highlight)
          .takeIf { it >= 0 }
          ?.let {
            it + locator.text.before.orEmpty().length
          }
      }
    return when {
      spoken != null && spoken > 0 -> paragraph.start + spoken
      // ux: a paragraph can start on the page before
      atPage in paragraph.start..paragraph.start + paragraph.text.length ->
        sentenceStart(section.text, atPage)
      else -> paragraph.start
    }
  }

  private suspend fun paragraphAt(
    locator: Locator,
    paragraphs: List<Paragraph>,
  ): Paragraph? {
    val selector = locator.selector ?: return null
    paragraphs
      .firstOrNull { it.locator.selector == selector }
      ?.let {
        return it
      }
    // platform: the pages write another selector for the same paragraph than the text does
    val iterator = publication.content(locator)?.iterator() ?: return null
    while (iterator.hasNext()) {
      val element = iterator.next() as? Content.TextElement ?: continue
      return paragraphs.firstOrNull { it.locator.selector == element.locator.selector }
    }
    return null
  }

  private val Locator.selector: Any?
    get() = locations.otherLocations["cssSelector"]

  override fun save(
    ebook: Ebook,
    section: ReadAloudSection,
    range: IntRange,
  ): Ebook {
    val locator = section.locate(range) ?: return ebook
    return ebook.copy(
      readiumLocator = locator.toJsonString(),
      progress = locator.locations.totalProgression?.toFloat() ?: ebook.progress,
    )
  }

  override suspend fun close() {
    publication.close()
  }

  private class Paragraph(
    val text: String,
    val start: Int,
    val locator: Locator,
  )

  private companion object {
    const val WORDS_BEFORE = 1_000
  }
}

internal fun sentenceStart(
  text: String,
  offset: Int,
): Int {
  if (offset <= 0) return 0
  var start = text.lastIndexOf('\n', offset - 1) + 1
  while (true) {
    val sentence = nextSentence(text, start) ?: return start
    if (sentence.last >= offset) return sentence.first
    start = sentence.last + 1
  }
}
