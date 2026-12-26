#!/usr/bin/env bash
# Prints "sha=" and "version=" of the app version that is in production, in $GITHUB_OUTPUT format.
#
# Source of truth: the newest successful "Android CI and Play Release" run dispatched from main with
# track=production (its run-name ends in "· production"). Only people with write access can dispatch it, and a
# PR title cannot imitate it because the event is checked too. Needs GH_TOKEN with actions: read.
#
# Prints nothing when no such run exists. Any API or format error fails the job on purpose: publishing the
# older committed images instead would silently take the site back to a previous version of the app.
set -euo pipefail

repo="${GITHUB_REPOSITORY:?}"
offset="$(sed -n 's/^  VERSION_CODE_OFFSET: \([0-9]*\)$/\1/p' .github/workflows/android.yml)"
[[ "$offset" =~ ^[0-9]+$ ]] || { echo "VERSION_CODE_OFFSET not found in android.yml" >&2; exit 1; }

runs="$(gh api "repos/$repo/actions/workflows/android.yml/runs?event=workflow_dispatch&branch=main&status=success&per_page=100")"
run="$(jq -r '[.workflow_runs[] | select(.event == "workflow_dispatch" and .head_branch == "main" and (.display_title | endswith(" · production")))]
  | max_by(.run_number) // empty | "\(.id) \(.run_number) \(.head_sha)"' <<<"$runs")"
if [[ -z "$run" ]]; then
  echo "No production release found; keeping the committed images." >&2
  exit 0
fi
read -r id number sha <<<"$run"
# The app takes its version date from the UTC day of the build, which runs in the publishing job.
jobs="$(gh api "repos/$repo/actions/runs/$id/jobs?per_page=100")"
day="$(jq -r '[.jobs[] | select(.name == "Play / Publish bundle and sync listing") | .started_at[:10]] | first // empty' <<<"$jobs")"
[[ "$sha" =~ ^[0-9a-f]{40}$ && "$number" =~ ^[0-9]+$ && "$day" =~ ^20[0-9]{2}-[0-9]{2}-[0-9]{2}$ ]] \
  || { echo "Unexpected data for production run $id" >&2; exit 1; }
short_day="${day:2}"
echo "sha=$sha"
echo "version=${short_day//-/.}.$((offset + number))-${sha:0:7} ($day)"
