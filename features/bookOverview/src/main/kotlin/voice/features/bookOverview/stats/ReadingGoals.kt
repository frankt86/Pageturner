package voice.features.bookOverview.stats

import androidx.datastore.core.DataStore
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.time.LocalDate
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.serialization.Serializable
import voice.core.data.ListeningSession
import voice.core.datastore.VoiceDataStoreFactory

/** 0 turns a goal off. The minutes count listening and reading together, like the stats. */
@Serializable
data class ReadingGoals(
  val dailyMinutes: Int = 0,
  val yearlyBooks: Int = 0,
)

@SingleIn(AppScope::class)
class ReadingGoalsStore(store: DataStore<ReadingGoals>) : DataStore<ReadingGoals> by store {

  @Inject
  constructor(
    factory: VoiceDataStoreFactory,
  ) : this(factory.create(ReadingGoals.serializer(), ReadingGoals(), "readingGoals"))
}

internal data class GoalsViewState(
  val goals: ReadingGoals = ReadingGoals(),
  val today: Duration = Duration.ZERO,
  val finishedThisYear: Int = 0,
)

internal fun goalsViewState(
  goals: ReadingGoals,
  sessions: List<ListeningSession>,
  finishes: List<Finish>,
  today: LocalDate,
): GoalsViewState =
  GoalsViewState(
    goals = goals,
    today = sessions.filter { it.day() == today }.sumOf { it.listenedMillis }.milliseconds,
    finishedThisYear = finishes.filter { it.day.year == today.year }.distinctBy { it.bookId }.size,
  )
