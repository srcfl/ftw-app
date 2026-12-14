#!/usr/bin/env bash
# Fails clearly when the Mac mini has too little free disk for a device test
# run. Usage: disk-precheck.sh <needed GiB> <what>
set -euo pipefail
need_gib=${1:?needed GiB}
what=${2:-this job}
avail_kb=$(df -k "$HOME" | awk 'NR==2 {print $4}')
avail_gib=$((avail_kb / 1024 / 1024))
echo "Free disk for $what: ${avail_gib} GiB (needs ${need_gib} GiB)"
df -h "$HOME"
if (( avail_gib < need_gib )); then
  msg="Only ${avail_gib} GiB free on the Mac mini; $what needs at least ${need_gib} GiB. Free space on the runner and run again."
  echo "::error::$msg" >&2
  exit 1
fi
