package studio.handheld.sidebar.console

import android.graphics.Bitmap
import android.view.KeyEvent
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.*
import org.junit.Assert.*

class ConsoleInteractionTest {
    @get:Rule val testName=org.junit.rules.TestName()
    @get:Rule val ui = createAndroidComposeRule<ConsoleActivity>()
    private val store
        get() = UiStore.get(ui.activity)

    private val instrument
        get() = InstrumentationRegistry.getInstrumentation()

    @Before
    fun reset() {
        // Instrumentation uses the installed app's real preferences and hardware bus.
        // Reset only transient UI state. Never send defaults to the user's device.
        instrument.getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        if(testName.methodName=="joystickTimerRepeatsWithoutFurtherMotionAndStops")return
        ui.runOnIdle {
            store.dialog = null
            store.page = 0
            store.periphTab = 0
            store.recordingSettings = false
            store.pluginTab = 0
            store.search = ""
            store.textEditing = false
            store.showRegisteredCards = false
            store.pluginFilter = "全部"
        }
        ui.waitForIdle()
        ui.waitUntil(5_000) { ui.activity.window.decorView.hasWindowFocus() }
    }

    private fun tap(tag: String) {
        ui.onNodeWithTag(tag).performClick()
        ui.waitForIdle()
    }

    private fun shot(name: String) {
        ui.waitForIdle()
        android.os.SystemClock.sleep(250) // Window animations are outside the Compose test clock.
        val dir = File(ui.activity.getExternalFilesDir(null), "compose-polish-r2-review")
        dir.mkdirs()
        instrument
            .getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
            .takeScreenshot()
            .also { bitmap ->
                File(dir, "$name.png").outputStream().use {
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
                bitmap.recycle()
            }
    }

    @Test
    fun registeredWorkspacesRenderAndNavigate() {
        val pages = ui.runOnIdle { store.runtime.consolePages.toList() }
        assertTrue(pages.map { it.key }.containsAll(
            listOf("home", "performance", "monitor", "peripherals", "cooling", "plugins")
        ))
        assertFalse(pages.any { it.key=="extensions" })
        pages.forEach { page ->
            tap("导航" + page.title)
            ui.runOnIdle { assertEquals(page.key, store.activeId) }
        }
        tap("导航性能调节")
        tap("性能策略 限瓦")
        tap("功耗快捷档 12 W")
        ui.runOnIdle { assertEquals("12", store.text("power")) }
        tap("性能预设 自定义")
        ui.onNodeWithTag("CPU 小核簇").assertIsDisplayed()
        tap("导航外设与按键")
        ui.onNodeWithTag("RGB 色轮").assertIsDisplayed()
        listOf("屏幕调色", "按键与宏", "基础与震动").forEachIndexed { index, title ->
            tap(title)
            ui.runOnIdle { assertEquals(index + 1, store.periphTab) }
        }
        tap("录制设置")
        ui.onNodeWithTag("分辨率").assertIsDisplayed()
        tap("导航插件中心")
        tap("槽位绑定")
        ui.onNodeWithTag("侧栏插件").assertIsDisplayed()
    }

    @Test
    fun unavailableDeviceControlsDoNotClaimChanges() {
        val original = ui.runOnIdle { listOf("rgbLeft","rgbRight","preset").map(store::text) }
        tap("导航外设与按键")
        if (!store.liveReady("rgb")) {
            tap("RGB控制方式 独立分区")
            ui.runOnIdle { assertEquals(original.take(2), listOf(store.text("rgbLeft"), store.text("rgbRight"))) }
        }
        tap("导航总览")
        if (!store.liveReady("performance")) {
            ui.onNodeWithTag("性能预设 性能").assertIsNotEnabled()
            ui.runOnIdle { assertEquals(original.last(), store.text("preset")) }
        }
    }

    @Test
    fun hudSelectionAndRecordingConfigurationSurviveNavigation() {
        tap("导航性能监控")
        tap("全选")
        ui.waitUntil(3000) { store.metricIndices.toSet() == store.metrics.toSet() }
        tap("显示 CPU 占用")
        ui.waitUntil(3000) { 2 !in store.metrics }
        ui.runOnIdle { assertEquals("自定义",store.text("hudPreset")) }
        tap("录制设置")
        tap("分辨率 720p")
        ui.waitUntil(3000) { store.text("resolution")=="720p" }
        tap("导航总览")
        tap("录制设置")
        ui.onNodeWithTag("分辨率 720p").assertIsSelected()
        ui.runOnIdle { assertFalse(store.recordBusy) }
    }

    @Test
    fun shouldersPreserveFanAvailability() {
        key(KeyEvent.KEYCODE_BUTTON_R1)
        ui.runOnIdle { assertEquals("performance", store.activeId) }
        key(KeyEvent.KEYCODE_BUTTON_R1)
        ui.runOnIdle { assertEquals("cooling",store.activeId) }
        if (!store.liveReady("fan")) {
            ui.onNodeWithTag("风扇模式 曲线").assertIsNotEnabled()
            ui.onNodeWithTag("曲线点1").assertDoesNotExist()
        }
        key(KeyEvent.KEYCODE_BUTTON_L1)
        ui.runOnIdle { assertEquals("performance",store.activeId) }
        key(KeyEvent.KEYCODE_BUTTON_L1)
        ui.runOnIdle { assertEquals("home", store.activeId) }
    }

    @Test
    fun pluginSearchFiltersAndRestoresCards() {
        tap("导航插件中心")
        tap("插件筛选 社区")
        tap("插件搜索")
        ui.onNode(hasSetTextAction()).performTextInput("轻格")
        ui.onNodeWithTag("轻格侧栏").assertIsDisplayed()
        ui.onNodeWithTag("快捷预设").assertDoesNotExist()
        ui.onNode(hasSetTextAction()).performTextClearance()
        key(KeyEvent.KEYCODE_ESCAPE)
        ui.onNodeWithTag("快捷预设").assertIsDisplayed()
        tap("槽位绑定")
        ui.onNodeWithTag("侧栏插件").assertIsDisplayed()
    }

    @Test
    fun hsvWheelTouchRespectsHardwareAvailability() {
        val left = store.text("rgbLeft")
        val right = store.text("rgbRight")
        tap("导航外设与按键")
        tap("RGB控制方式 独立分区")
        if (store.text("rgbMode") == "同步") {
            ui.onNodeWithTag("RGB分区 右摇杆").assertDoesNotExist()
            ui.onNodeWithTag("RGB分区 左摇杆").assertDoesNotExist()
        } else tap("RGB分区 右摇杆")
        ui.onNodeWithTag("RGB 色轮").performTouchInput {
            swipe(center, center + androidx.compose.ui.geometry.Offset(center.x * .7f, 0f), 160)
        }
        ui.runOnIdle {
            assertEquals(left, store.text("rgbLeft"))
            if (!store.liveReady("rgb")) assertEquals(right, store.text("rgbRight"))
        }
        tap("导航性能调节")
        tap("性能预设 自定义")
        tap("CPU 小核簇")
        key(KeyEvent.KEYCODE_BUTTON_B)
        ui.onNodeWithTag("CPU 小核簇 菜单").assertDoesNotExist()
        ui.onNodeWithTag("CPU 小核簇").assertIsFocused()
    }

    @Test
    fun joystickAxisImmediatelySwitchesNavigation() {
        focus("导航总览")
        ui.onNodeWithTag("导航总览").assertIsFocused()
        fun axis(y: Float) {
            ui.runOnIdle {
                val now = android.os.SystemClock.uptimeMillis()
                val properties = android.view.MotionEvent.PointerProperties().apply { id = 0 }
                val coordinates =
                    android.view.MotionEvent.PointerCoords().apply {
                        setAxisValue(android.view.MotionEvent.AXIS_Y, y)
                    }
                val event =
                    android.view.MotionEvent.obtain(
                        now,
                        now,
                        android.view.MotionEvent.ACTION_MOVE,
                        1,
                        arrayOf(properties),
                        arrayOf(coordinates),
                        0,
                        0,
                        1f,
                        1f,
                        -1,
                        0,
                        android.view.InputDevice.SOURCE_JOYSTICK,
                        0,
                    )
                assertTrue(ui.activity.dispatchGenericMotionEvent(event))
                event.recycle()
            }
            ui.waitForIdle()
        }
        axis(1f)
        axis(0f)
        ui.onNodeWithTag("导航性能调节").assertIsFocused()
        ui.runOnIdle { assertEquals(1, store.page) }
        axis(1f)
        axis(0f)
        ui.onNodeWithTag("导航散热控制").assertIsFocused()
        ui.runOnIdle { assertEquals(2, store.page) }
        instrument.sendKeyDownUpSync(KeyEvent.KEYCODE_BUTTON_A)
        ui.waitForIdle()
        ui.runOnIdle { assertEquals(2, store.page) }
    }

    @Test
    fun keyboardShortcutsResumeAfterTextEntry() {
        tap("导航插件中心")
        tap("插件搜索")
        ui.runOnIdle { assertTrue(store.textEditing) }
        instrument.sendKeyDownUpSync(KeyEvent.KEYCODE_E)
        ui.waitForIdle()
        ui.runOnIdle { assertEquals("plugins", store.activeId) }
        instrument.sendKeyDownUpSync(KeyEvent.KEYCODE_BUTTON_Y)
        ui.waitForIdle()
        ui.runOnIdle {
            assertNull(store.dialog)
            assertTrue(store.textEditing)
        }
        key(KeyEvent.KEYCODE_ESCAPE)
        tap("导航总览")
        ui.runOnIdle {
            assertFalse(store.textEditing)
            assertEquals(0, store.page)
        }
        instrument.sendKeyDownUpSync(KeyEvent.KEYCODE_E)
        ui.waitForIdle()
        ui.runOnIdle { assertEquals(1, store.page) }
    }

    private fun openCustomSettings() {
        tap("导航性能调节")
        tap("性能预设 自定义")
    }

    @Test
    fun obsidianSelectorGamepadCommitAndCancel() {
        openCustomSettings()
        val initial = store.text("cpu0")
        val atLast = initial == "2.4 GHz"
        val advance = if (atLast) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN
        val reverse = if (atLast) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP
        tap("CPU 小核簇")
        ui.onNodeWithTag("CPU 小核簇 菜单").assertIsDisplayed()
        shot("22-home-selector")
        instrument.sendKeyDownUpSync(advance)
        instrument.sendKeyDownUpSync(KeyEvent.KEYCODE_BUTTON_A)
        ui.waitForIdle()
        val selected = ui.runOnIdle { store.text("cpu0") }
        assertNotEquals(initial,selected)
        ui.onNodeWithTag("CPU 小核簇 菜单").assertDoesNotExist()
        tap("CPU 小核簇")
        instrument.sendKeyDownUpSync(reverse)
        instrument.sendKeyDownUpSync(KeyEvent.KEYCODE_BUTTON_B)
        ui.waitForIdle()
        ui.runOnIdle { assertEquals(selected, store.text("cpu0")) }
        ui.onNodeWithTag("CPU 小核簇 菜单").assertDoesNotExist()
        tap("CPU 小核簇")
        key(reverse)
        key(KeyEvent.KEYCODE_BUTTON_A)
        ui.runOnIdle { assertEquals(initial, store.text("cpu0")) }
        tap("导航插件中心")
        tap("槽位绑定")
        tap("侧栏插件")
        shot("23-slots-selector")
        instrument.sendKeyDownUpSync(KeyEvent.KEYCODE_BUTTON_B)
    }

    @Test
    fun navigationEntersFirstControlAndReturnsWithoutA() {
        val pages=store.runtime.consolePages.map { it.title }
        val firstTags = mapOf(
            "home" to "首页帧率", "performance" to "性能策略", "monitor" to "HUD预设",
            "peripherals" to "灯效 RGB", "cooling" to if(store.liveReady("fan")) "风扇模式" else "连接指引", "plugins" to "已安装"
        )
        focus("导航总览")
        pages.forEachIndexed { i, name ->
            if (i > 0) key(KeyEvent.KEYCODE_DPAD_DOWN)
            ui.onNodeWithTag("导航$name").assertIsFocused()
            ui.runOnIdle { assertEquals(i, store.page) }
            val previous = ui.runOnIdle {
                store.consoleNav.board?.let { store.consoleNav.mark(it.route) }
            }
            instrument.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT)
            ui.waitForIdle()
            val expected = firstTags[store.activeId]
            if (previous != null) {
                ui.runOnIdle {
                    val stop = requireNotNull(store.consoleNav.board?.focused)
                    assertEquals(previous.card, stop.card.id)
                    assertEquals(previous.control, stop.id)
                }
            } else if (expected != null) ui.onNodeWithTag(expected).assertIsFocused()
            else ui.runOnIdle { assertTrue(store.consoleNav.inContent) }
            instrument.sendKeyDownUpSync(KeyEvent.KEYCODE_BUTTON_B)
            ui.waitForIdle()
            ui.onNodeWithTag("导航$name").assertIsFocused()
            ui.runOnIdle { assertEquals(i, store.page) }
        }
    }

    @Test
    fun expandedTypographyAndSingleRowHudFit() {
        fun fits(tag: String) {
            val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            ui.onNode(hasText("不限") and hasAnyAncestor(hasTestTag(tag)), useUnmergedTree=true).performSemanticsAction(
                androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult
            ) {
                it(layouts)
            }
            assertTrue("No text layout for $tag", layouts.isNotEmpty())
            // Fractional text measurement can set didOverflowWidth while glyphs fit in the
            // rounded pixel box; check actual ellipsis/line bounds with one-pixel tolerance.
            assertFalse(
                "Text clipped: $tag",
                layouts.any { result ->
                    result.didOverflowHeight ||
                        (0 until result.lineCount).any { line ->
                            result.isLineEllipsized(line) ||
                                result.getLineRight(line) > result.size.width + 1f
                        }
                },
            )
        }
        fits("首页帧率")
        openCustomSettings()
        tap("CPU 小核簇")
        shot("24-curve-selector")
        instrument.sendKeyDownUpSync(KeyEvent.KEYCODE_BUTTON_B)
        tap("导航性能监控")
        tap("HUD预设 标准")
        tap("预览监控")
        val bounds =
            listOf(0, 1, 6, 10).map {
                ui.onNodeWithTag("HUD指标$it").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            }
        bounds.zipWithNext().forEach { (a, b) -> assertTrue("HUD wrapped", b.left >= a.right) }
        shot("25-hud-single-row")
    }

    @Test
    fun sidebarImmediateNavigationAndReadableSegments() {
        val shared = store
        ui.runOnIdle {
            ui.activity.setContent {
                ObsidianTheme {
                    CompositionLocalProvider(LocalStore provides shared) {
                        DesignSurface(transparent = true) { SidebarContent(onClose = {}) }
                    }
                }
            }
            ui.activity.window.decorView.requestFocusFromTouch()
        }
        ui.waitForIdle()
        instrument.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN)
        ui.waitForIdle()
        ui.onNodeWithTag("侧栏性能").assertIsFocused()
        val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        ui.onNodeWithTag("性能策略自定义").performSemanticsAction(
            androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult
        ) {
            it(layouts)
        }
        assertTrue(layouts.isNotEmpty())
        assertFalse(
            layouts.joinToString {
                "${it.layoutInput.text.text} size=${it.size} h=${it.didOverflowHeight} ellipsis=${it.isLineEllipsized(0)} intrinsic=${it.multiParagraph.maxIntrinsicWidth}"
            },
            layouts.any { it.isLineEllipsized(0) || it.didOverflowHeight },
        )
        instrument.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT)
        ui.waitForIdle()
        ui.onNodeWithTag("应用独立配置").assertIsFocused()
        instrument.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_LEFT)
        ui.waitForIdle()
        ui.onNodeWithTag("侧栏性能").assertIsFocused()
        ui.onNodeWithTag("性能策略自定义").assertExists()
    }

    private fun focus(tag: String) {
        ui.runOnIdle { ui.activity.window.decorView.requestFocusFromTouch() }
        ui.onNodeWithTag(tag).performSemanticsAction(
            androidx.compose.ui.semantics.SemanticsActions.RequestFocus
        ) {
            it()
        }
        ui.waitForIdle()
    }

    private fun key(code: Int) {
        instrument.sendKeyDownUpSync(code)
        ui.waitForIdle()
    }

    private fun mountSidebar(close: () -> Unit = {}) {
        val shared = store
        ui.runOnIdle {
            ui.activity.setContent {
                ObsidianTheme {
                    DesignSurface(transparent = true) {
                        CompositionLocalProvider(LocalStore provides shared) {
                            SidebarContent(onClose = close)
                        }
                    }
                }
            }
            ui.activity.window.decorView.requestFocusFromTouch()
        }
        ui.waitForIdle()
    }

    @Test
    fun sidebarShouldersFromSliderAndLayeredBack() {
        // The activity consumes shoulders for the main console. Deliver them to the
        // mounted sidebar's view, just as its independent overlay window would.
        fun key(code: Int) {
            val mapped = when (code) {
                KeyEvent.KEYCODE_BUTTON_A -> KeyEvent.KEYCODE_DPAD_CENTER
                KeyEvent.KEYCODE_BUTTON_B -> KeyEvent.KEYCODE_ESCAPE
                else -> code
            }
            ui.runOnIdle {
                // DecorView dispatches through the Activity's Window.Callback.
                val root = ui.activity.findViewById<android.view.View>(android.R.id.content)
                root.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, mapped))
                root.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, mapped))
            }
            ui.waitForIdle()
        }
        var closed = 0
        val firstSlider = if (store.liveReady("brightness")) "侧栏亮度" else "侧栏音量"
        mountSidebar { closed++ }
        focus("侧栏控制")
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        ui.onNodeWithTag(firstSlider).assertIsFocused()
        key(KeyEvent.KEYCODE_BUTTON_R1)
        ui.onNodeWithTag("侧栏性能").assertIsFocused()
        ui.onNodeWithTag("性能策略自定义").assertExists()
        key(KeyEvent.KEYCODE_BUTTON_L1)
        ui.onNodeWithTag("侧栏控制").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        key(KeyEvent.KEYCODE_BUTTON_A)
        key(KeyEvent.KEYCODE_BUTTON_B) // leave explicit editing
        ui.onNodeWithTag(firstSlider).assertIsFocused()
        assertEquals(0, closed)
        key(KeyEvent.KEYCODE_BUTTON_B) // content -> rail
        ui.onNodeWithTag("侧栏控制").assertIsFocused()
        assertEquals(0, closed)
        key(KeyEvent.KEYCODE_BUTTON_B) // rail -> close
        assertEquals(1, closed)
    }

    @Test
    fun consoleShouldersFromContentDoNotBounce() {
        focus("导航总览")
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        for (i in 1 until store.pageIds.size) {
            key(KeyEvent.KEYCODE_BUTTON_R1)
            ui.runOnIdle { assertEquals(i, store.page) }
            key(KeyEvent.KEYCODE_DPAD_RIGHT)
        }
        key(KeyEvent.KEYCODE_BUTTON_R1)
        ui.onNodeWithTag("导航总览").assertIsFocused()
        key(KeyEvent.KEYCODE_BUTTON_L1)
        ui.onNodeWithTag("导航插件中心").assertIsFocused()
    }

    @Test
    fun popupReturnsToTriggerAndTouchNeverSelectsScope() {
        openCustomSettings()
        focus("CPU 小核簇")
        key(KeyEvent.KEYCODE_BUTTON_A)
        ui.onNodeWithTag("配置作用域").assertIsNotFocused()
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        key(KeyEvent.KEYCODE_BUTTON_B)
        ui.onNodeWithTag("CPU 小核簇").assertIsFocused()
        ui.onNodeWithTag("配置作用域").assertIsNotFocused()
        // Real pointer events, not a semantics click: exercise Android touch mode transitions.
        val point = ui.onNodeWithTag("CPU 小核簇").fetchSemanticsNode().boundsInRoot.center
        val now = android.os.SystemClock.uptimeMillis()
        listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP).forEach {
            action ->
            val e =
                android.view.MotionEvent.obtain(
                    now,
                    android.os.SystemClock.uptimeMillis(),
                    action,
                    point.x,
                    point.y,
                    0,
                )
            e.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            instrument.sendPointerSync(e)
            e.recycle()
        }
        ui.waitForIdle()
        ui.onNodeWithTag("CPU 小核簇 菜单").assertExists()
        ui.onNodeWithTag("配置作用域").assertIsNotFocused()
        shot("26-touch-popup-no-scope-focus")
        key(KeyEvent.KEYCODE_BUTTON_B)
        ui.onNodeWithTag("CPU 小核簇").assertIsFocused()
        ui.onNodeWithTag("配置作用域").assertIsNotFocused()
    }

    private fun axisEvent(axis: Int, value: Float): android.view.MotionEvent {
        val now = android.os.SystemClock.uptimeMillis()
        val properties = android.view.MotionEvent.PointerProperties().apply { id = 0 }
        val coords = android.view.MotionEvent.PointerCoords().apply { setAxisValue(axis, value) }
        return android.view.MotionEvent.obtain(
            now,
            now,
            android.view.MotionEvent.ACTION_MOVE,
            1,
            arrayOf(properties),
            arrayOf(coords),
            0,
            0,
            1f,
            1f,
            -1,
            0,
            android.view.InputDevice.SOURCE_JOYSTICK,
            0,
        )
    }

    @Test
    fun joystickTimerRepeatsWithoutFurtherMotionAndStops() {
        lateinit var axes: GamepadAxes
        val emitted = mutableListOf<Int>()
        fun send(axis: Int, value: Float) {
            instrument.runOnMainSync {
                val e = axisEvent(axis, value)
                axes.dispatch(e) { emitted.add(it) }
                e.recycle()
            }
        }
        instrument.runOnMainSync { axes = GamepadAxes() }
        try {
            send(android.view.MotionEvent.AXIS_X, 1f)
            Thread.sleep(1250)
            instrument.runOnMainSync {
                assertTrue("Single motion must repeat: $emitted", emitted.size >= 8)
            }
            send(android.view.MotionEvent.AXIS_X, 0f)
            val stopped = emitted.size
            Thread.sleep(240)
            instrument.runOnMainSync { assertEquals(stopped, emitted.size) }
            send(android.view.MotionEvent.AXIS_RZ, -1f)
            Thread.sleep(450)
            instrument.runOnMainSync {
                assertEquals(KeyEvent.KEYCODE_DPAD_UP, emitted.last())
                axes.stop()
            }
            val lostFocus = emitted.size
            Thread.sleep(240)
            instrument.runOnMainSync { assertEquals(lostFocus, emitted.size) }
            send(android.view.MotionEvent.AXIS_LTRIGGER, 1f)
            Thread.sleep(370)
            instrument.runOnMainSync { assertEquals(lostFocus, emitted.size) }
        } finally {
            instrument.runOnMainSync { axes.stop() }
        }
    }

    @Test
    fun scopeHasExplicitGamepadEntryAndRestoresItself() {
        focus("导航总览")
        key(KeyEvent.KEYCODE_DPAD_UP)
        ui.onNodeWithTag("配置作用域").assertIsFocused()
        key(KeyEvent.KEYCODE_BUTTON_A)
        key(KeyEvent.KEYCODE_BUTTON_B)
        ui.onNodeWithTag("配置作用域").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        ui.onNodeWithTag("导航总览").assertIsFocused()
        openCustomSettings()
        focus("CPU 小核簇")
        key(KeyEvent.KEYCODE_BUTTON_A)
        key(KeyEvent.KEYCODE_BUTTON_B)
        ui.onNodeWithTag("CPU 小核簇").assertIsFocused()
        ui.onNodeWithTag("配置作用域").assertIsNotFocused()
    }

    @Test
    fun popupRestoresNonHomePageAfterTouchOpen() {
        tap("导航性能调节")
        tap("性能预设 自定义")
        tap("CPU 小核簇")
        key(KeyEvent.KEYCODE_BUTTON_B)
        ui.runOnIdle { assertEquals(1, store.page) }
        ui.onNodeWithTag("CPU 小核簇").assertIsFocused()
        ui.onNodeWithTag("配置作用域").assertIsNotFocused()
        tap("导航插件中心")
        tap("槽位绑定")
        tap("侧栏插件")
        key(KeyEvent.KEYCODE_BUTTON_B)
        ui.runOnIdle { assertEquals("plugins", store.activeId) }
        ui.onNodeWithTag("侧栏插件").assertIsFocused()
        ui.onNodeWithTag("配置作用域").assertIsNotFocused()
    }
}
