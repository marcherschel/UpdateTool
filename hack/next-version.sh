#!/usr/bin/env bash
# Prints the next release version (without tag prefix), computed from the existing git tags,
# so no release ever needs a hand-picked version.
#
#   hack/next-version.sh tool|gui patch|minor|major
#
#   tool  tags X.Y.Z   (release-tool.yaml; bare tags, the GUI downloads releases/download/X.Y.Z/)
#   gui   tags gX.Y.Z  (release-gui.yaml)
#
# Without any release yet, the bump starts from 0.0.0. Needs the tags (fetch-depth: 0 in CI).
set -euo pipefail
cd "$(dirname "$0")/.."

case "${1:-}" in
  tool) prefix= ;;
  gui) prefix=g ;;
  *) echo "usage: $0 tool|gui patch|minor|major" >&2; exit 2 ;;
esac

latest=$(git tag -l "${prefix}[0-9]*" --sort=-v:refname |
  sed -n "s/^${prefix}\([0-9][0-9]*\.[0-9][0-9]*\.[0-9][0-9]*\)$/\1/p" | head -1)
IFS=. read -r major minor patch <<<"${latest:-0.0.0}"
case "${2:-}" in
  patch) patch=$((patch + 1)) ;;
  minor) minor=$((minor + 1)) patch=0 ;;
  major) major=$((major + 1)) minor=0 patch=0 ;;
  *) echo "usage: $0 tool|gui patch|minor|major" >&2; exit 2 ;;
esac
echo "$major.$minor.$patch"
