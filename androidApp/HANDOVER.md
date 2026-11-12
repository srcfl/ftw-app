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
  approvals, offers), the carriers and the session, and the logic under
  the Now screen. About 17,400 lines of Kotlin, 11,000 lines of
  tests, 401 tests.
- **One screen:** Now, with the ring of light, on a scripted demo home.
- **Nothing has run on a real phone.** You are the first. Everything
  below marked "emulator" is a floor for the code, not a phone's figure.
- **It is on `main`.** Fredrik had the five stacked pull requests merged as
  one change, #189, on 12 November 2026.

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
- A ready build is `ftw-android-0.1.0-ring-demo.apk` (1.76 MB, no
  permissions, no network), which Fredrik has. It is the Now screen before
  the carriers and the session were added; the screen is the same.

## What I would like from the Pixel first

The emulator cannot answer these. Each one is a question the next steps
rest on.

1. **Is the ring smooth?** At 120 Hz, in the dark (two blurred glow
   passes) and in the light. Do the figures roll without a jump? Does the
   ring fade and come back cleanly when the demo goes silent (second 52 to
   59 of each 64-second loop)?
2. **The frame benchmark and cold start, from the phone:**
   `./gradlew :benchmark:connectedBenchmarkReleaseAndroidTest`. On the
   emulator the frame figures were dominated by its GPU (P50 5.7 ms, P99
   58 ms), and cold start to the running ring was between 140 and
   290 ms. The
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
| `:kit` | `FTWKit` | Identity, vault, stores, approvals, offers, carriers, session, the flow maths, `NowFlow`, the status line. Uses both. |
| `:demo` | `FTWDemo` | Empty. The simulated box goes here. |
| `:charts` | `FTWCharts` | Palette, type, theme. |
| `:app` | `FTW` | Now (`now/`), the scripted demo home (`demo/`), launch extras. |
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
  The four reviews so far found no blocker. What they found is fixed, and
  each fix in code has a test.
- **Where a type is not ported yet, a stand-in holds its place,** named
  after the Swift type and marked: `kit/.../state/StandIns.kt` and
  `kit/.../StandIns.kt`. Replace a stand-in with the real port; never grow
  one.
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

- **A2, the rest.** Port the site model (`State/SiteModel.swift`,
  1,600 lines), the models Now reads (`ModeModel`, `ControlCheck`,
  `LoadpointsModel`, `SourcesModel`, `HomeCache`) and then the simulated
  box (`FTWDemo`, 2,900 lines). The simulated box speaks the real protocol
  through a loopback carrier, so it replaces the scripted demo home
  (`energy.ftw.app.demo`, written to be deleted in one go) and exercises
  the session for real. A session Fredrik started on 12 November is
  porting this on branch `android-a2-models`; look for its pull request
  before you begin on the same files.
- **A3, pairing and live.** `:kit` already holds the logic behind narrow
  interfaces that `:app` must fill in: `PasskeyAuthenticator` (Credential
  Manager with PRF, RP ID `app.ftw.energy`), `SecureStore` (a Keystore
  key; `read` must throw when the store cannot answer), `HttpSend` (no
  redirects, a size cap, no proxy), `ApprovalSigner` (a Keystore P-256 key
  behind BiometricPrompt) and the socket (OkHttp WebSocket). Then the QR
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

## Working this way

Fredrik runs this work through coding agents and asks for the same from
whoever continues: state the problem and the scope, port with tests, and
show evidence. What worked here: one agent per port with a brief that
names the Swift files, the tests to port and what is out of scope; a
second, cheaper agent to review each port against the Swift; and no claim
without a command that was run. Every build and test ran on one Mac; no
hosted runner was used, and the repo's one workflow skips changes that
touch only `androidApp/`.
