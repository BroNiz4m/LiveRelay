#!/usr/bin/env bash
# Sends the code of the last local commit to GitHub as one new commit: bash tools/publish-code.sh "message"
# The notes (*.md) and poc/ stay on the developer's computer, and so does the local history, which contains them.
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"; message="${1:?Give a message}"
[ -z "$(git status --porcelain)" ] || { echo "Commit your changes first."; exit 1; }
export GIT_INDEX_FILE="$(mktemp -u)"; trap 'rm -f "$GIT_INDEX_FILE"' EXIT
git read-tree HEAD
git ls-files | grep -E '\.md$|^poc/' | git update-index --force-remove --stdin
tree="$(git write-tree)"
# The opening sound of a donation was made by the owner (D-056). Only this very file may pass, not another sound under its name.
chime="core/src/main/resources/liverelay/chime.wav"; [ "$(git rev-parse -q --verify "$tree:$chime" || true)" = c11a35c88231e760aed5e674f597acc0559c1613 ] || chime=""
if git ls-files | grep -vxF "${chime:-/}" | grep -iE '\.(pem|p12|jks|keystore|mp3|wav|m4a|apk|exe|msi|db)$|keystore\.properties|local\.properties|^(bunyi|mockup|dist)/'; then echo "These must never be published. Nothing was sent."; exit 1; fi
git fetch -q origin 2>/dev/null || true; parent="$(git rev-parse -q --verify refs/remotes/origin/main || true)"
if [ -n "$parent" ] && [ "$(git rev-parse "$parent^{tree}")" = "$tree" ]; then echo "GitHub already has this code."; exit 0; fi
commit="$(printf '%s\n' "$message" | git commit-tree "$tree" ${parent:+-p "$parent"})"
[ "${2:-}" = "--dry-run" ] && { echo "$commit"; exit 0; }
git push origin "$commit:refs/heads/main"
