package voice.core.freebooks.download

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.Downloader
import androidx.media3.exoplayer.offline.ProgressiveDownloader
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import java.io.File
import java.util.concurrent.Executor
import okhttp3.OkHttpClient
import voice.core.playback.di.RemoteMediaDataSource

/**
 * compat: The audio of free books. Their chapters are urls. Downloads live in a cache keyed by
 * those urls, so a downloaded book plays from the device.
 */
@SingleIn(AppScope::class)
@Inject
internal class FreeBookMedia(
  context: Context,
  okHttpClient: OkHttpClient,
) {

  val databaseProvider = StandaloneDatabaseProvider(context)

  // perf: no backup: downloads are large and come back from the internet
  private val folder = File(context.noBackupFilesDir, "freebooks/downloads")

  val cache: SimpleCache by lazy { SimpleCache(folder, NoOpCacheEvictor(), databaseProvider) }

  private val upstream: DataSource.Factory = OkHttpDataSource.Factory(okHttpClient)

  /**
   * product: Plays what was downloaded and streams the rest. Streaming doesn't write to the cache,
   * which only holds what the listener chose to download.
   */
  val playbackDataSourceFactory: DataSource.Factory = DataSource.Factory {
    CacheDataSource.Factory()
      .setCache(cache)
      .setUpstreamDataSourceFactory(upstream)
      .setCacheWriteDataSinkFactory(null)
      .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
      .createDataSource()
  }

  fun downloader(
    request: DownloadRequest,
    executor: Executor,
  ): Downloader =
    ProgressiveDownloader(
      MediaItem.Builder().setUri(request.uri).setCustomCacheKey(request.customCacheKey).build(),
      CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(upstream),
      executor,
    )
}

@BindingContainer
@ContributesTo(AppScope::class)
object FreeBookMediaModule {

  @Provides
  @RemoteMediaDataSource
  private fun remoteMediaDataSourceFactory(media: FreeBookMedia): DataSource.Factory =
    media.playbackDataSourceFactory
}
