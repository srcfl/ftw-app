package energy.ftw.wire.protocol

/**
 * Names from protocol/registry.yaml, in Kotlin.
 *
 * The registry is one file shared byte for byte with srcfl/ftw and
 * all three clients. There is no generator here, so this is written by hand
 * and `ContractTests` reads the registry back and fails when anything has
 * stopped matching. Add nothing here that is not in the registry.
 */
public object Contract {
    /**
     * An object and a verb: `<object>.<read|write|run|hold|request>`.
     * read and write are a phone's; run, hold and request are an agent's
     * (docs/agents.md in srcfl/ftw).
     */
    public val SCOPES: List<String> = listOf(
        "ftw.live.read",
        "ftw.history.read",
        "ftw.plan.read",
        "ftw.health.read",
        "ftw.assets.read",
        "ftw.events.read",
        "ftw.dispatch.write",
        "ftw.mode.write",
        "ftw.members.read",
        "ftw.members.write",
        "ftw.logs.read",
        "ftw.config.read",
        "ftw.diag.run",
        "ftw.setup.write",
        "ftw.dispatch.hold",
        "ftw.goals.request",
        "ftw.update.request",
        "ftw.cars.read",
        "ftw.cars.write",
    )

    public const val ROLE_OWNER: String = "owner"
    public const val ROLE_VIEWER: String = "viewer"
    public const val ROLE_WATCH: String = "watch"

    /**
     * Grants an owner gives to something other than a paired device
     * (docs/agents.md in srcfl/ftw). A role is the most a grant of that
     * kind may carry; each grant names a subset.
     */
    public const val ROLE_AGENT: String = "agent"
    public const val ROLE_SUPPORT: String = "support"
    public const val ROLE_RELEASE: String = "release"

    internal val AGENT_SCOPES: List<String> = listOf(
        "ftw.live.read", "ftw.history.read", "ftw.plan.read", "ftw.health.read", "ftw.events.read",
        "ftw.logs.read", "ftw.config.read", "ftw.diag.run", "ftw.setup.write", "ftw.dispatch.hold", "ftw.goals.request",
    )

    /**
     * What each role carries, with the registry's `*` expanded. Used only
     * for a box from before roles, which sends no scope list.
     */
    public val ROLE_SCOPES: Map<String, List<String>> = mapOf(
        ROLE_OWNER to SCOPES,
        ROLE_VIEWER to listOf("ftw.live.read"),
        ROLE_WATCH to listOf("ftw.live.read", "ftw.plan.read", "ftw.events.read", "ftw.dispatch.write"),
    )

    public val ROLE_LABELS: Map<String, String> = mapOf(
        ROLE_OWNER to "Owner",
        ROLE_VIEWER to "Viewer",
        ROLE_WATCH to "Watch",
        ROLE_AGENT to "Assistant",
        ROLE_SUPPORT to "Sourceful support",
        ROLE_RELEASE to "Release check",
    )

    /** The most each agent role may carry. */
    public val AGENT_ROLE_SCOPES: Map<String, List<String>> = mapOf(
        ROLE_AGENT to AGENT_SCOPES,
        ROLE_SUPPORT to AGENT_SCOPES,
        ROLE_RELEASE to listOf("ftw.health.read"),
    )

    /**
     * Each scope's description, from the registry. Words for an owner come
     * from `AccessWords`; this is what they translate.
     */
    public val SCOPE_DESCS: Map<String, String> = mapOf(
        "ftw.live.read" to "Current readings and freshness",
        "ftw.history.read" to "Stored history",
        "ftw.plan.read" to "Dispatch plan and its reasoning",
        "ftw.health.read" to "Box and driver health",
        "ftw.assets.read" to "Devices and their capabilities",
        "ftw.events.read" to "Events behind notifications",
        "ftw.dispatch.write" to "Control energy assets",
        "ftw.mode.write" to "Change site operating mode",
        "ftw.members.read" to "See who has access",
        "ftw.members.write" to "Invite and revoke",
        "ftw.logs.read" to "Log excerpts the box redacts",
        "ftw.config.read" to "Configuration the box redacts",
        "ftw.diag.run" to "Full technical diagnostics and read API",
        "ftw.setup.write" to "Save confirmed system setup and restart to apply it after user confirmation",
        "ftw.dispatch.hold" to "Hold energy assets for a capped time",
        "ftw.goals.request" to "Ask an owner to change a durable goal",
        "ftw.update.request" to "Ask an owner to install a version",
        "ftw.cars.read" to "See the owner's cars with their VINs and identifiers and sources",
        "ftw.cars.write" to "Keep the owner's list of cars",
    )

    public const val SCOPE_MODE_WRITE: String = "ftw.mode.write"

    /** The owner's list of cars: `car.add`, `car.update`, `car.remove`. */
    public const val SCOPE_CARS_WRITE: String = "ftw.cars.write"

    public val CAPABILITIES: List<String> = listOf(
        "status.core", "status.phases", "status.drivers",
        "history.5m", "history.1h", "history.etag",
        "cmd.lease", "cmd.precondition", "cmd.readback",
        "der.battery", "der.ev", "der.v2x",
        "plan.dispatch", "net.webrtc", "price.spot", "price.summary", "api.passthrough",
        "cloud.link", "cloud.tun", "cmd.exchange", "access.agents", "access.invites", "der.car", "car.goals",
    )

    public const val CAP_HISTORY_5M: String = "history.5m"
    public const val CAP_PLAN_DISPATCH: String = "plan.dispatch"
    public const val CAP_DER_EV: String = "der.ev"
    public const val CAP_PRICE_SPOT: String = "price.spot"

    /**
     * The box answers `price.summary.get`: its stored prices as one row per
     * day or per month. The iPhone's price view reads it; Android does not
     * yet.
     */
    public const val CAP_PRICE_SUMMARY: String = "price.summary"
    public const val CAP_API_PASSTHROUGH: String = "api.passthrough"

    /**
     * The box can run the FTW Cloud uplink. Absent, the app offers no FTW
     * Cloud and reads through the relay alone.
     */
    public const val CAP_CLOUD_LINK: String = "cloud.link"

    /**
     * The box takes its app session through FTW Cloud's tunnel. Absent,
     * the phone reaches it through the relay, home id or not.
     */
    public const val CAP_CLOUD_TUN: String = "cloud.tun"

    /** The box can take a watch. Absent, the phone offers no Add watch. */
    public const val CAP_CMD_EXCHANGE: String = "cmd.exchange"

    /**
     * The box takes agents and answers the agent messages. Absent, the app
     * offers no Access list.
     */
    public const val CAP_ACCESS_AGENTS: String = "access.agents"
    public const val CAP_ACCESS_INVITES: String = "access.invites"

    /**
     * The scopes an FTW Cloud grant may name, and what its data may be
     * used for: the registry's `cloud_scopes` and `cloud_purposes`.
     */
    public val CLOUD_SCOPES: List<String> = listOf("ftw.live.read", "ftw.history.read", "ftw.plan.read", "ftw.health.read", "ftw.events.read")
    public val CLOUD_PURPOSES: List<String> = listOf("serve", "stats")
    public const val CLOUD_PURPOSE_STATS: String = "stats"

    public const val OP_SET_MODE: String = "site.mode.set"
    public const val OP_BATTERY_GOAL_SET: String = "battery.goal.set"
    public const val OP_BATTERY_RESERVE_SET: String = "battery.reserve.set"

    /**
     * Keep the battery's level inside a range, over a time or at one
     * moment. An assistant's alone today, like the ops below.
     */
    public const val OP_BATTERY_SOC_BAND_SET: String = "battery.soc_band.set"
    public const val OP_PLANNER_PREFS_SET: String = "planner.prefs.set"

    /**
     * Offer the phone's time zone as the household clock. The box takes it
     * only while it keeps none; a box that keeps one answers E_PRECONDITION
     * with the zone it keeps in args.tz.
     */
    public const val OP_SITE_TIME_ZONE_PROPOSE: String = "site.time_zone.propose"

    /**
     * Charge, discharge or pause the battery, limit the solar, test a
     * battery, set the import limits, or set a control a driver declares.
     * An assistant's alone today: the app asks for none of them itself.
     */
    public const val OP_BATTERY_HOLD: String = "battery.hold"
    public const val OP_BATTERY_SELF_TEST_START: String = "battery.selftest.start"
    public const val OP_PV_HOLD: String = "pv.hold"
    public const val OP_SITE_LIMITS_SET: String = "site.limits.set"
    public const val OP_DRIVER_CONTROL: String = "driver.control"
    public const val OP_LOADPOINT_HOLD: String = "loadpoint.hold"
    public const val OP_LOADPOINT_BOOST: String = "loadpoint.boost"
    public const val OP_LOADPOINT_SOC_SET: String = "loadpoint.soc.set"
    public const val OP_LOADPOINT_SURPLUS_ONLY_SET: String = "loadpoint.surplus_only.set"

    /** Cars (docs/cars.md in srcfl/ftw). A box offers them with `der.car`. */
    public const val OP_CAR_GOAL_SET: String = "car.goal.set"
    public const val OP_CAR_SOC_SET: String = "car.soc.set"
    public const val OP_SESSION_CAR_SET: String = "session.car.set"
    public const val OP_CAR_ADD: String = "car.add"
    public const val OP_CAR_UPDATE: String = "car.update"
    public const val OP_CAR_REMOVE: String = "car.remove"

    public val OPS: List<String> = listOf(
        OP_SET_MODE, OP_PLANNER_PREFS_SET, OP_SITE_TIME_ZONE_PROPOSE, OP_BATTERY_GOAL_SET, OP_BATTERY_RESERVE_SET, OP_BATTERY_SOC_BAND_SET, OP_BATTERY_HOLD,
        OP_BATTERY_SELF_TEST_START, OP_PV_HOLD, OP_SITE_LIMITS_SET, OP_DRIVER_CONTROL, OP_LOADPOINT_HOLD, OP_LOADPOINT_BOOST,
        OP_LOADPOINT_SOC_SET, OP_LOADPOINT_SURPLUS_ONLY_SET,
        OP_CAR_GOAL_SET, OP_CAR_SOC_SET, OP_SESSION_CAR_SET, OP_CAR_ADD, OP_CAR_UPDATE, OP_CAR_REMOVE,
    )

    /**
     * The scope that opens each op to an agent, from the registry's `agent`
     * on each op. `ftw.dispatch.hold` runs as a `cmd` within the grant's
     * caps; `ftw.goals.request` waits as an `agent.request` for an owner.
     * An op not listed is never open to an agent.
     */
    public val AGENT_OPS: Map<String, String> = mapOf(
        OP_SET_MODE to "ftw.goals.request",
        OP_BATTERY_GOAL_SET to "ftw.goals.request",
        OP_BATTERY_RESERVE_SET to "ftw.goals.request",
        OP_BATTERY_SOC_BAND_SET to "ftw.goals.request",
        OP_PLANNER_PREFS_SET to "ftw.goals.request",
        OP_LOADPOINT_HOLD to "ftw.dispatch.hold",
        OP_LOADPOINT_SOC_SET to "ftw.goals.request",
        OP_LOADPOINT_SURPLUS_ONLY_SET to "ftw.goals.request",
        OP_CAR_GOAL_SET to "ftw.goals.request",
        OP_CAR_SOC_SET to "ftw.goals.request",
        OP_BATTERY_HOLD to "ftw.dispatch.hold",
        OP_PV_HOLD to "ftw.dispatch.hold",
        OP_LOADPOINT_BOOST to "ftw.dispatch.hold",
        OP_BATTERY_SELF_TEST_START to "ftw.goals.request",
        OP_SITE_LIMITS_SET to "ftw.goals.request",
        OP_DRIVER_CONTROL to "ftw.goals.request",
    )

    /**
     * The ops a grant may name on a box whose `agent.list` names none. A box
     * refuses a whole grant that names one op it does not know.
     */
    public val AGENT_OPS_UNLISTED: List<String> = listOf(
        OP_SET_MODE, OP_PLANNER_PREFS_SET, OP_LOADPOINT_HOLD, OP_LOADPOINT_SOC_SET, OP_LOADPOINT_SURPLUS_ONLY_SET, OP_CAR_GOAL_SET, OP_CAR_SOC_SET,
    )

    /** Each op's description, from the registry. */
    public val OP_DESCS: Map<String, String> = mapOf(
        OP_SET_MODE to "Change the site operating mode",
        OP_BATTERY_GOAL_SET to "Set or clear a timed battery charge goal",
        OP_BATTERY_RESERVE_SET to "Set or turn off the backup reserve",
        OP_BATTERY_SOC_BAND_SET to "Set or clear a battery state-of-charge band",
        OP_PLANNER_PREFS_SET to "Set household planner preferences",
        OP_SITE_TIME_ZONE_PROPOSE to "Offer the phone's time zone to a box that keeps none",
        OP_BATTERY_HOLD to "Hold the battery at a fixed setpoint",
        OP_BATTERY_SELF_TEST_START to "Test one battery's response for about three minutes",
        OP_PV_HOLD to "Limit solar power for a time",
        OP_SITE_LIMITS_SET to "Set the site's import limits and grid target",
        OP_DRIVER_CONTROL to "Set a control a driver declares for a time",
        OP_LOADPOINT_HOLD to "Charge the car now at a fixed current",
        OP_LOADPOINT_BOOST to "Boost the car from the house battery",
        OP_LOADPOINT_SOC_SET to "Correct the car's current charge level",
        OP_LOADPOINT_SURPLUS_ONLY_SET to "Charge the car from surplus PV only",
        OP_CAR_GOAL_SET to "Set how and when a car charges",
        OP_CAR_SOC_SET to "Set a car's level by hand",
        OP_SESSION_CAR_SET to "Say which car is on a charger",
        OP_CAR_ADD to "Add a car to the owner's list",
        OP_CAR_UPDATE to "Change what the box knows about a car",
        OP_CAR_REMOVE to "Remove a car from the owner's list",
    )

    /**
     * One argument an agent may put in an op: the registry's `agent_args`.
     * [label] is the words the app shows an owner for the value.
     */
    public data class AgentArg(
        val name: String,
        val kind: String,
        val unit: String? = null,
        val min: Double? = null,
        val max: Double? = null,
        val values: List<String> = emptyList(),
        val required: Boolean = false,
        val cap: String? = null,
        val label: String,
    )

    public val AGENT_ARGS: Map<String, List<AgentArg>> = mapOf(
        OP_SET_MODE to listOf(AgentArg("mode", "mode", required = true, label = "Operating mode")),
        OP_BATTERY_GOAL_SET to listOf(
            AgentArg("soc", "ratio", min = 0.0, max = 1.0, label = "Charge level to reach"),
            AgentArg("by_ms", "number", min = 1.0, label = "Deadline in Unix milliseconds"),
            AgentArg("cancel", "bool", label = "Clear the goal"),
        ),
        OP_BATTERY_HOLD to listOf(
            AgentArg("direction", "enum", values = listOf("charge", "discharge", "idle"), label = "What the battery does"),
            AgentArg("power_w", "power", unit = "W", min = 0.0, cap = "maxW", label = "Battery power"),
            AgentArg("hold_s", "duration", unit = "s", min = 1.0, cap = "holdS", label = "For how long"),
            AgentArg("id", "source", label = "Battery"),
            AgentArg("clear", "bool", label = "Stop the agent's own hold"),
        ),
        OP_PV_HOLD to listOf(
            AgentArg("limit_w", "power", unit = "W", min = 0.0, max = 100_000.0, label = "The most solar power"),
            AgentArg("hold_s", "duration", unit = "s", min = 1.0, cap = "holdS", label = "For how long"),
            AgentArg("id", "source", label = "Inverter"),
            AgentArg("clear", "bool", label = "Stop the agent's own hold"),
        ),
        OP_LOADPOINT_BOOST to listOf(
            AgentArg("id", "loadpoint", required = true, label = "Charger"),
            AgentArg("duration_s", "duration", unit = "s", min = 60.0, cap = "holdS", label = "For how long"),
            AgentArg("max_w", "power", unit = "W", min = 1.0, cap = "maxW", label = "The most battery power to the car"),
            AgentArg("min_battery_soc_pct", "number", unit = "%", min = 5.0, max = 100.0, label = "Charge the battery keeps"),
            AgentArg("ev_target_soc_pct", "number", unit = "%", min = 0.0, max = 100.0, label = "Car level to stop at"),
            AgentArg("cancel", "bool", label = "Stop the agent's own boost"),
        ),
        OP_BATTERY_SELF_TEST_START to listOf(AgentArg("id", "source", required = true, label = "Battery")),
        OP_SITE_LIMITS_SET to listOf(
            AgentArg("import_ceiling_w", "power", unit = "W", min = 0.0, label = "Hourly import limit"),
            AgentArg("peak_limit_w", "power", unit = "W", min = 0.0, label = "Import limit in peak shaving"),
            AgentArg("grid_target_w", "power", unit = "W", label = "Grid power to aim for"),
        ),
        OP_DRIVER_CONTROL to listOf(
            AgentArg("id", "source", required = true, label = "Device"),
            AgentArg("control", "control", label = "What to change"),
            AgentArg("value", "control_value", label = "New value"),
            AgentArg("hold_s", "duration", unit = "s", min = 60.0, max = 86_400.0, label = "For how long"),
            AgentArg("release", "bool", label = "Hand the device back to its own control"),
        ),
        OP_BATTERY_RESERVE_SET to listOf(
            AgentArg("kind", "enum", values = listOf("percent", "hours", "off"), required = true, label = "Reserve unit"),
            AgentArg("value", "number", min = 0.0, max = 100.0, label = "Percent or hours to keep"),
        ),
        OP_BATTERY_SOC_BAND_SET to listOf(
            AgentArg("min_soc", "ratio", min = 0.0, max = 1.0, label = "Minimum charge"),
            AgentArg("max_soc", "ratio", min = 0.0, max = 1.0, label = "Maximum charge"),
            AgentArg("from_ms", "number", min = 1.0, label = "From"),
            AgentArg("until_ms", "number", min = 1.0, label = "Until"),
            AgentArg("id", "text", label = "Band"),
            AgentArg("clear", "bool", label = "Remove this band"),
            AgentArg("clear_all", "bool", label = "Remove every band"),
        ),
        OP_PLANNER_PREFS_SET to listOf(
            AgentArg("safety_k", "number", min = 0.0, max = 2.0, label = "How cautious the plan is"),
            AgentArg("battery_export", "enum", values = listOf("unknown", "not_allowed", "allowed"), label = "Whether the battery may sell to the grid"),
        ),
        OP_LOADPOINT_HOLD to listOf(
            AgentArg("id", "loadpoint", required = true, label = "Charger"),
            AgentArg("power_w", "power", unit = "W", min = 0.0, cap = "maxW", label = "Charging power"),
            AgentArg("hold_s", "duration", unit = "s", min = 1.0, cap = "holdS", label = "For how long"),
            AgentArg("phase_mode", "enum", values = listOf("auto", "1p", "3p"), label = "Phases"),
            AgentArg("clear", "bool", label = "Stop the agent's own hold"),
        ),
        OP_LOADPOINT_SOC_SET to listOf(
            AgentArg("id", "loadpoint", required = true, label = "Charger"),
            AgentArg("soc", "ratio", min = 0.0, max = 1.0, required = true, label = "The car's charge level"),
        ),
        OP_LOADPOINT_SURPLUS_ONLY_SET to listOf(
            AgentArg("id", "loadpoint", required = true, label = "Charger"),
            AgentArg("surplus_only", "bool", required = true, label = "Charge from solar only"),
        ),
        OP_CAR_GOAL_SET to listOf(
            AgentArg("id", "car", label = "Car"),
            AgentArg("charger_id", "loadpoint", label = "Charger"),
            AgentArg("target", "ratio", min = 0.0, max = 1.0, label = "The level to reach"),
            AgentArg("ready_by_min", "number", min = 0.0, max = 1439.0, label = "Ready by, in minutes after midnight"),
            AgentArg("days", "number", min = 0.0, max = 127.0, label = "Weekdays"),
            AgentArg("finish_at_limit", "bool", label = "Charge on to the car's own limit"),
            AgentArg("clear", "bool", label = "Remove the goal"),
            AgentArg("surplus_only", "bool", label = "Charge from solar only"),
        ),
        OP_CAR_SOC_SET to listOf(
            AgentArg("id", "car", label = "Car"),
            AgentArg("charger_id", "loadpoint", label = "Charger"),
            AgentArg("soc", "ratio", min = 0.0, max = 1.0, required = true, label = "The car's charge level"),
        ),
    )

    /** The box keeps cars apart from chargers. Absent, the charger is the car, as before. */
    public const val CAP_DER_CAR: String = "der.car"

    /**
     * A car keeps goals per day, and `car.goal.set` takes `goals`. Absent,
     * one goal per car: such a box ignores `goals` and answers applied, so
     * the app sends them only to a box that lists this. The name only for
     * now: Android's goals per day are still owed (srcfl/ftw-app#270).
     */
    public const val CAP_CAR_GOALS: String = "car.goals"

    /**
     * A car's names on the wire, from the registry's `car_fields`: a dotted
     * name is a field of the object before the dot. The box spells each
     * one in snake_case on its HTTP routes.
     */
    public val CAR_FIELDS: List<String> = listOf(
        "id", "boxMinted", "ownerId", "name", "make", "vin", "capacityWh", "maxW", "phases",
        "socPermille", "socSource", "socAgeS", "energySinceWh", "socEstimate", "chargeLimitPermille",
        "goal", "goal.targetPermille", "goal.readyByMin", "goal.days", "goal.finishAtLimit", "goals",
        "surplusOnly", "identifiers", "sources",
    )

    /** Where a car's level comes from. */
    public val CAR_SOC_SOURCES: List<String> = listOf("vehicle", "manual", "assumed")

    /**
     * How the box knows which car is on a charger. `asking` means the box
     * raised `car.which` and waits for a tap.
     */
    public val CAR_IDENTIFIED_BY: List<String> = listOf("charger", "car", "only", "tap", "asking", "none")

    /** What a charger carries about the car on it. */
    public val CHARGER_CAR_FIELDS: List<String> = listOf("session", "carId", "carIdentifiedBy", "carCorrected", "carCorrectedFrom", "choose")

    /** One dispatch mode and where it is drawn. */
    public data class Mode(val key: String, val tier: String)

    /**
     * The box's dispatch modes and where each is drawn. The box sends its
     * own catalogue and is the authority on what exists; this copy is for
     * validating and wording, never for deciding.
     */
    public val MODES: List<Mode> = listOf(
        Mode("planner_passive_arbitrage", "primary"),
        Mode("planner_arbitrage", "primary"),
        Mode("idle", "advanced"),
        Mode("self_consumption", "advanced"),
        Mode("peak_shaving", "advanced"),
        Mode("charge", "advanced"),
        Mode("planner_self", "hidden"),
        Mode("planner_cheap", "hidden"),
    )

    /** Field ids frozen permanently as of v1. */
    public object FID {
        public const val MODE: Int = 1
        public const val GRID_W: Int = 2
        public const val PV_W: Int = 3
        public const val BATTERY_W: Int = 4
        public const val BATTERY_SOC: Int = 5
        public const val LOAD_W: Int = 6
        public const val SRC_GRID: Int = 7
        public const val SRC_PV: Int = 8
        public const val SRC_BATTERY: Int = 9

        /** Present only on a site with a charger. */
        public const val EV_W: Int = 10

        /**
         * The registry's extra fields: depth for a node's own view, sent
         * only while the box has the reading. The grid's current on L1, L2
         * and L3 in tenths of an ampere, signed by the site convention, and
         * the main fuse per phase as their scale. The solar power's scale
         * in watts: the inverters' rated AC power, else the panels'.
         */
        public const val GRID_L1_DA: Int = 11
        public const val GRID_L2_DA: Int = 12
        public const val GRID_L3_DA: Int = 13
        public const val GRID_FUSE_DA: Int = 14
        public const val PV_RATED_W: Int = 15
        public val GRID_PHASES: List<Int> = listOf(GRID_L1_DA, GRID_L2_DA, GRID_L3_DA)
    }

    /**
     * Whether a code is worth retrying, from the registry's `errors` and
     * `client_errors`. Unknown codes are not: guessing yes offers a button
     * that cannot help.
     */
    internal val RETRYABLE: Map<String, Boolean> = mapOf(
        "E_BOOTING" to true,
        "E_UNKNOWN_OP" to false,
        "E_CMD_EXPIRED" to false,
        "E_PRECONDITION" to false,
        "E_CONFLICT" to true,
        "E_SCOPE_DENIED" to false,
        "E_GRANT_REVOKED" to false,
        "E_LAST_OWNER_PROTECTED" to false,
        "E_RANGE_TOO_LARGE" to false,
        "E_UNAVAILABLE" to true,
        "E_NEEDS_STEP_UP" to true,
        "E_USE_CMD" to false,
        "E_UNSUPPORTED_MEDIA" to false,
        "E_WHOLE_DOCUMENT" to false,
        "E_LOCAL_ONLY" to false,
        "E_GRANT_EXPIRED" to false,
        "E_OP_NOT_GRANTED" to false,
        "E_CAP_EXCEEDED" to false,
        "E_RATE_LIMITED" to true,
        "E_NEEDS_OWNER" to false,
        "E_BAD_SIGNATURE" to false,
        "E_NO_APPROVAL_KEY" to false,
        "E_NOT_FOUND" to false,
        "E_CLOCK_SKEW" to true,
        "E_DUPLICATE" to false,
        "E_RESPONSE_TOO_LARGE" to false,
        "E_NO_ACK" to true,
        "E_NO_ANSWER" to true,
        "E_BAD_BODY" to false,
    )

    /** Whether [code] is worth retrying. An unknown code is not. */
    public fun isRetryable(code: String): Boolean = RETRYABLE[code] ?: false

    public val SOURCE_STATES: List<String> = listOf("live", "lagging", "stale", "down", "never")
    public val CARRIER_STATES: List<String> = listOf("webrtc", "relay", "tunnel", "cloud", "cache", "none")

    /** How the session with FTW Cloud travels, under `tunnel` and `cloud`. */
    public val CLOUD_TRANSPORTS: List<String> = listOf("quic", "websocket")
    public const val TRANSPORT_QUIC: String = "quic"
    public const val TRANSPORT_WEB_SOCKET: String = "websocket"
}
