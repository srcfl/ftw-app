# FTW app

Your home's energy on iOS, Android and the web.

The [installable web app](webApp/README.md) uses Svelte and TypeScript.
From `webApp/`, run `npm ci` and `npm run verify` with Node 24.
All clients share [protocol/](protocol/). See [web deployment](docs/web-deployment.md). A [production deploy](docs/deploy.md)
ships any of the three from the office Mac mini, started by hand in Actions.
The native apps' checks run on the office Mac mini only while the
repository is private: \`.github/workflows/apple.yml\` for the iPhone and
\`.github/workflows/android.yml\` (\`./gradlew verify\`) for Android.

Two native apps. The iPhone app is pure Swift in `appleApp/` and carries
pairing, passkeys, Noise, the relay and the session. The Android app is pure
Kotlin and Jetpack Compose in `androidApp/`, built from scratch since 12
November 2026; today it pairs with a box, shows it live and has the iPhone's four tabs, the car, the plan and the node views. It has been on [Google Play](https://play.google.com/store/apps/details?id=energy.ftw.app) since December 2026. Widgets and notifications come later. The box at home is
the record. This app is a cached projection of it. The cloud is blind.

All three use the same protocol,
same QR, same relay, same RP ID (`app.ftw.energy`).

## Product direction and contributions

Follow [FTW's shared vision](https://github.com/srcfl/ftw/blob/master/VISION.md) and
[roadmap](https://github.com/srcfl/ftw/blob/master/docs/roadmap.md). The target experience needs
few routine choices, honest live feedback and reliable daily charging.
The native status below is a dated record and its verification gates still
apply; the vision does not declare new native features shipped.

FTW's apps are open source under the GNU AGPL v3. Pull requests are
welcome; see [CONTRIBUTING.md](CONTRIBUTING.md) and
[LICENSING.md](LICENSING.md). Bug reports and ideas from users come through
the [FTW Discord](https://discord.gg/25xcBzQaux) or
support@sourceful.energy.

## Shape

```
 iPhone (appleApp/)                     Android (androidApp/)
 SwiftUI app, widgets                   Compose :app
        |                                      |
        v                                      v
 FTWKit, FTWShared, FTWDemo             :kit, :shared, :wire, :demo, :charts
 session, Noise, cache, formatters      (the same layers, in Kotlin)
        |                                      |
        +------------------+-------------------+
                           v
   wss://cloud.ftw.energy/v1/app, the box session inside as tun
   The iPhone has no relay fallback.
   The session stays encrypted end to end to the box.
   Android reaches the box through this path, as of step A3.
                           |
                           v
                        FTW box
```

The Android modules carry the iPhone's names, so a file finds its twin,
and depend on each other as the Swift package's do: `:shared` stands
alone, `:wire` uses `:shared`, `:kit` uses both and passes them on.
`:demo` (FTWDemo) uses `:kit`, and `:benchmark` measures `:app`. The
Layout table below lists each module. The Android app pairs with a box or runs the simulated home: the app
model starts the simulated box from `:demo`, as the iPhone's demo does.

A new box is set up over Bluetooth, with the phone beside it: Discover FTW
box, the phone pairs with the box, the box gets the home's Wi-Fi (the iPhone
shares its own in the EU; otherwise the network is typed), a passkey, and
the home. The box's side is
[docs/pairing.md](https://github.com/srcfl/ftw/blob/master/docs/pairing.md)
in srcfl/ftw.

Devices are no step of that setup. A home whose box has no device asks its
owner for them on the Now view, and Settings has the same Add a device at
any time: the box looks on the home's network, and by hand is inside the
same page from the start, so nobody waits for a look to name a device
they know. That is the one way to add a device, as on the box's own page. Settings also has Turn on the plan when
the home has a battery and its plan is off. However the phone was paired,
with a new box or with a QR code, a code or a link, the home behaves the
same.

The iPhone requires the Cloud home id from a v3 pairing QR or an earlier
box session. A saved home without it needs a new QR from an updated box.
Cloud loss leaves dated cached readings and retries the same Cloud route.
The relay carrier and its rendezvous handles remain only in test fixtures;
neither app ships them.

## Status: iPhone (2026-10-12)

M1 is pairing, a lean Now, a car view and price widgets. This is its
foundation, taken from the Swift draft in #5 and cut down to that scope.
iOS 26 is the minimum. iPhone only.

**In the app**

- Pair: camera QR, a link from outside shown before it is trusted (also a
  pairing QR scanned with the iOS camera, as a universal link), and the live
  demo against a simulated box. A QR picture from Photos works on an iPhone
  too. Enter pairing code accepts a full pairing link, or a short code and
  the box's local address. The short-code path needs
  [Core #1721](https://github.com/srcfl/ftw/pull/1721) and the home Wi-Fi;
  it asks for the house password when the box requires it.
- Now: one sentence, the energy flow, the price card with the cheapest two
  hours, today's totals and the fuse. The freshness band above it keeps
  carrier and source state apart.
- A price widget that reads the App Group cache and nothing else.
- The app writes `prices-<site>` and `car-<site>` into the App Group after
  each read, with where each reading came from and when.
- The session closes when the app goes to the background and opens again
  on return, without a passkey.
- A relay that turns the phone away with 4429 shows "FTW is busy" ("FTW är
  upptaget") instead of an error.

**Proven**

| Check | Result |
|---|---|
| `swift test` in `appleApp/FTWKit` (Xcode 27, Swift 6.4) | 94 tests green, 1 live test skipped |
| Cross-implementation vectors from the web app and the box | Noise, frames, pairing links and the vault copy match |
| `ContractTests` against `protocol/registry.yaml` | Scopes, ops, capabilities, modes, errors, states and frozen field ids match |
| App and widget for the iOS Simulator, signed ad hoc | Builds; both carry the App Group entitlement |
| Demo in the iOS Simulator (iPhone 17, iOS 26.5) | Launches and streams |
| A picture of a pairing QR, picked from Photos in that simulator | Read and paired |

**Next in M1**

The car view (level presets 20/40/60/80 and ±5 through `loadpoint.soc.set`,
the goal through the schedule PUT, Charge now, Pause and Back to the plan),
the four price widget families, then tests and screenshots.

**Manual steps before a phone build**

The team is `L66M368PZ6`, set once in `appleApp/FTW.xcconfig` for the app and
the widget, with automatic signing. Nothing for signing is in the repository.
Someone in that team still has to:

- Register the App IDs `energy.ftw.app` and `energy.ftw.app.widgets`, the
  App Group `group.energy.ftw.app` on both, and Associated Domains on the
  app. Signing in to Xcode with the team and building for a phone does this
  through automatic signing; the developer portal works too.
- Publish `apple-app-site-association` on `app.ftw.energy` with
  `L66M368PZ6.energy.ftw.app` under `webcredentials` and `/p` under
  `applinks` (in webApp/public). Passkeys and the camera QR link need it.

Simulator builds sign ad hoc and need no Apple account.

**Not in M1 (do not start these next)**

Plan, History, Box admin, escrow and recovery, spoken box codes, macOS,
LAN, WebRTC, push and the store listing.

## Status: Android (2026-12-11)

Fredrik, 11 November 2026: a native Android app with the iPhone's bar, built
from scratch. The August prototype (Kotlin Multiplatform, Pair + Now) is
gone from `main`; its source stays in the history. Android 13 (API 33) is
the minimum. The work runs in steps A0 to A10; `androidApp/AGENTS.md`
lists them.

**A0, the base (12 November 2026)**

- A Gradle project under `androidApp/` with seven modules: `:wire`,
  `:shared`, `:kit` and `:demo` in pure Kotlin on the JVM, `:charts` in
  Compose, `:app` and `:benchmark`.
- An empty app, "FTW", that opens dark on the ground `#05080F`, edge to
  edge, with no splash delay and no dynamic colour.
- The release build runs R8 and shrinks resources. It was signed with the
  debug key until the release step (A10); since then it is never signed
  with it.
- `:benchmark` measures cold start (`StartupTimingMetric`) and writes the
  Baseline Profile and the Startup Profile that the release build carries.

**Proven**

| Check | Result |
|---|---|
| `./gradlew verify` (JDK 21) | Green: 5 JVM tests, lint clean on `:app` and `:charts`, debug APK built |
| `./gradlew :app:assembleRelease` | Builds; R8 leaves one dex, APK 1.25 MB |
| Empty app on the emulator | Opens dark on `#05080F` and shows "FTW" |
| Cold start, `benchmarkRelease` build | Time to initial display, 10 iterations per run, on one emulator (Android 17, API 37, Apple M5 host). Before the profile existed: median 84 ms (min 76, max 122). With the Baseline Profile installed: median 97 ms (min 82, max 124), and 105 ms (min 85, max 166) on a second run. With no ahead-of-time compilation: median 86 to 89 ms. The profile shows no gain on an empty app, and runs differ by about 10 ms. |
| `./gradlew :app:generateBaselineProfile` | Writes `baseline-prof.txt` and `startup-prof.txt` (8,661 rules each) under `androidApp/app/src/release/generated/baselineProfiles/`; committed |

An emulator figure is a floor for the code, not a phone figure. The 400 ms
ceiling for a Pixel needs a run on a phone once the app has content (step A2).

**A1, the wire's base (12 November 2026)**

- `:wire` holds Noise IK, the transport, CBOR, frames, base64url and the
  primitives, each file named after its Swift twin. Crypto comes from the
  platform's JCA: the JDK in tests, Conscrypt on the phone.
- The JVM tests replay the Cacophony vector, `webapp-vectors.json` (read
  in place under `appleApp/`) and the RFC and GCM known answers for
  X25519, ChaCha20-Poly1305, AES-256-GCM and HKDF.
- `:shared` holds what the wire needs from it, as FTWShared does: the
  check of a push from the box (`PushAlert`, with its own strict CBOR
  reader, `PushCbor`), `PushSeen`, `CloudKeys` and `Prices`, and a P-256
  helper over the JCA. It stands alone; `:wire` depends on it. Its tests
  replay `push-vectors.json` and `cloud-vectors.json` in place and the
  RFC 6979 known answers for P-256.
- `:devicecheck` runs the same known answers and vectors on Android 13.
- `:wire` also holds the app protocol's messages, `Contract`, cars and
  history (`protocol`), FTW Cloud's wire, freshness view and tiles
  (`carrier`) and the service's keys (`identity`). The box's HTTP answers
  are kotlinx's JsonElement. `ContractTests` reads `protocol/registry.yaml`
  in place; the cloud tests replay `cloud-vectors.json`,
  `cloud-app-vectors.json` and `cloud-tile-vectors.json` in place, and the
  seventeen freshness cases of `docs/protocol-cloud.md`. `:kit` reads the
  wire's `Contract`, `Source`, `FieldDef` and JSON; its stand-ins for them
  are gone. QUIC's ALPN waits for QUIC.

| Check | Result |
|---|---|
| `./gradlew :wire:test` (JDK 21) | Green: 120 tests, all 32 cloud messages, 4 tiles and 5 lay cases |
| `./gradlew :shared:test` (JDK 21) | Green: 49 tests, all 28 push vectors |
| `./gradlew :kit:test` (JDK 21) | Green: 57 tests |
| `./gradlew :devicecheck:connectedDebugAndroidTest` | Green: 15 tests on the `FTW_Floor` emulator, Android 13 (API 33) |

**A2, Now with the ring (12 November 2026)**

- Now in `:app`: the home's name, the mono status line, the ring with its
  four quarters, the corner labels and the home's use in the middle. The
  plan, the price, the totals, the fuse and the tabs come later.
- A scripted demo home fed it at first: 64 seconds with a reading each
  second, shown as `● DEMO · SIMULATED HOME`. The simulated box replaced
  it the same day (below).
- `:benchmark` measures ten seconds of Now with the ring running
  (`NowFrameBenchmark`). The release build's Baseline Profile and Startup
  Profile now come from the app with Now in it.

| Check | Result |
|---|---|
| `./gradlew verify` (JDK 21), after the merge with A1 and its review fixes | Green: 332 JVM tests (`:wire` 123, `:shared` 51, `:kit` 135, `:demo` 1, `:charts` 10, `:app` 12), lint clean, debug APK built |
| `./gradlew :app:assembleRelease` | R8 on, APK 1.76 MB; with no launch extras it opens cold on the demo home with the ring running |
| What a frame redraws | The ring's Canvas alone: 60 draws a second, one composition of Now per reading |
| Remove animations | 11 frames in 5 s, all from readings; still chevrons show the way |
| `NowFrameBenchmark`, emulator, 5 runs | CPU frame P50 3.1–5.7 ms, P90 32–33 ms, P99 35–58 ms; overrun P50 −9 to −6 ms, P99 21–69 ms |
| Cold start to first frame, emulator | 160 ms median with the profile, 190 ms without |

The emulator's figures are a floor for the code, not a phone's: its GPU
takes about 17 ms for a bare frame of tracks alone, and the light adds about
1 ms to that. The main thread spends about 2 ms a frame. No phone has run
these yet.

**A2, the carriers and the session (12 November 2026)**

- `:kit` holds the layer between the bytes and the models: the
  `Scheduler`, the Noise, FTW Cloud and tunnel carriers, the tile store,
  the session with its one API slot in `ReadOrder`, the plan's shapes,
  `LiveAsk` and `callBox`. Every timing, backoff and close code is the
  iPhone's.
- The models hold Compose snapshot state and run on the thread their
  owner gives them; `androidApp/AGENTS.md` (Shared vs UI) has the rule.
- The socket is a seam, `WebSocketFactory`. `:app` fills it with OkHttp
  in a later step; the tests use fakes. No QUIC and no race yet.
- SessionTests, CloudCarrierTests and TunnelCarrierTests run whole,
  against a small test box that stands in for `SimulatedBox` until
  `:demo` has it.

| Check | Result |
|---|---|
| `./gradlew :kit:test` (JDK 21) | Green: 204 tests |
| `./gradlew verify` (JDK 21), after the merge with Now | Green: 401 JVM tests (`:wire` 123, `:shared` 51, `:kit` 204, `:demo` 1, `:charts` 10, `:app` 12), lint clean, debug APK built |

**A2, the home's models and the simulated box (12 November 2026)**

- `:kit` holds the iPhone's models of a home, each file named after its
  Swift twin: `SiteModel` with FTW Cloud's half, `HomeCache`, `Stamped`,
  `HouseholdClock`, `ModeModel`, `ControlCheck`, `SourcesModel`,
  `LoadpointsModel`, the models of `NowModels.swift` with `PriceModel`,
  and `AppModel` with `HomeModels` and `NodeModels`, over the whole format
  layer they read (`EV`, `AppWords`, `ControlFeedback`, `PlanNow`,
  `Explanation`). Members that need a later step's type are left out, not
  faked; each port's commit names them.
- `:demo` holds the whole simulated box: the house, its history, grid day,
  journal, cars, FTW Cloud's copy, access, and the loopback carrier.
  `:kit`'s tests run the session and the models on it, as the Swift tests
  do; the test box that stood in for it is gone.
- `:app` starts the simulated box through the app model, as
  `FTWApp.swift` does, and Now reads the real models. The scripted demo
  home is gone. The status line says `● DEMO · SIMULATED HOME` once the
  simulated stream runs. With `demoCache` the demo keeps its sealed cache
  in `KeystoreStore`, the Android `SecureStore`, and a cold start paints
  it before the box answers.
- Every port had a second agent read it line by line against the Swift.
  No review found a blocker; what they found is fixed, each fix with a
  test. Faults found in the Swift are listed in `androidApp/HANDOVER.md`.

**A3, the pairing screen and links (28 November 2026)**

- The pairing screen is the port of `PairView.swift`: scan the box's QR,
  choose a picture of it, paste a pairing link or enter the short code
  with the box's address (and the house password when the box asks), the
  live demo, welcome back for a phone that holds a key, and a link shown
  with the box it names before anything trusts it. Pairing records the
  FTW Cloud terms as accepted, as the iPhone does since its pull request
  220. Removing this phone, and leaving the demo with no home, end here.
- The camera is the app's own, through CameraX, asked for only when
  someone chooses to scan, with the iPhone's reason; a refusal, and "don't
  ask again", name the picture, the pasted link and the short code. Its
  frames and a picture of the QR go through one reader, `PairingImage` in
  `:kit` (ZXing). Nothing reports to anyone, and no Play services are
  needed to pair.
- App Links for `https://app.ftw.energy/p` and `/a`, verified against
  `assetlinks.json` in a build signed with the test key. An assistant's
  link opens the app and says assistants come in a later Android build.
- A fresh install opens on pairing, not the demo; the launch extra `demo`
  opens the simulated home, as `-FTWDemo YES` does.
- Against a local Core with its simulators, through the production FTW
  Cloud, on the Android 17 emulator (debug build, fixed passkey): paired
  by a pasted link and by the short code over `10.0.2.2:8080`; Now live;
  a cold start paints the cache at the first frame (about 550 ms after
  the process starts) and the first live reading followed at 910 to
  1,050 ms; it came back live after the background and after Wi-Fi went
  off and on. The camera asked, showed the emulated back camera's
  preview and closed on Cancel. Not shown: a phone, a real passkey, and
  the camera reading a real QR.
- Ages are measured on a monotonic clock (`Scheduler.monoMs`): a wall
  clock that steps while the stream runs (a phone setting its time from
  the network) neither holds the readings, nor keeps a silent stream live,
  nor dates readings by the old clock; a reading that comes late keeps its
  time. The iPhone still measures on the wall clock.
- Cancel stops a pairing under way, passkey sheet included, and a
  rotation keeps the step and what was typed, never the house password.

| Check | Result |
|---|---|
| `./gradlew verify` (JDK 21) | Green: 622 JVM tests (`:wire` 123, `:shared` 51, `:kit` 399, `:demo` 6, `:app` 33, `:charts` 10), lint clean, debug APK built |
| `./gradlew :app:assembleRelease` | R8 on, APK 2.27 MB; with no launch extras it opens on the simulated home with the ring running |
| Cold start, release build, `FTW_Pixel` emulator, from `FTWLaunch` in logcat | No cache: first frame 89 ms, first live reading 490 ms, first content 516 ms. With `demoCache`, second cold start: first frame and first content 89 ms (the cache), first live reading 491 ms; third: 96 and 97 ms, live 453 ms |
| `StartupBenchmark`, emulator, 10 runs each | Time to initial display, median: 124 ms with the Baseline Profile (119 to 134), 142 ms with no compilation (133 to 211). From the cache, time to full display equals time to initial display in every run: median 136 ms (127 to 227) |
| `NowFrameBenchmark`, emulator, 5 runs of 10 s | 597 frames a run; CPU per frame P50 2.3 ms, P90 2.9 ms, P99 4.0 ms; overrun P50 −11.1 ms, P99 −6.1 ms: no missed frame at the 99th percentile |

The live reading comes about 400 ms after the first frame because the
loopback carrier holds each frame 120 ms each way, as the iPhone's does,
to behave like a real box; it is not the app's own time. The emulator's
figures are a floor for the code, not a phone's. The benchmarks ran on
the build before the last fixes to `KeystoreStore`; the logcat figures
are from the final build.

**A3 to A7's first part, and the chart layer (28 November 2026)**

Pull requests 202, 203, 225, 226, 227, 228 and 230 took the app from Now to
a paired, live app. `androidApp/AGENTS.md` lists what each step holds.

- **A3** pairing and live: Credential Manager passkeys with PRF, a Keystore
  approval key with a fingerprint per signature, an OkHttp WebSocket to FTW
  Cloud, the app's own camera for the QR, App Links for `/p` and `/a`.
- **A7, first part:** four tabs, Settings, the box update and FTW Cloud's
  terms.
- **The chart layer** in `:charts` (`ChartSurface`, `ScrubOverlay`,
  `TraceInk`, the timeline, price bars and the plan dial), with a debug
  gallery (`--es chartGallery on`). `:shared` and `:charts` build with the
  return-value checker as an error; `:app` cannot yet (seven dropped
  `runCatching` results).
- **A4** the car view and its commands. **A6** the plan: dial, lanes,
  strip, mode and control sheets. **A5** node views with one timeline each,
  History in Today, Week and Month, the savings, the price view and Price
  shown.
- **A10** FTW Energy is on
  [Google Play](https://play.google.com/store/apps/details?id=energy.ftw.app)
  as `energy.ftw.app`, December 2026. Play signs it with its own key;
  `app.ftw.energy`'s `assetlinks.json` names that key beside the test key
  (srcfl/ftw-webapp#170). When a box is newer than the app, pairing offers
  Update on Google Play, as the iPhone offers the App Store.
- Still to come: A7's access and assistants, A8 notifications (needs a
  Firebase project and an FCM sender in FTW Cloud; Fredrik chose to wait),
  A9 widgets and system surfaces.

Emulator figures (Android 17), a floor for the code and not a phone's:

| Check | Result |
|---|---|
| First live value through FTW Cloud, debug build | 0.9 to 1.05 s after the process starts; the cache paints at the first frame, about 550 ms |
| Frames, 99th percentile | Node timeline drag 22 ms, pinch 23 ms, plan dial 22 ms, price chart swipe 21 ms (release-like build) |
| Tap to "Sent" on Charge now | 8.5 ms |
| `./gradlew verify` | Green: 1,209 JVM tests after #228; #230 adds more |

Nothing has run on a phone: no real passkey with PRF, no camera on a real
QR, no frame times, no haptics. `androidApp/HANDOVER.md` lists the faults
found in the Swift.

**Not proven yet**

- Anything on a phone: frame times at 120 Hz, the Keystore without user
  authentication, the backup exclusion, cold start on real storage.
- For about half a second before the simulated stream runs, the status
  line reads as connecting, or as the cache with `NOT LIVE · AS OF`, with
  no `DEMO`. The iPhone does the same (`StatusLine.facts` takes a demo that
  is not streaming as connecting); both apps owe the fix together.

**Pinned versions** (newest stable on 12 November 2026, in
`androidApp/gradle/libs.versions.toml`)

| What | Version | Source |
|---|---|---|
| Android Gradle Plugin | 9.5.1 | developer.android.com/build/releases/gradle-plugin |
| Gradle | 9.9.1 | gradle.org/releases |
| Kotlin | 2.4.21 | kotlinlang.org/docs/releases.html |
| Compose BOM | 2026.09.00 (Compose 1.12.1) | developer.android.com/develop/ui/compose/bom/bom-mapping |
| Material 3 | 1.4.0, from the BOM | developer.android.com/jetpack/androidx/versions |
| activity-compose | 1.13.0 | the same |
| lifecycle | 2.11.0 | the same |
| benchmark | 1.5.0 | the same |
| baselineprofile plugin | 1.5.0 | the same |
| profileinstaller | 1.4.1 | the same |
| androidx.test runner | 1.7.0 | the same |
| kotlinx-serialization-json | 1.13.0; `:shared` reads JSON with its JsonElement, without the compiler plugin | github.com/Kotlin/kotlinx.serialization/releases |
| kotlinx-coroutines | 1.11.0 (core and test) | github.com/Kotlin/kotlinx.coroutines/releases |
| CameraX | 1.7.0 (camera2, lifecycle, view), the pairing QR through the app's own camera | developer.android.com/jetpack/androidx/releases/camera |
| ZXing core | 3.5.4, the pairing QR in a camera frame or a picture | repo1.maven.org/maven2/com/google/zxing/core |

`compileSdk` is 37, the highest AGP 9.5 supports; `targetSdk` is 36.

## Tests

iPhone, on a Mac with Xcode 27:

```bash
cd appleApp/FTWKit && swift test
```

Android, JDK 21:

```bash
cd androidApp && ./gradlew verify
```

`verify` runs every JVM unit test, Android lint on `:app` and `:charts`,
a debug build of `:app`, and builds the device check. The pure modules test
on the Mac in seconds, with no emulator. The wire's crypto also runs on a
device, with one emulator or phone attached:

```bash
cd androidApp && ./gradlew :devicecheck:connectedDebugAndroidTest
```

## Native apps

iPhone: open `appleApp/FTW.xcodeproj` in Xcode 27 and run the FTW scheme on
a simulator. The demo on the pairing screen runs without a box, a passkey or
a network; `-FTWDemo YES` opens it at launch in a debug build. From the
command line:

```bash
cd appleApp
xcodebuild build -project FTW.xcodeproj -scheme FTW -destination 'generic/platform=iOS Simulator'
```

Simulator builds sign ad hoc (`FTW.xcconfig`), so the App Group entitlement
travels with the app and its widget.

### Android: build, test and run

**Install** on a clean Mac (Linux and Windows work the same way):

1. Android Studio, the current stable release. It brings the SDK manager
   and the emulator.
2. JDK 21. Android Studio's own JDK works; on the command line set
   `JAVA_HOME`, for example to
   `$(brew --prefix openjdk@21)/libexec/openjdk.jdk/Contents/Home`.
3. In the SDK manager: Android SDK Platform 37, Build-Tools 36.0.0,
   Platform-Tools, the Emulator, and one system image of Android 13 or
   newer (arm64 on Apple silicon). Set `ANDROID_HOME` to the SDK folder, or
   let Android Studio write `androidApp/local.properties`.

**Open** `androidApp/` in Android Studio (File › Open, then the
`androidApp` folder, not the repository root). Gradle syncs with the
pinned wrapper; the first sync fetches Gradle and the libraries from
Google's Maven and Maven Central.

**Check** before every handoff:

```bash
cd androidApp
./gradlew verify
```

**Run on an emulator.** Create a device in Device Manager (a Pixel,
Android 13 or newer) and press Run, or from the command line, with a device
already running:

```bash
./gradlew :app:installDebug
adb shell am start -n energy.ftw.app/.MainActivity
```

To start a device from the command line, use
`"$ANDROID_HOME/emulator/emulator" -avd <name> &` (not run for this README;
Device Manager was used). With more than one device attached, set
`ANDROID_SERIAL=<serial>` for Gradle and pass `adb -s <serial>`.

**Launch extras.** The app reads these intent extras, the twins of the
iPhone's launch arguments, for screenshots, recordings and benchmarks:

| Extra | Values | Default |
|---|---|---|
| `demo` | `true`: the simulated home opens (`-FTWDemo YES`) | off: the home paired on this phone, or pairing |
| `appearance` | `dark`, `light`, `system` | `dark`, as the app opens |
| `language` | `en`, `sv` | the phone's language |
| `demoCache` | `true`: the demo keeps its sealed cache like a paired home, so the next cold start paints it first (`-FTWDemoCache YES`) | off: the demo writes nothing |
| `demoQuiet` | seconds: the simulated box goes quiet for that long, then streams as long, in turn, so live ends, the ring cools and lights again (`-FTWDemoQuiet 8`) | off |
| `tab` | the tab or screen a home opens on: `plan`, `history`, `home`, `version`, `car`, `cars`, `price`, `savings` (`-FTWTab`) | Now |
| `about` | a page under Settings: `about`, `remove`, `statistics`, `cloud-terms` or a license file (`-FTWAbout`) | off |
| `openVersion` | `true`: the version page opens once the home is up | off |
| `demoUpdate`, `demoCar`, `demoCars` | the simulated updater (`fails`, `docker`), the car situation (`charging`, `unplugged`), the box's cars (`two`, `away`, `asking`, `old`) | one car, no update |
| `sheet`, `planStyle` | `control` opens the control sheet; `dial` or `lanes` sets the plan's look | off |
| `node`, `enlarge` | a node's view over Now (`battery`, `solar`, `car`, ...); `true` opens its chart on the whole screen | off |
| `timelineHours`, `timelineBackHours` | a node's timeline width in hours, and how many hours back it ends | today |
| `historySpan`, `monthsBack`, `savingsPeriod` | History's `today`, `week` or `month`, months back, and the savings' `day`, `week` or `month` | today |
| `demoGap`, `demoHistory` | the box holds a history tile back for 2 s; `empty`, `unavailable` or `waiting` | off |
| `demoHomeUnknown` | the share of each day the simulated box knew the home's use, 0 to 1 (`-FTWDemoHomeUnknown 0.62`) | 1 |
| `chartGallery` | debug build only: `on`, `slot`, `span` or `auto` opens the chart gallery | off |

```bash
adb shell am start -S -n energy.ftw.app/.MainActivity \
  --es appearance light --es language sv --ez demo true --ez demoCache true --ei demoQuiet 8
```

The extras are read once per process. None points the app at a server or
a key, so they work in the release build, where Android is measured; on
iPhone the same arguments exist in a Debug build alone.

**Run on a phone.** Turn on Developer options and USB debugging on the
phone, connect it and accept the key prompt. `adb devices` should list it.
Then press Run in Android Studio, or run `./gradlew :app:installDebug`.
The release build is closer to what users get: `./gradlew :app:installRelease`.
It is never signed with the debug key: it needs `FTW_ANDROID_KEYSTORE`,
`FTW_ANDROID_KEYSTORE_PASSWORD` and `FTW_ANDROID_KEY_ALIAS`, which
`androidApp/scripts/release.sh` sets, and fails without them
(`-Pftw.allowUnsignedRelease=true` builds it unsigned). A debug build is
signed with this Mac's debug key, so it cannot make passkeys or open the
app's links (a debug build takes
`-Pftw.fakePasskey=true` to pair on an emulator; `-Pftw.releaseLike=true`
makes it non-debuggable and minified to measure frames); only a build signed with the test key
can, the key `https://app.ftw.energy/.well-known/assetlinks.json` names.

**Build a test APK for others** with
`androidApp/scripts/release.sh <version> <folder> [ref]`, for example
`androidApp/scripts/release.sh 0.3.0 ~/builds`. Community builds so far:
0.3.0 (versionCode 263320619, from `df7c61bc`) and 0.4.0 (263320903, from
`7fb66af1`), shared by Fredrik in Discord. It needs a clean checkout
at the ref (origin/main unless given), the test key in
`~/.ftw/android/ftw-android-test.p12` and its password in the login
Keychain (service `ftw-android-test-signing`). It sets `versionCode` from
the UTC year, day of the year, hour and minute, signs with the test key, refuses an APK whose
certificate `assetlinks.json` does not name, and prints the APK's size and
SHA-256.

**Install a test build.** You get a file such as
`ftw-android-0.3.0-263321415.apk`. With the phone on USB debugging, run:

```bash
adb install -r ftw-android-0.3.0-263321415.apk
```

Or copy the file to the phone, open it, and let Android install apps from
the app that opened it.

The build opens on pairing. Pair it with your box from its dashboard
(Settings → FTW app), or choose Try the live demo: the iPhone's demo box,
run in the app, speaking the real protocol to the app's own session, with
no box and no network. In the demo, look at:

- the ring: does the light run smooth, with no stutter? Start it with
  `--ei demoQuiet 8` to see live end and come back every 8 seconds.
- the cache: start it twice with `--ez demoCache true`, leaving the
  first run on screen for 15 seconds or sending it home; the second cold
  start shows the last readings at once, dated, before the box answers.
- the figures: do they roll from one value to the next, with no jumps?
- a large font size (Settings › Display › Font size): does the screen
  still hold together?
- light and dark: the app opens dark. Settings > Appearance picks Light or
  Match the phone; from the computer,
  `adb shell am start -S -n energy.ftw.app/.MainActivity --es appearance light`.

Each build is signed with a key. If the FTW app on the phone came from
another key, Android refuses the new one: uninstall the old app first.

**Measure** with one device or emulator connected (`ANDROID_SERIAL` picks
one). On an emulator, the first command needs the `suppressErrors` argument;
without it the benchmark refuses to run:

```bash
./gradlew :benchmark:connectedBenchmarkReleaseAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.suppressErrors=EMULATOR
./gradlew :app:generateBaselineProfile \
  -Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.suppressErrors=EMULATOR
```

The first command runs the benchmarks; add
`-Pandroid.testInstrumentationRunnerArguments.class=energy.ftw.benchmark.StartupBenchmark`
(or `NowFrameBenchmark`) to run one class alone. `StartupBenchmark`
measures cold start with and without the Baseline Profile, and from the
demo's cache (`coldStartFromCache`), 10 iterations each; the app reports
itself fully drawn at its first content, so time to full display is the
time to the cached or live home. `NowFrameBenchmark` measures ten seconds of Now with the ring running
(`FrameTimingMetric`). Both write their figures to
`benchmark/build/outputs/connected_android_test_additional_output/benchmarkRelease/connected/<device>/energy.ftw.benchmark-benchmarkData.json`.
The second command writes the Baseline Profile and Startup Profile under
`androidApp/app/src/release/generated/baselineProfiles/`; commit them.
`./gradlew tasks` lists it under "Baseline profile tasks". An emulator's
figure is a floor for the code, not a phone's figure.

## Layout

| Path | What |
|---|---|
| `appleApp/FTWKit/Sources/FTWKit` | Swift: identity, crypto, protocol, Cloud tunnel, session, screen state. The app alone links it. |
| `appleApp/FTWKit/Sources/FTWShared` | `Sendable` values for the app and its extensions: the App Group cache and the price and freshness formatters |
| `appleApp/FTWKit/Sources/FTWDemo` | The simulated box, for the demo, App Review and previews |
| `appleApp/FTW/` | SwiftUI for iPhone, Keychain, passkeys, camera |
| `appleApp/FTWWidgets/` | WidgetKit extension. Reads the cache; no key, no relay. |
| `appleApp/FTW.xcconfig` | Settings app and widget share: the App Group, versions, signing |
| `androidApp/` | The Android app's own Gradle root: wrapper, `settings.gradle.kts`, `gradle/libs.versions.toml` |
| `androidApp/wire`, `shared`, `kit`, `demo` | Pure Kotlin on the JVM, twins of FTWWire, FTWShared, FTWKit and FTWDemo. `:shared` stands alone, `:wire` uses `:shared`, `:kit` uses both, `:demo` uses `:kit` |
| `androidApp/charts` | Compose: palette, type and chart drawing, twin of FTWCharts. No module uses it but `:app` |
| `androidApp/app` | The Android app, `energy.ftw.app`: Now in `now/`, the Keystore store in `platform/`, the app model's owner in `MainActivity.kt`. Uses `:kit`, `:demo` and `:charts` |
| `androidApp/benchmark` | Cold start and Now's frames (Macrobenchmark), and the Baseline Profile generator |
| `androidApp/devicecheck` | `:wire`'s and `:shared`'s known answers and shared vectors, run on a device |
| `protocol/registry.yaml` | Names shared with the box |

The Xcode project uses folders that Xcode keeps in step with the disk. A new
file under `FTW/`, `FTWWidgets/` or a package target needs no change to
`project.pbxproj`; only a new target does.

## Licence

AGPL-3.0-only with the Energyplan combination permission and an app store
distribution permission. See [LICENSE](LICENSE), [LICENSING.md](LICENSING.md)
and [NOTICE](NOTICE). Earlier versions retain their earlier grants. The names FTW
and Sourceful and their logos are not part of the license: a fork that ships
to others uses its own name and icon.
