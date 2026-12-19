# Discover review · Android · 18 December 2026

## The short verdict

Opening Discover should answer “What can I play right now?” The recordings keep asking the listener to configure a recommendation engine. That costs time even on a perfectly smooth display. Worse, some answers contradict their labels. Improving the artwork alone would leave the most damaging failure in place.

My subjective score for the **recorded experience** is **41/100**. This is a design assessment of two sessions. It is neither user research nor a benchmark against Spotify. I would withhold a new score until testing the revised build on a device.

| Question | Score | Why |
| --- | ---: | --- |
| Can I see a good first action? | 7/15 | There are playable covers, but they compete with up to five rows of controls and several unrelated destinations. |
| Does the result earn trust? | 6/25 | Repeated recordings, inappropriate genre cues and exaggerated tempo precision directly contradict the requested intent. |
| Can I keep listening while things load? | 7/20 | The mini player survives. Replacing the content with placeholders takes away the next decision. |
| Can I browse without reorienting? | 7/15 | The same scroll contains a map, a quiz-like deck, a history lesson, radio and record shelves. Each demands a different reading strategy. |
| Can I go from an idea to a queue? | 5/15 | A shelf can be queued but genre search does not understand a song request. |
| Does the experience feel distinctly Tryptify? | 9/10 | The galaxy, glass, artist connections and quality cues are worth protecting. They need better placement. |

## What actually happened

Times are positions in the supplied recordings, rounded to a tenth of a second. They do not measure backend latency. The clips do not establish the installed commit. The service and sort controls in the first clip are already collapsible at b62049b. The daily mix on that branch can also disappear without candidates.

| Evidence | What the listener sees | Design consequence |
| --- | --- | --- |
| 307384 · 0.0 s | “drum” in the field, genre matches, activities, services and sort choices. Two copies of Lullabow below them. | Typing looks like song search while changing only a rail. The duplicated answer makes the catalogue feel tiny. |
| 307384 · 6.7 s | Building Drumfunk and a wall of grey blocks. | Even if frames keep rendering, the useful interface has disappeared. A click on another filter is the only productive thing to do. |
| 307384 · 13.3 s | MGMT under Drumfunk with a 170–180 BPM line and a reference to Breakcore. | The strongest text promises specificity. A small explanation cannot repair a result filed under the wrong heading. |
| 307384 · 20.0 s | Fourteen source genres, subtractable chips, more filters, MGMT again. | People have to reconstruct a query from several horizontal lists. This is valuable expert control buried in a poor default. |
| 307384 · 26.7 s | Ambient for sleep, 40–90 BPM, with 360 and Von dutch. | A genre-level range reads like measured track data. No evidence in the app's unified track model establishes that. |
| 307385 · 0.0 s | A few covers and a large expanse of blank page. | Fast scrolling through very little material still feels slow. |
| 307385 · 9.5 s | Brostep hero, a singleton Brennan Heart row, then swipe discovery. | Three choices each lead to a different kind of screen. The release row spends a full shelf on a single tile. |
| 307385 · 19.0–28.6 s | Galaxy progress followed by a genuinely distinctive interactive galaxy. | Keep this feature. It deserves a deliberate entry point where exploration is the goal. |
| 307385 · 38.1 s | A long artist header squeezes See all. World radio follows. | The eye jumps between icons, narrow type, a clipped header and an unrelated action. |
| 307385 · 47.6 s | A row repeats the same cover. A large Disco history block follows. | A horizontal list of album tracks masquerades as variety. History is useful after choosing a genre. |
| 307385 · 57.1 s | Swipe to discover says 1 of 1 over a Korn cover under Brostep. | A deck of one cannot deliver the promised loop. The deck candidate source still requires a separate quality audit. |

## What to borrow from the Spotify references

1. **Recognition first.** The screenshot with 100% Makina and Greatest hits fits eight recognizable destinations into four compact rows. The visual cue is enough. Tryptify starts with at most four playable recent tracks, one per artist, because a compact phone also needs space for new discoveries.
2. **One visual grammar.** Recents, Jump back in and Recommended for today change size but preserve the same scan order. Section title, cover, title, creator. Keep the typography expressive in the section title and avoid putting every cover in a second tray.
3. **A short route from question to music.** The strongest element in the Satomi result is the playable list. Prose can be reduced to the evidence the listener needs. The selected recording should appear before related-artist work finishes.
4. **Waiting is reversible.** The screenshots show “Slow connection” while the main page remains usable. A spinner earns its place when the listener can cancel, switch tasks and return. Status text should correspond to actual work.
5. **Preserve skepticism.** “Fastest German hardtekk” is a superlative. A search result alone cannot establish the fastest song in a catalogue. Neither artist origin nor a fast-sounding title measures tempo. A hardtekk request should also stay distinct from hard techno.
6. **Skip the distractions.** The large campaign banner consumes almost half a viewport and contributes nothing to this listening task. Tryptify can use that area for a mix and the next playable row.

## Where time goes in the code

| Path | Previous behaviour | Revision and remaining limit |
| --- | --- | --- |
| Genre assembly | A short row could spend 9 seconds on its own pool and a further 6 seconds trying three neighbour pools concurrently. These are maximum budgets, not measured delays. | Drop the second phase. Keep small real rows. The original source can still be slow or have noisy tags. |
| Refresh | An uncached rebuild cleared the shelves and could reset a mood combination. | Pull-to-refresh retains prior rows until the first response and rebuilds the active combination. A genuinely different filter still needs its own results. |
| Pagination | The end marker had to become visible first. | Request near the end, two items ahead. This does not promise a cache hit. |
| Streaming | A late, higher-ranked shelf could insert above a cover. | Append incoming shelves in completion order. This trades some strict priority for stability. The mix and radar can still appear asynchronously. |
| Rendering | The feed subscribed to secondary content and drew repeated frames, badges and pulsing placeholders. | Subscribe to secondary features while Explore is open. Leave cover art exposed. Use small progress indicators and device history. |
| Releases | One shelf per artist, even if there was only a single track. | Interleave these tracks in one shelf. Release radar remains the date-specific destination. |
| Duplicates | Provider IDs alone miss alternate editions. | Compare IDs, ISRC when present, and normalized artist and title. This can collapse distinct versions with identical metadata. History and favorites remain intentionally separate. |

## The request contract

The request sheet is a local, bounded search and ranking system. It has an English and French intent grammar, a small activity classifier, an inverse-document-frequency text scorer fitted to each response, and the existing listening profile. There is no downloaded language model or general conversational reasoning. Network searches still send catalogue queries to the configured service. Local profile weights stay on the device.

| Example | Interpretation | Guardrail |
| --- | --- | --- |
| Play Little Chance by DJ Satomi and similar songs | Check title and credited artist. Present the match, then rank provider neighbours and tracks by that artist. | A cover band's exact title cannot satisfy the named credit. A lead result can play before the full list is ready. |
| Hidden gem like dj Satomi greatest hit album | Normalize the wording, search albums and verify artist and album words. Default to five cuts from that album. | Prefer unheard tracks and lower reported popularity where available. Missing popularity is not proof of obscurity. |
| Hardtekk that is slow | Resolve Hardtekk, prefer slower labelled versions, exclude contradictory tempo evidence. | No change to playback rate. Unknown tempos may remain and are flagged as estimates. |
| Fastest German hardtekk | Require German artist-area evidence from the galaxy data and prefer higher labelled tempos in the sampled results. | Area coverage is sparse. Empty results are possible. No worldwide speed claim and no inference from a name. |
| Joue 2 titres comme Waves par DJ Satomi | Parse the requested count and seed in French. | Counts are upper bounds. Short results stay short. |

A standard song lookup examines up to 60 candidates, then requests artist details and at most three related artists in parallel. A fallback artist search covers sparse catalogues. Album lookups use the album path directly. Genre and mood charts have a separate, more expensive resolution path. Cancel stops an active request. Typing a follow-up leaves the current result playable. Dismissing the sheet keeps it available in Discover. Playback, appending to the queue and saving a playlist are separate choices. A prompt alone never interrupts playback or writes into the library.

See [Ask validation](ask-validation.md) for the follow-up changes, regression results and measurement limits.

## What still needs evidence

- **Catalogue quality.** Removing borrowed neighbours fixes one identifiable cause of misleading shelves. There is no proof the original MGMT and Charli XCX rows came solely from that path. Inspect the upstream chart entries, matched IDs, artist coverage and version metadata before declaring genre accuracy fixed.
- **Prompt coverage.** “Aggressive kicks”, lyrical descriptions, negation beyond the supported filters, arbitrary multi-turn edits, voice input, audio fingerprinting and arbitrary geographic requests need additional data or a richer model. Do not simulate a capability with rotating progress text.
- **Speed.** Capture cold and warm traces on the same device and network. Measure time to first playable item, first matching recording, completed list, tap to audible audio, and p50/p95 frame duration during a long fling. Measure both cache hits and misses. The overlay refresh rate in a video cannot substitute for these measurements.
- **Acceptance targets.** Aim for a warm playable surface within 250 ms, a visible reaction to input within 100 ms, and zero unrelated replacements of a named song in a hand-labelled test set. Count coverage separately so returning nothing cannot earn a perfect score. These are proposed targets, not observed results.
- **Device pass.** Check a fresh install, large text, small screens, slow network, interrupted requests, service changes, repeated queue taps, playlist persistence after restart, and playback through each configured provider. Verify the mini player and system keyboard do not cover the last result.
