package energy.ftw.shared

/**
 * The freshness band in words: the web app's FreshnessBand.
 *
 * Two facts that never collapse into one: how frames reach this phone
 * (`carrier`) and whether the box's own devices are answering
 * (`srcState`). The band claims live only while readings arrive now, and
 * never claims a problem it has not confirmed: connecting while the cache
 * is on screen is normal, not a fault.
 */
public object Freshness {
    /** The band's colour meaning. */
    public enum class Tone { LIVE, STALE, REACHING, LOST, BUSY }

    /**
     * How long the band counts a wait in seconds. Past this, a growing
     * counter only looks broken; the band says it cannot reach the box and
     * when the last reading was.
     */
    public const val COUNT_FOR_MS: Double = 20_000.0

    /** The band as shown. */
    public data class Band(
        val tone: Tone,
        val message: String,
        /** Seconds waited, or the boot percentage. Changes every second. */
        val wait: String?,
        /**
         * The age of what is on screen, as its own field. "—" means the box
         * cannot place the reading at all, which happens after a restart.
         */
        val age: String?,
    )

    /** The band for a session as it stands. */
    public fun band(
        carrier: CarrierKind,
        transport: CarrierKind,
        srcState: SourceState,
        ageMs: Double?,
        phase: SessionPhase,
        waitMs: Double,
        bootPct: Int?,
        noCarrier: Boolean,
        busy: Boolean = false,
        lastReading: String? = null,
    ): Band {
        val reaching = !noCarrier && phase in setOf(
            SessionPhase.IDLE,
            SessionPhase.HANDSHAKING,
            SessionPhase.SUBSCRIBING,
            SessionPhase.FAILED,
            SessionPhase.BOOTING,
        )
        val connected = carrier.connected
        // The relay turned this phone away because the home already has as
        // many phones watching as it serves. Not a fault, and not ours to fix.
        val turnedAway = busy && !connected && reaching

        // A box that is starting says so for as long as it takes. Anything
        // else that has not connected for a while is said as such.
        val longWait = reaching && !turnedAway && phase != SessionPhase.BOOTING && waitMs >= COUNT_FOR_MS
        val tone = when {
            connected -> if (srcState == SourceState.LIVE) Tone.LIVE else Tone.STALE
            turnedAway -> Tone.BUSY
            reaching && !longWait -> Tone.REACHING
            else -> Tone.LOST
        }

        val message = when {
            connected && carrier == CarrierKind.CLOUD -> when (srcState) {
                // The box signed every reading; the anchor says how old it
                // is. Without one the copy is never live and its age is
                // unverified.
                SourceState.LIVE -> Words.text("Live via FTW Cloud")
                SourceState.NEVER -> Words.text("FTW Cloud connected · no reading yet")
                SourceState.DOWN -> Words.text("FTW Cloud connected · a device stopped responding")
                else -> if (ageMs == null) Words.text("FTW Cloud · age unverified") else Words.text("FTW Cloud connected · readings")
            }
            connected && carrier == CarrierKind.TUNNEL -> when (srcState) {
                // The box's own session, end to end; FTW Cloud only carries it.
                SourceState.LIVE -> Words.text("Live, encrypted via FTW Cloud")
                SourceState.NEVER -> Words.text("Encrypted via FTW Cloud · no reading yet")
                SourceState.DOWN -> Words.text("Encrypted via FTW Cloud · a device stopped responding")
                else -> Words.text("Encrypted via FTW Cloud · readings")
            }
            connected -> {
                val webrtc = carrier == CarrierKind.WEBRTC
                when (srcState) {
                    SourceState.LIVE -> Words.text(if (webrtc) "Live at home" else "Live via encrypted relay")
                    SourceState.NEVER -> Words.text(
                        if (webrtc) "Home link connected · no reading yet" else "Encrypted relay connected · no reading yet",
                    )
                    SourceState.DOWN -> Words.text(
                        if (webrtc) {
                            "Home link connected · a device stopped responding"
                        } else {
                            "Encrypted relay connected · a device stopped responding"
                        },
                    )
                    else -> Words.text(if (webrtc) "Home link connected · readings" else "Encrypted relay connected · readings")
                }
            }
            // The box is reachable; it told this phone to leave.
            phase == SessionPhase.TERMINATED -> Words.text("Access ended")
            turnedAway -> Words.text("FTW is busy")
            phase == SessionPhase.BOOTING -> Words.text("Your box is starting")
            longWait -> lastReading?.let { Words.format("Can't reach your box · last reading %@", it) }
                ?: Words.text("Can't reach your box")
            reaching -> when {
                phase == SessionPhase.FAILED -> Words.text("Reconnecting to your box")
                phase == SessionPhase.SUBSCRIBING -> Words.text("Waiting for live readings")
                phase == SessionPhase.HANDSHAKING && transport == CarrierKind.RELAY -> Words.text("Securing encrypted relay")
                phase == SessionPhase.HANDSHAKING && transport == CarrierKind.TUNNEL -> Words.text("Securing link via FTW Cloud")
                phase == SessionPhase.HANDSHAKING && transport == CarrierKind.WEBRTC -> Words.text("Securing home link")
                else -> Words.text("Connecting to your box")
            }
            else -> Words.text("Can't reach your box")
        }

        var wait: String? = null
        if (reaching && !turnedAway && !longWait) {
            wait = if (phase == SessionPhase.BOOTING && bootPct != null) {
                "$bootPct%"
            } else {
                "${maxOf(0, (waitMs / 1000).toInt())}s"
            }
        }

        var age: String? = null
        if (!(connected && (srcState == SourceState.LIVE || srcState == SourceState.NEVER))) {
            age = if (ageMs != null) {
                if (ageMs.isFinite()) PowerFormat.age(ageMs) else null
            } else {
                "—"
            }
        }
        return Band(tone, message, wait, age)
    }
}
