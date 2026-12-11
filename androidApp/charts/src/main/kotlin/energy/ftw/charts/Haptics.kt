package energy.ftw.charts

import android.annotation.SuppressLint
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import energy.ftw.shared.Haptic

/**
 * The one way a screen plays a haptic on Android. A screen names what it
 * means ([Haptic]), never a constant of its own. Every haptic goes
 * through [View.performHapticFeedback] without a flag, so the phone's
 * "Touch feedback" setting holds; nothing here reaches the vibrator.
 *
 * The iPhone's system controls play their own haptics where Material's
 * play none: a switch ([toggle]) and pull to refresh ([Haptic.SNAP] as it
 * lets go), so those play here and not on the iPhone. The iPhone's twin
 * is `Haptics` in FTWCharts.
 */
public object Haptics {
    /**
     * The platform's constant for [haptic] on [sdk]. The segment ticks
     * arrived in API 34; on API 33 an unknown constant plays nothing, so
     * the clock tick and the context click stand in for them. Android has
     * no warning of its own: a warning rejects, as an error does.
     */
    // Lint cannot read [sdk] as the version check it is.
    @SuppressLint("InlinedApi")
    public fun constant(haptic: Haptic, sdk: Int = Build.VERSION.SDK_INT): Int = when (haptic) {
        Haptic.SELECTION -> if (sdk >= 34) HapticFeedbackConstants.SEGMENT_FREQUENT_TICK else HapticFeedbackConstants.CLOCK_TICK
        Haptic.SNAP -> if (sdk >= 34) HapticFeedbackConstants.SEGMENT_TICK else HapticFeedbackConstants.CONTEXT_CLICK
        Haptic.SUCCESS -> HapticFeedbackConstants.CONFIRM
        Haptic.WARNING, Haptic.ERROR -> HapticFeedbackConstants.REJECT
    }

    /** A switch turned on or off: Android's own toggle on API 34, a tick before it. */
    @SuppressLint("InlinedApi")
    public fun toggle(on: Boolean, sdk: Int = Build.VERSION.SDK_INT): Int = when {
        sdk < 34 -> constant(Haptic.SELECTION, sdk)
        on -> HapticFeedbackConstants.TOGGLE_ON
        else -> HapticFeedbackConstants.TOGGLE_OFF
    }

    /** Plays [haptic] on [view], if there is one. */
    public fun play(view: View, haptic: Haptic?) {
        if (haptic != null) view.performHapticFeedback(constant(haptic))
    }

    /** Plays a switch turned [on] or off on [view]. */
    public fun playToggle(view: View, on: Boolean) {
        view.performHapticFeedback(toggle(on))
    }
}

/**
 * Plays [haptic] each time [trigger] changes, never on the first frame:
 * iOS's `sensoryFeedback(_:trigger:)`.
 */
@Composable
public fun HapticOn(trigger: Any?, haptic: Haptic) {
    HapticOn(trigger) { _, _ -> haptic }
}

/**
 * Plays what [pick] makes of a change of [trigger], if anything, never on
 * the first frame: iOS's `sensoryFeedback(trigger:_:)`.
 */
@Composable
public fun <T> HapticOn(trigger: T, pick: (old: T, new: T) -> Haptic?) {
    val view = LocalView.current
    val pickNow by rememberUpdatedState(pick)
    var last by remember { mutableStateOf(trigger) }
    LaunchedEffect(trigger) {
        if (trigger == last) return@LaunchedEffect
        val old = last
        last = trigger
        Haptics.play(view, pickNow(old, trigger))
    }
}
