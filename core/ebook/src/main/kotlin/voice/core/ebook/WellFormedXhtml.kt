package voice.core.ebook

import java.io.IOException
import java.io.StringReader
import javax.xml.parsers.SAXParserFactory
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Entities
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.SAXParseException
import org.xml.sax.helpers.DefaultHandler

/**
 * The page of an EPUB with its markup repaired when it's broken, else [page] itself. A web view
 * stops at the first mistake in an XHTML page and shows an error instead of the rest.
 */
fun wellFormedXhtml(page: ByteArray): ByteArray {
  if (isWellFormed(InputSource(page.inputStream()))) return page
  val html =
    page.decodeToString().replace(xmlDeclaration, "").replace(selfClosing) { match ->
      val (name, attributes) = match.destructured
      // format: HTML ignores the slash of <a id="x"/> and puts the rest of the page inside
      if (name.lowercase() in voidElements) match.value else "<$name$attributes></$name>"
    }
  val document = Jsoup.parse(html)
  val root = document.child(0)
  namespaces.forEach { (name, address) -> if (!root.hasAttr(name)) root.attr(name, address) }
  document
    .outputSettings()
    .syntax(Document.OutputSettings.Syntax.xml)
    .escapeMode(Entities.EscapeMode.xhtml)
    .charset(Charsets.UTF_8)
    .prettyPrint(false)
  val repaired = root.outerHtml()
  // guard: a page that's still broken shows at least as much as before
  return if (isWellFormed(InputSource(StringReader(repaired)))) repaired.toByteArray() else page
}

private fun isWellFormed(source: InputSource): Boolean {
  val parser =
    SAXParserFactory.newInstance().apply { isNamespaceAware = true }.newSAXParser().xmlReader
  val handler =
    object : DefaultHandler() {
      // perf: the document type of XHTML would be loaded from the web
      override fun resolveEntity(
        publicId: String?,
        systemId: String?,
      ): InputSource = InputSource(StringReader(""))

      override fun fatalError(e: SAXParseException) = throw e
    }
  parser.entityResolver = handler
  parser.errorHandler = handler
  return try {
    parser.parse(source)
    true
  } catch (_: SAXException) {
    false
  } catch (_: IOException) {
    // the page isn't in the encoding it names
    false
  }
}

private val xmlDeclaration = Regex("""^\uFEFF?\s*<\?xml[^>]*\?>""")
private val selfClosing = Regex("""<([A-Za-z][\w:.-]*)((?:\s[^<>]*?)?)\s*/>""")
private val voidElements =
  setOf("area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "source", "wbr")
private val namespaces =
  mapOf(
    "xmlns" to "http://www.w3.org/1999/xhtml",
    "xmlns:epub" to "http://www.idpf.org/2007/ops",
    "xmlns:xlink" to "http://www.w3.org/1999/xlink",
  )
