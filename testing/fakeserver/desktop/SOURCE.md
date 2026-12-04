# The desktop fake server, pinned

These files are a copy of `tools/ui-harness/fakeserver` in the fluentfin-mpv repository (desktop Nixie, the same
owner, GPL-3.0-or-later like this repository) at commit **3fedc315** (tag `v1.11.0`, "Nixie 1.11.0: Silo, fully
native", 2026-12-03): every file `server.py` needs at run time, byte for byte:

- `server.py`, `library.py`, `search.py`, `media.py`, `imagegen.py`, `admin.py`, `release.py`;
- `outside.py`, `outside_exchange.py`, `outside_tmdb_exports.py`, `outside_tmdb_trending.py`, `outside_trakt.py`,
  `outside_wikidata.py` (the outside sources' fakes), `smartdata.py`;
- `silonative.py`, `silonative_items.py`, `silonative_play.py`, `silonative_events.py` (Silo's native API: the
  `silo-native` profile);
- `showcase.py` and `showcase/showcase.json` (the curated screenshot library, read only with `FAKESERVER_SHOWCASE`);
- `credentials.json` (the fake server's own test account; read by the tools, never printed).

Left out: the desktop's `test_*.py`, `showcase/art/` (its pictures, read only with `FAKESERVER_SHOWCASE`: point that
at the desktop repository's `showcase` folder for them), `showcase/sources.tsv` and `showcase/make_art.py` (they make
the pictures; nothing reads them at run time). `silonative.py` looks for the desktop app's `micro-genres.json` three
folders up and uses its own short keyword list when it is not there, as here.

They are not edited here. `tvserver.py` runs them with the TV's profiles laid over them, so a change in the desktop
repository can no longer break the TV's tests or its sign-in scripts (it did on 2026-11-21: bug hunt M5). The TV's own
Silo layer is `../silofake.py` and `../tv_silonative.py` (renamed from `silonative.py` with this copy: both would be the
module `silonative`); the `silo-native` profile is the desktop's own.

To take a newer desktop fake: copy the same files from a fluentfin-mpv commit
(`git -C <fluentfin-mpv> show <commit>:tools/ui-harness/fakeserver/<file>`), check `server.py`'s imports (and theirs)
for a new module, change the commit above, and run
`python -B -m unittest discover -s testing/fakeserver -p "test_*.py"` and the app's `SearchServerTest`; the
signature test there says when an override in `tvserver.py` no longer fits the desktop's methods.
