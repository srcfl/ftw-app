# FTW native app — project guide

Two native apps. iPhone: pure Swift in `appleApp/` (FTWKit, FTWShared,
FTWDemo, SwiftUI, a WidgetKit extension). Android: pure Kotlin and Jetpack
Compose in `androidApp/`, built from scratch since 12 November 2026.
Talks to an FTW box over an encrypted session; the box is the authority and
this app is a cached projection of it.

## Shared product direction

[FTW's vision](https://github.com/srcfl/ftw/blob/master/VISION.md) governs the native client.
Fredrik owns the direction and Sourceful develops it. This is Sourceful’s private client development. Keep shared contracts public in Core. Work is agentic first: state the problem,
scope and reproducible results. Code and short Markdown proposals follow
[CONTRIBUTING.md](CONTRIBUTING.md).

The full product aims for clear live command/outcome feedback, simple charging
and useful notifications. Those goals do not remove the current native release
gates below or claim features are present on either phone. Reuse Core's
contracts and authority as native scope expands.

## Current scope

**iPhone (`appleApp/`).** On 2026-10-12 Fredrik approved M1 for an
iPhone-only app on iOS 26: pairing, a lean Now, a car view and price
widgets. The car view sets the level with 20/40/60/80 and ±5 through
`loadpoint.soc.set`, the goal through the schedule PUT, and has Charge now,
Pause and Back to the plan. M1 needs no server and no change in Core.
On a box that lists `der.car` (docs/cars.md in srcfl/ftw) the car is its
own entity: the app reads `GET /api/cars`, draws the car before the
charger, sets its level and goal with `car.soc.set` and `car.goal.set`, and
answers "Which car?" with `session.car.set`. A box without `der.car` keeps
the charger view.
His decisions:

- iOS 26 is the minimum. iPhone only, no macOS.
- Notification text is written on the phone, in Swedish and English.
- Commands from the lock screen, Siri and notifications require unlock.
- Charge now runs with no time limit.

Do not add Plan, History, Box admin, escrow, LAN, push or the store listing
in M1. FTW Cloud (an opt-in state cache, push and statistics, readable by
Sourceful rather than end-to-end encrypted) is designed separately; nothing
in M1 may depend on it.

**Apple Watch (`appleApp/FTWWatch*`).** W1, asked for by Fredrik on
2026-10-14: Now, the plan dial (the Crown steps it by quarter hour), the car
and the price, Charge now, Pause and Back to the plan, and complications.
The watch shows how the home is run but does not change it: the mode and
the planning style change in Plan on the iPhone alone (Fredrik, 25 October
2026). watchOS 26 is the minimum. watchOS gives an ordinary app no
WebSocket (TN3135), so the watch reads and commands through the iPhone
(`WatchBridge`, WatchConnectivity) when it can. The app stands alone
(`WKRunsIndependentlyOfCompanionApp`): it opens on its own cache, makes its
own key and its own `cmdId`, and reads and sends through two seams,
`ReadPath` and `CommandPath`. `PathChooser` puts `PhonePath` and
`CloudPath` behind them: with the phone away the watch reads FTW Cloud's
copy and sends charger commands through the box's exchange, each one
HTTPS request (srcfl/ftw ADR 0009, "Through FTW Cloud"). Their rules
live in the package with tests: `WatchRoute` (FTWShared) picks the path,
and `WatchCommander` (FTWWire) runs a command through FTW Cloud. An owner's phone
adds the watch to the box by its key first (`WatchAccess`). FTW Cloud
carries the exchange and reads none of it; the box decides. "Which car?"
goes through the phone alone. An unlocked watch on the wrist
counts as unlocked for commands.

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
  `verify` command, a cold-start benchmark.
- **A1 The wire.** `:wire` and the identity, proven by the shared vector
  files and the contract test.
- **A2 First light.** `:demo`, the core of the site model, the sealed
  cache, the palette and Now with the ring, driven by the demo box.
- **A3 Pairing and live.** QR, passkey with PRF, the vault, WebSocket
  through FTW Cloud, background and return.
- **A4 The car and commands.**
- **A5 The timeline.** Chart geometry and drawing, node views, history.
- **A6 The plan.** The dial, the lanes, the strip, the mode sheet.
- **A7 Settings and access.**
- **A8 Notifications** through Firebase Cloud Messaging.
- **A9 The surfaces.** Widgets, a quick settings tile, Live Update,
  shortcuts.
- **A10 Release** through Play.

A0 delivered seven modules, an empty app that opens dark on the ground
`#05080F`, R8 and resource shrinking on the release build, a cold-start
benchmark, a Baseline Profile and Startup Profile generator, and
`./gradlew verify` green. The release build is signed with the debug key
until A10. A0's first cold-start figure and first generated profiles came
from an emulator; A2 made the profiles again from the app with Now in it.
README Status has the figures; a phone's figure is still open. Do not start a step
before the one before it has its evidence. Wear OS and QUIC come later, as
their own decisions.

A1 delivered the wire in `:wire` (Noise IK, the transport, CBOR, frames,
the app protocol's messages, `Contract`, cars, history and FTW Cloud's
wire), the push check and prices in `:shared`, and the identity, stores
and approvals in `:kit`. The shared vector files, the contract test and
`:devicecheck` on Android 13 prove them.

A2 so far: Now in `:app` (`energy.ftw.app.now`), the title, the status line
and the ring, fed by a scripted demo home (`energy.ftw.app.demo`) until the
simulated box in `:demo` takes its place; delete that package then. The
ring follows the rules in Feel and speed above. How it runs on Android:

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
- Launch extras mirror the iPhone's arguments: `appearance`, `language`,
  `demoAt` (README, Android).

iPhone: persist vault, site and last readings on the phone. Cold start
paints the cache, then reconnects without a passkey. Android does the same
from A2 on. README Status lists what was proven and what is still open.

The wire protocol is in Core's public
[docs/protocol.md](https://github.com/srcfl/ftw/blob/master/docs/protocol.md);
the QR, the relay and the identity model are in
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

## Feel and speed

Fredrik's bar for the iPhone app (2026-10-12): modern, very fast, truly
native, and smooth enough to impress.

- **First frame from the cache.** No network wait and no spinner before
  it. While nothing is known, show the shape of the screen
  (`.redacted(reason: .placeholder)`), not a spinner. `LaunchClock` logs
  the time from process start to the first frame and the first content;
  quote the numbers in any PR that touches launch.
- **The handshake runs beside the first frame, never ahead of it.**
- **No timer loops.** Lane 0 drives Now. The box pushes its plan, with
  each charger's windows, cable and shortfall, whenever it replans, and Now,
  the plan, the car view and the watch redraw from that push. The chargers
  are read when someone starts looking and the last read is over a minute
  old, after a command, when the stream says the car started or stopped
  drawing, when FTW Cloud or a pushed plan says a cable went in or out, and
  when a pushed plan says a goal changed elsewhere.
  A box whose plan comes without chargers pushes none: its chargers are also
  read each quarter while a car is plugged in and every 15 s while its plan
  is being made or for a minute after a cable moved, and its shortfall
  when the car view opens and when the car's plan changes.
  Core works out "Are we in control?" only when asked (`control_feedback`
  in GET /api/status), so `ControlCheck` asks while a home's bar is on
  screen: on looking once the answer is a minute old, when the stream's
  facts change, at each quarter and each new plan, when the battery or
  the car moved 500 W or 30 % since the answer (15 s apart at most), and
  once more after Core's own wait for a device to respond. Core's
  warnings and alarms take the status line in any mode (xorath, 5 Nov
  2026: the battery charged while FTW asked it to discharge, the box's
  page said so, and the app said it was in control). A warning stays
  after it passes (Fredrik, 8 Nov 2026): the control sheet reads Core's
  control journal (GET /api/control/journal) when it opens and when the
  stream's facts change, and lists the last day's warnings, alarms and
  notices under what needs a look now, in the live rows' words. Only what
  still holds takes the alarm colour. A box that answers 404 shows
  nothing new.
- **Ask by the data's age.** `LiveAsk` names what it wants by how old the
  data is (the five minutes, the quarter, the day) and keeps an answer
  while that name holds. A view appearing or a redial asks only when the
  answer is older than its time to live. Reads wait for the box's one API
  slot in `ReadOrder`: chargers, prefs, plan, status, the rest.
- **A frame redraws what moved.** Small views that read only what they
  show, value inputs, and `Equatable` with `.equatable()` where a frame
  would otherwise redraw a whole section. A clock on screen ticks by the
  minute unless the second matters.
- **Modern Swift.** Swift 6 strict concurrency, `@Observable`,
  async/await and structured concurrency. No Combine, no GCD, no
  `ObservableObject`, and no UIKit except the camera and `ChartPinchGuard`,
  which keeps a pinch on a chart from the zoom transition's own gesture
  (SwiftUI has no say over that gesture). Colours live in
  one asset catalog, not in code (see The look).
- **iOS 26's design.** System components (`List`, `Form`,
  `NavigationStack`, system button styles), so Liquid Glass appears where
  the system puts it. SF Symbols with symbol effects.
- **Feel.** Data glides in and never jumps. Numbers change with
  `.contentTransition(.numericText(value:))`, new points animate in, and
  everything that moves uses one spring, `Theme.spring`. The car row on
  Now zooms into the car view (`navigationTransition(.zoom)`).
- **The flow is a ring of light** (Ring / Quiet, chosen by Fredrik on 24
  Oct 2026 from the design canvas; it replaces the beams of 13 Oct). The
  home's use sits in the middle; each node has the quarter of the ring
  that faces its corner. Its arc lights from the quarter's middle out,
  longer with more power (`Flow.ringFill`: at least a quarter, half at
  1.8 kW, nine tenths at 6 kW, never past the quarter), in the node's
  colour, brightest over its middle third with no hot ends
  (`Flow.ringEase`). Each reading from the box sends one swell from the
  arc's middle out past its ends, over 0.95 of the time since the reading
  before and at most 1.5 s (`Flow.ringSwell`); with no reading the arc
  stands still, and a reading that comes while the ring is not animating
  sends no swell. Steady flow (J, chosen by Fredrik on 30 Oct 2026 from
  round 3 of the canvas): thin lines of light run all the time across
  the way between the arc and the home's circle, 15 pt apart and faster
  with more power (`Flow.ringLines` at `Flow.waveSpeed`), in toward the
  home for power coming into it and out for power leaving it. They keep
  their angle, so they narrow near the home. All of it is
  `Flow.RingMotion` over `Flow.BeamMotion`, tested. The light runs at the
  display's rate while an arc is live and Now is on screen in an active
  app, ignites on the first live frame and decays when live ends, and the
  arc's colour crosses to ink as it cools; otherwise the timeline rests.
  In the dark the arcs and lines glow in two blurred passes for the whole
  ring, never one per arc. Under Reduce Motion nothing runs or swells and
  a still chevron on the way shows the direction; in Low Power Mode it
  drops to 20 fps. A node at 42 W or less lights nothing; only its
  quarter's track shows.
  The corner labels sit as close to the ring as clears it by 10 pt
  (`RingGeometry`), and the car's goal and level are one row under it.
  The live curve glides over each second, except under Reduce Motion or
  in Low Power Mode.
- **Four tabs** (Ring / Quiet step 3, 24 Oct 2026), the system's
  `TabView`: Now, Plan, History and Settings (`HomeTab`, "Inställningar",
  a cog; named Home it read as the start page, xorath, 11 Nov 2026). Each keeps its own
  stack, and a second tap on a tab takes it to its top. The car on the ring
  opens the car view, with Charge now at its foot (xorath, 6 Nov 2026).
  History tells today: the savings, then a row per node with its energy in
  words and its day drawn midnight to midnight on one shared axis, each
  into that node's view on Today. Settings holds what the title's menu and the
  settings sheet held: the cars, assistants, the watch, the homes, this
  phone and About. Now's title is the home's name and opens nothing. The
  mode and the planning style change in Plan alone (Fredrik, 25 October
  2026): its mode row opens the mode sheet, and its scale runs from
  Careful to Bold.
  In their own views the battery's and the car's levels are rings
  (`LevelRing`): lit clockwise from twelve to the level, in the node's
  colour only while live (the car's level is a fact, violet without
  glow, ink when FTW assumes it), with the car's goal as a mark across
  the ring. The car view opens on the large one; the node views carry a
  small one beside the figure.
- **No layout jumps.** Reserve room for receipts, labels and pending
  marks, so a row never moves under the finger. Freshness and state
  changes cross-fade, and a transition can be interrupted.
- **Gaps in a time series.** Points sit on a fixed grid, each with a
  stable identity. A gap being fetched shows as a faint band, "fetching…"
  and a dashed estimate, never as a value. When the data comes it
  replaces the estimate and grows into shape (spring response 0.55,
  damping 0.72, 6–10 ms stagger per point). A gap the box confirms as
  empty stays a visible break. Lines use `.monotone`, so they invent no
  peaks. Under Reduce Motion the data shows at once. Animate only what
  changed, and compute the points once per change.
- **The live trace joins short silences** (Fredrik, 14 Oct 2026). A
  silence up to three of the device's own read periods is joined; only a
  longer one, or one the box confirms empty, breaks the line, and no
  "no data" ever sits over a joined span. What this phone did not see
  live is drawn in ink on the same curve. No dot travels along a line.
- **A node has one timeline** (Fredrik, 18 and 24 Oct 2026). No
  Live/Today/48 h/Ahead picker. It opens on today, midnight to midnight
  on the household's clock, from the phone's cached box history; the live
  readings build on that history at now, and the box's plan or forecast
  carries on after it. Drag to move through time (two days back, one
  ahead), pinch around the fingers to zoom (5 min to 72 h), and hold to
  read: the finger runs on across now into the plan. A window with now in
  it follows now, so a view pinched in on the last minutes is live; one
  dragged off now stays put while data lands; "Today" goes back. Under it,
  two lines: what the window shows ("Today", "Yesterday 18:00 – Today
  06:00") and what its past adds up to. Compact and enlarged share it,
  and the car view draws the car on it too, opening on the six hours
  behind and eighteen ahead, since the night's charge is the point there.
- **Keep the evidence distinct.** Closed history means keep the interval
  the box returned; the car's ledger means stay hourly. An unfinished bucket is not
  instantaneous power: wait for it to close, with actual source readings
  drawn beside the stored past. A lone live point hides no history, source
  silences and confirmed history holes stay open, and fetched means never
  become synthetic second-by-second values. Only a fresh observed head
  glows. A forecast stays dashed and a plan stays ghost bars after now.
- **Visible energy follows visible time.** Sum only closed recorded
  intervals in the shown past; never add live and forecast energy to it.
  A cut through a stored interval is an estimate, and missing or unfinished
  time is explicit. A held point names its source granularity.
- **History sits small and grows.** A node's chart is compact; a tap opens
  it on the whole screen. Chips keep the chosen series per viewer; the
  last one stays, and a hidden series changes no other series' values.
- **One material for every power trace.** The node timeline uses
  `TraceInk`, `ChartAxes` and `LockOn`. Other charts keep their own scrub
  and two-finger span where those describe the data they show.
- **Charts draw on the engine.** Geometry is a value built once per data
  change (`FTWShared/Charts`, tested). A chart is one Canvas
  (`ChartSurface`) that never sees the finger and a small `ScrubOverlay`
  that alone redraws under it, reading a `ScrubModel`. About one point
  per 6 pt of width, and every stroke joins round (`ChartStrokeTests`).
  Widgets draw the same shapes as still paths.
- **Haptics are sparse.** `.selection` per slot while scrubbing, at most
  about 25 a second. `.impact(weight: .light)` at now, the edges of the
  cheapest window, the day's high and low, the car's goal and the ends of
  a range. Nothing on data updates.
- **A command answers at once.** Tap and "Sent" in under 100 ms, then the
  box's receipt (`cmd.ack`), then the outcome (`cmd.result`). The outcome
  alone plays a haptic, once: `.success`, `.warning` or `.error`. Show the
  intent at once; never show a result the box has not confirmed.
- **A window wider than it is high** (the iPhone app on an iPad on its
  side, a tester's iPad, 10 Nov 2026): Now puts the flow and the plan side
  by side (`NowColumn`), and the car view's buttons take one line each.
  Review it in the simulator with a build that allows landscape:
  `INFOPLIST_KEY_UISupportedInterfaceOrientations_iPhone="UIInterfaceOrientationPortrait UIInterfaceOrientationLandscapeLeft UIInterfaceOrientationLandscapeRight"`
  on the `xcodebuild` line, then turn the simulator. The shipped app stays
  portrait on an iPhone.
- **The app opens dark** (Fredrik, 26 Oct 2026). Settings' Appearance row
  picks Light or Match iPhone, kept on this phone; the launch screen is
  dark in both looks to match. The widgets and the watch follow the
  iPhone. **The largest text size and light mode** look as good as the
  default: review all three in the simulator, with `-appearance light`
  (or `system`) as a launch argument. The screenshot scripts pass
  `-appearance system`, so the simulator's look applies.
- **Evidence for feel work:** a screen recording, and an Animation Hitches
  measurement from a device.

## Feel and speed on Android

The rules in Feel and speed hold on Android. This is their form there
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

## The look: Phosphor

Fredrik chose this look for the polish release on 13 Oct 2026. Read it
before you change a colour, a font or a mark.

His standing rules from that day outlive the release:

1. The phone keeps its own cache of the whole home and opens on it. FTW
   Cloud only speeds things up and holds state; the app works when the
   cloud is gone. Robust, fast, smooth.
2. The fastest live path wins. Which path does not matter, only that it is
   fast. Push, never poll.
3. Freshness has no ticking seconds. A quiet mark says live the moment you
   lift the phone: light means live.
4. "FTW in control" is a small mark: green when FTW controls, a warning
   when it does not. One tap gives the full detail, as the box's own page
   does. Never a big banner.
5. Charts are never angular and never hairlines; they have volume. On/off
   loads (0 ↔ 1 kW) draw as bucket means with a range, and the scrub still
   gives exact values.
6. The flow on Now is small and smooth: continuous light, not jumping dots.
   Since 24 Oct 2026 it is the ring (Ring / Quiet).
7. TUI and retro are welcome, never bloated: Swedish simplicity.

The rules below put these into practice.

- **Light means live.** Only a reading the box has confirmed live glows or
  moves: a live carrier (relay, WebRTC or graded-live FTW Cloud) and
  `srcState` live. The cache, the past, the plan and a quiet stream are
  ink and hold still. Light mode has no glow; motion and full colour alone
  say live. Every glow call takes `isLive`, and a test proves that a cache
  never glows. One forecast is warm: the sun's area on the dial has a
  still blur of its own colour in the dark (Fredrik, 3 Nov 2026), never
  motion, ignite or decay, so it never reads as live.
- **Three tenses, one grammar.** A glowing line is now. A solid line with a
  filled body is what the box measured. A ghost (low fill, thin cap, dashed
  line) is what it plans or forecasts. A hatch means "on its way"; a dotted
  baseline means the box confirms nothing was there. Bars only where a
  value holds across its slot (price, plan). No other marks.
- **Colour is energy; the interface is ink.** One hue per kind: `solar`;
  the battery's `gives` (gold) and `stores` (cyan); `grid`, magenta both
  ways, where the side of zero and the word say buying or selling; `car`
  (violet). The home is ink. `live` and `alarm` are states, never levels.
  A price is ink by its level, never red and green. No orange anywhere;
  the system tint is ink. On the plan, what the battery gives that the
  home sells takes the grid's magenta (Anders, 4 Nov 2026: gold for the
  home's own use, another colour for selling the surplus), from the box's
  expected watts at the meter (`PlanEntry.Slot.soldW`): the sun covers
  the home first, so the battery sells what the home exports, up to what
  it gives. The dial's tick ends in magenta as far as that goes; on the
  strip and the lanes a quarter is magenta when most of the battery's
  power leaves the home, and the legend names it while the plan sells.
- **A price stands on zero.** Erik, 1 Nov 2026: the strip that put the
  window's cheapest at its floor made 450 against 550 öre look five times
  dearer. Every price bar, tick and glyph reads one `PriceScale`: zero at
  the foot and a round top just over the dearest (1, 1.5, 2, 2.5, 3, 4, 5,
  6 or 8 times a power of ten), with grid lines and figures at half the
  top and the top where there is room. Now's strip carries the price now
  on as a dashed line. A price below zero hangs under the zero line.
  Over the strip, the price now holds the header's one chevron and opens
  the price view; the strip under it opens the plan (xorath, 11 Nov 2026:
  the chevron beside the price's name opened the plan, and the price that
  opened the price looked like plain text).
  Which price is a choice on the phone (Settings › Price shown, Fredrik,
  1 Nov 2026): with or without the grid fee and tax, with or without VAT
  (`PriceShown`, from `spotMinor`, `totalMinor` and the box's
  `vatPermille`), and over the price view's chart, where it is a menu of
  the same two switches (xorath, 11 Nov 2026). The price view reads like
  an instrument: dashed lines at three to five round prices
  (`PriceScale.ticks`) with their figures, an hour every three, a faint
  rule at each midnight, and room before the first bar. A switch that is
  on shows the live green (`OnSwitch`), since an ink track under a white
  knob looked the same as off. Every chart that shows it says which, and a box that
  does not send its rate gets the price the phone has, under its own name.
  The choice lives in the App Group's defaults (`PriceShown.defaults`), so
  the price widget shows and names the same price; the app reloads it when
  the choice moves. The watch gets it in its context
  (`WatchContext.priceShown`) and keeps it in its own group, so its pages
  and complications show the same price, also through FTW Cloud.
- **One word pair for the battery.** It *charges* or *discharges*
  (Swedish *laddar* and *laddar ur*), in every tense and every view: Now's
  ring and node view, the node's axes, History's "charged · discharged",
  the plan's legend, figures, sentence and readouts, the dial's middle, the
  price view's line and the watch. Hannes (2 Nov 2026) and the review of
  3 Nov found six words for the two states. "Stores", "gives power",
  "gave" and "ger ström" are gone; the role names `stores` and `gives`
  stay as colours.
- **Gold on a chart is the sun's.** The sun's curve and the battery giving
  power are both warm, and a tester read one as the other, so the battery
  runs in cyan both ways wherever a trace is drawn, as the grid runs in
  magenta both ways: the side of zero and the word say which way it goes.
  Gold keeps the battery on Now's ring and strip, the plan's lanes and the
  widgets, where no sun curve is drawn beside it, and on the dial, where
  the sun is an area from the rim and the battery gives power mostly once
  the sun is gone (round 3, 1 Nov 2026).
- **Space, not boxes.** No cards and no borders: 24 to 32 pt between
  groups, and a hairline only where two lists meet. `Card` keeps its
  spacing and draws nothing.
- **Type.** Figures are SF Pro with even digits (`Theme.figure`), never
  mono. `Theme.mono` (SF Mono) is the terminal layer alone: the status
  line, kickers, axis labels, footers, receipts and the scrub tag. Sizes
  follow Dynamic Type; mono caps stop growing at accessibility1.
- **Six TUI details, no more.** A pull request that adds a seventh names
  the reading it carries, or it goes. Out: scanlines, glitch, grain,
  braille dots, typed-in text and any pulsing icon.

  | Detail | Where | The reading it carries |
  |---|---|---|
  | Mono status line, `● LIVE · FTW IN CONTROL` | Under every title | Whether this is now, and who controls the home |
  | 8-step block price bars (▁▂▃▄▅▆▇█), from zero | Dial ticks, lock-screen widget, watch | Price per slot at a glance |
  | Lock-on: corner brackets and an inverse-video tag | Under a finger, on a pressed node | What the finger is on, and its value |
  | 10-cell meter | A grid phase against its fuse | Share in tenths, readable at 4 pt |
  | Receipt log `SENT ▸ ACCEPTED ▸ MEASURED ▸ CONFIRMED` | Car commands | How far the box has confirmed a command |
  | Phosphor ignite and decay | The ring's arcs, the trace's head, the status dot | When live starts and when it stops |

- **One palette source.** The roles live in `appleApp/FTWCharts/Theme.xcassets`,
  in Display P3, one colour set per role with its dark variant: `ground`,
  `raised`, `hairline`; `ink`, `ink2`, `ink3`; `solar`, `gives`, `stores`,
  `grid`, `car`; `live`, `alarm`. The app and the widgets both build that
  folder, and `Theme` in `FTWCharts/Palette.swift` names them for both.
  `ThemeTests` holds the contrast (text 4.5:1 on ground and raised; energy
  4.5:1 in light and 7:1 in dark) and fails on any colour written in code.
  Increase Contrast turns ink3 into ink2 and hairlines into 2 px; Reduce
  Transparency drops the glow. watchOS compiles no dark appearance and a
  watch is always dark, so each set also has a `watch` variant that equals
  its dark one; `ThemeTests` holds them equal.
- **Widgets and the Live Activity** are the app's material, held still.
  They read the same roles and draw the same geometry as still paths,
  never a Canvas or Swift Charts. They never glow and always say when:
  `AS OF 13:05`, `PLANNED 16:45`, `kl 16:55`. Grid today is one signed
  line with its body, as the grid's Today. The lock screen writes the price
  as block glyphs from `PriceBlocks`. Tinted and clear home screens draw in
  `.primary`, with the line or the now bar marked `.widgetAccentable()`.
- **The receipt log** (`ReceiptLog`, drawn by `ReceiptRow`) keeps four
  slots on one line and lights each on its own evidence: SENT on the local
  send, ACCEPTED on `cmd.ack`, MEASURED once the box has the command and
  lane 0 shows what it asked for while live (the car above 42 W for
  Charge now), CONFIRMED on `cmd.result`. A refusal takes the last slot in
  alarm red, with the box's reason.
- The 0.3 names in `FTW/UI/Theme.swift` (`fg`, `surface`, `accent` and the
  rest) point at these roles until each screen is rebuilt. New code reads
  the roles.
- The app's palette leaves the web tokens (`ftw-webapp/src/styles/tokens.css`
  and the box's `theme.css`) for now. The role names stay, so the web and
  the box can follow in paired PRs.

## Design references

Borrow patterns from the best iOS apps, and from terminals and instruments,
never their graphics or brands.

| Pattern | From | Where in FTW |
|---|---|---|
| Scrub a chart: the header gives way to the value under the finger, and comes back on release | Stocks | Every chart: price, node history, ahead |
| Hourly strip with a now marker | Weather | Now's plan strip, the price chart |
| A level that fills with a spring, one hue per kind | Fitness | Battery and car levels, as a ring (`LevelRing`) with the car's goal marked |
| Big state, three fixed controls, receipt under them | Tesla, Rivian | The car view's Plan · Charge now · Pause bar and its receipt log |
| A plain "what happens next" timeline with times | Flighty | Now's plan sentence, plan view, plan widget |
| Price as bars by level, with the cheap window marked | Tibber, Octopus | Price chart: ink bars by thirds and a cheapest bracket, never red and green |
| Calm lists, one prominent action, a quiet second one | Things, Apple Home | Pairing, mode sheet |
| A control with a few stops: a tick at each, one command when the finger lets go | Camera's zoom control | The planning style scale, in the mode sheet and under the plan |
| Liquid Glass only where the system puts it (bars, sheets, buttons) | iOS 26 | Toolbars, sheets, glass buttons; no custom glass panels |
| A trace that burns at its head and fades when the signal stops | Oscilloscopes, CRT terminals | Beams on Now, the live trace, the status dot |
| One mono status line, and an inverse-video tag for what is selected | Terminal tools | The status line under each title, the scrub tag |

### Plan dial

FTW's own form, from Fredrik's film (srcfl/sourceful-films,
`product/ftw-confirmed`). His rules of 2026-10-13, as round 3 of the
design canvas changed them on 1 Nov 2026 (Erik: "18 is not straight down
as on a normal clock, so you lose the feel for when things happen"):

1. A clock. One turn is twelve hours, 12 at the top and 6 at the bottom,
   so 18:00 sits straight down. It opens on the twelve hours from now,
   their whole hours round the rim as the household's clock reads them;
   none on the hand or the seam. A finger that runs on past the seam turns
   the face to the next twelve hours, drawn whole at once as far as the
   plan reaches (to the end of tomorrow at most), the one face melting
   into the other (`.blurReplace` on the one spring; a plain fade under
   Reduce Motion), and back across the seam the same way; on lift the
   face returns to now. The Crown does the same on the watch. Fredrik,
   4 Nov 2026: faces of half a day that stopped at noon, and a sideways
   swipe between them (0.6.7, after xorath's note of 3 Nov), both felt
   wrong; every face holds twelve hours, and a face wound on a quarter at
   a time left the rest of the turn behind. Small, smooth transitions
   matter.
2. One tick per quarter hour, as long as the battery's planned power
   against the most it moves in the turn (at least 1 kW). Its colour is
   what the plan does with the battery: `Theme.stores` stores,
   `Theme.gives` gives power, as on the strip under the dial, with its
   outer end in `Theme.grid` as far as the home sells it. A quarter in
   which it waits, or the plan says nothing, is a faint stub. The sun is
   an area, never a tick: a ghost hanging in from the rim, as deep as the
   watts the box's forecast expects against the most it expects (half the
   ticks' room at most), with a dashed edge (Fredrik, 3 Nov 2026: the
   forecast is an area, as the rest is). A widget too small for it keeps a
   thin dashed arc.
3. A dotted arc in `Theme.car` marks when the car charges, with its goal
   at the end.
4. A hand marks now. A 2° gap in the rim marks the seam where the twelve
   hours end and begin, at now's place on the ring on every turn.
5. The price is not on the dial. It stands on zero in Now's strip under
   it, with the passes and their figures; a tap on a pass lights its ticks
   at full strength.
6. The sun's arc on the rim comes from the box's own solar forecast, never
   from astronomy or the phone's location, from now on. No forecast, no
   arc. While the plan has sun, the legend under the strip names it.
7. The middle holds the time and the price, and a third line kept for
   what the plan does under a finger. Over the time, a line kept for the
   day: a time tomorrow says so there, never cut to fit beside it (Hannes,
   2 Nov 2026). No battery ring and no glass disc in
   the app; the widget keeps a dark ground so it reads on any wallpaper.

8. The end of the twelve hours sits just behind the hand, where the eye
   looks for what has just been (xorath, 6 Nov 2026: at 23:30 tomorrow's
   sun read as sun that had just set). So the plan and the sun fade over
   the turn's last three hours, sharp at the hand, a pass someone chose
   excepted, and tomorrow's sun says so on the rim, between two hours. The
   widgets keep their marks whole.

`FTWShared/Charts/PlanDial.swift` holds the quarters, the sun, the words
and the rule for a finger; `FTWCharts/PlanDialFace.swift` draws. The
phone's plan view, its `energy.ftw.plan-dial` widget (StandBy small and
the lock screen's circle), the watch app and the watch's complication all
draw that one face. The plan view opens on the dial; the lanes are one
tap away in the toolbar, and the phone keeps the viewer's choice. Both
put Now's strip under them: the lanes' over the whole plan with the
battery's level in a row of its own, and the dial's over the twelve hours
from now, as on Now. The cheapest line under the dial names the cheapest
two hours of the whole plan ahead, the ones Now's and the lanes' sentence
name, marked on the face of the turn that holds them. A drag round the
ring costs one lookup per event, and only a change of quarter redraws,
and then only the hand and the middle; the face redraws when the finger
crosses the seam. Now keeps its straight
strip, with gold for the battery giving power. Each battery run and car
window on it is a pass (`PlanPass`, proposal 5, picked by Fredrik on
1 Nov 2026): a tap chooses one, which then stands in full colour over a
faint column of its colour, with the bars under it in that colour, and
three figures under the strip say when it runs, what it does to the
level and the price it meets. The strip opens on the battery's run under
way or next; with no pass, the sentence stays.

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
  PRF gates enrollment and privileged commands, not reading.
- **Widgets read the App Group cache and nothing else.** No key from the
  Keychain, no relay stream. Every record carries `carrier`, `srcState` and
  the time it was read, and reads back as `cache`.
- **The session closes in the background.** iOS freezes the app anyway,
  and an open socket holds one of the relay's four streams per home.
- **Never hand-write a name shared with the box.** Scopes, capabilities,
  field ids come from `protocol/registry.yaml`, the same file as in
  srcfl/ftw and srcfl/ftw-webapp.

## Shared vs UI

On iPhone, one Swift package in `appleApp/FTWKit` holds four modules:

- `FTWKit` owns everything that is not a pixel: enrollment parse,
  rendezvous handles, the tunnel, relay and Noise carriers, the session,
  vault wrap/unwrap and the state each screen reads. The app alone links
  it. It writes the App Group cache, and re-exports `FTWWire`.
- `FTWWire` is the wire the phone and the watch both speak: Noise IK,
  frames, CBOR, the app protocol's messages and history chunks, FTW
  Cloud's envelopes, tiles and freshness rules (`CloudView`), the
  one-shot request and the box's
  exchange, and what one read of FTW Cloud becomes on the wrist
  (`WatchCloud`). No state, no main actor.
- `FTWShared` holds plain `Sendable` values for the app's extensions: the
  App Group cache (`prices-<site>`, `car-<site>`), the price and freshness
  formatters, and their Swedish and English words. Nothing on the main
  actor, no keys. A copy from FTW Cloud would be one more
  `CacheSource` here, not a new model.
- `FTWDemo` is the simulated box. The app links it for the demo and App
  Review; FTWKit never does.

`appleApp/FTW` owns the camera, the passkey ceremony, the Keychain and every
pixel. `appleApp/FTWWidgets` owns the widgets. `appleApp/FTWWatch` is the
watch app, `FTWWatchWidgets` its complications and `FTWWatchShared` what
both draw (the dial). The watch links `FTWShared`, `FTWWire` and
`FTWCharts`, never FTWKit. What the phone and the watch say to each other lives in
`FTWShared/Watch/`, and the phone's side of it in `FTWKit`'s `WatchShare`. Keep logic out of views: if a
sentence or a rule can be tested, it belongs in a package module with a
test. The App Group name is written once, in `appleApp/FTW.xcconfig`; the
entitlements and Info.plists read it from there.

On Android, `androidApp/` splits the same way. `:wire`, `:shared`, `:kit`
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
the app, `ManualScheduler` in tests). A value one model hands another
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

## Crypto

Noise_IK_25519_ChaChaPoly_SHA256, Cacophony-tested, must stay byte-identical
to the TypeScript client and the Go box. Do not swap the primitives for a
library that has not passed `NoiseTests` (Swift) or the same vectors in
`:wire` (`NoiseTest`). FTWWire uses CryptoKit; `:wire` uses the platform's
JCA and no crypto library: the JDK in tests, Conscrypt on Android 13 and
newer. `:shared` checks a push's P-256 signature the same way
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
fraction of the time. So before a merge: build the app for the simulator,
run `swift test`, and drive the change in the simulator. That is the
evidence a pull request stands on. No Apple build, test or release runs
on GitHub's machines (Fredrik, 10 November 2026). The one workflow,
`.github/workflows/apple.yml`, runs `swift test` and the simulator build on
Sourceful's office Mac mini (org runner `mac-mini-m4`) for each push to main
and each pull request (Fredrik, 11 November 2026: every build on the Mac
mini). A release is `appleApp/scripts/release.sh` on this Mac
([RELEASING.md](appleApp/RELEASING.md)).

On Android the same holds: `./gradlew verify` in `androidApp/`, then the
change seen on the emulator or a phone. A change to `:wire`'s or `:shared`'s crypto also
runs `./gradlew :devicecheck:connectedDebugAndroidTest` on an Android 13
emulator or phone.

Green before every handoff. New protocol code needs a vector, not only a
round-trip against itself.

## Source and licenses

Sourceful-owned client code uses LICENSE. Keep protocol contracts public
in Core and copy its Apache-2.0 snapshots here. Retain third-party notices
and the frozen source archive for earlier open releases. Do not publish
source archives or sourcemaps for future proprietary builds.
