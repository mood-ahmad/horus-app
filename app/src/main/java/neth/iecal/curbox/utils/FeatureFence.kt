package neth.iecal.curbox.utils

import android.util.Log

/**
 * Runs one feature's hook from a path that must never fail. A ported feature is fenced with this
 * at every call site inside the blocking service, so a crash in the port cannot take the
 * accessibility event path, the reel counter or the blocker down with it.
 */
object FeatureFence {

    private const val TAG = "FeatureFence"

    /** Where a swallowed failure goes. Replaced in unit tests, where android.util.Log does not run. */
    @Volatile
    internal var logger: (String, Throwable) -> Unit = { name, t ->
        Log.e(TAG, "$name failed and was swallowed", t)
    }

    fun <T> fence(name: String, block: () -> T): T? =
        try {
            block()
        } catch (t: Throwable) {
            logger(name, t)
            null
        }
}

/**
 * The reel counter callback handed to the reel tracker: counting runs first and on its own, then the
 * Nudges hook runs fenced. Reel counting, the count it stores and the blocking decision made from it
 * stay exactly as they were if Nudges throws.
 */
internal fun reelCountedCallback(
    count: (String) -> Unit,
    nudge: () -> Unit,
): (String) -> Unit = { packageName ->
    count(packageName)
    FeatureFence.fence("nudges.onReelCounted") { nudge() }
}
