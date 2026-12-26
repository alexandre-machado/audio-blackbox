#!/usr/bin/env bash
# Makes the site show the app version that is in production: rebuilds the app images from that version's store
# captures and writes its number on the design page. Changes the working tree only; nothing is committed.
#
# Usage: site-production-media.sh <commit> <version>     (both from site-production-release.sh)
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/../.."

sha="${1:?commit}" version="${2:?version}"
[[ "$sha" =~ ^[0-9a-f]{40}$ ]] || { echo "Not a commit: $sha" >&2; exit 1; }
[[ "$version" =~ ^[0-9.]+-[0-9a-f]{7}\ \([0-9-]{10}\)$ ]] || { echo "Not a version: $version" >&2; exit 1; }

git fetch --quiet --depth=1 origin "$sha"
git restore --source="$sha" --worktree -- \
  ':(glob)distribution/metadata/android/*/images/phoneScreenshots/*.png' ':(glob)docs/assets/screenshot_*.png'

npm ci --ignore-scripts --prefix site/tools/images
node site/scripts/build-images.mjs

page=docs/design/index.html pattern='Version [0-9.]+-[0-9a-f]{7} \([0-9-]{10}\)'
[[ "$(grep -cE "$pattern" "$page")" == 1 ]] || { echo "Expected one version row in $page" >&2; exit 1; }
sed -i -E "s/$pattern/Version $version/" "$page"
echo "Site media now follow production: $version"
