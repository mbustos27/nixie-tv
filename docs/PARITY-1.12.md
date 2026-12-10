# Nixie for TV 1.2.0 and Nixie for desktop 1.12.4 and 1.12.5

Every item of desktop 1.12.4 and 1.12.5, against Nixie for TV 1.2.0 (2026-12-09). Desktop 1.12.3 (Continue watching
on Silo) is covered by the Continue watching changes that ship in TV 1.2.0. Each item is one of:

- **Added**: new in TV 1.2.0, with its tests;
- **On TV**: TV already did it (the version says since when);
- **Not on TV**: the item is about something TV doesn't have (a mouse, touch, a window, mpv, a PC gamepad, the
  Journal), or TV does it another way;
- **Later**: bigger than about an hour, listed for the next TV release.

## 1.12.4

| Desktop item | TV 1.2.0 | Where, or why |
|---|---|---|
| A double click on Play/Pause pauses or plays once | Added | On TV, one press is one pause or play: OK held on the picture or the seek bar, Play/Pause held, and an OK still held from the page before (Play on a title's page) press once. Play only plays, Pause only pauses, and the media keys work with the info panel open. `PlayKeys.kt`, `PlayerScreen.kt`, `PlayOnceTest` |
| The log says what paused or played | Added | One line per pause or play: "Pause asked by OK on the picture", by the seek bar, the Play/Pause button, the Play/Pause, Play or Pause key. No title, no server. `PlayerViewModel.nixiePlayPause` |

## 1.12.5: playing

| Desktop item | TV 1.2.0 | Where, or why |
|---|---|---|
| Subtitles on or off and a show's tracks kept across restarts | On TV | Since 1.1.1 (`KeptSubtitlesPlayerTest`) |
| A stream that goes silent reopens by itself ("Reconnecting…") | Later | TV steps down to a smaller stream after 8 seconds of stalling and, on Silo, reopens once; the reopen loop with its note touches the stall, quality, Silo and refused-transcode paths and a note in 3 themes and 3 languages |
| A title that can't play always says why | On TV, part later | The failure card says why, with Back (`PlaybackFailure`). Added: an OK still held from Play presses nothing on the player. Later: a stream that never shows a picture, with nothing smaller to try, waits with its spinner |
| One click on Pause while Nixie is in the background | Not on TV | Pointer and window only |
| A double tap with a finger or a pen | Not on TV | Touch only; the remote's held keys are above |
| The Skip pills have an X | On TV | Since 1.1.1 |
| The player's round buttons match | Not on TV | Desktop drawing |
| The player bar fits a narrow window | Not on TV | No window |
| A gamepad works the player's bars | Not on TV | The remote's D-pad already works the bars |
| The place is saved when Windows shuts down or an installer closes Nixie | On TV | TV reports the stop when the player leaves the screen and the place every 10 seconds; an update installs only from Home or Settings |
| Restart to update during a film keeps the place | On TV | As above |

## 1.12.5: browsing

| Desktop item | TV 1.2.0 | Where, or why |
|---|---|---|
| Continue watching plays on a press | On TV | Since 1.1.1 |
| The gamepad's B is Back, Y opens search | Not on TV | PC gamepad |
| A quick second press no longer lands on the next page | Later | Needs a guard on every page change, and the gate's own key timing checked with it. The player's part (a held OK from Play) is added |
| Rows move by whole cards | Not on TV | TV rows move by the focused card |
| Up from Home's rows reaches the top in every theme | Not on TV | Desktop layouts |
| A show brought back with Undo takes its place in Up next (wide window) | Not on TV | Window size |
| A Home row that fails on its own says so, with Try again | Later | Home's rows and their loading, in 3 themes |
| A library's sort and Collections' order kept | On TV | Kept per profile |
| A sort on a very big library doesn't freeze | Not on TV | The server sorts; TV reads a page at a time |
| Continue watching on Silo past 20 | On TV | TV 1.2.0's Continue watching fix |
| Cinematic's library at 1280 x 720 | Not on TV | Window size |
| The window opens where it was left | Not on TV | No window |
| Pages fit a narrow window | Not on TV | No window |

## 1.12.5: words

| Desktop item | TV 1.2.0 | Where, or why |
|---|---|---|
| A Watched or Favorite the server didn't take says it refused it or is busy | Added | It went back without a word on TV. Now the page says the server refused it, is busy just now, or couldn't be reached (en, de, es). `MarkFailed.kt`, `MarkFailedTest` |
| PIN words say what happens next | Later | A wrong PIN doesn't say yet that wrong ones lock the profile, and any 429 from Silo is taken as a lock. An empty PIN is already never called wrong |
| With mpv missing, only "install mpv" | Not on TV | No mpv |
| "Learn skips from my seeks" says how it learns; the Journal's note | On TV / Not on TV | The setting's words are on TV; TV has no Journal |

## 1.12.5: behind the scenes

| Desktop item | TV 1.2.0 | Where, or why |
|---|---|---|
| Signing out of Jellyfin and into Silo ends the old connection | On TV | The live connection follows the signed-in server (`LiveUserData`) |
| Editorial's genre strip stops reading on a switch | Not on TV | TV's Editorial has no genre strip |
| Silo's pictures: refetch rules | Later | Picture loading for Silo |
| Detailed logs | On TV | Settings › Diagnostics |
| The log notes a window that stops answering, and stalls | Later | A freeze watch on the main thread; stalls are in the log already |
| Quieter logs | Not on TV | Desktop's own log lines |
| A crash's note names the page | Later | TV's crash handler |
| run-dev's own data folder | Not on TV | Desktop development |
| A new logo | On TV | Since 1.1.1 |

## Later, in short

For the next TV release: a silent stream reopening with "Reconnecting…" (and the no-picture wait), a Home row that
fails alone with Try again, a guard against a quick second press landing on the next page, PIN words (lock warning, a
busy Silo not called locked), Silo's picture refetch rules, the freeze watch, and the crash note's page.
