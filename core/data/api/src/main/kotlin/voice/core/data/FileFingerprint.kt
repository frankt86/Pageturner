package voice.core.data

import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.net.toUri
import java.security.MessageDigest

public data class FileFingerprint(
  val name: String,
  val size: Long,
)

public fun List<Chapter>.fingerprints(): List<FileFingerprint>? = map {
  it.fingerprint() ?: return null
}

public fun List<Chapter>.syncKey(): String? =
  fingerprints()?.takeIf { it.isNotEmpty() }?.syncKeyOfFiles()

public fun Ebook.syncKey(): String? =
  fingerprint(uri, fileSize)?.let { listOf(it) }?.syncKeyOfFiles()

private fun List<FileFingerprint>.syncKeyOfFiles(): String {
  // guard: a file name can't contain a slash
  val text = joinToString(separator = "") { "${it.name}/${it.size}\n" }
  return text.sha256()
}

public fun String.sha256(): String =
  MessageDigest.getInstance("SHA-256").digest(toByteArray()).joinToString(separator = "") {
    "%02x".format(it)
  }

private fun Chapter.fingerprint(): FileFingerprint? = fingerprint(id.value.toUri(), fileSize)

private fun fingerprint(
  uri: Uri,
  size: Long,
): FileFingerprint? {
  // platform: some providers don't report sizes, and a name like 01.mp3 alone says nothing
  if (size <= 0) return null
  return uri.fileName()?.let { FileFingerprint(name = it, size = size) }
}

// platform: other providers have ids without the path, which usually stay the same when a file
// moves
private fun Uri.fileName(): String? {
  return when {
    scheme == "file" -> lastPathSegment
    authority == "com.android.externalstorage.documents" ->
      try {
        DocumentsContract.getDocumentId(this).substringAfter(':').substringAfterLast('/')
      } catch (_: IllegalArgumentException) {
        null
      }
    else -> null
  }?.takeIf { it.isNotEmpty() }
}
