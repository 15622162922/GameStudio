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

class Stage2C1Test {
 private val inst=InstrumentationRegistry.getInstrumentation()
 private val ctx get()=inst.targetContext
 private lateinit var r:PackageRuntime
 private lateinit var auto:UiAutomation
 private fun <T> main(block:()->T):T{var v:T?=null;var failure:Throwable?=null;inst.runOnMainSync{try{v=block()}catch(t:Throwable){failure=t}};failure?.let{throw it};@Suppress("UNCHECKED_CAST")return v as T}
 private fun shell(cmd:String)=FileInputStream(auto.executeShellCommand(cmd).fileDescriptor).bufferedReader().use{it.readText().trim()}
 private fun waitFor(ms:Long=15000,test:()->Boolean){val end=SystemClock.uptimeMillis()+ms;while(SystemClock.uptimeMillis()<end){if(main(test))return;SystemClock.sleep(60)};assertTrue("Timed out: ${main{value("framegen")}}",main(test))}
 private fun value(id:String)=r.snapshot("official.core/$id").optJSONObject("value")?:JSONObject()
 private fun invoke(op:String,args:JSONObject=JSONObject(),caller:String="official.core"):JSONObject{val latch=CountDownLatch(1);var v:Any?=null;var e:Exception?=null;main{r.dispatchAsync(caller,"bus.invoke",obj("capability" to "official.core/framegen","operation" to op,"arguments" to args)){out,err->v=out;e=err;latch.countDown()}};assertTrue(latch.await(20,TimeUnit.SECONDS));e?.let{throw it};return v as JSONObject}
 private fun log(name:String,v:Any){File(ctx.getExternalFilesDir(null),"c1-$name.json").writeText(v.toString())}
 @Before fun setup(){
  auto=inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
  if(main{SidebarService.instance==null}){val enabled=shell("settings get secure enabled_accessibility_services");val others=enabled.split(':').filterNot{it.startsWith("studio.handheld.sidebar/")}.joinToString(":");try{shell("settings put secure enabled_accessibility_services $others");SystemClock.sleep(250)}finally{shell("settings put secure enabled_accessibility_services $enabled")}}
  waitFor{SidebarService.instance!=null};main{r=PackageRuntime.get(ctx);r.bootstrap();ctx.assets.open("plugins/community.lightgrid.hplugin").use{r.installZip(it,"asset:community.lightgrid.hplugin")};r.setEnabled("community.lightgrid",true);r.restoreSidebar()}
  waitFor{value("channel").optBoolean("connected")};invoke("stop");waitFor{FrameGeneration.instance==null}
 }
 @After fun cleanup(){runCatching{invoke("stop")};main{FrameSession.pause("test",false);r.restoreSidebar();SidebarService.instance?.let{if(it.isPanelVisible)it.toggleConsole()}};shell("am start -n studio.handheld.sidebar/.MainActivity")}
 @Test fun detailedCapabilitiesAndPublicConfig(){
  waitFor{value("batteryDetails").has("voltageMv")&&value("display").has("supportedModes")}
  val memory=main{value("memoryDetails")};assertEquals(memory.getLong("totalBytes"),memory.getLong("usedBytes")+memory.getLong("availableBytes"));assertTrue(memory.getLong("totalBytes")>0)
  invoke("configure",obj("backend" to "LSFG","multiplier" to 4),"community.lightgrid")
  assertEquals("LSFG",main{value("framegen").getString("backend")});assertEquals(4,main{value("framegen").getInt("multiplier")})
  log("telemetry",main{obj("battery" to value("batteryDetails"),"display" to value("display"),"memory" to memory,"framegen" to value("framegen"))})
 }
 private fun grantCapture(){
  val end=SystemClock.uptimeMillis()+25000
  while(SystemClock.uptimeMillis()<end){
   if(main{FrameGeneration.running})return
   val root=auto.rootInActiveWindow
   if(root!=null&&root.packageName?.toString()=="com.android.systemui"){val candidates=listOf("开始","立即开始","开始录制","开始共享","Start now","Start recording","Start sharing")
    for(text in candidates){for(n in root.findAccessibilityNodeInfosByText(text)){if(n.text?.toString()==text&&n.isClickable&&n.isEnabled)n.performAction(AccessibilityNodeInfo.ACTION_CLICK)}}
   }
   SystemClock.sleep(300)
  };assertTrue("Consent or startup failed: ${main{value("framegen")}}",main{FrameGeneration.running})
 }
 private fun outputImage(name:String){
  val bitmap=Bitmap.createBitmap(1920,1080,Bitmap.Config.ARGB_8888);val latch=CountDownLatch(1);var result=-1
  main{val field=FrameGeneration::class.java.getDeclaredField("output").apply{isAccessible=true};val view=field.get(FrameGeneration.instance) as SurfaceView;PixelCopy.request(view.holder.surface,bitmap,{result=it;latch.countDown()},Handler(Looper.getMainLooper()))}
  assertTrue(latch.await(5,TimeUnit.SECONDS));assertEquals(PixelCopy.SUCCESS,result)
  FileOutputStream(File(ctx.getExternalFilesDir(null),"c1-$name.png")).use{bitmap.compress(Bitmap.CompressFormat.PNG,100,it)};bitmap.recycle()
 }
 private fun prepareSource(){shell("am start -W -f 0x10008000 -n local.odin.validation/.MainActivity");waitFor{value("foreground").optString("package")=="local.odin.validation"}}
 @Test fun webButtonsAndConsentCancellation(){
  prepareSource()
  lateinit var host:ConsoleOverlayHost
  lateinit var surface:WebPluginSurface
  var hostCreated=false
  try{
   main{r.bindSlot("community.lightgrid/sidebar");host=SidebarService::class.java.getDeclaredField("consoleHost").apply{isAccessible=true}.get(SidebarService.instance) as ConsoleOverlayHost;hostCreated=true;host.toggle();surface=ConsoleOverlayHost::class.java.getDeclaredField("webSurface").apply{isAccessible=true}.get(host) as WebPluginSurface}
   waitFor{surface.ready};SystemClock.sleep(350)
   fun js(code:String){main{surface.web.evaluateJavascript(code,null)};SystemClock.sleep(250)}
   js("document.getElementById('fgBackend').click()")
   js("document.getElementById('fgMultiplier').click()")
   js("document.getElementById('fgToggle').click()")
   waitFor{FrameSession.phase=="awaitingConsent"};grantCapture();waitFor{FrameSession.phase=="running"};SystemClock.sleep(2500)
   main{host.toggle();surface=ConsoleOverlayHost::class.java.getDeclaredField("webSurface").apply{isAccessible=true}.get(host) as WebPluginSurface};waitFor{FrameSession.phase=="paused"&&surface.ready};SystemClock.sleep(700)
   auto.takeScreenshot().also{image->FileOutputStream(File(ctx.getExternalFilesDir(null),"c1-web-sidebar.png")).use{image.compress(Bitmap.CompressFormat.PNG,100,it)};image.recycle()}
   js("document.getElementById('fgToggle').click()")
   waitFor{FrameGeneration.instance==null&&!FrameSession.enabled};log("web",main{value("framegen")})
   main{host.closeNow()}
   invoke("requestConsent",obj("sourcePackage" to "local.odin.validation"));SystemClock.sleep(1000);shell("input keyevent 4")
   waitFor{FrameSession.consent=="denied"&&!FrameSession.enabled};log("denied",main{value("framegen")})
  }finally{main{if(hostCreated)host.closeNow();r.restoreSidebar()}}
 }
 @Test fun backgroundSwitchStopsProjection(){
  for(sidebarOpen in listOf(false,true)){
   prepareSource();invoke("start",obj("sourcePackage" to "local.odin.validation"));grantCapture();SystemClock.sleep(1000)
   if(sidebarOpen){main{SidebarService.instance!!.toggleConsole()};waitFor{FrameSession.phase=="paused"}}
   shell("am start -a android.settings.SETTINGS");waitFor{FrameGeneration.instance==null&&!FrameSession.enabled}
   assertFalse(shell("dumpsys media_projection").contains("studio.handheld.sidebar"));log(if(sidebarOpen)"background-with-sidebar"else"background",main{value("framegen")})
   main{if(SidebarService.instance?.isPanelVisible==true)SidebarService.instance!!.toggleConsole()}
  }
 }
 @Test fun consoleConsentHandoffIgnoresForeignOverlays(){
  prepareSource();shell("am start -W -n studio.handheld.sidebar/.MainActivity --ei page 4 --ei tab 0");SystemClock.sleep(700)
  // Physical UI coordinates at this device's verified 1920x1080 layout, not a bus shortcut.
  shell("input tap 1063 632");waitFor{FrameSession.phase=="awaitingConsent"};grantCapture();SystemClock.sleep(1800)
  main{
   val event=android.view.accessibility.AccessibilityEvent.obtain(android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
   event.packageName="com.panghu.Odinthor";event.className="android.widget.LinearLayout"
   SidebarService.instance!!.onAccessibilityEvent(event);event.recycle()
  }
  SystemClock.sleep(1500)
  assertEquals("running",main{value("framegen").getString("state")})
  assertEquals("local.odin.validation",main{value("foreground").getString("package")})
  log("console-handoff",main{value("framegen")})
 }
 @Test fun helperLossStopsProjection(){
  // Run separately, last. Host script reactivates only this project's USB helper afterward.
  Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("destructiveProbe")=="true")
  prepareSource();invoke("start",obj("sourcePackage" to "local.odin.validation"));grantCapture();SystemClock.sleep(1000)
  val rows=shell("ps -A -o PID,ARGS").lineSequence().filter{it.contains("app_process /system/bin studio.handheld.sidebar.ShellBridge ")}.toList()
  assertEquals(1,rows.size);val pid=rows.single().trim().substringBefore(' ').toInt();shell("kill $pid")
  waitFor(25000){FrameGeneration.instance==null&&!FrameSession.enabled};assertFalse(shell("dumpsys media_projection").contains("studio.handheld.sidebar"));log("helper-loss",main{value("framegen")})
 }
 @Test fun hostDeathProbeStart(){
  // Host invokes am force-stop after the ready marker, so this deliberately has no JUnit PASS.
  Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("destructiveProbe")=="true")
  prepareSource();invoke("start",obj("backend" to "WFG","multiplier" to 2,"sourcePackage" to "local.odin.validation"));grantCapture()
  SystemClock.sleep(2500);shell("cmd game set --fps 30 local.odin.validation")
  main{r.core.invoke("official.core","hud","set",obj("preset" to "标准","position" to "左下","layout" to "横向条","scale" to "标准","transient" to true)){_,e->assertNull(e)}}
  waitFor{value("hud").optBoolean("running")&&value("framegen").optDouble("outputFps",0.0)>0};SystemClock.sleep(3000)
  assertEquals("HUD must not stop capture", "running",main{value("framegen").getString("state")})
  waitFor{value("framegen").optDouble("sourceFps",0.0)>0 && value("framegen").optDouble("outputFps",0.0)>0}
  main{
   val pair=value("framegen")
   val game=pair.getJSONObject("sourceFrames").getDouble("fps")
   val output=pair.getJSONObject("outputFrames").getDouble("fps")
   assertEquals("${Math.round(game)} → ${Math.round(output)} FPS",r.core.metricValues()[0])
  }
  auto.takeScreenshot().also{image->FileOutputStream(File(ctx.getExternalFilesDir(null),"c1-running-hud.png")).use{image.compress(Bitmap.CompressFormat.PNG,100,it)};image.recycle()}
  log("host-death-ready",main{obj("framegen" to value("framegen"),"hud" to value("hud"))});SystemClock.sleep(60000)
 }
 @Test fun accessibilityServiceExitCleansSession(){
  Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("destructiveProbe")=="true")
  prepareSource();invoke("start",obj("sourcePackage" to "local.odin.validation"));grantCapture()
  val enabled=shell("settings get secure enabled_accessibility_services")
  val others=enabled.split(':').filterNot{it.startsWith("studio.handheld.sidebar/")}.joinToString(":")
  try{
   shell("settings put secure enabled_accessibility_services $others")
   waitFor{SidebarService.instance==null&&FrameGeneration.instance==null&&!FrameSession.enabled}
   assertTrue("Stopped sessions must not expose late native timings",main{FrameSession.snapshot().isNull("processingMs")})
   val projection=shell("dumpsys media_projection");assertFalse(projection.contains("studio.handheld.sidebar"))
   assertFalse(shell("dumpsys window windows").contains("Sidebar Frame Output"))
   log("service-exit",obj("framegen" to main{value("framegen")},"projection" to projection,"remainingServices" to shell("settings get secure enabled_accessibility_services")))
  }finally{shell("settings put secure enabled_accessibility_services $enabled");waitFor{SidebarService.instance!=null}}
 }
 @Test fun generationMatrixPauseAndCleanup(){
  val result=JSONArray()
  shell("am start -W -f 0x10008000 -n local.odin.validation/.MainActivity")
  waitFor{value("foreground").optString("package")=="local.odin.validation"}
  shell("cmd game set --fps 30 local.odin.validation")
  invoke("start",obj("backend" to "WFG","multiplier" to 2,"sourcePackage" to "local.odin.validation"),"community.lightgrid");grantCapture()
  // Returning from consent can re-apply the saved app profile. Set the test cap after that handoff.
  SystemClock.sleep(2500)
  for(sourceCap in listOf(30,60)){
  shell("cmd game set --fps $sourceCap local.odin.validation")
  for((backend,multiplier) in listOf("WFG" to 2,"WFG" to 4,"LSFG" to 2,"LSFG" to 4)){
   invoke("configure",obj("backend" to backend,"multiplier" to multiplier),"community.lightgrid");SystemClock.sleep(4000)
   val samples=JSONArray();repeat(8){SystemClock.sleep(1000);samples.put(main{obj("framegen" to value("framegen"),"sourceFrames" to value("frames"))})}
   assertEquals("running",main{value("framegen").getString("state")});assertTrue(main{value("framegen").optDouble("outputFps",0.0)}>0)
   outputImage("$sourceCap-$backend-$multiplier");result.put(obj("sourceCap" to sourceCap,"configuration" to shell("cmd game list-configs local.odin.validation"),"backend" to backend,"multiplier" to multiplier,"samples" to samples));log("matrix",result)
  }
  }
  main{FrameSession.pause("test",true);SidebarService.instance!!.toggleConsole()};waitFor{value("framegen").getJSONArray("pauseReasons").length()==2}
  main{SidebarService.instance!!.toggleConsole()};waitFor{value("framegen").getJSONArray("pauseReasons").length()==1};assertEquals("paused",main{value("framegen").getString("state")})
  main{FrameSession.pause("test",false)};waitFor{value("framegen").getString("state")=="running"};SystemClock.sleep(1800)
  shell("input keyevent 223");waitFor{FrameGeneration.instance==null&&!FrameSession.enabled}
  assertFalse(shell("dumpsys media_projection").contains("studio.handheld.sidebar"));assertFalse(shell("dumpsys window windows").contains("Sidebar Frame Output"))
  log("cleanup",obj("framegen" to main{value("framegen")},"projection" to shell("dumpsys media_projection")))
  shell("input keyevent 224");shell("input keyevent 96")
 }
}
