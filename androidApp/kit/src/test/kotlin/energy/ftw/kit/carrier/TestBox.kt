package energy.ftw.kit.carrier

import energy.ftw.kit.protocol.Subscription
import energy.ftw.kit.support.Cancellable
import energy.ftw.kit.support.Scheduler
import energy.ftw.wire.protocol.Cbor
import energy.ftw.wire.protocol.Contract
import energy.ftw.wire.protocol.Envelope
import energy.ftw.wire.protocol.Frame
import energy.ftw.wire.protocol.ModeInfo
import energy.ftw.wire.protocol.Proto
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.floor
import kotlin.math.max

/**
 * The other end of the protocol, for the session's tests: a stand-in for
 * the iPhone's `SimulatedBox` (FTWDemo), with only what SessionTests.swift
 * asks of it. It speaks frames exactly as the box does: hello, the
 * subscription and its stream, prices, the passthrough API priced by
 * route, and the mode command with its ack and result. `:demo` brings the
 * whole simulated box, and this goes.
 */
class TestBox(
    private val scheduler: Scheduler,
    private val requireStepUp: Boolean = false,
    uptimeAtStartMs: Double = 3_600_000.0,
) {
    private val bootedAtMs = scheduler.nowMs - uptimeAtStartMs

    /** Frames to the app. */
    var send: ((ByteArray) -> Unit)? = null

    var booting = false

    /** Silence instead of answers, to test the app's deadlines. */
    var mute = false

    /** Ack commands but never report a result. */
    var neverConfirm = false

    /** Every API request, as "METHOD /path", in the order it came. */
    val asks = mutableListOf<String>()

    private var subscription: Subscription? = null
    private var telemetry: Cancellable? = null
    private var seq = 0uL
    private var controlRev = 1uL
    private var modeKey = MODES[0].key
    private var lastSent = emptyMap<Int, Double>()

    val uptimeMs: Double get() = scheduler.nowMs - bootedAtMs

    // Frames in

    fun receive(bytes: ByteArray) {
        if (mute) return
        val frame = runCatching { Frame.decode(bytes) }.getOrNull() ?: return
        val env = frame.envelope
        val body = env.b ?: Cbor.EMPTY_MAP
        when (env.t) {
            "hello" -> onHello(body)
            "sub" -> {
                val first = subscription == null
                subscription = Subscription(body["bucket"]?.int32 ?: 512, body["hz"]?.double ?: 1.0)
                if (first) sendSnap()
                restartTelemetry()
            }
            "price.get" -> {
                // The box decodes times into int64 and drops a body with a
                // fraction in one, answering nothing. So does this.
                val from = wholeMs(body["fromMs"]) ?: return
                val to = wholeMs(body["toMs"]) ?: return
                sendBulk(Envelope("price", env.id, prices(from, to)))
            }
            "api.req" -> onApi(env.id, body)
            "cmd" -> onCommand(body)
        }
    }

    /** An integer, as Go's int64 decoding demands; a float is refused. */
    private fun wholeMs(c: Cbor?): Double? = when (c) {
        is Cbor.Unsigned -> c.value.toDouble()
        is Cbor.Negative -> -1.0 - c.value.toDouble()
        else -> null
    }

    private fun onHello(body: Cbor) {
        val wantsSub = body["sub"]?.takeIf { it.entries != null }
        val pairs = mutableListOf(
            "proto" to Cbor.int(Proto.MAX),
            "mode" to Cbor.Text(if (booting) "booting" else "full"),
            "box" to Cbor.map("id" to Cbor.Text("demo-box"), "build" to Cbor.Text("0.131.0-demo"), "tz" to Cbor.Text("Europe/Stockholm")),
            "clock" to Cbor.map("source" to Cbor.Text("ntp"), "syncedAtMs" to Cbor.number(scheduler.nowMs - 60_000), "uptimeMs" to Cbor.number(uptimeMs)),
            "caps" to Cbor.Array(CAPS.map { Cbor.Text(it) }),
            "modes" to Cbor.Array(
                MODES.map { Cbor.map("key" to Cbor.Text(it.key), "label" to Cbor.Text(it.label), "tooltip" to Cbor.Text(it.tooltip), "tier" to Cbor.Text(it.tier)) },
            ),
            "role" to Cbor.Text(Contract.ROLE_OWNER),
            "scopes" to Cbor.Array(Contract.SCOPES.map { Cbor.Text(it) }),
        )
        if (booting) {
            pairs += "boot" to Cbor.map("phase" to Cbor.Text("vacuum"), "pct" to Cbor.int(40), "etaMs" to Cbor.Null)
        } else if (wantsSub != null) {
            pairs += "subscribed" to Cbor.Bool(true)
        }
        sendBulk(Envelope("hello_ok", b = Cbor.map(pairs)))
        if (!booting && wantsSub != null) {
            subscription = Subscription(wantsSub["bucket"]?.int32 ?: 512, wantsSub["hz"]?.double ?: 1.0)
            sendSnap()
            restartTelemetry()
        }
    }

    // Telemetry

    /** A house that moves a little each second, so a delta has something to say. */
    private val fields: Map<Int, Double>
        get() {
            val s = floor(uptimeMs / 1_000)
            return sortedMapOf(
                Contract.FID.MODE to MODES.indexOfFirst { it.key == modeKey }.toDouble(),
                Contract.FID.GRID_W to 1_200 + (s % 7) * 30,
                Contract.FID.PV_W to 2_400.0,
                Contract.FID.BATTERY_W to -800.0,
                Contract.FID.BATTERY_SOC to 640.0,
                Contract.FID.LOAD_W to 1_600 + (s % 5) * 20,
            )
        }

    private fun sendSnap() {
        val f = fields
        lastSent = f
        fun def(name: String, unit: String?, src: String?) =
            Cbor.map("name" to Cbor.Text(name), "unit" to (unit?.let { Cbor.Text(it) } ?: Cbor.Null), "srcId" to (src?.let { Cbor.Text(it) } ?: Cbor.Null))
        fun src(kind: String, name: String) = Cbor.map(
            "kind" to Cbor.Text(kind), "name" to Cbor.Text(name), "lastOkMs" to Cbor.number(uptimeMs - 400),
            "staleAfterMs" to Cbor.int(10_000), "state" to Cbor.Text("live"),
        )
        sendBulk(
            Envelope(
                "snap",
                b = Cbor.map(
                    "uptimeMs" to Cbor.number(uptimeMs),
                    "controlRev" to Cbor.Unsigned(controlRev),
                    "dict" to Cbor.map(
                        "1" to def("mode", null, null),
                        "2" to def("grid_w", "W", "sdm630"),
                        "3" to def("pv_w", "W", "sungrow"),
                        "4" to def("battery_w", "W", "sungrow"),
                        "5" to def("battery_soc", "permille", "sungrow"),
                        "6" to def("load_w", "W", "sdm630"),
                    ),
                    "fields" to Cbor.map(f.map { (k, v) -> k.toString() to Cbor.number(v) }),
                    "sources" to Cbor.map("sdm630" to src("meter", "sdm630"), "sungrow" to src("inverter", "sungrow")),
                    "dispatchBlockedBy" to Cbor.Array(emptyList()),
                ),
            ),
        )
    }

    private fun restartTelemetry() {
        telemetry?.cancel()
        val sub = subscription ?: return
        val period = 1_000 / max(0.01, sub.hz)
        fun loop() {
            telemetry = scheduler.after(period) {
                if (send == null) return@after
                sendTelemetry()
                loop()
            }
        }
        loop()
    }

    /** A delta when something moved, a tick when nothing did: the same size and cadence either way. */
    private fun sendTelemetry() {
        val sub = subscription ?: return
        if (mute) return
        seq += 1uL
        val f = fields
        val changed = f.filter { (k, v) -> lastSent[k] != v }
        lastSent = f
        val env = if (changed.isEmpty()) {
            Envelope("tick", b = Cbor.map("seq" to Cbor.Unsigned(seq), "uptimeMs" to Cbor.number(uptimeMs)))
        } else {
            Envelope(
                "delta",
                b = Cbor.map(
                    "seq" to Cbor.Unsigned(seq),
                    "uptimeMs" to Cbor.number(uptimeMs),
                    "fields" to Cbor.map(changed.map { (k, v) -> k.toString() to Cbor.number(v) }),
                ),
            )
        }
        send?.invoke(Frame.encode(lane = Frame.LANE_CONTROL, envelope = env, bucket = sub.bucket))
    }

    // Prices

    /** Quarter hours from [from] to [to], as the Nordic day-ahead market prices them. */
    private fun prices(from: Double, to: Double): Cbor {
        val slotMs = 900_000.0
        val slots = mutableListOf<Cbor>()
        var t = floor(from / slotMs) * slotMs
        while (t < to) {
            val total = 100.0 + (t / slotMs) % 40
            slots += Cbor.map(
                "startMs" to Cbor.number(t), "durationMs" to Cbor.number(slotMs),
                "spotMinor" to Cbor.number(floor(total * 0.6)), "totalMinor" to Cbor.number(total),
            )
            t += slotMs
        }
        return Cbor.map(
            "zone" to Cbor.Text("SE3"), "currency" to Cbor.Text("SEK"), "slots" to Cbor.Array(slots),
            "stale" to Cbor.Bool(false), "vatPermille" to Cbor.int(250),
        )
    }

    // Commands

    private fun onCommand(body: Cbor) {
        val cmdId = body["cmdId"]?.string ?: ""
        val op = body["op"]?.string ?: ""
        val args = body["args"] ?: Cbor.EMPTY_MAP
        val notAfter = body["notValidAfterMs"]?.double
        if (notAfter != null && notAfter < uptimeMs) {
            result(cmdId, "expired", error = "E_CMD_EXPIRED")
            return
        }
        sendControl(
            Envelope(
                "cmd.ack",
                b = Cbor.map("cmdId" to Cbor.Text(cmdId), "leaseId" to Cbor.Text("lease-${cmdId.take(8)}"), "expiresAtMs" to Cbor.number(uptimeMs + 60_000)),
            ),
        )
        if (neverConfirm) return
        val mode = args["mode"]?.string
        if (op != Contract.OP_SET_MODE || MODES.none { it.key == mode }) {
            result(cmdId, "rejected", error = if (op == Contract.OP_SET_MODE) "E_PRECONDITION" else "E_UNKNOWN_OP")
            return
        }
        modeKey = mode!!
        controlRev += 1uL
        result(cmdId, "applied", observed = MODES.indexOfFirst { it.key == mode }.toDouble())
    }

    private fun result(cmdId: String, state: String, observed: Double? = null, error: String? = null) {
        val pairs = mutableListOf<Pair<String, Cbor>>("cmdId" to Cbor.Text(cmdId), "state" to Cbor.Text(state))
        if (observed != null) {
            pairs += "observed" to Cbor.map("value" to Cbor.number(observed), "src" to Cbor.Text("core"), "uptimeMs" to Cbor.number(uptimeMs))
        }
        if (error != null) pairs += "error" to Cbor.map("code" to Cbor.Text(error), "args" to Cbor.EMPTY_MAP)
        sendControl(Envelope("cmd.result", b = Cbor.map(pairs)))
    }

    // The box's own API

    private enum class Tier { READ, CONFIGURE, ACTUATE, LOCAL }

    private class Route(val method: String, val path: String, val tier: Tier, val op: String? = null)

    private fun match(method: String, path: String): Route? {
        val parts = path.split("/")
        return ROUTES.firstOrNull { r ->
            val want = r.path.split("/")
            r.method == method && want.size == parts.size && want.zip(parts).all { (a, b) -> a == "{id}" || a == b }
        }
    }

    private fun onApi(id: UInt?, body: Cbor) {
        val method = body["method"]?.string ?: "GET"
        val path = body["path"]?.string ?: ""
        val stepUp = body["stepUp"]?.bool == true
        val query = body["query"]?.textMap?.mapValues { it.value.string ?: "" } ?: emptyMap()
        asks += "$method $path"
        val route = if (path.startsWith("/api/")) match(method, path) else null
        if (route == null) {
            refuse(id, "E_UNKNOWN_OP")
            return
        }
        when (route.tier) {
            Tier.LOCAL -> return refuse(id, "E_LOCAL_ONLY")
            Tier.ACTUATE -> return refuse(id, "E_USE_CMD", route.op?.let { listOf("op" to Cbor.Text(it)) } ?: emptyList())
            Tier.CONFIGURE -> if (requireStepUp && !stepUp) return refuse(id, "E_NEEDS_STEP_UP")
            Tier.READ -> Unit
        }
        respond(id, 200, answer(route.path, query))
    }

    private fun answer(pattern: String, query: Map<String, String>): JsonElement = when (pattern) {
        "/api/status" -> json("fuse" to json("max_amps" to num(25), "phases" to num(3), "voltage" to num(230)))
        "/api/loadpoints" -> json("enabled" to JsonPrimitive(true), "loadpoints" to JsonArray(listOf(json("id" to JsonPrimitive("garage"), "power_w" to num(0)))))
        "/api/energy/daily" -> {
            val days = (query["days"]?.toIntOrNull() ?: 7).coerceIn(1, 90)
            json(
                "days" to JsonArray(
                    (days - 1 downTo 0).map { offset ->
                        json(
                            "day" to JsonPrimitive("2026-08-${(offset % 28 + 1).toString().padStart(2, '0')}"),
                            "load_wh" to num(14_250.5 + offset), "pv_wh" to num(18_400.25 + offset),
                            "import_wh" to num(3_120.75 + offset), "export_wh" to num(7_330.5 + offset),
                            "bat_charged_wh" to num(5_210.25 + offset), "bat_discharged_wh" to num(4_980.75 + offset),
                        )
                    },
                ),
            )
        }
        else -> JsonObject(emptyMap())
    }

    // Frames out

    private fun refuse(id: UInt?, code: String, args: List<Pair<String, Cbor>> = emptyList()) {
        sendBulk(Envelope("error", id, Cbor.map("code" to Cbor.Text(code), "retryable" to Cbor.Bool(Contract.isRetryable(code)), "args" to Cbor.map(args))))
    }

    private fun respond(id: UInt?, status: Int, json: JsonElement) {
        val body = json.toString().encodeToByteArray()
        sendBulk(
            Envelope(
                "api.head",
                id,
                Cbor.map("status" to Cbor.int(status), "headers" to Cbor.map("content-type" to Cbor.Text("application/json")), "len" to Cbor.int(body.size)),
            ),
        )
        var seq = 0
        var at = 0
        while (at < body.size) {
            val end = minOf(body.size, at + 12_288)
            sendBulk(Envelope("api.chunk", id, Cbor.map("seq" to Cbor.int(seq), "data" to Cbor.Bytes(body.copyOfRange(at, end)))))
            seq += 1
            at = end
        }
        sendBulk(Envelope("api.end", id, Cbor.map("bytes" to Cbor.int(body.size), "truncated" to Cbor.Bool(false))))
    }

    private fun sendBulk(env: Envelope) {
        val frame = runCatching { Frame.encodeBulk(env) }.getOrNull() ?: return
        send?.invoke(frame)
    }

    private fun sendControl(env: Envelope) {
        val frame = runCatching { Frame.encode(lane = Frame.LANE_CONTROL, envelope = env, bucket = subscription?.bucket ?: 512) }.getOrNull() ?: return
        send?.invoke(frame)
    }

    companion object {
        /** The demo box's modes, in its order: field 1 indexes this list. */
        val MODES: List<ModeInfo> = listOf(
            ModeInfo("planner_passive_arbitrage", "Passive arbitrage", "Charge from the cheapest available source.", "primary"),
            ModeInfo("planner_arbitrage", "Active arbitrage", "Full price arbitrage.", "primary"),
            ModeInfo("idle", "Stop batteries", "Hold every battery at 0 W.", "advanced"),
            ModeInfo("self_consumption", "Self (manual)", "Manual self-consumption.", "advanced"),
        )

        val CAPS: List<String> = listOf("status.core", "der.battery", "plan.dispatch", "price.spot", Contract.CAP_API_PASSTHROUGH)

        /** Priced beside the route, never from the method, as the box does. */
        private val ROUTES = listOf(
            Route("GET", "/api/status", Tier.READ),
            Route("GET", "/api/energy/daily", Tier.READ),
            Route("GET", "/api/loadpoints", Tier.READ),
            Route("DELETE", "/api/loadpoints/{id}/schedule", Tier.CONFIGURE),
            Route("POST", "/api/mode", Tier.ACTUATE, Contract.OP_SET_MODE),
            Route("GET", "/api/config", Tier.LOCAL),
        )

        private fun num(v: Number) = JsonPrimitive(v)

        private fun json(vararg pairs: Pair<String, JsonElement>) = JsonObject(mapOf(*pairs))
    }
}
