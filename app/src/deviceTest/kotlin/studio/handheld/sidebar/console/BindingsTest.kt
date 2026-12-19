package studio.handheld.sidebar.console

import android.app.UiAutomation
import android.os.*
import androidx.test.platform.app.InstrumentationRegistry
import org.json.*
import org.junit.*
import org.junit.Assert.*
import studio.handheld.sidebar.*
import studio.handheld.sidebar.plugins.*
import java.io.*
import java.util.concurrent.*

class BindingsTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val ctx get()=inst.targetContext
    private lateinit var r:PackageRuntime
    private lateinit var auto:UiAutomation
    private lateinit var original:String
    private val file="/sdcard/Android/data/local.odin.validation/files/keys.jsonl"
    private val prefix="QA-"+System.currentTimeMillis().toString().takeLast(7)
    private val results=obj()
    private fun <T> main(block:()->T):T {
        var result:T?=null;var error:Throwable?=null
        inst.runOnMainSync{try{result=block()}catch(t:Throwable){error=t}}
        error?.let{throw it}
        @Suppress("UNCHECKED_CAST") return result as T
    }
    private fun shell(c:String)=ParcelFileDescriptor.AutoCloseInputStream(auto.executeShellCommand(c)).bufferedReader().use{it.readText().trim()}
    private fun value()=main{r.snapshot("official.core/gamepad").optJSONObject("value")?:JSONObject()}
    private fun waitFor(test:()->Boolean){
        val end=SystemClock.uptimeMillis()+7000
        while(SystemClock.uptimeMillis()<end){if(test())return;SystemClock.sleep(60)}
        assertTrue("Timeout "+value().toString().takeLast(780),test())
    }
    private fun call(op:String,args:JSONObject=JSONObject()):JSONObject{
        var result:Any?=null;var error:Exception?=null
        main{r.dispatchAsync("official.core","bus.invoke",obj("capability" to "official.core/gamepad","operation" to op,"arguments" to args)){v,e->result=v;error=e}}
        error?.let{throw it}
        return (result as JSONObject).getJSONObject("reported")
    }
    private fun bind(key:String,g:String,type:String,target:String)=call("bind",obj("key" to key,"gesture" to g,"action" to obj("type" to type,"target" to target)))
    private val path by lazy {
        shell("getevent -pl").split(Regex("add device \\d+: ")).first{it.contains("Xbox Wireless Controller")}.lineSequence().first().trim().also{require(it.startsWith("/dev/input/event"))}
    }
    private fun strokes(vararg scans:Int){
        for(scan in scans){
            if(scan>1000)SystemClock.sleep(scan-1000L)
            else {
                val value=if(scan>0)1 else 0
                val code=kotlin.math.abs(scan)
                shell("sendevent $path 1 $code $value")
                shell("sendevent $path 0 0 0")
            }
        }
    }
    private fun verify(name:String,expected:List<Int>,vararg scans:Int,delay:Long=590){
        shell("rm -f $file")
        strokes(*scans)
        SystemClock.sleep(delay)
        val events=shell("cat $file").lines().filter{it.startsWith("{")}.map{JSONObject(it)}
        results.put(name,JSONArray(events))
        val keys=events.map{it.getInt("key")*if(it.getInt("action")==0)1 else -1}
        if(expected.isEmpty())assertTrue("$name $keys",keys.size>=6 && keys.chunked(2).all{it==listOf(99,-99)})
        else assertEquals(name,expected,keys)
    }
    @Before fun setup(){
        auto=inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        if(main{SidebarService.instance==null}){
            val services=shell("settings get secure enabled_accessibility_services")
            require(services.contains("studio.handheld.sidebar/.SidebarService"))
            try{
                shell("settings put secure enabled_accessibility_services "+services.split(':').filterNot{it.startsWith("studio.handheld.sidebar/")}.joinToString(":"))
                SystemClock.sleep(250)
            }finally{shell("settings put secure enabled_accessibility_services $services")}
        }
        main{r=PackageRuntime.get(ctx);r.bootstrap()}
        waitFor{SidebarService.instance!=null && value().has("id")}
        shell("am start -W -n studio.handheld.sidebar/.MainActivity --ei page 3 --ei tab 2")
        SystemClock.sleep(400)
        original=value().getString("id")
        call("createProfile",obj("name" to prefix))
    }
    @After fun cleanup(){
        if(::original.isInitialized){
            main{SidebarService.instance?.let{if(it.isPanelVisible)it.toggleConsole()}}
            runCatching{shell("am start -W -n studio.handheld.sidebar/.MainActivity --ei page 3 --ei tab 2")}
            val mine=value().array("profiles").objects().filter{it.getString("name").startsWith(prefix)}
            for(p in mine){
                call("selectProfile",obj("id" to p.getString("id")))
                call("deleteProfile")
            }
            call("selectProfile",obj("id" to original))
            assertEquals(original,value().getString("id"))
        }
        File(ctx.getExternalFilesDir(null),"qa-bindings.json").writeText(results.toString(2))
    }
    @Test fun sidebarShortcutAndNavigationKeys(){
        val initial=main{SidebarService.instance!!.actualForeground}
        fun checkPanel(label:String,scan:Int=315){
            // Launcher treats a short START as "open selected app".
            if(label=="console"){
                strokes(315,1080,-315)
                SystemClock.sleep(520)
                assertFalse(main{SidebarService.instance!!.isPanelVisible})
            }
            strokes(scan,1840,-scan)
            SystemClock.sleep(350)
            assertTrue("$label: "+main{SidebarService.instance!!.actualForeground},main{SidebarService.instance!!.isPanelVisible})
            main{SidebarService.instance!!.toggleConsole()}
            waitFor{main{!SidebarService.instance!!.isPanelVisible}}
            SystemClock.sleep(250)
            if(label=="homeScreen")assertTrue(shell("dumpsys window").lineSequence().any{it.contains("mCurrentFocus") && it.contains("launcher3")})
            results.put(label,true)
            SystemClock.sleep(400)
        }
        bind("START","long","command","sidebar")
        call("configure",obj("enabled" to true,"holdMs" to 450))
        results.put("initial",initial)
        checkPanel("console")
        bind("HOME","long","command","sidebar")
        bind("BACK","long","command","sidebar")
        checkPanel("longHome",102)
        checkPanel("longBack",158)
        shell("input keyevent 3")
        SystemClock.sleep(800)
        checkPanel("homeScreen")
        bind("HOME","single","key","X")
        bind("BACK","single","key","B")
        shell("am force-stop local.odin.validation")
        shell("am start -W -n local.odin.validation/.MainActivity --ez keys true")
        waitFor{value().optBoolean("connected")}
        SystemClock.sleep(450)
        verify("gameStartTap",listOf(108,-108),315,1080,-315)
        checkPanel("game")
        waitFor{value().optBoolean("connected")}
        verify("controllerBack",listOf(97,-97),158,1080,-158)
        verify("controllerHome",listOf(99,-99),102,1080,-102)
        assertTrue(shell("dumpsys window").lineSequence().any{it.contains("mCurrentFocus") && it.contains("local.odin.validation")})
    }
    @Test fun profilesGesturesAndMacro(){
        val profile=value().getString("id")
        val prefs=ctx.getSharedPreferences("test_pad_migration",0)
        prefs.edit().clear().putString("configuration",obj("enabled" to true,"mapping" to obj("A" to "B"),
            "turbo" to obj("X" to true),"macros" to JSONArray().put(obj("name" to "旧宏","trigger" to "L3",
            "steps" to JSONArray().put(obj("key" to "A","delay" to 120))))).toString()).apply()
        val migrated=PadLibrary(prefs).snapshot()
        assertTrue(migrated.getBoolean("enabled"))
        assertEquals("B",migrated.getJSONObject("mapping").getString("A"))
        assertTrue(migrated.getJSONObject("turbo").getBoolean("X"))
        assertEquals(65,migrated.array("macros").getJSONObject(0).array("steps").getJSONObject(3).getInt("ms"))
        assertEquals("macro",migrated.getJSONObject("bindings").getJSONObject("L3").getJSONObject("single").getString("type"))
        assertEquals(migrated.toString(),PadLibrary(prefs).snapshot().toString())
        prefs.edit().clear().apply()
        results.put("migration",true)
        call("configure",obj("mapping" to obj("X" to "A"),"turbo" to obj("X" to true)))
        call("configure",obj("mapping" to obj("X" to "X"),"turbo" to obj("X" to false)))
        assertEquals(0,value().getJSONObject("bindings").length())
        val steps=JSONArray().put(obj("op" to "down","key" to "L1")).put(obj("op" to "wait","ms" to 90))
            .put(obj("op" to "down","key" to "A")).put(obj("op" to "wait","ms" to 134))
            .put(obj("op" to "up","key" to "A")).put(obj("op" to "wait","ms" to 100)).put(obj("op" to "up","key" to "L1"))
        assertTrue(runCatching{call("saveMacro",obj("name" to "无配对","steps" to JSONArray().put(steps.get(0))))}.isFailure)
        assertTrue(runCatching{call("set",obj("layout" to 1))}.isFailure)
        val mid=call("saveMacro",obj("name" to "组合","steps" to steps)).array("macros").getJSONObject(0).getString("id")
        bind("A","single","key","B")
        bind("A","double","key","X")
        bind("A","triple","key","Y")
        bind("A","long","key","R1")
        bind("L3","single","macro",mid)
        bind("X","single","turbo","X")
        bind("M1","single","key","Y")
        bind("M2","single","key","B")
        bind("R3","single","command","sidebar")
        bind("DOWN","double","key","L3")
        bind("R2","single","key","LEFT")
        bind("L2","single","app",ctx.packageName)
        call("duplicateProfile",obj("name" to "$prefix-copy"))
        call("renameProfile",obj("name" to "$prefix-alt"))
        call("deleteMacro",obj("id" to mid))
        assertFalse(value().getJSONObject("bindings").has("L3"))
        call("selectProfile",obj("id" to profile))
        assertTrue(value().getJSONObject("bindings").has("L3"))
        call("configure",obj("enabled" to true,"gapMs" to 235,"holdMs" to 410))
        main{assertEquals(profile,PadLibrary(ctx.getSharedPreferences("gamepad_runtime",0)).active.getString("id"))}
        shell("am force-stop local.odin.validation")
        shell("am start -W -n local.odin.validation/.MainActivity --ez keys true")
        waitFor{value().optBoolean("connected")}
        SystemClock.sleep(450)
        results.put("route",value().getString("route"))
        assertEquals("local",value().getString("route"))
        verify("single",listOf(97,-97),304,1060,-304)
        verify("double",listOf(99,-99),304,1040,-304,1060,304,1035,-304)
        verify("triple",listOf(100,-100),304,1050,-304,1050,304,1050,-304,1050,304,1050,-304)
        verify("hold",listOf(103,-103),304,1630,-304)
        verify("macro",listOf(102,96,-96,-102),317,1090,-317)
        verify("turbo",emptyList(),307,1460,-307)
        verify("M1",listOf(100,-100),306,1080,-306)
        verify("M2",listOf(97,-97),309,1080,-309)
        verify("dpadSingleFallback",listOf(20,-20),545,1070,-545)
        verify("dpadDouble",listOf(106,-106),545,1040,-545,1050,545,1050,-545)
        verify("trigger",listOf(21,-21),313,1080,-313)
        strokes(318,1080,-318)
        waitFor{main{SidebarService.instance?.isPanelVisible==true} && value().optBoolean("paused")}
        waitFor{!shell("dumpsys input").contains("Name: 'Odin Plugin Gamepad'")}
        results.put("pausedOnSidebar",true)
        main{SidebarService.instance!!.toggleConsole()}
        waitFor{value().optBoolean("connected")}
        strokes(312,1090,-312)
        waitFor{shell("dumpsys window").lineSequence().any{it.contains("mCurrentFocus") && it.contains("ConsoleActivity")}}
        results.put("launch",true)
    }
}
