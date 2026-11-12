# FTW app

Your home's energy, on the phone.

Two native apps. The iPhone app is pure Swift in `appleApp/` and carries
pairing, passkeys, Noise, the relay and the session. The Android app is pure
Kotlin and Jetpack Compose in `androidApp/`, built from scratch since 12
November 2026; today it is an empty app on a new base. The box at home is
the record. This app is a cached projection of it. The cloud is blind.

Not a wrap of the [web app](https://github.com/srcfl/ftw-webapp). Same protocol,
same QR, same relay, same RP ID (`app.ftw.energy`).

## Product direction and contributions

Follow [FTW's shared vision](https://github.com/srcfl/ftw/blob/master/VISION.md) and
[roadmap](https://github.com/srcfl/ftw/blob/master/docs/roadmap.md). The target experience needs
few routine choices, honest live feedback and reliable daily charging.
The native status below is a dated record and its verification gates still
apply; the vision does not declare new native features shipped.

Sourceful develops this app in a private repository; see
[CONTRIBUTING.md](CONTRIBUTING.md) and [LICENSING.md](LICENSING.md). Bug
reports and ideas from users come through the
[FTW Discord](https://discord.gg/25xcBzQaux) or support@sourceful.energy.
Core and the Lua drivers take public contributions in their own repos.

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
   Android reaches the box from step A3 on.
                           |
                           v
                        FTW box
```

The Android modules carry the iPhone's names, so a file finds its twin,
and depend on each other as the Swift package's do: `:shared` stands
alone, `:wire` uses `:shared`, `:kit` uses both and passes them on.
`:demo` (FTWDemo) uses `:kit`, and `:benchmark` measures `:app`. The
Layout table below lists each module. Today the Android app shows Now,
fed by a scripted demo home.

Two taps: scan the QR on the box, Face ID / biometrics, the house.

The iPhone requires the Cloud home id from a v3 pairing QR or an earlier
box session. A saved home without it needs a new QR from an updated box.
Cloud loss leaves dated cached readings and retries the same Cloud route.
The relay carrier remains only in test fixtures; it is absent from FTWKit's
shipped sources.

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
| Cross-implementation vectors from the web app and the box | Noise, frames, rendezvous handles and the vault copy match |
| `ContractTests` against `protocol/registry.yaml` | Scopes, ops, capabilities, modes, errors, states and frozen field ids match |
| App and widget for the iOS Simulator, signed ad hoc | Builds; both carry the App Group entitlement |
| Demo in the iOS Simulator (iPhone 17, iOS 26.5) | Launches and streams |
| A picture of a pairing QR, picked from Photos in that simulator | Read and paired; the home then dials the relay |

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
  `applinks` (in ftw-webapp). Passkeys and the camera QR link need it.

Simulator builds sign ad hoc and need no Apple account.

**Not in M1 (do not start these next)**

Plan, History, Box admin, escrow and recovery, spoken box codes, macOS,
LAN, WebRTC, push and the store listing.

## Status: Android (2026-11-12)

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
- The release build runs R8 and shrinks resources. It is signed with the
  debug key until the release step (A10).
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

**A2, Now with the ring (12 November 2026, in progress)**

- Now in `:app`: the home's name, the mono status line, the ring with its
  four quarters, the corner labels and the home's use in the middle. The
  plan, the price, the totals, the fuse and the tabs come later.
- A scripted demo home feeds it: 64 seconds with a reading each second,
  shown as `● DEMO · SIMULATED HOME`, never as a real home. It goes
  silent from second 52 to 59, so live ends and the ring cools.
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

**Launch extras.** The app reads three intent extras, the twins of the
iPhone's launch arguments, for screenshots, recordings and benchmarks:

| Extra | Values | Default |
|---|---|---|
| `appearance` | `dark`, `light`, `system` | `dark`, as the app opens |
| `language` | `en`, `sv` | the phone's language |
| `demoAt` | the second of the demo's 64 s loop to open on | `0` |

```bash
adb shell am start -S -n energy.ftw.app/.MainActivity \
  --es appearance light --es language sv --ei demoAt 16
```

Second 16 has every arc live; the stream goes silent from 52 to 59, and
live ends at 54.

**Run on a phone.** Turn on Developer options and USB debugging on the
phone, connect it and accept the key prompt. `adb devices` should list it.
Then press Run in Android Studio, or run `./gradlew :app:installDebug`.
The release build is closer to what users get: `./gradlew :app:installRelease`.
It is signed with the debug key for now.

**Install a test build.** You get a file such as
`ftw-android-0.1.0-ring-demo.apk`. With the Pixel on USB debugging, run:

```bash
adb install -r ftw-android-0.1.0-ring-demo.apk
```

Or copy the file to the phone, open it, and let Android install apps from
the app that opened it.

The build shows Now for a scripted demo home: a 64-second loop of made-up
readings. It needs no box, no pairing and no network. Look at:

- the ring: does the light run smooth, with no stutter?
- the figures: do they roll from one value to the next, with no jumps?
- a large font size (Settings › Display › Font size): does the screen
  still hold together?
- light and dark: the app opens dark and has no switch yet. To see it
  light, start it from the computer:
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
measures cold start with and without the Baseline Profile, 10 iterations
each. `NowFrameBenchmark` measures ten seconds of Now with the ring running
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
| `androidApp/app` | The Android app, `energy.ftw.app`: Now in `now/`, the scripted demo home in `demo/`. Uses `:kit`, `:demo` and `:charts` |
| `androidApp/benchmark` | Cold start and Now's frames (Macrobenchmark), and the Baseline Profile generator |
| `androidApp/devicecheck` | `:wire`'s and `:shared`'s known answers and shared vectors, run on a device |
| `protocol/registry.yaml` | Names shared with the box |

The Xcode project uses folders that Xcode keeps in step with the disk. A new
file under `FTW/`, `FTWWidgets/` or a package target needs no change to
`project.pbxproj`; only a new target does.

## Licence

Sourceful FTW Client License for future builds. Earlier open versions retain
their licenses at https://github.com/srcfl/ftw-app-source-archive. See [LICENSE](LICENSE), [LICENSING.md](LICENSING.md)
and [NOTICE](NOTICE).
Earlier Apache-licensed versions retain their earlier grants.
