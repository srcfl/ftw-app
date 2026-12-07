#!/usr/bin/env bash
# Photographs every tab of the demo, in Swedish, so a pull request shows
# what its branch draws to someone without a Mac (HannesB draws the design
# and has none). The Mac mini runs it for each pull request (apple.yml);
# it runs the same on any Mac with Xcode:
#
#   appleApp/scripts/pr-shots.sh <FTW.app> <out dir>
#
# It makes its own simulator and deletes it after, so it never takes one
# someone else is using. The iPhone 16 is 393 points wide, as the drawing.
set -euo pipefail
app=$1
out=$2
mkdir -p "$out"

runtime=$(xcrun simctl list runtimes available --json | python3 -c '
import json, sys
ios = [r for r in json.load(sys.stdin)["runtimes"] if r["platform"] == "iOS" and r["isAvailable"]]
print(sorted(ios, key=lambda r: [int(x) for x in r["version"].split(".")])[-1]["identifier"])')
udid=$(xcrun simctl create "ftw-pr-shots-$$" "iPhone 16" "$runtime")
trap 'xcrun simctl shutdown "$udid" >/dev/null 2>&1 || true; xcrun simctl delete "$udid" >/dev/null 2>&1 || true' EXIT

xcrun simctl boot "$udid"
xcrun simctl bootstatus "$udid" -b >/dev/null
xcrun simctl status_bar "$udid" override --time 09:41 --batteryState charged --batteryLevel 100 --wifiBars 3 >/dev/null 2>&1 || true
xcrun simctl install "$udid" "$app"

# name, appearance, then the app's launch arguments
shoot() {
  local name=$1 look=$2
  shift 2
  xcrun simctl ui "$udid" appearance "$look"
  # The app opens dark by its own setting; `system` lets the look above
  # decide. The box has had the research ask answered, so Home shows its
  # page rather than the one-time card.
  xcrun simctl launch --terminate-running-process "$udid" energy.ftw.app \
    -appearance system -FTWDemo YES -FTWDemoAsked YES \
    -AppleLanguages '(sv)' -AppleLocale sv_SE "$@" >/dev/null
  sleep "${FTW_SETTLE:-12}"
  xcrun simctl io "$udid" screenshot "$out/$name.png" >/dev/null 2>&1
  echo "$out/$name.png"
}

shoot 1-hem dark -FTWTab now
shoot 2-laddning dark -FTWTab car
shoot 3-plan dark -FTWTab plan
shoot 4-historik dark -FTWTab history
shoot 5-elpris dark -FTWTab price
shoot 6-installningar dark -FTWTab home
shoot 7-hem-ljus light -FTWTab now
