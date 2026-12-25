package studio.handheld.sidebar.console

import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import android.app.UiAutomation
import android.view.KeyEvent
import androidx.compose.ui.semantics.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.*
import org.junit.Assert.*

class DirectionalNavigationTest {
    @get:Rule val ui=createAndroidComposeRule<ConsoleActivity>()
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val s get()=UiStore.get(ui.activity)
    private fun key(code:Int){inst.sendKeyDownUpSync(code);ui.waitForIdle()}
    private fun focus(tag:String){
        ui.waitUntil(3000){ui.onAllNodesWithTag(tag).fetchSemanticsNodes().size==1}
        ui.runOnIdle{ui.activity.window.decorView.requestFocusFromTouch()}
        ui.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.RequestFocus){it()}
        checkFocus(tag)
    }
    private fun checkFocus(tag:String){
        val actual=ui.onAllNodes(isFocused()).fetchSemanticsNodes()
        assertEquals("Expected "+tag+" got "+actual.map{it.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.TestTag){"?"}},1,actual.size)
        assertEquals(tag, actual.single().config.getOrElse(SemanticsProperties.TestTag) { "未命名" })
        ui.onNodeWithTag(tag).assertIsFocused()
    }
    private val pages get()=s.runtime.consolePages.map{it.title}
    private fun go(page:Int){ui.onNodeWithTag("导航"+pages[page]).performClick();ui.waitForIdle()}

    @Before fun start(){
        inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        ui.runOnIdle{s.dialog=null;s.textEditing=false;s.showRegisteredCards=false;s.recordingSettings=false;s.periphTab=0;s.pluginTab=0}
    }

    @Test fun shouldersAcrossRecreation(){
        for(page in pages.indices){
            go(page)
            key(103)
            ui.runOnIdle{assertEquals((page+1)%pages.size,s.page)}
            key(102)
            ui.runOnIdle{assertEquals(page,s.page)}
        }
        go(pages.indexOf("插件中心"))
        ui.onNodeWithTag("录制设置").performClick()
        focus("分辨率")
        ui.activityRule.scenario.recreate()
        ui.waitForIdle()
        ui.runOnIdle{assertEquals("plugins",s.activeId);assertTrue(s.recordingSettings)}
        checkFocus("分辨率")
        key(102)
        ui.runOnIdle{assertEquals(pages.indexOf("插件中心")-1,s.page)}
        key(103);ui.onNodeWithTag("录制设置").performClick();key(22);checkFocus("分辨率")
    }
    @Test fun touchShouldersAndFirstRight(){
        ui.onNodeWithTag("导航插件中心").performTouchInput{click()}
        ui.onNodeWithTag("录制设置").performTouchInput{click()}
        ui.runOnIdle{assertEquals("plugins",s.activeId);assertTrue(s.recordingSettings)}
        key(102);key(103)
        checkFocus("导航插件中心")
        ui.onNodeWithTag("录制设置").performClick()
        key(22)
        ui.runOnIdle{assertTrue(s.consoleNav.inContent)}
        repeat(12){key(20)}
        checkFocus("编码")
        key(22)
        ui.runOnIdle{assertEquals("音频与控制",s.consoleNav.board?.focused?.card?.id)}
    }

    @Test fun videoWorkstation(){
        go(pages.indexOf("插件中心"))
        ui.onNodeWithTag("录制设置").performClick()
        focus("分辨率")
        for(expected in listOf("帧率 FPS","码率 Mbps","编码","编码")){key(20);checkFocus(expected)}
        key(22)
        ui.runOnIdle{assertEquals("音频与控制",s.consoleNav.board?.focused?.card?.id)}
        key(21)
        ui.runOnIdle{assertEquals("视频参数",s.consoleNav.board?.focused?.card?.id)}
        focus("分辨率")
        val before=ui.runOnIdle{s.text("resolution")}
        key(96);key(21);key(20);key(103)
        checkFocus("分辨率")
        ui.runOnIdle{assertEquals(Adjustment.Options,s.consoleNav.edit);assertEquals(before,s.text("resolution"))}
        key(97)
        checkFocus("分辨率")
        ui.runOnIdle{assertNull(s.consoleNav.edit);assertEquals(before,s.text("resolution"))}
    }
    @Test fun sliderMustBeArmed(){
        val enhancement = "画面强化" in pages
        val label = if (enhancement) "锐化" else "HUD透明度"
        val setting = if (enhancement) "sharpen" else "hudOpacity"
        val page = pages.indexOf(if (enhancement) "画面强化" else "性能监控")
        go(page)
        focus(label)
        val original=ui.runOnIdle{s.number(setting)}
        key(22)
        ui.runOnIdle{assertEquals(original,s.number(setting))}
        focus(label)
        key(96);key(20);checkFocus(label)
        ui.runOnIdle{assertEquals(Adjustment.Slider,s.consoleNav.edit)}
        key(97);checkFocus(label)
        ui.runOnIdle{assertNull(s.consoleNav.edit)}
        key(96);key(103)
        ui.runOnIdle{assertEquals((page+1)%pages.size,s.page);assertNull(s.consoleNav.edit)}
    }
    @Test fun pluginCardAndBack(){
        go(pages.indexOf("插件中心"))
        val card=hasAnyAncestor(hasTestTag("列:插件official.core"))
        val settings=ui.onNode(hasTestTag("设置") and card)
        settings.performSemanticsAction(SemanticsActions.RequestFocus){it()}
        key(19);checkFocus("官方基础套件")
        key(20);settings.assertIsFocused()
        key(96)
        ui.onNodeWithTag("返回列表").assertIsDisplayed()
        key(97)
        ui.waitForIdle()
        settings.assertIsFocused()
    }
    @Test fun touchTabsHaveASingleSelectionAndMetricsFit(){
        val store=ui.runOnIdle{s}
        val session=NavigationSession()
        ui.runOnIdle{
            ui.activity.setContent{
                ObsidianTheme{DesignSurface{
                    CompositionLocalProvider(LocalStore provides store){
                        SidebarContent(onClose={fail("Unexpected dismissal")},session=session)
                    }
                }}
            }
        }
        val names=s.sidePages
        val lastRows=names.map{mapOf("控制" to "侧栏屏幕录制","性能" to "风扇曲线","监控" to "显示指标","强化" to "补帧倍率","外设" to "侧栏饱和度","插件" to "插件中心").getValue(it)}
        focus("侧栏控制")
        val monitor = names.indexOf("监控")
        assertTrue(monitor >= 0)
        for(i in names.indices.reversed().filter { it != monitor } + monitor){
            ui.onNodeWithTag("侧栏"+names[i]).performTouchInput{click()}
            ui.waitForIdle()
            ui.runOnIdle{assertTrue(session.touchActive)}
            names.forEachIndexed{index,name->
                val tab=ui.onNodeWithTag("侧栏"+name)
                if(index==i)tab.assertIsSelected() else tab.assertIsNotSelected()
            }
            ui.onNodeWithTag(lastRows[i]).assertIsDisplayed()
        }
        ui.onNodeWithTag("显示指标").performTouchInput{click()}
        ui.onNodeWithTag("侧栏监控").assertIsSelected()
        ui.onNodeWithTag("侧栏控制").assertIsNotSelected()
        store.metricIndices.forEach{ui.onNodeWithTag("侧栏"+metricNames[it]).assertIsDisplayed()}
        ui.onNodeWithTag("返回监控").performTouchInput{click()}
        ui.onNodeWithTag("显示指标").assertIsDisplayed()
    }

    @Test fun hostSidebarBrowsing(){
        val store=ui.runOnIdle{s}
        val session=NavigationSession()
        var exits=0
        ui.runOnIdle{
            ui.activity.setContent {
                ObsidianTheme { DesignSurface {
                    CompositionLocalProvider(LocalStore provides store){
                        SidebarContent(onClose={exits++},session=session)
                    }
                } }
            }
        }
        ui.waitForIdle()
        // Send to the Compose root directly: the activity underneath normally owns its own shoulders.
        fun pad(code:Int){
            ui.runOnIdle{
                val view=ui.activity.window.decorView
                val mapped=when(code){96->23;97->111;else->code}
                view.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN,mapped))
                view.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP,mapped))
            }
            ui.waitForIdle()
        }
        focus("侧栏控制")
        val initial=ui.runOnIdle{store.number("volume")}
        pad(22)
        if (store.liveReady("brightness")) {
            checkFocus("侧栏亮度")
            pad(20)
        }
        checkFocus("侧栏音量")
        pad(22);checkFocus("侧栏音量")
        ui.runOnIdle{assertNull(session.edit);assertEquals(initial,store.number("volume"))}
        pad(96);pad(20);checkFocus("侧栏音量")
        ui.runOnIdle{assertEquals(Adjustment.Slider,session.edit)}
        pad(97);checkFocus("侧栏音量")
        ui.runOnIdle{assertNull(session.edit)}
        pad(97);checkFocus("侧栏控制")
        pad(20);checkFocus("侧栏性能")
        pad(22);pad(20);checkFocus("性能策略")
        val strategy=ui.runOnIdle{store.text("strategy")}
        pad(96);pad(22);pad(97)
        ui.runOnIdle{assertEquals(strategy,store.text("strategy"))}
        pad(21);checkFocus("侧栏性能")
        pad(19);pad(22);checkFocus("侧栏音量")
        pad(97);pad(97)
        assertEquals(1,exits)
    }

    @Test fun pluginSearchAndRaggedGrid(){
        go(pages.indexOf("插件中心"))
        focus("插件筛选")
        key(22);checkFocus("插件搜索")
        ui.runOnIdle{assertFalse(s.textEditing)}
        key(22);checkFocus("导入包")
        focus("轻格侧栏")
        key(20)
        val card=hasAnyAncestor(hasTestTag("列:插件community.lightgrid"))
        val settings=ui.onNode(hasTestTag("设置") and card)
        settings.assertIsFocused()
        key(20);settings.assertIsFocused()
        key(21)
        ui.runOnIdle{assertNotEquals("community.lightgrid",s.consoleNav.board?.focused?.card?.id)}
    }

    @Test fun countValueChangesAndCancel(){
        val session=NavigationSession()
        val store=ui.runOnIdle{s}
        val writes=mutableListOf<String>()
        ui.runOnIdle{
            ui.activity.setContent{
                ObsidianTheme { DesignSurface {
                    CompositionLocalProvider(LocalStore provides store,LocalNavigation provides session){
                        androidx.compose.foundation.layout.Column{
                            RangeControl("数值",35f,{writes.add("range:"+it)})
                            Segments("选项",listOf("30","60","120"),"60",{writes.add("choice:"+it)})
                        }
                    }
                } }
            }
        }
        focus("数值");key(22)
        focus("数值");key(96);key(20);key(97)
        focus("选项");key(96);key(22);key(97)
        ui.runOnIdle{assertTrue("Unexpected calls $writes",writes.isEmpty())}
        focus("选项");key(96);key(22);key(96)
        focus("数值");key(96);key(21);key(97)
        ui.runOnIdle{assertEquals(listOf("choice:120","range:30.0"),writes)}
    }

    @Test fun axesHysteresisAndContextBarrier(){
        ui.runOnIdle {
            val axes=GamepadAxes()
            val log=mutableListOf<Int>()
            fun move(x:Float=0f,y:Float=0f,z:Float=0f,rz:Float=0f,hat:Float=0f){
                val coords=android.view.MotionEvent.PointerCoords().apply{
                    this.x=x;this.y=y;setAxisValue(11,z);setAxisValue(14,rz);setAxisValue(15,hat)
                }
                val e=android.view.MotionEvent.obtain(10,10,2,1,
                    arrayOf(android.view.MotionEvent.PointerProperties().apply{id=0}),arrayOf(coords),
                    0,0,1f,1f,7,0,android.view.InputDevice.SOURCE_JOYSTICK,0)
                try{axes.dispatch(e){log.add(it)}}finally{e.recycle()}
            }
            try{
                move(.6f,.3f);move(.6f,.67f);move(.6f,.8f)
                assertEquals(listOf(22,20),log)
                axes.barrier()
                move(.98f);move(0f,.4f);move(-.9f)
                assertEquals(2,log.size)
                move();move(-.6f,0f,0f,-.92f);move()
                assertEquals(listOf(22,20,19),log)
                move(hat=1f)
                val right=KeyEvent(10,10,0,22,0,0,7,0)
                assertTrue(axes.consumeDuplicate(right))
                move()
                assertFalse(axes.consumeDuplicate(right))
                move(hat=1f)
                assertEquals(listOf(22,20,19,22),log)
            }finally{axes.stop()}
        }
    }

    @Test fun settingsAndTabs(){
        go(pages.indexOf("外设与按键"))
        focus("灯效 RGB");key(22);checkFocus("屏幕调色")
        ui.runOnIdle{assertEquals(1,s.periphTab)}
        key(22);checkFocus("按键与宏")
        key(22);checkFocus("基础与震动")
        ui.runOnIdle{assertEquals(3,s.periphTab)}
        if(s.liveReady("brightness")) {
            focus("屏幕亮度")
            key(20);checkFocus("媒体音量")
        } else focus("媒体音量")
        key(20)
        ui.runOnIdle{assertEquals("显示与音频",s.consoleNav.board?.focused?.card?.id)}
        key(19);checkFocus("媒体音量")
        key(97);checkFocus("导航外设与按键")
        key(22);checkFocus("媒体音量")
    }
}
