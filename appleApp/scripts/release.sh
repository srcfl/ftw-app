#!/usr/bin/env bash
# Ship the iPhone app from this Mac: test, archive, sign, upload to App Store
# Connect, and give the build to the public beta. No GitHub runner, and never
# an Apple Development certificate per release (Fredrik, 28 October 2026:
# every build is local).
#
#   appleApp/scripts/release.sh            the version in FTW.xcconfig, at origin/main
#   FTW_SKIP_TESTS=1 …                     skip swift test (it ran already)
#   FTW_SKIP_PILOT=1 …                     upload only; no public beta
#   FTW_XCODE_ACCOUNT=1 …                  upload through the account signed in to Xcode
#                                          when this Mac has no App Store Connect key
#   FTW_ARCHIVE=build/release/<v>-<b>/FTW.xcarchive …
#                                          export and upload an archive this script
#                                          made, without building again
#   FTW_SIGNING=distribution …             sign with the team's Apple Distribution
#                                          certificate and the ftw-appstore-* profiles
#                                          on this Mac (the Mac mini's deploy)
#   FTW_EXPORT_ONLY=1 …                    with FTW_SIGNING=distribution: export the
#                                          .ipa and show its signature; no upload,
#                                          no public beta
#
# Run it on a clean checkout of origin/main: a store build is always main's
# head, and the app records its commit.
#
# Signing. The team's Apple Development certificate signs the archive, with
# the profiles Xcode already holds. It is found in any keychain in the user's
# search list: the login keychain on a person's Mac; on the Mac mini, the
# deploy workflow puts mini-signing.keychain-db there for the job alone
# (.github/scripts/signing-keychain.sh, docs/deploy.md). The archive runs
# without -allowProvisioningUpdates, so it can never create a certificate; a
# missing profile stops it with Xcode's own message. The export signs for the
# App Store with a distribution certificate Apple keeps (cloud-managed);
# Xcode renews that one when it expires, and makes no development
# certificate.
#
# FTW_SIGNING=distribution, for a Mac with no Apple Development certificate
# (the office Mac mini). The certificate "Apple Distribution: Sourceful Labs
# AB (L66M368PZ6)" must be in a keychain on the search list, with its private
# key, and the five App Store profiles must be in Xcode's profiles folder,
# named ftw-appstore-<bundle id>. The archive and the export are both signed
# by hand with these (CODE_SIGN_STYLE=Manual), and neither runs with
# -allowProvisioningUpdates, so Xcode can neither make a certificate nor
# fetch a profile. The export writes its own options (method
# app-store-connect, the profile per bundle id) to a temporary file.
# FTW.entitlements says aps-environment development, for Xcode's debug
# builds; the export re-signs every bundle with its distribution profile,
# which carries production, and the signed app says production.
#
# Whatever the mode: this script never creates a certificate, and nothing it
# runs may (no -allowProvisioningUpdates on the archive, nor on a manual
# export).
#
# The key. ASC_KEY_ID and ASC_ISSUER_ID come from the environment or else
# ~/.appstoreconnect/ftw.env (lines KEY=value), and the .p8 from ASC_KEY_PATH
# or else ~/.appstoreconnect/private_keys/AuthKey_<ASC_KEY_ID>.p8, where
# altool looks too. The script checks for it before any slow work.
set -euo pipefail
cd "$(dirname "$0")/.."
app_dir=$PWD
top=$(git rev-parse --show-toplevel)
# A sleeping Mac would stall the upload or the public beta's wait.
caffeinate -i -w $$ &

say() { printf '\n== %s\n' "$*"; }
fail() { printf 'release: %s\n' "$*" >&2; exit 1; }
clean() {
  [[ -z $(git -C "$top" status --porcelain --untracked-files=all) ]] ||
    fail "the repository has uncommitted or untracked files; the build must be exactly $sha."
}

# --- How it reaches App Store Connect, checked first ------------------------

asc_env=${ASC_ENV:-$HOME/.appstoreconnect/ftw.env}
if [[ -f $asc_env ]]; then
  # The file fills what the environment leaves empty.
  while IFS='=' read -r name value; do
    case $name in
      ASC_KEY_ID|ASC_ISSUER_ID|ASC_KEY_PATH) [[ -n ${!name:-} ]] || export "$name=$value" ;;
    esac
  done < "$asc_env"
fi
key=${ASC_KEY_PATH:-$HOME/.appstoreconnect/private_keys/AuthKey_${ASC_KEY_ID:-none}.p8}
auth=()
if [[ -n ${ASC_KEY_ID:-} && -n ${ASC_ISSUER_ID:-} && -f $key ]]; then
  auth=(-authenticationKeyPath "$key" -authenticationKeyID "$ASC_KEY_ID" -authenticationKeyIssuerID "$ASC_ISSUER_ID")
  reach="App Store Connect key $ASC_KEY_ID"
elif [[ -n ${FTW_XCODE_ACCOUNT:-} ]]; then
  reach="the account signed in to Xcode"
elif [[ -n ${FTW_EXPORT_ONLY:-} ]]; then
  reach="nothing (FTW_EXPORT_ONLY: export only)"
else
  fail "no App Store Connect key on this Mac (RELEASING.md, The App Store Connect key on this Mac). To upload through Xcode's signed-in account instead, run with FTW_XCODE_ACCOUNT=1."
fi

# --- What ships -------------------------------------------------------------

git fetch --quiet origin main
if [[ -n ${FTW_ARCHIVE:-} ]]; then
  archive=$FTW_ARCHIVE
  [[ -d $archive ]] || fail "no archive at $archive"
  out=$(dirname "$archive")
  sha=$(cat "$out/source-revision" 2>/dev/null) || fail "$out has no source-revision; only an archive this script made can be sent."
  git -C "$top" merge-base --is-ancestor "$sha" origin/main || fail "the archive's commit $sha is not on origin/main."
  info=$archive/Products/Applications/FTW.app/Info.plist
  version=$(plutil -extract CFBundleShortVersionString raw "$info")
  build=$(plutil -extract CFBundleVersion raw "$info")
else
  sha=$(git rev-parse HEAD)
  [[ $sha == "$(git rev-parse origin/main)" ]] ||
    fail "HEAD ($sha) is not origin/main. Check out origin/main: a release ships its head."
  clean
  version=$(sed -n 's/^MARKETING_VERSION *= *//p' FTW.xcconfig)
  [[ $version =~ ^[0-9]+(\.[0-9]+){0,2}$ ]] || fail "MARKETING_VERSION '$version' is not a version App Store Connect accepts."
  # Date and time from one clock reading, so each upload is higher than the
  # last without asking Apple. No leading zero: 20261028.905, not .0905.
  now=$(date +%Y%m%d.%H%M)
  build=${FTW_BUILD:-${now%.*}.$((10#${now#*.}))}
  out=build/release/$version-$build
  archive=$out/FTW.xcarchive
fi
say "FTW $version ($build) from ${sha:0:8}, uploaded with $reach"
signing=${FTW_SIGNING:-automatic}
[[ $signing == automatic || $signing == distribution ]] || fail "FTW_SIGNING is '$signing'; it is distribution or unset."
[[ -z ${FTW_EXPORT_ONLY:-} || $signing == distribution ]] || fail "FTW_EXPORT_ONLY needs FTW_SIGNING=distribution."

# --- The signing this Mac already has ---------------------------------------

team=L66M368PZ6
identity=
sign=()
if [[ $signing == automatic ]]; then
  while IFS= read -r name; do
    if security find-certificate -c "$name" -p | openssl x509 -noout -subject | grep -q "OU *= *$team"; then
      identity=$name
      break
    fi
  done < <(security find-identity -v -p codesigning | sed -n 's/.*"\(Apple Development: [^"]*\)".*/\1/p')
  [[ -n $identity ]] ||
    fail "no Apple Development certificate for team $team in the keychain search list (security list-keychains). Do not let Xcode make one per release: restore the team's certificate (RELEASING.md, Signing on this Mac)."
else
  identity="Apple Distribution: Sourceful Labs AB ($team)"
  security find-identity -v -p codesigning | grep -F "\"$identity\"" >/dev/null ||
    fail "no valid '$identity' with its private key in the keychain search list (security list-keychains). Restore it from the backup; never make a new one here (docs/deploy.md)."
  bundles=(energy.ftw.app energy.ftw.app.widgets energy.ftw.app.notify energy.ftw.app.boxwifi energy.ftw.app.watchkitapp energy.ftw.app.watchkitapp.widgets)
  profiles_dir="$HOME/Library/Developer/Xcode/UserData/Provisioning Profiles"
  now_utc=$(date -u +%Y-%m-%dT%H:%M:%SZ)
  have=
  for f in "$profiles_dir"/*.mobileprovision "$profiles_dir"/*.provisionprofile; do
    [[ -f $f ]] || continue
    plist=$(security cms -D -i "$f" 2>/dev/null) || continue
    name=$(plutil -extract Name raw -o - - <<<"$plist" 2>/dev/null) || continue
    expires=$(plutil -extract ExpirationDate raw -o - - <<<"$plist" 2>/dev/null) || continue
    if [[ $expires > "$now_utc" ]]; then have+="$name"$'\n'; fi
  done
  for b in "${bundles[@]}"; do
    grep -qxF "ftw-appstore-$b" <<<"$have" ||
      fail "no unexpired profile named ftw-appstore-$b in $profiles_dir (docs/deploy.md)."
  done
  echo "Profiles: ${bundles[*]/#/ftw-appstore-}"
  # Single quotes: Xcode fills in each target's own bundle id. The profile
  # goes through FTW.xcconfig's FTW_PROFILE_SPECIFIER, which only the
  # project's targets read: PROVISIONING_PROFILE_SPECIFIER set here would
  # also reach FTWKit's resource bundles, which take no profile and stop
  # the archive.
  sign=(CODE_SIGN_STYLE=Manual "CODE_SIGN_IDENTITY=$identity" DEVELOPMENT_TEAM=$team
    'FTW_PROFILE_SPECIFIER=ftw-appstore-$(PRODUCT_BUNDLE_IDENTIFIER)')
fi
echo "Archive signed by $identity"

# --- Test and archive -------------------------------------------------------

if [[ -z ${FTW_ARCHIVE:-} ]]; then
  if [[ -z ${FTW_SKIP_TESTS:-} ]]; then
    say "swift test"
    (cd FTWKit && swift test --quiet)
    clean
  fi
  say "Archive"
  mkdir -p "$out"
  xcodebuild archive -quiet -project FTW.xcodeproj -scheme FTW \
    -configuration Release -destination 'generic/platform=iOS' \
    -archivePath "$archive" -derivedDataPath build/release/derived -jobs 4 \
    MARKETING_VERSION="$version" CURRENT_PROJECT_VERSION="$build" FTW_SOURCE_REVISION="$sha" \
    ${sign[@]+"${sign[@]}"}
  echo "$sha" > "$out/source-revision"
fi

say "Version in the app, its extensions and the watch app"
built=$archive/Products/Applications/FTW.app
scripts/check-box-wifi.sh "$built" || fail "the Wi-Fi extension would not start on every iOS the app is for."
for plist in "$built/Info.plist" "$built"/PlugIns/*.appex/Info.plist "$built"/Extensions/*.appex/Info.plist "$built"/Watch/*.app/Info.plist "$built"/Watch/*.app/PlugIns/*.appex/Info.plist; do
  [[ -f $plist ]] || fail "missing $plist"
  got=$(plutil -extract CFBundleShortVersionString raw "$plist")/$(plutil -extract CFBundleVersion raw "$plist")
  echo "$got  ${plist#"$built"/}"
  [[ $got == "$version/$build" ]] || fail "$plist has $got"
done

# --- Upload -----------------------------------------------------------------

options=ExportOptions.plist
provisioning=(-allowProvisioningUpdates)
if [[ $signing == distribution ]]; then
  provisioning=()
  tmp=$(mktemp -d)
  trap 'rm -rf "$tmp"' EXIT
  options=$tmp/ExportOptions.plist
  destination=upload
  [[ -z ${FTW_EXPORT_ONLY:-} ]] || destination=export
  {
    cat <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
	<key>method</key><string>app-store-connect</string>
	<key>destination</key><string>$destination</string>
	<key>teamID</key><string>$team</string>
	<key>signingStyle</key><string>manual</string>
	<key>signingCertificate</key><string>Apple Distribution</string>
	<key>manageAppVersionAndBuildNumber</key><false/>
	<key>uploadSymbols</key><true/>
	<key>provisioningProfiles</key>
	<dict>
PLIST
    for b in "${bundles[@]}"; do printf '\t\t<key>%s</key><string>ftw-appstore-%s</string>\n' "$b" "$b"; done
    printf '\t</dict>\n</dict>\n</plist>\n'
  } >"$options"
  plutil -lint -s "$options" || fail "the export options did not come out as a plist"
fi

if [[ -n ${FTW_EXPORT_ONLY:-} ]]; then
  say "Sign for the App Store (export only, no upload)"
else
  say "Sign for the App Store and upload"
fi
rm -rf "$out/export"
xcodebuild -exportArchive -archivePath "$archive" \
  -exportOptionsPlist "$options" -exportPath "$out/export" \
  ${provisioning[@]+"${provisioning[@]}"} ${auth[@]+"${auth[@]}"}

if [[ -n ${FTW_EXPORT_ONLY:-} ]]; then
  ipa=$(find "$out/export" -maxdepth 1 -name '*.ipa' | head -n 1)
  [[ -n $ipa ]] || fail "the export made no .ipa in $out/export"
  say "Signature"
  mkdir "$tmp/ipa"
  ditto -x -k "$ipa" "$tmp/ipa"
  app=$tmp/ipa/Payload/FTW.app
  for bundle in "$app" "$app"/PlugIns/*.appex "$app"/Extensions/*.appex "$app"/Watch/*.app "$app"/Watch/*.app/PlugIns/*.appex; do
    [[ -d $bundle ]] || fail "missing ${bundle#"$tmp/ipa/"}"
    echo "${bundle#"$tmp/ipa/Payload/"}"
    codesign -dvv "$bundle" 2>&1 | grep -E '^(Identifier|Authority|TeamIdentifier|Timestamp)=' | sed 's/^/  /'
    profile=$(security cms -D -i "$bundle/embedded.mobileprovision" 2>/dev/null | plutil -extract Name raw -o - - 2>/dev/null || echo none)
    echo "  Profile=$profile"
  done
  codesign --verify --deep --strict "$app" || fail "codesign does not verify FTW.app"
  aps=$(codesign -d --entitlements :- "$app" 2>/dev/null | plutil -extract aps-environment raw -o - - 2>/dev/null || echo missing)
  echo "aps-environment: $aps"
  [[ $aps == production ]] || fail "the signed app has aps-environment $aps, not production"
  say "Exported, not uploaded"
  echo "$ipa"
  exit 0
fi
echo "Uploaded FTW $version ($build). Apple processes it before TestFlight shows it."

# --- The public beta --------------------------------------------------------

pilot=(uv run --quiet --with pyjwt --with cryptography python "$app_dir/scripts/testflight-pilot.py" "$version" "$build")
if [[ -n ${FTW_SKIP_PILOT:-} ]]; then
  echo "Public beta skipped (FTW_SKIP_PILOT)."
elif (( ${#auth[@]} == 0 )); then
  echo "Public beta skipped: no App Store Connect key on this Mac. Later, from a Mac with the key:"
  echo "ASC_KEY_ID=… ASC_ISSUER_ID=… ASC_KEY_PATH=… ${pilot[*]}"
else
  say "Give it to Pilot and submit it for review"
  ASC_KEY_PATH=$key ASC_KEY_ID=$ASC_KEY_ID ASC_ISSUER_ID=$ASC_ISSUER_ID "${pilot[@]}"
fi
