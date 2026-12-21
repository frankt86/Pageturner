package voice.features.reader

import kotlin.test.Test
import kotlin.test.assertEquals
import voice.core.data.EbookPosition
import voice.core.opds.komga.RemotePlace

class RemotePlacesTest {

  @Test
  fun `the place in a PDF is the page the server names, else its share of the pages`() {
    assertEquals(EbookPosition(4), place(0.1, page = 4).pdfPosition(pageCount = 11))
    assertEquals(EbookPosition(10), place(0.1, page = 40).pdfPosition(pageCount = 11))
    assertEquals(EbookPosition(5), place(0.5).pdfPosition(pageCount = 11))
    assertEquals(EbookPosition(), place(0.5).pdfPosition(pageCount = 0))
  }

  private fun place(
    totalProgression: Double,
    page: Int? = null,
  ) =
    RemotePlace(
      modified = 1,
      totalProgression = totalProgression,
      href = null,
      progression = null,
      page = page,
      completed = false,
    )

  @Test
  fun `a newer place before the first turn is gone to`() {
    assertEquals(
      RemotePlaceAction.Jump,
      remotePlaceAction(place(0.6), progressAtOpen = 0.2F, turnedPage = false),
    )
  }

  @Test
  fun `a newer place after a turn waits for the next time`() {
    assertEquals(
      RemotePlaceAction.KeepForNextTime,
      remotePlaceAction(place(0.6), progressAtOpen = 0.2F, turnedPage = true),
    )
  }

  @Test
  fun `the same page is only noted until the reader moves on`() {
    assertEquals(
      RemotePlaceAction.Note,
      remotePlaceAction(place(0.201), progressAtOpen = 0.2F, turnedPage = false),
    )
    assertEquals(
      RemotePlaceAction.Ignore,
      remotePlaceAction(place(0.201), progressAtOpen = 0.2F, turnedPage = true),
    )
  }
}
