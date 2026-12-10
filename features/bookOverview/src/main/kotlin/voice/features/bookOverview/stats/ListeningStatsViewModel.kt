package voice.features.bookOverview.stats

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import voice.core.analytics.api.Analytics
import voice.core.data.BookId
import voice.core.data.repo.BookContentRepo
import voice.core.data.repo.BookRepository
import voice.core.data.repo.ListeningStatsRepo
import voice.core.data.store.EbooksStore
import voice.navigation.Destination
import voice.navigation.Navigator

@Inject
class ListeningStatsViewModel(
  private val statsRepo: ListeningStatsRepo,
  private val bookRepo: BookRepository,
  private val contentRepo: BookContentRepo,
  private val ebooksStore: EbooksStore,
  private val weekListening: WeekListening,
  private val zone: () -> ZoneId,
  private val navigator: Navigator,
  private val analytics: Analytics,
  private val goalsStore: ReadingGoalsStore,
) {

  private var kind by mutableStateOf(PeriodKind.Week)
  private var back by mutableIntStateOf(0)

  // a reading session carries the id of the ebook, which opens in the reader
  private var ebookUris = emptyMap<BookId, Uri>()

  init {
    reportPeriod()
  }

  @Composable
  internal fun viewState(): ListeningStatsViewState? {
    val sessions = remember { statsRepo.sessions() }.collectAsState(initial = null).value
    val contents = remember { contentRepo.flow() }.collectAsState(initial = null).value
    val books = remember { bookRepo.flow() }.collectAsState(initial = null).value
    val ebooks = remember { ebooksStore.data }.collectAsState(initial = null).value
    val today = remember { weekListening.days() }.collectAsState(initial = null).value
    val goals = remember { goalsStore.data }.collectAsState(initial = null).value
    if (
      sessions == null ||
        contents == null ||
        books == null ||
        ebooks == null ||
        today == null ||
        goals == null
    ) {
      return null
    }

    val zone = zone()
    val firstDay = remember(sessions) { sessions.minOfOrNull { it.day() } }
    val finishes = remember(sessions, contents, zone) { finishes(sessions, contents, zone) }
    val weekStart = weekListening.weekStart()
    val period = kind.period(today, back, weekStart)
    val stats = remember(period, sessions, finishes) { period.stats(sessions, finishes) }
    val booksById = remember(books) { books.associateBy { it.id } }
    val contentsById = remember(contents) { contents.associateBy { it.id } }
    val ebooksById = remember(ebooks) { ebooks.associateBy { BookId(it.uri) } }
    ebookUris = ebooksById.mapValues { it.value.uri }
    fun book(id: BookId): StatsBookViewState? =
      booksById[id]?.toStatsBook()
        ?: ebooksById[id]?.let {
          StatsBookViewState(
            id = id,
            name = it.title,
            cover = it.shownCover?.let { cover -> File(cover).toURI().toString() },
            inLibrary = !it.hidden,
          )
        }
        ?: contentsById[id]?.let {
          StatsBookViewState(it.id, it.metadata.name, cover = null, inLibrary = false)
        }
    val listening = firstDay != null && stats.listened >= 1.minutes
    val current = back == 0
    return ListeningStatsViewState(
      period = period,
      current = current,
      canGoBack = kind != PeriodKind.AllTime && firstDay != null && firstDay < period.start,
      canGoForward = back > 0,
      listened = stats.listened,
      days = stats.days,
      bars = stats.bars,
      countsSince = firstDay.takeIf { kind == PeriodKind.AllTime },
      name =
        if (listening) {
          stats
            .names(
              kind = kind,
              countedDays = period.countedDays(firstDay, today),
              habitDays = period.habitDays(sessions, firstDay, today),
            )
            .pick(today, count = 1)
            .firstOrNull()
        } else {
          null
        },
      wideFact =
        if (listening) {
          listOfNotNull(
              stats.whenYouListen(),
              stats.mostListened(::book),
              if (current && kind != PeriodKind.AllTime) {
                forecast(sessions, books, firstDay, today)
              } else {
                null
              },
            )
            .pick(today, count = 1)
            .firstOrNull()
        } else {
          null
        },
      smallFacts =
        if (listening) {
          listOfNotNull(
              period.change(
                listened = stats.listened,
                before = kind.period(today, back + 1, weekStart),
                sessions = sessions,
                firstDay = firstDay,
                today = today,
              ),
              period.longest(stats.bars),
              stats.saved(),
              stats.longestStretch(),
              stats.yourDay(kind),
              if (current) streak(sessions, today) else null,
            )
            .pick(today, count = 2)
        } else {
          emptyList()
        },
      finished =
        stats.finished.mapNotNull { finish ->
          book(finish.bookId)?.let { FinishedBookViewState(it, finish.day) }
        },
      goals = goalsViewState(goals, sessions, finishes, today),
    )
  }

  internal suspend fun onGoalsChange(goals: ReadingGoals) {
    goalsStore.updateData { goals }
  }

  internal fun onKindClick(kind: PeriodKind) {
    if (kind == this.kind) return
    this.kind = kind
    back = 0
    reportPeriod()
  }

  internal fun onEarlierClick() {
    back++
  }

  internal fun onLaterClick() {
    back--
  }

  internal fun onBookClick(id: BookId) {
    val ebook = ebookUris[id]
    navigator.goTo(if (ebook != null) Destination.Reader(ebook) else Destination.Playback(id))
  }

  internal fun onCloseClick() {
    navigator.goBack()
  }

  private fun reportPeriod() {
    analytics.event("listening_stats_period", mapOf("period" to kind.analyticsName))
  }

  @ContributesTo(AppScope::class)
  interface Provider {
    val listeningStatsViewModel: ListeningStatsViewModel
  }
}

@Immutable
internal data class ListeningStatsViewState(
  val period: Period,
  val current: Boolean,
  val canGoBack: Boolean,
  val canGoForward: Boolean,
  val listened: Duration,
  val days: Int,
  val bars: List<Duration>,
  val countsSince: LocalDate?,
  val name: ListenerName?,
  val wideFact: WideFact?,
  val smallFacts: List<SmallFact>,
  val finished: List<FinishedBookViewState>,
  val goals: GoalsViewState = GoalsViewState(),
) {
  val empty: Boolean
    get() = listened.inWholeMinutes == 0L && finished.isEmpty()
}

@Immutable
internal data class FinishedBookViewState(
  val book: StatsBookViewState,
  val day: LocalDate,
)
