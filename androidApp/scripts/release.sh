#!/usr/bin/env bash
# Build a signed test APK of the Android app on this Mac: no GitHub runner
# (Fredrik, 28 October 2026: every build is local).
#
#   androidApp/scripts/release.sh <version> <folder> [ref]
#   androidApp/scripts/release.sh 0.3.0 ~/builds                 the head of origin/main
#   androidApp/scripts/release.sh 0.3.0 ~/builds origin/my-branch
#
# The build comes from committed code alone: the checkout must be clean and
# at [ref] (origin/main unless given), after a fetch. The APK records that
# commit for About (FTW_SOURCE_REVISION).
#
# versionName is <version>; versionCode is the UTC year, day of the year,
# hour and minute (263321415: 2026, day 332, 14:15 UTC), as the iPhone's
# release.sh makes build numbers from the date and time. UTC never turns
# back an hour in the autumn, two builds a minute apart differ, and nine
# digits stay under Android's limit (2,100,000,000); the ten digits of
# yymmddHHMM would not (2611281415).
#
# Signing. The test key is ~/.ftw/android/ftw-android-test.p12 (PKCS12,
# alias ftw-test) unless FTW_ANDROID_KEYSTORE and FTW_ANDROID_KEY_ALIAS name
# another. Its password is read from the login Keychain (service
# ftw-android-test-signing) and handed to Gradle in its environment alone:
# never printed, logged, written to a file or kept in Gradle's
# configuration cache. The script refuses an APK whose certificate is not
# the one https://app.ftw.energy/.well-known/assetlinks.json names, since
# only that key can make passkeys and open the app's links.
# Gradle never signs a release with the debug key: without
# FTW_ANDROID_KEYSTORE, FTW_ANDROID_KEYSTORE_PASSWORD and FTW_ANDROID_KEY_ALIAS
# :app:assembleRelease fails.
set -euo pipefail
cd "$(dirname "$0")/.."
app_dir=$PWD

say() { printf '\n== %s\n' "$*"; }
fail() { printf 'release: %s\n' "$*" >&2; exit 1; }

[[ $# -ge 2 && $# -le 3 ]] || fail "usage: scripts/release.sh <version> <folder> [ref]"
version=$1
out=$2
ref=${3:-origin/main}
[[ $version =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || fail "version '$version' is not x.y.z"

export JAVA_HOME=${JAVA_HOME:-/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home}
export ANDROID_HOME=${ANDROID_HOME:-$HOME/Android/sdk}
keystore=${FTW_ANDROID_KEYSTORE:-$HOME/.ftw/android/ftw-android-test.p12}
alias=${FTW_ANDROID_KEY_ALIAS:-ftw-test}
service=ftw-android-test-signing
assetlinks=https://app.ftw.energy/.well-known/assetlinks.json
package=energy.ftw.app

[[ -f $keystore ]] || fail "no keystore at $keystore"
tools=$(find "$ANDROID_HOME/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -n 1)
[[ -x $tools/apksigner && -x $tools/aapt2 ]] || fail "no apksigner or aapt2 under $ANDROID_HOME/build-tools"

# --- Committed code at the ref ----------------------------------------------
git fetch -q origin
sha=$(git rev-parse --verify "$ref^{commit}") || fail "no commit at $ref"
[[ $(git rev-parse HEAD) == "$sha" ]] || fail "HEAD is not $ref ($sha). Check it out: a build ships committed code."
[[ -z $(git status --porcelain) ]] || fail "the checkout has changes. Commit or stash them: a build ships committed code."

# --- The certificate the links and passkeys trust ---------------------------
say "Fetching $assetlinks"
want=$(curl -fsS --max-time 20 "$assetlinks" |
  jq -r --arg p "$package" '[.[] | select(.target.package_name == $p) | .target.sha256_cert_fingerprints[]] | unique | .[]')
[[ -n $want ]] || fail "$assetlinks names no certificate for $package"

# --- Build -------------------------------------------------------------------
code=$(date -u +%y%j%H%M)
code=$((10#$code))
password=$(security find-generic-password -a "$USER" -s "$service" -w 2>/dev/null) ||
  fail "no password in the Keychain for service $service"
say "FTW for Android $version ($code) from ${sha:0:8}"
FTW_ANDROID_KEYSTORE=$keystore FTW_ANDROID_KEY_ALIAS=$alias FTW_ANDROID_KEYSTORE_PASSWORD=$password \
  FTW_SOURCE_REVISION=$sha \
  ./gradlew --no-daemon --no-configuration-cache --quiet clean :app:assembleRelease \
  -Pftw.versionName="$version" -Pftw.versionCode="$code"
unset password
apk=$app_dir/app/build/outputs/apk/release/app-release.apk
[[ -f $apk ]] || fail "no APK at $apk"

# --- Check -------------------------------------------------------------------
say "Signature"
certs=$("$tools/apksigner" verify --print-certs "$apk")
printf '%s\n' "$certs" | grep -E 'Signer #1 certificate (DN|SHA-256)'
got=$(printf '%s\n' "$certs" | sed -n 's/^Signer #1 certificate SHA-256 digest: //p' | tr 'a-f' 'A-F' | sed 's/../&:/g; s/:$//')
[[ -n $got ]] || fail "apksigner printed no SHA-256 for the signer"
grep -qxF "$got" <<<"$want" || fail "the APK is signed with $got, which $assetlinks does not name"
echo "matches $assetlinks"
badging=$("$tools/aapt2" dump badging "$apk")
printf '%s\n' "$badging" | sed -n '1p'
grep -q "versionCode='$code' versionName='$version'" <<<"$badging" || fail "the APK does not carry versionCode $code and versionName $version"

# --- Hand over ---------------------------------------------------------------
mkdir -p "$out"
dest=$out/ftw-android-$version-$code.apk
cp "$apk" "$dest"
say "Ready"
echo "$dest"
echo "size   $(stat -f %z "$dest") bytes"
echo "sha256 $(shasum -a 256 "$dest" | cut -d' ' -f1)"
echo "commit $sha"
