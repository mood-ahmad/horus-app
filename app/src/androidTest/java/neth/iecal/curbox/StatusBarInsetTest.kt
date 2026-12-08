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
import org.junit.Assert.assertNotNull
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
        for (id in screens) {
            launch(id).use { scenario ->
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                scenario.onActivity { activity ->
                    val insets = ViewCompat.getRootWindowInsets(activity.window.decorView)
                    assertNotNull("$id: the window reports no insets at all", insets)
                    val statusTop =
                        insets!!.getInsets(WindowInsetsCompat.Type.systemBars()).top
                    assertTrue(
                        "$id: this device reports a status bar of 0px, so the check would pass " +
                            "vacuously and catch nothing",
                        statusTop > 0
                    )

                    val holder = activity.findViewById<ViewGroup>(R.id.fragment_holder)
                    assertTrue("$id: no screen was attached to the holder", holder.childCount > 0)
                    val titleTop = topmostText(holder.getChildAt(0))
                    assertNotNull("$id: the screen drew no text at all", titleTop)
                    assertTrue(
                        "$id: the top title row starts at ${titleTop}px, which is above the " +
                            "bottom of the status bar at ${statusTop}px",
                        titleTop!! >= statusTop
                    )
                }
            }
        }
    }

    /** The top edge, in window coordinates, of the highest text-bearing view the screen draws. */
    private fun topmostText(root: View): Int? {
        var best: Int? = null
        val location = IntArray(2)

        fun visit(view: View) {
            if (view.visibility != View.VISIBLE) return
            if (view is TextView && !view.text.isNullOrBlank()) {
                view.getLocationInWindow(location)
                val top = location[1]
                if (best == null || top < best!!) best = top
            }
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) visit(view.getChildAt(i))
            }
        }

        visit(root)
        return best
    }
}
