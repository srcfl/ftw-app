# FTW for iPhone and Apple Watch

Read [the base](../AGENTS.md) first. This file holds what is true of the
iPhone and Apple Watch apps alone.

## Current scope

**iPhone.** iOS 26 is the minimum; iPhone only, no macOS. Fredrik's
decisions:

- Notification text is written on the phone, in Swedish and English.
- Commands from the lock screen, Siri and notifications require unlock.
- Charge now runs with no time limit, unless the owner chose one.

A phone that lost its keys pairs again with a new QR from the box's
Settings → FTW app. There is no escrow: the device key stays in this
phone's Keychain (`ThisDeviceOnly`) and nothing exports it.

**Charging**, the car view, is a fifth tab (HannesB's
`design/laddning.dc.html`; Fredrik, 5 Dec 2026). It shows in every home,
as the drawing has it (6 Dec); a box with no charger says so there.

- On a box that lists `der.car` (docs/cars.md in srcfl/ftw) the car is its
  own entity: the app reads `GET /api/cars`, draws the car before the
  charger, and sets its level and goal with `car.soc.set` and
  `car.goal.set`. A box without `der.car` keeps the charger view
  (`loadpoint.soc.set`, the schedule PUT).
- "Which car?" is answered with `session.car.set`, from the notification's
  buttons or from the car view of the charger it names. A tap on the
  notification opens that view.
- The bar keeps three buttons: Charge now, Pause, Back to the plan. A tap
  on Charge now opens its sheet, the only place to set its speed, its time
  and the home battery's help, then Start (xorath, 14 Dec 2026). The quick
  paths (long press in Home, widget, watch, Siri) start at once, without a
  time. On an owner's phone the car view also has Only spare solar.
  Permanent charger limits and phases stay box settings.

**Apple Watch** (`appleApp/FTWWatch*`), watchOS 26 and newer: Now, the plan
dial (the Crown steps it by the quarter hour), the car and the price,
Charge now, Pause and Back to the plan, and complications. The watch shows
how the home runs but does not change it: the mode and the planning style
change in Plan on the iPhone alone (Fredrik, 25 Oct 2026).

watchOS gives an ordinary app no WebSocket (TN3135). The watch reads and
commands through the iPhone (`WatchBridge`) when it can. Without the phone
it stands alone (`WKRunsIndependentlyOfCompanionApp`) with its own cache,
key and `cmdId`: it reads FTW Cloud's copy and sends charger commands
through the box's exchange, one HTTPS request each (srcfl/ftw ADR 0009).
`WatchRoute` (FTWShared) picks the path and `WatchCommander` (FTWWire) runs
a command through FTW Cloud, both with tests. An owner's phone first adds
the watch to the box by its key (`WatchAccess`). FTW Cloud carries the
exchange and reads none of it; the box decides. "Which car?" goes through
the phone alone. An unlocked watch on the wrist counts as unlocked for
commands.

## Feel and speed on iPhone

- **Modern Swift.** Swift 6 strict concurrency, `@Observable`,
  async/await and structured concurrency. No Combine, no GCD, no
  `ObservableObject`, and no UIKit except the camera and `ChartPinchGuard`,
  which keeps a pinch on a chart from the zoom transition's own gesture
  (SwiftUI has no say over that gesture).
- **iOS 26's own parts** (`List`, `Form`, `NavigationStack`, system
  buttons, Liquid Glass) wherever the drawing does not draw its own.
- **A wide window.** Review it in the simulator with a build that allows
  landscape:
  `INFOPLIST_KEY_UISupportedInterfaceOrientations_iPhone="UIInterfaceOrientationPortrait UIInterfaceOrientationLandscapeLeft UIInterfaceOrientationLandscapeRight"`
  on the `xcodebuild` line, then turn the simulator. The shipped app stays
  portrait on an iPhone.
- **Screenshots.** The screenshot scripts pass `-appearance system`, so
  the simulator's look applies.
- **Evidence for feel work:** a screen recording, and an Animation Hitches
  measurement from a device.

The 0.3 names in `FTW/UI/Theme.swift` (`fg`, `surface`, `accent` and the
rest) point at the palette's roles until each screen is rebuilt. New code
reads the roles.

## Shared vs UI

One Swift package in `appleApp/FTWKit` holds four modules:

- `FTWKit`: everything that is not a pixel. Enrollment, the tunnel and
  Noise carriers, the session, vault wrap/unwrap and the state each screen
  reads. Only the app links it. It writes the App Group cache and
  re-exports `FTWWire`.
- `FTWWire`: the wire the phone and the watch both speak. Noise IK, frames,
  CBOR, the app protocol's messages and history chunks, FTW Cloud's
  envelopes, tiles and freshness rules (`CloudView`), the one-shot request,
  the box's exchange, and what one read of FTW Cloud becomes on the wrist
  (`WatchCloud`). No state, no main actor.
- `FTWShared`: plain `Sendable` values for the app's extensions. The App
  Group cache (`prices-<site>`, `car-<site>`), the price and freshness
  formatters and their Swedish and English words. Nothing on the main
  actor, no keys.
- `FTWDemo`: the simulated box. The app links it for the demo and App
  Review; FTWKit never does.

`appleApp/FTW` owns the camera, the passkey ceremony, the Keychain and every
pixel; `FTWWidgets` the widgets. `FTWWatch` is the watch app,
`FTWWatchWidgets` its complications and `FTWWatchShared` what both draw.
The watch links `FTWShared`, `FTWWire` and `FTWCharts`, never FTWKit. What
the phone and the watch say to each other lives in `FTWShared/Watch/`; the
phone's side is `FTWKit`'s `WatchShare`. The App Group name is written
once, in `appleApp/FTW.xcconfig`; the entitlements and Info.plists read it
from there.

## Releases

The release script runs only on a clean checkout of `origin/main`
([RELEASING.md](RELEASING.md) has every step). A release never makes a
certificate: it signs with the team's certificate in this Mac's login
keychain and runs without `-allowProvisioningUpdates`. A workflow that made
one per run reached Apple's limit on 28 Oct 2026. If the certificate is
lost, restore it from a keychain backup, or make one in Xcode once and
keep it.

## Tests on iPhone

Before a merge: build the app for the simulator, run `swift test`, and
drive the change in the simulator. No Apple build, test or release runs
on GitHub's machines (Fredrik, 10 November 2026). The one workflow,
`.github/workflows/apple.yml`, runs `swift test` and the simulator build on
Sourceful's office Mac mini (org runner `mac-mini-m4`) for each push to main
and each pull request while the repository is private (Fredrik, 11 November
2026: every build on the Mac mini). A public repository takes pull requests
from forks, whose code must never run on that machine, so the job stands
down then; the local build and test are the evidence. A release is `appleApp/scripts/release.sh` on this Mac
([RELEASING.md](RELEASING.md)).
