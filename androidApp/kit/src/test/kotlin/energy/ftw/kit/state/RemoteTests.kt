package energy.ftw.kit.state

import energy.ftw.kit.format.AppWords
import energy.ftw.shared.Words.Language
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/**
 * From RemoteTests.swift: the one test that needs neither the simulated
 * box nor a command from outside the app. The rest come with what they
 * need. The demo box through `AppModel` and `SimulatedBox`, and `perform`,
 * which takes the intents' `RemoteCommand` (A9):
 * `chargeNowFromOutsideSendsTheHoldAndStartsTheLiveActivity`,
 * `lane0LightsMeasuredOnTheLiveActivity`,
 * `backToThePlanClearsTheHoldAndEndsTheLiveActivity`,
 * `aReadWithoutTheHoldEndsTheLiveActivity`,
 * `anUnconfirmedChargeNowLeavesNoCard`, `theLevelFromSiriIsAFraction`,
 * `aNotificationNamesItsCharger`, `aRefusalIsAFailureThatSaysWhatToDo`,
 * `aButtonFromAnotherHomeSendsNothingAndClosesItsCard`,
 * `leavingAHomeEndsItsLiveActivities`,
 * `exitDemoAndLeaveEndEveryLiveActivity`, `chargeNowWithNoCarRefuses`,
 * `aCommandDuringAnUnfinishedOneIsBusy` and
 * `isTheCarReadyHidesTheDetailsWhenLocked`. The demo box and the fake Live
 * Activity and Control (`ChargeNowHost`, A9): `chargeNowInTheAppStartsItToo`,
 * `aChargerThatIsGoneEndsItsLiveActivity` and
 * `theControlIsToldWhenTheHoldChanges`. The demo box alone:
 * `chargeNowEndsTheWaitForAChoice` and `aRefusalWaitsOnTheReceipt`.
 * `perform` alone: `noStreamSendsNothing`. The widgets' car record (A9):
 * `theCarRecordCarriesTheHold`.
 */
class RemoteTests {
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
