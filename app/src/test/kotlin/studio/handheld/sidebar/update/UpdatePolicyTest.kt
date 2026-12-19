package studio.handheld.sidebar.update

import java.io.ByteArrayOutputStream
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.util.Base64
import org.junit.Assert.*
import org.junit.Test

class UpdatePolicyTest {
    @Test fun publicIsAlwaysAnonymousAndPrivateRequiresAuthorization() {
        assertNull(Channel.PUBLIC.authorization("should-not-be-sent"))
        assertNull(Channel.PUBLIC.authorization(null))
        assertThrows(UpdateProblem::class.java) { Channel.PRIVATE.authorization("") }
        assertEquals("Bearer sample", Channel.PRIVATE.authorization("sample"))
    }

    @Test fun automaticChecksAreOptOutThrottledAndClockSafe() {
        val day = 86_400_000L
        assertTrue(UpdatePolicy.due(true, true, day, 0))
        assertTrue(UpdatePolicy.due(true, true, day * 2, day))
        assertFalse(UpdatePolicy.due(true, true, day * 2 - 1, day))
        assertFalse(UpdatePolicy.due(false, true, day * 2, day))
        assertFalse(UpdatePolicy.due(true, false, day * 2, day))
        assertTrue(UpdatePolicy.due(true, true, 1, day))
    }

    @Test fun skippedAndOlderVersionsDoNotAdvertiseUpdates() {
        assertFalse(UpdatePolicy.showBadge(89999, 90000, 0))
        assertFalse(UpdatePolicy.showBadge(90000, 90000, 0))
        assertFalse(UpdatePolicy.showBadge(90001, 90000, 90001))
        assertTrue(UpdatePolicy.showBadge(90002, 90000, 90001))
    }

    @Test fun redirectsAreRestrictedToAnonymousAssetHosts() {
        val host = "release-assets.githubusercontent.com"
        assertEquals(host, UpdatePolicy.downloadTarget("https://$host/path?name=1").host)
        listOf("http://$host/file","https://$host.example.org/path", "https://$host:8443/path",
            "https://other@$host/path", "https://github.com/path", "https://api.github.com/path",
            "file:///private", "//other.example.com/files").forEach {
            assertThrows(UpdateProblem::class.java) { UpdatePolicy.downloadTarget(it) }
        }
    }

    @Test fun signedPayloadRequiresTheInstalledKeyAndOriginalBytes() {
        val generator = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }
        val pair = generator.generateKeyPair()
        val bytes = "test manifest".toByteArray()
        val signature = Signature.getInstance("SHA256withRSA").run {
            initSign(pair.private)
            update(bytes)
            Base64.getEncoder().encodeToString(sign())
        }
        val payload = Base64.getEncoder().encodeToString(bytes)
        assertArrayEquals(bytes, UpdatePolicy.verifyPayload(payload, signature, pair.public))
        assertThrows(UpdateProblem::class.java) {
            UpdatePolicy.verifyPayload("YQ==", signature, pair.public)
        }
        assertThrows(UpdateProblem::class.java) {
            UpdatePolicy.verifyPayload(payload, signature, generator.generateKeyPair().public)
        }
    }

    @Test fun byteCountAndHashAreBothMandatory() {
        val bytes = ByteArray(140000) { it.toByte() }
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val out = ByteArrayOutputStream()
        val steps = mutableListOf<Int>()
        UpdatePolicy.copyChecked(bytes.inputStream(), out, bytes.size.toLong(), hash) { steps.add(it) }
        assertArrayEquals(bytes, out.toByteArray())
        assertEquals(100, steps.last())
        assertTrue(steps.zipWithNext().all { it.first < it.second })
        listOf(0L, bytes.size - 1L, bytes.size + 1L, UpdatePolicy.MAX_APK + 1).forEach {
            assertThrows(UpdateProblem::class.java) {
                UpdatePolicy.copyChecked(bytes.inputStream(), null, it, hash)
            }
        }
        assertThrows(UpdateProblem::class.java) {
            UpdatePolicy.copyChecked(bytes.inputStream(), null, bytes.size.toLong(), "0".repeat(64))
        }
    }
}
