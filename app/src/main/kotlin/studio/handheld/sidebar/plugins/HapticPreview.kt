package studio.handheld.sidebar.plugins

import android.hardware.input.InputManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.InputDevice
import org.json.JSONObject
import studio.handheld.sidebar.ShellBridge

/** A bounded input-device pulse; never alters Android's global vibration preferences. */
class HapticPreview(private val r:PackageRuntime) {
    private val input=r.context.getSystemService(InputManager::class.java)
    private var motors=listOf<Vibrator>()
    private var last=0L
    private var pending:Runnable?=null
    @Volatile private var epoch=0
    private var shellRoute=false
    private val writes=java.util.concurrent.LinkedBlockingDeque<Runnable>().also{q->Thread({while(true)q.take().run()},"odin-haptic-preview").apply{isDaemon=true;start()}}
    init {
        input.registerInputDeviceListener(object:InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(id:Int) {}
            override fun onInputDeviceChanged(id:Int) { cancel() }
            override fun onInputDeviceRemoved(id:Int) { cancel() }
        },r.handler)
    }
    fun cancel():JSONObject {
        epoch++;writes.clear()
        if(shellRoute)writes.offerFirst(Runnable{runCatching{ShellBridge.request(obj("op" to "haptic-cancel"))}})
        pending?.let{r.handler.removeCallbacks(it)};pending=null
        motors.forEach{runCatching{it.cancel()}};motors=emptyList()
        return obj("status" to "cancelled").also{r.publish("official.core/haptics",it)}
    }
    fun preview(amplitude:Int):JSONObject {
        require(amplitude in 0..255)
        if(amplitude==0)return cancel()
        val devices=input.inputDeviceIds.toList().mapNotNull{input.getInputDevice(it)}.filter {
            (it.supportsSource(InputDevice.SOURCE_GAMEPAD)||it.supportsSource(InputDevice.SOURCE_JOYSTICK)) && it.vibratorManager.vibratorIds.isNotEmpty()
        }
        // Odin's embedded controller identifies as an external USB pad. IDs are never stable.
        val device=devices.sortedByDescending{if(it.vendorId==0x2020&&it.productId==0x0112)2 else if(!it.isExternal)1 else 0}.firstOrNull()
            ?:throw BridgeError("unavailable","未检测到可用的手柄马达")
        val selected=device.vibratorManager.vibratorIds.map{device.vibratorManager.getVibrator(it)}.filter{it.hasVibrator()}
        if(selected.isEmpty())throw BridgeError("unavailable","手柄未提供震动马达")
        // On Odin, this virtual Xbox pad forwards rumble through com.odin.mapping as TOUCH.
        // It is NOT a settings-independent physical motor path. Use the bounded shell adapter.
        shellRoute=device.vendorId==0x2020&&device.productId==0x0112
        if(shellRoute&&r.snapshot("official.core/channel").optJSONObject("value")?.optBoolean("connected")!=true)
            throw BridgeError("channelUnavailable","奥丁机身震动预览需要 USB 辅助通道")
        val generation=++epoch;writes.clear()
        pending?.let{r.handler.removeCallbacks(it)}
        val state=obj("status" to "requested","route" to "InputDevice","deviceId" to device.id,"device" to device.name,"vendorId" to device.vendorId,"productId" to device.productId,"motorCount" to selected.size,"amplitude" to amplitude,"amplitudeControl" to selected.all{it.hasAmplitudeControl()},"durationMs" to 55,"physicalConfirmation" to "notObservable")
        if(shellRoute)state.put("route","OdinShellPreview").put("device","Odin 机身马达 · USB").put("motorCount",1)
        val pulse=Runnable {
            pending=null
            try {
                if(shellRoute){
                    state.put("route","OdinShellPreview").put("device","Odin 机身马达 · USB").put("motorCount",1)
                    val issued=SystemClock.uptimeMillis()
                    writes.offerLast(Runnable{
                        if(generation==epoch){
                            val result=runCatching{ShellBridge.request(obj("op" to "haptic-preview","amplitude" to amplitude,"issuedAt" to issued))}
                            r.handler.post{if(generation==epoch){val out=result.getOrNull();val error=result.exceptionOrNull()?.message?:if(out?.optBoolean("ok")==true)null else out?.optString("error","震动请求未执行")
                                if(error==null){state.put("status",out!!.optString("status")).put("vibratingObserved",out.optBoolean("vibratingObserved"));r.publish("official.core/haptics",state)}
                                else r.publish("official.core/haptics",state.put("status","failed").put("error",error),"unavailable")}}
                        }
                    })
                }else{
                    motors=selected
                    selected.forEach{it.vibrate(VibrationEffect.createOneShot(55,if(it.hasAmplitudeControl())amplitude else VibrationEffect.DEFAULT_AMPLITUDE))}
                }
                last=SystemClock.uptimeMillis();state.put("requestedAt",last);r.publish("official.core/haptics",state)
            }catch(e:Exception){r.publish("official.core/haptics",state.put("status","failed").put("error",e.message),"unavailable")}
        }
        pending=pulse;val wait=(120-(SystemClock.uptimeMillis()-last)).coerceAtLeast(0)
        if(wait==0L)pulse.run()else r.handler.postDelayed(pulse,wait)
        return state
    }
}
