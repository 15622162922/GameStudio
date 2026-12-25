package studio.handheld.sidebar.console

import android.view.KeyEvent
import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.*
import org.junit.Assert.*
import studio.handheld.sidebar.SidebarService
import java.io.FileInputStream

class Stage2BR3UiTest {
    @get:Rule val ui=createAndroidComposeRule<ConsoleActivity>()
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val s get()=UiStore.get(ui.activity)
    private fun key(code:Int){inst.sendKeyDownUpSync(code);ui.waitForIdle()}
    private fun focus(tag:String){ui.runOnIdle{ui.activity.window.decorView.requestFocusFromTouch()};ui.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.RequestFocus){it()};ui.onNodeWithTag(tag).assertIsFocused()}
    @Before fun setup(){inst.getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);ui.runOnIdle{s.dialog=null;s.textEditing=false;s.pluginTab=0;s.periphTab=0;s.recordingSettings=false;s.showRegisteredCards=false;s.runtime.restoreSidebar();if(SidebarService.instance?.isPanelVisible==true)SidebarService.instance!!.toggleConsole()}}
    @After fun cleanup(){ui.runOnIdle{if(SidebarService.instance?.isPanelVisible==true)SidebarService.instance!!.toggleConsole();s.runtime.restoreSidebar()}}
    @Test fun verticalNavigationNeverFallsIntoNeighbouringCard(){
        val cases=listOf(Triple("性能调节","性能策略",1250f),Triple("性能监控","HUD预设",1250f),Triple("外设与按键","RGB控制方式",1250f),Triple("画面强化","超分辨率",1250f))
        // First two stable workspace entry tags exercise large gaps between rows.
        for((page,tag,edge) in cases.take(2)){
            ui.onNodeWithTag("导航$page").performClick();focus(tag)
            repeat(12){key(KeyEvent.KEYCODE_DPAD_DOWN);val rect=ui.onNode(isFocused()).fetchSemanticsNode().boundsInRoot;assertTrue("$page crossed right: $rect",rect.left<edge)}
        }
        ui.onNodeWithTag("导航外设与按键").performClick();ui.runOnIdle{s.periphTab=3};focus("屏幕亮度")
        repeat(12){key(KeyEvent.KEYCODE_DPAD_DOWN);assertTrue(ui.onNode(isFocused()).fetchSemanticsNode().boundsInRoot.left<1100f)}
    }
    @Test fun allSevenWorkspacesKeepVerticalFocusInsideTheirCard(){
        val pages=s.runtime.consolePages.map{it.title}
        val panels=pages.map { mapOf("总览" to "风扇","性能调节" to "性能预设","散热控制" to "风扇模式","性能监控" to "悬浮显示","外设与按键" to "显示与音频","画面强化" to "超分辨率","插件中心" to "插件official.core").getValue(it) }
        for(page in pages.indices){
            ui.onNodeWithTag("导航${pages[page]}").performClick()
            if(pages[page]=="外设与按键")ui.runOnIdle{s.periphTab=3}
            ui.runOnIdle{ui.activity.window.decorView.requestFocusFromTouch()}
            val panel="列:${panels[page]}"
            val bounds=ui.onNodeWithTag(panel,useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
            val children=hasAnyAncestor(hasTestTag(panel)) and SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.Focused) and isEnabled()
            ui.onAllNodes(children,useUnmergedTree=true).onFirst().performSemanticsAction(SemanticsActions.RequestFocus){it()}
            repeat(14){
                key(KeyEvent.KEYCODE_DPAD_DOWN)
                val focused=ui.onNode(isFocused()).fetchSemanticsNode().boundsInRoot
                assertTrue("${pages[page]} escaped $bounds: $focused",focused.center.x>=bounds.left&&focused.center.x<=bounds.right)
            }
        }
    }
    @Test fun overviewFanModeAndInlineSlider(){
        ui.onNodeWithTag("导航总览").performClick()
        ui.waitUntil(12000){s.liveReady("fan")}
        ui.onNodeWithTag("首页风扇").performClick();ui.onNodeWithText("手动").performClick()
        ui.waitForIdle();ui.onNodeWithTag("首页风扇转速").assertIsDisplayed()
        focus("首页风扇");key(KeyEvent.KEYCODE_DPAD_DOWN);ui.onNodeWithTag("首页风扇转速").assertIsFocused()
        ui.onNodeWithTag("首页风扇转速").performSemanticsAction(SemanticsActions.SetProgress){it(36f)}
        ui.waitUntil(10000){!s.objectValue("fan").optBoolean("pending")&&s.number("fanSpeed")==36f}
        ui.onNodeWithTag("首页风扇").performClick();ui.onNodeWithText("原厂").performClick()
        ui.waitUntil(10000){!s.objectValue("fan").optBoolean("pending")&&s.text("fan")=="原厂"}
        ui.onNodeWithTag("首页风扇转速").assertDoesNotExist()
    }
    @Test fun firstShoulderAfterActualOverlayCloseWorksExactlyOnce(){
        val auto=inst.getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        fun shell(command:String)=FileInputStream(auto.executeShellCommand(command).fileDescriptor).bufferedReader().use{it.readText().trim()}
        if(SidebarService.instance==null){val enabled=shell("settings get secure enabled_accessibility_services");val others=enabled.split(':').filterNot{it.startsWith("studio.handheld.sidebar/")}.joinToString(":");shell("settings put secure enabled_accessibility_services $others");SystemClock.sleep(200);shell("settings put secure enabled_accessibility_services $enabled")}
        ui.waitUntil(5000){SidebarService.instance!=null}
        ui.onNodeWithTag("导航总览").performClick();focus("首页亮度")
        key(KeyEvent.KEYCODE_BUTTON_Y);SystemClock.sleep(350)
        inst.sendKeyDownUpSync(KeyEvent.KEYCODE_BUTTON_B);SystemClock.sleep(350)
        assertFalse(SidebarService.instance!!.isPanelVisible)
        key(KeyEvent.KEYCODE_BUTTON_R1);ui.runOnIdle{assertEquals(1,s.page)}
        key(KeyEvent.KEYCODE_BUTTON_L1);ui.runOnIdle{assertEquals(0,s.page)}
    }
}
