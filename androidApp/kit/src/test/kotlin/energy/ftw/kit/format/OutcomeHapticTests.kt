package energy.ftw.kit.format

import energy.ftw.kit.state.CarsModel
import energy.ftw.kit.state.LoadpointsModel
import energy.ftw.shared.Haptic
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * What the box's answer is felt as: success, a warning or an error once
 * it has answered, and nothing while it works.
 */
class OutcomeHapticTests {
    @Test
    fun aReceiptPlaysOnlyTheBoxsAnswer() {
        assertNull(EVText.Outcome.Tone.WORKING.haptic)
        assertEquals(Haptic.SUCCESS, EVText.Outcome.Tone.DONE.haptic)
        assertEquals(Haptic.WARNING, EVText.Outcome.Tone.WARNING.haptic)
        assertEquals(Haptic.ERROR, EVText.Outcome.Tone.FAILED.haptic)
    }

    @Test
    fun aGoalSavedOrRemovedSucceedsAndOneRefusedFails() {
        assertNull(LoadpointsModel.GoalSave.Saving.haptic)
        assertEquals(Haptic.SUCCESS, LoadpointsModel.GoalSave.Saved.haptic)
        assertEquals(Haptic.SUCCESS, LoadpointsModel.GoalSave.Removed.haptic)
        assertEquals(Haptic.ERROR, LoadpointsModel.GoalSave.Failed("No").haptic)
    }

    @Test
    fun whichCarIsFeltAsAnyCommand() {
        assertEquals(Haptic.SUCCESS, CarsModel.Choice.Result.Applied.haptic)
        assertEquals(Haptic.WARNING, CarsModel.Choice.Result.Unconfirmed.haptic)
        assertEquals(Haptic.ERROR, CarsModel.Choice.Result.Refused("No").haptic)
    }
}
