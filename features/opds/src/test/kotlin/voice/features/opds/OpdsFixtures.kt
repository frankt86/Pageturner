package voice.features.opds

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.Flow
import voice.core.opds.OpdsCatalog
import voice.core.opds.download.DownloadFolder
import voice.core.opds.download.OpdsDownloadFolders
import voice.core.opds.feed.OpdsAcquisition
import voice.core.opds.feed.OpdsFeed
import voice.core.opds.feed.OpdsNavigation
import voice.core.opds.feed.OpdsPublication
import voice.core.opds.feed.OpdsSearch

internal fun catalog(
  id: String = "calibre",
  name: String = "Calibre-Web",
  url: String = "https://books.example.com/opds",
  username: String? = null,
  password: String? = null,
) = OpdsCatalog(id = id, name = name, url = url, username = username, password = password)

internal fun feed(
  vararg publications: OpdsPublication,
  title: String? = "Start",
  navigation: List<OpdsNavigation> = emptyList(),
  nextUrl: String? = null,
  search: OpdsSearch? = null,
) =
  OpdsFeed(
    title = title,
    navigation = navigation,
    publications = publications.toList(),
    nextUrl = nextUrl,
    search = search,
  )

internal fun publication(
  id: String,
  title: String = id,
  authors: List<String> = emptyList(),
  acquisitions: List<OpdsAcquisition> = listOf(epub),
  coverUrl: String? = null,
  thumbnailUrl: String? = null,
) =
  OpdsPublication(
    id = id,
    title = title,
    authors = authors,
    summary = null,
    coverUrl = coverUrl,
    thumbnailUrl = thumbnailUrl,
    acquisitions = acquisitions,
  )

internal val epub =
  OpdsAcquisition(url = "https://books.example.com/1.epub", type = "application/epub+zip")
internal val cbz =
  OpdsAcquisition(url = "https://books.example.com/1.cbz", type = "application/x-cbz")
internal val m4b =
  OpdsAcquisition(url = "https://books.example.com/1.m4b", type = "audio/mp4", length = 2_000_000)

internal fun downloadFolders(
  choices: Flow<List<DownloadFolder>>,
  current: Flow<DownloadFolder?>,
): OpdsDownloadFolders {
  val folders = mockk<OpdsDownloadFolders>(relaxUnitFun = true)
  every { folders.choices } returns choices
  every { folders.current } returns current
  return folders
}
