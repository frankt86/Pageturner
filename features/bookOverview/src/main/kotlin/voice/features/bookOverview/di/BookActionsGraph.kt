package voice.features.bookOverview.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.GraphExtension
import dev.zacsweers.metro.Provides
import voice.core.data.BookId
import voice.features.bookOverview.bottomSheet.BottomSheetViewModel
import voice.features.bookOverview.deleteBook.DeleteBookViewModel
import voice.features.bookOverview.editBook.EditBookViewModel
import voice.features.bookOverview.fileCover.FileCoverViewModel
import voice.features.bookOverview.pair.PairEbookViewModel

abstract class BookActionsScope private constructor()

@GraphExtension(scope = BookActionsScope::class)
interface BookActionsGraph {
  val bottomSheetViewModel: BottomSheetViewModel
  val editBookViewModel: EditBookViewModel
  val deleteBookViewModel: DeleteBookViewModel
  val fileCoverViewModel: FileCoverViewModel
  val pairEbookViewModel: PairEbookViewModel

  @GraphExtension.Factory
  @ContributesTo(AppScope::class)
  interface Factory {
    fun createBookActionsGraph(@Provides bookId: BookId): BookActionsGraph

    @ContributesTo(AppScope::class)
    interface Provider {
      val bookActionsGraphProviderFactory: Factory
    }
  }
}
