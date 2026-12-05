package neth.iecal.curbox.hardcoded

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SupportedReelAppsTest {

    @Test
    fun packagesAreUnique() {
        val packages = SupportedReelApps.apps.map { it.packageName }
        assertEquals(packages.size, packages.toSet().size)
    }

    @Test
    fun everyDetectorHasAScript() {
        SupportedReelApps.apps.forEach { app ->
            app.reel?.let { assertTrue(app.packageName, it.scriptSource.isNotBlank()) }
        }
    }

    @Test
    fun confirmedVariantsAreRegistered() {
        listOf(
            "com.facebook.lite",
            "com.facebook.katana",
            "com.ss.android.ugc.trill",
            "com.zhiliaoapp.musically.go",
            "app.rvx.android.youtube",
            "com.snapchat.android"
        ).forEach { assertNotNull(it, SupportedReelApps.reelData[it]) }
    }

    @Test
    fun templatedScriptsUseTheirOwnPackage() {
        val trill = SupportedReelApps.reelData.getValue("com.ss.android.ugc.trill").scriptSource
        assertTrue(trill.contains("com.ss.android.ugc.trill:id/view_pager_layout_wrapper"))
        assertFalse(trill.contains("com.zhiliaoapp.musically:id"))
    }

    @Test
    fun onboardingPackagesComeFromTheRegistry() {
        assertEquals("com.facebook.katana", SupportedReelApps.onboardingPackages["Facebook"])
        assertEquals("com.reddit.frontpage", SupportedReelApps.onboardingPackages["Reddit"])
        assertNull(SupportedReelApps.reelData["com.reddit.frontpage"])
    }

    @Test
    fun pickerListsEveryDetectorPackage() {
        assertEquals(SupportedReelApps.reelData.keys.sorted(), SupportedReelApps.pickerPackages)
    }

    @Test
    fun facebookScriptIsOnlyAFastPath() {
        // Recognition comes from the behaviour engine. The script holds one known label and nothing else.
        val script = SupportedReelApps.reelData.getValue("com.facebook.katana").scriptSource
        assertFalse(script.contains("selected=true"))
        assertTrue(SupportedReelApps.reelData.containsKey("com.facebook.lite"))
    }
}
