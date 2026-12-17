# Servers and the website

Moved out of the root `AGENTS.md`, which lists every one of these
files and when to read it. Read this one before working on anything that crosses the wire, the servers repository, or the website.

## Servers

The servers live in their own private repository,
[tryptz/tryptify-servers](https://github.com/tryptz/tryptify-servers), with
their history. They were `server/` here until 2026-10-27: this repository is
public, and the paid storage's billing code should not be. How each one is
tested and deployed is in that repository's AGENTS.md.

It is a separate checkout. Keep it next to this one, so each finds the other
by a relative path:

```
/home/user/Tryptify            this repository (the app)
/home/user/tryptify-servers    git clone https://github.com/tryptz/tryptify-servers
```

A cloud session starts with only this repository; add that one when the work
needs it:

- changing a server's code, or deploying one (`wrangler deploy`, Railway);
- changing what crosses the wire: the Connect protocol, the party and rooms
  messages, Cloud's JSON or error codes, the Theme Store's parts or size caps;
- rewriting `app/src/test/resources/server-contract/` (only its
  `tools/app-contract.ts` does that);
- checking how a server answers when an app bug may be on that side.

App-only work (UI, playback, DSP, strings) does not need it.

| Server | There | What it is | The app's side |
|---|---|---|---|
| Tryptify Cloud | `cloud/` | the paid music storage: a Cloudflare Worker with D1, R2, PayPal and Creem | `data/cloud/` |
| Tryptify Connect | `connect/` | a listener's devices, and moving playback between them | `connect/` |
| Rooms | `rooms/` | Trypt Mania's multiplayer rooms and the listening parties, at `rooms.tryptify.com` | `glyph/multiplayer/`, `party/` |
| Theme Store | `theme-store/` | a Railway Function with its own Postgres | `data/repository/ThemeStoreRepository.kt` |

The app's tests cannot see that repository, so the two that hold the app to a
server read `app/src/test/resources/server-contract/` instead: `cloud.json`
(every error code Cloud sends, and the request fields it reads) for
`CloudTest`, and `theme-store.json` (the pack parts and size caps) for
`ThemeStoreWireTest`. That repository's `tools/app-contract.ts` writes them;
never edit them by hand. After changing one of those values on a server, run
it against a checkout of this repository and commit the files here (`--check`
says whether they are current). `ConnectProtocolTest` follows Connect's
README, which is the protocol: change both together.

Never copy server source into this repository, for a test or anything else.

## Website

The public site (app, Tryptify Cloud and its pricing, Terms, Privacy,
Refunds, Contact, the web player, the party page), static files on
Cloudflare, lives in its own repository,
[tryptz/tryptify.com](https://github.com/tryptz/tryptify.com), with the tools
that build it (its eight languages, the changelog, the headphone list) and
its README. It was `site/` here until it moved out with its history.

What still ties the two together:

- Its prices and grace periods repeat `cloud/src/rules.ts` in
  tryptz/tryptify-servers: change both together.
- `/changelog` is built from `docs/releases/` here, by that repository's
  `tools/site_changelog/build.py` pointed at a full (not shallow) checkout of
  this one. Rebuild it after a release note changes.
- Its web player speaks the same protocols as the app: Connect
  (`connect/` in the servers repository), the listening parties (`rooms/`),
  TrypT HiFi, and
  the Supabase tables the app syncs (`favorite_tracks.source` and the rest).
  A change to one of those changes the repositories involved.
- Its AutoEQ try-out ports `AutoEqEngine`; `WebAutoEqFixtureTest` holds the
  engine to `app/src/test/resources/web-autoeq/`, a copy of that
  repository's `tests/` fixtures. Rewrite them, copy them over, port the
  change.
