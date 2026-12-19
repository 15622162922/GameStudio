package studio.handheld.sidebar.update

import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Isolated AVD only. See docs/updates.md for the two signed next-version fixtures. */
class UpdateExerciseTest {
    @Test fun stagedUpgrade() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(app.cacheDir, "update-exercise")
        val vault = UpdateToken(app)
        assumeTrue(Build.HARDWARE in setOf("ranchu", "goldfish") && root.isDirectory && !vault.configured)
        val apk = File(root, UpdatePolicy.APK).readBytes()
        val privateManifest = File(root, "private.json").readBytes()
        val publicManifest = File(root, "public.json").readBytes()
        val verifier = UpdateVerifier(app)
        val target = verifier.manifest(privateManifest, Channel.PRIVATE)
        assertEquals(target, verifier.manifest(publicManifest, Channel.PUBLIC))
        assertThrows(UpdateProblem::class.java) { verifier.manifest(privateManifest, Channel.PUBLIC) }
        assertThrows(UpdateProblem::class.java) {
            verifier.manifest(privateManifest, Channel.PRIVATE, Release("v0.0.0", Asset(1, 1), Asset(2, target.bytes)))
        }
        var truncated = false
        var slow = false
        var swapped = false
        vault.save("github_pat_" + "fixture_".repeat(4))
        try {
            runBlocking(Dispatchers.Main) {
                val state = UpdateController(app) { channel, token ->
                    assertEquals(channel == Channel.PRIVATE, token != null)
                    val raw = if (channel == Channel.PRIVATE || swapped) privateManifest else publicManifest
                    GitHubUpdates(channel, token) { uri ->
                        val payload = when {
                            uri.path.endsWith("/releases/latest") -> """
                                {"tag_name":"v${target.versionName}","draft":false,"prerelease":false,"assets":[
                                  {"name":"update.json","state":"uploaded","size":${raw.size},"id":1},
                                  {"name":"GameStudio.apk","state":"uploaded","size":${apk.size},"id":2}]}
                            """.toByteArray()
                            uri.path.endsWith("/assets/1") -> raw
                            uri.path.endsWith("/assets/2") -> {
                                if (slow) Thread.sleep(500)
                                if (truncated) apk.copyOf(apk.size / 2) else apk
                            }
                            else -> """{"id":${UpdatePolicy.REPO_ID}}""".toByteArray()
                        }
                        FixtureConnection(uri, payload)
                    }
                }
                suspend fun idle() = withTimeout(20_000) { while (state.busy) delay(20) }
                idle()
                state.select(Channel.PUBLIC)
                swapped = true
                state.check()
                idle()
                assertNull(state.update)
                swapped = false
                state.check()
                idle()
                assertEquals(state.message, target, state.update)
                state.download()
                idle()
                assertTrue(state.message, state.ready)
                state.select(Channel.PRIVATE)
                assertFalse(state.ready)
                state.check()
                idle()
                assertEquals(state.message, target, state.update)
                truncated = true
                state.download()
                idle()
                assertTrue(state.message, state.message.contains("不完整"))
                assertFalse(state.ready)
                truncated = false
                slow = true
                state.download()
                delay(50)
                state.cancel()
                idle()
                assertFalse(state.ready)
                assertFalse(File(app.cacheDir, "updates/download.part").exists())
                slow = false
                state.download()
                idle()
                assertTrue(state.message, state.ready)
                assertTrue(File(app.cacheDir, "updates/ready.json").isFile)
            }
        } finally {
            vault.remove()
        }
    }
}
