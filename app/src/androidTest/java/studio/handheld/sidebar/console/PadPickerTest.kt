package studio.handheld.sidebar.console

import android.app.UiAutomation
import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.*
import studio.handheld.sidebar.plugins.padKeys

class PadPickerTest {
    @get:Rule val ui=createAndroidComposeRule<ConsoleActivity>()
    private val inst=InstrumentationRegistry.getInstrumentation()

    @Test fun diagramFocusAndSelection(){
        inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        ui.runOnIdle{
            UiStore.get(ui.activity).apply{openPage("peripherals");periphTab=2;showRegisteredCards=false}
        }
        fun node(name:String)=ui.onNodeWithTag("选择按键 "+name)
        val rows=listOf(
            listOf("L2","SELECT","START","R2"),
            listOf("L1","UP","Y","R1"),
            listOf("LEFT","RIGHT","X","B"),
            listOf("M1","DOWN","A","M2"),
            listOf("L3","BACK","HOME","R3")
        )
        Assert.assertEquals(padKeys,rows.flatten().toSet())
        ui.waitUntil(5000){ui.onAllNodesWithTag("选择按键 L2").fetchSemanticsNodes().isNotEmpty()}
        node("L2").performSemanticsAction(SemanticsActions.RequestFocus){it()}
        fun send(code:Int){inst.sendKeyDownUpSync(code);ui.waitForIdle()}
        rows.forEachIndexed{i,row->
            val forward=i%2==0
            if(i!=0)send(KeyEvent.KEYCODE_DPAD_DOWN)
            (if(forward)row else row.reversed()).forEachIndexed{j,key->
                if(j!=0)send(if(forward)KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT)
                node(key).assertIsFocused().assertIsDisplayed()
                send(KeyEvent.KEYCODE_BUTTON_A)
                node(key).assertIsSelected()
            }
        }
        for(key in listOf("M2","B","R1","R2")){
            send(KeyEvent.KEYCODE_DPAD_UP)
            node(key).assertIsFocused()
        }
    }
}
