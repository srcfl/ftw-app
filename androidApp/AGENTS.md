# FTW for Android — project guide

Read [the base](../AGENTS.md) first: it holds what is true of both apps,
and its section "One product, two native apps" says where Android may
differ from the iPhone. This file holds what is true of the Android app
alone.

## Current scope

**Android (`androidApp/`).** Fredrik, 11 November 2026: a native Android
app with the iPhone's bar (very fast, truly native), built from scratch.
The August prototype carries no weight and left `main` on 12 November
2026. Native Kotlin and Jetpack Compose: no code shared with the iPhone, no
Compose Multiplatform, no Flutter. Android 13 (API 33) is the minimum.

The modules carry the iPhone's names, so a file finds its twin:

| iPhone | Android | Kind |
|---|---|---|
| `FTWWire` | `:wire` | Pure Kotlin, JVM |
| `FTWShared` | `:shared` | Pure Kotlin, JVM |
| `FTWKit` | `:kit` | Pure Kotlin, JVM |
| `FTWDemo` | `:demo` | Pure Kotlin, JVM |
| `FTWCharts` | `:charts` | Android library, Compose |
| `FTW`, `FTWWidgets`, `FTWNotify` | `:app` | The app |
| – | `:benchmark` | Macrobenchmark and Baseline Profile |

The work runs in eleven steps, each with its own evidence. The plan with the
detail lives with Fredrik (`design/android/android-plan-2026-11-11.md` in
the FTW-stack workspace, in Swedish).

- **A0 Base.** The project, pinned versions, an empty dark app, one
  `verify` command, a cold-start benchmark. Done.
- **A1 The wire.** `:wire` and the identity, proven by the shared vector
  files and the contract test. Done.
- **A2 First light.** `:demo`, the core of the site model, the sealed
  cache, the palette and Now with the ring, driven by the demo box. Done.
- **A3 Pairing and live.** QR, passkey with PRF, the vault, WebSocket
  through FTW Cloud, background and return. Done (#202, #225).
- **A4 The car and commands.** Done (#227).
- **A5 The timeline.** Chart geometry and drawing, node views, history,
  the price view and Price shown. Done (#226 the chart layer, #230).
- **A6 The plan.** The dial, the lanes, the strip, the mode sheet. Done
  (#228).
- **A7 Settings and access.** The four tabs, Settings, the box update and
  FTW Cloud's terms are done (#203). Access and assistants are to come.
- **A8 Notifications** through Firebase Cloud Messaging. Waits for a
  Firebase project and an FCM sender in FTW Cloud; Fredrik chose to wait.
- **A9 The surfaces.** Widgets, a quick settings tile, Live Update,
  shortcuts.
- **A10 Release** through Play.

A0 delivered seven modules, an empty app that opens dark on the ground
`#05080F`, R8 and resource shrinking on the release build, a cold-start
benchmark, a Baseline Profile and Startup Profile generator, and
`./gradlew verify` green. The release build is signed with the test key
when the environment names it (`scripts/release.sh`), else with the debug
key; Play's key comes with A10. A0's first cold-start figure and first generated profiles came
from an emulator; A2 made the profiles again from the app with Now in it.
README Status has the figures; a phone's figure is still open. Do not start a step
before the one before it has its evidence. Wear OS and QUIC come later, as
their own decisions.

A1 delivered the wire in `:wire` (Noise IK, the transport, CBOR, frames,
the app protocol's messages, `Contract`, cars, history and FTW Cloud's
wire), the push check and prices in `:shared`, and the identity, stores
and approvals in `:kit`. The shared vector files, the contract test and
`:devicecheck` on Android 13 prove them.

A2 delivered the home's models in `:kit` (`SiteModel`, `HomeCache`,
`ModeModel`, `ControlCheck`, `SourcesModel`, `LoadpointsModel`, the models
of `NowModels.swift`, `AppModel` with `HomeModels`, and the format layer
they read), the whole simulated box in `:demo`, and Now in `:app`
(`energy.ftw.app.now`): the title, the status line and the ring. The app
model starts the simulated box through a loopback carrier, as the iPhone's
demo does, so the demo runs the real session; the scripted demo home is
gone. The demo keeps its sealed cache only when asked (`demoCache`), as on
iPhone, and then a cold start paints it first.

How the app owns the models: one `AppModel` per process (`AppProcess`),
on a `LiveScheduler` and the main scope. The iPhone's scene phase is the
app's, not a window's, so `AppPhase` counts started activities: resumed is
`setVisible(true)`, paused is `glance()`, and only the last stop that is
not a rotation is `setVisible(false)` and `suspend()`. Now activates the
prices and the mode, the status line the control check, and the root the
chargers, as the iPhone's views do. `KeystoreStore` is the `SecureStore`:
one file per key under `noBackupFilesDir`, each sealed with AES-GCM under
a Keystore key with no user authentication, so a cold start reads before
any prompt; absent and unreadable stay apart, as the contract asks.
`LaunchClock` marks the first frame and the first content and reports the
app fully drawn at the first content, so Macrobenchmark's time to full
display is the time to the home.

A3 delivered the pairing screen (`PairView`), the links and the signed
test build. The QR is read by the app's own camera, as on iPhone
(coordinator, 28 November 2026: FTW keeps data local, so no scanner that
reports its use): CameraX's preview and frames in `platform/QRScanner.kt`,
and the frames' brightness read by `PairingImage` in `:kit` (ZXing), the
same reader that reads a picture of the QR. The camera is asked for only
when someone chooses to scan; a refusal names the picture, the pasted link
and the short code, which need no camera.

A model's work runs to its end whatever happens to its caller
(`runToEnd` in `state/BoxAPI.kt`): a command, its wait and a shared read
run in the owner's scope, as Swift's unstructured `Task`s do, so a screen
that closes mid-command cannot leave a model waiting forever.

The ring follows the rules in [Feel and speed](../AGENTS.md#feel-and-speed)
in the base. How it runs on Android:

- One Canvas (`FlowRing`) draws the tracks, two blurred glow layers for the
  whole ring and the cores. `RingPainter` steps one `Flow.RingMotion` per
  arc with `advance`, which keeps no frame, and reuses its paint, arrays and
  path; each soft stroke's `SweepGradient` is the one object a frame makes.
- A frame clock (`withFrameNanos`) writes one state that only the draw
  phase reads: a frame redraws the Canvas and recomposes nothing. A
  reading recomposes Now once. `Flow.ringRuns` and `Flow.ringFrameMs` hold
  when the light runs and the 20 frames a second under Battery Saver.
- Figures roll digit by digit (`RollingText`) on `Theme.spring`. The flow's
  text grows to 1.35 times and the bar's to 1.25, then holds, as the
  iPhone caps them; Now has no row layout for the largest sizes yet.
- Launch extras mirror the iPhone's arguments; the list is below. They
  point the app at no server and no key, so they work in the release
  build, where Android is measured.

A3 to A7's first part, 28 November 2026 (#202, #203, #225):

- **Pairing.** `PairView` offers the iPhone's ways in: scan, a picture, a
  pasted link, the short code, the live demo. `Passkeys` uses Credential
  Manager with PRF. `ApprovalKeychain` keeps one Keystore P-256 key per
  home, in StrongBox when the phone has one, and asks for a fingerprint on
  every signature, so a first grant asks twice where the iPhone asks once.
  `OkHttpWebSocket` carries FTW Cloud's session. `LocalPairing` sends the
  short code over plain HTTP only after it resolves the host and finds
  every address private, link-local or loopback; the app allows cleartext
  and that check is the guard.
- **Links.** App Links for `https://app.ftw.energy/p` and `/a`. A pairing
  link opens an offer; an assistant's link says assistants come later.
- **Ages on a clock that never steps.** `Scheduler.monoMs` (`elapsedRealtime`
  in the app) times a reading's age and the stream's quiet. The wall clock
  dates things only where the protocol needs it.
- **Tabs and Settings.** Now, Plan, History and Settings in one Material 3
  bar, each tab with its own back stack (Navigation 3). Settings holds the
  homes, the box update, FTW Cloud's terms and About.

A4, the car (#227): `CarsModel`, the car view, Charge now and its speed,
Only spare solar, the goal editor, Settings > Cars.

A5, the timeline (#226, #230): one timeline per node, History in Today,
Week and Month, the savings, the price view and Settings > Price shown.

A6, the plan (#228): `PlanModel`, the dial, the lanes, the strip on Now
and Plan, the mode sheet and the control sheet with the journal.

## Builds for testers

`androidApp/scripts/release.sh <version> <folder> [ref]` builds a signed
APK from a clean checkout at `ref` (`origin/main` by default). It signs
with the test key that `https://app.ftw.energy/.well-known/assetlinks.json`
names, refuses an APK with another certificate and prints the size and
SHA-256. The key's password lives only in this Mac's Keychain. `versionCode`
is the UTC year, day of the year, hour and minute.

Only that key makes passkeys and opens the app's links. A build from any
other key, a debug build included, does neither.

Community builds so far, shared by Fredrik in Discord:

| Version | versionCode | From |
|---|---|---|
| 0.3.0 | 263320619 | `df7c61bc` |
| 0.4.0 | 263320903 | `7fb66af1` |

## Launch extras and build properties

Read once per process, from `LaunchOptions.kt`, as `adb shell am start
--es name value`. Each is optional.

| Extra | Does |
|---|---|
| `appearance`, `language` | The look (`dark`, `light`, `system`); `en` or `sv` |
| `demo` | Opens the simulated home |
| `demoCache` | The demo keeps its sealed cache |
| `demoQuiet` | The box goes quiet that many seconds in every twice as many |
| `demoUpdate` | What the simulated updater knows (`fails`, `docker`, ...) |
| `demoCar`, `demoCars` | The car situation; the box's cars (`two`, `away`, `asking`, `old`) |
| `demoGap` | The box holds a history tile back for 2 s |
| `demoHistory` | `empty`, `unavailable` or `waiting` |
| `demoResearch` | Research sharing: `sharing`, `asked`, `partner` or `old`; with none, the box asks |
| `demoHomeUnknown` | The share of each day the box knew the home's use, 0 to 1 (`0.62`) |
| `tab` | The tab or screen a home opens on (`plan`, `history`, `home`, `version`, `car`, `cars`, `price`, `savings`) |
| `about` | A page under Settings: `about`, `remove`, `statistics`, `cloud-terms` or a license file |
| `openVersion` | Opens the version page once the home is up |
| `sheet` | Opens a sheet (`control`) |
| `planStyle` | The plan's look, `dial` or `lanes` |
| `node` | A node's view over Now (`battery`, `solar`, ...; `car`) |
| `timelineHours`, `timelineBackHours` | A node's timeline width, and how far back it ends |
| `enlarge` | A node's chart opens on the whole screen |
| `historySpan`, `monthsBack` | History's span (`today`, `week`, `month`) and months back |
| `savingsPeriod` | `day`, `week` or `month` |
| `chartGallery` | Debug build only: the chart gallery (`on`, `slot`, `span`, `auto`) |

Build properties, for Gradle: `-Pftw.releaseLike=true` makes the debug
build non-debuggable and minified, to measure frames in the gallery.
`-Pftw.fakePasskey=true` (debug only, with `-Pftw.cloudUrl` and
`-Pftw.cloudKey`) swaps in a fixed passkey, so the emulator can pair with
no Google account. The release build holds neither.

## The chart layer

`:charts` is the one material every chart draws with. A screen calls:

- `ChartSurface` with a drawing (`PriceBarsDrawing`, `TimelineDrawing`,
  `HistoryDrawing`, `PlanDialFace`): one surface in its own layer that
  never sees the finger. An equal `ChartDrawing` skips.
- `ScrubOverlay` with a `ScrubTrack`: the finger, read in the draw phase
  only, over the surface.
- `TraceInk` for stroke passes and `LiveTraceSurface` for a live trace. A
  chart and a live trace each draw on their own layer. Only a live trace
  glows, and only in the dark.
- `ChartPath.toPath(density)`: paths are made once per value and size.
- `Modifier.chartPinchGuard()` in `:app`: with a second finger down, a
  scrolling page holds still.

Haptics, through the view: selection plays `SEGMENT_FREQUENT_TICK` and the
impact at a landmark plays `SEGMENT_TICK` on Android 14 and newer; Android
13 plays `CLOCK_TICK` and `CONTEXT_CLICK`. A selection tick comes at most
every 40 ms.

`:shared` and `:charts` build with the return-value checker as an error
(`-Xreturn-value-checker=check`). `:app` cannot take it yet: seven
`runCatching` results are dropped in `ApprovalKeychain.kt` and
`Passkeys.kt`.

## Evidence so far

Every figure comes from an emulator (Android 17 `FTW_Pixel`), a floor for
the code and not a phone's figure. Nothing has run on a phone yet.

- The first live value through FTW Cloud came 0.9 to 1.05 s after the
  process started, on a debug build.
- Frames at the 99th percentile: a drag on a node's timeline 22 ms, a
  pinch 23 ms, winding the plan dial 22 ms, a swipe across the price chart
  21 ms (release-like build).
- Tap to "Sent" on Charge now: 8.5 ms.

A phone's frame times, haptics, a real passkey with PRF and the camera
reading a real QR are still unproven.

## Known flaky test

`PriceHistoryTests.theDaysBehindArePaintedFromThePhoneOnTheNextLaunch`
fails now and then in a full `verify` and passes on a rerun. It is the
`SealedFiles` race in `HANDOVER.md`: a write queued by `writeLater` can
land after the next one.

## Feel and speed on Android

The rules in [Feel and speed](../AGENTS.md#feel-and-speed) hold on Android. This is their form there
(plan, 11 November 2026).

- **First frame from the cache.** No network wait and no spinner. While
  nothing is known, show the shape of the screen.
- **The handshake runs beside the first frame.** The box's handshake rides
  in FTW Cloud's first message, as on iPhone.
- **No timer loops.** The same `LiveAsk` and `ReadOrder`: a read is asked
  for by the data's age, and the box's stream drives Now.
- **A frame redraws what moved.** Read state in the draw phase where you
  can. Keep value types stable. A chart is one surface that never sees the
  finger, plus a small scrub layer.
- **Modern Kotlin.** Coroutines and Flow with structured concurrency. No
  RxJava, no LiveData, no XML views.
- **Nothing that costs start-up time.** No DI framework, no database, no
  reflection. Firebase and the camera start only when they are needed.
- **Every release build carries a Baseline Profile, a Startup Profile and
  R8.** `:benchmark` writes the profiles; commit what it writes.
- **Motion can be turned off.** "Remove animations" counts as Reduce
  Motion. Battery Saver drops the flow to 20 frames a second.
- **Android's own parts, FTW's look.** Material 3 components, the system's
  back gesture, edge to edge. No dynamic colour: colour means energy, so
  the wallpaper never tints the app. The app opens dark.

Targets, proposed until A2 measures the floor on a phone:

| Measure | Ceiling | Measured with |
|---|---|---|
| Cold start to cached content, Pixel | 400 ms | Macrobenchmark, `StartupTimingMetric` |
| The same, low-cost phone | 800 ms | The same |
| Tap to "Sent" | 100 ms | Own trace point, as on iPhone |
| Missed frames under the ring, scrub and pinch | None at the 99th percentile | `FrameTimingMetric` on a phone |
| Open to the first live value through FTW Cloud | Measure first | Own trace point |

**Evidence for feel work:** a screen recording from a real phone and the
Macrobenchmark figures. An emulator's figure is a floor for the code, never
a phone's figure.

## Shared vs UI

On Android, `androidApp/` splits the same way as the iPhone's
[Swift package](../appleApp/AGENTS.md#shared-vs-ui). `:wire`, `:shared`, `:kit`
and `:demo` are pure Kotlin on the JVM with no Android dependency, so their
tests run on the Mac in seconds. They depend on each other as the Swift
modules do: `:shared` stands alone, `:wire` uses `:shared`, `:kit` uses
both and passes them on (`api`), and `:demo` uses `:kit`. `:kit` reaches the platform
(socket, sealed storage, passkey, approval key, clock, network watch)
through narrow interfaces that `:app` fills in. `:charts` holds the
palette, the type and the chart drawing. `:app` owns the camera, the
passkey ceremony, the Keystore and every pixel. The same rule: if a
sentence or a rule can be tested, it belongs in a pure module with a test.

**How a `:kit` model is watched, and where it runs** (12 November 2026).
A model holds its state in Compose snapshot state, as an iPhone model is
`@Observable`: `by mutableStateOf(…)` with a private setter, and a
computed property as a plain getter. Compose then redraws what read the
property that moved, in the draw phase too, with no Flow per field. `:kit`
takes the Compose runtime alone (no compiler plugin), and its JVM tests
read and write the state directly (`ObservationTests`). A model lives on
one thread, as `@MainActor` has it: `:kit` never names `Dispatchers.Main`.
Its owner passes the `CoroutineScope` (the app its main scope, a test the
`runTest` scope); Swift's `async` is `suspend`, and `Task { }` is a launch
in that scope. Time comes only from the `Scheduler` (`LiveScheduler` in
the app, `ManualScheduler` in tests). The wall clock (`nowMs`) dates
things; how long ago something happened is measured on `monoMs`, which
never steps (`elapsedRealtime` in the app), since a phone sets its wall
clock from the network while Now streams. A value one model hands another
(`SessionState`, `CloudTileStore`) is immutable and replaced whole.

```kotlin
class ModeModel(private val site: SiteModel, scope: CoroutineScope) {
    var actual: String? by mutableStateOf(null)
        private set
    val isPlanner: Boolean get() = actual?.startsWith("planner_") == true
    var looking by mutableStateOf(false)

    private val prefs = LiveAsk(site, scope, ReadOrder.PREFS, ttlMs = 5 * 60_000.0,
        want = { if (looking) "prefs" else null },
        ask = { actual = site.callBox(ApiMethod.GET, "/api/planner/prefs")?.get("mode")?.string })
}
```

The socket is `WebSocketFactory`, which `:app` fills with OkHttp and
which must deliver every event on the main thread. iPhone races QUIC
against the WebSocket (`CloudSocketRace.swift`); Android dials the
WebSocket alone, and a race would be one more factory around two others.

## Crypto on Android

[Crypto](../AGENTS.md#crypto) in the base names the primitives and what
`:wire` uses for them.

`:shared` checks a push's P-256 signature the same way
(`energy.ftw.shared.crypto.P256`), since it cannot see `:wire`.
`:devicecheck` runs both modules' known answers and the shared vectors on
a device, since the two platforms name and refuse things differently.

The iPhone keeps every way to point the app elsewhere (another FTW Cloud
address or Noise key, other offer keys, another offer lookup) behind
`#if DEBUG`. Kotlin has no such switch, so on Android each of them is
marked `@DebugBuildOnly` (`energy.ftw.shared`), an opt-in the compiler
enforces as an error. Release code reaches the pinned values (`current`)
alone. `:app` opts in only from its `debug` source set, never from `main`
or `release`, and never with a value from outside the build, such as an
intent extra. Tests opt in freely.

## Tests on Android

[Tests](../AGENTS.md#tests) in the base say to build and test on this
machine, not on GitHub's hosted runners.

On Android the same holds: `./gradlew verify` in `androidApp/`, then the
change seen on the emulator or a phone. A change to `:wire`'s or `:shared`'s crypto also
runs `./gradlew :devicecheck:connectedDebugAndroidTest` on an Android 13
emulator or phone.
