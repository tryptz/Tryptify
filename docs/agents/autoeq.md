# AutoEQ

Moved out of the root `AGENTS.md`, which lists every one of these
files and when to read it. Read this one before working on AutoEQ, its presets and measurements, or the system-wide (Shizuku) mode.

## System-wide AutoEQ has two ways, and one is Shizuku

Settings › Equalizer › System-wide AutoEQ corrects other apps' audio. The
standard way (`audio/eq/SystemAudioEqController`) is Android's own global
effect: a graphic copy of the correction at 31 bands, an ear each, kept alive
by `SystemEqService`. The option under it, "Exact parametric EQ (Shizuku)"
(`audio/eq/shizuku/`), plays the real filters instead. It needs the
[Shizuku](https://github.com/RikkaApps/Shizuku) app installed, running and
allowing the app, and Android 13 or newer.

How it works: `ShizukuPeqController` binds `SystemPeqUserService`, which
Shizuku starts **in its own process with the shell's identity**. That
process registers an audio policy that loops other apps' media playback
back to a recorder, runs it through `SystemPeqDsp` and plays it out as
media. The method is Quve's (github.com/nanbeimerco/Quve, GPL-3.0) and the
service file is under GPL-3.0 with it. Every Android call in it is hidden
and made by reflection.

- It has run on one phone: the owner's OnePlus (Android 17), where the
  service started and the settings row read "On" on 2026-11-24. Whether the
  sound is right there, and every other phone, is untried: compiling and
  its unit tests are all that hold the rest. Say so, and ask for a log (tags
  `ShizukuPeq` in the app's, `SystemPeqService` in Shizuku's process, which
  a sent log does not contain: `adb logcat -s SystemPeqService`).
- OnePlus and OPPO phones limit what the shell may do, and Shizuku shows a
  red card saying so. Its guide says to turn off "Permission monitoring" in
  Developer options; on version 16 and later that switch is reported
  renamed "Disable system optimization", and hidden while the phone's
  language is not English. Reports from other users, not checked here.
- The mode itself uses no network. Shizuku does, to start (wireless
  debugging is Wi-Fi only), and some phones stop it when wireless debugging
  stops (the owner's does). The app cannot keep Shizuku alive. So the
  engine (`SystemPeqEngine`) runs where it can in a helper Shizuku's service
  starts and Shizuku does not own (`SystemPeqDaemon`, reached over a
  loopback socket with a token, `SystemPeqWire` and
  `SystemPeqDaemonClient`), and in the service itself where no helper can
  be had. With neither, the standard effect plays and the mode comes back
  when Shizuku does. Whether the helper survives wireless debugging going
  is untried: ask what the Shizuku line said after Wi-Fi was turned off,
  and for `adb logcat -s SystemPeqDaemon SystemPeqEngine`.
- The rules it must keep are in `docs/ui-invariants.md`, "The Shizuku mode
  is the standard effect's stand-in". The first: the standard effect stands
  down only while the service says it is running.
- `ISystemPeqService.aidl` is both ends of a wire between two builds: never
  renumber a method, and raise `SERVICE_PROTOCOL` when it changes.
- R8: the service is made by name in another process. Its keep rules are at
  the end of `proguard-rules.pro`.

## AutoEQ: presets keep their headphone, and measurements can be offline

An AutoEQ preset keeps the headphone and the measured curves it was fitted
from (`PresetHeadphone`, Room `eq_presets.headphoneJson` since v25, Supabase
`eq_presets.headphone` since the migration `eq_presets_add_headphone`), so
loading it shows them with no network; see "AutoEQ presets and the headphone
picker" in `docs/ui-invariants.md`. Curves are stored as `CompactCurve` text
(`freq,gain;…`, `Float.toString`), which reads back bit for bit, so a fit from
a stored copy is the fit from the download (`CompactCurveTest`). The push
writes an explicit null for a preset with no headphone, like `bands_r`.

The headphone list's offline button downloads every measurement, AutoEq's
results and each squig.link site's left and right ears, about 12,000 of them:
roughly 450 MB fetched and 75 MB kept (`HeadphoneMeasurementDownloader`,
measured on a sample on 2026-11-18). They are kept parsed, one gzipped file
each, under `noBackupFilesDir/headphone_measurements`
(`HeadphoneOfflineStore`), and `HeadphoneRepository` reads them before the
network; the list falls back to the saved one, source by source, when a source
cannot be reached. The download runs in its own scope (not WorkManager), so it
stops with the app, and a new run skips what is saved. At most 8 requests at
once, 4 to GitHub and 2 per squig.link site; a 429 (or GitHub's rate-limit
403) pauses every worker, and a file throttled four times ends the run. Only
each ear's first sample is kept: the sample stepper still needs the network.
