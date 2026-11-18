# Android handover to h0bb3

12 November 2026. From Fredrik's Claude session, which planned and ran this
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
  lines of Kotlin and 17,700 lines of tests; 622 tests.
- **One screen:** Now, with the ring of light, on the simulated home: the
  iPhone's demo box, run in the app and spoken to through the real
  session.
- **Nothing has run on a real phone.** You are the first. Everything
  below marked "emulator" is a floor for the code, not a phone's figure.
- **A0 to the first half of A2 are on `main`.** Fredrik had the five
  stacked pull requests merged as one change, #189, on 12 November 2026.
  The rest of A2, the models and the simulated box, is a draft pull
  request on `android-a2-models`.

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
- The release build is signed with the debug key of the machine that built
  it. A build from another machine will not install over it; uninstall
  first.
- A ready build is `ftw-android-0.2.0-simulated-home.apk` (2.27 MB, no
  permissions, no network), which Fredrik has: Now on the simulated home.
  The older `ftw-android-0.1.0-ring-demo.apk` ran a scripted loop.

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
   README Status has the figures). The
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
| `:charts` | `FTWCharts` | Palette, type, theme. |
| `:app` | `FTW` | Now (`now/`), the app model's owner and lifecycle (`MainActivity.kt`), the Keystore store (`platform/`), `LaunchClock`, launch extras. |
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
  after the Swift type and marked. Two are left, in `kit/.../StandIns.kt`:
  `AboutWords` and `Grant`. Replace a stand-in with the real port; never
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
| Pairing, passkeys, the vault | Logic and vectors only | Everything on a device: no passkey has been made on Android |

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

The steps are in `androidApp/AGENTS.md`. Where they stand:

- **A2 is done** on `android-a2-models` (draft pull request; merge on
  Fredrik's word). Its description lists what each port left for a later
  step.
- **A3, pairing and live.** `:kit` already holds the logic behind narrow
  interfaces that `:app` must fill in: `PasskeyAuthenticator` (Credential
  Manager with PRF, RP ID `app.ftw.energy`), `HttpSend` (no redirects, a
  size cap, no proxy), `ApprovalSigner` (a Keystore P-256 key behind
  BiometricPrompt), the socket (OkHttp WebSocket) and the network watch
  behind `networkOnline()`. `SecureStore` is filled (`KeystoreStore`).
  `AppModel.connect()` already builds the real carrier stack. Then the QR
  scanner and the screens.
- **A4 to A10:** the car and commands; the timeline and charts; the plan;
  settings and access; notifications; widgets and the other system
  surfaces; release through Play.

Three things outside this repo block parts of that:

1. **Passkeys need `assetlinks.json` on `app.ftw.energy`** (repo
   `ftw-webapp`, which today serves only Apple's file). It must carry the
   SHA-256 fingerprint of the key that signs the build. No passkey can be
   made on Android until it is deployed, so A3 cannot be tested before
   then.
2. **Notifications need an FCM sender in FTW Cloud.** The registration
   carries an APNs token today (`go/protocol/cloudwire/push.go` in
   `srcfl/ftw`, then `srcfl/ftw-cloud`).
3. **The box's pairing page says "iPhone"** in its texts (`srcfl/ftw`,
   `web/settings/tabs/app.js`).

## Waiting on Fredrik

- **A signing key for test builds.** Today's builds use one Mac's debug
  key. Passkeys need a known fingerprint in `assetlinks.json`, so the
  team needs one development key that both this Mac and yours sign with,
  kept out of the repo.
- **Cleartext to the box on the home network.** The short pairing code is
  redeemed over plain HTTP on a private address. Android blocks cleartext
  by default and its network security config cannot name private address
  ranges, so the app would have to allow cleartext and rely on the guard
  in `LocalPairing`. That is a decision, not a detail.
- **The mono typeface.** Apple's fonts may not ship. The mono layer uses
  the system's monospace for now, named in one place in `:charts`.
- **Notifications through Google**, and the Play and Firebase accounts.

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

The A2 ports found more that holds on both sides, ported as the Swift has
it unless the line says otherwise:

- `SealedFiles.write` does not wait for writes queued by `writeLater`, so
  an older snapshot or home file can land after the newer one written as
  the app leaves the screen, and after `leave()` clears the files.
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
