package studio.handheld.sidebar.console

import android.view.KeyEvent
import android.os.SystemClock
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.*
import org.junit.Assert.*
import java.io.File

@OptIn(ExperimentalTestApi::class)
class Stage2AUiTest {
    @get:Rule val ui=createAndroidComposeRule<ConsoleActivity>()
    private val store get()=UiStore.get(ui.activity)
    @Before fun prepare(){
        InstrumentationRegistry.getInstrumentation().getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        ui.runOnIdle{store.dialog=null;store.showRegisteredCards=false;store.textEditing=false;store.search="";store.pluginTab=0;listOf("community.quick","community.launcher","community.media").forEach{store.runtime.setEnabled(it,true)}}
    }
    @Test fun registeredCardsAndPluginCenterKeepGamepadEntry() {
        ui.onNodeWithTag("导航插件中心").performClick()
        ui.onNodeWithTag("导航插件中心").performKeyInput{pressKey(androidx.compose.ui.input.key.Key.DirectionRight)}
        ui.waitForIdle()
        ui.onNode(hasTestTag("设置") and hasAnyAncestor(hasTestTag("列:插件community.quick"))).performClick()
        ui.onNodeWithText("一键预设").assertIsDisplayed()
        ui.onNodeWithTag("返回列表").performClick()
        ui.onNodeWithTag("导航外设与按键").performClick()
        ui.onNodeWithTag("插件卡片").performClick()
        ui.onNodeWithText("显示快捷").assertIsDisplayed()
        ui.onNodeWithTag("导航插件中心").performClick()
        ui.onNodeWithText("官方基础套件").assertIsDisplayed()
        ui.onNodeWithText("轻格侧栏").assertIsDisplayed()
        ui.onNodeWithTag("槽位绑定").performClick()
        ui.onNodeWithTag("导航插件中心").performKeyInput{pressKey(androidx.compose.ui.input.key.Key.DirectionRight)}
        ui.waitForIdle()
        ui.onNodeWithTag("侧栏插件").assertIsDisplayed()
    }
    @Test fun automaticWindowFocusDoesNotChangeSelectedPage() {
        ui.onNodeWithTag("导航插件中心").performClick()
        ui.runOnIdle { ui.activity.window.decorView.requestFocusFromTouch() }
        ui.onNodeWithTag("导航总览").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus){it()}
        ui.waitForIdle()
        ui.runOnIdle { assertEquals("plugins",store.activeId) }
        ui.onNodeWithTag("导航插件中心").assertIsFocused()
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP)
        ui.waitForIdle()
        ui.runOnIdle { assertEquals(store.pageIds[store.pageIds.lastIndex-1],store.activeId) }
    }
    @Test fun repeatedUpStopsAtHomeButFreshUpEntersScope() {
        ui.onNodeWithTag("导航总览").performClick()
        val instrument=InstrumentationRegistry.getInstrumentation()
        ui.runOnIdle { ui.activity.window.decorView.requestFocusFromTouch() }
        ui.onNodeWithTag("导航总览").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus){it()}
        ui.onNodeWithTag("导航总览").assertIsFocused()
        instrument.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN)
        ui.waitForIdle()
        ui.onNodeWithTag("导航性能调节").assertIsFocused()
        instrument.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP)
        ui.waitForIdle()
        ui.onNodeWithTag("导航总览").assertIsFocused()
        repeat(5){ui.runOnIdle{ui.activity.dispatchKeyEvent(KeyEvent(0L,SystemClock.uptimeMillis(),KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_UP,1));ui.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP,KeyEvent.KEYCODE_DPAD_UP))}}
        ui.onNodeWithTag("导航总览").assertIsFocused()
        instrument.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP)
        ui.waitForIdle()
        ui.onNodeWithTag("配置作用域").assertIsFocused()
    }
    @Test fun toolbarIsGatedAndEveryItemExitsWithDownOrBack() {
        val instrument=InstrumentationRegistry.getInstrumentation()
        val tags=listOf("配置作用域","顶部辅助","顶部权限","顶部更新")
        fun key(code:Int){instrument.sendKeyDownUpSync(code);ui.waitForIdle()}
        ui.onNodeWithTag("导航总览").performClick()
        ui.runOnIdle{ui.activity.window.decorView.requestFocusFromTouch()}
        ui.onNodeWithTag("导航总览").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus){it()}
        for(exit in listOf(KeyEvent.KEYCODE_DPAD_DOWN,KeyEvent.KEYCODE_BUTTON_B)){
            for(index in tags.indices){
                for(tag in tags){
                    ui.onNodeWithTag(tag).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus){it()}
                    ui.onNodeWithTag(tag).assertIsNotFocused()
                }
                ui.onNodeWithTag("导航总览").assertIsFocused()
                key(KeyEvent.KEYCODE_DPAD_UP)
                repeat(index){key(KeyEvent.KEYCODE_DPAD_RIGHT)}
                ui.onNodeWithTag(tags[index]).assertIsFocused()
                key(exit)
                ui.onNodeWithTag("导航总览").assertIsFocused()
            }
        }
        key(KeyEvent.KEYCODE_DPAD_UP)
        repeat(1){key(KeyEvent.KEYCODE_DPAD_RIGHT)}
        for(index in 0 downTo 0){key(KeyEvent.KEYCODE_DPAD_LEFT);ui.onNodeWithTag(tags[index]).assertIsFocused()}
        key(KeyEvent.KEYCODE_BUTTON_A)
        ui.onNodeWithTag("配置作用域 菜单").assertIsDisplayed()
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        ui.onNodeWithTag("配置作用域 菜单").assertIsDisplayed()
        key(KeyEvent.KEYCODE_BUTTON_B)
        ui.onNodeWithTag("配置作用域").assertIsFocused()
        key(KeyEvent.KEYCODE_BUTTON_B)
        ui.onNodeWithTag("导航总览").assertIsFocused()
    }
}
