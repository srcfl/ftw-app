package energy.ftw.wire.carrier

import energy.ftw.shared.SourceState
import energy.ftw.wire.support.hex

/**
 * What a phone holds for one home read through FTW Cloud, and how fresh it
 * is.
 *
 * The service cannot sign, so it cannot make data look fresher than the box
 * graded it. It can only delay, drop or replay, and each of those must age
 * the data or mark it stale here. A port of Go's `cloudwire.View`
 * (srcfl/ftw `go/protocol/cloudwire/view.go`); `CloudViewTests` replays the
 * protocol's freshness cases against it.
 *
 * An immutable value with no clock of its own: the caller passes phone time
 * in, so a widget or a notification can run the same rules on what the app
 * stored. [accept] and [learnOffset] return the next view, where the
 * iPhone's struct changes in place. Everything it holds belongs to the
 * current boot.
 *
 * Assumes the phone's clock is close to true time. One that runs behind
 * lets a delaying service hide that much delay.
 */
public class CloudView private constructor(
    public val home: String,
    private val key: ByteArray,
    private val s: State,
) {
    /** A view of [home] that has taken nothing yet. [boxKey] is the box's 65-byte key, as the box gave it over Noise. */
    public constructor(home: String, boxKey: ByteArray) : this(home, boxKey.copyOf(), State())

    /** Why a message was dropped. The view is unchanged after each. */
    public sealed class AcceptError(message: String) : Exception(message) {
        /** It does not verify with the box key for this home. */
        public data object Signature : AcceptError("signature")

        /**
         * The phone holds this class at the same or a higher seq, or the
         * message is from another boot and not anchored later than what
         * the phone holds.
         */
        public data object NotNewer : AcceptError("not newer")

        /** The box sends it, but never to a phone. */
        public data class NotAClass(val t: String) : AcceptError("not a class: $t")

        /** Signed by the box, but the body is not what the class says. */
        public data class Undecodable(val why: String) : AcceptError("undecodable: $why")
    }

    /** How a phone would show what it holds at one moment. */
    public data class Grades(
        /** False when no send time can be trusted: "cloud, age unverified", at best stale and never live. */
        val anchored: Boolean = false,
        /** How old the anchor is now, drift margin included. Null when unanchored. */
        val ageMs: Long? = null,
        /** Each source's effective state, keyed by opaque source id. */
        val sources: Map<String, SourceState> = emptyMap(),
        /** Each live field's state, keyed by field id as text. */
        val fields: Map<String, SourceState> = emptyMap(),
        /** Each loadpoint's state, keyed by opaque loadpoint id. */
        val loadpoints: Map<String, SourceState> = emptyMap(),
    )

    /** M's box uptime and the age of each source's newest reading at M. */
    public data class AnchorReadings(val uptimeMs: Long, val ages: Map<String, Long>)

    /** M: the newest anchored live or hb. */
    private class Anchor(
        val seq: ULong,
        val hb: Boolean,
        val boot: ByteArray,
        /** Send time by rule N, or null. */
        val wallSend: Long?,
        val uptimeMs: Long,
        val srcRev: ULong,
        val liveSeq: ULong,
        val lpSeq: ULong,
        val ages: Map<String, Long>,
    )

    private data class UptimeOffset(val offsetMs: Long, val learnedAtMs: Long)

    private data class State(
        /**
         * Empty until the first message. Go compares boots with bytes.Equal,
         * where nil and empty are one value, and so does this.
         */
        val currentBoot: ByteArray = ByteArray(0),
        val seq: Map<String, ULong> = emptyMap(),
        val noRuleN: Boolean = false,
        /** The latest anchored send time held, phone clock. Survives a reboot, so an older boot cannot come back. */
        val newest: Long = 0,
        val m: Anchor? = null,
        /** Keyed by the boot's hex. */
        val offsets: Map<String, UptimeOffset> = emptyMap(),
        val sources: Map<String, CloudWire.Source> = emptyMap(),
        val srcRev: ULong = 0uL,
        val fieldSources: Map<String, List<String>> = emptyMap(),
        val live: CloudWire.Live? = null,
        val lp: CloudWire.LP? = null,
        val cars: CloudWire.Cars? = null,
        /** When the box sent the newest lp and car, by the phone's clock, when a rule anchors it. */
        val sentAt: Map<String, Long> = emptyMap(),
        val prices: CloudWire.Prices? = null,
        val hb: CloudWire.HB? = null,
    )

    /** The box's 65-byte public key, as the box gave it over Noise. Never one from the service. A copy. */
    public val boxKey: ByteArray get() = key.copyOf()

    /** The source table. */
    public val sources: Map<String, CloudWire.Source> get() = s.sources

    /** The source table's revision. */
    public val srcRev: ULong get() = s.srcRev

    /** The sources each field's freshness follows, sent with the table. */
    public val fieldSources: Map<String, List<String>> get() = s.fieldSources

    /** The newest live this phone shows. */
    public val live: CloudWire.Live? get() = s.live

    /** The newest lp this phone shows. */
    public val lp: CloudWire.LP? get() = s.lp

    /** Each car's level and goal. A charger's `carId` joins it; where the two disagree, this wins. */
    public val cars: CloudWire.Cars? get() = s.cars

    /**
     * Kept for the screens and left out of [grade], as in Go: a price
     * window ages by its own slots, not by the box's sources.
     */
    public val prices: CloudWire.Prices? get() = s.prices

    /** The newest hb. */
    public val hb: CloudWire.HB? get() = s.hb

    /** M's box uptime and the age of each source's newest reading at M, so a screen can say how old a reading is. Null before an anchored message. */
    public val anchorReadings: AnchorReadings? get() = s.m?.let { AnchorReadings(it.uptimeMs, it.ages) }

    /**
     * A charger's level and goal as its session's car has them, when the
     * car class holds that car; the charger as sent otherwise. The box
     * fills a charger's level fields from its car, so the two agree; where
     * they do not, as when one class arrived after the other, the car
     * wins (srcfl/ftw `docs/protocol-cloud.md`, lp). `socAgeS` is then the
     * car's, counted to the car class's send; [socReadAtMs] dates it.
     */
    public fun joined(l: CloudWire.Loadpoint): CloudWire.Loadpoint {
        val car = s.cars?.car(l.carId) ?: return l
        val (source, age) = when {
            car.socPermille == null -> "unknown" to null
            car.socSource == "assumed" -> "assumed" to null
            car.socEstimate || car.socSource != "vehicle" -> "inferred" to null
            else -> "vehicle" to car.socAgeS
        }
        return l.copy(
            socPermille = car.socPermille,
            socSource = source,
            socAgeS = age,
            targetPermille = car.goal?.targetPermille?.takeIf { it > 0 },
            recurring = (car.goal?.days ?: 0L) != 0L,
            readyByMs = if (car.goal == null) null else l.readyByMs,
            surplusOnly = car.surplusOnly,
        )
    }

    /**
     * When a charger's level was read, by the phone's clock: from its car's
     * class and that class's own send time when the class holds the car,
     * from the charger's message and its send otherwise. Null without an
     * age, or when no rule anchors that send.
     */
    public fun socReadAtMs(l: CloudWire.Loadpoint): Long? {
        val car = s.cars?.car(l.carId)
        if (car != null) {
            val age = car.socAgeS ?: return null
            val sent = s.sentAt[CloudWire.MSG_CAR] ?: return null
            return sent - age * 1000
        }
        val age = l.socAgeS ?: return null
        val sent = s.sentAt[CloudWire.MSG_LP] ?: return null
        return sent - age * 1000
    }

    /** The boot the view holds, null before the first message. A copy. */
    public val boot: ByteArray? get() = if (s.currentBoot.isEmpty()) null else s.currentBoot.copyOf()

    /** H: half the smallest `staleAfterMs`, between 2 and 15 s. */
    public val heartbeatMs: Long get() = heartbeat(s.sources)

    /**
     * Rule U's anchor, from a Noise session with the box: phone time minus
     * box uptime, the smallest seen per boot. Every call renews its 24
     * hours.
     */
    public fun learnOffset(boot: ByteArray, phoneMs: Long, uptimeMs: Long): CloudView {
        val k = boot.hex
        val offset = phoneMs - uptimeMs
        val current = s.offsets[k]
        val next = if (current != null && current.offsetMs <= offset) current.copy(learnedAtMs = phoneMs) else UptimeOffset(offset, phoneMs)
        return moved(s.copy(offsets = s.offsets + (k to next)))
    }

    /**
     * Takes one box envelope that arrived at [arrivalMs] on the phone
     * clock, and returns the view that holds it. Throws [AcceptError] for a
     * message it drops; this view is unchanged either way. A snapshot's
     * envelopes go in one at a time, in rising seq.
     */
    public fun accept(envelope: CloudWire.Envelope, arrivalMs: Long): CloudView {
        if (!CloudWire.verify(key, home, envelope)) throw AcceptError.Signature
        if (envelope.t !in CloudWire.PHONE_CLASSES) throw AcceptError.NotAClass(envelope.t)
        // Decoded in full before anything changes, so a body that does not
        // decode leaves the view as it was.
        val message = try {
            Message.of(envelope.t, envelope.rawB)
        } catch (e: Exception) {
            throw AcceptError.Undecodable("${envelope.t}: ${e.message}")
        }
        val h = message.header
        val newBoot = !h.rawBoot.contentEquals(s.currentBoot)
        val lead = leads(h, arrivalMs)
        val wall = wallSend(h, arrivalMs, off = lead || (!newBoot && s.noRuleN))
        val send = sendTime(h.rawBoot, wall, h.uptimeMs, arrivalMs)

        // Another boot replaces this one only with an anchored message sent
        // after the newest one held, so a replay of an older boot cannot
        // wipe a newer one.
        if (newBoot && s.currentBoot.isNotEmpty()) {
            if (send == null || send <= s.newest) throw AcceptError.NotNewer
        }
        val held = if (newBoot) 0uL else s.seq[envelope.t] ?: 0uL
        if (h.seq <= held) {
            // Over QUIC a live without its table can overtake the one that
            // carries it. The late one still brings a newer table, and
            // nothing else (Freshness case 17).
            val l = (message as? Message.Live)?.live
            val table = l?.sources
            if (!newBoot && l != null && table != null && l.srcRev > s.srcRev) {
                return moved(s.copy(sources = table, srcRev = l.srcRev, fieldSources = l.fieldSources ?: emptyMap()))
            }
            throw AcceptError.NotNewer
        }

        var n = if (newBoot) reset(s, h.rawBoot) else s
        if (lead) n = n.copy(noRuleN = true)
        when (message) {
            is Message.Live -> {
                val l = message.live
                n = n.copy(live = l)
                if (l.sources != null) n = n.copy(sources = l.sources, srcRev = l.srcRev, fieldSources = l.fieldSources ?: emptyMap())
                if (send != null) {
                    n = setM(n, Anchor(h.seq, false, h.rawBoot, wall, h.uptimeMs, l.srcRev, h.seq, 0uL, l.ages))
                }
            }
            is Message.LP -> n = n.copy(lp = message.lp)
            is Message.Cars -> n = n.copy(cars = message.cars)
            is Message.Prices -> n = n.copy(prices = message.prices)
            is Message.HB -> {
                val b = message.hb
                n = n.copy(hb = b)
                if (send != null) {
                    n = setM(n, Anchor(h.seq, true, h.rawBoot, wall, h.uptimeMs, b.srcRev, b.liveSeq, b.lpSeq, b.ages))
                }
            }
            is Message.Other -> {}
        }
        n = n.copy(seq = n.seq + (envelope.t to h.seq))
        if (envelope.t == CloudWire.MSG_LP || envelope.t == CloudWire.MSG_CAR) {
            n = n.copy(sentAt = if (send != null) n.sentAt + (envelope.t to send) else n.sentAt - envelope.t)
        }
        if (send != null && send > n.newest) n = n.copy(newest = send)
        return moved(n)
    }

    /**
     * The send time the phone trusts for one box message arriving at
     * [arrivalMs], or null when neither rule anchors it. What a
     * notification asks of an alert before it shows the event's own text.
     */
    public fun sentMs(header: CloudWire.Header, arrivalMs: Long): Long? {
        val off = leads(header, arrivalMs) || (header.rawBoot.contentEquals(s.currentBoot) && s.noRuleN)
        return sendTime(header.rawBoot, wallSend(header, arrivalMs, off), header.uptimeMs, arrivalMs)
    }

    /**
     * When the box sent M, by the phone clock, or null while nothing
     * anchored is held. The age on screen counts from here.
     */
    public fun anchorSentMs(nowMs: Long): Long? {
        val m = s.m ?: return null
        return sendTime(m.boot, if (s.noRuleN) null else m.wallSend, m.uptimeMs, nowMs)
    }

    /** The protocol's state rules at [nowMs]. They can only make the box's own grades worse. */
    public fun grade(nowMs: Long): Grades {
        var t = 0L
        var anchor: Anchor? = null
        var anchored = false
        var ageMs: Long? = null
        val m = s.m
        val send = anchorSentMs(nowMs)
        if (m != null && send != null) {
            anchor = m
            t = maxOf(0L, nowMs - send)
            val off = s.offsets[m.boot.hex]
            if (ruleU(m.boot, m.uptimeMs, nowMs) == send && off != null) {
                t += (nowMs - off.learnedAtMs) / RULE_U_DRIFT_DIVISOR
            }
            anchored = true
            ageMs = t
        }

        // 1. A table older than M names leaves every source stale until the
        //    new one arrives. 3 and 4. Otherwise each age moves on by t, and
        //    the worse of the box's grade and that one wins.
        val tableBehind = anchor != null && anchor.srcRev > s.srcRev
        val sources = LinkedHashMap<String, SourceState>()
        for ((id, src) in s.sources) {
            var state = src.state
            if (anchor != null && !tableBehind) {
                val age = anchor.ages[id]
                if (age != null) state = maxOf(state, ladder(age + t, src.staleAfterMs))
            } else {
                state = maxOf(state, SourceState.STALE)
            }
            sources[id] = state
        }

        // 2. An hb that names a newer live or lp than the phone holds makes
        //    those values stale. 5. A field follows the worst of its sources;
        //    one with none is live while t ≤ 2H.
        val fields = LinkedHashMap<String, SourceState>()
        val live = s.live
        if (live != null) {
            val behind = anchor?.let { it.hb && it.liveSeq > (s.seq[CloudWire.MSG_LIVE] ?: 0uL) } ?: true
            for (f in live.fields.keys) {
                var state = SourceState.LIVE
                val srcs = s.fieldSources[f] ?: emptyList()
                if (srcs.isEmpty() && t > 2 * heartbeatMs) state = SourceState.STALE
                for (id in srcs) state = maxOf(state, sources[id] ?: SourceState.STALE)
                if (behind) state = maxOf(state, SourceState.STALE)
                fields[f] = state
            }
        }
        val loadpoints = LinkedHashMap<String, SourceState>()
        val lp = s.lp
        if (lp != null) {
            val behind = anchor?.let { it.hb && it.lpSeq > (s.seq[CloudWire.MSG_LP] ?: 0uL) } ?: true
            for (l in lp.loadpoints) {
                var state = sources[l.src] ?: SourceState.STALE
                if (behind) state = maxOf(state, SourceState.STALE)
                loadpoints[l.id] = state
            }
        }
        return Grades(anchored, ageMs, sources, fields, loadpoints)
    }

    /**
     * The next moment [grade] would change with no message arriving: a
     * source's age passing S, 2S or 6S, a field with no source passing 2H,
     * or rule U's anchor lapsing. Null while nothing anchored is held. It
     * may come a little early, never late, so a clock can wait for exactly
     * this.
     */
    public fun nextGradeChange(nowMs: Long): Long? {
        val m = s.m ?: return null
        val send = anchorSentMs(nowMs) ?: return null
        var next: Long? = null
        fun consider(at: Long) {
            val n = next
            if (at > nowMs && (n == null || at < n)) next = at
        }
        // Rule U's margin makes ages run a little fast; starting the wait
        // that much sooner keeps the clock from passing a change.
        var drift = 0L
        val off = s.offsets[m.boot.hex]
        if (ruleU(m.boot, m.uptimeMs, nowMs) == send && off != null) {
            drift = (nowMs - off.learnedAtMs) / RULE_U_DRIFT_DIVISOR
            consider(off.learnedAtMs + RULE_U_LIFETIME_MS + 1)
        }
        for ((id, src) in s.sources) {
            if (src.staleAfterMs <= 0) continue
            val age = m.ages[id] ?: continue
            for (k in longArrayOf(1, 2, 6)) consider(send + k * src.staleAfterMs - age + 1 - drift)
        }
        consider(send + 2 * heartbeatMs + 1 - drift)
        return next
    }

    override fun toString(): String = "CloudView(home=$home, boot=${s.currentBoot.hex}, srcRev=${s.srcRev}, seq=${s.seq})"

    // Private

    private fun moved(next: State): CloudView = CloudView(home, key, next)

    private sealed interface Message {
        val header: CloudWire.Header

        class Live(val live: CloudWire.Live) : Message {
            override val header: CloudWire.Header get() = live.header
        }

        class LP(val lp: CloudWire.LP) : Message {
            override val header: CloudWire.Header get() = lp.header
        }

        class Cars(val cars: CloudWire.Cars) : Message {
            override val header: CloudWire.Header get() = cars.header
        }

        class Prices(val prices: CloudWire.Prices) : Message {
            override val header: CloudWire.Header get() = prices.header
        }

        class HB(val hb: CloudWire.HB) : Message {
            override val header: CloudWire.Header get() = hb.header
        }

        /** Classes the view only orders by seq. */
        class Other(override val header: CloudWire.Header) : Message

        companion object {
            fun of(t: String, b: ByteArray): Message = when (t) {
                CloudWire.MSG_LIVE -> Live(CloudWire.Live.from(b))
                CloudWire.MSG_LP -> LP(CloudWire.LP.from(b))
                CloudWire.MSG_CAR -> Cars(CloudWire.Cars.from(b))
                CloudWire.MSG_PRICES -> Prices(CloudWire.Prices.from(b))
                CloudWire.MSG_HB -> HB(CloudWire.HB.from(b))
                else -> Other(CloudWire.Header.from(b))
            }
        }
    }

    /** A `wallMs` this far ahead of the phone turns rule N off for its boot. */
    private fun leads(h: CloudWire.Header, arrivalMs: Long): Boolean = h.wallMs?.let { it > arrivalMs + RULE_N_LEAD_MS } ?: false

    /**
     * Rule N: the earlier of `wallMs` and arrival, so a fast box clock
     * cannot make data look fresher. Null without a wall time, with rule N
     * off, or before 1970, which Go's -1 sentinel also refuses.
     */
    private fun wallSend(h: CloudWire.Header, arrivalMs: Long, off: Boolean): Long? {
        val wallMs = h.wallMs ?: return null
        if (off) return null
        val send = minOf(wallMs, arrivalMs)
        return if (send >= 0) send else null
    }

    /** The earlier of rule N and rule U, or null when neither applies at [nowMs]. */
    private fun sendTime(boot: ByteArray, wall: Long?, uptimeMs: Long, nowMs: Long): Long? {
        val u = ruleU(boot, uptimeMs, nowMs) ?: return wall
        if (wall == null) return u
        return minOf(wall, u)
    }

    private fun ruleU(boot: ByteArray, uptimeMs: Long, nowMs: Long): Long? {
        val off = s.offsets[boot.hex] ?: return null
        if (nowMs - off.learnedAtMs > RULE_U_LIFETIME_MS) return null
        return off.offsetMs + uptimeMs
    }

    public companion object {
        /**
         * How far ahead of the phone clock a box's `wallMs` may be before
         * the phone stops trusting the box clock for that boot (rule N).
         */
        public const val RULE_N_LEAD_MS: Long = 2_000

        /** How long an uptime offset learned over Noise stays usable (rule U). */
        public const val RULE_U_LIFETIME_MS: Long = 24 * 60 * 60 * 1000

        /**
         * Rule U adds 0.01 % of the time since the offset was learned to
         * every age, because box clocks drift.
         */
        internal const val RULE_U_DRIFT_DIVISOR: Long = 10_000

        /** H for a source table: clamp(smallest staleAfterMs ÷ 2, 2 s, 15 s), and 15 s when no source has a cadence. */
        public fun heartbeat(table: Map<String, CloudWire.Source>): Long {
            val smallest = table.values.map { it.staleAfterMs }.filter { it > 0 }.minOrNull() ?: return 15_000
            return minOf(maxOf(smallest / 2, 2_000), 15_000)
        }

        /** Grades an age the way the box grades its own sources. */
        internal fun ladder(ageMs: Long, staleAfterMs: Long): SourceState = when {
            staleAfterMs <= 0 -> SourceState.NEVER
            ageMs <= staleAfterMs -> SourceState.LIVE
            ageMs <= 2 * staleAfterMs -> SourceState.LAGGING
            ageMs <= 6 * staleAfterMs -> SourceState.STALE
            else -> SourceState.DOWN
        }

        private fun setM(n: State, a: Anchor): State {
            val m = n.m
            return if (m == null || a.seq > m.seq) n.copy(m = a) else n
        }

        /** When the boot changes, the phone drops what it held and waits for that boot's full live. */
        private fun reset(n: State, boot: ByteArray): State = State(
            currentBoot = boot.copyOf(),
            newest = n.newest,
            offsets = n.offsets,
        )
    }
}
