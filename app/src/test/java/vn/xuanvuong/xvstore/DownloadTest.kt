package vn.xuanvuong.xvstore

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadTest {
    @Test fun spaceCoversTheFileAndTheInstallCopy() {
        assertEquals(220_000_000L, spaceNeeded(100_000_000, 0))
    }

    @Test fun spaceCountsWhatIsAlreadyDownloaded() {
        assertEquals(160_000_000L, spaceNeeded(100_000_000, 60_000_000))
        assertEquals(120_000_000L, spaceNeeded(100_000_000, 100_000_000))
        assertEquals(120_000_000L, spaceNeeded(100_000_000, 150_000_000))
    }

    @Test fun secondsLeftRoundsUp() {
        assertEquals(10L, Job.Downloading(500, 1500, 100).secondsLeft)
        assertEquals(1L, Job.Downloading(1499, 1500, 100).secondsLeft)
    }

    @Test fun noTimeLeftWithoutASpeedOrWhenDone() {
        assertNull(Job.Downloading(500, 1500).secondsLeft)
        assertNull(Job.Downloading(1500, 1500, 100).secondsLeft)
    }

    private val gh = "https://github.com/o/a/releases/download/v1/a.apk"
    private val mirrors = listOf("https://m1.example/", "https://m2.example", "http://plain.example/")

    @Test fun offUsesOnlyGitHub() {
        assertEquals(listOf(gh), downloadSources(gh, "abc", 0, mirrors, false))
    }

    @Test fun autoTriesGitHubFirstThenHttpsMirrors() {
        assertEquals(listOf(gh, "https://m1.example/$gh", "https://m2.example/$gh"), downloadSources(gh, "abc", 1, mirrors, false))
    }

    @Test fun alwaysOrAWorkingMirrorGoesFirst() {
        val expected = listOf("https://m1.example/$gh", "https://m2.example/$gh", gh)
        assertEquals(expected, downloadSources(gh, "abc", 2, mirrors, false))
        assertEquals(expected, downloadSources(gh, "abc", 1, mirrors, true))
    }

    @Test fun noMirrorWithoutAHashOrOffGitHub() {
        assertEquals(listOf(gh), downloadSources(gh, null, 2, mirrors, false))
        assertEquals(listOf("https://example.com/a.apk"), downloadSources("https://example.com/a.apk", "abc", 2, mirrors, false))
    }
}
