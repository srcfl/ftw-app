package energy.ftw.kit.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.EVText
import energy.ftw.kit.rounded
import energy.ftw.kit.support.Cancellable
import energy.ftw.shared.CarrierKind
import energy.ftw.shared.SessionPhase
import energy.ftw.shared.Words
import energy.ftw.wire.protocol.ApiMethod
import energy.ftw.wire.support.bool
import energy.ftw.wire.support.get
import energy.ftw.wire.support.number
import energy.ftw.wire.support.string
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

/**
 * Whether the house is lived in or stands empty, as the plan should expect
 * it: Home, or Away with a return time or with no end (srcfl/ftw-app#374,
 * srcfl/ftw#2552). Away changes the consumption the plan expects, for each
 * quarter up to the return, and nothing else: no heating, no car.
 *
 * The box holds the choice. `GET /api/loadmodel` says `profile` and
 * `away_until_ms`, and `POST /api/loadmodel/profile` changes it, from an
 * owner, with no passkey. A box that leaves `away_until_ms` out does not
 * plan for an empty house, and one that says `enabled: false` has no
 * consumption forecast: neither is offered the choice.
 *
 * The screen shows what the box holds. A choice on its way waits beside
 * it; a refusal or a lost connection leaves the box's state and says why.
 * The box goes back to Home by itself at the return time, so a time that
 * has passed is Home here too, and the box is asked again. The twin of
 * AwayModel.swift; each change runs to its end in [scope], the owner's.
 */
public class AwayModel(private val site: SiteModel, private val scope: CoroutineScope) {
    /** What the box holds. Home carries no return time. */
    public class Status(public val away: Boolean, untilMs: Double? = null) {
        /**
         * When the house is lived in again, Unix time in ms. Null: no end,
         * or at home.
         */
        public val untilMs: Double? = if (away) untilMs else null

        /**
         * Away at a moment: a return time that has passed is home, as on
         * the box, which needs no timer for it.
         */
        public fun isAway(atMs: Double): Boolean = away && (untilMs?.let { atMs < it } ?: true)

        /** As Swift's `Codable` writes it, for the phone's copy. */
        internal val json: JsonElement
            get() = buildJsonObject {
                put("away", away)
                untilMs?.let { put("untilMs", it) }
            }

        override fun equals(other: Any?): Boolean = other is Status && away == other.away && untilMs == other.untilMs

        override fun hashCode(): Int = 31 * away.hashCode() + (untilMs?.hashCode() ?: 0)

        override fun toString(): String = "Status(away=$away, untilMs=$untilMs)"

        public companion object {
            /**
             * The box's answer, or null where it offers no choice: a box
             * with no consumption forecast, or one from before the plan
             * followed the choice, which sends no `away_until_ms`.
             */
            public fun from(json: JsonElement?): Status? {
                json ?: return null
                if (json["enabled"]?.bool == false) return null
                val profile = json["profile"]?.string ?: return null
                val until = json["away_until_ms"]?.number ?: return null
                return Status(away = profile == "away", untilMs = until.takeIf { it > 0 })
            }

            /** The phone's copy, as [json] wrote it. */
            internal fun kept(json: JsonElement?): Status? {
                json as? JsonObject ?: return null
                return Status(away = json["away"]?.bool ?: return null, untilMs = json["untilMs"]?.number)
            }
        }
    }

    /** What an owner asks for. */
    public sealed interface Ask {
        public data object Home : Ask

        /** Away until a time, or with no end. */
        public data class Away(val untilMs: Double?) : Ask
    }

    public enum class Phase {
        /** Not read yet. */
        UNKNOWN,
        READY,

        /** The box offers no choice: older software, or no forecast. */
        ABSENT,
    }

    public var status: Status? by mutableStateOf(null)
        private set
    public var phase: Phase by mutableStateOf(Phase.UNKNOWN)
        private set

    /** What was asked for, while it is on its way to the box. */
    public var pending: Ask? by mutableStateOf(null)
        private set

    /** The last write failed: the box's own words, or a sentence. */
    public var problem: String? by mutableStateOf(null)
        private set

    /** Moves when a return time passes, so the screens draw Home. */
    public var returns: Int by mutableIntStateOf(0)
        private set

    private var ask: LiveAsk? = null
    private var active = 0
    private var want = 0
    private var returning: Cancellable? = null

    /**
     * What `away-<site>` holds: the box's last answer, so Plan says Away at
     * once on the next launch, and the box's answer corrects it.
     */
    internal class File(val status: Status?, val absent: Boolean, val version: Int = VERSION) {
        val json: JsonElement
            get() = buildJsonObject {
                put("version", version)
                put("status", status?.json ?: JsonNull)
                put("absent", absent)
            }

        companion object {
            const val VERSION: Int = 1

            fun decode(json: JsonElement): File? {
                json as? JsonObject ?: return null
                return File(
                    status = Status.kept(json["status"]),
                    absent = json["absent"]?.bool ?: false,
                    version = json["version"]?.number?.toInt() ?: return null,
                )
            }
        }
    }

    init {
        val kept = site.keptFile(FILE)?.let(File::decode)
        if (kept != null && kept.version == File.VERSION) {
            status = kept.status
            if (kept.absent) phase = Phase.ABSENT else if (kept.status != null) phase = Phase.READY
        }
        // Swift's closure holds the model weakly; here the site holds it
        // for as long as the site lives, which is as long as the model does.
        site.keepFile(FILE) {
            if (phase == Phase.UNKNOWN) null else File(status, absent = phase == Phase.ABSENT).json
        }
        awaitReturn()
    }

    // What the screens show

    /**
     * The choice is drawn: the box plans for an empty house and has said
     * which it is. A viewer sees it too.
     */
    public val offered: Boolean get() = site.hasPassthrough && phase == Phase.READY && status != null

    /** Only an owner changes it. */
    public val mayChange: Boolean get() = site.canConfigure && site.hasPassthrough

    /**
     * An owner whose box has spoken on a live stream: a change can reach
     * it.
     */
    public val reachable: Boolean
        get() = mayChange && offered && site.heardFromBox && site.session.phase == SessionPhase.STREAMING && site.carrier != CarrierKind.CACHE

    /** A change can go now: nothing else is on its way. */
    public val canChange: Boolean get() = reachable && pending == null

    /** Away now, as the box holds it. */
    public val isAway: Boolean
        get() {
            // Read, so a screen that draws it redraws when the return time passes.
            if (returns < 0) return false
            return status?.isAway(site.scheduler.nowMs) ?: false
        }

    /** The return time the box holds while away, or null. */
    public val untilMs: Double? get() = if (isAway) status?.untilMs else null

    /**
     * The return time on screen: the one asked for while it is on its way,
     * else the box's.
     */
    public val shownUntilMs: Double?
        get() {
            (pending as? Ask.Away)?.let { return it.untilMs }
            return untilMs
        }

    /** The household's time zone: a return time is a time at the house. */
    public val zone: ZoneId get() = EVText.householdZone(boxTZ = site.session.box?.tz)

    public val nowMs: Double get() = site.scheduler.nowMs

    /**
     * "Away until Fri 16:00", or "Away" with no end. Null at home, and
     * where the box offers no choice.
     */
    public val line: String?
        get() = if (offered && isAway) line(untilMs, nowMs, zone) else null

    /**
     * The same in the width of a tile: "Away · Fri 16:00", the clock alone
     * for a return today, and the date alone past the week.
     */
    public val brief: String?
        get() = if (offered && isAway) brief(untilMs, nowMs, zone) else null

    /**
     * The sentence under the choice: what failed, why it rests, or what
     * the box will do.
     */
    public val foot: String
        get() {
            problem?.let { return it }
            if (!mayChange) return AppWords.text("Only the owner of this home can change that.")
            if (!isAway) return AwayWords.text("Away tells the plan to expect an empty house.")
            return if (untilMs == null) {
                AwayWords.text("Away until you choose Home.")
            } else {
                AwayWords.text("Your box goes back to Home by itself at that time.")
            }
        }

    // Reading

    /** Someone looks: Plan, or the mode sheet. */
    public fun activate() {
        active += 1
        if (ask == null) {
            ask = LiveAsk(
                site,
                scope,
                ttlMs = STAND_MS,
                want = {
                    if (active > 0 && site.hasPassthrough) "away $want" else null
                },
                ask = { load() },
            )
        }
        ask?.evaluate()
    }

    public fun deactivate() {
        active = max(0, active - 1)
        ask?.evaluate()
    }

    internal suspend fun load() {
        try {
            take(site.callBox(ApiMethod.GET, READ_PATH))
        } catch (e: BoxApiError) {
            // Any other failure leaves what is shown; the ask comes again.
            if (e.status != 404 && e.code != "E_UNKNOWN_OP") throw e
            status = null
            phase = Phase.ABSENT
            awaitReturn()
        }
    }

    /** The box's answer to a read: its state, or that it offers no choice. */
    private fun take(json: JsonElement?) {
        val next = Status.from(json)
        status = next
        phase = if (next != null) Phase.READY else Phase.ABSENT
        awaitReturn()
    }

    /**
     * At the return time the box is home again by itself: draw it, and ask
     * the box.
     */
    private fun awaitReturn() {
        returning?.cancel()
        returning = null
        val status = status ?: return
        val until = status.untilMs ?: return
        val wait = until - site.scheduler.nowMs
        if (!(wait > 0)) return
        returning = site.scheduler.after(wait + 1_000) {
            returns += 1
            want += 1
            ask?.evaluate()
        }
    }

    // Changing it

    /**
     * Home, or Away. The box decides: what it answers is what shows, and a
     * write that failed leaves its state and says why. True once the box
     * took it.
     */
    public suspend fun set(ask: Ask): Boolean = scope.runToEnd { setting(ask) }

    private suspend fun setting(ask: Ask): Boolean {
        if (!canChange) return false
        val until = (ask as? Ask.Away)?.untilMs
        if (until != null && until <= site.scheduler.nowMs) {
            problem = AwayWords.text("That time has passed. Choose a later one.")
            return false
        }
        pending = ask
        problem = null
        try {
            val next = Status.from(site.callBox(ApiMethod.POST, WRITE_PATH, body = body(ask)))
            if (next != null) {
                status = next
                phase = Phase.READY
                awaitReturn()
            } else {
                // An answer without the state: ask the box what it holds.
                reload()
            }
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: BoxApiError) {
            problem = e.said ?: if (e.code == "E_NO_ANSWER") AwayWords.text("Your box didn't answer. Nothing has changed.") else e.help
        } catch (_: Exception) {
            problem = AwayWords.text("Your box didn't answer. Nothing has changed.")
        } finally {
            pending = null
        }
        return false
    }

    /** The box asked again after a write; a failure leaves what is shown. */
    private suspend fun reload() {
        try {
            load()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The write went through; the next look reads what the box holds.
        }
    }

    public companion object {
        public const val READ_PATH: String = "/api/loadmodel"
        public const val WRITE_PATH: String = "/api/loadmodel/profile"
        internal const val FILE: String = "away"

        /**
         * How long the box's answer stands when someone starts looking
         * again. It changes on the box's page or another phone, never often.
         */
        internal const val STAND_MS: Double = 15 * 60_000.0

        /**
         * The box takes a return time up to a year ahead; the picker stops
         * a day short of it, so a slow send is never refused.
         */
        public const val LONGEST_MS: Double = 364 * 86_400_000.0

        /** The nearest return time the picker offers. */
        public const val SOONEST_MS: Double = 5 * 60_000.0

        /** "Away until Fri 16:00", or "Away" with no end. */
        public fun line(untilMs: Double?, nowMs: Double, zone: ZoneId): String {
            untilMs ?: return AwayWords.text("Away")
            return AwayWords.format("Away until %@", AppWords.day(untilMs, nowMs, zone))
        }

        /** "Away · Fri 16:00", the clock alone for a return today, and the date alone past the week. */
        public fun brief(untilMs: Double?, nowMs: Double, zone: ZoneId): String {
            untilMs ?: return AwayWords.text("Away")
            val at = Instant.ofEpochMilli(floor(untilMs).toLong()).atZone(zone)
            val now = Instant.ofEpochMilli(floor(nowMs).toLong()).atZone(zone)
            val days = ChronoUnit.DAYS.between(now.toLocalDate(), at.toLocalDate())
            val clock = AppWords.clock(untilMs, zone)
            val time = when {
                days <= 0L -> clock
                days < 7L -> "${AppWords.text(EVText.dayLabels[at.dayOfWeek.value - 1])} $clock"
                else -> "${at.dayOfMonth} ${AppWords.text(AppWords.monthLabels[at.monthValue - 1])}"
            }
            return "${AwayWords.text("Away")} · $time"
        }

        /** The return time a new choice starts from: this hour tomorrow. */
        public fun suggestedUntilMs(nowMs: Double): Double {
            val hour = 3_600_000.0
            return ceil((nowMs + 24 * hour) / hour) * hour
        }

        /** The write's body. The return time goes as a whole number: Core reads an int64. */
        public fun body(ask: Ask): JsonElement = buildJsonObject {
            when (ask) {
                Ask.Home -> put("profile", "home")
                is Ask.Away -> {
                    put("profile", "away")
                    ask.untilMs?.let { put("until_ms", it.rounded().toLong()) }
                }
            }
        }
    }
}

/**
 * The words of Home and Away, in English or Swedish. Keyed by the English,
 * so a missing entry shows English; a test reads the sources and fails on
 * any sentence without Swedish.
 */
public object AwayWords {
    public fun text(en: String): String = if (AppWords.language == Words.Language.SV) sv[en] ?: AppWords.text(en) else en

    /** Each `%@` in order, as on iPhone. */
    public fun format(en: String, vararg args: String): String {
        var out = text(en)
        for (a in args) {
            val at = out.indexOf("%@")
            if (at < 0) break
            out = out.replaceRange(at, at + 2, a)
        }
        return out
    }

    internal val sv: Map<String, String> = mapOf(
        "Home or away" to "Hemma eller borta",
        "Home" to "Hemma",
        "Away" to "Borta",
        "FTW plans for your usual use." to "FTW planerar för er vanliga förbrukning.",
        "FTW plans for an empty house. Heating and car charging stay as they are." to "FTW planerar för ett tomt hus. Värme och billaddning ändras inte.",
        "Back at a set time" to "Tillbaka en bestämd tid",
        "Back" to "Tillbaka",
        "Away until %@" to "Borta till %@",
        "Away tells the plan to expect an empty house." to "Borta säger åt planen att räkna med ett tomt hus.",
        "Away until you choose Home." to "Borta tills du väljer Hemma.",
        "Your box goes back to Home by itself at that time." to "Boxen går tillbaka till Hemma av sig själv vid den tiden.",
        "That time has passed. Choose a later one." to "Den tiden har passerat. Välj en senare.",
        "Your box didn't answer. Nothing has changed." to "Boxen svarade inte. Inget har ändrats.",
    )
}
