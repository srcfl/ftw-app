package energy.ftw.kit.format

import energy.ftw.demo.journalJSON
import energy.ftw.kit.state.ControlJournal
import energy.ftw.kit.state.DemoRig
import energy.ftw.kit.task
import energy.ftw.shared.SourceState
import energy.ftw.shared.Words.Language
import energy.ftw.shared.parseJson
import energy.ftw.wire.protocol.Source
import energy.ftw.wire.support.array
import energy.ftw.wire.support.get
import energy.ftw.wire.support.number
import energy.ftw.wire.support.string
import kotlinx.coroutines.test.runTest
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * "What happened" in the control sheet: the box's control journal, GET
 * /api/control/journal, in the live rows' words. The vector is Core's
 * answer as api_control_journal.go serves it (srcfl/ftw
 * feat/control-journal): one morning, newest first. From
 * ControlJournalTests.swift.
 */
class ControlJournalTests {
    private fun happened(answer: JournalAnswer, nowMs: Double = NOON): List<JournalEntry> =
        AppWords.withLanguage(Language.EN) { ControlFeedback.happened(answer, sources = SOURCES, zone = ZONE, nowMs = nowMs) }

    private fun shown(line: JournalEntry) = listOf(line.title, line.name ?: "", line.text, line.`when`).joinToString(" ")

    @Test
    fun readsCoresAnswer() {
        val a = answer()
        assertEquals(6, a.spans.size)
        assertEquals(2, a.notices.size)
        assertEquals(false, a.more)
        val battery = assertNotNull(a.spans.firstOrNull { it.id == 6 })
        assertEquals("battery:sungrow", battery.subject)
        assertEquals("battery", battery.kind)
        assertEquals(JournalSpan.Power(min = 4200.0, max = 4200.0, mean = 4200.0, n = 187.0), battery.requested)
        assertEquals(1200.0, battery.actual?.mean)
        assertEquals(local(6, 29, 40.0), battery.endMs)
        assertEquals(1160.0, battery.last?.get("actual_w")?.number)
        val quiet = assertNotNull(a.spans.firstOrNull { it.id == 8 })
        assertTrue(quiet.requested == null && quiet.actual == null)
        assertEquals("sent", a.notices[0].status)
        assertEquals("control.not_following", a.notices[0].eventType)
        // An open span has no end, and an empty answer is still an answer.
        val open = assertNotNull(JournalSpan.from(checkNotNull(parseJson("""{"id": 3, "kind": "dispatch", "start_ms": 5, "end_ms": null}"""))))
        assertNull(open.endMs)
        assertTrue(JournalAnswer.from(null).spans.isEmpty())
        assertNull(JournalSpan.from(checkNotNull(parseJson("""{"kind": "dispatch"}"""))))
    }

    /** The morning of 8 Nov 2026: one line each, newest first, and nothing said twice. */
    @Test
    fun theMorningInWords() {
        val lines = happened(answer())
        assertEquals(listOf("span:9", "notice:31", "span:7", "span:6", "span:1"), lines.map { it.id })
        assertFalse(lines.any { it.ongoing })

        val charger = lines[0]
        assertEquals("No fresh readings", charger.title)
        assertEquals("easee · charger", charger.name)
        assertEquals("The charger was not reporting.", charger.text)
        assertEquals("08:02–08:09", charger.`when`)

        val notice = lines[1]
        assertEquals(JournalEntry.Mark.NoticeSent, notice.mark)
        assertEquals("sungrow is not following FTW", notice.title)
        assertEquals("Notice sent", notice.name)
        assertEquals("06:24", notice.`when`)

        val slot = lines[2]
        assertEquals("Battery behind the plan", slot.title)
        assertEquals("Planned 1.1 kWh charge, delivered 315 Wh.", slot.text)
        assertEquals("06:15–06:30", slot.`when`)

        val battery = lines[3]
        assertEquals(JournalEntry.Mark.Tone(ControlFeedback.Tone.WARNING), battery.mark)
        assertEquals("Not following", battery.title)
        assertEquals("sungrow · battery", battery.name)
        assertEquals("Asked for 4.2 kW charge, delivered 1.2 kW on average.", battery.text)
        assertEquals("06:14–06:29", battery.`when`)

        val dispatch = lines[4]
        assertEquals("FTW was not in control", dispatch.title)
        assertNull(dispatch.name)
        assertEquals("FTW stopped control because the grid meter readings are out of date.", dispatch.text)
        assertEquals("05:52 · 3 s", dispatch.`when`)

        // No raw sign, code or placeholder anywhere.
        for (line in lines) assertFalse(Regex("""-\d|_|%@|null""").containsMatchIn(shown(line)), shown(line))
    }

    @Test
    fun whatStillHoldsSaysSince() {
        val open = JournalSpan(id = 1, subject = "site:dispatch", kind = "dispatch", status = "blocked", reason = "site_phase_currents_stale", startMs = local(11, 40), endMs = null)
        val quiet = JournalSpan(id = 2, subject = "source:sdm630", driver = "sdm630", kind = "source", status = "offline", reason = "telemetry_stale", startMs = local(11, 41), endMs = null)
        val lines = happened(JournalAnswer(spans = listOf(open, quiet)))
        assertEquals(listOf("No fresh readings", "FTW is not in control"), lines.map { it.title })
        assertEquals("The meter is not reporting.", lines[0].text)
        assertEquals("Since 11:41", lines[0].`when`)
        assertTrue(lines.all { it.ongoing })
        assertEquals("Since 11:40", lines[1].`when`)
        assertEquals("FTW stopped control because it lacks fresh phase currents for the main fuse check.", lines[1].text)
    }

    /**
     * A device line goes only when a block or a quiet source held for all
     * of it. Two hours of stale readings are not hidden by a last minute
     * in which the source also went offline.
     */
    @Test
    fun aPartOverlapKeepsTheDeviceLine() {
        fun stale(from: Double, to: Double) = JournalSpan(
            id = 1, subject = "ev:easee", driver = "easee", kind = "ev", status = "no_contact", reason = "telemetry_stale",
            severity = "warning", startMs = from, endMs = to, updatedMs = to,
        )
        val quiet = JournalSpan(
            id = 2, subject = "source:easee", driver = "easee", kind = "source", status = "offline", reason = "telemetry_stale",
            severity = "warning", startMs = local(11, 59), endMs = local(12, 0), updatedMs = local(12, 0),
        )
        val long = happened(JournalAnswer(spans = listOf(stale(local(10, 0), local(12, 0)), quiet), notices = emptyList()))
        assertEquals(2, long.size)
        val inside = happened(JournalAnswer(spans = listOf(stale(local(11, 59), local(12, 0)), quiet), notices = emptyList()))
        assertEquals(1, inside.size)
    }

    @Test
    fun beforeMidnightSaysYesterday() {
        val span = JournalSpan(id = 1, subject = "battery:sungrow", driver = "sungrow", kind = "battery", status = "no_contact", reason = "command_failed", startMs = local(-2, 10), endMs = local(-2, 30))
        val line = happened(JournalAnswer(spans = listOf(span)))[0]
        assertEquals("Yesterday 22:10–22:30", line.`when`)
        assertEquals("Commands failing", line.title)
        // No power numbers: the live row's own sentence.
        assertEquals("The last command to the battery failed. FTW keeps trying.", line.text)
        AppWords.withLanguage(Language.SV) {
            assertEquals("Sedan i går 22:10", ControlFeedback.`when`(startMs = local(-2, 10), endMs = null, nowMs = NOON, zone = ZONE))
        }
    }

    /** A warning that turns into an alarm is one stretch: one line, the worse tone, the means over both. */
    @Test
    fun backToBackStretchesReadAsOne() {
        val warn = JournalSpan(
            id = 1, subject = "ev:easee", driver = "easee", kind = "ev", status = "not_following", reason = "power_above_target",
            severity = "warning", startMs = local(9, 0), endMs = local(9, 10),
            requested = JournalSpan.Power(7000.0, 7000.0, 7000.0, 3.0), actual = JournalSpan.Power(9000.0, 9000.0, 9000.0, 3.0),
        )
        val alarm = JournalSpan(
            id = 2, subject = "ev:easee", driver = "easee", kind = "ev", status = "not_following", reason = "power_above_target",
            severity = "alarm", startMs = local(9, 10), endMs = local(9, 20),
            requested = JournalSpan.Power(7000.0, 7000.0, 7000.0, 1.0), actual = JournalSpan.Power(11000.0, 11000.0, 11000.0, 1.0),
        )
        val lines = happened(JournalAnswer(spans = listOf(alarm, warn)))
        assertEquals(1, lines.size)
        assertEquals(JournalEntry.Mark.Tone(ControlFeedback.Tone.ALARM), lines[0].mark)
        assertEquals("09:00–09:20", lines[0].`when`)
        assertEquals("Asked for 7.0 kW charge, delivered 9.5 kW on average.", lines[0].text)
        // A gap between them means something else held: two lines.
        val later = alarm.copy(startMs = local(9, 15))
        assertEquals(2, happened(JournalAnswer(spans = listOf(later, warn))).size)
    }

    @Test
    fun theDirectionIsNamedWhenItDiffers() {
        val span = JournalSpan(
            id = 1, subject = "battery:sungrow", driver = "sungrow", kind = "battery", status = "not_following",
            reason = "power_wrong_direction", startMs = local(7, 0), endMs = local(7, 5),
            requested = JournalSpan.Power(812.0, 812.0, 812.0, 4.0), actual = JournalSpan.Power(-1300.0, -1100.0, -1200.0, 4.0),
        )
        assertEquals("Asked for 812 W charge, delivered 1.2 kW discharge on average.", happened(JournalAnswer(spans = listOf(span)))[0].text)
        val idle = span.copy(requested = JournalSpan.Power(0.0, 0.0, 0.0, 4.0), reason = "power_while_idle")
        assertEquals("Asked to stay idle, delivered 1.2 kW discharge on average.", happened(JournalAnswer(spans = listOf(idle)))[0].text)
    }

    /** Only warnings and alarms, sent and failed notices; the mode and calm stretches stay out even when the box sends them. */
    @Test
    fun onlyWhatNeededALook() {
        val calm = JournalSpan(id = 1, subject = "battery:sungrow", driver = "sungrow", kind = "battery", status = "following", reason = "plan", severity = "info", startMs = local(7, 0), endMs = null)
        val mode = JournalSpan(id = 2, subject = "site:mode", kind = "mode", status = "planner_arbitrage", severity = "warning", startMs = local(7, 0), endMs = null)
        val over = JournalSpan(id = 3, subject = "slot:battery", kind = "slot", status = "over_delivered", severity = "warning", startMs = local(7, 0), endMs = local(7, 15))
        val failed = JournalNotice(id = 4, tsMs = local(7, 1), eventType = "driver.offline", title = "easee is offline", status = "failed", error = "timeout")
        val lines = happened(JournalAnswer(spans = listOf(calm, mode, over), notices = listOf(failed)))
        assertEquals(listOf("notice:4"), lines.map { it.id })
        assertEquals(JournalEntry.Mark.NoticeFailed, lines[0].mark)
        assertEquals("Notice not sent: timeout", lines[0].name)
    }

    /**
     * Core's battery verdicts since srcfl/ftw#2068: a battery at a limit
     * is limited, an info, and stays out even when the box sends it; one
     * on standby is a warning, with its own title and the means over the
     * stretch.
     */
    @Test
    fun aBatteryAtItsLimitStaysOutAndStandbyStays() {
        fun battery(id: Int, status: String, reason: String, severity: String, from: Double, to: Double?, asked: Double? = 5000.0, got: Double? = 0.0, last: String? = null) = JournalSpan(
            id = id, subject = "battery:sungrow", driver = "sungrow", kind = "battery", status = status, reason = reason, severity = severity,
            startMs = from, endMs = to, requested = asked?.let { JournalSpan.Power(it, it, it, 12.0) },
            actual = got?.let { JournalSpan.Power(it, it, it, 12.0) }, last = last?.let { checkNotNull(parseJson(it)) },
        )
        val learnedRow = """{"driver": "sungrow", "kind": "battery", "status": "limited", "reason": "learned_limit", "severity": "info",
            "sent_w": 5000, "actual_w": 3600, "limit_kind": "grid_import", "limit_w": 4316, "limit_room_w": 3610}"""
        val learned = battery(1, "limited", "learned_limit", "info", local(1, 0), local(3, 12), got = 3600.0, last = learnedRow)
        val reported = battery(2, "limited", "battery_limit", "info", local(5, 0), local(5, 20), got = 3200.0)
        val standby = battery(3, "not_following", "device_standby", "warning", local(3, 12), local(3, 18))
        val lines = happened(JournalAnswer(spans = listOf(reported, standby, learned)))
        assertEquals(listOf("span:3"), lines.map { it.id })
        assertEquals("On standby", lines[0].title)
        assertEquals("sungrow · battery", lines[0].name)
        assertEquals("Asked for 5.0 kW charge, delivered 0 W on average.", lines[0].text)
        assertEquals("03:12–03:18", lines[0].`when`)
        assertEquals(JournalEntry.Mark.Tone(ControlFeedback.Tone.WARNING), lines[0].mark)
        // Without the means, the live row's sentence.
        val bare = happened(JournalAnswer(spans = listOf(battery(4, "not_following", "device_standby", "warning", local(3, 12), null, asked = null, got = null))))
        assertEquals("Asked for the new target, but the battery reports that it is on standby or starting up.", bare[0].text)
        assertEquals("Since 03:12", bare[0].`when`)
        assertTrue(bare[0].ongoing)
        val sv = AppWords.withLanguage(Language.SV) {
            ControlFeedback.happened(JournalAnswer(spans = listOf(standby, learned)), sources = SOURCES, zone = ZONE, nowMs = NOON)
        }
        assertEquals(listOf("I viloläge"), sv.map { it.title })
        assertEquals("Bad om 5,0 kW laddning, levererade i snitt 0 W.", sv[0].text)
        for (line in lines + bare + sv) assertFalse(Regex("""-\d|_|%@|null|unknown|okänt""").containsMatchIn(shown(line)), shown(line))
    }

    @Test
    fun inSwedish() {
        val lines = AppWords.withLanguage(Language.SV) { ControlFeedback.happened(answer(), sources = SOURCES, zone = ZONE, nowMs = NOON) }
        assertEquals("Laddaren rapporterade inte.", lines[0].text)
        assertEquals("easee · laddare", lines[0].name)
        assertEquals("Notis skickad", lines[1].name)
        assertEquals("Planerat 1,1 kWh laddning, levererat 315 Wh.", lines[2].text)
        assertEquals("Följer inte", lines[3].title)
        assertEquals("Bad om 4,2 kW laddning, levererade i snitt 1,2 kW.", lines[3].text)
        assertEquals("FTW styrde inte", lines[4].title)
    }

    /** The demo box keeps the same morning, and an older box answers 404: the sheet then has nothing new to show. */
    @Test
    fun theDemoBoxKeepsAMorning() = runTest {
        val rig = DemoRig(this, nowMs = NOON)
        rig.app.startDemo()
        val home = assertNotNull(rig.app.home)
        rig.run(3_000.0)
        val journal = home.journal
        assertTrue(journal.canRead && journal.shown)
        val read = task { journal.read() }
        rig.run(1_000.0)
        read.value
        assertEquals(ControlJournal.Phase.READY, journal.phase)
        assertTrue(rig.box?.receivedRequests?.contains("GET /api/control/journal") == true)
        val lines = AppWords.withLanguage(Language.EN) { journal.entries() }
        // The night before: the battery at its usual limit is no line; the
        // inverter's six minutes on standby are.
        assertEquals(
            listOf("No fresh readings", "sungrow is not following FTW", "Battery behind the plan", "Not following", "FTW was not in control", "On standby"),
            lines.map { it.title },
        )
        assertEquals(listOf("08:02–08:09", "06:24", "06:15–06:30", "06:14–06:29", "05:52 · 3 s", "03:12–03:18"), lines.map { it.`when` })
        assertEquals("Asked for 4.2 kW charge, delivered 1.2 kW on average.", lines[3].text)
        assertEquals("Asked for 5.0 kW charge, delivered 0 W on average.", lines[5].text)
        // The box keeps the limited stretches too; the phone asks for
        // warnings and alarms only.
        val kept = assertNotNull(rig.box).journalJSON(nowMs = NOON, query = emptyMap())["spans"]?.array ?: emptyList()
        assertEquals(2, kept.count { it["reason"]?.string == "learned_limit" })

        rig.box?.keepsJournal = false
        val again = task { journal.read() }
        rig.run(1_000.0)
        again.value
        assertEquals(ControlJournal.Phase.OLD_BOX, journal.phase)
        assertFalse(journal.shown)
        assertTrue(journal.entries().isEmpty())
    }

    private companion object {
        val ZONE: ZoneId = ZoneId.of("Europe/Stockholm")

        /** 8 Nov 2026 at noon in Stockholm (CET, UTC+1). */
        const val NOON: Double = 1_794_135_600_000.0

        fun local(h: Int, m: Int, s: Double = 0.0): Double = NOON + ((h - 12) * 3600.0 + m * 60.0 + s) * 1000

        fun ms(v: Double): Long = v.toLong()

        val VECTOR: String = """
    {"since_ms": ${ms(NOON - 86_400_000)}, "until_ms": ${ms(NOON)}, "more": false, "notifications_more": false,
     "spans": [
      {"id": 9, "subject": "source:easee", "driver": "easee", "kind": "source", "status": "offline", "reason": "telemetry_stale",
       "severity": "warning", "start_ms": ${ms(local(8, 2, 30.0))}, "end_ms": ${ms(local(8, 9, 10.0))}, "updated_ms": ${ms(local(8, 9, 10.0))},
       "duration_s": 400, "samples": 80, "requested_w": null, "actual_w": null,
       "first": {"status": "offline", "consecutive_errors": 40, "last_error": "i/o timeout"}},
      {"id": 8, "subject": "ev:easee", "driver": "easee", "kind": "ev", "status": "no_contact", "reason": "telemetry_stale",
       "severity": "warning", "start_ms": ${ms(local(8, 2, 30.0))}, "end_ms": ${ms(local(8, 9, 10.0))}, "updated_ms": 0, "duration_s": 400,
       "samples": 80, "requested_w": null, "actual_w": null},
      {"id": 7, "subject": "slot:battery", "kind": "slot", "status": "under_delivered", "severity": "warning", "mode": "planner_arbitrage",
       "start_ms": ${ms(local(6, 15))}, "end_ms": ${ms(local(6, 30))}, "updated_ms": ${ms(local(6, 30))}, "duration_s": 900, "samples": 1,
       "requested_w": {"min": 4200, "max": 4200, "mean": 4200, "n": 1}, "actual_w": {"min": 1260, "max": 1260, "mean": 1260, "n": 1},
       "first": {"planned_wh": 1050, "actual_wh": 315, "ratio": 0.3, "replans": 0}},
      {"id": 6, "subject": "battery:sungrow", "driver": "sungrow", "kind": "battery", "status": "not_following",
       "reason": "power_below_target", "severity": "warning", "mode": "planner_arbitrage",
       "start_ms": ${ms(local(6, 14, 5.0))}, "end_ms": ${ms(local(6, 29, 40.0))}, "updated_ms": ${ms(local(6, 29, 40.0))}, "duration_s": 935,
       "samples": 187, "requested_w": {"min": 4200, "max": 4200, "mean": 4200, "n": 187},
       "actual_w": {"min": 1090, "max": 1350, "mean": 1200, "n": 187},
       "first": {"driver": "sungrow", "kind": "battery", "status": "not_following", "reason": "power_below_target", "severity": "warning",
                 "sent_w": 4200, "actual_w": 1240, "evidence": "measured"},
       "last": {"driver": "sungrow", "kind": "battery", "status": "not_following", "reason": "power_below_target", "severity": "warning",
                "sent_w": 4200, "actual_w": 1160, "evidence": "measured"}},
      {"id": 2, "subject": "battery:sungrow", "driver": "sungrow", "kind": "battery", "status": "not_controlled",
       "reason": "site_meter_stale", "severity": "warning", "start_ms": ${ms(local(5, 52, 10.0))}, "end_ms": ${ms(local(5, 52, 13.0))},
       "updated_ms": 0, "duration_s": 3, "samples": 1, "requested_w": null, "actual_w": null},
      {"id": 1, "subject": "site:dispatch", "kind": "dispatch", "status": "blocked", "reason": "site_meter_stale", "severity": "warning",
       "start_ms": ${ms(local(5, 52, 10.0))}, "end_ms": ${ms(local(5, 52, 13.0))}, "updated_ms": 0, "duration_s": 3, "samples": 1,
       "requested_w": null, "actual_w": null}
     ],
     "notifications": [
      {"id": 31, "ts_ms": ${ms(local(6, 24, 5.0))}, "event_type": "control.not_following", "driver": "sungrow",
       "title": "sungrow is not following FTW", "body": "Asked for 4.2 kW charge; it delivers 1.2 kW.", "priority": 4, "status": "sent"},
      {"id": 30, "ts_ms": ${ms(local(6, 24))}, "event_type": "control.not_following", "title": "queued", "status": "queued"}
     ]}
        """

        fun answer(text: String = VECTOR): JournalAnswer = JournalAnswer.from(checkNotNull(parseJson(text)))

        val SOURCES: Map<String, Source> = mapOf(
            "easee" to Source(kind = "charger", name = "easee", lastOkMs = 0.0, staleAfterMs = 10_000.0, state = SourceState.LIVE),
            "sdm630" to Source(kind = "meter", name = "sdm630", lastOkMs = 0.0, staleAfterMs = 10_000.0, state = SourceState.LIVE),
        )
    }
}
