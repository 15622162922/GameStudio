package studio.handheld.sidebar.console

import android.app.UiAutomation
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import org.json.*
import org.junit.*
import org.junit.Assert.*
import studio.handheld.sidebar.SidebarService
import studio.handheld.sidebar.plugins.*
import java.io.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class Stage2BR3Test {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val ctx get()=inst.targetContext
    private lateinit var r:PackageRuntime
    private lateinit var auto:UiAutomation
    private var profiles:Map<String,* > = emptyMap<String,String>()
    private fun <T> main(block:()->T):T{var v:T?=null;var failure:Throwable?=null;inst.runOnMainSync{try{v=block()}catch(t:Throwable){failure=t}};failure?.let{throw it};@Suppress("UNCHECKED_CAST")return v as T}
    private fun shell(cmd:String)=FileInputStream(auto.executeShellCommand(cmd).fileDescriptor).bufferedReader().use{it.readText().trim()}
    private fun waitFor(ms:Long=12000,check:()->Boolean){val end=SystemClock.uptimeMillis()+ms;while(SystemClock.uptimeMillis()<end){if(main(check))return;SystemClock.sleep(40)};assertTrue("Timeout",main(check))}
    private fun invoke(id:String,args:JSONObject=JSONObject(),op:String="set",caller:String="official.core"):JSONObject{val latch=CountDownLatch(1);var out:Any?=null;var error:Exception?=null;main{r.dispatchAsync(caller,"bus.invoke",obj("capability" to "official.core/$id","operation" to op,"arguments" to args)){v,e->out=v;error=e;latch.countDown()}};assertTrue(latch.await(20,TimeUnit.SECONDS));error?.let{throw it};return out as JSONObject}
    private fun value(id:String)=r.snapshot("official.core/$id").optJSONObject("value")?:JSONObject()
    private fun log(name:String,value:Any)=File(ctx.getExternalFilesDir(null),"r3-$name.json").writeText(value.toString())
    @Before fun setup(){
        auto=inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        if(main{SidebarService.instance==null}){val before=shell("settings get secure enabled_accessibility_services");require(before.matches(Regex("[a-zA-Z0-9_./:]+")));val others=before.split(':').filterNot{it.startsWith("studio.handheld.sidebar/")}.joinToString(":");try{shell("settings put secure enabled_accessibility_services $others");SystemClock.sleep(200)}finally{shell("settings put secure enabled_accessibility_services $before")}}
        waitFor{SidebarService.instance!=null}
        main{r=PackageRuntime.get(ctx);r.bootstrap();r.setEnabled("community.lightgrid",true)}
        waitFor{value("channel").optBoolean("connected")}
        profiles=ctx.getSharedPreferences("core_profiles_v1",0).all.toMap()
        invoke("scope",obj("scope" to "global"),"select")
    }
    @After fun restore(){
        runCatching{invoke("fan",obj("mode" to "原厂","transient" to true))};invoke("haptics",op="cancel")
        main{r.core.flushProfiles()}
        val prefs=ctx.getSharedPreferences("core_profiles_v1",0);val editor=prefs.edit().clear();profiles.forEach{(k,v)->editor.putString(k,v as String)};editor.commit()
        invoke("scope",obj("scope" to "global"),"select")
    }
    @Test fun fanLatestTargetFactoryPriorityAndCapturedScope(){
        invoke("fan",obj("mode" to "原厂","transient" to true))
        ctx.getSharedPreferences("core_profiles_v1",0).edit().remove("local.odin.validation").commit()
        val acknowledgements=mutableListOf<JSONObject>();val time=SystemClock.elapsedRealtimeNanos()
        main {
            for(n in 30..50)r.dispatchAsync("community.lightgrid","bus.invoke",obj("capability" to "official.core/fan","arguments" to obj("mode" to "手动","manualPercent" to n))){v,e->assertNull(e);acknowledgements.add(v as JSONObject)}
            assertEquals(50,value("fan").getInt("manualPercent"));assertEquals("手动",value("fan").getString("mode"));assertTrue(value("fan").getBoolean("pending"))
        }
        log("fan-immediate",obj("batch21DurationMs" to (SystemClock.elapsedRealtimeNanos()-time)/1e6,"desired" to main{value("fan")}))
        // Changing selection before acknowledgement must not save the old command to the new app.
        invoke("scope",obj("scope" to "local.odin.validation"),"select")
        waitFor{acknowledgements.size==21&&!value("fan").optBoolean("pending")}
        assertEquals(50,main{r.core.effective("global").getJSONObject("fan").getInt("manualPercent")})
        assertFalse(JSONObject(ctx.getSharedPreferences("core_profiles_v1",0).getString("local.odin.validation","{}")!!).has("fan"))
        assertEquals("25000",shell("settings get system fan_speed"))
        main{repeat(25){n->r.core.invoke("official.core","fan","set",obj("mode" to "手动","manualPercent" to (30+n%21))){_,_->}}}
        val factory=invoke("fan",obj("mode" to "原厂","transient" to true))
        SystemClock.sleep(650)
        assertEquals("4",shell("settings get system fan_mode"));assertEquals("原厂",main{value("fan").getString("mode")})
        log("fan-priority",obj("factory" to factory,"acks" to JSONArray(acknowledgements),"state" to main{value("fan")}))
    }
    @Test fun profilesMergeFieldsAndReconnectReappliesDefault(){
        val prefs=ctx.getSharedPreferences("core_profiles_v1",0)
        val before=shell("cmd game list-configs local.odin.validation")
        try{
            prefs.edit().putString("global",obj("fps" to 60,"fan" to obj("manualPercent" to 35,"mode" to "原厂")).toString()).putString("local.odin.validation",obj("fan" to obj("manualPercent" to 38)).toString()).commit()
            invoke("fps",obj("value" to 30));main{r.core.flushProfiles()};assertEquals(30,JSONObject(prefs.getString("global","{}")!!).getInt("fps"))
            main{val inherited=r.core.effective("local.odin.validation");assertEquals(30,inherited.getInt("fps"));assertEquals(38,inherited.getJSONObject("fan").getInt("manualPercent"));assertEquals("原厂",inherited.getJSONObject("fan").getString("mode"))}
            shell("am start -W -f 0x10008000 -n local.odin.validation/.MainActivity")
            waitFor{value("foreground").optString("package")=="local.odin.validation"&&value("fps").optString("configuration").contains("Fps:30")}
            invoke("scope",obj("scope" to "current"),"select");invoke("fps",obj("value" to 60))
            invoke("scope",obj("scope" to "global"),"select");invoke("fps",obj("value" to 120))
            assertTrue(shell("cmd game list-configs local.odin.validation").contains("Fps:60"))
            // Verify the same reconnect edge used by the native poll, without killing OEM services.
            main{r.core.javaClass.getDeclaredField("connected").apply{isAccessible=true}.setBoolean(r.core,false)}
            waitFor{r.core.javaClass.getDeclaredField("connected").apply{isAccessible=true}.getBoolean(r.core)&&value("channel").optBoolean("connected")&&value("fps").optString("configuration").contains("Fps:60")}
            invoke("profiles",obj("scope" to "local.odin.validation"),"restore")
            assertFalse(prefs.contains("local.odin.validation"));assertTrue(shell("cmd game list-configs local.odin.validation").contains("Fps:120"))
            log("profiles",obj("global" to JSONObject(prefs.getString("global","{}")!!),"fps" to main{value("fps")}))
        }finally{val fps=Regex("Fps:(\\d+)").find(before)?.groupValues?.get(1)?:"0";shell("cmd game set --fps $fps local.odin.validation");shell("cmd game mode standard local.odin.validation");shell("am start -W -n studio.handheld.sidebar/.MainActivity")}
    }
    @Test fun wifiPendingReadbackAndInputMotorWithSystemMuted(){
        val enabled=main{value("wifi").getBoolean("enabled")}
        try{
            main{r.core.invoke("official.core","wifi","set",obj("enabled" to !enabled)){_,_->};assertEquals(!enabled,value("wifi").getBoolean("enabled"));assertTrue(value("wifi").getBoolean("pending"))}
            waitFor{!value("wifi").optBoolean("pending")};assertEquals(!enabled,main{value("wifi").getBoolean("enabled")})
        }finally{invoke("wifi",obj("enabled" to enabled,"transient" to true))}
        val muted=shell("settings get system vibrate_on")
        val result=invoke("haptics",obj("amplitude" to 180),"preview")
        assertEquals("OdinShellPreview",result.getString("route"));assertEquals("requested",result.getString("status"));assertEquals(55,result.getInt("durationMs"));assertTrue(result.getInt("motorCount")>0)
        waitFor{value("haptics").optBoolean("vibratingObserved")}
        log("motor-native",shell("dumpsys vibrator_manager").lineSequence().filter{it.contains("OdinPreview")}.joinToString("\n"))
        repeat(10){invoke("haptics",obj("amplitude" to 90+it),"preview")}
        invoke("haptics",obj("amplitude" to 0),"preview");SystemClock.sleep(180);assertEquals("cancelled",main{value("haptics").getString("status")})
        assertEquals(muted,shell("settings get system vibrate_on"))
        log("motor",obj("request" to result,"vibrateOnUnchanged" to muted,"physicalFeel" to "user confirmed vibration and distinguishable intensity","wifi" to main{value("wifi")}))
    }
}
