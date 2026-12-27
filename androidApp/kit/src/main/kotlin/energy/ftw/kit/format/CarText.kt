package energy.ftw.kit.format

import energy.ftw.kit.rounded
import energy.ftw.kit.state.NodeWords
import energy.ftw.shared.PowerFormat
import energy.ftw.shared.Words
import energy.ftw.wire.protocol.Car
import energy.ftw.wire.protocol.CarSocSource
import energy.ftw.wire.protocol.ChargerCar
import energy.ftw.wire.protocol.CmdResult
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

// What the screen says about a car. The car itself, as the box keeps it,
// is `:wire`'s (protocol/Cars.kt).

/**
 * The level and where it comes from, dated on the phone's clock from when
 * the box answered. Null when the box has none.
 */
public fun Car.level(answeredAtMs: Double): CarLevel? {
    val permille = socPermille ?: return null
    val source = source ?: CarSocSource.ASSUMED
    val at = if (source == CarSocSource.ASSUMED) null else socAgeS?.let { answeredAtMs - it * 1000 }
    return CarLevel(
        pct = (permille.toDouble() / 10).rounded(), source = source, estimate = socEstimate || source == CarSocSource.ASSUMED,
        atMs = at, energySinceWh = energySinceWh,
    )
}

/** The name to show: the owner's, else the maker's, else "Car". */
public val Car.shownName: String
    get() {
        // Foundation's `.whitespaces`: the space separators and the tab.
        if (name.trim { it == '\t' || Character.getType(it) == Character.SPACE_SEPARATOR.toInt() }.isNotEmpty()) return name
        if (make.isNotEmpty()) return make
        return CarWords.text("Car")
    }

/** A car's level as the screen says it. */
public data class CarLevel(
    val pct: Double,
    val source: CarSocSource,
    /**
     * The box counts it as an estimate: energy has flowed since the
     * reading, it was read before the car last left a charger, or it is
     * assumed.
     */
    val estimate: Boolean,
    /** When the car reported it or someone set it. Null when assumed. */
    val atMs: Double?,
    val energySinceWh: Double,
) {
    /**
     * Whether it is a guess the screen draws faint: assumed, or an
     * estimate with no reading under it.
     */
    val guessed: Boolean get() = source == CarSocSource.ASSUMED

    /**
     * The level in the words a charger's level is said in, for the
     * sentences and records written before cars: the car's own number is
     * "from the car", a number someone set is theirs, anything after energy
     * has flowed is FTW's estimate, and an assumption stays one.
     */
    public fun asLevel(nowMs: Double): EVText.Level {
        val origin = when {
            source == CarSocSource.ASSUMED -> EVText.Level.Origin.ASSUMED
            source == CarSocSource.VEHICLE && !estimate ->
                if (atMs?.let { nowMs - it > EVText.CAR_LEVEL_MAX_AGE_MS } == true) EVText.Level.Origin.CAR_EARLIER else EVText.Level.Origin.CAR
            source == CarSocSource.MANUAL && !estimate -> EVText.Level.Origin.YOU
            else -> EVText.Level.Origin.ESTIMATED
        }
        return EVText.Level(pct = pct, origin = origin, atMs = if (origin == EVText.Level.Origin.ESTIMATED) null else atMs, setPct = null)
    }

    /** The charger's word for the level's source, as `CarEntry` keeps it. */
    val legacySource: String
        get() = when {
            source == CarSocSource.ASSUMED -> "assumed"
            source == CarSocSource.VEHICLE && !estimate -> "vehicle"
            else -> "inferred"
        }
}

// Words

/**
 * The car's sentences. Swedish lives in the table below, as AppWords does
 * it; a sentence without a translation falls back to the app's own.
 */
public object CarWords {
    public fun text(en: String): String = if (AppWords.language == Words.Language.SV) sv[en] ?: NodeWords.text(en) else en

    /** `%@` in order, or `%1$@` by position. */
    public fun format(en: String, vararg args: String): String = AppWords.fill(text(en), args)

    internal val sv: Map<String, String> = mapOf(
        "Car" to "Bil",
        "Cars" to "Bilar",
        "Which car?" to "Vilken bil?",
        "Which car is on %@?" to "Vilken bil står på %@?",
        "None of these" to "Ingen av dessa",
        "Tap the car so FTW plans for its level and goal." to "Tryck på bilen så planerar FTW efter dess nivå och mål.",
        "Until you choose, FTW charges it as a visitor's car, from spare solar." to "Tills du väljer laddar FTW den som en besökares bil, med överbliven sol.",
        "A visitor's car" to "En besökares bil",
        "FTW does not know this car, so it shows no level." to "FTW känner inte bilen, så den visar ingen nivå.",
        "Sending your choice…" to "Skickar ditt val…",
        "FTW received your choice." to "FTW har fått ditt val.",
        "FTW now plans for %@." to "FTW planerar nu för %@.",
        "FTW now charges it as a visitor's car." to "FTW laddar den nu som en besökares bil.",
        "Level unknown" to "Nivån okänd",
        "Charge level" to "Laddnivå",
        "%@ has not told FTW. Drag to its level." to "%@ har inte sagt det till FTW. Dra till rätt nivå.",
        "from the car" to "från bilen",
        "from the car %@ + %@" to "från bilen %@ + %@",
        "set by hand" to "satt för hand",
        "set by hand %@ + %@" to "satt för hand %@ + %@",
        "assumed at plug-in" to "antagen vid inkoppling",
        "yesterday %@" to "i går %@",
        "The car stops at %@, under its goal." to "Bilen stannar vid %@, under målet.",
        "Plug it in, and it is charged by %@." to "Koppla in den, så är den laddad senast %@.",
        "It has reached its goal." to "Den har nått sitt mål.",
        // The goal's level, inside the car's ring.
        "Goal %@" to "Mål %@",
        "Set a goal" to "Sätt ett mål",
        "Change the goal" to "Ändra målet",
        "Show another car" to "Visa en annan bil",
        "goal %@" to "mål %@",
        "On %@ · %@ max" to "På %@ · max %@",
        "On %@" to "På %@",
        "Not plugged in" to "Inte inkopplad",
        "Plugged in" to "Inkopplad",
        "Charging" to "Laddar",
        "FTW first took it for %@." to "FTW trodde först att det var %@.",
        "The car said it was plugged in here." to "Bilen sa själv att den kopplades in här.",
        "Only one car could be here." to "Bara en bil kunde stå här.",
        "The charger named the car." to "Laddaren angav bilen.",
        "Set the level" to "Ange nivån",
        "Plug in the car, or let the car report, to update its level." to "Koppla in bilen, eller låt bilen rapportera, så uppdateras nivån.",
        "FTW no longer has this car." to "FTW har inte längre den här bilen.",
        "FTW no longer has that charger." to "FTW har inte längre den laddaren.",
        "That plug-in has ended." to "Den inkopplingen är slut.",
        "That car is on another charger." to "Den bilen står på en annan laddare.",
        "FTW could not take that." to "FTW kunde inte ta emot det.",
        "Your box does not keep cars yet. It may need an update." to "Din box håller inte bilar än. Den kan behöva uppdateras.",
        "Another car already has that VIN or tag." to "En annan bil har redan det VIN-numret eller den taggen.",
        "FTW keeps at most 32 cars." to "FTW håller högst 32 bilar.",
        "Name" to "Namn",
        "Battery size" to "Batteristorlek",
        "Charges at most" to "Laddar högst",
        "Not set" to "Inte angivet",
        "one phase" to "en fas",
        "two phases" to "två faser",
        "three phases" to "tre faser",
        "Level sources" to "Nivåkällor",
        "No source reports this car's level yet." to "Ingen källa rapporterar bilens nivå än.",
        "Add a source" to "Lägg till en källa",
        "Add a car" to "Lägg till en bil",
        "Remove this car" to "Ta bort bilen",
        "Remove %@?" to "Ta bort %@?",
        "FTW forgets the car and its goal. A session on it becomes a visitor's." to "FTW glömmer bilen och dess mål. En pågående laddning blir en besökares.",
        "Saving…" to "Sparar…",
        "Saved." to "Sparat.",
        "Removed." to "Borttagen.",
        "The cars FTW plans for. Each keeps its own level, goal and sources." to "Bilarna FTW planerar för. Var och en har egen nivå, eget mål och egna källor.",
        "Only the home's owner can change the cars." to "Bara hemmets ägare kan ändra bilarna.",
        "%@ kWh" to "%@ kWh",
        "New car" to "Ny bil",
        "Charges at most %@" to "Laddar högst %@",
        "No car yet" to "Ingen bil än",
        "Add your car in Settings so FTW can plan for it." to "Lägg till bilen under Inställningar så kan FTW planera för den.",
        "Cancel" to "Avbryt",
        "Remove" to "Ta bort",
        "Add" to "Lägg till",
        "Done" to "Klar",
    )
}

/** The car's sentences, from what the box said and nothing more. */
public object CarText {
    /**
     * The level a goal marks on the car's ring: none when the goal is the
     * car's own limit, which FTW does not know as a number.
     */
    public fun goalPct(s: Loadpoint.Schedule): Double? = if (s.finishAtVehicleLimit) null else min(100.0, max(0.0, s.socPct))

    /**
     * "assumed at plug-in · goal 80 %": where the level comes from, and
     * the goal the ring marks, so the mark has words.
     */
    public fun originAndGoal(origin: String, goalPct: Double?): String {
        if (goalPct == null) return origin
        return origin + " · " + CarWords.format("goal %@", AppWords.percent(goalPct))
    }

    /** "72 %", or "≈ 22 %" for an estimate. */
    public fun percent(l: CarLevel): String = (if (l.estimate) "≈ " else "") + AppWords.percent(l.pct)

    /**
     * Where the level comes from and how old it is: "from the car · 1 h
     * ago", "from the car 16:31 + 6 kWh", "set by hand · 20 min ago",
     * "assumed at plug-in". A reading is dated in minutes, never seconds;
     * once energy has flowed it says how much since when.
     */
    public fun origin(l: CarLevel, nowMs: Double, zone: ZoneId): String {
        if (l.source == CarSocSource.ASSUMED) return CarWords.text("assumed at plug-in")
        val vehicle = l.source == CarSocSource.VEHICLE
        val from = CarWords.text(if (vehicle) "from the car" else "set by hand")
        val at = l.atMs ?: return from
        if (l.estimate && l.energySinceWh >= 50) {
            return CarWords.format(if (vehicle) "from the car %@ + %@" else "set by hand %@ + %@", `when`(at, nowMs, zone), AppWords.energy(l.energySinceWh))
        }
        val age = max(0.0, nowMs - at)
        return from + " · " + PowerFormat.age(if (age < 60_000) 0.0 else floor(age / 60_000) * 60_000)
    }

    /** "16:31" today, "yesterday 16:31", else "12 Oct 16:31". */
    internal fun `when`(ms: Double, nowMs: Double, zone: ZoneId): String {
        val day = Instant.ofEpochMilli(floor(ms).toLong()).atZone(zone).toLocalDate()
        val today = Instant.ofEpochMilli(floor(nowMs).toLong()).atZone(zone).toLocalDate()
        val days = ChronoUnit.DAYS.between(day, today)
        val time = AppWords.clock(ms, zone)
        return when {
            days <= 0 -> time
            days == 1L -> CarWords.format("yesterday %@", time)
            else -> AppWords.day(ms, nowMs, zone)
        }
    }

    /**
     * "The car stops at 70 %, under its goal.": the charge limit the car
     * reported, said only where it keeps FTW from the goal. A limit at or
     * over the goal changes nothing FTW does, and as "Limit 80 %" beside
     * "Goal 80 %" it read as a second goal (Fredrik, 7 Nov 2026).
     */
    public fun limit(car: Car, goalPct: Double?): String? {
        val permille = car.chargeLimitPermille ?: return null
        if (goalPct == null) return null
        val pct = (permille.toDouble() / 10).rounded()
        if (pct >= goalPct) return null
        return CarWords.format("The car stops at %@, under its goal.", AppWords.percent(pct))
    }

    /**
     * When a car on no charger is ready, after "Not plugged in": "Plug it
     * in, and it is charged by tomorrow 08:00." Null without a goal, whose
     * own words say what FTW does then.
     */
    public fun unplugged(s: Loadpoint.Schedule?, levelPct: Double?, nowMs: Double, zone: ZoneId): String? {
        if (s == null) return null
        val goal = goalPct(s)
        if (goal != null && levelPct != null && levelPct >= goal) return CarWords.text("It has reached its goal.")
        val by = EVText.nextDeadlineMs(s, nowMs, zone)
        return CarWords.format("Plug it in, and it is charged by %@.", AppWords.day(by, nowMs, zone))
    }

    /** A charger's name as the box gives it: its driver, capitalised. */
    public fun chargerName(lp: Loadpoint): String {
        val raw = lp.driverName?.takeIf { it.isNotEmpty() } ?: lp.id
        return raw.take(1).uppercase() + raw.drop(1)
    }

    /** "On Easee · 11 kW max": the charger the car is on, one line. */
    public fun charger(lp: Loadpoint): String {
        val max = lp.maxChargeW
        if (max == null || max <= 0) return CarWords.format("On %@", chargerName(lp))
        return CarWords.format("On %@ · %@ max", chargerName(lp), AppWords.power(max))
    }

    /**
     * How the box knew which car this is, when that is worth a line: a
     * correction is shown, never silent.
     */
    public fun identified(c: ChargerCar, name: (String) -> String?): String? {
        if (c.corrected && c.correctedFrom.isNotEmpty()) {
            val was = name(c.correctedFrom) ?: return null
            return CarWords.format("FTW first took it for %@.", was)
        }
        return null
    }

    /** What a refused car op means for the person. */
    public fun refusal(r: CmdResult): String {
        val reason = r.errorArgs["reason"]?.string
        return when (r.errorCode) {
            "E_NOT_FOUND" -> CarWords.text(if (reason == "charger") "FTW no longer has that charger." else "FTW no longer has this car.")
            "E_PRECONDITION" -> when (reason) {
                "session" -> CarWords.text("That plug-in has ended.")
                "elsewhere" -> CarWords.text("That car is on another charger.")
                else -> CarWords.text("FTW could not take that.")
            }
            // Swift's `case … where`: any other subsystem falls to the default.
            "E_UNAVAILABLE" -> if (r.errorArgs["subsystem"]?.string == "cars") {
                CarWords.text("Your box does not keep cars yet. It may need an update.")
            } else {
                EVText.refusal(r)
            }
            "E_DUPLICATE" -> CarWords.text("Another car already has that VIN or tag.")
            "E_CAP_EXCEEDED" -> CarWords.text("FTW keeps at most 32 cars.")
            else -> EVText.refusal(r)
        }
    }
}
