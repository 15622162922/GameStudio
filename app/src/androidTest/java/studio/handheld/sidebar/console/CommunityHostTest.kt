package studio.handheld.sidebar.console

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import studio.handheld.sidebar.DeviceAdapter
import studio.handheld.sidebar.plugins.EnginePacks
import studio.handheld.sidebar.plugins.PackageRuntime

/** Run on a fresh, disposable emulator. Does not grant system permissions or start capture. */
class CommunityHostTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Before
    fun emulatorOnly() {
        assumeTrue(android.os.Build.HARDWARE in setOf("ranchu", "goldfish"))
    }

    @Test
    fun baseAppDoesNotRequireOdinOrAnEnginePack() {
        val device = DeviceAdapter.create(context)
        assertFalse(device.supports(DeviceAdapter.Feature.FAN))
        assertFalse(device.supports(DeviceAdapter.Feature.FRAME_GENERATION))
        assertFalse(EnginePacks.get(context).installed(EnginePacks.VISUAL))
    }

    @Test
    fun sampleImportAndInvalidArchivePreserveRegistry() {
        instrumentation.runOnMainSync {
            val runtime = PackageRuntime.get(context)
            runtime.bootstrap()
            val id = "community.quick"
            val sample = requireNotNull(runtime.get(id))
            val previous = sample.enabled
            try {
                context.assets.open("plugins/$id.hplugin").use { runtime.installZip(it, "asset:$id.hplugin") }
                runtime.setEnabled(id, true)
                assertTrue(requireNotNull(runtime.get(id)).enabled)
                val invalid = "not a plugin".byteInputStream()
                assertTrue(runCatching { runtime.installZip(invalid, "invalid-test") }.isFailure)
                val active = requireNotNull(runtime.get(id))
                assertEquals(sample.version, active.version)
                assertTrue(active.enabled)
                runtime.setEnabled(id, false)
                assertFalse(requireNotNull(runtime.get(id)).enabled)
            } finally {
                runtime.setEnabled(id, previous)
            }
        }
    }
}
