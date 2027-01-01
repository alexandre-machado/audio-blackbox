#!/usr/bin/env bash
# Scope the 1-byte core limit to this job's emulator, even with WSL's piped core_pattern.
# The pinned emulator action starts qemu itself, so its Node launcher briefly carries a soft
# limit of 1 before the fork. Once booted, set qemu's hard limit to 1 and restore the launcher.
set -euo pipefail

state_file="${RUNNER_TEMP:?}/ab-emulator-core-${GITHUB_RUN_ID:?}-${GITHUB_RUN_ATTEMPT:?}"

action_pid() {
  local pid=$PPID cmd
  while [[ "$pid" =~ ^[0-9]+$ && "$pid" -gt 1 ]]; do
    [[ -r "/proc/$pid/cmdline" ]] || break
    cmd=$(tr '\0' ' ' < "/proc/$pid/cmdline")
    if [[ "$cmd" == *'/android-emulator-runner/'*'/lib/main.js'* ]]; then
      printf '%s\n' "$pid"
      return
    fi
    pid=$(awk '/^PPid:/ { print $2 }' "/proc/$pid/status")
  done
  echo 'Cannot identify this job’s android-emulator-runner process.' >&2
  return 1
}

job_qemu_pid() {
  local proc pid i avd port
  local -a args
  for proc in /proc/[0-9]*; do
    [[ -r "$proc/cmdline" ]] || continue
    args=()
    mapfile -d '' -t args < "$proc/cmdline" 2>/dev/null || continue
    [[ ${#args[@]} -gt 0 && "${args[0]##*/}" == qemu-system-* ]] || continue
    avd=false
    port=false
    for ((i=1; i<${#args[@]}-1; i++)); do
      [[ "${args[i]}" == -avd && "${args[i+1]}" == "${AVD_NAME:?}" ]] && avd=true
      [[ "${args[i]}" == -port && "${args[i+1]}" == "${EMULATOR_PORT:?}" ]] && port=true
    done
    if [[ "$avd" == true && "$port" == true ]]; then
      pid=${proc##*/}
      printf '%s\n' "$pid"
      return
    fi
  done
  echo 'Cannot identify this job’s emulator process by AVD and port.' >&2
  return 1
}

launcher=$(action_pid)
case "${1:-}" in
  arm)
    read -r original_soft original_hard < <(
      prlimit --pid "$launcher" --core --raw --output SOFT,HARD | awk 'NR == 2 { print $1, $2 }')
    [[ -n "$original_soft" && -n "$original_hard" ]] || exit 1
    [[ "$original_hard" == unlimited || "$original_hard" -ge 1 ]] || {
      echo 'Launcher hard core limit is already below 1 byte.' >&2
      exit 1
    }
    printf '%s %s %s\n' "$launcher" "$original_soft" "$original_hard" > "$state_file"
    prlimit --pid "$launcher" --core="1:$original_hard"
    echo "Emulator launcher soft core limit armed at 1 byte."
    ;;
  finish)
    read -r saved_pid original_soft original_hard < "$state_file"
    [[ "$saved_pid" == "$launcher" ]] || {
      echo 'Emulator launcher changed between arm and finish.' >&2
      exit 1
    }
    emulator=$(job_qemu_pid)
    prlimit --pid "$emulator" --core=1:1
    prlimit --pid "$launcher" --core="$original_soft:$original_hard"
    read -r soft hard < <(
      prlimit --pid "$emulator" --core --raw --output SOFT,HARD | awk 'NR == 2 { print $1, $2 }')
    [[ "$soft" == 1 && "$hard" == 1 ]] || {
      echo 'Emulator core limit did not stay at 1:1.' >&2
      exit 1
    }
    echo "Emulator $emulator core limit is 1:1; launcher limit restored."
    ;;
  *)
    echo 'Usage: limit-emulator-core.sh arm|finish' >&2
    exit 2
    ;;
esac
