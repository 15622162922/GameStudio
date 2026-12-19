package studio.handheld.sidebar.update

import java.io.ByteArrayInputStream
import java.net.URI
import java.security.cert.Certificate
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** Local responses only. No credentials or network access are required. */
class FixtureConnection(
    uri: URI,
    private val bytes: ByteArray,
    private val redirect: String? = null,
    private val status: Int = if (redirect != null) 302 else 200
) : HttpsURLConnection(uri.toURL()) {
    override fun getResponseCode() = status
    override fun getHeaderField(name: String?) = if (name == "Location") redirect else null
    override fun getInputStream() = ByteArrayInputStream(bytes)
    override fun getCipherSuite() = "test"
    override fun getLocalCertificates(): Array<Certificate>? = null
    override fun getServerCertificates() = emptyArray<Certificate>()
    override fun connect() = Unit
    override fun disconnect() = Unit
    override fun usingProxy() = false
}

class ReleaseTransportTest {
    @Test fun authorizationNeverFollowsAssetRedirects() = runBlocking {
        for (mode in Channel.entries) {
            val calls = mutableListOf<FixtureConnection>()
            val api = GitHubUpdates(mode, "fixture") { uri ->
                FixtureConnection(uri, byteArrayOf(1), if (calls.isEmpty())
                    "https://release-assets.githubusercontent.com/test" else null).also(calls::add)
            }
            val bytes = api.asset(Asset(7, 1)) { it.readBytes() }
            assertEquals(2, calls.size)
            assertEquals("api.github.com", calls[0].url.host)
            assertFalse(calls[0].instanceFollowRedirects)
            assertEquals(if (mode == Channel.PRIVATE) "Bearer fixture" else null,
                calls[0].getRequestProperty("Authorization"))
            assertNull(calls[1].getRequestProperty("Authorization"))
            assertArrayEquals(byteArrayOf(1), bytes)
        }
    }

    @Test fun wrongRepositoryOrMissingAuthorizationStopsTheRequest() = runBlocking {
        for (status in listOf(200, 401, 403, 404, 429)) {
            var count = 0
            val api = GitHubUpdates(Channel.PRIVATE, "fixture") {
                count++
                FixtureConnection(it, """{"id":1}""".toByteArray(), status = status)
            }
            val result = runCatching { api.latest() }
            assertTrue(result.exceptionOrNull() is UpdateProblem)
            assertEquals(1, count)
        }
    }
}
