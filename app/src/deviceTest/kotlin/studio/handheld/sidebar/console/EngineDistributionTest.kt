package studio.handheld.sidebar.console

import android.app.UiAutomation
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import studio.handheld.sidebar.EngineLoader
import studio.handheld.sidebar.FrameCompute
import studio.handheld.sidebar.FrameSession
import studio.handheld.sidebar.plugins.*
import java.io.ByteArrayOutputStream
import java.util.zip.ZipOutputStream
import java.util.zip.ZipEntry

/** Run on a base installation, using the same files as the system document picker. */
class EngineDistributionTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val ctx get()=inst.targetContext
    private lateinit var r:PackageRuntime
    private fun <T> main(block:()->T):T {
        var result:Result<T>?=null
        inst.runOnMainSync{result=runCatching(block)}
        return result!!.getOrThrow()
    }
    private fun availability(cap:String)=main { r.snapshot(cap).getString("availability") }
    private fun call(cap:String,op:String):Exception?=main {
        var called=false
        var failure:Exception?=null
        r.dispatchAsync("official.core","bus.invoke",obj("capability" to cap,"operation" to op,
            "arguments" to obj("backend" to "WFG","multiplier" to 2))){_,e-> called=true;failure=e }
        assertTrue(called)
        failure
    }
    private fun log(message:String) {
        Log.w("EngineDistribution",message)
        inst.sendStatus(2,android.os.Bundle().apply { putString("stream",message+"\n") })
    }
    @Test fun pageContributionsAreAtomic(){
        val core=PluginPackage(obj("pluginId" to "official.core"),null,true)
        val manifest=obj("pluginId" to "demo.profile","consolePages" to org.json.JSONArray().put(
            obj("id" to "page","items" to org.json.JSONArray().put("quick"),"title" to "快捷","after" to "monitor")))
        val plugin=PluginPackage(manifest,null,true)
        PageRegistry.validate(manifest,listOf("quick"))
        assertTrue(runCatching{PageRegistry.validate(manifest,listOf("other"))}.isFailure)
        val before=PageRegistry.pages(listOf(core),false)
        assertEquals(before,PageRegistry.pages(listOf(core,plugin.copy(enabled=false)),false))
        assertEquals("demo.profile/page",PageRegistry.pages(listOf(core,plugin),false)[3].key)
        assertEquals(5,PageRegistry.pages(listOf(core,plugin),true).size)
    }
    // Run only on a disposable base install. Never replace a user-installed pack.
    @Test fun verifyPacks() {
        val automation=inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val id=EnginePacks.VISUAL
        r=main {PackageRuntime.get(ctx).also {it.bootstrap()}}
        org.junit.Assume.assumeTrue(main {r.get(id)==null && !FrameSession.enabled && !r.engines.hasLegacy()})
        assertEquals("notInstalled",availability("official.core/upscale"))
        assertNotNull(call("official.framegen/framegen","start"))
        val bad=ByteArrayOutputStream()
        ZipOutputStream(bad).use { it.putNextEntry(ZipEntry("manifest.json"));it.write("{}".toByteArray()) }
        assertTrue(runCatching {r.engines.install(id,bad.toByteArray().inputStream())}.isFailure)
        assertFalse(r.engines.installed(id))
        val prior=main {r.consolePages.size to r.sidebarPages.size}
        val fd=automation.executeShellCommand("cat /sdcard/Download/OdinConsole-080/$id.hplugin")
        ParcelFileDescriptor.AutoCloseInputStream(fd).use{r.engines.install(id,it)}
        try {
            main {
                r.registerEngine(id)
                assertFalse(r.get(id)!!.enabled)
                assertEquals(prior,r.consolePages.size to r.sidebarPages.size)
                r.setEnabled(id,true)
                assertEquals(prior.first+1,r.consolePages.size)
                assertEquals(prior.second+1,r.sidebarPages.size)
            }
            for(key in listOf("framegen","npu","upscale")){
                assertEquals("ready",availability("$id/$key"))
                assertEquals("ready",availability("official.core/$key"))
            }
            assertNull(call("official.framegen/framegen","configure"))
            assertNull(call("official.npu/npu","inspect"))
            r.engines.checkedDirectory(id)
            main {r.setEnabled(id,false)}
            assertEquals("disabled",availability("official.core/npu"))
            assertNotNull(call("$id/framegen","start"))
            assertFalse(FrameSession.enabled)
            assertEquals(prior,main {r.consolePages.size to r.sidebarPages.size})
        } finally {
            val until=SystemClock.uptimeMillis()+18000
            while(FrameCompute.isBusy() && SystemClock.uptimeMillis()<until)SystemClock.sleep(100)
            main {r.get(id)?.let{r.setEnabled(id,false);r.removeEngine(id)}}
        }
    }
}
