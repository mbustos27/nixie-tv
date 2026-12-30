# Where Nixie for TV differs from Glacier

Nixie for TV is a fork of [Glacier](https://github.com/Glacier-Jellyfin/glacier-androidtv) (GPL-3.0-or-later).
`upstream` is Glacier, fetch only. Base: **v0.10.1** (b276936). Nixie's changes stay in its own files and modules,
or in small hooks marked `// Nixie:` inside Glacier's files, so `git merge upstream/main` stays plain. Update this
file with every change to a Glacier file and at every upstream merge.

## Nixie's own files (no merge conflicts possible)

| Path | What |
|---|---|
| `core/designsystem/src/main/java/io/github/mbustos27/` | The theme contract, the focus frame, nixie tubes and Nixie's mark (`docs/THEMES.md`) |
| `theme/drivein`, `theme/cinematic`, `theme/editorial` | The three themes |
| `app/src/main/java/io/github/mbustos27/` | The theme registry (`NixieThemes`) |
| `app/src/test/java/io/github/mbustos27/` | The theme screenshots (`ThemeShotsTest`) |
| `app/src/main/res/values*/nixie_strings.xml` | Nixie's strings, apart from Glacier's |
| `app/src/nixie/` | The rebrand: Nixie's name, banner and icon (the `nixie` flavor's resources) |
| `tools/release-check`, `testing/`, `docs/PHASE0-OWNER.md` | From Nixie's phase 0 |
| `baselineprofile/` | The baseline profile generator (start-up and Home on the TV test server) |
| `testing/emulator/` | Emulator helpers: sign in to the TV test server by Quick Connect, approve its codes for unattended runs |
| `docs/THEMES.md`, `docs/GLACIER-BASE.md`, `DIVERGENCE.md` | Nixie's docs |

## Changes inside Glacier's files

| File | Change | Why |
|---|---|---|
| `core/designsystem/.../GlacierTokens.kt` | `GlacierColors`, `Accent.main/deep` and `GlacierShapes` read the theme's tokens first; the accent's own colours are `swatchMain/swatchDeep`. TV 1.3: `Accent.main/deep` read the accent picked for the theme first, and `GlacierColors.OnAccent`/`OnAccentTint` (Void unless an accent is picked) | Themes change colours and radii without touching screens; the accent colour setting (below) |
| `core/designsystem/.../Controls.kt` | `PillShape` is the theme's pill when it has one | No oblong pills in Drive-in |
| `core/designsystem/.../Focus.kt` | `focusFrame` draws the theme's `FocusLook` when it has one; `focusScale` uses the theme's `focusZoom` | Drive-in's two-tone neon ring; Cinematic's 1.1 zoom |
| `core/designsystem/.../GlacierBackground.kt` | The theme's `pageGround` slot and ground colour | Drive-in's dusk ground |
| `core/designsystem/.../Mark.kt` | `GlacierMark` and `SpinningDiamond` draw Nixie's tube | No Glacier artwork in the UI |
| `app/.../GlacierApplication.kt` | Registers the themes before anything is drawn | The theme switch |
| `app/.../MainActivity.kt` | Debug builds switch themes with `--es nixie.theme <id>` | Theme checks without a picker |
| `app/.../navigation/TopNav.kt` | `topBarChrome` and `topBarEntry` slots, with an underline for the page you are on | Drive-in's marquee bar; the plan's "underline, never a pill" |
| `app/.../ui/MediaRow.kt` | The row's content goes through `nixieRowWithEnd` (Nixie's `library/NixieRowEnd.kt`): its last item is wrapped in a box whose focus properties end Right there (`end = FocusRequester.Cancel`, tv-1.0-r1's rule), so Right on any row's last card stays; `RowEndTest`, `RowEndKeyTest` | The basics gate: Right on the last card of Home's short Up next row went to the top bar's Home; every row built on `MediaRow` (Home, a title's episodes, cast and "More like this", a collection, a person) now ends the same way. A cancelled exit on the whole row passed the JVM tests but not the emulator |
| `app/.../home/HomeScreen.kt` | Each row passes its position (`rowCount`) to `MediaRow` | Numbered headers |
| `core/designsystem/.../GlacierTypography.kt` | `GlacierText.display` uses the theme's `displayFont` | Editorial's serif |
| `app/.../home/Spotlight.kt` | `heroBackdrop`, `heroFade`, `heroPositionMarks` and `heroKicker` slots; square-cornered position marks under a theme pill | Drive-in's outdoor screen; Editorial's framed picture; no oblong pills |
| `app/.../ui/Cards.kt` | `ContinueCard` draws the theme's `stillCard` inside Glacier's frame, with Glacier's lock and hold-OK marks | Cinematic's title over the art |
| `app/.../trailer/YouTubePlayer.kt` | The trailer page loads at Nixie's app-id origin (`https://io.github.mbustos27.nixie.tv/trailer`, `NixieTrailers`) with youtube-nocookie as the embed host, where Glacier claimed its own website; `trailerPage` exposes the page to a test | Nixie never presents itself as another project's site; as Nixie for Windows since 1.4.0 (approved by the owner) |
| `app/.../ui/Backdrop.kt` | `ImagePageGround` is read each time | Follows a theme switch |
| `app/.../setup/QuickConnectScreen.kt` | `quickConnectCode` slot | Quick Connect on nixie tubes |
| `app/.../setup/SetupComponents.kt` | `setupBackdrop` slot behind `SetupLayout` | Drive-in's sign-in backdrop |
| `app/.../setup/SignInScreen.kt` | Opens Quick Connect first when the server offers it (`NixieFeatures.quickConnectFirst`) | The plan: Quick Connect first, password as the fallback |
| `app/.../settings/SettingsScreen.kt` | Settings > Appearance starts with the theme picker (Drive-in, Cinematic, Editorial; Glacier's own look in debug builds only), switching live through `NixieThemes.choose` | The owner's three themes, switchable without a restart |
| `app/.../settings/SettingsScreen.kt` | Swatches show Glacier's own colours; under a theme accent the row is Nixie's accent picker instead (TV 1.3, below) | Drive-in's pink was fixed until TV 1.3 |
| `settings.gradle.kts`, `app/build.gradle.kts` | The theme modules; the screenshot test's dependencies (Robolectric, Compose UI test, Roborazzi) and `testOptions.unitTests` (resources, record mode) | |
| `app/build.gradle.kts` | The `nixie` flavor: application id `io.github.mbustos27.nixie.tv` (debug `.debug`), `nixie.version`, the update feed on Nixie's releases; `UPDATE_CHECK_AT_START` true for the release build type only (debug and staging false) | The rebrand; nothing calls Glacier's releases. The check at start from 1.0 (the owner, 2026-11-25), never in test builds, so the gate and the box's checks never meet the update dialog |
| `app/build.gradle.kts` | Release builds keep `armeabi-v7a` and `arm64-v8a` only (debug keeps every ABI) | The release checker's rule; 32-bit boxes |
| `build.gradle.kts`, `app/build.gradle.kts`, `settings.gradle.kts` | The baseline profile: the `androidx.baselineprofile` plugin (1.5.0), `profileinstaller`, the `:baselineprofile` module; its builds signed with the debug key | Start-up and Home compiled ahead of time (the plan's phase 4) |
| `gradle.properties` | `nixie.version=1.0.0`, versionCode 1000099 by Glacier's rule (major × 1,000,000 + minor × 10,000 + patch × 100 + 99 for a stable release) | Nixie for TV 1.0 (tv-1.0-prep, 2026-11-25). The test builds before it were 0.1.0 (10099) and 0.1.1-beta.1 to beta.4 (10101 to 10104, the last given on the command line), so 1.0.0 installs over every one of them as a new version |
| `app/src/nixie/res` | Every string that names Glacier, renamed (en, de, es: generated from Glacier's strings), the window colours, the banner and the icon | No Glacier name or artwork in the UI. **After an upstream merge, regenerate the strings** if a new one names Glacier (`aapt2 dump strings` on the APK must show "Glacier" only in the credit lines) |
| `app/.../AppModule.kt` | Client name "Nixie for TV"; updater check at start from `UPDATE_CHECK_AT_START` | The server's device list; the release checks at start, test builds only when asked |
| `core/jellyfin/.../DeviceProfiles.kt` | Profile name "Nixie for TV" | The server's view |
| `core/updater/.../ReleaseSelector.kt` | `nixieApkName`: only `Nixie-TV-<version>.apk` is picked, never Glacier's `glacier-androidtv*.apk` | A Glacier release can never be offered to Nixie; the name nixie-release checks |
| `core/updater/.../UpdateManager.kt` | `UpdaterConfig.autoCheckDefault` | The app module decides the check at start's default per build type |
| `core/updater/.../ReleaseFeed.kt`, `ApkDownloader.kt` | User-Agent "Nixie" | The app's name |
| `core/updater/src/test/.../ReleaseFeedTest.kt`, `ReleaseSelectorTest.kt` | The feed test names the asset as Nixie's; the selector tests pick `Nixie-TV-<version>.apk` and never Glacier's names | The tests of `ReleaseSelector`'s change above |
| `REUSE.toml` | An entry for Nixie's own files ("2026 Nixie contributors", precedence "override") and, after it, one giving Glacier's and Nixie's lines to files that began as Glacier's (the rebrand's strings, the themes' `StandIns.kt`); `testing/licences/test_reuse_toml.py` checks both | Glacier's copyright stays wherever its code does |
| `app/.../diagnostics/Diagnostics.kt` | The log's first line and file name say Nixie | The rebrand |
| `app/.../settings/SettingsScreen.kt` | About: source on `github.com/mbustos27/nixie-tv`, and a "Based on Glacier" row | The licence credit |
| `.github/` | Deleted: `release.yml`, `stores.yml` (Amazon, Play), `pages.yml` (Glacier's website), `scorecard.yml` (publishes results), `dependabot-automerge.yml`, `FUNDING.yml`, `CODEOWNERS` (Glacier's maintainer) | Nothing publishes or pings Glacier from Nixie. On a merge, a change upstream made to one of these is a modify/delete conflict: keep it deleted |
| `app/.../library/LibraryScreen.kt` | `libraryHeader` and `letterRail` hooks; the header's second line moved into `headerLine` | Phase 2 theme slots |
| `app/.../ui/FilterChip.kt` | `chip` look (colours, underline for the active chip) | Phase 2 theme slots |
| `app/.../ui/Cards.kt` (`GridCard`, `PosterCard`) | `posterArt` slot in place of the bare artwork | Phase 2 theme slots |
| `app/.../ui/Backdrop.kt` (`DetailBackdrop`) | `item.backdrop` slot | Phase 2 theme slots |
| `app/.../detail/DetailScreen.kt` | `crumb`, `title` slots; `nixiePlayArea()` on both Play rows | Phase 2 theme slots |
| `app/.../ui/Facts.kt` | `facts` slot | Phase 2 theme slots |
| `app/.../detail/DetailComponents.kt` (`EpisodeCard`) | `episodeStill` slot | Phase 2 theme slots |
| `app/.../player/PlayerScreen.kt` | `osdScrim` slot; Glacier's gradients in `glacierScrim` | Phase 2 theme slots |
| `app/.../player/PlayerOsd.kt` | `seekBar` and `times` slots; `OsdGlass` and `OsdSecondary` read each time (the theme's grey) | Phase 2 theme slots |
| `app/.../player/PlayerPrompts.kt` | `skipButton`, `upNextCountdown` slots; Up next's container through `nixiePanelChrome` | Phase 2 theme slots |
| `core/designsystem/.../OptionsPanel.kt` | The panel's fill through `nixiePanelChrome` | Phase 2 theme slots |
| `core/designsystem/.../GlacierTheme.kt` | Keeps the system's font scale (Glacier forced 1.0), up to 1.3 | Large text reaches TalkBack and low-vision users; the plan's "layouts reflow at system font scales" |
| `app/.../detail/DetailComponents.kt` (`EpisodeCard`) | The overview's box is three times the font size (two lines at 1.5 line height) instead of a fixed 48 dp | At large text the fixed box held one line |
| `core/designsystem/.../Focus.kt` (`focusRing`) | The soft drop shadow only on the Live glass tier (`NixieVisuals`) | No offscreen blur on 2 GB boxes |
| `app/.../navigation/TopNav.kt` | Glacier's bar shadow through `nixieShadow` | The same |
| `app/.../ui/Backdrop.kt` (`KenBurns`) | Still on the Flat tier, as with "reduce motion" | Low-RAM boxes |
| `app/.../music/MusicPlayerScreen.kt` | The cover's live blur only on the Live tier; elsewhere a pre-blurred (96 px, scaled up) cover | Never live blur on 2 GB boxes |
| `.gitignore` | HANDOFF, docs/history, release-check's target | Agent files never committed |
| `README.md` | Nixie's own README, with the credit to Glacier | Glacier's README markets Glacier's builds. On a merge, keep Nixie's |
| `SECURITY.md` | Nixie's own: report privately through the repository's private vulnerability reporting, the supported version, how to check a download's `.sha256` | Glacier's pointed Nixie's users to Glacier's advisories. On a merge, keep Nixie's |
| `.github/workflows/ci.yml`, `cflite-batch.yml`, `security.yml` | ci.yml runs the app's own tests (`:app:testNixieDebugUnitTest`, tv-1.0-prep) and lint (`lintNixieDebug`) and checks the nixie flavor's staging APK; the weekly schedules of fuzzing and CodeQL are gone (by hand, and CodeQL on pushes and pull requests) | Actions are off until the fork has its repository; nothing runs by itself, and CI works when they are on |

## Home stream: Home, Continue Watching, sign-in data

Nixie's own files: `core/jellyfin/src/main/java/io/github/mbustos27/nixie/tv/jellyfin/` and
`core/data/src/main/java/io/github/mbustos27/nixie/tv/data/`,
`app/src/main/java/io/github/mbustos27/nixie/tv/home/` and `app/src/main/res/values*/nixie_home_strings.xml`, with their tests
beside them.

| File | Change | Why |
|---|---|---|
| `core/jellyfin/.../Authenticator.kt` | A fresh device id per Quick Connect attempt (fixed before Initiate) and per password sign-in, carried in `SignedInUser.deviceId`; `signOut`, `tokenUserId`, `isTokenValid` take the profile's id | The server keeps one session and token per device id: profiles on one TV no longer share one |
| `core/jellyfin/build.gradle.kts` | Unit tests: Android stubs return defaults, slf4j on the test classpath | The SDK under JVM tests |
| `core/data/.../AccountState.kt` | `StoredUser.deviceId` (null for sign-ins from before) | The profile keeps its token's id |
| `core/data/.../AccountStateUpdates.kt` | `withSignIn` stores the sign-in's device id | As above |
| `core/data/.../AccountRepository.kt` | `pinDeviceId` | Migration: a sign-in from before keeps the install's id, written down |
| `core/data/.../SessionManager.kt` | The session's client goes out as the profile's id; `Session.installDeviceId`; sign-out with the profile's id | As above |
| `core/data/.../settings/SettingsSync.kt`, `app/.../settings/SettingsViewModel.kt` | Settings copies keyed by `installDeviceId` | A copy belongs to the TV, not to one sign-in |
| `core/data/.../media/HomeScreenRepository.kt`, `app/.../profiles/ProfilesViewModel.kt`, `app/.../setup/ServerConnector.kt` | The profile's device id with its token | As above |
| `core/data/.../media/HomeRepository.kt` | Reads `SettingsRepository`; Next Up asked 365 days back with `enableRewatching`; Continue Watching and Up next made by `ContinueWatchingRules` | Two rows, each title once; stale items hidden (a setting) |
| `core/data/.../media/MediaModels.kt` | `HomeContent.upNext` | The Up next row |
| `core/data/.../settings/ProfileSettings.kt` | `ProfileSettings.nixieHome` (`NixieHomeSettings`) | The home stream's settings, apart from Glacier's |
| `app/.../home/HomeViewModel.kt` | `ContinueWatchingRemovals` (remove, Undo, notices); loads go through `nixieRows` (stream H, below) | Remove from Continue watching with an Undo |
| `app/.../home/HomeScreen.kt` | Back to Home restores the card left from, also with Home still composed (`rememberReturns`), asking over a few frames (`requestFocusWhenReady`); hold OK on a Continue watching card opens `NixieRemoveSheetHost` (the held key ignored, Cancel focused, the focus back on the card or its Undo card after); a removed card is `NixieUndoCard` for 10 s; `nixieUpNextRow` after the Continue watching row; Undo hands the focus to the card it puts back (`rememberFocusHandoff`); Glacier's "back to the first card" effect gives way to `NixieKeepRowsFocus`, one hook for every Nixie row (Continue watching, Up next): the focus stays on the same card or its neighbour, no scroll back | As above; Up next shows and hides with the Continue watching row in Settings |
| `app/.../settings/SettingsScreen.kt`, `SettingsViewModel.kt` | A "Continue watching" group after Home's rows: hide stale items (never, 30, 60, 90 days), rewatching in Up next | The two settings |
| `app/.../home/HomeViewModel.kt` | The hero comes from `HeroRepository` (new unwatched titles, then Up next, never Continue watching), is made again on every refresh, and falls back to Up next | The hero rule |
| `app/.../settings/SettingsScreen.kt` | Settings › Home › Hero: an on/off switch in place of the spotlight's sources and "only unwatched" (`nixieHeroRows`) | The rule picks the titles |
| `core/data/build.gradle.kts` | OkHttp 5.5.1 (the SDK's own) as a direct dependency; unit tests: Android stubs return defaults, slf4j on the test classpath | `OkHttpSocketLink`, the server's websocket; the SDK under JVM tests (`SessionDeviceIdTest`) |
| `app/.../home/HomeViewModel.kt` | Starts `LiveUpdates`; each `UserDataChanged` patches the rows and the hero in place (`withUserData`), ends a removal's Undo when newer progress came, and asks for a quiet reload (at most one every 10 s) when a card must come or go | Rows follow the server live |
| `app/.../detail/DetailViewModel.kt` | Marking a show or season watched first notes its episodes (`WatchedUndo`); the same choice again within 10 s puts each back as it was, unless played since | Undo after marking a series or season watched |
| `app/.../home/HomeViewModel.kt` | After each load, `ServerOrder.update`: when the server's library order (`OrderedViews`, as `UserViews` hands it out) changes, the "New in" rows and "My media" cards follow it | Row order from the server |
| `core/data/.../media/MediaMapper.kt` | A box set's title goes through `TidyNames.collection` | Tidy collection names ("[HUB] Marvel" reads "Marvel"); films, shows, episodes and playlists untouched |
| `core/data/.../media/HomeRepository.kt` | Library names go through `TidyNames.libraries` (the server's names back where two would read the same) | Tidy library names: "New in", "My media", Settings |
| `app/.../navigation/TopNav.kt` | `NavTarget.Library` takes a `libraryId` and `name`; the entries go through `nixieTopBar`: up to three starred libraries in place of Movies and Shows, by name | Favourite libraries in the top bar (desktop 1.6); none starred keeps the entries by kind, never "[HUB]" hubs |
| `app/.../navigation/NavBar.kt`, `app/.../library/LibraryScreen.kt` | A starred entry opens its own library, whose page lights that entry (`nixieLibraryTarget`); in `TopNav.kt` selecting it again there does nothing (`isOwnStarredPage`) | The same; Back takes one press |
| `app/.../settings/SettingsScreen.kt` | Settings › Home › Top bar: a star per library, three at most (`nixieTopBarGroups`), kept per server and profile in `NixieHomeSettings.topBarLibraries` | The same |

## The play stream's changes (skips, the end of a title, Play labels, search)

Nixie's own files: `core/data/src/main/java/io/github/mbustos27/` (skips in `data/skips`, rules and the settings key
in `data/play`, their tests beside them in `src/test`), `app/src/main/java/io/github/mbustos27/nixie/tv/play/`,
`app/src/main/res/values*/nixie_play_strings.xml` and `app/src/test/java/io/github/mbustos27/nixie/tv/PlayShotsTest.kt`.

| File | Change | Why |
|---|---|---|
| `core/data/.../playback/Segments.kt` | `MediaSegment.source` (`SegmentSource`, default `Server`) | Skips from four sources; the Skip button says which |
| `core/data/.../settings/ProfileSettings.kt` | `nixiePlay` (`NixiePlaySettings`: online lookups off, learning on), in a block marked "play stream" | The play stream's settings in their own key |
| `app/.../player/PlayerViewModel.kt` | `SkipChain` injected; `loadExtras` adds the chapters' and a learned skip to the server's segments, then the online ones when they arrive; the ticker feeds the `SkipLearner`; the Skip button and automatic skips tell it they are the app's own | Desktop Nixie's four-source skips (server, chapters, online opt-in, learned) |
| `app/.../player/PlayerPrompts.kt` | `SkipButton`'s description names the skip's source | Desktop's tooltip, for TalkBack |
| `app/.../settings/SettingsScreen.kt` | Under Skips: "Look up skips online" (off), "Learn skips", "Forget learned skips" (`nixieSkipRows`, at the end of the file) | The skip sources' switches |
| `app/.../settings/SettingsViewModel.kt` | `SkipChain` injected; `updateNixiePlay`, `forgetLearnedSkips` | The same |
| `app/.../player/PlayerViewModel.kt` | `finish` and `onCleared` report the stop with `watched` when `CreditsRule` says the position is inside closing credits that run to the end | Desktop Nixie's credits rule: the server marks played only from about 90 % |
| `core/data/.../settings/ServerPreferences.kt` | `nextEpisodeAutoPlay`, read from the user's `EnableNextEpisodeAutoPlay` | The user's Jellyfin setting, the same in every client |
| `app/.../player/PlayerViewModel.kt` | `UpNextCountdown.autoPlay`; `onEnded` plays the next episode only when `NextEpisodeRule` says so (a show's episodes; a playlist keeps Glacier's rule); the server preferences are loaded at the start | The server's autoplay setting decides, over the local "Up next" default |
| `app/.../player/PlayerPrompts.kt` | `UpNextCard` says "Up next" with no bar when the next episode will not start by itself | No countdown to something that will not happen |
| `app/.../player/PlayerScreen.kt` | Such a card does not shrink to the countdown ring | The same |
| `core/data/.../media/MediaModels.kt`, `MediaMapper.kt` | `MediaItem.episodeNumberEnd` from the server's `IndexNumberEnd` | "S1 E4–5" for a file with several episodes |
| `app/.../detail/DetailScreen.kt` | `PlayButtons`: `playLabelText` ("Resume S1 E4", "Play S2 E1") before Glacier's label; "Play from the start" | Desktop Nixie's Play labels |
| `app/.../home/Spotlight.kt` | The hero's Play button: `playLabelText` before Glacier's label | The same, on the hero |
| `app/.../search/SearchViewModel.kt` | `NixieSearch` injected; the library search is Nixie's ranked one (`ranked`, `chip`, `expanded` in `SearchState`), Seerr's library hits join it as weak matches; `pickChip`, `showMore`; a person opens the person page (their titles) | Desktop Nixie 1.5's search: best match first, accents and punctuation ignored, type chips, "Show N more" |
| `app/.../search/SearchScreen.kt` | `SearchChips` above the grid, a "Show N more" card after the results (focus moves to the first title it shows), Seerr's titles under "All" only, "Person" under a person's name, an episode's show and SxEy under it (`searchCaption`) | The same |
| `app/build.gradle.kts` | Test dependencies: MockK 1.14.11 and kotlinx-coroutines-test, marked "play stream"; the unit tests take `testing/fakeserver` as an input | `PlayerHooksTest` drives the real `PlayerViewModel` through the play stream's hooks; `SearchServerTest` runs the search against the TV test server |

## The TV fix round: a big library (TV-S1, TV-S2)

Nixie's own files: `core/data/src/main/java/io/github/mbustos27/nixie/tv/data/library/` (`NixieLibraryPaging`: which
lists page on the server, in what order, and how pages join) and `app/src/main/java/io/github/mbustos27/nixie/tv/library/`
(`NixieGrid.kt`: the grid's cell types, artwork sizes and fetching ahead; `NixieRailLetters.kt`: the A–Z rail's
letters), with their tests beside them: `LibraryFirstPageTest` and `LibraryMovingListTest` run the real repository
against fake libraries (10,000 films; 300 that change between pages), `LibraryPagingTest` drives the real view model,
`LibraryMovesTest` the real LibraryScreen (what a move composes, Back's focus, repeated groups), `NixieMarkersTest`
checks the marks below.

| File | Change | Why |
|---|---|---|
| `core/data/.../media/LibraryRepository.kt` | `firstPage`: while a list's index is not in memory (`indexReady`: reading a saved one took 4-6 s on the emulator too) and the server's order is the app's or close to it, the first page comes straight from the server (`serverPage`: its sort, the grid's fields, one picture per kind, the count with the first page only), and `page(serverOrder = true)` continues it, from `NixieLibraryPaging.OVERLAP` titles back (every server order ends with the sort name, then the date added); `LibraryPage.serverOrder`; an index comes in small pages counted on screen when someone waits for it (a jump), in big pages two at once when nobody does (the background index), decided per request (`listing`/`index`'s `waited`, `availableLetters`' `background`; `fetchAll` uses `NixieLibraryPaging`'s sizes in place of Glacier's `WHOLE_PAGE`/`WHOLE_PARALLEL`); only the first page counted (`fetch`'s `withTotal`); several indexes kept in memory for the session (`indexCache` a map of `NixieLibraryPaging.INDEXES_KEPT`, the last used kept; Glacier kept one); `knownLetters`: the rail's letters from memory or the device only, never the server; a jump to a letter with no titles lands on the next one (`indexOfLetter`, `nearestLetter`); a saved index fetched again after a day, not 30 minutes (`INDEX_REFRESH_MS`) | TV-S1: a library of tens of thousands of films showed nothing until its whole index was in (38.6 s on the emulator against 25,000) |
| `app/.../library/LibraryViewModel.kt` | `LibraryState.serverOrder`; the first page through `firstPage`, the next ones in its order; pages appended (and prepended) without the titles already there (`NixieLibraryPaging.appended`: the grid's keys stay unique while the server's list moves); the rail's letters through Nixie's `NixieRailLetters` (in place of Glacier's letters job): after the first page, from memory or the device only (`knownLetters`): until known, a list in the server's order offers every letter, and its index comes on a jump (which first stops a background fetch of it; a newer letter cancels a jump still waiting, and the jumps share one load of the index, `jumpJob`, `indexFor`) or in the background after `INDEX_AFTER_TITLES` titles; in such a list a letter jump (or Back's title, once the index is in) starts the list anew in the app's order, and Back's title does not wait for the whole index; a sort or filter change also cancels the old list's refresh | TV-S1 |
| `app/.../library/LibraryScreen.kt` | The focused title is followed outside the screen's composition (`snapshotFlow`, and the A–Z rail's letter in `NixieOwnScope`, through `derivedStateOf`); the grid composes about two rows ahead and one behind (`rememberLazyGridState(cacheWindow)`, `NixieGridCells.cacheWindow`); each card follows only whether it is the one to focus (`derivedStateOf`) and reads the list's start when focused; content types on the cells (`NixieGridCells`); a group heading's key carries its first title's id (a group the server's order brings back further down gets its own); artwork asked at the card's size (`NixieGridArt.sized`) and the next three rows' fetched ahead (`NixiePrefetchArt`: once the grid stands still, the visible row first; cancelled when out of the rows ahead or when the screen is left, `NixiePrefetchPlan`); the sets a card asks about made once; a wait for the whole list with titles on screen shows its count under the top bar's end | TV-S2: every move in the grid composed the whole screen and every card on it again |
| `core/data/.../media/LibraryRepository.kt` (marks) | Every Nixie line marked `// Nixie` (`index`'s waited fetches and kept indexes, `fetchAll`'s page size and uncounted pages, `fetch`'s `sortBy`, `sortOrder`, `imageTypeLimit`, `enableTotalRecordCount`); `NixieMarkersTest` checks them, and `core/data/build.gradle.kts` makes the file an input of the unit tests | The review: an upstream merge shows what is Nixie's |
| `app/.../ui/Cards.kt` | `GridCard`'s sheen and `Artwork`'s fill made once, not for each card composed; `Artwork`'s fill not drawn under an opaque picture once it is in; its retry coroutine only after a failure | TV-S2 |
| `core/designsystem/.../Focus.kt` (`focusFrame`) | No border at rest when it would be transparent (also in Nixie's `themedFocusFrame`) | TV-S2: nothing drawn that cannot be seen, on every card in every frame |

## The real server: a library's first page and A–Z jump (tv-real-server, 2026-11-22)

Timed against a throwaway real Jellyfin with about 25,000 films and about 500 box sets on its own data (DESIGN-RULES
2), never a user's own server. Nixie's own files:
`app/src/main/java/io/github/mbustos27/nixie/tv/library/NixieServerList.kt` (a list in the server's order: its count
after the first page, an A–Z jump by the server's offset) and `NixieLibraryTimings.kt` (the detailed log's durations),
with `NixieLibraryTimingsTest`; `LibraryFirstPageTest`, `LibraryMovingListTest`, `LibraryPagingTest` and
`NixieLibraryPagingTest` cover the rest. "Group movies into collections" (Glacier's
`CollapseBoxSetItems`, on by default) still goes with every page: without it the list would show other titles than its
next pages and its index; it is a third of the first page here (436 ms with it, 169 ms without).

| File | Change | Why |
|---|---|---|
| `core/data/.../media/LibraryRepository.kt` | The first page from the server comes uncounted (`LibraryPage.total` is null until the list is counted); `serverPosition`: the list's count, or where an A–Z letter starts in the server's order (`NameLessThan`, limit 0, the same filters; Z to A counted from the end), each asked apart from the pages; `fetch`'s `nameLessThan`; `page`'s `overlap` (none for a page that fills in before what is loaded, starts a list anew or loads it again) | The first page took 821 ms counted, 436 ms not (DESIGN-RULES 1, 3) |
| `app/.../library/LibraryViewModel.kt` | A list from the server is counted after its first page (`NixieServerList.countAfter`), and a page that comes uncounted keeps the count known; an A–Z jump in such a list by title, its index not in memory, asks the server where the letter starts and loads the rows there in the server's order (`loadFrom(fromServer = true)`, split out of `loadAround`, false when the page did not come), the titles before it from the server too (`loadBefore`, `rowStartBefore`), before the count has come if need be; the index the other jumps wait for is `NixieRailLetters.awaitIndex`'s (was the view model's `indexFor`); the first page, the first row and each jump timed for the detailed log (`NixieLibraryTimings`) | The first A–Z jump read the whole index (52 requests of 500): 13.6 s; by offset two requests, 1.2 s (DESIGN-RULES 3, 10) |
| `app/.../library/LibraryScreen.kt` | The grid tells the view model when its first row is drawn (`withFrameNanos`) | DESIGN-RULES 10: the time to the first row on the box, without adb |
| `core/data/.../media/LibraryRepository.kt` (marks) | `fetch`'s `nameLessThan` marked; `NixieMarkersTest` checks it | The review |
| `app/.../library/LibraryScreen.kt` (posters) | A card asks for `NixieGridArt.cardUrl`: a film's, show's or collection's poster as Jellyfin's web client asks for it in a 1920-wide window (`fillHeight=320&fillWidth=213&quality=96&format=Webp`, 426 x 639 at twice the pixels), the same address the rows fetched ahead ask for | The server keeps each picture it makes by size, quality and format: the old 240 or 480 wide JPEG at quality 90 matched no other client's, so every poster was made anew on the server (14 first-sight posters about 0.35 s on the test instance, from its cache about 10 ms; the web's cached picture answers the TV's address, checked) |
| `app/.../library/LibraryViewModel.kt` (first screen) | The count and the A–Z rail's letters wait for `NixieLibraryTimings.firstScreen` (the first row drawn and its first picture, or 2 s after the row), not the first page | DESIGN-RULES 1: reading a saved index of about 25,000 films took 0.1-0.4 s and 37-43 MB of allocations on a desktop JVM (6 s on the emulator), right while the first row and its pictures came |
| `app/.../GlacierApplication.kt` | The image loader reports to `NixieImageWatch` (Coil's event listener): the first picture of the library's first rows | DESIGN-RULES 10: "First row: before the request, request, parse, on screen, first picture" in the detailed log |
| `core/jellyfin/.../JellyfinModule.kt` | The SDK's clients are `NixieTimedApiClient`s (one OkHttp factory for requests and sockets, as the SDK's default): an answer read whole is marked in the request's `NixieRequestClock`, so a page's time splits into request and parsing (`LibraryPage.timing`, `PageTiming`, `LibraryRepository.serverPage`) | DESIGN-RULES 10 |

## Unwatched and oldest-first views from the server (tv-unwatched, 2026-11-22)

The round-2 hunt on the throwaway real Jellyfin: with "Group movies into collections" on, Unwatched listed the whole
library before its first row (33.2 s on the box, about 50 requests, every open: a filtered index is never saved), and
the oldest-first sorts waited for the whole index the same way. Both now page from the server's order (DESIGN-RULES 1,
3); the index comes only in the background (the A–Z rail after a few pages; jumps go by the server's offset). On the
test instance (about 25,000 films, a user who watched 1,000): Unwatched 15.4 s to 0.18 s, oldest year first 14.9 s to
0.44 s.

| File | Change | Why |
|---|---|---|
| `core/data/.../media/LibraryRepository.kt` | `LibraryQuery.groupsCollections` is off for Unwatched too, and Glacier's `unwatchedGrouped` is gone with what served it (`listedWhole`, `wholeList`'s played filter, `fetchAll`'s and `fetch`'s `grouped`): an Unwatched list shows the unwatched titles themselves, filtered by the server (`IsUnplayed`) | Jellyfin does not group once a played filter is in the query, so Glacier grouped from the whole library; a collection would hide which of its films are unwatched (as for favourites and genres), and Jellyfin's web client shows the titles too |
| `core/data/.../media/ListArrangement.kt` | Sorted by a value going up (date added, year, rating, length), the titles without one come first (by a name, such as music's artists and albums, still last) | That is the server's order (SQLite puts a missing value first going up), so these lists page from it like the descending ones (`NixieLibraryPaging.serverSort`), and the app's order agrees once the index is in |

## Review fixes (the whole-app review, 2026-11-21)

| File | Change | Why |
|---|---|---|
| `core/data/.../settings/SettingsBackup.kt` | The settings copies on the server under `nixie-tv-settings` / client `nixie-tv` (were Glacier's `glacier-settings` / `glacier`) | A Nixie install and a Glacier install on one account never restore each other's settings |
| `app/.../diagnostics/LogShareScreen.kt`, `app/.../player/PlaybackFailure.kt` | Glacier's `ISSUES_URL` removed; "share the log" step 3 and the player's error sheet take no URL; their text (in `app/src/nixie/res`) says to share the log with whoever helps with Nixie | Nixie has no public tracker; its users' logs must never go to Glacier's |
| `app/.../GlacierApplication.kt`, `app/.../update/RestartReceiver.kt`, `core/updater/.../ApkInstaller.kt` | Log lines name no other app ("App" tag on the start line) | The log users share names Nixie only |

## Stream W: Continue watching on the TV's home screen (tv-watchnext, 2026-11-21)

Nixie's own files: `core/data/src/main/java/io/github/mbustos27/nixie/tv/data/watchnext/` (the settings key, whose rows
they are, which titles), `app/src/main/java/io/github/mbustos27/nixie/tv/channels/` (`WatchNextStore`, `NixieWatchNext`),
`app/src/main/res/values*/nixie_watchnext_strings.xml`, and their tests (`WatchNextRulesTest`; `channels/WatchNextTest`
against a fake of the system's TV provider).

| File | Change | Why |
|---|---|---|
| `core/data/.../settings/ProfileSettings.kt` | `nixieWatchNext` (`NixieWatchNextSettings`, on by default), in a block marked "tv-watchnext" | The setting's own key |
| `core/data/.../media/HomeScreenRepository.kt` | The rows belong to the profile that opened in Nixie last, while it is signed in (`WatchNextProfiles`; Glacier took the most recent signed-in profile, so a sign-out showed another profile's titles); Continue watching is Home's own, then Up next (`WatchNextRules`: stale ones hidden, each show once, Next Up 365 days back with rewatching), and empty when switched off | Nothing from another profile, ever; the same titles as Home's rows |
| `core/data/.../playback/PlaybackRepository.kt` | `nixieProgress`: each video position the server took, paused or not, and the stop of a title not finished (not music, not Live TV) | The row follows playback, written by its id URI at most once a minute, at a pause and at the stop (`NixieWatchNext.progressNow`); playback never loads the rows, and nothing uses a selection (the system's provider refuses them from apps) |
| `app/.../channels/HomeChannels.kt` | `writeWatchNext` hands Glacier's programs (`watchNextPrograms`) to `WatchNextStore`: each row's id names its profile, a second row of one title and anyone else's rows go; Glacier's "removed on the home screen, back once watched further" moved with it and now works (it set `browsable`, which `toContentValues()` drops and only the system may write; the row is written anew instead); each row's intent plays (`HomeLaunch.play`); next episodes sort behind the started titles | No duplicates after a restart; no row passes from one profile to another |
| `app/.../channels/HomeChannelsSync.kt` | `nixieStart` hands the app's flows to `NixieWatchNext.follow`: a profile that opens owns the rows; the first owner known reconciles the table once at app start, after Home (another profile's rows go; stream H, below); a sign-out, a removal or another profile empties them at once; a position the server took updates its row; the setting off removes every row. The worker writes through `NixieWatchNext.publish`, whose lock replaces Glacier's `writing` mutex, and drops rows loaded for a profile that no longer owns them. Debug builds only: `adb shell am broadcast -a io.github.mbustos27.nixie.tv.WATCH_NEXT_DUMP -p <package>` lists the app's own rows in logcat only (`WatchNext`, never the shared log file), since the shell's `content query` sees only the shell's rows; only a sender with the signature permission DUMP (the shell) reaches it | Changes without a trip to the server; a late write never brings another profile's titles back; emulator checks |
| `app/.../channels/HomeLaunch.kt` | The `play` extra | Continue watching on the home screen resumes |
| `app/.../home/HomeViewModel.kt` | A launch with `play` plays the title through the PIN gate (`nixiePlayLaunch`), else the page opens as before; Remove from Continue watching takes the title's row (`NixieWatchNext.removed`); an Undo the server took puts it back (`ContinueWatchingRemovals.putBack`, `restored`), unless the title was removed again | The same row everywhere |
| `core/data/.../nixie/tv/data/ContinueWatchingRemovals.kt` (the home stream's) | `putBack`: an Undo the server took, with no newer removal of the item, in a line marked "tv-watchnext" | The home screen's row comes back only then |
| `app/.../settings/SettingsScreen.kt`, `SettingsViewModel.kt` | Settings › Home › Continue watching ends with "Show Continue watching on the home screen" (`withNixieWatchNext`, `updateNixieWatchNext`), in blocks marked "tv-watchnext" | The owner's switch; Google TV's own home screen filters uncertified apps' rows |

## The TV fix round, stream Q (search speed TV-S4, the trailer player TV-S3; 2026-11-21)

Nixie's own files: `app/src/main/java/io/github/mbustos27/nixie/tv/trailer/` (`ReturnFocus`) and `.../tv/search/`
(`KeepBestInView`), with their tests in
`app/src/test/java/io/github/mbustos27/nixie/tv/trailer/` and `app/src/test/.../play/SearchTypingTest.kt`; the search
itself is Nixie's `core/data/.../search/NixieSearch.kt` (`results`: one request per kind, each shown as it arrives).

| File | Change | Why |
|---|---|---|
| `app/.../search/SearchViewModel.kt` | A 300 ms pause in typing (Glacier: 350); one character shows the suggestions (loaded then if they were not, `showSuggestions`) and is searched only after an 800 ms pause or on Enter (`searchNow`); the library hits show as each kind arrives (`NixieSearch.results`), at most one step every 150 ms (`COALESCE_MS`), Seerr's joining every step; a debug line with the time to the first titles (never the search term) | TV-S4: search results took far too long on a server with tens of thousands of films |
| `app/.../search/SearchScreen.kt` | `KeepBestInView`: a new first result scrolls the grid to the top while the focus is not in it; Enter on the system keyboard searches at once | Review M1: a lazy grid keeps its top card, so better matches arriving late would land above the screen |
| `app/.../trailer/TrailerScreen.kt` | The movie player's keys (OK plays or pauses, Left and Right scrub, Up, Down and Menu show the controls; Glacier: any key only woke them), its seek bar (`Timeline`: a scrub that jumps after 1.2 s or OK) in place of Glacier's own `ProgressBar` (deleted), the theme's shades (`osdScrim`) in place of its own fixed gradients, the clock, bottom block and 3 s timeout; pausing focuses the seek bar | TV-S3: the trailer controls felt "kind of weird"; the owner's decision: match the movie player. The deleted bar and gradients were the differences: on a merge, keep them out |
| `app/.../trailer/TrailerViewModel.kt` | `seekBackMs`/`seekForwardMs` from the profile's seek steps (Glacier: 10 s and 15 s); `seekTo`; `ReturnFocus.handedOver()` before "Play movie" swaps in the player | The same; Back from the movie does not land on Trailer |
| `app/src/main/res/values*/strings.xml` | `trailer_forward` ("Forward 15 seconds") deleted in en, de and es | The trailer's forward button takes the movie player's step and label (`player_forward`); on a merge, keep it out |
| `app/.../player/PlayerOsd.kt` | `Timeline` internal | The trailer's seek bar is the movie player's |
| `app/.../player/PlayerScreen.kt` | The menu key shows the controls | The same remote keys in both players |
| `app/.../detail/DetailScreen.kt` | The Trailer button takes the focus again after Back from the trailer (`rememberReturnFocus`) | TV-S3: Back returns to the movie page on the Trailer button |

## The TV fix round, stream H (Home in seconds TV-S6, Quit while Home loads TV-S10; 2026-11-22)

Nixie's own files: `core/data/.../nixie/tv/data/HomeStart.kt` (`HomeParts`, `HomeProgress`, `HomeStart.rows`: each of
Home's parts on its own, the draw rule, the counts last), `SavedHome.kt` (Home as it last showed, per profile and age
limits, in memory and in the cache folder; a profile removed from the device takes its page along), `StartLine.kt` (the start's and Home's durations for the detailed log; Home
drawn and settled for the background work), `app/.../nixie/tv/start/StartCheck.kt` (`SavedStart`, `StartMemory`,
`StartFromSaved`, `StartCheck`: the start profile from what is saved, the server checked after Home opened), and their tests
(`HomeStartTest`, `HomeRequestsTest`, `SavedHomeTest`, `home/HomeQuitTest`, `start/StartFromSavedTest`, the new cases of
`channels/WatchNextTest`).

| File | Change | Why |
|---|---|---|
| `core/data/.../media/HomeRepository.kt` | Implements `HomeParts`; `load()` gone: `views` (no counts), `counts` (asked last), `resume`, `nextUp`, `latest`, `recentAlbums`, `favoriteSongs`, `items`, `seed`; no total count on any row (`enableTotalRecordCount = false`); cards ask only for what they show (`NIXIE_CARD_FIELDS`, `NIXIE_CARD_IMAGES`, `imageTypeLimit = 1`; Continue watching no fields) | TV-S6: Home waited for every part and a count over each whole library before it drew |
| `core/data/.../SessionManager.kt` | "Used last" (`markUsed`) is saved after the session opens, in the background | An encrypted write of about 0.6 s before Home, that nothing on the way reads |
| `app/.../home/HomeViewModel.kt` | `load`/`refresh` go through `nixieRows`: the saved page first, then `HomeStart.rows` row by row; the hero asked beside the rows (`nixieHeroWhenReady`), the first draw waits up to 1 s for it; the page saved after each load; `nixieOnScreen`/`nixieAllOnScreen` for `StartLine`; the live socket starts once Home is drawn | TV-S6 |
| `app/.../home/HomeScreen.kt` | The key block of the loader is off while "Quit Nixie?" is open, and no first-focus request runs under it; Home on screen reported a frame after its content and its last row; Play takes the focus from a hero that came after the rows only if no key was pressed | TV-S10; TV-S6 |
| `app/.../profiles/ProfilesViewModel.kt` | An app start opens the start profile from what is saved (`StartFromSaved`, `SavedStart`) and prefetches its saved Home; the server, the token and the user list are checked after (`StartCheck`); "the single profile" remembers what the server's list decided (`StartMemory`) | TV-S6: up to tens of seconds on a slow box before Home opened |
| `app/.../MainActivity.kt` | `StartViewModel` opens the start profile from what is saved (`StartFromSaved`) and makes Home the first screen (the profiles screen only when the server must be asked); passes `StartCheck`'s redirects (sign-in, another server's profiles) to the screens opened from scratch; the activity's start and first frame marked (`StartLine.mark`) | As above; the cold start's split in the detailed log |
| `app/.../GlacierApplication.kt` | The accounts' file is read in the background at `onCreate`; `HomeChannelsSync` is injected lazily and built off the main thread; `onCreate`'s steps marked (`StartLine.mark`) | The first screen waited for its first read; Hilt's graph for Watch Next is not needed for the first frame |
| `app/.../channels/HomeChannelsSync.kt` | `start` waits until Home is drawn and settled (at most 30 s), off the main thread: the provider check, the periodic work, a profile's load; a worker in a process just started waits too; the load and the write are timed | TV-S6: Watch Next's load (20 s on the box) ran beside Home's |
| `app/.../nixie/tv/channels/NixieWatchNext.kt`, `WatchNextStore.kt` (tv-watchnext's) | `follow(ready)`: the start's reconcile waits for Home and for a known owner; then only another profile's rows go (`reconcile` keeps nobody's rows); with no owner known only a profile known to be gone loses its rows (`goneNow`, `removeOwner`) | The launcher's row was emptied at every start ("no profile yet" read as "another profile", DESIGN-RULES 4) |
| `core/data/.../nixie/tv/data/watchnext/WatchNext.kt` (tv-watchnext's) | `WatchNextProfiles.gone()` | As above |
| `core/data/.../nixie/tv/data/Hero.kt` (the home stream's) | `newTitles` and `pool` public; its request asks for no count and one image of each kind | The hero is asked beside the rows |

## The TV fix round, stream P (the 4K cap TV-S7, standby TV-S8, the trailer start TV-S9; 2026-11-22)

Nixie's own files: `core/data/src/main/java/io/github/mbustos27/nixie/tv/data/play/DisplayPanel.kt` (the panel's size
from the display mode), with `DisplayPanelTest`, `PanelPlaybackTest` and their fake server (`FakePlaybackServer`, a
cut-down StreamBuilder) in `core/data/src/test/java/io/github/mbustos27/nixie/tv/data/play/`;
`app/src/main/java/io/github/mbustos27/nixie/tv/play/Standby.kt` (the open that brings the player back, and the screen's
saved title and position) with `app/src/test/.../play/PlayerStandbyTest.kt`. The live updates (`LiveUserData`, Nixie's)
pause in the background and back off to five minutes (`LiveUpdatesBackgroundTest`; `LiveUserDataTest` now expects five
minutes).

| File | Change | Why |
|---|---|---|
| `core/data/.../playback/PlaybackRepository.kt` | `DisplayPanel` injected; `displaySize()` is `panel.size()`, the display mode's physical size (Glacier: `Resources.getSystem().displayMetrics`) | TV-S7: Android TV draws its UI at 1920x1080 on a 4K panel, so every 4K title the server converted (the audio only included) was asked again capped at 1080p, and ladders stopped at 1080p |
| `core/data/build.gradle.kts` | `androidx.core:core-ktx` (the version catalog's) for `DisplayCompat`; MockK 1.14.11 for the tests | The panel's real size on boxes that report the UI's size as the mode (Sony and others); `PanelPlaybackTest` stands a 4K Google TV box's decoders in for `MediaCapabilityDetector` |
| `app/.../player/PlayerViewModel.kt` | `nixieBackground`: the server gets the stop at the title's position (its transcode ends) and the player is released, the title and position kept in the screen's saved state; `nixieForeground` repeats the open there (or the open under way, as asked) with the player paused (`nixieStartPaused` in `open`); `open` remembers its arguments (`nixieLastOpen`); an `init` block restores a screen whose process went away, paused | TV-S8: a paused player was held all night in standby |
| `app/.../player/PlayerScreen.kt` | `ON_STOP` also calls `nixieBackground`; `ON_START` calls `nixieForeground` and shows the controls on the seek bar, as after a pause | The same |
| `core/data/build.gradle.kts` | `androidx.lifecycle:lifecycle-process` at the catalog's lifecycle version (the app has it already) | `LiveUpdates` follows the app's foreground state (`ProcessLifecycleOwner`) |
| `app/.../player/PlayerViewModel.kt` | `nixieTiming`: each open's start (details, the server's answer, the first frame) as one line of durations in the detailed log (`StartTiming`, Nixie's) | Design rule 10: the next check on the box gives numbers without adb |
| `app/.../trailer/TrailerViewModel.kt` | `nixieTiming`: each trailer's start (details; a server file's answer, or YouTube's web view, page, API and player; the first frame) as one line of durations | TV-S9: tens of seconds to a trailer's first frame on a slow box; rule 10 |
| `app/.../trailer/YouTubePlayer.kt` | `YouTubeListener.onYouTubeStep` (default: nothing) and `YOUTUBE_STEPS`; the web view, `onPageFinished`, and the page's `onYouTubeIframeAPIReady` and `onReady` report their step (`Glacier.onStep`, known step names only) | The same |
| `app/.../trailer/TrailerScreen.kt` | A new YouTube trailer starts with the controls hidden (Glacier: shown, then gone after 2 s), so its first frame is full screen; the loader and its key block from the screen's first frame (Glacier: once the trailers are known) | TV-S9: trailers "open small then open up full screen"; design rule 7 |
| `app/.../trailer/YouTubePlayer.kt` | The page preconnects to the embed host and `i.ytimg.com` | TV-S9: the start's connections open while the IFrame API loads |
| `app/.../trailer/YouTubePlayer.kt` | `ON_STOP` pauses the web view and its timers (`onPause`, `pauseTimers`), `ON_START` resumes them | Design rule 5: a trailer left paused in standby kept its page's 500 ms progress timer running |
| `core/data/.../playback/PlaybackRepository.kt` | The "made for the display" re-ask is skipped when only the audio is converted (`pictureOnlyCopied`, Nixie's): the picture is copied; the info panel's height is then the picture's own | A 1080p display no longer has the server re-encode a 4K picture it would copy, which the device decodes |
| `app/.../trailer/TrailerViewModel.kt` | `nixieBackground`/`nixieForeground`: a server file's player is released in the background, its place kept, and opens there again paused (`openLocal` takes a start and a paused flag) | Design rule 5, as the movie player (TV-S8) |
| `app/.../trailer/TrailerScreen.kt` | `ON_STOP` also calls `nixieBackground`, `ON_START` `nixieForeground` | The same |
| `app/.../detail/DetailScreen.kt` | `NixieTrailerWarmup(details)` on the movie or show page; the Trailer button's `nixieWarmTrailerOnFocus` | TV-S9: the YouTube player's shell (no video: the same for every title, so YouTube learns nothing about what is browsed) is made ahead once the page is drawn, and again when Trailer takes the focus (`TrailerWarmup`, Nixie's) |
| `app/.../trailer/YouTubePlayer.kt` | Takes the shell made ahead (`TrailerWarmup.take`, the relay's reports handed on as this video's, `setSubtitles` and `startVideo(id)` sent: the video's id goes to YouTube only here, on the press) before making a player; `makeYouTubePlayerAhead` (a page with no video); the page's `videoId` (null for the shell), `autoplay` flag, `startOnReady` and `startVideo`; `onYouTubeMadeAhead` (default: nothing) | TV-S9: pressing Trailer then only loads the video; Nixie's rule for outside services |
| `app/.../trailer/TrailerScreen.kt` | Claims the player made ahead while opening, lets it go if not taken (closing or stopping) | The movie page stops 60 ms before this screen is composed (emulator): `TrailerWarmup.release` waits a second for the claim |
| `app/.../trailer/TrailerViewModel.kt` | `onYouTubeMadeAhead`: the timing says "YouTube, made ahead" | Design rule 10 |

## The second fix round's hunt fixes (tv-fix-round-2, 2026-11-22)

Nixie's own files: `app/.../nixie/tv/home/NixieExitKeys.kt` (`nixieExitKeys`), with the new cases of
`home/HomeQuitTest`; `core/data/src/test/.../nixie/tv/data/library/RailLetterTest.kt`.

| File | Change | Why |
|---|---|---|
| `app/.../home/HomeScreen.kt` | The page's outermost layout takes `nixieExitKeys`: from Back on, until the focus is in "Quit Nixie?", OK quits and no other key reaches the page (Back and Escape go on); `ExitDialog` reports when the focus is in it (`onFocus`) | TV-S10, the hunt: Quit took the focus a frame after the dialog came, and an OK in between went to the entry behind it (Movies opened) |
| `core/data/.../media/NameOrder.kt` | `title`: symbols the server's sort name drops before the first letter ("&Me" as "me", "¡Three" as "three") are dropped too; a sort name that keeps a symbol or a blank first still files the title under '#' | The A–Z rail filed "&Me Archive" under '#' while the server sorts it under M: a jump to M landed on it, and it moved once the index loaded |

## Stream R: the way back to a paused title loads once (TV-S12, tv-resume-once, 2026-11-22)

Nixie's own file: `app/src/main/java/io/github/mbustos27/nixie/tv/play/PlayerReturn.kt` (which title the player screen
holds, the launcher cards it keeps, and the way back's timing line), with `PlayerReturnTest` and `ResumeOnceTest` in
`app/src/test/.../nixie/tv/play/`.

| File | Change | Why |
|---|---|---|
| `app/.../MainActivity.kt` | `StartViewModel.open`: a launcher card that plays the title the player screen holds, in the same profile, opens nothing (`PlayerReturn.keeps`); the screen brings the title back by itself | TV-S12: the card sent the app to Home from scratch, which dropped the player screen that had just opened the title again (TV-S8); Home then opened a second one: the title loaded twice more, and Home's rows once |
| `app/.../player/PlayerViewModel.kt` | Attaches to `PlayerReturn` as the screen holding its title (none while closing or failed), detaches in `onCleared`; `nixieForeground` starts the way back, `open` counts the open asked of the server and the player prepared, the first frame ends it, `finish` drops it | The same; design rule 10: the way back's duration and its counts in the detailed log |

## Stream M: a slow server, one request before the first row (TV-S13, tv-slow-server, 2026-11-22)

Nixie's own files: `app/.../nixie/tv/timing/` (`NixieKeyClock`: every OK as the input system dated it, its wait for the
main thread, when it came up and opened a screen; `NixieFrameWatch`: the main thread's long frames for 12 s after an
OK, in debug builds and while detailed logging is on; `NixieKeyWait.kt`: `NixieKeyWait` and `nixieKeyClock()`) and
`app/.../nixie/tv/trailer/TrailerHandOver.kt` (the movie page's details for its Trailer button), with their tests
(`timing/NixieKeyClockTest`, `trailer/TrailerHandOverTest`, `library/SlowServerPathsTest`: Glacier's LibraryViewModel
and the real LibraryRepository over a fake server that notes each request and what the grid held then,
`library/NixieGridCellsTest`, `core/data/.../library/LibraryRequestsTest`). Changed Nixie files: `NixieServerList`
(`jump`, `loadFrom` from LibraryViewModel, `nextFromLetter`, `sameList`, the rows' phase), `NixieRailLetters` (every letter at once in the server's order),
`NixieGrid` (`NixieGridCells.span`, `nixieRowEnd`, `NixieKeepRowsInPlace`), `NixieImageWatch` (`watchAll`),
`NixieLibraryTimings` (the lines from the key), `TrailerWarmup` (`NixieTrailerWarmup` hands the details over), `NixieLibraryPaging` (`letterStart`,
`rowStartOf`'s phase, `IDS_PER_REQUEST`).

| File | Change | Why |
|---|---|---|
| `core/data/.../media/LibraryRepository.kt` | `page`'s `fromLetter`: an A–Z jump's page from the letter itself (`NameStartsWithOrGreater` going up, `NameLessThan` the next letter going down), uncounted, no place asked first; `serverPage`'s `letter` (no size from such a page), `fetch`'s `nameFrom`; `IDS_PER_REQUEST` is `NixieLibraryPaging`'s 80 (Glacier: 40) | The first A–Z jump waited on two requests one after the other (its place, then its page): over 2 s on a box. A page in the app's order (index in memory) came as two requests at once |
| `app/.../library/LibraryViewModel.kt` | `LibraryState.anchor` (the list starts at a jump's letter, its place not known yet) and `rowPhase` (rows start at that letter); `jumpToLetter` in the server's order goes to `NixieServerList.jump`: it lands by the letter's page (`jumpTo` 0) and asks its place after, then the rows above it (`loadBefore`); the list's start needs no request by letter; Nixie's `loadFrom` (TV-S1) moved into `NixieServerList`, both run as the list's load (`asLoad`); `loadUpTo` goes on from the letter while the place is unknown and keeps its page when the place comes meanwhile (`sameList`); `refresh` waits for the place; `toStart` starts anew after a jump's rows; `reload` and `loadFrom` clear both; `jumpHandled` reports the landing on screen | DESIGN-RULES 1, 3: one request between the key and the jump's first row |
| `app/.../library/LibraryScreen.kt` | A title's cell takes `NixieGridCells.span` and its card `nixieRowEnd`: with rows that start at a jump's letter, the list's first row (reached by scrolling all the way back) ends early, its last card keeping its width | The titles loaded before a jump join whole rows: nothing on screen moves |
| `app/.../library/LibraryScreen.kt` | `NixieKeepRowsInPlace(gridState, items, positions)` after `NixiePrefetchArt`: titles that come in before those on screen leave the first one where it was (`requestScrollToItem`, in the same frame) | A jump's page starts right under the toolbar; the rows above it come once its place is known, and the grid would have kept the toolbar in place and pushed the letter's rows out of view |
| `app/.../navigation/GlacierNavHost.kt` | `Modifier.nixieKeyClock()` on the `NavHost` (every key passes it first; nothing consumed); `NixieKeyClock.navigated()` in `navigate` | Design rule 10: a stopwatch on a box said nearly three times what the page's own line said; the log now times the whole wait from the OK |
| `app/.../trailer/TrailerViewModel.kt` | The details the movie page handed over (`TrailerHandOver.take`) before asking the server (the step is then "details from the page"); the first start's line is followed by its wait from the OK (`NixieKeyWait`) | The trailer asked the server for the title's details after the press, before YouTube could start; nothing goes to YouTube before the press (TV-S9's rule) |
| `app/build.gradle.kts` | `testRuntimeOnly` slf4j-api 1.7.30, as core/data's tests | `SlowServerPathsTest` runs the SDK's own requests, which log through kotlin-logging |

## Stream D: the dev build's log straight to the PC (tv-log-pull, 2026-11-22)

Nixie's own files: `app/src/debug/` (debug builds only: `AndroidManifest.xml` declares `AdbLogReceiver`, exported
but reachable only by a sender holding `android.permission.DUMP`, the adb shell; on
`io.github.mbustos27.nixie.tv.debug.WRITE_LOG` it writes the report Download log serves to
`files/diagnostics/nixie-tv-log.txt` in the app's own storage, nothing sent anywhere), `tools/pull-tv-log.ps1`
(triggers it over adb, copies the file through `AdbLogProvider` since integration 1, before with `run-as`, removes it, disconnects; docs/RELEASING.md), and their tests: `app/src/testDebug/.../nixie/tv/diagnostics/AdbLogTest.kt` (the file is the
anonymised report) and `app/src/test/.../nixie/tv/diagnostics/AdbLogManifestTest.kt` (the receiver is in a debug
build's merged manifest only, and in no source set a release build merges).

| File | Change | Why |
|---|---|---|
| `app/.../diagnostics/Diagnostics.kt` | `fullReport()`: the whole report `shareOnNetwork` serves (`report(Int.MAX_VALUE)`), public | The debug build's adb pull writes the same anonymised report Download log serves, from the debug source set |

## Home is Continue watching and Up next; Collections in the top bar (tv-home-two-rows, TV-S11; 2026-11-22)

The owner (2026-11-22): "the goal of home tv loading should be continue watching then up next and then that on one page
basically and then an easier way to access collections". Nixie's own files: `app/.../nixie/tv/home/NixieHomePage.kt`
(Home's page: the hero shows the focused card's picture and facts in the theme's hero slots and asks for nothing; then
Continue watching and Up next, on one 1080p screen; an empty row says so in a line, both empty say what to do next),
`app/.../nixie/tv/library/NixieCollectionsPage.kt` (the Collections page's rules); `core/data/.../nixie/tv/data/HomeStart.kt`
(the two rows only, then the top bar's libraries) and `SavedHome.kt` (version 2: the two rows and the top bar's
libraries) changed; `Hero.kt` and `HeroRulesTest` deleted (the hero asks for nothing). Tests: `HomeTwoRowsTest`,
`CollectionsEntryTest`, `CollectionsPageTest` (core/data), `NixieHomeShotsTest` (Home, both empty states, the Remove sheet,
Collections and its empty line, every theme), the reworked `HomeStartTest`, `HomeRequestsTest`, `SavedHomeTest`;
`ThemeShotsTest`'s `home` draws the new page (and fits at the large text size). `ServerOrder` is no longer called from
Home (no "New in" rows or "My media" cards to order); its tests stay. The rows above about the hero rule (the home stream's
`HeroRepository` and Settings › Home › Hero, stream H's `nixieHeroWhenReady`) and `nixieUpNextRow` no longer apply.

| File | Change | Why |
|---|---|---|
| `app/.../home/HomeScreen.kt` | The content is `NixieHomePage` (in place of the spotlight and the LazyColumn of rows: the spotlight's rotation, `PosterFor`, `libraryCount` and the rows' loop are gone); `continueSubtitle` internal; the first focus is the first card (Continue watching's, else Up next's), else the top bar until a card comes and no key was pressed; the top bar's Down only with a card; Back in the rows scrolls both rows back. **On a merge, keep Glacier's Home rows out** | The owner's two rows on one page, no scrolling |
| `app/.../home/HomeViewModel.kt` | `HomeState`: `spotlight` and `nixieHeroPending` gone, `nixieContinueWatchingIn`/`nixieUpNextIn` (an empty row's line only once its answer is known); no hero, favourites or Live TV refresh, `toggleFavorite`, `playFavorite`, `playChannel`, `openLibrary` or `ServerOrder` following; `MusicController` and `HeroRepository` not injected; the saved page has no hero; settled once both rows are in | Home asks for its two rows only |
| `core/data/.../media/HomeRepository.kt` | `views()` one request (no `latestItemsExcludes`: no "New in" rows); `resume` and `nextUp` ask `Overview` and `Genres` (the hero's facts), no `MediaStreams`; `latest`, `recentAlbums`, `favoriteSongs`, `favorites`, `liveChannels` and `counts` are no longer `HomeParts` (kept, unused by Home) | Nothing for rows Home no longer shows; no counts |
| `core/data/.../media/LibraryRepository.kt` | `LibraryQuery.nixieAllCollections`, `NIXIE_COLLECTIONS_KEY` (its own `sortKey`), `nixieCollections()` (box sets of the whole server, A to Z) | The Collections page, paged from the server as a library's Collections chip |
| `app/.../navigation/TopNav.kt` | `NavTarget.Collections` and its label; `NAV_COLLECTIONS` after the library kinds in `navEntryIds`/`navTargetOf` (before Live TV and Favorites); the bar's fallback entries have it | Collections one press from the top bar |
| `app/.../navigation/NavBar.kt`, `Routes.kt` | `NavTarget.Collections` opens `LibraryRoute(Movies, collections = true)` | The same |
| `app/.../library/LibraryViewModel.kt` | Through `NixieCollectionsPage`: the page's query, its only tab, its own toggles' key (`nixieFilterKey`), its entry as the current one, no movies' memory, a first request of 24 (`nixieFirstPage`: what the first screen shows), the next pages at once | "Ask only what the first screen shows, then page" |
| `app/.../library/LibraryScreen.kt` | The page is called Collections, lights its entry, and with none on the server says so | The same |
| `app/.../settings/SettingsScreen.kt` | Settings › Home without the hero's and the rows' groups (`nixieTwoRowHome`); the Collections entry's name and line in Settings › Appearance › Top bar | No switch that does nothing |
| `app/.../nixie/tv/home/NixieHomeRows.kt` (the home stream's) | `nixieUpNextRow` gone (the page draws the row); `NixieKeepRowFocus` asks for the neighbour over a few frames (the rows' column hands the focus to its first card when the focused card goes); `NixieUndoCard` as tall as the card it stands for | The rows sit at the foot of the page: a card changing height would move them |
| `app/src/main/res/values*/nixie_home_strings.xml` | The empty lines, the all-empty message, the Collections line and setting line (en, de, es) | |
| `app/.../navigation/GlacierNavHost.kt` | The top bar's Home goes back to the Home on the back stack (`nixieBackToHome`, Nixie's `home/NixieHomeAgain.kt`) instead of clearing the back stack and building a new Home; any other way to Home (a profile that opens) is Glacier's | Stream R's finding: every Home press reloaded every row, behind a spinner |
| `app/.../home/HomeScreen.kt`, `HomeViewModel.kt` | A Home gone back to takes `FOCUS_NAV` on its return: the focus on the bar, the rows back at their first card, and `nixieBackHere` asks Continue watching and Up next again behind what it shows (`HomeStart.rows(topBar = false)`), with no spinner; tested by `NixieHomeAgainTest`, `HomeTwoRowsTest`, `HomeStartTest` | The same |
| `app/.../navigation/TopNav.kt`, `NavBar.kt`, `GlacierNavHost.kt`, `settings/SettingsScreen.kt` | `NavTarget.Libraries` (`NAV_LIBRARIES`, right after Home; the per-type entries stay), its label and Settings line; it opens `NixieLibrariesRoute`, Nixie's `library/NixieLibrariesPage.kt`: every library's card (Home's old My media cards) in the server's order, each with its count (asked after the cards are drawn, four at a time); `LibrariesReachTest` (23 libraries, every one opened from Home with the remote), the `libraries` shot | The coordinator: "a library that can't be reached is a basics bug" (a big shared server can have two dozen libraries; My media left Home) |
| `core/data/.../media/HomeRepository.kt` | `counts` merges into the libraries with `update` | The Libraries page counts a few libraries at a time |

## Integration 1: the noticed and pointed-out issues (tv-integration-1, 2026-11-23)

Nixie's own files: `app/.../nixie/tv/library/NixieImageRequests.kt` (the image loader's network fetcher, which joins
requests for a picture already coming), with `library/PosterOnceTest`.

| File | Change | Why |
|---|---|---|
| `app/.../GlacierApplication.kt` | The image loader takes its pictures through `NixieImageRequests.network()`: Coil's OkHttp fetcher with `DeDupeConcurrentRequestStrategy`, so a second request for a picture already coming waits and reads it from the disk cache | TV-S13's finding: at a cold Movies open the grid's cards (composed two rows ahead) and `NixiePrefetchArt` asked for the same posters at once, and 15 to 21 of about 50 picture requests were repeats on a slow server |
| `app/src/main/res/values*/strings.xml` (en, de, es) | `setup_intro` and `address_intro` say "the Jellyfin server you use", `seerr_request_hint` "the server" (were "your (Jellyfin) server"); Nixie's own `nixie_play_strings.xml` likewise; `ServerWordsTest` scans every module's strings, the Kotlin sources' string literals, README, PRIVACY and the issue forms | Design rule 11: the server is someone else's; the publish check found them (docs/PUBLISH-CHECKLIST.md, item 5) |
| `app/.../player/PlayerViewModel.kt`, `PlaybackFailure.kt`, `PlayerScreen.kt` | A failed playback no longer offers the log on the network at once: `PlayerUiState.logAsk` shows one line on the failure card, "Offer the log for download on this network?" with Yes and No (Nixie's `diagnostics/NixieLogQuestion.kt`, `nixie_log_strings.xml`); `answerLog` offers it only after Yes (`shareLog`, Glacier's old body); the focus goes back to Try again | The owner: the log was offered on the LAN by itself; ask first, nothing served until Yes (`LogAskTest`) |
| `app/.../MainActivity.kt` | After a crash, `StartViewModel.crashAsk` holds the question (the page `NixieCrashLogQuestion`, the focus on No, Back says No) and the first screen waits for it; `answerCrashLog(true)` offers the log (`shareCrashLog`, Glacier's old `offerCrashLog` body) | The same |
| `app/build.gradle.kts` | `-Pnixie.stagingAsDebug=true` gives the staging build (R8, optimised, the debug key) the debug build's application id; the staging build takes `src/debug`'s manifest and code too (the adb log's receiver and `AdbLogProvider`), in no release or store build (`AdbLogManifestTest`) | The owner's speed re-check on the box needs the build 1.0 ships as, installed over Nixie debug; TV-S13 found the box's slowness was largely the debug build |
| `app/src/debug/` (Nixie's, from tv-log-pull) | `AdbLogProvider`: the written log to adb's `content` command (size, bytes, removal), only for a caller holding DUMP; `tools/pull-tv-log.ps1` reads through it instead of `run-as` | `run-as` reads the app's storage only on a debuggable build, and staging is not one |

## TV 1.0, round 1 (tv-1.0-r1, 2026-11-23)

| File | Change | Why |
|---|---|---|
| `app/.../library/LibraryScreen.kt` | The list's last card takes `nixieListEnd` (Nixie's `library/NixieGrid.kt`): Right goes to the A–Z rail when it is shown, else stays (`FocusRequester.Cancel`), as Glacier's group ends and last folder do; Nixie's Libraries page does the same on its last card; `ListEndTest` | The quick basics check's Minor: Right on the last card of a short last row (Collections) or a lone card (Libraries) moved the focus up a row, to the bar |
| `app/.../library/LibraryScreen.kt` | The toolbar draws `NixieOrderButton` (Nixie's `library/NixieCollectionsPage.kt`) before the sort button, on the Collections page only: the list's direction in words ("A to Z", "Z to A"; "Newest first" and so on for the other sorts) with its arrow; OK flips it through Glacier's own `setSort` (the active sort picked again), so it is kept with the page's sort (`NIXIE_COLLECTIONS_KEY`); `Toolbar` takes `onFlipOrder`; `CollectionsOrderTest`, the `collections-z-to-a` shot | The owner, 2026-11-23: "we should be able to reverse the direction of the sort in collections". On the throwaway Jellyfin (about 500 box sets) Z to A's first 24 come in 218-280 ms, as A to Z's (212-227 ms warm) |
| `app/src/main/res/values*/nixie_home_strings.xml` | `nixie_order_*`: the order button's words (en, de, es) | |
| `app/.../settings/SettingsScreen.kt`, `SettingsViewModel.kt` | Settings › System › Diagnostics starts with **Report a problem** (`showReport`/`closeReport`, `DiagnosticsState.report`): a page (Nixie's `diagnostics/NixieReportProblem.kt`, laid out like Download log's) whose QR code opens `https://github.com/mbustos27/nixie-tv/issues/new?template=bug.yml` with `version` and `jellyfin` filled in (version numbers only: never an address, name or token); "Show" gets the focus back when it closes; `ReportProblemTest`, `ReportShotsTest` | Decided 2026-11-22 for TV 1.0 (PUBLISH-CHECKLIST item 6): a report from the TV without the app sending anything. The repository is created at 1.0, so the address leads nowhere until then |
| `app/src/nixie/res/values*/strings.xml` | `diag_share_step_attach` names Report a problem (Settings › System › Diagnostics) beside whoever helps the user | The log reaches the report through Download log on the network |
| `app/src/main/res/values*/nixie_log_strings.xml` | `nixie_report*`: Report a problem's row and page (en, de, es) | |

## The basics gate's finding: removing a saved server (tv-gate-a, 2026-11-24)

| File | Change | Why |
|---|---|---|
| `app/.../setup/ServerListScreen.kt` | A saved server's card takes `onLongClick` (Glacier's `GlacierClickable`: a long OK or the Menu key) opening `NixieServerMenu` (Nixie's `start/NixieServerMenu.kt`: the server named, "Remove from this TV"); Remove asks once (`NixieRemoveServerQuestion`, Cancel focused); Back closes either with nothing done and the focus back on the card; after a removal the list's first entry takes the focus. Found servers have no menu | The basics gate (rule 12): a server could be added and switched but not removed, and a long OK on its card opened its "Who's watching?" (the desktop 1.7.x "…" bug's shape) |
| `app/.../setup/ServerListViewModel.kt` | `openMenu`, `closeMenu`, `askRemove`, `dismissRemove`, `remove` (state `menuFor`, `removeAsked`, `refocus`); `remove` calls Nixie's `ServerRemoval` (core/data `nixie/tv/data`: the session left when it is that server's, each profile signed out on the server as its own device, its settings here forgotten, then `AccountRepository.removeServer`, Glacier's, unused until now) and says so in a toast; `ServerRemovalTest` | As above |
| `app/src/main/res/values*/nixie_strings.xml` | `nixie_server_*`: the menu, the question and the toast (en, de, es); "the server", never "your server" (rule 11) | |

## The basics gate's findings (tv-gate-b, 2026-11-24)

| File | Change | Why |
|---|---|---|
| `app/.../detail/DetailComponents.kt` | `CastCard`: the name and the role end in an ellipsis on their second line (`TextOverflow.Ellipsis`); the whole name and role stay the texts TalkBack reads; `CastNameTest` | The basics gate's text check (rule 12): a long cast name was cut at its second line with no "…" ("Maximiliano Alejandro de la", "Siobhán Ní Bhriain-O'Shaughn"), the desktop tester's "cast names" bug on TV |
| `app/.../ui/MediaRow.kt` | The row's `LazyRow` adds its content through `nixieRowWithEnd` (Nixie's `library/NixieRowEnd.kt`): its last card sits in a box whose focus properties end Right (`FocusRequester.Cancel`, tv-1.0-r1's rule for the library grid), so Right on any row's last card stays there; `RowEndTest`, `RowEndKeyTest` | The basics gate: Right on the last card of Home's short Up next row went to the top bar's Home; every row built on `MediaRow` (Home, a title's episodes, cast and "More like this", a collection, a person) now ends the same way. A cancelled exit on the row as a whole held in a JVM test but not on the emulator; `RowEndKeyTest` sends the key through the activity, as the remote does |
| `app/.../search/SearchScreen.kt` | The results grid's last card (a result, "Show N more" or a Seerr title) takes `nixieListEnd` (tv-1.0-r1's rule): Right on it stays; `RowEndTest` | The basics gate: Right on the lone last result of a short last row ("Harbour 24" of 25) went up a row |
| `app/.../detail/DetailScreen.kt` | A title's page keeps `rememberCardReturn` (Nixie's `detail/CardReturn.kt`); its episode cards (`EpisodeRow`, now `internal` for the test, takes `returnTo`) and cast cards take `cardReturn`: OK on a card remembers it with the page's saved state, and Back focuses it again once the page is back; the episodes' row scrolls to that episode, not to the first unwatched one; `CardReturnTest` | The basics gate ("Back is instant", rule 12): Back from S2 E24 landed on "Play S1 E3" with the row back at its start, and Back from a person on the cast card before. Navigation composes the page again on the way back, and nothing put the card back |
| `app/.../detail/CollectionDetail.kt` | Each title's card sits in a box taking `cardReturn`, the same rule | The basics gate: Back from a film of a collection landed on the collection's Play |
| `app/.../detail/DetailScreen.kt`, `CollectionDetail.kt`, Nixie's `library/NixieLibrariesPage.kt` | The page's root takes `cardReturnPage` (tv-fix-b, `detail/CardReturn.kt`): a key pressed on the page drops a return still waiting for its card, as does 2 s without it; an OK's card is kept only if the page is left within 1 s of it (its OK opened the next page); `CardReturnLateTest` | The review of the merged TV fixes: a card that came late (the page loaded again after the app was in the background) took the focus after the user had moved, and an OK that opened nothing was remembered too |
| `app/.../library/LibraryScreen.kt` | Back on the cards of a library opened from another page (`nixieBackToPage`, NixieGrid.kt: not a page the top bar opened; a starred library too when opened from Libraries or a title, tv-fix-b) goes straight back, one press, instead of to the tabs, the bar and back; the Libraries page's cards take `cardReturn`; `CardReturnTest` | The basics gate: Back from Shows opened on Libraries took three presses and landed on Movies |
| `app/.../navigation/Routes.kt`, `NavBar.kt`, `library/LibraryViewModel.kt` | `LibraryRoute.fromBar` (tv-fix-b): set by the top bar's library entries, read as `nixieFromBar`, so a starred library knows whether the bar opened it | The review of the merged TV fixes: a starred library opened from Libraries or a title still took several Back presses |
| `app/.../library/LibraryScreen.kt` | The grid takes `nixieHoldDown` and `NixieHeldDown` (Nixie's `library/HeldDown.kt`): Down on the last row of what is loaded, more titles to come, is held until they come, then goes down; a load that ends with nothing new, or any other key, lets it go; `JumpDownTest` | The basics gate (and a real box): Down right after an A–Z jump in Movies did nothing. Down along the jump's page reached its last row while the next page was still on its way, found no row below and was dropped |

## The review's two Majors in removing a server (tv-fix-a, 2026-11-25)

| File | Change | Why |
|---|---|---|
| `app/.../setup/ServerListViewModel.kt`, `ServerListScreen.kt` | `remove` shows "Removing …" at once (`removing`, a `BusyOverlay`; Back waits for it), runs Nixie's `ServerRemoval.start` (its own scope: the TV's part first, the sign-outs after, at once, each with a timeout), ignores Menu meanwhile, moves the focus only when it was on the removed card (`NixieServerCardFocus`), and at the end sends `UiEvent.Navigate(ServerListRoute, nixieDropServer)` | Review: Back during a slow removal (a server that is down) left a half-removed server; Menu started a second one; the focus jumped to the first entry |
| `app/.../ui/UiEvent.kt`, `app/.../navigation/GlacierNavHost.kt` | `Navigate.nixieDropServer`; the nav host's `nixieDropServerPages` (Nixie's `start/NixieServerGone.kt`) pops every page from the removed server's first ("Who's watching?", sign-in, Quick Connect) and shows the server list on top | Review: Back after the removal led to the removed server's "Who's watching?", whose sign-in did nothing |
| `app/.../setup/SignInViewModel.kt` | A page whose server is no longer saved says so (`nixie_signin_server_gone`) and goes to the server list, at its start and on Sign in | As above: never a Sign in that does nothing |

## The public repository's files (tv-repo-prep, 2026-11-22)

Nixie's own files: `PRIVACY.md`, `docs/PUBLISH-CHECKLIST.md`, and the issue forms `.github/ISSUE_TEMPLATE/bug.yml`
(Report a problem) and `feature.yml` (Suggest an idea).

| File | Change | Why |
|---|---|---|
| `fastlane/`, `website/`, `docs/badges/` | Deleted: Glacier's store listings (Google Play, Amazon), its website and its README badges | Nixie for TV is released on GitHub only and has no website. On a merge of Glacier's updates, a change to any of these is a modify/delete conflict: keep it deleted |
| `scripts/media/` (`capture-website-media.py`, `make-promo-video.py`, `make-readme-badges.py`, `make-social-preview.py`, `promo/`), `scripts/release/` (`amazon-submit.sh`, `play-listing.sh`, `store-notes.sh`), `scripts/website/` | Deleted: the store, website and promo scripts; `make-playback-samples.py`, `release-notes.sh` and the FFmpeg scripts stay | The same: on a merge, keep them deleted |
| `.github/workflows/pr-title.yml`, `.github/dependabot.yml` | Deleted: Glacier's Conventional Commits check on pull request titles, and Dependabot's weekly dependency pull requests | Nixie's history doesn't follow that convention, and Nixie takes dependency updates by merging Glacier's releases (Dependabot's alerts stay a repository setting). On a merge, keep them deleted |
| `.github/ISSUE_TEMPLATE/bug_report.yml`, `feature_request.yml` | Deleted: Glacier's two issue forms, replaced by Nixie's `bug.yml` and `feature.yml` | The app's Report a problem opens `bug.yml` by name. On a merge, keep them deleted |
| `CHANGELOG.de.md`, `CHANGELOG.es.md` | Nixie's: a note that Nixie's release notes are in English, with a link to Glacier's; no versions (the debug build still copies them, `changelogAsset`) | On a merge, keep Nixie's version |
| `CONTRIBUTING.md`, `SECURITY.md`, `CODE_OF_CONDUCT.md` (the contact), `.github/PULL_REQUEST_TEMPLATE.md`, `.github/ISSUE_TEMPLATE/config.yml`, `scripts/README.md` | Nixie's: how to report and send changes to Nixie, private vulnerability reporting on Nixie's repository, Nixie's maintainer as the contact, Nixie's checks and design rules in the PR template, the issue chooser's two links (a security problem, running a Jellyfin server) | They named Glacier's maintainers, store and release workflows. On a merge, keep Nixie's version |

## TV 1.0's release files (tv-1.0-prep, 2026-11-25)

| File | Change | Why |
|---|---|---|
| `docs/RELEASING.md` | Nixie's: the GitHub-only release (the owner signs with apksigner, `nixie-release` checks and writes the `.sha256`, `gh release create` with `Nixie-TV-<version>.apk`, its `.sha256` and `nixie-tv.apk`, the digest and short-link checks, full releases only), the signing key held by the owner, the gate, the staging build, the log pull, the updater's local test with Nixie's names; Glacier's release workflow, store versions, listings and signing secrets gone | Glacier's described a release Nixie doesn't have. On a merge, keep Nixie's version |
| `CHANGELOG.md` | Nixie's header and Nixie's versions (1.0.0 first) above `## [Glacier's releases]`, a heading that is no version: `release-notes.sh` stops there and the updater's `Changelog.parse` skips what follows it until Glacier's `## [0.10.1]`. Glacier's sections up to 0.10.1 stay below as the base | The release notes are Nixie's. On a merge, keep Nixie's header and sections; Glacier's later notes stay in Glacier's changelog, and what Nixie takes from them goes into Nixie's next section |

## 1.0.1: a server that refuses a smaller stream (tv-1.0.1, 2026-11-27)

Nixie's own files: `core/data/src/main/java/io/github/mbustos27/nixie/tv/data/play/SmallerStreamRefusals.kt` (the
refusal memory), `app/src/main/java/io/github/mbustos27/nixie/tv/play/EndsAtClock.kt`, `app/.../nixie/tv/InstallLink.kt`,
`nixie_smaller_refused` in `nixie_play_strings.xml` and `nixie_install_link` in `nixie_strings.xml` (en, de, es), their
tests (`RefusedSmallerStreamTest` with `FakeLink`, `OriginalRetryTest`, `InstallLinkTest`, `EndsAtClockTest`) and the
gate's `RefusedTranscodeGate` on the TV's fake Jellyfin (`tvserver.py --refuse-transcodes --bitrate-test-kbps`).

| File | Change | Why |
|---|---|---|
| `core/data/.../playback/PlaybackRepository.kt` | A refused smaller ask (`askAgain`: an error code or no source) keeps the answer before it, for the link's, the cap's and the display's asks; a refused ladder tier is dropped; `PlaybackSource.smallerRefused` when the kept answer is the file; a NoCompatibleStream is remembered (`refusals`), and the memory skips the ask and the wait for the link test; `downloadBps` timed from the first byte (`BandwidthProbe.Reading`), a read that timed out with no bytes at the floor, a connection or HTTP error no reading | The 1.0.1 Blocker: nothing played in Auto on a server that refuses transcodes |
| `core/data/.../playback/BandwidthProbe.kt` | `reading()` from the first byte; `needsSecond(Reading)`: a second download unless the first shows more than any stream may use, or a slow link with 64 KiB behind its first byte; `SECOND_MIN_BYTES`, `SECOND_MAX_MS` | The link test read a home Wi-Fi link as 440 kbit/s |
| `core/data/.../SessionManager.kt` | `onSignOut` hooks, run by `signOut` and `removeFromDevice` | The refusal memory is forgotten at sign-out |
| `core/data/.../settings/SettingsRepository.kt` | `SettingsState.nixieRefusedSmaller`, `refusedSmaller()`, `updateRefusedSmaller()` | The memory in the app's own settings file, never in the copy on the server |
| `app/.../player/PlayerViewModel.kt` | The notice once per title; `nothingToLower` (also for `smallerRefused`, out of `lowerQuality`'s condition); `watchRecovery` stops for it; `retryOriginal`, and the open's retry after a network error within `openRetries` | The original has nothing smaller to step down to |
| `app/.../ui/Toast.kt` | A toast stays by its length, 2.2 to 6.5 s | The notice is two sentences |
| `app/.../settings/SettingsScreen.kt` | About: "Install on another TV" (`InstallLink`), not in a store's build | The release's short link in the app |
| `app/.../player/PlayerOsd.kt`, `app/.../detail/DetailScreen.kt` | "Ends at" and the player's clock through `rememberEndsAtClock()`: the TV's 12- or 24-hour setting | They were always 24-hour |
| `app/.../trailer/TrailerScreen.kt` | The trailer's clock through `rememberEndsAtClock()` too | It shares the player's place |
| `app/detekt-baseline.xml` | `lowerQuality`'s old condition dropped: it moved to `nothingToLower` | |

## TV 1.0.2: Silo's Jellyfin-compatible API (from the contract, not yet a live Silo)

| File | Change | Why |
|---|---|---|
| `core/data/.../media/LibraryRepository.kt` | `fetchAll` steps by what the first page returned (`NixieLibraryPaging.pageStride`), and the background page is 1,000; `showCollectionIds` lists every collection page by page (`NixieAllPages`) | Silo caps a page at 1,000 and answers a read without a limit with 24 rows: every second thousand of a big library's index was never fetched |
| `core/data/.../media/DetailRepository.kt`, `DetailModels.kt` | A collection's members and a person's credits through `NixieAllPages`; `ItemDetails.fileId`, the id of a single file when it is not the item's own | Same 24 rows; Silo gives each file its own media-source id |
| `core/data/.../playback/PlaybackRepository.kt` | Each PlaybackInfo call runs through `askServer` (wait once on a short 429/503, 400 is `PlaybackUnavailableException`); a refused smaller ask on a 400 or on no sources and no code keeps the answer before it; a source id made from the item's is asked again without it on `NoCompatibleStream`; no source and no code is `PlaybackUnavailableException` | `PlaybackUnavailable` is Silo's answer over the account's bitrate limit; SDK 1.9.4 reads that unknown ErrorCode as none |
| `core/jellyfin/.../Authenticator.kt` | `SignInResult.Busy`; Quick Connect waits out up to 5 busy polls (`NixieRetryAfter`) and ends with `ServerBusyException`; `pollInterval` for tests | Silo answers 429 and 503 with `Retry-After` on sign-in and on the poll |
| `core/jellyfin/.../JellyfinModule.kt`, `ServerInfo.kt` | The OkHttp client carries `NixieRetryAfterInterceptor` (the SDK's exception has no headers); `10.12.0` counts as supported | An older Silo reports 10.12.0, a version Jellyfin never released |
| `app/.../setup/SignInViewModel.kt`, `QuickConnectViewModel.kt`, `player/PlayerViewModel.kt`, `PlaybackFailure.kt` | The busy words (`NixieServerBusy`), the button off for the wait, the failure card's own sentence (`failureNote`) | A viewer is told, in short plain words, what the server said |
| `testing/fakeserver/` | `silofake.py`, the `silo` and `silo-10.12` profiles | The contract's behaviour for tests; nothing measured on a live Silo |

## TV 1.0.3 (tv103, 2026-12-01)

Nixie's own files: `core/data/.../nixie/tv/data/trailers/TmdbTitle.kt` (a film's or show's TMDB id from the server's
provider ids), `app/.../nixie/tv/trailer/TmdbTrailers.kt` (Nixie's own trailer lookup: the request on OkHttp with one
timeout for the whole call, which video plays, the day-long memory, one request shared per title and languages, a
refused key and a busy TMDB, the button's rule), `app/.../nixie/tv/trailer/TrailerWords.kt` (what the screen says with
nothing to play), `core/updater/.../nixie/tv/updater/NixieUpdateRecheck.kt` (when coming back to the front checks for
updates again), `app/src/main/res/values*/nixie_trailer_strings.xml`, TMDB's logo
`app/src/main/res/drawable/nixie_tmdb_logo.xml` (TMDB's mark: REUSE.toml, `LICENSES/LicenseRef-TMDB-Attribution.txt`),
and their tests (`TmdbTitleTest`, `trailer/TmdbTrailersTest`, `trailer/TmdbGetTest`, `trailer/TmdbTrailerFallbackTest`,
`trailer/TrailerEmptyWordsTest`, `trailer/DetailTrailerDrawTest`, `trailer/TmdbTokenScopeTest`, `NixieUpdateRecheckTest`,
`UpdateOnResumeTest`, the new cases of `channels/WatchNextTest`). The TV test server takes the desktop fake's made-up
TMDB ids out of every answer, and its `NIXIE_TV_TMDB_ID` gives its films and shows (not the showcase movie) one chosen
id, for checking the lookup on the emulator (`test_tvserver.py`); `tools/release-check` checks the release's marker.

| File | Change | Why |
|---|---|---|
| `core/data/.../media/Trailers.kt` | `Trailers.nixieTmdb`: the title on TMDB (`TmdbTitle`), null for anything but a film or a show with a TMDB id | The owner, "did tv lose trailers?": a server lists trailers only from its own metadata (Silo from its own catalog), so many titles had no Trailer button |
| `core/data/.../media/DetailRepository.kt` | `details` fills `nixieTmdb` from the item's `ProviderIds` | The same; nothing is asked of TMDB here |
| `app/build.gradle.kts` | `BuildConfig.NIXIE_TMDB_TOKEN` set per variant (`androidComponents.onVariants`): the environment variable `NIXIE_TMDB_TOKEN` (desktop Nixie's) in the release build only, when shaped like a TMDB API Read Access Token; empty in debug, staging, store, baseline-profile and unit-test builds unless `-Pnixie.tmdbInDev=true`; the manifest placeholder `nixieTmdbTrailers` ("on" with a token); `nixieRequireTmdbToken` before `preNixieReleaseBuild` stops a release without one unless `-Pnixie.allowNoTmdb=true` | Never in the repository; tests and fake servers never reach TMDB; a release can't ship with the lookup silently off |
| `app/src/main/AndroidManifest.xml` | `<meta-data io.github.mbustos27.nixie.tv.TMDB_TRAILERS>` with the placeholder's "on" or "off" | `tools/release-check` reads it (`aapt2 dump xmltree`); the token itself is never in the manifest |
| `app/.../detail/DetailScreen.kt`, `DetailViewModel.kt` | Trailer shows by `TmdbTrailers.offers`: a trailer the server lists, or (with a token TMDB hasn't refused, and the switch on: `nixieTmdbTrailers`) a film or show with a TMDB id | The button shows whenever a TMDB id exists; the lookup waits for the press; after a refused key the TMDB-only button goes for the run |
| `app/.../trailer/TrailerViewModel.kt` | The server's trailers first; with none (or its trailer files not loaded, `TrailerUiState.nixieServerFailed`), `nixieLookUp` asks TMDB (`TmdbTrailers.lookup`, with the title's own audio languages, timed as the start's step "TMDB"); `TrailerUiState.nixieTmdb` keeps the answer; leaving the screen cancels the request | The owner's privacy decision: TMDB is asked only on the press, as TV-S9 keeps YouTube from learning anything before it |
| `app/.../trailer/TrailerScreen.kt` | "Found on TMDB" beside a trailer found there; with nothing to play, `TrailerWords`: TMDB had none, didn't answer, or refused Nixie's key ("Trailers from TMDB aren't available right now", no "try again"), and a server trailer that couldn't be loaded is never "no trailer" | TMDB credited; an honest empty screen |
| `app/.../nixie/tv/trailer/TrailerWarmup.kt` (TV-S9's) | The page's details are handed over for a TMDB-only title too; the YouTube player is still made ahead only for the server's own YouTube trailers | Nothing reaches YouTube or TMDB on a page draw for a title the server lists no trailer for (`DetailTrailerDrawTest`) |
| `core/data/.../nixie/tv/data/play/NixiePlaySettings.kt` (the play stream's) | `tmdbTrailers`, on by default | The owner, 2026-12-01: "Keep it on"; the one online lookup on from the start, with its own switch as desktop's |
| `app/.../settings/SettingsScreen.kt`, `SettingsControls.kt` | Settings › Playback ends with "Look up trailers on TMDB" (`nixieTmdbTrailersRow`, builds with the token only); `SettingRow.Info.nixieLogo` and `InfoCard`'s `nixieLogo`; About ends with TMDB's logo and notice in builds with the token | TMDB's API terms: the logo and "not endorsed, certified, or otherwise approved by TMDB" in an About section |
| `core/updater/.../UpdateManager.kt` | `onAppResumed` checks again (`check(automatic = true)`) when `NixieUpdateRecheck.due`: the check at start made or skipped, automatic checks on, nothing under way, downloaded or failed with a candidate, `GAP_MS` (6 h) after the last check that answered and `RETRY_MS` (15 min) after the last that failed, on the device's uptime (`nixieClock`, public for `UpdateOnResumeTest`) | The owner's box never offered 1.0.1: the check ran once per process (`start`), and a TV keeps the process for days (the box: one process for 46 h, frozen between uses), so reopening Nixie never checked again; a check that fails after standby must not wait 6 hours |
| `app/.../channels/HomeChannels.kt` | `writeWatchNext` logs what the table holds after each write (`WatchNextStore.count`: rows, and rows the home screen hides), counts only; a failure to count never fails the write | The release's Watch Next can't be read on a box (the shell sees only its own rows, and the dump is in test builds only): the next box log says whether the rows are there and whether a home screen hides them |
| `app/.../nixie/tv/channels/NixieWatchNext.kt` (tv-watchnext's) | The start's "reconciled" line at info level, with the same counts; the debug dump also prints `browsable` and `searchable` | The same; a `READ_TV_LISTINGS` home screen (Projectivy) reads only `searchable` rows |
| `app/.../channels/HomeChannelsSync.kt` | The debug dump is registered in the staging build too (`BUILD_TYPE == "staging"`), never in a release | Watch Next checked on the emulator in the release-like build (R8, the release's rules, its own application id) |

## TV 1.1, S0: the Silo-native seam (tv11-core, 2026-12-04)

The map for streams A to E is `docs/SILO-NATIVE.md` (the hook pattern and which stream owns which method). Nixie's own
files: `core/data/.../nixie/tv/silo/*` (the Silo client, the sessions, the id codec ported from desktop 1.11, the
mapper into Glacier's models, `SiloUserData`, the tripwire client), `app/.../nixie/tv/silo/SiloImageKeys.kt`, and
their tests (`SiloClientTest`, `SiloSessionsTest`, `SiloIdsTest` with desktop's 42 QA ids, `SiloMapperTest`, the
opt-in `LiveSiloTest`, `SiloImageKeysTest`). The fake server's desktop copy is re-pinned at fluentfin-mpv v1.11.0
(`testing/fakeserver/desktop/SOURCE.md`); the TV's 1.0.2 layer is `tv_silonative.py`.

| File | Change | Why |
|---|---|---|
| `core/data/.../AccountState.kt` | `AccountState.nixieSilo` (one stored native session per account); `StoredUser.nixieSilo` (the Silo profile a user is) | One session per account, shared by its profiles: the refresh token rotates. Kept encrypted with the accounts, as the Jellyfin tokens are |
| `core/data/.../AccountRepository.kt` | `nixieUpdate`: a change of Nixie's own parts of the state, saved as every change is | `SiloSessions` keeps its pairs without more methods in Glacier's file |
| `core/data/.../SessionManager.kt` | `Session.silo`; a fourth constructor parameter `nixieSilo` (a default serves tests); `open` gives a Silo profile its session (`nixieOpen`: a `SiloTripwire` as `api`); `endOnServer` drops a Silo profile's link and ends the account's session when no profile uses it | A Silo session is the session; any Glacier call not rerouted fails loudly and never reaches the network |
| `app/.../GlacierApplication.kt` | The image loader adds `SiloImageKeys` (keyer and interceptor) | Silo's signed picture URLs rotate their `exp` and `sig`; the cache keys leave them out. Jellyfin's keys are unchanged |
| `app/.../setup/SiloSignInViewModel.kt`, `SiloSignInScreen.kt` (TV 1.0.2's) | The native sign-in finishes as a Silo session (contract, server id, account, `SiloSessions.signIn`); the Jellyfin-address and confirm stages, `connect-info`, `approve-handoff` and Quick Connect are gone | TV 1.1: on Silo, nothing goes to the Jellyfin layer |
| `core/jellyfin/.../nixie/tv/jellyfin/SiloApi.kt` (TV 1.0.2's) | Only Silo's address check (`detect`), `SiloApiFactory` and `InconclusiveFailure` stay | The rest moved to `nixie.tv.silo` |
| `core/data/.../nixie/tv/data/ContinueWatching.kt`, `watchnext/WatchNext.kt` (Nixie's) | `RowFacts`, `rowsOf`, `titlesOf`: the rows' rules over any title type; the BaseItemDto versions delegate, unchanged | Silo's cards go through Home's rules as Jellyfin's do (stream B) |
| `app/src/main/res/values*/nixie_strings.xml` | The handoff's words out (Jellyfin address, layer off, confirm); "update Nixie" and "server too old" in (en, de, es) | The words of the native sign-in |

## TV 1.1, A: browsing on Silo's own API (tv11-browse, 2026-12-04)

A library's grid, its A–Z rail, genres, collections, favourites, a collection's titles and a library's count read Silo's
own API (`docs/SILO-NATIVE.md`, "Browse (stream A)"). Nixie's own files: `core/data/.../nixie/tv/silo/SiloBrowse.kt`
and `SiloPager.kt` (desktop 1.11's pager), with `SiloPagerTest`, `SiloBrowseTest` (on `FakeSiloCatalog`),
`SiloBrowseHooksTest` (the hooks on a signed-in Silo profile over HTTP) and the opt-in `LiveSiloBrowseTest`.

| File | Change | Why |
|---|---|---|
| `core/data/.../media/LibraryRepository.kt` | A `SiloBrowse` field; one-line hooks as the first line of `page`, `artistShare`, `availableLetters`, `knownLetters`, `indexOfLetter`, `indexOf`, `ids`, `rowStart`, `firstPage`, `indexReady` and `serverPosition` | On Silo the grid pages in Silo's order and the rail comes from `catalog/letters`: the index (every title of a library) is never read |
| `core/data/.../media/FavoritesRepository.kt` | `load`: one-line hook | `catalog?source=favorites` |
| `core/data/.../media/DetailRepository.kt` | `collectionItems`: one-line hook | A box set's or a collection's titles from Silo |
| `core/data/.../media/HomeRepository.kt` | `count` (behind `counts`): one-line hook | A library's count is the catalog's total |

## TV 1.1, B: Home, the user data and the launcher on Silo (tv11-home, 2026-12-04)

Nixie's own files: `core/data/.../nixie/tv/silo/SiloHome.kt` (Home's rows from the Continue watching section, the
user-data writes, WatchedUndo's episodes, the launcher's rows), `app/.../nixie/tv/channels/SiloLauncherArt.kt` (the
launcher's rows written again before Silo's signed pictures expire), and their tests (`SiloHomeTest` over `HomeSilo`,
the opt-in `LiveSiloHomeTest`, `SiloLauncherArtTest`). Nixie's Home classes changed too: `HomeStart` (`RowTitles`, the
rows over any title type; `HomeParts.nixieSiloRows`), `ContinueWatchingServer`, `WatchedUndo`
(`EpisodeStates.restoreAll`), `WatchNextOwner` (signed in as `AccountState.nixieSignedIn` says), `NixieWatchNext`.

| File | Change | Why |
|---|---|---|
| `core/data/.../media/HomeRepository.kt` | `nixieOnSilo` and `nixieSiloRows()` (HomeParts; Up next follows Settings' rewatching and the year's cutoff: `UpNextRules`); hooks in `views`, `latest`, `favorites`, `spotlight`, `setFavorite` to `SiloHome`; `recentAlbums` and `favoriteSongs` empty on Silo | On Silo, Home's rows, the top bar's libraries and the favourite are Silo's own API; Silo has no music |
| `core/data/.../media/DetailRepository.kt` | Hooks in `setPlayed` (a collection's titles one by one) and `setFavorite`; `playedChanged` and `favoriteChanged` still said | Watched marks and favourites are Silo's own writes |
| `core/data/.../media/HomeScreenRepository.kt` | A fourth constructor parameter `nixieSilo` (`SiloSessions`); a Silo profile's rows from `SiloHome.homeScreen` | The launcher's rows of a Silo profile, read in the background through its account's stored session |
| `app/.../channels/HomeChannelsSync.kt` | "Signed out, or the age limit changed" is `WatchNextOwner.refreshKey` (signed in as `AccountState.nixieSignedIn` says) | A Silo profile has no Jellyfin token; its account's session is its sign-in |

## TV 1.1, E: the edges on Silo's own API (tv11-edges, 2026-12-04)

Nixie's own files: `core/data/.../nixie/tv/silo/SiloProfiles.kt` ("Who's watching": the accounts' profiles, Silo's PIN,
the 1.0.2 move-over), `SiloEvents.kt` (the events socket), `SiloPreferences.kt`, `SiloAgeFilter.kt`,
`SiloDiagnostics.kt`; `app/.../nixie/tv/silo/SiloWhoIsWatching.kt`, `SiloPinSheet.kt` (with "update Nixie"),
`SiloServerList.kt`; strings in `values*/nixie_silo_edges_strings.xml`; tests `SiloProfilesTest`, `SiloEventsTest`,
`SiloEdgesTest`, `SiloStartTest` and the opt-in `LiveSiloEdgesTest`. Nixie's own files changed: `StartCheck.kt`,
`LiveUserData.kt`, `LivePatch.kt`, `OkHttpSocketLink.kt`, `ServerRemoval.kt`.

| File | Change | Why |
|---|---|---|
| `core/data/.../AccountStateUpdates.kt` | `Profile.nixieSiloPin`; "the last profile" counts a Silo profile signed in through its session (`nixieSignedIn`) | A Silo profile has no Jellyfin token; Silo's PIN is Silo's to check |
| `core/data/.../media/AgeFilter.kt` | A third, defaulted parameter; on Silo the titles' ratings are noted from the lists and `blocked` goes to `SiloAgeFilter` (an episode by its series' rating); `effectiveAge` is the TV's own age | No `/Users/Me` or rating query on Silo; Silo enforces its profile's own limits itself |
| `core/data/.../settings/ServerPreferences.kt` | A second, defaulted parameter; `refresh`, `update`, `languages` go to `SiloPreferences` on Silo | Silo's settings (`playback.*`), read resolved and written at the profile's scope; no `/Users/Me` |
| `core/data/.../settings/SettingsBackup.kt` | `list` answers none and `change` does nothing on Silo | The settings copies stay on the TV |
| `app/.../profiles/ProfilesViewModel.kt`, `ProfilesScreen.kt` | An eleventh parameter (`SiloWhoIsWatching`); on Silo no `identify`, public users or token check: Silo lists the profiles, a PIN profile's sheet checks the PIN with Silo, a sign-in is Silo's own | "Who's watching" on Silo without a new sign-in and with no Jellyfin request |
| `app/.../setup/ServerListViewModel.kt`, `ServerListScreen.kt` | A defaulted parameter; `ServerEntry.nixieSilo`; a saved Silo server is checked at its Silo address (`system/info`), opens its profiles directly, shows "Silo <build>" and is never asked "Connect anyway" | No Jellyfin probe or public-users request at Silo's address or its layer's; Silo's build is no Jellyfin version |
| `app/.../setup/SiloSignInViewModel.kt` (S0's) | The server id is the saved server's at that Silo address when there is one; Silo's build is saved as the version | A TV 1.0.2 server moved over keeps its id and what it keyed |
| `app/.../MainActivity.kt` | `StartViewModel` moves TV 1.0.2's handoff servers over first (defaulted parameter); `SiloUpgradeNotice` | Never a request to the layer; "update Nixie" in plain words |
| `app/.../GlacierApplication.kt`, `channels/HomeChannelsSync.kt` | The process start runs `SiloMoveOver`; the home screen's worker waits for it before it loads | A background refresh before any screen never loads through the layer |
| `app/.../diagnostics/Diagnostics.kt`, `settings/SettingsViewModel.kt`, `SettingsScreen.kt` | The log's server line and Settings' version from Silo's `system/info` and `system/identity`; no log upload on Silo | Silo takes no app logs; the identity is said, never written out |

## TV 1.1, C: details, seasons, people, search, skips and trailers on Silo (tv11-details, 2026-12-04)

Nixie's own files: `core/data/.../nixie/tv/silo/SiloDetails.kt` (a title's or box set's page, trailer files, seasons,
episodes by the season's id, the next episode from `play_content_id`, neighbours from the season lists, similar titles,
people, a show's public ids for the online skip lookup), `SiloSearch.kt` (search, gated by Silo's search capabilities),
`SiloTracks.kt` (a version's tracks with desktop 1.11's stream indexes; `SiloSkips`: the markers of `watch/{id}`), and
their tests (`SiloDetailsTest`, `SiloSearchTest`, `SiloSkipsTest`, the opt-in `LiveSiloDetailsTest`, the bed
`SiloDetailsBed`). The hook pattern is `docs/SILO-NATIVE.md`'s; on Jellyfin every hook does nothing. `details` opens every collection
kind: a box set (`catalog/box-sets/{id}`), a personal collection (`collections/{id}`), a library's (found in
`library/{id}/collections`); its members (`collectionItems`) are stream A's.

| File | Change | Why |
|---|---|---|
| `core/data/.../media/DetailRepository.kt` | One-line hooks into `SiloDetails` at the top of `details`, `localTrailers`, `seasons`, `episodes`, `nextEpisode`, `neighbours`, `similar`, `person`, `findPerson` (the age filter kept on the lists) | On Silo the pages come from Silo's own API (`catalog/items`, `catalog/series/{id}/seasons`, `catalog/items/{season}/episodes`, `catalog/people`, `recommendations/similar`) |
| `core/data/.../media/SearchRepository.kt` | One-line hooks into `SiloSearch` in `search`, `byIds`, `suggestions` | Silo's search; no suggestions on Silo, so the titles added last |
| `core/data/.../nixie/tv/data/search/NixieSearch.kt` (Nixie's) | `SearchAsks`: the four requests of a search as an interface; Glacier's requests implement it, `SiloSearch.Asks` is Silo's; search switched off on the server is no matches; a kind the server isn't asked for (`asks`: music on Silo, box sets where it has none) has no matches and doesn't count as an answer, so a search whose every request failed fails (review Major 2) | One ranking for both servers; Retry when Silo is unreachable |
| `core/data/.../nixie/tv/data/skips/SkipChain.kt` (Nixie's) | `siloMarkers` (default none): on Silo the played file's markers from `watch/{id}` join the server's segments; the online lookup's show ids come from `catalog/items` | Silo's intro, credits, recap and preview markers, as desktop 1.10's B3 maps them |
| `core/data/.../nixie/tv/data/trailers/TmdbTitle.kt` (Nixie's) | `ofSilo`: a film's or show's own `tmdb_id`, never a number in its content id (review Minor 6: the fake's are made up) | TV 1.0.3's TMDb trailer lookup when Silo lists no trailer |
| `core/data/.../media/Versions.kt` | `forVersion` sets `fileId` to the version picked when the details have one (Silo; Jellyfin's is null with versions) | The skip markers, and the rest of the play, are the picked file's (review Major 1) |
| `core/data/src/test/.../silo/FakeSilo.kt` (S0's test fake) | `Seen.query`: the request's query | The tests check the queries sent (`type=`, `facet=genre`, `cursor=`) |

## TV 1.1, D: playback on Silo's protocol v3 (tv11-play, 2026-12-04)

On a Silo profile, playback is Silo's own protocol v3 (`docs/SILO-NATIVE.md`, "Playback (D)"). Nixie's own files:
`core/data/.../nixie/tv/silo/SiloPlayback.kt` (start, replans, progress, heartbeat, stop, restarts, the link),
`SiloPlaySession.kt`, `SiloPlaySources.kt` (a plan as Glacier's `PlaybackSource`), `SiloPlayOffer.kt` (the TV's
capabilities in v3's terms, with what that loses), `SiloTrackMap.kt` (Glacier's track numbering and Silo's ordinals),
`SiloPlayModels.kt`; `app/.../nixie/tv/play/SiloPlayNotes.kt` and `res/values*/nixie_silo_play_strings.xml` (the
refusals' words, en, de, es); tests `SiloPlayTest`, `SiloPlayOfferTest`, `SiloPlayRepositoryTest`, the opt-in
`LiveSiloPlayTest`, `SiloPlayerHooksTest`, `SiloPlayNotesTest`, `NixieStreamHeadersTest`.

| File | Change | Why |
|---|---|---|
| `core/data/.../playback/PlaybackRepository.kt` | `nixieSilo` (SiloPlayback); one-line hooks: `openNow` (a v3 start or a replan, `nixieOpen`), `directVersions` (judged on the TV from `watch/{id}`), `segments` (the file's markers), `reportStart`, `reportProgress`, `reportStopped` (`nixieSiloDoes(...) ?: report(...)`), `reportHandOver`, `discard`, `giveBackWhenDone` (the session waits for a retry of the open, else is stopped), `transcodeStatus` (null), `probeBudget` (null), `stopTierJob` (none), `audioSource` (no music) | On Silo nothing goes to the Jellyfin layer; Jellyfin's paths are unchanged (their tests pass as before) |
| `core/player/.../GlacierPlayer.kt` | `GlacierPlayback.nixieRefreshHeaders`: the stream's data source factory's headers set anew | A Silo plan's `header_refresh: "session"` makes its headers fresh while it plays; they were fixed at the start |
| `app/.../player/PlayerViewModel.kt` | `reopen` carries a Silo session over (`carryOver`) instead of stopping it; `seekTo` sends a seek outside the plan's window to a reopen; `open` starts the title's clock at the plan's offset (`time.startAt`, the player's start in stream time); `lowerQuality` hands no stream over on Silo; `onPlayerError` opens a failed Silo stream again once (`nixieSiloRecovers`); `serverNote` says a refusal in words; `init` collects Silo's asks (`nixieSiloAsk`: a restart, a new link, fresh headers) | Silo replans a session (seek, track, quality, failure) instead of a new one; a session Silo ended starts again from the viewer's spot; Glacier's tier ladder doesn't carry over |
| `app/.../player/PlayerInfo.kt` | `reasonText`'s fallback reads Silo's reasons as words (`SiloPlayNotes.reasonWords`) | The info panel shows Silo's `decision_reason` and transformations |

## TV 1.1, F: integration and the emulator pass (rel-tv-1.1, 2026-12-04)

Streams S0, E, A, B, C and D merged in that order. Found while merging, on the emulator (the local QA Silo and the fake
server) and in review of the merged tree. Nixie's own files: `app/.../nixie/tv/silo/SiloServerLine.kt`,
`app/.../nixie/tv/silo/SiloWords.kt`, `testing/fakeserver/tv_native_more.py`, tests `SiloQuietCornersTest`, `SiloServerLineTest`, `SiloPinSheetTest`.

| File | Change | Why |
|---|---|---|
| `core/data/.../media/MusicRepository.kt` | `themeSong`: none on Silo (one line) | The tripwire caught `GET /Items/{id}/ThemeSongs` from a title's page; Silo has no theme songs |
| `core/data/.../media/SeerrRepository.kt` | `available`: false on Silo (one line) | The tripwire caught Seerr's status (`/JellyfinEnhanced/...`, a Jellyfin plugin) from search |
| `app/.../profiles/ProfilesScreen.kt` | The server line's string comes from `SiloServerLine.of` (one line) | "Who's watching" said "Jellyfin 0a631fb9" for a Silo server; it says "Silo 0a631fb9" |
| `app/.../settings/SettingsScreen.kt`, `SettingsViewModel.kt` | System's server kind, Account's "remove this profile" line and About's line from `SiloWords` (three lines, an import); `nixieOnSilo` | On a Silo profile they said "Jellyfin", "The Jellyfin account stays" and "Jellyfin client for Android TV" (About on Silo: "A media server client"; the Glacier credit and its upstream link stay whole) |
| `app/.../settings/SettingsCopies.kt` | `RemoveProfileDialog`: a defaulted `nixieOnSilo`; its text from `SiloWords.removeBody` (one line each) | The remove confirm sheet said "The Jellyfin account stays" on a Silo profile |
| `app/.../settings/SettingsViewModel.kt` | Report a problem's report knows the profile is a Silo profile (`NixieReportProblem.report(..., nixieOnSilo)`) | Report a problem said "Jellyfin server: Not known" on Silo; it says "Silo server" and Silo's build (the public form still gets version numbers only) |
| `core/log/.../Redaction.kt` | Silo's `st` as a URL's query key is hidden in the log (one regex) | `st` alone opens a play session's stream and sidecars |
| `app/.../GlacierApplication.kt` | After the process start's Silo step (`SiloMoveOver.run`, which now also drops every Silo PIN profile's proof), the home screen's rows are written again when a proof was dropped (one line) | The owner's "TV only" (2026-12-04): a PIN profile asks its PIN after every restart, and its titles leave the home screen until then |
| `app/.../profiles/ProfilesScreen.kt` | Each tile keyed by its profile (`key(userId)`, one wrap) | After a restart the start focused the last-used PIN profile, then Silo's list arrived in another order and the focus stayed on the first place, on another profile |
| `core/data/.../nixie/tv/silo/SiloClient.kt` (S0's) | `send` reads on `Dispatchers.IO`; a GET whose kept-alive connection was gone is asked once more | A screen asked from the main thread (NetworkOnMainThreadException at sign-in on the fake); the library failed after a play with "unexpected end of stream" |
| `core/data/.../nixie/tv/silo/SiloPlaySources.kt` (D's) | `SiloPlayUrls.sidecar`: a sidecar subtitle on Silo's address with no `st` gets the stream's `st` | Every sidecar answered 401 to the player (checked live: the stream's `st` opens it) |
| `app/.../nixie/tv/silo/SiloPinSheet.kt` (E's) | The keyboard's own field sits inside the sheet | The sheet keeps focus inside itself, so the PIN could not be typed |
| `core/data/.../nixie/tv/silo/SiloBrowse.kt` (A's) | A scope whose ratings can't be read sends no rules | E's "a failed check hides nothing": the grid failed instead |
| `core/data/.../nixie/tv/silo/SiloDetails.kt`, `SiloPlayModels.kt` (C's, D's) | One set of track and marker models (D's, a marker's start and end nullable) | C and D both declared them: the merged tree didn't compile |
| `testing/fakeserver/tvserver.py` | Lays `tv_native_more.py` over the pinned desktop fake for `--profile silo-native` | The desktop fake has no `catalog/letters`, library or server collections, box sets, facet search, `groups` rules or `sort=rating_tmdb` |

## TV 1.1.1 (tv111, 2026-12-08)

Fewer clicks (F1, F3, F4), the Skip pills' X, subtitles kept per profile, the second QOL pass and the feature review's
TV rows. Nixie's own files: `app/.../nixie/tv/play/SkipHide.kt` (the X and its focus), `NixieInfoTab.kt` (the info
menu's last tab), `EndsAtClock.kt`'s `NixieClock` (clocks off composables in the TV's 12 or 24 hours),
`core/data/.../nixie/tv/data/play/KeptSubtitles.kt`, `app/.../nixie/tv/library/NixieGrid.kt`'s `nixieBackToBar` and
`nixieFocusFirst`, `home/NixieHomeRows.kt`'s `NixieFocusedCardInView` (a focused card that its row's change
left partly off the screen comes back in), `res/values*/nixie_tv111_strings.xml`,
`app/src/nixie/res/values*/nixie_settings_subs.xml` (the flavor's lines for two Settings rows, under Glacier's
names), and in Silo's files `SiloAuth.avatarOf`,
`SiloProfiles.nixieProfilesFor`'s picture, `SiloPlayback.steppedDown`, `stepUpTo` and `rungAbove`. Tests
`HomeCardMenuTest`, `EpisodeWayUpTest`, `NixieBackToBarTest`, `SkipHideTest`, `KeptSubtitlesTest`,
`KeptSubtitlesPlayerTest`, `SubtitleModeForgetsTest`, `InfoTabTest`, `SiloCodePageTest`, `SettingsLinesTest`,
`NixieClockTest`, `SiloAvatarTest`, `SiloStepUpTest`, more cases in `HomeFocusTest`, `NixieRemoveSheetTest` and
`SiloPlayerHooksTest`; the gate's `FewerClicksGate` and `MenusGate`'s card menu line.

| File | Change | Why |
|---|---|---|
| `app/.../home/HomeViewModel.kt`, `HomeScreen.kt` | OK on a Continue watching or Up next card plays it (`openContinueWatching`); holding OK or the menu key opens the card's menu (`nixieMenuRow`, `nixieAskUpNextMenu`, `nixieMenuDetails`) | F1: one click to play; the title's page moves into the menu |
| `app/.../detail/DetailViewModel.kt`, `DetailScreen.kt` | An episode's page has "Go to show" (`nixieGoToShow`, on the season looked at) and the show's season chips (`nixieEpisodeSeasons`, `nixieShowSeason`); picking a subtitle keeps it for the profile (`nixieKeepSubtitles`) and the selection reads the kept one | F3: a way up from an episode; subtitles kept between restarts |
| `app/.../library/LibraryScreen.kt`, `FolderScreen.kt`, `livetv/LiveTvScreen.kt` | The first Back from the content goes to the top bar on the page's entry (`nixieBackToBar`, `nixieFocusFirst`); `BackFromTop` gets `backHome = false` at the call | F4: Back from the bar then goes home; never trapped. `TopNav.kt` unchanged |
| `app/.../player/PlayerScreen.kt` | The Skip pill sits in `NixieSkipRow` with its X; Back over a pill (key path and `BackHandler`) hides it; Left and Right move between the pill and the X | The owner: "skip intro button needs an x" |
| `app/.../player/PlayerViewModel.kt` | `nixieHideSkip` and the ticker's `SkipClosed` check; a paused Silo stream that fails opens again paused (`nixieStartPaused`); the open takes the profile's kept subtitles (`nixieSubtitles`) when nothing is kept for the title; `pickSubtitle` keeps the choice; `watchRecovery` first asks `nixieSiloWatchUp` (a Silo rung back up by a quality replan, measured from the player's own downloads) | The X; desktop 1.12.2's paused-show fix; subtitles kept; a Silo quality steps back up |
| `app/.../player/PlayerInfo.kt` | `InfoPanelFrame` takes `initialTab` and `onTab` (defaulted); the player's info menu passes `NixieInfoTab` | The menu opens on the tab used last |
| `app/.../settings/SettingsScreen.kt`, `SettingsViewModel.kt` | Changing the subtitle mode forgets the kept subtitles (`nixieForgetSubtitles`) | The mode the viewer picks wins over the kept choice |
| `core/data/.../settings/ProfileSettings.kt` | `nixieSubtitles: KeptSubtitles?` (defaulted) | Subtitles on or off, with the last language, per profile |
| `app/.../setup/SiloSignInScreen.kt` | The code page: where to go, then "Sign in there and enter this code:", then the code | The QOL pass: the code and where to enter it, plainly |
| `app/.../GlacierApplication.kt` | `NixieClock.install` (one line) | The clocks below read the TV's setting |
| `app/.../livetv/LiveTvComponents.kt`, `LiveTvPlayerScreen.kt`, `music/MusicPlayerScreen.kt` | `ClockFormat` and `SecondsClock` are getters on `NixieClock` (one line each, an import) | Live TV's and music's clocks were always 24-hour |
| `core/data/.../core/data/AccountStateUpdates.kt` | `Profile.nixieImageUrl` (defaulted) | A Silo profile's picture |
| `app/.../profiles/ProfilesViewModel.kt` | `imageUrl` takes `nixieImageUrl` first (one line) | "Who's watching" shows Silo's pictures; Jellyfin's unchanged |
| `core/data/.../playback/PlaybackRepository.kt` | `nixieKeepBudget` | A Silo step up's replan is held to the link's new budget, not the stall's |

### TV 1.1.1's fix round (the review, and no sound on TrueHD)

Nixie's own files: `core/player/.../HdmiSink.kt` (the HDMI device's own formats, read live, and `packs`),
`core/jellyfin/.../playback/LosslessBitstreams.kt` (when E-AC-3 converts), `SiloImages.pictureKey`,
`SiloPlayback.steppedDownBy`, `KeptSubtitles.keepsSubtitles`/`ifKept`, `SiloPreferences.refresh`'s `failed`. Tests
`HdmiSinkTest`, `Iec61937OutputProviderTest`, more cases in `AudioPathTest`, `LosslessBitstreamsTest`,
`LosslessConversionTest`, `FolderGalleryBackTest`, `SiloPictureKeyTest`, `PreferencesRefusedTest`, more cases in
`SiloStepUpTest`, `SiloPlayerHooksTest`, `KeptSubtitlesTest`, `KeptSubtitlesPlayerTest`, `SettingsLinesTest` and
`SiloEdgesTest`; the gate's `FolderGalleryGate` (`tools/gate/Add-SecondHomeVideos.ps1` gives the second server its
Home videos); the fake Silo's `settings/values` routes.

| File | Change | Why |
|---|---|---|
| `core/player/.../Iec61937Output.kt` | `Iec61937OutputProvider` packs TrueHD or DTS-HD as IEC 61937 only when `HdmiSink.packs` finds it in the HDMI device's own list (TrueHD or MAT; DTS-HD or DTS-HD MA); otherwise Android's own output takes it, and the log says so; `packing` for the path line | The owner's "no sound": the onn's Dolby MS12 says TrueHD is direct, the TV takes no MAT, and the packed bursts played as silence |
| `core/player/.../AudioPath.kt` | `fileDecodedFrom` judges from the chosen track (`isChosenTrack`); the DTS family goes to FFmpeg first (`FFMPEG_FIRST`); `line` writes the audio path line | The switch followed whichever track started first; a platform DTS decoder may be a stub; one log line decides the next report |
| `core/player/.../GlacierPlayer.kt` | One "Audio path:" line per play (`logAudioPath`), `decodeCompressed` changes logged with their cause, `PlaybackSetup.capabilitiesReadAtMs`, the start's prediction packs only where HDMI lists it, `GuardedRenderersFactory.iec` | The same |
| `core/player/.../PlaybackCheck.kt` | `sinkVerdict`: a TrueHD sample packed for an HDMI device that does not list it fails; Media3's own bitstream that HDMI does not list gets a note | The check passed a silent TrueHD sample |
| `core/jellyfin/.../MediaCapabilityDetector.kt`, `DeviceCapabilities.kt` | `hdmiEncodings()` read live; `readAtMs` | The packing rule and the path line's capabilities age |
| `core/data/.../playback/PlaybackRepository.kt` | `forSettings`: E-AC-3 converts TrueHD and DTS-HD unless HDMI lists them (`LosslessBitstreams`) | E-AC-3 converted nothing wherever packing was possible |
| `app/src/nixie/res/values*/strings.xml` | `settings_hd_audio_sub` says the whole stream goes out only when the TV or receiver lists the format | The setting's line follows the rule |
| `core/data/.../settings/ServerPreferences.kt` | `PreferencesFailure`, `ServerPreferencesRepository.lastFailure` (a refusal or an unreachable server) | Settings told a refusal as "cannot be reached" |
| `app/.../settings/SettingsViewModel.kt`, `SettingsScreen.kt` | `serverRefused`; the language rows' line through `serverUnavailable` | The same |
| `app/.../library/FolderScreen.kt`, `LibraryScreen.kt` | The first Back's focus through `nixieFocusFirst` (the request's answer, not a throw) | Back did nothing in the folder gallery's row (Compose answers false, it does not throw) |
| `app/.../profiles/ProfilesScreen.kt` | The initial's state keyed by `SiloImages.pictureKey` | Silo signs a picture's URL anew at every answer: the initial flashed over it |
| `core/data/.../playback/StreamBudget.kt` | `withRoom` (one function) | A Silo step up only with 15 percent room |
| `app/.../player/PlayerViewModel.kt`, `detail/DetailViewModel.kt` | Kept subtitles through `ifKept` | "Use the subtitles of the last title" off: nothing kept is used or kept |

## TV 1.2, B6 B7 F5: the watchlist, holiday rows and See all on Silo (tv12-rows, 2026-12-08)

Desktop 1.12's watchlist row (B6) and seasonal rows (B7) and desktop 1.13's See all (F5) on the TV, Silo profiles
only; a Jellyfin profile's Home is as in 1.1. Nixie's own files: `core/data/.../nixie/tv/data/NixieHomeExtras.kt` (the
rows, Nixie's holiday windows on the TV's date, `NixieRowIds`, `withExtras`), `NixieSeeAll.kt` (a row's titles past
Home's, at most 200, through Home's own rules), `core/data/.../nixie/tv/silo/SiloRows.kt` (Silo's watchlist and Seasonal
Picks rows, read on for See all; the watchlist 100 a page and 3 pages at most; the seasonal picks read once a day for
each profile), `HomeStart.kt` (the extras read once both rows are in, each part failing on its own, and not when the
top bar's Home asks the two rows again),
`SavedHome.kt` (the extras saved with Home; a holiday row out of its window is dropped on the way in), `SiloHome.kt`
(whether Continue watching and Up next hold more than their 16; with no Continue watching section, at most 48 titles
read, 4 at once), `home/NixieHomeExtrasRows.kt` (the rows, `NixieTitleCard`, `NixieSeeAllCard`, `nixieExtraRows`),
`home/NixieHomeRows.kt` (`NixieKeepRowsFocus` keeps the watchlist's and holidays' rows and See all's cards too; a row
left with no card hands the focus to the next row's first card), `home/NixieRowsView.kt` (the rows' place: as tall as
Continue watching and Up next, a row at a time, back to the top when the focus leaves, each row back to its first card
on Back; the rows are one focus group, so Home's focus restorer is the group's own), `home/NixieHomePage.kt` (the
extras, See all, the hero on any card), `home/NixieSeeAllPage.kt` (`NixieSeeAllRoute`, its view model and page: "200+"
when cut off, the card's menu on holding OK, a title gone hands the focus to its neighbour),
`res/values*/nixie_tv12_rows_strings.xml`, Drive-in's `DriveInScreens.kt` (the "+" after a count on its tubes).
Tests `SiloRowsTest`, `NixieHomeExtrasTest`, `HomeExtraRowsTest` and `NixieSeeAllPageTest` (each in every theme),
`NixieRowsViewTest`, `ThemeShotsTest.homeExtras`, the opt-in `LiveSiloRowsTest` (QA server, read only). The TV fake's
`tv_native_more.py` answers the watchlist and a Christmas row with `NIXIE_TV_HOME_EXTRAS=1` (404 without, as before).

| File | Change | Why |
|---|---|---|
| `core/data/.../media/MediaModels.kt` | `HomeContent.nixieExtras` (defaulted) | Home's rows past Up next ride with its content |
| `core/data/.../media/HomeRepository.kt` | `nixieExtras(now)` (`HomeParts`): a Silo session's extras through `SiloRows`, none on Jellyfin (one-line hook) | B6, B7 |
| `core/data/.../media/HomeRepository.kt` | `nixieForYou(now)` (`HomeParts`, TV 1.5): a Silo session's For you rows through `SiloRows.forYou`, none on Jellyfin (one-line hook) | For you: an answer of its own, nothing on Home waits for it |
| `app/.../home/HomeViewModel.kt` | The page is saved once all but the For you rows is in (`nixieRestIn`), and again with them (`nixieSave`); `nixieAllIn`: the top bar's Home during a load asks for every part again, not the two rows only (TV 1.5) | A slow For you read holds back neither the saved page nor the watchlist, and an ended load loses no row |
| `app/.../home/HomeScreen.kt` | `hasCards` through `nixieHasCards` (the extras count); `extras`, `onOpenExtra` (`openDetails`) and `onSeeAll` (`NixieSeeAllRoute.of`; TV 1.5: a For you row's key and words with it) to the page; `nixieRowsView` (made here, to the page) and `rowsToStart()` beside the two rows' `scrollToItem(0)` (Back, the top bar's Home); `inExtraRow` to `NixieKeepRowsFocus` | The watchlist alone keeps Home from its empty page; OK opens a title; See all; every row back to its first card; the focus kept in every row |
| `app/.../navigation/GlacierNavHost.kt` | `composable<NixieSeeAllRoute>` (one line, two imports) | F5's page |

## TV 1.2, B8: Hide show on Silo (tv12-hide, 2026-12-08)

Desktop 1.12's "Hide show from Continue watching and Next up" on the TV, Silo profiles only (Silo's home dismissals).
Nixie's own files: `core/data/.../nixie/tv/data/ShowHides.kt` (every card of the show out of both rows, the Undo, a
failed hide that puts back only its own cards), `core/data/.../nixie/tv/silo/SiloHides.kt` (`PUT`/`DELETE
home/dismissals/{surface}/{id}`, the card's `progress_updated_at` noted from `SiloHome.rowCards`; `SiloHideServer`),
`home/NixieHomeRows.kt` (the menu's Hide show and its words, a wider sheet with it, `NixieUndoCard`'s `said`),
`home/NixieHomePage.kt` (`hidden`, `onUndoHide`: the Undo card in either row), `res/values*/nixie_tv12_hide_strings.xml`,
and `HomeStart.kt`'s `continueWatchingAnswered`/`upNextAnswered` (which row's own answer is in, so each row keeps the
stamp of the load that answered it). The hide and Undo requests run in a scope that outlives Home's view model
(`HomeViewModel.nixieHideCalls`), so a profile switch or Quit doesn't cancel an Undo shown working; a hide that never
reached Silo says nothing was sent (`HideFailure.NotSent`, as on desktop). Tests `ShowHidesTest`, `SiloHidesTest` (the fake `HomeSilo` takes dismissals as the contract has them), `HomeHideTest`,
`NixieHideMenuFitTest`, `HomeHideFocusTest` (the real HomeScreen: the focus after Hide show and Undo in either row, in every theme),
more cases in `NixieRemoveSheetTest` and two shots in `NixieHomeShotsTest`.

| File | Change | Why |
|---|---|---|
| `app/.../home/HomeViewModel.kt` | `nixieHides` (`ShowHides` over `SiloHideServer`), `nixieHideMenu` (`offered`, `confirm`: an inner class, so Glacier's class keeps its function count); Up next's own answer kept (`nixieUpNextAnswer`) and a stamp per row (`nixieContinueHidesAsked`, `nixieUpNextHidesAsked`), each moved only when that row's own answer lands (`NixieRowsLanded`), and both rows drawn through `nixieShown`; the page saved with no card of a show hidden now (`ShowHides.saved`); the hides' changes, Undo (a quiet reload), the launcher's rows and the toasts followed (`nixieFollowHides`, `nixieHideWords`) | Hide show: both rows at once, cards back in their places after a failure or an Undo, no request on Jellyfin. The review (2026-12-08): stamping both rows with every emission's load let a row carried over from the last answer (the 1 s grace, Continue watching in before Up next) drop an Undo's card or bring a hidden show or a removed card back (`HomeHideTest`); a page saved from an answer asked before a hide brought the show back on a cold start |
| `app/.../home/HomeScreen.kt` | `hidden` and `onUndoHide` to the page (Undo gives the card back the focus); the menu's `hideable` and `onHide`; a hide Silo didn't take gives its card the focus its Undo card had (`returned`); each of these through `nixieSwapFocus` (`NixieHomeFocus.kt`'s `requestFocusHeld`: asked once the card is drawn so, and again while the rows' restorer takes it away) | Desktop 1.12's lessons: the focus after Undo and after a failure. The emulator's Silo pass found Up next's Hide show leaving the focus on Continue watching's first card (OK played it): from the menu, the rows' restorer hands the focus there when the card it kept is gone (`HomeHideFocusTest`) |

## TV 1.2, checks (tv12-checks, 2026-12-08)

Queue 2's fix is in Nixie's own `SiloHome.kt` (a section cut at its own `item_limit` is read on); queue 5 adds a test.
The integration's two flaky image tests changed one Glacier file.

| File | Change | Why |
|---|---|---|
| `app/build.gradle.kts` | `testOptions.unitTests`: each test task's JVM gets `java.io.tmpdir` = the task's own temporary folder | Coil 3 keeps one disk cache per JVM under `java.io.tmpdir`, which was the user's temp folder: every worktree's app tests shared it at once, and one run could wipe or lock it under another, so `PosterOnceTest` and `SiloImageKeysTest`'s disk half failed on `wip/rel-tv-1.2` and passed alone. `SiloImageKeysTest` checks the cache is under the build folder |

## TV 1.2, integration items (tv12-int, 2026-12-08)

The TV 1.1.1 sound review's Minors 2, 4 and 5 with its two missing tests, and the Skip pill's parity with desktop
1.12.3. Nixie's own files: `app/.../nixie/tv/play/SkipHide.kt`'s `SkipClosed` (by title, kind and start; `clear`).
Tests `AudioPathWiringTest` (Media3's listener calls on a real player), `PreferencesFailureTest` (Jellyfin), more cases
in `AudioPathTest`, `SiloEdgesTest`, `SiloPlayOfferTest` and `SkipHideTest`.

| File | Change | Why |
|---|---|---|
| `core/player/.../AudioPath.kt` | `TitleAudio.channels` (defaulted); `decodeOtherStreams` takes the source's and HDMI's PCM channels (`losesChannels`, `BITSTREAM_CHANNELS`) | Minor 2: a decoded file forced a transcode's E-AC-3 to be decoded too, mixed down where HDMI takes fewer PCM channels |
| `core/player/.../GlacierPlayer.kt` | `setFileDecoded` passes the title's channels (else the input's) and the HDMI device's PCM channels; the log line says why decoding stayed off | The same |
| `app/.../player/PlayerViewModel.kt` | `titleAudio` passes the chosen track's channels; `SkipClosed` is asked and told with `itemId`, and `switchTo` clears it | Minor 2; desktop's rule: a hidden Skip pill stays hidden after a seek back into its segment |
| `core/data/.../settings/ServerPreferences.kt` | `PreferencesFailure.ofStatus` (502, 503, 504: not reached); Silo's and Jellyfin's HTTP failures go through it; a Jellyfin answer without the configuration is `Refused` | Minor 5: Silo's 502 read as a refusal; Jellyfin with no configuration said "cannot be reached" |
| `CHANGELOG.md` | 1.1.1's E-AC-3 line: on Silo only TrueHD is converted | Minor 4: `SiloPlayOffer` drops `truehd` only; Silo's codec list can't tell DTS-HD from its DTS core |

## TV 1.2, search: F6, the Collections page on Silo and the cold start's first frames (tv12-search, 2026-12-08)

F6 of "Nixie browsing with fewer clicks" (a title cost 15 to 35 presses on the keypad), and queues 1 and 3 from the
owner's box (the Collections page took 3.5 s from Silo at every open; the cold start's first frames skipped 30).
Nixie's own files: `app/.../nixie/tv/search/NixieSearchLaunch.kt`
(`SearchLaunches`, `NixieSearchIntent`, the `NixieSearchLaunch` hook beside the navigation), `res/xml/searchable.xml`,
and in Silo's files `SiloBrowse.readLocal`, `readBehind`, `relisted`/`relistedAs`/`sameList`, `ownCollections` and the
tabs read side by side (`TABS_AT_ONCE`), `HomeStart.rows`' `siloWork` (a Silo session's rows read, decoded and made
into cards on `Dispatchers.Default`), `app/.../nixie/tv/start/NixieFontWarmUp.kt`. After the review: the search key
is not taken on the players (film, trailer, Live TV: the page would end what plays) nor on the search page (the TV's
voice search stays), `SearchLaunches.left` when the hook leaves (a closed activity's waiting search goes), and an
intent Recents hands back (`FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY`) is no search; a kept Collections list shows at once
only while its pictures' signatures have 15 minutes to go (`SiloImages.runsOutAt`, `SiloBrowse.showable`; signed
with no end to read, 5 minutes after its read), else Silo is read first. Tests `NixieSearchLaunchTest`,
`SearchKeyboardKeyTest`, `SiloCollectionsAgainTest`, `HomeRowsOffMainTest`, `NixieFontWarmUpTest`; the gate's
`SearchGate` (and `Pages.search` reaching the field from the keyboard's key).

| File | Change | Why |
|---|---|---|
| `app/.../search/SearchScreen.kt` | The page opens on the system keyboard's key (`keyboardKey`); Back from the results and the closed keyboard come back to it | F6: OK, then type or speak on the TV's own keyboard |
| `app/.../MainActivity.kt` | The search intents go to `SearchLaunches` (onCreate, onNewIntent); `NixieSearchLaunch(navController)` beside `GlacierNavHost`; `onSearchRequested` opens Nixie's search while a profile is open, not on a player or the search page | F6: the TV's search intent and the remote's search key (a TV calls the assistant for an app without search) |
| `app/src/main/AndroidManifest.xml` | MainActivity takes `android.intent.action.SEARCH` and `com.google.android.gms.actions.SEARCH_ACTION`, with `android.app.searchable` | F6: the app declares a search intent |
| `app/.../library/LibraryViewModel.kt` | One line: `SiloBrowse.relistedAs` loads the page again in place (`refresh`) | A Silo list shown from what was kept, then read again behind it, shows what changed |
| `app/.../GlacierApplication.kt` | One line: `NixieFontWarmUp.start(this)` beside the accounts' read (not in the playback check's process) | Queue 3: Google Sans's four typefaces made off the main thread, not while the first frame lays out its text |

## TV 1.2.1: Continue watching on Silo matches Silo (tv121-cw, 2026-12-08)

Desktop 1.12.3's Blocker hotfix, for TV (a user's Continue watching was gone in Nixie but on Silo's own page). Silo's
default Next Up mode ("combined") puts the next episodes in its Continue Watching row; Nixie kept only the cards in
progress. In Nixie's own files: `SiloHome.rowCards` lists Silo's home rows at every read, picks Continue Watching by its
`title_key` (`CONTINUE_WATCHING_KEY`; with no keys, the first continue row of films and episodes), keeps every video
card in Silo's order with its `item_source`, and fills Up next only from Silo's own `next_up` row, never with a title or
show Continue watching shows; Settings' Up next rules (a year, shows watched again) apply only then. A home that lists
no Continue Watching row has none (the progress lists only for a server with no home sections). `facts` counts a card
under way (a resume point) or next as not watched, so a title watched again stays. One log line per row (`logRow`):
found or not, how many in progress and up next, how many left out and why. The launcher read up to 40 and kept 20 of
each kind in Silo's order (`eachKind`; gone, see below). `ContinueWatchingRules.isUnderWay`; `LivePatch` keeps a next episode in Continue
watching until it is watched; `SiloHides` hides a next episode in Continue watching on Silo's `next_up` surface
(desktop's rule). Silo's next_up cards never meet the watched filter, in either row: a show watched again may come with
its next episode marked watched and no resume point (desktop's hotfix review, a Major); `SiloHome.facts` counts them as
not watched, `LivePatch` drops one only once it becomes watched, and Remove is never offered on one. With no Next Up row
listed, an empty Up next said Silo lists next episodes in Continue watching (`NixieHomeExtras.nextInContinue`,
`HomeStart`, `SavedHome`; removed, see below). Tests in `SiloHomeTest`, `SiloHidesTest`, `SiloRowsTest`, `LivePatchTest`, `HomeHideTest`,
`WatchNextTest`, `ContinueSubtitleTest`; the fake `HomeSilo` lists title keys, Continue Listening and a separate Next Up
row.

Desktop 1.23.3 (Up next on a Silo profile whose Next Up mode is "combined") reverses part of this, in Nixie's own files
only (no Glacier file changes): with no `next_up` row listed, `SiloHome.rowCards` sends the Continue Watching row's
next episodes (no resume point) to Up next, each row with its own most, and keeps a `next_up` card with a resume point
in Continue watching; with Settings' shows watched again off, a next episode marked watched is left out of Up next in
either mode. The combined section is read on while either row has room, one page more at most for Home and the launcher
(`COMBINED_PAGES_MOST`; See all reads on), and a show with a title under way past Continue watching's most keeps its
next episode out of Up next. The launcher reads 20 and 20 (`eachKind` is gone), and `NixieHomeExtras.nextInContinue`, its line on an
empty Up next and its three strings are removed (a page saved with it is still read). Details in
[docs/SILO-NATIVE.md](docs/SILO-NATIVE.md).

| File | Change | Why |
|---|---|---|
| `app/.../channels/HomeChannels.kt` | Watch Next's engagement times from `WatchNextOrder.engagement` (Nixie's `WatchNextStore.kt`): a title with no time sits just behind the one before it | Silo's row mixes next episodes (no time) among the titles under way; the launcher sorts by that time, and they all fell to the end |
| `app/.../home/HomeViewModel.kt` | `nixieRemovable`: Remove only on a card under way (or watched); `nixieConfirmRemove` checks it | A next episode in Silo's row has no resume point to clear (desktop 1.12.3) |
| `app/.../home/HomeScreen.kt` | The menu's `removable` is `nixieRemovable`; `continueSubtitle` says "Next episode" (`nixie_next_episode_line`) for an episode not under way | The same; desktop 1.12.3's "Next episode", not time left, on a next episode in Continue watching |

## TV 1.2.0: one release of 1.1.1, 1.2.0 and 1.2.1, DTS at the first start, desktop 1.12.4 and 1.12.5 (tv121-cw, 2026-12-09)

The owner (2026-12-09): the three unsigned builds (1.1.1, 1.2.0, 1.2.1, never published) ship as one release, TV 1.2.0,
signed once. Its versionCode is the one the version gives (1020099): the installed 1.1.0's updater takes only an APK
whose versionCode is the one its release tag gives, and the 1.2.1 build (1020199) was never installed anywhere.

DTS at the first start: on the onn 4K Plus a DTS-HD 5.1 title started on the box's `c2.amlogic.audio.decoder.dtshd`,
which gave 2 of 6 channels; after a track switch FFmpeg took it with all 6. `FfmpegFirstSelector` (Nixie's, in
`core/player`) is the renderers' `MediaCodecSelector`: it lists no platform decoder for a format `AudioPath.platformMayDecode`
keeps from the box (the DTS family, `FFMPEG_FIRST`, whenever FFmpeg has the format), so Media3's track selector picks
FFmpeg's renderer at the first selection and after a switch alike. Renderer order and AC-3, E-AC-3 and TrueHD are as in
1.1.1; DTS sent whole is not decoded at all. The music player's renderers use it too. Tests `DtsFirstSelectionTest`
(Media3's real audio renderer and track selector over the box's decoders, faked) and a case in `AudioPathWiringTest`.
On the emulator the gate's `DtsFirstStartGate` plays the playback check's DTS 5.1 sample and wants its audio path line
on FFmpeg, and `PlayOnceGate` holds OK on the refusing fake's playing video (the main test server's titles point
nowhere; `Run-Gate.ps1` starts the fake for it too): one pause, then one play.

Desktop 1.12.4 and 1.12.5 (`docs/PARITY-1.12.md`): one press is one pause or play (Nixie's `play/PlayKeys.kt`, tests
`PlayOnceTest`), and a Watched or Favorite the server didn't take says why (Nixie's `detail/MarkFailed.kt`,
`nixie_tv120_strings.xml`, tests `MarkFailedTest`).

| File | Change | Why |
|---|---|---|
| `core/player/.../GlacierPlayer.kt` | `GuardedRenderersFactory` and `createAudio` set `FfmpegFirstSelector` as the media codec selector; the old inline check went | DTS to FFmpeg from the first selection on, in the video and the music player |
| `core/player/.../AudioPath.kt` | `line` names FFmpeg's decoder too ("ffmpeg ffmpegLavc62.28.103-dca") | The audio path line names the decoder that took the track, at the first start too |
| `app/.../player/PlayerScreen.kt` | `ignoreHeldOk()` on the player; OK's key repeats are eaten; the Play/Pause, Play and Pause keys act on their first press only, also with the info panel open, and go through `PlayKeys.pauses` (Play only plays, Pause only pauses); `togglePlay` names its source | Desktop 1.12.4: a held OK or Play/Pause paused and played again and again; an OK held from Play pressed the player |
| `app/.../player/PlayerOsd.kt` | `nixieOnSeekBarOk` (default: `onTogglePlay`) for OK on the seek bar | The pause/play log line names the seek bar |
| `app/.../player/PlayerViewModel.kt` | `nixiePlayPause(source, play)`: one log line per pause or play ("Pause asked by OK on the picture") | Desktop 1.12.4: the log says what paused or played; no title, no server |
| `app/.../detail/DetailViewModel.kt` | Favorite, Watched and a collection's Watched that fail send `MarkFailed.message` as the page's notice | Desktop 1.12.5: it went back without a word |

## TV 1.3: the accent colour (tv13-accent, with desktop 1.13, 2026-12-08)

Users asked to change the theme's colours (the owner: "simple, simple. Just change the color ... of the theme"). In
Nixie's own files: `NixieAccent` (`core/designsystem/.../NixieAccent.kt`) holds desktop 1.13's eight colours in its
order, each with its ink (black or white, whichever reads better, at least 4.5:1), a deep shade (up to a fifth darker
while the ink still reads) and a plate tint (away from the ink); `NixieContrast` the ratio. `NixieTheme` keeps a pick
per theme as snapshot state (`pickAccent`, `pickedAccent`) and gives themes `accent(own)`, `accentDeep(own)`,
`onAccent(own)`, `onAccentTint(own)` and `accentMark(own, ground, instead)` (a mark on a light ground: the pick where it
shows at 3:1). `themedFocusFrame` draws the glow in the picked accent (`FocusLook.outer` is the theme's accent; the
inner rule stays). The themes route their accent uses through `DriveInAccent`/`DriveInOnAccent`,
`CinematicAccent`/`CinematicOnAccent`/`CinematicChosenMark` (the chosen chip's underline on its plate, else white) and
`EditorialAccent`/`EditorialMarkOnPaper` (the chosen mark on a focused paper tab, else ink); decoration in pink
(Cinematic's horizon, the sunset rule) stays. Text in a picked accent (a focused card's title, the chosen swatch's
name, a rating) goes through `NixieTheme.accentText(own)` (`Color.asAccentText()` in Glacier's files,
`CinematicAccentText`): the swatch lightened on a dark page, or darkened on a light one, until it reads at 4.5:1 on
the page, the raised sheet and the glass cards (`NixieAccent.textOn`, `textGrounds`, `NixieContrast.readable`), as
desktop 1.13 does; fills, rings and bars keep the
exact swatch, and the themes' own text colour stays. `NixieThemes.chooseAccent` wears a pick at once and keeps it
on the device (prefs `nixie`, `accent.<theme>`);
`install` reads every theme's back. Strings `nixie_accent_*` and a new `nixie_settings_accent_theme` line (en, de, es).
Tests: `NixieAccentTest` (the list pinned, the ink, the deep shade, picks per theme) and `AccentColorTest` (the choices,
a pick per theme across a restart, the themes' own unchanged, every theme's text, labels, focus frame and marks with
every pick).

| File | Change | Why |
|---|---|---|
| `core/designsystem/.../GlacierTokens.kt` | `Accent.main/deep` read the pick first; `GlacierColors.OnAccent`, `OnAccentTint` | A pick recolours everything Glacier draws in the accent; text on it stays readable |
| `core/designsystem/.../GlacierTheme.kt` | `onPrimary`/`onSecondary` are `GlacierColors.OnAccent` | The same, for Material's own text on the accent |
| `core/designsystem/.../ActionButton.kt`, `Controls.kt` (`PillButton`, `KeyCap`), `OptionsPanel.kt`, `ToggleChip.kt` | Text and icons on an accent fill in `GlacierColors.OnAccent` (was `Void`); a badge's plate on the accent in `OnAccentTint`; `PillButton`'s tag swaps `OnAccent` and the accent | Black or white for 4.5:1 on a picked accent; `Void` (near black) reads 3.6:1 on Blue and Violet |
| `app/.../detail/DetailComponents.kt`, `DetailScreen.kt`, `library/FolderScreen.kt`, `LibraryScreen.kt`, `PhotoScreen.kt`, `SortControls.kt`, `livetv/LiveTvComponents.kt`, `LiveTvGuide.kt`, `LiveTvPlayerScreen.kt`, `music/MusicPlayerScreen.kt`, `navigation/TopNav.kt`, `player/PlayerOsd.kt`, `PlayerPrompts.kt`, `settings/SettingsControls.kt`, `setup/SetupComponents.kt`, `trailer/TrailerScreen.kt`, `ui/Cards.kt`, `ui/FilterChip.kt`, `update/UpdateUi.kt` | The same: `Void` on an accent fill becomes `GlacierColors.OnAccent` (`OnAccentTint` for a plate), each marked `// Nixie:`; `FilterChip`'s hold mark takes the label's colour | The same. On a merge, a new `Void` on an accent fill upstream wants the same swap |
| `app/.../settings/SettingsScreen.kt` | In a theme with its own accent, the Accent color row is Nixie's: "Theme's own" and the eight, kept per theme (`NixieThemes.chooseAccent`); Glacier's own look keeps Glacier's nine | The setting |
| `app/.../detail/CollectionDetail.kt`, `DetailComponents.kt`, `DetailScreen.kt`, `PersonScreen.kt`, `diagnostics/LogShareScreen.kt`, `PlaybackCheckScreen.kt`, `home/LiveTvCards.kt`, `Spotlight.kt`, `library/FolderScreen.kt`, `livetv/LiveTvGuide.kt`, `LiveTvInfo.kt`, `LiveTvPlayerScreen.kt`, `LiveTvScreen.kt`, `music/MiniPlayer.kt`, `MusicInfo.kt`, `MusicPlayerScreen.kt`, `RadioPlayer.kt`, `SongRow.kt`, `parental/PinGate.kt`, `player/PlaybackFailure.kt`, `PlayerOsd.kt`, `PlayerOverlays.kt`, `PlayerPrompts.kt`, `profiles/ProfilesScreen.kt`, `seerr/SeerrScreen.kt`, `settings/SettingsControls.kt`, `SettingsCopies.kt`, `setup/ServerListScreen.kt`, `trailer/TrailerScreen.kt`, `ui/Cards.kt`, `ui/Facts.kt`, `update/UpdateUi.kt` | Text drawn in the accent (and an icon in a row with it, as the rating's star) takes `.asAccentText()`, each marked `// Nixie:` | Blue and Violet read 3.6 to 3.8:1 as text on the dark pages; lightened, 4.5:1. On a merge, new text in `LocalAccent`'s colour upstream wants the same call |
| `app/.../settings/SettingsControls.kt` (`SwatchPicker`) | The hex line under each swatch ("#3e63dd") is gone; names only | Asked for 2026-12-08: names only |

## TV 1.3: Nixie's color, the logo, and every theme's pink follows the accent (tv13-colors, with desktop 1.13-1.14.2, 2026-12-10)

Desktop 1.13's brand ("3 plus 4") and 1.14.2 (the owner on Editorial with Nixie: "the pink top bar is still there").
In Nixie's own files: `NixieAccent.Nixie` (#FF801C, the logo's glow) is first and the default (`NixieAccent.Default`);
it took Orange's place. The picker's order is desktop's: Nixie, "Theme's own", Red, Amber, Green, Teal, Blue, Violet,
Pink (`NixieThemes.accentChoices`). `NixieTheme` keeps a choice per theme, null for "Theme's own"; a theme with none
wears Nixie, Glacier's look none (`pickedAccent`, `forgetAccents`). The device keeps desktop's ids (`accent.<theme>`:
a swatch's name or `ThemeOwn`; `NixieAccent.fromSaved` reads a retired `Orange` and any unknown word as Nixie).
`accentMark` deepens a pick that does not show on a light ground (paper) until it does, the hue kept, as desktop's light
side, instead of falling back to ink. `NixieTheme.inAccentHue(own)` puts a color in the accent worn's hue at its own
luminance (`NixieAccent.inHue`, which is the palette work's `NixieHue.inHue`, desktop's AccentHue; `NixieAccentHue`
keeps only the OKLCH measures the tube's glow and the tests use). The themes' palettes draw their accent-hue decoration through it (`hued(argb)` getters:
Drive-in's bulbs, rims, hairlines, kickers and rating; Cinematic's kickers, horizon, stage spill and the seek bar's
segments; Editorial's sunset rule, kickers, numbers, arc and print tone); top-level arrays of those colors became
getters. Left, each with why (`ThemeAccentHueTest`): the accent itself, the grounds (they follow the palette), the sign-in
pictures (Cinematic's dusk, the filmstrip) and the readouts' tube. The logo: the launcher
icon and banner come from desktop's `tools/icons/make_tv.py` (warm charcoal plate, `PLATE_TOP`/`PLATE_BOTTOM`);
`NixieMark` draws the tube on that plate (`NixiePlate`) with the glow on it, and the mark and the loading tube glow in
the accent worn (`NixieTubeInk.glowingIn(NixieTheme.tubeGlow)`, desktop's TubeTint); under "Theme's own" the tube
keeps Nixie's own glow (#FF801C, the logo's), not the theme's pink (review, 2026-12-10). Strings `nixie_accent_nixie` replace `nixie_accent_orange` (en, de, es). Tests: `NixieBrandColorTest`
(designsystem), `ThemeAccentHueTest` and the updated `AccentColorTest`, `NixieAccentTest`, `ThemeContrastTest` (app).

| File | Change | Why |
|---|---|---|
| `core/designsystem/.../Mark.kt` | No new change: `GlacierMark` and `SpinningDiamond` still call `NixieMark`/`NixieSpinner`, which now draw the plate and the accent's glow | The logo on its plate everywhere Glacier shows its diamond (sign-in, profiles, Coming soon) |
| `app/src/nixie/res/mipmap-*/ic_launcher_foreground.png`, `drawable/ic_launcher_background.xml`, `drawable-xhdpi/nixie_banner.png` | Regenerated by desktop's `make_tv.py` (warm charcoal plate); the two wrappers' comments say so | Desktop 1.13's logo |

## TV 1.3: theme palettes, and Drive-in's scene in the accent (tv13-palette, with desktop 1.14 and 1.14.3, 2026-12-10)

Desktop 1.14's palettes (the owner, 2026-12-09: "we should have different theme color variations"), ported with their
data: `core/designsystem/.../NixiePalettes.kt` holds `OkLab`, `Rgb`, `PaletteTone` (desktop's `PaletteTone.Map` as it
is: the palette's hue, its chroma scale and cap, the same relative luminance, neutrals under OKLCH chroma 0.004 left
alone, the dark lift in full up to Y 0.03 and none from 0.12, the light lift none up to 0.60 and in full from 0.80, the
light side's pale hue and chroma from 0.70), `ThemePalette`, `ThemePaletteSet` and `ThemePalettes` (the 16 palettes,
desktop's ids, names, sentences and tones; Classic's kept for one list in both apps, TV has no Classic). `NixieTheme`
keeps a palette per theme as snapshot state (`pickPalette`, `pickedPalette`), and `NixieTheme.tokens` is the theme's
tokens with the page, sheet, glass, borders, text and ground mapped through the pick (the accent, the focus frame and
the shapes as they are), so everything Glacier draws from `GlacierColors` follows, and the accent's text
(`NixieAccent.textOn`) is built against the palette's grounds. In the themes, `DriveInPalette`, `CinematicPalette` and
`EditorialPalette` read their grounds, tiles, boards, plates, scrims, rules and text through the pick (`Own` keeps the
theme's own for the tokens); the accent, the decoration (the sunset, neon, kickers, numerals, the nixie orange, peach,
paper white), the film strip, pictures and the player keep their colors (the player's slots read `Own`, as desktop's
player). Cinematic's dusk still (sky, ground, hills, road, cactus, vignette) takes the palette too; its sun, glow and
sparkles stay. Drive-in's drawn scene (desktop 1.14.3, the owner: "Drive-in's background should change too"): its lot,
page night, left shade and foot take the palette, and with an accent picked (not "Theme's own") the sky, the hills, the
lot, the shade, the horizon's glow, the screen's frame, posts and lit edge, the sky bar, the sun, the stars and the
projector's beam move into the accent's hue at the lightness they have (`PaletteTone.inHue`, desktop's `AccentHue.Map`;
`NixieHue` caches it), so no pink is left and the sun stays the brightest in the sky (desktop 1.14.3 at ad7e5c4e).
`NixieThemes.choosePalette` keeps a pick as `Palette<theme>` = the palette's id (desktop's key)
in prefs `nixie`; nothing kept, an id the theme doesn't have, or a value that is not text is the theme's own, and
reading never writes. Strings `nixie_settings_palette`, `nixie_settings_palette_sub`, `nixie_palette_*` (en, de, es).
Tests: `ThemePalettesTest` (core: the 16 pinned, every chip and 144 mapped colors byte for byte as desktop computes
them, the tone's rules, the black palettes, Charcoal near the logo's plate, the pick per theme), `DriveInSceneColorsTest`
(the scene in the accent's hue at the palette's lightness in every palette, the sun brightest under every accent, and
a scan of DriveInScene.kt: every color literal or Drive-in color inside `inAccentHue`/`sceneGround`, its allow-list
empty), `PaletteTest` (app:
the choices and names, a pick per theme across a restart, unknown ids and bad values, the D-pad moving without picking
and OK picking, text at 4.5:1 in every theme, palette and accent, the accent and focus frame kept).

| File | Change | Why |
|---|---|---|
| `app/.../settings/SettingsScreen.kt` | Settings › Appearance gets a Palette row under Theme and above Accent color: the theme's four (`ThemePalettes.of`), chips of the page's ground with a surface on it, the theme's own first; a pick is worn at once and kept per theme (`NixieThemes.choosePalette`); none for Glacier's own look. The group's rows are `listOfNotNull` | The setting |
| `app/.../settings/SettingsControls.kt` | `Swatch` takes an optional `inset`; with one, `SwatchPicker` draws a palette's chip (`PaletteChip`: a 112 dp rounded square, the ground with the surface inset, the chosen one ringed in the accent) in place of the gradient swatch | Desktop 1.14's chips: rounded squares, not pills, with the name under each |

### The two merged (2026-12-10)

tv13-palette merged into tv13-colors: Nixie stays the default and first of nine; palettes and the accent combine
(`NixieTheme.tokens` is the palette's, so `accentText` is built against the palette's grounds); Drive-in's scene
follows the accent as tv13-palette draws it (`DriveInPalette.inAccentHue`, `sceneGround`), and Drive-in's rims,
hairlines, bulbs and kickers as tv13-colors does (`hued`; the boards' rim and hairline in the palette first, then the
accent's hue). One hue map for both (`NixieHue.inHue`). `NixieThemes.fromIntent` takes `--es nixie.palette <id>` in
debug builds beside `nixie.accent`. `ThemeAccentHueTest` covers every theme's code, Drive-in's scene included
(`DriveInScene.kt` is no longer left); `DriveInSceneColorsTest` keeps the scene's own checks.


## TV 1.4: the speed pass (tv14-speed, 2026-12-12)

| File | Change | Why |
|---|---|---|
| `app/.../navigation/GlacierNavHost.kt` | `NixieStallWatch(navController)` before the `NavHost` (Nixie's `timing/NixieStallLog.kt`): the window's frames per screen, from FrameMetrics on a thread of its own; a line at Info for a frame of 100 ms or more and a summary per screen (frames over 33, 50 and 200 ms, the worst), named by the route's kind only | The box's own stats showed slow frames, but release builds logged nothing that said where |
| `app/.../GlacierApplication.kt` | The image loader's memory cache is sized by the device's RAM (`NixieImageMemory.cache`: a tenth of the heap class, at most 32 MB, on a box with 2.5 GB or less); `onTrimMemory` lets pictures go (`NixieImageMemory.trim`: a quarter kept when hidden, none in the background list) | Coil's fifth of the large heap was about 77 MB on the onn 4K Plus (1.9 GB, 428 MB free) |
| `app/.../ui/Backdrop.kt` (`KenBurns`) | Without live glass (`VisualCapabilities.ambientStepMs` above 0: the Fake and Flat tiers) the zoom moves every 125 ms (`NixieAmbient.steps`, a snap each step) instead of every frame | The 22-second zoom moves about 3 px a second, yet redrew the whole screen 60 times a second on Home and the item pages: on the gate's 2 GB emulator, Home left alone drew 967 frames in 15 s with 1.3.0 and 128 with this |
| `core/designsystem/.../GlacierBackground.kt` | A theme's page ground is drawn by Nixie's `NixieStillGround` (a child in an offscreen layer, `NixieStill.kt`) instead of in the Box's `drawBehind`; Glacier's own ground is unchanged | The layer is drawn once and reused until the ground changes, so a card taking the focus no longer repaints the full-screen gradients (Drive-in's hero scene and lot use the same `nixieStill`) |
| `core/data/.../media/DetailModels.kt` (`Trickplay`) | `signed`, default false | TV 1.4: Silo's seek-preview tiles are signed addresses; the player fetches them with none of the play's headers |
| `core/data/.../playback/PlaybackRepository.kt` | `siloTrickplay(itemId, versionId)`: Silo's own seek previews through `nixieSilo.trickplay`; null on Jellyfin | TV 1.4: Silo's mapper has no previews (`trickplay = null`), so the bar showed only the time; desktop reads `watch/{id}/trickplay` |
| `app/.../player/PlayerViewModel.kt` | `loadExtras` reads Silo's seek previews behind the first frame and puts them in the details' `trickplay` | TV 1.4: as above |
| `app/.../player/PlayerOsd.kt` | The preview picture is fetched with no headers when its tiles are signed | TV 1.4: as above |
| `app/.../home/HomeViewModel.kt` | `nixieApply` leaves out a removal's own echo that comes after its Undo (`ContinueWatchingRemovals.isLateEcho`) | TV 1.4.2: Jellyfin sends changes about 0.75 s late; the late "position 0" took the card just put back out of the row until the next answer (the gate, 2026-12-22) |
| `app/.../home/HomeScreen.kt` | Remove's Undo gives its card the focus through `nixieSwapFocus`, as Hide show's does, and `ready` counts Remove's Undo cards; the hand-over that asked once (`rememberFocusHandoff`) is gone | TV 1.5.0: an ask before the swap was taken by the Undo card, the title put back never got the focus |
| `app/.../library/LibraryScreen.kt` | Until the first title (or a key) has taken the focus (`nixieArrived`), and with the focus anywhere but the toolbar or the bar, Back goes to the bar; `nixieBar` takes the place of Glacier's `inContent`; on the bar the loader lets Left, Right and OK through (`NixieBarKeys`), and a folder that loads then leaves the focus there | TV 1.5.0: while the titles load the focus is on the page as a whole, then for a frame or two on the bar; Back then went to Home (the gate, 1.4.1 too) |
| `core/data/.../media/HomeRepository.kt` | `nixieForYouOld()`, `nixieForYouAgain(now)`: a Silo session's For you rows ranked anew (one-line hooks to `SiloForYouPlaces.old` and `SiloRows.forYouAgain`) | TV 1.5.0: a box in standby keeps Nixie running, so the ranking could be days old |
| `app/.../home/HomeViewModel.kt` | `nixieAwake` (once a wake: an old For you ranking is made anew and shown in one step; `nixieDue`: started again after a load that ended it), `nixieLeft`, `HomeState.nixieRankedAgain` | TV 1.5.0: as above |
| `app/.../home/HomeScreen.kt` | `NixieHomeWake` and `NixieRankedAgain` (Nixie's `home/NixieHomeWake.kt`) | TV 1.5.0: a wake to Home, never while a row past Up next has the focus; the rows start at their first card then |
| `app/.../library/FolderScreen.kt` | The same for Photos & Videos' top folder (`nixieArrived`, `nixieBar`, `NixieBarKeys`): before a card or the toolbar has had the focus, Back goes to the bar, and the folder that comes in leaves it there | TV 1.5.0: Back while the page loads went to Home |


## The episode trail: from an episode to its season and its show (tv-episode-trail, 2026-12-24)

With desktop 1.7's item trail (`ItemTrail.cs`). Nixie's own: `detail/EpisodeTrail.kt` (the two steps and their
routes, from what the episode carries), `detail/EpisodeTrailLine.kt` (the line over an episode's title), the landing
in `detail/CardReturn.kt`, the two entries in the card's menu (`home/NixieHomeRows.kt`, `home/NixieSeeAllPage.kt`).

| File | Change | Why |
|---|---|---|
| `app/.../navigation/Routes.kt` (`DetailRoute`) | `nixieSeason` (a season's number) and `nixieEpisodeId` (an episode's id), both null by default | A show opened from an episode's season: TV has no season page, so the show's page opens on that season (by its number when the id is not known: a card carries none, a Silo show's season ids are its own) and lands on the episode's card |
| `app/.../detail/DetailViewModel.kt` | `nixieLanding` read from the route; `loadSeries` takes the season by its number after its id (`nixieLanding.seasonOf`) and gives the row the episode to land on (of two seasons with one number, the one that holds the episode: `nixieEpisodesOf`); `nixieGoToShow` opens the trail's show route (`EpisodeTrail.of`); `nixieOpenTrail`, `nixieLandOn` | As above; "Go to show" and the show crumb open the same page |
| `app/.../detail/DetailScreen.kt` | `EpisodeDetail`: `EpisodeTrailLine` in place of the plain `Crumb` when the episode has a step up, and Up from the buttons goes to it (`upTo`); `MediaDetail`: `rememberCardReturn(landOn = viewModel.nixieLandOn)`. Glacier's `Crumb(...)` lines are as they were, behind a one-line `if` (`@Suppress("MultiLineIfElse")` on `EpisodeDetail`) | The show and the season one press each, one Up from Play; the season's page lands on the episode |
| `app/.../home/HomeViewModel.kt`, `HomeScreen.kt` | `nixieMenuGo(route)` closes the card's menu and opens the route; passed to `NixieRemoveSheetHost` as `onGo` | "Go to season" and "Go to show" in an episode's card menu |

## Text clear of pictures, the first focus, the card's menu (a walk on a TV, 2026-12-24)

Nixie's own: the season's chip as a landing in `detail/CardReturn.kt` (`NIXIE_LAND_ON_SEASON`), two theme slots (`ItemSlots.textEnd`,
`ItemSlots.episodeBackdrop`) and the tag of a picture a theme sets apart (`NIXIE_SET_APART_PICTURE_TAG`),
`NixieCounter` in `NixieTubes.kt`, the card menu's heading and its one line in `home/NixieHomeRows.kt`.

| File | Change | Why |
|---|---|---|
| `app/.../detail/DetailScreen.kt` (`MediaDetail`) | The header's column ends at `NixieTheme.slots.item.textEnd` when the theme gives one, and a film's track chips then get a row of their own under the buttons (`TrackChips(divider = false)`); `SeasonChips(landing, landSeason, end)` (the season row scrolls inside the same width) | Drive-in stands its picture at the right: a long title, the overview, the buttons and a long row of seasons ran under it. A show opened from an episode's show crumb lands on that season's chip |
| `app/.../detail/DetailScreen.kt` (`EpisodeDetail`) | `ScrollingBackdrop(episode = true)` | An episode's text takes the page's width beside its still: a theme draws that page's backdrop without a picture set apart (`episodeBackdrop`) |
| `app/.../detail/DetailScreen.kt` (`PlayButtons`, `SeasonChips`, `TrackChips`) | `PlayButtons` works its label out under `key(PLAY_LABEL_KEY)` before `ActionButton`; `SeasonChips` marks the landing season's chip with `cardReturn`; `TrackChips` measures with `nixieChipWidths` and places only the chips that fit (`nixieHasTrackChips`, `MIN_CHIP`) | Without a group of its own, the label's words coming from another branch (the next episode or the progress arriving after the page) took the Play button out and drew it anew, and the focus it held went to Favorite, or on an episode's page to the show's crumb; the landing as above; two track chips stood as empty boxes when the row had no room left |
| `app/.../detail/DetailViewModel.kt` | `nixieLandOn` is the season's landing key when the route names a season and no episode; `nixieLandSeason` | The show crumb's landing |
| `app/.../ui/Backdrop.kt` (`DetailBackdrop`) | `episode` parameter: `slots.item.episodeBackdrop`, else `backdrop` | As above |

## One accent shape, the first-focus rule, one episode code, pictures whole (a second walk on a TV, 2026-12-24, TV 1.4.2)

Nixie's own: `designsystem/NixiePrimaryRest.kt` (`NixiePrimary`, the token `NixieTokens.primaryRestWash`),
`designsystem/NixiePictureRoom.kt` (`LocalNixieHeroRoom`, `NixiePictureMark`, the slot `ItemSlots.pictureAt`), the one
episode code in `play/PlayLabelText.kt` (`episodeCodeText(season, episode)`), the trail's mark in
`detail/EpisodeTrailLine.kt` (`trailHintFrom`, `EpisodeTrailTags.HINT`), and the fit of Drive-in's outdoor screen and
Editorial's plate into Home's room over the rows (`DriveInScene.kt`, `EditorialSlots.kt`, `home/NixieHomePage.kt`).
Checks: `FirstFocusGate`, `TextFitGate` (the mark, Home's picture over the first row), `TextOverPicturesTest`,
`PrimaryRestTest`, `EpisodeCodeFormTest`, `EpisodeTrailScreenTest`.

| File | Change | Why |
|---|---|---|
| `core/designsystem/.../ActionButton.kt`, `core/designsystem/.../Controls.kt` (`PillButton`) | A primary button that does not have the focus takes its fill, rule (color and width: `PrimaryRestLook.rule`, 4 dp, passed to `focusFrame` as `borderWidth`) and words from `NixiePrimary.rest(accent)` when the theme gives a wash (`primaryRestWash`); the pill's badge follows. Glacier's own look (no wash) keeps its accent-deep fill | Play stayed filled in the accent while the focus was on a chip or a card, so a page showed two accent shapes and the eye could not tell which one OK would press. The focus is the only shape filled with the accent. The wash (0.42 in each theme) is well over a turned-on button's 0.26 and the rule twice as wide, so a resting Play is not taken for Favorite or Watched turned on |
| `app/.../player/PlayerOsd.kt` (`LabelButton`), `app/.../player/PlayerPrompts.kt` (`CardButton`) | The same for the player's "Play movie" and the cards' main choice | As above: the two other buttons that were filled at rest |
| `app/.../detail/PersonScreen.kt` | The page's first focus (`favoriteFocus`) is on "Search library", with or without a person id; Favorite no longer holds it | The first-focus rule: no page opens on a control that changes something. A person's page opened on Favorite |
| `app/.../detail/CollectionDetail.kt` | Favorite never holds the first focus: with nothing to play, the first title's card takes it once the titles are in (`nixieFirstCard`, `requestFocusWhenReady`), and none is given before | As above: a collection with nothing to play, and any collection while its titles loaded, opened on Favorite |
| `app/.../ui/MediaFormat.kt` (`episodeText`), `app/.../detail/CollectionDetail.kt`, `app/.../favorites/FavoritesScreen.kt`, `app/.../home/HomeScreen.kt` (`continueSubtitle`) | `episodeCodeText(season, episode)` in place of `R.string.episode_short` | An episode's place was written three ways ("S3 E4 · 5 min left", "S1 · E4 · title", "S3 E4"). One form, the one the released app used most: "S3 E4" (German "S3 F4", Spanish "T3 E4"). Glacier's string stays in its file, unread |
| `app/.../detail/DetailScreen.kt` (`EpisodeDetail`) | `.trailHintFrom(nixieTrailFocus)` on the button row | Nothing on screen said that Up from Play leads to the trail: while a button has the focus the line shows a small chevron up at its end (no words; its room is always kept) |
| `app/.../detail/DetailScreen.kt` (`MediaDetail`) | `NixiePictureMark(MEDIA_BACKDROP, ...)` after the list, moved with the backdrop's scroll | The page's list lies over its backdrop, so a device leaves the theme's picture set apart out of what it reports and the gate could not hold the page's text clear of it. The mark is a node with a tag alone, at the picture's place (`ItemSlots.pictureAt`): it draws nothing and takes no key |
| `core/data/.../playback/PlaybackRepository.kt` | Subtitles are mapped by Nixie's `SubtitleDeliveries` (a picture subtitle the server would send as a file is `BurnIn`, with no address); `openNow(burnAll)`: when the subtitle that shows is such a file, the server is asked once more with a profile that only burns subtitles in (`SubtitleBurnIn.Always`); `PlaybackSource.subtitleNotShown`; `nixieOpen` plays without the subtitle when Silo answers `subtitle_burn_in_source_unsupported`; one log line per play with the subtitles' kinds and deliveries | TV 1.5.2: 1.5.0 no longer side-loaded picture subtitles (PGS, VobSub, DVB) but still listed them as files, so picking one showed nothing and said nothing |
| `app/.../player/PlayerViewModel.kt` | `open` says "These subtitles can't be shown on this TV yet" when the source is `subtitleNotShown`, and leaves the show's kept tracks as they were | TV 1.5.2: as above |
| `core/player/.../SideloadFormat.kt`, `core/log` | What counts as a picture subtitle is Nixie's `PictureSubtitles` (`core/log`, the one module the player and the data layer share) | TV 1.5.2: one rule for the player and for both servers' answers |
| `core/data/.../playback/PlaybackRepository.kt` | `PlaybackSource.nixieFileSubtitles` (every subtitle stream inside the played file, in stream order), which `subtitleOrdinal` counts in when set; `nixieOpen`: a Silo plan that shows a picture subtitle as a separate file is asked once more on the same session (`SiloPlayback.burnedIn`, a `track_change` with an offer of `SubtitleBurnIn.PictureFormats`), and any refusal of that ask ends as `subtitle_burn_in_source_unsupported` does | TV 1.5.3: on a real Silo the original file played and its own picture subtitle, listed as a sidecar (plan mode `render`), was said to be unshowable at the start. It is now read from the file (`SiloPlaySources`), where Silo sends embedded text streams as files, so the embedded ones of `subtitles` are no longer every stream of the file |
| `core/data/.../playback/PlaybackRepository.kt` | `PlaybackSource.nixieFilePictures` (the picture subtitles the player looks for in the played file); `nixieOpen`: an open after the player found no such track (`burnsPictures`) offers no picture subtitles, any failure of a burn-in ask starts the title without the subtitle, and a burn-in answer with no subtitle counts as not shown (`nixieBurnAnswer`) | TV 1.5.3 (review M1, M2): nothing rests on what the server says of a subtitle's source, and the extra ask can never end a play |
| `app/.../player/FrameRateMatch.kt` | `MatchFrameRate` hands over to `NixieFrameRate.matches` (`DisplayModeHold`): the video's picture mode is kept for 12 s after the player closes, a next video that fits it changes nothing, one that needs another mode switches straight to it; the TV's own mode comes back when nothing follows, when the app leaves the screen and when the setting changes | TV 1.5.3: Glacier gave the mode back the moment the player left, so every exit was a black screen and the next episode's start another |
| `app/.../settings/SettingsScreen.kt` | Switching Match frame rate calls `NixieFrameRate.settingChanged` | TV 1.5.3: a mode held after a video goes back at once |
| `app/.../player/PlayerViewModel.kt` | `applyTracks`: a picture subtitle that is a stream of the played file goes through `nixieFilePicture` (`FilePictureSubtitles`: matched to the player's picture tracks; a track the player does not list is asked for as a burn-in through `SiloPlayback.burnPictures` and a reopen, or said) | TV 1.5.3: the file's own PGS is what should show; counting every embedded stream would pick the wrong track where the player lists other text tracks than the server |
| `core/data/.../playback/PlaybackRepository.kt` | `nixiePictures` (`PictureAsks`): a show's kept picture subtitle that only a burn-in showed is asked for as one from the start at the next episode, one the server refused is not asked for as a burn-in again; `openNow(measured)`: an open made inside another shares its link measurement; `nixieSubtitleRefused` | TV 1.5.4: every next episode asked twice, and the second ask measured the link a second time beside the first |
| `app/.../player/PlayerViewModel.kt` | `open` tells `PictureAsks` what it asks for; `nixieFilePicture` waits for a later track list before the subtitle counts as not in the file (`nixieFileWait`), and keeps a pick only once it is found; a subtitle that can't be shown is off in the menu | TV 1.5.4: a first track list without subtitle tracks started the burn-in ask too early |
| `app/.../livetv/LiveTvPlayerScreen.kt`, `app/.../trailer/TrailerScreen.kt`, `app/.../music/MusicController.kt` | Give a picture mode held after a film back as they start (`NixieFrameRate.GivesBack`, `giveBack`) | TV 1.5.4: the 12 s ran out in the middle of them, a black screen while they played |

## Made by Nixie on the Collections page (Silo)

Nixie's own: `silo/SiloMade.kt` (the day's lineup and each collection's titles), `silo/SiloMadeCatalog.kt` (the
categories as Silo's rules), `library/NixieMadeText.kt` with `nixie_made_strings.xml` (their names), the tab in
`library/NixieCollectionsPage.kt`, the branches in `silo/SiloBrowse.kt` and `silo/SiloDetails.kt`. Checks: `SiloMadeTest`,
`CollectionsEntryTest`.

| File | Change | Why |
|---|---|---|
| `core/data/.../media/LibraryRepository.kt` | `LibraryScope.NixieMade`; `LibraryQuery.nixieMade`, and with it no filters (`filterable`), no sort (`listedByName`) and no A–Z rail (`railed`) | The tab lists in Nixie's own order. Only a Silo profile has the tab, so nothing asks a Jellyfin server for it |
| `app/.../library/LibraryViewModel.kt` | `LibraryState.nixieMade` (the profile is on Silo), passed to `NixieCollectionsPage.scopes` | The Collections page's second tab |
| `app/.../library/LibraryScreen.kt` | The tab's label, its count in collections, and its own words when nothing was made | The same |
| `app/.../detail/CollectionDetail.kt` | For one of these (`SiloMade.isMade`): the chip says Made by Nixie, no Favorite, no mark-all, no "chronological" over the titles | It is Nixie's list, not the server's: the server has nothing to mark a favorite, and its order is by what is left to watch and rating |
| `app/.../GlacierApplication.kt` | `NixieMadeText.install(this)` (one line) | The data layer has no strings: the app gives it the names, in the app's language when one is made |

### TV 1.5.4: the desktop's 1.23.8 to 1.23.11 fixes the TV needed

Nixie's own: `library/NixieLibraryPauses.kt` (the wait for a pause the server asks for, why a list stopped, their words and
the notice over the grid), `res/values*/nixie_tv154_strings.xml`. Tests: `LibraryPausesTest`, `LibraryRestFocusTest`,
`HomeKeptRowsTest`, `SiloCollectionsFailedTest`, `MarkFailedTest`.

| File | Change | Why |
|---|---|---|
| `app/.../library/LibraryViewModel.kt` | `LibraryState.nixieStop` and `nixieWaitUntil`; every page goes through `NixieLibraryPauses.page`; `retry()` with titles loaded goes on from the last one | A pause over 10 s stopped a big list, and Try again started it from the top |
| `app/.../library/LibraryScreen.kt` | The error says why (`nixieStopWords`), its button is "Load the rest" with titles there and leaves the focus on the last one (`nixieRest`); the loader and `NixieLibraryNotice` say how long the list waits | The page never said why it stopped |
| `app/.../detail/DetailViewModel.kt`, `CollectionDetail.kt`, `core/data/.../media/DetailRepository.kt` (`nixieOnSilo`) | No Favorite on a Silo collection (`nixieCollectionHeart`); a collection's Watched that failed puts its titles back before they are read again | Silo keeps no favorite for a collection, so it always failed as "couldn't reach the server"; the titles stayed marked when the read after it failed too |
| `app/.../home/HomeViewModel.kt`, `HomeScreen.kt` | `HomeState.nixieUnread`: a row whose read failed with nothing known of it says so, and is kept as unread (`SavedHomePage.upNextKnown`); `nixieKeepShown` saves the page after a removal, a hide or their Undo | A failed row was shown and kept as an empty one; a removed card was back on the next start until the server answered |

### TV 1.5.5: the desktop's 1.24.1 fixes the TV needed

Back from the player puts a title's page on Play (or Resume), and from the show's page an episode's on Go to show:
`ReturnFocus` on both in `DetailScreen.kt`, Play's marked as the player opens. The page is composed anew on the way
back with its first focus spent, and the focus went to the first thing on it. `DetailState.nixieMovedTo`: a page that
moves to the next episode after a stop leaves the focus where the person has it (`TitlePageReadsTest`).

Nixie's own: `detail/UnreadSeasons.kt` (what a show's page couldn't read, its Try again and the focus),
`res/values*/nixie_tv155_strings.xml`. Tests: `TitlePageReadsTest`, `MarkFailedTest`.

| File | Change | Why |
|---|---|---|
| `app/.../detail/DetailViewModel.kt` | `nixieMark` holds a refresh back while a mark is sent; the page follows a mark of its own title made on another page of it; an episode's page moves to the next one only after a stop, never after a mark; `nixieSeasonsUnread` and `nixieEpisodesUnread` with `nixieReadAgain`; `nixieEpisodesOf` is the season the listed episodes are of; Try again on an episode that didn't load doesn't show the last one's page meanwhile; a refused season mark says why | A read from before the mark brought Resume back; a refused season list left the page with no words and a Play that did nothing |
| `app/.../detail/DetailScreen.kt` | The error also shows for a page whose details came and whose titles didn't; `UnreadSeasons` where the seasons or episodes would be; no Play when a show has nothing known to play | As above |
| `app/.../home/HomeViewModel.kt`, `HomeScreen.kt` | `nixieReturned`, asked when Home is on screen again: a row whose last read failed, or a Home that couldn't load, is read again (`nixieMissed`) | "This row couldn't be loaded just now." stayed until another load of Home |
| `app/.../library/LibraryViewModel.kt` | `LibraryState.nixieAbove` and `NixieLibraryHold`: titles above a jump's letter that didn't load are asked for again after a moment, and never stop the list below; a pause the server asked for holds both ways; `NixieLibraryPauses.page` gives each page's size, half from the second pause in a row | One failed read above blocked loading upward; a server that kept pausing was asked for as much each time |
| `core/data/.../playback/PlaybackRepository.kt`, `app/.../player/PlayerViewModel.kt` | Subtitles Silo refuses for any reason of theirs: the title starts again without them, and the player says so (`nixieSubtitleRefused`) | Only "can't burn it in" was handled; another reason stopped the film on the failure card |
| `app/.../library/LibraryScreen.kt`, `LibraryViewModel.kt` | `NixieTitleFocus`: an A–Z jump that lands with the focus among the titles puts it on the letter's first one; a focused title that leaves the list gives it to the one in its place; a key pressed as the jump lands no longer ends the landing (`nixieScroll`) | The card went with the old list, and the focus with it, to the top bar or nowhere (`LibraryMovesTest`, `LibraryRestFocusTest`, the gate's `RowsGate`) |
| `core/designsystem/.../BlockKeys.kt` | The page's focus is followed before the loader comes too | With `nixieWaitFocus` (TV 1.5.4) beside it, the loader looked before it knew that a button had the focus, and took it: OK on the sort, order, a filter or a tab left the focus on the first tab or Search (`CollectionsOrderTest`, the gate's `CollectionsOrderGate`) |

A 404 or 410 that came as a web page is a proxy's, and no longer says that a title is gone (`isGone`,
`NixieRetryAfter.saysGone`, `SiloError.webPage`; `SiloClientTest`, `ServerBusyTest`). Marking a whole collection, a 404
is one member's, so `DetailViewModel` doesn't say that the collection is gone (`MarkFailedTest`).
