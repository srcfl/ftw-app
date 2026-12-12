import FTWShared
import Testing
@testable import FTWKit

/// What the box's answer is felt as: success, a warning or an error once
/// it has answered, and nothing while it works.
struct OutcomeHapticTests {
    @Test func aReceiptPlaysOnlyTheBoxsAnswer() {
        #expect(EVText.Outcome.Tone.working.haptic == nil)
        #expect(EVText.Outcome.Tone.done.haptic == .success)
        #expect(EVText.Outcome.Tone.warning.haptic == .warning)
        #expect(EVText.Outcome.Tone.failed.haptic == .error)
    }

    @Test func aGoalSavedOrRemovedSucceedsAndOneRefusedFails() {
        #expect(LoadpointsModel.GoalSave.saving.haptic == nil)
        #expect(LoadpointsModel.GoalSave.saved.haptic == .success)
        #expect(LoadpointsModel.GoalSave.removed.haptic == .success)
        #expect(LoadpointsModel.GoalSave.failed("No").haptic == .error)
    }

    @Test func whichCarIsFeltAsAnyCommand() {
        #expect(CarsModel.Choice.Result.applied.haptic == .success)
        #expect(CarsModel.Choice.Result.unconfirmed.haptic == .warning)
        #expect(CarsModel.Choice.Result.refused("No").haptic == .error)
    }
}
