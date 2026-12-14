package vn.xuanvuong.xvstore

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BehindTest {
    private fun app(code: Long, name: String?) = App(
        id = "a", repo = "o/a", name = "a", pkg = "p.a", versionCode = code, versionName = name, minSdk = null,
        room = "", note = "", desc = "", maker = "", stars = 0, licence = null, archived = false, streams = false,
        version = "v1", date = "2026-12-07", certSha256 = null, art = AppArt(null, null, null, emptyList()),
        apks = emptyList(), releases = emptyList(), forkOf = null, parentStars = 0,
    )

    private fun installed(code: Long, name: String?) = Installed(code, name, emptySet())

    @Test fun perAbiCodesWithTheSameNameAreCurrent() {
        assertFalse(installed(651, "1.19.0").behind(app(652, "1.19.0")))
    }

    @Test fun newerNameIsAnUpdate() {
        assertTrue(installed(640, "1.18.0").behind(app(652, "1.19.0")))
    }

    @Test fun leadingVAndSpacesAreIgnored() {
        assertFalse(installed(1, " v2.0 ").behind(app(2, "2.0")))
    }

    @Test fun missingNamesFallBackToTheCode() {
        assertTrue(installed(1, null).behind(app(2, null)))
        assertTrue(installed(1, "").behind(app(2, "")))
    }

    @Test fun higherInstalledCodeIsNeverBehind() {
        assertFalse(installed(653, "1.19.0").behind(app(652, "1.20.0")))
    }
}
