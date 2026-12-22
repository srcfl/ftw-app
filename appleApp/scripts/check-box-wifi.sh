#!/usr/bin/env bash
# The Wi-Fi sharing extension must start on every iOS the app is for. iOS kills
# an extension that asks for a function it does not have, and the SDK can be
# wrong about which iOS has it: it says the default for `invalidationHandler`
# is in iOS 26.2, and iOS 26.3.1 does not have it. The released 1.2 asked for
# it, so no iPhone on 26.3.1 could share its Wi-Fi with a box.
#
#   check-box-wifi.sh <FTW.app>
#
# No test sees this on a phone with a newer iOS, and a simulator has no Wi-Fi
# Infrastructure, so the built extension is read instead: it may not lean on
# a default of Apple's for its session's events. Our type writes its own.
set -euo pipefail

app=${1:?usage: check-box-wifi.sh <FTW.app>}
extension=$app/Extensions/FTWBoxWifi.appex
[[ -d $extension ]] || { echo "no Wi-Fi extension in $app" >&2; exit 1; }

# A debug build keeps the code in a library beside the executable.
asked=$(for file in "$extension"/FTWBoxWifi "$extension"/FTWBoxWifi.debug.dylib; do
  [[ ! -f $file ]] || xcrun dyld_info -imports "$file"
done | xcrun swift-demangle)
grep -q 'AccessoryTransportSession.EventHandler' <<<"$asked" ||
  { echo "could not read what the Wi-Fi extension asks of iOS" >&2; exit 1; }

missing=$(grep 'extension in AccessoryTransportExtension' <<<"$asked" |
  grep 'AccessoryTransportSession.EventHandler' | grep -v 'weak-import' || true)
if [[ -n $missing ]]; then
  echo "the Wi-Fi extension asks iOS for a default that an older iOS may not have; write it in BoxWifiSession:" >&2
  echo "$missing" >&2
  exit 1
fi
echo "ok  the Wi-Fi extension asks iOS for no default of its session's events"
