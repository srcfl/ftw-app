package energy.ftw.wire.protocol

import energy.ftw.shared.CarrierKind
import energy.ftw.shared.SourceState
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The registry is one file shared with the box and the web app. Every name
 * this app spells has to be the registry's. [Contract] is written by hand,
 * the way the web app writes its own, and this is what keeps it honest.
 *
 * The twin of ContractTests.swift, with its small line reader rather than
 * a YAML library: protocol/registry.yaml is read in place through
 * `ftw.repoRoot`. `theDemoBoxSpeaksOnlyRegistryNames` lives in `:demo`'s
 * `ContractTests`, which holds the simulated box to [Contract].
 */
class ContractTests {
    private val yaml: String by lazy {
        val root = assertNotNull(System.getProperty("ftw.repoRoot"), "Gradle passes ftw.repoRoot")
        File(root, "protocol/registry.yaml").readText()
    }

    /** Lines of one top-level section, without comments. */
    private fun section(name: String): List<String> {
        val out = mutableListOf<String>()
        var inside = false
        for (line in yaml.split("\n")) {
            if (line.startsWith("$name:")) {
                inside = true
                continue
            }
            if (inside && line.isNotEmpty() && !line[0].isWhitespace() && line[0] != '#') break
            if (inside && !line.trim().startsWith("#")) out += line
        }
        return out
    }

    /** The value after `key: ` on every line of a section that has one. */
    private fun values(section: String, key: String): List<String> = section(section).mapNotNull { line ->
        val at = line.indexOf("$key: ")
        if (at < 0) null else line.substring(at + key.length + 2).takeWhile { it != ',' && it != '}' && it != ' ' }
    }

    private fun list(section: String): List<String> = section(section).mapNotNull { line ->
        val t = line.trim()
        if (t.startsWith("- ")) t.drop(2) else null
    }

    @Test
    fun namesMatchTheSharedRegistry() {
        assertEquals(Contract.SCOPES, values("scopes", "name"))
        assertEquals(Contract.OPS, values("ops", "name"))
        assertEquals(Contract.CAPABILITIES, list("capabilities"))
        assertEquals(Contract.MODES.map { it.key }, values("modes", "key"))
        assertEquals(Contract.MODES.map { it.tier }, values("modes", "tier"))
        val errors = values("errors", "code") + values("client_errors", "code")
        assertEquals(Contract.RETRYABLE.keys, errors.toSet())
        for (code in errors) {
            val line = yaml.split("\n").first { it.contains("code: $code,") }
            assertTrue(line.contains("retryable: ${Contract.isRetryable(code)}"), code)
        }
        assertTrue(yaml.contains("source_states: [${Contract.SOURCE_STATES.joinToString(", ")}]"))
        assertTrue(yaml.contains("carrier_states: [${Contract.CARRIER_STATES.joinToString(", ")}]"))
        assertTrue(yaml.contains("cloud_transports: [${Contract.CLOUD_TRANSPORTS.joinToString(", ")}]"))
        assertEquals(listOf(Contract.TRANSPORT_QUIC, Contract.TRANSPORT_WEB_SOCKET), Contract.CLOUD_TRANSPORTS)
    }

    /** The car's names, before the app draws a car. */
    @Test
    fun carNamesAreTheRegistrys() {
        assertEquals(Contract.CAR_FIELDS, values("car_fields", "name"))
        assertEquals(Contract.CHARGER_CAR_FIELDS, values("charger_car_fields", "name"))
        assertTrue(yaml.contains("car_soc_sources: [${Contract.CAR_SOC_SOURCES.joinToString(", ")}]"))
        assertTrue(yaml.contains("car_identified_by: [${Contract.CAR_IDENTIFIED_BY.joinToString(", ")}]"))
    }

    /**
     * The agents' names (docs/agents.md in srcfl/ftw): what each role may
     * carry, which scope opens each op, and what an agent may put in it,
     * with the label an owner reads.
     */
    @Test
    fun agentNamesAreTheRegistrys() {
        val roles = section("roles")
        for (role in listOf(Contract.ROLE_AGENT, Contract.ROLE_SUPPORT, Contract.ROLE_RELEASE)) {
            val start = roles.indexOfFirst { it.trim() == "$role:" }
            val label = roles[start + 1].trim()
            val scopes = roles[start + 2].trim()
            assertEquals("label: ${Contract.ROLE_LABELS.getValue(role)}", label, role)
            assertEquals("scopes: [${Contract.AGENT_ROLE_SCOPES.getValue(role).joinToString(", ")}]", scopes, role)
        }
        for (line in section("scopes").filter { it.contains("{ name:") }) {
            val name = values("scopes", "name").first { line.contains("name: $it,") }
            assertTrue(line.contains("desc: ${Contract.SCOPE_DESCS.getValue(name)} }"), name)
        }
        assertEquals(Contract.SCOPES.toSet(), Contract.SCOPE_DESCS.keys)
        val agentOps = LinkedHashMap<String, String>()
        for (line in section("ops").filter { it.contains("{ name:") }) {
            val name = line.split("name: ")[1].takeWhile { it != ',' }
            assertTrue(line.contains("desc: ${Contract.OP_DESCS.getValue(name)} }"), name)
            val at = line.indexOf("agent: ")
            if (at >= 0) agentOps[name] = line.substring(at + "agent: ".length).takeWhile { it != ',' }
        }
        assertEquals(Contract.AGENT_OPS, agentOps)
        assertTrue(yaml.contains("\nagent_ops_unlisted: [${Contract.AGENT_OPS_UNLISTED.joinToString(", ")}]\n"))
        // agent_args: an op's name on its own line, then one line per argument.
        val args = LinkedHashMap<String, MutableList<Contract.AgentArg>>()
        var op = ""
        for (line in section("agent_args")) {
            val t = line.trim()
            if (t.endsWith(":") && !t.startsWith("-")) {
                op = t.dropLast(1)
                continue
            }
            if (!t.startsWith("- {")) continue
            val body = t.drop(3).dropLast(1).trim()
            val fields = HashMap<String, String>()
            var rest = body
            while (true) {
                val colon = rest.indexOf(": ")
                if (colon < 0) break
                val key = rest.substring(0, colon).trim(',', ' ')
                rest = rest.substring(colon + 2)
                if (key == "label") {
                    fields[key] = rest.trim()
                    break
                }
                if (rest.startsWith("[")) {
                    val end = rest.indexOf(']')
                    fields[key] = rest.substring(1, end)
                    rest = rest.substring(end + 1)
                } else {
                    val end = rest.indexOf(',').let { if (it < 0) rest.length else it }
                    fields[key] = rest.substring(0, end).trim('\'')
                    rest = rest.substring(end)
                }
            }
            args.getOrPut(op) { mutableListOf() } += Contract.AgentArg(
                name = fields.getValue("name"),
                kind = fields.getValue("kind"),
                unit = fields["unit"],
                min = fields["min"]?.toDoubleOrNull(),
                max = fields["max"]?.toDoubleOrNull(),
                values = fields["values"]?.split(",")?.map { it.trim() } ?: emptyList(),
                required = fields["required"] == "true",
                cap = fields["cap"],
                label = fields.getValue("label"),
            )
        }
        assertEquals(Contract.AGENT_ARGS, args)
        assertTrue(Contract.AGENT_OPS.keys.containsAll(args.keys))
        assertTrue(list("capabilities").contains(Contract.CAP_ACCESS_AGENTS))
    }

    /** `:shared` spells the same states as enums, for widgets that never link `:kit`. */
    @Test
    fun sharedStatesAreTheRegistrys() {
        assertEquals(
            Contract.CARRIER_STATES,
            listOf(CarrierKind.WEBRTC, CarrierKind.RELAY, CarrierKind.TUNNEL, CarrierKind.CLOUD, CarrierKind.CACHE, CarrierKind.NONE).map { it.raw },
        )
        assertEquals(
            Contract.SOURCE_STATES,
            listOf(SourceState.LIVE, SourceState.LAGGING, SourceState.STALE, SourceState.DOWN, SourceState.NEVER).map { it.raw },
        )
        assertTrue(Contract.SOURCE_STATES.all { SourceState.of(it) != null })
        assertTrue(Contract.CARRIER_STATES.all { CarrierKind.of(it) != null })
    }

    @Test
    fun frozenFieldIDsAreTheRegistrys() {
        val f = Contract.FID
        val ids = listOf(
            f.MODE to "mode", f.GRID_W to "grid_w", f.PV_W to "pv_w", f.BATTERY_W to "battery_w",
            f.BATTERY_SOC to "battery_soc", f.LOAD_W to "load_w", f.SRC_GRID to "src_grid",
            f.SRC_PV to "src_pv", f.SRC_BATTERY to "src_battery", f.EV_W to "ev_w",
        )
        val frozen = section("frozen_fields").filter { it.contains("{ name:") }
        assertEquals(ids.size, frozen.size)
        for ((id, name) in ids) {
            assertTrue(frozen.any { it.trim().startsWith("$id: { name: $name,") }, "$id $name")
        }
    }

    @Test
    fun extraFieldIDsAreTheRegistrys() {
        val f = Contract.FID
        val ids = listOf(f.GRID_L1_DA to "grid_l1_da", f.GRID_L2_DA to "grid_l2_da", f.GRID_L3_DA to "grid_l3_da", f.GRID_FUSE_DA to "grid_fuse_da", f.PV_RATED_W to "pv_rated_w")
        val extra = section("extra_fields").filter { it.contains("{ name:") }
        assertEquals(ids.size, extra.size)
        for ((id, name) in ids) {
            assertTrue(extra.any { it.trim().startsWith("$id: { name: $name,") }, "$id $name")
        }
    }
}
