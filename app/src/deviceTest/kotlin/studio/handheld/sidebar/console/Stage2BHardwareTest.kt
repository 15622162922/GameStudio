package studio.handheld.sidebar.console

import android.app.UiAutomation
import android.content.Intent
import android.provider.Settings
import android.media.AudioManager
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.WebViewCompat
import studio.handheld.sidebar.*
import studio.handheld.sidebar.plugins.*
import org.json.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runners.MethodSorters
import java.io.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class Stage2BHardwareTest {
 private val inst=InstrumentationRegistry.getInstrumentation()
 private val ctx get()=inst.targetContext
 private lateinit var r:PackageRuntime
 private lateinit var auto:UiAutomation
 private fun <T> main(block:()->T):T {if(android.os.Looper.myLooper()==android.os.Looper.getMainLooper())return block();var result:T?=null;var error:Throwable?=null;inst.runOnMainSync{try{result=block()}catch(e:Throwable){error=e}};error?.let{throw it};@Suppress("UNCHECKED_CAST") return result as T}
 private fun shell(cmd:String)=FileInputStream(auto.executeShellCommand(cmd).fileDescriptor).bufferedReader().use{it.readText().trim()}
 private fun until(ms:Long=12000,block:()->Boolean){val end=SystemClock.elapsedRealtime()+ms;while(SystemClock.elapsedRealtime()<end){if(main(block))return;SystemClock.sleep(100)};assertTrue("Timed out",main(block))}
 private fun invoke(id:String,args:JSONObject=JSONObject(),op:String="set",caller:String="official.core"):JSONObject {val latch=CountDownLatch(1);var value:Any?=null;var error:Exception?=null;main{r.dispatchAsync(caller,"bus.invoke",obj("capability" to "official.core/$id","operation" to op,"arguments" to args)){v,e->value=v;error=e;latch.countDown()}};assertTrue("bus response $id",latch.await(20,TimeUnit.SECONDS));error?.let{throw it};return value as JSONObject}
 private fun snap(id:String)=main{r.snapshot("official.core/$id")}
 private fun value(id:String)=snap(id).getJSONObject("value")
 private fun log(name:String,data:Any){File(ctx.getExternalFilesDir(null),"stage2b-$name.json").writeText(data.toString())}
 @Before fun setup(){
  auto=inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
  if(main{SidebarService.instance==null}){val enabled=shell("settings get secure enabled_accessibility_services");require(enabled.matches(Regex("[a-zA-Z0-9_./:]+")));val others=enabled.split(':').filterNot{it.startsWith("studio.handheld.sidebar/")}.joinToString(":");try{shell("settings put secure enabled_accessibility_services $others");SystemClock.sleep(150)}finally{shell("settings put secure enabled_accessibility_services $enabled")}}
  until{SidebarService.instance!=null};main{r=PackageRuntime.get(ctx);r.bootstrap()};until{snap("channel").optJSONObject("value")?.optBoolean("connected")==true}
 }
 @Test fun a_telemetryTruthAndPublicCatalogue(){
  until{snap("cpuUsage").optString("availability")=="ready"}
  val results=JSONObject();main{for(id in r.core.ids){results.put(id,r.snapshot("official.core/$id"))}}
  assertEquals("ready",snap("temperature").getString("availability"));assertTrue(snap("fanRpm").getDouble("value")>0)
  assertTrue(snap("power").isNull("value"));assertTrue(snap("networkLatency").isNull("value"))
  val catalogue=main{r.dispatch("community.lightgrid","bus.listCapabilities",JSONObject()) as JSONArray}
  assertTrue(catalogue.objects().any{it.optString("capability")=="official.core/fan"});assertTrue(catalogue.objects().any{it.optString("capability")=="official.core/hud"});log("telemetry",results)
 }
 @Test fun b_fanRangeCurveReadbackAndOwnerLoss(){
  val mode=shell("settings get system fan_mode");val speed=shell("settings get system fan_speed")
  try{
   assertTrue(runCatching{invoke("fan",obj("mode" to "手动","manualPercent" to 51))}.isFailure)
   assertTrue(runCatching{invoke("fan",obj("mode" to "曲线","points" to JSONArray(listOf(30,40,35,45,50))))}.isFailure)
   for(percent in listOf(30,40,50)){
    invoke("fan",obj("mode" to "手动","manualPercent" to percent));SystemClock.sleep(1500)
    assertEquals("6",shell("settings get system fan_mode"));assertEquals((50000*percent/100).toString(),shell("cat /sys/class/gpio5_pwm2/duty"))
   }
   invoke("fan",obj("mode" to "曲线","points" to JSONArray(listOf(30,35,40,45,50))));SystemClock.sleep(5500);assertTrue(value("fan").getBoolean("active"));log("fan-curve",snap("fan"))
   invoke("fan",obj("mode" to "原厂"));assertEquals(mode,shell("settings get system fan_mode"));assertEquals(speed,shell("settings get system fan_speed"))
   main{r.setEnabled("community.lightgrid",true)}
   invoke("fan",obj("mode" to "手动","manualPercent" to 35),caller="community.lightgrid")
   main{r.setEnabled("community.lightgrid",false)}
   until{value("fan").getString("mode")=="原厂"};SystemClock.sleep(800);assertEquals(mode,shell("settings get system fan_mode"))
  }finally{invoke("fan",obj("mode" to "原厂"));main{r.setEnabled("community.lightgrid",true)}}
 }
 @Test fun c_gameFpsConfigurationVersusActual(){
  val prefs=ctx.getSharedPreferences("core_profiles_v1",0);val previous=prefs.getString("global",null)
  val before=shell("cmd game list-configs local.odin.validation");val modes=shell("cmd game list-modes local.odin.validation");log("fps-before",obj("config" to before,"modes" to modes))
  try{
   shell("am force-stop local.odin.validation");shell("am start -W -f 0x10008000 -n local.odin.validation/.MainActivity")
   until{value("foreground").optString("package")=="local.odin.validation"}
   val outputs=JSONArray()
   for(rate in listOf(30,60,120,0)){
    outputs.put(invoke("fps",obj("value" to rate,"package" to "local.odin.validation","transient" to true)))
    assertTrue(value("fps").getString("configuration").contains("Fps:$rate"));assertEquals("configurationReadback",value("fps").getString("status"))
    SystemClock.sleep(2300);outputs.put(snap("frames"))
   }
   assertTrue(value("frames").getBoolean("available"));assertTrue(value("frames").getJSONArray("intervalsMs").length()>5);log("fps-and-frames",outputs)
  }finally{
   val restore=Regex("Fps:(\\d+)").find(before)?.groupValues?.get(1)?:"0";shell("cmd game set --fps $restore local.odin.validation");shell("cmd game mode standard local.odin.validation")
   if(previous==null)prefs.edit().remove("global").commit()else prefs.edit().putString("global",previous).commit()
   main{ctx.startActivity(Intent(ctx,ConsoleActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))}
  }
 }
 @Test fun d_radioReadbackAndVibration(){
  val results=JSONObject()
  for(key in listOf("wifi","bluetooth")){
   until{snap(key).optString("availability")=="ready"};val before=value(key);val enabled=before.getBoolean("enabled")
   try{val result=invoke(key,obj("enabled" to !enabled));results.put(key,obj("before" to before,"change" to result));until{value(key).getBoolean("enabled")==!enabled}}
   finally{invoke(key,obj("enabled" to enabled));until{value(key).getBoolean("enabled")==enabled}}
  }
  results.put("haptics",invoke("haptics",obj("amplitude" to 64),"test"));assertEquals(100,value("haptics").getInt("durationMs"));log("radios-haptics",results)
 }
 @Test fun e_hudAndProfileRestore(){
  val prefs=ctx.getSharedPreferences("core_profiles_v1",0);val saved=prefs.all.toMap();val brightness=Settings.System.getInt(ctx.contentResolver,Settings.System.SCREEN_BRIGHTNESS);val audio=ctx.getSystemService(AudioManager::class.java);val volume=audio.getStreamVolume(AudioManager.STREAM_MUSIC)
  try{
   invoke("hud",obj("preset" to "详细","position" to "左下","layout" to "纵向块","scale" to "标准","metrics" to JSONArray((0..11).toList())))
   until{value("hud").getBoolean("running")};assertTrue(shell("dumpsys window windows").contains("OdinBusHud"));log("hud",snap("hud"))
   for(position in listOf("左上","右上","左下","右下"))invoke("hud",obj("position" to position,"layout" to "横向条","opacity" to 60,"scale" to "小"))
   invoke("scope",obj("scope" to "global"),"select");invoke("profiles",op="save")
   invoke("brightness",obj("value" to 42));invoke("volume",obj("value" to 27));invoke("scope",obj("scope" to "local.odin.validation"),"select");invoke("profiles",op="save")
   invoke("brightness",obj("value" to 25));invoke("profiles",op="apply");assertEquals(42,snap("brightness").getInt("value"))
   invoke("profiles",op="restore");assertFalse(prefs.contains("local.odin.validation"));assertTrue(kotlin.math.abs((brightness*100/255f).toInt()-snap("brightness").getInt("value"))<=1)
  }finally{
   invoke("scope",obj("scope" to "global"),"select");invoke("hud",obj("preset" to "关闭"));invoke("fan",obj("mode" to "原厂"))
   main{Settings.System.putInt(ctx.contentResolver,Settings.System.SCREEN_BRIGHTNESS,brightness);audio.setStreamVolume(AudioManager.STREAM_MUSIC,volume,0);r.refreshHardware()}
   val edit=prefs.edit().clear();saved.forEach{(k,v)->edit.putString(k,v as String)};edit.commit()
  }
 }
 @Test fun f_webPluginNewCapabilitiesAndCrashRestore(){
  lateinit var host:ConsoleOverlayHost;lateinit var surface:WebPluginSurface
  val mode=shell("settings get system fan_mode")
  try{
   main{for(id in listOf("community.lightgrid","community.media")){ctx.assets.open("plugins/$id.hplugin").use{r.installZip(it,"asset:$id.hplugin")};r.setEnabled(id,true)};r.bindSlot("community.lightgrid/sidebar");host=ConsoleOverlayHost(SidebarService.instance!!);host.toggle()}
   until{host.isOpen()};main{val f=ConsoleOverlayHost::class.java.getDeclaredField("webSurface");f.isAccessible=true;surface=f.get(host) as WebPluginSurface};until{surface.ready};SystemClock.sleep(300)
   main{surface.web.evaluateJavascript("document.getElementById('hudOn').click();document.getElementById('fanManual').click()",null)}
   until{value("hud").optBoolean("running") && value("fan").optString("mode")=="手动"}
   assertEquals("6",shell("settings get system fan_mode"));assertTrue(value("fan").getBoolean("active"));log("thirdparty",obj("fan" to snap("fan"),"hud" to snap("hud"),"temperature" to snap("temperature")))
   main{assertTrue(WebViewCompat.getWebViewRenderProcess(surface.web)!!.terminate())}
   until{r.slot=="official.core/official.sidebar"};until{value("fan").optString("mode")=="原厂"};SystemClock.sleep(1000);assertEquals(mode,shell("settings get system fan_mode"))
  }finally{main{runCatching{host.closeNow()};r.restoreSidebar()};invoke("hud",obj("preset" to "关闭"));invoke("fan",obj("mode" to "原厂"))}
 }
 @Test fun g_screenOffRestoresFactory(){
  val mode=shell("settings get system fan_mode");val speed=shell("settings get system fan_speed")
  try{
   invoke("fan",obj("mode" to "手动","manualPercent" to 35))
   shell("input keyevent 223");SystemClock.sleep(2500)
   assertEquals(mode,shell("settings get system fan_mode"));assertEquals(speed,shell("settings get system fan_speed"))
   log("screen-off",obj("restoredMode" to mode,"restoredSpeed" to speed,"fan" to snap("fan")))
  }finally{shell("input keyevent 224");SystemClock.sleep(400);if(ctx.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked)shell("input gamepad keyevent 96");SystemClock.sleep(700)}
 }

 @Test fun h_helperDeathRestoresViaHost(){
  val mode=shell("settings get system fan_mode");val speed=shell("settings get system fan_speed");log("helper-before",obj("mode" to mode,"speed" to speed,"fan" to snap("fan")))
  invoke("fan",obj("mode" to "手动","manualPercent" to 35))
  assertEquals("6",shell("settings get system fan_mode"))
  val process=shell("ps -A -o PID,ARGS").lineSequence().first{it.contains("app_process /system/bin studio.handheld.sidebar.ShellBridge ")}
  val pid=process.trim().substringBefore(' ');require(pid.matches(Regex("[0-9]+")))
  shell("kill $pid")
  until{snap("channel").optString("availability")=="unavailable"}
  SystemClock.sleep(1500)
  log("helper-after",obj("mode" to shell("settings get system fan_mode"),"speed" to shell("settings get system fan_speed"),"fan" to snap("fan")))
  assertEquals(mode,shell("settings get system fan_mode"));assertEquals(speed,shell("settings get system fan_speed"))
  log("helper-death",obj("restoredMode" to mode,"restoredSpeed" to speed,"channel" to snap("channel"),"fan" to snap("fan")))
 }

}
