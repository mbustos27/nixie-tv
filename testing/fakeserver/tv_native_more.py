"""Nixie for TV 1.1 (F): the TV's own overrides of the pinned desktop fake's silo-native profile (desktop/, v1.11.0), for the Silo
routes the TV reads that the desktop fake has none of. Laid over the desktop's modules when tvserver.py runs --profile silo-native;
the pinned files themselves are never edited (desktop/SOURCE.md). Shaped by Silo's OpenAPI (0a631fb9) and what the TV's streams
saw on the local QA server (docs/SILO-NATIVE.md):

- POST /catalog/letters (queryCatalogLetters, CatalogLetters): a title-ordered query's letters, each with its count and its first
  title's place, and the runs (blocks) in list order; the same scope as GET /catalog (type, library_id, groups) and `order`.
- GET /library/{id}/collections (getLibraryCollections, LibraryCollectionTab): the library's curated collections (one "Picks" per
  library of films or shows, 10 titles), no groups.
- GET /collections/server (listServerCollections): each library's curated collections as a shelf.
- GET /collections/{id} (getCollection, PersonalCollection): one of the account's personal collections; a curated one's id is 404
  there, as on the QA server.
- GET /catalog/box-sets?q= (searchCatalogBoxSets) and GET /catalog/box-sets/{id}?library_id= (getCatalogBoxSet): the desktop fake's
  own box sets (its TMDb collections and sequels), searched by name words or by two of their films' titles.
- GET /catalog/filters/search (searchCatalogFacet): a facet's values that contain q, with their title counts.
- The catalog's `groups` rules (content_rating is | is_not, watched is, favorited is, genre contains; match all | any) are applied to
  GET /catalog and the letters alike, so places and totals agree; any other field or operator is a 422 at query.groups. And
  `sort=rating_tmdb` (the rating sort Silo takes).
- A curated collection's titles list through GET /catalog?source=library_collection&collection_id=, as the personal ones and box
  sets do.
- TV 1.1.1: GET /settings/values/effective?keys= (the profile's resolved playback preferences) and PUT/DELETE
  /settings/values/{key}?scope=profile, as the QA server answers them: Settings' language rows read them on Silo.
- TV 1.2 (rows), only with NIXIE_TV_HOME_EXTRAS=1 (off, these routes are 404 as before, "none" to the app): GET /watchlist
  (the library's films and shows, newest first by when they were added, in pages: `limit`, `cursor`), and one Seasonal Picks
  row on Christmas: GET /sections/seasonal-themes, GET /profile/sections/settings, GET /home/sections/<HOLIDAY_ROW>/items
  (the library's films), so Home's watchlist and holiday rows and their See all show on the emulator.
- Made by Nixie (SiloMade): GET /history?limit= (the profile's films and shows by their last play, each a card with `watch`), and
  the `groups` rules it uses: genre is_not, year and runtime gte | lt | lte, rating_tmdb and rating_rt_critic gte, and studio,
  network and country is.
"""
import json
import os
import re
import unicodedata
import urllib.parse

LETTERS_BODY = {"groups", "library_id", "match", "order", "type"}
RULE_KEYS = {"field", "op", "value"}
FACETS = ("genre", "studio", "network", "country", "original_language", "content_rating", "author", "narrator", "series")
PICKS = 10


def install(items_mod, sn):
    """Lays the overrides over the desktop's silonative_items (items_mod) and silonative (sn). Once per process."""
    if getattr(items_mod, "_tv_native_more", False):
        return
    items_mod._tv_native_more = True
    base_route, base_pool, base_sort_key, base_members = (items_mod.route, items_mod._pool, items_mod._sort_key,
                                                          items_mod._collection_members)
    items_mod.SORTS.add("rating_tmdb")
    base_recs = sn._recs

    def recs(outer, h, method, route_):
        """TV 1.5: each For you cluster leads with a title played and one marked Not interested (a rec list made before
        the viewer did either), which TV must leave out."""
        if route_ != "/recommendations/for-you/rows":
            return base_recs(outer, h, method, route_)
        send = h._json

        def stale(status, body, *args, **kwargs):
            for row in body.get("items", []) if status == 200 else []:
                if row.get("type") != "cluster":
                    continue
                for card, mark in zip(row["items"], ("played", "not_interested")):
                    card["user_state"] = dict(card.get("user_state") or {}, **{mark: True})
            return send(status, body, *args, **kwargs)

        h._json = stale
        try:
            return base_recs(outer, h, method, route_)
        finally:
            del h._json

    sn._recs = recs

    def route(outer, h, method, route_, uid, sid):
        if _route(items_mod, sn, outer, h, method, route_, sid):
            return True
        return base_route(outer, h, method, route_, uid, sid)

    def pool(outer, h, profile, source, kinds, sort):
        found = base_pool(outer, h, profile, source, kinds, sort)
        groups = getattr(h, "tv_groups", None)
        if found is None or not groups:
            return found
        match = (h._one("match") or "all") if hasattr(h, "_one") else "all"
        return [i for i in found if _keep(items_mod, outer, profile, outer.lib.items[i], groups, match)]

    def sort_key(outer, field):
        if field == "rating_tmdb":
            lib = outer.lib
            return lambda i: (sn._facts(outer, lib.items[i]).get("rating_tmdb") or 0.0
                              if lib.items[i]["kind"] in ("movie", "series") else 0.0, items_mod._sort_title(lib.items[i]))
        return base_sort_key(outer, field)

    def members(outer, cid):
        found = base_members(outer, cid)
        if found is not None:
            return found
        col = curated(items_mod, sn, outer).get(cid)
        return col["items"] if col else None

    items_mod.route, items_mod._pool, items_mod._sort_key, items_mod._collection_members = route, pool, sort_key, members

    base_catalog = items_mod.catalog

    def catalog(outer, h, profile):
        groups, bad = _groups(h._one("groups"))
        if bad:
            return sn.invalid(h, "query.groups", "invalid", bad)
        h.tv_groups = groups
        return base_catalog(outer, h, profile)

    items_mod.catalog = catalog


# ---- the routes

def _route(items_mod, sn, outer, h, method, r, sid):
    """True when one of the TV's overrides answered."""
    if method == "GET" and _home_extras_on() and r in HOME_EXTRAS:
        profile = sn.viewer(outer, h, sid)
        if profile is not None:
            _home_extras(items_mod, sn, outer, h, profile, r)
        return True
    if r == "/catalog/letters" and method == "POST":
        profile = sn.viewer(outer, h, sid)
        if profile is not None:
            _letters(items_mod, sn, outer, h, profile)
        return True
    if r in ("/catalog/box-sets", "/catalog/filters/search", "/collections/server") and method == "GET":
        profile = sn.viewer(outer, h, sid)
        if profile is None:
            return True
        if r == "/catalog/box-sets":
            _box_set_search(items_mod, sn, outer, h, profile)
        elif r == "/catalog/filters/search":
            _facet_search(items_mod, sn, outer, h)
        else:
            _server_collections(items_mod, sn, outer, h)
        return True
    m = re.fullmatch(r"/catalog/box-sets/([^/]+)", r)
    if m and method == "GET":
        profile = sn.viewer(outer, h, sid)
        if profile is not None:
            _box_set(items_mod, sn, outer, h, profile, urllib.parse.unquote(m.group(1)))
        return True
    m = re.fullmatch(r"/library/([^/]+)/collections", r)
    if m and method == "GET":
        profile = sn.viewer(outer, h, sid)
        if profile is not None:
            _library_tab(items_mod, sn, outer, h, urllib.parse.unquote(m.group(1)))
        return True
    m = re.fullmatch(r"/collections/([^/]+)", r)
    if m and method == "GET" and m.group(1) not in ("server", "capabilities", "order", "templates", "groups"):
        profile = sn.viewer(outer, h, sid)
        if profile is not None:
            _personal(items_mod, sn, outer, h, urllib.parse.unquote(m.group(1)))
        return True
    if r == "/history" and method == "GET":
        profile = sn.viewer(outer, h, sid)
        if profile is not None:
            _history(items_mod, sn, outer, h, profile)
        return True
    if r == "/settings/values/effective" and method == "GET":
        profile = sn.viewer(outer, h, sid)
        if profile is not None:
            _effective(outer, h, profile)
        return True
    m = re.fullmatch(r"/settings/values/([^/]+)", r)
    if m and method in ("PUT", "DELETE"):
        profile = sn.viewer(outer, h, sid)
        if profile is not None:
            _setting(sn, outer, h, method, profile, urllib.parse.unquote(m.group(1)))
        return True
    return False


# ---- Home's watchlist and holiday rows (TV 1.2, rows): only with NIXIE_TV_HOME_EXTRAS=1

HOLIDAY_ROW = "tv-seasonal-christmas"
HOLIDAY_ROW_LIMIT = 100  # the section's own limit, as the QA Silo's home sections have it
HOME_EXTRAS = ("/watchlist", "/sections/seasonal-themes", "/profile/sections/settings",
               "/home/sections/%s/items" % HOLIDAY_ROW)


def _home_extras_on():
    return os.environ.get("NIXIE_TV_HOME_EXTRAS") == "1"


def _titles(outer, kinds):
    """The library's titles of these kinds, the newest added first."""
    lib = outer.lib
    found = [i for i, item in lib.items.items() if item["kind"] in kinds]
    return sorted(found, key=lambda i: lib.items[i].get("created") or "", reverse=True)


def _home_extras(items_mod, sn, outer, h, profile, r):
    widths = items_mod.sizes(h, "list")
    if widths is None:
        return sn.invalid(h, "query.image_size", "invalid_enum", "expected value to be one of \"small, medium, large, original\"")

    def cards(ids):
        return [items_mod.card(outer, outer.lib.items[i], profile, "list", widths=widths) for i in ids]

    if r == "/watchlist":
        limit = items_mod._limit(h)
        if limit is None:
            return sn.invalid(h, "query.limit", "out_of_range", "expected number <= 200")
        cursor = h._one("cursor") or "0"
        if not cursor.isdigit():
            return sn.problem(h, 400, "invalid_cursor")
        pool = _titles(outer, ("movie", "series"))
        offset = int(cursor)
        more = offset + limit < len(pool)
        return h._json(200, {"items": cards(pool[offset:offset + limit]),
                             "page": {"has_more": True, "next_cursor": str(offset + limit)} if more else {"has_more": False}})
    if r == "/sections/seasonal-themes":
        return h._json(200, {"themes": [{"key": "christmas", "name": "Christmas",
                                         "vibes": [{"key": "cozy", "name": "Cozy", "title": "Cozy Christmas"}]}]})
    if r == "/profile/sections/settings":
        return h._json(200, {"items": [{"id": HOLIDAY_ROW, "section_type": "seasonal_themed", "hidden": False}]})
    films = _titles(outer, ("movie",))
    # TV 1.4 (speed): as Silo answers a home section: at most its own limit (100), or item_limit's if lower, and
    # has_more when the request's item_limit cut it. Before, it answered every film: 42 MB of JSON with 25,000 films,
    # which no Silo sends and which made the 2 GB box's heap the measure. NIXIE_TV_HOLIDAY_WHOLE=1 answers whole again
    # (a server that ignores item_limit).
    if os.environ.get("NIXIE_TV_HOLIDAY_WHOLE") == "1":
        return h._json(200, {"id": HOLIDAY_ROW, "title": "Cozy Christmas", "title_key": "home.section.seasonal.christmas.cozy",
                             "items": cards(films), "has_more": False, "total_count": len(films)})
    item_limit = items_mod._limit(h, None, HOLIDAY_ROW_LIMIT, "item_limit")
    if h._one("item_limit") and item_limit is None:
        return sn.invalid(h, "query.item_limit", "out_of_range", "expected number <= %d" % HOLIDAY_ROW_LIMIT)
    limit = min(HOLIDAY_ROW_LIMIT, item_limit) if item_limit else HOLIDAY_ROW_LIMIT
    out = {"id": HOLIDAY_ROW, "title": "Cozy Christmas", "title_key": "home.section.seasonal.christmas.cozy",
           "item_limit": limit, "items": cards(films[:limit]), "total_count": len(films)}
    if item_limit and len(films) > limit:
        out["has_more"] = True
    return h._json(200, out)


# ---- settings (TV 1.1.1): the profile's playback preferences, as the QA server answers them

SETTINGS_DEFAULTS = {
    "playback.audio_language": None,
    "playback.subtitle_language": None,
    "playback.subtitle_mode": "auto",
    "playback.show_forced_subtitles": True,
    "playback.auto_play_next": True,
}


def _settings(outer, profile):
    store = getattr(outer, "tv_settings", None)
    if store is None:
        store = outer.tv_settings = {}
    return store.setdefault(profile, {})


def _effective(outer, h, profile):
    """GET /settings/values/effective?keys=..: each known key's resolved value (the profile's own, else the default)."""
    asked = [k for k in (h.q_raw.get("keys") or []) if k in SETTINGS_DEFAULTS] or list(SETTINGS_DEFAULTS)
    own = _settings(outer, profile)
    items = [{"key": k, "value": own.get(k, SETTINGS_DEFAULTS[k]), "scope": "profile" if k in own else "default"}
             for k in asked]
    return h._json(200, {"items": items})


def _setting(sn, outer, h, method, profile, key):
    """PUT or DELETE /settings/values/{key}?scope=profile: the profile's own value set, or removed (404 when it has none)."""
    if key not in SETTINGS_DEFAULTS:
        return sn.problem(h, 404, "not_found", "Setting not found")
    if (h._one("scope") or "") != "profile":
        return sn.invalid(h, "query.scope", "invalid", "Only scope=profile is open to a profile.")
    own = _settings(outer, profile)
    if method == "DELETE":
        if key not in own:
            return sn.problem(h, 404, "not_found", "No value at this scope")
        del own[key]
        return h._send(204)
    body = h._body()
    if "value" not in body:
        return sn.invalid(h, "body.value", "required", "The value is required.")
    own[key] = body["value"]
    return h._json(200, {"key": key, "value": own[key], "scope": "profile"})


# ---- history (Made by Nixie)

def _history(items_mod, sn, outer, h, profile):
    h.route = "native-history"
    if sn._unknown_params(h, {"limit", "cursor"} | sn.IMAGE_PARAMS):
        return
    limit = items_mod._limit(h)
    if limit is None:
        return sn.invalid(h, "query.limit", "out_of_range", "expected number <= 200")
    widths = items_mod.sizes(h, "list")
    if widths is None:
        return sn.invalid(h, "query.image_size", "invalid_enum", "expected value to be one of \"small, medium, large, original\"")
    lib = outer.lib
    last = {}
    for item_id, d in list(items_mod.store(outer, profile).items()):
        item = lib.items.get(item_id)
        if item and d.get("last_played") and (d.get("played") or d.get("position")):
            title = item["series"] if item["kind"] == "episode" else item_id
            last[title] = max(last.get(title) or d["last_played"], d["last_played"])
    titles = sorted((t for t in last if lib.items[t]["kind"] in ("movie", "series")), key=lambda t: last[t], reverse=True)
    cards = []
    for t in titles[:limit]:
        card = items_mod.card(outer, lib.items[t], profile, "list", widths=widths)
        card["watch"] = {"watched_at": items_mod._utc(last[t]), "completed": True}
        cards.append(card)
    return h._json(200, {"items": cards, "page": {"has_more": False}})


# ---- rules (groups)

def _groups(text):
    """(groups, None) from the `groups` query text (or a body's list); (None, why) when it isn't Silo's shape."""
    if text is None or text == "":
        return None, None
    try:
        groups = json.loads(text) if isinstance(text, str) else text
    except ValueError:
        return None, "groups is not JSON"
    if not isinstance(groups, list):
        return None, "groups must be an array"
    for g in groups:
        if not isinstance(g, dict) or not isinstance(g.get("rules"), list) or g.get("match", "all") not in ("all", "any"):
            return None, "each group needs match (all | any) and rules"
        for rule in g["rules"]:
            if not isinstance(rule, dict) or set(rule) != RULE_KEYS:
                return None, "a rule has field, op and value"
            ok = {("content_rating", "is"), ("content_rating", "is_not"), ("watched", "is"), ("favorited", "is"),
                  ("genre", "contains"), ("genre", "is_not"), ("studio", "is"), ("network", "is"), ("country", "is"),
                  ("rating_tmdb", "gte"), ("rating_rt_critic", "gte")}
            ok |= {(field, op) for field in ("year", "runtime") for op in ("gte", "lt", "lte")}
            if (rule["field"], rule["op"]) not in ok:
                return None, "%s %s is no rule this server takes" % (rule["field"], rule["op"])
    return groups, None


def _rating(item, lib):
    if item["kind"] in ("season", "episode") and item.get("series") in lib.items:
        return lib.items[item["series"]].get("rating") or ""
    return item.get("rating") or ""


def _rule(items_mod, outer, profile, item, rule):
    field, op, value = rule["field"], rule["op"], rule["value"]
    lib = outer.lib
    if field == "content_rating":
        same = _rating(item, lib) == str(value)
        return same if op == "is" else not same
    if field == "watched":
        return bool(items_mod.user_state(outer, profile, item)["played"]) == bool(value)
    if field == "favorited":
        return bool(items_mod.ud(outer, profile, item["Id"]).get("favorite")) == bool(value)
    if field in ("year", "runtime", "rating_tmdb", "rating_rt_critic"):
        if item["kind"] not in ("movie", "series"):
            return False
        has = item.get("year") if field == "year" else items_mod.sn._facts(outer, item).get(field)
        return has is not None and {"gte": has >= value, "lt": has < value, "lte": has <= value}[op]
    if field in ("studio", "network", "country"):
        return str(value) in _facet_values(items_mod, items_mod.sn, outer, item, field)
    genres = item.get("genres") or (lib.items[item["series"]].get("genres") if item.get("series") in lib.items else []) or []
    return (str(value) in genres) == (op == "contains")


def _keep(items_mod, outer, profile, item, groups, match="all"):
    def group_ok(g):
        results = (_rule(items_mod, outer, profile, item, rule) for rule in g["rules"])
        return all(results) if g.get("match", "all") == "all" else any(results)
    found = (group_ok(g) for g in groups)
    return all(found) if match != "any" else any(found)


# ---- letters

def _initial(items_mod, item):
    text = unicodedata.normalize("NFKD", items_mod._sort_title(item) or "")
    first = next((c for c in text if not unicodedata.combining(c) and not c.isspace()), "")
    return first.upper() if "A" <= first.upper() <= "Z" else "#"


class _Query:
    """What _pool reads of a request: its query (lists of values) and _one."""

    def __init__(self, q, groups):
        self.q = q
        self.tv_groups = groups

    def _one(self, name):
        v = self.q.get(name)
        return v[0] if v else None


def _letters(items_mod, sn, outer, h, profile):
    h.route = "native-letters"
    body = h._body()
    if sn.unknown_body(h, body, LETTERS_BODY):
        return
    kind = body.get("type") or "video"
    if kind not in ("movie", "series", "episode", "video", "video_with_episodes"):
        return sn.invalid(h, "body.type", "invalid", "type is not one this server lists")
    order = body.get("order") or "asc"
    if order not in ("asc", "desc"):
        return sn.invalid(h, "body.order", "invalid_enum", "expected value to be one of \"asc, desc\"")
    groups, bad = _groups(body.get("groups"))
    if bad:
        return sn.invalid(h, "body.groups", "invalid", bad)
    q = {"library_id": [body["library_id"]]} if body.get("library_id") else {}
    if body.get("match"):
        q["match"] = [body["match"]]
    found = items_mod._pool(outer, _Query(q, groups), profile, "query", items_mod._kinds(kind, ""),
                            "-title" if order == "desc" else "title")
    letters, runs = {}, []
    for place, i in enumerate(found or []):
        letter = _initial(items_mod, outer.lib.items[i])
        if letter not in letters:
            letters[letter] = {"letter": letter, "count": 0, "position": place}
        letters[letter]["count"] += 1
        if not runs or runs[-1]["letter"] != letter:
            runs.append({"letter": letter, "position": place})
    return h._json(200, {"total": len(found or []), "letters": list(letters.values()), "runs": runs})


# ---- curated (library) collections

def curated(items_mod, sn, outer):
    """Each library of films or shows has one curated collection, "<library> Picks": 10 of its titles, made once a library size."""
    lib = outer.lib
    ids = items_mod.ids(outer)["cid"]
    with sn._lock:
        c = outer.native_cache
        if "tv_curated" not in c:
            found = {}
            for n, vid in enumerate(lib.views):
                view = lib.items[vid]
                if view.get("collection") not in ("movies", "tvshows"):
                    continue
                titles = sorted((i for i in ids if lib.items[i].get("view") == vid and lib.items[i]["kind"] in ("movie", "series")),
                                key=lambda i: sn._n("pick:" + i, 1 << 30))[:PICKS]
                if len(titles) >= 2:
                    found["%d" % (700 + n)] = {"title": view["Name"] + " Picks", "library_id": vid, "items": titles, "sort_order": n}
            c["tv_curated"] = found
        return c["tv_curated"]


def _curated_card(outer, cid, col):
    import silonative_play
    return {"id": cid, "title": col["title"], "poster_url": silonative_play.art_url(outer, "collections/%s/poster" % cid, 500),
            "item_count": len(col["items"]), "poster_is_collage": True, "featured": False}


def _curated_dto(outer, cid, col):
    made = "2026-11-20T10:00:00.000Z"
    return dict(_curated_card(outer, cid, col), library_id=col["library_id"], library_ids=[col["library_id"]],
                slug=re.sub(r"[^a-z0-9]+", "-", col["title"].lower()).strip("-"), description="", collection_type="manual",
                visibility="everyone", sort_order=col["sort_order"], group_id=None, backdrop_url="", source_url="",
                query_definition=None, sort_config=None, source_config=None, management_mode="manual", management_source="",
                management_key="", last_sync_status="", last_sync_message="", created_at=made, updated_at=made)


def _library_tab(items_mod, sn, outer, h, library):
    h.route = "native-library-collections"
    if sn._unknown_params(h, set()):
        return
    if library not in outer.lib.views:
        return sn.problem(h, 404, "not_found", "Library not found")
    cols = [_curated_dto(outer, k, v) for k, v in curated(items_mod, sn, outer).items() if v["library_id"] == library]
    return h._json(200, {"library_id": library, "collections": cols, "groups": [], "ungrouped": {"sort_order": 0, "collections": []}})


def _server_collections(items_mod, sn, outer, h):
    h.route = "native-server-collections"
    if sn._unknown_params(h, set()):
        return
    shelves = {}
    for k, v in curated(items_mod, sn, outer).items():
        shelf = shelves.setdefault(v["library_id"], {"library_id": v["library_id"],
                                                     "library_name": outer.lib.items[v["library_id"]]["Name"],
                                                     "total_count": 0, "collections": []})
        shelf["total_count"] += 1
        shelf["collections"].append(_curated_card(outer, k, v))
    return h._json(200, {"libraries": list(shelves.values())})


def _personal(items_mod, sn, outer, h, cid):
    h.route = "native-collection"
    if sn._unknown_params(h, set()):
        return
    data = items_mod.collections_data(outer)
    if cid not in data:
        return sn.problem(h, 404, "not_found", "Collection not found")
    return h._json(200, items_mod._collection_dto(outer, cid, data[cid], list(data).index(cid)))


# ---- box sets

def _all_box_sets(items_mod, sn, outer):
    """The desktop's box sets as Silo lists them: (id, title, library id, members by year) for each with two films or more in a
    library with box sets on."""
    sets, _, _ = sn._box_sets(outer)
    lib = outer.lib
    out = []
    for key, found in sets.items():
        on = [m for m in found if sn._box_sets_on(outer, lib.items[m].get("view"))]
        if len(on) < 2:
            continue
        members = sorted(on, key=lambda m: (lib.items[m].get("year") or 0, lib.items[m]["Name"]))
        first = lib.items[members[0]]["Name"]
        if key[0] == "tmdb":
            set_id, title = key[1], first + " Box Set"
        else:
            set_id, title = str(100000 + sn._n("set:" + key[1], 900000)), key[1] + " Box Set"
        out.append((str(set_id), title, lib.items[members[0]].get("view"), members))
    return out


def _box_set_dto(outer, set_id, title, library, members, profile):
    import silonative_play
    import silonative_items as items_mod
    lib = outer.lib
    years = [lib.items[m].get("year") for m in members if lib.items[m].get("year")]
    played = sum(1 for m in members if items_mod.ud(outer, profile, m).get("played"))
    out = {"id": set_id, "library_id": library, "title": title, "movie_count": len(members), "played_count": played,
           "overview": "", "poster_url": silonative_play.art_url(outer, "collections/%s/poster" % set_id, 500)}
    if years:
        out.update(first_year=min(years), last_year=max(years))
    return out


def _box_set_search(items_mod, sn, outer, h, profile):
    h.route = "native-box-sets"
    if sn._unknown_params(h, {"q", "library_id", "limit"}):
        return
    q = h._one("q") or ""
    if not q.strip():
        return sn.invalid(h, "query.q", "required", "q is required")
    limit = items_mod._limit(h, default=5, most=20)
    if limit is None:
        return sn.invalid(h, "query.limit", "out_of_range", "expected number <= 20")
    words = [w for w in re.findall(r"[a-z0-9]+", items_mod._norm(q)) if w not in items_mod.STOP_WORDS]
    library = h._one("library_id")
    found = []
    for set_id, title, lib_id, members in _all_box_sets(items_mod, sn, outer):
        if library and library != lib_id:
            continue
        by_name = bool(words) and items_mod._matches(words, title)
        by_films = bool(words) and sum(1 for m in members if items_mod._matches(words, outer.lib.items[m]["Name"])) >= 2
        if by_name or by_films:
            found.append(_box_set_dto(outer, set_id, title, lib_id, members, profile))
    return h._json(200, {"items": found[:limit]})


def _box_set(items_mod, sn, outer, h, profile, set_id):
    h.route = "native-box-set-detail"
    if sn._unknown_params(h, {"library_id"} | sn.IMAGE_PARAMS):
        return
    library = h._one("library_id")
    if not library:
        return sn.invalid(h, "query.library_id", "required", "library_id is required")
    widths = items_mod.sizes(h, "list")
    if widths is None:
        return sn.invalid(h, "query.image_size", "invalid_enum", "expected value to be one of \"small, medium, large, original\"")
    for found_id, title, lib_id, members in _all_box_sets(items_mod, sn, outer):
        # the desktop's catalog/items/{id}/box-set names its library "fake-movies"; either name opens it
        if found_id == set_id and library in (lib_id, "fake-movies"):
            body = _box_set_dto(outer, found_id, title, lib_id, members, profile)
            body["items"] = [items_mod.card(outer, outer.lib.items[m], profile, "list", widths=widths) for m in members]
            return h._json(200, body)
    return sn.problem(h, 404, "not_found", "Box set not found")


# ---- facet search

def _facet_values(items_mod, sn, outer, item, facet):
    if facet == "genre":
        return list(item.get("genres") or [])
    if facet == "studio":
        return list(item.get("studios") or [])
    if facet == "content_rating":
        return [item["rating"]] if item.get("rating") else []
    if facet == "network":
        return list(sn._facts(outer, item).get("networks") or []) if item["kind"] == "series" else []
    if facet == "country":
        return ["US"]
    if facet == "original_language":
        return ["en"]
    return []


def _facet_search(items_mod, sn, outer, h):
    h.route = "native-facet-search"
    known = {"source", "scope", "section_id", "library_id", "library_ids", "collection_id", "person_id", "type", "skip_technical",
             "facet", "q", "limit"}
    if sn._unknown_params(h, known):
        return
    facet = h._one("facet")
    if facet not in FACETS:
        return sn.invalid(h, "query.facet", "invalid_enum", "expected value to be one of \"%s\"" % ", ".join(FACETS))
    limit = items_mod._limit(h, default=20, most=100)
    if limit is None:
        return sn.invalid(h, "query.limit", "out_of_range", "expected number <= 100")
    lib = outer.lib
    kinds = items_mod._kinds(h._one("type") or "video", "")
    libraries = set(h.q.get("library_ids") or []) | ({h._one("library_id")} if h._one("library_id") else set())
    q = (h._one("q") or "").strip().lower()
    counts = {}
    for i in items_mod.ids(outer)["cid"]:
        item = lib.items[i]
        if item["kind"] not in kinds or (libraries and item.get("view") not in libraries):
            continue
        for value in _facet_values(items_mod, sn, outer, item, facet):
            if not q or q in value.lower():
                counts[value] = counts.get(value, 0) + 1
    ordered = sorted(counts, key=lambda v: (-counts[v], v.lower()))
    return h._json(200, {"matches": ordered[:limit], "has_more": len(ordered) > limit,
                         "values": [{"value": v, "count": counts[v]} for v in ordered[:limit]],
                         "values_has_more": len(ordered) > limit})
