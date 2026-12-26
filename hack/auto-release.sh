#!/usr/bin/env bash
# Decides whether main gets an automated patch release (.github/workflows/auto-release.yaml):
# yes, if Renovate pull requests that change what ships (the jar or the image) were merged since
# the last tool release (latest X.Y.Z tag), and nothing else that ships was.
#
#   hack/auto-release.sh [base [head]]   base: latest X.Y.Z tag, head: origin/main; needs gh and the tags
#
# Every first-parent commit on origin/main since base is sorted by the pull request it came from:
#   renovate/*   Renovate: counts if it touches a shipped path
#   release/*    update channel (VERSION) pull requests of the release workflows: ignored
#   anything else, also a direct push: blocks the automated release if it touches a shipped path,
#                as hand-made changes deserve hand-written release notes (release-tool.yaml by hand)
# Shipped paths: what goes into the jar or the image. README, CI, e2e and GUI changes are not.
#
# Prints the decision and writes to $GITHUB_OUTPUT (if set): release=true|false and changelog,
# the CHANGELOG.md entry for the release (without its "## X.Y.Z" heading).
set -euo pipefail
cd "$(dirname "$0")/.."

shipped='^(src/main/|build\.gradle$|settings\.gradle$|gradlew$|gradle/|updatetool-docker/|docker-shared/|FLAVOUR$)'
repo=${GITHUB_REPOSITORY:-$(gh repo view --json nameWithOwner --jq .nameWithOwner)}

base=${1:-$(git tag -l '[0-9]*' --sort=-v:refname | grep -E '^[0-9]+\.[0-9]+\.[0-9]+$' | head -1)}
[ -n "$base" ] || { echo "no X.Y.Z release tag yet" >&2; exit 1; }

bumps=() blockers=()
while read -r sha; do
    [ -n "$sha" ] || continue
    grep -qE "$shipped" <<<"$(git diff-tree --no-commit-id --name-only -r "$sha")" || continue
    head=$(gh api "repos/${repo}/commits/${sha}/pulls" \
        --jq '[.[] | select(.merged_at != null)][0].head.ref // ""')
    subject=$(git log -1 --format=%s "$sha")
    case "$head" in
        renovate/*) bumps+=("$subject") ;;
        release/*) ;;
        *) blockers+=("${sha:0:7} ${subject}") ;;
    esac
done < <(git rev-list --first-parent --reverse "${base}..${2:-origin/main}")

release=false
if [ ${#blockers[@]} -gt 0 ]; then
    echo "No automated release: changes since ${base} that ship did not come from Renovate"
    echo "(release them by hand with release-tool.yaml and hand-written notes):"
    printf '  %s\n' "${blockers[@]}"
elif [ ${#bumps[@]} -eq 0 ]; then
    echo "No automated release: no Renovate update that ships was merged since ${base}"
else
    release=true
    echo "Automated patch release: ${#bumps[@]} Renovate update(s) since ${base}"
fi

changelog="- automated dependency updates only, no functional changes:"
for b in "${bumps[@]}"; do changelog+=$'\n'"  - ${b}"; done
[ "$release" = true ] && printf '%s\n' "$changelog"

if [ -n "${GITHUB_OUTPUT:-}" ]; then
    {
        echo "release=${release}"
        echo "changelog<<CHANGELOG_EOF"
        printf '%s\n' "$changelog"
        echo "CHANGELOG_EOF"
    } >> "$GITHUB_OUTPUT"
fi
