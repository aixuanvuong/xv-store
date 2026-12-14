package io.github.wingedpanther.openshelf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.nio.file.Files

class GoBackTest {
    private val tags = listOf("v1.5.0", "v1.4.2", "1.4.1")

    @Test fun matchingReleaseBeatsStaleStoredTag() {
        assertEquals("v1.5.0", previousTag("v1.4.2", "1.5.0", tags))
    }

    @Test fun storedTagUsedWhenNothingMatches() {
        assertEquals("v1.4.2", previousTag("v1.4.2", "9.9", tags))
        assertEquals("v1.4.2", previousTag("v1.4.2", null, tags))
    }

    @Test fun fallsBackToMatchingReleaseWithOrWithoutV() {
        assertEquals("v1.5.0", previousTag(null, "1.5.0", tags))
        assertEquals("v1.5.0", previousTag(null, "v1.5.0", tags))
        assertEquals("1.4.1", previousTag(null, "1.4.1", tags))
        assertEquals("1.4.1", previousTag(null, "v1.4.1", tags))
    }

    @Test fun noMatchOrNothingInstalledGivesNull() {
        assertNull(previousTag(null, "9.9", tags))
        assertNull(previousTag(null, null, tags))
    }

    @Test fun forwardUpdateKeepsTheReplacedTag() {
        assertEquals("v1.4.2", nextPrevious("1.4.2", "v1.4.2", "v1.5.0"))
        assertEquals("v1.5.0", nextPrevious("1.5.0", "v1.5.0", "v1.6.0"))
    }

    @Test fun goingBackOrReinstallingClears() {
        assertNull(nextPrevious("1.5.0", "v1.4.2", "v1.4.2"))
        assertNull(nextPrevious("1.5.0", "v1.4.2", "v1.5.0"))
    }

    @Test fun freshInstallGivesNull() {
        assertNull(nextPrevious(null, null, "v1.4.2"))
        assertNull(nextPrevious(null, "v1.3", "v1.4.2"))
    }

    @Test fun offeredWhenInstalledIsNewer() {
        assertEquals("v1.4.2", goBackTo("v1.4.2", "1.5.0"))
        assertEquals("1.4.2", goBackTo("1.4.2", "v1.5.0"))
    }

    @Test fun notOfferedWhenEqualOrOlder() {
        assertNull(goBackTo("v1.4.2", "1.4.2"))
        assertNull(goBackTo("v1.5.0", "1.4.2"))
    }

    @Test fun notOfferedWithUnknowns() {
        assertNull(goBackTo(null, "1.5.0"))
        assertNull(goBackTo("v1.4.2", null))
    }

    @Test fun downgradeOnlyWhenInstalledIsStrictlyNewer() {
        assertEquals(true, isDowngrade("1.5.0", "v1.4.2"))
        assertEquals(true, isDowngrade("v1.5.0", "1.4.2"))
        assertEquals(false, isDowngrade("1.5.0", "v1.5.0"))
        assertEquals(false, isDowngrade("v1.5.0", "1.5.0"))
        assertEquals(false, isDowngrade("1.4.2", "v1.5.0"))
    }

    @Test fun unknownInstalledVersionIsNeverADowngrade() {
        assertEquals(false, isDowngrade(null, "v1.4.2"))
    }

    @Test fun uninstallOnlyForSameAppWithLowerVersionCode() {
        assertEquals(GoBackPlan.UNINSTALL_FIRST, goBackPlan("a.b", "a.b", 41, 42))
    }

    @Test fun sameOrHigherVersionCodeIsNotUninstalled() {
        assertEquals(GoBackPlan.INSTALL_DIRECT, goBackPlan("a.b", "a.b", 42, 42))
        assertEquals(GoBackPlan.INSTALL_DIRECT, goBackPlan("a.b", "a.b", 43, 42))
        assertEquals(GoBackPlan.INSTALL_DIRECT, goBackPlan("a.b", "a.b", 41, null))
    }

    @Test fun differentPackageIsRefused() {
        assertEquals(GoBackPlan.WRONG_APP, goBackPlan("a.b", "c.d", 41, 42))
        assertEquals(GoBackPlan.WRONG_APP, goBackPlan("a.b", "c.d", 43, 42))
        assertEquals(GoBackPlan.WRONG_APP, goBackPlan("a.b", null, 41, 42))
    }

    @Test fun goBackFileOnlyFromTheApkCache() {
        val root = Files.createTempDirectory("goback").toFile()
        try {
            val cache = File(root, "apks").apply { mkdirs() }
            val apk = File(cache, "a-v1.apk").apply { writeText("x") }
            val outside = File(root, "a-v1.apk").apply { writeText("x") }
            assertEquals(apk, goBackFile(apk.path, cache))
            assertNull(goBackFile(File(cache, "gone.apk").path, cache))
            assertNull(goBackFile(outside.path, cache))
            assertNull(goBackFile(File(cache, "../a-v1.apk").path, cache))
            assertNull(goBackFile(cache.path, cache))
            assertNull(goBackFile(null, cache))
        } finally {
            root.deleteRecursively()
        }
    }
}
