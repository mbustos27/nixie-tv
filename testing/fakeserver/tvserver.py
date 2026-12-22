"""The TV app's test server: the Windows app's fake Jellyfin server, used as it is (read only, never edited), with a
server profile from profiles.json laid over it. Standard library only.

    python -B tvserver.py --profile jellyfin-12 --out <dir> --media <dir> [any option of the desktop server.py]

- --profile jellyfin-12 | jellyfin-10.11 | jellyfin-10.10 (profiles.json): the version /System/Info answers, the
  token rules (strict = Jellyfin 12, legacy = 10.x), whether GET /QuickConnect/Initiate still works (12 answers
  405), and one token per DeviceId (a sign-in revokes the earlier token of the same DeviceId; for Quick Connect the
  DeviceId is the one sent with Initiate). The profile's --auth wins over one given on the command line.
- Every DeviceProfile posted with PlaybackInfo is written to <out>/device-profiles.jsonl, so a test can compare
  what the app sent with testing/devices/*.device-profile.json.
- The desktop server is nixie-tv's own pinned copy in desktop/ (desktop/SOURCE.md names the fluentfin-mpv commit it
  came from), so a change in the desktop repository never breaks the TV's tests. --desktop-fakeserver DIR (or
  NIXIE_DESKTOP_FAKESERVER) runs another copy instead, to try a newer one. Nothing is written there (no bytecode).
- The server listens on 127.0.0.1 only. The emulator reaches it at 10.0.2.2; a real TV through `adb reverse`.
- NIXIE_TV_LOCAL_TRAILER=1: the showcase movie also has a local trailer file (its own test video), so the trailer
  player can be checked on the emulator without YouTube. Off by default.
- TMDB ids (Nixie TV 1.0.3): the desktop fake gives every title made-up TMDB ids; this server takes them out of every
  answer, so a build that looks trailers up on TMDB (the release, or a test build with -Pnixie.tmdbInDev=true) never
  sends them to TMDB, nor plays a real title's trailer from YouTube for them. NIXIE_TV_TMDB_ID=<id> puts that one id on
  the films and shows other than the showcase movie instead, for checking the lookup on purpose: id 1 is no film on
  TMDB, so the check ends at "No trailer found" without reaching YouTube.
- --profile silo | silo-10.12 (Nixie TV 1.0.2): a Silo server's Jellyfin-compatible API as its contract reads, laid over
  the same fake (silofake.py names every option and what a live Silo must still settle). --silo-opt KEY=JSON sets an
  option; POST /__harness/silo changes one while the server runs. <out>/silo.json lists the refused and unhandled routes.
  Its state is the server's tv_silo (tv_silonative.py for its /api/v2 routes), never the desktop's own silo.
- --profile silo-native (Nixie TV 1.1): the desktop fake's own PROFILE_SILO_NATIVE (desktop/server.py and silonative*.py),
  Silo's whole native API (/api/v2/...) for "Silo, fully native", with the TV's layer rules above (one token per DeviceId,
  /Items/Suggestions, the SDK 1.9.4 members) on its Jellyfin layer only; native answers are the desktop's, untouched. As the
  desktop's, a request whose Host header starts with "localhost" is Silo's own address (/api/v2 and its web app); the same
  listener reached as 127.0.0.1 is the Jellyfin layer (connect-info's public_url). Its options are the desktop's
  SILO_DEFAULTS: --silo-opt KEY=JSON (an unknown key stops the server), FAKESERVER_SILO='{...}' at start (the command line
  wins), POST /__harness/silo while it runs. The zero-Jellyfin counter: GET /__harness/silo-compat (POST {"reset": true}
  clears it; ?since=<epoch> counts from then) and summary.json's silo_compat; GET/POST /__harness/silo-native: the native
  sessions, plays and sockets, and the desktop's actions (end_session, expire_tokens, mark).
  TV 1.1 (F): tv_native_more.py lays the TV's own overrides over it, for the native routes the TV reads that the desktop
  fake has none of: POST catalog/letters, library/{id}/collections, collections/server, collections/{id}, catalog/box-sets
  (search and one), catalog/filters/search, the catalog's `groups` rules and sort=rating_tmdb.
  TV 1.2 (rows): NIXIE_TV_HOME_EXTRAS=1 adds the watchlist (the library's films and shows) and one Christmas Seasonal Picks
  row (its films), so Home's watchlist and holiday rows and See all show on the emulator; off, those routes stay 404.
  TV 1.5 (For you): NIXIE_TV_FOR_YOU=1 marks two films of each of three genres played at the start (silo-native), so
  Silo's For you rows have three taste clusters.
- --refuse-transcodes (Nixie TV 1.0.1): a server where the test user may not transcode, as a shared server answers: a
  PlaybackInfo whose MaxStreamingBitrate is below a file's bitrate gets that file with nothing allowed and the
  ErrorCode NoCompatibleStream (route "playbackinfo-refused" in the summary); an unlimited one plays the file.
- --bitrate-test-kbps N (Nixie TV 1.0.1): GET /Playback/BitrateTest answers at N kbit/s, a slow link for the app's
  link test only; the streams themselves are not slowed.
- GET /__harness/tv (127.0.0.1 only): the server's id, the test user's id and the showcase movie's id, for a check
  that opens a title the way the TV's home screen does.
"""

import argparse
import json
import os
import re
import sys
import threading
import time
import urllib.parse
from collections import Counter

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import silofake  # noqa: E402  (the silo profile's behaviour)

REPO = os.path.dirname(os.path.dirname(HERE))
# The desktop fake server, pinned (desktop/SOURCE.md): never the desktop repository's live checkout.
DEFAULT_DESKTOP = os.path.join(HERE, "desktop")
ENV_DESKTOP = "NIXIE_DESKTOP_FAKESERVER"
DEVICE_RE = re.compile(r'DeviceId="([^"]*)"')
PLAYBACK_INFO_RE = re.compile(r"/items/([0-9a-f]{32}|[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})/playbackinfo")
# Nixie TV fix round (TV-S3): an opt-in local trailer for the showcase movie, for emulator checks without YouTube.
ENV_LOCAL_TRAILER = "NIXIE_TV_LOCAL_TRAILER"
# Nixie TV 1.0.3: the desktop fake's made-up TMDB ids never leave this server; NIXIE_TV_TMDB_ID chooses one id for the
# films and shows other than the showcase movie, for checking Nixie's own trailer lookup on the emulator (id 1 is no
# film on TMDB: "No trailer found" without reaching YouTube).
ENV_TMDB_ID = "NIXIE_TV_TMDB_ID"
LOCAL_TRAILERS_RE = re.compile(r"(?:/users/[0-9a-f-]+)?/items/([0-9a-f]{32}|[0-9a-f-]{36})/localtrailers")


def load_profiles(path=os.path.join(HERE, "profiles.json")):
    with open(path, encoding="utf-8") as f:
        return {k: v for k, v in json.load(f).items() if not k.startswith("_")}


def load_desktop(folder):
    """Imports the desktop server.py from `folder` without writing anything into it."""
    folder = os.path.abspath(folder)
    if not os.path.isfile(os.path.join(folder, "server.py")):
        raise SystemExit("tvserver: no server.py in %s (set %s or pass --desktop-fakeserver)" % (folder, ENV_DESKTOP))
    sys.dont_write_bytecode = True
    if folder not in sys.path:
        sys.path.insert(0, folder)
    import server  # noqa: E402  (the desktop fake server)
    return server


def tv_server_class(desktop, profile, refuse_transcodes=False, bitrate_test_kbps=0, silo=None):
    """A subclass of the desktop Server with `profile` applied (and the 1.0.1 options: --refuse-transcodes,
    --bitrate-test-kbps). `silo`: options for the TV's silo profiles (silofake.DEFAULTS), or for a profile that names a
    "desktop_profile" (silo-native) the desktop's own SILO_DEFAULTS."""

    desktop_profile = profile.get("desktop_profile")
    silo_options = dict(profile.get("silo_options") or {}, **(silo or {}))
    if desktop_profile:
        # TV 1.1 (F): the TV's own overrides of the native routes the desktop fake lacks (tv_native_more.py)
        import silonative_items  # noqa: E402  (the desktop's, beside server.py)
        import tv_native_more  # noqa: E402
        tv_native_more.install(silonative_items, desktop.silonative)

    class TvServer(desktop.Server):
        tv_profile = profile
        tv_refuse_transcodes = refuse_transcodes
        tv_bitrate_test_kbps = bitrate_test_kbps
        is_silo = bool(profile.get("silo"))     # the TV's own silo profiles (silofake.py), not the desktop's

        def __init__(self, *args, **kwargs):
            kwargs["auth"] = profile["auth"]
            # TV 1.1: the desktop's own profile (silo-native) when the TV profile names one; every other TV profile runs
            # the desktop's Jellyfin profile under its own layer, as before (a copy older than 1.9.1 takes no profile)
            if desktop_profile:
                kwargs["profile"] = desktop_profile
            elif "profile" in kwargs:
                kwargs["profile"] = desktop.PROFILE_JELLYFIN
            super().__init__(*args, **kwargs)
            # token -> DeviceId it was issued to (never logged). Its own name: the desktop's token_device (1.5.1) holds
            # (device, client) pairs for its own rule, and a shared name broke both (bug hunt M5).
            self.tv_token_device = {}
            self.version = profile["version"]
            if desktop_profile and os.environ.get("NIXIE_TV_FOR_YOU") == "1":
                watch_genres(self.lib, 3)
            self.profile_log = open(os.path.join(self.out, "device-profiles.jsonl"), "a", encoding="utf-8")
            self.profile_lock = threading.Lock()
            # the TV's silo profiles (silofake.py): their options, the refused routes and the quick-connect exchanges they
            # repeat. Their own name (TV 1.1): the desktop's 1.9.1 Server has a silo of its own, and a truthy one turns its
            # Silo behaviour on.
            self.tv_silo = silofake.new_state({} if desktop_profile else silo_options)
            self.silo_refused = Counter()
            self.silo_exchanged = {}
            if desktop_profile and silo_options:
                # the desktop's options, as its FAKESERVER_SILO and POST /__harness/silo take them (unknown: refused)
                unknown = sorted(k for k in silo_options if k not in desktop.SILO_DEFAULTS)
                if unknown:
                    self.httpd.server_close()
                    self.log_file.close()
                    self.profile_log.close()
                    raise ValueError("--silo-opt: %s is no setting of the desktop's %s profile (SILO_DEFAULTS: %s)"
                                     % (unknown, desktop_profile, ", ".join(sorted(desktop.SILO_DEFAULTS))))
                self.silo.update(silo_options)

        def tv_native(self, headers, low):
            """True for a request to Silo's own address on the desktop's silo-native profile (Host: localhost...): the
            desktop answers it, with none of the TV's layer rules."""
            return bool(getattr(self, "silo_native", False)) and not low.startswith("/__harness/") and \
                desktop.silonative.is_native(self, headers)

        def user_dto(self, uid):
            """The desktop's user, with the policy fields Jellyfin 12 always sends: SDK 1.9.4 (Glacier's) refuses a
            UserDto whose Policy lacks any of its required members, where the desktop's C# client does not care."""
            dto = super().user_dto(uid)
            policy = dto.setdefault("Policy", {})
            for key, value in JELLYFIN_12_POLICY.items():
                policy.setdefault(key, value)
            return dto

        def bind_token(self, token, device_id):
            """Called with self.lock held: one token per DeviceId when the profile says so."""
            if profile["oneTokenPerDeviceId"] and device_id:
                for old, dev in list(self.tv_token_device.items()):
                    if dev == device_id and old != token:
                        self.tokens.pop(old, None)
                        self.token_device.pop(old, None)
                        del self.tv_token_device[old]
            self.tv_token_device[token] = device_id
            # The desktop's own map (1.5.1) must agree, or its next sign-in on the header's DeviceId would end a Quick
            # Connect token that belongs to the Initiate DeviceId.
            if token in self.token_device:
                self.token_device[token] = (device_id, self.token_device[token][1])

        def record_profile(self, item_id, body):
            dp = body.get("DeviceProfile") if isinstance(body, dict) else None
            if dp is None:
                return
            with self.profile_lock:
                self.profile_log.write(json.dumps({"t": round(time.time(), 3), "item": item_id, "profile": dp}) + "\n")
                self.profile_log.flush()

        def _handler(self):
            base = super()._handler()
            outer = self

            class TvHandler(base):
                def _route(self, method, path):
                    low = (path.rstrip("/") or "/").lower()
                    if outer.tv_native(self.headers, low):
                        return super()._route(method, path)     # TV 1.1: Silo's own address is the desktop's alone
                    if low == "/quickconnect/initiate" and method == "GET" and not profile["getInitiate"]:
                        self.route = "quickconnect"
                        return self._json(405, None)        # Jellyfin 12 removed GET Initiate
                    if low == "/items/suggestions" and method == "GET":
                        self.route = "suggestions"
                        if not self._need_auth():
                            return None
                        return self._json(200, suggestions(outer.lib, self.q))
                    m = LOCAL_TRAILERS_RE.fullmatch(low)
                    if m and method == "GET" and os.environ.get(ENV_LOCAL_TRAILER):
                        self.route = "extras"
                        if not self._need_auth():
                            return None
                        return self._json(200, local_trailers(outer.lib, m.group(1)))
                    if low == "/playback/bitratetest" and outer.tv_bitrate_test_kbps > 0:
                        self.route = "bitrate-test"
                        return self._slow_bitrate_test()
                    if low == "/__harness/tv" and method == "GET":
                        self.route = "harness"
                        movie = showcase_movie(outer.lib)
                        # TV 1.4.1: the first show with 3+ episodes in its first season, its episodes in order (StillWatchingGate)
                        episodes = []
                        for series_id, series in outer.lib.items.items():
                            if series.get("kind") == "series":
                                found = outer.lib.episodes_of(series_id, (outer.lib.children.get(series_id) or [None])[0])
                                if len(found) >= 4:
                                    episodes = [e["Id"] for e in found]
                                    break
                        return self._json(200, {"server_id": outer.server_id, "user_id": outer.user_id,
                                                "movie_id": movie, "episode_ids": episodes})
                    if low == "/__harness/tv-position" and method == "POST":
                        # TV 1.4.1: {"item": id, "ms": n} sets the test user's resume point (a short episode tail to wait for)
                        self.route = "harness"
                        body = self._body()
                        outer.lib.set_position(body["item"], int(body["ms"]) * 10000)
                        return self._json(200, {"ok": True})
                    if low == "/__harness/tv-for-you" and method == "POST":
                        # TV 1.5 (ForYouGate): {"rows": n} leaves the user with n taste clusters (n genres played)
                        self.route = "harness"
                        watch_genres(outer.lib, int(self._body()["rows"]), only=True)
                        return self._json(200, {"ok": True})
                    m = PLAYBACK_INFO_RE.fullmatch(low)
                    if m and method == "POST":
                        outer.record_profile(m.group(1), self._body())
                    if outer.is_silo:
                        self.silo_item = None
                        if silofake.route(self, outer, method, path, low):
                            return None
                    if method == "POST" and low in ("/users/authenticatebyname", "/users/authenticatewithquickconnect"):
                        device_id = self._tv_device_id(low)
                        with outer.lock:
                            before = set(outer.tokens)
                        result = super()._route(method, path)
                        # Tests sign in one at a time, so the new token is the one this request made.
                        with outer.lock:
                            for token in set(outer.tokens) - before:
                                outer.bind_token(token, device_id)
                        return result
                    return super()._route(method, path)

                def _slow_bitrate_test(self):
                    """The link test at --bitrate-test-kbps: the bytes go out in 4 KiB pieces, paced from the start."""
                    size = min(int(self._one("size", "500000")), 10_000_000)
                    self.status = 200
                    self.send_response(200)
                    self.send_header("Content-Type", "application/octet-stream")
                    self.send_header("Content-Length", str(size))
                    self.end_headers()
                    started, sent, rate = time.monotonic(), 0, outer.tv_bitrate_test_kbps * 1000
                    try:
                        while sent < size:
                            n = min(4096, size - sent)
                            self.wfile.write(b"\0" * n)
                            self.wfile.flush()
                            sent += n
                            wait = started + sent * 8 / rate - time.monotonic()
                            if wait > 0:
                                time.sleep(wait)
                    except (ConnectionError, OSError):
                        pass    # the app stops a test once it has its reading
                    self.sent = sent

                def _json(self, code, obj):
                    if outer.tv_native(self.headers, urllib.parse.urlsplit(self.path).path.lower()):
                        return super()._json(code, obj)         # TV 1.1: a native answer goes out as the desktop made it
                    if outer.tv_refuse_transcodes and code == 200 and getattr(self, "route", None) == "playbackinfo":
                        if refuse_smaller(obj, self._body(), self._one("maxstreamingbitrate")):
                            self.route = "playbackinfo-refused"
                    complete_media_streams(obj)
                    if outer.is_silo:
                        obj = silofake.rewrite(self, obj)
                        if code == 200 and "authenticatewithquickconnect" in self.path.lower():
                            outer.silo_exchanged[str(self._body().get("Secret") or "")] = obj
                    if os.environ.get(ENV_LOCAL_TRAILER):
                        count_local_trailer(outer.lib, obj)
                    tmdb_ids(outer.lib, obj, os.environ.get(ENV_TMDB_ID))
                    # Jellyfin 12's SessionInfoDto members that SDK 1.9.4 requires (the desktop's fake leaves them out).
                    session = obj.get("SessionInfo") if isinstance(obj, dict) else None
                    if isinstance(session, dict):
                        for key, value in JELLYFIN_12_SESSION.items():
                            session.setdefault(key, value)
                        session.setdefault("LastPlaybackCheckIn", session.get("LastActivityDate"))
                    return super()._json(code, obj)

                def _tv_device_id(self, low):
                    """The DeviceId a sign-in's token belongs to (its own name: the desktop's _device_id, 1.5.1, takes no
                    argument and is called by the desktop's sign-in)."""
                    if low.endswith("withquickconnect"):
                        # Quick Connect binds the token to the DeviceId sent with Initiate
                        entry = outer.quick.get(str(self._body().get("Secret") or ""))
                        return entry["device_id"] if entry else ""
                    auth = self.headers.get("Authorization") or ""
                    if not auth and profile["auth"] == desktop.AUTH_LEGACY:
                        auth = self.headers.get("X-Emby-Authorization") or ""
                    m = DEVICE_RE.search(auth)
                    return m.group(1) if m else ""

            return TvHandler

        def write_summary(self):
            super().write_summary()
            with open(os.path.join(self.out, "profile.json"), "w", encoding="utf-8") as f:
                json.dump(dict(profile, url=self.url), f, indent=2)
            if self.is_silo:
                with open(os.path.join(self.out, "silo.json"), "w", encoding="utf-8") as f:
                    json.dump({"refused": dict(self.silo_refused), "unhandled": dict(self.unhandled),
                               "options": {k: v for k, v in self.tv_silo.items() if not k.startswith("_")}}, f, indent=2)

    return TvServer


def watch_genres(lib, count, only=False):
    """TV 1.5 (For you): two films of each of the `count` most common first genres, played: that many taste clusters
    (`only`: every other title unplayed first, resume points kept, so there are no more)."""
    if only:
        with lib.lock:
            for ud in lib.user.values():
                ud["played"] = False
    by_genre = {}
    for iid, item in sorted(lib.items.items()):
        if item["kind"] == "movie" and item.get("genres"):
            by_genre.setdefault(item["genres"][0], []).append(iid)
    for _, films in sorted(by_genre.items(), key=lambda g: (-len(g[1]), g[0]))[:count]:
        for iid in films[:2]:
            lib.set_played(iid, True)


def refuse_smaller(obj, body, query_max=None):
    """--refuse-transcodes: a PlaybackInfo answer (obj) to a request whose MaxStreamingBitrate (body, or the query's)
    is below a file's bitrate refuses that file, as a server where the user may not transcode does: nothing allowed,
    no transcoding URL, and ErrorCode NoCompatibleStream when no file is left. True when it refused one."""
    if not isinstance(obj, dict):
        return False
    limit = body.get("MaxStreamingBitrate") if isinstance(body, dict) else None
    if limit is None:
        limit = query_max
    try:
        limit = None if limit is None else int(limit)
    except (TypeError, ValueError):
        limit = None
    sources = [s for s in obj.get("MediaSources") or [] if isinstance(s, dict)]
    if limit is None or not sources:
        return False
    refused = [s for s in sources if int(s.get("Bitrate") or 0) > limit]
    for source in refused:
        source.update(SupportsDirectPlay=False, SupportsDirectStream=False, SupportsTranscoding=False)
        source.pop("TranscodingUrl", None)
    if refused and len(refused) == len(sources):
        obj["ErrorCode"] = "NoCompatibleStream"
    return bool(refused)


def showcase_movie(lib):
    """The id of the desktop library's showcase movie (the one with the YouTube trailer), or None."""
    return next((i for i, item in lib.items.items() if item.get("showcase") == "movie"), None)


def local_trailers(lib, item_id):
    """GET /Items/<id>/LocalTrailers with NIXIE_TV_LOCAL_TRAILER set: the showcase movie has one trailer file, its own
    test video under the name "Teaser", so the trailer player can be checked without YouTube. Other titles have none."""
    movie = showcase_movie(lib)
    if movie is None or item_id.replace("-", "") != movie.replace("-", ""):
        return []
    dto = dict(lib.dto(lib.items[movie]), Name="Teaser", Type="Trailer")
    return [dto]


def count_local_trailer(lib, obj):
    """With NIXIE_TV_LOCAL_TRAILER set, the showcase movie says it has one local trailer (LocalTrailerCount), wherever
    the answer carries it."""
    movie = showcase_movie(lib)
    items = obj.get("Items") if isinstance(obj, dict) and isinstance(obj.get("Items"), list) else [obj]
    for item in items:
        if isinstance(item, dict) and movie and str(item.get("Id", "")).replace("-", "") == movie.replace("-", ""):
            item["LocalTrailerCount"] = 1


def tmdb_ids(lib, obj, tmdb_id=None):
    """Nixie TV 1.0.3's trailer lookup: no made-up TMDB id leaves this server. Every item of the answer loses its Tmdb
    provider id; with NIXIE_TV_TMDB_ID set ([tmdb_id]), every film and show but the showcase movie carries that id."""
    movie = (showcase_movie(lib) or "").replace("-", "")
    items = obj.get("Items") if isinstance(obj, dict) and isinstance(obj.get("Items"), list) else [obj]
    for item in items:
        if not isinstance(item, dict):
            continue
        ids = item.get("ProviderIds")
        if isinstance(ids, dict):
            item["ProviderIds"] = {k: v for k, v in ids.items() if k.lower() != "tmdb"}
        if not tmdb_id or item.get("Type") not in ("Movie", "Series"):
            continue
        if movie and str(item.get("Id", "")).replace("-", "") == movie:
            continue
        item["ProviderIds"] = dict(item.get("ProviderIds") or {}, Tmdb=str(tmdb_id))


def suggestions(lib, q):
    """GET /Items/Suggestions as Jellyfin 12 answers it (SuggestionsController; the desktop's fake has no such route,
    and the search page asks for it before anything is typed): the user's items of the kinds in `type` (and
    `mediaType`), from all libraries, at most `limit` from `startIndex`, as a BaseItemDto query result. Jellyfin orders
    them at random; here they keep the library's order, so a test can count on them."""
    sub = {"recursive": ["true"], "limit": q.get("limit") or ["10"], "startindex": q.get("startindex") or ["0"]}
    if q.get("type"):
        sub["includeitemtypes"] = q["type"]
    if q.get("mediatype"):
        sub["mediatypes"] = q["mediatype"]
    return lib.query(sub)


# Jellyfin 12's MediaStream members SDK 1.9.4 requires and the desktop's fake does not send (found on the emulator).
JELLYFIN_12_STREAM = {
    "IsHearingImpaired": False, "IsOriginal": False, "IsInterlaced": False, "IsDefault": False, "IsForced": False,
    "IsExternal": False, "IsTextSubtitleStream": False, "SupportsExternalStream": False, "VideoRange": "Unknown",
    "VideoRangeType": "Unknown", "AudioSpatialFormat": "None", "IsAVC": False,
}
# Jellyfin 12's MediaSourceInfo members SDK 1.9.4 requires.
JELLYFIN_12_SOURCE = {
    "Protocol": "File", "Type": "Default", "IsRemote": False, "ReadAtNativeFramerate": False, "IgnoreDts": False,
    "IgnoreIndex": False, "GenPtsInput": False, "SupportsTranscoding": True, "SupportsDirectStream": True,
    "SupportsDirectPlay": True, "IsInfiniteStream": False, "UseMostCompatibleTranscodingProfile": False,
    "RequiresOpening": False, "RequiresClosing": False, "RequiresLooping": False, "SupportsProbing": True,
    "TranscodingSubProtocol": "http", "HasSegments": False,
}


def complete_media_streams(obj, depth=0):
    """Fills JELLYFIN_12_STREAM into every MediaStreams entry and JELLYFIN_12_SOURCE into every MediaSources entry of an
    answer, wherever they nest (items, PlaybackInfo); the fake's own values win."""
    if depth > 12:
        return
    if isinstance(obj, dict):
        sources = obj.get("MediaSources")
        if isinstance(sources, list):
            for source in sources:
                if isinstance(source, dict):
                    for key, value in JELLYFIN_12_SOURCE.items():
                        source.setdefault(key, value)
        streams = obj.get("MediaStreams")
        if isinstance(streams, list):
            for stream in streams:
                if isinstance(stream, dict):
                    for key, value in JELLYFIN_12_STREAM.items():
                        stream.setdefault(key, value)
        for value in obj.values():
            if isinstance(value, (dict, list)):
                complete_media_streams(value, depth + 1)
    elif isinstance(obj, list):
        for value in obj:
            if isinstance(value, (dict, list)):
                complete_media_streams(value, depth + 1)


# Jellyfin 12's SessionInfoDto members the desktop's fake does not send.
JELLYFIN_12_SESSION = {
    "HasCustomDeviceName": False, "SupportedCommands": [], "PlayState": {"CanSeek": False, "IsPaused": False,
    "IsMuted": False, "RepeatMode": "RepeatNone", "PlaybackOrder": "Default"}, "AdditionalUsers": [],
    "NowPlayingQueue": [], "NowPlayingQueueFullItems": [],
}

# Every member of Jellyfin 12's UserPolicy with the server's defaults for an ordinary user (the fake's own values win).
JELLYFIN_12_POLICY = {
    "IsAdministrator": False, "IsHidden": False, "EnableCollectionManagement": False, "EnableSubtitleManagement": False,
    "EnableLyricManagement": False, "IsDisabled": False, "BlockedTags": [], "AllowedTags": [],
    "EnableUserPreferenceAccess": True, "AccessSchedules": [], "BlockUnratedItems": [],
    "EnableRemoteControlOfOtherUsers": False, "EnableSharedDeviceControl": True, "EnableRemoteAccess": True,
    "EnableLiveTvManagement": False, "EnableLiveTvAccess": True, "EnableMediaPlayback": True,
    "EnableAudioPlaybackTranscoding": True, "EnableVideoPlaybackTranscoding": True, "EnablePlaybackRemuxing": True,
    "ForceRemoteSourceTranscoding": False, "EnableContentDeletion": False, "EnableContentDeletionFromFolders": [],
    "EnableContentDownloading": True, "EnableSyncTranscoding": True, "EnableMediaConversion": True,
    "EnabledDevices": [], "EnableAllDevices": True, "EnabledChannels": [], "EnableAllChannels": True,
    "EnabledFolders": [], "EnableAllFolders": True, "InvalidLoginAttemptCount": 0, "LoginAttemptsBeforeLockout": -1,
    "MaxActiveSessions": 0, "EnablePublicSharing": True, "BlockedMediaFolders": [], "BlockedChannels": [],
    "RemoteClientBitrateLimit": 0,
    "AuthenticationProviderId": "Jellyfin.Server.Implementations.Users.DefaultAuthenticationProvider",
    "PasswordResetProviderId": "Jellyfin.Server.Implementations.Users.DefaultPasswordResetProvider",
    "SyncPlayAccess": "CreateAndJoinGroups",
}


def main(argv=None):
    profiles = load_profiles()
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--profile", required=True, choices=sorted(profiles))
    ap.add_argument("--desktop-fakeserver", default=os.environ.get(ENV_DESKTOP) or DEFAULT_DESKTOP)
    ap.add_argument("--refuse-transcodes", action="store_true",
                    help="refuse every PlaybackInfo below a file's bitrate with NoCompatibleStream")
    ap.add_argument("--bitrate-test-kbps", type=int, default=0, help="GET /Playback/BitrateTest at this many kbit/s")
    ap.add_argument("--silo-opt", action="append", default=[], metavar="KEY=JSON",
                    help="a silo profile option (silofake.py), e.g. --silo-opt cap_kbps=1000 --silo-opt unavailable_form='\"200\"'; "
                         "on silo-native one of the desktop's SILO_DEFAULTS, e.g. --silo-opt native_profiles='\"pin\"'")
    a, rest = ap.parse_known_args(argv)
    desktop = load_desktop(a.desktop_fakeserver)
    profile = profiles[a.profile]
    silo_opts = {kv.split("=", 1)[0]: json.loads(kv.split("=", 1)[1]) for kv in a.silo_opt}
    if profile.get("desktop_profile"):
        unknown = sorted(k for k in silo_opts if k not in getattr(desktop, "SILO_DEFAULTS", {}))
        if unknown:
            ap.error("--silo-opt %s: no setting of the desktop's %s profile (desktop/server.py SILO_DEFAULTS)"
                     % (", ".join(unknown), profile["desktop_profile"]))
    desktop.Server = tv_server_class(desktop, profile, a.refuse_transcodes, a.bitrate_test_kbps, silo_opts)
    print("tvserver: profile %s (Jellyfin %s, %s auth)%s%s%s" % (
        a.profile, profile["version"], profile["auth"], ", refusing transcodes" if a.refuse_transcodes else "",
        ", link test at %d kbit/s" % a.bitrate_test_kbps if a.bitrate_test_kbps else "",
        "; Silo's own address (/api/v2) is the listener reached as localhost, its Jellyfin layer as 127.0.0.1"
        if profile.get("desktop_profile") == "silo-native" else ""), flush=True)
    return desktop.main(rest + ["--auth", profile["auth"]])


if __name__ == "__main__":
    sys.exit(main())
