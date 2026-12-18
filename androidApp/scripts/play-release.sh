#!/usr/bin/env bash
# Build the Android app bundle (AAB) for Google Play's production track on
# this Mac, signed with the Play upload key. play-upload.py sends it.
#
#   androidApp/scripts/play-release.sh
#   FTW_SKIP_TESTS=1 …          skip ./gradlew verify (it ran already)
#
# The build comes from committed code alone: a clean checkout at the head of
# origin/main, after a fetch. The bundle records that commit for About
# (FTW_SOURCE_REVISION).
#
# versionName is MARKETING_VERSION in appleApp/FTW.xcconfig: one product, one
# version in both stores. versionCode is the UTC year, day of the year, hour
# and minute, as release.sh makes it (263481415: 2026, day 348, 14:15 UTC),
# so it always climbs past the last test build and the last Play upload.
#
# Signing. The upload key is ${FTW_ANDROID_UPLOAD_KEYSTORE:-~/.ftw/android/
# ftw-android-upload.p12} (PKCS12, alias ftw-upload). Play re-signs what it
# ships with its app signing key; the upload key only proves the upload is
# ours. Its password comes from the login Keychain (service
# ftw-android-upload-signing) or else ~/.ftw/android/ftw-android-upload.pass
# (mode 600), and reaches Gradle and keytool in their environment alone:
# never printed, logged or written down. The script refuses a bundle whose
# signer is not the keystore's own certificate, and prints its SHA-256.
# jarsigner checks the signature against that keystore: the upload
# certificate is self-signed, so it is no chain to a public root and a plain
# "-verify -strict" always fails on it (exit 4). The keystore makes it the
# trust anchor, and a signature that does not match still fails.
#
# With GITHUB_OUTPUT set it writes aab=, version= and code= there.
set -euo pipefail
cd "$(dirname "$0")/.."
app_dir=$PWD
top=$(git rev-parse --show-toplevel)

say() { printf '\n== %s\n' "$*"; }
fail() { printf 'play-release: %s\n' "$*" >&2; exit 1; }
private() {
  local mode
  mode=$(stat -f %Lp "$1" 2>/dev/null || stat -c %a "$1")
  (( (8#$mode & 8#077) == 0 )) || fail "$1 has mode $mode; chmod 600 it."
}

export JAVA_HOME=${JAVA_HOME:-/Users/builder/Library/Java/JavaVirtualMachines/temurin-21.jdk/Contents/Home}
export ANDROID_HOME=${ANDROID_HOME:-$HOME/Library/Android/sdk}
keystore=${FTW_ANDROID_UPLOAD_KEYSTORE:-$HOME/.ftw/android/ftw-android-upload.p12}
alias=ftw-upload
service=ftw-android-upload-signing
pass_file=$HOME/.ftw/android/ftw-android-upload.pass

[[ -x $JAVA_HOME/bin/java ]] || fail "no JDK at JAVA_HOME=$JAVA_HOME"
[[ -f $keystore ]] || fail "no upload keystore at $keystore (docs/deploy.md)"

# --- Committed code at main's head ------------------------------------------
git fetch -q origin main
sha=$(git rev-parse origin/main)
[[ $(git rev-parse HEAD) == "$sha" ]] || fail "HEAD is not origin/main ($sha). Check it out: Play gets main's head."
[[ -z $(git -C "$top" status --porcelain --untracked-files=all) ]] || fail "the checkout has changes; a build ships committed code."

version=$(sed -n 's/^MARKETING_VERSION *= *//p' "$top/appleApp/FTW.xcconfig")
[[ $version =~ ^[0-9]+(\.[0-9]+){0,2}$ ]] || fail "MARKETING_VERSION '$version' in appleApp/FTW.xcconfig is not a version"
code=$(date -u +%y%j%H%M)
code=$((10#$code))

# --- The upload key's password, never printed --------------------------------
if password=$(security find-generic-password -s "$service" -w 2>/dev/null) && [[ -n $password ]]; then
  from="the login Keychain ($service)"
elif [[ -s $pass_file ]]; then
  private "$pass_file"
  password=$(<"$pass_file")
  from=$pass_file
else
  fail "no password for the upload key: neither a login Keychain item $service nor $pass_file"
fi
[[ -z ${GITHUB_ACTIONS:-} ]] || echo "::add-mask::$password"

want=$(FTW_ANDROID_KEYSTORE_PASSWORD=$password "$JAVA_HOME/bin/keytool" -list -v -keystore "$keystore" -storetype PKCS12 -alias "$alias" \
  -storepass:env FTW_ANDROID_KEYSTORE_PASSWORD 2>/dev/null | sed -n 's/^[[:space:]]*SHA256: //p' | head -n 1)
[[ -n $want ]] || fail "could not read alias $alias from $keystore with the password from $from"

say "FTW for Android $version ($code) from ${sha:0:8}, for Google Play"
gradle=(./gradlew --no-daemon --no-configuration-cache --quiet -Pkotlin.compiler.execution.strategy=in-process)
if [[ -z ${FTW_SKIP_TESTS:-} ]]; then
  say "Verify"
  "${gradle[@]}" verify
fi

# --- Build -------------------------------------------------------------------
say "Bundle"
FTW_ANDROID_KEYSTORE=$keystore FTW_ANDROID_KEY_ALIAS=$alias FTW_ANDROID_KEYSTORE_PASSWORD=$password \
  FTW_SOURCE_REVISION=$sha "${gradle[@]}" clean :app:bundleRelease \
  -Pftw.versionName="$version" -Pftw.versionCode="$code"
aab=$app_dir/app/build/outputs/bundle/release/app-release.aab
[[ -f $aab ]] || fail "no bundle at $aab"
[[ -z $(git -C "$top" status --porcelain --untracked-files=all) ]] || fail "the build changed tracked files"

# --- Check -------------------------------------------------------------------
say "Signature"
# -strict makes any error a failure, but not the missing timestamp, which is a
# warning. Its output is shown when it fails, and an unsigned bundle (which
# jarsigner reports as "jar is unsigned." and exits 0 on) is refused too.
if ! sigout=$(FTW_ANDROID_KEYSTORE_PASSWORD=$password "$JAVA_HOME/bin/jarsigner" -verify -strict \
  -keystore "$keystore" -storetype PKCS12 -storepass:env FTW_ANDROID_KEYSTORE_PASSWORD "$aab" "$alias" 2>&1); then
  printf '%s\n' "$sigout" >&2
  fail "jarsigner does not verify $aab"
fi
unset password
if ! grep -qx 'jar verified\.' <<<"$sigout"; then
  printf '%s\n' "$sigout" >&2
  fail "jarsigner did not report $aab as verified"
fi
got=$("$JAVA_HOME/bin/keytool" -printcert -jarfile "$aab" | sed -n 's/^[[:space:]]*SHA256: //p' | head -n 1)
[[ -n $got ]] || fail "keytool printed no SHA-256 for the bundle's signer"
echo "upload key SHA-256 $got"
[[ $got == "$want" ]] || fail "the bundle is signed with $got, not the upload key in $keystore ($want)"

say "Ready"
echo "$aab"
echo "version $version ($code)"
echo "size    $(stat -f %z "$aab" 2>/dev/null || stat -c %s "$aab") bytes"
echo "sha256  $(shasum -a 256 "$aab" | cut -d' ' -f1)"
echo "commit  $sha"
if [[ -n ${GITHUB_OUTPUT:-} ]]; then
  { echo "aab=$aab"; echo "version=$version"; echo "code=$code"; } >>"$GITHUB_OUTPUT"
fi
