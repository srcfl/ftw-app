# FTW for Android

Read [the base](../AGENTS.md) first; "One product, two apps" there says
where Android may differ from the iPhone. This file holds what is true of
the Android app alone.

## Current scope

Native Kotlin and Jetpack Compose, built from scratch with the iPhone's
bar (Fredrik, 11 Nov 2026): no code shared with the iPhone, no Compose
Multiplatform, no Flutter. Android 13 (API 33) is the minimum. Wear OS and
QUIC come later, as their own decisions. `:benchmark` (Macrobenchmark,
Baseline and Startup Profiles) is the one module with no iPhone twin.

The work runs in eleven steps, each with its own evidence. Do not start a
step before the one before it has its evidence. Fredrik holds the plan
(`design/android/android-plan-2026-11-11.md` in the FTW-stack workspace,
in Swedish); README's Android status has what each step proved.

| Step | State |
|---|---|
| A0 Base: project, pinned versions, `verify`, cold-start benchmark | Done |
| A1 The wire: `:wire` and the identity | Done |
| A2 First light: `:demo`, the site model, the sealed cache, the palette, Now with the ring | Done |
| A3 Pairing and live: QR, passkey with PRF, the vault, FTW Cloud | Done (#202, #225) |
| A4 The car and commands | Done (#227) |
| A5 The timeline: charts, node views, History, the price view | Done (#226, #230) |
| A6 The plan: the dial, the lanes, the strip, the mode sheet | Done (#228) |
| A7 Settings and access | Tabs, Settings, the box update and FTW Cloud's terms done (#203); access and assistants to come |
| A8 Notifications through Firebase Cloud Messaging | Waits for a Firebase project and an FCM sender in FTW Cloud; Fredrik chose to wait |
| A9 The surfaces: widgets, a quick settings tile, Live Update, shortcuts | To come |
| A10 Release through Play | Done: on Google Play, December 2026 |

## How the app runs

- **One `AppModel` per process** (`AppProcess`), on a `LiveScheduler` and
  the main scope. The iPhone's scene phase belongs to the app, not a
  window, so `AppPhase` counts started activities: resumed is
  `setVisible(true)`, paused is `glance()`, and only the last stop that is
  not a rotation is `setVisible(false)` and `suspend()`.
- **A model's work runs to its end** whatever happens to its caller
  (`runToEnd` in `state/BoxAPI.kt`). A command, its wait and a shared read
  run in the owner's scope, as Swift's unstructured `Task`s do, so a screen
  that closes mid-command cannot leave a model waiting forever.
- **`KeystoreStore` is the `SecureStore`:** one file per key under
  `noBackupFilesDir`, each sealed with AES-GCM under a Keystore key with
  no user authentication, so a cold start reads before any prompt. Absent
  and unreadable stay apart, as the contract asks.
- **The app's own camera reads the QR** (CameraX in `platform/QRScanner.kt`;
  `PairingImage` in `:kit` reads the frames with ZXing). No scanner that
  reports its use, since FTW keeps data local (coordinator, 28 Nov 2026).
  The camera is asked for only when someone chooses to scan; a refusal
  names the picture, the pasted link and the short code.
- **`LocalPairing`** sends the short code over plain HTTP only after it
  resolves the host and finds every address private, link-local or
  loopback. The app allows cleartext; that check is the guard.
- **Approvals** use one Keystore P-256 key per home (`ApprovalKeychain`),
  in StrongBox when the phone has one, and ask for a fingerprint on every
  signature, so a first grant asks twice where the iPhone asks once.
- **`LaunchClock`** reports the app fully drawn at the first content, so
  Macrobenchmark's time to full display is the time to the home.

## Feel and speed on Android

The base's [Feel and speed](../AGENTS.md#feel-and-speed) holds; this is its
form on Android.

- **Modern Kotlin.** Coroutines and Flow with structured concurrency. No
  RxJava, no LiveData, no XML views.
- **A frame redraws what moved.** Read state in the draw phase where you
  can, and keep value types stable. The ring's frame clock
  (`withFrameNanos`) writes one state that only the draw phase reads, so a
  frame redraws the Canvas and recomposes nothing.
- **Nothing that costs start-up time.** No DI framework, no database, no
  reflection. Firebase and the camera start only when they are needed.
- **Every release build carries a Baseline Profile, a Startup Profile and
  R8.** `:benchmark` writes the profiles; commit what it writes.
- **Motion can be turned off.** "Remove animations" counts as Reduce
  Motion. Battery Saver drops the flow to 20 frames a second.
- **Android's own parts, FTW's look.** Material 3 components, the system's
  back gesture, edge to edge. No dynamic colour: colour means energy, so
  the wallpaper never tints the app.

Targets, proposed until measured on a phone:

| Measure | Ceiling | Measured with |
|---|---|---|
| Cold start to cached content, Pixel | 400 ms | Macrobenchmark, `StartupTimingMetric` |
| The same, low-cost phone | 800 ms | The same |
| Tap to "Sent" | 100 ms | Own trace point, as on iPhone |
| Missed frames under the ring, scrub and pinch | None at the 99th percentile | `FrameTimingMetric` on a phone |
| Open to the first live value through FTW Cloud | Measure first | Own trace point |

**Evidence for feel work:** a screen recording from a real phone and the
Macrobenchmark figures. An emulator's figure is a floor for the code,
never a phone's figure.

## Shared vs UI

`androidApp/` splits as the iPhone's
[Swift package](../appleApp/AGENTS.md#shared-vs-ui) does. `:wire`,
`:shared`, `:kit` and `:demo` are pure Kotlin on the JVM with no Android
dependency, so their tests run on the Mac in seconds. They depend on each
other as the Swift modules do: `:shared` stands alone, `:wire` uses
`:shared`, `:kit` uses both and passes them on (`api`), and `:demo` uses
`:kit`. `:kit` reaches the platform (socket, sealed storage, passkey,
approval key, clock, network watch) through narrow interfaces that `:app`
fills in. `:charts` holds the palette, the type and the chart drawing.
`:app` owns the camera, the passkey ceremony, the Keystore and every pixel.

**How a `:kit` model is watched, and where it runs.** A model holds its
state in Compose snapshot state, as an iPhone model is `@Observable`:
`by mutableStateOf(…)` with a private setter, and a computed property as a
plain getter. Compose then redraws what read the property that moved, in
the draw phase too, with no Flow per field. `:kit` takes the Compose
runtime alone (no compiler plugin), and its JVM tests read and write the
state directly (`ObservationTests`). A model lives on one thread, as
`@MainActor` has it: `:kit` never names `Dispatchers.Main`. Its owner
passes the `CoroutineScope` (the app its main scope, a test the `runTest`
scope); Swift's `async` is `suspend`, and `Task { }` is a launch in that
scope. Time comes only from the `Scheduler` (`LiveScheduler` in the app,
`ManualScheduler` in tests). The wall clock (`nowMs`) dates things; how
long ago something happened is measured on `monoMs`, which never steps
(`elapsedRealtime` in the app), since a phone sets its wall clock from the
network while Now streams. A value one model hands another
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

The socket is `WebSocketFactory`, which `:app` fills with OkHttp and which
must deliver every event on the main thread. The iPhone races QUIC against
the WebSocket (`CloudSocketRace.swift`); Android dials the WebSocket alone,
and a race would be one more factory around two others.

## The chart layer

`:charts` is the one material every chart draws with. A screen calls:

- `ChartSurface` with a drawing (`PriceBarsDrawing`, `TimelineDrawing`,
  `HistoryDrawing`, `PlanDialFace`): one surface in its own layer that
  never sees the finger. An equal `ChartDrawing` skips.
- `ScrubOverlay` with a `ScrubTrack`: the finger, read in the draw phase
  only, over the surface.
- `TraceInk` for stroke passes and `LiveTraceSurface` for a live trace, each
  on its own layer. Only a live trace glows, and only in the dark.
- `ChartPath.toPath(density)`: paths are made once per value and size.
- `Modifier.chartPinchGuard()` in `:app`: with a second finger down, a
  scrolling page holds still.

Haptics go through `Haptics` (`:charts`) by meaning (`Haptic` in
`:shared`), as the iPhone's go through its twin, and through
`performHapticFeedback` alone, so the phone's touch feedback setting
holds. Selection plays `SEGMENT_FREQUENT_TICK` and a snap `SEGMENT_TICK`
on Android 14 and newer; Android 13 plays `CLOCK_TICK` and
`CONTEXT_CLICK`. A selection tick comes at most every 40 ms. Material's
switch and pull to refresh play nothing, so `Haptics` plays what the
iPhone's system controls play.

## Crypto on Android

The base's [Contracts](../AGENTS.md#contracts) name the primitives.

`:shared` checks a push's P-256 signature the same way
(`energy.ftw.shared.crypto.P256`), since it cannot see `:wire`.
`:devicecheck` runs both modules' known answers and the shared vectors on
a device, since the two platforms name and refuse things differently.

The iPhone keeps every way to point the app elsewhere (another FTW Cloud
address or Noise key, other offer keys, another offer lookup) behind
`#if DEBUG`. Kotlin has no such switch, so on Android each is marked
`@DebugBuildOnly` (`energy.ftw.shared`), an opt-in the compiler enforces
as an error. Release code reaches the pinned values (`current`) alone.
`:app` opts in only from its `debug` source set, never from `main` or
`release`, and never with a value from outside the build, such as an
intent extra. Tests opt in freely.

## Builds

- **Google Play.** The Deploy workflow builds an AAB with the upload key
  (`scripts/play-release.sh`) and releases it on production
  (`scripts/play-upload.py`), from the office Mac mini
  ([docs/deploy.md](../docs/deploy.md)).
- **Test builds.** `androidApp/scripts/release.sh <version> <folder> [ref]`
  builds a signed APK from a clean checkout at `ref` (`origin/main` by
  default). It signs with the test key that
  `https://app.ftw.energy/.well-known/assetlinks.json` names, refuses an
  APK with another certificate, and prints the size and SHA-256. The key's
  password lives only in this Mac's Keychain. Only that key makes passkeys
  and opens the app's links; a build from any other key, a debug build
  included, does neither. A build from Google Play carries Play's app
  signing key, which `assetlinks.json` names too (srcfl/ftw-webapp#170).
  A release build is never signed with the debug key: packaging it needs
  `FTW_ANDROID_KEYSTORE`, `FTW_ANDROID_KEYSTORE_PASSWORD` and
  `FTW_ANDROID_KEY_ALIAS` and fails without them (`checkReleaseSigning`).
  `-Pftw.allowUnsignedRelease=true` builds an unsigned release. Debug
  builds, tests, lint and `:benchmark` need no key; the benchmark variants
  are signed with the debug key and never shipped.
- **Launch extras** (`adb shell am start --es name value`) open the demo,
  a tab, a sheet or a state for screenshots and benchmarks. They are read
  once per process and listed in `LaunchOptions.kt`. None points the app at
  a server or a key, so they work in the release build, where Android is
  measured.
- **Build properties.** `-Pftw.releaseLike=true` makes the debug build
  non-debuggable and minified, to measure frames. `-Pftw.fakePasskey=true`
  (debug only, with `-Pftw.cloudUrl` and `-Pftw.cloudKey`) swaps in a fixed
  passkey, so the emulator can pair with no Google account. The release
  build holds neither.
- **Return values.** `:shared` and `:charts` build with
  `-Xreturn-value-checker=check` as an error. `:app` cannot yet: seven
  `runCatching` results are dropped in `ApprovalKeychain.kt` and
  `Passkeys.kt`.

## Tests on Android

`./gradlew verify` in `androidApp/`, then the change seen on the emulator
or a phone. `.github/workflows/android.yml` runs `./gradlew verify` on
Sourceful's office Mac mini (org runner `mac-mini-m4`, never GitHub's
machines) for each push to main and each pull request while the
repository is private, as `apple.yml` does for the iPhone; it signs
nothing and packages no release. A change to `:wire`'s or `:shared`'s crypto also runs
`./gradlew :devicecheck:connectedDebugAndroidTest` on an Android 13
emulator or phone.
