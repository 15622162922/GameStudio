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
import studio.handheld.sidebar.RecorderSession
import org.json.JSONObject
import java.io.File

class Stage3AUiTest {
 @get:Rule val ui=createAndroidComposeRule<ConsoleActivity>()
 private val inst=InstrumentationRegistry.getInstrumentation()
 private fun shot(name:String){ui.waitForIdle();SystemClock.sleep(350);inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES).takeScreenshot().also{b->File(ui.activity.getExternalFilesDir(null),"s3a-$name.png").outputStream().use{b.compress(Bitmap.CompressFormat.PNG,100,it)};b.recycle()}}
 @Test fun videoColumnAndLibrary(){
  ui.runOnIdle{val s=UiStore.get(ui.activity);s.openPage("extensions");s.extensionTab=1;s.dialog=null;RecorderSession.configure(JSONObject().put("resolution","720p").put("fps",30).put("codec","H.264").put("bitrateMbps",16))}
  ui.waitForIdle();ui.onNodeWithTag("画面来源 原始").performSemanticsAction(SemanticsActions.RequestFocus){it()}
  val left=ui.onNodeWithTag("列:视频参数").fetchSemanticsNode().boundsInRoot
  for(i in 0..5){inst.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);ui.waitForIdle();val nodes=ui.onAllNodes(isFocused()).fetchSemanticsNodes();assertTrue(nodes.isNotEmpty());nodes.forEach{assertTrue("Crossed video column: ${it.boundsInRoot}",it.boundsInRoot.center.x<left.right)}}
  shot("record-focus-chain");shot("record-workspace")
  ui.runOnIdle{UiStore.get(ui.activity).dialog="library"};ui.waitForIdle();shot("library")
  inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BUTTON_B);ui.waitForIdle();ui.runOnIdle{assertNull(UiStore.get(ui.activity).dialog)}
 }
 @Test fun deleteSpecifiedTestFileWithController(){
  val name=InstrumentationRegistry.getArguments().getString("deleteFileName")
  Assume.assumeTrue(name!=null&&name.startsWith("Odin_20261212_"))
  ui.runOnIdle{val s=UiStore.get(ui.activity);s.openPage("extensions");s.extensionTab=1;s.invoke("recorder","listFiles");s.dialog="library"}
  ui.waitUntil(5000){UiStore.get(ui.activity).recordings.any{it.optString("name")==name}}
  ui.onNodeWithTag("删除 $name").performScrollTo().performSemanticsAction(SemanticsActions.RequestFocus){it()}
  inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BUTTON_A);ui.waitForIdle();ui.onNodeWithText("确认删除").assertExists()
  ui.onNodeWithTag("确认删除").performSemanticsAction(SemanticsActions.RequestFocus){it()}
  inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BUTTON_A)
  ui.waitUntil(5000){UiStore.get(ui.activity).recordings.none{it.optString("name")==name}}
  shot("library-after-delete");inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BUTTON_B);ui.waitForIdle();ui.runOnIdle{assertNull(UiStore.get(ui.activity).dialog)}
 }
}
