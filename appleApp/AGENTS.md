# FTW for iPhone and Apple Watch — project guide

Read [the base](../AGENTS.md) first: it holds what is true of both apps.
This file holds what is true of the iPhone and Apple Watch apps alone.

## Current scope

**iPhone (`appleApp/`).** On 2026-10-12 Fredrik approved M1 for an
iPhone-only app on iOS 26: pairing, a lean Now, a car view and price
widgets. The car view sets the level with 20/40/60/80 and ±5 through
`loadpoint.soc.set`, the goal through the schedule PUT, and has Charge now,
Pause and Back to the plan. M1 needs no server and no change in Core.
On a box that lists `der.car` (docs/cars.md in srcfl/ftw) the car is its
own entity: the app reads `GET /api/cars`, draws the car before the
charger, sets its level and goal with `car.soc.set` and `car.goal.set`, and
answers "Which car?" with `session.car.set`, from the notification's buttons
or from the car view of the charger it names, which a tap on the
notification opens (a tester, 1 Dec 2026: the tap opened the app with no
way to choose). A box without `der.car` keeps the charger view.
Since 5 Dec 2026 the car view is its own tab, Charging, in a home with a
charger ([Charging](../AGENTS.md#charging); HannesB's design, Fredrik).
On an owner's phone the car view also has what a tester found only on the
box's page (xorath, 14 Nov 2026; Fredrik agreed they belong): "Only spare
solar" beside the goal (`car.goal.set` with `surplus_only` alone, or
`loadpoint.surplus_only.set` on a box without cars), and under the plan
and the level, while the car is plugged in, the speed Charge now runs at
(`loadpoint.hold` with `power_w`; the next Charge now from this phone
starts at it, and a running one moves at once) and the home battery's
help for a while (`loadpoint.boost`, 30 minutes to 4 hours, keeping a
level the owner picks). The bar keeps its three buttons. Permanent
charger limits and phases stay box settings.
His decisions:

- iOS 26 is the minimum. iPhone only, no macOS.
- Notification text is written on the phone, in Swedish and English.
- Commands from the lock screen, Siri and notifications require unlock.
- Charge now runs with no time limit.

Do not add Plan, History, Box admin, escrow, LAN, push or the store listing
in M1. FTW Cloud (a state cache, push and statistics that run while Cloud is
on, readable by Sourceful rather than end-to-end encrypted) is designed
separately; nothing in M1 may depend on it.

A phone that lost its keys pairs again with a new QR from the box's
Settings → FTW app. There is no escrow: the device key stays in this
phone's Keychain (`ThisDeviceOnly`) and nothing exports it. The web app
copies this flow.

**Apple Watch (`appleApp/FTWWatch*`).** W1, asked for by Fredrik on
2026-10-14: Now, the plan dial (the Crown steps it by quarter hour), the car
and the price, Charge now, Pause and Back to the plan, and complications.
The watch shows how the home is run but does not change it: the mode and
the planning style change in Plan on the iPhone alone (Fredrik, 25 October
2026). watchOS 26 is the minimum. watchOS gives an ordinary app no
WebSocket (TN3135), so the watch reads and commands through the iPhone
(`WatchBridge`, WatchConnectivity) when it can. The app stands alone
(`WKRunsIndependentlyOfCompanionApp`): it opens on its own cache, makes its
own key and its own `cmdId`, and reads and sends through two seams,
`ReadPath` and `CommandPath`. `PathChooser` puts `PhonePath` and
`CloudPath` behind them: with the phone away the watch reads FTW Cloud's
copy and sends charger commands through the box's exchange, each one
HTTPS request (srcfl/ftw ADR 0009, "Through FTW Cloud"). Their rules
live in the package with tests: `WatchRoute` (FTWShared) picks the path,
and `WatchCommander` (FTWWire) runs a command through FTW Cloud. An owner's phone
adds the watch to the box by its key first (`WatchAccess`). FTW Cloud
carries the exchange and reads none of it; the box decides. "Which car?"
goes through the phone alone. An unlocked watch on the wrist
counts as unlocked for commands.

## Feel and speed on iPhone

The rules in [Feel and speed](../AGENTS.md#feel-and-speed) hold here. These
are about Swift and iOS as such.

- **Modern Swift.** Swift 6 strict concurrency, `@Observable`,
  async/await and structured concurrency. No Combine, no GCD, no
  `ObservableObject`, and no UIKit except the camera and `ChartPinchGuard`,
  which keeps a pinch on a chart from the zoom transition's own gesture
  (SwiftUI has no say over that gesture). Colours live in
  one asset catalog, not in code (see [The look](../AGENTS.md#the-look-phosphor)).
- **iOS 26's design.** System components (`List`, `Form`,
  `NavigationStack`, system button styles), so Liquid Glass appears where
  the system puts it. SF Symbols with symbol effects.
- **A window wider than it is high**
  ([the rule](../AGENTS.md#feel-and-speed)).
  Review it in the simulator with a build that allows landscape:
  `INFOPLIST_KEY_UISupportedInterfaceOrientations_iPhone="UIInterfaceOrientationPortrait UIInterfaceOrientationLandscapeLeft UIInterfaceOrientationLandscapeRight"`
  on the `xcodebuild` line, then turn the simulator. The shipped app stays
  portrait on an iPhone.
- **The look in screenshots.** The screenshot scripts pass
  `-appearance system`, so the simulator's look applies.
- **Evidence for feel work:** a screen recording, and an Animation Hitches
  measurement from a device.

## The look on iPhone

- The 0.3 names in `FTW/UI/Theme.swift` (`fg`, `surface`, `accent` and the
  rest) point at the roles in [The look](../AGENTS.md#the-look-phosphor)
  until each screen is rebuilt. New code reads
  the roles.

## Shared vs UI

On iPhone, one Swift package in `appleApp/FTWKit` holds four modules:

- `FTWKit` owns everything that is not a pixel: enrollment parse, the
  tunnel and Noise carriers, the session, vault wrap/unwrap and the state
  each screen reads. The app alone links
  it. It writes the App Group cache, and re-exports `FTWWire`.
- `FTWWire` is the wire the phone and the watch both speak: Noise IK,
  frames, CBOR, the app protocol's messages and history chunks, FTW
  Cloud's envelopes, tiles and freshness rules (`CloudView`), the
  one-shot request and the box's
  exchange, and what one read of FTW Cloud becomes on the wrist
  (`WatchCloud`). No state, no main actor.
- `FTWShared` holds plain `Sendable` values for the app's extensions: the
  App Group cache (`prices-<site>`, `car-<site>`), the price and freshness
  formatters, and their Swedish and English words. Nothing on the main
  actor, no keys. A copy from FTW Cloud would be one more
  `CacheSource` here, not a new model.
- `FTWDemo` is the simulated box. The app links it for the demo and App
  Review; FTWKit never does.

`appleApp/FTW` owns the camera, the passkey ceremony, the Keychain and every
pixel. `appleApp/FTWWidgets` owns the widgets. `appleApp/FTWWatch` is the
watch app, `FTWWatchWidgets` its complications and `FTWWatchShared` what
both draw (the dial). The watch links `FTWShared`, `FTWWire` and
`FTWCharts`, never FTWKit. What the phone and the watch say to each other lives in
`FTWShared/Watch/`, and the phone's side of it in `FTWKit`'s `WatchShare`. Keep logic out of views: if a
sentence or a rule can be tested, it belongs in a package module with a
test. The App Group name is written once, in `appleApp/FTW.xcconfig`; the
entitlements and Info.plists read it from there.

## Tests on iPhone

[Tests](../AGENTS.md#tests) in the base say to build and test on this
machine, not on GitHub's hosted runners.

So before a merge: build the app for the simulator,
run `swift test`, and drive the change in the simulator. That is the
evidence a pull request stands on. No Apple build, test or release runs
on GitHub's machines (Fredrik, 10 November 2026). The one workflow,
`.github/workflows/apple.yml`, runs `swift test` and the simulator build on
Sourceful's office Mac mini (org runner `mac-mini-m4`) for each push to main
and each pull request while the repository is private (Fredrik, 11 November
2026: every build on the Mac mini). A public repository takes pull requests
from forks, whose code must never run on that machine, so the job stands
down then; the local build and test are the evidence. A release is `appleApp/scripts/release.sh` on this Mac
([RELEASING.md](RELEASING.md)).
