#!/usr/bin/env python3
"""Checks the outcome of one e2e scenario (called by e2e/run.sh).

Usage: assert.py <e2e dir> <scenario> <out dir> <tmdb key> <tvdb v3 key> <tvdb pin> <tmdb token>

- Every item on an expected path got its IMDb rating (exactly the one in the real IMDb dataset
  UpdateTool downloaded) and the IMDb badge in extra_data. Every other item is exactly as before.
  An item missing from the dataset may be rated by screen scraping imdb.com, or stay as it was.
- Plex's ratings list (taggings of tag_type 316): the IMDb entry has the item's new rating, the other
  sources stay, or with ratings_list "imdb_only" (IMDB_RATINGS_ONLY) only IMDb is left. Untouched
  items keep their list as it was.
- On a second run on the same /config, nothing changes and no item is looked up again.
- The fake credentials appear nowhere: not in container output, not in UpdateTool's log files.
- Hosts the scenario has no credentials for were never called, and no path matched no_requests_matching.
- Every pattern in expect_requests matched a request path (e.g. a provider that must have been tried).
- With tmdb_auth set, every TMDB request authenticated that way ("api_key" or "bearer").
"""
import collections
import glob
import json
import os
import re
import sqlite3
import sys

e2e, name, out, *secrets = sys.argv[1:]
scenario = json.load(open(os.path.join(e2e, "scenarios.json")))[name]
items = json.load(open(os.path.join(e2e, "fixtures", scenario["fixture"] + ".json")))["items"]
# Patches may bring their own expectations (same id: replaced, new id: added).
for patch in scenario.get("patches", []) + scenario.get("between_runs", []):
    sidecar = os.path.join(e2e, "fixtures", patch + ".json")
    if os.path.exists(sidecar):
        extra = {i["id"]: i for i in json.load(open(sidecar))["items"]}
        items = [extra.pop(i["id"], i) for i in items] + list(extra.values())
runs = scenario.get("runs", 1)
expected_paths = set(scenario["expect"])
failures = []


def fail(msg):
    failures.append(msg)


def rows(db):
    con = sqlite3.connect(f"file:{db}?immutable=1", uri=True)
    con.row_factory = sqlite3.Row
    result = {r["id"]: dict(r) for r in con.execute("SELECT id, rating, audience_rating, extra_data FROM metadata_items")}
    con.close()
    return result


IMDB_RATING = "imdb://image.rating"


def ratings_lists(db):
    """metadata_item id -> [(source image, value)] of Plex's ratings list."""
    con = sqlite3.connect(f"file:{db}?immutable=1", uri=True)
    result = collections.defaultdict(list)
    for item, tag, text in con.execute('SELECT tg.metadata_item_id, t.tag, tg.text FROM taggings tg JOIN tags t ON t.id = tg.tag_id '
                                       'WHERE t.tag_type = 316 ORDER BY tg.metadata_item_id, t.tag, tg.id'):
        result[item].append((tag.lower(), text))
    con.close()
    return result


def has_imdb_badge(extra, field):
    key = "at:audienceRatingImage" if field == "audience_rating" else "at:ratingImage"
    extra = extra or ""
    if extra.startswith("{"):
        return f'"{key}":"imdb://image.rating"' in extra
    return key.replace(":", "%3A") + "=imdb%3A%2F%2Fimage%2Erating" in extra


dataset = {}
try:
    with open(os.path.join(out, "config", "rating_set.tsv"), encoding="utf-8") as f:
        for line in f:
            parts = line.rstrip("\n").split("\t")
            if len(parts) >= 2 and parts[0].startswith("tt"):
                dataset[parts[0]] = float(parts[1])
except FileNotFoundError:
    if expected_paths:
        fail("UpdateTool did not download the IMDb rating dataset (no rating_set.tsv in /config)")

def schema(db):
    con = sqlite3.connect(f"file:{db}?immutable=1", uri=True)
    result = dict(con.execute("SELECT type || ' ' || name, sql FROM sqlite_master").fetchall())
    con.close()
    return result


# UpdateTool must leave Plex's schema as it found it: e.g. the triggers that keep the full text
# indexes in sync (Plex's search breaks and FTS reports "database disk image is malformed" without them).
schema_before = schema(os.path.join(out, "before.db"))
for run in range(1, runs + 1):
    schema_after = schema(os.path.join(out, f"after-run{run}.db"))
    for k in sorted(schema_before.keys() - schema_after.keys()):
        fail(f"run {run} removed {k} from the database")
    for k in sorted(schema_after.keys() - schema_before.keys()):
        fail(f"run {run} added {k} to the database")

before = rows(os.path.join(out, "before.db"))
after = rows(os.path.join(out, f"after-run{runs}.db"))
lists_before = ratings_lists(os.path.join(out, "before.db"))
lists_after = ratings_lists(os.path.join(out, f"after-run{runs}.db"))
ratings_list_mode = scenario.get("ratings_list", "keep")
updated = untouched = 0
paths_seen = {i["path"] for i in items}
for p in expected_paths - paths_seen:
    fail(f"scenario expects path {p!r}, which fixture {scenario['fixture']} does not have")

for item in items:
    b, a = before.get(item["id"]), after.get(item["id"])
    if b is None:
        b = {"rating": None, "audience_rating": None, "extra_data": None}
    label = f"{item['path']} {item['kind']} #{item['id']}"
    if a is None:
        fail(f"{label}: deleted from the database")
        continue
    if item["path"] in expected_paths and item["kind"] != "season" and item.get("imdb"):
        value = a[item["field"]]
        expected = dataset.get(item["imdb"])
        if expected is None:
            if (a["rating"], a["audience_rating"], a["extra_data"]) == (b["rating"], b["audience_rating"], b["extra_data"]):
                continue  # not in the dataset and not scraped: nothing to set
            if value is None or not 0 < value <= 10:
                fail(f"{label}: scraped {item['field']} is {value} ({item['imdb']})")
        elif value is None or abs(value - expected) > 0.001:
            fail(f"{label}: {item['field']} is {value}, IMDb has {expected} for {item['imdb']}")
        updated += 1
        if not has_imdb_badge(a["extra_data"], item["field"]):
            fail(f"{label}: no IMDb rating badge in extra_data: {a['extra_data']!r:.160}")
        if item["field"] == "audience_rating" and a["rating"] is not None:
            fail(f"{label}: critic rating not cleared ({a['rating']})")
        lb, la = lists_before.get(item["id"], []), lists_after.get(item["id"], [])
        if expected is not None and lb:
            others = [e for e in lb if e[0] != IMDB_RATING]
            if ratings_list_mode == "imdb_only":
                want_others, want_imdb = [], 1
            else:
                want_others, want_imdb = others, len(lb) - len(others)
            imdb = [v for t, v in la if t == IMDB_RATING]
            if [e for e in la if e[0] != IMDB_RATING] != want_others:
                fail(f"{label}: ratings list is {la}, expected {want_imdb} IMDb entry and the other sources {want_others} (was {lb})")
            elif len(imdb) != want_imdb or any(abs(float(v) - expected) > 0.001 for v in imdb):
                fail(f"{label}: IMDb entries of the ratings list are {imdb}, IMDb has {expected} for {item['imdb']} (was {lb})")
        elif la != lb:
            fail(f"{label}: ratings list changed from {lb} to {la}")
        if a["extra_data"] and before[item["id"]]["extra_data"]:
            if a["extra_data"].startswith("{") != b["extra_data"].startswith("{"):
                fail(f"{label}: extra_data format changed")
    elif item["path"] not in expected_paths:
        untouched += 1
        if lists_before.get(item["id"], []) != lists_after.get(item["id"], []):
            fail(f"{label}: ratings list changed although its path is not processed in this scenario "
                 f"({lists_before.get(item['id'], [])} -> {lists_after.get(item['id'], [])})")
        if (a["rating"], a["audience_rating"], a["extra_data"]) != (b["rating"], b["audience_rating"], b["extra_data"]):
            fail(f"{label}: changed although its path is not processed in this scenario "
                 f"(rating {b['rating']} -> {a['rating']}, audience_rating {b['audience_rating']} -> {a['audience_rating']})")

if runs > 1 and not scenario.get("between_runs"):
    first = rows(os.path.join(out, "after-run1.db"))
    changed = [i for i in after if (first[i]["rating"], first[i]["audience_rating"], first[i]["extra_data"]) != (after[i]["rating"], after[i]["audience_rating"], after[i]["extra_data"])]
    if changed:
        fail(f"second run changed items {changed[:10]}")
    if ratings_lists(os.path.join(out, "after-run1.db")) != lists_after:
        fail("second run changed Plex's ratings list")
    if "Downloading IMDB rating set" in open(os.path.join(out, f"updatetool-run{runs}.log"), encoding="utf-8", errors="replace").read():
        fail("second run downloaded the IMDb dataset again")
    for r in map(json.loads, open(os.path.join(out, f"requests-run{runs}.jsonl"))):
        if r["method"] == "GET" and not r["path"].startswith("/3/movie/550"):
            fail(f"second run looked up {r['host']}{r['path']} again instead of using its cache")

requests = [json.loads(l) for f in sorted(glob.glob(os.path.join(out, "requests-run*.jsonl"))) for l in open(f)]
for r in requests:
    if r.get("key_valid") is False or r.get("token_valid") is False:
        fail(f"UpdateTool sent an invalid credential to {r['host']}{r['path']}")
    if r["host"] in scenario.get("no_requests_to", []):
        fail(f"called {r['host']}{r['path']} without credentials for it")
    for pattern in scenario.get("no_requests_matching", []):
        if re.search(pattern, r["path"]):
            fail(f"called {r['host']}{r['path']}, which must never be requested ({pattern})")
    if r["host"] == "api.themoviedb.org" and scenario.get("tmdb_auth") and r.get("auth") != scenario["tmdb_auth"]:
        fail(f"TMDB request {r['path']} authenticated with {r.get('auth')}, expected {scenario['tmdb_auth']}")

for pattern in scenario.get("expect_requests", []):
    if not any(re.search(pattern, r["path"]) for r in requests):
        fail(f"no request matched {pattern}, although the scenario expects one")

# No secret in any output UpdateTool produced.
logs = glob.glob(os.path.join(out, "updatetool-run*.log")) + glob.glob(os.path.join(out, "config", "**", "*.log"), recursive=True)
for path in logs:
    text = open(path, encoding="utf-8", errors="replace").read()
    for secret in secrets:
        if secret in text or secret.lower() in text.lower():
            fail(f"a fake credential appears in {os.path.relpath(path, out)}")
if not logs:
    fail("no UpdateTool logs found")

print(f"   {updated} item(s) updated as expected, {untouched} left untouched, {len(requests)} mock request(s)")
for f in failures:
    print(f"   FAIL {f}")
sys.exit(1 if failures else 0)
