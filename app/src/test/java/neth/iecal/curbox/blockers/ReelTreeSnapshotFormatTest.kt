package neth.iecal.curbox.blockers

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A capture that never reached the report is what happened on the phone: Facebook failed 48 times and
 * the report said "none captured", because the tree was kept in the accessibility service's memory
 * and the report was built in the app's process. These tests pin the two texts the fix depends on:
 * the record that gets written to the file, and the line the report prints about where it came from.
 */
class ReelTreeSnapshotFormatTest {

    @Test
    fun aCapturedTreeIsInThePublishedRecord() {
        val record = ReelTreeSnapshot.formatTrees(
            listOf(
                ReelTreeSnapshot.Entry(
                    "com.facebook.katana",
                    1_700_000_000_000L,
                    "detector returned null",
                    "  ViewGroup\n    RecyclerView"
                )
            )
        )

        assertTrue(record, record.contains("com.facebook.katana at "))
        assertTrue(record, record.contains("RecyclerView"))
        assertTrue(record, record.contains("detector returned null"))
    }

    @Test
    fun everyKeptTreeForAnAppReachesTheRecord() {
        // Facebook keeps the last few because its first failure on a visit is always the feed. If the
        // record only carried the newest, the reel he played would be missing from the report again.
        val record = ReelTreeSnapshot.formatTrees(
            listOf(
                ReelTreeSnapshot.Entry(
                    "com.facebook.katana",
                    1_700_000_000_000L,
                    "detector returned null",
                    "  RecyclerView id=android:id/list"
                ),
                ReelTreeSnapshot.Entry(
                    "com.facebook.katana",
                    1_700_000_030_000L,
                    "detector returned null",
                    "  FrameLayout id=com.facebook.katana:id/reels_viewer"
                )
            )
        )

        assertTrue(record, record.contains("android:id/list"))
        assertTrue(record, record.contains("reels_viewer"))
    }

    @Test
    fun anEmptyRecordSaysSoRatherThanLookingLikeASmallScreen() {
        val record = ReelTreeSnapshot.formatTrees(emptyList())

        assertTrue(record, record.startsWith("none captured"))
    }

    @Test
    fun theReportSaysWhichProcessWroteTheSnapshotAndHowOldItIs() {
        val text = ReelTreeSnapshot.formatReport(
            Triple("svc", 12L, "com.facebook.katana at 10:00:00:\n  ViewGroup")
        )

        assertTrue(text, text.startsWith("snapshot: svc process, 12s ago"))
        assertTrue(text, text.contains("com.facebook.katana at 10:00:00"))
    }

    @Test
    fun noSnapshotAtAllIsNotTheSameAsACapturedOne() {
        val text = ReelTreeSnapshot.formatReport(null)

        assertTrue(text, text.startsWith("none captured yet"))
    }
}
