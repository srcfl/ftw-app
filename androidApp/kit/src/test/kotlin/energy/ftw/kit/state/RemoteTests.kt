package energy.ftw.kit.state

import energy.ftw.kit.format.AppWords
import energy.ftw.kit.format.CarFlowTests
import energy.ftw.kit.format.EVText
import energy.ftw.kit.task
import energy.ftw.shared.Words.Language
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * From RemoteTests.swift: commands from outside the app against the
 * simulated box. The two that need only the demo box run on
 * `CarFlowTests.Rig`, the same home as the iPhone's rig less its fake
 * Live Activity and its recording carrier, which they do not read.
 *
 * Left out, each with what it needs. `perform`, which takes the intents'
 * `RemoteCommand` (A9): `chargeNowFromOutsideSendsTheHoldAndStartsTheLiveActivity`,
 * `lane0LightsMeasuredOnTheLiveActivity`,
 * `backToThePlanClearsTheHoldAndEndsTheLiveActivity`,
 * `aReadWithoutTheHoldEndsTheLiveActivity`,
 * `anUnconfirmedChargeNowLeavesNoCard`, `theLevelFromSiriIsAFraction`,
 * `aNotificationNamesItsCharger`, `aRefusalIsAFailureThatSaysWhatToDo`,
 * `noStreamSendsNothing`,
 * `aButtonFromAnotherHomeSendsNothingAndClosesItsCard`,
 * `leavingAHomeEndsItsLiveActivities`,
 * `exitDemoAndLeaveEndEveryLiveActivity`, `chargeNowWithNoCarRefuses`,
 * `aCommandDuringAnUnfinishedOneIsBusy` and
 * `isTheCarReadyHidesTheDetailsWhenLocked`. The fake Live Activity and
 * Control (`ChargeNowHost`, A9): `chargeNowInTheAppStartsItToo`,
 * `aChargerThatIsGoneEndsItsLiveActivity` and
 * `theControlIsToldWhenTheHoldChanges`. The widgets' car record (A9):
 * `theCarRecordCarriesTheHold`.
 */
class RemoteTests {
    /**
     * The box waits for a choice after losing sight of the charger. Charge
     * now reaches it, and the hold it reads back is the owner's.
     */
    @Test
    fun chargeNowEndsTheWaitForAChoice() = runTest {
        AppWords.withLanguage(Language.EN) {
            val rig = CarFlowTests.Rig(this)
            rig.app.startDemo()
            val loadpoints = assertNotNull(rig.app.home?.loadpoints)
            rig.box?.house?.manualHoldW = 0.0
            rig.box?.house?.manualRestoreUnconfirmed = true
            loadpoints.activate()
            rig.run(1_500.0)
            val waiting = assertNotNull(loadpoints.points.firstOrNull())
            assertNull(EVText.holdChoice(waiting))
            assertTrue(loadpoints.answer(locked = false).canChargeNow)
            val tap = task { loadpoints.chargeNow(waiting) }
            rig.run(3_000.0)
            tap.value
            val now = assertNotNull(loadpoints.points.firstOrNull())
            assertEquals(EVText.HoldChoice.CHARGE_NOW, EVText.holdChoice(now))
            assertFalse(now.manualRestoreUnconfirmed)
        }
    }

    /**
     * A Control's refused command opens the app, and the reason waits on
     * the car's receipt.
     */
    @Test
    fun aRefusalWaitsOnTheReceipt() = runTest {
        AppWords.withLanguage(Language.EN) {
            val rig = CarFlowTests.Rig(this)
            rig.app.startDemo()
            val loadpoints = assertNotNull(rig.app.home?.loadpoints)
            loadpoints.activate()
            rig.run(1_500.0)
            val car = assertNotNull(loadpoints.primary)
            loadpoints.show(refusal = "The car is not plugged in.")
            assertEquals("The car is not plugged in.", loadpoints.holdOutcome(car)?.text)
            assertEquals(EVText.Outcome.Tone.FAILED, loadpoints.holdOutcome(car)?.tone)
        }
    }

    @Test
    fun theGistInSwedish() {
        AppWords.withLanguage(Language.SV) {
            for ((gist, en) in CarAnswer.gistWords) {
                val sv = LoadpointsModel.say(en)
                assertNotEquals(en, sv, "no Swedish for $gist")
            }
            assertEquals("Bilen är klar.", LoadpointsModel.say("The car is ready."))
        }
    }
}
