package neth.iecal.curbox

import android.content.Context
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import neth.iecal.curbox.ui.activity.FragmentActivity
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The defect his screenshots showed: on eight screens the title was drawn under the system
 * clock. No fixture can see that, because it depends on the window insets a real device hands
 * the window, so this runs the real activity on the emulator in the device matrix and reads
 * the status bar inset from the decor view.
 *
 * It asserts the thing that was actually wrong rather than that a padding call happened: the
 * highest text-bearing view the screen draws must start at or below the bottom of the status
 * bar. A screen that pads the wrong view, or never receives an inset dispatch, fails here.
 *
 * Every screen is measured before anything is asserted, and a failure carries the state that
 * decides it - the root view, the padding it ended up with, both inset tags, and which text
 * was highest - so one run says which screens are wrong and why, instead of stopping at the
 * first one with a bare coordinate.
 */
@RunWith(AndroidJUnit4::class)
class StatusBarInsetTest {

    private val context: Context =
        InstrumentationRegistry.getInstrumentation().targetContext

    /** The screens from the report, by the id FragmentActivity accepts in its intent. */
    private val screens = listOf(
        "autodnd_fragment",
        "keyword_blocker",
        "grayscale_fragment",
        "MINDFUL_MESSAGES",
        "SCHEDULED_NOTIFICATIONS",
        "SIP_STRETCH",
        "api",
        "advanced_analytics_fragment",
    )

    private fun launch(id: String): ActivityScenario<FragmentActivity> {
        context.getSharedPreferences("AppPreferences", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("isFirstLaunchComplete", true)
            .putBoolean("hasAcceptedTerms", true)
            .commit()
        return ActivityScenario.launch(
            Intent(context, FragmentActivity::class.java).putExtra("fragment", id)
        )
    }

    @Test
    fun everyScreenTitleClearsTheStatusBar() {
        val failures = mutableListOf<String>()
        for (id in screens) {
            launch(id).use { scenario ->
                val instrumentation = InstrumentationRegistry.getInstrumentation()
                instrumentation.waitForIdleSync()
                // The inset padding is applied inside a layout pass, and setting it schedules
                // another pass. Measuring before that second pass reads the old geometry while
                // the padding is already correct, which is what this test did at first. Ask for
                // the layout, let the looper drain it, then measure.
                scenario.onActivity { it.window.decorView.requestLayout() }
                instrumentation.waitForIdleSync()
                instrumentation.waitForIdleSync()
                // And one more frame boundary, so a layout that a posted callback scheduled has
                // certainly been drawn before anything is measured.
                val settled = java.util.concurrent.CountDownLatch(1)
                scenario.onActivity { it.window.decorView.post { settled.countDown() } }
                settled.await(5, java.util.concurrent.TimeUnit.SECONDS)
                scenario.onActivity { activity ->
                    val insets = ViewCompat.getRootWindowInsets(activity.window.decorView)
                    if (insets == null) {
                        failures += "$id: the window reports no insets at all"
                        return@onActivity
                    }
                    val statusTop = insets.getInsets(WindowInsetsCompat.Type.systemBars()).top
                    if (statusTop <= 0) {
                        failures += "$id: this device reports a status bar of 0px, so the check " +
                            "would pass vacuously and catch nothing"
                        return@onActivity
                    }

                    val holder = activity.findViewById<ViewGroup>(R.id.fragment_holder)
                    val root = holder?.getChildAt(0)
                    if (root == null) {
                        failures += "$id: no screen was attached to the holder"
                        return@onActivity
                    }
                    val topmost = topmostText(root)
                    if (topmost == null) {
                        failures += "$id: the screen drew no text at all"
                        return@onActivity
                    }
                    if (topmost.top < statusTop) {
                        val loc = IntArray(2)
                        root.getLocationInWindow(loc)
                        val rootY = loc[1]
                        holder.getLocationInWindow(loc)
                        val holderY = loc[1]
                        activity.window.decorView.getLocationInWindow(loc)
                        val decorY = loc[1]
                        failures += buildString {
                            append("$id: the top title row starts at ${topmost.top}px, above the ")
                            append("bottom of the status bar at ${statusTop}px. ")
                            append("root=${root.javaClass.simpleName} ")
                            append("rootPaddingTop=${root.paddingTop} ")
                            append("insetTag=${root.getTag(R.id.fragment_holder)} ")
                            append("navTag=${root.getTag(R.id.main)} ")
                            append("highestText=\"${topmost.text}\" ")
                            append("in ${topmost.where} ")
                            append("rootY=$rootY holderY=$holderY decorY=$decorY ")
                            append("rootAttached=${root.isAttachedToWindow}")
                            append(topmost.chain)
                        }
                    }
                }
            }
        }
        assertTrue(
            "screens whose title is drawn under the status bar:\n" + failures.joinToString("\n"),
            failures.isEmpty()
        )
    }

    private class TopText(
        val top: Int,
        val text: String,
        val where: String,
        val chain: String
    )

    /** The highest text-bearing view the screen draws, in window coordinates. */
    private fun topmostText(root: View): TopText? {
        var best: TopText? = null
        val location = IntArray(2)

        fun visit(view: View) {
            if (view.visibility != View.VISIBLE) return
            if (view is TextView && !view.text.isNullOrBlank()) {
                view.getLocationInWindow(location)
                val top = location[1]
                val current = best
                if (current == null || top < current.top) {
                    best = TopText(
                        top,
                        view.text.toString().take(24),
                        "${view.id.let { if (it == View.NO_ID) "no-id" else resourcesName(it) }}" +
                            " in ${view.javaClass.simpleName}",
                        chainOf(view)
                    )
                }
            }
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) visit(view.getChildAt(i))
            }
        }

        visit(root)
        return best
    }

    /**
     * Every ancestor from the text up to the window, with the numbers that decide where it lands:
     * window y, its top inside its parent, translation, top padding, alpha and whether it is
     * attached. A title at 0px with a padded root can only be explained by one of these.
     */
    private fun chainOf(view: View): String {
        // One line on purpose: a multi-line assertion message can be cut out of a CI log,
        // and this is the line that decides the fix.
        val out = StringBuilder(" chain: ")
        val loc = IntArray(2)
        var current: View? = view
        var depth = 0
        while (current != null && depth < 10) {
            val v: View = current
            v.getLocationInWindow(loc)
            val name = if (v.id == View.NO_ID) v.javaClass.simpleName else resourcesName(v.id)
            out.append(name)
            out.append("[y=").append(loc[1])
            out.append(",top=").append(v.top)
            out.append(",ty=").append(v.translationY)
            out.append(",pt=").append(v.paddingTop)
            out.append(",a=").append(v.alpha)
            out.append(",att=").append(v.isAttachedToWindow).append("] ")
            current = v.parent as? View
            depth++
        }
        return out.toString()
    }

    private fun resourcesName(id: Int): String = try {
        context.resources.getResourceEntryName(id)
    } catch (_: Exception) {
        "id/$id"
    }
}
