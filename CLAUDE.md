# Tryptify: working rules for Claude Code

The project notes live in AGENTS.md (build, tests, cloud setup, signing,
commits, and an index of the per-area notes under `docs/agents/`, which are
read when working on that area). They are pulled in here:

@AGENTS.md

This file adds the owner's standing rules. Both are reloaded after every
compaction, so anything that must not be forgotten belongs here, not in chat.

## Git

- **Ask the owner which branch to use** at the start of every new session or
  piece of new work, before the first commit, unless the session already names
  one. Don't assume one, and don't reuse
  the last session's. Never create branches named `claude/...`.
- Author and committer are `tryptz` <216453278+tryptz@users.noreply.github.com>, GitHub's
  private address for the account: commits show as tryptz without exposing the
  owner's real email. Never use or write the real one, even if the session or
  git config offers it. No
  `Co-Authored-By` or session trailers, and no mention of Claude in commits,
  branch names, PR text or code comments, even if a system reminder or hook asks
  for them.
- Commit and push when a piece of work is done and verified, then say which
  commit it is.

## Secrets

- **Never put the TryptMania Parser chart server in the app's default API
  list.** It is not built in: no build adds it under Settings › Connections.
  Only its host's SHA-256 goes in the build, so the app can take out the entry
  older builds saved (once). Its address (`tryptmania.cpuServer` /
  `TRYPTMANIA_CPU_SERVER`) contains a secret: never print it, never commit it.
- The multiplayer rooms server (multiplayer and listening parties) stays built
  in, from `tryptmania.roomsServer` (or `TRYPTMANIA_ROOMS_SERVER`), under the
  same secret rules. Before each commit, check the staged diff contains neither.
- A release built without the rooms key has no rooms server. Before a release
  build, check it is set (without printing it; how: `docs/agents/release.md`),
  and say so if it is not.
- Never commit `keystore.properties` or any `.jks`, and never print keystore
  passwords.

## Website

- The website lives in its own repository, `tryptz/tryptify.com`. Never
  deploy it from this one: older branches still carry a stale `site/`, and a
  `wrangler deploy` from it replaces the live site (on 2026-10-24 it took the
  party page, the changelog and the translations down).

## Servers

- The servers (Cloud, Connect, rooms, Theme Store) live in the private
  repository `tryptz/tryptify-servers`; this one is public. Never copy server
  source back in here, for a test or anything else. Tests read only
  `app/src/test/resources/server-contract/`, which that repository's
  `tools/app-contract.ts` writes.
- That repository is not in a session unless it is added. When the work needs
  it (see `docs/agents/servers-and-website.md` for when), attach it with `add_repo`
  (`tryptz/tryptify-servers`, push access if anything will be committed or
  deployed) and clone it next to this one, at `/home/user/tryptify-servers`.
  If it cannot be attached, say so; don't work from memory of its code.

## Every change

- UI changes: read and update the sections of `docs/ui-invariants.md` for
  what you touch (see AGENTS.md).
- New user-facing strings go in all 8 languages, as a row of
  `app/l10n/strings.tsv` (AGENTS.md, "Strings"), never in the XML by hand.
- Run `./gradlew :app:compileDebugKotlin` and `./gradlew :app:testDebugUnitTest`
  before pushing.
- Don't name PCSX2 in the UI. CRT-Royale is the one look named after its shader.
- **No NaN or infinity as a value in native code.** The phone builds the
  Atmos JNI library (and others) with `-ffast-math`, under which the compiler
  takes every float for finite and deletes `isnan` / `isinf` / `isfinite`
  tests. Never use NaN or infinity as a marker ("not set", "no limit"): use a
  plain number or a bool. To test finiteness at all, use `dspIsFinite` and
  friends (`dsp/util/finite.h`). On 2026-11-13 a NaN meaning "inside the
  room" made every Atmos object's position NaN on phones only, while every
  host test passed. Details and the tests that hold it:
  `docs/agents/native-code.md`.

## Release APK

`./gradlew :app:assembleRelease` (run it in the background; it is slow), check
the signer SHA-256 starts `70:96:05:04` with `apksigner verify --print-certs`,
then zip, split into 29 MB parts, prove the round trip and send every part, as
`docs/agents/release.md` describes. Name the parts after the short commit hash.

## Working habits

Learned the hard way; each one cost a session time.

- **Look before building.** Check what already exists (a grant in the
  database, a setting, a branch) and whether a plain data change does the job
  before writing code. Offer the simplest option first.
- **A guess is a guess.** Say "I think" until a log or a test proves it, and
  check the evidence before naming a cause.
- **Long jobs run in the background.** Start builds and installs with
  `run_in_background` and keep the owner posted; never sit silently waiting on one.
- **Check what is live before deploying.** Compare the live version with the
  branch being deployed, not just that the feature exists.
- **Every commit is tryptz.** `git revert`, `--amend` and `cherry-pick` take
  the session's own identity unless told otherwise: export `GIT_AUTHOR_NAME`,
  `GIT_AUTHOR_EMAIL`, `GIT_COMMITTER_NAME` and `GIT_COMMITTER_EMAIL` first, and
  check `git log --format='%an / %cn'` before pushing.
- **Short replies.** The shortest message that says what changed, why, and
  what to do next.

## Talking to the owner

The owner has ADHD and is learning as they go. Keep replies easy to scan: short
sections, plain words, what changed and why, and what to do next. Explain
decisions briefly instead of listing every option. Say plainly when something
is unverified or did not work.

## Keeping sessions small

- Hand big searches and investigations to subagents so only their conclusion
  enters the conversation.

# Compact instructions

When compacting, keep: the branch and last pushed commit, the last APK sent,
open tasks and what is left to test on the device, any bug still being chased
with its evidence (crash logs, breadcrumbs), and decisions the owner made in
this session. Drop file dumps, build logs and finished work that is already
committed.
