#!/usr/bin/env bash
# Runs FTWKit's tests (swift test) and the iPhone UI tests (FTWUITests, in
# the FTW scheme) in an iOS Simulator that this run creates and deletes
# again. Uses an installed simulator runtime only; never downloads one.
# Called from .github/workflows/device-tests.yml.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
cd "$here/../.."

work=${RUNNER_TEMP:-/tmp}/ftw-device-tests-ios-${GITHUB_RUN_ID:-local}-${GITHUB_RUN_ATTEMPT:-1}
mkdir -p "$work"
derived="$work/DerivedData"
kit_scratch="$work/kit-scratch"
result="$work/FTWUITests.xcresult"
sim_name="ftw-ci-ios-${GITHUB_RUN_ID:-local}-${GITHUB_RUN_ATTEMPT:-1}"
udid_file="$work/simulator.udid"

named_simulators() {
  xcrun simctl list devices -j | python3 -c '
import json, sys
name = sys.argv[1]
for devs in json.load(sys.stdin)["devices"].values():
    for d in devs:
        if d["name"] == name:
            print(d["udid"])' "$sim_name"
}

cleanup() {
  rc=$?
  set +e
  echo "--- cleanup (iOS)"
  for u in $(named_simulators); do
    xcrun simctl shutdown "$u" >/dev/null 2>&1
    xcrun simctl delete "$u" && echo "deleted simulator $sim_name ($u)"
  done
  rm -rf "$derived" "$kit_scratch" "$result" "$work"
  echo "free after cleanup:"; df -h "$HOME" | tail -1
  exit $rc
}
trap cleanup EXIT

"$here/disk-precheck.sh" "${FTW_MIN_FREE_GIB:-12}" "the iOS Simulator tests"

latest=$(ls -d /Applications/Xcode*.app | sort -V | tail -1)
export DEVELOPER_DIR="$latest/Contents/Developer"
xcodebuild -version

echo "--- FTWKit, FTWShared and FTWDemo (swift test)"
(cd appleApp/FTWKit && swift test --scratch-path "$kit_scratch")

echo "--- installed simulator runtimes"
xcrun simctl list runtimes available
# Newest available iOS runtime, and an iPhone device type it supports.
pick=$(xcrun simctl list -j | python3 -c '
import json, sys
d = json.load(sys.stdin)
rts = [r for r in d["runtimes"] if r.get("isAvailable") and r.get("platform") == "iOS"]
if not rts:
    sys.exit("no available iOS simulator runtime on this Mac")
rts.sort(key=lambda r: [int(x) for x in r["version"].split(".")])
rt = rts[-1]
types = [t for t in rt.get("supportedDeviceTypes", []) if t.get("productFamily") == "iPhone"]
names = [t["name"] for t in types]
pref = ["iPhone 17", "iPhone 16", "iPhone 17 Pro", "iPhone 16 Pro"]
choice = next((p for p in pref if p in names), names[-1] if names else None)
if not choice:
    sys.exit("the iOS runtime has no iPhone device type")
ident = next(t["identifier"] for t in types if t["name"] == choice)
print(rt["identifier"] + "\t" + ident + "\t" + rt["version"] + "\t" + choice)
') || { echo "::error::No usable iOS simulator runtime is installed on the Mac mini."; exit 1; }
IFS=$'\t' read -r runtime devtype rtver devname <<<"$pick"
echo "using iOS $rtver, $devname"

udid=$(xcrun simctl create "$sim_name" "$devtype" "$runtime")
echo "$udid" >"$udid_file"
echo "created simulator $sim_name ($udid)"
xcrun simctl boot "$udid"
xcrun simctl bootstatus "$udid" -b

echo "--- FTWUITests in the simulator"
cd appleApp
set +e
# Signed ad hoc like every simulator build (FTW.xcconfig), so the App Group
# travels with the app. Tours that need TEST_RUNNER_* variables skip
# themselves.
xcodebuild test -project FTW.xcodeproj -scheme FTW \
  -destination "platform=iOS Simulator,id=$udid" \
  -derivedDataPath "$derived" \
  -resultBundlePath "$result" \
  -only-testing:FTWUITests \
  -parallel-testing-enabled NO
rc=$?
set -e
if [[ -d $result ]]; then
  xcrun xcresulttool get test-results summary --path "$result" 2>/dev/null || true
fi
exit $rc
