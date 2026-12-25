package studio.handheld.sidebar.console
import android.app.UiAutomation
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.ui.semantics.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.*
import org.junit.Assert.*
import studio.handheld.sidebar.*
import studio.handheld.sidebar.plugins.*
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class Stage3BUiTest{
 @get:Rule val ui=createAndroidComposeRule<ConsoleActivity>()
 private val inst=InstrumentationRegistry.getInstrumentation()
 private val s get()=UiStore.get(ui.activity)
 private fun shot(name:String){ui.waitForIdle();SystemClock.sleep(400);inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES).takeScreenshot().also{b->File(ui.activity.getExternalFilesDir(null),"s3b-$name.png").outputStream().use{b.compress(Bitmap.CompressFormat.PNG,100,it)};b.recycle()}}
 @Before fun setup(){val auto=inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
 fun shell(c:String)=java.io.FileInputStream(auto.executeShellCommand(c).fileDescriptor).bufferedReader().use{it.readText().trim()}
 if(SidebarService.instance==null){val services=shell("settings get secure enabled_accessibility_services");try{shell("settings put secure enabled_accessibility_services "+services.split(':').filterNot{it.startsWith("studio.handheld.sidebar/")}.joinToString(":"));SystemClock.sleep(250)}finally{shell("settings put secure enabled_accessibility_services $services")}}
 ui.waitUntil(10000){SidebarService.instance!=null};ui.runOnIdle{s.dialog=null;s.textEditing=false;s.showRegisteredCards=false;s.runtime.restoreSidebar();SidebarService.instance?.let{if(it.isPanelVisible)it.toggleConsole()}}}
 @After fun cleanup(){ui.runOnIdle{SidebarService.instance?.let{if(it.isPanelVisible)it.toggleConsole()};s.runtime.restoreSidebar();s.page=0}}
 @Test fun workspacesAndFocus(){
  ui.runOnIdle{s.page=0};shot("01-overview")
  ui.runOnIdle{s.openPage("peripherals");s.periphTab=0};shot("02-rgb")
  ui.runOnIdle{s.periphTab=1};shot("03-display-color")
  ui.runOnIdle{s.periphTab=2};shot("04-input")
  ui.runOnIdle{s.periphTab=3};shot("05-haptics")
  ui.runOnIdle{s.goTo(4);s.recordingSettings=false};shot("06-enhancement")
  ui.onNodeWithTag("超分辨率").performSemanticsAction(SemanticsActions.RequestFocus){it()}
  val left=ui.onNodeWithTag("列:画面增强").fetchSemanticsNode().boundsInRoot
  repeat(7){inst.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);ui.waitForIdle();val focus=ui.onAllNodes(isFocused()).fetchSemanticsNodes();assertTrue(focus.isNotEmpty());focus.forEach{assertTrue(it.boundsInRoot.center.x<left.right)}}
  ui.runOnIdle{s.openPage("peripherals");s.periphTab=2}
  ui.onNodeWithTag("选择按键 START").performSemanticsAction(SemanticsActions.RequestFocus){it()}
  val input=ui.onNodeWithTag("列:选择按键").fetchSemanticsNode().boundsInRoot
  repeat(7){inst.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);ui.waitForIdle();ui.onAllNodes(isFocused()).fetchSemanticsNodes().forEach{assertTrue(it.boundsInRoot.center.x<input.right)}}
 }
 @Test fun realSidebarAndWebFit(){
  ui.runOnIdle{s.page=0};inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BUTTON_Y);SystemClock.sleep(400);assertTrue(SidebarService.instance!!.isPanelVisible)
  repeat(4){inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BUTTON_R1);SystemClock.sleep(100)};shot("07-official-peripherals")
  inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BUTTON_B);SystemClock.sleep(300);if(SidebarService.instance!!.isPanelVisible)inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BUTTON_B)
  inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BUTTON_R1);ui.waitForIdle();assertEquals(1,s.page)
  lateinit var host:ConsoleOverlayHost;lateinit var surface:WebPluginSurface
  ui.runOnIdle{s.runtime.context.assets.open("plugins/community.lightgrid.hplugin").use{s.runtime.installZip(it,"asset:community.lightgrid.hplugin")};s.runtime.setEnabled("community.lightgrid",true);s.runtime.bindSlot("community.lightgrid/sidebar");host=SidebarService::class.java.getDeclaredField("consoleHost").apply{isAccessible=true}.get(SidebarService.instance) as ConsoleOverlayHost;host.toggle();surface=ConsoleOverlayHost::class.java.getDeclaredField("webSurface").apply{isAccessible=true}.get(host) as WebPluginSurface}
  ui.waitUntil(10000){surface.ready};SystemClock.sleep(400);shot("08-lightgrid")
  val latch=CountDownLatch(1);var result="";ui.runOnIdle{surface.web.evaluateJavascript("JSON.stringify({footer:document.querySelector('footer').getBoundingClientRect().bottom,panel:document.querySelector('.shell').getBoundingClientRect().bottom,height:innerHeight,rgb:document.getElementById('rgbToggle').textContent})"){result=it;latch.countDown()}}
  assertTrue(latch.await(5,TimeUnit.SECONDS));File(ui.activity.getExternalFilesDir(null),"s3b-web-layout.json").writeText(result)
  ui.runOnIdle{host.closeNow();s.runtime.restoreSidebar()}
 }
}
