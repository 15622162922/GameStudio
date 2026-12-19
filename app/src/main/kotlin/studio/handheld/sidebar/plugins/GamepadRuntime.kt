package studio.handheld.sidebar.plugins

import android.app.KeyguardManager
import android.accessibilityservice.AccessibilityService
import android.content.Intent
import studio.handheld.sidebar.console.PadRecorder
import studio.handheld.sidebar.console.UiStore
import android.os.PowerManager
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import org.json.JSONArray
import org.json.JSONObject
import studio.handheld.sidebar.*
import java.util.concurrent.Executors

/** Digital bindings run on the service looper. Only controller I/O runs on the serial writer. */
class GamepadRuntime(private val r:PackageRuntime) {
    companion object {
        val codes=linkedMapOf("A" to 96,"B" to 97,"X" to 99,"Y" to 100,
            "L1" to 102,"R1" to 103,"L2" to 104,"R2" to 105,"L3" to 106,"R3" to 107,
            "START" to 108,"SELECT" to 109,"UP" to 19,"DOWN" to 20,"LEFT" to 21,"RIGHT" to 22,
            "M1" to 98,"M2" to 101, "HOME" to KeyEvent.KEYCODE_HOME,"BACK" to KeyEvent.KEYCODE_BACK)
        fun name(e:KeyEvent):String? {
            if(e.device?.name=="Odin Plugin Gamepad")return null
            if(e.keyCode==KeyEvent.KEYCODE_HOME || e.keyCode==KeyEvent.KEYCODE_BACK){
                val d=e.device?:return null
                if(d.supportsSource(InputDevice.SOURCE_GAMEPAD) || d.supportsSource(InputDevice.SOURCE_JOYSTICK))
                    return if(e.keyCode==KeyEvent.KEYCODE_HOME)"HOME" else "BACK"
                return null
            }
            if(!e.isFromSource(InputDevice.SOURCE_GAMEPAD) && !e.isFromSource(InputDevice.SOURCE_JOYSTICK)
                && (e.device?.supportsSource(InputDevice.SOURCE_GAMEPAD)!=true))return null
            return codes.entries.firstOrNull{it.value==e.keyCode}?.key
        }
    }
    private val library=PadLibrary(r.context.getSharedPreferences("gamepad_runtime",0))
    private val active get()=library.active
    private val worker=Executors.newSingleThreadExecutor()
    @Volatile private var epoch=0
    private var route="" // serial writer only
    private var output=""
    private var opening=false
    private var retry=0L
    private var lastHeartbeat=0L
    private var error=""
    private var foreground=""
    private val scheduled=Any()
    private val refs=mutableMapOf<Int,Int>()
    private data class Button(val device:Int,val key:String)
    private class Sequence(val row:JSONObject) {
        var taps=0
        var down=false
        var fired=false
        var held:Int?=null
        var serial=0
        var lastUp=0L
    }
    private val sequences=mutableMapOf<Button,Sequence>()
    private val consumed=mutableSetOf<Button>()
    private val power=r.context.getSystemService(PowerManager::class.java)
    private val keyguard=r.context.getSystemService(KeyguardManager::class.java)
    // A controller command may open the panel outside a game. This does not
    // enable remapping, macro playback or virtual controller creation there.
    private val launcher=runCatching{
        r.context.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),0)
            ?.activityInfo?.packageName
    }.getOrNull()
    private fun isHome(pkg:String)=pkg==launcher || pkg=="com.android.launcher3" || pkg=="com.droiddeck.launcher"
    private fun interactive(service:SidebarService)=!service.isPanelVisible && !service.transientActivity &&
        power.isInteractive && !keyguard.isKeyguardLocked && !PadRecorder.active && r.get("official.core")?.enabled==true
    private fun scope():String {
        val service=SidebarService.instance?:return ""
        if(!interactive(service))return ""
        val app=service.actualForeground.orEmpty()
        if(app==r.context.packageName || app.startsWith("com.android.") || app.startsWith("com.odin.") ||
            app=="android" || isHome(app))return ""
        return app
    }
    private fun syncScope(){
        val next=scope()
        if(next==foreground)return
        cancel()
        foreground=next
        publish()
    }
    private fun navKey(k:String)=k=="HOME" || k=="BACK"
    private fun requiresOutput(key:String,row:JSONObject):Boolean {
        if(!row.has("single") && !navKey(key))return true
        return row.keys().asSequence().any{
            val a=row.getJSONObject(it)
            when(a.optString("type")){
                "macro"->true
                "key","turbo"->!navKey(a.optString("target"))
                else->false
            }
        }
    }
    private fun needsOutput()=active.getJSONObject("bindings").let{rows->
        rows.keys().asSequence().any{requiresOutput(it,rows.getJSONObject(it))}
    }
    private fun isOpenPanel(a:JSONObject?)=a?.optString("type")=="command" && a.optString("target")=="sidebar"
    private fun canWatch(service:SidebarService):Boolean {
        if(!interactive(service) || !active.getBoolean("enabled"))return false
        val pkg=service.actualForeground
        if(pkg==r.context.packageName)return !UiStore.blocksPadShortcut()
        return isHome(pkg) || pkg.isEmpty() || scope().isNotEmpty()
    }
    private class Watch(val origin:String,val navigation:Boolean){
        var fired=false
    }
    private val watchers=mutableMapOf<Button,Watch>()
    private fun watchSidebar(b:Button,e:KeyEvent,row:JSONObject):Boolean{
        val service=SidebarService.instance?:return false
        if(!isOpenPanel(row.optJSONObject("long")) || !canWatch(service))return false
        // Leave ordinary taps in the original window. HOME/BACK are deferred
        // until release so a long press never navigates away before the timer.
        val watch=Watch(service.actualForeground,navKey(b.key))
        watchers[b]=watch
        r.handler.postAtTime({
            if(watchers[b]===watch && service===SidebarService.instance && service.actualForeground==watch.origin &&
                canWatch(service) && InputDevice.getDevice(b.device)!=null){
                watch.fired=true
                service.toggleConsole()
            }
        },watch,e.eventTime+active.getInt("holdMs"))
        return watch.navigation
    }
    private fun navigation(code:Int){
        val service=SidebarService.instance?:return
        if(interactive(service))service.performGlobalAction(if(code==KeyEvent.KEYCODE_HOME)
            AccessibilityService.GLOBAL_ACTION_HOME else AccessibilityService.GLOBAL_ACTION_BACK)
    }
    private var needOutput=needsOutput()
    private var servicePresent=false
    private val tick=object:Runnable{
        override fun run(){
            syncScope()
            val now=SystemClock.uptimeMillis()
            if(servicePresent!=(SidebarService.instance!=null)){
                servicePresent=SidebarService.instance!=null;publish()
            }
            if(watchers.isNotEmpty()){
                val service=SidebarService.instance
                watchers.entries.removeAll{(button,w)->
                    val stale=service==null || service.actualForeground!=w.origin ||
                        InputDevice.getDevice(button.device)==null || !w.fired && !canWatch(service)
                    if(stale)r.handler.removeCallbacksAndMessages(w)
                    stale
                }
            }
            if(sequences.keys.any{InputDevice.getDevice(it.device)==null}){cancel();publish()}
            if(foreground.isNotEmpty() && active.getBoolean("enabled") && needOutput){
                if(!opening && output.isEmpty() && now>=retry)open()
                if(output.isNotEmpty() && now-lastHeartbeat>900){lastHeartbeat=now;send("input-heartbeat")}
            }
            r.handler.postDelayed(this,120)
        }
    }
    init{r.handler.post{publish();tick.run()}}
    private fun publish(){
        fun backCode(n:Int,default:Int)=runCatching{
            android.provider.Settings.System.getInt(r.context.contentResolver,"remap_custom_to_m"+n+"_value",default)
        }.getOrDefault(default)
        val v=library.snapshot().put("connected",output.isNotEmpty()).put("paused",foreground.isEmpty())
            .put("route",output).put("error",error.ifBlank{null}).put("keys",JSONArray(codes.keys))
            .put("m1",backCode(1,98)).put("m2",backCode(2,101)).put("service",SidebarService.instance!=null).put("deadzoneWritable",false)
        r.publish("official.core/gamepad",v,"ready","Controller profiles")
    }
    private fun request(q:JSONObject):JSONObject {
        if(route=="local")return GamepadBridge.local(r.context,q)
        val v=ShellBridge.request(q)
        check(v.optBoolean("ok")){v.optString("error")}
        return v
    }
    private fun open(){
        opening=true
        val version=epoch
        worker.execute{
            val q=obj("op" to "input-open")
            val selected=runCatching{
                route="local"
                if(!runCatching{request(q).getBoolean("connected")}.getOrDefault(false)){
                    runCatching{request(obj("op" to "input-close"))}
                    route="bridge"
                    check(request(q).getBoolean("connected"))
                }
                route
            }.getOrDefault("")
            r.handler.post{
                if(version!=epoch)return@post
                output=selected;opening=false;lastHeartbeat=SystemClock.uptimeMillis()
                retry=SystemClock.uptimeMillis()+5000
                error=if(output=="")"虚拟手柄不可用，保留原键" else ""
                publish()
            }
        }
    }
    private fun send(op:String,key:Int=0,value:Int=0){
        val version=epoch
        val q=obj("op" to op,"key" to key,"value" to value,"issuedAt" to SystemClock.uptimeMillis())
        worker.execute{
            if(version!=epoch)return@execute
            try{check(request(q).optBoolean("connected"))}
            catch(e:Exception){r.handler.post{if(version==epoch){cancel();error="虚拟手柄已断开";publish()}}}
        }
    }
    private fun press(code:Int,on:Boolean){
        val old=refs[code]?:0
        val next=if(on)old+1 else (old-1).coerceAtLeast(0)
        refs[code]=next
        if(code==KeyEvent.KEYCODE_BACK || code==KeyEvent.KEYCODE_HOME){
            if(old>0 && next==0)navigation(code)
            return
        }
        if(old==0 && next>0)send("input-event",code,1)
        if(old>0 && next==0)send("input-event",code,0)
    }
    private fun at(time:Long,action:()->Unit){
        val version=epoch
        r.handler.postAtTime({
            if(version==epoch && foreground.isNotEmpty()){
                if(scope()!=foreground)syncScope() else action()
            }
        },scheduled,time)
    }
    fun cancel(){
        epoch++
        r.handler.removeCallbacksAndMessages(scheduled)
        watchers.values.forEach{r.handler.removeCallbacksAndMessages(it)}
        watchers.clear()
        sequences.clear();refs.clear()
        val close=opening || output.isNotEmpty()
        output="";opening=false;retry=0
        if(close)worker.execute{runCatching{request(obj("op" to "input-close"))};route=""}
        consumed.removeAll{InputDevice.getDevice(it.device)==null}
    }
    private fun runMacro(id:String){
        val macro=active.array("macros").objects().firstOrNull{it.getString("id")==id}?:return
        var atMs=SystemClock.uptimeMillis()
        for(item in macro.array("steps").objects()){
            val step=PadStep.read(item)
            if(step.op=="wait")atMs+=step.ms else at(atMs){press(codes.getValue(step.key),step.op=="down")}
        }
    }
    private fun execute(action:JSONObject,held:Sequence?=null){
        val target=action.getString("target")
        when(action.getString("type")){
            "key" -> {
                val code=codes.getValue(target)
                press(code,true)
                if(held!=null)held.held=code else at(SystemClock.uptimeMillis()+55){press(code,false)}
            }
            "turbo" -> {
                val code=codes.getValue(target)
                fun pulse(){
                    if(held?.down!=true)return
                    val now=SystemClock.uptimeMillis()
                    press(code,true)
                    at(now+40){press(code,false)}
                    at(now+action.getInt("intervalMs")){pulse()}
                }
                pulse()
            }
            "macro" -> runMacro(target)
            "app" -> r.call("official.core","app.launch",obj("package" to target))
            "command" -> when(target){
                "sidebar" -> SidebarService.instance?.toggleConsole()
                "console" -> r.call("official.core","app.launch",obj("package" to r.context.packageName))
                else -> r.call("official.core","plugin.executeControl",obj("controlId" to target))
            }
        }
    }
    private fun settle(b:Button,s:Sequence){
        sequences.remove(b)
        // If only triple is bound, two taps still perform the usual single twice.
        val g=when(s.taps){3->"triple";2->"double";else->"single"}
        val action=s.row.optJSONObject(g)
        if(action!=null)execute(action) else {
            val single=s.row.optJSONObject("single")?:obj("type" to "key","target" to b.key)
            val now=SystemClock.uptimeMillis()
            repeat(s.taps){i->at(now+i*90L){execute(single)}}
        }
    }
    fun key(e:KeyEvent):Boolean{
        val key=name(e)?:return false
        val b=Button(e.deviceId,key)
        watchers[b]?.let{w->
            if(e.action==KeyEvent.ACTION_UP){
                watchers.remove(b);r.handler.removeCallbacksAndMessages(w)
                if(w.navigation && !w.fired && !e.isCanceled && SidebarService.instance?.actualForeground==w.origin)
                    navigation(e.keyCode)
            }
            return w.navigation || w.fired
        }
        if(e.action==KeyEvent.ACTION_UP && !consumed.remove(b))return false
        if(e.action==KeyEvent.ACTION_DOWN && e.repeatCount>0)return b in consumed
        if(e.action==KeyEvent.ACTION_DOWN && !active.getBoolean("enabled"))return false
        syncScope()
        if(e.action==KeyEvent.ACTION_UP){
            val s=sequences[b]?:return true
            s.down=false;s.lastUp=e.eventTime
            s.held?.let{press(it,false)}
            if(s.fired || e.isCanceled){sequences.remove(b);return true}
            s.taps++
            val wait=s.taps<3 && (s.row.has("triple") || s.taps==1 && s.row.has("double"))
            val n=++s.serial
            if(!wait)settle(b,s) else at(e.eventTime+active.getInt("gapMs")){
                if(sequences[b]===s && s.serial==n)settle(b,s)
            }
            return true
        }
        if(e.action!=KeyEvent.ACTION_DOWN || !active.getBoolean("enabled"))return false
        val stored=active.getJSONObject("bindings").optJSONObject(key)?:return false
        // Do not consume a real game key for a dormant plugin command.
        val row=if(r.engineEnabled("framegen"))stored else JSONObject().apply{
            stored.keys().forEach { gesture ->
                val action=stored.getJSONObject(gesture)
                val target=action.optString("target")
                if(action.optString("type")!="command" || (!target.startsWith("framegen") && !target.startsWith("upscale")))
                    put(gesture,action)
            }
        }
        if(row.length()==0)return false
        if(foreground.isEmpty() || output.isEmpty() && requiresOutput(key,row))
            return watchSidebar(b,e,row)
        if(sequences[b]?.down==true)return true
        consumed.add(b)
        sequences[b]?.let{if(e.eventTime-it.lastUp>active.getInt("gapMs"))settle(b,it)}
        val s=sequences.getOrPut(b){Sequence(row)}
        s.down=true
        val n=++s.serial
        if(row.length()==1 && row.has("single")){
            s.fired=true;execute(row.getJSONObject("single"),s)
        }else if(row.has("long"))at(e.eventTime+active.getInt("holdMs")){
            if(sequences[b]===s && s.down && s.serial==n){
                s.fired=true;execute(row.getJSONObject("long"),s)
            }
        }
        return true
    }
    fun operation(op:String,args:JSONObject,done:(Any?,Exception?)->Unit){
        try{
            if(op!="cancel")library.update(op,args)
            cancel();error="";needOutput=needsOutput();publish()
            done(obj("status" to "succeeded","reported" to library.snapshot()),null)
        }catch(e:Exception){done(null,e)}
    }
}
