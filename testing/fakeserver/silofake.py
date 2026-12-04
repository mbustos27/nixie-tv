"""The "silo" profile of the TV test server: what a Silo server's Jellyfin-compatible API does differently from
Jellyfin, from the contract (fluentfin-mpv-wt/briefs/silo/jellycompat-api.md and audit-tv.md section 3). Nothing here is
measured on a live Silo: it is the contract's reading, and a live Silo must settle every guess named below.
Only profiles with "silo": true use this module; every other profile behaves as before.

Options (profile "silo_options", then --silo-opt key=json, then POST /__harness/silo {...} while it runs):
  page_cap 1000          the most /Items rows one page returns (TotalRecordCount stays the full count)
  default_page 24        rows when /Items has no Limit (series/season parents and /Shows/{id}/Episodes: page_cap;
                         Ids=...: every named item)
  foreign_source "fallback" | "refuse"   a body MediaSourceId that is no source of the item (for example the item id):
                         the route's version (the contract's "stale id falls back"), or 200 NoCompatibleStream
  playback "ok" | "no-compatible"        no-compatible: every PlaybackInfo is 200, no MediaSources, NoCompatibleStream
  cap_kbps 0             account stream limit: a file above it gets PlaybackUnavailable on every ask
  refuse_smaller false   a PlaybackInfo whose MaxStreamingBitrate is below the file's bitrate gets PlaybackUnavailable
  unavailable_form "400" | "200"         400 {"Error":"PlaybackUnavailable"}, or 200 with ErrorCode PlaybackUnavailable
  throttle []            [{"route": "signin"|"qc-connect"|"qc-exchange"|"playback"|"subtitle"|"any", "status": 429|503,
                         "retry_after": 2, "times": 1}], the first `times` matching requests answer that status
  temp_password_user "harness-two"       AuthenticateByName for this account: 401 with a message body
  profiles ["kids"]      profiles the signed-in account has, for name#profile (the bare name is the main profile)
  qc_deny false          GET /QuickConnect/Connect answers 404 (a denied or expired request)
  missing []             path prefixes (lower case) that answer 404 and are recorded, to prove an "unknown" route
The native routes (tv_silonative.py): /api/v2/system/info, auth/login, auth/device/*, profiles, compat/connect-info.
The options live in the server's tv_silo (TV 1.1: the pinned desktop fake's own silo and silo-native profiles use the name silo).
Refused for good (404, recorded in silo.json "refused"): /Playlists*, /Devices, /Auth/Keys, /ClientLog/Document,
/JellyfinEnhanced/*. /UserViews carries no Playlists, Music or Live TV view. Unhandled routes of the desktop fake are
in the summary's "unhandled" and copied to silo.json.
"""

import hashlib
import json
import re

import tv_silonative

DEFAULTS = {
    "page_cap": 1000, "default_page": 24, "foreign_source": "fallback", "playback": "ok", "cap_kbps": 0,
    "refuse_smaller": False, "unavailable_form": "400", "throttle": [], "temp_password_user": "harness-two",
    "profiles": ["kids"], "qc_deny": False, "missing": [], "native_layer": "on", "native_profiles": "one",
    "native_password_login": False, "lock_after": 0,
}
REFUSED = ("/playlists", "/devices", "/auth/keys", "/clientlog/document", "/jellyfinenhanced/")
HIDDEN_VIEWS = ("playlists", "music", "livetv", "musicvideos")
ID = r"([0-9a-f]{32}|[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})"
PLAYBACK_INFO = re.compile(r"/items/" + ID + r"/playbackinfo")
EPISODES = re.compile(r"/shows/" + ID + r"/episodes")
ITEMS = re.compile(r"(?:/users/" + ID + r")?/items")
ENCODING = "/system/configuration/encoding"


def norm(item_id):
    return str(item_id or "").replace("-", "").lower()


def source_id(item_id, index=0):
    """A media-source id as Silo makes one: 32 lowercase hex digits, never the item id."""
    return hashlib.md5(("src:%s:%d" % (norm(item_id), index)).encode()).hexdigest()


def new_state(options=None):
    state = json.loads(json.dumps(DEFAULTS))
    state.update(options or {})
    state["_counts"] = {}
    return state


def throttle_for(state, route):
    """The next throttle rule for `route` that still has requests left, counting one down; None when none."""
    for rule in state.get("throttle") or []:
        if rule.get("route") in (route, "any") and rule.get("times", 1) > rule.get("_used", 0):
            rule["_used"] = rule.get("_used", 0) + 1
            return rule
    return None


def throttled(handler, rule, outer):
    status, wait = int(rule.get("status", 429)), int(rule.get("retry_after", 1))
    handler.route = "silo-throttle-%d" % status
    headers = {"Retry-After": str(wait)}
    if status == 429:
        headers.update({"X-RateLimit-Limit": "10", "X-RateLimit-Remaining": "0", "X-RateLimit-Reset": str(wait)})
        body = {"Error": "TooManyRequests", "Message": "Too many requests. Try again in %d seconds." % wait}
    else:
        body = {"Error": "ServiceUnavailable", "Message": "The server is busy. Try again in a moment."}
    handler._send(status, json.dumps(body).encode(), "application/json; charset=utf-8", headers)
    return True


def route_kind(low, method):
    if low == "/users/authenticatebyname" and method == "POST":
        return "signin"
    if low == "/quickconnect/connect":
        return "qc-connect"
    if low == "/users/authenticatewithquickconnect" and method == "POST":
        return "qc-exchange"
    if PLAYBACK_INFO.fullmatch(low) and method == "POST":
        return "playback"
    if "/subtitles/" in low:
        return "subtitle"
    return "other"


def refuse(handler, outer, low, why):
    outer.silo_refused[low if not low.startswith("/jellyfinenhanced/") else "/jellyfinenhanced/*"] += 1
    handler.route = "silo-" + why
    handler.unhandled = True
    return handler._json(404, {"Error": "NotFound", "Message": "Not found."})


def route(handler, outer, method, path, low):
    """Silo's answers laid before the desktop fake's. True when the request is answered here; False after at most
    rewriting handler.q (the page rules), so the desktop fake answers it."""
    state = outer.tv_silo
    if low.startswith("/__harness/"):
        if low == "/__harness/silo":
            handler.route = "harness"
            if method == "POST":
                body = handler._body()
                state.update({k: v for k, v in body.items() if not k.startswith("_")})
                if body.get("qc_expire_all"):
                    with outer.lock:
                        outer.quick.clear()
            return handler._json(200, {k: v for k, v in state.items() if not k.startswith("_")})
        return False
    if tv_silonative.is_native(low):
        return tv_silonative.handle(outer, handler, method, path)
    kind = route_kind(low, method)
    rule = throttle_for(state, kind)
    if rule is not None:
        return throttled(handler, rule, outer)
    if any(low == p.rstrip("/") or low.startswith(p) for p in REFUSED):
        return refuse(handler, outer, low, "refused")
    if any(low.startswith(p) for p in state.get("missing") or []):
        return refuse(handler, outer, low, "missing")
    if low == ENCODING and method == "GET":
        handler.route = "silo-encoding"
        if not handler._need_auth():
            return True
        return handler._json(200, {"EnableFallbackFont": False, "EnableSubtitleExtraction": True})
    if low == "/users/authenticatebyname":
        return sign_in_by_name(handler, outer, state)
    if low == "/quickconnect/connect" and state.get("qc_deny"):
        handler.route = "quickconnect"
        return handler._json(404, None)
    if kind == "qc-exchange":
        cached = outer.silo_exchanged.get(str(handler._body().get("Secret") or ""))
        if cached is not None:      # the same secret again returns the same session (the contract)
            handler.route = "authenticate"
            return handler._json(200, cached)
    if ITEMS.fullmatch(low) and method == "GET":
        page_rules(handler, outer, state)
    elif EPISODES.fullmatch(low) and method == "GET":
        cap_limit(handler, state, state["page_cap"])
    m = PLAYBACK_INFO.fullmatch(low)
    if m:
        handler.silo_item = norm(m.group(1))
        return playback_info(handler, outer, state, m.group(1))
    return False


def sign_in_by_name(handler, outer, state):
    """name#profile and the temporary-password 401. The bare name is the account's main profile."""
    body = handler._body()
    name = str(body.get("Username") or "")
    base, _, profile = name.partition("#")
    if base.lower() == str(state.get("temp_password_user") or "").lower():
        handler.route = "authenticate"
        return handler._json(401, {"Error": "Unauthorized", "Message": "This account has a temporary password. "
                                   "Sign in to Silo's website first and set a new one."})
    if profile and profile.lower() not in [p.lower() for p in state.get("profiles") or []]:
        handler.route = "authenticate"
        return handler._send(401, b"Error processing request.", "text/plain")
    if profile:
        body = dict(body, Username=base)
        handler.body_bytes = json.dumps(body).encode()
    return False


def cap_limit(handler, state, cap):
    raw = handler.q.get("limit")
    try:
        value = int(raw[0]) if raw else None
    except ValueError:
        value = None
    if value is None or value > cap:
        handler.q["limit"] = [str(cap)]


def page_rules(handler, outer, state):
    cap = int(state["page_cap"])
    q = handler.q
    if q.get("ids"):
        return                      # Ids: every named item
    if q.get("limit"):
        cap_limit(handler, state, cap)      # a Limit above the cap is cut; 0 stays a count
        return
    parent = outer.lib.get(q["parentid"][0]) if q.get("parentid") else None
    if parent and parent.get("kind") in ("series", "season"):
        q["limit"] = [str(cap)]
    else:
        q["limit"] = [str(int(state["default_page"]))]


def playback_info(handler, outer, state, item_id):
    """PlaybackInfo as Silo answers it: source ids of its own, the refusals of the contract."""
    body = handler._body()
    item = outer.lib.get(item_id)
    if not item or item.get("kind") not in ("movie", "episode"):
        return False
    handler.route = "playbackinfo"
    if not handler._need_auth():
        return True
    wanted = norm(body.get("MediaSourceId"))
    if wanted and wanted != source_id(item["Id"]) and state["foreign_source"] == "refuse":
        handler.route = "silo-nocompat-source"
        return handler._json(200, {"MediaSources": [], "ErrorCode": "NoCompatibleStream", "PlaySessionId": ""})
    if state["playback"] == "no-compatible":
        handler.route = "silo-nocompat"
        return handler._json(200, {"MediaSources": [], "ErrorCode": "NoCompatibleStream", "PlaySessionId": ""})
    bitrate = int(outer.media["video"]["bitrate"] + sum(a["bitrate"] for a in outer.media["audio"]))
    limit = body.get("MaxStreamingBitrate")
    try:
        limit = int(limit) if limit is not None else int(handler._one("maxstreamingbitrate", "0")) or None
    except (TypeError, ValueError):
        limit = None
    over_cap = state["cap_kbps"] and bitrate > int(state["cap_kbps"]) * 1000
    smaller = state["refuse_smaller"] and limit is not None and limit < bitrate
    if over_cap or smaller:
        handler.route = "silo-playback-unavailable"
        if str(state["unavailable_form"]) == "200":
            return handler._json(200, {"MediaSources": [], "ErrorCode": "PlaybackUnavailable", "PlaySessionId": ""})
        return handler._json(400, {"Error": "PlaybackUnavailable",
                                   "Message": "This file is over the account's streaming limit."})
    return False


def rewrite(handler, obj):
    """Answer rewrites on the silo profile: source ids and stand-in paths, and no Playlists/Music/Live TV view."""
    if not isinstance(obj, dict) and not isinstance(obj, list):
        return obj
    if getattr(handler, "route", None) == "views" and isinstance(obj, dict):
        obj["Items"] = [i for i in obj.get("Items") or [] if str(i.get("CollectionType", "")).lower() not in HIDDEN_VIEWS]
        obj["TotalRecordCount"] = len(obj["Items"])
    if getattr(handler, "route", None) == "items" and isinstance(obj, dict) and isinstance(obj.get("Items"), list):
        kept = [i for i in obj["Items"] if not (isinstance(i, dict) and i.get("Type") == "Playlist")]
        obj["TotalRecordCount"] -= len(obj["Items"]) - len(kept)
        obj["Items"] = kept
    walk(obj, getattr(handler, "silo_item", None), 0)
    return obj


def walk(obj, item_id, depth):
    if depth > 12:
        return
    if isinstance(obj, dict):
        sources = obj.get("MediaSources")
        if isinstance(sources, list):
            owner = item_id or norm(obj.get("Id"))
            session = str(obj.get("PlaySessionId") or "")
            for index, source in enumerate(s for s in sources if isinstance(s, dict)):
                sid = source_id(owner, index)
                source["Id"] = sid
                source["Path"] = "/silo/%s.%s" % (sid, source.get("Container") or "mkv")
                tail = hashlib.md5(("etag:" + sid).encode()).hexdigest()[:16]
                head = session if re.fullmatch(r"[0-9a-f]{32}", session) else hashlib.md5(("ps:" + sid).encode()).hexdigest()
                source["ETag"] = head + tail
        for value in obj.values():
            if isinstance(value, (dict, list)):
                walk(value, item_id, depth + 1)
    elif isinstance(obj, list):
        for value in obj:
            if isinstance(value, (dict, list)):
                walk(value, item_id, depth + 1)
