package studio.handheld.sidebar.console

import android.provider.Settings
import android.media.AudioManager
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.WebViewCompat
import studio.handheld.sidebar.SidebarService
import studio.handheld.sidebar.plugins.*
import org.json.*
import org.junit.*
import org.junit.Assert.*
import java.io.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.*

class Stage2APackageTest {
    private val instrument=InstrumentationRegistry.getInstrumentation()
    private val context get()=instrument.targetContext
    private lateinit var runtime:PackageRuntime
    private fun <T> main(block:()->T):T {
        var value:T?=null;var error:Throwable?=null
        instrument.runOnMainSync{try{value=block()}catch(e:Throwable){error=e}}
        error?.let{throw it}
        @Suppress("UNCHECKED_CAST") return value as T
    }
    private fun until(timeout:Long=10000,condition:()->Boolean) {
        val end=SystemClock.elapsedRealtime()+timeout
        while(SystemClock.elapsedRealtime()<end){if(main(condition))return;SystemClock.sleep(100)}
        assertTrue("condition timed out",main(condition))
    }
    @Before fun prepare() {
        val automation=instrument.getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        if(main{SidebarService.instance==null}) {
            fun shell(cmd:String)=FileInputStream(automation.executeShellCommand(cmd).fileDescriptor).bufferedReader().use{it.readText().trim()}
            val enabled=shell("settings get secure enabled_accessibility_services")
            require(enabled.matches(Regex("[a-zA-Z0-9_./:]+")) && enabled.contains("studio.handheld.sidebar/"))
            val others=enabled.split(':').filterNot{it.startsWith("studio.handheld.sidebar/")}.joinToString(":")
            try { shell("settings put secure enabled_accessibility_services $others");SystemClock.sleep(150) }
            finally { shell("settings put secure enabled_accessibility_services $enabled") }
            until{SidebarService.instance!=null}
        }
        main { runtime=PackageRuntime.get(context);runtime.bootstrap();ScriptRuntime.get(context).probeAndSync() }
    }
    private fun zip(vararg files:Pair<String,ByteArray>):ByteArray {
        val buffer=ByteArrayOutputStream()
        ZipOutputStream(buffer).use{z->files.forEach{(name,bytes)->z.putNextEntry(ZipEntry(name));z.write(bytes);z.closeEntry()}}
        return buffer.toByteArray()
    }
    @Test fun a_importValidationUpdateRollbackAndDisable() {
        main {
            for(path in listOf("../escape","/absolute","a/../../escape")) {
                assertTrue(runCatching{runtime.installZip(zip(path to byteArrayOf(1)).inputStream(),"test")}.isFailure)
            }
            assertTrue(runCatching{runtime.installZip(zip("classes.dex" to byteArrayOf(1)).inputStream(),"test")}.isFailure)
            val original=runtime.get("community.quick")!!
            val update=JSONObject(original.manifest.toString()).put("version","1.0.1-test")
            runtime.installZip(zip("manifest.json" to update.toString().toByteArray()).inputStream(),"test-update")
            assertEquals("1.0.1-test",runtime.get(original.id)!!.version)
            runtime.rollback(original.id)
            assertEquals(original.version,runtime.get(original.id)!!.version)
            assertFalse(runtime.get(original.id)!!.enabled)
            runtime.setEnabled(original.id,true)
            assertEquals(2,runtime.get(original.id)!!.manifest.array("consoleCards").length())
            runtime.setEnabled(original.id,false)
            assertTrue(runCatching{runtime.dispatch(original.id,"bus.getSnapshot",obj("capability" to "official.core/battery"))}.isFailure)
            runtime.setEnabled(original.id,true)
        }
    }
    @Test fun b_sharedHardwareWritesReadbackAndRestoration() {
        val cr=context.contentResolver
        val brightness=Settings.System.getInt(cr,Settings.System.SCREEN_BRIGHTNESS)
        val mode=Settings.System.getInt(cr,Settings.System.SCREEN_BRIGHTNESS_MODE)
        val audio=context.getSystemService(AudioManager::class.java)
        val volume=audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        try { main {
            runtime.setEnabled("community.quick",true)
            runtime.executeControl("community.quick","quiet")
            assertEquals(89,Settings.System.getInt(cr,Settings.System.SCREEN_BRIGHTNESS))
            assertEquals(35,runtime.snapshot("official.core/brightness").getInt("value"))
            assertEquals("35",UiStore.get(context).text("brightness"))
            assertEquals("ready",runtime.snapshot("official.core/battery").getString("availability"))
            assertTrue(runCatching{runtime.invoke("community.quick","official.core/brightness","set",obj("value" to -1))}.isFailure)
        }} finally {main{Settings.System.putInt(cr,Settings.System.SCREEN_BRIGHTNESS,brightness);Settings.System.putInt(cr,Settings.System.SCREEN_BRIGHTNESS_MODE,mode);audio.setStreamVolume(AudioManager.STREAM_MUSIC,volume,0);runtime.refreshHardware()}}
    }
    @Test fun c_l1IsolatePublishesAndHandlesRealMediaState() {
        main{runtime.setEnabled("community.media",true);ScriptRuntime.get(context).sync()}
        until(15000){runtime.snapshot("community.media/status").opt("value") is JSONObject}
        val snap=main{runtime.snapshot("community.media/status").getJSONObject("value")}
        assertTrue(snap.getString("availability") in listOf("permissionRequired","noSession","ready"))
        val latch=CountDownLatch(1);var reply:Any?=null;var error:Exception?=null
        main{runtime.dispatchAsync("official.core","bus.invoke",obj("capability" to "community.media/status","operation" to "refresh","arguments" to JSONObject())){v,e->reply=v;error=e;latch.countDown()}}
        assertTrue(latch.await(8,TimeUnit.SECONDS));assertNull(error);assertEquals(snap.getString("availability"),(reply as JSONObject).getString("availability"))
    }
    @Test fun d_webSidebarSharesBusWarmReopensAndRendererFailureFallsBack() {
        until{SidebarService.instance!=null}
        lateinit var host:ConsoleOverlayHost
        lateinit var surface:WebPluginSurface
        val brightness=Settings.System.getInt(context.contentResolver,Settings.System.SCREEN_BRIGHTNESS)
        try {
            main{context.assets.open("plugins/community.lightgrid.hplugin").use{runtime.installZip(it,"asset:community.lightgrid.hplugin")};runtime.setEnabled("community.lightgrid",true);runtime.bindSlot("community.lightgrid/sidebar");host=ConsoleOverlayHost(SidebarService.instance!!);host.toggle()}
            until{host.isOpen()}
            main{val f=ConsoleOverlayHost::class.java.getDeclaredField("webSurface");f.isAccessible=true;surface=f.get(host) as WebPluginSurface}
            until{surface.ready}
            SystemClock.sleep(700)
            val initial=main{runtime.snapshot("official.core/brightness").getInt("value")}
            instrument.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_DPAD_RIGHT)
            until{runtime.snapshot("official.core/brightness").optInt("value")==((initial+5).coerceAtMost(100))}
            main{surface.web.evaluateJavascript("OdinBus.invoke('official.core/brightness','set',{value:44}).then(()=>window.testDone=true)",null)}
            until{runtime.snapshot("official.core/brightness").optInt("value")==44}
            main{assertEquals("44",UiStore.get(context).text("brightness"));host.closeNow();assertFalse(host.isOpen());host.toggle()}
            until{host.isOpen() && surface.ready}
            SystemClock.sleep(700)
            main{assertNotNull(WebViewCompat.getWebViewRenderProcess(surface.web));assertTrue(WebViewCompat.getWebViewRenderProcess(surface.web)!!.terminate())}
            until{runtime.slot=="official.core/official.sidebar" && host.isOpen()}
            main{host.closeNow()}
        }finally{main{runCatching{host.closeNow()};runtime.restoreSidebar();Settings.System.putInt(context.contentResolver,Settings.System.SCREEN_BRIGHTNESS,brightness);runtime.refreshHardware()}}
    }
    @Test fun e_appBridgePermissionStateAndTargetBoundary() {
        main {
            runtime.setEnabled("community.launcher",true);runtime.setEnabled("community.media",true)
            val media=runtime.dispatch("community.media","app.media.snapshot",JSONObject()) as JSONObject
            assertTrue(media.getString("availability") in listOf("permissionRequired","noSession","ready"))
            assertTrue(runCatching{runtime.dispatch("community.launcher","app.queryInstalled",obj("package" to "com.android.settings"))}.isFailure)
            assertTrue(runCatching{runtime.dispatch("community.quick","app.media.snapshot",JSONObject())}.isFailure)
            val actual=runtime.dispatch("community.launcher","app.queryInstalled",obj("package" to "com.limelight.unofficialA")) as JSONObject
            assertTrue(actual.getString("status") in listOf("installed","unknown"))
        }
    }
}
