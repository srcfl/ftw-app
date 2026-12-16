#!/usr/bin/env bash
# Check that the runner's account holds what one platform's deploy reads,
# before any slow work: .github/scripts/deploy-preflight.sh ios|android|webapp
#
# The list matches docs/deploy.md, On the Mac mini. Nothing here prints a
# secret; it checks only that each file is there, is not empty, and that no
# one but its owner can read it. The iOS check runs after
# signing-keychain.sh open, so the signing keychain is on the search list.
# The access job's optional github-org-read.token is checked by
# deploy-access.sh itself.
set -euo pipefail

deploy_home=${FTW_DEPLOY_HOME:-$HOME/.ftw/deploy}
bad=0
problem() { printf 'preflight: %s\n' "$*" >&2; [[ -z ${GITHUB_ACTIONS:-} ]] || printf '::error::%s\n' "$*"; bad=1; }

# A file only its owner may read (600 or stricter).
private() {
  local file=$1 what=$2 mode
  if [[ ! -s $file ]]; then
    problem "no $what at $file (docs/deploy.md, On the Mac mini)."
    return
  fi
  mode=$(stat -f %Lp "$file" 2>/dev/null || stat -c %a "$file")
  (( (8#$mode & 8#077) == 0 )) || problem "$file has mode $mode; chmod 600 it."
  echo "ok  $file"
}

tool() { command -v "$1" >/dev/null || problem "$1 is not on the runner's PATH ($2)."; }

case ${1:-} in
  ios)
    asc_env=$HOME/.appstoreconnect/ftw.env
    if [[ -s $asc_env ]]; then
      key_id=$(sed -n 's/^ASC_KEY_ID=//p' "$asc_env")
      grep -q '^ASC_ISSUER_ID=.' "$asc_env" || problem "$asc_env has no ASC_ISSUER_ID."
      [[ -n $key_id ]] || problem "$asc_env has no ASC_KEY_ID."
      echo "ok  $asc_env"
      private "$HOME/.appstoreconnect/private_keys/AuthKey_${key_id:-RZ6SNUNYBN}.p8" "App Store Connect key"
    else
      problem "no $asc_env with ASC_KEY_ID and ASC_ISSUER_ID (appleApp/RELEASING.md)."
    fi
    [[ -s $HOME/Library/Keychains/mini-signing.keychain-db ]] ||
      problem "no signing keychain at ~/Library/Keychains/mini-signing.keychain-db."
    private "$HOME/mini-signing/kc.pass" "password of the signing keychain"
    # What release.sh signs with under FTW_SIGNING=distribution.
    identity="Apple Distribution: Sourceful Labs AB (L66M368PZ6)"
    security find-identity -v -p codesigning | grep -F "\"$identity\"" >/dev/null ||
      problem "no valid '$identity' with its private key on the keychain search list."
    profiles_dir="$HOME/Library/Developer/Xcode/UserData/Provisioning Profiles"
    names=
    for f in "$profiles_dir"/*.mobileprovision "$profiles_dir"/*.provisionprofile; do
      [[ -f $f ]] || continue
      name=$(security cms -D -i "$f" 2>/dev/null | plutil -extract Name raw -o - - 2>/dev/null) || continue
      names+="$name"$'\n'
    done
    for b in energy.ftw.app energy.ftw.app.widgets energy.ftw.app.notify energy.ftw.app.boxwifi energy.ftw.app.watchkitapp energy.ftw.app.watchkitapp.widgets; do
      if grep -qxF "ftw-appstore-$b" <<<"$names"; then echo "ok  profile ftw-appstore-$b"; else problem "no profile ftw-appstore-$b in $profiles_dir."; fi
    done
    tool uv "brew install uv"
    tool xcodebuild "install Xcode"
    ;;
  android)
    private "${FTW_ANDROID_UPLOAD_KEYSTORE:-$HOME/.ftw/android/ftw-android-upload.p12}" "Play upload keystore"
    if ! security find-generic-password -s ftw-android-upload-signing >/dev/null 2>&1; then
      private "$HOME/.ftw/android/ftw-android-upload.pass" "upload key password (or login Keychain item ftw-android-upload-signing)"
    fi
    private "${FTW_PLAY_SERVICE_ACCOUNT:-$deploy_home/play-service-account.json}" "Google Play service account"
    [[ -x ${JAVA_HOME:-/none}/bin/java ]] || problem "no JDK at JAVA_HOME=${JAVA_HOME:-}."
    [[ -d ${ANDROID_HOME:-/none}/build-tools ]] || problem "no Android SDK at ANDROID_HOME=${ANDROID_HOME:-}."
    tool uv "brew install uv"
    ;;
  webapp)
    env_file=$deploy_home/cloudflare.env
    private "$env_file" "Cloudflare credentials"
    if [[ -s $env_file ]]; then
      for name in CLOUDFLARE_API_TOKEN CLOUDFLARE_ACCOUNT_ID; do
        grep -q "^$name=." "$env_file" || problem "$env_file has no $name=… line."
      done
    fi
    ;;
  *)
    echo "usage: $0 ios|android|webapp" >&2
    exit 2
    ;;
esac

(( bad == 0 )) || exit 1
