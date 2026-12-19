package studio.handheld.sidebar.console

import android.os.Bundle
import android.view.KeyEvent
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.RowScope
import androidx.compose.ui.Modifier

// Debug-only, opt-in trace. Never log text field contents, macro events or command arguments.
internal inline fun navTrace(message:()->String){
    if(studio.handheld.sidebar.BuildConfig.DEBUG && android.util.Log.isLoggable("OdinNav",android.util.Log.DEBUG))
        android.util.Log.d("OdinNav",message())
}

enum class Adjustment { Slider, Options, Colour, Curve }
data class FocusMark(val card:String,val control:String,val position:Int)

/** Logical state belongs to one window. No View or FocusRequester survives a composition. */
class NavigationSession {
    private val positions=mutableMapOf<String,FocusMark>()
    var inContent by mutableStateOf(false)
    var board:ColumnBoard?=null
    var inputBarrier:()->Unit={}
    var crossing:()->Unit={}
    var touchActive by mutableStateOf(false)
    fun touch(){
        touchActive=true
        // Tapping a curve point or Apply must retain its uncommitted draft.
        if(edit!=Adjustment.Curve)finish()
        inputBarrier()
    }
    var edit by mutableStateOf<Adjustment?>(null)
        private set
    private var owner:Any?=null
    private var leave:()->Unit={}
    var action by mutableStateOf("确认")
    var returnDetail:(()->Unit)?=null
    val canTurn get()=edit==null || edit==Adjustment.Slider
    fun start(id:Any,mode:Adjustment,exit:()->Unit){
        finish()
        owner=id
        leave=exit
        edit=mode
        inputBarrier()
    }
    fun finish(id:Any?=null){
        if(owner==null || id!=null && owner!==id)return
        val exit=leave
        owner=null
        leave={}
        edit=null
        inputBarrier()
        exit()
    }
    fun rail(){
        finish()
        inContent=false
        action="进入"
    }
    fun remember(route:String,mark:FocusMark,hint:String){
        positions[route]=mark
        action=hint
        inContent=true
    }
    fun mark(route:String)=positions[route]
    fun save(out:Bundle){
        out.putBoolean("inContent",inContent)
        out.putBundle("anchors",Bundle().apply{
            positions.forEach{(key,m)->putStringArray(key,arrayOf(m.card,m.control,m.position.toString()))}
        })
    }
    fun restore(src:Bundle){
        inContent=src.getBoolean("inContent")
        val anchors=src.getBundle("anchors")?:return
        for(key in anchors.keySet()){
            val (card,control,index)=anchors.getStringArray(key)?:continue
            positions[key]=FocusMark(card,control,index.toInt())
        }
    }
}

val LocalNavigation=staticCompositionLocalOf<NavigationSession?>{null}

@Composable
fun NavigationWindow(session:NavigationSession,content:@Composable ()->Unit){
    val view=LocalView.current
    if(session.edit!=null){
        val target=LocalStore.current.objectValue("scope").optString("scope","global")
        DisposableEffect(session,target){onDispose{session.finish()}}
    }
    DisposableEffect(view,session){
        val listener=android.view.ViewTreeObserver.OnWindowFocusChangeListener { focused->
            if(!focused){session.finish();session.inputBarrier()}
        }
        view.viewTreeObserver.addOnWindowFocusChangeListener(listener)
        onDispose{
            if(view.viewTreeObserver.isAlive)view.viewTreeObserver.removeOnWindowFocusChangeListener(listener)
            session.finish()
        }
    }
    CompositionLocalProvider(LocalNavigation provides session,content=content)
}

@Composable
fun RowScope.ControlHints(session:NavigationSession,rail:Boolean,compact:Boolean=false){
    val mode=session.edit
    if(session.canTurn)ShoulderHints(if(!compact)"切换分组" else if(mode==null)"切页" else "",compact)
    if(!compact)Spacer(Modifier.weight(1f))
    val direction=when(mode){
        Adjustment.Slider->"左右调值"
        Adjustment.Options->"左右选择"
        Adjustment.Curve->"左右选点 · 上下调速"
        Adjustment.Colour->"调色"
        null->"移动"
    }
    if(!compact || mode!=null)PadHint("方向",direction,compact)
    val live=mode==Adjustment.Slider || mode==Adjustment.Colour
    PadHint("A",when{live->"完成";mode!=null->"应用";rail->"进入";else->session.action},compact)
    PadHint("B",when{live->"完成";mode!=null->"取消";rail&&compact->"关闭";else->"返回"},compact)
}

internal fun KeyEvent.confirm()=keyCode==KeyEvent.KEYCODE_BUTTON_A || keyCode==KeyEvent.KEYCODE_ENTER || keyCode==KeyEvent.KEYCODE_DPAD_CENTER
internal fun KeyEvent.back()=keyCode==KeyEvent.KEYCODE_BUTTON_B || keyCode==KeyEvent.KEYCODE_BACK || keyCode==KeyEvent.KEYCODE_ESCAPE
internal fun KeyEvent.isDirection()=keyCode in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT
internal fun KeyEvent.duplicateAction()=action==KeyEvent.ACTION_DOWN && repeatCount>0 &&
    (confirm() || back() || keyCode in listOf(KeyEvent.KEYCODE_BUTTON_Y,KeyEvent.KEYCODE_BUTTON_X,
        KeyEvent.KEYCODE_BUTTON_L1,KeyEvent.KEYCODE_BUTTON_R1,KeyEvent.KEYCODE_Q,KeyEvent.KEYCODE_E))
