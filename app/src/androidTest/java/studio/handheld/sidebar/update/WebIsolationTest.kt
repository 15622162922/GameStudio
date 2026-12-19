package studio.handheld.sidebar.update

import android.os.Build
import android.view.ViewGroup
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import studio.handheld.sidebar.plugins.PackageRuntime
import studio.handheld.sidebar.plugins.WebPluginSurface

class WebIsolationTest {
    @get:Rule val ui = createAndroidComposeRule<UpdateActivity>()

    @Test fun hostNetworkingDoesNotOpenPluginNetworking() {
        assumeTrue(Build.HARDWARE in setOf("ranchu", "goldfish"))
        val id = "community.launcher"
        val runtime = ui.runOnIdle { PackageRuntime.get(ui.activity).apply { bootstrap() } }
        val original = ui.runOnIdle { requireNotNull(runtime.get(id)).enabled }
        var failure: String? = null
        var surface: WebPluginSurface? = null
        try {
            ui.runOnIdle {
                runtime.setEnabled(id, true)
                val local = WebPluginSurface(ui.activity, id, "ui/index.html", {}, { failure = it })
                surface = local
                ui.activity.addContentView(local.view, ViewGroup.LayoutParams(720, 480))
                assertTrue(local.web.settings.blockNetworkLoads)
                assertFalse(local.web.settings.allowFileAccess)
                assertFalse(local.web.settings.allowContentAccess)
            }
            ui.waitUntil(10_000) { surface?.ready == true || failure != null }
            ui.runOnIdle {
                assertNull(failure)
                assertTrue(surface?.ready == true)
            }
        } finally {
            ui.runOnIdle {
                surface?.dispose()
                runtime.setEnabled(id, original)
            }
        }
    }
}
