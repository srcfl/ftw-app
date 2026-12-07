# FTW native apps — project guide

Two native apps. iPhone: pure Swift in `appleApp/` (FTWKit, FTWShared,
FTWDemo, SwiftUI, a WidgetKit extension). Android: pure Kotlin and Jetpack
Compose in `androidApp/`, built from scratch since 12 November 2026.
Talks to an FTW box over an encrypted session; the box is the authority and
this app is a cached projection of it.

This file is the base for both apps. Read it first, then the guide of the
platform you touch before you change anything there:
[`appleApp/AGENTS.md`](appleApp/AGENTS.md) for the iPhone and Apple Watch,
[`androidApp/AGENTS.md`](androidApp/AGENTS.md) for Android.

## One product, two native apps

FTW is one product with two native apps. They differ where the platforms
differ, and nowhere else.

**The same on both:**

- The protocol and the names in `protocol/registry.yaml`.
- The bytes on the wire, held by the shared vector files that both test
  suites read in place.
- The identity model and the RP ID.
- The screens and what they are called.
- What each screen says, in Swedish and English.
- The look: [HannesB's drawing](#the-look) and the palette in
  `Theme.xcassets`.
- The rules of feel: the first frame from the cache, push and never poll,
  light means live, and a command that answers at once and shows no result
  the box has not confirmed.
- Every invariant.

**Where they may differ, and only there:**

- The system's own components and ways of moving between screens.
- Typefaces and symbols: Apple's may not ship on Android.
- The system surfaces: widgets, the Live Activity, Controls and Siri on
  iPhone; widgets, Live Update, a quick settings tile and shortcuts on
  Android.
- The watch: watchOS today, Wear OS later.
- Passkey providers.
- Transport extras: QUIC on iPhone; on Android, the WebSocket alone for now.
- The lowest OS version each app runs on.
- The haptics each platform offers.

A difference outside this list is a bug, or needs Fredrik's decision.

**Twins.** `FTWWire` ↔ `:wire`, `FTWShared` ↔ `:shared`, `FTWKit` ↔
`:kit`, `FTWDemo` ↔ `:demo`, `FTWCharts` ↔ `:charts`, and `FTW` with
`FTWWidgets` and `FTWNotify` ↔ `:app`. A Kotlin file takes the name of its
Swift twin and sits in the twin module. A rule lives in the type of the
same name on both sides. Tests keep their names.

**One source for what both read.** Neither app keeps its own copy of:

- `protocol/registry.yaml`.
- The vector files under `appleApp/FTWKit/Tests/*/Resources/`. Both test
  suites read them in place; never copy them.
- The palette in `appleApp/FTWCharts/Theme.xcassets`. An Android test reads
  it and holds `:charts` equal to it.

**Keeping in step.** A change to behaviour, words, look or protocol in one
app makes the same change in the other, in the same pull request or a
paired one, or says in its description what the other app still owes.
Until Android reaches the iPhone app, the iPhone app is the reference and
Android is ported from it. Raise a difference found while porting; do not
settle it quietly on one side. Report a fault found in the Swift while
porting for the iPhone app too. A decision Fredrik made for one app holds
for the other unless it says otherwise.

## Shared product direction

[FTW's vision](https://github.com/srcfl/ftw/blob/master/VISION.md) governs the native client.
Fredrik owns the direction and Sourceful develops it. External PRs are
welcome, preferably based on issues. Keep shared contracts public in Core.
Work is agentic first: state the problem,
scope and reproducible results. Code and short Markdown proposals follow
[CONTRIBUTING.md](CONTRIBUTING.md).

The full product aims for clear live command/outcome feedback, simple charging
and useful notifications. Those goals do not remove the current native release
gates in each platform's guide or claim features are present on either phone. Reuse Core's
contracts and authority as native scope expands.

## Current scope

Each app's scope and Fredrik's decisions for it are in its own guide:
[iPhone and Apple Watch](appleApp/AGENTS.md#current-scope),
[Android](androidApp/AGENTS.md#current-scope).

iPhone: persist vault, site and last readings on the phone. Cold start
paints the cache, then reconnects without a passkey. Android does the same
from A2 on. README Status lists what was proven and what is still open.

The wire protocol is in Core's public
[docs/protocol.md](https://github.com/srcfl/ftw/blob/master/docs/protocol.md);
the QR and the identity model are in
[ftw-webapp](https://github.com/srcfl/ftw-webapp) `docs/architecture.md`.
Read those before changing anything structural.

## Product principle

**Lean, snappy, just works.** Same constraint as the web app.

- Nothing blocks the first frame. Paint from cache, catch up.
- Few required choices. Hide transport setup; expose useful household goals
  and expert controls when their flows are implemented.
- Failures heal themselves. A dropped connection reconnects on its own.
  There is no reconnect button. A relay that is full (4429) says FTW is
  busy, not that something broke.
- Errors say what happens now, not what broke inside.
- Least code that does the whole job.

**Few words.** A screen shows facts. An explanation shows only when
something is off, or one tap away. A hint that says what the screen
already shows goes (xorath, 21 Nov 2026).

## Feel and speed

The API names here are the iPhone's. Each platform's form is in its own
guide: [Feel and speed on iPhone](appleApp/AGENTS.md#feel-and-speed-on-iphone),
[Feel and speed on Android](androidApp/AGENTS.md#feel-and-speed-on-android).

Fredrik's bar (12 Oct 2026): modern, very fast, truly native, smooth.

- **First frame from the cache.** No network wait and no spinner before
  it. While nothing is known, show the shape of the screen. The handshake
  runs beside the first frame, never ahead of it.
- **Push, never poll.** Lane 0 drives Now, and the box pushes its plan
  when it replans. Reads go by the data's age (`LiveAsk`) and wait their
  turn for the box's one API slot (`ReadOrder`). The one poll: the update
  status every 2 s while an update the owner started runs.
- **A pull forces.** Every screen of a home takes pull to refresh, and a
  pull asks every `LiveAsk` on screen again, however young its answer.
- **A command answers at once.** "Sent" in under 100 ms, then the box's
  receipt (`cmd.ack`), then its outcome (`cmd.result`). Show the intent at
  once; never show a result the box has not confirmed.
- **Redraw only what moved, and move it smoothly.** Numbers roll, data
  glides in, nothing jumps under a finger.
- **Respect the system.** Reduce Motion stops what runs, Low Power Mode
  slows it to 20 fps, and the largest text still works.
- **A wide window** (the iPhone app on an iPad on its side) puts Now's
  flow and plan side by side.

## The look

**HannesB's drawing is the source:**
[hannesb90/ftw-design](https://github.com/hannesb90/ftw-design), `main`.
The mockups in `design/*.dc.html` (their style, layout, motion and the
code that drives them) beat the prose in its `docs/`.
[docs/design-handover.md](docs/design-handover.md) says how to carry a
page over. Run the drawing with `python3 -m http.server 8000` in a
checkout of it and compare at 393 pt wide.

Fredrik, 6 Dec 2026: the design is good, and the project follows it. The
look decisions this file used to hold (Phosphor of 13 Oct 2026 and what
grew on it: the ring, the dial, the six TUI details, the colour rules)
are history, not rules. Where the drawing differs, the drawing wins.
Where it has no answer (light mode, the largest text, a state it does not
draw), do what fits the drawing, ask HannesB or Fredrik when in doubt,
and do not write a new rule here.

These hold whatever the drawing shows, since they are about the truth of
the data, not the look:

- **Light means live.** Only a reading the box confirms live (a live
  carrier and `srcState` live) moves or pulses. The cache and the past
  hold still. A plan may glow where the drawing draws a glow, and the
  battery pass under way moves as the drawing has it (the pass dot, the
  pill's breath), whether or not the battery runs at that moment (Fredrik,
  6 and 7 Dec 2026). An old, grey plan holds still.
- **A plan or forecast never looks measured.**
- **A gap stays a gap.** Data that is missing or on its way never shows
  as a value.
- **Sums count what the box recorded.** A total over the past adds only
  closed, recorded time, never live or forecast energy.
- **The sun comes from the box's forecast,** never from astronomy or the
  phone's place.

Colours live in one place: `appleApp/FTWCharts/Theme.xcassets`, named in
`FTWCharts/Palette.swift`, with Android's copy in `:charts` (`Palette.kt`)
held equal by a test. A new colour is a new role there, never a literal
in code. Text reads at 4.5:1 on its ground. The app opens dark, as the
drawing is; Settings' Appearance row offers Light, in the drawing's hues.

## Non-negotiable invariants

- **Never fake live.** Every reading carries its age.
- **Freshness is two fields.** `carrier` (tunnel, relay, cloud, cache,
  none) and `srcState` (live, lagging, stale, down, never) stay orthogonal.
- **The app expresses intent; the box decides.**
- **Positive watts flow into the site, negative out.** The UI never shows a
  raw minus sign.
- **Lane 0 frames are byte-identical in length.** A test enforces this.
  Over the relay they also keep a constant cadence. Through FTW Cloud the
  box sends each reading as it lands, and a beat once per subscribed
  period when nothing moves, so nothing may assume one frame a second.
- **The cache is a cache, never the original.**
- **The cache key is not PRF-wrapped.** Cold start paints before Face ID.
  A passkey gates enrollment and privileged commands, not reading:
  its PRF wraps the device key where the provider gives one, and a
  passkey with none, as in Bitwarden, still answers the ceremony
  (xorath, 29 Nov 2026).
- **Widgets read the App Group cache and nothing else.** No key from the
  Keychain, no relay stream. Every record carries `carrier`, `srcState` and
  the time it was read, and reads back as `cache`.
- **The session closes in the background.** iOS freezes the app anyway,
  and an open socket holds one of the relay's four streams per home.
- **Never hand-write a name shared with the box.** Scopes, capabilities,
  field ids come from `protocol/registry.yaml`, the same file as in
  srcfl/ftw and srcfl/ftw-webapp.

## Shared vs UI

Each platform's guide says how its code splits between pure, tested
modules and the pixels: [iPhone](appleApp/AGENTS.md#shared-vs-ui),
[Android](androidApp/AGENTS.md#shared-vs-ui).

## Crypto

Noise_IK_25519_ChaChaPoly_SHA256, Cacophony-tested, must stay byte-identical
to the TypeScript client and the Go box. Do not swap the primitives for a
library that has not passed `NoiseTests` (Swift) or the same vectors in
`:wire` (`NoiseTest`). FTWWire uses CryptoKit; `:wire` uses the platform's
JCA and no crypto library: the JDK in tests, Conscrypt on Android 13 and
newer. Android's other crypto rules are in
[Crypto on Android](androidApp/AGENTS.md#crypto-on-android).

## RP ID

`app.ftw.energy`. Subdomain, never the registrable domain. Changing it
strands every passkey.

## Tests

```bash
cd appleApp/FTWKit && swift test   # iPhone logic, on a Mac with Xcode 27
cd androidApp && ./gradlew verify  # Android: JVM tests, lint, debug build (JDK 21)
```

`ContractTests` reads `protocol/registry.yaml` and fails when `Contract.swift`
drifts from it. Update `Contract.swift` by hand, never with a name the
registry does not have. Review UI changes in the simulator or on a device;
reading the source is not enough.

**Build and test on this machine.** Fredrik, 28 October 2026: every build
and every test run belongs here, not on GitHub's hosted macOS runners.
They are slow and they are dear, and the laptop does the same work in a
fraction of the time. What that means before a merge is in each platform's
guide: [Tests on iPhone](appleApp/AGENTS.md#tests-on-iphone),
[Tests on Android](androidApp/AGENTS.md#tests-on-android).

Green before every handoff. New protocol code needs a vector, not only a
round-trip against itself.

## Source and licenses

The apps are AGPL-3.0-only with the two permissions in LICENSE (Fredrik
and the team, 7 December 2026, back from the client license of 10
November). Keep protocol contracts public in Core and copy its Apache-2.0
snapshots here. Retain third-party notices. Outside contributors sign
CLA.md once, with the comment it gives, so Sourceful can also offer the apps
on other terms. No check does this for you: look for the comment before an
outside pull request is merged. About FTW links the exact
source of each build: a release passes its commit as FTW_SOURCE_REVISION.
Never ship a build whose commit is not pushed.
