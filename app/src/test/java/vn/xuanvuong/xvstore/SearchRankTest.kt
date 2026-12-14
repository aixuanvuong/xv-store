package vn.xuanvuong.xvstore

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchRankTest {
    private fun app(repo: String, stars: Int, abis: List<String> = listOf("any"), minSdk: Int? = null, forkOf: String? = null, basedOn: String? = null) = App(
        id = repo, repo = repo, name = repo, pkg = "p.$repo", versionCode = 1, versionName = "1", minSdk = minSdk,
        room = "", note = "", desc = "", maker = "", stars = stars, licence = null, archived = false, streams = false,
        version = "v1", date = "2026-12-01", certSha256 = null, art = AppArt(null, null, null, emptyList()),
        apks = abis.map { Apk("$it.apk", it, "https://example.com/$it.apk", 1, null) }, releases = emptyList(),
        forkOf = forkOf, parentStars = 0, basedOn = basedOn,
    )

    private val x86 = listOf("x86_64", "arm64-v8a", "x86")

    @Test fun thirtyTwoBitArmOnlyDoesNotFitAnX86Tv() {
        assertFalse(fits(app("a/arm", 1, listOf("armeabi-v7a")), 30, x86))
        assertTrue(fits(app("a/both", 1, listOf("armeabi-v7a", "arm64-v8a")), 30, x86))
        assertTrue(fits(app("a/any", 1, listOf("any")), 30, x86))
    }

    @Test fun tooNewForTheTvDoesNotFit() {
        assertFalse(fits(app("a/new", 1, minSdk = 34), 30, x86))
    }

    @Test fun appsThatFitComeFirstEvenWithANameMatch() {
        val armOnly = app("a/arm", 500, listOf("armeabi-v7a"))
        val ok = app("a/ok", 5)
        val ranked = rankResults(listOf(armOnly to true, ok to false)) { fits(it, 30, x86) }
        assertEquals(listOf("a/ok", "a/arm"), ranked.map { it.first.repo })
    }

    @Test fun theOriginalBeatsARepackThatMatchesByName() {
        val original = app("reisxd/TizenTubeCobalt", 3756)
        val repack = app("JackieDo/Cobalt-Tube", 25, basedOn = "reisxd/TizenTubeCobalt")
        val fork = app("someone/TizenTubeCobalt", 9000, forkOf = "reisxd/TizenTubeCobalt")
        val ranked = rankResults(listOf(repack to true, fork to true, original to false)) { true }
        assertEquals("reisxd/TizenTubeCobalt", ranked.first().first.repo)
    }

    @Test fun aRepackWhoseOriginalIsMissingKeepsItsPlace() {
        val repack = app("JackieDo/Cobalt-Tube", 25, basedOn = "reisxd/TizenTubeCobalt")
        val other = app("o/other", 10)
        val ranked = rankResults(listOf(other to false, repack to true)) { true }
        assertEquals(listOf("JackieDo/Cobalt-Tube", "o/other"), ranked.map { it.first.repo })
    }
}
