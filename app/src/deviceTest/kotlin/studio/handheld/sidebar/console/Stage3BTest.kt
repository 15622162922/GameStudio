package studio.handheld.sidebar.console
import android.app.UiAutomation
import android.graphics.Bitmap
import android.os.*
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import org.json.*
import org.junit.*
import org.junit.Assert.*
import studio.handheld.sidebar.*
import studio.handheld.sidebar.plugins.*
import java.io.*
import java.util.concurrent.*

class Stage3BTest{
 private val inst=InstrumentationRegistry.getInstrumentation();private val ctx get()=inst.targetContext
 private lateinit var r:PackageRuntime;private lateinit var auto:UiAutomation
 private fun <T> main(block:()->T):T{var result:T?=null;var error:Throwable?=null;inst.runOnMainSync{try{result=block()}catch(t:Throwable){error=t}};error?.let{throw it};@Suppress("UNCHECKED_CAST")return result as T}
 private fun shell(c:String)=FileInputStream(auto.executeShellCommand(c).fileDescriptor).bufferedReader().use{it.readText().trim()}
 private fun value(id:String)=r.snapshot("official.core/$id").optJSONObject("value")?:JSONObject()
 private fun waitFor(ms:Long=20000,test:()->Boolean){val end=SystemClock.uptimeMillis()+ms;while(SystemClock.uptimeMillis()<end){if(main(test))return;SystemClock.sleep(70)};assertTrue("Timeout ${main{value("upscale")}}",main(test))}
 private fun call(id:String,op:String="set",args:JSONObject=JSONObject(),caller:String="official.core"):JSONObject{val latch=CountDownLatch(1);var result:Any?=null;var error:Exception?=null;main{r.dispatchAsync(caller,"bus.invoke",obj("capability" to "official.core/$id","operation" to op,"arguments" to args)){v,e->result=v;error=e;latch.countDown()}};assertTrue(latch.await(25,TimeUnit.SECONDS));error?.let{throw it};return result as JSONObject}
 private fun log(name:String,v:Any){File(ctx.getExternalFilesDir(null),"s3b-$name.json").writeText(v.toString())}
 private fun shot(name:String){auto.takeScreenshot().also{b->File(ctx.getExternalFilesDir(null),"s3b-$name.png").outputStream().use{b.compress(Bitmap.CompressFormat.PNG,100,it)};b.recycle()}}
 @Before fun setup(){auto=inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
  if(main{SidebarService.instance==null}){val services=shell("settings get secure enabled_accessibility_services");try{shell("settings put secure enabled_accessibility_services "+services.split(':').filterNot{it.startsWith("studio.handheld.sidebar/")}.joinToString(":"));SystemClock.sleep(250)}finally{shell("settings put secure enabled_accessibility_services $services")}}
  waitFor{SidebarService.instance!=null};main{r=PackageRuntime.get(ctx);r.bootstrap();ctx.assets.open("plugins/community.lightgrid.hplugin").use{r.installZip(it,"asset:community.lightgrid.hplugin")};r.setEnabled("community.lightgrid",true);r.restoreSidebar();SidebarService.instance?.let{if(it.isPanelVisible)it.toggleConsole()}}
  waitFor{value("channel").optBoolean("connected")};shell("am start -W -n studio.handheld.sidebar/.MainActivity");SystemClock.sleep(500)
 }
 @After fun cleanup(){for(id in listOf("framegen","upscale"))runCatching{call(id,"stop")};main{r.core.peripherals.gamepad.cancel();r.restoreSidebar();SidebarService.instance?.let{if(it.isPanelVisible)it.toggleConsole()}};shell("am start -n studio.handheld.sidebar/.MainActivity")}
 @Test fun realPeripheralWritesAndRestore(){
  waitFor{r.snapshot("official.core/rgb").optString("availability")=="ready"&&r.snapshot("official.core/displayColor").optString("availability")=="ready"}
  val rgb=main{JSONObject(value("rgb").toString())};val color=main{JSONObject(value("displayColor").toString())};val pad=main{JSONObject(value("gamepad").toString())};log("peripherals-before",obj("rgb" to rgb,"displayColor" to color,"gamepad" to pad))
  try{
   call("rgb",args=obj("left" to "#FF7700","right" to "#7050FF","brightness" to 65,"effect" to "常亮","sync" to false),caller="community.lightgrid")
   assertEquals("#FF7700,#7050FF",shell("settings get system joystick_led_light_picker_color"));assertEquals("0.65",shell("settings get system led_light_brightness_percent"));assertFalse(main{value("rgb").getBoolean("hardwareReadback")});log("rgb-independent",main{value("rgb")})
   call("displayColor",args=obj("temperature" to 3500,"nightActive" to true,"saturation" to 60,"muraFilter" to true))
   val dump=shell("dumpsys color_display");assertTrue(dump.contains("Activated: true"));assertTrue(dump.contains("Color temp: 3500"));assertEquals("1",shell("cat /sys/class/enhance_color_class/enhance_color_device/enhance_color"));log("display-color",obj("state" to main{value("displayColor")},"dumpsys" to dump))
  }finally{call("rgb",args=rgb);call("displayColor",args=color)}
  log("peripherals-restored",main{obj("rgb" to value("rgb"),"displayColor" to value("displayColor"),"gamepad" to value("gamepad"),"performance" to value("performance"))})
 }
 private fun grant(kind:String){val end=SystemClock.uptimeMillis()+25000;while(SystemClock.uptimeMillis()<end){if(if(kind=="upscale")UpscaleSession.phase in listOf("running","paused")else FrameGeneration.running)return
  val root=auto.rootInActiveWindow;assertFalse("No restart dialog",root?.findAccessibilityNodeInfosByText("重启应用")?.isNotEmpty()==true)
  if(root?.packageName?.toString()=="com.android.systemui")for(label in listOf("开始","立即开始","Start now"))root.findAccessibilityNodeInfosByText(label).forEach{if(it.isClickable&&it.text?.toString()==label)it.performAction(AccessibilityNodeInfo.ACTION_CLICK)}
  SystemClock.sleep(150)
 };fail("Consent failed: ${main{value(kind)}}")}
 @Test fun inPlaceConsentAndOptionalDownscale(){
  call("upscale","configure",obj("lowResolution" to false,"algorithm" to "SGSR"));call("upscale","start",obj("sourcePackage" to "local.odin.validation"));grant("upscale");SystemClock.sleep(500)
  log("capture-return-window",obj("upscale" to UpscaleSession.snapshot(),"activities" to shell("dumpsys activity activities")));assertEquals("paused",UpscaleSession.phase);assertTrue(UpscaleSession.snapshot().getJSONArray("pauseReasons").toString().contains("console"));assertTrue(shell("dumpsys activity activities").lines().any{it.contains("Resumed",true)&&it.contains("studio.handheld.sidebar")});assertTrue(shell("cmd game list-configs local.odin.validation").contains("Scaling:-1.0"));shot("upscale-console-standby");log("upscale-console-standby",UpscaleSession.snapshot())
  shell("am start -W -n local.odin.validation/.MainActivity");waitFor{UpscaleSession.phase=="running"&&UpscaleSession.outputFps>0};assertEquals("sameResRcas",UpscaleSession.mode);log("upscale-default-live",UpscaleSession.snapshot())
  call("upscale","configure",obj("algorithm" to "FSR","lowResolution" to true,"quality" to "性能"));waitFor{UpscaleSession.mode=="downscalePendingRestart"};val beforePid=shell("pidof local.odin.validation");SystemClock.sleep(600);assertEquals(beforePid,shell("pidof local.odin.validation"));assertTrue(shell("cmd game list-configs local.odin.validation").contains("Scaling:0.5"));log("optional-downscale-no-restart",UpscaleSession.snapshot())
  call("upscale","stop");waitFor{UpscaleService.instance==null&&!UpscaleSession.cleaning};assertTrue(shell("cmd game list-configs local.odin.validation").contains("Scaling:-1.0"));call("upscale","configure",obj("lowResolution" to false))
  shell("am start -W -n studio.handheld.sidebar/.MainActivity");SystemClock.sleep(350);call("framegen","start",obj("sourcePackage" to "local.odin.validation"));grant("framegen");SystemClock.sleep(450);assertTrue(FrameGeneration.paused);assertTrue(shell("dumpsys activity activities").lines().any{it.contains("Resumed",true)&&it.contains("studio.handheld.sidebar")});log("framegen-console-standby",FrameSession.snapshot());shot("framegen-console-standby")
  shell("am start -W -n local.odin.validation/.MainActivity");waitFor{FrameGeneration.running&&!FrameGeneration.paused};log("framegen-enter-game",FrameSession.snapshot());call("framegen","stop");waitFor{FrameGeneration.instance==null}
 }
}
