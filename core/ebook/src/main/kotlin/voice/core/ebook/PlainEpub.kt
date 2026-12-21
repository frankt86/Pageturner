package voice.core.ebook

import java.io.OutputStream
import voice.core.ebook.mobi.EpubContent
import voice.core.ebook.mobi.EpubFile
import voice.core.ebook.mobi.TocEntry
import voice.core.ebook.mobi.writeEpub
import voice.core.ebook.mobi.xhtmlPage
import voice.core.ebook.mobi.xmlEscape

/** Writes the text of [book] as a new EPUB, for a book whose own files are too damaged to show. */
fun writePlainEpub(
  book: EpubBook,
  output: OutputStream,
) {
  val title = book.title.orEmpty()
  val documents =
    book.chapters.mapIndexed { index, chapter ->
      val body =
        chapter.text.split("\n\n").joinToString(separator = "\n") { "<p>${xmlEscape(it)}</p>" }
      EpubFile(
        path = "chapter${index + 1}.xhtml",
        mediaType = "application/xhtml+xml",
        data = xhtmlPage(chapter.title ?: title, body).toByteArray(),
      )
    }
  writeEpub(
    EpubContent(
      title = title,
      author = book.author,
      language = null,
      identifier = null,
      documents = documents,
      resources = emptyList(),
      coverPath = null,
      toc =
        book.chapters.zip(documents).mapNotNull { (chapter, document) ->
          chapter.title?.let { TocEntry(title = it, href = document.path, depth = 0) }
        },
    ),
    output,
  )
}
