package studio.handheld.sidebar.console
import android.app.UiAutomation
import android.os.SystemClock
import android.view.KeyEvent
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Test
import org.junit.Assert.*
import studio.handheld.sidebar.SidebarService
import studio.handheld.sidebar.plugins.*
import java.io.*
import java.util.concurrent.*

/** Final release-device regression and restoration of this session's captured baseline. */
class Stage3BFinishTest {
 @Test fun deviceInputAndRestore(){
  val inst=InstrumentationRegistry.getInstrumentation();val c=inst.targetContext
  val auto=inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
  fun shell(cmd:String)=FileInputStream(auto.executeShellCommand(cmd).fileDescriptor).bufferedReader().use{it.readText().trim()}
  if(SidebarService.instance==null){val services=shell("settings get secure enabled_accessibility_services");try{shell("settings put secure enabled_accessibility_services "+services.split(':').filterNot{it.startsWith("studio.handheld.sidebar/")}.joinToString(":"));SystemClock.sleep(250)}finally{shell("settings put secure enabled_accessibility_services $services")}}
  var r:PackageRuntime?=null;inst.runOnMainSync{r=PackageRuntime.get(c);r!!.bootstrap()}
  val end=SystemClock.uptimeMillis()+15000;while((SidebarService.instance==null||r!!.snapshot("official.core/channel").optJSONObject("value")?.optBoolean("connected")!=true)&&SystemClock.uptimeMillis()<end)SystemClock.sleep(100)
  assertNotNull(SidebarService.instance)
  fun call(id:String,op:String="set",args:JSONObject=JSONObject()) {val latch=CountDownLatch(1);var error:Exception?=null;inst.runOnMainSync{r!!.dispatchAsync("official.core","bus.invoke",obj("capability" to "official.core/$id","operation" to op,"arguments" to args)){_,e->error=e;latch.countDown()}};assertTrue(latch.await(20,TimeUnit.SECONDS));error?.let{throw it}}
  for(id in listOf("framegen","upscale","recorder"))call(id,"stop")
  call("fan",args=obj("mode" to "原厂"));call("hud",args=obj("preset" to "关闭"));call("scope","select",obj("scope" to "global"));call("fps",args=obj("value" to 120))
  call("rgb",args=obj("left" to "#2BE0D8","right" to "#2BE0D8","brightness" to 50,"effect" to "常亮","sync" to true));call("displayColor","reset")
  call("brightness",args=obj("value" to 40));call("volume",args=obj("value" to (100.0*5/15)))
  call("upscale","configure",obj("lowResolution" to false))
  inst.runOnMainSync{r!!.restoreSidebar();SidebarService.instance?.let{if(it.isPanelVisible)it.toggleConsole()}}
  shell("am start -W -n studio.handheld.sidebar/.MainActivity --ei page 0");SystemClock.sleep(500)
  val device=shell("getevent -pl").split(Regex("add device \\d+: ")).first{it.contains("Xbox Wireless Controller")}.lineSequence().first().trim()
  try{shell("sendevent $device 3 1 30000");shell("sendevent $device 0 0 0");SystemClock.sleep(1050)}finally{shell("sendevent $device 3 1 0");shell("sendevent $device 0 0 0")}
  var page=0;inst.runOnMainSync{page=UiStore.get(c).page};assertTrue("Physical joystick must advance multiple pages: $page",page>=3)
  SystemClock.sleep(600);inst.runOnMainSync{assertEquals("No drift after centering",page,UiStore.get(c).page)}
  shell("am start -W -n studio.handheld.sidebar/.MainActivity --ei page 0");SystemClock.sleep(400)
  var beforeOverlay=0;inst.runOnMainSync{beforeOverlay=UiStore.get(c).page}
  inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BUTTON_Y);SystemClock.sleep(300);assertTrue(SidebarService.instance!!.isPanelVisible);inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BUTTON_B);SystemClock.sleep(200);assertFalse(SidebarService.instance!!.isPanelVisible);File(c.getExternalFilesDir(null),"s3b-window-before-r1.txt").writeText(shell("dumpsys window windows")+"\n"+shell("dumpsys activity activities"));inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BUTTON_R1);SystemClock.sleep(400);File(c.getExternalFilesDir(null),"s3b-window-after-r1.txt").writeText(shell("dumpsys window windows"));inst.runOnMainSync{val s=UiStore.get(c);val diagnostic=obj("page" to s.page,"textEditing" to s.textEditing,"popupDepth" to s.popupDepth,"editDepth" to s.editDepth,"dialog" to s.dialog,"navigateNull" to (s.navigatePage==null),"lastShoulder" to UiStore::class.java.getDeclaredField("lastShoulder").apply{isAccessible=true}.get(s).toString());File(c.getExternalFilesDir(null),"s3b-focus-diagnostic.json").writeText(diagnostic.toString());assertEquals(diagnostic.toString(),(beforeOverlay+1)%7,s.page)}
  inst.runOnMainSync{UiStore.get(c).page=0;r!!.core.flushProfiles()}
  val states=JSONObject();inst.runOnMainSync{for(id in listOf("rgb","displayColor","gamepad","performance","fan","hud","framegen","upscale","recorder","fps","brightness","volume"))states.put(id,r!!.snapshot("official.core/$id"))}
  states.put("physicalJoystick",obj("buildType" to studio.handheld.sidebar.BuildConfig.BUILD_TYPE,"device" to device,"heldMs" to 1050,"pageReached" to page,"centerStableMs" to 600,"firstShoulderAfterOverlay" to true))
  File(c.getExternalFilesDir(null),"s3b-release-restored.json").writeText(states.toString(2))
 }
}
