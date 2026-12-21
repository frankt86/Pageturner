package voice.core.scanner

import android.content.Context
import java.io.File

internal const val EXTRACTED_EBOOK_COVERS = "ebookCovers"

internal const val CUSTOM_EBOOK_COVERS = "customEbookCovers"

/** The covers listeners picked for their ebooks, which nothing else can bring back. */
public fun customEbookCoversFolder(context: Context): File =
  File(context.filesDir, CUSTOM_EBOOK_COVERS)
