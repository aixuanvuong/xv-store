package vn.xuanvuong.xvstore

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

class HashCheckTest {
    @get:Rule val tmp = TemporaryFolder()

    private val abc = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    private val empty = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"

    private fun file(bytes: ByteArray) = tmp.newFile().apply { writeBytes(bytes) }

    @Test fun matchingHashMatches() {
        assertEquals(HashCheck.MATCHES, hashCheck(abc, file("abc".toByteArray())))
    }

    @Test fun oneChangedByteDiffers() {
        assertEquals(HashCheck.DIFFERS, hashCheck(abc, file("abd".toByteArray())))
    }

    @Test fun nothingListedIsNotListedAndTheFileIsNeverRead() {
        val missing = File(tmp.root, "missing.apk")
        assertEquals(HashCheck.NOT_LISTED, hashCheck(null, missing))
        assertEquals(HashCheck.NOT_LISTED, hashCheck("", missing))
        assertEquals(HashCheck.NOT_LISTED, hashCheck("  ", missing))
    }

    @Test fun caseIsIgnored() {
        assertEquals(HashCheck.MATCHES, hashCheck(abc.uppercase(), file("abc".toByteArray())))
    }

    @Test fun emptyFileMatchesItsHash() {
        assertEquals(HashCheck.MATCHES, hashCheck(empty, file(ByteArray(0))))
    }

    @Test fun fileLargerThanTheBufferMatches() {
        val bytes = ByteArray(200 * 1024) { (it * 31).toByte() }
        val expected = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        assertEquals(HashCheck.MATCHES, hashCheck(expected, file(bytes)))
    }

    @Test fun githubDigestGivesTheHex() {
        assertEquals(abc, githubSha256(JSONObject().put("digest", "sha256:$abc")))
    }

    @Test fun githubDigestThatIsMissingOrNotUsableGivesNull() {
        assertNull(githubSha256(JSONObject()))
        assertNull(githubSha256(JSONObject().put("digest", JSONObject.NULL)))
        assertNull(githubSha256(JSONObject().put("digest", "sha512:$abc")))
        assertNull(githubSha256(JSONObject().put("digest", "sha256:ba7816bf")))
    }
}
