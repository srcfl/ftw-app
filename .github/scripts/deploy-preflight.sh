#!/usr/bin/env bash
# Check that the runner's account holds what one platform's deploy reads,
# before any slow work: .github/scripts/deploy-preflight.sh ios|android|webapp
#
# The list matches docs/deploy.md, On the Mac mini. Nothing here prints a
# secret; it checks only that each file is there, is not empty, and that no
# one but its owner can read it.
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
