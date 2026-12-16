package energy.ftw.shared

import energy.ftw.shared.charts.PlanDial
import energy.ftw.shared.charts.ZoneClock
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The plan ahead as the app leaves it for its widgets: what the box means
 * to do with the battery, when each car charges and to what level, and the
 * prices underneath. Written when a new plan arrives, read by the plan
 * widget and by Now.
 *
 * The record's JSON comes with the widgets (A9).
 */
public data class PlanEntry(
    /**
     * The battery's plan. Null when the box has sent none: "no plan yet"
     * is not "the battery rests".
     */
    val battery: List<Slot>?,
    val charges: List<Charge>,
    /** The prices under the plan, for the background. */
    val prices: List<PriceSlot>,
    val currency: String,
    /** The box said it could not plan and runs on safe defaults. */
    val boxStale: Boolean,
    /**
     * The household's time zone, as the box names it, so a widget reads
     * the clock the way the home does. Null in a record from before it was
     * kept.
     */
    val timeZone: String? = null,
    /**
     * Where the box's own solar forecast expects the panels to make power,
     * for the plan dial's sky. Null when the app has not read the forecast.
     */
    val daylight: Daylight? = null,
) : CacheValue {
    override val cacheVersion: Int get() = VERSION

    /**
     * The box has sent no plan for the battery or a car: there is none to
     * speak of, nor a time it was made.
     */
    val isUnplanned: Boolean get() = battery == null && charges.isEmpty()

    /** One slot of the box's plan for the battery. */
    public data class Slot(
        val startMs: Double,
        val durationMs: Double,
        /** Site sign: positive while the battery charges. */
        val batteryW: Double,
        /** The box's reason code, never prose. */
        val reason: String,
        /**
         * The level the plan leads the battery to by the end of the slot, in
         * percent. Null when the box did not say.
         */
        val levelPct: Double? = null,
        /**
         * What the box expects at the meter, site sign: negative while the
         * home sells. Null in a record from before it was kept.
         */
        val gridW: Double? = null,
    ) {
        /**
         * The watts of the battery's discharge the plan expects to leave
         * through the meter: what the home sells beyond its own use, up to
         * what the battery gives (Anders, 4 Nov 2026). The sun covers the
         * home first, so a battery that gives while the home sells sells
         * all it gives. Zero while it charges, waits or covers the home.
         */
        public val soldW: Double
            get() {
                val g = gridW
                if (!(batteryW < -PlanGlance.IDLE_W) || g == null || !(g < -PlanGlance.IDLE_W)) return 0.0
                return min(-batteryW, -g)
            }

        /** Most of what the battery gives leaves the home. */
        public val sells: Boolean get() = batteryW < -PlanGlance.IDLE_W && soldW * 2 >= -batteryW
    }

    /** One window in which a car is planned to charge. */
    public data class Charge(
        val loadpointID: String,
        val fromMs: Double,
        val toMs: Double,
        val energyWh: Double?,
        /** The level the car charges toward, whole percent. */
        val targetPct: Double?,
        /**
         * When the box means the car to reach it. Null when the box did not
         * say, and in a record from before it was kept.
         */
        val goalMs: Double? = null,
    )

    /**
     * Whether the car on [c]'s charger charges again after it. Then [c] is
     * a step on the way, and only the last window ends at the goal.
     */
    public fun chargesAgain(c: Charge): Boolean = charges.any { it.loadpointID == c.loadpointID && it.fromMs >= c.toMs }

    /** A stretch of time. */
    public data class Span(val fromMs: Double, val toMs: Double)

    /**
     * The stretch the solar forecast covers, the runs in it where it
     * expects the panels to make power, and how much in each of its steps.
     * The dial draws the sun as an area from that power.
     */
    public data class Daylight(
        val covered: Span,
        val sun: List<Span>,
        /**
         * The forecast's own steps with sun in them, and the watts it
         * expects. Null in a record kept before it travelled.
         */
        val power: List<Step>? = null,
    ) {
        /** One step of the forecast: from, to and the panels' watts. */
        public data class Step(val fromMs: Double, val toMs: Double, val w: Double)

        /** One of the forecast's slots: start, length and expected watts. */
        public data class Forecast(val startMs: Double, val durationMs: Double, val pvW: Double)

        public companion object {
            /** From the forecast's slots; null when there are none. */
            public fun of(slots: List<Forecast>): Daylight? {
                val sorted = slots.filter { it.durationMs > 0 }.sortedBy { it.startMs }
                val first = sorted.firstOrNull() ?: return null
                val last = sorted.last()
                val runs = ArrayList<Span>()
                val steps = ArrayList<Step>()
                for (s in sorted) {
                    if (!(s.pvW >= PlanDial.SUN_W)) continue
                    val end = s.startMs + s.durationMs
                    steps.add(Step(fromMs = s.startMs, toMs = end, w = s.pvW))
                    val open = runs.lastOrNull()
                    if (open != null && s.startMs <= open.toMs + 1) {
                        runs[runs.size - 1] = open.copy(toMs = max(open.toMs, end))
                    } else {
                        runs.add(Span(fromMs = s.startMs, toMs = end))
                    }
                }
                return Daylight(covered = Span(fromMs = first.startMs, toMs = last.startMs + last.durationMs), sun = runs, power = steps)
            }
        }
    }

    public companion object {
        /** The record lives at "plan-<siteId>". */
        public const val NAME: String = "plan"

        /** Bumped when the shape changes. A record of another shape is not read. */
        public const val VERSION: Int = 1
    }
}

/**
 * The plan at a glance: what happens over the next hours, in one line and
 * as a few events, worked out from a [PlanEntry] alone so Now and the
 * widget say the same thing.
 *
 * A plan is intent, not prophecy: the box replans every quarter of an hour.
 * So a plan read from the cache goes grey after [STALE_AFTER_MS], says how
 * old it is, and stops saying "now".
 *
 * Swift takes a `Calendar`; here the household's zone does its work.
 */
public object PlanGlance {
    public const val HORIZON_MS: Double = 12 * 3_600_000.0

    /**
     * Past this, a cached plan is old. The box replans every quarter hour;
     * an hour is four plans ago.
     */
    public const val STALE_AFTER_MS: Double = 60 * 60_000.0

    /** Below this the battery rests, as the box's own plan reads it. */
    internal const val IDLE_W: Double = 100.0

    /** A cheapest block worth naming is this much below the average ahead. */
    internal const val CHEAP_SHARE: Double = 0.85

    /**
     * A screen marks the minute, and the box starts its plan at the second
     * it made it: something starting within the minute is happening now.
     */
    internal const val GRACE_MS: Double = 60_000.0

    public enum class Kind(public val raw: String) { CAR("car"), CHARGE("charge"), DISCHARGE("discharge"), CHEAP("cheap") }

    public data class Event(
        val kind: Kind,
        val startMs: Double,
        val endMs: Double,
        /** The most the battery or car moves in it, never signed. */
        val peakW: Double? = null,
        val targetPct: Double? = null,
        val energyWh: Double? = null,
        /** The box's reason code for the battery's first slot in it. */
        val reason: String? = null,
        /** Where the battery's run leaves it, in percent, when the box said. */
        val endLevelPct: Double? = null,
        /** When the car is meant to reach [targetPct], when the box said. */
        val goalMs: Double? = null,
        /**
         * The car charges again after this window, so it ends short of
         * [targetPct]: a step toward it, not where the car gets there.
         */
        val chargesAgain: Boolean = false,
    ) {
        public val id: String get() = "${kind.raw}-${startMs.toLong()}"
    }

    /**
     * What happens between [fromMs] and [toMs], in order: the battery's
     * runs of charging and giving power, each car's windows, and the
     * cheapest two hours when they stand out. A run under way starts at
     * [fromMs]; one that goes on past [toMs] keeps its own end, so a time
     * on screen is always one the box planned.
     */
    public fun events(entry: PlanEntry, fromMs: Double, toMs: Double): List<Event> {
        val t = fromMs
        val end = toMs
        val out = ArrayList<Event>()
        // Every slot still to come, so a run that starts inside the window
        // keeps the end the box gave it.
        val slots = (entry.battery ?: emptyList()).filter { it.startMs + it.durationMs > t }.sortedBy { it.startMs }
        var i = 0
        while (i < slots.size) {
            val kind = action(slots[i].batteryW)
            var j = i
            var peak = abs(slots[i].batteryW)
            while (j + 1 < slots.size && action(slots[j + 1].batteryW) == kind && slots[j + 1].startMs <= slots[j].startMs + slots[j].durationMs + 1) {
                j += 1
                peak = max(peak, abs(slots[j].batteryW))
            }
            if (kind != null && slots[i].startMs < end) {
                out.add(Event(kind = kind, startMs = max(t, slots[i].startMs), endMs = slots[j].startMs + slots[j].durationMs, peakW = peak, reason = slots[i].reason, endLevelPct = slots[j].levelPct))
            }
            i = j + 1
        }
        for (c in entry.charges) {
            if (!(c.toMs > t && c.fromMs < end)) continue
            val watts = c.energyWh?.let { it * 3_600_000 / max(1.0, c.toMs - c.fromMs) }
            out.add(
                Event(
                    kind = Kind.CAR, startMs = max(t, c.fromMs), endMs = c.toMs, peakW = watts, targetPct = c.targetPct, energyWh = c.energyWh,
                    goalMs = c.goalMs, chargesAgain = entry.chargesAgain(c),
                ),
            )
        }
        cheapest(entry, t, end)?.let { out.add(it) }
        return out.sortedWith(compareBy<Event>({ it.startMs }, { it.kind.raw }))
    }

    /**
     * Where the plan the box sent ends, for the plan view's lanes: its last
     * battery slot or car window, at least [HORIZON_MS] on, and never past
     * the end of tomorrow, so a clock on it reads as today or tomorrow. The
     * box plans over every published price, so in the evening this is
     * tomorrow's last priced quarter.
     */
    public fun reach(entry: PlanEntry, fromMs: Double, zone: ZoneId): Double {
        val t = fromMs
        val ends = (entry.battery ?: emptyList()).map { it.startMs + it.durationMs } + entry.charges.map { it.toMs }
        val clock = ZoneClock.of(zone)
        val tomorrowEnds = clock.plusDaysMs(clock.startOfDayMs(t), 2)
        return max(t + HORIZON_MS, min(ends.maxOrNull() ?: t, tomorrowEnds))
    }

    internal fun action(w: Double): Kind? = if (w > IDLE_W) Kind.CHARGE else if (w < -IDLE_W) Kind.DISCHARGE else null

    /** The cheapest two hours ahead, when they stand out from the rest. */
    internal fun cheapest(entry: PlanEntry, t: Double, end: Double): Event? {
        val ahead = entry.prices.filter { it.startMs + it.durationMs > t && it.startMs < end && it.totalMinor.isFinite() }.sortedBy { it.startMs }
        if (ahead.size < 2) return null
        val block = PriceStrip.bestBlock(ahead, hours = 2.0, cheapest = true) ?: return null
        val mean = ahead.map { it.totalMinor }.sum() / ahead.size
        if (!(block.meanMinor < mean * CHEAP_SHARE || block.meanMinor < 0)) return null
        return Event(kind = Kind.CHEAP, startMs = max(t, block.startMs), endMs = block.endMs)
    }

    // What a screen shows

    public enum class State {
        /** The app has left no plan: not paired, or signed out. */
        NOTHING,

        /** A plan this recent says what happens now. */
        PLAN,

        /**
         * The plan is older than [STALE_AFTER_MS], or from a box this phone
         * cannot reach: grey, dated, no "now".
         */
        OLD,

        /** The box itself could not plan. */
        BOX_STALE,

        /**
         * The box has not answered yet and this phone kept no plan: the
         * shape of the card, and no sentence about a plan that may exist.
         */
        WAITING,
    }

    public data class Moment(
        val atMs: Double,
        val state: State,
        val readAtMs: Double?,
        /** Where the moment looks to: [HORIZON_MS] on, or for the plan view's lanes the whole plan ([reach]). */
        val toMs: Double,
        /** Everything up to [toMs], in order. */
        val events: List<Event>,
        /** The prices under the plan, as bars from [atMs] on. */
        val backdrop: List<PriceStrip.Bar>,
        val currency: String,
        /** The plan in one line: "02–05 car charges to 80 % · cheapest 02–04". */
        val summary: String,
        /** The first thing the box will do, or is doing. */
        val next: Event?,
        /** "Now", or the clock it starts at. */
        val nextWhen: String?,
        /** "Car charges to 80 %" */
        val nextWhat: String?,
        /** "until 04:47" */
        val nextUntil: String?,
        /** "cheapest 02–04", when the hours ahead have a cheap stretch. */
        val cheapText: String?,
        /** The one thing that comes after [next], the car first, and the cheap hours. Null when nothing does. */
        val laterText: String?,
        /** "Planned 14:05", or "Plan from 14:05 · open FTW" once old. */
        val ageText: String?,
        /**
         * Now's strip in one sentence: the next thing the box will do and
         * what follows. "Battery gives power until 21:15, then stores
         * 22:00."
         */
        val nextText: String,
        /**
         * [nextText] cut short, each form one clause less, for a screen with
         * no room for the whole: the first sentence alone, then without
         * where it leaves the battery, then without its reason. Empty when
         * the sentence has nothing to drop.
         */
        val nextShorter: List<String>,
        /**
         * The plan under the dial in up to three sentences: the battery's
         * next two moves and the car's charge, each with its reason. The
         * verbs are marked so they can take their colour.
         */
        val story: List<Phrase>,
        /** The battery's planned level at the end of each slot ahead, for a ghost line over the lanes. Empty when the box did not say. */
        val levels: List<LevelPoint>,
        /**
         * Where most of what the battery gives leaves the home, up to
         * [toMs]: the lanes draw it in the grid's colour, as Now's strip.
         */
        val sold: List<PlanEntry.Span> = emptyList(),
        /** The zone the clock in this moment is read in. */
        val timeZone: ZoneId,
    ) {
        public val isGrey: Boolean get() = state != State.PLAN

        /**
         * The widgets and the watch keep a kept plan's colours, dated, for
         * as long as it covers now; only a box that could not plan, or no
         * plan at all, is drawn in ink (Fredrik, 23 Nov 2026: Hannes's
         * widgets lost their colour an hour after he closed the app).
         */
        public val drawsInk: Boolean get() = state != State.PLAN && state != State.OLD

        /**
         * A run cut where the home starts and stops selling most of what
         * the battery gives ([sold]), each part with whether it sells, so
         * a lane draws gold and magenta as Now's strip.
         */
        public fun parts(e: Event): List<Part> {
            val run = PlanEntry.Span(fromMs = e.startMs, toMs = max(e.startMs, e.endMs))
            if (e.kind != Kind.DISCHARGE) return listOf(Part(run, sells = false))
            val out = ArrayList<Part>()
            var at = run.fromMs
            for (s in sold) {
                if (!(s.toMs > run.fromMs && s.fromMs < run.toMs)) continue
                val lo = max(s.fromMs, at)
                val hi = min(s.toMs, run.toMs)
                if (!(hi > lo)) continue
                if (lo > at) out.add(Part(PlanEntry.Span(fromMs = at, toMs = lo), sells = false))
                out.add(Part(PlanEntry.Span(fromMs = lo, toMs = hi), sells = true))
                at = hi
            }
            if (at < run.toMs) out.add(Part(PlanEntry.Span(fromMs = at, toMs = run.toMs), sells = false))
            return out
        }

        /** Waiting with nothing to say yet: the line is drawn as its shape. */
        public val placeholder: Boolean get() = state == State.WAITING && summary == PlanWord.READING.text

        /**
         * "now–20:45", "23:15–24:00", or "tomorrow 21:00–22:30" where the
         * clock alone would read as later today: the day once, before the
         * start.
         */
        public fun times(e: Event): String {
            val clock = Clock(timeZone)
            val start = if (started(e, atMs)) PlanWord.NOW_LOWER.text else ahead(e.startMs, asEnd = false, from = atMs, clock = clock)
            return "$start–${clock.wall(e.endMs, asEnd = true).hm}"
        }
    }

    /** One part of a run on a lane, and whether the home sells most of what the battery gives in it. */
    public data class Part(val span: PlanEntry.Span, val sells: Boolean)

    /** The widget's timeline: one moment now, one at every start and end ahead, and one where the plan turns old. */
    public fun moments(read: CacheRead<PlanEntry>?, nowMs: Double, zone: ZoneId? = null): List<Moment> {
        val tz = zone ?: householdZone(read?.value?.timeZone)
        if (read == null) return listOf(moment(null, atMs = nowMs, zone = tz))
        val edges = HashSet<Double>()
        for (e in events(read.value, fromMs = nowMs, toMs = nowMs + HORIZON_MS)) {
            edges.add(e.startMs)
            edges.add(e.endMs)
        }
        edges.add(read.record.readAtMs + STALE_AFTER_MS)
        val ahead = edges.filter { it > nowMs && it <= nowMs + HORIZON_MS }.sorted()
        return (listOf(nowMs) + ahead).map { moment(read, atMs = it, zone = tz) }
    }

    public fun moment(read: CacheRead<PlanEntry>?, atMs: Double, zone: ZoneId? = null): Moment {
        val tz = zone ?: householdZone(read?.value?.timeZone)
        if (read == null) {
            return Moment(
                atMs = atMs, state = State.NOTHING, readAtMs = null, toMs = atMs + HORIZON_MS, events = emptyList(), backdrop = emptyList(), currency = "",
                summary = PlanWord.OPEN_TO_SEE.text, next = null, nextWhen = null, nextWhat = null, nextUntil = null, cheapText = null, laterText = null,
                ageText = null, nextText = PlanWord.OPEN_TO_SEE.text, nextShorter = emptyList(), story = emptyList(), levels = emptyList(), timeZone = tz,
            )
        }
        return moment(read.value, state(read, atMs), read.record.readAtMs, atMs, tz)
    }

    /**
     * What a kept plan is at [atMs]: old an hour after it was read, and
     * nothing to go by when the box could not plan.
     */
    internal fun state(read: CacheRead<PlanEntry>, atMs: Double): State {
        val old = atMs - read.record.readAtMs >= STALE_AFTER_MS
        return if (read.value.boxStale || read.srcState == SourceState.STALE) State.BOX_STALE else if (old) State.OLD else State.PLAN
    }

    /**
     * The kept plan for colouring at [atMs], as the plan widget draws it:
     * a recent plan and an old one alike, since the widgets date it; null
     * when the box could not plan. The price widget and the watch colour
     * their bars by it.
     */
    public fun inColour(read: CacheRead<PlanEntry>?, atMs: Double): PlanEntry? {
        if (read == null) return null
        val s = state(read, atMs)
        return if (s == State.PLAN || s == State.OLD) read.value else null
    }

    /** Now's own reading, straight from the session: never old. [whole] looks over the whole plan rather than [HORIZON_MS], for the lanes. */
    public fun live(entry: PlanEntry, nowMs: Double, zone: ZoneId? = null, whole: Boolean = false): Moment =
        moment(entry, if (entry.boxStale) State.BOX_STALE else State.PLAN, null, nowMs, zone ?: householdZone(entry.timeZone), whole = whole)

    /**
     * A plan this phone kept from an earlier launch, inside the app until
     * the box answers: dated "Planned 14:05", and grey once old. From a box
     * this phone cannot reach, it is old at once: the box may have planned
     * again since.
     */
    public fun kept(entry: PlanEntry, readAtMs: Double, nowMs: Double, unreachable: Boolean = false, zone: ZoneId? = null, whole: Boolean = false): Moment {
        val state = if (entry.boxStale) State.BOX_STALE else if (unreachable || nowMs - readAtMs >= STALE_AFTER_MS) State.OLD else State.PLAN
        return moment(entry, state, readAtMs, nowMs, zone ?: householdZone(entry.timeZone), inApp = true, whole = whole)
    }

    /** Before the box's first answer, with no plan kept. [note] says what happens instead, when something does. */
    public fun waiting(entry: PlanEntry, nowMs: Double, note: String? = null, zone: ZoneId? = null, whole: Boolean = false): Moment {
        val m = moment(entry, State.WAITING, null, nowMs, zone ?: householdZone(entry.timeZone), whole = whole)
        if (note == null) return m
        return m.copy(
            readAtMs = null, summary = note, next = null, nextWhen = null, nextWhat = null, nextUntil = null, cheapText = null, laterText = null,
            ageText = null, nextText = note, nextShorter = emptyList(), story = emptyList(),
        )
    }

    private fun moment(entry: PlanEntry, state: State, readAtMs: Double?, t: Double, zone: ZoneId, inApp: Boolean = false, whole: Boolean = false): Moment {
        val clock = Clock(zone)
        val end = if (whole) reach(entry, fromMs = t, zone = zone) else t + HORIZON_MS
        val list = events(entry, fromMs = t, toMs = end)
        val actions = list.filter { it.kind != Kind.CHEAP }
        val under = entry.prices.filter { it.startMs + it.durationMs > t && it.startMs < end }
        val backdrop = PriceStrip.summary(Prices(zone = "", currency = entry.currency, slots = under, stale = false), nowMs = t).bars

        val age = readAtMs?.takeUnless { entry.isUnplanned }?.let {
            // Only a widget sends the reader to the app for a newer plan.
            if (state == State.OLD && !inApp) PlanWord.PLAN_FROM.format(clock.at(it, asEnd = false, from = t)) else PlanWord.PLANNED.format(clock.at(it, asEnd = false, from = t))
        }

        val summary: String
        val nextText: String
        var nextShorter: List<String> = emptyList()
        when (state) {
            State.NOTHING -> {
                summary = PlanWord.OPEN_TO_SEE.text
                nextText = summary
            }
            State.BOX_STALE -> {
                summary = PlanWord.BOX_STALE.text
                nextText = summary
            }
            State.WAITING -> {
                summary = PlanWord.READING.text
                nextText = summary
            }
            State.PLAN, State.OLD -> {
                if (entry.isUnplanned) {
                    summary = PlanWord.NO_PLAN_YET.text
                    nextText = summary
                } else {
                    summary = line(list, t, clock, ongoingIsNow = state == State.PLAN)
                    nextText = sentence(list, entry, t, clock, ongoingIsNow = state == State.PLAN)
                    nextShorter = shorter(list, entry, t, clock, ongoingIsNow = state == State.PLAN, whole = nextText)
                }
            }
        }

        // An old plan does not say what happens now: it may not.
        val next = if (state == State.PLAN) actions.firstOrNull() else null
        return Moment(
            atMs = t,
            state = state,
            readAtMs = readAtMs,
            toMs = end,
            events = list,
            backdrop = backdrop,
            currency = entry.currency,
            summary = summary,
            next = next,
            nextWhen = next?.let { if (it.startMs <= t + GRACE_MS) PlanWord.NOW.text else ahead(it.startMs, asEnd = false, from = t, clock = clock) },
            nextWhat = next?.let { what(it) },
            nextUntil = next?.let { PlanWord.UNTIL.format(ahead(it.endMs, asEnd = true, from = t, clock = clock)) },
            cheapText = if (state == State.NOTHING || state == State.WAITING) null else list.firstOrNull { it.kind == Kind.CHEAP }?.let { PlanWord.CHEAPEST.format(range(it, t, clock, ongoingIsNow = state == State.PLAN)) },
            laterText = next?.let { n ->
                val rest = list.filter { it != n }
                if (rest.isEmpty()) null else line(rest, t, clock, ongoingIsNow = true, most = 1)
            },
            ageText = age,
            nextText = nextText,
            nextShorter = nextShorter,
            story = if (state == State.PLAN || state == State.OLD) story(list, entry, t, clock, ongoingIsNow = state == State.PLAN) else emptyList(),
            levels = (entry.battery ?: emptyList()).filter { it.startMs + it.durationMs > t && it.startMs < end }
                .mapNotNull { s -> s.levelPct?.let { LevelPoint(ms = s.startMs + s.durationMs, pct = it) } },
            sold = sold(entry, fromMs = t, toMs = end),
            timeZone = zone,
        )
    }

    /**
     * The stretches from [fromMs] to [toMs] in which most of what the
     * battery gives leaves the home ([PlanEntry.Slot.sells]), touching
     * slots joined.
     */
    internal fun sold(entry: PlanEntry, fromMs: Double, toMs: Double): List<PlanEntry.Span> {
        val a = fromMs
        val b = toMs
        val out = ArrayList<PlanEntry.Span>()
        for (s in (entry.battery ?: emptyList()).sortedBy { it.startMs }) {
            if (!s.sells) continue
            val lo = max(a, s.startMs)
            val hi = min(b, s.startMs + s.durationMs)
            if (!(hi > lo)) continue
            val last = out.lastOrNull()
            if (last != null && last.toMs >= lo) {
                out[out.size - 1] = last.copy(toMs = max(last.toMs, hi))
            } else {
                out.add(PlanEntry.Span(fromMs = lo, toMs = hi))
            }
        }
        return out
    }

    /**
     * "02–05 car charges to 80 % · 06–09 battery gives power · cheapest
     * 02–04": the car's next charge and the battery's next move, in the
     * order they happen, then the cheap hours. Without a car, the battery's
     * next two moves, said once when they are the same: "now–20:45 and
     * 21:00–21:30 battery gives power".
     */
    internal fun line(events: List<Event>, t: Double, clock: Clock, ongoingIsNow: Boolean, most: Int = 2): String {
        val car = events.firstOrNull { it.kind == Kind.CAR }
        val battery = events.filter { it.kind == Kind.CHARGE || it.kind == Kind.DISCHARGE }.take(if (car == null) most else most - 1)
        val actions = (listOfNotNull(car) + battery).sortedBy { it.startMs }
        val runs = ArrayList<Pair<Event, String>>()
        for (e in actions) {
            val w = range(e, t, clock, ongoingIsNow)
            val last = runs.lastOrNull()
            if (last != null && last.first.kind == e.kind && (e.kind == Kind.CHARGE || e.kind == Kind.DISCHARGE)) {
                runs[runs.size - 1] = last.first to PlanWord.BOTH.format(last.second, w)
            } else {
                runs.add(e to w)
            }
        }
        val parts = runs.map { (e, w) ->
            when (e.kind) {
                Kind.CAR -> {
                    val pct = e.targetPct
                    if (pct == null) PlanWord.CAR_CHARGES.format(w) else (if (e.chargesAgain) PlanWord.CAR_CHARGES_TOWARD else PlanWord.CAR_CHARGES_TO).format(w, percent(pct))
                }
                Kind.CHARGE -> PlanWord.BATTERY_CHARGES.format(w)
                Kind.DISCHARGE -> PlanWord.BATTERY_GIVES.format(w)
                Kind.CHEAP -> ""
            }
        }.toMutableList()
        if (parts.isEmpty()) parts.add(PlanWord.NOTHING_PLANNED.text)
        events.firstOrNull { it.kind == Kind.CHEAP }?.let { parts.add(PlanWord.CHEAPEST.format(range(it, t, clock, ongoingIsNow))) }
        return parts.joinToString(" · ")
    }

    /** The battery's planned level at a moment, in percent. */
    public data class LevelPoint(val ms: Double, val pct: Double)

    /**
     * One sentence about the plan, with its verb marked: the words in turns
     * plain and marked, so a screen can colour what the battery or the car
     * does. "Battery *gives power* until 23:30, when power costs up to 465
     * öre."
     */
    public data class Phrase(
        val kind: Kind,
        /** Even entries are plain, odd entries are the verb. */
        val parts: List<String>,
    ) {
        internal constructor(kind: Kind, marked: String) : this(kind, marked.split("*"))

        public val plain: String get() = parts.joinToString("")
    }

    /**
     * Now's strip: the next thing the box will do and why, then the one
     * after it and why. "Battery gives power until 23:30, when power costs
     * up to 465 öre. Then stores 03:45 for 297 öre." A thing under way says
     * until when; one to come says when it runs. The second names its
     * subject when that changes. A plan that may no longer hold
     * ([ongoingIsNow] false) never says "until".
     */
    internal fun sentence(events: List<Event>, entry: PlanEntry, t: Double, clock: Clock, ongoingIsNow: Boolean): String {
        val actions = events.filter { it.kind != Kind.CHEAP }
        val first = actions.firstOrNull() ?: return PlanWord.NOTHING_PLANNED.text
        var text = clause(first, entry, t, clock, ongoingIsNow, level = isNews(first, entry, t)).plain
        val then = actions.drop(1).firstOrNull()
        if (then != null) {
            val w = ahead(then.startMs, asEnd = false, from = t, clock = clock)
            val battery = first.kind == Kind.CHARGE || first.kind == Kind.DISCHARGE
            val lead = when (then.kind) {
                Kind.CHARGE -> if (battery) PlanWord.THEN_STORES else PlanWord.THEN_BATTERY_STORES
                Kind.DISCHARGE -> if (battery) PlanWord.THEN_GIVES else PlanWord.THEN_BATTERY_GIVES
                Kind.CAR, Kind.CHEAP -> PlanWord.THEN_CAR
            }
            text += " " + Phrase(then.kind, PlanWord.SENTENCE.format(why(then, lead.format(w), entry, t, clock))).plain
        }
        return text
    }

    /**
     * The first sentence of [sentence] alone, then without where it leaves
     * the battery, then without its reason: each shorter than the last,
     * none the same as the whole.
     */
    internal fun shorter(events: List<Event>, entry: PlanEntry, t: Double, clock: Clock, ongoingIsNow: Boolean, whole: String): List<String> {
        val first = events.firstOrNull { it.kind != Kind.CHEAP } ?: return emptyList()
        val forms = listOf(
            clause(first, entry, t, clock, ongoingIsNow, level = isNews(first, entry, t)),
            clause(first, entry, t, clock, ongoingIsNow, level = false),
            clause(first, entry, t, clock, ongoingIsNow, level = false, reason = false),
        ).map { it.plain }
        val out = ArrayList<String>()
        for (f in forms) if (characters(f) < characters(out.lastOrNull() ?: whole)) out.add(f)
        return out
    }

    /** A sentence's length as Swift counts it. */
    private fun characters(s: String): Int = s.codePointCount(0, s.length)

    /**
     * The plan under the dial: the battery's next two moves and the car's
     * next charge, in the order they happen, a sentence each, each with its
     * reason.
     */
    internal fun story(events: List<Event>, entry: PlanEntry, t: Double, clock: Clock, ongoingIsNow: Boolean): List<Phrase> {
        val battery = events.filter { it.kind == Kind.CHARGE || it.kind == Kind.DISCHARGE }.take(2)
        val car = events.firstOrNull { it.kind == Kind.CAR }
        return (battery + listOfNotNull(car)).sortedBy { it.startMs }.map { clause(it, entry, t, clock, ongoingIsNow) }
    }

    /**
     * Whether where a battery run leaves the battery is news on a line with
     * no room for more: a run that empties it to the lowest point of the
     * hours ahead, or one that fills it.
     */
    internal fun isNews(e: Event, entry: PlanEntry, t: Double): Boolean {
        val end = e.endLevelPct ?: return false
        return when (e.kind) {
            Kind.CHARGE -> end >= 98
            Kind.DISCHARGE -> {
                val ahead = (entry.battery ?: emptyList()).filter { it.startMs + it.durationMs > t && it.startMs < t + HORIZON_MS }.mapNotNull { it.levelPct }
                ahead.minOrNull()?.let { end <= it + 2 } ?: false
            }
            Kind.CAR, Kind.CHEAP -> false
        }
    }

    /**
     * One event as a sentence with its verb marked and its reason, and for
     * a battery run where it leaves the battery. [level] and [reason] false
     * leave those out.
     */
    internal fun clause(e: Event, entry: PlanEntry, t: Double, clock: Clock, ongoingIsNow: Boolean, level: Boolean = true, reason: Boolean = true): Phrase {
        val start = ahead(e.startMs, asEnd = false, from = t, clock = clock)
        val end = ahead(e.endMs, asEnd = true, from = t, clock = clock)
        // "17:15–23:30", or "tomorrow 02:00–05:00": the day once.
        val span = "$start–${clock.wall(e.endMs, asEnd = true).hm}"
        val under = started(e, t) && ongoingIsNow
        val lead = when (e.kind) {
            Kind.CHARGE -> if (under) PlanWord.STORES_UNTIL.format(end) else PlanWord.STORES_AT.format(span)
            Kind.DISCHARGE -> if (under) PlanWord.GIVES_UNTIL.format(end) else PlanWord.GIVES_AT.format(span)
            Kind.CAR, Kind.CHEAP -> if (under) PlanWord.CAR_UNTIL.format(end) else PlanWord.CAR_AT.format(span)
        }
        var text = if (reason) why(e, lead, entry, t, clock) else lead
        val pct = e.endLevelPct
        if (level && pct != null && (e.kind == Kind.CHARGE || e.kind == Kind.DISCHARGE)) {
            text = (if (e.kind == Kind.CHARGE) PlanWord.LEVEL_UP else PlanWord.LEVEL_DOWN).format(text, percent(pct))
        }
        return Phrase(e.kind, PlanWord.SENTENCE.format(text))
    }

    /**
     * The box's reason, said as what drives it: the price when power is
     * dear or cheap, the sun, selling, the grid limit, or the car's goal. A
     * reason with no price to show leaves the clause as it is.
     *
     * A car window with more after it does not take the car to its goal,
     * so it says the goal is still ahead, and when: "Car charges
     * 14:00–14:15 and later, toward 100 % by Sun 17:00." Erik read "to
     * 100 %" after a quarter of an hour as all the charging there was (31
     * Oct 2026).
     */
    internal fun why(e: Event, lead: String, entry: PlanEntry, t: Double, clock: Clock): String {
        if (e.kind == Kind.CAR) {
            val pct = e.targetPct ?: return lead
            if (!e.chargesAgain) return PlanWord.TO_PERCENT.format(lead, percent(pct))
            val by = e.goalMs
            if (by == null || !(by > e.endMs)) return PlanWord.TOWARD_LATER.format(lead, percent(pct))
            return PlanWord.TOWARD_LATER_BY.format(lead, percent(pct), clock.at(by, asEnd = true, from = t))
        }
        val under = entry.prices.filter { it.totalMinor.isFinite() && it.startMs < e.endMs && it.startMs + it.durationMs > e.startMs }
        fun price(minor: Double): String = Words.decimal(PriceStrip.text(abs(minor), entry.currency)) + " " + PriceUnits.unit(entry.currency).label
        return when {
            e.kind == Kind.DISCHARGE && e.reason == "export_paid" -> PlanWord.WHY_SELL.format(lead)
            e.kind == Kind.DISCHARGE && e.reason == "peak_shaving" -> PlanWord.WHY_LIMIT.format(lead)
            e.kind == Kind.DISCHARGE -> {
                val top = under.maxOfOrNull { it.totalMinor } ?: return lead
                PlanWord.WHY_DEAR.format(lead, price(top))
            }
            e.kind == Kind.CHARGE && e.reason == "solar_surplus" -> PlanWord.WHY_SUN.format(lead)
            e.kind == Kind.CHARGE -> {
                if (under.isEmpty()) return lead
                val mean = under.map { it.totalMinor }.sum() / under.size
                if (mean < 0) PlanWord.WHY_PAID.format(lead) else PlanWord.WHY_CHEAP.format(lead, price(mean))
            }
            else -> lead
        }
    }

    /**
     * What a new plan moved, in one line: "New plan 16:53: stores 22:45
     * instead of 03:45." The first move that changed, by when it starts: a
     * run of the battery's charging, its giving power or the car's charge,
     * moved, new or gone, or one that starts as before and ends earlier or
     * later inside the twelve hours. Every run of a kind counts, not only
     * the first: a run under way starts now in both plans, so a later one,
     * or its end, may be what moved. Null when nothing a person would see
     * moved.
     */
    public fun moved(old: PlanEntry, new: PlanEntry, atMs: Double, zone: ZoneId? = null): String? {
        val t = atMs
        val clock = Clock(zone ?: householdZone(new.timeZone))
        val before = events(old, fromMs = t, toMs = t + HORIZON_MS).filter { it.kind != Kind.CHEAP }
        val after = events(new, fromMs = t, toMs = t + HORIZON_MS).filter { it.kind != Kind.CHEAP }
        val made = ahead(t, asEnd = false, from = t, clock = clock)
        fun word(k: Kind): String = when (k) {
            Kind.CHARGE -> PlanWord.STORES.text
            Kind.DISCHARGE -> PlanWord.GIVES.text
            Kind.CAR, Kind.CHEAP -> PlanWord.CAR_CHARGES_WORD.text
        }
        fun at(e: Event): String = ahead(e.startMs, asEnd = false, from = t, clock = clock)
        val lines = ArrayList<Pair<Double, String>>()
        for (kind in listOf(Kind.CHARGE, Kind.DISCHARGE, Kind.CAR)) {
            // The earliest run that left and the earliest that came: a run
            // that starts within a minute of one in the other plan stayed.
            val was = before.filter { it.kind == kind }
            val now = after.filter { it.kind == kind }
            fun stayed(e: Event, other: List<Event>): Boolean = other.any { abs(it.startMs - e.startMs) < 60_000 }
            val gone = was.firstOrNull { !stayed(it, now) }
            val came = now.firstOrNull { !stayed(it, was) }
            when {
                gone != null && came != null -> lines.add(min(gone.startMs, came.startMs) to PlanWord.MOVED_INSTEAD.format(made, word(kind), at(came), at(gone)))
                came != null -> lines.add(came.startMs to PlanWord.MOVED_NEW.format(made, word(kind), at(came)))
                gone != null -> lines.add(gone.startMs to PlanWord.MOVED_GONE.format(made, word(kind), at(gone)))
            }
            // A run that stayed but ends at another time, where the twelve
            // hours show its end. Runs pair one to one, those that kept
            // their end first, so two cars that start together each keep
            // their own.
            val free = now.indices.toMutableList()
            fun take(a: Event, sameEnd: Boolean): Event? {
                val k = free.indexOfFirst { i -> abs(now[i].startMs - a.startMs) < 60_000 && (!sameEnd || abs(now[i].endMs - a.endMs) < 60_000) }
                if (k < 0) return null
                return now[free.removeAt(k)]
            }
            val ended = ArrayList<Event>()
            for (a in was) if (take(a, sameEnd = true) == null) ended.add(a)
            for (a in ended) {
                val b = take(a, sameEnd = false) ?: continue
                val first = min(a.endMs, b.endMs)
                if (!(first < t + HORIZON_MS)) continue
                fun until(e: Event): String = ahead(e.endMs, asEnd = true, from = t, clock = clock)
                lines.add(first to PlanWord.MOVED_UNTIL.format(made, word(kind), until(b), until(a)))
                break
            }
        }
        return lines.minByOrNull { it.first }?.second
    }

    /**
     * "02–05", "02:15–04:47", "now–05". Tomorrow is named only when the
     * clock alone would read as later today, as the price widget does: at
     * 20:00 "02–04" can only be tonight, at 14:00 "15–17" cannot.
     */
    internal fun range(e: Event, t: Double, clock: Clock, ongoingIsNow: Boolean): String {
        val a = clock.wall(e.startMs, asEnd = false)
        val b = clock.wall(e.endMs, asEnd = true)
        val whole = a.minute == 0 && b.minute == 0
        fun short(w: Clock.Wall): String = if (whole) Clock.two(w.hour) else w.hm
        val start = if (e.startMs <= t + GRACE_MS && ongoingIsNow) PlanWord.NOW_LOWER.text else short(a)
        val text = "$start–${short(b)}"
        val now = clock.wall(t, asEnd = false)
        if (!(e.startMs > t && a.day > now.day && later(a, now))) return text
        return GlanceWord.TOMORROW.format(text)
    }

    /** Whether [e] is under way at [t], give or take the minute a screen marks. */
    public fun started(e: Event, t: Double): Boolean = e.startMs <= t + GRACE_MS

    /** "01:00", or "tomorrow 15:00" where the clock alone would read as later today. */
    internal fun ahead(ms: Double, asEnd: Boolean, from: Double, clock: Clock): String {
        val a = clock.wall(ms, asEnd)
        val now = clock.wall(from, asEnd = false)
        if (!(a.day > now.day && later(a, now))) return a.hm
        return GlanceWord.TOMORROW.format(a.hm)
    }

    /** Swift's `(a.hour, a.minute) >= (b.hour, b.minute)`. */
    private fun later(a: Clock.Wall, b: Clock.Wall): Boolean = a.hour > b.hour || (a.hour == b.hour && a.minute >= b.minute)

    /** "Car charges to 80 %", for the widget's headline. */
    public fun what(e: Event): String = when (e.kind) {
        Kind.CAR -> e.targetPct?.let { (if (e.chargesAgain) PlanWord.CAR_TOWARD else PlanWord.CAR_TO).format(percent(it)) } ?: PlanWord.CAR.text
        Kind.CHARGE -> PlanWord.BATTERY_CHARGING.text
        Kind.DISCHARGE -> PlanWord.BATTERY_GIVING.text
        Kind.CHEAP -> PlanWord.CHEAP_POWER.text
    }

    internal fun percent(v: Double): String = "${v.rounded().toLong()} %"

    public val title: String get() = PlanWord.TITLE.text

    /** "NOW", after the price on the strip's header. */
    public val nowWord: String get() = PlanWord.NOW_MARK.text
    public val summaryText: String get() = PlanWord.SUMMARY.text
}

/**
 * Every sentence the plan shows, on Now and in its widget. The English is
 * the key; the Swedish is `Resources/sv.lproj/Plan.strings` on iPhone, and
 * `WordTablesTest` holds the two equal.
 */
internal enum class PlanWord(val raw: String) {
    TITLE("Plan ahead"),
    SUMMARY("What FTW plans to do over the next hours, and when power is cheapest."),
    OPEN_TO_SEE("Open FTW to see the plan"),
    NO_PLAN_YET("No plan from your box yet"),
    READING("Reading the plan from your box…"),
    BOX_STALE("Your box couldn't plan ahead · it runs on safe defaults"),
    NOTHING_PLANNED("Nothing planned for 12 hours"),
    CAR_CHARGES_TO("%@ car charges to %@"),
    CAR_CHARGES_TOWARD("%@ car charges toward %@"),
    CAR_CHARGES("%@ car charges"),
    BATTERY_CHARGES("%@ battery charges"),
    BATTERY_GIVES("%@ battery discharges"),
    CHEAPEST("cheapest %@"),
    BOTH("%@ and %@"),
    NOW("Now"),
    NOW_LOWER("now"),
    UNTIL("until %@"),
    CAR_TO("Car charges to %@"),
    CAR_TOWARD("Car charges toward %@"),
    CAR("Car charges"),
    BATTERY_CHARGING("Battery charges"),
    BATTERY_GIVING("Battery discharges"),
    CHEAP_POWER("Cheapest power"),
    PLANNED("Planned %@"),
    PLAN_FROM("Plan from %@ · open FTW"),

    // Now's strip and the story under the dial: the verb between marks (*)
    // takes the colour of what it says.
    STORES_UNTIL("Battery *charges* until %@"),
    GIVES_UNTIL("Battery *discharges* until %@"),
    CAR_UNTIL("Car *charges* until %@"),
    STORES_AT("Battery *charges* %@"),
    GIVES_AT("Battery *discharges* %@"),
    CAR_AT("Car *charges* %@"),
    TO_PERCENT("%@, to %@"),
    TOWARD_LATER("%@ and later, toward %@"),
    TOWARD_LATER_BY("%@ and later, toward %@ by %@"),
    SENTENCE("%@."),
    THEN_STORES("Then *charges* %@"),
    THEN_GIVES("Then *discharges* %@"),
    THEN_BATTERY_STORES("Then the battery *charges* %@"),
    THEN_BATTERY_GIVES("Then the battery *discharges* %@"),
    THEN_CAR("Then the car *charges* %@"),

    // Why: what drives the move.
    WHY_DEAR("%@, when power costs up to %@"),
    WHY_CHEAP("%@ for %@"),
    WHY_PAID("%@, when you are paid to use power"),
    WHY_SUN("%@ from spare sun"),
    WHY_SELL("%@, as selling pays"),
    WHY_LIMIT("%@ to hold the grid limit"),

    // What a new plan moved.
    MOVED_INSTEAD("New plan %@: %@ %@ instead of %@."),
    MOVED_NEW("New plan %@: %@ %@."),
    MOVED_GONE("New plan %@: no longer %@ %@."),
    MOVED_UNTIL("New plan %@: %@ until %@ instead of %@."),

    // Where a battery run leaves the battery.
    LEVEL_DOWN("%@, and leaves %@"),
    LEVEL_UP("%@, and reaches %@"),

    // The strip's header and what a finger reads on it.
    NEXT_12H("NEXT 12 H"),
    WHOLE_PLAN("THE WHOLE PLAN"),
    PLANNED_AT("PLANNED %@"),
    OLD_PLAN("OLD PLAN · %@"),
    NOW_MARK("NOW"),
    STORES("charges"),
    GIVES("discharges"),
    GIVES_SELLS("discharges and sells"),
    WAITS("waits"),
    CAR_CHARGES_WORD("car charges"),
    CAR_GOAL("car at %@"),
    BELOW_ZERO("below zero"),
    NO_PRICE("no price yet"),

    // The figures under the strip for the pass a finger chose.
    PASS_BATTERY("BATTERY"),
    PASS_CAR("CAR"),
    PASS_LEVEL("LEVEL"),
    PASS_GOAL("GOAL"),
    PASS_TOP_PRICE("TOP PRICE"),
    PASS_MEAN_PRICE("AVG PRICE"),
    PASS_SOURCE("SOURCE"),
    PASS_DURING("during the pass"),
    PASS_FROM_GRID("from the grid"),
    PASS_SUN("The sun"),
    PASS_NO_PURCHASE("nothing bought"),
    PASS_DISCHARGES("Discharges"),
    PASS_CHARGES("Charges"),
    PASS_IN_ALL("%@ in all"),
    PASS_READY_BY("ready by %@"),
    PASS_TOWARD("toward %@"),
    PASS_AGAIN_LATER("charges again later"),
    PASS_RESTS("Rests"),
    PASS_NO_PLAN("no plan the next 12 h"),
    PASS_GIVES_AT("discharges %@"),
    PASS_STORES_AT("charges %@"),
    PASS_TOTAL("total %@ kWh"),
    ;

    public val text: String get() = Words.text(raw, sv)

    fun format(vararg args: String): String = Words.fill(text, args)

    companion object {
        /** `Plan.strings`, keyed by the English. */
        val sv: Map<String, String> = mapOf(
            "Plan ahead" to "Plan framåt",
            "What FTW plans to do over the next hours, and when power is cheapest." to "Vad FTW planerar de närmaste timmarna, och när elen är billigast.",
            "Open FTW to see the plan" to "Öppna FTW för att se planen",
            "No plan from your box yet" to "Ingen plan från boxen än",
            "Reading the plan from your box…" to "Läser planen från boxen …",
            "Your box couldn't plan ahead · it runs on safe defaults" to "Boxen kunde inte planera · kör på säkra standardval",
            "Nothing planned for 12 hours" to "Inget planerat på 12 timmar",
            "%@ car charges to %@" to "%@ laddar bilen till %@",
            "%@ car charges toward %@" to "%@ laddar bilen mot %@",
            "%@ car charges" to "%@ laddar bilen",
            "%@ battery charges" to "%@ laddar batteriet",
            "%@ battery discharges" to "%@ laddar batteriet ur",
            "cheapest %@" to "billigast %@",
            "%@ and %@" to "%@ och %@",
            "Now" to "Nu",
            "now" to "nu",
            "until %@" to "till %@",
            "Car charges to %@" to "Bilen laddar till %@",
            "Car charges toward %@" to "Bilen laddar mot %@",
            "Car charges" to "Bilen laddar",
            "Battery charges" to "Batteriet laddar",
            "Battery discharges" to "Batteriet laddar ur",
            "Cheapest power" to "Billigast el",
            "Planned %@" to "Planerad %@",
            "Plan from %@ · open FTW" to "Plan från %@ · öppna FTW",
            // Now's strip and the story under the dial: the verb between marks (*) takes its colour.
            "Battery *charges* until %@" to "Batteriet *laddar* till %@",
            "Battery *discharges* until %@" to "Batteriet *laddar ur* till %@",
            "Car *charges* until %@" to "Bilen *laddar* till %@",
            "Battery *charges* %@" to "Batteriet *laddar* %@",
            "Battery *discharges* %@" to "Batteriet *laddar ur* %@",
            "Car *charges* %@" to "Bilen *laddar* %@",
            "%@, to %@" to "%@, mål %@",
            "%@ and later, toward %@" to "%@ och senare, mot %@",
            "%@ and later, toward %@ by %@" to "%@ och senare, mot %@ senast %@",
            "%@." to "%@.",
            "Then *charges* %@" to "*Laddar* sedan %@",
            "Then *discharges* %@" to "*Laddar* sedan *ur* %@",
            "Then the battery *charges* %@" to "Sedan *laddar* batteriet %@",
            "Then the battery *discharges* %@" to "Sedan *laddar* batteriet *ur* %@",
            "Then the car *charges* %@" to "Sedan *laddar* bilen %@",
            "%@, when power costs up to %@" to "%@, när elen kostar upp till %@",
            "%@ for %@" to "%@ för %@",
            "%@, when you are paid to use power" to "%@, när du får betalt för att använda el",
            "%@ from spare sun" to "%@ med solens överskott",
            "%@, as selling pays" to "%@ när det lönar sig att sälja",
            "%@ to hold the grid limit" to "%@ för att hålla nätgränsen",
            "New plan %@: %@ %@ instead of %@." to "Ny plan %@: %@ %@ i stället för %@.",
            "New plan %@: %@ %@." to "Ny plan %@: %@ %@.",
            "New plan %@: no longer %@ %@." to "Ny plan %@: %@ inte längre %@.",
            "New plan %@: %@ until %@ instead of %@." to "Ny plan %@: %@ till %@ i stället för %@.",
            "%@, and leaves %@" to "%@, och lämnar %@",
            "%@, and reaches %@" to "%@, och når %@",
            // The strip's header and what a finger reads on it.
            "THE WHOLE PLAN" to "HELA PLANEN",
            "NEXT 12 H" to "NÄSTA 12 H",
            "PLANNED %@" to "PLANERAD %@",
            "OLD PLAN · %@" to "GAMMAL PLAN · %@",
            "NOW" to "NU",
            "charges" to "laddar",
            "discharges" to "laddar ur",
            "discharges and sells" to "laddar ur och säljer",
            "waits" to "vilar",
            "car charges" to "bilen laddar",
            "car at %@" to "bilen når %@",
            "below zero" to "under noll",
            "no price yet" to "inget pris än",
            // The figures under the strip for the pass a finger chose.
            "BATTERY" to "BATTERI",
            "CAR" to "BIL",
            "LEVEL" to "NIVÅ",
            "GOAL" to "MÅL",
            "TOP PRICE" to "TOPPRIS",
            "AVG PRICE" to "SNITTPRIS",
            "SOURCE" to "KÄLLA",
            "during the pass" to "under passet",
            "from the grid" to "från nätet",
            "The sun" to "Solen",
            "nothing bought" to "inget köpt",
            "Discharges" to "Laddar ur",
            "Charges" to "Laddar",
            "%@ in all" to "totalt %@",
            "ready by %@" to "klar till %@",
            "toward %@" to "mot %@",
            "charges again later" to "laddar igen senare",
            "Rests" to "Vilar",
            "no plan the next 12 h" to "ingen plan närmaste 12 h",
            "discharges %@" to "laddar ur %@",
            "charges %@" to "laddar %@",
            "total %@ kWh" to "totalt %@ kWh",
        )
    }
}
