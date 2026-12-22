# FTW clients

Read webApp/AGENTS.md for the Svelte client. The iPhone app sets the reference
for tabs, wording, design and behaviour. Change all affected clients together
or record the remaining work and platform constraints in the PR. Keep one
copy of Core's contracts in protocol/. Run web checks from webApp/.

## Native clients

Two native apps, one product. iPhone and Apple Watch: Swift in
`appleApp/`. Android: Kotlin and Jetpack Compose in `androidApp/`. Both
talk to an FTW box over an encrypted session. The box is the record; the
app is a cached view of it.

This file holds what is true of both apps. Read it first, then the guide
of the platform you touch: [`appleApp/AGENTS.md`](appleApp/AGENTS.md) or
[`androidApp/AGENTS.md`](androidApp/AGENTS.md). README's Status sections
say what each app has proven and what is open.

Fredrik owns the direction
([FTW's vision](https://github.com/srcfl/ftw/blob/master/VISION.md)).
Sourceful develops the apps; outside pull requests are welcome, best
from an issue ([CONTRIBUTING.md](CONTRIBUTING.md)). The wire protocol is in Core's public
[docs/protocol.md](https://github.com/srcfl/ftw/blob/master/docs/protocol.md);
the QR and the identity model are in
[webApp/docs/architecture.md](webApp/docs/architecture.md).
Read those before you change anything structural.

## One product, two apps

The apps differ where the platforms differ, and nowhere else.

**The same on both:** the protocol and its names; the bytes on the wire;
the identity model and the RP ID; the screens, their names and their words
in Swedish and English; [the look](#the-look); the rules of
[feel](#feel-and-speed); every invariant.

**They may differ only in:**

- The system's own components and ways of moving between screens.
- Typefaces and symbols: Apple's may not ship on Android.
- The system surfaces: widgets, the Live Activity, Controls and Siri on
  iPhone; widgets, Live Update, a quick settings tile and shortcuts on
  Android.
- The watch: watchOS today, Wear OS later.
- Passkey providers.
- Transport extras: QUIC on iPhone; on Android, the WebSocket alone for now.
- The lowest OS version and the haptics each platform offers.

Any other difference is a bug, or needs Fredrik's decision.

**Twins.** `FTWWire` ↔ `:wire`, `FTWShared` ↔ `:shared`, `FTWKit` ↔
`:kit`, `FTWDemo` ↔ `:demo`, `FTWCharts` ↔ `:charts`, and `FTW` with
`FTWWidgets` and `FTWNotify` ↔ `:app`. A Kotlin file takes the name of its
Swift twin and sits in the twin module. A rule lives in the type of the
same name on both sides. Tests keep their names.

**One source.** Neither app keeps its own copy of `protocol/`, of the
vector files under `appleApp/FTWKit/Tests/*/Resources/` (both test suites
read them in place), or of the palette in
`appleApp/FTWCharts/Theme.xcassets`.

**Keeping in step.** A change to behaviour, words, look or protocol in one
app makes the same change in the other, in the same pull request or a
paired one, or says in its description what the other app still owes.
Until Android reaches the iPhone app, the iPhone app is the reference and
Android is ported from it. Raise a difference found while porting, and a
fault found in the Swift; do not settle either quietly on one side. A
decision Fredrik made for one app holds for the other unless it says
otherwise.

## Product principle

**Lean, snappy, just works.**

- Nothing blocks the first frame. Paint from cache, catch up.
- Few required choices. Hide transport setup; expose household goals and
  expert controls once their flows exist.
- Failures heal themselves. A dropped connection reconnects on its own;
  there is no reconnect button. A relay that is full (4429) says FTW is
  busy, not that something broke.
- Errors say what happens now, not what broke inside.
- Least code that does the whole job.
- **Few words.** A screen shows facts. An explanation shows only when
  something is off, or one tap away. A hint that says what the screen
  already shows goes (xorath, 21 Nov 2026).

## Feel and speed

Fredrik's bar (12 Oct 2026): modern, very fast, truly native, smooth. The
API names are the iPhone's; each platform guide has its own form.

- **First frame from the cache.** No network wait and no spinner before
  it. While nothing is known, show the shape of the screen. The handshake
  runs beside the first frame, never ahead of it.
- **Push, never poll.** Lane 0 drives Now, and the box pushes its plan
  when it replans. Reads go by the data's age (`LiveAsk`) and wait their
  turn for the box's one API slot (`ReadOrder`). The one poll: the update
  status every 2 s while an update the owner started runs.
- **A pull looks for updates.** Only Settings and the box's version page
  take pull to refresh, and the pull asks again however young the answer.
  A page that fits its screen holds still (Fredrik, 22 Dec 2026).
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

Fredrik, 6 Dec 2026: the project follows the drawing. Where it differs
from an older look rule or decision, the drawing wins. Where it has no
answer (light mode, the largest text, a state it does not draw), do what
fits the drawing, ask HannesB or Fredrik when in doubt, and do not write a
new rule here.

Two rules of Fredrik's (8 Dec 2026) hold over the drawing:

- **One screen, no scroll.** Home, Charging and Plan fit one screen on
  every phone the app runs on, the iPhone SE included, at the default
  text size. What does not fit goes behind one tap, in a sheet, and the
  sheet may scroll. Lists (History, Settings, a node's history) scroll as
  lists do. The largest text may bring the scroll back.
- **Clock or chart.** Plan and Charging show the plan ahead as a clock or
  as a chart. The clock comes first; the chart is one tap away, and the
  phone keeps the choice.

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
held equal by `PaletteTests`. A new colour is a new role there;
`ThemeTests` rejects a colour written in code and text under 4.5:1 on its
ground. The app opens dark, as the drawing is; Settings' Appearance row
offers Light, in the drawing's hues.

## Invariants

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
- **The cache key is not PRF-wrapped.** A cold start paints the cache
  before any biometric prompt and reconnects without a passkey. A passkey
  gates enrollment and privileged commands, not reading: its PRF wraps the
  device key where the provider gives one, and a passkey with none, as in
  Bitwarden, still answers the ceremony (xorath, 29 Nov 2026).
- **Widgets read the App Group cache and nothing else.** No key from the
  Keychain, no relay stream. Every record carries `carrier`, `srcState` and
  the time it was read, and reads back as `cache`.
- **The session closes in the background.** iOS freezes the app anyway,
  and an open socket holds one of the relay's four streams per home.

## Contracts

- **Crypto.** Noise_IK_25519_ChaChaPoly_SHA256, Cacophony-tested, stays
  byte-identical to the TypeScript client and the Go box. Do not swap a
  primitive for a library that has not passed `NoiseTests` (Swift) or the
  same vectors in `:wire` (`NoiseTest`). FTWWire uses CryptoKit; `:wire`
  uses the platform's JCA and no crypto library: the JDK in tests,
  Conscrypt on Android 13 and newer.
- **RP ID** `app.ftw.energy`: the subdomain, never the registrable domain.
  Changing it strands every passkey.
- **Names shared with the box** (scopes, capabilities, field ids) come from
  `protocol/registry.yaml`. Never hand-write one. `protocol/` holds byte
  copies of files in Core's `contract/`: change Core first, then copy.
  `ContractTests` on both sides fail when the code drifts from the
  registry.

## Tests

```bash
cd appleApp/FTWKit && swift test   # iPhone logic, Xcode 27
cd androidApp && ./gradlew verify  # Android: JVM tests, lint, debug build (JDK 21)
```

- Build and test on this Mac, not on GitHub's hosted runners (Fredrik,
  28 Oct 2026). Each platform guide says what a merge needs.
- Green before every handoff.
- New protocol code needs a vector, not only a round-trip against itself.
- Review UI in the simulator, the emulator or on a device; reading the
  source is not enough.
- Keep logic out of views. If a sentence or a rule can be tested, it
  belongs in a pure module with a test.

## Source and licenses

The apps are AGPL-3.0-only with the two permissions in LICENSE (Fredrik
and the team, 7 December 2026, back from the client license of 10
November). Keep protocol contracts public in Core and copy its Apache-2.0
snapshots here. Retain third-party notices. Outside contributions come
under the repository's license, with no CLA (Fredrik, 7 December 2026);
Sourceful can offer other terms only for its own code and for those who
signed licenses/CLA-1.0.md. About FTW links the exact
source of each build: a release passes its commit as FTW_SOURCE_REVISION.
Never ship a build whose commit is not pushed.
