package voice.features.reader

/**
 * The next paragraph to read aloud, cut at a sentence when it's longer than the speech engine
 * takes.
 */
internal fun nextChunk(
  text: String,
  from: Int,
  // the natural voice only starts speaking once the whole chunk is ready, so a long one means a
  // long silence
  maxLength: Int = 200,
): IntRange? {
  var start = from.coerceAtLeast(0)
  while (start < text.length && text[start].isWhitespace()) start++
  if (start >= text.length) return null
  var end = text.indexOf('\n', start).takeIf { it != -1 } ?: text.length
  if (end - start > maxLength) {
    val limit = start + maxLength
    val sentenceEnd = listOf(". ", "! ", "? ").maxOf { text.lastIndexOf(it, limit) }
    val wordEnd = text.lastIndexOf(' ', limit)
    end =
      when {
        sentenceEnd > start -> sentenceEnd + 1
        wordEnd > start -> wordEnd
        else -> limit
      }
  }
  return start until end
}

/**
 * The next sentence to read aloud with the natural voice, which only starts speaking once a passage
 * is ready. A long sentence is cut after a comma, so the voice can start sooner. Short sentences
 * stay with the next one, so "Mr." isn't spoken on its own.
 */
internal fun nextSentence(
  text: String,
  from: Int,
  maxLength: Int = 200,
): IntRange? {
  val chunk = nextChunk(text, from, maxLength) ?: return null
  var end = chunk.last + 1
  var index = chunk.first + MIN_SENTENCE_LENGTH - 1
  while (index < chunk.last) {
    if (text[index] in SENTENCE_ENDS) {
      var after = index + 1
      while (after <= chunk.last && text[after] in CLOSING_MARKS) after++
      if (after <= chunk.last && text[after].isWhitespace()) {
        end = after
        break
      }
    }
    index++
  }
  if (end - chunk.first > MAX_CLAUSE_LENGTH) {
    val limit = chunk.first + MAX_CLAUSE_LENGTH
    val clauseEnd = CLAUSE_ENDS.maxOf { text.lastIndexOf(it, limit) }
    if (clauseEnd >= chunk.first + MIN_SENTENCE_LENGTH) end = clauseEnd + 1
  }
  return chunk.first until end
}

private const val MIN_SENTENCE_LENGTH = 10
private const val MAX_CLAUSE_LENGTH = 80
private const val SENTENCE_ENDS = ".!?…"
private const val CLOSING_MARKS = "\"'”’»)]"
private val CLAUSE_ENDS = listOf(", ", "; ", ": ")
