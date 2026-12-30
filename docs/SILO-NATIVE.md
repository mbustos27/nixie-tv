# Silo, fully native (TV 1.1): the seam

On a Silo server, Nixie for TV 1.1 talks only to Silo's own API (`/api/v2`), with no request to its Jellyfin layer. A
Jellyfin server goes exactly as in TV 1.0.3. Stream S0 laid this seam down; streams A to E build on it, and F
integrates (the plan: `fluentfin-mpv-wt\briefs\tv11-plan.md` and `briefs\silo\native-tv-plan.md`). Desktop Nixie 1.11
is where the rules were learned (fluentfin-mpv `docs\SILO-NATIVE.md`).

## The pieces

Everything Nixie-owned is in `io.github.mbustos27.nixie.tv.silo`:

| File | What |
|---|---|
| `core/data/.../silo/SiloClient.kt` | Silo's API over HTTP: headers, RFC 9457 problems (`SiloProblem`), Retry-After (`SiloPause`), "update Nixie" (`SiloUpgrade`), `SiloError` |
| `core/data/.../silo/SiloAuth.kt` | The sign-in's operations (system info and identity, login, refresh, logout, device code, profiles, PIN, account) and `SiloContract` |
| `core/data/.../silo/SiloSessions.kt` | The stored sessions (`SiloSessions`), the client factory (`SiloClientFactory`) and a signed-in profile's handle (`SiloSession`) |
| `core/data/.../silo/SiloStored.kt` | What is kept in the accounts file (`StoredSiloSession`, `StoredSiloProfile`) and its state changes |
| `core/data/.../silo/SiloTripwire.kt` | A Silo session's Jellyfin `api`: every call fails loudly, none reaches the network |
| `core/data/.../silo/SiloIds.kt` | Desktop's id codec (`SiloIds`) and the per-server map of name-based ids (`SiloIdMap`) |
| `core/data/.../silo/SiloModels.kt` | Silo's answers as the OpenAPI names them (`SiloCard`, `SiloSeason`, `SiloEpisode`, `SiloPage`...) and `SiloJson` |
| `core/data/.../silo/SiloMapper.kt` | Those answers as Glacier's own models: `MediaItem`, `ItemDetails`, `Season`, `PersonDetails`, `Library`, `LibraryPage` |
| `core/data/.../silo/SiloUserData.kt` | A title's user data in one shape, for the mapper, Home's rows and live updates |
| `core/data/.../silo/SiloImages.kt` | Resolving Silo's signed picture URLs, and their cache key without the signature |
| `app/.../silo/SiloImageKeys.kt` | Coil's keyer and interceptor that use that key (installed in `GlacierApplication`) |
| `app/.../setup/SiloSignInViewModel.kt` | The native sign-in, finished as a Silo session |

## The session

- **Kept with the accounts.** `AccountState.nixieSilo` holds one `StoredSiloSession` per account (server id and account
  id): Silo's own address, the token pair, when the access token was issued and runs out, and the device id the login
  was made with. It's in the encrypted accounts file, as the Jellyfin tokens are. `toString` never shows a token.
- **One per account, shared by its profiles.** The refresh token rotates at every refresh, so two sessions of one
  account would spend each other's tokens. A Silo profile is a `StoredUser` with `nixieSilo` (`StoredSiloProfile`: the
  account, the profile, a PIN profile's proof). Its `userId` is `SiloIds.profileUser(account, profile)`, the id Silo's
  Jellyfin layer gives that profile.
- **No Jellyfin token.** A Silo profile's `StoredUser.accessToken` is always null, so a Jellyfin path that reads it
  (channels, Watch Next, server removal's sign-out) passes it by. Whether a profile opens without a password is
  `AccountState.nixieSignedIn(user)`; a PIN profile whose proof went with a replaced session also needs
  `nixieSiloNeedsPin` and `SiloSessions.verifyPin` (another sign-in of the account replaces its session).
- **Still at Silo's address today, stream E's to reroute:** the start check (`StartCheck.verify` asks
  `finder.identify` and `publicUsers` of the server's address) and "Who's watching" (`ProfilesViewModel` loads public
  users and checks a token). Until E hooks them, they send Jellyfin requests to a native server's address.
- **`Session`.** `SessionManager.open` on a Silo profile gives a `Session` whose `silo` is the profile's `SiloSession`
  and whose `api` is a `SiloTripwire`. With no stored session (signed out, or ended by Silo), it doesn't open.
- **Requests.** `SiloSession.get(path)` and `send(method, path, body)` go out as the profile: Bearer, `X-Profile-Id`,
  `X-Profile-Token`, and the device headers. They're refreshed first at 80% of the token's life (or its last minute);
  a 401 gets one refresh and one replay.
- **One refresh at a time, under its own job.** The refresh runs in `SiloSessions`' own scope with its own 30 s bound,
  so a cancelled caller never loses the new pair. Callers that asked meanwhile take that refresh's pair. Pairs are
  compared whole (`samePair`): see "Learned live".
- **The end.** A refused refresh (401) ends the session: it's forgotten, `SiloSessions.ended` says so with the server
  id, and the account's profiles need a sign-in again. A 503 or a dropped connection keeps the tokens.
- **Signing out.** `SessionManager.signOut` and `removeFromDevice` drop the profile's link (`SiloSessions.signOut`).
  When no other profile of the account uses the session, it's ended on Silo and forgotten. `SiloSessions.forgetUnused`
  does the same for sessions whose server is gone (stream E's server removal calls it).

## The client

- **Device:** `X-Silo-Device-Id` (only `[A-Za-z0-9._:-]`, 1 to 128: `SiloDevice.cleanId`), `X-Silo-Device-Name` (the
  name the Jellyfin path sends), `X-Silo-Device-Platform: AndroidTV`.
- **Problems:** every refusal's body is read as RFC 9457 (16 KB at most). `SiloError.code` is the last segment of the
  problem's `type`, else its `code` member. `detail` is never control flow and never shown.
- **Retry-After:** a read (GET) waits out a 429 or 503 of 10 s or less, at most 3 times. A longer one fails at once
  (`SiloFailure.Busy`, `retryAfterMs`), and the account's other reads fail at once with no request while it lasts
  (`SiloPause`, code `paused`). A write is never held and never repeated. A PIN check's or a code poll's 429 is their
  own and holds nothing else (five wrong PINs lock a profile: never retry `verify-pin`).
- **Update Nixie:** a 426, or a 410 `client_upgrade_required`, is `SiloFailure.UpgradeRequired` and raises
  `SiloUpgrade.required`. Another 410 (an expired code, an ended play) is `Other`.
- **The contract:** the sign-in checks `system/info` (`SiloContract.check`). `api_major` 2 is usable, a newer one is
  "update Nixie", an older one is a server too old. A `contract_digest` other than `SiloContract.BUILT_AGAINST` is
  logged, never refused.

## Ids

`SiloIds` is desktop 1.11's codec, rule for rule, so the UUIDs Nixie makes from native ids are the ones Silo's Jellyfin
layer gives them. What TV 1.0.2 keyed by the layer's ids (learned skips, settings, the saved Home) carries over.
`SiloIdsTest` holds desktop's 42 ids of the QA server (41 ids and the profile's user); the live check matched 19 more
against the layer.

- A number (a library, a file, a person) and a packed content id (`movie-tmdb-603`, `season-tvdb-73587-1`,
  `episode-tvdb-73587-1-2`, `local-<28 hex>`) decode from the UUID alone (`SiloIds.decode`).
- Anything else (a genre, a studio, a ULID collection, an opaque id) is name-based: only `SiloIdMap` knows it. Each
  server has its own map in `files/silo-ids/` (desktop's file format), `SiloSession.ids`. Use `ids.remember(kind, id)`
  when mapping and `ids.toNative(uuid, kind)` going back. The map saves itself 5 s after new names come in.
- A season has its own content id. Episodes are listed by the season's id (`catalog/items/{season}/episodes`);
  `items/{series}/episodes` is a 404.
- A file's id in Glacier's models (`MediaVersion.id`, `ItemDetails.fileId`) is the layer's 32-digit media source id;
  `ids.toNative(uuid, SiloIdKind.MediaSource)` gives Silo's `file_id` back.

## Models

- `SiloMapper(silo.siloUrl, silo.ids)` maps into Glacier's own models. What a model holds that Silo doesn't answer
  stays empty for the owning stream: tracks and trickplay (D), TMDB's id for the trailer lookup (C).
- `SiloUserData` is a title's user data in one shape. Home's rows take it through the thin DTO `RowFacts`
  (`ContinueWatchingRules.rowsOf`, `WatchNextRules.titlesOf`, generic over the title type); live updates through
  `SiloUserData.toChange` (LiveUserData's own `UserDataChange`). The BaseItemDto versions are unchanged.
- Collections take desktop's collection kind: a collection card's id through `collectionId`, a box set's
  (`catalog/box-sets`, `SiloBoxSet`) through `boxSetId` (its `boxset:<id>` form); `SiloMapper.boxSet` makes its card.
- Read answers with `json.siloAs(SiloCard.serializer())` and friends: unknown members are left out, and a shape that
  doesn't fit is `SiloFailure.Malformed`.

## Images

Silo hands out presigned, short-lived picture URLs. Nixie never builds a picture path on Silo and never adds a token
(`SiloImages.resolve` takes an absolute or root-relative URL). The app's image loader keys a signed picture by its
address without `exp`, `sig`, `st`, `token`, `expires` or `signature`, in memory (a `Keyer`) and on disk (the request's
`diskCacheKey`), so a picture signed again is a cache hit. A URL with no signature, as every Jellyfin one, keeps Coil's
own keys. An expired URL is a 404: keeping the art fresh (asking the item again) is the owning stream's.

## The native sign-in

Typing a Silo address opens `SiloSignInScreen` (TV 1.0.2). A code first, a password as the other way, then the
profile and its PIN. That native session is the sign-in now: `system/info` (the contract), `system/identity` (the
server's own id, the `StoredServer.id` of a server added natively), `account/me`, then `SiloSessions.signIn` and
`SessionManager.open`. No `connect-info`, no `approve-handoff`, no Quick Connect, nothing at the layer. A code approved
for one profile on the other device signs in as that profile with the proof Silo gave.

## The hook pattern

Glacier's files get one-line `// Nixie:` hooks into Nixie-owned `io.github.mbustos27.nixie.tv.silo.*` code. No
interface is pulled out of a Glacier repository: an upstream change to it must stay a plain merge.

```kotlin
suspend fun details(id: UUID): ItemDetails {
    val session = requireSession()
    session.silo?.let { return SiloDetails.details(it, id) } // Nixie (TV 1.1, C): Silo's own API
    // ... Glacier's code, unchanged
}
```

- The hook is the method's first line after the session is in hand, and it returns. On Jellyfin, `silo` is null and
  nothing changes.
- The Silo side is a Nixie object named for the area (`SiloLibrary`, `SiloHome`, `SiloDetails`, `SiloSearch`,
  `SiloPlayback`...) in `io.github.mbustos27.nixie.tv.silo` of the same module, one file per stream. It returns
  Glacier's model through `SiloMapper`.
- A method with no Silo equivalent returns what Glacier returns when the server has none (an empty list, null, false),
  with no request. It never falls through to Glacier's code: that reaches the tripwire.
- A `StateFlow` the repository feeds (`HomeRepository.libraries`...) is fed by the hook from Silo's answer.
- Every changed Glacier file gets a row in DIVERGENCE.md's TV 1.1 section.
- Words on the Silo path never say "Jellyfin".

## Who owns what

One owner per method, so the streams don't collide. A method not listed stays Glacier's and, on Silo, answers empty
without a request (music, live TV, home-video folders, playlists, Seerr have no Silo equivalent).

| Stream | Glacier's methods (`core/data`) | Nixie's files |
|---|---|---|
| **A** browse | `LibraryRepository`: `isFor`, `page`, `availableLetters`, `knownLetters`, `indexOfLetter`, `indexOf`, `ids`, `rowStart`, `firstPage`, `indexReady`, `serverPosition`, `progress`; `FavoritesRepository.load`; `DetailRepository.collectionItems`; `HomeRepository.counts` | `nixie/tv/data/library/*` (paging, A–Z via `catalog/letters`), `NameIndexStore`; `app/.../library/LibraryViewModel.kt` |
| **B** home | `HomeRepository`: `seed`, `kinds`, `libraries`, `latestLibraries`, `latest`, `favorites`, `spotlight`, `setFavorite`; `HomeScreenRepository.load`; `DetailRepository.setPlayed`, `setFavorite`, `playedChanged`, `favoriteChanged` | `HomeStart`, `ContinueWatching*` (`rowsOf` is ready), `WatchedUndo`, `watchnext/*`, `app/.../channels/*` |
| **C** details | `DetailRepository`: `details`, `localTrailers`, `seasons`, `episodes`, `nextEpisode`, `neighbours`, `neighboursIn`, `similar`, `person`, `findPerson`; `SearchRepository`: `search`, `byIds`, `suggestions` | `search/NixieSearch`, `skips/SkipChain` (markers from `watch/{id}`), `trailers/*`, `TidyNames` |
| **D** play | `PlaybackRepository`: all of it (`open`, `directVersions`, `segments`, `report*`, `discard`, `transcodeStatus`, budgets, ordinals); `Tracks.kt` | `play/*` (`SiloPlayback`, protocol v3), `app/.../player/*` hooks, GlacierPlayer's credential refresh |
| **E** edges | `ServerPreferences`: `refresh`, `update`, `languages`; `SettingsBackup`; `SessionManager`'s callers (profile switch with PIN, `ProfilesViewModel.open`, `StartCheck`, the server list, `ServerRemoval` → `SiloSessions.forgetUnused`); `AgeFilter`'s server reads | `LiveUserData`, `OkHttpSocketLink` (events socket), `start/*`, `ServerRemoval`, `diagnostics/*`, `SettingsViewModel`, `MainActivity`'s server calls, the 1.0.2 handoff users' move-over, the "update Nixie" words (`SiloUpgrade.required`) |
| **S0** (done) | `SessionManager.open`, `endOnServer`; `AccountState`, `StoredUser`; `AccountRepository.nixieUpdate` | `silo/*`; `SiloSignInViewModel`; the Coil keys |

Notes for the streams:

- **Ask, don't build.** Every request goes through `SiloSession` (it refreshes, replays and counts pauses). Never a raw
  OkHttp call with a token.
- **Paging is cursor only.** A window cursor goes back as `cursor=` with `seek=`; `window_cursor=` is a 422. A read from
  the start drops that query's cursors, which also expire after 3 minutes (A).
- **The start path is E's.** Until E hooks `ProfilesViewModel.open` and `StartCheck`, a Silo profile opened after a
  restart shows as signed out (its `accessToken` is null by design); the sign-in itself opens Home.
- **A server added natively** has Silo's address as its address and `system/identity`'s id as its id. A TV 1.0.2 server
  (the layer's address and id, with `siloUrl` beside it) is E's move-over; its profiles' user ids are already
  `SiloIds.profileUser`.
- **The tripwire.** A test that walks a screen on a Silo session should assert `SiloTripwire.trips` is empty at the end.

## Browse (stream A)

`SiloBrowse` (`core/data/.../silo/SiloBrowse.kt`) reads behind one-line `// Nixie (TV 1.1, A)` hooks; `SiloPager`
(`silo/SiloPager.kt`) is desktop 1.11's pager, rule for rule. On Silo, no list is ever read whole: the grid pages in
Silo's own order, and `LibraryRepository`'s index (and `NameIndexStore`) is never used.

| Glacier's method | On Silo |
|---|---|
| `LibraryRepository.firstPage`, `page` | `catalog?library_id&type&genre&groups&sort&image_size=medium` through `SiloPager`, 100 a page (one sort term: `title`, `added_at`, `year`, `rating_tmdb`, `runtime`, `-` for down). Unwatched is the rule `watched is false`; the heart is `source=favorites`. The total is the catalog's only when `total_exact`; an estimate leaves it unknown and the grid reads on to the real end. A read from the start drops that query's pagers, letters and page ends. Always `serverOrder` |
| This TV's age limit | While AgeFilter leaves titles out (E's limit: this TV's, never above the Silo profile's `max_advisory_age`, which Silo already applies), each content rating of the scope over it (`catalog/filters`' `content_ratings`, kept 3 minutes) goes to Silo as `content_rating is_not <rating>`, and `is_not ""` for titles with none when unrated ones are left out: in the list and the letters alike, so Silo's places, totals and letters are the shown list's. What the rules miss AgeFilter leaves out on the device; each page's end is kept in the grid's places and Silo's (`SiloBrowse.fill`), so the next page goes on from Silo's place and a hidden title never moves or stops the grid (a page reads on until it has titles to show) |
| `page(fromLetter)` | The letter's place from `catalog/letters`, sought (the window as `cursor=`, with `seek=`); uncounted. A server without letters (404, 405, 501): `name_prefix` |
| `knownLetters`, `availableLetters` | `POST catalog/letters` (title order only; `order` asc or desc; the genre, unwatched, favourites and age rules as rules: a favourites list's letters are `favorited is true`), kept with the pagers (3 minutes). Silo's letters fold as `railLetter` folds a title (an accented letter under its own, anything else under `#`) |
| `indexOfLetter`, `serverPosition(letter)` | The letter's first place (`#` too); no title under it: the next block in the list's order, else the last title |
| `serverPosition()` | The letters' total, else the pager's exact total, else one `limit=1` read when `total_exact`; an estimate: `SiloCountUnknown` (the count stays unknown) |
| `indexReady`, `indexOf`, `rowStart`, `ids`, `artistShare`, `progress` | `false`; `null`; rows from the top; at most 1,000 ids (a pager of its own); `1`; never set |
| Genres tab | `catalog/filters` (`skip_technical=true`): the genres, A to Z on the device; a genre opens as `genre=` |
| Collections tab, Collections page | A library's tab: `library/{id}/collections` (curated, and the personal ones it shows). A kind's: `collections/server`, its libraries only (a shelf that shows fewer than it holds: that library's tab). The Collections page: every library's and the profile's own `collections`. One answer each, by name on the device: Z to A only when the list goes by name Z to A (a library's "newest first" lists them A to Z). As desktop's, what was read is kept when one list, one tab or one card fails; it fails only when nothing could be read. The heart lists none (collections can't be favourites) |
| `FavoritesRepository.load` | `catalog?source=favorites&sort=title`: `type=video` (600 at most) and `type=episode` (200) |
| `DetailRepository.collectionItems` | A box set (`boxset:<TMDB id>`): `catalog/box-sets/{id}?library_id` (the library it was seen in, else each movie library with box sets on). Else `catalog?source=library_collection` (or `user_collection`, by where it was seen; unknown: the library's, then the profile's on a 404), `sort=release_date`, 1,000 at most |
| `HomeRepository.counts` | `catalog?library_id&type&limit=1`: the total when `total_exact`; an estimate is no count |
| "Group movies into collections" | Does nothing on Silo: Silo's browse lists each movie (a library's box sets show on movie pages and in search, `catalog/box-sets?q=`) |
| Music, music videos, home videos, playlists | Empty, no request |

For the other streams: `SiloBrowse.libraries(silo)` (`user/libraries` in Silo's order, kept 5 minutes: B's views),
`SiloBrowse.boxSets(silo, q)` (`catalog/box-sets?q=`, C's search), `SiloBrowse.seenCollection(id)` (a collection's
card, source and library as a list showed it: C's details), `SiloCatalogReader.of(silo)` and `SiloPager` for any list.

Learned live (A, the QA server, 2026-12-04):
- `catalog/letters` is a **POST** (`type`, `library_id`, `order`, `groups`; no `source`, no `genre` parameter) and
  answers the letters with each one's first place, the blocks (`runs`) and the total.
- `catalog/box-sets` is a **search**: `q` is required (1 to 200), 20 at most. Silo's box sets can't be browsed; the QA
  libraries all have `box_sets_enabled: false`. A library's Collections tab is Silo's collections, as the layer's
  BoxSets were.
- The genre as a rule is `{"field":"genre","op":"contains","value":"Comedy"}`, "has this genre" (`contains` "Fiction"
  finds none); `in` is a 422. Unwatched is `{"field":"watched","op":"is","value":false}`; `eq` is a 422.
- `rating_tmdb` sorts; the window as `cursor=` with `seek=` pages; a seek past the end is an empty page (total 0, not
  exact); a cursor of another query is a 400 `invalid_cursor`.
- `content_rating` takes `is` and `is_not` only (`in`, `lte`, `max`... are 422s). `is_not` keeps titles with no rating;
  `is_not ""` leaves them out (and `is ""` finds them). Rules combine (`match: all`) in the list and the letters.
- `favorited is true` is a rule (as `watched`); on QA (no favourites) it counts what `source=favorites` lists (0 each,
  and `favorited is false` all 9). `favorite`, `is_favorite`, `advisory_age` are not fields.
- A TV age limit of 12 (unrated left out) as rules lists the Movies library's G and PG titles (2 of 7), and the list,
  its letters and its count agree.
- QA holds 3 libraries (Movies 7, Shows 1, Anime), 1 curated collection and 1 personal one (2 titles each), no
  favourites. `LiveSiloBrowseTest` (opt-in, as `LiveSiloTest`) walks it.

## Playback (D)

On a Silo profile the player plays through Silo's protocol v3 (`SiloPlayback`, reached as `playback.nixieSilo`).
Desktop 1.11's rules (fluentfin-mpv `docs\SILO-PLAYBACK.md`), as the TV has them:

- **Start:** `playback/capabilities` (kept per profile, with its `installation_id`; a 409 `installation_changed` reads
  it again), the item's files (`watch/{id}`), then `playback/start`: a fresh `playback_attempt_id`, `start_position`
  always (0 too), the tracks as Silo's ordinals (`SiloTrackMap`: Glacier's numbering is the layer's; Silo's subtitles
  are combined, sidecars first), `allow_alternate_versions: false` for the file the TV named, the bitrate setting as
  `bandwidth_cap_kbps`, the TV's capabilities (`SiloPlayOffers`, lossy: its KDoc lists what goes), and every delivery
  `auth_header_refresh: false`. A start Silo can't answer is sent again unchanged within 25 s (the player waits 30 s
  for an open); Silo is idempotent on the attempt and its body. Nixie resends by itself; OkHttp never does (S0).
  Before the POST, the account's stops still running are waited for (30 s at most), and its sessions no open took
  are stopped, so the next title never meets the last one's stream on an account allowed one.
- **The source:** the plan is Glacier's `PlaybackSource`: the URL made absolute by desktop's rule (`SiloPlayUrls`:
  `/api/...` on Silo's address with its path, another root-relative one under `/api/v2`, so a Silo under a sub-path
  works) and otherwise as Silo gave it (its `st` is never decoded), only the plan's own headers, `original_http` direct play, a remux direct stream, a transcode
  a transcode. Each subtitle as the inventory says (`embedded` inside the stream, a sidecar's URL loaded beside it,
  else burned in). The info panel's reasons are `decision_reason` and the transformations' names. A plan whose media
  would need the session's token is refused and its session stopped.
- **Picture subtitles (TV 1.5.3, the owner's TV on a real Silo, 2026-12-28):** an `original_http` plan showed a picture
  subtitle with mode `render` and the entry's delivery `sidecar`, a file the TV can't read. The TV's offer says
  `embedded_bitmap` for `original_http`, so on such a plan every picture subtitle is `Embedded` and the player looks
  for it among the picture tracks it finds in the file (`PlaybackSource.nixieFilePictures`, `FilePictureSubtitles`:
  the plan's `stream_index` when all of them line up with the player's track numbers, else, where a language is
  missing, the order when the counts agree and no pair names two languages, else language and order, else the one
  track of its language). What Silo says about a subtitle being a stream of the file (the
  version's `external`, the entry's `source`) is a hint for that match only: a real Silo's words for it are not
  known. A track the player does not list is asked for as a burn-in (`burnPictures`, then a `track_change` whose
  offer has no `embedded_bitmap`), as is a picture subtitle of a plan that is not the original file (`burnedIn`).
  Whatever fails in that ask (a refusal, an error, a timeout), and an answer that shows no subtitle, ends in the title
  playing without it, and the player says so. On a real Silo a PGS of the file was found by `stream_index`; not yet
  seen on one: what Silo answers to the burn-in ask.
  TV 1.5.4: the player waits for a track list with the subtitle until it is ready and a second more before it counts
  as not there. A burn-in that was the only way (not one a lower quality needed), or was refused, is remembered for
  the show's next episode (`PictureAsks`, until the app ends), which then asks once; a pick of the viewer's is always asked in full. A replan of a play whose picture
  subtitle was burned in goes straight to a burn-in while the file can't come back (`burnsPictures`).
- **Replans:** the player's `reopen` carries the session over (`carryOver`), and the next open of the title is
  `playback/{id}/replan`: `seek_reanchor` (a seek outside the plan's window, or a link about to run out),
  `track_change`, `quality_change` (the plan's highest rung within a stall's budget: Glacier's ladder doesn't carry
  over, and no stream is handed over on Silo) or `failure_recovery` (a stream that answered an HTTP error, once per
  session). A carried session no open takes within 60 s is stopped; a replan (or a start's tail) that fails stops its
  session, so none runs on with no owner.
- **An open given back** (the player stopped waiting for it, PlaybackRepository's give-back): its session waits for
  the retry that may play it (`reuse`), and is stopped when no player reports it within 90 s, or when the account
  starts another title first. A session no player ever reported is stopped after 2 minutes.
- **Progress:** each report takes the next sequence; a 409 `progress_conflict` once more under the next. The heartbeat
  reports every 5 s, paused too, from the player's first real position (a start past 0 is kept alive after 30 s of a
  slow start, at that start, paused; never a 0 the player didn't give). It moves a playing position on, and ends at
  the stop, at Silo's end, or 45 s after the player's own reports stop while playing.
- **Stop:** `DELETE playback/{id}` with the session's one `stop_id` and the final sample (none before the player's
  first position), sent again within 30 s in its own job; no sample goes after it. "Watched" is `POST watched/{id}`
  after the stop.
- **Ends:** a session Silo ended (404, or 410 `playback_session_paused_timeout`) is opened again once from the
  viewer's spot with the same audio and file: at once while playing, when play goes on while paused. A restart that
  never played isn't restarted again. An administrator's 410 is left alone (the card says so).
- **The link:** 90 s before `expires_at`, once per plan and never in the first half of its link's life (desktop's
  rule: a plan whose link is due at once doesn't loop), fresh headers (`header_refresh: "session"`, only on Silo's own address, to
  `GlacierPlayback.nixieRefreshHeaders`), else a `seek_reanchor` replan at the spot.
- **Offset:** a plan that starts mid-title (`timeline_offset_seconds`) starts the player's title clock there
  (`TitleTime.startAt`), and the player starts in stream time.
- **On Silo, none:** `transcodeStatus` (no sessions read), `probeBudget` (the link test is the layer's; Silo's own
  `bandwidth-probe` isn't used yet), tier jobs, music. `directVersions` is judged on the TV from `watch/{id}`.
- **Never logged:** a URL, `st`, a header's value or a token. Logs say the delivery, the status and the problem's code.

Learned live (`LiveSiloPlayTest`, opt-in with `NIXIE_LIVE_SILO=1`, the QA Silo from the PC, 2026-12-04 1:37 AM):
`form_factor: "tv"` and the TV's capabilities are taken; a QA film starts `original_http`
(`validated_original_playback`), signed, `header_refresh: "none"`, no headers, link for 24 h; its `st` alone opens the
stream (206); sequences 1 to 3 are taken (the heartbeat's moved on while playing), a paused sample too; a seek replan
keeps the session and its plan id, gives a new URL, and its link is 24 h from then again; a subtitle `track_change`
answers mode `render` with the embedded track as a `sidecar` (a VTT artifact), which the player loads beside the
stream; after the stop a progress answers 404. A seek past the film's end is a terminal `invalid_seek_position`.

## The watchlist, holiday rows and See all (TV 1.2, B6 B7 F5)

Home past Continue watching and Up next on a Silo profile (`SiloRows`, `NixieHomeExtras`, `NixieSeeAll`), read once
both rows are in, each part on its own (a failed part keeps what Home showed of it, and is saved with Home):

- **The watchlist** (B6): `GET /api/v2/watchlist?limit=100&cursor=`, newest first, its first 16 films and shows for
  Home, 3 pages at most (one of mostly books ends there). Only the library's titles (a title the library doesn't
  have, `watchlist/titles`, shows once the library gets it, as on desktop). A card past 16, or a page left unread,
  means the row holds more: it ends with See all.
- **Holiday rows** (B7): only while one of Nixie's windows is open on the TV's date (Halloween: October; Thanksgiving:
  1 November to Thanksgiving Day; Christmas: 20 November to 31 December); the rest of the year nothing is asked.
  `GET sections/seasonal-themes` (Silo's holidays, their vibes' titles), `GET profile/sections/settings` (the
  profile's Seasonal Picks rows it shows, at most 4), then each row's cards (`home/sections/{id}/items`, with
  `item_limit`, an older Silo without). A row's holiday comes from its `title_key` (`home.section.seasonal.<theme>.
  <vibe>`), else from its title. A holiday gets a row with at least 3 titles, each once, in Nixie's order (not started,
  started, finished; best rated first). 403 or 404 on any of them is "none". Home reads the picks once a day for each
  profile (as desktop does) and keeps them for its reloads that day; the top bar's Home, which asks Continue watching
  and Up next again, reads neither the watchlist nor the picks.
- **Not on the TV**: desktop keeps last season's picks in its library index; the TV keeps no index, so a holiday's row
  comes only once Silo's own Seasonal Picks row is on that holiday.
- **See all** (F5): Continue watching and Up next as Home makes them (ContinueWatchingRules) but read to 200 titles
  (`SiloRowTitles`); the watchlist's pages to 200; a holiday's rows read again in full, then each row on through
  `catalog?source=section&scope=home&section_id=` pages (4 at most, stopping at a page that adds nothing new), to 200.
  Continue watching or Up next holds more when Silo's section had a card for it past Home's 16, or was left unread
  (`has_more`, or full at its own `item_limit`: `SiloSection.holdsMore`) with that row full
  (`SiloRowCards.moreContinue`, `moreNextUp`). On a server with no home sections
  (titles under way from `progress`, each read on its own), See all reads at most 48 of them, 4 at once. A row with
  more than See all read counts with a plus ("200+").
- **On the QA server** (`LiveSiloRowsTest`, opt-in, read only, 2026-12-08): all three routes answer (`watchlist`,
  `sections/seasonal-themes`, `profile/sections/settings`); the QA profile's watchlist is empty and it shows no
  holiday row on 8 December, so Home there is Continue watching and Up next only, and See all of each row holds Home's
  titles, in Home's order. Zero requests reached Glacier's Jellyfin client.

## Continue watching matches Silo (TV 1.2.1, desktop 1.12.3)

Silo's default Next Up mode, "combined", puts the next episodes of the profile's shows in its Continue Watching row
(`item_source` `next_up` among the `in_progress` cards); the "separate" mode gives them a `next_up` row of their own.
`home/sections` lists only rows with cards, so it is read at every Home read (`SiloHome.homeRows`):

- **Continue watching** is the `continue_watching` row whose `title_key` is `home.section.continueWatching`; Continue
  Listening and Continue Reading share its `section_type`. With no key (an older Silo, a renamed row): the first other
  continue row, not keyed as Listening or Reading, whose listed cards are films or episodes. Its films and episodes are
  kept as Silo sends them, in its order, each with its `item_source`; anything else is left out. Not listed: no row.
- **Up next** is Silo's own `next_up` row when listed (separate mode), less any title or show Continue watching shows.
  Settings' year (a show last finished over a year ago) and the shows watched again Nixie adds apply only then.
- **With no `next_up` row listed** (the combined mode; desktop 1.23.3, which reverses the rule above for that mode):
  Up next is the Continue Watching row's next episodes, in Silo's order, and Continue watching keeps the titles under
  way. A next episode is a card whose `item_source` is `next_up` (else one with no `position_seconds`) and that has no
  resume point; a `next_up` card that has one is under way and stays in Continue watching (its press resumes, it has
  Remove, its hide is `continue_watching`'s). Each row has its own most (Home 16 and 16, the launcher 20 and 20), so a
  next episode takes none of Continue watching's places, and a show with a title under way among the cards read
  (shown, or past Continue watching's most) is left out of Up next once the section is read. The section is read on
  while either row has room: one page more at most for Home and the launcher (`COMBINED_PAGES_MOST`, so a Home load
  or a launcher sync is at most one request longer, and none once both rows are full), five for See all. When some
  of it is left unread, an Up next that shows a card ends with See all; an empty one never does, and a page that
  failed doesn't offer it either. A section that can't be read answers neither
  row, so Home keeps what it showed of both. TV 1.2.1 left the next episodes in Continue watching, and Up next was
  empty for good on such a profile (its line said Silo lists next episodes in Continue watching; that line is gone).
- **Shows watched again, off** (Settings › Home): a next episode Silo lists marked watched, with no resume point (the
  next one of a show watched again), is left out of Up next, in either mode, on Home, See all and the launcher; Silo's
  rows aren't asked without them. On, the default, it shows, as on Silo's page.
- A card listed `in_progress` with a resume point, or `next_up`, counts as not watched (`SiloHome.facts`): a title
  watched before and playing again keeps Silo's watched mark, and stays, and Home's own watched filter never takes out
  a next episode `SiloHome.rowCards` kept.
- A next episode still in Continue watching (a Home saved before the rows were split, until Silo's first answer) has
  no resume point: no Remove, its hide is `next_up`'s, a live change with no position (a favorite) keeps it until it
  becomes watched (one marked watched already stays through it, in Up next too: `LivePatch`), and its card says "Next
  episode" where time left would be (`ContinueWatchingRules.isUnderWay`).
- The launcher lists the titles under way (20 at most, each a "continue" one, the same ones as before and in Silo's
  order), then the next episodes (20 at most, each a "next" one), in either mode, as the Jellyfin path does. Before
  desktop 1.23.3's rule the combined mode's next episodes sat among the titles under way in Silo's order; a show with
  an episode under way and a next episode is listed once, by its episode under way.
- One log line per row (`SiloHome`, info): how the row was found, cards in progress and up next, left out and why. No
  names, ids or addresses. With no `next_up` row, Up next's says "not listed, its cards taken from Continue watching's
  row (Silo lists no separate one)".

## Hide show (TV 1.2, B8)

An episode's card on Continue watching or Up next, on a Silo profile, has Hide show in its menu (holding OK or the menu
key). It is Silo's home dismissal, as desktop 1.12 sends it (`SiloHides`, `ShowHides`):

- `PUT /api/v2/home/dismissals/{surface}/{item_id}`, `surface` `continue_watching` or `next_up` (the row the menu was
  opened on; a next episode with no resume point is `next_up`'s wherever it is shown, as on Silo's page: one
  taken from Silo's Continue Watching row is on Up next), `item_id` the episode's content id. The body (`HomeDismissal`, no other members): Continue watching sends
  the card's own `progress_updated_at` (kept from the section's answer, `SiloHome.rowCards`; a card read before that,
  now, a non-zero RFC 3339 time), Up next its `series_id`. A film, or a title Silo can't be asked about, sends nothing.
- Silo drops the whole show from both rows until something of it is watched again, and may tell a connected watch
  service it was dropped: the menu says both before the press, the toast after it.
- Undo is the same path's `DELETE`, sent once the hide's own answer is in (an Undo before it waits; nothing is sent
  for a hide Silo refused, or after a profile switch). Both writes may be repeated, so a short pause Silo asks for is
  waited out (`waitBusy`). They run outside Home's view model (`nixieHideCalls`): an Undo shown working is still
  sent after a profile switch or Quit, and the rows follow when Home is back.
- Each failure says what happened, on the device's side too: Silo refused it, Silo didn't answer, or nothing was sent
  (`HideFailure.NotSent`: no content id, no session, the request couldn't be made), so nothing changed.
- Every card of the show leaves both rows at once; the card whose menu hid it stands as its Undo card for 10 s. A hide
  Silo doesn't take puts back its own cards only and says why (another hide's or a removal's Undo stays: desktop
  1.12's "a failed hide wipes the next Undo"), and its card takes the focus its Undo card had. Undo gives the card that
  comes back the focus, then the rows are asked again.
- Silo's socket says `home_dismissal` for a hide from another device: a quiet reload (`SiloEvents`). Each row keeps
  the time of the load that answered it, so a reload's first draw (a row still carried over) neither drops an Undo's
  card nor brings back a hidden show or a removed card; the saved page holds no card of a show hidden now.
- Tried on the emulator against the fake Silo (`tvserver.py --profile silo-native`, 2026-12-08): the `PUT` and its
  Undo's `DELETE` on the same path for both surfaces, the show gone from the rows' next answer once the Undo card ran
  out. It found Up next's hide leaving the focus on Continue watching's first card (OK there played that title): the
  focus is now asked for again until the Undo card has it (`requestFocusHeld`, `HomeHideFocusTest`).
- Not on the TV yet: desktop's list of hidden shows on a show's page (show it again from there).

## Learned live (the QA server, 2026-12-04)

`LiveSiloTest` (opt-in) on the local QA Silo, from the PC: native at `127.0.0.1:8290`, the layer at `127.0.0.1:8296`
only to compare ids.

- `system/info`: `api_major` 2, and the contract digest is the one Nixie was built against.
- A password sign-in's access token lives 28,800 s (8 hours); a refresh token is given.
- **Tokens are stamped to the second.** A refresh in the same second as the login handed back the very same pair. So
  "refreshed meanwhile" compares the whole pair, never the access token alone (`StoredSiloSession.samePair`).
- **A spent refresh token was accepted again** right after a refresh (a new pair), and the kept pair still refreshed
  after that. Nixie never sends a spent token on purpose; don't rely on either behaviour.
- 19 ids matched the layer's: the 9 titles, 3 libraries, a show's seasons and a season's episodes, and the profile's
  user.

Run it: `$env:NIXIE_LIVE_SILO = "1"; .\gradlew.bat :core:data:testDebugUnitTest --tests "*LiveSiloTest*"`. It reads
`F:\Dev\silo-qa\qa-credentials.json` (or `NIXIE_LIVE_SILO_CREDENTIALS`) and never prints it or a token; each run spends
one sign-in of the QA account. If the QA Silo doesn't answer, tell the coordinator; never restart it.

## Learned on the emulator (F, 2026-12-04)

A debug build on the Android TV emulator against the local QA Silo (`10.0.2.2:8290`), then the fake through `adb reverse`:

- **Zero Jellyfin.** The QA Silo's own log (`docker logs`, read only) counted no `jellycompat` request in the whole pass
  (about 600 native ones). The server finder's one `GET /System/Info/Public` at Silo's address, when the address is
  first typed, is a probe before sign-in (the desktop's rule allows it); nothing after.
- **Sidecar subtitles carry no `st`** (`stream/{session}/subtitles/{track}?file_id=..&embedded_stream_index=..`) and
  answer 401 to a player that sends no session. The stream's own `st` opens them (`SiloPlayUrls.sidecar`), and only
  them: a sidecar on Silo's address, under its base path (segment by segment) and its `/api/v2/stream/`, with no `st`
  of its own. The log hides `st` (`Redaction`).
- **A PIN profile asks its PIN after every app restart** (the owner, 2026-12-04, "TV only"): the process start drops
  every PIN profile's proof and only that (`SiloMoveOver.run`, `withPinProofsDropped`). The start, a launcher row and
  "Who's watching" then ask the PIN; no session opens as the profile and its launcher rows are written empty until it
  is given. Within one run of the app the proof is kept.
- **Favourites are per profile.** A favourite made as one profile is in its `source=favorites` list and its letters
  (`favorited is true`), and in neither for another profile of the same account (checked with a probe, taken back).
- **The QA films are 90 s files** whose metadata says up to 2 h 16 min: a page's "0 min left" and a seek past 90 s
  ending the film are the files', not Nixie's.
- **Answers are read off the main thread** (`SiloClient.send` on `Dispatchers.IO`): the QA Silo's small answers come in
  one piece, the fake's body after its headers, and a real server over a real network may do either.
- **The TV fake's own routes** (`testing/fakeserver/tv_native_more.py`): letters, library and server collections, a
  personal collection's page, box sets (search and one), facet search, the catalog's `groups` rules and
  `sort=rating_tmdb`, so the grid, the A–Z rail and an age limit work on the fake as on QA.

## The fake server

`testing/fakeserver/desktop/` is desktop's fake at v1.11.0, with its `silo-native` profile (Silo's whole native API)
and the zero-Jellyfin counter (`GET /__harness/silo-compat`). `tvserver.py --profile silo-native` serves it; streams
A–E check their screens against it, and F's integration asks the counter for zero. `testing/README.md` has the
commands. Two things the fake does that the app meets:

- Only a request whose `Host` starts with `localhost` reaches its native API. From the emulator, `10.0.2.2` lands on its
  Jellyfin side: use `adb reverse tcp:<port> tcp:<port>` and `http://localhost:<port>`.
- Its content ids are `movie-tmdb-N` and the like with made-up TMDB ids: never send them to TMDB.
