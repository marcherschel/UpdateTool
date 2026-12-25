#!/usr/bin/env python3
"""Builds the e2e fixture databases from real Plex databases.

Run once, locally, by build-testdb.sh (never in CI). No database is committed, only text:
  e2e/fixtures/<name>.sql       Plex schema plus the kept, anonymized rows (e2e/run.sh builds the DB from it)
  e2e/fixtures/<name>.json      what every kept item is and which IMDb id it must resolve to
  e2e/mock/data/<name>.json     TMDB/TVDB answers the mock serves for this fixture

Only movie and TV show metadata survives, which is public catalog data. Everything about the
user (accounts, devices, watch history, file paths, play queues, preferences, other libraries)
is deleted. Items are sampled per resolution path so every code path in UpdateTool is covered.

Every IMDb id is real (the ratings come from the real IMDb at test time): it comes from Plex's own external id tags (imdb://, tmdb://, tvdb://) in
the source databases, or for legacy TVDB episodes from IMDb's public title.episode dataset.
Nothing about the library is sent anywhere while building.

Usage: build_testdb.py <recipe> <source.db> <scratch.db> <e2e-dir> <title.episode.tsv.gz> [<other source dbs for tags>...]
"""
import collections
import gzip
import hashlib
import json
import random
import re
import shutil
import sqlite3
import sys
import urllib.parse
import uuid

MOVIE, SHOW, SEASON, EPISODE = 1, 2, 3, 4
KIND = {MOVIE: "movie", SHOW: "show", SEASON: "season", EPISODE: "episode"}
EXTERNAL_ID_TAG = 314
EPOCH = "2020-01-01 00:00:00"

# Tables whose rows are kept (trimmed to what the tests need). Every other plain table is emptied.
KEEP_TABLES = {"library_sections", "section_locations", "metadata_items", "media_items", "taggings", "tags",
               "schema_migrations", "stream_types", "sqlite_sequence", "sqlite_stat1"}


class Fixture:
    def __init__(self, src, out, tag_sources):
        shutil.copyfile(src, out)
        self.db = sqlite3.connect(out)
        self.db.row_factory = sqlite3.Row
        # The schema as Plex wrote it, dumped later. Indexes with Plex's ICU collation can't be
        # maintained without Plex's SQLite, so they are dropped from this scratch copy; the
        # dump still creates them.
        self.master = self.db.execute("SELECT type, name, tbl_name, sql FROM sqlite_master WHERE sql IS NOT NULL ORDER BY rowid").fetchall()
        for r in self.master:
            if r["type"] == "index" and re.search(r"(?i)collate\s+(?!binary|nocase|rtrim)\w", r["sql"]):
                self.db.execute(f'DROP INDEX "{r["name"]}"')
        self.rand = random.Random(4711)
        # Triggers keep Plex's full text indexes in sync; the ICU ones need Plex's SQLite. They are
        # dropped while editing and restored afterwards, the indexes are rebuilt by build-testdb.sh.
        self.triggers = self.db.execute("SELECT name, sql FROM sqlite_master WHERE type = 'trigger'").fetchall()
        for t in self.triggers:
            self.db.execute(f'DROP TRIGGER "{t["name"]}"')
        self.keep = set()
        self.expect = {}          # metadata_item id -> expectation
        self.mock = {"tmdb": {"movie": {}, "tv": {}, "episode": {}},
                     "tvdb": {"movie": {}, "series": {}, "episode": {}, "legacy_episode": {}}}
        self.ext_maps = load_external_maps([src] + tag_sources)

    # ---------- reading ----------
    def items(self, where, args=()):
        return self.db.execute(f'SELECT * FROM metadata_items WHERE {where} ORDER BY id', args).fetchall()

    def tags(self, item_id):
        out = {}
        for r in self.db.execute("SELECT t.tag FROM taggings tg JOIN tags t ON t.id = tg.tag_id "
                                 "WHERE tg.metadata_item_id = ? AND t.tag_type = ?", (item_id, EXTERNAL_ID_TAG)):
            scheme, _, ident = r["tag"].partition("://")
            out[scheme] = ident
        return out

    def children(self, item_id):
        return self.items("parent_id = ?", (item_id,))

    def sample(self, rows, n):
        rows = list(rows)
        self.rand.shuffle(rows)
        return sorted(rows[:n], key=lambda r: r["id"])

    # ---------- selecting ----------
    def keep_item(self, row, path, imdb, field):
        self.keep.add(row["id"])
        self.expect[row["id"]] = {"id": row["id"], "kind": KIND.get(row["metadata_type"], str(row["metadata_type"])),
                                  "section": row["library_section_id"], "path": path, "imdb": imdb, "field": field}

    def keep_show(self, show, path, field, max_seasons=2, max_episodes=3, imdb_of=None):
        """Keeps a show with a few seasons and episodes. imdb_of(row) gives the IMDb id expected for an item."""
        imdb_of = imdb_of or (lambda r: self.tags(r["id"]).get("imdb"))
        self.keep_item(show, path, imdb_of(show), field)
        for season in sorted(self.children(show["id"]), key=lambda r: r["index"] or 0)[:max_seasons]:
            self.keep_item(season, path, None, field)  # IMDb has no ratings for seasons
            for ep in sorted(self.children(season["id"]), key=lambda r: r["index"] or 0)[:max_episodes]:
                self.keep_item(ep, path, imdb_of(ep), field)

    def drop_tag(self, item_id, scheme):
        self.db.execute("DELETE FROM taggings WHERE metadata_item_id = ? AND tag_id IN "
                        "(SELECT id FROM tags WHERE tag_type = ? AND tag LIKE ?)", (item_id, EXTERNAL_ID_TAG, scheme + "://%"))

    def new_section(self, like_id, new_id, name, agent, section_type):
        cols = [r[1] for r in self.db.execute("PRAGMA table_info(library_sections)") if r[1] not in ("id", "name", "agent", "section_type")]
        self.db.execute(f"INSERT INTO library_sections (id, name, agent, section_type, {','.join(cols)}) "
                        f"SELECT ?, ?, ?, ?, {','.join(cols)} FROM library_sections WHERE id = ?",
                        (new_id, name, agent, section_type, like_id))

    def move(self, item_id, section_id, guid):
        self.db.execute("UPDATE metadata_items SET library_section_id = ?, guid = ? WHERE id = ?", (section_id, guid, item_id))
        self.db.execute("UPDATE media_items SET library_section_id = ? WHERE metadata_item_id = ?", (section_id, item_id))
        self.expect[item_id]["section"] = section_id

    # ---------- stripping ----------
    def strip(self, sections, names):
        db = self.db
        keep = sorted(self.keep)
        db.execute("CREATE TEMP TABLE keep(id INTEGER PRIMARY KEY)")
        db.executemany("INSERT INTO keep VALUES (?)", [(i,) for i in keep])
        db.execute("DELETE FROM metadata_items WHERE id NOT IN (SELECT id FROM keep)")
        db.execute("DELETE FROM media_items WHERE metadata_item_id NOT IN (SELECT id FROM keep)")
        # Only external ids stay as tags: genres, people, studios, ... are not needed.
        db.execute("DELETE FROM taggings WHERE metadata_item_id NOT IN (SELECT id FROM keep) "
                   f"OR tag_id NOT IN (SELECT id FROM tags WHERE tag_type = {EXTERNAL_ID_TAG})")
        db.execute("DELETE FROM tags WHERE id NOT IN (SELECT tag_id FROM taggings)")
        db.execute(f"DELETE FROM library_sections WHERE id NOT IN ({','.join(map(str, sections))})")

        virtual = {r[0] for r in db.execute("SELECT name FROM sqlite_master WHERE type = 'table' AND sql LIKE 'CREATE VIRTUAL%'")}
        for (table,) in db.execute("SELECT name FROM sqlite_master WHERE type = 'table'").fetchall():
            if table in KEEP_TABLES or table in virtual:
                continue
            db.execute(f'DELETE FROM "{table}"')  # incl. FTS/spellfix shadow tables: rebuilt later

        # Anonymize what is left.
        for sid in sections:
            u = str(uuid.uuid5(uuid.NAMESPACE_URL, f"updatetool-e2e/{names[sid]}"))
            fields = db.execute("SELECT user_fields FROM library_sections WHERE id = ?", (sid,)).fetchone()[0] or ""
            settings = "&".join(p for p in fields.split("&") if p.startswith("pr%3A"))  # library settings only
            db.execute("UPDATE library_sections SET name = ?, name_sort = ?, uuid = ?, user_fields = ?, user_thumb_url = '', "
                       "user_art_url = '', user_theme_music_url = '', query_xml = NULL, library_id = NULL WHERE id = ?",
                       (names[sid], names[sid], u, settings, sid))
            slug = re.sub(r"[^a-z0-9]+", "-", names[sid].lower()).strip("-")
            db.execute("INSERT INTO section_locations (library_section_id, root_path, available) VALUES (?, ?, 1)", (sid, f"/data/{slug}"))
        db.execute("DELETE FROM section_locations WHERE library_section_id NOT IN (SELECT id FROM library_sections) OR root_path NOT LIKE '/data/%'")
        loc = {r[0]: r[1] for r in db.execute("SELECT library_section_id, id FROM section_locations")}
        for r in db.execute("SELECT id, library_section_id FROM media_items").fetchall():
            # Nothing about the files: sizes, bitrates and codecs could identify the exact release a user has.
            db.execute("UPDATE media_items SET section_location_id = ?, hints = NULL, settings = NULL, source = NULL, "
                       "extra_data = NULL, width = NULL, height = NULL, size = NULL, duration = NULL, bitrate = NULL, "
                       "container = NULL, video_codec = NULL, audio_codec = NULL, display_aspect_ratio = NULL, "
                       "frames_per_second = NULL, audio_channels = NULL, sample_aspect_ratio = NULL, color_trc = NULL, "
                       f"created_at = '{EPOCH}', updated_at = '{EPOCH}' WHERE id = ?", (loc.get(r[1]), r[0]))
        # Nothing about when the user added, refreshed or changed anything.
        db.execute("UPDATE metadata_items SET user_thumb_url = '', user_art_url = '', user_banner_url = '', user_music_url = '', "
                   "user_fields = '', summary = '', tagline = '', trivia = '', quotes = '', tags_collection = '', "
                   f"added_at = '{EPOCH}', created_at = '{EPOCH}', updated_at = '{EPOCH}', refreshed_at = '{EPOCH}', "
                   "deleted_at = NULL, changed_at = 1, resources_changed_at = 1")
        db.execute(f"UPDATE library_sections SET created_at = '{EPOCH}', updated_at = '{EPOCH}', scanned_at = '{EPOCH}', "
                   "changed_at = 1, content_changed_at = 1")
        db.execute(f"UPDATE tags SET created_at = '{EPOCH}', updated_at = '{EPOCH}'")
        db.execute(f"UPDATE taggings SET created_at = '{EPOCH}'")
        for (i,) in db.execute("SELECT id FROM metadata_items").fetchall():
            db.execute("UPDATE metadata_items SET hash = ? WHERE id = ?", (hashlib.sha1(f"e2e/{i}".encode()).hexdigest(), i))
        db.execute("UPDATE tags SET user_thumb_url = '', user_art_url = '', user_music_url = ''")
        db.execute("UPDATE taggings SET thumb_url = NULL")

    def finish(self, extra_sql=()):
        for sql in extra_sql:
            self.db.execute(sql)
        self.db.commit()

    def dump(self, path):
        """Writes the schema and the kept rows as SQL. No database file is committed: e2e/run.sh
        builds the database from this with Plex's SQLite, which brings the ICU tokenizer the
        full text indexes need."""
        db = self.db
        master = self.master
        virtual = [r["name"] for r in master if r["type"] == "table" and r["sql"].upper().startswith("CREATE VIRTUAL")]
        suffixes = ("_segments", "_segdir", "_docsize", "_stat", "_content", "_vocab", "_node", "_parent", "_rowid")
        shadow = lambda name: name.startswith("sqlite_") or any(name == v + s for v in virtual for s in suffixes)
        with open(path, "w", encoding="utf-8") as out:
            out.write("-- Generated by e2e/fixtures/build_testdb.py from a real Plex database: schema plus a\n"
                      "-- small anonymized sample of public movie / TV metadata. Do not edit by hand.\n")
            out.write("PRAGMA foreign_keys = OFF;\nBEGIN;\n")
            for r in master:
                if r["type"] == "table" and not shadow(r["name"]):
                    out.write(r["sql"] + ";\n")
            for r in master:
                if r["type"] == "index" and not shadow(r["tbl_name"]):
                    out.write(r["sql"] + ";\n")
            for table in ("library_sections", "section_locations", "schema_migrations", "metadata_items", "media_items", "tags", "taggings"):
                cols = [c[1] for c in db.execute(f'PRAGMA table_info("{table}")')]
                if table == "schema_migrations":
                    db.execute("UPDATE schema_migrations SET rollback_sql = NULL")
                select = " || ',' || ".join(f'quote("{c}")' for c in cols)
                collist = ",".join(f'"{c}"' for c in cols)
                for (values,) in db.execute(f'SELECT {select} FROM "{table}" ORDER BY rowid'):
                    out.write(f'INSERT INTO "{table}" ({collist}) VALUES ({values});\n')
            for t in self.triggers:
                out.write(t["sql"] + ";\n")
            for v in virtual:
                if v.startswith("fts4_"):
                    out.write(f"INSERT INTO {v}({v}) VALUES('rebuild');\n")
            out.write("COMMIT;\n")
            # Plex runs its database in WAL mode, where UpdateTool's open reader doesn't block the
            # write through Plex SQLite. The journal mode is not part of the schema, so set it here.
            out.write("PRAGMA journal_mode = WAL;\n")
        db.close()


def write_modern_patch(db, path):
    """Plex 1.40 (migration 202309200901) stores extra_data as JSON: the decoded key/value pairs
    plus the old url-encoded string under "url". Applied on top of mixed.sql, this turns the
    fixture into a current database, so UpdateTool's new extra_data path is tested too."""
    with open(path, "w", encoding="utf-8") as out:
        out.write("-- Generated by e2e/fixtures/build_testdb.py: mixed.sql as a Plex >= 1.40 database (JSON extra_data).\n")
        out.write("BEGIN;\nINSERT INTO schema_migrations (version) VALUES ('202309200901');\n")
        for item_id, extra in db.execute("SELECT id, extra_data FROM metadata_items WHERE extra_data IS NOT NULL AND extra_data != '' ORDER BY id"):
            pairs = [p.split("=", 1) for p in extra.split("&") if p]
            fields = {urllib.parse.unquote(k): urllib.parse.unquote(v) for k, v in (p if len(p) == 2 else (p[0], "") for p in pairs)}
            fields["url"] = extra
            value = "{" + ",".join(f'"{k}":"{v}"' for k, v in fields.items()) + "}"
            out.write("UPDATE metadata_items SET extra_data = '%s' WHERE id = %d;\n" % (value.replace("'", "''"), item_id))
        out.write("COMMIT;\n")


def load_external_maps(paths):
    """(scheme, metadata_type) -> {external id: imdb id}, from Plex's external id tags in all source DBs."""
    maps = collections.defaultdict(dict)
    for p in paths:
        con = sqlite3.connect(f"file:{p}?immutable=1", uri=True)
        per = collections.defaultdict(dict)
        for mid, mt, tag in con.execute("SELECT tg.metadata_item_id, m.metadata_type, t.tag FROM taggings tg "
                                        "JOIN tags t ON t.id = tg.tag_id JOIN metadata_items m ON m.id = tg.metadata_item_id "
                                        "WHERE t.tag_type = ?", (EXTERNAL_ID_TAG,)):
            scheme, _, ident = tag.partition("://")
            per[(mid, mt)][scheme] = ident
        for (mid, mt), ids in per.items():
            if "imdb" in ids:
                for scheme in ("tmdb", "tvdb"):
                    if scheme in ids:
                        maps[(scheme, mt)][ids[scheme]] = ids["imdb"]
        con.close()
    return maps


def load_episodes(path, parents):
    """{(show imdb id, season, episode): episode imdb id} from IMDb's public title.episode dataset."""
    out = {}
    with gzip.open(path, "rt", encoding="utf-8") as f:
        next(f)
        for line in f:
            tconst, parent, season, episode = line.rstrip("\n").split("\t")
            if parent in parents and season.isdigit() and episode.isdigit():
                out[(parent, int(season), int(episode))] = tconst
    return out


def legacy_id(guid):
    return re.match(r"^[^:]+://([^?]+)", guid).group(1)


# ------------------------------------------------------------------ recipes

def recipe_new(fx, episodes):
    """Recent schema: a new-agent movie library that does not use IMDb ratings (must be skipped)
    and a new-agent TV library (needs UNLOCK_FOR_NEW_TV_AGENT)."""
    movies = fx.items("library_section_id = 5 AND metadata_type = 1 AND guid LIKE 'plex://movie/%'")
    for m in fx.sample([m for m in movies if "imdb" in fx.tags(m["id"])], 8):
        fx.keep_item(m, "skipped-library", fx.tags(m["id"])["imdb"], "audience_rating")
    for show in fx.items("library_section_id = 3 AND metadata_type = 2"):
        fx.keep_show(show, "new-tv-agent", "audience_rating", max_seasons=2, max_episodes=4)
    fx.strip([3, 5], {3: "TV Shows", 5: "Movies (Plex ratings)"})
    fx.finish()


def recipe_mixed(fx, episodes):
    """New movie agent with IMDb ratings, new TV agent with legacy items inside, plus a legacy
    TMDB movie and TV library made from real items whose ids are known."""
    movies = [m for m in fx.items("library_section_id = 3 AND metadata_type = 1 AND guid LIKE 'plex://movie/%' AND media_item_count = 1")]
    tagged = {m["id"]: fx.tags(m["id"]) for m in movies}
    with_imdb = [m for m in movies if "imdb" in tagged[m["id"]]]
    pool = fx.sample(with_imdb, 200)

    def take(n, cond=lambda m: True):
        """Takes n movies matching cond out of the pool, so no movie is used for two paths."""
        picked = [m for m in pool if cond(m)][:n]
        for m in picked:
            pool.remove(m)
        return picked

    for m in take(12):
        fx.keep_item(m, "imdb-tag", tagged[m["id"]]["imdb"], "audience_rating")
    # Items Plex only knows by TMDB / TVDB id: real items with the IMDb tag taken away, so the
    # mock can answer with their real IMDb id.
    for m in take(5, lambda m: "tmdb" in tagged[m["id"]]):
        t = tagged[m["id"]]
        fx.keep_item(m, "tmdb-only", t["imdb"], "audience_rating")
        fx.drop_tag(m["id"], "imdb")
        fx.mock["tmdb"]["movie"][t["tmdb"]] = t["imdb"]
    for m in take(4, lambda m: "tvdb" in tagged[m["id"]]):
        t = tagged[m["id"]]
        fx.keep_item(m, "tvdb-only", t["imdb"], "audience_rating")
        fx.drop_tag(m["id"], "imdb")
        fx.drop_tag(m["id"], "tmdb")
        fx.mock["tvdb"]["movie"][t["tvdb"]] = t["imdb"]
    # Really only known to TMDB (no IMDb id anywhere): must stay untouched.
    unknown = [m for m in movies if set(tagged[m["id"]]) == {"tmdb"} and tagged[m["id"]]["tmdb"] not in fx.ext_maps[("tmdb", MOVIE)]]
    for m in fx.sample(unknown, 2):
        fx.keep_item(m, "tmdb-unknown", None, "audience_rating")

    # Legacy TMDB movie library from real items.
    fx.new_section(3, 101, "Movies (TMDB agent)", "com.plexapp.agents.themoviedb", 1)
    for m in take(4, lambda m: "tmdb" in tagged[m["id"]]):
        t = tagged[m["id"]]
        fx.keep_item(m, "legacy-tmdb", t["imdb"], "rating")
        fx.move(m["id"], 101, f"com.plexapp.agents.themoviedb://{t['tmdb']}?lang=en")
        fx.db.execute("DELETE FROM taggings WHERE metadata_item_id = ?", (m["id"],))
        fx.mock["tmdb"]["movie"][t["tmdb"]] = t["imdb"]

    # TV: new-agent shows with IMDb tags.
    shows = fx.items("library_section_id = 6 AND metadata_type = 2 AND guid LIKE 'plex://show/%'")
    new_shows = [s for s in shows if "imdb" in fx.tags(s["id"])]
    picked = fx.sample(new_shows, 4)
    for s in picked[:2]:
        fx.keep_show(s, "new-tv-agent", "audience_rating")
    # A new-agent show only known by TVDB id (IMDb tags taken away from show and episodes).
    s = picked[2]
    fx.keep_show(s, "new-tv-agent-tvdb", "audience_rating")
    for i in [i for i, e in fx.expect.items() if e["path"] == "new-tv-agent-tvdb"]:
        t = fx.tags(i)
        if "tvdb" in t and "imdb" in t:
            kind = "series" if fx.expect[i]["kind"] == "show" else "episode"
            fx.mock["tvdb"][kind][t["tvdb"]] = t["imdb"]
            fx.drop_tag(i, "imdb")
            fx.drop_tag(i, "tmdb")
        elif fx.expect[i]["kind"] != "season":
            fx.expect[i]["imdb"] = None
    # Legacy TMDB TV library from a real new-agent show with TMDB ids.
    s = picked[3]
    show_tmdb = fx.tags(s["id"]).get("tmdb")
    fx.new_section(6, 102, "TV Shows (TMDB agent)", "com.plexapp.agents.themoviedb", 2)
    fx.keep_show(s, "legacy-tmdb-tv", "rating")
    for i in [i for i, e in fx.expect.items() if e["path"] == "legacy-tmdb-tv"]:
        row = fx.db.execute("SELECT * FROM metadata_items WHERE id = ?", (i,)).fetchone()
        imdb = fx.tags(i).get("imdb")
        if fx.expect[i]["kind"] == "show":
            key, guid = show_tmdb, f"com.plexapp.agents.themoviedb://{show_tmdb}?lang=en"
            if imdb: fx.mock["tmdb"]["tv"][show_tmdb] = imdb
        elif fx.expect[i]["kind"] == "season":
            guid = f"com.plexapp.agents.themoviedb://{show_tmdb}/{row['index']}?lang=en"
        else:
            season = fx.db.execute("SELECT \"index\" FROM metadata_items WHERE id = ?", (row["parent_id"],)).fetchone()[0]
            key = f"{show_tmdb}/{season}/{row['index']}"
            guid = f"com.plexapp.agents.themoviedb://{key}?lang=en"
            if imdb: fx.mock["tmdb"]["episode"][key] = imdb
        if fx.expect[i]["kind"] != "season":
            fx.expect[i]["imdb"] = imdb
        fx.move(i, 102, guid)
        fx.db.execute("DELETE FROM taggings WHERE metadata_item_id = ?", (i,))

    # Legacy TVDB items inside the new-agent TV library (Rick and Morty, real ids).
    legacy_tvdb(fx, episodes, "library_section_id = 6 AND guid LIKE 'com.plexapp.agents.thetvdb://%' AND metadata_type = 2", 1)
    fx.strip([3, 6, 101, 102], {3: "Movies", 6: "TV Shows", 101: "Movies (TMDB agent)", 102: "TV Shows (TMDB agent)"})
    fx.finish()


def legacy_tvdb(fx, episodes, where, n_unknown):
    shows = fx.items(where)
    known = [s for s in shows if legacy_id(s["guid"]) in fx.ext_maps[("tvdb", SHOW)]]
    unknown = fx.sample([s for s in shows if s not in known], n_unknown)

    def imdb_of(row):
        ident = legacy_id(row["guid"]).split("/")
        show_imdb = fx.ext_maps[("tvdb", SHOW)].get(ident[0])
        if show_imdb is None:
            return None
        if len(ident) == 1:
            fx.mock["tvdb"]["series"][ident[0]] = show_imdb
            return show_imdb
        if len(ident) == 3:
            ep = episodes.get((show_imdb, int(ident[1]), int(ident[2])))
            if ep:
                fx.mock["tvdb"]["legacy_episode"]["/".join(ident)] = ep
            return ep
        return None

    for s in known:
        fx.keep_show(s, "legacy-tvdb", "rating", imdb_of=imdb_of)
    for s in unknown:
        fx.keep_show(s, "legacy-tvdb-unknown", "rating", max_seasons=1, max_episodes=2, imdb_of=lambda r: None)


def recipe_legacy(fx, episodes):
    """2020 schema: legacy IMDb movie agent and legacy TVDB TV agent."""
    movies = fx.items("library_section_id = 1 AND metadata_type = 1 AND guid LIKE 'com.plexapp.agents.imdb://tt%' AND media_item_count = 1")
    for m in fx.sample(movies, 12):
        fx.keep_item(m, "legacy-imdb", legacy_id(m["guid"]), "rating")
    legacy_tvdb(fx, episodes, "library_section_id = 7 AND guid LIKE 'com.plexapp.agents.thetvdb://%' AND metadata_type = 2", 1)
    # The TMDB agent library: items Plex itself could not match (local://) and one TMDB id nobody knows.
    for m in fx.sample(fx.items("library_section_id = 22 AND metadata_type = 1 AND guid LIKE 'local://%'"), 2):
        fx.keep_item(m, "no-resolver", None, "rating")
    for m in fx.items("library_section_id = 22 AND metadata_type = 1 AND guid LIKE 'com.plexapp.agents.themoviedb://%'"):
        fx.keep_item(m, "tmdb-unknown", None, "rating")
    fx.strip([1, 7, 22], {1: "Movies", 7: "TV Shows", 22: "Movies (TMDB agent)"})
    fx.finish()


RECIPES = {"new": recipe_new, "mixed": recipe_mixed, "legacy": recipe_legacy}
LEGACY_SHOWS = {"tt2861424", "tt1520211"}  # Rick and Morty, The Walking Dead (episode ids from title.episode)


def main():
    recipe, src, out, outdir, episodes_path, *others = sys.argv[1:]
    fx = Fixture(src, out, others)
    parents = set(fx.ext_maps[("tvdb", SHOW)].values())
    episodes = load_episodes(episodes_path, parents)
    RECIPES[recipe](fx, episodes)
    expect = sorted(fx.expect.values(), key=lambda e: e["id"])
    if recipe == "mixed":
        write_modern_patch(fx.db, f"{outdir}/fixtures/mixed-modern.sql")
    fx.dump(f"{outdir}/fixtures/{recipe}.sql")
    with open(f"{outdir}/fixtures/{recipe}.json", "w") as f:
        json.dump({"fixture": recipe, "items": expect}, f, indent=1)
    with open(f"{outdir}/mock/data/{recipe}.json", "w") as f:
        json.dump(fx.mock, f, indent=1, sort_keys=True)
    counts = collections.Counter((e["path"], e["kind"]) for e in expect)
    for (path, kind), n in sorted(counts.items()):
        print(f"  {recipe}: {path:22} {kind:8} {n}")


if __name__ == "__main__":
    main()
