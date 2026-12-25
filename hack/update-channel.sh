#!/usr/bin/env bash
# Moves an update channel file (VERSION or updatetool-gui/VERSION) on master to a new version
# through a pull request with auto-merge: CI runs on it and the master ruleset ("ci ok"
# required) applies as to any other change. Called by the release workflows once the release
# and its assets exist, so running GUIs and containers never see a version without a download.
#
# Usage: hack/update-channel.sh <file> <version> <title>     (needs GH_TOKEN and GITHUB_REPOSITORY)
set -euo pipefail
file=$1 version=$2 title=$3
repo=$GITHUB_REPOSITORY
branch="release/${file//\//-}-${version}"

current=$(gh api "repos/${repo}/contents/${file}?ref=master" --jq .content | base64 -d)
if [ "$current" = "$version" ]; then
    echo "${file} on master is already ${version}"
    exit 0
fi

master=$(gh api "repos/${repo}/git/ref/heads/master" --jq .object.sha)
gh api "repos/${repo}/git/refs" -f ref="refs/heads/${branch}" -f sha="$master" >/dev/null
sha=$(gh api "repos/${repo}/contents/${file}?ref=${branch}" --jq .sha)
gh api -X PUT "repos/${repo}/contents/${file}" -f branch="$branch" -f sha="$sha" \
    -f message="${title}" -f content="$(printf '%s' "$version" | base64)" >/dev/null

pr=$(gh pr create --repo "$repo" --base master --head "$branch" --title "$title" \
    --body "Moves the update channel \`${file}\` to ${version}. The release and its assets are published: running GUIs and containers pick it up once this is merged.")
gh pr merge "$pr" --repo "$repo" --auto --squash --delete-branch
echo "opened ${pr} (auto-merge once ci is green)"
