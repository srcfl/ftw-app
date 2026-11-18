package energy.ftw.kit.format

import energy.ftw.kit.rounded
import energy.ftw.kit.state.EnergyNode
import energy.ftw.kit.state.NodeReading
import energy.ftw.kit.swiftOrder
import energy.ftw.shared.EnergyFormat
import energy.ftw.wire.protocol.Contract
import energy.ftw.wire.support.array
import energy.ftw.wire.support.bool
import energy.ftw.wire.support.get
import energy.ftw.wire.support.number
import energy.ftw.wire.support.obj
import energy.ftw.wire.support.string
import kotlinx.serialization.json.JsonElement
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * From a site's readings to the energy diagram's nodes: the same corners,
 * the same colours by role and direction, the same rules as the box's own
 * dashboard, so a phone and the box page tell one story. And the ring on
 * Now: how much of its quarter each node's arc lights, and how its light
 * moves frame by frame.
 *
 * Every function takes the time it needs as a parameter. Nothing here
 * reads a clock or runs a timer.
 */
public object Flow {
    /**
     * Below this a node is idle: the box page's FLOW_IDLE_W, the same number
     * as the site's grid tolerance.
     */
    public const val IDLE_W: Double = 42.0

    /** A node's role on the box's dashboard. */
    public enum class Role { GRID, PV, BATTERY, EV, LOAD }

    /** Where a node sits on the box's dashboard. */
    public enum class Corner { TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT }

    /** Colour meaning, not colour: the palette maps these to its roles. */
    public enum class Tone { MUTED, IMPORTING, EXPORTING, SOLAR, BATTERY, CHARGING, DISCHARGING, EV, HOUSE }

    /** One part of a node's line for today, with its tone. */
    public data class DailyPart(val text: String, val tone: Tone)

    /**
     * One node on the box's dashboard. Two nodes are equal when they show
     * the same reading: the role, the corner, the names and the tone follow
     * from it, as on iPhone.
     */
    public data class Node(
        val id: String,
        val role: Role,
        val corner: Corner,
        val title: String,
        val name: String? = null,
        /** Magnitude in kW, never signed for display. */
        val kw: Double,
        /** Whether power flows toward the house. */
        val toHub: Boolean,
        val tone: Tone,
        val sub: String,
        val socPct: Double? = null,
        val dailyParts: List<DailyPart>,
        val tappable: Boolean,
    ) {
        override fun equals(other: Any?): Boolean = other is Node &&
            id == other.id && kw == other.kw && toHub == other.toHub && sub == other.sub && socPct == other.socPct &&
            dailyParts.map { it.text } == other.dailyParts.map { it.text }

        override fun hashCode(): Int = listOf(id, kw, toHub, sub, socPct, dailyParts.map { it.text }).hashCode()
    }

    /** A site's nodes, its load and how much of today it powered itself. */
    public data class Readings(
        /** Core's qualified load, or null when no load was sent. */
        val loadKw: Double?,
        val nodes: List<Node>,
        val selfPoweredPctToday: Double?,
    )

    internal fun idle(w: Double): Boolean = abs(w) <= IDLE_W

    /** The tone of a role at a reading; null watts is a role with no reading. */
    public fun tone(role: Role, watts: Double?): Tone {
        if (watts == null) {
            return when (role) {
                Role.GRID, Role.PV -> Tone.MUTED
                Role.BATTERY -> Tone.BATTERY
                Role.EV -> Tone.EV
                Role.LOAD -> Tone.HOUSE
            }
        }
        val w = watts
        return when (role) {
            Role.GRID -> if (idle(w)) Tone.MUTED else if (w >= 0) Tone.IMPORTING else Tone.EXPORTING
            Role.PV -> if (idle(w)) Tone.MUTED else Tone.SOLAR
            Role.BATTERY -> if (idle(w)) Tone.BATTERY else if (w >= 0) Tone.CHARGING else Tone.DISCHARGING
            Role.EV -> if (idle(w)) Tone.EV else Tone.CHARGING
            Role.LOAD -> Tone.HOUSE
        }
    }

    private fun gridNode(g: Double?, daily: List<DailyPart>): Node =
        if (g != null) {
            Node(
                id = "grid", role = Role.GRID, corner = Corner.BOTTOM_LEFT, title = "GRID", kw = abs(g) / 1000, toHub = g >= 0,
                tone = tone(Role.GRID, g), sub = if (idle(g)) "balanced" else if (g >= 0) "importing" else "exporting",
                dailyParts = daily, tappable = true,
            )
        } else {
            Node(
                id = "grid", role = Role.GRID, corner = Corner.BOTTOM_LEFT, title = "GRID", kw = 0.0, toHub = true,
                tone = Tone.MUTED, sub = "no data", dailyParts = emptyList(), tappable = false,
            )
        }

    /**
     * Nodes from the frozen fields on the 1 Hz stream. A field that never
     * arrived is no node, except the grid: a site that cannot see its own
     * meter is a gap the owner should see.
     */
    public fun readings(fields: Map<Int, Double>): Readings {
        val nodes = mutableListOf(gridNode(fields[Contract.FID.GRID_W], emptyList()))
        fields[Contract.FID.PV_W]?.let { p ->
            nodes += Node(
                id = "pv", role = Role.PV, corner = Corner.TOP_LEFT, title = "SOLAR", kw = -p / 1000, toHub = true,
                tone = tone(Role.PV, p), sub = "", dailyParts = emptyList(), tappable = true,
            )
        }
        fields[Contract.FID.BATTERY_W]?.let { b ->
            nodes += Node(
                id = "battery", role = Role.BATTERY, corner = Corner.TOP_RIGHT, title = "BATTERY", kw = abs(b) / 1000, toHub = b < 0,
                tone = tone(Role.BATTERY, b), sub = if (idle(b)) "idle" else if (b >= 0) "charging" else "discharging",
                socPct = fields[Contract.FID.BATTERY_SOC]?.let { (it / 10).rounded() }, dailyParts = emptyList(), tappable = true,
            )
        }
        // No field, no node: an invented idle charger would misstate hardware.
        fields[Contract.FID.EV_W]?.let { e ->
            nodes += Node(
                id = "ev", role = Role.EV, corner = Corner.BOTTOM_RIGHT, title = "EV CHARGER", kw = e / 1000, toHub = false,
                tone = tone(Role.EV, e), sub = if (idle(e)) "idle" else "charging", dailyParts = emptyList(), tappable = true,
            )
        }
        return Readings(loadKw = fields[Contract.FID.LOAD_W]?.let { it / 1000 }, nodes = nodes, selfPoweredPctToday = null)
    }

    /** Nodes from GET /api/status: per-driver bubbles and energy today, the dashboard's own document. */
    public fun readings(status: JsonElement): Readings {
        val today = status["energy"]?.get("today")
        fun kwh(key: String): Double = (today?.get(key)?.number ?: 0.0) / 1000
        val imp = kwh("import_wh")
        val exp = kwh("export_wh")
        val pvTotal = kwh("pv_wh")
        val loadTotal = kwh("load_wh")
        val charged = kwh("bat_charged_wh")
        val discharged = kwh("bat_discharged_wh")
        val gridDaily = listOf(DailyPart("↓ ${EnergyFormat.short(imp)}", Tone.IMPORTING), DailyPart("↑ ${EnergyFormat.short(exp)}", Tone.EXPORTING))
        val batDaily = listOf(
            DailyPart("↑ ${EnergyFormat.short(charged)}", Tone.CHARGING),
            DailyPart("↓ ${EnergyFormat.short(discharged)}", Tone.DISCHARGING),
        )

        val nodes = mutableListOf(gridNode(status["grid_w"]?.number, gridDaily))
        for ((name, d) in (status["drivers"]?.obj ?: emptyMap()).entries.sortedWith(compareBy(swiftOrder) { it.key })) {
            val st = d["status"]?.string ?: ""
            if (st == "offline" || st == "disabled" || d["not_running"]?.bool == true) continue
            d["pv_w"]?.number?.let { p ->
                nodes += Node(
                    id = "pv-$name", role = Role.PV, corner = Corner.TOP_LEFT, title = "SOLAR", name = name, kw = -p / 1000, toHub = true,
                    tone = tone(Role.PV, p), sub = "", dailyParts = listOf(DailyPart("${EnergyFormat.short(pvTotal)} kWh", Tone.SOLAR)),
                    tappable = true,
                )
            }
            d["bat_w"]?.number?.let { b ->
                val observe = d["observe_only"]?.bool == true
                nodes += Node(
                    id = "bat-$name", role = Role.BATTERY, corner = Corner.TOP_RIGHT, title = "BATTERY", name = name, kw = abs(b) / 1000,
                    toHub = b < 0, tone = tone(Role.BATTERY, b),
                    sub = if (observe) "observe only" else if (idle(b)) "idle" else if (b >= 0) "charging" else "discharging",
                    socPct = d["bat_soc"]?.number?.let { (it * 100).rounded() }, dailyParts = batDaily, tappable = !observe,
                )
            }
            d["ev_w"]?.number?.let { e ->
                nodes += Node(
                    id = "ev-$name", role = Role.EV, corner = Corner.BOTTOM_RIGHT, title = "EV CHARGER", name = name, kw = abs(e) / 1000,
                    toHub = false, tone = tone(Role.EV, e), sub = if (idle(e)) "idle" else "charging", dailyParts = emptyList(),
                    tappable = true,
                )
            }
        }
        val selfPowered = if (loadTotal > 0.001) max(0.0, min(100.0, (1 - imp / loadTotal) * 100)) else null
        return Readings(loadKw = status["load_w"]?.number?.let { it / 1000 }, nodes = nodes, selfPoweredPctToday = selfPowered)
    }

    /** Charger watts the box's HTTP API knows, summed. */
    public fun loadpointChargeW(points: List<Loadpoint>): Double =
        points.fold(0.0) { sum, p -> sum + if (p.powerW > IDLE_W) p.powerW else 0.0 }

    /**
     * Adds the charger's reading when the stream has no active EV field.
     * Core owns the house load: it stays unchanged, null and zero included.
     */
    public fun withLoadpointEV(fields: Map<Int, Double>, evW: Double): Map<Int, Double> {
        if (evW <= IDLE_W) return fields
        val wire = fields[Contract.FID.EV_W]
        if (wire != null && abs(wire) > IDLE_W) return fields
        return fields + (Contract.FID.EV_W to evW.rounded())
    }

    // Figures on Now

    /**
     * A figure on Now: 10 W steps under 1 kW, 0.1 kW to 10 kW, whole kW past
     * that. It changes when the digits on screen change, so a figure rolls
     * when it means something and not every second.
     */
    public fun quantised(watts: Double): Double {
        if (!watts.isFinite()) return 0.0
        return (watts / step(watts)).rounded() * step(watts)
    }

    /** The figure's step at a reading: 10 W, 100 W or 1 kW. */
    internal fun step(watts: Double): Double {
        val a = abs(watts)
        return if (a < 995) 10.0 else if (a < 9_950) 100.0 else 1_000.0
    }

    /**
     * A figure on Now that holds still on a rounding edge: the one [shown]
     * stays until the reading moves more than 60 % of a step away from it,
     * so 1.45 kW read as 1.5, 1.4 and 1.5 again shows 1.5 throughout.
     */
    public fun quantised(watts: Double, holding: Double?): Double {
        val next = quantised(watts)
        val shown = holding
        if (shown == null || !shown.isFinite() || !watts.isFinite()) return next
        return if (abs(watts - shown) > 0.6 * max(step(shown), step(watts))) next else shown
    }

    /**
     * A beam's core width in dp: 1.25 at rest, 1.1 more per kW, never past
     * 6. At 1.1 kW it is as wide as a trace's line.
     */
    public fun beamWidth(kw: Double): Double = min(6.0, max(1.25, 1.25 + 1.1 * abs(kw)))

    /**
     * How fast the light runs from source to sink, in dp a second: 19 at
     * 0.1 kW, 31 at 1 kW, 52 at 10 kW. Faster with power, never racing.
     */
    public fun waveSpeed(kw: Double): Double = 16 + 22 * log10(1 + 4 * abs(kw))

    /** Dp from one line of light to the next on its way to the home or away from it. */
    public const val WAVELENGTH: Double = 15.0

    /**
     * A value that follows its target as a critically damped spring with
     * time constant `tau`: it swells to a new value and never overshoots.
     * Stepped exactly, so a long frame lands where many short ones would.
     *
     * A stepper, changed in place once per frame, as on iPhone a mutating
     * struct: the frame loop owns it, and Compose reads the frames it gives.
     */
    public class Follow(value: Double) {
        public var value: Double = value
            private set
        public var velocity: Double = 0.0
            private set

        /** Moves [dt] seconds toward [target]. */
        public fun step(toward: Double, dt: Double, tau: Double) {
            if (dt <= 0) return
            if (tau <= 0) return snap(toward)
            val w = 1 / tau
            val e = value - toward
            val k = exp(-w * dt)
            val a = velocity + w * e
            value = toward + (e + a * dt) * k
            velocity = (velocity - w * a * dt) * k
        }

        /** Jumps to [target] and rests there. */
        public fun snap(target: Double) {
            value = target
            velocity = 0.0
        }
    }

    /**
     * The phosphor on a beam, from 0 (ink, still) to 1 (live). It ignites on
     * the first live frame with the app's spring (response 0.35 s, bounce
     * 0.15), and when live ends it decays exponentially (τ 0.4 s) while its
     * lines slow to rest in 0.35 s, so the screen cools like a CRT. A beam
     * that has never been live stays at 0. Instant under Reduce Motion.
     *
     * A stepper, changed in place, as [Follow].
     */
    public class Light(live: Boolean, at: Double) {
        public var live: Boolean = live
            private set
        private var since: Double = at
        private var level0: Double = if (live) 1.0 else 0.0
        private var motion0: Double = level0

        /** Lights or cools from [at]; at once when [instant]. */
        public fun set(live: Boolean, at: Double, instant: Boolean = false) {
            if (live == this.live) return
            val target = if (live) 1.0 else 0.0
            level0 = if (instant) target else level(at)
            motion0 = if (instant) target else motion(at)
            since = at
            this.live = live
        }

        /** The glow, the lines' light and the core's strength at [at]. */
        public fun level(at: Double): Double {
            val dt = max(0.0, at - since)
            return if (live) 1 - (1 - level0) * residual(dt) else level0 * exp(-dt / DECAY)
        }

        /** How fast the lines run at [at], as a share of their speed. */
        public fun motion(at: Double): Double {
            val dt = max(0.0, at - since)
            if (live) return min(1.0, 1 - (1 - motion0) * residual(dt))
            val k = 1 - min(1.0, dt / REST)
            return motion0 * k * k
        }

        public companion object {
            /** Seconds for the glow to fall to 1/e once live ends. */
            public const val DECAY: Double = 0.4

            /** Seconds for the lines to come to rest once live ends. */
            public const val REST: Double = 0.35

            /**
             * `Theme.spring`: SwiftUI's `spring(duration: 0.35, bounce: 0.15)`
             * is a response of 0.35 s at damping 1 − bounce.
             */
            internal const val RESPONSE: Double = 0.35
            internal const val DAMPING: Double = 0.85

            /** What is left of a step after [t] seconds on the spring. */
            internal fun residual(t: Double): Double {
                val w = 2 * PI / RESPONSE
                val z = DAMPING
                val wd = w * sqrt(1 - z * z)
                return exp(-z * w * t) * (cos(wd * t) + z * w / wd * sin(wd * t))
            }
        }
    }

    /**
     * What a beam on Now shows for one node's reading. Only a reading the
     * box confirmed live glows or moves; at 42 W or less the beam rests.
     */
    public data class BeamTarget(
        val node: EnergyNode,
        /** Magnitude, never signed. */
        val kw: Double,
        val live: Boolean,
        val flowing: Boolean,
        /** The light runs toward the home. */
        val towardHome: Boolean,
    ) {
        /** The target for one of Now's readings. */
        public constructor(r: NodeReading) :
            this(node = r.node, kw = (r.watts ?: 0.0) / 1000, live = r.freshness.live, flowing = r.flowing, towardHome = r.towardHome)
    }

    /** One beam's look in one frame. */
    public data class BeamFrame(
        /** The core's width, in dp. */
        val width: Double,
        /** Wavelengths the light has run, source to sink. */
        val phase: Double,
        /** The phosphor: the glow's strength and the lines' light. */
        val light: Double,
        /** 0 for a beam, 1 for a node at rest. */
        val idle: Double,
    ) {
        /** The core's opacity: 0.35 in ink, full while live. */
        public val alpha: Double get() = 0.35 + 0.65 * min(1.0, light)
    }

    /**
     * A beam over time: its width and speed follow the readings (τ 0.4 s),
     * its light ignites and decays, its lines run at the speed the power
     * gives. Stepped once per frame, so a test can run it.
     *
     * The first frame puts everything where the reading puts it, with no
     * ignite, so a screen that opens on live data does not flash and a
     * cache never glows. A stepper, changed in place, as [Follow].
     */
    public class BeamMotion(target: BeamTarget, at: Double) {
        private val width = Follow(beamWidth(target.kw))
        private val speed = Follow(waveSpeed(target.kw))
        private val idle = Follow(if (target.flowing) 0.0 else 1.0)
        private val light = Light(target.live, at)
        private var phase = 0.0
        private var last = at

        // The beam as the last [advance] left it: the same values as the
        // frame [step] returns, read without a new object each frame.

        /** The core's width, in dp. */
        public var frameWidth: Double = width.value
            private set

        /** Wavelengths the light has run, source to sink. */
        public var framePhase: Double = 0.0
            private set

        /** The phosphor: the glow's strength and the lines' light. */
        public var frameLight: Double = light.level(at)
            private set

        /** 0 for a beam, 1 for a node at rest. */
        public var frameIdle: Double = idle.value
            private set

        /** The core's opacity, as [BeamFrame.alpha]. */
        public val frameAlpha: Double get() = 0.35 + 0.65 * min(1.0, frameLight)

        /** The beam at [at]. Under Reduce Motion it snaps and its light does not run. */
        public fun step(target: BeamTarget, at: Double, reduceMotion: Boolean): BeamFrame {
            advance(target, at, reduceMotion)
            return BeamFrame(frameWidth, framePhase, frameLight, frameIdle)
        }

        /**
         * Moves the beam to [at], as [step] does, and leaves the frame in
         * [frameWidth], [framePhase], [frameLight] and [frameIdle]. For a
         * draw loop that reads the values and keeps no frame.
         */
        public fun advance(target: BeamTarget, at: Double, reduceMotion: Boolean) {
            val dt = max(0.0, at - last)
            last = max(last, at)
            // A reading that stopped being live while nothing was drawn went
            // out at a moment nobody saw, so its glow is already gone: it
            // never cools on screen afterwards. Igniting still plays.
            light.set(target.live, at, instant = reduceMotion || (!target.live && dt > GAP))
            val w = beamWidth(target.kw)
            val v = waveSpeed(target.kw)
            val rest = if (target.flowing) 0.0 else 1.0
            if (reduceMotion) {
                width.snap(w)
                speed.snap(v)
                idle.snap(rest)
            } else {
                width.step(w, dt, TAU)
                speed.step(v, dt, TAU)
                idle.step(rest, dt, TAU / 2)
                phase = (phase + speed.value * light.motion(at) * dt / WAVELENGTH) % 1_000.0
            }
            frameWidth = width.value
            framePhase = phase
            frameLight = light.level(at)
            frameIdle = min(1.0, max(0.0, idle.value))
        }

        public companion object {
            /** The time constant the width, speed and fill follow with. */
            public const val TAU: Double = 0.4

            /**
             * Longer than this between two frames, nothing was drawn: the
             * screen was away or the timeline rested.
             */
            public const val GAP: Double = 0.5
        }
    }

    // The ring on Now

    /**
     * Seconds the ring keeps running after its arcs change with none live:
     * long enough for an arc to grow (τ 0.4 s) and a glow to cool.
     */
    public const val RING_SETTLE: Double = 2.4

    /** Frames a second while the phone saves power (Low Power Mode, Battery Saver). */
    public const val RING_SAVER_FPS: Int = 20

    /**
     * Whether the ring's light runs: only while Now is on screen in an
     * active app, motion is not reduced, and an arc is live and flowing or
     * the arcs are still [settling] after a change. Otherwise nothing ticks.
     */
    public fun ringRuns(targets: List<BeamTarget>, onScreen: Boolean, reduceMotion: Boolean, settling: Boolean): Boolean =
        onScreen && !reduceMotion && (settling || targets.any { it.live && it.flowing })

    /**
     * The least time between two of the ring's frames, in ms: none, so the
     * display's rate, or a twentieth of a second while the phone saves power.
     */
    public fun ringFrameMs(powerSave: Boolean): Long = if (powerSave) 1_000L / RING_SAVER_FPS else 0L

    /**
     * How much of its quarter of the ring a node's arc lights, from its
     * power: none at rest, at least a quarter, half at 1.8 kW, nine tenths
     * at 6 kW. One curve for every node, so arcs compare across the ring,
     * and it saturates, so an 11 kW charger never swallows the rest.
     */
    public fun ringFill(kw: Double): Double {
        val a = abs(kw)
        if (!a.isFinite() || a * 1_000 <= IDLE_W) return 0.0
        return min(1.0, max(0.25, 1 - exp(-a / 2.5)))
    }

    /** How strong an arc's swell and its lines are: 0.65 at a trickle, full from about 4.7 kW. */
    public fun ringStrength(kw: Double): Double {
        val a = abs(kw)
        if (!a.isFinite()) return 0.65
        return 0.65 + 0.35 * min(1.0, log10(1 + 4 * a) / 1.3)
    }

    /**
     * Brightness along an arc or a line, [u] from -1 at one end to 1 at the
     * other: full over the middle third, easing to [end] at the ends. The
     * light has no hot ends.
     */
    public fun ringEase(u: Double, end: Double): Double {
        val x = min(1.0, max(0.0, (abs(u) - 0.3) / 0.7))
        return 1 - (1 - end) * x * x * (3 - 2 * x)
    }

    /**
     * The swell a reading sends along its arc, [s] dp from the arc's middle,
     * [k] of the way through it, on an arc [half] dp each side of its
     * middle: it starts in the middle, runs out past both ends and fades as
     * it goes. 0 to 1.
     */
    public fun ringSwell(s: Double, k: Double, half: Double): Double {
        if (k < 0 || k > 1) return 0.0
        val sigma = max(12.0, 0.32 * half)
        val at = (1 - (1 - k) * (1 - k)) * (half + sigma)
        val d = abs(s) - at
        return (1 - k).pow(1.3) * exp(-d * d / (2 * sigma * sigma))
    }

    /**
     * How long a reading's swell runs: 0.95 of the time since the one
     * before, from 0.48 s to 1.5 s, so at a steady cadence a swell has
     * ended when the next reading comes.
     */
    public fun ringSwellDuration(gap: Double): Double = min(1.5, 0.95 * max(0.5, if (gap.isFinite()) gap else 1.0))

    /**
     * Where the lines of light sit on the way between an arc and the home's
     * circle, [length] dp long: one a wavelength apart, as shares of the way
     * from the arc (0) to the home's circle (1). As [phase], in wavelengths,
     * grows they move toward the home when the power flows into it and
     * toward the arc when it flows out. A way shorter than a wavelength
     * holds one line or none.
     */
    public fun ringLines(phase: Double, length: Double, towardHome: Boolean): List<Double> {
        val out = ArrayList<Double>()
        forEachRingLine(phase, length, towardHome) { out += it }
        return out
    }

    /**
     * [ringLines] one line at a time, with no list: a screen calls it in
     * its draw loop each frame, where a list of boxed shares would be
     * garbage sixty times a second.
     */
    public inline fun forEachRingLine(phase: Double, length: Double, towardHome: Boolean, each: (Double) -> Unit) {
        if (length <= 0 || !phase.isFinite()) return
        val f = phase - floor(phase)
        var s = f * WAVELENGTH
        while (s <= length) {
            each(if (towardHome) s / length else 1 - s / length)
            s += WAVELENGTH
        }
    }

    /**
     * One arc of the ring over time: its beam's light, lines and rest
     * ([BeamMotion]), how much of its quarter it lights, which swells to a
     * new reading like a beam's width does, and the swell each new reading
     * from the box sends along it.
     *
     * [reading] is the time of the newest reading by the phone clock, in
     * ms. A stepper, changed in place, as [Follow]: the screen keeps one per
     * arc and steps it each frame.
     */
    public class RingMotion(target: BeamTarget, reading: Double? = null, at: Double) {
        /** The arc's beam: after [advance], its frame values are this frame's. */
        public val beam: BeamMotion = BeamMotion(target, at)
        private val fill = Follow(ringFill(target.kw))
        private var last = at
        private var reading: Double = reading ?: Double.NaN
        private var swellStart = 0.0
        private var swellDuration = 0.0
        private var swellRuns = false

        // The arc as the last [advance] left it, the values [step]'s frame holds.

        /** The share of its quarter the arc lights, 0 to 1. */
        public var frameFill: Double = min(1.0, max(0.0, fill.value))
            private set

        /** How far the newest reading's swell has run, 0 to 1, while [frameSwells]. */
        public var frameSwell: Double = 0.0
            private set

        /** Whether a swell runs this frame. */
        public var frameSwells: Boolean = false
            private set

        /**
         * The arc at [at], with [reading] the time of the newest reading from
         * the box. A new one starts a swell while the arc is live and flowing
         * and the ring is [animating]. The first frame, a reading that came
         * while nothing was drawn, a frame drawn once with the timeline at
         * rest, a cache and Reduce Motion never swell: a swell that cannot
         * run would stand still at its brightest.
         */
        public fun step(
            target: BeamTarget,
            reading: Double? = null,
            at: Double,
            reduceMotion: Boolean,
            animating: Boolean = true,
        ): RingFrame {
            advance(target, reading ?: Double.NaN, at, reduceMotion, animating)
            val b = beam
            return RingFrame(
                BeamFrame(b.frameWidth, b.framePhase, b.frameLight, b.frameIdle),
                frameFill,
                if (frameSwells) frameSwell else null,
            )
        }

        /**
         * Moves the arc to [at], as [step] does, with [reading] NaN for none,
         * and leaves the frame in [frameFill], [frameSwell], [frameSwells]
         * and [beam]'s frame values. For a draw loop that reads the values
         * and keeps no frame, so a frame allocates nothing.
         */
        public fun advance(target: BeamTarget, reading: Double, at: Double, reduceMotion: Boolean, animating: Boolean = true) {
            val dt = max(0.0, at - last)
            last = max(last, at)
            beam.advance(target, at, reduceMotion)
            val wanted = ringFill(target.kw)
            if (reduceMotion) fill.snap(wanted) else fill.step(wanted, dt, BeamMotion.TAU)
            if (!reading.isNaN() && reading != this.reading) {
                val before = this.reading
                if (!before.isNaN() && target.live && target.flowing && !reduceMotion && animating && dt <= BeamMotion.GAP) {
                    swellStart = at
                    swellDuration = ringSwellDuration((reading - before) / 1_000)
                    swellRuns = true
                }
                this.reading = reading
            }
            frameSwells = false
            if (swellRuns) {
                val p = (at - swellStart) / swellDuration
                if (reduceMotion || !animating || p > 1) {
                    swellRuns = false
                } else {
                    frameSwells = true
                    frameSwell = max(0.0, p)
                }
            }
            frameFill = min(1.0, max(0.0, fill.value))
        }
    }

    /** One arc's look in one frame. */
    public data class RingFrame(
        val beam: BeamFrame,
        /** The share of its quarter the arc lights, 0 to 1. */
        val fill: Double,
        /** How far the newest reading's swell has run, 0 to 1; null when none runs. */
        val swell: Double?,
    )

    // The fuse

    /** One phase against the main fuse. */
    public data class Phase(
        val label: String,
        val amps: Double,
        val watts: Double,
        val pct: Double,
        val exporting: Boolean,
    ) {
        public val id: String get() = label
    }

    /** One bar when the meter reports no phases: the current and its share of the fuse. */
    public data class Fallback(val amps: Double, val pct: Double)

    /** The main fuse and what each phase draws against it. */
    public data class Fuse(
        val maxAmps: Double,
        val phases: List<Phase>,
        val fallback: Fallback?,
    ) {
        // As on iPhone, the fallback's share follows from its amps.
        override fun equals(other: Any?): Boolean = other is Fuse &&
            maxAmps == other.maxAmps && phases == other.phases && fallback?.amps == other.fallback?.amps

        override fun hashCode(): Int = listOf(maxAmps, phases, fallback?.amps).hashCode()
    }

    /**
     * Per phase when the meter reports amps; otherwise one bar from grid, PV
     * and battery throughput, as the box page does.
     */
    public fun fuse(status: JsonElement): Fuse? {
        val f = status["fuse"] ?: return null
        val maxAmps = f["max_amps"]?.number ?: return null
        if (maxAmps <= 0) return null
        val n = max(1, min(3, (f["phases"]?.number ?: 3.0).rounded().toInt()))
        val voltage = f["voltage"]?.number ?: 230.0
        val amps = (status["phase_amps"]?.array ?: emptyList()).map { it.number ?: 0.0 }
        val watts = (status["phase_powers"]?.array ?: emptyList()).map { it.number ?: 0.0 }
        if (amps.isNotEmpty()) {
            val phases = (0 until n).map { i ->
                val a = amps.getOrElse(i) { 0.0 }
                Phase("L${i + 1}", a, watts.getOrElse(i) { 0.0 }, min(100.0, abs(a) / maxAmps * 100), a < -0.1)
            }
            return Fuse(maxAmps, phases, null)
        }
        val grid = abs(status["grid_w"]?.number ?: 0.0)
        val pv = abs(status["pv_w"]?.number ?: 0.0)
        val bat = status["bat_w"]?.number ?: 0.0
        val throughput = max(grid, pv + if (bat < 0) -bat else 0.0)
        val a = throughput / voltage / n
        return Fuse(maxAmps, emptyList(), Fallback(a, min(100.0, a / maxAmps * 100)))
    }
}
