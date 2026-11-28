package energy.ftw.demo

import energy.ftw.kit.state.UpdateStatus
import energy.ftw.kit.support.Scheduler
import energy.ftw.wire.support.bool
import energy.ftw.wire.support.get
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.min

/**
 * How the demo box is installed and what its updater knows, as Core's
 * `/api/version/` routes answer (srcfl/ftw `api_selfupdate.go`). A native
 * box downloads, checks and restarts on the newer version; Docker and Home
 * Assistant answer 503, because something else updates FTW there.
 *
 * Lives on the box's thread, as `@MainActor` has it on iPhone.
 */
public class SimulatedUpdate {
    public enum class Install { NATIVE, DOCKER, HOME_ASSISTANT }

    public var install: Install = Install.NATIVE
    public var current: String = "v0.164.0-beta.1"
    public var latest: String = "v0.165.0-beta.1"
    public var notes: String = """
        ## Changes in this beta

        ### Minor Changes

        - The phone app can update a native box from Settings, with one button.

        ### Patch Changes

        - The plan keeps the car's goal when a cable comes out and goes back in
          within a minute.
        - A charger that reports no phases is read as three-phase again.
    """.trimIndent()
    public var lastFailed: String = ""
    public var fullBackupRequired: Boolean = false
    public var installReady: Boolean = true

    /** A Core from before srcfl/ftw#2027: the check needs the passkey. */
    public var checkNeedsStepUp: Boolean = false

    /**
     * The new version does not reach its first control tick, and the box
     * goes back. Once: a retry starts.
     */
    public var failsToStart: Boolean = false
    public var downloadMs: Double = 3_000.0
    public var checkMs: Double = 1_500.0

    /**
     * How long Core takes to stop once it wrote "restarting": its control
     * loop, drivers and listeners close first.
     */
    public var shutdownMs: Double = 3_000.0

    /** How long the box is away while it restarts. */
    public var restartMs: Double = 4_000.0

    /** The bytes the download takes. */
    public var packageBytes: Double = 31_400_000.0

    /** The saved record, as `GET /api/version/update/status` serves it. */
    public var record: JsonElement = obj("state" to str("idle"))
        private set

    public val status: UpdateStatus get() = UpdateStatus(record)

    /** How many update requests the box accepted. */
    public var accepted: Int = 0
        private set

    /**
     * The wire drops as the next update request goes out, so the box never
     * gets it, and comes back a second later: the phone hears no answer.
     */
    public var losesNextRequest: Boolean = false

    /**
     * How many more version requests answer a bare 503, as a route does in
     * the seconds after Core starts. Not "self-update disabled": the box is
     * native, just not ready to answer.
     */
    public var unavailable: Int = 0

    internal val updateAvailable: Boolean get() = latest.isNotEmpty() && latest != current

    internal val disabled: Pair<Int, JsonElement> get() = 503 to obj("error" to str("self-update disabled"))
    internal val starting: Pair<Int, JsonElement> get() = 503 to obj("error" to str("the box is still starting"))

    private fun notYet(): Boolean {
        if (unavailable <= 0) return false
        unavailable -= 1
        return true
    }

    internal fun check(): Pair<Int, JsonElement> {
        if (notYet()) return starting
        if (install != Install.NATIVE) return disabled
        return 200 to obj(
            "current" to str(current), "native" to flag(true), "channel" to str("beta"), "channels" to arr(listOf(str("beta"), str("stable"))),
            "latest" to str(latest), "release_body" to str(notes),
            "release_notes_url" to str("https://github.com/srcfl/ftw/releases/tag/$latest"),
            "update_available" to flag(updateAvailable), "install_ready" to flag(installReady),
            "full_backup_required" to flag(fullBackupRequired), "last_failed" to (if (lastFailed.isEmpty()) JsonNull else str(lastFailed)),
            "skipped" to flag(false),
        )
    }

    internal fun statusAnswer(): Pair<Int, JsonElement> {
        if (notYet()) return starting
        if (install != Install.NATIVE) return disabled
        return 200 to record
    }

    internal fun components(): Pair<Int, JsonElement> {
        val out = linkedMapOf<String, JsonElement>("core" to obj("version" to str(current)))
        if (install == Install.HOME_ASSISTANT) out["bundle"] = obj("kind" to str("home_assistant_addon"), "version" to str(current.drop(1)))
        return 200 to JsonObject(out)
    }

    /** The POST, refused as Core refuses it, or accepted with 202 and run. */
    public fun start(body: JsonElement?, scheduler: Scheduler, restart: (Double, () -> Unit) -> Unit): Pair<Int, JsonElement> {
        if (notYet()) return starting
        if (install != Install.NATIVE) return disabled
        if (!updateAvailable) return 409 to obj("error" to str("no newer native release is available on this channel"))
        if (lastFailed.isNotEmpty() && lastFailed == latest && body?.get("retry")?.bool != true) {
            return 409 to obj("error" to str("$latest failed on this box; send {\"retry\": true} to try it again"))
        }
        if (fullBackupRequired) return 409 to obj("error" to str("$latest changes stored data, which a native update cannot take yet; $current stays installed"))
        if (!installReady) return 502 to obj("error" to str("selfupdate: native release slot not ready"))
        if (status.inFlight) return 409 to obj("error" to str("update already in progress"))
        accepted += 1
        val target = latest
        val startedAt = stamp(scheduler.nowMs)
        write(state = "starting", target = target, startedAt = startedAt, message = "starting update", step = 0)
        scheduler.after(300.0) { download(target, startedAt, scheduler, restart, at = 0.0) }
        return 202 to obj("status" to str("started"), "action" to str("update"), "target" to str(target), "started_at" to str(startedAt))
    }

    private fun download(target: String, startedAt: String, scheduler: Scheduler, restart: (Double, () -> Unit) -> Unit, at: Double) {
        if (at >= downloadMs) {
            write(state = "checking", target = target, startedAt = startedAt, message = "Unpacking and checking the release", step = 2)
            scheduler.after(checkMs) {
                write(state = "restarting", target = target, startedAt = startedAt, message = "Starting the new Core once", step = 3)
                scheduler.after(shutdownMs) {
                    restart(restartMs) { boot(target) }
                }
            }
            return
        }
        val share = min(1.0, at / downloadMs)
        write(state = "pulling", target = target, startedAt = startedAt, message = "Downloading verified Core release", step = 1, bytes = packageBytes * share)
        scheduler.after(500.0) { download(target, startedAt, scheduler, restart, at + 500) }
    }

    /**
     * The Core that starts next finishes the record: the new version
     * reached control, or the launcher went back to the old one.
     */
    private fun boot(target: String) {
        if (failsToStart) {
            failsToStart = false
            lastFailed = target
            write(state = "failed", target = target, startedAt = status.startedAt, message = "New Core did not reach readiness; previous Core is running", step = 3)
        } else {
            current = target
            lastFailed = ""
            write(state = "done", target = target, startedAt = status.startedAt, message = "Core is ready on $target", step = 3)
        }
    }

    private fun write(state: String, target: String, startedAt: String, message: String, step: Int, bytes: Double? = null) {
        val pairs = mutableListOf(
            "state" to str(state), "action" to str("update"), "component" to str("core"), "target" to str(target),
            "started_at" to str(startedAt), "message" to str(message), "step" to num(step), "total_steps" to num(3),
        )
        if (bytes != null) {
            pairs += listOf("progress_current" to num(bytes.rounded()), "progress_total" to num(packageBytes), "progress_unit" to str("bytes"))
        }
        record = obj(*pairs.toTypedArray())
    }

    internal companion object {
        private val rfc3339 = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)

        /** RFC 3339 with milliseconds, as Go writes a time and Foundation's `ISO8601DateFormatter` reads one. */
        fun stamp(ms: Double): String = rfc3339.format(instant(ms))
    }
}
