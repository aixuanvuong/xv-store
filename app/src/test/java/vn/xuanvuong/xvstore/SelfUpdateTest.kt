package vn.xuanvuong.xvstore

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfUpdateTest {
    private val hour = 60 * 60 * 1000L
    private val now = 100 * hour

    @Test fun launchCheckReusesTheAnswerFor12Hours() {
        assertTrue(SelfUpdate.fresh(now, now - 11 * hour, force = false))
        assertFalse(SelfUpdate.fresh(now, now - 13 * hour, force = false))
    }

    @Test fun settingsCheckOnlyReusesAnAnswerFromTheLast5Minutes() {
        assertTrue(SelfUpdate.fresh(now, now - 4 * 60 * 1000L, force = true))
        assertFalse(SelfUpdate.fresh(now, now - 6 * 60 * 1000L, force = true))
    }

    @Test fun aFutureOrMissingCheckTimeIsNotFresh() {
        assertFalse(SelfUpdate.fresh(now, now + hour, force = false))
        assertFalse(SelfUpdate.fresh(now, 0, force = true))
    }
}
