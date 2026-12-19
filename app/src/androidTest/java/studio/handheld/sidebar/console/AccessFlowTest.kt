package studio.handheld.sidebar.console

import android.view.KeyEvent
import android.app.UiAutomation
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.*

class AccessFlowTest {
    @get:Rule val ui=createAndroidComposeRule<ConsoleActivity>()
    private val instrument=InstrumentationRegistry.getInstrumentation()
    @Before fun reset(){
        instrument.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        ui.runOnIdle { UiStore.get(ui.activity).dialog=null }
        ui.waitForIdle()
    }
    private fun press(k:Int) { instrument.sendKeyDownUpSync(k);ui.waitForIdle() }
    private fun isolated() = ui.activity.packageName.endsWith(".accesscheck") ||
        android.os.Build.HARDWARE in setOf("ranchu", "goldfish")

    @Test fun genericEmulatorShowsRealDeviceAndFanState() {
        Assume.assumeTrue(android.os.Build.HARDWARE in setOf("ranchu", "goldfish"))
        ui.onNodeWithText(android.os.Build.MODEL.trim()).assertIsDisplayed()
        ui.onNodeWithText("Android ${android.os.Build.VERSION.RELEASE} · ", substring=true).assertIsDisplayed()
        ui.onNodeWithText("风扇控制不可用").assertIsDisplayed()
    }

    @Test fun statusPanelIsReachableAndDismissible(){
        ui.onNodeWithTag("顶部权限").performClick()
        ui.onNodeWithTag("侧栏主操作").assertIsDisplayed().assertIsFocused()
        ui.onNodeWithTag("权限电池优化").assertIsDisplayed()
        ui.onNodeWithTag("权限修改系统设置").assertIsDisplayed()
        ui.onNodeWithTag("权限通知使用权").assertIsDisplayed()
        ui.onNodeWithTag("权限发送通知").assertIsDisplayed()
        ui.onNodeWithTag("权限重新检测").performClick()
        ui.onNodeWithText("已复查",substring=true).assertIsDisplayed()
        press(KeyEvent.KEYCODE_BUTTON_B)
        ui.onNodeWithTag("侧栏主操作").assertDoesNotExist()
    }

    @Test fun buttonYOpensSetupWithoutRequestingAccess(){
        Assume.assumeTrue(studio.handheld.sidebar.SidebarService.instance==null)
        press(KeyEvent.KEYCODE_BUTTON_Y)
        ui.onNodeWithTag("侧栏主操作").assertIsDisplayed()
        ui.onNodeWithTag("权限完成").performClick()
        ui.onNodeWithTag("侧栏主操作").assertDoesNotExist()
    }
    @Test fun hiddenTaskCanBeRestored(){
        Assume.assumeTrue(isolated())
        ui.onNodeWithTag("顶部权限").performClick()
        ui.onNodeWithTag("权限隐藏最近任务卡片").performClick()
        ui.onNodeWithText("已隐藏").assertIsDisplayed()
        ui.onNodeWithTag("权限隐藏最近任务卡片").performClick()
        ui.onNodeWithText("显示中").assertIsDisplayed()
        ui.onNodeWithTag("权限完成").performClick()
    }

    @Test fun reloadKeepsPanelAndCanSkip(){
        ui.onNodeWithTag("顶部权限").performClick()
        ui.activityRule.scenario.recreate()
        ui.waitForIdle()
        ui.onNodeWithTag("侧栏主操作").assertIsDisplayed()
        ui.onNodeWithTag("权限完成").performClick()
        ui.onNodeWithTag("侧栏主操作").assertDoesNotExist()
    }
    @Test fun previousConnectionDoesNotPretendToBeGranted(){
        val activity=ui.activity
        Assume.assumeTrue(isolated())
        Assume.assumeTrue(studio.handheld.sidebar.SidebarService.instance==null)
        // Only seed the test app history, leaving Android accessibility untouched.
        ui.runOnIdle {
            AccessPolicy.recordConnection(activity)
            activity.onNewIntentForTest()
        }
        ui.onNodeWithText("恢复游戏内侧栏").assertIsDisplayed()
        ui.onNodeWithText("无障碍未开启").assertIsDisplayed()
        ui.onNodeWithTag("权限完成").performClick()
        ui.runOnIdle { activity.onNewIntentForTest() }
        ui.onNodeWithTag("侧栏主操作").assertDoesNotExist()
    }

    private fun ConsoleActivity.onNewIntentForTest() {
        instrument.callActivityOnNewIntent(this,android.content.Intent(intent).putExtra("consoleLaunch",true))
    }
}
