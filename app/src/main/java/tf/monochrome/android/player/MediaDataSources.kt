// SPDX-License-Identifier: GPL-3.0-or-later

package tf.monochrome.android.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import tf.monochrome.android.data.api.ApiServerAccess
import tf.monochrome.android.data.cache.DeezerPartialDataSource
import tf.monochrome.android.data.cache.DeezerStreamCacheManager
import tf.monochrome.android.data.cache.QobuzPartialDataSource
import tf.monochrome.android.data.cache.QobuzStreamCacheManager
import tf.monochrome.android.data.cache.SchemeRoutingDataSource
import tf.monochrome.android.data.net.CleartextPolicy

/**
 * How the app reads a song's bytes, wherever they are: one stack for the
 * player, the song preview and the lyrics transcriber, so the rules on it
 * hold for all three.
 *
 * Everything DefaultDataSource handles (file / content / asset / http), plus
 * the `qobuz://` scheme, which plays a Qobuz track out of the cache file while
 * it is still downloading instead of waiting for the last byte, and
 * `deezer://`, which reads (and decrypts) Deezer's.
 *
 * The HTTP half is built explicitly rather than left to the default, for live
 * radio. Two of its defaults are wrong for a public directory of
 * community-run streams: cross-protocol redirects are refused, and a large
 * share of stations bounce between http and https on the way to the audio,
 * so they fail before a byte arrives; and the default User-Agent gets a 403
 * from a fair number of Icecast servers. Neither matters for TIDAL, Qobuz or
 * Deezer — this only permits requests that would otherwise hard-fail.
 *
 * A stream carrying a sign-in (a music server's) goes over http:// only at
 * home ([CleartextPolicy]), and a server's password goes along to its own
 * streams ([ApiServerAccess]).
 */
@Singleton
@OptIn(UnstableApi::class)
class MediaDataSources @Inject constructor(
    @ApplicationContext private val context: Context,
    private val qobuzCache: QobuzStreamCacheManager,
    private val deezerCache: DeezerStreamCacheManager,
    private val serverAccess: ApiServerAccess,
) {
    fun factory(userAgent: String): DataSource.Factory {
        val http = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setUserAgent(userAgent)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(15_000)
        val guarded = ResolvingDataSource.Factory(http) { spec ->
            CleartextPolicy.requireForMedia(spec.uri.toString())
            serverAccess.withPassword(spec)
        }
        val default = DefaultDataSource.Factory(context, guarded)
        val qobuz = QobuzPartialDataSource.Factory(qobuzCache)
        val deezer = DeezerPartialDataSource.Factory(deezerCache)
        return DataSource.Factory {
            SchemeRoutingDataSource(default.createDataSource(), qobuz.createDataSource(), deezer.createDataSource())
        }
    }
}
