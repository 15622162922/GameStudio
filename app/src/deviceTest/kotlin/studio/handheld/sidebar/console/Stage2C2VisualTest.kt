package studio.handheld.sidebar.console

import android.app.UiAutomation
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.*
import studio.handheld.sidebar.*
import studio.handheld.sidebar.plugins.PackageRuntime
import java.io.File

class Stage2C2VisualTest {
 @get:Rule val ui=createAndroidComposeRule<ConsoleActivity>()
 private val inst=InstrumentationRegistry.getInstrumentation()
 @Before fun reconnect(){val auto=inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);fun shell(cmd:String)=java.io.FileInputStream(auto.executeShellCommand(cmd).fileDescriptor).bufferedReader().use{it.readText().trim()}
 if(SidebarService.instance==null){val enabled=shell("settings get secure enabled_accessibility_services");val others=enabled.split(':').filterNot{it.startsWith("studio.handheld.sidebar/")}.joinToString(":");try{shell("settings put secure enabled_accessibility_services $others");SystemClock.sleep(250)}finally{shell("settings put secure enabled_accessibility_services $enabled")}};ui.waitUntil(10000){SidebarService.instance!=null}}
 private fun shot(name:String){ui.waitForIdle();SystemClock.sleep(350);val image=inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES).takeScreenshot();val dir=File(ui.activity.getExternalFilesDir(null),"c2-ui");dir.mkdirs();File(dir,"$name.png").outputStream().use{image.compress(Bitmap.CompressFormat.PNG,100,it)};image.recycle()}
 @After fun close(){ui.runOnIdle{SidebarService.instance?.let{if(it.isPanelVisible)it.toggleConsole()}}}
 @Test fun workspacesAndNativeSidebar(){
  ui.runOnIdle{PackageRuntime.get(ui.activity).restoreSidebar();FrameSession.stop(ui.activity);UpscaleSession.stop(ui.activity)}
  for(page in UiStore.get(ui.activity).pageIds.indices){ui.runOnIdle{val s=UiStore.get(ui.activity);s.page=page;s.recordingSettings=false;s.periphTab=0;s.pluginTab=0};ui.waitForIdle();shot("console-$page")}
  ui.runOnIdle{UiStore.get(ui.activity).goTo(4)};ui.waitForIdle()
  ui.onNodeWithTag("超分辨率 关闭").performClick()
  // Directional chain through newly enabled controls remains inside the left panel.
  inst.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);inst.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);shot("console-enhancement-focus")
  ui.runOnIdle{SidebarService.instance!!.toggleConsole()};SystemClock.sleep(400)
  for(page in 0..5){java.io.FileInputStream(inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES).executeShellCommand("input tap 1315 ${114+page*72}").fileDescriptor).use{it.readBytes()};shot("sidebar-$page")}
  inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BUTTON_B);SystemClock.sleep(350);inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BUTTON_R1);shot("console-return-shoulder")
 }
}
