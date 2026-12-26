#!/usr/bin/env python3
"""HTTPS mock of the TMDB and TVDB APIs for the e2e tests, so they need no real credentials.

Docker's embedded DNS points these names at this container (network aliases, see e2e/run.sh):
  api.themoviedb.org   TMDB API v3
  api.thetvdb.com      TVDB API v3 (legacy keys)
  api4.thetvdb.com     TVDB API v4 (PIN)
IMDb itself (rating dataset, title pages) needs no key: the tests use the real one.

The answers come from data/<fixture>.json, written by e2e/fixtures/build_testdb.py: real
TMDB/TVDB ids mapped to their real IMDb ids. A fixture patch may bring data/<patch>.json (written
by hand), merged on top.
Only the fake credentials from the environment are accepted. Every request is appended to
$OUT/requests.jsonl, with secrets replaced by whether they were valid.

Env: FIXTURE, PATCHES (space separated), OUT, TLS_CERT, TLS_KEY, TMDB_KEY, TMDB_TOKEN, TVDB_V3_KEY, TVDB_PIN, TVDB_APP_KEY
"""
import json
import os
import re
import ssl
import sys
import threading
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

E2E = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
FIXTURE = os.environ["FIXTURE"]
OUT = os.environ.get("OUT", "/out")
TMDB_KEY = os.environ["TMDB_KEY"]
TMDB_TOKEN = os.environ["TMDB_TOKEN"]  # v4 API Read Access Token, accepted as Bearer on v3 endpoints
TVDB_V3_KEY = os.environ["TVDB_V3_KEY"]
TVDB_PIN = os.environ["TVDB_PIN"]
TVDB_APP_KEY = os.environ["TVDB_APP_KEY"]
V3_TOKEN, V4_TOKEN = "mock-tvdb-v3-token", "mock-tvdb-v4-token"

with open(os.path.join(E2E, "mock", "data", FIXTURE + ".json")) as f:
    DATA = json.load(f)
for patch in os.environ.get("PATCHES", "").split():
    path = os.path.join(E2E, "mock", "data", patch + ".json")
    if os.path.exists(path):
        with open(path) as f:
            for api, kinds in json.load(f).items():
                for kind, entries in kinds.items():
                    DATA.setdefault(api, {}).setdefault(kind, {}).update(entries)

# UpdateTool tests a TMDB key with movie 550 on startup.
DATA["tmdb"]["movie"].setdefault("550", "tt0137523")

# TVDB v4 knows legacy (v3) episodes by their own ids: series -> seasons -> episodes.
SEASONS, EPISODES = {}, {}  # season id -> (series, number); v4 episode id -> imdb
_season_ids, _episode_ids = {}, {}
for key, imdb in sorted(DATA["tvdb"]["legacy_episode"].items()):
    series, season, episode = (int(x) for x in key.split("/"))
    sid = _season_ids.setdefault((series, season), 1_000_000 + len(_season_ids))
    SEASONS[sid] = (series, season)
    eid = 2_000_000 + len(_episode_ids)
    _episode_ids[(series, season, episode)] = eid
    EPISODES[eid] = imdb
for eid, imdb in DATA["tvdb"]["episode"].items():
    EPISODES[int(eid)] = imdb


LOG_LOCK = threading.Lock()


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):
        pass

    def record(self, status, **extra):
        url = urllib.parse.urlsplit(self.path)
        entry = {"method": self.command, "host": self.headers.get("Host", "").split(":")[0], "path": url.path, "status": status}
        entry.update(extra)
        with LOG_LOCK, open(os.path.join(OUT, "requests.jsonl"), "a") as f:
            f.write(json.dumps(entry) + "\n")

    def send(self, status, body, content_type="application/json", **extra):
        if isinstance(body, (dict, list)):
            body = json.dumps(body).encode()
        elif isinstance(body, str):
            body = body.encode()
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)
        self.record(status, **extra)

    def body_json(self):
        n = int(self.headers.get("Content-Length") or 0)
        try:
            return json.loads(self.rfile.read(n) or b"{}")
        except ValueError:
            return {}

    def do_GET(self):
        self.route("GET")

    def do_POST(self):
        self.route("POST")

    def route(self, method):
        host = self.headers.get("Host", "").split(":")[0]
        handler = {"api.themoviedb.org": self.tmdb, "api.thetvdb.com": self.tvdb_v3, "api4.thetvdb.com": self.tvdb_v4}.get(host)
        if handler is None:
            return self.send(404, {"error": f"mock does not serve {host}"})
        url = urllib.parse.urlsplit(self.path)
        handler(method, url.path, urllib.parse.parse_qs(url.query))

    # --- TMDB v3 ---
    def tmdb(self, method, path, query):
        bearer = self.headers.get("Authorization")
        auth = "bearer" if bearer else "api_key"
        valid = bearer == f"Bearer {TMDB_TOKEN}" if bearer else query.get("api_key", [""])[0] == TMDB_KEY
        if not valid:
            return self.send(401, {"status_code": 7, "status_message": "Invalid API key: You must be granted a valid key."}, key_valid=False, auth=auth)
        tm = DATA["tmdb"]
        if m := re.fullmatch(r"/3/movie/(\d+)", path):
            imdb = tm["movie"].get(m[1])
            if imdb:
                return self.send(200, {"id": int(m[1]), "imdb_id": imdb, "title": f"TMDB movie {m[1]}"}, key_valid=True, auth=auth)
        elif m := re.fullmatch(r"/3/tv/(\d+)/external_ids", path):
            imdb = tm["tv"].get(m[1])
            if imdb:
                return self.send(200, {"id": int(m[1]), "imdb_id": imdb}, key_valid=True, auth=auth)
        elif m := re.fullmatch(r"/3/tv/(\d+)/season/(\d+)/episode/(\d+)/external_ids", path):
            key = f"{m[1]}/{m[2]}/{m[3]}"
            imdb = tm["episode"].get(key)
            episode_id = tm.get("episode_id", {}).get(key)
            # Like TMDB: id is the episode's own TMDB id (only known for episodes from a patch), and an episode
            # TMDB knows may have no IMDb id yet (imdb_id null)
            if imdb or episode_id:
                return self.send(200, {"id": episode_id, "imdb_id": imdb}, key_valid=True, auth=auth)
        self.send(404, {"status_code": 34, "status_message": "The resource you requested could not be found."}, key_valid=True, auth=auth)

    # --- TVDB v3 ---
    def tvdb_v3(self, method, path, query):
        if method == "POST" and path == "/login":
            ok = self.body_json().get("apikey") == TVDB_V3_KEY
            return self.send(200 if ok else 401, {"token": V3_TOKEN} if ok else {"Error": "API Key Required"}, key_valid=ok)
        if self.headers.get("Authorization") != f"Bearer {V3_TOKEN}":
            return self.send(401, {"Error": "Not authorized"}, token_valid=False)
        tv = DATA["tvdb"]
        if m := re.fullmatch(r"/series/(\d+)/episodes/query", path):
            key = f"{m[1]}/{query.get('airedSeason', [''])[0]}/{query.get('airedEpisode', [''])[0]}"
            imdb = tv["legacy_episode"].get(key)
            if imdb:
                return self.send(200, {"data": [{"imdbId": imdb}]}, token_valid=True)
        elif m := re.fullmatch(r"/series/(\d+)", path):
            imdb = tv["series"].get(m[1])
            if imdb:
                return self.send(200, {"data": {"id": int(m[1]), "imdbId": imdb}}, token_valid=True)
        elif m := re.fullmatch(r"/movies/(\d+)", path):
            imdb = tv["movie"].get(m[1])
            if imdb:
                return self.send(200, {"data": {"id": int(m[1]), "remoteids": [{"source_id": 2, "source_name": "IMDB", "id": imdb}]}}, token_valid=True)
        self.send(404, {"Error": "ID not found"}, token_valid=True)

    # --- TVDB v4 ---
    def tvdb_v4(self, method, path, query):
        if method == "POST" and path == "/v4/login":
            body = self.body_json()
            ok = body.get("pin") == TVDB_PIN and body.get("apikey") == TVDB_APP_KEY
            return self.send(200 if ok else 401, {"status": "success", "data": {"token": V4_TOKEN}} if ok
                             else {"status": "failure", "message": "Unauthorized"}, key_valid=ok)
        if self.headers.get("Authorization") != f"Bearer {V4_TOKEN}":
            return self.send(401, {"status": "failure", "message": "Unauthorized"}, token_valid=False)
        tv = DATA["tvdb"]
        found = lambda data: self.send(200, {"status": "success", "data": data}, token_valid=True)
        remote = lambda imdb: [{"id": imdb, "type": 2, "sourceName": "IMDB"}]
        if m := re.fullmatch(r"/v4/series/(\d+)/extended", path):
            sid = int(m[1])
            seasons = [{"id": k, "seriesId": s, "number": n, "name": "Aired Order"} for k, (s, n) in SEASONS.items() if s == sid]
            imdb = tv["series"].get(m[1])
            if imdb or seasons:
                return found({"id": sid, "remoteIds": remote(imdb) if imdb else [], "seasons": seasons})
        elif m := re.fullmatch(r"/v4/seasons/(\d+)/extended", path):
            if int(m[1]) in SEASONS:
                series, number = SEASONS[int(m[1])]
                eps = [{"id": eid, "seriesId": s, "seasonNumber": n, "number": e} for (s, n, e), eid in _episode_ids.items() if (s, n) == (series, number)]
                return found({"id": int(m[1]), "episodes": eps})
        elif m := re.fullmatch(r"/v4/episodes/(\d+)/extended", path):
            imdb = EPISODES.get(int(m[1]))
            if imdb:
                return found({"id": int(m[1]), "remoteIds": remote(imdb)})
        elif m := re.fullmatch(r"/v4/movies/(\d+)/extended", path):
            imdb = tv["movie"].get(m[1])
            if imdb:
                return found({"id": int(m[1]), "remoteIds": remote(imdb)})
        self.send(404, {"status": "failure", "message": "NotFoundException"}, token_valid=True)


def main():
    os.makedirs(OUT, exist_ok=True)
    server = ThreadingHTTPServer(("0.0.0.0", 443), Handler)
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ctx.load_cert_chain(os.environ["TLS_CERT"], os.environ["TLS_KEY"])
    server.socket = ctx.wrap_socket(server.socket, server_side=True)
    print(f"mock: serving fixture {FIXTURE} on :443", flush=True)
    server.serve_forever()


if __name__ == "__main__":
    sys.exit(main())
