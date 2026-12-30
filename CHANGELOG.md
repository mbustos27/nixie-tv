# Changelog

All notable changes to Nixie for TV are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and versions follow the scheme described in
[docs/RELEASING.md](docs/RELEASING.md).

Each version's section is published verbatim as its GitHub release's notes, which the app's update dialog shows. The
dialog shows only `###` headings and `-` lists (a plain paragraph shows on GitHub alone), so write everything as list
items. Start with `### Install` (the short link: people come to a release page to install), then these subsections, in
this order, omitting empty ones:

- `### New`
- `### Improved`
- `### Fixed`
- `### Known issues`

Reference issues or pull requests at the end of a line as `(#123)`; the app renders the reference separately.

Nixie's notes are in English only: [CHANGELOG.de.md](CHANGELOG.de.md) and [CHANGELOG.es.md](CHANGELOG.es.md) hold no
versions.

Nixie for TV is based on [Glacier](https://github.com/Glacier-Jellyfin/glacier-androidtv) 0.10.1. Below Nixie's own
versions, Glacier's release notes up to that version are kept as the base.

## [Unreleased]

## [1.5.5] - 2026-12-30

### Install
- On the TV: type `is.gd/nixietv` into Downloader or a similar downloader app, or enter the code `6673217` in
  Downloader. Either way you get the newest release. Nixie 1.1.0 and newer also offer this update by themselves when
  you come back to them, unless their update check is off in Settings › System
- Or download `Nixie-TV-1.5.5.apk` below and install it over 1.5.4 or an older Nixie with a file manager on the box,
  or from a computer with `adb install -r Nixie-TV-1.5.5.apk`. `Nixie-TV-1.5.5.apk.sha256` is its checksum
  (SECURITY.md shows how to compare). Your sign-ins and settings stay

### Improved
- A show whose seasons or episodes couldn't be loaded says so and offers Try again
- When the server keeps asking for a pause, Nixie asks for fewer titles at a time, and for none until the pause is over
- When a season can't be marked watched, Nixie says so

### Fixed
- Back from the player, the focus is on Play or Resume again, not on the show's name at the top of an episode's page
- Marking a title watched no longer brings its Resume button back a moment later, and a mark made on another page shows
  here too
- When another episode's page couldn't be loaded, Try again no longer shows the last episode's Play while it loads
- Subtitles the server refuses no longer stop the film: it plays without them and says so
- In a library, the sort, a filter or a tab you press keeps the focus while the list loads again
- When you move into the titles before a jump to a letter is done, the focus lands on that letter's first title
- After a jump to a letter, titles above that didn't load are asked for again, and the list below keeps loading
- Back on Home, a row that couldn't be loaded is read again, and its message goes
- Nixie no longer says a title is gone when only a web page in front of the server answered

### Known issues
- The fixes were checked with stand-in servers on an emulator, not on a TV with a real server

## [1.5.4] - 2026-12-30

### Install
- On the TV: type `is.gd/nixietv` into Downloader or a similar downloader app, or enter the code `6673217` in
  Downloader. Either way you get the newest release. Nixie 1.1.0 and newer also offer this update by themselves when
  you come back to them, unless their update check is off in Settings › System
- Or download `Nixie-TV-1.5.4.apk` below and install it over 1.5.3 or an older Nixie with a file manager on the box,
  or from a computer with `adb install -r Nixie-TV-1.5.4.apk`. `Nixie-TV-1.5.4.apk.sha256` is its checksum
  (SECURITY.md shows how to compare). Your sign-ins and settings stay

### New
- Silo: Collections has a Made by Nixie tab. Nixie makes these collections on the TV each day, from what you watched
  and what the library holds: more like a title you watched lately, what's next in its movie series, acclaimed titles
  you haven't seen, movies under 90 minutes, unfinished series, a holiday's picks in its season, and categories that
  change every week, such as Japanese Horror Movies or Sitcoms from the 1990s

### Improved
- When a list stops loading, it says why. Load the rest goes on from the last title, not from the top
- Changing the quality or the audio track is quicker while picture subtitles (PGS, VobSub, DVB) are drawn into the
  picture by the server

### Fixed
- A big library no longer stops when the server asks Nixie to wait. It says so, waits, and goes on by itself. After a
  long wait or several in a row it stops, and keeps what it has
- Collections no longer says there are none when they couldn't be loaded
- A collection you marked as watched goes back to how it was when the server didn't take it
- Silo: a collection's page no longer offers Favorite. Silo has no favorites for collections, so it always failed
- Home: a row that couldn't be loaded says so, and is no longer shown as empty
- Home: a title you removed or hid no longer comes back for a moment the next time Nixie starts
- When a title is no longer on the server, Nixie says that, not that the server refused
- Silo: a title watched to its end shows as watched on Home right away
- Silo: a title could fail to start while the last one was still closing
- Silo: picture subtitles that only the server can draw no longer make every next episode start twice in most cases
- Picture subtitles inside the video file are no longer given up on too early, and ones that can't be shown are no
  longer marked as on
- Live TV, trailers and music started right after a movie no longer go black for a moment while they play
- Going Home during a movie and starting another title changes the TV's picture mode once, not twice

### Known issues
- VobSub and DVB subtitles, and the server drawing subtitles into the picture, were tested with stand-ins only

## [1.5.3] - 2026-12-28

### Install
- On the TV: type `is.gd/nixietv` into Downloader or a similar downloader app, or enter the code `6673217` in
  Downloader. Either way you get the newest release. Nixie 1.1.0 and newer also offer this update by themselves when
  you come back to them, unless their update check is off in Settings › System
- Or download `Nixie-TV-1.5.3.apk` below and install it over 1.5.2 or an older Nixie with a file manager on the box,
  or from a computer with `adb install -r Nixie-TV-1.5.3.apk`. `Nixie-TV-1.5.3.apk.sha256` is its checksum
  (SECURITY.md shows how to compare). Your sign-ins and settings stay

### Improved
- Match frame rate: fewer black screens. After you leave a video the TV keeps the video's frame rate for 12 seconds.
  If the next video has the same frame rate, the screen does not go black at all; if it has another, the TV switches
  once. Nixie's own pages move a little less smoothly during those seconds. The TV goes back at once when you leave
  Nixie, when it goes to standby, and when you turn the setting off
- The loading tube counts at a calmer pace

### Fixed
- Silo: picture subtitles (PGS, VobSub, DVB) that are inside the video file now show when the file plays as it is.
  The TV reads them from the file, so they look as they were made. 1.5.2 said "These subtitles can't be shown on
  this TV yet" at the start of such a title
- Silo: when such subtitles can't be read from the file, Nixie asks the server to draw them into the picture, and
  says they can't be shown only when the server can't do that either

### Known issues
- Picture subtitles read from the file were seen working on one TV with one Silo server (PGS). VobSub, DVB and the
  server drawing subtitles into the picture were tested with stand-ins only

## [1.5.2] - 2026-12-28

### Install
- On the TV: type `is.gd/nixietv` into Downloader or a similar downloader app, or enter the code `6673217` in
  Downloader. Either way you get the newest release. Nixie 1.1.0 and newer also offer this update by themselves when
  you come back to them, unless their update check is off in Settings › System
- Or download `Nixie-TV-1.5.2.apk` below and install it over 1.5.0 or an older Nixie with a file manager on the box,
  or from a computer with `adb install -r Nixie-TV-1.5.2.apk`. `Nixie-TV-1.5.2.apk.sha256` is its checksum
  (SECURITY.md shows how to compare). Your sign-ins and settings stay
- There is no 1.5.1

### Fixed
- Picture subtitles (PGS, VobSub, DVB) that the server has as separate files show when you pick them. Nixie asks the
  server to draw them into the picture, so the title loads again for a moment, and the server converts the video
  while they are on. In 1.5.0 picking them showed nothing
- The same when a title starts with such subtitles on
- When the server can't draw them into the picture, the title plays without them and Nixie says "These subtitles
  can't be shown on this TV yet". It said nothing before
- The same when Nixie changes to a smaller stream while you watch and the server can't draw them in there
- Text subtitles are as before: they switch at once, with no reload. So are picture subtitles that are inside the
  video file

### Known issues
- Picture subtitles that come as separate files need the server to convert the video. A server where your profile
  may not convert plays the title without them
- After the notice, the title's subtitles are off. Picking the same subtitles again asks the server again
- Subtitles that could not be shown are not remembered: the next episode starts with what the show had before
- On a Silo server that turns such subtitles on by itself and can't draw them into the picture, the title does not
  start and shows the usual error. Nixie can't tell Silo "no subtitles" when a title starts
- The log now says, for each title played, how many subtitles are text or pictures and how each one is delivered.
  It holds no title, language or address
- The known issues of 1.5.0 still apply

### Checked before release
- 2,296 unit tests pass, and the code checks are clean
- The fix is checked against stand-ins for both kinds of server, Jellyfin and Silo, that answer as the real ones do
  by their published code and contract
- Not checked: a real TV box, a real Jellyfin server and a real Silo server. Why a server sends picture subtitles as
  separate files is known for Jellyfin from its code, not seen on a real one; for Silo it is not known. The
  emulator checks were not run: nothing they cover changed

## [1.5.0] - 2026-12-27

### Install
- On the TV: type `is.gd/nixietv` into Downloader or a similar downloader app, or enter the code `6673217` in
  Downloader. Either way you get the newest release. Nixie 1.1.0 and newer also offer this update by themselves when
  you come back to them, unless their update check is off in Settings › System
- Or download `Nixie-TV-1.5.0.apk` below and install it over 1.4.2 or an older Nixie with a file manager on the box,
  or from a computer with `adb install -r Nixie-TV-1.5.0.apk`. `Nixie-TV-1.5.0.apk.sha256` is its checksum
  (SECURITY.md shows how to compare). Your sign-ins and settings stay

### New
- Home on a Silo profile has up to three "For you" rows, each titled with Silo's own words for why. What you played or
  marked Not interested is left out, better rated titles come first, and newer ones a little higher
- A For you row that holds more than 16 titles ends with See all
- The rows are kept with Home, so they are there right after a fresh start, and they never hold up your watchlist or
  the holiday rows
- Titles keep their places until Nixie is started again or the profile changes, so Back returns to the title
  you opened

### Improved
- For you is ranked again after a night's standby: when the TV wakes on Home and the ranking is at least 12 hours old.
  The rows stay as they are while you are in one of the rows below Up next, or when you come Back from a page

### Fixed
- A title whose server sends picture subtitles (PGS, VobSub, DVB) as separate files starts without a long wait. Nixie
  read such a file as text, which could hold the start for minutes. These subtitles are now left to the server; one of
  them picked in the player may not show
- Undo in Continue watching leaves the title that came back selected. The next title could be selected instead
- Back while a library or Photos & Videos opens goes to the top bar. It could go to Home. The bar's entries work while
  the titles load

### Known issues
- The For you rows don't follow your own taste yet, as they do in Nixie for Windows
- For you is on Silo only, and is not tried on a real Silo server yet, only on the test server
- The new ranking after a night's standby is only tried with a simulated standby
- On Silo, Up next's one-year limit and the shows that "Shows you're watching again" adds apply only when Silo keeps
  Next Up as a row of its own; otherwise Up next holds the next episodes Silo lists in its Continue watching
- On Silo there is no theme music, no Seerr requests, no music, live TV or home videos, and no log upload: Silo has
  none of them
- A DTS-UHD track (DTS:X Profile 2, found in some streaming files, not on Blu-ray) may play without sound on a box
  that has no decoder for it; DTS and DTS-HD play through Nixie's own decoder
- Silo seek previews are not tried on a real Silo server yet, only on the test server
- Going from an episode to its show with the trail or the card's menu, and to an episode again, opens a new page
  each time: Back then steps through every one of them
- This build was not run on a real TV box. See "Checked before release"

### Checked before release
- 2,286 unit tests pass, and the code checks are clean
- Every check below ran on an Android TV emulator, not on a TV. Drive-in, Cinematic and Editorial passed all 53
  each, 159 in all: For you (4), rows (10), short rows (3), menus (4), Back (8), fewer clicks (6), the first focus
  of every page kind (4), the episode trail (5), text and pictures (4), the top bar (2), a library's order (2) and
  Photos & Videos (1). Continue watching's Remove and Undo and Back while a library opens are among them
- The emulator itself crashed three times in Cinematic and three times in Editorial. One check in each of them had
  no result of its own for that reason, and passed when run again by itself
- Not checked: a real TV box, and For you and seek previews on a real Silo server. The emulator's sign-in, search
  and playback checks were not run: their code is as in 1.4.2

## [1.4.2] - 2026-12-27

### Install
- On the TV: type `is.gd/nixietv` into Downloader or a similar downloader app, or enter the code `6673217` in
  Downloader. Either way you get the newest release. Nixie 1.1.0 and newer also offer this update by themselves when
  you come back to them, unless their update check is off in Settings › System
- Or download `Nixie-TV-1.4.2.apk` below and install it over 1.4.1 or an older Nixie with a file manager on the box,
  or from a computer with `adb install -r Nixie-TV-1.4.2.apk`. `Nixie-TV-1.4.2.apk.sha256` is its checksum
  (SECURITY.md shows how to compare). Your sign-ins and settings stay

### New
- An episode's page shows where it sits, over its title: the show, the season, the episode. The show and the season
  are one press each, one Up from Play. The season opens the show on that season with the episode already focused.
- Holding OK on an episode in Continue watching or Up next, on Home and in See all, has "Go to Season 2" and
  "Go to show" in its menu, one Up from Cancel.

### Improved
- The menu on a Continue watching or Up next card names the episode ("S8 E17") under the show, and says what
  Remove or Hide show does only while the focus is on that button. Remove is no longer filled in the accent: the
  focused button is the only filled one.
- The episode trail is larger, and the episode you are on is written as brightly as the page's other text.
- Only the button the focus is on is filled with the accent color. Play and the other main buttons keep a tint and
  a heavy outline in that color while the focus is elsewhere, so a page no longer shows two filled buttons, and Play
  does not look like a Favorite or Watched button that is turned on.
- An episode's number is written one way everywhere: "S3 E4". Up next cards and the top of Home wrote "S1 · E4".
- On an episode's page, a small arrow at the end of the trail shows that Up leads there while Play has the focus.

### Fixed
- A show's or film's page keeps the focus on Play when it opens. It could move to Favorite a moment later, and an
  episode's page opened a second time could start on its show's crumb.
- "Go to show" from an episode lands on that season's tab on the show's page, not on a button.
- Drive-in: text and buttons no longer run under the outdoor screen. A show's or film's text ends before the
  screen, and an episode's page has no screen behind its text.
- Drive-in: an episode's number is one tube ("21", not "2 1"), and an episode's length is readable over a bright
  picture.
- A page no longer draws empty boxes after the quality badge when its audio and subtitle chips have no room.
- Up next works on Silo profiles that mix next episodes into Continue watching: Home shows those episodes in Up
  next, and Continue watching keeps only what you are part-way through. This reverses 1.2's rule for such profiles.
- With "shows you're watching again" off, Up next on Silo leaves out the next episode of a show you're watching
  again.
- The TV's home screen row lists what you are part-way through first, then next episodes.
- A person's page opens on "Search library", and a collection with nothing to play opens on its first title. Both
  could open on Favorite, where a first press of OK changed something.
- Drive-in and Editorial: the picture at the top of Home is shown whole, above the first row. The row's cards
  covered its lower half.
- Undo pressed right after Remove from Continue watching keeps the title in the row. It could disappear until Home
  was loaded again. Its place was not lost.
- See all of Continue watching or Up next on Silo says so, with Retry, when part of the row could not be read. It
  showed the part it had as if that were the whole row.

### Known issues
- On Silo, Up next's one-year limit and the shows that "Shows you're watching again" adds apply only when Silo keeps
  Next Up as a row of its own; otherwise Up next holds the next episodes Silo lists in its Continue watching
- On Silo there is no theme music, no Seerr requests, no music, live TV or home videos, and no log upload: Silo has
  none of them
- A DTS-UHD track (DTS:X Profile 2, found in some streaming files, not on Blu-ray) may play without sound on a box
  that has no decoder for it; DTS and DTS-HD play through Nixie's own decoder
- Silo seek previews are not tried on a real Silo server yet, only on the test server
- Going from an episode to its show with the trail or the card's menu, and to an episode again, opens a new page
  each time: Back then steps through every one of them, as "Go to show" did in 1.4.1
- This build was not run on a real TV box. See "Checked before release"

### Checked before release
- 2,162 unit tests pass, and the code checks are clean. New among them: every text drawn over a picture is measured
  against a white and a black picture in each theme's four palettes, in English, German and Spanish, and Play at
  rest is measured against a button that is turned on
- Every check below ran on an Android TV emulator, not on a TV. Drive-in, Cinematic and Editorial passed all 39
  each, 117 in all: the first focus of every page kind (4), the episode trail (5), fewer clicks (5), text and
  pictures (4), menus (4), Back (8) and rows (9). Continue watching's Remove and Undo, which failed in 1.4.0 and
  1.4.1, passes
- On a real TV box: a test copy of an earlier build of this release was walked by hand in the three themes, its pages
  and menus only. The final build was not installed on a box
- Not checked: Silo seek previews on a real Silo server

## [1.4.1] - 2026-12-19

### Install
- On the TV: type `is.gd/nixietv` into Downloader or a similar downloader app, or enter the code `6673217` in
  Downloader. Either way you get the newest release. Nixie 1.1.0 and newer also offer this update by themselves when
  you come back to them, unless their update check is off in Settings › System
- Or download `Nixie-TV-1.4.1.apk` below and install it over 1.4.0 or an older Nixie with a file manager on the box,
  or from a computer with `adb install -r Nixie-TV-1.4.1.apk`. `Nixie-TV-1.4.1.apk.sha256` is its checksum
  (SECURITY.md shows how to compare). Your sign-ins and settings stay

### Fixed
- "Still watching?" answers on the first press: OK on Continue plays the next episode, and Back stops. Before, the
  first OK only moved the highlight onto Continue, and Back needed a second press
- The seek bar's picture no longer covers the Skip button. When the picture would reach it near the end of a title,
  the button stands above the picture

### Known issues
- On Silo, Settings' "Shows you're watching again" and Up next's one-year limit apply only when Silo keeps Next Up as a
  row of its own; otherwise Continue watching is Silo's row as Silo has it
- On Silo there is no theme music, no Seerr requests, no music, live TV or home videos, and no log upload: Silo has
  none of them
- A DTS-UHD track (DTS:X Profile 2, found in some streaming files, not on Blu-ray) may play without sound on a box
  that has no decoder for it; DTS and DTS-HD play through Nixie's own decoder
- Silo seek previews are not tried on a real Silo server yet, only on the test server

### Checked before release
- 1,999 unit tests pass (5 of them new, for the Skip button's position), and the code checks are clean
- On the Android TV emulator, the basics checks in Drive-in, Cinematic and Editorial: 167 of 168 passed. The seek
  bar's picture over the Skip button (1 per theme), "Still watching?" (3 per theme: OK, Back, no answer), play once,
  Back (8 per theme) and fewer clicks (5 per theme) passed in all three themes
- The one check that did not pass is Continue watching's Remove and Undo in Drive-in: after Undo the title is not
  back in the row. It fails the same way on 1.4.0, so it is not from this release
- Not checked: the fixes on a real TV box, and Silo seek previews on a real Silo server

## [1.4.0] - 2026-12-18

### Install
- On the TV: type `is.gd/nixietv` into Downloader or a similar downloader app, or enter the code `6673217` in
  Downloader. Either way you get the newest release. Nixie 1.1.0 and newer also offer this update by themselves when
  you come back to them, unless their update check is off in Settings › System
- Or download `Nixie-TV-1.4.0.apk` below and install it over 1.3.0 or an older Nixie with a file manager on the box,
  or from a computer with `adb install -r Nixie-TV-1.4.0.apk`. `Nixie-TV-1.4.0.apk.sha256` is its checksum
  (SECURITY.md shows how to compare). Your sign-ins and settings stay

### New
- "Still watching?": after 3 episodes in a row, or 2.5 hours without a button press, Nixie asks before it plays the
  next episode (a 30 second prompt at the episode's end). On by default; Settings › Playback has a switch per profile.
  The same rule as Nixie for Windows 1.15
- Silo's own seek previews: on a Silo server, moving along the seek bar shows the picture for that spot, as Nixie for
  Windows does. Before, the bar showed only the time
- The Skip button says how long it skips: "Skip intro (0:45)"

### Improved
- The library grid and Home are smoother on a 2 GB box. On the test box, frames over 33 ms in the grid fell from about
  140 to about 68 and the slowest tenth of frames from 55 to 39 ms; On a 2 GB emulator, Home left alone redraws about
  125 times in 15 seconds instead of 960. A card now composes only when its own values change, backdrops that moved every frame move in
  steps, still scenes are drawn once, and the pictures' memory is a tenth of the heap (at most 32 MB) on a box with
  2.5 GB of RAM or less
- Nixie writes a stall log: a frame of 100 ms or more gets a line saying where its time went, and leaving a screen logs
  how many frames were slow. Screens are named by kind only, never by title
- Back over the next-episode countdown stops it and stays on the episode
- A stream that stops sending early is opened again at the same spot, up to 3 times, before Nixie steps down to a
  smaller quality
- Report a problem also fills in the form's Theme

### Fixed
- The top bar no longer flashes a Music tab before the server answers
- A password sign-in on Silo no longer says "Signed in with Quick Connect"
- "Next" comes back on an episode page when the episode list loads late
- Home's seasonal row keeps at most what Silo can send, so a server that ignores the row's limit no longer stalls a
  2 GB box on memory

### Known issues
- On Silo, Settings' "Shows you're watching again" and Up next's one-year limit apply only when Silo keeps Next Up as a
  row of its own; otherwise Continue watching is Silo's row as Silo has it
- On Silo there is no theme music, no Seerr requests, no music, live TV or home videos, and no log upload: Silo has
  none of them
- A DTS-UHD track (DTS:X Profile 2, found in some streaming files, not on Blu-ray) may play without sound on a box
  that has no decoder for it; DTS and DTS-HD play through Nixie's own decoder
- The seek bar's picture can sit over the Skip button's prompt when both show near the end of a title
- Silo seek previews are not tried on a real Silo server yet, only on the test server

### Checked before release
- 1,994 unit tests pass, and the basics gate passes on the emulator in Drive-in, Cinematic and Editorial: 42 of 42 checks (play once 3, Back 24, fewer clicks 15)
- Not checked: Silo seek previews on a real Silo server, and the seek bar's picture over the Skip button's prompt

## [1.3.0] - 2026-12-10

### Install
- On the TV: type `is.gd/nixietv` into Downloader or a similar downloader app, or enter the code `6673217` in
  Downloader. Either way you get the newest release. Nixie 1.1.0 and 1.2.0 also offer this update by themselves when
  you come back to them, unless their update check is off in Settings › System
- Or download `Nixie-TV-1.3.0.apk` below and install it over 1.2.0 or 1.1.0 with a file manager on the box, or from a
  computer with `adb install -r Nixie-TV-1.3.0.apk`. `Nixie-TV-1.3.0.apk.sha256` is its checksum (SECURITY.md shows
  how to compare). Your sign-ins and settings stay

### New
- Nixie has its own color: the warm orange glow of its logo. It is now the color of every theme, on the focus glow,
  buttons, the chosen tab, progress bars, switches and the player's controls
- A new logo: the glowing N tube on a warm charcoal plate, on the TV's home screen, the banner and the sign-in page.
  Inside the app the tube glows in the color you pick, and in Nixie's orange with the theme's own
- Pick your own color, in Settings › Appearance › Accent color: Nixie (the default), the theme's own, or Red, Amber,
  Green, Teal, Blue, Violet or Pink, the same nine as Nixie for desktop
- The color you pick reaches the whole theme, not only the buttons: Editorial's striped rule, headings and numbers,
  Drive-in's light bulbs, signs and star ratings, Cinematic's headings and horizon line. Drive-in's whole evening sky
  takes it too: the sky, the sun, the stars, the hills and the projector's beam. Pick "Theme's own" for the theme's
  original pink
- Palettes, in Settings › Appearance › Palette: each theme comes in four sets of background colors, the same as Nixie
  for desktop. Drive-in: Sunset (its own), Dusk, Diner, Midnight. Cinematic: Velvet (its own), Noir, Sepia, Steel.
  Editorial: Rose (its own), Paper, Ink, Graphite. A palette changes the backgrounds, panels and borders; your
  pictures and the player stay as they are
- Each theme keeps its own color and palette, and a change shows at once

### Improved
- Text stays easy to read with every color and palette: words in the picked color are lightened where needed, and
  text on a colored button is black or white, whichever reads better
- The color swatches in Settings show their names only

### Known issues
- On Silo, Settings' "Shows you're watching again" and Up next's one-year limit apply only when Silo keeps Next Up as a
  row of its own; otherwise Continue watching is Silo's row as Silo has it
- On Silo there is no theme music, no Seerr requests, no music, live TV or home videos, and no log upload: Silo has
  none of them
- A Silo profile picture that Silo names only as one of its presets shows the initial
- A stream that stops sending is not reopened by itself yet, as Nixie for Windows 1.12.5 does: after 8 seconds Nixie
  steps down to a smaller quality (on Silo it reopens the stream once), and with nothing smaller the player keeps
  waiting
- A wrong Silo PIN doesn't say yet that more wrong ones lock the profile for a while
- A DTS-UHD track (DTS:X Profile 2, found in some streaming files, not on Blu-ray) may play without sound on a box
  that has no decoder for it; DTS and DTS-HD play through Nixie's own decoder
- The player keeps each theme's own background colors whatever the palette, as Nixie for desktop's does

### Checked before release
- Every test passes, 1,928 of them (app 879, data 798, player 93, the Jellyfin client 39, updater 34, design system
  31, themes 49, logs 5; 10 skipped), and the code checks are clean
- With each change taken out again, its tests failed: Nixie as the default, the theme colors in the accent and the
  logo's glow 8 tests; the player's rim 1; a damaged saved color 1; the logo under "Theme's own" 1
- Every theme color in the theme's own pink is found by a test over all the themes' code, and each one left as it is
  says why (the accent itself, backgrounds that follow the palette, the sign-in pictures)
- On the Android TV emulator, the TV basics checks this release could touch, in Cinematic and Editorial: Home's two
  rows to their last title, Up next's OK and menu, Continue watching's menu with Remove and Undo, staying signed in
  after a restart (password and Quick Connect), Back from a film to Home, and a server that refuses to convert: 18 of
  18 passed
- On the emulator, each theme with Nixie and with Green on its own palette, and with Nixie on Midnight, Steel and Ink:
  Home, a row and a card in the color picked, the backgrounds in the palette; the sign-in page's logo on its plate.
  One Drive-in card was covered by the emulator's own "Set up Device Lock" prompt
- Not seen on a real TV: the colors were checked on the emulator only

## [1.2.0] - 2026-12-09

### Install
- On the TV: type `is.gd/nixietv` into Downloader or a similar downloader app, or enter the code `6673217` in
  Downloader. Either way you get the newest release. Nixie 1.1.0 also offers this update by itself when you come back
  to it, unless its update check is off in Settings › System
- Or download `Nixie-TV-1.2.0.apk` below and install it over 1.1.0 with a file manager on the box, or from a computer
  with `adb install -r Nixie-TV-1.2.0.apk`. `Nixie-TV-1.2.0.apk.sha256` is its checksum (SECURITY.md shows how to
  compare). Your sign-ins and settings stay

### New
- OK on a Continue watching or Up next card plays it, episodes too. Holding OK (or the menu key) opens the card's menu:
  Details opens its page, and on a title you started Remove takes it out of Continue watching
- Hide show, on Silo: hold OK on an episode in Continue watching or Up next and pick Hide show. The whole show leaves
  both rows until you watch it again, and Undo puts it back. If a watch service is connected to Silo, Silo may tell it
  you dropped the show; the menu says so before you pick it
- Your watchlist, on Silo: Home has a row of the newest titles on the profile's watchlist, after Up next. OK on one
  opens its page
- Holiday rows, on Silo: Silo's seasonal picks come to Home in Nixie's own rows and order: Halloween in October,
  Thanksgiving from 1 November to Thanksgiving Day, Christmas from 20 November to the end of December. A holiday's row
  shows only once Silo's own seasonal row is on that holiday, and out of season there is no row
- See all, on Silo: a row that holds more than Home shows ends with See all, which opens the whole row on its own page
  (Continue watching and Up next go past their 16 titles there, up to 200; a longer row says "200+"). On that page OK
  on a Continue watching or Up next card plays it and holding OK opens its menu with Details, as on Home
- Home keeps its look with these rows: they come up a row at a time as you go down to them, and Home goes back to
  Continue watching, each row at its first title, when you leave the rows. A title or a whole row that goes while you
  are on it hands its place to the one beside it
- An episode's page has "Go to show", and the show's season chips sit above its episodes: a chip lists that season's
  episodes
- An X beside Skip intro, Skip recap and Skip credits hides the button for the rest of that part without skipping.
  Back over the button does the same. It stays hidden when you go back into that part of the title; the next part
  shows its own button, and another title shows them all again
- Subtitles on or off are kept for each profile when Nixie or the TV restarts, with the language last turned on. A
  show or film with its own kept choice keeps that one. With Settings' "Use the subtitles of the last title" off,
  nothing is kept
- Search opens on the system keyboard's key: press OK and type, or speak where the TV's keyboard has a microphone
  key. Back from the results comes back to that key
- The TV can open Nixie's search with words: Android's search and Google's "search in an app" open the search page
  with them. The remote's search key opens it while Nixie is in front, except in a film, a trailer or Live TV and on
  the search page itself, where the key does what the TV does with it
- "Who's watching" shows a Silo profile's picture when Silo has one; the initial stands in otherwise
- On Silo, a quality that stepped down because the stream stalled steps back up when the connection has room to spare
  again. A play that never stepped down stays as it is

### Improved
- Back from a library's titles, Live TV or a folder (in the gallery view too) goes up to the top bar first, on the page
  you are on; Back there goes Home
- The player's info menu opens on the tab you used last
- On Silo, the Collections page opens at once when it was opened a little earlier (it is read again behind it, and
  what changed shows in place), and its first open reads the libraries' collections side by side
- Less work waits on the screen at a start: the app's font is read beside the start, and on Silo Home's rows are read
  and made into cards in the background. The first screen itself still takes as long to draw as before
- The Silo sign-in page says plainly where to go and what to enter there
- Settings: the subtitle language, the fixed start profile and Home's rows say what they change
- The clocks in the music player and in Live TV follow the TV's 12- or 24-hour setting
- A new launcher icon and banner
- Nixie's log names how each play's sound reaches the TV: the track, the decoder that plays it (the box's or Nixie's
  own, by name) or that it is sent whole, and which formats the TV or receiver lists
- Nixie's log says what paused or played a title (OK on the picture or on the seek bar, the Play/Pause button, or the
  remote's Play/Pause, Play or Pause key) and what Continue watching and Up next showed: whether Silo has the row, how
  many titles are in progress and how many are next episodes, and how many were left out and why. It never names a
  title or a server

### Fixed
- DTS and DTS-HD titles start in surround. On some boxes, among them the onn 4K Plus, a DTS-HD 5.1 title started in
  stereo: the box's own DTS decoder gave 2 of its 6 channels, and only a switch of the audio track brought the rest.
  DTS that the box has to decode now always goes to Nixie's own decoder, from the start, with all its channels. Where
  the TV or receiver takes DTS whole, it is still sent whole
- No sound on some films and shows with TrueHD sound (as on many Blu-ray copies) when the TV or receiver does not take
  TrueHD. With Settings › Audio › "TrueHD and DTS-HD" on Nixie (the default), Nixie now sends the whole stream only
  when the TV or receiver lists that format, and otherwise lets the box's own sound output play it. DTS-HD the same
- With "TrueHD and DTS-HD" on E-AC-3, the server now converts TrueHD and DTS-HD whenever the TV or receiver does not
  list them, so the sound arrives as surround the TV takes. On Silo it converts TrueHD only: DTS-HD comes as it is, as
  before
- Where the TV or receiver takes sound as PCM in fewer channels than a title has (many TVs take PCM in stereo only),
  the surround sound the server converts during a title (after a quality change) now reaches it whole, with all its
  channels, also when the box decodes the title's own sound
- Whether a title's sound is decoded on the box or sent on whole is now decided from the sound track that plays, not
  from whichever track started first
- The playback check (Settings › Diagnostics) no longer passes TrueHD that would reach a TV that does not list it: it
  says the TV does not take it, or that the box converts it
- One press is one pause or play. OK held on the picture or on the seek bar paused and played again and again while
  held, and so did a held Play/Pause key; now each press pauses or plays once. Play only plays and Pause only pauses,
  and the remote's Play/Pause, Play and Pause keys also work with the info panel open. An OK still held from a title's
  Play presses nothing in the player until you press it again
- Watched or Favorite on a title's page that the server didn't take says so: the server refused it, is busy just now,
  or couldn't be reached. The button used to go back without a word
- A show paused on Silo for a long time no longer starts playing by itself when Silo ends the paused play: it stays
  paused, and Play goes on from that spot
- Continue watching on a Silo server shows what Silo's own page shows there, in the same order, next episodes of your
  shows beside what you're partway through. Nixie moved those episodes to Up next, so someone with one film started
  and five shows to carry on saw one card in Continue watching. Up next lists Silo's own Next up row when your Silo
  profile keeps it separate, and otherwise says that Silo lists next episodes in Continue watching. A title is never in
  both rows
- On Silo, Continue watching and Up next list everything, on Home and in the TV's own Continue watching row: since 1.1
  they stopped together at the number of titles Silo's own Continue watching row is set to show, so the TV's row could
  drop from 34 titles to 20. The TV's row now takes up to 20 titles you're partway through and 20 next episodes, in
  Silo's order
- A next episode in Continue watching says "Next episode" where a title you started says its time left. Holding OK on
  it offers Hide show and no Remove: there is no place in it to clear. A favorite no longer takes it out of the row;
  watching it does. When you watch a show again, Silo may send its next episode marked as watched: it stays in the row
  too, and in Up next
- A title you're watching again stays in Continue watching, at your place in it. Silo keeps a film or episode you
  watched before marked as watched while you watch it again, and Nixie took that mark to mean finished (unless
  Settings' "Shows you're watching again" was on)
- Continue watching is always your films and shows. Silo's Continue listening and Continue reading rows look the same
  to an app, and Nixie could take your audiobooks' row. Nixie now picks the one for films and shows, and leaves out
  anything in it that it can't play
- On Home, a card that kept the focus while the title before it left its row (a show that moved on while you
  watched) could sit mostly off the screen; it comes back into view
- Settings › Audio and Subtitles: a server that is down behind its address says the server cannot be reached, and a
  server that answers without the audio and subtitle language settings says it gave none

### Known issues
- On Silo, Settings' "Shows you're watching again" and Up next's one-year limit apply only when Silo keeps Next Up as a
  row of its own; otherwise Continue watching is Silo's row as Silo has it
- On Silo there is no theme music, no Seerr requests, no music, live TV or home videos, and no log upload: Silo has
  none of them
- A Silo profile picture that Silo names only as one of its presets shows the initial
- A stream that stops sending is not reopened by itself yet, as Nixie for Windows 1.12.5 does: after 8 seconds Nixie
  steps down to a smaller quality (on Silo it reopens the stream once), and with nothing smaller the player keeps
  waiting
- A wrong Silo PIN doesn't say yet that more wrong ones lock the profile for a while
- A DTS-UHD track (DTS:X Profile 2, found in some streaming files, not on Blu-ray) may play without sound on a box
  that has no decoder for it; DTS and DTS-HD play through Nixie's own decoder

### Checked before release
- Every test passes, 1,876 of them (app 859, data 798, player 93, the Jellyfin client 39, updater 34, themes 45,
  logs 5, design system 3; 10 skipped), and the code checks are clean
- With each fix taken out again, its tests failed: DTS at the first start 3 of 4, one press is one pause or play 4 of
  5, the Watched and Favorite words 2 of 3
- On the Android TV emulator, the TV basics gate: in Drive-in all 50 checks passed; in Cinematic and Editorial the
  checks this release touches (Back, fewer clicks, a refused transcode, DTS at the first start, one press) passed.
  Three were rerun on their own and passed: one flaky, two covered by the emulator launcher's own "Set up Device
  Lock" prompt
- A DTS test sample started on FFmpeg's decoder in all three themes (the player's "Audio path" line names it)
- Holding OK on the picture paused once and stayed paused in all three themes
- Not seen on a real TV, receiver or the onn box itself: the tests run Media3's own track choice over decoders listed
  the way the box lists them
- The builds folded in: 1.2.0's gate passed 150 of 150 in all three themes, 1.2.1's 18 of 18 picked checks

## [1.1.0] - 2026-12-04

### Install
- On the TV: type `is.gd/nixietv` into Downloader or a similar downloader app, or enter the code `6673217` in
  Downloader. Either way you get the newest release. Nixie 1.0.3 also offers this update by itself when you come back
  to it, unless its update check is off in Settings › System
- Or download `Nixie-TV-1.1.0.apk` below and install it over 1.0.3 with a file manager on the box, or from a computer
  with `adb install -r Nixie-TV-1.1.0.apk`. `Nixie-TV-1.1.0.apk.sha256` is its checksum (SECURITY.md shows how to
  compare). Your sign-ins and settings stay

### New
- Silo, fully native: on a Silo server Nixie now uses only Silo's own API, never its Jellyfin address. Sign-in (a code
  or a name and password), "Who's watching" with each profile's own PIN, Home's rows, the libraries and their A-Z rail,
  collections and box sets, a title's page, seasons and episodes, people, search, favourites, watched marks, playback
  with seeking, audio and subtitles, resume points, the next episode, live updates and the TV's home screen rows all
  come from Silo itself
- A Silo profile stays signed in when the app or the TV restarts, and switching between an account's profiles needs no
  new sign-in
- A Silo profile with a PIN asks for it again every time Nixie starts, also when it opens from the TV's home screen.
  Until the PIN is given, the home screen shows none of that profile's titles. While Nixie keeps running, going back
  to it needs no PIN
- Large Silo libraries open at once and scroll page by page; a letter on the A-Z rail jumps straight there
- An age limit set on this TV for a Silo profile hides the titles above it everywhere: lists, Home, search and the
  TV's home screen rows. Episodes count with their show's rating
- Servers you signed in to through Nixie 1.0.2's Silo sign-in move over by themselves: each profile signs in to Silo
  once more, and everything saved on the TV stays

### Improved
- "Who's watching", the server list and Settings name a Silo server's build ("Silo 0a631fb9"), never a Jellyfin
  version
- When a Silo server needs a newer Nixie, Nixie says so in plain words

### Known issues
- On Silo there is no theme music, no Seerr requests, no music, live TV or home videos, and no log upload: Silo has
  none of them
- During playback on Silo, Nixie can move to a lower quality when the stream stalls, but not back up during the same
  play
- Silo profile pictures aren't shown yet; the profile's initial is

### Checked before release
- Every test passes (app, data, player, updater, design system and the Jellyfin client, with the Jellyfin tests
  unchanged), and the code checks are clean
- On the Android TV emulator against a local test Silo: sign-in by code and by password, "Who's watching" with a PIN
  profile, Home, a library and its A-Z rail, a film, a show's seasons and episodes, search, playing a film (seek,
  subtitles, stop, resume) and an episode into the next two, a restart (the PIN profile asked its PIN again, a profile
  without one opened straight away), and the home screen's Continue watching row.
  The server's own log counted no request to its Jellyfin address
- On a test server with 25,000 films: paging, the A-Z rail and a 12+ age limit (15,046 titles shown, list, count and
  letters agreeing)
- The Jellyfin path: the basics checks on the emulator, unchanged from 1.0.3

### Released
- 2026-12-04 at 9:46 AM, signed with the release key (certificate db0f2377…) by the owner's sign-when-ready script at
  9:12 AM. The APK is built from `a1314bc5`, whose tree the tag `e8d7ab2a` holds with only README, brand files and
  this date added. CI failed there on one test that checked too early after a stop; `e0d97917` makes it wait, test
  code only, with CI green. All three files' digests on GitHub matched the local files, and `is.gd/nixietv` leads to 1.1.0
  (checked at 9:47 AM)

## [1.0.3] - 2026-12-01

### Install
- On the TV: type `is.gd/nixietv` into Downloader or a similar downloader app, or enter the code `6673217` in
  Downloader. Either way you get the newest release. Nixie 1.0.2 also offers this update by itself when you come back
  to it, unless its update check is off in Settings › System
- Or download `Nixie-TV-1.0.3.apk` below and install it over 1.0.2 with a file manager on the box, or from a computer
  with `adb install -r Nixie-TV-1.0.3.apk`. `Nixie-TV-1.0.3.apk.sha256` is its checksum (SECURITY.md shows how to
  compare). Your sign-ins and settings stay

### New
- Trailers for titles the server lists none for: on a film's or show's page, Trailer now looks one up on TMDB when you
  press it (in the app's language, then English, then the film's own language, so foreign films and anime find theirs
  too). Nothing is asked while you browse, and Back while it looks stops it. "No trailer found" says so when TMDB has
  none, and the screen says when TMDB didn't answer or a server's trailer couldn't be loaded. On from the start;
  Settings › Playback › Look up trailers on TMDB turns it off. Settings › System › About credits TMDB

### Improved
- The log says how many titles Nixie has on the TV's home screen row (Watch Next) after each change, and how many of
  them the home screen hides, so a problem with that row can be seen in the log

### Fixed
- The update check: Nixie checked once per run of the app, and a TV keeps the app running in the background for days,
  so a new release could go unnoticed (1.0.1 was never offered on a box until 1.0.2 was installed by hand). Coming back
  to Nixie now checks again when the last check is six hours old or more, and a quarter of an hour after one that
  failed

### Released
- 2026-12-01 at 1:36 PM, signed with the release key (certificate db0f2377…). The APK is built from `ae18d813`, and the
  tag `487e17a5` adds only a CI workflow change, with CI green there. All three files' digests on GitHub matched the
  local files, and `is.gd/nixietv` and the Downloader code `6673217` both lead to 1.0.3

## [1.0.2] - 2026-11-29

### Install
- On the TV: type `is.gd/nixietv` into Downloader or a similar downloader app, or enter the code `6673217` in
  Downloader. Either way you get the newest release. Nixie 1.0.1 also offers this update by itself at its next start,
  unless its update check is off in Settings › System
- Or download `Nixie-TV-1.0.2.apk` below and install it over 1.0.1 with a file manager on the box, or from a computer
  with `adb install -r Nixie-TV-1.0.2.apk`. `Nixie-TV-1.0.2.apk.sha256` is its checksum (SECURITY.md shows how to
  compare). Your sign-ins and settings stay

### New
- Silo servers: type a Silo server's own address and sign in with a code shown on the TV (or a name and password), pick
  a profile and its PIN, and Nixie signs you in through the server's Jellyfin address

### Improved
- When a server asks you to wait (too many tries, or busy), Nixie says so in plain words and for how long, in sign-in,
  Quick Connect and playback
- Older Silo servers that report version 10.12.0 are accepted

### Fixed
- Libraries of more than 2,000 titles on Silo no longer lose every second thousand of the A-Z index, and a collection's
  members, a person's credits and the list of all collections show every title (Silo answers 24 at a time)
- A title whose file has its own id on Silo opens with the chosen audio and subtitle; a refused stream over the
  account's limit says so instead of failing without a word
- CI's lint check is green again (the clock's language no longer falls back to the device default)
- Updated a build-only library (`wire-runtime`, used by the start-up profile generator) to 6.4.5 for a security fix

### Released
- 2026-11-29 at 11:23 AM, signed with the release key (certificate db0f2377…), from `cab925b5` with CI green. All
  three files' digests on GitHub matched the local files, and `is.gd/nixietv` and the Downloader code `6673217` both
  lead to 1.0.2

## [1.0.1] - 2026-11-28

### Install
- On the TV: type `is.gd/nixietv` into Downloader or a similar downloader app, or enter the code `6673217` in
  Downloader. Either way you get the newest release. Nixie 1.0.0 also offers this update by itself at its next start,
  unless its update check is off in Settings › System
- Or download `Nixie-TV-1.0.1.apk` below and install it over 1.0.0 with a file manager on the box, or from a computer
  with `adb install -r Nixie-TV-1.0.1.apk`. `Nixie-TV-1.0.1.apk.sha256` is its checksum (SECURITY.md shows how to
  compare). Your sign-ins and settings stay

### Improved
- Settings › System shows the short link `is.gd/nixietv` and the Downloader code, for installing Nixie on another TV
- "Ends at", the player's clock and the trailer's clock follow the TV's 12- or 24-hour setting; they were always
  24-hour

### Fixed
- With the bitrate at Auto, nothing played on some servers: when the connection seemed too slow for a title, Nixie
  asked for a smaller stream, and a server that won't make one (one where your account may not convert videos)
  refused it, which ended playback. Now the original plays, and Nixie says so: it may pause to load. Nixie remembers
  that server's answer for a day, so the next titles start without asking. If the connection drops the original, Nixie
  opens it again where it was, up to three times
- The connection test read a home Wi-Fi link as far slower than it was: the wait for the server's first answer
  counted as a slow connection, and one slow reading was the whole test. It now times the data itself, and measures a
  second time, the better reading counting, unless the first already showed a slow connection clearly

### Known issues
- The music player's and Live TV's clocks are still 24-hour, whatever the TV's setting
- CI's Android lint check was red on this release's commit, on one line of the new clock code: a fallback to the
  system language for when the screen's language list is empty. On Android that list always has a first entry, so the
  fallback never runs, and the clock follows the TV's setting as described. 1.0.2 drops the fallback, with CI green.
  Unit tests, detekt, the licence check and the security scan passed

### Released
- 2026-11-28 at 2:31 PM, signed with the release key (certificate db0f2377…), from `258744da`. All three files'
  digests on GitHub matched the local files, and `is.gd/nixietv` and the Downloader code `6673217` both lead to
  1.0.1

## [1.0.0] - 2026-11-25

### Install
- On the TV: type `is.gd/nixietv` into Downloader or a similar downloader app, or enter the code `6673217` in
  Downloader. Either way you get the newest release. Android asks once to let that app install apps
- Or download `Nixie-TV-1.0.0.apk` below and install it with a file manager on the box, or from a computer with
  `adb install Nixie-TV-1.0.0.apk`. `Nixie-TV-1.0.0.apk.sha256` is its checksum (SECURITY.md shows how to compare)
- You need Android TV or Google TV, Android 9 or newer, on an ARM box (32- or 64-bit), and an account on a Jellyfin
  server, version 12.0 or newer
- Nixie for TV installs beside Glacier and doesn't share its settings. It is not in an app store

### What Nixie for TV is
- A free, open-source Jellyfin app for Android TV and Google TV: Nixie's themes on the big screen, with a player built
  for the remote. It is the TV sibling of Nixie for Windows
- It is based on Glacier, by Glacier's authors, under the GPL-3.0: Glacier brings sign-in, libraries, item pages,
  search, the player, profiles, music, photos and live TV. Please report problems in Nixie for TV here, not to
  Glacier's authors: they can't fix Nixie
- No account, analytics, ads or telemetry. PRIVACY.md lists everything that leaves the box, and to where

### New
- Three themes, switched at once in Settings › Appearance › Theme, keeping your place: Drive-in, the default (a
  desert-sunset palette, warm glass, a two-tone neon focus ring and nixie tubes for numbers), Cinematic (a night-dark
  page and a white-rimmed focus frame in a wide glow) and Editorial (an ink page, serif headings and a printer's
  double rule for focus)
- Home is Continue watching, then Up next. Collections has its own place in the top bar, sorted A to Z or Z to A
- Big libraries open fast: the first page shows while the rest loads, and the A–Z rail jumps without reading the whole
  library first
- Search shows each kind of result as it arrives
- Playback on the box's own decoders: 4K, HDR10 and Dolby Vision where the TV shows them, DTS and TrueHD decoded in the
  app when the box can't, styled ASS subtitles, trickplay, frame-rate matching and the next-episode countdown
- The player lets go in standby and comes back paused where you were
- Skips for intros and credits: from the server, from the file's chapters, and learned from what you skip by hand.
  Looking them up online stays off until you turn it on in Settings › Playback
- Continue watching: hold OK on a title to remove it, with Undo for 10 seconds. The same row can show on the TV's home
  screen where the home screen supports it (Settings › Home turns it off)
- Trailers from the server, or from YouTube
- Quick Connect first when the server offers it, a password otherwise; profiles with PINs and age limits; a saved
  server can be removed from the TV (hold OK on its card, or press Menu)
- Your Nixie settings follow you: each profile keeps a copy on the server, so they come back after a reinstall or on
  another TV
- Music, photos, live TV with a guide, and requests where the server offers Seerr
- Report a problem (Settings › System › Diagnostics) shows a code that opens this repository's issue form on a phone,
  with the app's and the server's versions filled in. Download log on the network hands the log to a phone on the
  same network, with server addresses and names, signed-in users' names, passwords and tokens taken out
- Updates from this repository's releases: Nixie checks at every start (Settings › System turns it off), shows the
  notes, and installs only when you choose Update now, after checking the download's SHA-256, package and version
- English, German and Spanish, following the TV's language

### Tested
- Every release passes the basics gate first: on an emulator, with the remote's keys, against throwaway test servers
  (never anyone's own), in all three themes. Quick Connect and password sign-ins across a restart and a force-stop,
  sign-out, a second user, profiles and PINs, a second server added, switched and removed, every menu and dialog,
  every row to its last card, Back, the top bar, and text that fits. A failed check stops the release

### Known issues
- Google TV's own home screen doesn't show Nixie's Continue watching row: it leaves out apps Google hasn't verified.
  Other home screens and launchers that show Android's Watch Next row do
- Not for Fire TV yet: a Fire TV build comes later, from this repository

## [Glacier's releases]

- Nixie for TV 1.0.0 is based on Glacier 0.10.1. The sections below are Glacier's own release notes, up to that
  version; Glacier's later ones are in
  [Glacier's changelog](https://github.com/Glacier-Jellyfin/glacier-androidtv/blob/main/CHANGELOG.md)

## [0.10.1] - 2026-11-18

### Improved
- Playback works on slow connections of about 1 Mbit/s and less: the speed test measures them correctly, small pictures are sized to the connection, and the audio is small too

### Fixed
- The detail page and the player no longer crash on a track with an unknown language code
- A damaged DTS stream no longer stops playback with audio passthrough
- With playback paused, the TV's screensaver starts again instead of the screen only dimming

## [0.10.0] - 2026-11-13

### New
- A single season can be marked watched or unwatched (hold OK on the season), and watched seasons show a check

### Improved
- Option menus open as a panel at the side. The page stays in view and each option says what it does
- The app can be moved to external storage on devices that support it
- Playback measures the connection and fits a transcode to it, so it does not stutter on a slower link
- When the connection changes, playback moves between the file and smaller pictures (4K, 1080p, 720p) without interrupting the picture
- Transcoded video builds a large buffer and stalls much less
- A transcode is made for the size of the display
- A slow server no longer ends playback with an error
- Redesigned playback error dialog
- On a link too slow for a file, the server converts only the sound and keeps the picture where it fits
- Resuming a title starts faster and may begin a few seconds before the saved point
- The info panel shows an upcoming switch between streams and why it happens
- The countdown for skipping and the next episode runs smoothly
- The info panel of a film or episode shows the cast with photos and roles instead of the chapter and the next episode, which the player already shows
- The info panel of a song puts the song first: album, year, track and genre, how often and when it was last played, and the artist with photo and biography. Up next and the queue, which the player already shows, are gone. A music video shows its still, its length and how often it was watched
- The Live TV info panel shows the channel's schedule as a line with the coming programmes instead of the cards for now and next
- Back on the tabs of a library, Live TV or folders goes straight to the home screen, where the focus stays in the navigation bar instead of jumping into the page once it has loaded
- Back in the rows of the home screen scrolls back to the top
- Libraries and Live TV keep their filters (heart, unwatched) and sort, also after a restart. Until the profile changes they also return to the tab or view, the folder and the title last used

### Fixed
- "Subtitles off" picked on the detail page also applies to the next episode
- Up next waits while a scene still follows the credits
- Marking a show watched or unwatched updates its episodes and seasons at once
- While something loads or connects, the remote no longer moves the focus to buttons behind the loading screen, and a second OK no longer signs in twice
- The focus no longer jumps away when you have already moved on while a page finishes loading
- Back in the music screensaver only ends the screensaver, the page behind it stays as it was

## [0.9.0] - 2026-11-05

### New
- Spanish user interface

### Improved
- Dolby Vision profile 7 from dual layer MKV files plays in Dolby Vision
- Sound sent to the receiver starts again by itself when the TV stops playing it
- Short HDMI drops no longer switch the sound from the receiver to the device
- Settings › System opens the update dialog, where long release notes can be scrolled to the end

### Fixed
- Some Dolby Vision MKV files no longer stop with a read error

## [0.8.1] - 2026-11-05

### Fixed
- TrueHD and DTS-HD no longer stop playback with an error after a moment

## [0.8.0] - 2026-11-04

### New
- Photos & videos: home video and photo libraries get their own entry in the navigation bar, browsed by folder
- Photos and videos open full screen, with a slideshow on OK
- Folders show their pictures as cards or as a gallery, filtered and sorted by date or name
- Music videos are a tab of Music, all at once or by folder
- Music videos play in the music player, also mixed with songs in the queue and in playlists
- Music videos and their folders have the options of an album
- Albums, artists and playlists have an instant mix button
- The music player has a full screen with large lyrics on the blurred cover
- TrueHD and DTS-HD reach the receiver as the whole lossless bitstream
- Settings › Playback can shrink the "Up next" card to its countdown

### Improved
- When playback fails, the message names the error and offers the log as a QR code
- Dolby Vision titles with an enhancement layer play in Dolby Vision on more devices. Settings › Playback can play them in HDR10 instead
- The playback check also catches sound formats that drop out after a moment
- Shuffle plays an album, artist or playlist in a random order right away
- A server that does not answer is marked in the server list
- The navigation bar scrolls its middle entries when space runs short
- Taking over another device's settings shows the devices and when each saved them
- The server list counts profiles as "Who's watching?" shows them
- Albums no longer offer to mark them as played
- The player no longer calls music videos and recordings "Movies"
- The server setup no longer shows a step count
- Detail pages leave the same room around their rows of cards

### Fixed
- A new playlist shows in Music right away
- The music player's previous and next buttons no longer speak of episodes
- Right from the profile in the navigation bar no longer jumps to a library's A–Z rail
- A server set up again at the same address replaces its old entry, and its profiles stay signed in

## [0.7.1] - 2026-10-31

### New
- Settings › System › Check playback plays short test files and shows which picture and sound formats the device handles. The results go into the log for bug reports

### Improved
- Back from a "More like this" title returns to the library or search you started in, with the last title in focus
- Logs for bug reports describe the device's decoders, sound outputs and each playback in more detail

### Fixed
- Left from a library's A–Z rail lands on the title the letter jumped to, not on the title focused before
- Dolby Vision titles with an enhancement layer play directly in HDR10 when the device cannot decode the layer, instead of failing (#21)
- When the device cannot decode the picture or sound of a file, the player says so instead of asking to check the server (#21)

## [0.7.0] - 2026-10-29

### New
- Each profile's settings are saved on its Jellyfin server, once per device. A profile new on a device (after installing again, switching to the Play Store or Amazon Appstore version, or on another TV) is offered the settings of a known device once. Settings › Account › Saved settings can take them over later. It can also delete copies no longer needed, such as an old install’s copy
- Settings › Account › Remove from this device forgets sign-in, PIN, parental control and settings of a profile on this TV, optionally with its settings saved on the server. The Jellyfin account stays

### Improved
- The skip button fades away in one second instead of two and a half, and its border fades along with it instead of staying visible last

## [0.6.3] - 2026-10-28

### Improved
- The update dialog on the home screen can be turned off in Settings › System. A new version still shows there and as a dot on the settings gear

## [0.6.2] - 2026-10-27

### Improved
- The skip button for intros, recaps and credits fades out after a while when the controls are hidden, so it no longer covers the picture. Press Up to bring it back; it also shows with the controls. Set the time in Settings › Playback › Segments, or turn it off
- Pausing a video puts the focus on the timeline, so Left and Right scrub straight away. OK plays on
- The ring on the skip button and the bar on the Up next card empty smoothly instead of in steps
- On the profile screen the focus ring and the name of a profile show that profile's accent colour
- Back works the same on every page with the navigation bar. It goes up one step at a time, from the titles to the tabs or the menu on the left, then to the navigation bar. Back in the navigation bar goes to the home screen. On the home screen it asks whether to close the app, as before

### Fixed
- "Use the audio track of the last title" and "Use the subtitles of the last title" now work per show. Before, the tracks picked in one show carried over to every other show and film. A film keeps the tracks last picked in it. The tracks remembered so far start over once
- After a long time in the background the app could no longer load anything, and Refresh did not help either. It now starts over with the profile and loads normally
- The clock and the end time in the player keep moving while a video is paused. Before, they stood still until it played on
- After you come back from the player or mark a title as watched, Continue watching starts at the left again, where the title just watched now sits

## [0.6.1] - 2026-10-22

### New
- Live TV can list the channels by channel number or by channel name, up or down. Pick the order with the sort button next to Favorites. Picking it again turns the direction round. The guide and switching channels in the player follow the same order

### Improved
- The release notes of an update in Settings › System are split into New, Improved and Fixed, like in the update dialog
- A profile without a picture shows its own accent colour behind its initial on the profile screen

### Fixed
- Live TV lists channels without a number after the numbered ones, not before them
- Live TV no longer keeps a tuner busy on the server after a channel started. This happened with a bitrate limit or when Glacier picked the main audio track of a channel
- Live TV no longer keeps a tuner busy after you moved on from a channel that was slow to start. Once the server has opened it, Glacier gives it back

## [0.6.0] - 2026-10-21

### New
- Pick the version of a movie or episode that has several files, such as 2160p and 1080p, or cuts like a Director's Cut. A chip before the audio track shows the version and opens the list. Glacier starts with the largest file of the main cut that your device plays without converting and that fits the screen. Your pick stays for the movie, or for all episodes of the show. Length and end time follow the version (#8)
- Album pages have a button with the artist's name that opens the artist's page

### Improved
- Large libraries open fast. The list is kept on the device and refreshed in the background. A new sort shows at once
- The first load of a very large library shows how far it has come, such as "12000 of 70406 songs loaded", and that this only happens the first time
- Sorted by title, the library sorts names itself. Names that start with a symbol or a number come first, then A to Z. Numbers go by value, so 2 comes before 10. The A–Z rail matches the list
- Sorted by date added, year, rating, length, artist or album, the library shows a small heading over each group, such as "2024" or "October 2026". Inside a group the titles go from A to Z. Songs of an album keep their track order
- The A–Z rail jumps straight to the letter, also in very large libraries. The titles before it load when you scroll back up
- Sorted by artist or album, the A–Z rail jumps to the artists or albums
- Moving onto the A–Z rail always lands on the current letter
- The filter and sort buttons stay in the same place on every tab, with or without the A–Z rail
- The loading sign and the text of an empty list sit in the middle of the screen, with or without the A–Z rail
- When a library view cannot load or has nothing to show, the message sits in the middle of the page, with the Retry button below it
- Album and playlist pages list their songs in one column. Up and Down go song by song. Each song shows its length, and its artist where that differs from the album. Playlists also show the album. Albums with more than one disc show a heading per disc
- Album pages show the cover left of the songs. It stays in place while you scroll through the songs
- Playlist pages show the cover of the focused song on the left, with its album, artist and year below
- The Songs tab is a list too, with cover, title, artist, album and length
- Holding OK on a song opens its options. The focused song shows a mark for this at its end, and it grows like a card
- On album, artist and playlist pages, Back from the songs or the rows below first goes up to Play
- With the lyrics on in the music player, Left from the queue goes to the last button and Left from the lyrics to Play/Pause
- Detail pages show the mini player while music plays. Up from the buttons at the top reaches it
- The mini player and messages sit as far from the right edge as from the top
- Forced, hearing impaired, sing-along, commentary and audio description tracks are found by their name in many more languages, such as French, Spanish, Italian, Portuguese, Dutch, the Nordic languages, Polish and Russian. Accents and spellings like Sing-Along or Singalong no longer matter
- The PIN is typed with the D-pad, like on the Fire TV. OK and the four directions type 0–4. Holding OK or pressing the menu key switches to 5–9. Back or rewind deletes. The number keys of the remote work as well. The pressed digit no longer lights up, so nobody watching sees the PIN
- A PIN can be removed in Settings › Account, next to Change. This switches off all PIN locks
- Checking the PIN is much faster on slow TVs. Before, it could take over a second and keys pressed meanwhile were lost

### Fixed
- The Songs tab of a very large music library no longer closes the app while it loads
- The A–Z rail of the Songs tab covers all songs, also in libraries with more than 40,000 songs
- A library that is still loading no longer takes the focus away from a tab you moved to
- A new age limit or "Lock unrated titles" applies to the library lists at once. Before, a list kept on the device could still show the titles from before
- With "Lock unrated titles" on, albums, artists and playlists open again. Music has no age rating, so it is never locked
- Subtitles for signs and songs show as forced, not as sing-along. This also covers German names like "Schild- und Liedtext"
- An audio track named like "ger ac3 6ch" no longer shows as Swiss German
- Back in the music player closes an open options menu or info panel and leaves the player open. Before, newer Android TV versions closed the player as well
- On a title without cast, "More like this" no longer sits right under the buttons

### Known issues
- All versions of a title share one resume point. The server keeps only one per title

## [0.5.0] - 2026-10-16

### New
- Live TV. When your server has Live TV set up, a Live TV page joins the top navigation. It lists your channels with what runs on each now and what comes next. The focused channel plays without sound as a preview (#1)
- Watch a channel full screen. Up and Down or the channel keys switch channels, Left opens the channel list, Right or the guide key shows what comes next. Type a channel number to jump to it, and the "last channel" key takes you back
- Pause and rewind Live TV. A pause goes on where you stopped, and you can wind back to the moment you tuned in. OK, Play/Pause, Menu or the spool keys open the controls
- A programme guide shows three hours of every channel at a time. OK watches what is on now or records a later programme
- Record Live TV. Record a programme or the whole series from the guide or the player. Hold OK on a programme for all options (#1)
- The Recordings view on the Live TV page lists what you recorded, the series you follow and what is planned. Programmes the server records carry a red dot in the guide
- Radio. Radio stations have their own view on the Live TV page and play like music. They go on while you browse the app and show up in the mini player. A channel with sound and no picture moves to Radio by itself, and you can move channels by hand
- Favorite channels and radio stations with the heart, and show only your favorites with the toggle on the right
- Two Live TV rows for the home screen: On now and TV channels. Turn them on or off and move them in Settings › Home
- The music player and the Live TV player have an Info button like the video player. It shows what plays, what this device plays and what the server sends
- Songs stored without loss, like FLAC or ALAC, show a Lossless mark in the music player
- A small options mark shows on the focused element when holding OK opens more options
- Shows have a Collections tab like movies. A collection page plays a show from its next episode
- A collection with mixed content shows one row per kind: movies, shows, seasons, episodes, music videos, music, artists and people. A new setting under Appearance puts movies and shows in one row
- Movies and shows filter by Unwatched and Favorites with toggles next to the sort. They work together and with All and Collections
- Collections and show cards in the library count what you have not watched yet. A check mark shows once you have seen everything
- Four new accent colours: Alpenglow, Dawn, Midnight sun and Twilight. Settings shows all accents in spectrum order
- Forced, hearing impaired, closed caption, commentary, audio description and sing-along tracks carry a mark. Glacier also finds them by the track's name when the file does not flag them

### Improved
- Audio and subtitle tracks read the same as in the Glacier web plugin. Each row shows the language, with the format and the track's name in a quieter second line
- Language variants show their region and flag, such as French (Canada) or Portuguese (Brazil). Chinese shows its script, and Cantonese tracks are named as such
- Audio formats are named in full, such as DTS-HD MA 5.1 or TrueHD Atmos 7.1
- A commentary or audio description track is no longer picked on its own because the file marks it as default. The main track of the same language plays instead
- Back in a library or on the Live TV page first goes up to the tabs at the top. Pressed again, it leaves the page
- New music screensaver. Your queue runs across the screen as a row of covers with the current song in the middle
- The music player shows the time of day as big as the video player does. Format and playback badges moved to the info panel
- With many entries in the navigation, it moves aside for the mini player
- Loaders sit in the middle of the space they fill, also in the library
- Back while connecting to a server stops it and stays on the server list
- Settings › Appearance lists the navigation entries last, after the library options

### Fixed
- A title starts with the audio and subtitle tracks its detail page shows. Before, it could start with other tracks, such as forced subtitles, or with the server's default audio when transcoding
- Subtitles no longer stay empty when a file marks its forced track as the default. Tracks named Forced or Signs now show as forced
- On Fire TV a title no longer fails to start when the TV switches its frame rate. Glacier waits a moment and plays on
- Play in the spotlight on a show now plays its next episode instead of failing
- A movie or episode marked as watched shows as watched right away in the library and on the page of its collection or show
- A collection page counts only what can be watched. Songs, people and the like no longer add to the seen count, the total runtime or the genres
- A season in a collection opens its show on that season
- Loading and error messages in the players and the trailer view stay readable on bright pictures

## [0.5.0-beta.6] - 2026-10-15

### Fixed
- A transcoded title plays the audio track the detail page shows. Before, the server could send the track played last time or its default, such as German instead of Japanese

## [0.5.0-beta.5] - 2026-10-15

### Fixed
- Belgian, Swiss, Austrian, Australian and Argentinian language variants show their flag. In 0.5.0-beta.4 the flag stayed empty
- Audio tracks named "Hörfilmfassung" carry the audio description mark
- A title starts with the audio and subtitle tracks its detail page shows. Before, it could start with other subtitles, such as the forced ones, when the audio came from the last title

## [0.5.0-beta.4] - 2026-10-15

### Improved
- Audio and subtitle tracks read the same as in the Glacier web plugin. Each row shows the language, with the format and the track's name in a quieter second line. Default and external tracks say so there too
- Forced, hearing impaired, closed caption, commentary and audio description tracks carry a mark at the end of the row. Glacier also finds them by the track's name when the file does not flag them. The audio and subtitle buttons on the detail page show the mark as an icon next to the language
- Language variants show their region and flag, such as French (Canada), Portuguese (Brazil) or Dutch (Belgium). Chinese shows its script, traditional or simplified, and Cantonese tracks are named as such. Glacier reads all this from the language tag or the track's name. The usual variant of a language, such as French from France, shows no addition
- Audio formats are named in full, such as DTS-HD MA 5.1 or TrueHD Atmos 7.1
- A commentary or audio description track is no longer picked on its own because the file marks it as default. The main track of the same language plays instead

### Fixed
- The track sheet opens at once on titles with many audio or subtitle tracks. Before, it could take several seconds on a Fire TV

## [0.5.0-beta.3] - 2026-10-15

### New
- Four new accent colours: Alpenglow, Dawn, Midnight sun and Twilight. With the five Glacier accents they cover the whole rainbow. Settings shows them in spectrum order, in one row that scrolls when it does not fit
- The Live TV player has an Info button like the video and music players. It shows the programme and what comes next, what this device plays and what the server sends and why it converts. It sits at the end of the controls, and the Info key on the remote opens it too

### Fixed
- When the server ends a Live TV stream, the channel now starts again by itself. Before, the picture stopped and stayed on screen
- The preview in the channel list also starts again when the server ends it. Opening a channel whose preview had ended no longer loads forever
- Back from the player on a slower device, the channel list keeps playing the channel you watched. Before, it loaded it again
- After you remove the last recording, the focus stays on Recordings instead of jumping to the top bar
- The queue card in the music info panel shows the time left in full

## [0.5.0-beta.2] - 2026-10-15

### New
- Two Live TV rows on the home screen: On now shows what runs on your channels, TV channels lists them by name and logo. Favorites come first, OK tunes in. Turn them on or off and move them in Settings › Home
- Record Live TV. Press OK on a programme in the guide that has not started yet to record it, or the whole series. Hold OK on any programme for all options, also for what runs now (#1)
- Programmes the server records get a red dot in the guide, two dots when the whole series is recorded
- A new Recordings view on the Live TV page lists what you recorded, the series you follow and what is planned. OK plays a recording, holding OK lets you delete it. OK on a planned recording or a series lets you cancel it
- While you watch a channel, Right or the guide key shows what comes next on it. OK on a later programme records it (#1)
- Pause and rewind Live TV. A pause goes on where you stopped, and you can wind back to the moment you tuned in. The channel banner now has one bar for the programme and what you can wind back. OK, Play/Pause, Menu or the spool keys open it: Left and Right wind back and forth, Down reaches the buttons for Play/Pause, 10 seconds back, 30 seconds ahead and Back to live
- The channel list plays the focused channel without sound in its preview. When you open that channel, it goes on playing without loading again, and back in the list it goes on as the preview (#1)
- Radio. Radio stations of Live TV have their own view on the Live TV page and play like music. They go on while you browse the app, show up in the mini player and switch with Up and Down, next and previous or the channel keys. Pausing frees the tuner
- Jellyfin calls radio stations TV channels. A channel that plays with sound and no picture moves to Radio by itself. You can also move channels between Channels and Radio by hand
- Channels and radio stations have a heart in their card, on the Live TV page and in the radio player
- A small options mark shows on the focused element when holding OK opens more options. It appears on channels, radio stations, songs, the queue, recordings and programmes in the guide
- The music player has an Info button like the video player. It shows the song and what comes next, what this device plays and, like for videos, what the server sends and why it converts
- Songs stored without loss, like FLAC or ALAC, show a Lossless mark in the music player

### Improved
- Holding OK in the guide now opens the programme's options. Marking the channel as a favorite is one of them
- After switching channels in the player, Back lands on the channel you watched last, in the channel list and in the guide (#1)
- Back from the player also lands on the channel you watched last when you watched the same channel last time
- Favorites on the Live TV page is now a toggle on the right, in the channel list and in the guide. Channels started from your favorites switch only among your favorites. If you type the number of another channel, the list shows all channels again when you go back
- Movies and shows filter by Unwatched and Favorites with toggles on the right, next to the sort. They work together and with All and Collections, like the heart in music
- Unwatched keeps movies grouped into collections. A collection shows as long as one of its movies is unwatched
- Back in the Live TV channel list, guide, radio or recordings first goes up to the views at the top. Pressed again, it leaves the page
- Right closes the channel list in the Live TV player, like Left closes the programmes
- OK in the Live TV player now shows the controls with Play/Pause. The channel list opens with Left
- While programme data loads, a loader shows instead of "No guide data". Loaders sit in the middle of the space they fill, also in the library
- Back while connecting to a server stops it and stays on the server list
- With many entries in the navigation, it moves aside for the mini player instead of running into it
- New music screensaver. Your queue runs across the screen as a row of covers with the current song in the middle. The row slides on when the song changes, and the picture sways slowly instead of jumping. Title, artist, a progress line and the time of day come with it
- The music and radio player show the time of day as big as the video player does
- The channel panel on the Live TV page always shows what comes next. A long description gets shorter for it
- When the channel panel knows what runs on a channel, its card in the list shows it too
- When a channel does not play, the player says so over the picture without buttons and shows the channel's logo when it has one. Up, Down, the channel list and the programmes keep working, and switching away and back tries again
- Collections in the movies library show how many of their movies you have not watched yet, and a check mark once you have seen them all
- The music player and the radio no longer show format and playback badges at the top. They moved to the info panel

### Fixed
- Play in the spotlight on a show now plays its next episode instead of failing
- Loading and error messages in the players and the trailer view stay readable on bright pictures
- A movie or episode marked as watched shows as watched right away in the library and on the page of its collection or show
- Subtitles no longer stay empty when a file marks its forced track as the default. If the audio is in another language, the full track of the same language plays instead. Tracks named Forced or Signs now show as forced in the track picker
- The page of an episode or movie shows the audio and subtitles that will play. When the tracks of the last title are taken over, the page shows them too instead of the server's defaults

## [0.5.0-beta.1] - 2026-10-11

### New
- Live TV, as a first beta: when your server has Live TV set up, a Live TV page joins the top navigation. It lists your channels with what runs on each now, and shows the focused channel's programme and what comes next (#1)
- Watch a channel full screen. Up and Down or the channel keys switch channels, OK or Left opens the channel list, Right or Info shows what is on. Type a channel number to jump to it, and the "last channel" key takes you back
- Hold OK on a channel to make it a favorite, and show only your favorite channels with the Favorites chip
- A programme guide shows three hours of every channel at a time. Left and Right move from programme to programme, Up and Down change the channel at the same time. OK watches what is on now

### Known issues
- Recordings are not there yet. They follow in a later beta

## [0.4.0] - 2026-10-10

### New
- A new Favorites page in the top navigation shows everything you marked with the heart: movies, shows, episodes, albums, artists and songs (#1)
- You can choose which libraries get a card in "My media" and in which order. Open it with the button on the "My media" row in Settings › Home
- You can arrange the top navigation in Settings › Appearance: hide entries and change their order. Search, settings and your profile always stay
- The Favorites page shows the rows you pick, in your order. Open them with the button on its entry in Settings › Appearance
- Your favorite movies and shows have their own row on the home screen (#1)
- You can hide the rows of the home screen and change their order in Settings › Home. Each library has its own "New in" row
- Libraries on the home screen are named after their kind in the app language, e.g. "Movies" or "Shows", when the server has only one of that kind
- Music has a Songs tab. Pick a song to play it with the songs after it
- A heart button in every music tab shows only your favorites. It stays on when you switch tabs

### Improved
- You can sort artists by name or by when they were added
- Albums and songs can be sorted by artist, songs also by album. Each music tab keeps its own sort
- Cards show the value you sort by, like the release year, runtime or rating

### Fixed
- After picking a sort in a library, the focus stays on the sort button instead of jumping to the top navigation
- Playing an artist works when their albums have no album artist set. Glacier now plays the songs tagged with the artist
- The message after failed playback now says what to do next

## [0.3.3] - 2026-10-10

### Improved
- The card for the next episode stays readable on bright scenes. It now has a darker background

## [0.3.2] - 2026-10-07

### Improved
- A show opens on its first season with unwatched episodes. Specials come only after that
- On an episode page, the resume button no longer repeats the time left. The line above it already shows it

### Fixed
- Shows with many seasons list every season. The season row now scrolls
- A person with several roles appears only once in the cast row

## [0.3.1] - 2026-10-07

### Improved
- Movie and episode pages show when the title would end if you start it now
- Shows list the years they ran, such as 2018 – 2024, or 2000 – today while they are still running
- After playback, a show's page moves to the episode you watched last, or to the next one if you finished it
- The player controls show a larger clock and no status labels. Quality and playback method are in the info panel
- The quality label on a title's page shows only the video format, so it stays short

### Fixed
- When a skip prompt such as "Skip intro" appears while the play button has focus, the prompt now gets the focus

## [0.3.0] - 2026-10-04

### New
- The TV switches to the frame rate of the video, so films play without judder. You can turn this off in Settings › Playback
- Trailers have a subtitles button. Pick a language or turn them off. Trailers start without subtitles, and your choice carries over to the next trailers
- In the trailer player you can move along the progress bar with left and right
- With Seerr, a person's filmography also lists titles that are not in your library yet. Open one to request it
- On a Seerr request page, the cast opens the person's page instead of a search
- After a crash, Glacier opens a page at the next start. Scan its code to save the log, then report the error on GitHub with the log attached

### Improved
- When the server converts surround sound, it sends Dolby Digital or Dolby Digital Plus if your receiver or TV takes it. The sound stays surround over HDMI ARC
- The update dialog lists the changes of every version since yours, not only the newest one
- After "Update now", the download shows its progress right away. Back cancels it
- A trailer still goes full screen quickly when it starts. When you bring the controls back, they stay longer
- Back from a title on a person's page, or from a person on a Seerr page, lands on the card you opened

### Fixed
- Trailers play more smoothly. The background image no longer moves while a trailer plays
- Some converted videos no longer fail to start, e.g. 4K films with TrueHD sound
- Biographies and descriptions no longer show HTML code such as <p> or links

### Security
- The audio decoder for DTS, TrueHD and other formats is based on a newer FFmpeg with current security fixes
- Trailers from Seerr only accept real YouTube video IDs

## [0.2.1] - 2026-10-04

### Improved
- Glacier can be installed with the code 2423112 in the Downloader app on the TV. The code always loads the newest version
- Updates now come as a file with the same name for every version. This keeps download links stable

## [0.2.0] - 2026-10-04

### New
- Search also finds movies and shows that are not in the library yet, through Seerr. This needs the Jellyfin Enhanced plugin with Seerr set up on the server. Library titles come first, Seerr titles follow with their state
- A Seerr title opens its own page with plot, cast and trailer. Movies and single seasons of a show can be requested from there

### Improved
- Pages without a picture show a gradient from the accent colour into black
- The top navigation shows your profile picture when your account has one
- The library is sorted by title from A to Z unless you pick another order
- The music player has a button that adds the playing song to a playlist
- When you pick a playlist, its number of songs shows as a badge on the right
- The music player uses this gradient instead of the blurred cover. The line about the next song is gone, since the queue on the right already shows it

### Fixed
- Holding OK on a song now keeps its options open. On many remotes the menu closed right away and ran its first option
- Back in the music player closes an open options sheet and no longer the player too
- Marking a title watched or unwatched on its page now updates Home and the Android TV home screen right away
- The library keeps its sort order after the app restarts. Movies, shows and music each remember their own

## [0.1.1] - 2026-10-03

### Improved
- The search field looks like the fields of the sign-in screens. OK on it opens the system keyboard

### Fixed
- Settings › Home scrolls down to the spotlight options again while no spotlight content is selected
- On the search page, Up from the keypad reaches the search field and the top navigation again instead of opening the keyboard

## [0.1.0] - 2026-10-02

The first release of Glacier. Thanks to everyone who tried the betas.

### New
- Sign in with a Jellyfin account or Quick Connect, find servers on the network, and switch between saved servers and profiles. When the server has only one profile, Glacier opens it right away; Settings › System › Start can open the last or a fixed profile instead
- Parental controls: age limits and PINs for profiles, titles and settings, stored only on the device
- Home screen with continue watching, next up, recently added, a spotlight and rows for music
- Movies, shows and music with sorting, filters, genres, collections and an A–Z rail for large libraries, plus search across the whole server
- Detail pages with cast, similar titles, collections, local and YouTube trailers, and theme songs
- A player made for watching: skip intros, recaps and credits, trickplay previews while seeking, chapters, and the next episode with a countdown. The info button explains what plays: the title, the stream on the device and what the server does with it
- Extended audio codec support (DTS, TrueHD and more), so more titles play directly instead of being transcoded
- Music keeps playing while you browse, with a mini player, queue, playlists, lyrics, instant mix, favorites, music videos and a now-playing screen; the remote's media keys work everywhere
- Subtitle styles, and audio and subtitle preferences synced with your Jellyfin account
- Android TV home screen: "Watch next" and three optional channels (not on Fire TV)
- English and German interface, accent colours and a compact layout
- Diagnostics send a cleaned error log to your Jellyfin server for bug reports
- Built-in updates from GitHub releases, with a Stable and a Beta channel

### Known issues
- Some 4K Dolby Vision titles with TrueHD audio fail to play when transcoded
