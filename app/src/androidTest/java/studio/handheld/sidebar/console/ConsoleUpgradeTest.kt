package studio.handheld.sidebar.console

import android.content.Context
import android.os.Build
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Preference and package mutations belong on the disposable emulator only. */
class ConsoleUpgradeTest {
    @get:Rule val ui = createAndroidComposeRule<ConsoleActivity>()
    private val store get() = UiStore.get(ui.activity)

    @Before fun start() {
        assumeTrue(Build.HARDWARE in setOf("ranchu", "goldfish"))
        ui.runOnIdle { store.page = 0 }
    }

    @Test fun pinnedControlSurvivesRemovalAndReturnOfItsProvider() {
        val id = "community.quick"
        val runtime = store.runtime
        val previous = requireNotNull(runtime.get(id)).enabled
        val oldSlot = store.pinnedCard
        try {
            ui.runOnIdle { runtime.setEnabled(id, true) }
            ui.onNodeWithTag("管理").performClick()
            ui.onNodeWithTag("固定$id/volume").performScrollTo().performClick()
            ui.runOnIdle {
                val prefs = ui.activity.getSharedPreferences("console_ui_preview", Context.MODE_PRIVATE)
                assertEquals("$id/volume", prefs.getString("homeCard", null))
                assertEquals("$id/volume", store.pinnedCard)
            }
            ui.onNodeWithTag("首页音量").assertDoesNotExist()
            ui.runOnIdle { runtime.setEnabled(id, false) }
            ui.onNodeWithTag("首页音量").assertIsDisplayed()
            ui.runOnIdle { runtime.setEnabled(id, true) }
            ui.onNodeWithTag("首页音量").assertDoesNotExist()
            ui.onNodeWithTag("管理").performClick()
            ui.onNodeWithTag("媒体音量").performClick()
            ui.runOnIdle { assertNull(store.pinnedCard) }
            ui.onNodeWithTag("首页音量").assertIsDisplayed()
        } finally {
            ui.runOnIdle {
                store.dialog = null
                store.pinCard(oldSlot)
                runtime.setEnabled(id, previous)
            }
        }
    }

    @Test fun monitorPositionsColorsAndTransparentBackground() {
        val keys = listOf("hudPosition", "hudScale", "hudOpacity", "hudColor")
        val before = keys.associateWith { store.text(it) }
        try {
            ui.runOnIdle { store.openPage("monitor") }
            for (position in listOf("左上", "顶部", "右上", "左下", "底部", "右下")) {
                ui.onNodeWithTag("HUD位置 $position").performClick()
                ui.runOnIdle { assertEquals(position, store.text("hudPosition")) }
            }
            ui.onNodeWithTag("HUD缩放 大 150%").performClick()
            ui.onNodeWithTag("HUD字体颜色 单色").performClick()
            ui.runOnIdle {
                assertEquals("大", store.text("hudScale"))
                assertEquals("单色", store.text("hudColor"))
                store.set("hudOpacity", 0)
            }
            ui.onNodeWithTag("HUD字体颜色 彩色").performClick()
            ui.runOnIdle {
                assertEquals("0", store.text("hudOpacity"))
                assertEquals("彩色", store.text("hudColor"))
            }
            ui.onNodeWithTag("预览监控").performClick()
            ui.onNodeWithText("监控预览").assertIsDisplayed()
        } finally {
            ui.runOnIdle {
                store.dialog = null
                before.forEach { (key, value) -> store.set(key, value) }
            }
        }
    }

    @Test fun oldLinksAndRecorderBack() {
        for ((index, target) in mapOf(2 to "monitor", 3 to "peripherals", 5 to "plugins", 6 to "plugins")) {
            ui.runOnIdle { store.goTo(index) }
            ui.runOnIdle { assertEquals(target, store.activeId) }
        }
        ui.onNodeWithTag("导航拓展功能").assertDoesNotExist()
        ui.onNodeWithTag("录制设置").performClick()
        ui.onNodeWithTag("录像库").assertIsDisplayed()
        ui.onNodeWithTag("返回控制台").performClick()
        ui.onNodeWithTag("导航插件中心").assertIsSelected()
        ui.onNodeWithTag("录像库").assertDoesNotExist()
    }
}
