package studio.handheld.sidebar.console

import androidx.test.platform.app.InstrumentationRegistry
import android.os.SystemClock
import org.junit.Test
import org.junit.Assert.*
import org.json.JSONObject
import studio.handheld.sidebar.GamepadBridge

class LocalPadTest {
 @Test fun localController(){
  val c=InstrumentationRegistry.getInstrumentation().targetContext
  fun run(op:String)=GamepadBridge.local(c,JSONObject().put("op",op))
  try{
   val info=run("input-open")
   assertTrue(info.getBoolean("connected"))
   val pad=android.view.InputDevice.getDevice(info.getInt("deviceId"))
   assertEquals("Odin Plugin Gamepad",pad?.name)
   SystemClock.sleep(120)
   assertTrue(run("input-heartbeat").getBoolean("connected"))
  }finally{run("input-close")}
 }
}
