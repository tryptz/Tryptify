# Ask validation · 19 December 2026

Ask can now take a second instruction. Start with “Fastest German hardtekk”, then try “slower”, “same but no remixes” or “more like this”. The last successful request supplies the subject and filters. Asking for a new subject resets them. A catalogue switch clears the context. The app keeps the intent and up to 240 exclusion keys in memory. It stores no conversation log.

## What the listener gets

- A named recording appears as soon as the catalogue supplies a match. Tapping starts playback. If recommendations are still loading, the app appends them only while that request and queue remain current. Submitting a prompt alone never replaces playback.
- Ordinary genre and mood requests can also start with the first eligible chart result. A tempo comparison waits for a pool. A slow chart can return a partial list. The sheet shows the resolved subject, count and service.
- Exact artist credits and version words constrain song selection. A single typo in a longer title word can recover when the named artist matches. The app tries one additional artist search on a miss. Full albums preserve distinct versions in order. Requested mixes support up to 30 picks when available.
- TIDAL track radio uses the existing TrypT-hifi recommendations route. The app fetches artist details concurrently, then checks up to three related artists if needed. Qobuz and Deezer keep their own service-specific paths. IDs never seed another provider's radio.

## What the tests establish

| Exercise | Original | Final |
| --- | --- | --- |
| Catalogue fixtures | 17/26 | 26/26 |
| Genre, mood and follow-up routing | 14/19 | 19/19 |
| Extra phrase and title probes | — | 20/20 |
| TrypT-hifi search handler checks | — | 14/14 |

The original follow-up test supplied no history. The rerun gives “Faster than the last one” a previous Hardtekk request. The extra probes also check the isolated phrase, which must not invent a genre. The 20 probes caught three overconfident mood predictions in development. Sleep Token, Party Rock Anthem and The Night We Met now go to catalogue search. These are regression results after tuning. They do not predict accuracy on unseen prompts.

The host harness exercised Android parsing, the packaged genre graph, ranking and request orchestration. It used synthetic tracks and artist details. TrypT-hifi search and radio handlers ran with simulated upstream responses and framework adapters. The Android payload reader decoded those responses. A separate two-turn radio check returned four clean tracks followed by four different tracks. Real catalogue coverage, network timing and playback remain unverified.

The local classifier compares word and character features against bilingual examples for 21 moods. Its confidence threshold rises for bare titles. On the host JVM a warm run over the 20 probes took 138 microseconds median and 230 microseconds at p95 for parsing and routing. The run discarded 500 warmups and timed 1,000 calls. These times exclude graph loading, networking, player startup and rendering.

## Expanded Ask checks

Run the Android unit tests for AskRankingTest, MusicRequestTest and TrackSoundTest. The 50 rows in app/src/test/resources/ask-cases.txt specify a prompt, expected route and sample catalogue response. They exercise the packaged graph, hard constraints and ordering with a fixed seed. Cases 42–45 branch independently from case 41. The first 45 return tracks. The last five should decline without searching. This is a regression set used during development. Real charts, API availability and time to start playback need separate coverage.

A playback job collects three 12-second mono windows before DSP for registered API, Qobuz and Deezer tracks. No separate stream is requested. Track changes cancel collection. Measurement runs on workers and the bounded Android cache stores only 1,500 source-prefixed IDs and feature records. Two independent windows must agree within 2.5% on BPM. Half-time and double-time estimates remain possible. Kick strength blends low-frequency attacks with periodic bass activity. The 32-value embedding encodes spectral magnitude and change. Use it to rank musically related candidates, never to infer genre or recording identity on its own.

The 39-excerpt listening check used three successive 12-second windows per song. 26 had a consensus tempo. The strongest DJ Satomi neighbour for Waves was Little Chance. The opening of Rock It read as 86.9 BPM. The updated bass score puts So High above Fast Car. No audio, credentials or catalogue links are included in the tests.

Ranking still prioritizes exclusions and recording deduplication. Within eligible candidates, playback history contributes directed artist transitions for starts 30 seconds to 15 minutes apart. Those counts decay with a 35-day half-life and saturate. They imply no rating or completion. Sound similarity to a requested seed adds at most 1.3, kick preference 1.25 and energy preference 1.1. Adjacent artist history adds up to 0.8 and acoustic continuity up to 0.45. Missing measurements have no bonus. A cache miss leaves ordinary catalogue selection available. Short explanations use local string resources in all eight UI languages.

## Release checks still needed

1. On a phone, start a song during loading. Confirm that the queue grows once. Repeat after replacing the queue, cancelling and switching services. No late tracks should be appended in those three cases.
2. Ask for an exact track, an uncommon remix and an album with multiple editions on each service. Check artist IDs, order, playlist persistence and time to first audible sample on cold and warm connections.
3. Compare an explicit BPM threshold with a relative speed request. Numeric filters require measured tempo or a BPM label. Relative requests may retain unlabeled songs. Check a cache miss, a full playback, a skip during analysis and a repeat after restarting the app. Confirm that an unanswered tempo request leaves the queue unchanged.
4. Check a fresh set of bilingual prompts with real listeners. Report wrong first results, empty answers, repeat rate, first-play latency and early skips separately.
