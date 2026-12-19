package studio.handheld.sidebar.console

import android.app.UiAutomation
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import org.json.*
import org.junit.*
import org.junit.Assert.*
import studio.handheld.sidebar.SidebarService
import studio.handheld.sidebar.plugins.*
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class Stage2BR2WebTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val ctx get()=inst.targetContext
    private fun <T> main(block:()->T):T {var value:T?=null;var failure:Throwable?=null;inst.runOnMainSync{try{value=block()}catch(e:Throwable){failure=e}};failure?.let{throw it};@Suppress("UNCHECKED_CAST") return value as T}
    private fun until(ms:Long=5000,condition:()->Boolean){val end=SystemClock.elapsedRealtime()+ms;while(SystemClock.elapsedRealtime()<end){if(condition())return;SystemClock.sleep(20)};assertTrue("Timed out",condition())}
    private fun js(surface:WebPluginSurface,expression:String):JSONObject {
        val done=CountDownLatch(1);var result=""
        main{surface.web.evaluateJavascript("JSON.stringify($expression)"){result=it;done.countDown()}}
        assertTrue(done.await(3,TimeUnit.SECONDS))
        return JSONObject(JSONTokener(result).nextValue() as String)
    }
    @Test fun entirePanelFitsAndHudPushDoesNotWaitForHardwarePoll(){
        val auto=inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        fun shell(cmd:String)=FileInputStream(auto.executeShellCommand(cmd).fileDescriptor).bufferedReader().use{it.readText().trim()}
        if(main{SidebarService.instance==null}){
            val enabled=shell("settings get secure enabled_accessibility_services")
            require(enabled.matches(Regex("[a-zA-Z0-9_./:]+")))
            val others=enabled.split(':').filterNot{it.startsWith("studio.handheld.sidebar/")}.joinToString(":")
            try{shell("settings put secure enabled_accessibility_services $others");SystemClock.sleep(200)}finally{shell("settings put secure enabled_accessibility_services $enabled")}
        }
        until{main{SidebarService.instance!=null}}
        val r=main{PackageRuntime.get(ctx).also{it.bootstrap()}}
        lateinit var host:ConsoleOverlayHost
        lateinit var surface:WebPluginSurface
        val results=JSONObject();val busy=r.core.javaClass.getDeclaredField("busy").apply{isAccessible=true}
        try{
            main{
                ctx.assets.open("plugins/community.lightgrid.hplugin").use{r.installZip(it,"asset:community.lightgrid.hplugin")}
                r.setEnabled("community.lightgrid",true);r.bindSlot("community.lightgrid/sidebar")
                host=ConsoleOverlayHost(SidebarService.instance!!);host.toggle()
                val field=ConsoleOverlayHost::class.java.getDeclaredField("webSurface").apply{isAccessible=true}
                surface=field.get(host) as WebPluginSurface
            }
            until{main{surface.ready}}
            val sizes=JSONArray()
            // Actual Android WebView plus both requested CSS viewport sizes, without changing device settings.
            for(width in listOf(0,1280,1920)){
                if(width>0){main{surface.web.settings.useWideViewPort=true};js(surface,"(()=>{document.querySelector('meta[name=viewport]').content='width=$width';return {};})()");SystemClock.sleep(250)}
                val layout=js(surface,"""(()=>{const box=document.querySelector('.shell').getBoundingClientRect();const nodes=[...document.querySelectorAll('header,.tile,.rows,#status,footer')];return {width:innerWidth,height:innerHeight,overflow:document.querySelector('.shell').scrollHeight>document.querySelector('.shell').clientHeight+1,nodes:nodes.map(e=>{const r=e.getBoundingClientRect();return {name:e.id||e.className||e.tagName,top:r.top,bottom:r.bottom,inside:r.top>=box.top&&r.bottom<=box.bottom&&r.bottom<=innerHeight};})};})()""")
                assertFalse(layout.toString(),layout.getBoolean("overflow"))
                if(width>0)assertEquals("Viewport was not resized",width,layout.getInt("width"))
                val nodes=layout.getJSONArray("nodes");for(i in 0 until nodes.length())assertTrue(layout.toString(),nodes.getJSONObject(i).getBoolean("inside"))
                sizes.put(layout)
            }
            results.put("layout",sizes)
            js(surface,"(()=>{document.querySelector('meta[name=viewport]').content='width=device-width,initial-scale=1';return {};})()")
            main{surface.web.settings.useWideViewPort=false}
            until{main{!busy.getBoolean(r.core)}}
            main{busy.setBoolean(r.core,true)} // Hold hardware polling: lifecycle pushes must work independently.
            val latency=JSONArray()
            repeat(5){
                for((button,text) in listOf("hudOn" to "运行中","hudOff" to "已关闭")){
                    val start=SystemClock.elapsedRealtime()
                    js(surface,"(()=>{document.getElementById('$button').click();return {};})()")
                    until(800){js(surface,"({text:document.getElementById('hudValue').textContent})").getString("text")==text}
                    val ms=SystemClock.elapsedRealtime()-start
                    assertEquals(text=="运行中",main{r.snapshot("official.core/hud").getJSONObject("value").getBoolean("running")})
                    latency.put(obj("action" to button,"elapsedMs" to ms))
                }
            }
            results.put("hud",latency).put("hardwarePollingHeld",true)
        }finally{
            main{busy.setBoolean(r.core,false);r.core.invoke("official.core","hud","set",obj("preset" to "关闭")){_,_->};runCatching{host.closeNow()};r.restoreSidebar()}
            File(ctx.getExternalFilesDir(null),"stage2b-r2-web.json").writeText(results.toString(2))
        }
    }
}
