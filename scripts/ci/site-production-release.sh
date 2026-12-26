#!/usr/bin/env bash
# Prints "sha=" and "version=" of the app version that is in production, in $GITHUB_OUTPUT format.
#
# Source of truth: the newest "Android CI and Play Release" run dispatched from main with track=production and
# status=completed (only then its run-name ends in "· production") whose upload step succeeded in some attempt.
# The step is what counts, not the run: PLAY_ENABLED=false skips it in a green run, and a failed listing sync or a
# later failed re-run does not take the version off the store. Only people with write access can dispatch it, and a PR title cannot imitate
# it because the event is checked too. Needs GH_TOKEN with actions: read.
#
# Fails when nothing is found or the API misbehaves: publishing the older committed images instead would silently
# take the site back to a previous version of the app.
set -euo pipefail

repo="${GITHUB_REPOSITORY:?}"
offset="$(sed -n 's/^  VERSION_CODE_OFFSET: \([0-9]*\)$/\1/p' .github/workflows/android.yml)"
[[ "$offset" =~ ^[0-9]+$ ]] || { echo "VERSION_CODE_OFFSET not found in android.yml" >&2; exit 1; }

runs="$(gh api --paginate "repos/$repo/actions/workflows/android.yml/runs?event=workflow_dispatch&branch=main&per_page=100" \
  --jq '.workflow_runs[] | select(.event == "workflow_dispatch" and .head_branch == "main" and (.display_title | endswith(" · production")))
    | "\(.run_number) \(.id) \(.head_sha)"')"
day=''
while read -r number id sha; do
  [[ -n "$id" ]] || continue
  # The app takes its version date from the UTC day of the build, which runs in the publishing job.
  days="$(gh api --paginate "repos/$repo/actions/runs/$id/jobs?filter=all&per_page=100" \
    --jq '.jobs[] | select(any(.steps[]?; .name == "Upload to Google Play" and .conclusion == "success")) | .started_at[:10]')"
  day="${days%%$'\n'*}"
  [[ -z "$day" ]] || break
done < <(sort -rn <<<"$runs")
[[ -n "$day" ]] || { echo "No production release found" >&2; exit 1; }
[[ "$sha" =~ ^[0-9a-f]{40}$ && "$number" =~ ^[0-9]+$ && "$day" =~ ^20[0-9]{2}-[0-9]{2}-[0-9]{2}$ ]] \
  || { echo "Unexpected data for production run $id" >&2; exit 1; }
short_day="${day:2}"
echo "sha=$sha"
echo "version=${short_day//-/.}.$((offset + number))-${sha:0:7} ($day)"
