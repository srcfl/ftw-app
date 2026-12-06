# What the drawing needs from Core

For the agent that works on `srcfl/ftw` (Core) and for whoever ports the
app. HannesB's design (`hannesb90/ftw-design`, `docs/` and `design/*.dc.html`)
shows things the app cannot draw from what the box sends today. For each of
them the app either draws what it can, draws a dash, or leaves the part out;
it **never invents a figure**. Each part below says what Core must send for
it to light up. Names are suggestions; Core owns the contract. Every live
field needs a freshness like the others.

## Hem

### Meter on the sun
Ten cells: production against the inverter's rating (`SOL_W / INV_W`).
- **Needs:** the PV system's rated AC power in W (the inverter's nominal
  output, summed over inverters), for example `pv_rated_w`, beside `pvW` in
  the stream or in site info.
- **App:** `NodeReading.meterPct` for `.solar` = `pvW / rated * 100`, capped
  at 100; with no rating, no meter. The battery's meter (its charge) and the
  grid's (the busiest phase's amps against the main fuse) are done.

### "Hemmet i korthet": three cards (`HomeCards`, `HomeGlance`)
**Bil** is built from what the app has (the charger's goal, ready time, plug
and pause). Two things are missing:
- Whether the goal is reached by the ready time, and the level that is:
  `goal_reachable` (bool) and `reach_pct`, per charger or car. With them the
  card shows `BIL · MAX`, the reachable level and `⚠ mål 80 %`
  (`HomeGlance.car(short:reachPct:)`).
- The first planned charging quarter ("22:30"): the cloud wire has
  `nextStartMs`; the live stream needs it too. Then the line reads
  `22:30 → 07:00`.

**Värme** (`HomeGlance.heat`) is left out until the box says the home has
rooms. From the heat plan (ADR 0012, `heatplan`) it needs:
- `house_temp_c` (the figure the drawing calls "20,8"), whether rooms exist,
  the quick mode (`away` with `away_until`, `boost` with `boost_until`, or
  following the house). The line is `på mål`, `hem sön 17` or `+1° · 3 h`.

**Natt** (`HomeGlance.night`, `NightSummary`) shows `–` and "väntar på
boxen" until Core sends the night, 22:00–07:00 of the last night on the
household clock:
- the card's figure and line: cost and saved (kr), or sold kWh and earned
  (kr), or solar kWh, or the car's kWh;
- a **kind** (bought cheap, sold at the peak, own sun, car charged: the
  drawing's `koper`, `saljer`, `sol`, `laddning`), chosen by Core;
- `title` and `lead` in the app's language, or the facts to build them
  (battery kWh and its cost, the average discharge value in öre/kWh);
- **lanes** per kind (car, battery, heat, sun): runs as minutes after 22:00,
  with whether the battery gave or stored;
- three **tiles** (value and label) and the night's **events** in time
  order ("22:30 Bilen började ladda · 7,4 kW").
Savings need the baseline History's savings already use; the night is its
22–07 slice.

### Idag / Imorgon on the price card
**Not done in the app yet**, and not waiting for Core. Nothing is needed from Core: tomorrow's prices arrive with the day-ahead
publication, around 13:00. Before then the card shows the dashed empty frame
and "Morgondagens priser finns tillgängliga efter kl 13:00".

## Laddning
- **`HINNER EJ`**: the same `goal_reachable` and `reach_pct`, and whether the
  charger is held at the main fuse (`SÄKRING 20 A`): `fuse_limited` (bool)
  per charger, with `fuse_a`.
- **`PROGNOS · PRIS ~13:00`**: whether the plan rests on estimated prices for
  tomorrow: `prices_forecast` (bool) on the plan.

## Värme tab
The whole tab needs the heat model (ADR 0012): rooms with `id`, `type`,
`floor` (`kallare`, `nere`, `uppe`), `temp`, `set` and `mode` (`pris`,
`fast`, `av`); the house model (`era`, `wall`, `roof`, `kallare`, `ev`,
`solar`, `over`); the quick modes, `away_until`, `boost_until`,
`hot_water_until`; and commands to set each. None of it is on the app wire.

## Not data, and not done
Type (Inter and JetBrains Mono) and the sheets' handle and white "Klar" are
the app's own work.
