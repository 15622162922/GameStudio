package studio.handheld.sidebar.console

import android.app.UiAutomation
import android.graphics.Bitmap
import android.os.*
import android.view.*
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import org.json.*
import org.junit.*
import org.junit.Assert.*
import studio.handheld.sidebar.*
import studio.handheld.sidebar.plugins.*
import java.io.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class Stage2C2Test {
 private val inst=InstrumentationRegistry.getInstrumentation()
 private val ctx get()=inst.targetContext
 private lateinit var r:PackageRuntime
 private lateinit var auto:UiAutomation
 private fun <T> main(block:()->T):T{var v:T?=null;var failure:Throwable?=null;inst.runOnMainSync{try{v=block()}catch(t:Throwable){failure=t}};failure?.let{throw it};@Suppress("UNCHECKED_CAST")return v as T}
 private fun shell(cmd:String)=FileInputStream(auto.executeShellCommand(cmd).fileDescriptor).bufferedReader().use{it.readText().trim()}
 private fun waitFor(ms:Long=15000,test:()->Boolean){val end=SystemClock.uptimeMillis()+ms;while(SystemClock.uptimeMillis()<end){if(main(test))return;SystemClock.sleep(60)};assertTrue("Timed out: ${main{value("upscale")}}",main(test))}
 private fun value(id:String)=r.snapshot("official.core/$id").optJSONObject("value")?:JSONObject()
 private fun invoke(op:String,args:JSONObject=JSONObject(),caller:String="official.core"):JSONObject{val latch=CountDownLatch(1);var v:Any?=null;var e:Exception?=null;main{r.dispatchAsync(caller,"bus.invoke",obj("capability" to "official.core/upscale","operation" to op,"arguments" to args)){out,err->v=out;e=err;latch.countDown()}};assertTrue(latch.await(20,TimeUnit.SECONDS));e?.let{throw it};return v as JSONObject}
 private fun log(name:String,v:Any){File(ctx.getExternalFilesDir(null),"c2-$name.json").writeText(v.toString())}
 @Before fun setup(){
  auto=inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
  if(main{SidebarService.instance==null}){val enabled=shell("settings get secure enabled_accessibility_services");val others=enabled.split(':').filterNot{it.startsWith("studio.handheld.sidebar/")}.joinToString(":");try{shell("settings put secure enabled_accessibility_services $others");SystemClock.sleep(250)}finally{shell("settings put secure enabled_accessibility_services $enabled")}}
  waitFor{SidebarService.instance!=null};main{r=PackageRuntime.get(ctx);r.bootstrap();ctx.assets.open("plugins/community.lightgrid.hplugin").use{r.installZip(it,"asset:community.lightgrid.hplugin")};r.setEnabled("community.lightgrid",true);r.restoreSidebar();SidebarService.instance?.let{if(it.isPanelVisible)it.toggleConsole()}}
  waitFor{value("channel").optBoolean("connected")};invoke("stop");waitFor{UpscaleService.instance==null}
 }
 @After fun cleanup(){runCatching{invoke("stop")};main{UpscaleSession.pause("test",false);r.restoreSidebar();SidebarService.instance?.let{if(it.isPanelVisible)it.toggleConsole()}};shell("am start -n studio.handheld.sidebar/.MainActivity")}

 private fun grant(){val end=SystemClock.uptimeMillis()+30000;while(SystemClock.uptimeMillis()<end){if(main{UpscaleSession.phase=="running"})return;val root=auto.rootInActiveWindow;if(root?.packageName?.toString()=="com.android.systemui")for(label in listOf("开始","立即开始","Start now"))for(n in root.findAccessibilityNodeInfosByText(label))if(n.text?.toString()==label&&n.isClickable)n.performAction(AccessibilityNodeInfo.ACTION_CLICK);SystemClock.sleep(250)};fail("Startup: ${main{UpscaleSession.snapshot()}}")}
 private fun image(name:String){val bitmap=Bitmap.createBitmap(1920,1080,Bitmap.Config.ARGB_8888);val latch=CountDownLatch(1);var result=-1;main{val field=UpscaleService::class.java.getDeclaredField("output").apply{isAccessible=true};val view=field.get(UpscaleService.instance) as SurfaceView;PixelCopy.request(view.holder.surface,bitmap,{result=it;latch.countDown()},Handler(Looper.getMainLooper()))};assertTrue(latch.await(5,TimeUnit.SECONDS));assertEquals(PixelCopy.SUCCESS,result);FileOutputStream(File(ctx.getExternalFilesDir(null),"c2-$name.png")).use{bitmap.compress(Bitmap.CompressFormat.PNG,100,it)};bitmap.recycle()}
 @Test fun gpuSmoke(){
  shell("am start -W -n studio.handheld.sidebar/.MainActivity");SystemClock.sleep(500);shell("am start -W -f 0x10008000 -n local.odin.validation/.MainActivity");waitFor{value("foreground").optString("package")=="local.odin.validation"}
  invoke("start",obj("sourcePackage" to "local.odin.validation","algorithm" to "SGSR","quality" to "性能","restartSource" to true),"community.lightgrid");grant();SystemClock.sleep(3000)
  log("smoke",main{UpscaleSession.snapshot()});image("sgsr-smoke");assertEquals(960,UpscaleSession.inputWidth);assertEquals("spatialReconstruction",UpscaleSession.mode)
  invoke("configure",obj("algorithm" to "FSR","sharpen" to 80));SystemClock.sleep(1500);image("fsr-smoke");log("fsr-smoke",main{UpscaleSession.snapshot()})
  invoke("stop");waitFor{UpscaleService.instance==null};assertTrue(shell("cmd game list-configs local.odin.validation").contains("Scaling:-1.0"))
 }
 private fun source(){shell("am start -W -n studio.handheld.sidebar/.MainActivity");SystemClock.sleep(300);shell("am start -W -f 0x10008000 -n local.odin.validation/.MainActivity");waitFor{value("foreground").optString("package")=="local.odin.validation"}}
 private fun baseline(on:Boolean){main{val rf=UpscaleService::class.java.getDeclaredField("renderer").apply{isAccessible=true};val renderer=rf.get(UpscaleService.instance);renderer.javaClass.getDeclaredField("baseline").apply{isAccessible=true}.setBoolean(renderer,on)}}
 @Test fun benchmarkAndLifecycle(){
  shell("cmd game set --downscale disable --fps 120 local.odin.validation");shell("am force-stop local.odin.validation");source()
  invoke("start",obj("sourcePackage" to "local.odin.validation","algorithm" to "FSR","quality" to "性能","sharpen" to 0,"restartSource" to false));grant();SystemClock.sleep(1800)
  assertEquals("downscalePendingRestart",UpscaleSession.mode);assertEquals(1920,UpscaleSession.inputWidth);image("native-reference");log("pending",main{UpscaleSession.snapshot()});invoke("stop");waitFor{UpscaleService.instance==null}
  invoke("start",obj("sourcePackage" to "local.odin.validation","algorithm" to "SGSR","quality" to "性能","sharpen" to 50,"restartSource" to true),"community.lightgrid");grant();SystemClock.sleep(1500)
  assertEquals(960,UpscaleSession.inputWidth);val results=JSONArray()
  for(name in listOf("bilinear","SGSR-0","SGSR-50","SGSR-100","FSR-0","FSR-50","FSR-100")){
   baseline(name=="bilinear");if(name!="bilinear")invoke("configure",obj("algorithm" to name.substringBefore('-'),"sharpen" to name.substringAfter('-').toInt()),"community.lightgrid")
   SystemClock.sleep(1200);image(name);val samples=JSONArray();repeat(6){SystemClock.sleep(500);samples.put(main{UpscaleSession.snapshot()})};results.put(obj("name" to name,"samples" to samples));assertTrue(UpscaleSession.gpuMs>0);assertTrue(UpscaleSession.outputFps>0)
  };baseline(false);log("benchmark",results)
  main{UpscaleSession.pause("test",true);SidebarService.instance!!.toggleConsole()};waitFor{UpscaleSession.phase=="paused"};main{SidebarService.instance!!.toggleConsole()};SystemClock.sleep(500);assertEquals("paused",UpscaleSession.phase);main{UpscaleSession.pause("test",false)};waitFor{UpscaleSession.phase=="running"};SystemClock.sleep(1500);image("resumed")
  shell("am start -a android.settings.SETTINGS");waitFor{UpscaleService.instance==null&&!UpscaleSession.enabled};assertTrue(shell("cmd game list-configs local.odin.validation").contains("Scaling:-1.0"));assertTrue(shell("cmd game list-configs local.odin.validation").contains("Fps:120"));assertFalse(shell("dumpsys media_projection").contains("studio.handheld.sidebar"));log("background-cleanup",main{UpscaleSession.snapshot()})
 }
 @Test fun sharedCaptureAndSleep(){
  source();invoke("start",obj("sourcePackage" to "local.odin.validation","restartSource" to true));grant();SystemClock.sleep(1200)
  fun fg(op:String){val latch=CountDownLatch(1);var error:Exception?=null;main{r.dispatchAsync("community.lightgrid","bus.invoke",obj("capability" to "official.core/framegen","operation" to op,"arguments" to obj("sourcePackage" to "local.odin.validation"))){_,e->error=e;latch.countDown()}};assertTrue(latch.await(20,TimeUnit.SECONDS));error?.let{throw it}}
  val id=SharedCapture.activeId()
  fg("start");waitFor{FrameGeneration.running}
  assertEquals(id,SharedCapture.activeId())
  assertNotNull(UpscaleService.instance)
  log("shared",main{obj("framegen" to FrameSession.snapshot(),"upscale" to UpscaleSession.snapshot())})
  shell("input keyevent 223");waitFor{UpscaleService.instance==null&&!UpscaleSession.enabled&&FrameGeneration.instance==null};assertFalse(shell("dumpsys media_projection").contains("studio.handheld.sidebar"));assertTrue(shell("cmd game list-configs local.odin.validation").contains("Scaling:-1.0"));log("sleep",main{UpscaleSession.snapshot()});shell("input keyevent 224");shell("input keyevent 96")
 }
 @Test fun webControlsAndCancel(){
  source();invoke("configure",obj("algorithm" to "SGSR"));lateinit var host:ConsoleOverlayHost;lateinit var surface:WebPluginSurface
  main{r.bindSlot("community.lightgrid/sidebar");host=SidebarService::class.java.getDeclaredField("consoleHost").apply{isAccessible=true}.get(SidebarService.instance) as ConsoleOverlayHost;host.toggle();surface=ConsoleOverlayHost::class.java.getDeclaredField("webSurface").apply{isAccessible=true}.get(host) as WebPluginSurface};waitFor{surface.ready};SystemClock.sleep(400)
  fun js(code:String):String{val latch=CountDownLatch(1);var out="";main{surface.web.evaluateJavascript(code){out=it;latch.countDown()}};assertTrue(latch.await(5,TimeUnit.SECONDS));return out}
  js("document.getElementById('upAlgorithm').click()");SystemClock.sleep(400);assertEquals("FSR",UpscaleSession.algorithm)
  js("document.getElementById('upSharpen').value=72;document.getElementById('upSharpen').dispatchEvent(new Event('input'))");waitFor{UpscaleSession.sharpen==72}
  val bounds=js("JSON.stringify({bottom:document.querySelector('footer').getBoundingClientRect().bottom,shell:document.querySelector('.shell').getBoundingClientRect().bottom,view:innerHeight})");log("web-bounds",bounds)
  auto.takeScreenshot().also{im->FileOutputStream(File(ctx.getExternalFilesDir(null),"c2-web.png")).use{im.compress(Bitmap.CompressFormat.PNG,100,it)};im.recycle()}
  js("document.getElementById('upToggle').click()");waitFor{UpscaleSession.phase=="awaitingConsent"};SystemClock.sleep(500)
  auto.takeScreenshot().also{im->FileOutputStream(File(ctx.getExternalFilesDir(null),"c2-restart-choice.png")).use{im.compress(Bitmap.CompressFormat.PNG,100,it)};im.recycle()}
  auto.rootInActiveWindow?.findAccessibilityNodeInfosByText("仅采集当前画面")?.forEach{if(it.isClickable)it.performAction(AccessibilityNodeInfo.ACTION_CLICK)};SystemClock.sleep(1000);shell("input keyevent 4");waitFor{!UpscaleSession.enabled&&!UpscaleSession.cleaning};assertEquals("denied",UpscaleSession.consent);assertTrue(shell("cmd game list-configs local.odin.validation").contains("Scaling:-1.0"));log("cancel",main{UpscaleSession.snapshot()})
  main{host.closeNow();r.restoreSidebar()}
 }
 @Test fun serviceExit(){
  source();invoke("start",obj("sourcePackage" to "local.odin.validation","restartSource" to true));grant();SystemClock.sleep(1200)
  val enabled=shell("settings get secure enabled_accessibility_services");val others=enabled.split(':').filterNot{it.startsWith("studio.handheld.sidebar/")}.joinToString(":")
  try{shell("settings put secure enabled_accessibility_services $others");waitFor{UpscaleService.instance==null&&!UpscaleSession.enabled};assertTrue(shell("cmd game list-configs local.odin.validation").contains("Scaling:-1.0"));assertFalse(shell("dumpsys media_projection").contains("studio.handheld.sidebar"));log("service-exit",main{UpscaleSession.snapshot()})}finally{shell("settings put secure enabled_accessibility_services $enabled");waitFor{SidebarService.instance!=null}}
 }
 @Test fun helperLoss(){
  Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("destructiveProbe")=="true")
  source();invoke("start",obj("sourcePackage" to "local.odin.validation","restartSource" to true));grant();SystemClock.sleep(1500)
  val rows=shell("ps -A -o PID,ARGS").lineSequence().filter{it.contains("app_process /system/bin studio.handheld.sidebar.ShellBridge ")}.toList();assertEquals(1,rows.size);val pid=rows.single().trim().substringBefore(' ').toInt();shell("kill $pid");waitFor(20000){UpscaleService.instance==null&&!UpscaleSession.enabled}
  val end=SystemClock.uptimeMillis()+15000;while(SystemClock.uptimeMillis()<end&&!shell("cmd game list-configs local.odin.validation").contains("Scaling:-1.0"))SystemClock.sleep(500)
  assertTrue(shell("cmd game list-configs local.odin.validation").contains("Scaling:-1.0"));assertFalse(shell("dumpsys media_projection").contains("studio.handheld.sidebar"));log("helper-loss",main{UpscaleSession.snapshot()})
 }
 @Test fun hostDeath(){
  Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("destructiveProbe")=="true")
  source();invoke("start",obj("sourcePackage" to "local.odin.validation","restartSource" to true));grant();SystemClock.sleep(1800);log("host-death-ready",main{UpscaleSession.snapshot()});SystemClock.sleep(60000)
 }
 @Test fun qualityAndFpsPreservation(){
  val results=JSONArray()
  for((quality,width) in listOf("性能" to 960,"均衡" to 1344,"画质" to 1728)){
   source();invoke("start",obj("sourcePackage" to "local.odin.validation","quality" to quality,"restartSource" to true));grant();SystemClock.sleep(1500);assertEquals(width,UpscaleSession.inputWidth)
   val latch=CountDownLatch(1);var error:Exception?=null;main{r.core.invoke("official.core","fps","set",obj("value" to 60,"transient" to true)){_,e->error=e;latch.countDown()}};assertTrue(latch.await(10,TimeUnit.SECONDS));assertNull(error)
   val config=shell("cmd game list-configs local.odin.validation");assertTrue(config.contains("Fps:60"));assertTrue(config.contains("Scaling:"+UpscaleSession.ratio()))
   results.put(main{UpscaleSession.snapshot()});invoke("stop");waitFor{UpscaleService.instance==null&&!UpscaleSession.cleaning};val restored=shell("cmd game list-configs local.odin.validation");assertTrue(restored.contains("Scaling:-1.0"));assertTrue(restored.contains("Fps:60"))
  };log("qualities",results);shell("cmd game set --downscale disable --fps 120 local.odin.validation");shell("am force-stop local.odin.validation");source();SystemClock.sleep(600);log("restored-buffer",shell("cat /sdcard/Android/data/local.odin.validation/files/surface.json"))
 }
 @Test fun cancelledRestartKeepsGameProcess(){
  source();val before=shell("pidof local.odin.validation");assertTrue(before.isNotEmpty())
  invoke("start",obj("sourcePackage" to "local.odin.validation","restartSource" to true));val end=SystemClock.uptimeMillis()+15000;while(SystemClock.uptimeMillis()<end && auto.rootInActiveWindow?.findAccessibilityNodeInfosByText("开始")?.isNotEmpty()!=true)SystemClock.sleep(150);assertTrue(auto.rootInActiveWindow?.findAccessibilityNodeInfosByText("开始")?.isNotEmpty()==true);assertEquals(before,shell("pidof local.odin.validation"));shell("input keyevent 4")
  waitFor{!UpscaleSession.enabled&&!UpscaleSession.cleaning};assertEquals(before,shell("pidof local.odin.validation"));assertTrue(shell("cmd game list-configs local.odin.validation").contains("Scaling:-1.0"));log("cancel-preserves-process",obj("before" to before,"after" to shell("pidof local.odin.validation"),"state" to main{UpscaleSession.snapshot()}))
 }
}
