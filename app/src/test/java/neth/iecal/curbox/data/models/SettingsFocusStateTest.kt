package neth.iecal.curbox.data.models

import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The focus crash from the phone, at the level of the stored value.
 *
 * `activeManualFocusGroupId` is persisted as JSON through Gson, which neither enforces Kotlin's
 * non-null types nor keeps a JSON number's Kotlin type: a stored pair comes back with a null end
 * time when the component was absent, and with a Double when it was present. Readers used to unbox
 * it, so a pair carrying a group id and no end time threw `Number.longValue()` on a null and took
 * the process down from the focus screen. These tests pin both stored forms and the single reader
 * every caller now goes through.
 */
class SettingsFocusStateTest {

    private val gson = Gson()

    @Test
    fun aStoredPairWithNoEndTimeComesBackWithANullComponent() {
        val settings = gson.fromJson(
            """{"activeManualFocusGroupId":{"first":"group-1"}}""",
            Settings::class.java
        )
        assertEquals("group-1", settings.activeManualFocusGroupId.first)
        assertNull(
            "the end time is the component the stored form left out",
            settings.activeManualFocusGroupId.second
        )
    }

    @Test
    fun aPairWithNoEndTimeReadsAsNoSession() {
        val settings = gson.fromJson(
            """{"activeManualFocusGroupId":{"first":"group-1"}}""",
            Settings::class.java
        )
        assertNull(
            "a group id with no end time is not a session, and must not be unboxed",
            settings.activeFocusSession
        )
    }

    @Test
    fun aStoredSessionReadsBackAsAGroupIdAndALong() {
        val settings = gson.fromJson(
            """{"activeManualFocusGroupId":{"first":"group-1","second":1700000000000}}""",
            Settings::class.java
        )
        val session = settings.activeFocusSession ?: error("the stored session was dropped")
        assertEquals("group-1", session.first)
        assertTrue(
            "the end time reads as 1700000000000, not " + session.second,
            session.second == 1700000000000L
        )
    }

    @Test
    fun aSessionWrittenByTheAppSurvivesTheRoundTrip() {
        val written = gson.toJson(Settings(activeManualFocusGroupId = Pair("group-1", 1700000000000L)))
        val session = gson.fromJson(written, Settings::class.java).activeFocusSession
        assertNotNull("the session was lost in the round trip", session)
        assertEquals("group-1", session?.first)
        assertTrue(
            "the end time survives the round trip, not " + session?.second,
            session?.second == 1700000000000L
        )
    }

    @Test
    fun anIdleSettingsObjectReadsAsNoSession() {
        assertNull(Settings().activeFocusSession)
    }
}
