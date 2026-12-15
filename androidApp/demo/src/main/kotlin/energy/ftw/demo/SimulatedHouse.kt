package energy.ftw.demo

import java.time.ZoneId
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * A made-up house for the demo and the tests: solar that follows the sun,
 * a household load with a morning and an evening, a battery run by the
 * chosen mode, and one car charger.
 *
 * Power follows the site convention: positive into the site, PV never
 * positive, and `grid = load + battery + pv` where the load includes the car.
 *
 * Lives on the models' thread, as `@MainActor` has it on iPhone.
 */
public class SimulatedHouse(
    /** The household clock. A box on UTC takes the phone's zone once. */
    public var timeZone: ZoneId = ZoneId.systemDefault(),
) {
    public val pvPeakW: Double = 6_500.0
    public val batteryCapacityWh: Double = 13_500.0
    public val batteryMaxW: Double = 5_000.0
    public val fuseAmps: Double = 25.0

    /**
     * A clear midsummer's day whatever the date, for showing a day that
     * sells more than it buys.
     */
    public var sunny: Boolean = false

    /**
     * Debug pictures: the battery held near this many watts, whatever the
     * mode says.
     */
    public var heldBatteryW: Double? = null

    public var socFraction: Double = 0.62
        private set
    public var batteryW: Double = 0.0
        private set
    public var pvW: Double = 0.0
        private set
    public var baseLoadW: Double = 0.0
        private set
    public var gridW: Double = 0.0
        private set

    public var modeKey: String = "planner_passive_arbitrage"
        set(value) {
            field = value
            planRev += 1uL
        }

    // The car. It arrives plugged in and unread, so the box assumes 20 %,
    // which is the moment the car view is for.
    public var carPluggedIn: Boolean = true
    public var carSocFraction: Double = 0.2
    public var carSocSource: String = "assumed"
    public var carCapacityWh: Double = 64_000.0

    /**
     * A car that reports its own level: when it last did. Null for a car
     * FTW cannot read.
     */
    public var carReportedAtMs: Double? = null
    public var evW: Double = 0.0
        private set

    /** The box could not confirm the charger: a zero hold nobody chose. */
    public var manualRestoreUnconfirmed: Boolean = false
    public var manualHoldW: Double? = null
        set(value) {
            val old = field
            field = value
            if (value != old) manualSinceMs = if (value == null) null else lastStepMs
            if (value == null) manualUntilMs = null
        }

    /** When a hold with a time ends; null for one that runs until it is released. */
    public var manualUntilMs: Double? = null

    /**
     * When the current hold began. The demo charger takes a few seconds to
     * act on it, as a real one does.
     */
    public var manualSinceMs: Double? = null
        private set
    public var chargerRampMs: Double = 0.0
    /** Only spare solar. Turned on, it ends a boost, as in Core. */
    public var surplusOnly: Boolean = false
        set(value) {
            field = value
            if (!value || boostUntilMs == null) return
            boostUntilMs = null
            lastBoostStop = "surplus_only"
        }
    public var boostUntilMs: Double? = null
    public var boostReserve: Double = 0.3
    public var lastBoostStop: String? = null

    /** The goal on the household clock, as Core keeps it. A tuple on iPhone. */
    public data class Schedule(
        val socFraction: Double,
        val clockMin: Int,
        val recurring: Boolean,
        val days: Int,
        val surplusUnlock: Double,
    )

    /** The goal on the household clock, as Core keeps it. */
    public var schedule: Schedule? = Schedule(0.8, 7 * 60, true, 0b0011111, 0.0)
    public var sessionWh: Double = 0.0
        private set
    private var lastStepMs: Double = 0.0

    /**
     * What the house did before the demo began, five minutes at a time,
     * made up once from the same model, and what it has done since, as it
     * ran. Keyed by the bucket's start.
     */
    internal val pastBuckets: MutableMap<Double, Bucket> = HashMap()
    internal val liveBuckets: MutableMap<Double, Pair<Bucket, Double>> = HashMap()

    /** When the house started running live. Earlier buckets are made up. */
    internal var liveSinceMs: Double? = null

    /** The household's planner preferences, as Core keeps them. */
    public var safetyK: Double = 0.3
        set(value) {
            field = value
            planRev += 1uL
        }
    public var batteryExport: String = "not_allowed"
        set(value) {
            field = value
            planRev += 1uL
        }

    /** Moves when anything the plan depends on changes. */
    public var planRev: ULong = 1uL
        internal set

    /** The cable goes in: a new session, nothing known about the car. */
    public fun plugIn() {
        carPluggedIn = true
        carSocFraction = 0.2
        carSocSource = if (carReportedAtMs == null) "assumed" else "vehicle"
        sessionWh = 0.0
        manualHoldW = null
    }

    /** The cable comes out. An unplug releases a hold, as in Core. */
    public fun unplug() {
        carPluggedIn = false
        manualHoldW = null
        if (boostUntilMs != null) lastBoostStop = "vehicle_unplugged"
        boostUntilMs = null
        evW = 0.0
    }

    /** Whether the charger has acted on the hold yet. */
    public val holdActing: Boolean
        get() {
            val since = manualSinceMs ?: return false
            return lastStepMs - since >= chargerRampMs
        }

    /** The next time the goal's clock comes round on an allowed day. */
    public fun deadlineMs(nowMs: Double): Double? {
        val s = schedule ?: return null
        val now = instant(nowMs)
        val today = now.atZone(timeZone).toLocalDate()
        for (i in 0 until 15) {
            val day = today.plusDays(i.toLong())
            val t = day.atTime(s.clockMin / 60, s.clockMin % 60).atZone(timeZone).toInstant()
            // Monday is 0, as the goal's days count.
            val iso = day.dayOfWeek.value - 1
            if (s.days != 0 && s.days and (1 shl iso) == 0) continue
            if (t > now) return t.ms()
        }
        return null
    }

    /** The plan for the car, as [carPlan] gives it. A tuple on iPhone. */
    public data class CarPlan(val startMs: Double, val endMs: Double, val wh: Double, val shortfallWh: Double)

    /**
     * The plan for the car: the night's cheap hours from 01:00, as many as
     * the goal needs, never past the deadline. `shortfallWh` is what the
     * battery still lacks at the deadline, the way Core's plan says it.
     */
    public fun carPlan(nowMs: Double): CarPlan? {
        if (!carPluggedIn || manualHoldW != null || surplusOnly) return null
        val s = schedule ?: return null
        val deadline = deadlineMs(nowMs) ?: return null
        val needWh = max(0.0, (s.socFraction - carSocFraction) * carCapacityWh)
        if (needWh <= 1) return CarPlan(nowMs, nowMs, 0.0, 0.0)
        val night = deadline - (hourOfDay(deadline) - 1) * 3_600_000
        val start = max(nowMs, if (night < deadline) night else nowMs)
        val hours = max(0.0, min((deadline - start) / 3_600_000, needWh / (CHARGER_W * CHARGE_EFFICIENCY)))
        val gained = hours * CHARGER_W * CHARGE_EFFICIENCY
        return CarPlan(start, start + hours * 3_600_000, (hours * CHARGER_W).rounded(), max(0.0, needWh - gained).rounded())
    }

    /**
     * A quarter the box tops the car up in ahead of the night, as Erik's
     * box planned it on 31 Oct 2026. Null, the default, plans the night
     * alone.
     */
    public var carTopUpAtMs: Double? = null

    /** One window of the car's plan. A tuple on iPhone. */
    public data class CarWindow(val startMs: Double, val endMs: Double, val wh: Double)

    /**
     * The car's plan as the windows the box sends: the night's, and the
     * top-up quarter before it while that is still to finish. The night
     * is shorter by what the top-up gives, so the energy is the same.
     */
    public fun carWindows(nowMs: Double): List<CarWindow> {
        val p = carPlan(nowMs) ?: return emptyList()
        if (!(p.endMs > p.startMs && p.endMs > nowMs)) return emptyList()
        val quarter = 900_000.0
        val from = carTopUpAtMs
        if (from == null || !(from + quarter > nowMs) || !(from + quarter < p.startMs)) return listOf(CarWindow(p.startMs, p.endMs, p.wh))
        val left = from + quarter - max(nowMs, from)
        val wh = (CHARGER_W * left / 3_600_000).rounded()
        return listOf(CarWindow(max(nowMs, from), from + quarter, wh), CarWindow(p.startMs, max(p.startMs, p.endMs - left), max(0.0, p.wh - wh)))
    }

    // Energy since local midnight, integrated.
    public var todayImportWh: Double = 6_100.0
        private set
    public var todayExportWh: Double = 2_400.0
        private set
    public var todayPVWh: Double = 11_800.0
        private set
    public var todayLoadWh: Double = 15_500.0
        private set
    public var todayChargedWh: Double = 4_200.0
        private set
    public var todayDischargedWh: Double = 3_900.0
        private set
    private var dayKey = ""

    /** Hours since local midnight, as a fraction. */
    internal fun hourOfDay(ms: Double): Double {
        val seconds = ms / 1000 + timeZone.rules.getOffset(instant(ms)).totalSeconds
        val day = seconds % 86_400
        return (if (day < 0) day + 86_400 else day) / 3_600
    }

    internal fun localDay(ms: Double): String {
        val d = instant(ms).atZone(timeZone).toLocalDate()
        return String.format(Locale.ROOT, "%04d-%02d-%02d", d.year, d.monthValue, d.dayOfMonth)
    }

    /**
     * Deterministic wobble in [-1, 1], so two runs of a test agree. The
     * JVM's `sin` and Apple's can differ in the last place, and the
     * fraction taken here magnifies that: the same inputs wobble the same
     * on one platform, not to the bit across the two.
     */
    internal fun wobble(ms: Double, salt: Double): Double {
        val x = sin(ms / 7_919 + salt) * 43_758.5453
        return (x - floor(x)) * 2 - 1
    }

    /** How far the year is toward midsummer: 1 in June, 0 in December. */
    internal fun season(ms: Double): Double {
        if (sunny) return 1.0
        val day = instant(ms).atZone(timeZone).dayOfYear.toDouble()
        return 0.5 + 0.5 * cos(2 * PI * (day - 172) / 365)
    }

    /**
     * Solar at a moment, as a PV reading (never positive). A Swedish roof:
     * long, strong days in June, short, weak ones in December.
     */
    public fun pvAt(ms: Double): Double {
        val h = hourOfDay(ms)
        val s = season(ms)
        val half = 3.5 + 4.5 * s
        if (!(h > 12.5 - half && h < 12.5 + half)) return 0.0
        val sun = sin(PI * (h - 12.5 + half) / (2 * half))
        val cloud = if (sunny) 1.0 else 0.85 + 0.15 * wobble(ms / 600_000, 3.0)
        return -(pvPeakW * (0.2 + 0.8 * s) * max(0.0, sun) * max(0.0, sun) * cloud).rounded()
    }

    /** The house without the car. */
    public fun baseLoadAt(ms: Double): Double {
        val h = hourOfDay(ms)
        var w = 380.0
        if (h >= 6.5 && h < 8.5) w += 1_100
        if (h >= 17 && h < 19.5) w += 1_900
        if (h >= 19.5 && h < 23) w += 600
        // Appliances coming and going, smoothly, and a little noise on top.
        val swing = 90 * sin(ms / 23_000) + 55 * sin(ms / 61_000 + 2)
        return (w + swing + 18 * wobble(ms / 1_000, 1.0)).rounded()
    }

    /** Import price in öre per kWh, total, for the plan and the price chart. */
    public fun priceAt(ms: Double): Double {
        val h = hourOfDay(ms)
        val base = 55 + 60 * max(0.0, sin(PI * (h - 5) / 6)) + 80 * max(0.0, sin(PI * (h - 15) / 6))
        val night = if (h < 5) -25.0 else 0.0
        return (base + night + 6 * wobble(ms / 3_600_000, 7.0)).rounded()
    }

    public val evWatts: Double get() = evW

    /** Move the house forward. */
    public fun step(nowMs: Double, dtMs: Double) {
        val day = localDay(nowMs)
        if (day != dayKey) {
            if (dayKey.isNotEmpty()) {
                todayImportWh = 0.0; todayExportWh = 0.0; todayPVWh = 0.0
                todayLoadWh = 0.0; todayChargedWh = 0.0; todayDischargedWh = 0.0
            }
            dayKey = day
        }

        pvW = pvAt(nowMs)
        baseLoadW = baseLoadAt(nowMs)

        // The car.
        val until = boostUntilMs
        if (until != null && nowMs >= until) {
            boostUntilMs = null
            lastBoostStop = "expired"
        }
        manualUntilMs?.let { if (nowMs >= it) manualHoldW = null }
        lastStepMs = nowMs
        val hold = manualHoldW
        evW = when {
            !carPluggedIn || carSocFraction >= 0.999 -> 0.0
            hold != null -> if (holdActing) hold else 0.0
            boostUntilMs != null -> 7_400.0
            surplusOnly -> {
                val spare = max(0.0, -pvW - baseLoadW - 200)
                if (spare >= 1_400) min(spare, 11_000.0).rounded() else 0.0
            }
            carWindows(nowMs).any { nowMs >= it.startMs && nowMs < it.endMs } -> CHARGER_W
            else -> 0.0
        }
        if (evW > 0) {
            val wh = evW * dtMs / 3_600_000
            sessionWh += wh
            carSocFraction = min(1.0, carSocFraction + wh * CHARGE_EFFICIENCY / carCapacityWh)
            // A car that reports keeps reporting while it charges.
            if (carReportedAtMs != null && carSocSource == "vehicle") carReportedAtMs = nowMs
        }

        // The battery, by mode.
        val load = baseLoadW + evW
        val net = load + pvW
        var want: Double
        when (modeKey) {
            "idle" -> want = 0.0
            "charge" -> want = batteryMaxW
            "peak_shaving" -> want = if (net > 6_000) -(net - 6_000) else (if (pvW < -500) min(batteryMaxW, -net) else 0.0)
            "planner_arbitrage" -> {
                val p = priceAt(nowMs)
                want = if (p < 50) batteryMaxW else (if (p > 120) -batteryMaxW else -net)
            }
            else -> {
                // Self-consumption: cover the house, soak up the surplus. The
                // boost lets the battery feed the car too, down to its reserve.
                want = -net
                if (boostUntilMs == null) want = -(baseLoadW + pvW)
                if (boostUntilMs != null && socFraction <= boostReserve) {
                    boostUntilMs = null
                    lastBoostStop = "battery_reserve_reached"
                }
                if (modeKey == "planner_passive_arbitrage" && want < 0 && priceAt(nowMs) < 45) want = 0.0
            }
        }
        val held = heldBatteryW
        if (held != null) want = held + (nowMs / 1_000) % 7 * 2 - 6
        want = max(-batteryMaxW, min(batteryMaxW, want))
        if (socFraction >= 0.995 && want > 0) want = 0.0
        if (socFraction <= 0.05 && want < 0) want = 0.0
        batteryW = want.rounded()
        val efficiency = if (batteryW > 0) 0.95 else 1 / 0.95
        socFraction = max(0.0, min(1.0, socFraction + batteryW * efficiency * dtMs / 3_600_000 / batteryCapacityWh))

        gridW = (load + batteryW + pvW).rounded()
        recordLive(nowMs, dtMs)

        val h = dtMs / 3_600_000
        // The house's own use, as Core counts it: the car is apart.
        todayLoadWh += baseLoadW * h
        todayPVWh += -pvW * h
        if (gridW > 0) todayImportWh += gridW * h else todayExportWh += -gridW * h
        if (batteryW > 0) todayChargedWh += batteryW * h else todayDischargedWh += -batteryW * h
    }

    /** A day of the energy ledger. A tuple on iPhone. */
    public data class Ledger(
        val load: Double,
        val pv: Double,
        val imp: Double,
        val exp: Double,
        val charged: Double,
        val discharged: Double,
    )

    /**
     * A day of the energy ledger, made up from the same model, for days
     * before today.
     */
    public fun ledger(dayOffset: Int, nowMs: Double): Ledger {
        if (dayOffset == 0) {
            return Ledger(todayLoadWh, todayPVWh, todayImportWh, todayExportWh, todayChargedWh, todayDischargedWh)
        }
        val seasonal = 0.8 + 0.3 * wobble(dayOffset.toDouble() * 86_400_000, 11.0)
        val pv = 26_000 * seasonal
        val load = 17_000 + 3_000 * wobble(dayOffset.toDouble() * 86_400_000, 12.0)
        val charged = min(12_000.0, pv * 0.35)
        val imp = max(1_000.0, load - pv * 0.55)
        return Ledger(load, pv, imp, max(0.0, pv - load * 0.45 - charged), charged, charged * 0.9)
    }

    public companion object {
        public const val CHARGER_W: Double = 11_000.0
        public const val CHARGE_EFFICIENCY: Double = 0.92
    }
}
