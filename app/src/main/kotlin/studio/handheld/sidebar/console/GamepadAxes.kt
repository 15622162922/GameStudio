package studio.handheld.sidebar.console

import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import kotlin.math.abs

/** Evdev only sends changed axes: repeat belongs to the focused window, not MotionEvent cadence. */
class GamepadAxes {
    private val handler = Handler(Looper.getMainLooper())
    private var direction = 0
    private var repeating = false
    private var sourceDevice=-1
    private var sourcePair=-1
    private var requireCenter=false
    private var hardwareDirection=0
    private var hardwareDevice=-1
    private var blockedDirection=0
    private val pairs=arrayOf(
        MotionEvent.AXIS_X to MotionEvent.AXIS_Y, MotionEvent.AXIS_Z to MotionEvent.AXIS_RZ,
        MotionEvent.AXIS_RX to MotionEvent.AXIS_RY, MotionEvent.AXIS_HAT_X to MotionEvent.AXIS_HAT_Y
    )
    // A held direction can enter the next card once. Give the player time to stop there.
    private var holdUntil=0L
    fun crossing(){
        holdUntil=android.os.SystemClock.uptimeMillis()+320
        if(direction==0)return
        generation++
        handler.removeCallbacks(repeat)
        handler.postDelayed(repeat,320)
    }
    fun barrier(){
        if(direction!=0)requireCenter=true
        blockedDirection=hardwareDirection
        clearRepeat()
    }
    // A physical hat can also generate a DPAD KeyEvent. Whichever arrives first owns it.
    fun consumeDuplicate(e:KeyEvent):Boolean{
        if(!e.isDirection() || e.deviceId<0)return false
        val duplicate=e.deviceId==sourceDevice && sourcePair==3 && e.keyCode==direction
        if(e.action==KeyEvent.ACTION_UP){
            if(hardwareDirection==e.keyCode)hardwareDirection=0
            if(blockedDirection==e.keyCode)blockedDirection=0
            return duplicate
        }
        if(duplicate)return true
        if(e.repeatCount>0 && (e.keyCode==blockedDirection ||
            (e.keyCode==hardwareDirection && e.deviceId==hardwareDevice && e.eventTime<holdUntil)))return true
        if(e.repeatCount==0){holdUntil=0L;blockedDirection=0}
        hardwareDirection=e.keyCode
        hardwareDevice=e.deviceId
        return false
    }
    fun keyEvent(key: Int) = KeyEvent(0L, android.os.SystemClock.uptimeMillis(), KeyEvent.ACTION_DOWN, key, if(repeating) 1 else 0)
    private var generation = 0
    private var emit: ((Int) -> Unit)? = null
    private val repeat =
        object : Runnable {
            override fun run() {
                val token = generation
                if (direction == 0) return
                if(sourceDevice>0 && InputDevice.getDevice(sourceDevice)==null){stop();return}
                repeating = true
                emit?.invoke(direction)
                if (token == generation && direction != 0) handler.postDelayed(this, 105)
            }
        }

    fun stop(){
        barrier()
        hardwareDirection=0
        requireCenter=false
        sourceDevice=-1
        sourcePair=-1
    }
    private fun clearRepeat(){
        generation++
        handler.removeCallbacks(repeat)
        direction = 0
        repeating = false
        emit = null
    }

    fun dispatch(e: MotionEvent, send: (Int) -> Unit): Boolean {
        if (e.source and InputDevice.SOURCE_JOYSTICK != InputDevice.SOURCE_JOYSTICK) return false
        val pair=pairs.indices.maxBy{index->
            val (x,y)=pairs[index]
            maxOf(abs(e.getAxisValue(x)),abs(e.getAxisValue(y)))
        }
        val x=e.getAxisValue(pairs[pair].first)
        val y=e.getAxisValue(pairs[pair].second)
        val ax=abs(x);val ay=abs(y)
        val magnitude=maxOf(ax,ay)
        if(e.actionMasked==MotionEvent.ACTION_CANCEL || magnitude<.35f){
            if(sourceDevice<0 || sourceDevice==e.deviceId){
                clearRepeat();requireCenter=false
                sourceDevice=-1;sourcePair=-1
            }
            return true
        }
        if(magnitude<.5f || requireCenter)return true
        val same=e.deviceId==sourceDevice && pair==sourcePair
        val horizontal=when{
            !same || direction==0->ax>ay
            direction==KeyEvent.KEYCODE_DPAD_LEFT || direction==KeyEvent.KEYCODE_DPAD_RIGHT->ay<ax+.15f
            else->ax>ay+.15f
        }
        val next=if(horizontal){
            if(x>0)KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
        }else if(y>0)KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP
        if(pair==3 && e.deviceId==hardwareDevice && hardwareDirection==next)return true
        if(!same)clearRepeat()
        sourceDevice=e.deviceId
        sourcePair=pair
        emit = send
        if (next != direction) {
            clearRepeat()
            direction = next
            emit = send
            val token = generation
            send(next)
            if (token == generation && direction != 0) handler.postDelayed(repeat, 320)
        }
        return true
    }
}

/** Popup/Dialog views have independent windows and must own their own repeater. */
fun bindWindowAxes(view: View,session:NavigationSession?=null): () -> Unit {
    val axes = GamepadAxes()
    session?.inputBarrier=axes::barrier
    val observer = view.viewTreeObserver
    val focus = ViewTreeObserver.OnWindowFocusChangeListener { if (!it) axes.stop() }
    val attach =
        object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit

            override fun onViewDetachedFromWindow(v: View) = axes.stop()
        }
    observer.addOnWindowFocusChangeListener(focus)
    view.addOnAttachStateChangeListener(attach)
    view.setOnGenericMotionListener { _, event ->
        axes.dispatch(event) { key ->
            view.requestFocusFromTouch()
            view.dispatchKeyEvent(axes.keyEvent(key))
            view.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
        }
    }
    return {
        axes.stop()
        session?.inputBarrier={}
        view.setOnGenericMotionListener(null)
        view.removeOnAttachStateChangeListener(attach)
        if (observer.isAlive) observer.removeOnWindowFocusChangeListener(focus)
    }
}
