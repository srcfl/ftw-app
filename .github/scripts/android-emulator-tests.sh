#!/usr/bin/env bash
# Runs the Android instrumented (on-device) tests in an emulator that this
# run creates and deletes again: :devicecheck and :app connectedDebugAndroidTest.
#
# When the Mac mini cannot host an emulator (no emulator package, no
# installed system image, or no hardware acceleration) the script says why
# and exits 0 without failing, so it does not block. It never downloads a
# system image. Set FTW_ANDROID_EMULATOR_REQUIRED=1 to make that a failure.
#
# Two :app tests need a person at the emulator and are left out:
# ApprovalKeychainOnDeviceTest (a fingerprint touch) and
# PasskeysOnDeviceTest (a Credential Manager sheet).
# Called from .github/workflows/device-tests.yml.
set -uo pipefail
here=$(cd "$(dirname "$0")" && pwd)
cd "$here/../.."

export ANDROID_HOME=${ANDROID_HOME:-/Users/builder/Library/Android/sdk}
export ANDROID_SDK_ROOT=$ANDROID_HOME
export JAVA_HOME=${JAVA_HOME:-/Users/builder/Library/Java/JavaVirtualMachines/temurin-21.jdk/Contents/Home}
export PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH"

run=${GITHUB_RUN_ID:-local}-${GITHUB_RUN_ATTEMPT:-1}
avd="ftw_ci_android_$run"
port=5580
serial="emulator-$port"
work=${RUNNER_TEMP:-/tmp}/ftw-device-tests-android-$run
avd_dir="$HOME/.android/avd"
emu_pid=
created_avd=0
# bash 3.2 on macOS: keep the list newline-separated, never an empty array under set -u.
gradle_existed=$(for d in androidApp/build androidApp/*/build; do [[ -e $d ]] && echo "$d"; done; true)

skip() {
  msg=$1
  if [[ ${FTW_ANDROID_EMULATOR_REQUIRED:-0} == 1 ]]; then
    echo "::error::Android emulator tests cannot run: $msg"; exit 1
  fi
  echo "::warning::Android emulator tests skipped: $msg"
  echo "Android emulator tests skipped: $msg"
  exit 0
}

cleanup() {
  rc=$?
  set +e
  echo "--- cleanup (Android)"
  if [[ -n $emu_pid ]]; then
    adb -s "$serial" emu kill >/dev/null 2>&1
    for _ in 1 2 3 4 5 6 7 8 9 10; do kill -0 "$emu_pid" 2>/dev/null || break; sleep 1; done
    kill "$emu_pid" 2>/dev/null
    wait "$emu_pid" 2>/dev/null
  fi
  if (( created_avd )); then
    if command -v avdmanager >/dev/null 2>&1; then avdmanager delete avd -n "$avd" >/dev/null 2>&1; fi
    rm -rf "$avd_dir/$avd.avd" "$avd_dir/$avd.ini"
    echo "deleted AVD $avd"
  fi
  (cd androidApp && ./gradlew --stop >/dev/null 2>&1)
  for d in androidApp/build androidApp/*/build; do
    [[ -e $d ]] || continue
    grep -qxF -- "$d" <<<"$gradle_existed" || { rm -rf "$d"; echo "removed $d"; }
  done
  rm -rf "$work"
  echo "free after cleanup:"; df -h "$HOME" | tail -1
  exit $rc
}
trap cleanup EXIT
mkdir -p "$work"

"$here/disk-precheck.sh" "${FTW_MIN_FREE_GIB_ANDROID:-10}" "the Android emulator tests" || exit 1

[[ -x $ANDROID_HOME/emulator/emulator ]] || skip "no Android emulator is installed in $ANDROID_HOME"
command -v adb >/dev/null 2>&1 || skip "adb is not installed in $ANDROID_HOME"
echo "--- emulator acceleration"
accel=$("$ANDROID_HOME/emulator/emulator" -accel-check 2>&1); accel_rc=$?
echo "$accel"
(( accel_rc == 0 )) || skip "the emulator reports no usable hardware acceleration"

# An installed arm64 (Apple Silicon) or x86_64 image, newest API first. Prefer
# a plain Google APIs / default image over Google Play ones.
abi=arm64-v8a; [[ $(uname -m) == x86_64 ]] && abi=x86_64
image=$(ls -d "$ANDROID_HOME"/system-images/android-*/{google_apis,default}/"$abi" 2>/dev/null |
  sed 's|.*/system-images/||' | sort -t- -k2 -Vr | head -1)
[[ -n $image ]] || skip "no $abi system image is installed (nothing is downloaded)"
pkg="system-images;${image//\//;}"
echo "using $pkg"

avdmanager_bin=$(command -v avdmanager || ls "$ANDROID_HOME"/cmdline-tools/*/bin/avdmanager 2>/dev/null | head -1)
[[ -n $avdmanager_bin ]] || skip "avdmanager (Android command-line tools) is not installed"
if adb devices | grep -q "^$serial"; then skip "port $port is already used by another emulator"; fi

echo no | "$avdmanager_bin" create avd -n "$avd" -k "$pkg" --force >"$work/avdmanager.log" 2>&1 ||
  { cat "$work/avdmanager.log"; skip "could not create the AVD $avd"; }
created_avd=1

echo "--- boot $avd"
"$ANDROID_HOME/emulator/emulator" -avd "$avd" -port "$port" -no-window -no-audio -no-boot-anim \
  -no-snapshot -wipe-data -gpu swiftshader_indirect >"$work/emulator.log" 2>&1 &
emu_pid=$!
booted=0
for _ in $(seq 1 120); do
  kill -0 "$emu_pid" 2>/dev/null || break
  if [[ $(adb -s "$serial" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r') == 1 ]]; then booted=1; break; fi
  sleep 5
done
if (( ! booted )); then tail -40 "$work/emulator.log"; echo "::error::the emulator $avd did not boot"; exit 1; fi
adb -s "$serial" shell input keyevent 82 >/dev/null 2>&1
adb -s "$serial" shell settings put global window_animation_scale 0 >/dev/null 2>&1
adb -s "$serial" shell settings put global transition_animation_scale 0 >/dev/null 2>&1
adb -s "$serial" shell settings put global animator_duration_scale 0 >/dev/null 2>&1

echo "--- instrumented tests"
cd androidApp
export ANDROID_SERIAL=$serial
./gradlew :devicecheck:connectedDebugAndroidTest :app:connectedDebugAndroidTest --no-daemon --stacktrace \
  -Pkotlin.compiler.execution.strategy=in-process \
  -Pandroid.testInstrumentationRunnerArguments.notClass=energy.ftw.app.ApprovalKeychainOnDeviceTest,energy.ftw.app.PasskeysOnDeviceTest
rc=$?
echo "--- results"
find . -path '*androidTest-results*' -name '*.xml' -exec grep -H -o 'tests="[0-9]*" skipped="[0-9]*" failures="[0-9]*" errors="[0-9]*"' {} \; 2>/dev/null | head -20
exit $rc
