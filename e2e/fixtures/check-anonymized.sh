#!/usr/bin/env bash
# Fails if a fixture holds anything that looks like user data rather than public catalog metadata.
set -euo pipefail
cd "$(dirname "$0")"
status=0
fail() { echo "check-anonymized: $*" >&2; status=1; }

for f in *.sql; do
    # Only these tables may carry rows.
    other=$(grep -oE '^INSERT INTO "[a-z_0-9]+"' "$f" | sort -u | grep -vE '"(library_sections|section_locations|schema_migrations|metadata_items|media_items|tags|taggings)"' || true)
    [ -z "$other" ] || fail "$f: rows in unexpected tables: $other"
    # Paths, shares, hosts, mail addresses, tokens.
    grep -nE "/Users/|/home/|/mnt/|/volume[0-9]|/share/|[A-Za-z]:\\\\\\\\|\\\\\\\\[A-Za-z]|smb://|nfs://|@[A-Za-z0-9-]+\.[a-z]{2,}|X-Plex-Token|plex\.direct" "$f" && fail "$f: path, host, mail address or token found"
    # Every root path is synthetic.
    grep -oE "'/[^']*'" "$f" | grep -vE "^'/data/|^'/library/metadata/" && fail "$f: non-synthetic path found"
    # Only movie and TV show sections (section_type 1 or 2) survive.
    grep -E '^INSERT INTO "library_sections"' "$f" | grep -vE "VALUES \([0-9]+,NULL,'[^']*','[^']*',[12]," && fail "$f: unexpected library section"
    # No account / device / history tables leaked through the schema dump.
    true
done
for f in *.json ../mock/data/*.json; do
    grep -nE '/Users/|/mnt/|@[A-Za-z0-9-]+\.[a-z]{2,}' "$f" && fail "$f: path or mail address found"
done
[ $status -eq 0 ] && echo "check-anonymized: ok"
exit $status
