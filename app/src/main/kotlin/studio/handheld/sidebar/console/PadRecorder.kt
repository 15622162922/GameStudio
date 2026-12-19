package studio.handheld.sidebar.console

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.runtime.*
import studio.handheld.sidebar.plugins.GamepadRuntime
import studio.handheld.sidebar.plugins.PadStep

/** Only records in the focused editor. Controller HOME/BACK arrive via SidebarService. */
object PadRecorder {
    var active by mutableStateOf(false)
        private set
    var preview by mutableStateOf(emptyList<PadStep>())
        private set
    private val timer=Handler(Looper.getMainLooper())
    private var finished:((List<PadStep>)->Unit)?=null
    private val events=mutableListOf<Pair<Long,PadStep>>()
    private val down=linkedMapOf<String,Int>()
    private var device:Int?=null
    private val limit=Runnable{stop()}
    fun start(finish:(List<PadStep>)->Unit){
        events.clear();down.clear();device=null
        preview=emptyList();finished=finish;active=true
        timer.postDelayed(limit,PadStep.MAX_TIME.toLong())
    }
    private fun timeline():List<PadStep> = buildList {
        val start=events.firstOrNull()?.first?:0
        var last=start
        for((time,event) in events){
            var delay=minOf(time,start+PadStep.MAX_TIME)-last
            while(delay>0){
                val slice=delay.coerceAtMost(60000)
                add(PadStep("wait",ms=slice.toInt()))
                delay-=slice
            }
            add(event);last=time
        }
    }
    fun captureNavigation(e:KeyEvent):Boolean{
        if(!active || GamepadRuntime.name(e) !in listOf("HOME","BACK"))return false
        return capture(e)
    }
    fun capture(e:KeyEvent):Boolean{
        if(!active)return false
        val key=GamepadRuntime.name(e)
        if(key==null){
            if(e.action==KeyEvent.ACTION_DOWN && e.keyCode in listOf(KeyEvent.KEYCODE_BACK,KeyEvent.KEYCODE_ESCAPE))stop()
            return KeyEvent.isGamepadButton(e.keyCode) || e.keyCode in listOf(4,111,19,20,21,22,23)
        }
        if(e.repeatCount!=0 || device!=null && e.deviceId!=device)return true
        if(e.action==KeyEvent.ACTION_DOWN && key !in down){
            device=e.deviceId
            val other=when(key){"START"->"SELECT";"SELECT"->"START";else->""}
            if(other in down){
                events.removeAt(down.remove(other)!!)
                stop(e.eventTime)
                return true
            }
            down[key]=events.size
            events.add(e.eventTime to PadStep("down",key))
        }else if(e.action==KeyEvent.ACTION_UP && down.remove(key)!=null){
            events.add(e.eventTime to PadStep("up",key))
        }else return true
        preview=timeline()
        if(preview.size+down.size>=PadStep.MAX_STEPS-6)stop(e.eventTime)
        return true
    }
    fun stop(now:Long=SystemClock.uptimeMillis()){
        if(!active)return
        active=false;timer.removeCallbacks(limit)
        down.keys.reversed().forEach{events.add(now to PadStep("up",it))}
        val steps=timeline()
        val callback=finished
        finished=null;down.clear();events.clear();preview=emptyList()
        if(steps.isNotEmpty())callback?.invoke(steps)
    }
}
