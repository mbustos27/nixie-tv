# Agents guide: Nixie for TV

For AI coding agents, and the people who run them. Read this before you change anything here. The README is for
users; this file is for whoever writes the code.

## 1. What this is

Nixie for TV is a Jellyfin and Silo app for Android TV and Google TV, written in Kotlin with Compose for TV and
Media3. It is a GPL-3.0-or-later fork of [Glacier](https://github.com/Glacier-Jellyfin/glacier-androidtv) (based on
v0.10.1), and it is the TV sibling of Nixie for Windows ([mbustos27/nixie](https://github.com/mbustos27/nixie)).
Fire TV support is planned from this same repository ([docs/FIRE-TV-PLAN.md](docs/FIRE-TV-PLAN.md)).

**Glacier is the app, and Nixie is a layer over it.** Each Glacier release has to stay a plain `git merge`:

- Nixie's own code lives in its own packages (`io.github.mbustos27.nixie.tv.*`) and its own modules (`theme/*`,
  `gate/`, `baselineprofile/`).
- A change inside a Glacier file is a small hook, usually one line, marked `// Nixie:` (or
  `// Nixie (<stream>):`). The hook calls Nixie's code and returns. Never pull an interface out of a Glacier class.
- Every changed Glacier file gets a row in [DIVERGENCE.md](DIVERGENCE.md).
- Glacier's package names (`io.github.glacier_jellyfin.androidtv`), its identifiers and its own strings stay as they
  are.
- `upstream` is Glacier, fetch only. Merging Glacier's updates is the maintainer's job
  ([docs/GLACIER-BASE.md](docs/GLACIER-BASE.md#merging-glaciers-updates)).

The hook pattern for Silo: [docs/SILO-NATIVE.md](docs/SILO-NATIVE.md#the-hook-pattern). The theme contract (tokens and
slots): [docs/THEMES.md](docs/THEMES.md).

### Map

| Path | What |
|---|---|
| `app/` | Entry point, navigation and screens. Glacier's features are under `io.github.glacier_jellyfin.androidtv`; Nixie's are under `io.github.mbustos27.nixie.tv` (`home`, `library`, `detail`, `play`, `search`, `silo`, `start`, `trailer`, `channels`, `diagnostics`, `timing`) |
| `app/src/nixie/` | The `nixie` flavor's rebrand: name, icon, banner, and Glacier's strings renamed (en, de, es) |
| `app/src/debug/` | The adb log receiver and provider (debug and staging builds only) |
| `core/designsystem` | Glacier's tokens and focus components, plus Nixie's theme contract (`nixie.tv.designsystem`) |
| `core/jellyfin` | Server discovery, sign-in, API access, the device profile |
| `core/data` | Repositories and settings; Nixie's `nixie.tv.data` and the Silo-native client `nixie.tv.silo` |
| `core/player`, `core/ffmpeg` | Media3 player, segments, trickplay and tracks; the vendored FFmpeg audio decoder |
| `core/updater`, `core/log` | Self-update from GitHub releases; logging and redaction |
| `theme/drivein`, `theme/cinematic`, `theme/editorial` | The three themes. Drive-in is the default |
| `gate/` | The basics gate's on-device checks (`src/androidTest`) |
| `baselineprofile/` | The baseline profile generator |
| `testing/` | The fake server, device answers, emulator helpers, the REUSE test |
| `tools/` | `gate/` (the gate runner), `release-check/` (`nixie-release`), `pull-tv-log.ps1` |
| `scripts/` | FFmpeg build, release notes, playback samples |
| `release/` | `released.txt` and `signing-cert.sha256` (the maintainer's) |
| `detekt-rules/`, `config/detekt/`, `fuzz/` | Lint rules, and the Jazzer fuzz tests |

## 2. Build and test

You need the Android SDK (platform 37) and JDK 21 (Android Studio's own JBR works). Set `JAVA_HOME` and
`ANDROID_HOME` for the shell only. Commands below are PowerShell from the repository root; outside Windows, use
`./gradlew`.

```powershell
.\gradlew.bat :app:assembleNixieDebug
# app\build\outputs\apk\nixie\debug\app-nixie-debug.apk: id io.github.mbustos27.nixie.tv.debug, every ABI

.\gradlew.bat :app:assembleNixieStaging -Pnixie.stagingAsDebug=true
# app\build\outputs\apk\nixie\staging\app-nixie-staging.apk: R8 and the baseline profile, debug key, debug id

.\gradlew.bat :app:assembleNixieRelease
# app\build\outputs\apk\nixie\release\app-nixie-release-unsigned.apk: unsigned, ARM only
```

- **Staging** is the release-like build for speed checks and the gate. Without `-Pnixie.stagingAsDebug=true` its id
  is `.staging`, so it installs beside the debug build.
- **Release** stops (`nixieRequireTmdbToken`) unless `NIXIE_TMDB_TOKEN` holds a TMDB read access token. For any build
  that will not ship, add `-Pnixie.allowNoTmdb=true`, as CI does. Build the real release only when the maintainer
  asks.
- **The version** is `nixie.version` in `gradle.properties`. A test build can take another version with
  `-Pnixie.version=1.2.0-beta.1`; don't edit the file.
- **The FFmpeg decoder** (DTS, TrueHD) needs its native part in `core/ffmpeg/src/main/jni/ffmpeg/`, which git ignores
  ([core/ffmpeg/README.md](core/ffmpeg/README.md)). Without it the app still builds, just without the decoder. A
  release needs it, and the gate stops at an APK without it. Don't download it without the maintainer's OK.

### Unit tests and checks

```powershell
.\gradlew.bat testDebugUnitTest :app:testNixieDebugUnitTest                  # every module's tests
.\gradlew.bat :app:testNixieDebugUnitTest --tests "*ThemeShotsTest*"         # one class
.\gradlew.bat testDebugUnitTest :app:testNixieDebugUnitTest detekt lintDebug lintNixieDebug :app:assembleNixieDebug
python -B -m unittest discover -s testing\fakeserver -p "test_*.py"         # the fake server's own tests
python -B -m unittest discover -s testing\licences -p "test_*.py"           # REUSE.toml
```

- The root `testDebugUnitTest` leaves out the app's own tests. That's why `:app:testNixieDebugUnitTest` is always
  there too.
- Run the third line before you hand work over: it's the PR template's check.
- `.\gradlew.bat detekt -PdetektAutoCorrect` fixes formatting findings. Only findings that are missing from a module's
  `detekt-baseline.xml` fail the build. Don't regenerate a baseline to hide a finding.
- `ThemeShotsTest` and `ThemeScreensTest` draw every theme's screens on the JVM, at text scale 1.0 and 1.3, into
  `app\build\outputs\roborazzi\<Theme>\`. Nothing compares them, so look at the images.
- If you change `tools\release-check`, run `cargo test` there.
- Always run Python with `-B`.

### The basics gate (rule 12)

The gate drives a real build on the emulator with the remote's keys (UiAutomator). It runs against throwaway
Jellyfins, in Drive-in, Cinematic and Editorial. The checks are in `gate/src/androidTest`, one class per `*Gate.kt`
file (`kit/` is the shared kit). A failed check fails the build.

```powershell
.\gradlew.bat :gate:basicsGate "-Pnixie.stagingAsDebug=true"      # builds staging + the checks, runs them all
.\tools\gate\Run-Gate.ps1                                          # the same, from the runner
.\tools\gate\Run-Gate.ps1 -Apk <apk> -SkipBuild -Only AccountsGate -Themes DriveIn
.\tools\gate\Run-Gate.ps1 -Apk <apk> -SkipBuild -Check RowsGate#<method>
.\gradlew.bat :gate:basicsGate "-Pnixie.stagingAsDebug=true" "-PgateArgs=-Themes DriveIn -Only AccountsGate"
```

- **Report:** `build\gate\<time>\gate-report.txt`, one line per check. For each theme, a failed check also gets its
  screenshot, window tree and `keys.log`. Exit codes: 0 when everything passed, 1 when a check failed, 2 when the gate
  couldn't run.
- **Revert check:** run the same command with `-Apk` naming a build without your fix. The check must fail on it.
- **What it needs:**
  - Windows PowerShell and the SDK in `%LOCALAPPDATA%\Android\Sdk`.
  - The AVD `Nixie_TV_API34` (Android TV, API 34, x86).
  - The desktop app's harness script `tools\ui-harness\offscreen\prepare.ps1`, for its run slots. The runner finds a
    desktop checkout named `fluentfin-mpv` beside one of the folders above this one, or uses the path in
    `NIXIE_HARNESS_PREPARE`.
  - The throwaway Jellyfins: `-MainServerRoot` (with its own start and stop scripts and credentials file) and the
    second server, which `Start-SecondJellyfin.ps1` makes on first use (`-SecondServerRoot`). The defaults are the
    maintainer's folders, so pass your own.
  - For `RefusedTranscodeGate`: Python and the TV's fake server. Its video is made once with mpv (`-Mpv`).
- **Servers:** the runner starts the servers that don't answer, and at the end stops only the ones it started
  (`-KeepServers` keeps them running).

### The emulator and its locks

There is one shared emulator, and memory is short. Use it only under the locks.

- **The scripts take the locks.** The gate's emulator takes a slot in the TV gate pool for its whole life. That pool is
  the named mutex `Local\NixieTvGateEmulator`; `NIXIE_TV_EMULATORS` sets its size, 1 to 4, default 2. Each theme's run
  also takes a desktop harness slot, but only while its checks run. Start the emulator only through
  `tools\gate\`, and never copy a script to skip a lock.
- **The coordinator's lock file.** If your coordinator keeps one (for example `coord\tv-emulator.lock` in its
  coordination folder), take it before you start or use the emulator. Create the file with your stream's name and the
  time. If it already exists and is under 45 minutes old, wait, and do unit-test work meanwhile. Delete it when you're
  done.
- **Keeping one emulator up across several runs:**

  ```powershell
  .\tools\gate\Start-GateEmulator.ps1 -Dir <folder>      # in the background; <folder>\status.txt shows "ready <serial> ..."
  .\tools\gate\Run-Gate.ps1 -Serial <serial> -Apk <apk> -SkipBuild -Only <Class>
  New-Item <folder>\release.flag                          # closes it and gives its slot back
  ```

  Never leave it running. Without the flag it closes after `-MaxMinutes` (90).
- **The AVD runs read-only,** so nothing the gate installs stays. While gates run, never start a writable instance of
  `Nixie_TV_API34`: the gates wait for it to close.
- **Reaching the PC from the emulator:** a server on the PC is `10.0.2.2:<port>`. The fake's Silo-native API answers
  only when the `Host` header is `localhost`, so use `adb reverse tcp:<port> tcp:<port>` and
  `http://localhost:<port>`.
- **Debug-build switches:**
  - The theme:
    `adb shell am start -n io.github.mbustos27.nixie.tv.debug/io.github.glacier_jellyfin.androidtv.MainActivity --es nixie.theme Cinematic`.
    It takes `DriveIn`, `Cinematic`, `Editorial` or `Glacier`.
  - The glass tier: `--es nixie.glass Fake`.

## 3. Rules that bind every change

**The design rules.** [docs/DESIGN-RULES.md](docs/DESIGN-RULES.md) is shared with desktop. Every change and every bug
hunt is checked against it:

1. The first screen waits only for what it shows.
2. Time new paths against a throwaway Jellyfin at real scale (about 25,000 items). A fake's timings prove nothing.
3. No whole-library work between a key press and its answer.
4. Nothing destructive runs while data is still "not loaded yet".
5. Sleep, standby and offline release what they hold.
6. Device facts come from the real source (`Display.Mode`, the decoders).
7. Views open at their final size.
8. Every page has a way up to its parent.
9. A switch turned off also stops work already in flight.
10. Detailed logs record durations, never names.
11. The user is not the server's admin.
12. Every basic path is a release gate, tested with data shaped like the real thing.

**Tests come with every change.**

- Unit tests go under the module's `src/test`. Write one test that fails when each piece is broken.
- Do one revert check per fix: undo the fix, watch the test fail, then put the fix back. No mutation runs.
- On a Silo session, a test that walks a screen ends by asserting that `SiloTripwire.trips` is empty.
- A change to a basic path (sign-in, servers, menus, rows, Back, the top bar, text fitting) adds or updates its gate
  check, and runs it in all three themes.
- Check a change you can see with the D-pad (the emulator's remote), never a mouse. Check it in every theme, at text
  scale 1.0 and 1.3.

**Parity with Nixie desktop** ([mbustos27/nixie](https://github.com/mbustos27/nixie)).

- Every desktop release ships with a TV release that has the same features.
- Before you build a feature here, read the desktop's code and docs for it (read only). The words, rules and edge cases
  were settled there.
- Desktop-only parts (the window, mpv, keyboard shortcuts) are named in the plan, never dropped quietly.

**Words.**

- **US English** in everything new or changed, comments included: color, favorite, license, behavior, anonymize.
  Some older docs use British spellings; fix them when you edit the text. Leave Glacier's own files' text alone.
- App text comes in English, German and Spanish. Nixie's strings are in
  `app/src/main/res/values{,-de,-es}/nixie_*strings.xml`. Keep placeholders such as `%1$s` exactly as they are.
- Say "the server" or "the server you use", never "your server", and never give admin advice (`ServerWordsTest`).
- On the Silo path, text never says "Jellyfin". No Glacier name appears in the UI except the credit in About
  (`NoGlacierNamesTest`).

**Themes** ([docs/THEMES.md](docs/THEMES.md)).

- Text contrast is 4.5:1 or better (`ThemeContrastTest`).
- No oblong pills: corner radius 8 at most where width isn't height.
- Glass on chrome only. Focus is never shown by color alone.
- Slots take plain values and callbacks, never a repository or a ViewModel.
- The contract grows only by adding slots or tokens whose default is null.

**New files** carry the SPDX header that Nixie's files use (`2026 Nixie contributors`, `GPL-3.0-or-later`). Add an
entry to [REUSE.toml](REUSE.toml) when no existing path covers the file.

## 4. Secrets and privacy

- **Never log, print, commit or put in a test** any of these: access or refresh tokens, passwords, PINs, Quick
  Connect codes or secrets, server addresses, server names, user names. Tests use made-up values: `example.org`
  hosts and documentation addresses such as `203.0.113.7`. A `toString` on anything that holds a token never shows
  the token.
- **The anonymized diagnostics.** A log is cleaned twice:
  - When a line is stored, `core/log`'s `Redaction` removes tokens, passwords, Quick Connect secrets and Silo's signed
    `st` value.
  - Before a log leaves the box, `Anonymizer` (`NamesScrub`, then `NetworkScrub`) replaces the saved servers with
    `server-1`, users with `user-1`, and other addresses, hosts, e-mail and MAC addresses with numbered placeholders.
  - Nixie's own log lines name items by id, never by title.
  - A new kind of identifying value gets a case in `RedactionTest`, `AnonymizerTest`, `LogPrivacyTest` or
    `NetworkScrubTest`.
- **What leaves the box** is listed in [PRIVACY.md](PRIVACY.md). A change to it, such as a new service or a new
  field, updates PRIVACY.md and the README's "Privacy, in short" in the same change. Online lookups stay off until the
  user turns them on. The one exception is the TMDB trailer lookup, which runs only when the user presses Trailer.
- **Only local fake or QA servers:**
  - `testing/fakeserver` (`tvserver.py` with a profile from `profiles.json`);
  - the gate's throwaway Jellyfins;
  - a local QA Silo, if the maintainer gives you one. Never start, stop or restart a shared QA server yourself.
  - Never sign in to, probe or time anyone's real server. Never write a real server's or provider's host name into a
    file.
- **Credentials.** Never print or commit a test server's credentials file. The gate's fixture is pushed to the
  emulator and removed again, never printed.
- **TMDB.** The fake's TMDB ids are made up, so never send them to TMDB. Test and emulator builds don't carry the token
  (`-Pnixie.tmdbInDev=true` only for a check by hand that the maintainer asks for). Check `NIXIE_TMDB_TOKEN` by its
  length and first three characters only, never its value.
- **The user is not the server's admin** (rule 11). Text and advice never send anyone to the dashboard, the server's
  logs, library scans, plugins or transcoding settings. Diagnose from Nixie's own logs and a test server.

## 5. Signing and releases

- **Agents never sign, and never touch the release key.** Only the maintainer signs, because only the maintainer holds the
  release key and its passphrase. The key never enters the repository, Gradle, CI or a workflow. Agents never:
  - read, list or copy a keystore (`*.jks`, `*.keystore`, `keystore.properties`);
  - set `GLACIER_KEYSTORE_*`;
  - run `apksigner sign`;
  - open the maintainer's release APK folder, which is outside the repository.
- **Never write a `.sha256` file next to an APK, and never run `nixie-release sha256` or `record`.** Those steps mark
  a build as the release. `nixie-release check <apk>` is read only and safe to run.
- **Never commit an APK or a `.sha256` file.** Note that `.gitignore` doesn't list `*.apk`, so check `git status`
  before every commit.
- **Leave release files to the maintainer:** `nixie.version`, the version headings in `CHANGELOG.md`,
  `release/released.txt` and `release/signing-cert.sha256`.

**The release, briefly** (the maintainer; full steps in [docs/RELEASING.md](docs/RELEASING.md)):

1. The basics gate passes on the release commit.
2. The `[Unreleased]` notes become the version's section in the changelog, and `nixie.version` is set.
3. The unsigned release APK is built, with the FFmpeg decoder and the TMDB token.
4. The maintainer signs it.
5. `nixie-release check`, `sha256` and `record` run on it.
6. The tag is pushed on its own (never `--tags`).
7. `gh release create` attaches `Nixie-TV-<version>.apk`, its `.sha256`, and `nixie-tv.apk`.
8. GitHub's digests and the short link are checked.

**The CHANGELOG.** Add your lines under `## [Unreleased]` in `CHANGELOG.md`:

- Write them as `-` items under `### New`, `### Improved`, `### Fixed` or `### Known issues`.
- Write for someone installing Nixie, not for a developer.
- English only. `CHANGELOG.de.md` and `CHANGELOG.es.md` hold no versions.
- The version's section becomes the GitHub release notes and the app's update dialog, which shows only `###` headings
  and `-` items.

## 6. Working rules for agents

- **Work in a worktree, on a `wip/` branch.** Never commit on `main`:

  ```powershell
  git worktree add ..\nixie-tv-wt\<topic> -b wip/<topic> <base branch from your task, usually main>
  ```

- **Commit only in your worktree.** Never push, tag, or create a release or repository. The maintainer merges and
  pushes. Never stash, reset, check out or switch branches in a worktree that isn't yours.
- **Keep `HANDOFF.md` at your worktree's root** (git ignores it). Write down the steps you've done, the current step,
  and any operation in flight with how to check whether it finished. If you're resumed, read it first.
- **Never commit** `HANDOFF.md`, `docs/reports/`, APKs, logs, or anything that holds an address, a name or a token.
- **Processes.**
  - End only the processes you started, by their handle or start time, never by name or a parent process id.
  - Never run `gradlew --stop`: it stops other agents' Gradle daemons.
  - On a shared PC, run one Gradle build at a time.
- **Devices.**
  - Use the emulator. Never install a build on a real TV or box unless the maintainer asks.
  - Never change a device's launcher or system settings.
  - Never write a device's address into the repository, a commit or a shared log.
  - After using a network device, run `adb disconnect <host:port>`. Never run a bare `adb disconnect`: it drops every
    network device, other agents' included.
  - Never run `adb kill-server`, or restart adb, while the gate's emulator runs.
- **No downloads** (SDK images, FFmpeg artifacts, packages, tools) without the maintainer's OK.
- **Reports** give what you ran and its counts: tests passed, gate rows per theme, revert checks. Use real clock
  times, never estimates.

## 7. Controlling a running Nixie for TV

**Nothing exists today.** No command, intent or socket lets an agent drive an installed Nixie for TV. Don't build one
on the side, and don't drive a real box with UI automation.

Debug and staging builds have only two things:

- the theme and glass switches (section 2), emulator only;
- the adb log pull, `tools\pull-tv-log.ps1`. It only accepts a sender holding `DUMP`, writes the anonymized log, copies
  it to a folder outside the repository, removes it from the box and disconnects. It prints the file's path and size,
  never the log.

**Planned:** command-line control over adb, **off by default**. A switch on each device turns it on once. The plan
covers what's playing, play and pause, seeking, tracks, search, resume, and logs with names masked. It never covers
sign-in, servers, deleting or any secret. It is the same `nixiectl` command as desktop's, with `--tv`. See "Command-line control" in
Nixie's [docs/ROADMAP.md](https://github.com/mbustos27/nixie/blob/main/docs/ROADMAP.md).

## 8. Where to find things

| You need | Look in |
|---|---|
| What Nixie changed in Glacier, file by file | [DIVERGENCE.md](DIVERGENCE.md) |
| Glacier's coverage and the merge rule | [docs/GLACIER-BASE.md](docs/GLACIER-BASE.md) |
| Modules and key decisions | [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) |
| Theme contract, hooks, screenshots | [docs/THEMES.md](docs/THEMES.md) |
| Silo-native seam, hook pattern, tripwire | [docs/SILO-NATIVE.md](docs/SILO-NATIVE.md) |
| Design rules | [docs/DESIGN-RULES.md](docs/DESIGN-RULES.md) |
| Release, versionCode rule, updater, log pull | [docs/RELEASING.md](docs/RELEASING.md) |
| Fire TV plan | [docs/FIRE-TV-PLAN.md](docs/FIRE-TV-PLAN.md) |
| Findings from earlier checks on a box | [docs/TV-SESSION-RESULTS.md](docs/TV-SESSION-RESULTS.md) |
| Fake server profiles and device answers | [testing/README.md](testing/README.md) |
| Gate checks and runner | `gate/src/androidTest/`, `tools/gate/Run-Gate.ps1` |
| Release checker | `tools/release-check/` (`nixie-release`) |
| What leaves the box | [PRIVACY.md](PRIVACY.md) |
| Contributing, PR checklist, translations | [CONTRIBUTING.md](CONTRIBUTING.md), `.github/PULL_REQUEST_TEMPLATE.md` |
| Security reports and download checks | [SECURITY.md](SECURITY.md) |
| Plans and dates | Nixie's [docs/ROADMAP.md](https://github.com/mbustos27/nixie/blob/main/docs/ROADMAP.md) |
