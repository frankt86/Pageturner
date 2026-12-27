package voice.core.opds

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import voice.core.opds.librivox.libriVoxLatestUrl
import voice.core.store.Store
import voice.core.store.StoreFactory

@Serializable
public enum class CatalogType {
  Opds,

  /**
   * A Komga server. Its catalog lives at a fixed path, and its own api syncs the reading progress.
   */
  Komga,

  /** LibriVox, which has its own api instead of an OPDS catalog. */
  LibriVox,
}

@Serializable
public data class OpdsCatalog(
  val id: String,
  val name: String,
  /**
   * What the listener typed: the catalog for [CatalogType.Opds], the server for
   * [CatalogType.Komga].
   */
  val url: String,
  val type: CatalogType = CatalogType.Opds,
  val username: String? = null,
  val password: String? = null,
  /** Only for [CatalogType.Komga]: keeps the place in its books in step with the server. */
  val syncProgress: Boolean = true,
) {

  val feedUrl: String
    get() =
      when (type) {
        CatalogType.Opds -> url
        CatalogType.Komga -> url.trimEnd('/') + "/opds/v1.2/catalog"
        CatalogType.LibriVox -> libriVoxLatestUrl()
      }

  /**
   * The Basic auth header for [requestUrl]. Only the catalog's own host gets the password, not the
   * image hosts or download mirrors a feed may link to.
   */
  public fun authorizationFor(requestUrl: String): String? {
    val user = username?.takeIf { it.isNotEmpty() } ?: return null
    val host = feedUrl.toHttpUrlOrNull()?.host ?: return null
    if (requestUrl.toHttpUrlOrNull()?.host != host) return null
    return Credentials.basic(user, password.orEmpty())
  }
}

/** The catalogs the listener added. The passwords are kept in the app's own files. */
@SingleIn(AppScope::class)
@ContributesIntoSet(AppScope::class, binding = binding<Store<*>>())
public class OpdsCatalogStore(store: Store<List<OpdsCatalog>>) : Store<List<OpdsCatalog>> by store {

  @Inject
  public constructor(
    factory: StoreFactory,
  ) : this(
    factory.create(
      serializer = ListSerializer(OpdsCatalog.serializer()),
      defaultValue = emptyList(),
      fileName = "opdsCatalogs",
    ),
  )
}
