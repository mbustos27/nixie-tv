"""Tests of the TV server profiles (tvserver.py over the desktop fake server) and of the device files in
testing/devices. Standard library only, no mpv, nothing written into the desktop repository:

    python -B -m unittest discover -s testing/fakeserver -p "test_*.py"
"""

import glob
import inspect
import json
import os
import shutil
import sys
import tempfile
import threading
import time
import unittest
import urllib.error
import urllib.request
from unittest import mock

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
sys.dont_write_bytecode = True

import tvserver  # noqa: E402
import tv_native_more  # noqa: E402

# Always the pinned copy (desktop/SOURCE.md): a change in the desktop repository must not change these tests.
DESKTOP_DIR = tvserver.DEFAULT_DESKTOP
desktop = tvserver.load_desktop(DESKTOP_DIR)
CREDS = desktop.load_credentials(os.path.join(DESKTOP_DIR, "credentials.json"))
PROFILES = tvserver.load_profiles()
DEVICES = os.path.join(os.path.dirname(HERE), "devices")


def make_media(folder, seconds=600):
    """A synthetic media folder in the shape of the desktop's media.py build (no mpv needed)."""
    os.makedirs(os.path.join(folder, "trickplay"), exist_ok=True)
    video = os.path.join(folder, "test.mkv")
    with open(video, "wb") as f:
        f.write(bytes(range(256)) * 64)
    with open(os.path.join(folder, "trickplay", "0.jpg"), "wb") as f:
        f.write(b"\xff\xd8fake\xff\xd9")
    srt = os.path.join(folder, "test.fr.srt")
    with open(srt, "w", encoding="utf-8") as f:
        f.write("1\n00:00:01,000 --> 00:00:02,000\n[Francais]\n")
    return {"seconds": seconds, "path": video, "size": os.path.getsize(video), "duration_ms": seconds * 1000,
            "video": {"codec": "h264", "width": 1280, "height": 720, "fps": 24, "bitrate": 1500000},
            "audio": [{"codec": "aac", "language": "eng", "title": "English", "channels": 2, "bitrate": 128000},
                      {"codec": "ac3", "language": "jpn", "title": "Japanese", "channels": 2, "bitrate": 192000}],
            "subtitles": [{"codec": "subrip", "language": "eng", "title": "English"}],
            "external_subtitle": {"codec": "srt", "language": "fre", "title": "French", "path": srt},
            "trickplay": {"width": 320, "height": 180, "tile": 10, "interval_ms": 10000, "thumbnails": 60,
                          "sheets": 1, "dir": os.path.join(folder, "trickplay"), "ok": True}}


def mb_header(device_id, token=None):
    h = 'MediaBrowser Client="Nixie TV test", Device="emulator", DeviceId="%s", Version="0.1.0"' % device_id
    return h + (', Token="%s"' % token if token else "")


class ProfileServer:
    """One TV server with a profile, on a free loopback port, in this process."""

    def __init__(self, name, **options):
        self.tmp = tempfile.mkdtemp(prefix="nixie-tvserver-")
        cls = tvserver.tv_server_class(desktop, PROFILES[name], **options)
        self.srv = cls(os.path.join(self.tmp, "out"), make_media(os.path.join(self.tmp, "media")), CREDS)
        threading.Thread(target=self.srv.serve, daemon=True).start()

    def close(self):
        self.srv.httpd.shutdown()
        self.srv.httpd.server_close()
        self.srv.log_file.close()
        self.srv.profile_log.close()
        shutil.rmtree(self.tmp, ignore_errors=True)

    def call(self, path, method="GET", body=None, headers=None):
        """(status, parsed JSON or None)"""
        req = urllib.request.Request(self.srv.url + path, method=method, headers=headers or {},
                                     data=None if body is None else json.dumps(body).encode())
        if body is not None:
            req.add_header("Content-Type", "application/json")
        try:
            with urllib.request.urlopen(req, timeout=10) as r:
                data = r.read()
                return r.status, json.loads(data) if data else None
        except urllib.error.HTTPError as e:
            e.close()
            return e.code, None

    def password_login(self, device_id):
        status, body = self.call("/Users/AuthenticateByName", "POST",
                                 {"Username": CREDS["username"], "Pw": CREDS["password"]},
                                 {"Authorization": mb_header(device_id)})
        assert status == 200, status
        return body["AccessToken"]

    def quick_connect_login(self, device_id):
        status, start = self.call("/QuickConnect/Initiate", "POST", headers={"Authorization": mb_header(device_id)})
        assert status == 200, status
        status, _ = self.call("/__harness/quickconnect/approve", "POST", {"code": start["Code"]})
        assert status == 200, status
        status, body = self.call("/Users/AuthenticateWithQuickConnect", "POST", {"Secret": start["Secret"]},
                                 {"Authorization": mb_header("another-id-on-the-second-call")})
        assert status == 200, status
        return body["AccessToken"]

    def signed_in(self, token, device_id="any"):
        return self.call("/System/Info", headers={"Authorization": mb_header(device_id, token)})[0] == 200


class ProfileTests(unittest.TestCase):
    def test_each_profile_answers_its_version(self):
        for name, profile in PROFILES.items():
            with self.subTest(name):
                s = ProfileServer(name)
                try:
                    status, info = s.call("/System/Info/Public")
                    self.assertEqual(status, 200)
                    self.assertEqual(info["Version"], profile["version"])
                    token = s.password_login("dev-v")
                    self.assertEqual(s.call("/System/Info", headers={"Authorization": mb_header("dev-v", token)})[1]["Version"],
                                     profile["version"])
                finally:
                    s.close()

    def test_jellyfin_12_refuses_get_initiate_and_legacy_auth(self):
        s = ProfileServer("jellyfin-12")
        try:
            self.assertEqual(s.call("/QuickConnect/Initiate", "GET", headers={"Authorization": mb_header("d")})[0], 405)
            self.assertEqual(s.call("/QuickConnect/Initiate", "POST", headers={"Authorization": mb_header("d")})[0], 200)
            token = s.password_login("dev-l")
            self.assertEqual(s.call("/System/Info", headers={"X-Emby-Token": token})[0], 401)
            self.assertEqual(s.call("/System/Info?api_key=" + token)[0], 401)
            self.assertTrue(s.signed_in(token))
        finally:
            s.close()

    def test_jellyfin_10_11_still_takes_the_old_forms(self):
        s = ProfileServer("jellyfin-10.11")
        try:
            self.assertEqual(s.call("/QuickConnect/Initiate", "GET", headers={"Authorization": mb_header("d")})[0], 200)
            token = s.password_login("dev-o")
            self.assertEqual(s.call("/System/Info", headers={"X-Emby-Token": token})[0], 200)
        finally:
            s.close()

    def test_one_token_per_device_id(self):
        s = ProfileServer("jellyfin-12")
        try:
            first = s.password_login("shared-id")
            other = s.password_login("other-id")
            second = s.password_login("shared-id")
            self.assertFalse(s.signed_in(first), "a second sign-in with the same DeviceId revokes the first token")
            self.assertTrue(s.signed_in(second))
            self.assertTrue(s.signed_in(other), "another DeviceId keeps its token")
        finally:
            s.close()

    def test_quick_connect_binds_the_token_to_the_initiate_device_id(self):
        s = ProfileServer("jellyfin-12")
        try:
            qc = s.quick_connect_login("attempt-1")
            self.assertTrue(s.signed_in(qc))
            s.password_login("another-id-on-the-second-call")     # the header DeviceId of the authenticate call
            self.assertTrue(s.signed_in(qc), "the token belongs to the Initiate DeviceId, not the later header's")
            s.password_login("attempt-1")
            self.assertFalse(s.signed_in(qc), "a sign-in with the Initiate DeviceId revokes the Quick Connect token")
        finally:
            s.close()

    def test_sign_in_answers_carry_what_sdk_1_9_4_requires(self):
        # Glacier's SDK refuses a UserDto or SessionInfoDto that misses a required member (found on the emulator).
        s = ProfileServer("jellyfin-12")
        try:
            status, body = s.call("/Users/AuthenticateByName", "POST",
                                  {"Username": CREDS["username"], "Pw": CREDS["password"]},
                                  {"Authorization": mb_header("policy-check")})
            self.assertEqual(200, status)
            policy = body["User"]["Policy"]
            for key in ("ForceRemoteSourceTranscoding", "EnableAllDevices", "EnableAllChannels", "SyncPlayAccess"):
                self.assertIn(key, policy)
            self.assertTrue(policy["EnableAllFolders"], "the fake's own values win")
            session = body["SessionInfo"]
            for key in ("LastPlaybackCheckIn", "HasCustomDeviceName", "SupportedCommands", "PlayState"):
                self.assertIn(key, session)
            status, me = s.call("/Users/Me", headers={"Authorization": mb_header("policy-check", body["AccessToken"])})
            self.assertEqual(200, status)
            self.assertIn("EnableAllDevices", me["Policy"])
        finally:
            s.close()

    def test_media_streams_carry_what_sdk_1_9_4_requires(self):
        answer = {"Items": [{"MediaSources": [{"MediaStreams": [{"Type": "Audio"}, {"Type": "Video", "IsOriginal": True}]}],
                             "MediaStreams": [{"Type": "Subtitle"}]}]}
        tvserver.complete_media_streams(answer)
        item = answer["Items"][0]
        self.assertEqual(False, item["MediaStreams"][0]["IsHearingImpaired"])
        self.assertEqual(False, item["MediaSources"][0]["MediaStreams"][0]["IsOriginal"])
        self.assertEqual(True, item["MediaSources"][0]["MediaStreams"][1]["IsOriginal"], "the fake's own values win")

    def test_device_profiles_sent_with_playback_info_are_recorded(self):
        s = ProfileServer("jellyfin-12")
        try:
            token = s.password_login("dev-p")
            movie = s.call("/__harness/fixture")[1]["movie"]["id"]
            with open(os.path.join(DEVICES, "emulator-google-tv-api34-x86.device-profile.json"), encoding="utf-8") as f:
                golden = {k: v for k, v in json.load(f).items() if not k.startswith("_")}
            status, info = s.call("/Items/%s/PlaybackInfo" % movie, "POST", {"DeviceProfile": golden},
                                  {"Authorization": mb_header("dev-p", token)})
            self.assertEqual(status, 200)
            self.assertTrue(info["PlaySessionId"])
            with open(os.path.join(s.srv.out, "device-profiles.jsonl"), encoding="utf-8") as f:
                lines = [json.loads(line) for line in f]
            self.assertEqual(len(lines), 1)
            self.assertEqual(lines[0]["profile"], golden)
            self.assertEqual(lines[0]["item"], movie.replace("-", ""))
        finally:
            s.close()

    def test_search_suggestions_answer_as_jellyfin_12_does(self):
        # The search page asks GET /Items/Suggestions before anything is typed; the desktop's fake has no such route
        # (a 404, "Search failed" on the emulator).
        s = ProfileServer("jellyfin-12")
        try:
            self.assertEqual(s.call("/Items/Suggestions?type=Movie,Series&limit=8")[0], 401)
            token = s.password_login("dev-s")
            h = {"Authorization": mb_header("dev-s", token)}
            uid = s.call("/Users/Me", headers=h)[1]["Id"]
            status, body = s.call("/Items/Suggestions?userId=%s&type=Movie,Series&limit=8" % uid, headers=h)
            self.assertEqual(status, 200)
            self.assertEqual(len(body["Items"]), 8)
            self.assertEqual({"Movie", "Series"}, {i["Type"] for i in body["Items"]})
            status, body = s.call("/Items/Suggestions?userId=%s&type=Movie&limit=3" % uid, headers=h)
            self.assertEqual({"Movie"}, {i["Type"] for i in body["Items"]})
            self.assertEqual(3, len(body["Items"]))
        finally:
            s.close()


    def test_no_made_up_tmdb_id_leaves_the_server_unless_one_is_chosen(self):
        # Nixie TV 1.0.3: the desktop fake's TMDB ids are made up; a build that looks trailers up on TMDB must never
        # send them there (nor play a real title's trailer for them). NIXIE_TV_TMDB_ID chooses one id on purpose.
        s = ProfileServer("jellyfin-12")
        try:
            token = s.password_login("dev-tmdb")
            h = {"Authorization": mb_header("dev-tmdb", token)}
            uid = s.call("/Users/Me", headers=h)[1]["Id"]
            movie = tvserver.showcase_movie(s.srv.lib)
            other = next(i for i, item in s.srv.lib.items.items() if item.get("kind") == "movie" and i != movie)
            paths = ["/Items/%s?userId=%s" % (i, uid) for i in (movie, other)]
            paths.append("/Items?userId=%s&recursive=true&includeItemTypes=Movie,Series&fields=ProviderIds" % uid)

            def tmdb_ids():
                found = []
                for path in paths:
                    body = s.call(path, headers=h)[1]
                    for item in body.get("Items", [body]):
                        found += [v for k, v in (item.get("ProviderIds") or {}).items() if k.lower() == "tmdb"]
                return found

            self.assertIn("Imdb", s.call(paths[1], headers=h)[1]["ProviderIds"], "the other ids stay")
            self.assertEqual([], tmdb_ids())
            os.environ[tvserver.ENV_TMDB_ID] = "1"
            try:
                self.assertEqual({"1"}, set(tmdb_ids()))
                self.assertNotIn("Tmdb", s.call(paths[0], headers=h)[1].get("ProviderIds") or {}, "not the showcase")
            finally:
                del os.environ[tvserver.ENV_TMDB_ID]
        finally:
            s.close()

    def test_the_showcase_movie_has_a_local_trailer_only_when_asked(self):
        # TV-S3: the trailer player checked on the emulator without YouTube (NIXIE_TV_LOCAL_TRAILER=1).
        s = ProfileServer("jellyfin-12")
        try:
            token = s.password_login("dev-t")
            h = {"Authorization": mb_header("dev-t", token)}
            uid = s.call("/Users/Me", headers=h)[1]["Id"]
            movie = tvserver.showcase_movie(s.srv.lib)
            path = "/Items/%s/LocalTrailers?userId=%s" % (movie, uid)
            self.assertEqual([], s.call(path, headers=h)[1])
            self.assertNotEqual(1, s.call("/Items/%s?userId=%s" % (movie, uid), headers=h)[1].get("LocalTrailerCount"))
            os.environ[tvserver.ENV_LOCAL_TRAILER] = "1"
            try:
                trailers = s.call(path, headers=h)[1]
                self.assertEqual(["Teaser"], [t["Name"] for t in trailers])
                self.assertEqual(1, s.call("/Items/%s?userId=%s" % (movie, uid), headers=h)[1]["LocalTrailerCount"])
                other = next(i for i, item in s.srv.lib.items.items() if item.get("kind") == "movie" and i != movie)
                self.assertEqual([], s.call("/Items/%s/LocalTrailers?userId=%s" % (other, uid), headers=h)[1])
            finally:
                del os.environ[tvserver.ENV_LOCAL_TRAILER]
        finally:
            s.close()


class RefusingServerTests(unittest.TestCase):
    """Nixie TV 1.0.1: the gate's server where the test user may not transcode (--refuse-transcodes), its slow link
    test (--bitrate-test-kbps) and GET /__harness/tv."""

    def playback_info(self, s, movie, headers, limit):
        return s.call("/Items/%s/PlaybackInfo" % movie, "POST", {"MaxStreamingBitrate": limit}, headers)

    def test_a_smaller_ask_is_refused_and_an_unlimited_one_plays_the_file(self):
        s = ProfileServer("jellyfin-12", refuse_transcodes=True)
        try:
            h = {"Authorization": mb_header("dev-r", s.password_login("dev-r"))}
            movie = s.call("/__harness/fixture")[1]["movie"]["id"]
            status, info = self.playback_info(s, movie, h, 120_000_000)
            self.assertEqual(200, status)
            self.assertNotIn("ErrorCode", info)
            self.assertTrue(info["MediaSources"][0]["SupportsDirectPlay"])
            status, info = self.playback_info(s, movie, h, 400_000)
            self.assertEqual(200, status)
            self.assertEqual("NoCompatibleStream", info["ErrorCode"])
            source = info["MediaSources"][0]
            self.assertFalse(source["SupportsDirectPlay"] or source["SupportsDirectStream"] or source["SupportsTranscoding"])
            self.assertNotIn("TranscodingUrl", source)
            self.assertEqual(1, s.call("/__harness/summary")[1]["by_route"]["playbackinfo-refused"])
        finally:
            s.close()

    def test_without_the_option_a_smaller_ask_is_answered(self):
        s = ProfileServer("jellyfin-12")
        try:
            h = {"Authorization": mb_header("dev-n", s.password_login("dev-n"))}
            movie = s.call("/__harness/fixture")[1]["movie"]["id"]
            status, info = self.playback_info(s, movie, h, 400_000)
            self.assertEqual(200, status)
            self.assertNotIn("ErrorCode", info)
        finally:
            s.close()

    def test_the_link_test_runs_at_the_rate_asked(self):
        s = ProfileServer("jellyfin-12", bitrate_test_kbps=800)
        try:
            started = time.monotonic()
            with urllib.request.urlopen(s.srv.url + "/Playback/BitrateTest?Size=65536", timeout=10) as r:
                data = r.read()
            took = time.monotonic() - started
            self.assertEqual(65536, len(data))
            # 65,536 bytes at 800 kbit/s take 0.66 s.
            self.assertGreater(took, 0.5)
            self.assertLess(took, 3.0)
            # The server logs the request after its last byte: closing before that would end its log first.
            time.sleep(0.3)
        finally:
            s.close()

    def test_harness_tv_names_the_server_the_user_and_the_movie(self):
        s = ProfileServer("jellyfin-12")
        try:
            token = s.password_login("dev-i")
            ids = s.call("/__harness/tv")[1]
            self.assertEqual(s.call("/System/Info/Public")[1]["Id"], ids["server_id"])
            uid = s.call("/Users/Me", headers={"Authorization": mb_header("dev-i", token)})[1]["Id"]
            self.assertEqual(uid.replace("-", ""), ids["user_id"].replace("-", ""))
            self.assertEqual(tvserver.showcase_movie(s.srv.lib), ids["movie_id"])
        finally:
            s.close()

    def test_harness_tv_lists_a_shows_episodes_and_sets_a_resume_point(self):
        """TV 1.4.1 (StillWatchingGate): episodes in order, and a resume point near an episode's end."""
        s = ProfileServer("jellyfin-12")
        try:
            ids = s.call("/__harness/tv")[1]
            episodes = ids["episode_ids"]
            self.assertGreaterEqual(len(episodes), 4)
            self.assertEqual(200, s.call("/__harness/tv-position", "POST", {"item": episodes[1], "ms": 100000})[0])
            self.assertEqual(100000 * 10000, s.srv.lib._ud(episodes[1])["position"])
        finally:
            s.close()


class SiloProfileTests(unittest.TestCase):
    """Nixie TV 1.0.2: the silo profile (silofake.py), from the contract and not yet a live Silo, and the other profiles
    staying as they were."""

    @staticmethod
    def raw(s, path, method="GET", body=None, headers=None):
        """(status, headers, parsed body or None), with the headers of an error answer too."""
        req = urllib.request.Request(s.srv.url + path, method=method, headers=headers or {},
                                     data=None if body is None else json.dumps(body).encode())
        if body is not None:
            req.add_header("Content-Type", "application/json")
        try:
            with urllib.request.urlopen(req, timeout=10) as r:
                data = r.read()
                return r.status, r.headers, json.loads(data) if data else None
        except urllib.error.HTTPError as e:
            data = e.read()
            e.close()
            try:
                parsed = json.loads(data) if data else None
            except ValueError:
                parsed = None
            return e.code, e.headers, parsed

    def server(self, name="silo", **silo):
        s = ProfileServer(name, silo=silo)
        self.addCleanup(s.close)
        h = {"Authorization": mb_header("dev-silo", s.password_login("dev-silo"))}
        return s, h

    def movie(self, s):
        return s.call("/__harness/fixture")[1]["movie"]["id"]

    def test_identity_of_both_silo_profiles(self):
        for name, version in (("silo", "12.1.0"), ("silo-10.12", "10.12.0")):
            with self.subTest(name):
                s, h = self.server(name)
                self.assertEqual(version, s.call("/System/Info/Public")[1]["Version"])
                self.assertEqual("Jellyfin Server", s.call("/System/Info/Public")[1]["ProductName"])
                _, _, ping = self.raw(s, "/System/Ping")
                self.assertEqual("Jellyfin Server", ping)
                self.assertEqual({"EnableFallbackFont": False, "EnableSubtitleExtraction": True},
                                 s.call("/System/Configuration/encoding", headers=h)[1])
                self.assertEqual(401, s.call("/System/Configuration/encoding")[0])

    def test_a_page_never_exceeds_the_cap_and_no_limit_gets_the_default(self):
        s, h = self.server(page_cap=3, default_page=2)
        status, items = s.call("/Items?Recursive=true&IncludeItemTypes=Movie&Limit=5000", headers=h)
        self.assertEqual(200, status)
        self.assertEqual(3, len(items["Items"]))
        self.assertGreater(items["TotalRecordCount"], 3)         # the full count stays
        items = s.call("/Items?Recursive=true&IncludeItemTypes=Movie", headers=h)[1]
        self.assertEqual(2, len(items["Items"]))
        count = s.call("/Items?Recursive=true&IncludeItemTypes=Movie&Limit=0", headers=h)[1]
        self.assertEqual([], count["Items"])
        self.assertEqual(items["TotalRecordCount"], count["TotalRecordCount"])
        ids = ",".join(i["Id"] for i in s.call("/Items?Recursive=true&IncludeItemTypes=Movie&Limit=3", headers=h)[1]["Items"])
        self.assertEqual(3, len(s.call("/Items?Ids=" + ids, headers=h)[1]["Items"]))  # Ids: every named item

    def test_the_other_profiles_page_as_before(self):
        s, h = self.server("jellyfin-12")
        items = s.call("/Items?Recursive=true&IncludeItemTypes=Movie", headers=h)[1]
        self.assertEqual(items["TotalRecordCount"], len(items["Items"]))
        self.assertNotEqual(200, s.call("/__harness/silo")[0])

    def test_playlists_and_devices_are_refused_and_recorded(self):
        s, h = self.server()
        for path in ("/Playlists/abc/Items", "/Devices", "/ClientLog/Document"):
            self.assertEqual(404, s.call(path, headers=h)[0], path)
        self.assertEqual(404, s.call("/Playlists", "POST", {"Name": "x"}, h)[0])
        refused = s.call("/__harness/summary", headers=h)[1]["unhandled"]
        self.assertTrue(any("/Playlists" in k for k in refused), refused)
        self.assertEqual("Movies", next(v["Name"] for v in s.call("/UserViews", headers=h)[1]["Items"]
                                         if v["Name"] == "Movies"))
        self.assertFalse([v for v in s.call("/UserViews", headers=h)[1]["Items"] if v.get("CollectionType") == "playlists"])

    def test_media_sources_have_their_own_ids_and_stand_in_paths(self):
        s, h = self.server()
        movie = self.movie(s)
        detail = s.call("/Items/%s" % movie, headers=h)[1]
        source = detail["MediaSources"][0]
        self.assertNotEqual(movie.replace("-", ""), source["Id"])
        self.assertRegex(source["Id"], r"^[0-9a-f]{32}$")
        self.assertEqual("/silo/%s.mkv" % source["Id"], source["Path"])
        self.assertRegex(source["ETag"], r"^[0-9a-f]{48}$")
        info = s.call("/Items/%s/PlaybackInfo" % movie, "POST", {}, h)[1]
        self.assertEqual(source["Id"], info["MediaSources"][0]["Id"])
        self.assertEqual(info["PlaySessionId"], info["MediaSources"][0]["ETag"][:32])

    def test_a_source_id_that_is_the_item_id_falls_back_or_is_refused(self):
        s, h = self.server()
        movie = self.movie(s)
        body = {"MediaSourceId": movie}
        info = s.call("/Items/%s/PlaybackInfo" % movie, "POST", body, h)[1]
        self.assertEqual(1, len(info["MediaSources"]))
        self.assertNotIn("ErrorCode", info)
        s.call("/__harness/silo", "POST", {"foreign_source": "refuse"})
        info = s.call("/Items/%s/PlaybackInfo" % movie, "POST", body, h)[1]
        self.assertEqual([], info["MediaSources"])
        self.assertEqual("NoCompatibleStream", info["ErrorCode"])
        own = s.call("/Items/%s" % movie, headers=h)[1]["MediaSources"][0]["Id"]
        info = s.call("/Items/%s/PlaybackInfo" % movie, "POST", {"MediaSourceId": own}, h)[1]
        self.assertEqual(1, len(info["MediaSources"]))

    def test_playback_unavailable_in_both_forms_and_no_compatible_stream(self):
        s, h = self.server(cap_kbps=1)
        movie = self.movie(s)
        status, _, body = self.raw(s, "/Items/%s/PlaybackInfo" % movie, "POST", {}, h)
        self.assertEqual((400, "PlaybackUnavailable"), (status, body["Error"]))
        s.call("/__harness/silo", "POST", {"unavailable_form": "200"})
        status, _, body = self.raw(s, "/Items/%s/PlaybackInfo" % movie, "POST", {}, h)
        self.assertEqual((200, "PlaybackUnavailable", []), (status, body["ErrorCode"], body["MediaSources"]))
        s.call("/__harness/silo", "POST", {"cap_kbps": 0, "playback": "no-compatible"})
        body = s.call("/Items/%s/PlaybackInfo" % movie, "POST", {}, h)[1]
        self.assertEqual(("NoCompatibleStream", []), (body["ErrorCode"], body["MediaSources"]))

    def test_refuse_smaller_leaves_the_unlimited_ask_alone(self):
        s, h = self.server(refuse_smaller=True)
        movie = self.movie(s)
        self.assertNotIn("ErrorCode", s.call("/Items/%s/PlaybackInfo" % movie, "POST",
                                              {"MaxStreamingBitrate": 120_000_000}, h)[1])
        self.assertEqual(400, s.call("/Items/%s/PlaybackInfo" % movie, "POST", {"MaxStreamingBitrate": 400_000}, h)[0])

    def test_429_and_503_carry_retry_after_and_run_out(self):
        s, h = self.server()
        s.call("/__harness/silo", "POST", {"throttle": [{"route": "signin", "status": 429, "retry_after": 7, "times": 1},
                                                        {"route": "signin", "status": 503, "retry_after": 1, "times": 1},
                                                        {"route": "qc-connect", "status": 429, "retry_after": 2, "times": 1}]})
        login = {"Username": CREDS["username"], "Pw": CREDS["password"]}
        auth = {"Authorization": mb_header("dev-t")}
        status, headers, body = self.raw(s, "/Users/AuthenticateByName", "POST", login, auth)
        self.assertEqual((429, "7", "TooManyRequests"), (status, headers["Retry-After"], body["Error"]))
        self.assertEqual("0", headers["X-RateLimit-Remaining"])
        status, headers, body = self.raw(s, "/Users/AuthenticateByName", "POST", login, auth)
        self.assertEqual((503, "1", "ServiceUnavailable"), (status, headers["Retry-After"], body["Error"]))
        self.assertEqual(200, self.raw(s, "/Users/AuthenticateByName", "POST", login, auth)[0])
        start = s.call("/QuickConnect/Initiate", "POST", headers=auth)[1]
        status, headers, _ = self.raw(s, "/QuickConnect/Connect?secret=" + start["Secret"])
        self.assertEqual((429, "2"), (status, headers["Retry-After"]))
        self.assertFalse(s.call("/QuickConnect/Connect?secret=" + start["Secret"])[1]["Authenticated"])

    def test_quick_connect_pending_denied_and_repeated_exchange(self):
        s, h = self.server()
        auth = {"Authorization": mb_header("dev-q")}
        start = s.call("/QuickConnect/Initiate", "POST", headers=auth)[1]
        self.assertEqual(200, s.call("/QuickConnect/Initiate", headers=auth)[0])          # GET works as well
        self.assertFalse(s.call("/QuickConnect/Connect?secret=" + start["Secret"])[1]["Authenticated"])
        s.call("/__harness/quickconnect/approve", "POST", {"code": start["Code"]})
        self.assertTrue(s.call("/QuickConnect/Connect?secret=" + start["Secret"])[1]["Authenticated"])
        first = s.call("/Users/AuthenticateWithQuickConnect", "POST", {"Secret": start["Secret"]}, auth)[1]
        again = s.call("/Users/AuthenticateWithQuickConnect", "POST", {"Secret": start["Secret"]}, auth)[1]
        self.assertEqual(first["AccessToken"], again["AccessToken"])
        s.call("/__harness/silo", "POST", {"qc_deny": True})
        self.assertEqual(404, s.call("/QuickConnect/Connect?secret=" + start["Secret"])[0])

    def test_sign_in_with_a_profile_and_with_a_temporary_password(self):
        s, h = self.server()
        auth = {"Authorization": mb_header("dev-p")}
        ok = {"Username": CREDS["username"] + "#kids", "Pw": CREDS["password"]}
        self.assertEqual(200, self.raw(s, "/Users/AuthenticateByName", "POST", ok, auth)[0])
        bad = {"Username": CREDS["username"] + "#nobody", "Pw": CREDS["password"]}
        self.assertEqual(401, self.raw(s, "/Users/AuthenticateByName", "POST", bad, auth)[0])
        temp = {"Username": CREDS["second_user"]["username"], "Pw": CREDS["second_user"]["password"]}
        status, _, body = self.raw(s, "/Users/AuthenticateByName", "POST", temp, auth)
        self.assertEqual(401, status)
        self.assertIn("Silo", body["Message"])


    def test_native_routes_sign_in_by_password_and_device_code_and_hand_off(self):
        s, h = self.server()
        s.call("/__harness/silo", "POST", {"native_profiles": "pin", "native_password_login": True})
        self.assertEqual(2, s.call("/api/v2/system/info")[1]["api_major"])
        status, _, _ = self.raw(s, "/api/v2/auth/login", "POST", {"username": CREDS["username"], "password": "wrong"})
        self.assertEqual(401, status)
        token = self.raw(s, "/api/v2/auth/login", "POST", {"username": CREDS["username"], "password": CREDS["password"]})[2]["access_token"]
        bearer = {"Authorization": "Bearer " + token}
        profiles = self.raw(s, "/api/v2/profiles", headers=bearer)[2]["items"]
        self.assertEqual(["Main", "locked"], [p["name"] for p in profiles])
        self.assertFalse(self.raw(s, "/api/v2/profiles/prof-locked/verify-pin", "POST", {"pin": "0000"}, bearer)[2]["valid"])
        pin = self.raw(s, "/api/v2/profiles/prof-locked/verify-pin", "POST", {"pin": "1234"}, bearer)[2]
        self.assertTrue(pin["valid"] and pin["profile_token"])
        info = self.raw(s, "/api/v2/compat/connect-info", headers=bearer)[2]
        self.assertEqual((True, True), (info["jellyfin"]["enabled"], info["account"]["password_login_available"]))
        # device code: start, pending, approved by a signed-in session, then the poll carries the tokens
        start = self.raw(s, "/api/v2/auth/device/start", "POST", {})[2]
        poll = {"device_code": start["device_code"]}
        self.assertEqual("pending", self.raw(s, "/api/v2/auth/device/poll", "POST", poll)[2]["status"])
        self.raw(s, "/api/v2/auth/device/approve", "POST", {"code": start["user_code"]}, bearer)
        done = self.raw(s, "/api/v2/auth/device/poll", "POST", poll)[2]
        self.assertTrue(done["tokens"]["access_token"])
        # handoff: a Jellyfin Quick Connect request approved with the native session and a profile
        auth = {"Authorization": mb_header("dev-n")}
        qc = s.call("/QuickConnect/Initiate", "POST", headers=auth)[1]
        no_profile = self.raw(s, "/api/v2/auth/device/approve-handoff", "POST", {"code": qc["Code"]}, bearer)[0]
        self.assertEqual(422, no_profile)
        ok = dict(bearer, **{"X-Profile-Id": "prof-main"})
        self.assertEqual(200, self.raw(s, "/api/v2/auth/device/approve-handoff", "POST", {"code": qc["Code"]}, ok)[0])
        self.assertTrue(s.call("/QuickConnect/Connect?secret=" + qc["Secret"])[1]["Authenticated"])
        locked = dict(bearer, **{"X-Profile-Id": "prof-locked"})
        self.assertEqual(403, self.raw(s, "/api/v2/auth/device/approve-handoff", "POST", {"code": qc["Code"]}, locked)[0])
        for mode, enabled, url in (("off", False, ""), ("nourl", True, ""), ("badurl", True, "http://127.0.0.1:9")):
            s.call("/__harness/silo", "POST", {"native_layer": mode})
            got = self.raw(s, "/api/v2/compat/connect-info", headers=bearer)[2]["jellyfin"]
            self.assertEqual((enabled, url), (got["enabled"], got["public_url"]) if mode != "off" else (got["enabled"], ""))
        s.call("/__harness/silo", "POST", {"lock_after": 1})
        status, headers, _ = self.raw(s, "/api/v2/auth/login", "POST", {"username": CREDS["username"], "password": "x"})
        status, headers, _ = self.raw(s, "/api/v2/auth/login", "POST", {"username": CREDS["username"], "password": "x"})
        self.assertEqual((429, "900"), (status, headers["Retry-After"]))


class SiloNativeProfileTests(unittest.TestCase):
    """Nixie for TV 1.1 (S0): --profile silo-native, the pinned desktop fake's own Silo-native profile (desktop/silonative*.py,
    Silo's whole native API) under the TV's layer, and its zero-Jellyfin counter. Silo's own address is the listener reached with
    Host: localhost; every request here still goes to 127.0.0.1. The account's password is read from credentials.json, never
    printed."""

    def server(self, **silo):
        s = ProfileServer("silo-native", silo=silo)
        self.addCleanup(s.close)
        return s

    @staticmethod
    def native(s, path, method="GET", body=None, token=None, headers=None):
        """(status, headers, parsed body: JSON, or the text of any other answer) from Silo's own address: 127.0.0.1 with
        Host: localhost:<port>."""
        h = {"Host": "localhost:%d" % s.srv.port}
        if token:
            h["Authorization"] = "Bearer " + token
        h.update(headers or {})
        req = urllib.request.Request(s.srv.url + path, method=method, headers=h,
                                     data=None if body is None else json.dumps(body).encode())
        if body is not None:
            req.add_header("Content-Type", "application/json")
        try:
            r = urllib.request.urlopen(req, timeout=10)
        except urllib.error.HTTPError as e:
            r = e
        with r:
            data = r.read()
            kind = r.headers.get("Content-Type") or ""
            return r.status, r.headers, (json.loads(data) if data and "json" in kind else data.decode("utf-8", "replace"))

    def login(self, s):
        status, _, pair = self.native(s, "/api/v2/auth/login", "POST",
                                      {"username": CREDS["username"], "password": CREDS["password"]})
        self.assertEqual(200, status)
        return pair

    @staticmethod
    def problem(body):
        """An RFC 9457 answer's code: the last segment of its type."""
        return str((body or {}).get("type", "")).rsplit("/", 1)[-1]

    def test_system_info_sign_in_refresh_and_profiles(self):
        s = self.server()
        status, headers, info = self.native(s, "/api/v2/system/info")
        self.assertEqual(200, status)
        self.assertEqual(2, info["api_major"])
        self.assertTrue(info["contract_digest"])
        pair = self.login(s)
        self.assertTrue(pair["access_token"] and pair["refresh_token"])
        self.assertGreater(pair["expires_in"], 0)
        self.assertEqual(CREDS["username"], pair["user"]["username"])
        status, _, body = self.native(s, "/api/v2/auth/login", "POST", {"username": CREDS["username"], "password": "wrong"})
        self.assertEqual((401, "invalid_token"), (status, self.problem(body)))
        # the refresh token rotates: a new pair, and the one used is refused from then on
        status, _, fresh = self.native(s, "/api/v2/auth/refresh", "POST", {"refresh_token": pair["refresh_token"]})
        self.assertEqual(200, status)
        self.assertNotEqual(pair["refresh_token"], fresh["refresh_token"])
        self.assertNotEqual(pair["access_token"], fresh["access_token"])
        status, _, body = self.native(s, "/api/v2/auth/refresh", "POST", {"refresh_token": pair["refresh_token"]})
        self.assertEqual((401, "session_expired"), (status, self.problem(body)))
        self.assertEqual(200, self.native(s, "/api/v2/auth/refresh", "POST", {"refresh_token": fresh["refresh_token"]})[0])
        # the fake does not end the earlier access token on a refresh: it lives until its own expiry
        self.assertEqual(200, self.native(s, "/api/v2/profiles", token=pair["access_token"])[0])
        status, _, profiles = self.native(s, "/api/v2/profiles", token=fresh["access_token"])
        self.assertEqual(200, status)
        self.assertEqual([("prof-main", "Main", True, False)],
                         [(p["id"], p["name"], p["is_primary"], p["has_pin"]) for p in profiles["items"]])
        status, _, body = self.native(s, "/api/v2/profiles")
        self.assertEqual((401, "authentication_required"), (status, self.problem(body)))
        status, _, body = self.native(s, "/api/v2/profiles", token="not-a-token")
        self.assertEqual((401, "invalid_token"), (status, self.problem(body)))

    def test_the_zero_jellyfin_counter_counts_only_jellyfin_layer_requests(self):
        s = self.server()
        token = self.login(s)["access_token"]
        self.assertEqual(200, self.native(s, "/api/v2/system/info")[0])
        self.assertEqual(200, self.native(s, "/api/v2/profiles", token=token)[0])
        status, _, catalog = self.native(s, "/api/v2/catalog?limit=3", token=token, headers={"X-Profile-Id": "prof-main"})
        self.assertEqual(200, status)
        self.assertTrue(catalog["items"])
        compat = s.call("/__harness/silo-compat")[1]
        self.assertEqual((0, 0, 0), (compat["layer"], compat["probe"], compat["handoff"]), compat)
        # one request to the Jellyfin layer (the listener reached as 127.0.0.1)
        self.assertEqual("12.1.0", s.call("/System/Info/Public")[1]["Version"])
        compat = s.call("/__harness/silo-compat")[1]
        self.assertEqual((1, 0, 0), (compat["layer"], compat["probe"], compat["handoff"]), compat)
        self.assertEqual({"GET /System/Info/Public": 1}, compat["by_path"])
        self.assertEqual(1, s.call("/__harness/summary")[1]["silo_compat"]["layer"])
        # a Jellyfin path asked of Silo's own address is a probe; connect-info a handoff; POST {"reset": true} clears them
        self.assertEqual(200, self.native(s, "/System/Info/Public")[0])
        self.assertEqual(200, self.native(s, "/api/v2/compat/connect-info", token=token)[0])
        compat = s.call("/__harness/silo-compat")[1]
        self.assertEqual((1, 1, 1), (compat["layer"], compat["probe"], compat["handoff"]), compat)
        compat = s.call("/__harness/silo-compat", "POST", {"reset": True})[1]
        self.assertEqual((0, 0, 0), (compat["layer"], compat["probe"], compat["handoff"]))
        s.srv.write_summary()
        with open(os.path.join(s.srv.out, "summary.json"), encoding="utf-8") as f:
            self.assertIn("silo_compat", json.load(f))

    def test_harness_for_you_leaves_that_many_taste_rows(self):
        """TV 1.5 (ForYouGate): three clusters, each past Home's 16 cards; then one; then none."""
        s = self.server()
        token = self.login(s)["access_token"]
        for count in (3, 1, 0):
            self.assertEqual(200, s.call("/__harness/tv-for-you", "POST", {"rows": count})[0])
            status, _, rows = self.native(s, "/api/v2/recommendations/for-you/rows?limit=24", token=token,
                                          headers={"X-Profile-Id": "prof-main"})
            self.assertEqual(200, status)
            clusters = [r for r in rows["items"] if r["type"] == "cluster"]
            self.assertEqual(count, len(clusters))
            self.assertTrue(all(len(r["items"]) > 16 for r in clusters), [len(r["items"]) for r in clusters])
            for row in clusters:   # what TV must leave out of the row
                states = [c.get("user_state") or {} for c in row["items"]]
                self.assertEqual((1, 1), (sum(bool(x.get("played")) for x in states),
                                          sum(bool(x.get("not_interested")) for x in states)))

    def test_the_desktop_options_pass_through(self):
        s = self.server(native_profiles="pin", native_token_ttl=60)
        pair = self.login(s)
        self.assertEqual(60, pair["expires_in"])
        names = [p["name"] for p in self.native(s, "/api/v2/profiles", token=pair["access_token"])[2]["items"]]
        self.assertEqual(["Main", "locked"], names)
        self.assertEqual("pin", s.call("/__harness/silo")[1]["native_profiles"])
        s.call("/__harness/silo", "POST", {"native_profiles": "one"})
        names = [p["name"] for p in self.native(s, "/api/v2/profiles", token=pair["access_token"])[2]["items"]]
        self.assertEqual(["Main"], names)
        tmp = tempfile.mkdtemp(prefix="nixie-tvserver-")
        self.addCleanup(shutil.rmtree, tmp, True)
        cls = tvserver.tv_server_class(desktop, PROFILES["silo-native"], silo={"no_such_setting": 1})
        with self.assertRaises(ValueError):
            cls(os.path.join(tmp, "out"), make_media(os.path.join(tmp, "media")), CREDS)

    def test_the_device_id_header_and_the_profile_header(self):
        s = self.server()
        token = self.login(s)["access_token"]
        good = {"X-Silo-Device-Id": "nixie-tv.emulator:01_A"}
        self.assertEqual(200, self.native(s, "/api/v2/profiles", token=token, headers=good)[0])
        for bad in ("has space", "x" * 129, "slash/no"):
            status, _, body = self.native(s, "/api/v2/profiles", token=token, headers={"X-Silo-Device-Id": bad})
            self.assertEqual((422, "validation_failed"), (status, self.problem(body)), bad)
            self.assertEqual("header.x-silo-device-id", body["errors"][0]["location"])
        status, _, body = self.native(s, "/api/v2/catalog", token=token)
        self.assertEqual((422, "header.x-profile-id"), (status, body["errors"][0]["location"]))

    def test_the_tv_silo_profiles_keep_their_own_state(self):
        # TV 1.1 (S0): the TV's silo profiles (silofake.py, tv_silonative.py) never turn on the desktop's own Silo behaviour,
        # and the two native modules are two modules (both were "silonative" on sys.path).
        import silofake
        self.assertIsNot(silofake.tv_silonative, desktop.silonative)
        self.assertEqual(os.path.normcase(os.path.join(HERE, "desktop", "silonative.py")),
                         os.path.normcase(os.path.abspath(desktop.silonative.__file__)))
        for name in ("jellyfin-12", "silo", "silo-10.12"):
            with self.subTest(name):
                s = ProfileServer(name)
                try:
                    self.assertIsNone(s.srv.silo)
                    self.assertFalse(s.srv.silo_native)
                    self.assertEqual(404, s.call("/__harness/silo-compat")[0])
                finally:
                    s.close()
        s = self.server()
        self.assertTrue(s.srv.silo_native)
        self.assertEqual(desktop.PROFILE_SILO_NATIVE, s.srv.profile)


    # ---- TV 1.1 (F): the TV's own overrides of the native routes the desktop fake lacks (tv_native_more.py)

    def profile_call(self, s, token, path, method="GET", body=None):
        return self.native(s, path, method, body, token=token, headers={"X-Profile-Id": "prof-main"})

    def test_letters_agree_with_the_catalog_rules_included(self):
        s = self.server()
        token = self.login(s)["access_token"]
        status, _, libraries = self.profile_call(s, token, "/api/v2/user/libraries")
        movies = next(lib["id"] for lib in libraries["items"] if lib["type"] == "movies")
        status, _, letters = self.profile_call(s, token, "/api/v2/catalog/letters", "POST",
                                               {"type": "movie", "library_id": movies, "order": "asc"})
        self.assertEqual(200, status)
        status, _, page = self.profile_call(s, token, "/api/v2/catalog?type=movie&library_id=%s&sort=title&limit=200" % movies)
        self.assertEqual(letters["total"], page["total"])
        self.assertEqual(sum(x["count"] for x in letters["letters"]), letters["total"])
        for x in letters["letters"]:
            title = page["items"][x["position"]]["title"] if x["position"] < len(page["items"]) else None
            if title and x["letter"] != "#":
                self.assertTrue(title.lstrip("The ").upper().startswith(x["letter"]) or title.upper().startswith(x["letter"]), (x, title))
        # a rule leaves the same titles out of both
        ratings = self.profile_call(s, token, "/api/v2/catalog/filters?type=movie&library_id=%s" % movies)[2]["content_ratings"]
        self.assertTrue(ratings)
        groups = [{"match": "all", "rules": [{"field": "content_rating", "op": "is_not", "value": ratings[0]}]}]
        status, _, ruled = self.profile_call(s, token, "/api/v2/catalog?type=movie&library_id=%s&sort=title&limit=200&groups=%s"
                                             % (movies, urllib.request.quote(json.dumps(groups))))
        self.assertEqual(200, status)
        self.assertTrue(all(c["content_rating"] != ratings[0] for c in ruled["items"]))
        self.assertLess(ruled["total"], page["total"])
        status, _, ruled_letters = self.profile_call(s, token, "/api/v2/catalog/letters", "POST",
                                                     {"type": "movie", "library_id": movies, "groups": groups})
        self.assertEqual(ruled["total"], ruled_letters["total"])
        # Silo's own refusals: an unknown rule, an unknown body key
        bad = [{"match": "all", "rules": [{"field": "watched", "op": "eq", "value": False}]}]
        status, _, body = self.profile_call(s, token, "/api/v2/catalog?groups=%s" % urllib.request.quote(json.dumps(bad)))
        self.assertEqual((422, "query.groups"), (status, body["errors"][0]["location"]))
        status, _, body = self.profile_call(s, token, "/api/v2/catalog/letters", "POST", {"sort": "title"})
        self.assertEqual((422, "body.sort"), (status, body["errors"][0]["location"]))
        self.assertEqual(200, self.profile_call(s, token, "/api/v2/catalog?type=movie&sort=-rating_tmdb&limit=5")[0])

    def test_history_and_the_made_by_nixie_rules(self):
        s = self.server()
        token = self.login(s)["access_token"]
        status, _, history = self.profile_call(s, token, "/api/v2/history?limit=200&image_size=medium")
        self.assertEqual(200, status)
        whens = [c["watch"]["watched_at"] for c in history["items"]]
        self.assertTrue(whens)
        self.assertEqual(sorted(whens, reverse=True), whens)
        self.assertEqual(len(whens), len({c["content_id"] for c in history["items"]}))
        rules = [{"field": "watched", "op": "is", "value": False}, {"field": "runtime", "op": "gte", "value": 60},
                 {"field": "runtime", "op": "lt", "value": 90}, {"field": "rating_tmdb", "op": "gte", "value": 0.1}]
        groups = [{"match": "all", "rules": rules}, {"match": "any", "rules": [{"field": "country", "op": "is", "value": "US"},
                                                                              {"field": "country", "op": "is", "value": "GB"}]}]
        status, _, page = self.profile_call(s, token, "/api/v2/catalog?type=movie&sort=-rating_tmdb&limit=100&groups=%s"
                                            % urllib.request.quote(json.dumps(groups)))
        self.assertEqual(200, status)
        self.assertTrue(page["items"])
        self.assertTrue(all(60 <= c["runtime"] < 90 and not c["user_state"]["played"] for c in page["items"]))
        ratings = [c["rating_tmdb"] for c in page["items"]]
        self.assertEqual(sorted(ratings, reverse=True), ratings)

    def test_collections_box_sets_and_facet_search(self):
        s = self.server()
        token = self.login(s)["access_token"]
        status, _, server = self.profile_call(s, token, "/api/v2/collections/server")
        self.assertEqual(200, status)
        shelf = server["libraries"][0]
        self.assertEqual(shelf["total_count"], len(shelf["collections"]))
        curated = shelf["collections"][0]
        status, _, tab = self.profile_call(s, token, "/api/v2/library/%s/collections" % shelf["library_id"])
        self.assertEqual((200, [curated["id"]]), (status, [c["id"] for c in tab["collections"]]))
        self.assertEqual(404, self.profile_call(s, token, "/api/v2/library/nope/collections")[0])
        # a curated collection's titles list through the catalog; its id is no personal collection
        status, _, members = self.profile_call(s, token, "/api/v2/catalog?source=library_collection&collection_id=%s" % curated["id"])
        self.assertEqual((200, curated["item_count"]), (status, len(members["items"])))
        self.assertEqual(404, self.profile_call(s, token, "/api/v2/collections/%s" % curated["id"])[0])
        personal = self.profile_call(s, token, "/api/v2/collections")[2]["items"][0]
        status, _, page = self.profile_call(s, token, "/api/v2/collections/%s" % personal["id"])
        self.assertEqual((200, personal["name"]), (status, page["name"]))
        # box sets: found by name, opened with their library; without it, 422
        status, _, refused = self.profile_call(s, token, "/api/v2/catalog/box-sets")
        self.assertEqual((422, "query.q"), (status, refused["errors"][0]["location"]))
        sets = [b for word in ("box", "harbor", "the") for b in self.profile_call(s, token, "/api/v2/catalog/box-sets?q=%s&limit=20" % word)[2]["items"]]
        self.assertTrue(sets, "the fake has box sets")
        one = sets[0]
        status, _, detail = self.profile_call(s, token, "/api/v2/catalog/box-sets/%s?library_id=%s&image_size=large" % (one["id"], one["library_id"]))
        self.assertEqual((200, one["movie_count"]), (status, len(detail["items"])))
        self.assertEqual(422, self.profile_call(s, token, "/api/v2/catalog/box-sets/%s" % one["id"])[0])
        self.assertEqual(404, self.profile_call(s, token, "/api/v2/catalog/box-sets/0?library_id=%s" % one["library_id"])[0])
        # a facet's values that contain q, with counts
        status, _, found = self.profile_call(s, token, "/api/v2/catalog/filters/search?facet=genre&q=a&type=video")
        self.assertEqual(200, status)
        self.assertTrue(found["values"] and all("a" in v["value"].lower() and v["count"] > 0 for v in found["values"]))
        self.assertEqual(422, self.profile_call(s, token, "/api/v2/catalog/filters/search?facet=colour")[0])
        compat = s.call("/__harness/silo-compat")[1]
        self.assertEqual((0, 0, 0), (compat["layer"], compat["probe"], compat["handoff"]), compat)

    def test_settings_effective_and_the_profiles_own_values(self):
        """TV 1.1.1 (B7): Settings' language rows on Silo read the resolved settings; the fake had none, a 404 that
        Settings called "the server cannot be reached"."""
        s = self.server()
        token = self.login(s)["access_token"]
        keys = "?keys=playback.audio_language&keys=playback.subtitle_mode"
        status, _, effective = self.profile_call(s, token, "/api/v2/settings/values/effective" + keys)
        self.assertEqual(200, status)
        self.assertEqual({"playback.audio_language": None, "playback.subtitle_mode": "auto"},
                         {i["key"]: i["value"] for i in effective["items"]})
        status, _, saved = self.profile_call(s, token, "/api/v2/settings/values/playback.audio_language?scope=profile", "PUT",
                                             {"value": "ja"})
        self.assertEqual((200, "ja"), (status, saved["value"]))
        status, _, effective = self.profile_call(s, token, "/api/v2/settings/values/effective" + keys)
        self.assertEqual("ja", {i["key"]: i["value"] for i in effective["items"]}["playback.audio_language"])
        self.assertEqual(204, self.profile_call(s, token, "/api/v2/settings/values/playback.audio_language?scope=profile", "DELETE")[0])
        self.assertEqual(404, self.profile_call(s, token, "/api/v2/settings/values/playback.audio_language?scope=profile", "DELETE")[0])
        # without a profile, Silo's viewer gate
        self.assertEqual(422, self.native(s, "/api/v2/settings/values/effective" + keys, token=token)[0])

    def test_the_watchlist_and_a_holiday_row_only_when_asked(self):
        """TV 1.2 (rows): NIXIE_TV_HOME_EXTRAS=1 gives the watchlist and a Christmas Seasonal Picks row; without it the
        routes are 404, as before (the app's "none")."""
        s = self.server()
        token = self.login(s)["access_token"]
        row = "/api/v2/home/sections/" + tv_native_more.HOLIDAY_ROW + "/items"
        paths = ("/api/v2/watchlist?limit=5", "/api/v2/sections/seasonal-themes", "/api/v2/profile/sections/settings", row)
        with mock.patch.dict(os.environ, {"NIXIE_TV_HOME_EXTRAS": ""}):
            self.assertEqual([404] * 4, [self.profile_call(s, token, p)[0] for p in paths])
        with mock.patch.dict(os.environ, {"NIXIE_TV_HOME_EXTRAS": "1"}):
            status, _, first = self.profile_call(s, token, "/api/v2/watchlist?limit=5&image_size=small")
            self.assertEqual((200, 5), (status, len(first["items"])))
            self.assertTrue(first["page"]["has_more"])
            every, page = list(first["items"]), first["page"]
            for _ in range(20):
                if not page["has_more"]:
                    break
                more = self.profile_call(s, token, "/api/v2/watchlist?limit=200&cursor=" + page["next_cursor"])[2]
                every, page = every + more["items"], more["page"]
            self.assertFalse(page["has_more"])
            ids = [c["content_id"] for c in every]
            self.assertEqual(len(ids), len(set(ids)))
            self.assertEqual({"movie", "series"}, {c["type"] for c in every})
            themes = self.profile_call(s, token, paths[1])[2]["themes"]
            self.assertEqual(["christmas"], [t["key"] for t in themes])
            settings = self.profile_call(s, token, paths[2])[2]["items"]
            self.assertEqual([(tv_native_more.HOLIDAY_ROW, "seasonal_themed")], [(i["id"], i["section_type"]) for i in settings])
            section = self.profile_call(s, token, row + "?item_limit=100")[2]
            self.assertEqual("home.section.seasonal.christmas.cozy", section["title_key"])
            self.assertGreaterEqual(len(section["items"]), 3)
            self.assertEqual({"movie"}, {c["type"] for c in section["items"]})
            # TV 1.4 (speed): as Silo, at most item_limit (and the section's own 100); has_more when it was cut
            small = self.profile_call(s, token, row + "?item_limit=2")[2]
            self.assertEqual((2, 2, True), (len(small["items"]), small["item_limit"], small.get("has_more")))
            self.assertEqual([c["content_id"] for c in section["items"][:2]], [c["content_id"] for c in small["items"]])
            self.assertEqual(422, self.profile_call(s, token, row + "?item_limit=101")[0])
        with mock.patch.dict(os.environ, {"NIXIE_TV_HOME_EXTRAS": "1", "NIXIE_TV_HOLIDAY_WHOLE": "1"}):
            whole = self.profile_call(s, token, row + "?item_limit=2")[2]
            self.assertEqual(whole["total_count"], len(whole["items"]))
            self.assertEqual(400, self.profile_call(s, token, "/api/v2/watchlist?cursor=x")[0])


class PinTests(unittest.TestCase):
    def test_the_desktop_server_is_the_pinned_copy(self):
        # Bug hunt M5: a change in the desktop repository's live checkout broke every sign-in.
        self.assertEqual(os.path.normcase(os.path.abspath(tvserver.DEFAULT_DESKTOP)),
                         os.path.normcase(os.path.join(HERE, "desktop")))
        with open(os.path.join(HERE, "desktop", "SOURCE.md"), encoding="utf-8") as f:
            self.assertRegex(f.read(), r"at commit \*\*[0-9a-f]{7,}\*\*")

    def test_overrides_keep_the_desktop_methods_signatures(self):
        # A method the TV server defines with a name the desktop's also has must take the same arguments: when a newer
        # desktop fake adds or changes one (fa95aa0's _device_id(self)), this fails here, not in the app's suite.
        cls = tvserver.tv_server_class(desktop, PROFILES["jellyfin-12"])
        pairs = [(cls, desktop.Server)]
        handler = cls._handler(object.__new__(cls))
        pairs.append((handler, handler.__mro__[1]))
        for tv, base in pairs:
            for name, member in vars(tv).items():
                if not callable(member) or name.startswith("__") or not hasattr(base, name):
                    continue
                with self.subTest("%s.%s" % (base.__name__, name)):
                    self.assertEqual(inspect.signature(member), inspect.signature(getattr(base, name)))


class DeviceFileTests(unittest.TestCase):
    def answers(self):
        files = [p for p in glob.glob(os.path.join(DEVICES, "*.json")) if not p.endswith(".device-profile.json")]
        self.assertTrue(files)
        for path in files:
            with open(path, encoding="utf-8") as f:
                yield os.path.basename(path), json.load(f)

    def test_answer_files_share_one_schema(self):
        keys = {"schema", "source", "device", "abis", "abis64", "memory", "display", "audioDirect", "decoders"}
        for name, data in self.answers():
            with self.subTest(name):
                self.assertEqual(data["schema"], "nixie-device-answers/1")
                self.assertLessEqual(keys, set(data))
                self.assertIn(data["source"], ("measured", "expected"))
                if data["source"] == "expected":
                    self.assertIs(data["verified"], False)
                    self.assertTrue(name.endswith(".expected.json"))

    def test_measured_emulator_answers(self):
        with open(os.path.join(DEVICES, "emulator-google-tv-api34-x86.json"), encoding="utf-8") as f:
            emu = json.load(f)
        self.assertEqual(emu["source"], "measured")
        self.assertIn("x86", emu["abis"])
        mimes = {d["mime"] for d in emu["decoders"]}
        self.assertLessEqual({"video/avc", "video/hevc", "video/x-vnd.on2.vp9", "video/av01"}, mimes)
        self.assertNotIn("audio/ac3", mimes, "no Dolby decoder on the emulator: AC-3 needs the FFmpeg decoder")

    def test_device_profile_follows_the_plan_rules(self):
        with open(os.path.join(DEVICES, "emulator-google-tv-api34-x86.device-profile.json"), encoding="utf-8") as f:
            dp = json.load(f)
        subs = {(p["Format"], p["Method"]) for p in dp["SubtitleProfiles"]}
        for fmt in ("srt", "subrip", "ttml", "vtt", "ass", "ssa"):
            self.assertIn((fmt, "Embed"), subs)
            self.assertIn((fmt, "External"), subs)
        for fmt in ("pgssub", "dvdsub", "dvbsub"):
            self.assertIn((fmt, "Embed"), subs)
            self.assertIn((fmt, "Encode"), subs)
        hls = [t for t in dp["TranscodingProfiles"] if t["Protocol"] == "hls"]
        self.assertEqual([t["Container"] for t in hls], ["mp4", "ts"], "fMP4 first, TS as the fallback")
        # the emulator's display reports no HDR, so every video codec is held to SDR
        for cp in dp["CodecProfiles"]:
            ranges = [c["Value"] for c in cp["Conditions"] if c["Property"] == "VideoRangeType"]
            self.assertEqual(ranges, ["SDR"], cp["Codec"])


if __name__ == "__main__":
    unittest.main()
