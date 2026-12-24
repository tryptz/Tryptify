# Sign-ins, servers and the network

Moved out of the root `AGENTS.md`, which lists every one of these
files and when to read it. Read this one before working on HTTP, sign-ins, stored secrets, Subsonic, a server's password, or Tryptify Cloud.

## Plain http:// is for servers at home only

`data/net/CleartextPolicy.kt` is the one rule, and every HTTP stack asks it:
the API client (an OkHttp network interceptor in `NetworkModule`, so
redirects are checked too), the player and song previews (a
`ResolvingDataSource` in front of the HTTP source), and Coil (its own
OkHttp fetcher in `MonochromeApp`). http:// goes only to localhost, private
and link-local ranges, 100.64/10 (Tailscale) and home names (`.local`,
`.lan`, `.home.arpa`, `.internal`). Audio and covers without a sign-in in
their address (internet radio) may still use http:// anywhere. A Subsonic
plain password (`p=`) never goes over http://, home or not. The manifest keeps
`usesCleartextTraffic="true"` because Android's own config cannot say "any
private address"; the policy is what refuses.

Logs go through `debug/LogRedactor.kt` before they are kept, shown or written
to a crash file: tokens, codes, Subsonic `t`/`s`/`p`/`u`, keys, JWTs and the
rooms server's secret path. Sign-in links are PKCE only
(`SupabaseAuthManager.handleDeepLink`); tokens in a link's fragment are
ignored. Android backup and device transfer leave out SharedPreferences and
`monochrome_prefs` (`res/xml/data_extraction_rules.xml`, `backup_rules.xml`),
which hold every sign-in. `CleartextPolicyTest` and `LogRedactorTest` hold
these.

## Discord presence

Discord presence uses the public application ID and the Discord app. At
startup remove the legacy credential, transport choice and channel ID.
Preserve the application ID and the listener's opt-in.

## Sign-ins on the phone are sealed

Every sign-in the app keeps is encrypted before it is written
(`data/security/SecretBox.kt`, 2026-12-11): AES-256-GCM with a key made in,
and never read out of, Android's keystore. In `monochrome_prefs` that is
`PreferencesManager.SEALED_KEYS` (Spotify's refresh and access tokens, its pending verifier, the Subsonic server, the
servers' passwords and Tryptify Stream's pass, Last.fm's session and secret,
ListenBrainz's token), read through
`secrets.open` and written through `sealed`. The Supabase session is kept by
`SealedSessionManager` in its own `supabase_session` file (it moves a
session the library kept in plain JSON on its first read), and the PKCE
verifier is sealed too. A sign-in kept in a new key goes into `SEALED_KEYS`.

A value an older build wrote is read as it is and sealed at the next start
(`sealStoredSecrets`). A sealed value that no longer opens (the key is gone)
reads as nothing, which is a sign-out of that service; a phone whose keystore
cannot seal keeps values as written and logs it (tag `SecretBox`). A sealed
value opens on that phone only, so none is ever synced. `SealedSecretsTest`
holds all of it on the JVM's AES-GCM; nothing of it has run on a phone yet.

## A sign-in the server ends is ended in the app

Signing out everywhere (the website's account page) ends every session of the
account. A phone learns of it at its next token renewal, when supabase-kt
clears the session by itself. `SupabaseAuthManager.watchSession` follows that:
it clears `userProfile`, puts `auth_signed_out_by_server` above the sign-in
form and shows it once as a toast. `userProfile` is the app's own copy, so
without this the account stayed on screen while every sync was refused, and
signing in again uploaded nothing until a restart (the coordinators start on a
change of account id). No network is not this: the session is kept. The rule is
`SignInEnded`, held by `SignInEndedTest`.

## A listener's Subsonic server is a device secret

Settings › Connections › Music server stores one Subsonic server
(`data/subsonic/`) in the DataStore key `subsonic_server`, deliberately not in
`SETTINGS_SYNC_KEYS`. It holds a token and salt, never
the password, unless the server refuses tokens (API older than 1.13.0, or error
41/42), and then the password's hex. Keep that sign-in out of everything that
leaves the app or is written down: `PlaybackSource.Subsonic` holds only the
song id (the stream URL is built in `StreamResolver` at play time), and artwork
is a `subsonic-cover://` reference resolved only by the app's own Coil
(`SubsonicCoverMapper`). `SubsonicTest` checks that nothing mapped from a server
contains the token or the password.

The media session is the other place that reference is resolved, and it gets
the picture, never an address: its bitmap loader is
`SubsonicCoverBitmapLoader` (set in `PlaybackService`, in front of Media3's
own), which answers a reference with the bytes from
`SubsonicRepository.coverArtBytes`. Without it Media3 took the reference for a
web address and the notification, the lock screen and Bluetooth had no cover
("unknown protocol: subsonic-cover", 15 times in one of the owner's logs of
2026-11-18): for every song played from its copy on the phone
(`resolveLocalFile` carries the song's reference and no bytes), and any whose
picture missed the 2.5 s `resolveSubsonic` waits. Never fix that by putting
the real getCoverArt address on a `MediaItem`. `SubsonicCoverBitmapLoaderTest`
holds the routing.

## A server's password is a device secret

A TrypT HiFi with `ACCESS_PASSWORD` set (trypt-hifi's `middleware.ts`) answers
401 without it. The password is given under the address in Settings ›
Connections › Add API (adding a listed server again with a password changes
it), and kept by `ApiServerAccess` in the DataStore key `api_server_passwords`,
by server URL, deliberately not in `SETTINGS_SYNC_KEYS`: the server list syncs,
its passwords do not. It goes out as `X-Access-Key` on every request and
stream to that server's origin only: the API client's network interceptor
(`NetworkModule`, per redirect hop) and the players' data sources
(`PlaybackService`, `SongPreview`). `ApiServerTest` holds the origin match.

A Tryptify Stream subscriber's pass (the subscription was called HiFi Pro
until 2026-12-11; the code still says `HifiPro` and `hifi`) (`hp2.…`, a day at most, from Cloud's
`/v1/hifi/pass`) is kept in the same place and sent the same way, in the
password's stead, by `HifiProAccess`; what it does with the entry under
Connections and when is in `docs/ui-invariants.md`, "Tryptify Stream", and held by
`HifiProRulesTest`. A pass TrypT HiFi refuses with a 401 is renewed by the
client's authenticator (`NetworkModule`) and the request sent once more; the
players' data sources have no such second try. Like a password, a pass is
never logged, synced or put in an address.

## Tryptify Cloud

The paid music storage. The server is `cloud/` in tryptz/tryptify-servers (a
Cloudflare Worker with D1 and R2, PolyForm Noncommercial; see its README). The app side is
`data/cloud/` and Settings › Connections › Tryptify Cloud. Its address is
`BuildConfig.TRYPTIFY_CLOUD_URL`, overridable with `tryptifyCloud.url` in
`local.properties`. Like the Theme Store, it holds no secret: calls carry the
Supabase session.

The cloud is played by saving it as the Subsonic server, with a device
password from `POST /v1/subsonic-keys`, so everything above about that server
applies. `CloudTest` holds the app to the server's error codes and JSON.
