package voice.core.ebook

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertContentEquals
import kotlin.test.assertSame

class WellFormedXhtmlTest {

  private fun repair(page: String): String = wellFormedXhtml(page.toByteArray()).decodeToString()

  @Test
  fun `a sound page stays as it is`() {
    val page =
      """<?xml version="1.0"?><!DOCTYPE html><html xmlns="http://www.w3.org/1999/xhtml"><body><p>Hi</p></body></html>"""
        .toByteArray()
    assertSame(page, wellFormedXhtml(page))
  }

  @Test
  fun `unclosed tags and loose ampersands are repaired`() {
    val repaired = repair("<html><body><p>Salt & pepper<br>First<p>Second</body></html>")
    assertContains(repaired, """xmlns="http://www.w3.org/1999/xhtml"""")
    assertContains(repaired, "<p>Salt &amp; pepper<br")
    assertContains(repaired, "First</p><p>Second</p>")
  }

  @Test
  fun `entities XML doesn't know become their characters`() {
    assertContains(repair("<html><body><p>One&nbsp;&mdash; two</p></body></html>"), "— two")
  }

  @Test
  fun `an empty anchor doesn't take the rest of the page in`() {
    val repaired = repair("""<html><body><a id="start"/><p>A & B</p></body></html>""")
    assertContains(repaired, """<a id="start"></a><p>A &amp; B</p>""")
  }

  @Test
  fun `a prefix without a namespace gets one`() {
    val repaired = repair("""<html><body><p epub:type="note">Text</p></body></html>""")
    assertContains(repaired, """xmlns:epub="http://www.idpf.org/2007/ops"""")
    assertContains(repaired, """epub:type="note"""")
  }

  @Test
  fun `a repaired page stays as it is`() {
    val repaired = wellFormedXhtml("<html><body><p>A & B</body></html>".toByteArray())
    assertContentEquals(repaired, wellFormedXhtml(repaired))
  }
}
