#!/usr/bin/env bash
# Check the store's What's New texts, shared by the App Store and Google Play:
# store/whats-new/<locale>.txt, one file per language.
#
#   scripts/check-whats-new.sh
#
# Each file must be there (en-US and sv-SE at least), hold text, keep within
# 500 characters (Google Play's limit; the App Store allows 4,000) and name
# no platform: the same words go to both stores, so "Face ID", "iPhone" or
# "Android" would be wrong in one of them.
set -euo pipefail
dir=$(cd "$(dirname "$0")/.." && pwd)/store/whats-new
export LC_ALL=en_US.UTF-8 # ${#text} counts characters, not bytes
limit=500
required=(en-US sv-SE)
# Words that hold on one platform only, matched as whole words in any case.
platform='iphone|ipad|ios|watchos|apple|face id|touch id|siri|testflight|app store|android|google|google play|play store|pixel|wear os|galaxy|fingerprint|fingeravtryck'

bad=0
problem() { printf 'whats-new: %s\n' "$*" >&2; bad=1; }

for locale in "${required[@]}"; do
  [[ -f $dir/$locale.txt ]] || problem "store/whats-new/$locale.txt is missing"
done

shopt -s nullglob
files=("$dir"/*.txt)
(( ${#files[@]} > 0 )) || problem "store/whats-new/ holds no <locale>.txt"
for file in "${files[@]}"; do
  name=${file##*/}
  [[ $name =~ ^[a-z]{2,3}(-[A-Z]{2})?\.txt$ ]] || problem "$name is not named <language>.txt or <language>-<REGION>.txt"
  text=$(<"$file") # drops the trailing newlines
  text=${text#"${text%%[![:space:]]*}"}
  if [[ -z $text ]]; then
    problem "$name is empty"
    continue
  fi
  (( ${#text} <= limit )) || problem "$name has ${#text} characters; Google Play takes $limit"
  words=$(grep -Eio "(^|[^[:alnum:]])($platform)([^[:alnum:]]|$)" <<<"$text" | sed -E 's/^[^[:alnum:]]//; s/[^[:alnum:]]$//' | sort -fu | paste -sd, - || true)
  [[ -z $words ]] || problem "$name names a platform ($words); both stores show the same words"
  (( bad )) || echo "$name: ${#text} characters"
done

(( bad == 0 )) || exit 1
echo "What's New: ${#files[@]} file(s) fit both stores."
