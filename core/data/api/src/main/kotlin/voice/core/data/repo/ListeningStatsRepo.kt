package voice.core.data.repo

import java.time.LocalDate
import kotlin.time.Duration
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import voice.core.data.BookId
import voice.core.data.ListeningSession
import voice.core.data.ListeningTally

public interface ListeningStatsRepo {

  public suspend fun save(session: ListeningSession): Long

  public suspend fun summary(
    from: Instant = Instant.DISTANT_PAST,
    to: Instant = Instant.DISTANT_FUTURE,
  ): ListeningSummary

  public fun sessions(): Flow<List<ListeningSession>>

  public fun listened(
    from: LocalDate,
    to: LocalDate,
  ): Flow<Duration?>

  public suspend fun add(tally: ListeningTally)

  /** Moves the reading time of an ebook whose file moved. Audiobooks move with their files. */
  public suspend fun moveEbook(
    from: BookId,
    to: BookId,
  )
}

public data class ListeningSummary(
  val listened: Duration,
  val listeningDays: Int,
  val finishedBooks: List<FinishedBook>,
)

public data class FinishedBook(
  val bookId: BookId,
  val at: Instant,
)
