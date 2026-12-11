package energy.ftw.charts

import android.view.HapticFeedbackConstants
import energy.ftw.shared.Haptic
import kotlin.test.Test
import kotlin.test.assertEquals

/** Each kind's constant on Android 13 and on 14 and newer. */
class HapticsTests {
    @Test
    fun androidThirteenTicksWithTheClockAndClicksForTheSnap() {
        // The segment ticks and the toggles came in API 34; on 33 they play nothing.
        assertEquals(HapticFeedbackConstants.CLOCK_TICK, Haptics.constant(Haptic.SELECTION, sdk = 33))
        assertEquals(HapticFeedbackConstants.CONTEXT_CLICK, Haptics.constant(Haptic.SNAP, sdk = 33))
        assertEquals(HapticFeedbackConstants.CLOCK_TICK, Haptics.toggle(on = true, sdk = 33))
        assertEquals(HapticFeedbackConstants.SEGMENT_FREQUENT_TICK, Haptics.constant(Haptic.SELECTION, sdk = 34))
        assertEquals(HapticFeedbackConstants.SEGMENT_TICK, Haptics.constant(Haptic.SNAP, sdk = 37))
        assertEquals(HapticFeedbackConstants.TOGGLE_ON, Haptics.toggle(on = true, sdk = 34))
        assertEquals(HapticFeedbackConstants.TOGGLE_OFF, Haptics.toggle(on = false, sdk = 34))
    }

    @Test
    fun theBoxsAnswerConfirmsOrRejects() {
        for (sdk in listOf(33, 34, 37)) {
            assertEquals(HapticFeedbackConstants.CONFIRM, Haptics.constant(Haptic.SUCCESS, sdk))
            assertEquals(HapticFeedbackConstants.REJECT, Haptics.constant(Haptic.WARNING, sdk))
            assertEquals(HapticFeedbackConstants.REJECT, Haptics.constant(Haptic.ERROR, sdk))
        }
    }
}
