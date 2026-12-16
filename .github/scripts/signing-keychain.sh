#!/usr/bin/env bash
# Open the Mac mini's signing keychain for one deploy job, and close it after.
#
#   .github/scripts/signing-keychain.sh open     unlock it, put it in the search list
#   .github/scripts/signing-keychain.sh close    put everything back, lock it
#
# The team's Apple Distribution certificate, with its private key, lives in
# the runner account's ~/Library/Keychains/mini-signing.keychain-db, not in
# its login keychain; release.sh signs with it under FTW_SIGNING=distribution.
# codesign, Xcode and release.sh's certificate check all look through the
# user's keychain search list, so `open` adds the keychain to the front of
# that list and turns off its auto-lock (an archive outlasts the five-minute
# default); `close`, which the workflow runs whatever happened, restores the
# list and the lock settings it found and locks the keychain. Nothing stays
# changed after the job.
#
# The password is read from ~/mini-signing/kc.pass (mode 600) and reaches
# `security` on its standard input, never on a command line or in the log.
set -euo pipefail

keychain=$HOME/Library/Keychains/mini-signing.keychain-db
pass_file=$HOME/mini-signing/kc.pass
state=${RUNNER_TEMP:?RUNNER_TEMP is not set}/signing-keychain.state
fail() { printf 'signing keychain: %s\n' "$*" >&2; exit 1; }

# The search list, one path a line, without the quotes security prints.
search_list() { security list-keychains -d user | sed -E 's/^[[:space:]]*"(.*)"[[:space:]]*$/\1/'; }

case ${1:-} in
  open)
    [[ -f $keychain ]] || fail "no keychain at $keychain."
    [[ -s $pass_file ]] || fail "no password file at $pass_file."
    mode=$(stat -f %Lp "$pass_file")
    (( (8#$mode & 8#077) == 0 )) || fail "$pass_file has mode $mode; chmod 600 it."

    # What close puts back: the search list, then the keychain's lock settings.
    search_list >"$state"
    settings=$(security show-keychain-info "$keychain" 2>&1 || true)
    printf 'settings\t%s\n' "$settings" >>"$state"

    password=$(<"$pass_file")
    escaped=${password//\\/\\\\}
    escaped=${escaped//\"/\\\"}
    unset password
    printf 'unlock-keychain -p "%s" "%s"\n' "$escaped" "$keychain" | security -i >/dev/null ||
      fail "could not unlock $keychain with the password in $pass_file."
    unset escaped
    security set-keychain-settings "$keychain" # no auto-lock while the job runs

    if ! grep -qxF "$keychain" "$state"; then
      list=()
      while IFS= read -r k; do list+=("$k"); done < <(grep -v $'^settings\t' "$state")
      security list-keychains -d user -s "$keychain" "${list[@]}"
    fi
    echo "Opened $keychain for this job."
    ;;
  close)
    if [[ -f $state ]]; then
      list=()
      while IFS= read -r k; do list+=("$k"); done < <(grep -v $'^settings\t' "$state")
      (( ${#list[@]} == 0 )) || security list-keychains -d user -s "${list[@]}"
      settings=$(sed -n $'s/^settings\t//p' "$state")
      flags=()
      [[ $settings != *lock-on-sleep* ]] || flags+=(-l)
      if [[ $settings =~ timeout=([0-9]+)s ]]; then flags+=(-u -t "${BASH_REMATCH[1]}"); fi
      security set-keychain-settings ${flags[@]+"${flags[@]}"} "$keychain" || true
      rm -f "$state"
    fi
    security lock-keychain "$keychain" 2>/dev/null || true
    echo "Closed $keychain; the search list is as it was."
    ;;
  *)
    echo "usage: $0 open|close" >&2
    exit 2
    ;;
esac
