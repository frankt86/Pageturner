package voice.app

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BackupRulesTest {

  private val repoRoot = File("..").canonicalFile
  private val extractionRules = excluded("data_extraction_rules.xml")
  private val backupRules = excluded("backup_rules.xml")

  // guard: a cloud backup over 25 MB doesn't run at all, so only small files belong here
  private val backedUp = setOf("datastore", "customCovers", "customEbookCovers", "readLogCovers")

  @Test
  fun `old and new Android versions keep the same files out of the backup`() {
    assertEquals(extractionRules, backupRules)
  }

  @Test
  fun `the natural voice, converted books and downloads stay out of the backup`() {
    val large =
      setOf("voices", "converted", "freeEbooks", "opds", "audiobooks", "bookCovers", "ebookCovers")
    assertEquals(emptySet(), large - extractionRules)
  }

  @Test
  fun `every folder in the app's files is either small or out of the backup`() {
    val sources =
      listOf("app", "core", "features")
        .flatMap { File(repoRoot, it).walk().filter { file -> file.extension == "kt" }.toList() }
        .filter { "/src/main/" in it.invariantSeparatorsPath }
        .map { it.readText() }
    val constants =
      sources
        .flatMap { Regex("""const val (\w+) = "([^"]+)"""").findAll(it).toList() }
        .groupBy({ it.groupValues[1] }, { it.groupValues[2] })
    val folders =
      sources
        .flatMap { Regex("""\bfilesDir,\s*(?:"([^"/$]+)|([A-Z_]+)\b)""").findAll(it).toList() }
        .flatMap { match ->
          val literal = match.groupValues[1]
          if (literal.isNotEmpty()) listOf(literal) else constants[match.groupValues[2]].orEmpty()
        }
        .toSet()

    assertTrue("voices" in folders)
    assertTrue("ebookCovers" in folders)
    assertEquals(emptySet(), folders - extractionRules - backedUp)
  }

  private fun excluded(fileName: String): Set<String> {
    val document =
      DocumentBuilderFactory.newInstance()
        .newDocumentBuilder()
        .parse(File(repoRoot, "app/src/main/res/xml/$fileName"))
    val nodes = document.getElementsByTagName("exclude")
    return (0 until nodes.length)
      .map { nodes.item(it).attributes }
      .filter { it.getNamedItem("domain").nodeValue == "file" }
      .map { it.getNamedItem("path").nodeValue }
      .toSet()
  }
}
