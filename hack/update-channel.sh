#!/usr/bin/env bash
# Moves an update channel file (VERSION or updatetool-gui/VERSION) on main to a new version
# through a pull request with auto-merge: CI runs on it and the main ruleset ("ci ok"
# required) applies as to any other change. Called by the release workflows once the release
# and its assets exist, so running GUIs and containers never see a version without a download.
#
# Usage: hack/update-channel.sh <file> <version> <title> [changelog]
#   changelog: optional CHANGELOG.md entry; the same pull request adds it as "## <version>" above
#   the latest release section (below "## Unreleased", which stays on top). The automated
#   dependency releases (auto-release.yaml) pass one.
# The pull request is labelled "release": .github/release.yml leaves it out of generated release
# notes (it is merged after the tag, so it would otherwise show up in the next release).
# Needs GH_TOKEN and GITHUB_REPOSITORY.
set -euo pipefail
file=$1 version=$2 title=$3 changelog=${4:-}
repo=$GITHUB_REPOSITORY
branch="release/${file//\//-}-${version}"

current=$(gh api "repos/${repo}/contents/${file}?ref=main" --jq .content | base64 -d)
if [ "$current" = "$version" ]; then
    echo "${file} on main is already ${version}"
    exit 0
fi

main=$(gh api "repos/${repo}/git/ref/heads/main" --jq .object.sha)
gh api "repos/${repo}/git/refs" -f ref="refs/heads/${branch}" -f sha="$main" >/dev/null
sha=$(gh api "repos/${repo}/contents/${file}?ref=${branch}" --jq .sha)
gh api -X PUT "repos/${repo}/contents/${file}" -f branch="$branch" -f sha="$sha" \
    -f message="${title}" -f content="$(printf '%s' "$version" | base64)" >/dev/null

body="Moves the update channel \`${file}\` to ${version}. The release and its assets are published: running GUIs and containers pick it up once this is merged."
if [ -n "$changelog" ]; then
    log=$(mktemp)
    gh api "repos/${repo}/contents/CHANGELOG.md?ref=${branch}" --jq .content | base64 -d > "$log"
    log_sha=$(gh api "repos/${repo}/contents/CHANGELOG.md?ref=${branch}" --jq .sha)
    section=$(printf '## %s\n%s\n' "$version" "$changelog")
    SECTION=$section awk '
        !done && /^## / && $0 != "## Unreleased" { print ENVIRON["SECTION"]; print ""; done = 1 }
        { print }
        END { if (!done) { print ""; print ENVIRON["SECTION"] } }' "$log" > "$log.new"
    gh api -X PUT "repos/${repo}/contents/CHANGELOG.md" -f branch="$branch" -f sha="$log_sha" \
        -f message="CHANGELOG: ${version}" -f content="$(base64 < "$log.new")" >/dev/null
    body+=$'\n\nAlso adds the release to `CHANGELOG.md`.'
fi

label=release
gh label create "$label" --repo "$repo" --color ededed \
    --description "Update channel pull request, left out of release notes" >/dev/null 2>&1 || true
pr=$(gh pr create --repo "$repo" --base main --head "$branch" --title "$title" --body "$body" --label "$label")
gh pr merge "$pr" --repo "$repo" --auto --squash --delete-branch
echo "opened ${pr} (auto-merge once ci is green)"
