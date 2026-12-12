# YouTube and SoundCloud

Moved out of the root `AGENTS.md`, which lists every one of these
files and when to read it. Read this one before working on YouTube, SoundCloud, PO tokens, or share links.

## YouTube and SoundCloud

Both built in, songs only: `data/scxyt/` and `PlaybackSource.Scxyt`, with the
ids the server has always handed out (`yt:<videoId>`, `sc:<digits>`), so
saved queues, likes and downloads keep working. `ScxytRouter` sends each call
its own way.

**YouTube is extracted on the phone**, with NewPipeExtractor
(`data/youtube/`; GPL-3.0-or-later, from JitPack). YouTube answers a
data-centre address with its bot check, which is all the server ever got; a
phone on a home or mobile network is served. No sign-in. Search asks YouTube
Music's songs (or its music videos where the songs answer nothing, as in a
country without YouTube Music) and YouTube's own videos at once, and takes
from each in turn (`YoutubeMapping.mix`): a song that is only someone's
upload is in YouTube's videos alone. An upload's title names the artist
("East Clubbers- To The Moon And Back"), so it is split at its first spaced
dash and bracketed noise like "(Official Video)" is dropped
(`titleAndArtistOfVideo`); a "- Topic" channel's title is kept whole. A
result over 30 minutes is left out. A pasted YouTube link finds that one
song. A play or
a download first fetches the whole audio (itag 140, AAC, whenever there is
one) into `cacheDir/youtube`, in pieces of 1 MiB at most (`ChunkedDownload`:
googlevideo throttles or refuses open-ended requests), and plays or copies
that file: a stream link is tied to the phone's address and expires, and the
player never sees one. The cache holds 256 MiB, least recently played out
first, never a file used in the last hour (the player may hold it for
gapless playback); `YoutubeAudioCache`. The song next in line, and only
that one, is fetched the same way while the one before plays
(`StreamResolver.warmUpcoming`, `UpcomingPrepare`), so it can be pre-queued
for gapless playback; it waits while the song asked for is still being
fetched, and stops when the queue moves on without it. A
SoundCloud song next has its link asked for ahead and kept for its play,
once (`ScxytRepository.prepareAhead`). Live streams and songs over 30
minutes are refused, as the server refused them. NewPipe needs the R8 rules
at the end of `proguard-rules.pro` (from NewPipe's own app): Rhino runs
YouTube's player script and reaches Java by reflection, protobuf-lite reads
fields by name. It also needs core library desugaring with
`desugar_jdk_libs_nio`, as NewPipe's app has: it calls Java APIs Android only
has from 13 on (URLEncoder and URLDecoder with a Charset,
`Collectors.toUnmodifiableList`) in every search, which would crash YouTube
on Android 8 to 12 without it.

**PO tokens** (YouTube's proof-of-origin tokens) are made in a WebView, as
NewPipe's app makes them: `data/youtube/potoken/`, ported from its
`util/potoken/` (TeamNewPipe/NewPipe master at `00acf2f3`, the commit on
v0.26.5; GPL-3.0-or-later) with `assets/po_token.html`, coroutines in place
of RxJava and the extractor's own downloader for BotGuard's two requests.
`YoutubeOnDevice` hands `PoTokenProviderImpl` to
`YoutubeStreamExtractor.setPoTokenProvider` when it sets NewPipe up. Only
the WEB client's tokens can be made in a WebView; the Android and iOS
clients' need DroidGuard and iOS's app attestation. v0.27 (2026-12-08, from
v0.26.5) took the Android, iOS and embedded clients out, and the provider's
methods for them with them: v0.27.1 fetches a video's streams with the
visionOS client alone, which needs no token, and its `setPoTokenProvider`
does nothing until the extractor supports SABR (`PoTokenWiringTest` holds
the first player request to the visionOS client with the provider set, and
the provider unasked). So on this version the WebView never runs: the
provider stands ready for an extractor that asks, so check an upgrade's
`YoutubeStreamExtractor` for where it asks. The visionOS client's links
are worked out through YouTube's player script (the n parameter, in
Rhino) where the reel client's were not, and on 2026-12-08 that had not yet
run on a phone: a YouTube fault after the upgrade is the first suspect. A token that cannot
be made (no WebView, an old or broken one, a BotGuard or JavaScript error, a
network error, a 20 s timeout, a call from the main thread) is null and
extraction goes on without it; after a failure tokens are not tried for 5
minutes, and after a syntax error in the page never again until the app
restarts. Tokens are kept per visitor data until BotGuard's integrity token
is 10 minutes from expiring, then the WebView is made anew. The page calls
`PoTokenWebView`'s `@JavascriptInterface` methods by name: a keep rule in
`proguard-rules.pro` holds them. `JavaScriptUtilTest` and
`PoTokenProviderImplTest` hold the parsing, the cache and every fallback,
without a WebView; nothing here has run BotGuard on a phone.

**SoundCloud goes through trypt-hifi-scxyt** (its own repository; its
README's "The API Tryptify uses" is the contract), which searches and fetches
with yt-dlp on its machine. Its address is `BuildConfig.SCXYT_URL`,
overridable with `scxyt.url` in `local.properties`. It holds no secret: calls
carry the Supabase session (the token from `CloudRepository.bearer`), and
signed out SoundCloud is off. A play or a download asks `/api/v1/prepare`
first and uses the signed link it returns.

**Share link** on a song from either is a tryptify.com link to the song
alone (`share/SharedLinks.kt`, `ShareLinks.songLink`):
`https://tryptify.com/listen/youtube/track/<videoId>` or
`/listen/soundcloud/track/<number>`, with `title`, `artist` and `duration`
(seconds) in the query, and for SoundCloud `page`, the song's soundcloud.com
address (the server's `Track.url`, carried on `UnifiedTrack.pageUrl`), only
when it is `https://soundcloud.com/<artist>/<song>`. Last comes `s`, the
signature of the preview Discord plays under the cover (its play button).
No TrypT-hifi signs these; trypt-hifi-scxyt does, when the song is shared
(`ShareLinks.signedSongLink`, `ScxytClient.share`): `POST /api/v1/share?id=`
with the Supabase session makes the 30-second clip and answers `s`, and for
SoundCloud the page, used when the song has none. YouTube turns the server
away, so for a YouTube song the phone sends the audio itself: the whole file
from `YoutubeAudioCache` (fetched first, as a play fetches it, when it is not
there; usually it has just played) as the request body, streamed, with its
type (`audio/mp4` or `audio/webm`), up to 40 MB. A SoundCloud song the server
fetches. That takes seconds, so the share says it is preparing the song
(`share_preparing`) and the share sheet opens when the answer comes. Signed
out, or when anything fails (no network, the server's refusal, a song too
large, two minutes without an answer), the link goes without `s`: it opens
and plays the same, and Discord shows a small card. A failed preview never
stops the share. The website (tryptz/tryptify.com) makes the rest of the page
from YouTube's and SoundCloud's oEmbed, and shows the preview only for an
`s` of 16 base64url characters the server vouches for. Opened in the app
(`SharedSongResolver`), `s` is ignored: a YouTube link plays that song, with
no sign-in; a SoundCloud link plays from the server when signed in, and
signed out the best match a YouTube search for its artist and title finds,
with a toast saying so. A catalog song link that no service on the phone has
falls back to YouTube the same way; an album link does not.
`SharedLinkTest` and `SharedSongResolverTest` hold the shapes, the
signature and its fallback, the match and the routing.

**An album's link is waited for.** In Discord an album link plays a video
TrypT-hifi makes, a player in a picture: the cover, the track list, a few
seconds of each song (Discord runs no page of ours, only a video). It takes
longer to make than Discord waits for it, and a link pasted before it was
ready showed nothing, which Discord then remembers for half an hour
(2026-11-18). So the album page's share asks `/api/share/link` with `wait=1`
(`HiFiApiClient.shareLink(wait = true)`), which answers when the video can be
played or after 45 seconds, says it is preparing the album
(`share_preparing`) and opens the share sheet when the link comes; it waits
50 seconds at most. A song's link is not waited for.

**A file of the listener's own has a link too** (`ShareLinks.localLink`): a
file bought or downloaded from TIDAL, Qobuz or Deezer is the catalogue's
song, and is shared as it. Its ISRC tag is asked of Qobuz, which finds a
recording by that code; without a code, or where Qobuz has none for it, the
catalogue is searched for the artist and title and the song within two
seconds of the file's length is taken (`sameSong`: a live take or a remaster
is another length). The code goes in the link either way. A recording found
in neither has no link, as before. A catalogue's own song whose album is not
known on the phone (one from a playlist or an import, shown as "Qobuz via
Local") cannot make its link either, and is looked for the same way.
`LocalShareLinkTest` holds it.

**The preview starts where the song is playing**, when the song shared is
the one playing or paused (`PlayerViewModel.previewStartFor`,
`ShareLinks.previewStart`): the listener picks the moment by sharing at it.
The second goes up as `t=`, to trypt-hifi-scxyt's `/api/v1/share` and to
TrypT-hifi's `/api/share/link`, and each server signs it with the link and
holds it inside the song. Any other song is shared without it and starts a
third of the way in, the servers' own pick. A catalogue clip cut from the
full file is lossless and fades in and out; a YouTube or SoundCloud clip is
the song's own sound copied, so it has no fade.

`ScxytTest` holds the app to the server's JSON and error codes (the share's
upload too), `ScxytRouterTest` holds the routing, and `YoutubeMappingTest`,
`ChunkedDownloadTest`, `YoutubeAudioCacheTest` and the PO-token tests above
the YouTube side, all without a network.
