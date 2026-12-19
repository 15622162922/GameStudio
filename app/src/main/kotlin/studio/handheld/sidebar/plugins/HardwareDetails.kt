package studio.handheld.sidebar.plugins

import android.app.ActivityManager
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.os.BatteryManager
import android.view.Display
import org.json.JSONArray

/** Full structured telemetry; the old scalar capabilities remain compatible. */
internal class HardwareDetails(private val r: PackageRuntime) {
    fun sample() {
        val c=r.context
        val b=c.registerReceiver(null,IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val manager=c.getSystemService(BatteryManager::class.java)
        fun property(id:Int):Int?=runCatching{manager.getIntProperty(id)}.getOrNull()?.takeUnless{it==Int.MIN_VALUE}
        fun extra(key:String):Int?=b?.takeIf{it.hasExtra(key)}?.getIntExtra(key,-1)
        val plugged=extra(BatteryManager.EXTRA_PLUGGED);val status=extra(BatteryManager.EXTRA_STATUS)
        val volts=extra(BatteryManager.EXTRA_VOLTAGE)?.takeIf{it>0}
        val rawCurrent=property(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        val alignedCurrent=rawCurrent?.let{when(status){BatteryManager.BATTERY_STATUS_CHARGING->kotlin.math.abs(it.toLong());BatteryManager.BATTERY_STATUS_DISCHARGING->-kotlin.math.abs(it.toLong());else->it.toLong()}}
        val batteryPower=if(volts!=null&&alignedCurrent!=null)volts*alignedCurrent/1e9 else null
        r.publish("official.core/batteryDetails",obj(
            "voltageMv" to volts,
            "batteryPowerW" to batteryPower,"powerSignBasis" to "chargingStatusAligned_currentSignOtherwise",
            "currentUa" to property(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW),
            "averageCurrentUa" to property(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE),
            "chargeCounterUah" to property(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER),
            "temperatureC" to extra(BatteryManager.EXTRA_TEMPERATURE)?.div(10.0),
            "capacityPercent" to property(BatteryManager.BATTERY_PROPERTY_CAPACITY),
            "statusCode" to status,"status" to when(status){2->"charging";3->"discharging";4->"notCharging";5->"full";else->"unknown"},
            "pluggedMask" to plugged,"chargingSources" to JSONArray(buildList{if(plugged!=null){if(plugged and 1!=0)add("ac");if(plugged and 2!=0)add("usb");if(plugged and 4!=0)add("wireless");if(plugged and 8!=0)add("dock")}}),
            "healthCode" to extra(BatteryManager.EXTRA_HEALTH),"present" to b?.getBooleanExtra(BatteryManager.EXTRA_PRESENT,false),
            "technology" to b?.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY),
            "currentSignConvention" to "positiveCharging_negativeDischarging","powerScope" to "battery_not_wholeDevice"
        ),if(b==null)"unavailable"else"ready","BatteryManager / ACTION_BATTERY_CHANGED")
        val memory=ActivityManager.MemoryInfo();c.getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
        r.publish("official.core/memoryDetails",obj("totalBytes" to memory.totalMem,"availableBytes" to memory.availMem,"usedBytes" to memory.totalMem-memory.availMem,"lowMemory" to memory.lowMemory,"thresholdBytes" to memory.threshold),source="ActivityManager.MemoryInfo")
        val display=c.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val size=android.graphics.Point();display?.getRealSize(size)
        r.publish("official.core/display",display?.let{d->obj("displayId" to d.displayId,"widthPx" to size.x,"heightPx" to size.y,"refreshRateHz" to d.refreshRate,"rotation" to d.rotation,"state" to d.state,"activeModeId" to d.mode.modeId,
            "supportedModes" to JSONArray(d.supportedModes.map{m->obj("modeId" to m.modeId,"widthPx" to m.physicalWidth,"heightPx" to m.physicalHeight,"refreshRateHz" to m.refreshRate)}))},if(display==null)"unavailable"else"ready","DisplayManager")
    }
}
