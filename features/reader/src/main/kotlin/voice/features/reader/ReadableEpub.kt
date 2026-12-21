package voice.features.reader

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.IOException
import voice.core.ebook.bookTextFile
import voice.core.ebook.mobi.kindleEpub
import voice.core.ebook.parseEpub
import voice.core.ebook.writePlainEpub

/**
 * A MOBI or AZW3 book opens as the EPUB converted from it, so the reader shows it like any EPUB.
 */
internal fun kindleEpubUri(
  context: Context,
  uri: Uri,
): Uri = Uri.fromFile(kindleEpub(context, uri))

/**
 * Readium refuses some damaged EPUBs whose text can still be read, so such a book opens as a plain
 * one made from its text.
 */
internal fun plainEpubUri(
  context: Context,
  uri: Uri,
): Uri {
  val book = context.contentResolver.openInputStream(uri)!!.use { parseEpub(it) }
  // guard: without text there is nothing to show, and Readium can't open a book without chapters
  if (book.chapters.isEmpty()) throw IOException("No text in the book")
  val file = bookTextFile(File(context.cacheDir, "plain_epub").apply { mkdirs() }, "$uri")
  // guard: the book can be open already, on the pages or read aloud
  val partial = File.createTempFile("book", null, file.parentFile)
  try {
    partial.outputStream().buffered().use { writePlainEpub(book, it) }
    if (!partial.renameTo(file)) throw IOException("Can't keep the book made from the text")
  } finally {
    val _ = partial.delete()
  }
  return Uri.fromFile(file)
}
