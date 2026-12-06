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
- The look: Phosphor's palette roles, its three tenses and its six TUI
  details.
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
Fredrik owns the direction and Sourceful develops it. This is Sourceful’s private client development. Keep shared contracts public in Core. Work is agentic first: state the problem,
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

The API names in this section are the iPhone's. Each platform's form is in
its own guide: [Feel and speed on iPhone](appleApp/AGENTS.md#feel-and-speed-on-iphone),
[Feel and speed on Android](androidApp/AGENTS.md#feel-and-speed-on-android).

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
  the plan, Charging and the watch redraw from that push. The chargers
  are read when someone starts looking and the last read is over a minute
  old, after a command, when the stream says the car started or stopped
  drawing, when FTW Cloud or a pushed plan says a cable went in or out, and
  when a pushed plan says a goal changed elsewhere.
  A box whose plan comes without chargers pushes none: its chargers are also
  read each quarter while a car is plugged in and every 15 s while its plan
  is being made or for a minute after a cable moved, and its shortfall
  when Charging opens and when the car's plan changes.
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
  One poll is allowed, because no push carries it: while an update the
  owner started runs, the phone reads the box's saved status
  (GET /api/version/update/status) every 2 s as the box's own page does,
  only while the session streams, and stops when the box says done or
  failed. The restart drops the session, which comes back by itself.
- **Ask by the data's age.** `LiveAsk` names what it wants by how old the
  data is (the five minutes, the quarter, the day) and keeps an answer
  while that name holds. A view appearing or a redial asks only when the
  answer is older than its time to live. Reads wait for the box's one API
  slot in `ReadOrder`: chargers, prefs, plan, status, the rest. History
  queries wait their turn too, one on the wire at a time: Core serves one
  per session and ends the one it serves when a newer comes (Fredrik,
  30 Nov 2026: every view said "Waiting for history" for a while).
- **A pull forces** (Fredrik, 30 Nov 2026: "när man drar nedåt i appen så
  vill jag att det ska tydligt visas att den uppdaterar som i alla andra
  appar", "då ska det ju vara en force"). Every screen of a home takes the
  system's pull to refresh, the pages that fit the screen too
  (`PullPage`, a scroll view exactly the page's size). A pull renews the
  stream or dials again, and every `LiveAsk` on screen asks again however
  young its answer (`SiteModel.pull`). The spinner stays until those
  answers land, at least 0.8 s so it is seen and at most 10 s. In
  Settings a pull also has the box ask for releases now
  (`/api/version/check?force=1`), since the box keeps its answer for half
  an hour.
- **A frame redraws what moved.** Small views that read only what they
  show, value inputs, and `Equatable` with `.equatable()` where a frame
  would otherwise redraw a whole section. A clock on screen ticks by the
  minute unless the second matters.
- **Feel.** Data glides in and never jumps. Numbers change with
  `.contentTransition(.numericText(value:))`, new points animate in, and
  everything that moves uses one spring, `Theme.spring`.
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
  (`RingGeometry`). The car's corner holds its name, power and state, and
  under them its level in a 10-cell meter with a chevron (`CarMeter`;
  HannesB's design, Fredrik 5 Dec 2026); its goal is one tap away in the
  car view. The cells take the car's colour while its node is live and
  FTW reads the level, and ink when FTW assumes it. While the box
  confirms the car charging live, light streams in ("Ljus strömmar in",
  Fredrik, 5 Dec 2026): every 1.8 s a band of light runs over the lit
  cells to the cell that fills next, which brightens as the light reaches
  it. It runs only while Now is on screen in an active app; under Reduce
  Motion it holds still with that cell at half strength, and in Low Power
  Mode it drops to 20 fps.
  The live curve glides over each second, except under Reduce Motion or
  in Low Power Mode.
- **Five tabs** (Ring / Quiet step 3, 24 Oct 2026; Charging from
  HannesB's design, Fredrik, 5 Dec 2026), the system's `TabView`: Now,
  Charging, Plan, History and Settings (`HomeTab`; Settings is
  "Inställningar", a cog; named Home it read as the start page, xorath,
  11 Nov 2026). Charging ("Laddning") stands only in a home with a
  charger; when the last one goes, the tab goes and Now opens. Each keeps
  its own stack, and a second tap on a tab takes it to its top. The car on
  Now's ring, Now's car row, the plan's car card and a tap on "Which car?"
  switch to Charging on that car; `-FTWTab car` opens it for screenshots.
  With more than one car or charger, the pill at the top right of
  Charging, the car's name and whether it is plugged in, is a menu of
  them all, so a car that is away is one tap from its goal, and each car's
  page in Settings › Cars opens its goal too (xorath, 14 Nov 2026: his
  wife's car, away, had no way to its goal).
  History opens with a header of Day, Week, Month and Year (HannesB,
  21 Nov 2026; Fredrik chose the first three first, and Year from a
  community design on 29 Nov 2026), and HannesB's design of December
  orders the page under it (Fredrik, 5 Dec 2026): the period between its
  arrows ("WEEK 49 · 30 NOV–6 DEC", "DECEMBER 2026", "TODAY · SAT 5 DEC"),
  what it saved, then a block per kind. Each span opens on its newest,
  today, this calendar week, this month and this year, and the arrows
  step it back as far as the box's record goes and on to the newest
  (HannesB, 29 Nov 2026: Day and Week had no way back). The header names
  the period alone, never "so far". Under it come the savings for that
  span, with the period before it on a mono line (the week so far
  against the same days of the week before and a week that is over
  against the whole week before, by its number, "8 % MORE THAN WEEK 48";
  the month so far against the same days of the month before, a month
  that is over against the whole month before, the year so far against
  the same days of the year before and a year that is over against the
  whole year before; without that year whole, the year's mean per
  month). Then the blocks, in the order a day is told: the savings, the
  sun, the home's use, the battery, the grid, the peak hour and, in a
  home with a charger, the car. Each has its mark and name, its energy in
  Today's words, its strip and, under the strip, its own hours or days
  (00 06 12 18; M T W T F S S; 1 8 15 22 29; J F M …). When the period
  changes the strips draw in from the line on the one spring, each block
  a beat after the one over it, and the figures roll; under Reduce Motion
  they stand at once. The savings block draws the box's own saving per
  day, or per month of a year, in ink, since no energy colour is money
  and green says live: over the line what it saved, under it what it
  cost more, the line as low as those days leave room for. Its words are
  the box's: what the span cost and what it would have cost with no
  solar or battery. Under Day it has its words alone, since the box
  counts a day's saving once the day is over. The battery's and the
  grid's bars share one scale both ways, and their line sits as low as
  the way under it needs, between the middle and nine tenths down.
  Today's block opens the node's view on Today; any other day, week,
  month or year opens the node's History over the same days
  (`NodeHistoryView`, Fredrik, 30 Nov 2026: from a month or a year the
  node opened on today, two days from the past). Its arrows step the span
  it came with, as the tab's do, and its Day, Week, Month and Year open
  the newest of each, Day on yesterday since today is the node's Today
  (HannesB's design, Fredrik 5 Dec 2026); a tap on a bar opens that month
  of a year or that day, and Back goes up a level; a day draws its line
  from the box's tiles in the timeline's material. Under the chart three
  rings hold the period against the one before: a day against the day
  before, a week, a month or a year against the one before, as far in
  while it runs, each from the box's record alone. The sun and the home
  ring their total, their top and their mean, or per day or per month
  over a week, a month or a year, where the daily ledger holds no power
  and the top is the biggest day or month in kWh; the battery and the
  grid ring their two ways and their top; the car its total. A ring
  counts only the time the box recorded whole in both periods: an hour
  or a day it missed on either side, or a day with gaps, counts on
  neither, and a month that is over keeps its extra days against the
  whole month before. A ring stands only when the box recorded both
  periods, and none while either is on its way. It asks for its own days and the ones before beside the
  tab's, so the tab is as it was on the way back. Today draws the day
  midnight to midnight from the tiles; a day before today draws its own
  day from the box's tiles for it (`PastDayModel`: five minutes for four
  weeks, then hours), held for the launch once the day is over. Under
  today, on a box that forecasts it (srcfl/ftw#2135), the savings say
  where the day lands at midnight if the plan holds, with yesterday's
  under it, and the savings view says what the plan adds and the energy
  the battery carries over midnight, which that figure leaves out
  (Fredrik, 29 Nov 2026); a box without the forecast says yesterday's,
  since a day's saving is known once the day is over. A day before today
  says its own; this week sums its own days so far from the last seven
  days the box names, and a week before sums its days from the months the
  box names, each held against the week before it. A block says what is
  missing beside its name and keeps one line for its words, so no block
  moves when a step changes what is told. A figure says when it is from
  (`AS OF 14:20`) only once it is a quarter hour old or kept on this
  phone (HannesB and Fredrik, 29 Nov 2026). History has no price row: the
  price is one tap from Now and Plan (Fredrik, 29 Nov 2026). Week (a
  calendar week, Monday to Sunday on the household's clock, numbered as
  ISO 8601 numbers it, this one first; HannesB's design, Fredrik 5 Dec
  2026, where it was the last seven days) and Month (a calendar month,
  this one first; its arrows go back to where the box's record begins
  and on to this month) draw a bar per day from the box's daily ledger
  (`GET /api/energy/daily`, the car from its energy ledger a day at a
  time); the days still to come stand empty. Used is the house without
  the car in every span, as Core's tiles and daily ledger both count it;
  the car has its own block. Today's bar is hatched; a day with gaps is
  fainter and named; a day the box has no record of is a dotted
  baseline. A day the box answered once it was over is kept in
  `periods-<site>` and never asked for again; the open day is asked for by
  the quarter hour while someone looks (`PeriodEnergyModel`). Year (a
  calendar year, this one first; its arrows go back as far as the box's
  record) draws a bar per month, each the sum of its days, every month
  asked for by name. A month that is over shows the box's own figures for
  it, from `GET /api/savings/daily?month=`, and a year sums the box's
  months; a box that cannot name a month shows no money for a month that
  is over and says to update for the year. The year before is asked for
  only once the shown year's January is whole and priced, since a box that
  began later has no year before to hold it against. Months more than 90 days back
  on a box before Core 0.164 wait for an update too. Under the grid sits
  the peak hour (`PeakModel`, `GET /api/energy/peaks?month=`): each day's
  highest counted hour of grid import as a bar, a year's months as each
  month's basis. With a demand tariff on the box the month's top hours
  stand in full colour and the basis is a dashed line named at its end
  ("BASIS 7.6 KW", a year's "MEAN"). Under the block one line, "PEAK FEE
  7.6 kW 475 kr", opens to the basis, its rule, its sum, its hours and,
  while the month runs, the hour that would raise it (HannesB's design,
  Fredrik 5 Dec 2026). The money is the basis times the box's own price
  per kW with VAT (`tariff.price_per_kw` without VAT, in minor units, and
  `tariff.vat_percent`), and says so; a year's is the sum of its months'
  while every month with a basis has a price. A box that sends no price
  shows the basis in kW alone. Without a tariff each day's highest hour
  is a plain fact. A box that answers 404 shows no peak block. The block
  opens the peak hours over the same days, a day's over its month
  (`PeakHistoryView`, Fredrik, 30 Nov 2026: it opened the grid): the
  period's highest hour, or a year's highest basis, a bar per day or
  month with the basis dashed across, and the fee's words under them;
  its arrows step as the tab's, a month's bar opens the month and a day's
  bar the grid that day. The savings block opens the savings view, whose
  own Week is still the last seven days.
  The grid's own History on a day marks that day's peak hour, a faint
  band in the grid's colour with its figure, and names it beside the
  figure (Fredrik, 30 Nov 2026). Core counts peaks from its hourly record,
  so they reach as far back as the record does; the demo counts its own
  from its made-up record the same way. Settings holds what the title's menu and the
  settings sheet held: the cars, assistants, the watch, the homes, this
  phone and About. Under the home's name sits the box's version, from the
  box's hello; on a native box an owner's phone shows a newer version, its
  notes and one Update FTW button (xorath, 16 Nov 2026; Fredrik: "just a
  button"). Only a native box gets the button (Fredrik, 16 Nov 2026: an
  update inside Docker can go wrong); Docker and Home Assistant say who
  updates FTW instead. Nothing updates by itself; the owners hear once per
  version that a newer FTW is ready (`update.available`, on by default),
  and a tap opens this page (Fredrik, 17 Nov 2026). Now's title is the
  home's name and opens nothing. The
  mode and the planning style change in Plan alone (Fredrik, 25 October
  2026): its mode row opens the mode sheet, and its scale runs from
  Careful to Bold.
  The battery's node view carries its level as a small ring (`LevelRing`)
  beside the figure: lit clockwise from twelve to the level, in the
  node's colour only while live. The car's level is a ring on its clock
  ([Charging](#charging)).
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
- **A node's own view: Today and History** (HannesB's design, Fredrik
  5 Dec 2026). It reverses "A node has one timeline … No Live/Today
  picker" (Fredrik, 18 and 24 Oct 2026): a node's view, from Now or from
  History, has Today and History at the top, and Today has "Whole day"
  and "Live 2 min". Today is one timeline. "Whole day" is today, midnight
  to midnight on the household's clock, from the phone's cached box
  history; the live readings build on that history at now, and the box's
  plan or forecast carries on after it. "Live 2 min" is the last two
  minutes, following now at the right edge. Drag to move through time
  (two days back, one ahead), pinch around the fingers to zoom (2 min to
  72 h), and hold to read: the finger runs on across now into the plan.
  A window with now in it follows now, so a view pinched in on the last
  minutes is live; one dragged off now stays put while data lands, and
  then neither setting is marked; either one goes back. Under it, two
  lines: what the window shows ("Today", "Yesterday 18:00 – Today 06:00")
  and what its past adds up to, and then three rings: today so far
  against yesterday at the same time, each summed only over the steps
  that are over and recorded in both days (the car's hours that are over),
  none while a step is on its way or when either day has no record. Both
  sides scroll; a swipe up or down that starts on a chart moves the page,
  and the page holds still while a finger reads. Compact and enlarged share the window. The car's day is in
  History; Charging draws its plan on the car clock. History is the node
  over a day, a week, a month or a year, as History's blocks open it.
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
  by side (`NowColumn`), and Charging keeps one column at most 640 pt
  wide.
  A window too short for Now's two cards at their least scrolls them in
  their own column, and the flow keeps its place. How to review it on iPhone is in
  [Feel and speed on iPhone](appleApp/AGENTS.md#feel-and-speed-on-iphone).
- **The app opens dark** (Fredrik, 26 Oct 2026). Settings' Appearance row
  picks Light or Match iPhone, kept on this phone; the launch screen is
  dark in both looks to match. The widgets and the watch follow the
  iPhone. **The largest text size and light mode** look as good as the
  default: review all three in the simulator, with `-appearance light`
  (or `system`) as a launch argument.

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
   gives exact values. One exception: a price holds for its whole slot, so
   prices are drawn as steps (Fredrik, 5 Dec 2026).
6. The flow on Now is small and smooth: continuous light, not jumping dots.
   Since 24 Oct 2026 it is the ring (Ring / Quiet).
7. TUI and retro are welcome, never bloated: Swedish simplicity.

The rules below put these into practice.

- **Light means live.** Only a reading the box has confirmed live glows or
  moves: a live carrier (relay, WebRTC or graded-live FTW Cloud) and
  `srcState` live. The cache, the past, the plan and a quiet stream are
  ink and hold still. Light mode has no glow; motion and full colour alone
  say live. Every glow call takes `isLive`, and a test proves that a cache
  never glows. One forecast is warm: the sun's orb on the dial is a still
  halo of its own colour in the dark (Fredrik, 3 Nov 2026, for the sun's
  area; the orb since 29 Nov), never ignite or decay, and it moves only
  with a finger, so it never reads as live.
- **Three tenses, one grammar.** A glowing line is now. A solid line with a
  filled body is what the box measured. A ghost (low fill, thin cap, dashed
  line) is what it plans or forecasts. A hatch means "on its way"; a dotted
  baseline means the box confirms nothing was there. Bars only where a
  value holds across its slot (price, plan); the price view draws the
  same as a stepped line over a filled body, a step per slot or day
  (HannesB's design, Fredrik 5 Dec 2026). No other marks.
- **Colour is energy; the interface is ink.** One hue per kind: `solar`;
  the battery's `gives` (gold) and `stores` (cyan); `grid`, warm grey both
  ways, where the side of zero and the word say buying or selling; `car`
  (slate). The home is ink. In dark the hues are HannesB's drawing's
  (5 Dec 2026): `solar` `#F0C43A`, `gives` `#C0852D`, `stores` `#4AA5C2`, `grid`
  `#A7A285`, `car` `#68899A`; the code follows the drawing where a rule said
  otherwise. `live` and `alarm` are states, never levels.
  A price is ink by its level in bars, and coloured as HannesB's drawing has
  it where it draws a colour (6 Dec 2026): the thin price ring on the plan's
  and the car's clock in `priceCheap`, `priceNormal` and `priceDear` (a teal,
  a slate, a dark gold), and Now's staircase from the sun's gold (dearest) to
  the battery's blue (cheapest). Never red and green. One exception: a
  price ring that runs past the stretch before lays its excess in the
  sun's warm `solar` (HannesB's design, Fredrik 5 Dec 2026). The one orange is `warn`
  (the drawing's), for a goal the car will not reach, a car not plugged in
  and a paused charge; the system tint is ink. On the plan, what the battery gives that the
  home sells takes the grid's warm grey (Anders, 4 Nov 2026: gold for the
  home's own use, another colour for selling the surplus), from the box's
  expected watts at the meter (`PlanEntry.Slot.soldW`): the sun covers
  the home first, so the battery sells what the home exports, up to what
  it gives. The dial's band has its outer edge in the grid's colour as far as that
  goes; on the strip and the lanes a quarter is the grid's colour when most of the
  battery's power leaves the home, and the legend names it while the plan
  sells.
  The plan widget's lanes and the watch's plan complication follow the
  same rule (`PlanGlance.Moment.sold`, `PlanDial.soldShare`), and the
  complication gives in gold, as the dial does.
- **A price stands on zero.** Erik, 1 Nov 2026: the strip that put the
  window's cheapest at its floor made 450 against 550 öre look five times
  dearer. Every price bar, tick and glyph reads one `PriceScale`: zero at
  the foot and a round top just over the dearest (1, 1.5, 2, 2.5, 3, 4, 5,
  6 or 8 times a power of ten), with grid lines and figures at half the
  top and the top where there is room. A price below zero hangs under
  the zero line. On Now the price stands in a card, and the pass in a
  second card under it, on the raised ground with a hairline round them
  as under the plan's dial (HannesB's design, Fredrik 5 Dec 2026): the
  price now and its quarter in the head, and "Details" with the card's
  one chevron. The whole price card opens the price view; the pass card
  opens the plan (xorath, 11 Nov 2026: the price that opened the price
  looked like plain text).
  Which price is a choice on the phone (Settings › Price shown, Fredrik,
  1 Nov 2026): with or without the grid fee and tax, with or without VAT
  (`PriceShown`, from `spotMinor`, `totalMinor` and the box's
  `vatPermille`), and over the price view's chart, where it is a menu of
  the same two switches (xorath, 11 Nov 2026). The price view has three
  tabs, Today, Tomorrow and History (HannesB's design, Fredrik
  5 Dec 2026). Today and Tomorrow draw midnight to midnight from the
  prices the phone holds, with the price now or tomorrow's average over
  the chart and the zone beside it when the box names one. Tomorrow says
  its prices are not out yet until the box has them: the box decides, and
  the phone only asks again once 14:00 has passed. History reads the
  box's stored prices (`price.summary.get`, srcfl/ftw#2183) over Day,
  Week, Month or Year, each ending before today: a day of quarters, seven
  or thirty days a point per day, twelve whole months a point per month,
  with arrows to step back (`PricePeriod`, `PriceHistoryModel`). A day or
  month the box holds part of is fainter and says so under a finger; one
  it holds nothing for is a dotted baseline, never a value. A box without
  the summary says it needs an update.
  The line is stepped, since a price holds for its whole slot or day; it
  is the one angular chart (Fredrik, 5 Dec 2026).
  The chart reads like an instrument: dashed lines at three to five round
  prices (`PriceScale.ticks`) with their figures in the right gutter, the
  average as a dotted rule with its word and figure there, a thin rule
  and a dot at now, both midnights and an hour every three on the axis,
  and the cheapest two hours bracketed and named under it. HannesB's
  drawing puts the scale's foot at the lowest price less 50 öre, never
  under zero while no price is, with the top over the dearest by 25 öre or
  14 % of the spread and grid lines at 10, 25, 50, 100 … 2 000 (at most
  four and a half); the price view's charts follow it
  (`PriceScale.drawn`, 6 Dec 2026), where Now's strip, the lanes, the dial,
  the widgets and the watch still stand on zero. Its steps take the colour of what
  the plan does then, as Now's price card, stronger the dearer
  (`PriceChart.planned`), and ink by thirds where the plan does nothing;
  what has gone by is fainter, and a line per run under the chart names
  each in its colour (Erik and xorath, 21 Nov 2026: the chart Now's price
  opens was grey where the strip showed the plan). Before tomorrow's
  prices are out, a hatched stub at the foot of the gutter says
  "TOMORROW ~13:00". A finger reads the price under it in the header,
  which comes back on lift. Under the chart three rings hold the
  stretch's average, lowest and highest single price against an equally
  long stretch before: today against yesterday, tomorrow against today, a
  stretch of history against the one before (`PriceRing`). A ring fills
  in ink as far as this is of that; a dearer stretch fills it and lays its
  excess on top in `solar`. A stretch before at zero or below gives no
  share: the ring stays empty and the change is told in money. Under each
  ring, the change and what it was. The rings carry the day's high and
  low, so the chart no longer marks them (elklocka's marks, 21 Nov 2026,
  gave way to HannesB's design). The price widget and the watch's price page colour their bars by
  the same rule (`PriceChart.PlanKinds`) from the plan the phone kept
  (`PlanGlance.inColour`), and go back to ink by level only when the box
  could not plan (Fredrik, 21 Nov 2026: the widgets and the watch had
  missed it). A switch that is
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
  warm grey both ways: the side of zero and the word say which way it goes.
  Gold keeps the battery on Now's ring and price card, the plan's lanes and the
  widgets, where no sun curve is drawn beside it, and on the dial, where
  the sun is a thin arc inside the band and the battery gives power mostly
  once the sun is gone (round 3, 1 Nov 2026). In History's rows the way under
  the line, the battery's discharging and the grid's selling, stands in the
  same colour at half strength, so the two ways read apart at a glance
  (Discord, 29 Nov 2026; Fredrik chose this over gold for discharging).
- **Space, not boxes.** No cards and no borders: 24 to 32 pt between
  groups, and a hairline only where two lists meet. `Card` keeps its
  spacing and draws nothing. One exception: under the plan's dial the
  pass, today's money, the price and the mode stand in cards on the
  raised ground with a hairline round them (HannesB's lower part; Fredrik,
  29 Nov 2026; today's money in place of the car from HannesB's design,
  Fredrik 5 Dec 2026), and so do the goal card and the estimated total under
  the car clock on Charging (HannesB's design, Fredrik, 5 Dec 2026).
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
  | 8-step block price bars (▁▂▃▄▅▆▇█), from zero | Lock-screen widget, watch | Price per slot at a glance |
  | Lock-on: corner brackets and an inverse-video tag | Under a finger, on a pressed node | What the finger is on, and its value |
  | 10-cell meter | A grid phase against its fuse; the car's level on Now, where light streams in while the box confirms it charging live | Share in tenths, readable at 4 pt |
  | Receipt log `SENT ▸ ACCEPTED ▸ MEASURED ▸ CONFIRMED` | Car commands | How far the box has confirmed a command |
  | Phosphor ignite and decay | The ring's arcs, the trace's head, the status dot | When live starts and when it stops |

- **One palette source.** The roles live in `appleApp/FTWCharts/Theme.xcassets`,
  in Display P3, one colour set per role with its dark variant: `ground`,
  `raised`, `hairline`; `ink`, `ink2`, `ink3`; `solar`, `gives`, `stores`,
  `grid`, `car`; `live`, `alarm`. The app and the widgets both build that
  folder, and `Theme` in `FTWCharts/Palette.swift` names them for both.
  `ThemeTests` holds the contrast (text 4.5:1 on ground and raised; energy
  4.5:1 in light and in dark) and fails on any colour written in code.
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
  A plan widget and the watch keep a plan over an hour old in its colours
  and date it ("Plan from 14:05"); only a box that could not plan draws in
  ink (`Moment.drawsInk`; Fredrik, 23 Nov 2026, after Hannes's widgets went
  grey an hour after he closed the app). The app asks iOS to wake it every
  half hour for the box's newest plan (`PriceRefresh.nextWake`); iOS
  decides whether it does.
- **The receipt log** (`ReceiptLog`, drawn by `ReceiptRow`) keeps four
  slots on one line and lights each on its own evidence: SENT on the local
  send, ACCEPTED on `cmd.ack`, MEASURED once the box has the command and
  lane 0 shows what it asked for while live (the car above 42 W for
  Charge now), CONFIRMED on `cmd.result`. A refusal takes the last slot in
  alarm red, with the box's reason.
- The app's palette leaves the web tokens (`ftw-webapp/src/styles/tokens.css`
  and the box's `theme.css`) for now. The role names stay, so the web and
  the box can follow in paired PRs.

## Design references

Borrow patterns from the best iOS apps, and from terminals and instruments,
never their graphics or brands.

| Pattern | From | Where in FTW |
|---|---|---|
| Scrub a chart: the header gives way to the value under the finger, and comes back on release | Stocks | Every chart: price, node history, ahead |
| Hourly strip with a now marker | Weather | Now's price card, the price chart |
| A level that fills with a spring, one hue per kind | Fitness | The battery's level as a ring (`LevelRing`); the car's on its clock, with the goal marked |
| Big state, three fixed controls, receipt under them | Tesla, Rivian | Charging's Plan · Charge now · Pause bar under the clock, and its receipt log |
| A plain "what happens next" timeline with times | Flighty | Now's plan sentence, plan view, plan widget |
| Price as bars by level, with the cheap window marked | Tibber, Octopus | Price chart: a stepped line by thirds, in the plan's colour where it acts, and a cheapest bracket, never red and green |
| A ring that fills to a share and laps past it | Fitness | The price view's rings: a stretch's average, lowest and highest against the one before |
| Calm lists, one prominent action, a quiet second one | Things, Apple Home | Pairing, mode sheet |
| A control with a few stops: a tick at each, one command when the finger lets go | Camera's zoom control | The planning style scale, in the mode sheet and under the plan |
| Liquid Glass only where the system puts it (bars, sheets, buttons) | iOS 26 | Toolbars, sheets, glass buttons; no custom glass panels |
| A trace that burns at its head and fades when the signal stops | Oscilloscopes, CRT terminals | Beams on Now, the live trace, the status dot |
| One mono status line, and an inverse-video tag for what is selected | Terminal tools | The status line under each title, the scrub tag |

### Plan dial

FTW's own form, from Fredrik's film (srcfl/sourceful-films,
`product/ftw-confirmed`). His rules of 2026-10-13, as round 3 of the
design canvas changed them on 1 Nov 2026 (Erik: "18 is not straight down
as on a normal clock, so you lose the feel for when things happen"), and
as HannesB's planning clock changed them on 29 Nov 2026 (G, "Polerad";
Fredrik chose its band, a grey price ring, the sun's arc with its orb,
the disc, the two lines in the middle and the figures outside the rim):

1. A clock. One turn is twelve hours, 12 at the top and 6 at the bottom,
   so 18:00 sits straight down. It opens on the twelve hours from now.
   Outside the rim a scale marks each quarter and, longer, each hour, and
   figures stand where a clock has them, at the top, the right, the foot
   and the left (12, 15, 18 and 21, or 00, 03, 06 and 09), in mono, as
   the household's clock reads them. "NOW" stands just past the hand and
   "+12 H" just behind it, where the twelve hours end; a figure that would
   touch either, or stand within half an hour behind the hand, gives way.
   A finger that runs on past the seam turns
   the face to the next twelve hours, drawn whole at once as far as the
   plan reaches (to the end of tomorrow at most), the one face melting
   into the other (`.blurReplace` on the one spring; a plain fade under
   Reduce Motion), and back across the seam the same way; on lift the
   face returns to now. A face wound on says "+12 H" and "+24 H" at its
   seam. The Crown does the same on the watch. Fredrik,
   4 Nov 2026: faces of half a day that stopped at noon, and a sideways
   swipe between them (0.6.7, after xorath's note of 3 Nov), both felt
   wrong; every face holds twelve hours, and a face wound on a quarter at
   a time left the rest of the turn behind. Small, smooth transitions
   matter.
2. The battery's runs are one band over a faint track round the turn.
   Its colour is what the plan does with the battery: `Theme.stores` where
   it charges, `Theme.gives` where it discharges, as on Now's price card.
   The colour grows stronger quarter by quarter with the planned
   power against the most the battery moves in the turn (at least 1 kW),
   from four tenths to whole, and each run's round ends stay inside its
   time. Along its outer edge `Theme.grid` runs as wide as the share the
   home sells. A plan is intent, so the band never glows. In dark it is
   a ghost at `Theme.plan`, as every plan mark; on a light ground, where a
   ghost reads pastel, it takes its whole hue from three quarters up
   (Fredrik, 29 Nov 2026: "mer färg"). The sun is a
   thin arc inside the band on a track of its own, brighter where the
   box's forecast expects more, with an orb where it expects the most; a
   finger on a quarter with sun carries the orb there. In the dark the orb
   is a still warm halo, in light a plain disc.
3. On the widgets and the watch a dotted arc in `Theme.car` between the
   band and the sun marks when the car charges, with its goal just past
   its end. On the phone a filter at the dial's foot switches on rings
   outside the hours instead (HannesB's design, Fredrik 5 Dec 2026): the
   car's charging in `Theme.car` and the heat the box writes in `Theme.grid`
   (`#A7A285`, the drawing's hue), a light ghost in both looks, both on at
   first as the drawing has them and kept on this phone. Each
   ring is arcs only where the plan runs it, over a faint track, and
   grows stronger with its power, as the band's: the car's from its
   windows' energy over their length, the heat's from the energy the box
   plans for its zones (srcfl/ftw#2184) against the turn's most. Both
   are plans, so neither glows. Heat the box only watches
   (`write: false`) is never drawn. The filter offers the car where the
   home has a charger and the heat where the box writes a zone; with a
   ring on, the clock draws smaller to make room.
4. A hand marks now, from the disc to the price ring, with a knob where
   it meets the rim; with rings on, out to the outermost ring, with the
   knob there. The scale, the rim and the price ring stop about ten
   minutes either side of the seam, so the knob sits in a gap; the band
   and the sun stop 1° either side of it. The seam is at now's place on
   the ring on every turn. A finger's quarter has a short arc in ink just
   outside the band.
5. The price is a thin ring outside the band in three inks by the thirds
   of the turn's prices, the dearer the stronger (Fredrik, 29 Nov 2026:
   grey, not the battery's colours). Its figures stand on zero in Now's
   price card and in the price view, which the price card under the dial
   opens.
6. The sun's arc comes from the box's own solar forecast, never from
   astronomy or the phone's location, from now on. No forecast, no arc and
   no orb. While the plan has sun, the legend under the dial names it.
7. The middle sits on a dark, matte disc that hides the orb's inner half;
   no glass. It holds the price in mono over the time, and two lines under
   it: with no finger down, what the battery does now and what it does
   next and from when ("NOW CHARGES", "NEXT WAITS 15:15"); under a finger,
   what the plan does then with the battery's level, and the car's
   charging or the sun the forecast expects. On the phone the second line
   under a finger is the sun's, and each ring adds a line: its power now
   or from when ("CAR FROM 22:30"), and under a finger its power then.
   Over the price, a line kept
   for the day: a time tomorrow says so there, never cut to fit beside it
   (Hannes, 2 Nov 2026). No battery ring; the widget keeps a dark ground
   so it reads on any wallpaper.

8. The end of the twelve hours sits just behind the hand, where the eye
   looks for what has just been (xorath, 6 Nov 2026: at 23:30 tomorrow's
   sun read as sun that had just set). So the plan, the price and the sun
   fade over the turn's last three hours, sharp at the hand, a pass
   someone chose excepted, and tomorrow's sun says so on the rim, between
   two hours and clear of "+12 H". The widgets keep their marks whole.

`FTWShared/Charts/PlanDial.swift` holds the quarters, the sun, the words
and the rule for a finger; `FTWCharts/PlanDialFace.swift` draws. The
phone's plan view, its `energy.ftw.plan-dial` widget (StandBy small and
the lock screen's circle), the watch app and the watch's complication all
draw that one face. The plan view, "Plan ahead", opens on the dial; the
lanes are one tap away in the toolbar's Clock and Bars toggle (HannesB's
design, Fredrik 5 Dec 2026), and the phone keeps the viewer's choice. The
lanes put Now's strip over the whole plan, with the battery's level in a
row of its own. The dial has no strip under it (Fredrik, 30 Nov 2026:
the price chart stood on Now and on Plan, and the price card opens the
price): the dial takes the page's width, up to 400 pt, with its legend
right under it in one centred row or two and the cheapest line under
that, after a pill in the cheap third's ink, naming the cheapest two
hours of the whole plan ahead, the ones Now's and the lanes' sentence
name, marked on the face of the turn that holds them. HannesB drew the
rest to match the clock on 29 Nov 2026, and Fredrik took it: cards
follow, the pass the dial opens on, its three figures between hairlines
with a bar for the level it moves, and at its foot when the box planned;
today's money; the price; and the mode, "Plan · Careful", with the
planning style's scale in the sun's gold. HannesB's design (Fredrik,
5 Dec 2026) put today's money where the car's card stood, and the
plan's own worth left the pass's foot for it (the lanes keep it). Today's
money is the box's own row for today (`GET /api/savings/daily`): what
the day has cost so far beside a home with no solar or battery, and the
saving where the box's forecast puts it at midnight, or nothing until
midnight from a box without the forecast. The box gives no forecast of
the day's cost, so the cost says "so far". The card stands from the
first frame, redacted until today's row comes, and shows no other day's
figures, so the price and the mode under it never move. A copy kept on
this phone, or a quarter hour old, says when at its foot, as the savings
screen does, in a line that holds its room while fresh. The card opens
what the home saved. The pass's foot names no replan cadence: the box replans on its
own interval, which the owner sets, and as the day turns out. The pass
card keeps the pass while the batteries stray from the plan; the block
over it says what they do now (HannesB, 30 Nov 2026: the card flipped
to the sentence and back). A drag round the
ring costs one lookup per event, and only a change of quarter redraws,
and then only the hand, the orb and the middle; the face redraws when the finger
crosses the seam.

Now has a straight price card under its ring (HannesB's design, Fredrik
5 Dec 2026; `NowPrice`, tested). It shows a day of quarters: from
midnight until noon, then from twelve hours before the hour now runs in,
so eleven hours or more always lie ahead. The price is a staircase from
zero, in ink by its thirds where it has gone by and in the plan's colours
from now on, with gold for the battery giving power; the battery's runs
from now on form a band over it, and the hours every six stand under it
with NOW marked. A finger reads each quarter in the card's head: its
span, its price and what the plan does then, in the battery's word pair.
Each battery run in the band is a pass (`PlanPass`, proposal 5, picked by
Fredrik on 1 Nov 2026): a tap chooses one, which then stands in full
colour over a faint column of its colour. The pass card under the price
card gives its three figures, Battery, Level and Top price: when it runs,
what it does to the level, and the dearest price it meets. It opens on
the battery's run under way or next; with no pass, the sentence stays.
The car's windows colour the steps slate but have no lane in the band,
so on Now they are not passes. A new plan fades in only where it moved
the band or the steps' colour (`NowPrice.moved`).

### Charging

HannesB's design, approved by Fredrik on 5 Dec 2026 for TestFlight 1.2.
The tab holds, top to bottom: the car clock, the bar, a line when
something is off, the goal card, the estimated total, the level by hand
and the charger's controls. Its words are in Swedish and English.

1. **The car clock** is the plan dial's clock: twelve hours from now, the
   same scale, figures, hand, "NOW" and "+12 H", the same grey price
   ring, and a finger that runs past the seam turns to the next twelve
   hours. The car draws its own face over it (`CarDial` in
   `FTWShared/Charts`, `CarDialCard` in `FTW/Car/CarClock.swift`);
   `PlanDial` and its face do not change for it.
2. The band is the car's planned charge a quarter at a time, from the
   charger's `slots` (srcfl/ftw#2185), in `Theme.car` at `Theme.plan`,
   from four tenths to whole with the power against the most in the turn
   (at least 1 kW), and from three quarters up on a light ground. Each
   slot counts from its `startMs` for its `durationMs`; a slot may be a
   run of quarters. A box without slots draws its windows at their mean
   power, and a box that trimmed its slots draws its windows on past
   them. A plan never glows.
3. Inside the band the car's level is a ring, lit from twelve in
   `Theme.car`, in `ink2` when FTW guessed it, and dashed on to the
   level the box expects at the plan's end (`socPermille`); without the
   box's estimate there is no dashed part. The goal is a badge on the
   ring at its level. A finger drags it in steps of 5 %, from 10 to 100,
   and the lift sends one `car.goal.set`. On a box with `car.goals` the
   drag sets the next departure alone (Fredrik, 5 Dec 2026): a once goal
   (no `days`) at that departure's time, beside the weekly goals, which
   stay. A once goal runs at the next time of day it names, so it stands
   for a departure within a day; past that the badge does not drag. A
   box without `car.goals` gets the one goal with its time and days.
4. The middle says the level ("BATTERY 20 %", with ≈ for an estimate or
   a guess), the car's power, and two lines: what the car does now and
   the goal's time, or what it does next and from when ("NOW WAITS",
   "NEXT CHARGES 22:15"). Under a finger: the day, the price, what the
   plan does then, the level, and "OWN POWER" when the box split off
   the part it does not buy.
5. Only a charge the box confirms live glows: in the dark the level's
   lit arc breathes while the car draws power on a live reading; none in
   light or under Reduce Transparency, and still under Reduce Motion.
   The power, the word "charging" and the pill take the stream's EV
   field while it is live, at 0 W too, else the charger's own figure,
   live only while its read stands, as Now marks it
   (`LoadpointsModel.carPower`). A figure that is not live is grey and
   never says charging.

Under the clock, Plan · Charge now · Pause is one segmented bar with the
chosen segment in ink. It keeps the commands, confirmations and receipt
log of the old buttons. The line under it speaks only when something is
off (`EVText.statusNote`): the car stopped asking, the meter is silent,
the fuse holds it, a choice waits.

The goal card says "80 % by 07:00" and the day ("tomorrow Tuesday"), and
"only next time" after the day when the next departure's goal is a once
goal, with the level as a bar and the goal marked on it, "Only spare
solar" and Change. On a box with `car.goals` (srcfl/ftw#2186) Change
opens the goals per day: seven days in a row, each with its time and
level or "off"; Weekdays, Weekend and Every day choose a group; two wheels
set the time and − and + the level; Done sends the whole list as one
command. Above the days, "Every week" | "Only next time" (Fredrik, 5 Dec
2026): the second sets a once goal for the next departure with the same
wheels and level, names that departure's day, and leaves the week as it
was. The sheet opens there when the next goal is a once goal; its switch
removes it, and on "Every week" the once goal is named with Remove. A box
without `car.goals` opens the one goal's editor.

The estimated total is the box's `costMinor` for the car's plan, with the
energy and the price per kWh, in a dashed card; a box that sends no cost
shows none. The level by hand is a row that opens to the level chips and
± 5, open by default when the level is unknown.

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

Sourceful-owned client code uses LICENSE. Keep protocol contracts public
in Core and copy its Apache-2.0 snapshots here. Retain third-party notices
and the frozen source archive for earlier open releases. Do not publish
source archives or sourcemaps for future proprietary builds.
