package io.github.wingedpanther.openshelf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONObject
import java.nio.file.Files

class GitHubCacheTest {
    @Test fun savedNotesComeBackAfterARestart() {
        GitHub.use(Files.createTempDirectory("releases").toFile())
        val info = ReleaseInfo("v2.1", "Fixes \"quotes\" and\nnew lines", listOf(Apk("a-arm64.apk", "arm64-v8a", "https://example.com/a.apk", 1234)), "2026-11-20")
        GitHub.keep("o/a@v2.1", info)
        assertEquals(info, GitHub.load("o/a@v2.1"))
        assertNull(GitHub.load("o/a@v2.2"))
    }

    @Test fun releaseFilesKeepGitHubsHash() {
        val hash = "ab".repeat(32)
        val release = JSONObject("""{"tag_name":"v3","published_at":"2026-12-01T00:00:00Z","body":"","assets":[
            {"name":"app-tv.apk","browser_download_url":"https://github.com/o/a/releases/download/v3/app-tv.apk","size":10,"digest":"sha256:$hash"},
            {"name":"other-tv.apk","browser_download_url":"https://github.com/o/a/releases/download/v3/other-tv.apk","size":11}]}""")
        val apks = GitHub.info(release, "v3").apks
        assertEquals(hash, apks.first { it.name == "app-tv.apk" }.sha256)
        assertNull(apks.first { it.name == "other-tv.apk" }.sha256)
    }

    @Test fun savedReleasesKeepTheHash() {
        GitHub.use(Files.createTempDirectory("releases").toFile())
        val info = ReleaseInfo("v3", "", listOf(Apk("a.apk", "any", "https://example.com/a.apk", 10, "cd".repeat(32)), Apk("b.apk", "any", "https://example.com/b.apk", 11)), "2026-12-01")
        GitHub.keep("o/a@v3", info)
        assertEquals(info, GitHub.load("o/a@v3"))
    }

    @Test fun linkedAppCacheKeepsTheHash() {
        val apk = Apk("a.apk", "armeabi-v7a", "https://example.com/a.apk", 10, "ef".repeat(32))
        assertEquals(apk, apkFrom(JSONObject(apk.toJson().toString())))
        val bare = apk.copy(sha256 = null)
        assertEquals(bare, apkFrom(JSONObject(bare.toJson().toString())))
    }

    @Test fun apiCallsStopWhileTheLimitIsUsedUp() {
        GitHub.limitedUntil = System.currentTimeMillis() + 60_000
        try {
            val thrown = runCatching { fetchText("${GitHub.API}repos/o/a/releases/latest") }.exceptionOrNull()
            assertTrue(thrown is RateLimited)
        } finally {
            GitHub.limitedUntil = 0L
        }
    }
}
