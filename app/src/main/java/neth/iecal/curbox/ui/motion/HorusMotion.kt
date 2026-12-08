package neth.iecal.curbox.ui.motion

import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.content.Context
import android.os.Build
import android.view.animation.LinearInterpolator
import android.provider.Settings
import androidx.core.view.animation.PathInterpolatorCompat
import neth.iecal.curbox.ui.views.SpringInterpolator

/**
 * The app's motion system. Every duration, curve and distance used for movement in Horus is
 * declared here, so a screen cannot drift away from the rest of the app by picking its own
 * numbers. The XML transitions in res/anim read the same curves through res/interpolator.
 */
object HorusMotion {

    /** A tap that only moves something a little: press feedback, a segment popping. */
    const val FAST = 160L

    /** The default for anything that appears, expands or changes selection. */
    const val BASE = 240L

    /** A full screen change, a sheet settling. */
    const val SLOW = 340L

    /** A switch travelling its whole track: further than a press, so one step longer. */
    const val SWITCH = 300L

    /** The achievement card arriving: the one moment the app is allowed to take its time. */
    const val CELEBRATION = 520L

    /** A drawing being revealed inside a celebration. */
    const val REVEAL = 1200L

    /** A looping loading animation, which runs until it is stopped. */
    const val LOOP = 2600L

    /** A slower stagger, for a celebration rather than a screen entrance. */
    const val STAGGER_SLOW = 70L

    /** Gap between two neighbouring items of a staggered entrance. */
    const val STAGGER = 36L

    /** Past this many items the entrance is one wave, not a queue. */
    const val STAGGER_MAX_STEPS = 8

    /** How far a card rises as it fades in, in dp. */
    const val RISE_DP = 12f

    /** How far a pressed control shrinks. */
    const val PRESS_SCALE = 0.96f
    const val ROW_PRESS_SCALE = 0.985f

    /** How far a selected segment pops before settling. */
    const val SELECTION_SCALE = 1.04f

    /** Dialogs start here and scale up to 1. Mirrors res/anim/dialog_enter.xml. */
    const val DIALOG_SCALE = 0.9f

    /** Fraction of the width the outgoing page parallaxes on a push. */
    const val PARALLAX_FRACTION = 0.3f

    /** Standard curve: quick departure, long soft landing. */
    val standard: TimeInterpolator = PathInterpolatorCompat.create(0.32f, 0.72f, 0f, 1f)

    /** For something that must feel decisive: a dialog arriving, a segment filling. */
    val emphasized: TimeInterpolator = PathInterpolatorCompat.create(0.2f, 0f, 0f, 1f)

    /** The damped spring the iOS switch already uses, shared with press and selection. */
    val spring: TimeInterpolator = SpringInterpolator()

    /** For a reveal or a loop, where a curve would read as a pulse. */
    val linear: TimeInterpolator = LinearInterpolator()

    /**
     * True when the system asks for less movement: the animator duration scale is zero, or the
     * platform has animators switched off. Callers drop to a plain fade, or to the end state.
     */
    fun reduceMotion(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ValueAnimator.areAnimatorsEnabled()) {
            return true
        }
        val scale = Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        )
        return scale == 0f
    }

    /** A duration that collapses to nothing when motion is reduced. */
    fun duration(context: Context, base: Long): Long =
        if (reduceMotion(context)) 0L else base

    fun px(context: Context, dp: Float): Float =
        dp * context.resources.displayMetrics.density
}
