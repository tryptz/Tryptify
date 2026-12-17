// SPDX-License-Identifier: GPL-3.0-or-later

package tf.monochrome.android.share

import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.Toast
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import tf.monochrome.android.R
import tf.monochrome.android.data.api.HiFiApiClient
import tf.monochrome.android.data.api.QobuzIdRegistry
import tf.monochrome.android.data.scxyt.ScxytError
import tf.monochrome.android.data.scxyt.ScxytRepository
import tf.monochrome.android.data.scxyt.ScxytShare
import tf.monochrome.android.data.scxyt.ScxytSource
import tf.monochrome.android.domain.model.AlbumDetail
import tf.monochrome.android.domain.model.PlaybackSource
import tf.monochrome.android.domain.model.Track
import tf.monochrome.android.domain.model.UnifiedTrack
import tf.monochrome.android.locale.AppLanguage

/**
 * Share as a link: the tryptify.com/listen link TrypT-hifi's share button
 * makes, for a song (it plays, then the rest of its album) or an album. The
 * person it is sent to opens it in Tryptify and it plays on whichever service
 * they have (SharedLinkResolver).
 *
 * The link is signed by a TrypT-hifi this phone has added when one answers,
 * so its page shows the cover and Discord plays a preview; else it is made
 * here, unsigned, and still plays. A YouTube or SoundCloud song gets a link
 * to the song alone, signed by trypt-hifi-scxyt, which makes its preview
 * when it is shared ([signedSongLink]); the website makes the rest of its
 * page from YouTube's or SoundCloud's own preview. A file of the listener's
 * own is linked as the catalog's song it is a copy of, found by its ISRC or
 * by its name and length ([localLink]). A music server's song, a collection
 * or a radio station has no catalog to point at, so it has no link.
 */
@Singleton
class ShareLinks @Inject constructor(
    @ApplicationContext private val context: Context,
    private val apiClient: HiFiApiClient,
    private val qobuzIdRegistry: QobuzIdRegistry,
    private val scxyt: ScxytRepository,
    private val unifiedTrackRegistry: tf.monochrome.android.player.UnifiedTrackRegistry,
) {
    /**
     * Shares [track], played as [unified] says (null: a legacy track, its
     * catalog read from its ids). [previewStartSec] is where the preview
     * Discord plays begins: where the song is playing, when the song shared
     * is the one playing; null lets the server start a third of the way in.
     */
    suspend fun shareTrack(track: Track, unified: UnifiedTrack?, previewStartSec: Int? = null) {
        val source = unified?.source
        // The song as a catalogue has it, looked for: by its ISRC, else its name and length.
        suspend fun found(why: String): SharedLink? = withContext(Dispatchers.IO) {
            localLink(
                track, unified?.isrc,
                byIsrc = { runCatching { apiClient.findQobuzTrackByIsrc(it) }.getOrNull() },
                byName = { runCatching { apiClient.searchTracks(it, limit = 20) }.getOrDefault(emptyList()) },
            )
        }.also {
            Log.i(TAG, "share link: $why, ${if (it == null) "found in no catalogue" else "found as ${it.source.slug} ${it.track}"} (isrc ${SharedLink.isrcOf(unified?.isrc) ?: "none"}, ${track.duration} s)")
        }
        // A liked or playlisted file of the listener's own, known here only
        // by its saved number: looked for like any file, never linked by that
        // number, which is no catalogue's.
        val savedLocal = source == null && unifiedTrackRegistry.isSavedLocal(track.id)
        // A song from a service the app no longer has: its number is no
        // catalogue's either, so it is looked for the same way.
        val retired = source is PlaybackSource.Retired || (source == null && qobuzIdRegistry.isRetiredTrack(track.id))
        val link = when {
            savedLocal -> found("a saved local file")
            retired -> found("a song from a retired service")
            else -> when (source) {
            is PlaybackSource.Scxyt -> signedSongLink(track, source, unified?.pageUrl) { preview(track.title, it, previewStartSec) }
            // A file of the listener's own: the song it is in a catalogue, if it is in one.
            // A download first by the number it was downloaded under.
            is PlaybackSource.LocalFile -> downloadLink(track, unified) ?: found("a local file")
            // A catalogue's song whose album is not known here (one from a
            // playlist or an import, played from its copy on the phone) has
            // no link of its own making: it is looked for like a file.
            is PlaybackSource.QobuzCached,
            is PlaybackSource.DeezerPreview, is PlaybackSource.HiFiApi, null ->
                linkFor(track, source, unified?.pageUrl) ?: found("a ${source?.let { it::class.simpleName } ?: "catalogue"} song with no album")
            else -> linkFor(track, source, unified?.pageUrl)
            }
        }
        if (link == null) {
            toast(text().getString(R.string.share_link_unavailable))
            return
        }
        share(link, track.title, previewStartSec)
    }

    /**
     * The link of a song downloaded in the app: a download is kept under the
     * number its catalogue gave it ("download_<number>"), so the song it is
     * a copy of is known exactly and nothing has to be searched for. It used
     * to be looked for by name like any file, and a name finds another
     * edition as easily as the right one. Only where TIDAL has that number
     * and it is this song ([exactLink]): a Qobuz or Deezer download's number
     * is not TIDAL's, and is looked for.
     */
    private suspend fun downloadLink(track: Track, unified: UnifiedTrack?): SharedLink? {
        val id = unified?.id?.takeIf { it.startsWith("download_") }?.removePrefix("download_")
            ?.toLongOrNull()?.takeIf { it > 0 } ?: return null
        if (qobuzIdRegistry.isQobuzTrack(id) || qobuzIdRegistry.isDeezerTrack(id) || qobuzIdRegistry.isRetiredTrack(id)) return null
        val theirs = withContext(Dispatchers.IO) { runCatching { apiClient.getTidalTrack(id) }.getOrNull() } ?: return null
        return exactLink(track, theirs)?.also { Log.i(TAG, "share link: a download, by its own number ${it.track}") }
    }

    /** Shares [detail], from the catalog its page loaded it from. */
    suspend fun shareAlbum(albumId: Long, detail: AlbumDetail) {
        val (source, album) = when {
            qobuzIdRegistry.isDeezerAlbum(albumId) -> SharedLink.Source.DEEZER to albumId.toString()
            // A retired service's album has no page to share, and no catalogue's number.
            qobuzIdRegistry.isRetiredAlbum(albumId) -> {
                toast(text().getString(R.string.share_link_unavailable))
                return
            }
            else -> qobuzIdRegistry.albumSlugFor(albumId)?.let { SharedLink.Source.QOBUZ to it }
                ?: (SharedLink.Source.TIDAL to albumId.toString())
        }
        val link = SharedLink(source, album, null, title = detail.album.title, artist = detail.album.artist?.name)
        // An album's preview is a video of its track list with a part of each
        // song, which the server takes many seconds to make. The link is
        // waited for until it is there: pasted in Discord sooner, it showed
        // nothing at all.
        toast(text().getString(R.string.share_preparing, detail.album.title))
        share(link, detail.album.title, waitForPreview = true)
    }

    /**
     * The link for [track]: its catalog, its album there, and its id there;
     * for a YouTube or SoundCloud song, the song and its [page] ([songLink]).
     */
    fun linkFor(track: Track, source: PlaybackSource?, page: String? = null): SharedLink? {
        val (catalog, id) = when (source) {
            is PlaybackSource.Scxyt -> return songLink(track, source, page)
            is PlaybackSource.QobuzCached -> SharedLink.Source.QOBUZ to source.qobuzId
            is PlaybackSource.Retired -> return null
            is PlaybackSource.DeezerPreview -> SharedLink.Source.DEEZER to source.deezerId
            is PlaybackSource.HiFiApi -> SharedLink.Source.TIDAL to source.tidalId
            null -> when {
                // A made-up number: there is no link to make from it.
                unifiedTrackRegistry.isSavedLocal(track.id) -> return null
                qobuzIdRegistry.isRetiredTrack(track.id) -> return null
                track.deezerId != null -> SharedLink.Source.DEEZER to track.deezerId
                qobuzIdRegistry.isQobuzTrack(track.id) -> SharedLink.Source.QOBUZ to track.id
                track.id > 0 -> SharedLink.Source.TIDAL to track.id
                else -> return null
            }
            else -> return null
        }
        val albumId = track.album?.id?.takeIf { it > 0 } ?: return null
        // A Qobuz album loads by its slug; without one, the number still lets
        // the other end find the song by name.
        val album = if (catalog == SharedLink.Source.QOBUZ) qobuzIdRegistry.albumSlugFor(albumId) ?: albumId.toString() else albumId.toString()
        return SharedLink(
            source = catalog,
            album = album,
            track = id,
            title = track.title,
            artist = track.displayArtist.takeIf { it.isNotBlank() },
            durationSec = track.duration.takeIf { it > 0 },
        )
    }

    /**
     * The preview of the YouTube or SoundCloud song [mediaId], from
     * trypt-hifi-scxyt: seconds of sending a YouTube song up and encoding its
     * clip, so the listener is told the tap was taken. Signed out there is
     * nothing to wait for: the server would only refuse it.
     */
    private suspend fun preview(title: String, mediaId: String, startSec: Int?): Result<ScxytShare> {
        if (!scxyt.isSignedIn()) return Result.failure(ScxytError.SignedOut())
        // Says what the wait is for: the share sheet opens only once the preview is made.
        toast(text().getString(R.string.share_link_preparing, title))
        val share = withTimeoutOrNull(PREVIEW_WAIT_MS) { withContext(Dispatchers.IO) { scxyt.share(mediaId, startSec) } }
            ?: Result.failure(ScxytError.Timeout())
        share.onFailure { Log.i(TAG, "share link: no preview for $mediaId, shared without it: ${it::class.simpleName}: ${it.message}") }
        return share
    }

    private suspend fun share(link: SharedLink, title: String, previewStartSec: Int? = null, waitForPreview: Boolean = false) {
        val url = link.album?.let { apiClient.shareLink(link.source.slug, it, link.track, previewStartSec, waitForPreview) } ?: SharedLink.url(link)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, url)
            putExtra(Intent.EXTRA_SUBJECT, title)
        }
        // Launched from the application context, so it needs a task of its own.
        val chooser = Intent.createChooser(send, text().getString(R.string.share_link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(chooser) }.onFailure { Log.w(TAG, "share link: launch failed", it) }
    }

    private fun text(): Context = AppLanguage.wrap(context)

    private fun toast(message: String) {
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }

    companion object {
        private const val TAG = "ShareLinks"

        /**
         * The longest a share waits for its preview, the song's fetch onto
         * the phone included when it is not in the cache, before it goes
         * without one.
         */
        const val PREVIEW_WAIT_MS = 120_000L

        /**
         * The playing song's position as a preview's start, in whole
         * seconds; null for no position (nothing loaded yet). The server
         * holds it inside the song: shared in the last seconds, the clip is
         * the song's last thirty.
         */
        fun previewStart(positionMs: Long): Int? = if (positionMs < 0) null else (positionMs / 1000).toInt().coerceAtMost(99_999)

        /**
         * The link for a file of the listener's own: the catalogue's song
         * that it is a copy of. A file bought or downloaded from TIDAL, Qobuz
         * or Deezer says which recording it is in its ISRC tag, and Qobuz
         * finds a recording by that code ([byIsrc]): the link is to that
         * song, on its album, with the code in it, so whoever opens it gets
         * the same recording on whichever service they have. Without a code,
         * or where Qobuz has none for it, the catalogue is searched for the
         * artist and title ([byName]) and the song of the file's own length
         * is taken ([sameSong]): a live take or a remaster is another length.
         * Null when neither finds it: a recording of one's own has no link.
         *
         * The preview still starts where the file is playing: the caller
         * hands the position to the server with the link, which holds it
         * inside the song by the song's length.
         */
        suspend fun localLink(
            track: Track,
            isrc: String?,
            byIsrc: suspend (String) -> tf.monochrome.android.data.api.QobuzTrackMatch?,
            byName: suspend (String) -> List<Track>,
        ): SharedLink? {
            val code = SharedLink.isrcOf(isrc)
            val title = track.title.takeIf { it.isNotBlank() }
            val artist = track.displayArtist.takeIf { it.isNotBlank() }
            val length = track.duration.takeIf { it > 0 }
            if (code != null) {
                val match = byIsrc(code)
                val slug = match?.albumSlug?.takeIf { it.isNotBlank() }
                if (match != null && slug != null) {
                    return SharedLink(SharedLink.Source.QOBUZ, slug, match.trackId, code, title, artist, length)
                }
            }
            if (title == null) return null
            val found = sameSong(byName(listOfNotNull(artist, title).joinToString(" ")), track) ?: return null
            val album = found.album?.id?.takeIf { it > 0 } ?: return null
            return SharedLink(SharedLink.Source.TIDAL, album.toString(), found.id, code, title, artist, length)
        }

        /**
         * The link to [theirs], the catalogue song a file's own number names,
         * when it is [file]'s song by title, artist and length ([sameSong]);
         * null when it is another song, which is what a number from another
         * catalogue finds on TIDAL.
         */
        fun exactLink(file: Track, theirs: Track): SharedLink? {
            if (sameSong(listOf(theirs), file) == null) return null
            val album = theirs.album?.id?.takeIf { it > 0 } ?: return null
            return SharedLink(
                SharedLink.Source.TIDAL, album.toString(), theirs.id, null,
                file.title.takeIf { it.isNotBlank() }, file.displayArtist.takeIf { it.isNotBlank() },
                file.duration.takeIf { it > 0 },
            )
        }

        /** How far a catalogue song's length may be from the file's, in seconds, and still be it. */
        const val SAME_LENGTH_SEC = 2

        /**
         * Of [candidates], the one that is [file]'s song: the same title and
         * artist once case, punctuation and bracketed notes
         * ("(Remastered 2011)", "[Explicit]") are set aside, and a length
         * within [SAME_LENGTH_SEC] of the file's, the nearest first. A file
         * that does not know its length is not matched by name at all: the
         * title alone would hand out the wrong version.
         */
        fun sameSong(candidates: List<Track>, file: Track): Track? {
            if (file.duration <= 0) return null
            val title = plain(file.title)
            val artist = plain(file.displayArtist)
            if (title.isEmpty()) return null
            return candidates
                .filter { it.id > 0 && plain(it.title) == title }
                .filter { c ->
                    val theirs = plain(c.displayArtist)
                    artist.isEmpty() || theirs.isEmpty() || theirs.contains(artist) || artist.contains(theirs)
                }
                .filter { kotlin.math.abs(it.duration - file.duration) <= SAME_LENGTH_SEC }
                .minByOrNull { kotlin.math.abs(it.duration - file.duration) }
        }

        private val NOTES = Regex("""[(\[][^)\]]*[)\]]""")
        private fun plain(text: String): String =
            NOTES.replace(text, " ").lowercase().filter { it.isLetterOrDigit() }

        /**
         * [songLink], signed with the preview [preview] has the server make,
         * so Discord shows the song's cover with a play button. Whatever goes
         * wrong (signed out, no network, the server's refusal, a song too
         * large to send), the link goes without it: it opens and plays all
         * the same, and Discord shows a small card instead. Nothing is asked
         * for an id that has no link.
         */
        suspend fun signedSongLink(
            track: Track,
            source: PlaybackSource.Scxyt,
            page: String?,
            preview: suspend (mediaId: String) -> Result<ScxytShare>,
        ): SharedLink? {
            if (songLink(track, source, page) == null) return null
            val share = try {
                preview(source.mediaId).getOrNull()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            return songLink(track, source, page, share)
        }

        /**
         * A YouTube or SoundCloud song's link: its video id or track number,
         * its title, artist and length, so a phone signed out of SoundCloud
         * can find it on YouTube, and a SoundCloud song's [page] when it is
         * known, else the one the server found when it made the [share]
         * (null for an id neither service hands out). The [share]'s
         * signature lets the website show the song's preview.
         */
        fun songLink(track: Track, source: PlaybackSource.Scxyt, page: String?, share: ScxytShare? = null): SharedLink? {
            val service = when (ScxytSource.ofId(source.mediaId)) {
                ScxytSource.YOUTUBE -> SharedLink.Source.YOUTUBE
                ScxytSource.SOUNDCLOUD -> SharedLink.Source.SOUNDCLOUD
                null -> return null
            }
            return SharedLink(
                source = service,
                album = null,
                track = null,
                title = track.title.takeIf { it.isNotBlank() },
                artist = track.displayArtist.takeIf { it.isNotBlank() },
                durationSec = track.duration.takeIf { it > 0 },
                song = source.mediaId.substringAfter(':'),
                page = listOfNotNull(page, share?.page)
                    .firstOrNull { service == SharedLink.Source.SOUNDCLOUD && SharedLink.isSoundcloudPage(it) },
                signature = share?.s,
            )
        }
    }
}
