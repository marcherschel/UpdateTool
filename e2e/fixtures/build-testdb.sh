#!/usr/bin/env bash
# Rebuilds the e2e fixtures (e2e/fixtures/*.sql + *.json, e2e/mock/data/*.json) from real Plex
# databases. Run locally by hand, never in CI; review the diff before committing it.
#
# Usage: e2e/fixtures/build-testdb.sh <new.db> <mixed.db> <legacy.db>
#   new     recent schema, new movie + TV agents
#   mixed   new agents with legacy TVDB/TMDB items inside
#   legacy  2020 schema, legacy IMDb / TVDB / TMDB agents
# Needs python3 and curl. Downloads IMDb's public title.episode dataset (nothing is uploaded).
set -euo pipefail
cd "$(dirname "$0")/../.."

new=$1 mixed=$2 legacy=$3
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
mkdir -p e2e/mock/data

curl -sSfL -o "$work/title.episode.tsv.gz" https://datasets.imdbws.com/title.episode.tsv.gz
python3 -I e2e/fixtures/build_testdb.py new "$new" "$work/new.db" e2e "$work/title.episode.tsv.gz" "$mixed" "$legacy"
python3 -I e2e/fixtures/build_testdb.py mixed "$mixed" "$work/mixed.db" e2e "$work/title.episode.tsv.gz" "$new" "$legacy"
python3 -I e2e/fixtures/build_testdb.py legacy "$legacy" "$work/legacy.db" e2e "$work/title.episode.tsv.gz" "$new" "$mixed"
e2e/fixtures/check-anonymized.sh
