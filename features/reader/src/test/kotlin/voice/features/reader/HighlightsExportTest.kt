package voice.features.reader

import kotlin.test.Test
import kotlin.test.assertEquals

class HighlightsExportTest {

  @Test
  fun `the highlights become markdown with a heading for each chapter`() {
    val text =
      highlightsText(
        "Moby-Dick",
        listOf(
          ExportedHighlight("Loomings", "Call me Ishmael.", note = null),
          ExportedHighlight(
            "Loomings",
            "  some years ago\n  never mind how long ",
            note = " Ages ",
          ),
          ExportedHighlight("The Carpet-Bag", "I stuffed a shirt or two", note = ""),
          ExportedHighlight(null, "No chapter", note = null),
        ),
      )

    assertEquals(
      """
      # Moby-Dick

      ## Loomings

      > Call me Ishmael.

      > some years ago never mind how long

      Ages

      ## The Carpet-Bag

      > I stuffed a shirt or two

      > No chapter

      """
        .trimIndent(),
      text,
    )
  }
}
