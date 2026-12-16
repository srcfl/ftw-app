# Android handover to h0bb3

12 November 2026, brought up to date on 28 November 2026. From Fredrik's Claude session, which planned and ran this
work, to h0bb3, who tests on a Pixel and may take the Android app over.

Fredrik asked on 11 and 12 November for a native Android app with the
iPhone app's bar: very fast, truly native, built from scratch. This note
says what exists, how to run it, what is proven and what is not, and what
comes next. It is dated; when its content has moved into the guides and
the README, delete it.

## In one minute

- **A new project under `androidApp/`.** The August prototype is gone from
  these branches.
- **The iPhone app's logic, ported from Swift file by file:** the wire
  (Noise IK, CBOR, frames, messages), FTW Cloud's envelopes and freshness
  rules, the identity (pairing link, passkey PRF to wrap key, vault,
  approvals, offers), the carriers and the session, the home's models
  (`SiteModel`, the home's cache, the mode, the control check, the
  chargers, prices, `AppModel`) and the whole simulated box. About 29,700
  lines of Kotlin and 17,700 lines of tests; 622 tests then.
- **Steps A0 to A6 and A7's first part are on `main`.** On 28 November 2026
  pull requests 202, 203, 225, 226, 227, 228 and 230 added pairing and live
  (A3), four tabs and Settings, the chart layer, the car (A4), the plan (A6)
  and the node views, History and the price view (A5). The JVM tests grew
  to 1,209 after #228, and more with #230.
- **The app pairs with a box and shows it live through FTW Cloud**, on an
  emulator, with a debug build and a fixed passkey. A release build signed
  with the test key opens the pairing screen and the passkey sheet, but no
  passkey has been made yet: the emulator has no Google account.
- **Nothing has run on a real phone.** Everything marked "emulator" is a
  floor for the code, not a phone's figure.

## Run it

Read `README.md`, "Android: build, test and run"; it is written for a
clean machine. In short:

```bash
git switch main
git pull
cd androidApp
./gradlew verify                 # every JVM test, lint, a debug build
./gradlew :app:installRelease    # onto the connected phone
```

- **JDK 17 or newer; the build was run on JDK 21.** Android Studio 2026.2
  opens `androidApp/` as it is.
- **Use the release build to judge speed.** A debug build of a Compose app
  is much slower and says nothing about feel.
- A debug build is signed with the debug key of the machine that built
  it. It cannot make passkeys or open the app's links, and a build from
  another key will not install over it; uninstall first. A release build
  is never signed with the debug key: without `FTW_ANDROID_KEYSTORE`,
  `FTW_ANDROID_KEYSTORE_PASSWORD` and `FTW_ANDROID_KEY_ALIAS` it fails and
  points to `scripts/release.sh` (`-Pftw.allowUnsignedRelease=true` builds
  it unsigned).
- For a build others can use, run `androidApp/scripts/release.sh <version>
  <folder> [ref]`. It signs with the test key that `assetlinks.json` names.
  The password is only in the Mac's Keychain. Community builds so far: 0.3.0
  (263320619, from `df7c61bc`) and 0.4.0 (263320903, from `7fb66af1`), shared
  by Fredrik in Discord. `README.md` says how to install one.

## What I would like from the Pixel first

The emulator cannot answer these. Each one is a question the next steps
rest on.

1. **Is the ring smooth?** At 120 Hz, in the dark (two blurred glow
   passes) and in the light. Do the figures roll without a jump? Does the
   ring fade and come back cleanly when the box goes quiet? Start it with
   `adb shell am start -S -n energy.ftw.app/.MainActivity --ei demoQuiet 8`
   and it goes quiet for 8 seconds in every 16.
2. **The frame benchmark and cold start, from the phone:**
   `./gradlew :benchmark:connectedBenchmarkReleaseAndroidTest`. On the
   emulator the frame figures were dominated by its GPU, and the first
   content came about 500 ms after the process started without a cache
   and about 100 ms with one (`--ez demoCache true`, second cold start;
   README Status has the figures). The first live value through FTW Cloud
   came about 0.9 s after the process started on an emulator's debug build. The
   targets in `androidApp/AGENTS.md` (400 ms cold start on a Pixel, no
   missed frame at the 99th percentile) are proposals until you measure.
3. **The crypto on real hardware:**
   `./gradlew :devicecheck:connectedDebugAndroidTest`. It runs the RFC
   known answers and the shared vectors through the phone's own Conscrypt.
   It passed on an Android 13 emulator, the app's minimum; it has not run
   on a phone or on a newer Android.
4. **Large text, "Remove animations" and Battery Saver.** The screen held
   at font scale 2.0 on the emulator. With animations removed the ring
   should stand still with a chevron for direction. In Battery Saver it
   should drop to 20 frames a second; that rule is unit-tested but was not
   measured on a screen.
5. **A screen recording** of Now at the phone's native rate. The guides
   ask for one with every change to feel.

## Where things are

Start with `AGENTS.md` at the root: the base for both apps, new today. Its
section "One product, two native apps" says what must be the same on
iPhone and Android, where they may differ, and how they are kept in step.
Then `androidApp/AGENTS.md` for Android's own rules and the steps A0 to
A10. `README.md` holds the dated status.

| Module | Twin in `appleApp/FTWKit/Sources/` | Holds |
|---|---|---|
| `:shared` | `FTWShared` | Words (Swedish and English), power, freshness, prices, P-256, the push check. Stands alone. |
| `:wire` | `FTWWire` | Noise IK, transport, CBOR, frames, messages, `Contract`, FTW Cloud's envelopes, `CloudView`, tiles. Uses `:shared`. |
| `:kit` | `FTWKit` | Identity, vault, stores, approvals, offers, carriers, session, the home's models and `AppModel`, the format layer, the flow maths, `NowFlow`, the status line. Uses both. |
| `:demo` | `FTWDemo` | The simulated box: the house, its history, grid day, journal, cars, FTW Cloud's copy and access, and the loopback carrier. |
| `:charts` | `FTWCharts` | Palette, type, theme, and the chart layer: `ChartSurface`, `ScrubOverlay`, `TraceInk`, `TimelineDrawing`, `PriceBars`, the plan dial and strip. |
| `:app` | `FTW` | Every screen: Now, Plan, History, Settings, the car, node views, pairing. The app model's owner and lifecycle (`AppProcess.kt`, `MainActivity.kt`), the platform half (`platform/`: Keystore, camera, socket, passkeys), `LaunchClock`, launch extras. |
| `:benchmark` | – | Cold start and Now's frames; writes the Baseline and Startup Profiles. |
| `:devicecheck` | – | The known answers and vectors, on a device. |

The four pure modules have no Android dependency, so their tests run in
seconds without an emulator. That is the loop to work in.

## How the port is done

Keep to this; it is why the code can be trusted without a phone.

- **A Kotlin file is named after its Swift twin and sits in the twin
  module.** Read the Swift beside it. When the iPhone app changes a rule,
  the same-named Kotlin type changes.
- **Tests are ported with their names and their exact expectations.** A
  failing ported test means the port is wrong, never the test.
- **The shared vector files are read in place** from
  `appleApp/FTWKit/Tests/*/Resources/`, never copied. The same goes for
  `protocol/registry.yaml` and the palette in
  `appleApp/FTWCharts/Theme.xcassets`.
- **Crypto comes from the platform's JCA alone.** No crypto library.
- **A second agent reviews each port line by line against the Swift.**
  The reviews so far found no blocker. What they found is fixed, and each
  fix in code has a test.
- **Where a type is not ported yet, a stand-in holds its place,** named
  after the Swift type and marked. One is left, in `kit/.../StandIns.kt`:
  `Grant`, which waits for A7's access. Replace a stand-in with the real port; never
  grow one.
- **A member that needs a later step's type is left out, not faked,** and
  the commit that ports its file names it with its step. `git log` on a
  file says what it still owes.
- **State lives in the model as Compose snapshot state**
  (`var phase by mutableStateOf(...)` with a private setter), the closest
  form to Swift's `@Observable`: Compose tracks each property, also in
  the draw phase. `:kit` never names `Dispatchers.Main`; the owner passes
  the scope. Time comes from the `Scheduler` alone, so tests drive it by
  hand. The rule and an example are in `androidApp/AGENTS.md`, Shared vs
  UI.
- **Anything that points the app at another server or another key is
  `@DebugBuildOnly`,** an opt-in the compiler enforces. `:app` may opt in
  from its `debug` source set alone.
- **Swift's `Int` is 64 bits.** Times in milliseconds and counters are
  `Long`. `Cbor.int64` stands for Swift's `.int`.

## Proven, and not

| Claim | Evidence | Not shown |
|---|---|---|
| The wire is byte-identical to Swift, TypeScript and Go | The shared vectors pass: `webapp`, `identity`, `cloud` (32 messages), `cloud-app`, `cloud-tile`, `push` (28 cases), `approval`, `invitation`; the Cacophony vector | A session with a real box |
| Freshness is graded as on iPhone | All seventeen cases of the cloud protocol replay with the same numbers | – |
| The platform's crypto works at the minimum | `:devicecheck` on an Android 13 emulator | A phone; newer Android versions |
| Now matches the iPhone's Now | Screenshots side by side, dark, light, Swedish, font scale 2.0 | A phone's screen |
| The demo runs the real session | The simulated box answers over a loopback carrier; `SessionTests`, the box's tests and the models' tests run on it | – |
| Cold start paints the cache first | Second cold start with `demoCache` on the emulator: first content at the first frame, about 100 ms, before the box answers | A phone's figure |
| The Keystore store keeps and refuses as the contract says | Tests on real files; the Keystore behind a seam | The Keystore itself, and the backup exclusion, on a device |
| A frame redraws and does not recompose | A log: 60 ring draws a second against one composition per reading | Frame times on a phone |
| Pairing and live through FTW Cloud | An emulator (debug build, fixed passkey) paired by link and by short code with a local Core through the production FTW Cloud; cold start painted the cache, the first live value came 0.9 to 1.05 s after the process started; back live after the background and after Wi-Fi off and on | A phone, a real box |
| A passkey | Credential Manager answers on the emulator, and the refusals show; `assetlinks.json` names the test key and a release build signed with it opens the app's links | A passkey made through Google Password Manager, with PRF |
| The approval key | Keystore tests: a fingerprint-bound key signs the approval vectors and `:shared` verifies them; forgetting a home leaves none of its keys | StrongBox, a real fingerprint |
| The camera | The reader decodes a picture of a QR on the emulator and in tests; CameraX opens the emulated camera | A real QR through a lens |
| Charts, the plan and the car | Emulator pictures beside the iPhone's. Frames at the 99th percentile on an emulator: node timeline drag 22 ms, pinch 23 ms, plan dial 22 ms, price chart swipe 21 ms; tap to "Sent" 8.5 ms | A phone's frame times and haptics |

## The pull requests

The work was reviewed as five stacked pull requests, each built on the one
above it in this table. On 12 November 2026 the top one, #189, was merged
to `main` as one change, and #185 to #188 were closed as included. Their
descriptions hold the evidence for each step.

| Pull request | Branch | Holds |
|---|---|---|
| [#185](https://github.com/srcfl/ftw-app/pull/185) | `android-a0-foundation` | A0: the project, an empty app, `verify`, the first profile |
| [#186](https://github.com/srcfl/ftw-app/pull/186) | `android-a1-wire` | A1: the wire, FTW Cloud's envelopes, the identity, Now's logic, the review fixes |
| [#187](https://github.com/srcfl/ftw-app/pull/187) | `android-a2-now-ring` | A2: Now with the ring, on the scripted demo home |
| [#188](https://github.com/srcfl/ftw-app/pull/188) | `android-a2-site` | A2: the carriers, the session, how a model is watched |
| [#189](https://github.com/srcfl/ftw-app/pull/189) | `android-agents-base` | The common `AGENTS.md` base, the platform guides, this note |

Work from `main`. A merge needs Fredrik's word. The repo squash-merges, and
a squash of a lower pull request makes the ones above it conflict, so a
stack goes in by merging its top pull request as one change and closing
the rest as included.

## What comes next

The steps are in `androidApp/AGENTS.md`. A0 to A6 are done, and A7's tabs,
Settings, box update and FTW Cloud terms.

- **A7, access and assistants.** The assistants link opens the app and says
  assistants come in a later build. `AccessModel` and its screens are not
  ported.
- **A8, notifications.** Needs a Firebase project and an FCM sender in FTW
  Cloud (`go/protocol/cloudwire/push.go` in `srcfl/ftw`, then
  `srcfl/ftw-cloud`); the registration carries an APNs token today.
  Fredrik chose to wait.
- **A9, widgets and system surfaces.** It brings the plan widget's record,
  the car's widget entry (`CarShare`), `PriceBarsStill`, and the tests that
  wait for them.
- **A10, Play.** Done: on Google Play, December 2026.
- **On a phone first:** a passkey with PRF, the camera on a real QR, frame
  times, haptics, `:devicecheck` on real hardware, large text, TalkBack on
  the dial, the strip and the charts. The release build's first live value.
- **Smaller:** the About link on the pairing screen; a sentence when a
  passkey cannot be made (the phone falls back to its local key without
  saying); the node timeline at rest draws about 20 frames a second, not
  yet measured.
- **The box's pairing page says "iPhone"** in its texts (`srcfl/ftw`,
  `web/settings/tabs/app.js`).

## Waiting on Fredrik

- **One prompt per signature.** The approval key asks for a fingerprint on
  each signature, so a first grant asks twice; the iPhone's one Face ID
  covers the whole approval. A key valid for a time window would let any
  strong biometric in that window sign, a keyguard unlock included. His
  call.
- **Cleartext for the whole app.** The short code goes over plain HTTP on a
  private address, and the network security config cannot name address
  ranges. `LocalPairing` is the guard: it resolves the host and sends only
  when every address is private, link-local or loopback. Someone on the
  home network can read the code. Accepted for the test builds.
- **Google's licence line.** Play services and `googleid` come under
  Google's Android SDK License, not Apache-2.0. The notices and About say
  so. He may want to read it before a wider build.
- **The mono typeface.** Apple's fonts may not ship; the mono layer uses
  the system's monospace, named in one place in `:charts`.
- **Notifications through Google**, and the Play and Firebase accounts (A8,
  A10).
- **A message over 1 MiB.** OkHttp reads it into memory before the size
  check closes the socket; the iPhone's `URLSession` stops mid-receive.

## Found on the way, for the iPhone app

The port's reviews read the Swift closely. Two things hold there too and
are not changed:

- `Vault.swift` reads its record with `getJSON`, which cannot tell "no
  record" from "the Keychain could not be read". An unreadable Keychain
  then looks like a phone that never paired, and `deviceKey` makes a new
  device key over the one the box trusts.
- The local wrap key, the user handle, the vault record and the site list
  are written with `put`, which cannot report a failure.

The Kotlin now refuses both, with tests (`b98f1d4`).

The A3 to A5 ports found these in the Swift. Where Android has the fix,
it says so.

- **Clock faults in `SiteModel.swift`.** It measures ages on the wall
  clock, so a clock that steps back holds readings and keeps a silent
  stream live, and a step forward dates readings by the old clock
  (`relayFrameAtMs`, `publish`, `relayOffsetMs`). Android has the fix:
  `Scheduler.monoMs`.
- **Cancel does not stop a pairing.** Its pairing runs in a `Task` Cancel
  does not reach, so the passkey sheet can show and the home can open.
  Android has the fix: `PairModel.start` runs one piece of work that
  `cancel()` ends.
- **No Swedish for two camera sentences:** `NSCameraUsageDescription` and
  the scanner's refusal. Android has both in Swedish.
- **The plan dial's quarter index can go out of range** (`PlanDialCard.swift`):
  `spoken` is never clamped, so the last hour under VoiceOver, or a finger
  held across a quarter hour, can index past the new dial. Android has the
  fix: `DialIndex.shown`.
- **`CarsModel.patch` marks every car fresh.** After one car's `cmd.result`
  the whole list's stamp is `.relay`, so other cars' cached data stops
  reading as cached. Android ports it as it is.
- **`persistNow(wait:)` returns before a queued write lands.** It skips a
  file whose same bytes `writeLater` still holds. Android ports it as it is;
  three relaunch tests drain the writer first.
- **`TimelineTouchOverlay.read` moves the scrub to slot 0**, so a hold plays
  one selection tick, not one per slot. Ported as it is.
- **`StripPlace` measures the strip as drawn:** three figures with a pass,
  two lines without, so the strip's place moves when the first pass
  appears. Android has the fix: it reserves the taller of the two.
- **`RingIntent` needs a sideways move**, so a finger that winds from beside
  3 or 9 o'clock scrolls the page unless it rests 0.1 s first. Ported as it
  is.
- **A bar run on a plot with no width.** `ChartPaths.runs` checks
  `rect.width > 0` on a rect whose width reads back as a magnitude, so a
  negative width passes and draws a 1 px sliver. Android has the fix in
  `:charts`; `:shared` and the Swift owe it.
- **The figure under a negative cheapest price** (`PriceBarsDrawing`) sits
  at the bar's foot plus 3 pt and can overlap the cheapest bracket. Ported
  as it is.
- **`LocalPairing` checks the host's name, not its address.** A `.local` or
  `.home.arpa` name that answers with a public address gets the code and
  the house password over plain HTTP. Android has the fix
  (`aLocalNameThatAnswersWithAPublicAddressGetsNothing`); the iPhone owes it.
- **A run whose `started_at` never matches stays open for ever,** and the
  update button stays hidden. Both apps; neither changed.

The A2 ports found more that holds on both sides, ported as the Swift has
it unless the line says otherwise:

- `SealedFiles.write` does not wait for writes queued by `writeLater`, so
  an older snapshot or home file can land after the newer one written as
  the app leaves the screen, and after `leave()` clears the files. Android
  has the fix (`settle`, `theReadingShownLastIsTheOneKept`); the iPhone
  owes it. Its queued writes start on the main actor, so a wait there would
  never end: it needs a queue of its own.
- `AppModel.open` from the demo calls `exitDemo`, which opens the saved
  home first: two connects, and `cloudPaused` takes the saved home's value.
  `startDemo` and `leave` do not move the connect generation, so a slow
  connect can set its help text afterwards. `leaveFailed` is never set.
- A mode change refused because the stream never came sets no
  `settledAtMs`, so the status line says REFUSED until the next change.
- `LoadpointsModel.readChargers` traps on two chargers with one id.
  Android keeps the first.
- `ControlCheck` makes a new `LiveAsk` each time someone starts looking,
  so its "once the answer is a minute old" holds only within one look.
- `AccessWire` writes its scopes by hand. Android holds them to the
  registry with a test.
- The simulated box's offer lookup reads the wall clock; a negative
  `beforeSeq`, `epoch`, caps or audit `n` traps it. Android reads the
  box's clock and wraps.
- `AppWords.format` and `ControlWords.format` put each argument at the
  first `%@` left, so an argument that holds `%@` takes the next one.

## Working this way

Fredrik runs this work through coding agents and asks for the same from
whoever continues: state the problem and the scope, port with tests, and
show evidence. What worked here: one agent per port with a brief that
names the Swift files, the tests to port and what is out of scope; a
second, cheaper agent to review each port against the Swift; and no claim
without a command that was run. Every build and test ran on one Mac; no
hosted runner was used, and the repo's one workflow skips changes that
touch only `androidApp/`.
