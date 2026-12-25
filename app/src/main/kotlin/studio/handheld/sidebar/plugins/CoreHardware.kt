package studio.handheld.sidebar.plugins

import android.app.ActivityManager
import android.app.KeyguardManager
import android.content.Intent
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject
import studio.handheld.sidebar.*
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/** All Stage 2B writes and telemetry live here; every frontend is a bus client. */
class CoreHardware(private val r:PackageRuntime) {
    private val context=r.context
    private val prefs=context.getSharedPreferences("core_profiles_v1",0)
    private val pendingProfiles=mutableMapOf<String,JSONObject>()
    private val persistProfiles=Runnable{flushProfiles()}
    fun flushProfiles(){r.handler.removeCallbacks(persistProfiles);if(pendingProfiles.isEmpty())return;val edit=prefs.edit();pendingProfiles.forEach{(k,v)->edit.putString(k,v.toString())};pendingProfiles.clear();edit.apply()}
    private val worker=Executors.newSingleThreadExecutor()
    private var started=false
    private var busy=false
    private var service:SidebarService?=null
    private var hud:HudOverlay?=null
    private var app=""
    private var selection="global"
    private var connected=false
    private var sampleNumber=0
    private var cpuTotal=0L
    private var cpuIdle=0L
    private var fan=defaultFan()
    private var fanOwner:String?=null
    @Volatile private var fanEpoch=0
    private var confirmedFan=defaultFan()
    private var fanPending:Runnable?=null
    private var fanCompletion:((Any?,Exception?)->Unit)?=null
    private var lastFanSubmit=0L
    private val fanQueue=java.util.concurrent.LinkedBlockingDeque<Runnable>().also { q -> Thread({while(true)q.take().run()},"odin-fan-writes").apply{isDaemon=true;start()} }
    private val radioEpoch=mutableMapOf<String,Int>()
    private val radioPending=mutableSetOf<String>()
    private val haptics=HapticPreview(r)
    private val details=HardwareDetails(r)
    val peripherals=PeripheralHardware(r)
    private var frameOwner:String?=null
    private var upscaleOwner:String?=null
    private var recorderOwner:String?=null
    // Keep the two layer reads from a single poll together, including partial failures.
    private data class PresentPair(
        val session:Long, val revision:Long, val game:String,
        val source:JSONObject?, val output:JSONObject?, val latency:JSONObject?
    )
    private var presents:PresentPair?=null
    private var pendingFanOwner:String?=null
    private var fanRestore:JSONObject?=null
    private var hudConfig=defaultHud()
    private var hudError:String?=null
    private var fps=0
    private var fpsEpoch=0
    private var profileEpoch=0
    private var lastForegroundApplied=""
    private val tick=object:Runnable{override fun run(){poll();r.handler.postDelayed(this,1000)}}
    val ids=setOf("rgb","displayColor","gamepad","performance","recorder","upscale","framegen","npu","batteryDetails","display","memoryDetails","channel","foreground","scope","profiles","fan","fanRpm","temperature","fps","frames","cpuUsage","cpuFrequency","cpuClusters","gpuUsage","gpuFrequency","memory","power","networkLatency","wifi","bluetooth","haptics","hud")
    private val networkRefresh=Runnable{sampleNumber=0;poll()}
    init {
        RecorderSession.init(context)
        RecorderSession.listener=Runnable{publish("recorder",RecorderSession.snapshot())}
        UpscaleSession.listener=Runnable{publish("upscale",UpscaleSession.snapshot())}
        FrameSession.listener=Runnable{publishGeneration();renderHud()}
        FrameCompute.attach(context,r.engineEnabled("npu"))
        context.registerReceiver(object:android.content.BroadcastReceiver(){override fun onReceive(c:android.content.Context?,i:Intent?){r.handler.removeCallbacks(networkRefresh);r.handler.postDelayed(networkRefresh,150)}},android.content.IntentFilter().apply{addAction(android.net.wifi.WifiManager.WIFI_STATE_CHANGED_ACTION);addAction(android.net.wifi.WifiManager.NETWORK_STATE_CHANGED_ACTION)})
        r.invalidators.add { id ->
            if(id=="official.core" || id=="*" || id==fanOwner || id==pendingFanOwner) releaseFan("插件停用/重载")
            if(id=="official.core" || id=="*" || id==upscaleOwner){UpscaleSession.stop(context);upscaleOwner=null}
            if(id=="official.core" || id=="*" || id==frameOwner){FrameSession.stop(context);frameOwner=null}
            if(id=="official.core" || id=="*" || id==recorderOwner){if(RecorderSession.busy())RecorderSession.stop(context);recorderOwner=null}
            if(id=="official.core") {peripherals.cancel();hudConfig=defaultHud();hud?.stopBus();publishHud()}
        }
    }
    fun syncEngines() {
        if(!r.engineEnabled("upscale")){
            if(RecorderSession.source=="强化后"){
                RecorderSession.source="原始"
                if(RecorderSession.busy())r.notice="画面强化已停用 · 录制切回原始画面"
                publish("recorder",RecorderSession.snapshot())
            }
            if(UpscaleSession.enabled){UpscaleSession.stop(context);upscaleOwner=null}
        }else publish("upscale",UpscaleSession.snapshot())
        if(FrameSession.enabled && (!r.engineEnabled("framegen") || (!r.engineEnabled("npu") && FrameCompute.mode!="GPU"))){
            FrameSession.stop(context)
            frameOwner=null
        }
        FrameCompute.attach(context,r.engineEnabled("npu"))
        restoreVisual(if(selection=="global")app.ifEmpty{"global"} else selection)
        publishGeneration()
        renderHud()
        publishHud()
    }
    fun start(){if(started)return;started=true;syncEngines();publish("fan",fan,"unavailable");publish("hud",hudConfig);publish("haptics",obj("amplitude" to 0,"status" to "idle"));publishScope();r.handler.post(tick)}
    fun attach(value:SidebarService){service=value;hud?.setBusVisibilityListener(null);hud?.stopBus();hud=HudOverlay(value).also{it.setBusVisibilityListener{publishHud()}};start();publishScope();renderHud();publishHud()}
    fun ownerLost(id:String){if(fanOwner==id || pendingFanOwner==id)releaseFan("控制插件失联")}
    fun detach(){peripherals.cancel();if(RecorderSession.busy())RecorderSession.stop(context);RecorderSession.resetKeys();UpscaleSession.stop(context);FrameSession.stop(context);flushProfiles();haptics.cancel();releaseFan("服务断开");hud?.setBusVisibilityListener(null);hud?.stopBus();hud=null;service=null;publishScope();publishHud()}
    fun screen(active:Boolean){if(!active){peripherals.cancel();if(RecorderSession.busy())RecorderSession.stop(context);RecorderSession.resetKeys();if(UpscaleSession.enabled)UpscaleSession.stop(context);if(FrameSession.enabled)FrameSession.stop(context);flushProfiles();haptics.cancel();releaseFan("息屏交还原厂");hud?.stopBus()}else renderHud();publishHud()}
    private fun interactive()=context.getSystemService(PowerManager::class.java).isInteractive() && !context.getSystemService(KeyguardManager::class.java).isKeyguardLocked
    fun foreground(pkg:String){
        if(pkg==context.packageName||pkg.startsWith("com.android.")||pkg.startsWith("com.odin.")||pkg=="android"||pkg=="com.droiddeck.launcher")return
        if(!pkg.matches(Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")))return
        if(app==pkg)return
        app=pkg;presents=null;publishScope();publish("frames",null,"unavailable");readFps(pkg)
        if(r.get("official.core")?.enabled==true && lastForegroundApplied!=pkg){lastForegroundApplied=pkg;applySaved(pkg)}
    }
    private fun publishScope(){
        publish("foreground",obj("package" to app.ifEmpty{null},"source" to "AccessibilityService","serviceConnected" to (service!=null),"kind" to "lastExternalApp"),if(service==null)"permissionRequired"else if(app.isEmpty())"unavailable"else"ready")
        publish("scope",obj("scope" to selection,"package" to app.ifEmpty{null},"independent" to (app.isNotEmpty()&&(prefs.contains(app)||pendingProfiles.containsKey(app))),"fpsDefault" to effective(selection).optInt("fps",0)))
        publish("profiles",obj("scope" to selection,"saved" to (prefs.contains(selection)||pendingProfiles.containsKey(selection)),"packages" to JSONArray(prefs.all.keys.filter{it!="global"})))
    }
    private fun publish(id:String,value:Any?,availability:String="ready"){
        val owner=EnginePacks.owner(id)?:"official.core"
        if(owner!="official.core" && !r.engineEnabled(id))return
        r.publish("$owner/$id",value,availability,"$owner native")
    }
    fun snapshot(id:String)=r.snapshot("official.core/$id")
    private fun shell(command:JSONObject):JSONObject {
        val out=ShellBridge.request(command)
        if(!out.optBoolean("ok"))throw BridgeError("channelError",out.optString("error","设备拒绝操作"))
        return out
    }
    private fun async(block:()->Any?,done:(Any?,Exception?)->Unit){worker.execute{try{val result=block();r.handler.post{done(result,null)}}catch(e:Exception){r.handler.post{done(null,e)}}}}
    private fun requireCore(){r.requireEnabled("official.core")}
    private fun requireChannel(){if(!connected)throw BridgeError("channelUnavailable","USB 辅助未连接，请在电脑运行 activate-usb.ps1")}
    fun invoke(caller:String,id:String,operation:String,args:JSONObject,completion:(Any?,Exception?)->Unit){
        val targetScope=selection
        val patch=JSONObject(args.toString())
        val done:(Any?,Exception?)->Unit={value,error ->
            if(error==null && operation=="set" && (value as? JSONObject)?.optString("status")!="superseded" && !args.optBoolean("transient")) rememberChange(targetScope,id,patch)
            if(error==null && operation in listOf("configure","requestConsent","start") &&
                id in listOf("upscale","framegen") && !args.optBoolean("transient")){
                rememberChange(targetScope,id,patch)
            }
            completion(value,error)
        }
        try {
            r.permitted(caller,"bus.invoke");requireCore()
            EnginePacks.owner(id)?.let { if(r.get(it)==null) throw BridgeError("notInstalled","未安装画面强化插件");r.requireEnabled(it) }
            if(id=="recorder" && args.optString("source")=="强化后" && !enhancedSourceAvailable())
                throw BridgeError("unavailable","强化画面不可用")
            if(operation=="set"&&!args.optBoolean("transient")&&id in listOf("fan","fps","hud","wifi","bluetooth"))profileEpoch++
            when(id){
                "gamepad" -> {
                    if(operation=="bind" && args.optJSONObject("action")?.optString("type")=="app")
                        AppBridge(r).call(caller,"app.queryInstalled",obj("package" to args.getJSONObject("action").getString("target")))
                    peripherals.invoke(id,operation,args,done)
                }
                "rgb","displayColor","performance"->{requireChannel();peripherals.invoke(id,operation,args,done)}
                "recorder"->{
                    when(operation){
                        "configure"->RecorderSession.configure(args)
                        "stop"->{RecorderSession.stop(context);recorderOwner=null}
                        "start","toggle"->{
                            if(operation=="toggle"&&RecorderSession.busy()){RecorderSession.stop(context);recorderOwner=null}
                            else{
                                if(!interactive())throw BridgeError("unavailable","请解锁后开始录制")
                                if(RecorderSession.busy()||RecorderService.instance!=null)throw BridgeError("busy","录制会话正在使用或清理")
                                service?.let{if(it.isPanelVisible)it.toggleConsole()};WebPluginSurface.closeAll()
                                captureStart("recorder",done){RecorderSession.request(context,caller);recorderOwner=caller};return
                            }
                        }
                        "listFiles","deleteFile","openFile"->{if(operation=="openFile"){service?.let{if(it.isPanelVisible)it.toggleConsole()};WebPluginSurface.closeAll()};RecorderSession.filesOperation(operation,args){value,error->done(value,error)};return}
                        else->throw BridgeError("unsupported","不支持的录制操作")
                    };publish("recorder",RecorderSession.snapshot());done(obj("status" to "succeeded","reported" to RecorderSession.snapshot()),null)
                }
                "upscale"->{
                    when(operation){
                        "configure"->UpscaleSession.configure(args)
                        "stop"->{UpscaleSession.stop(context);upscaleOwner=null}
                        "start","requestConsent"->{
                            requireChannel();if(!interactive())throw BridgeError("unavailable","锁屏或息屏不能启动采集")
                            if(UpscaleSession.enabled||UpscaleSession.cleaning||UpscaleService.instance!=null)throw BridgeError("busy","已有超分会话，请先停止")
                            val target=args.optString("sourcePackage",app)
                            UpscaleSession.configure(args)
                            captureStart("upscale",done){UpscaleSession.request(context,target,if(args.has("restartSource"))args.getBoolean("restartSource")else null);upscaleOwner=caller};return
                        }
                        else->throw BridgeError("unsupported","不支持的超分操作")
                    };publish("upscale",UpscaleSession.snapshot());done(obj("status" to "succeeded","reported" to UpscaleSession.snapshot()),null)
                }
                "npu"->{
                    when(operation){
                        "set"->FrameCompute.set(context,args.getBoolean("enabled"))
                        "probe"->FrameCompute.probe(context)
                        "inspect"->FrameCompute.refresh(context,true)
                        "setRestoreWhenReady","setRestoreOnBoot"->{
                            if(caller!="official.core")throw BridgeError("denied","请在控制台设置恢复偏好")
                            FrameCompute.restoreWhenReady(args.getBoolean("enabled"))
                        }
                        else->throw BridgeError("unsupported","未知 NPU 操作")
                    }
                    publishGeneration()
                    val value=FrameCompute.snapshot()
                    val driver=value.optJSONObject("driver")
                    val status=when{
                        value.optBoolean("probing")||driver?.optBoolean("activating")==true->"pending"
                        driver?.optString("state")=="missing" && operation !in setOf("setRestoreWhenReady","setRestoreOnBoot") && (operation!="set" || args.optBoolean("enabled"))->"needsDriver"
                        else->"succeeded"
                    }
                    done(obj("status" to status,"reported" to value),null)
                }
                "framegen"->{
                    when(operation){
                        "configure"->configureFrames(args)
                        "stop"->{FrameSession.stop(context);frameOwner=null}
                        "start","requestConsent"->{
                            requireChannel();if(!interactive())throw BridgeError("unavailable","锁屏或息屏不能启动采集")
                            val target=args.optString("sourcePackage",app)
                            if(FrameSession.enabled||FrameGeneration.instance!=null)throw BridgeError("busy","已有采集会话，请先停止")
                            configureFrames(args)
                            captureStart("framegen",done){FrameSession.request(context,target);frameOwner=caller};return
                        }
                        else->throw BridgeError("unsupported","不支持的补帧操作")
                    };publishGeneration();done(obj("status" to if(FrameSession.phase=="awaitingConsent")"awaitingConsent"else"succeeded","reported" to snapshot("framegen").opt("value")),null)
                }
                "channel"->{require(operation=="refresh");poll();done(obj("status" to "requested"),null)}
                "scope"->{require(operation=="select");flushProfiles();val next=args.optString("scope","global");selection=if(next=="current")app.ifEmpty{throw BridgeError("unavailable","尚未观察到外部应用，请先打开目标应用")}else next;require(selection=="global"||selection.matches(Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")));restoreVisual(selection);publishScope();done(obj("status" to "selected","scope" to selection),null)}
                "profiles"->profileOperation(operation,args,done)
                "fan"->{require(operation=="set");setFan(caller,args,done)}
                "fps"->{require(operation=="set");setFps(args,done)}
                "hud"->{require(operation=="set");setHud(args);done(obj("status" to "succeeded","reported" to hudConfig),null)}
                "wifi","bluetooth"->{if(operation=="settings"){WebPluginSurface.closeAll();service?.let{if(it.isPanelVisible)it.toggleConsole()};context.startActivity(Intent(if(id=="wifi")Settings.ACTION_WIFI_SETTINGS else Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));done(obj("status" to "requested"),null)}else{require(operation=="set");setRadio(id,args.getBoolean("enabled"),done)}}
                "haptics"->{require(operation in listOf("test","preview","cancel"));if(operation!="cancel"&&!interactive())throw BridgeError("unavailable","锁屏或息屏不允许震动预览");val result=if(operation=="cancel")haptics.cancel() else haptics.preview(args.optInt("amplitude",128));done(result,null)}
                else->throw BridgeError("readOnly","只读遥测能力")
            }
        }catch(e:Exception){done(null,e)}
    }
    fun recorderHotkey(){invoke("official.core","recorder","toggle",obj()){_,error->if(error!=null)android.widget.Toast.makeText(context,error.message,android.widget.Toast.LENGTH_SHORT).show()}}
    private fun captureStart(target:String,done:(Any?,Exception?)->Unit,start:()->Unit){
        // Only one outstanding Android consent. Once bound, every additional
        // consumer joins that exact session without stopping the earlier ones.
        val shared=SharedCapture.activeId()!=0L
        if(!shared && (FrameSession.enabled || UpscaleSession.enabled || RecorderSession.busy() ||
            FrameGeneration.instance!=null || UpscaleService.instance!=null || RecorderService.instance!=null)){
            throw BridgeError("busy","正在授权或释放采集，请稍后重试")
        }
        start()
        publishGeneration()
        publish("upscale",UpscaleSession.snapshot())
        publish("recorder",RecorderSession.snapshot())
        done(obj("status" to if(shared)"joining" else "awaitingConsent","target" to target),null)
    }
    private fun setRadio(id:String,desired:Boolean,done:(Any?,Exception?)->Unit){
        requireChannel();val epoch=(radioEpoch[id]?:0)+1;radioEpoch[id]=epoch;radioPending.add(id)
        val before=snapshot(id).optJSONObject("value")?:JSONObject()
        publish(id,JSONObject(before.toString()).put("enabled",desired).put("pending",true).put("reportedEnabled",before.optBoolean("enabled")))
        async({shell(obj("op" to if(id=="wifi")"wifi-toggle"else"bt-toggle","enabled" to desired));var state=JSONObject();repeat(8){Thread.sleep(150);state=shell(obj("op" to if(id=="wifi")"networks"else"bluetooth"));if(state.optBoolean("enabled")==desired)return@async state};throw BridgeError("readbackMismatch","开关尚未到达目标状态")}){result,error ->
            if(radioEpoch[id]!=epoch){done(obj("status" to "superseded"),null);return@async}
            radioPending.remove(id);publish(id,if(error==null)result else before)
            done(if(error==null)obj("status" to "succeeded","reported" to result)else null,error)
        }
    }
    private fun setFan(caller:String,args:JSONObject,done:(Any?,Exception?)->Unit){
        val desired=JSONObject(fan.toString());for(key in listOf("mode","manualPercent","points"))if(args.has(key))desired.put(key,args.get(key))
        val mode=desired.optString("mode","原厂");require(mode in listOf("原厂","手动","曲线"))
        val manual=desired.optInt("manualPercent",35);require(manual in 30..50){"风扇手动范围 30–50%"}
        val points=desired.optJSONArray("points")?:JSONArray(listOf(30,35,40,45,50));require(points.length()==5)
        var previous=30;for(i in 0..4){val v=points.getInt(i);require(v in previous..50){"曲线须在30–50%内单调递增"};previous=v}
        requireChannel();if(mode!="原厂"&&!interactive())throw BridgeError("unavailable","锁屏或息屏时交还原厂控制")
        if(fanRestore==null&&mode!="原厂")fanRestore=obj("mode" to Settings.System.getString(context.contentResolver,"fan_mode"),"speed" to Settings.System.getString(context.contentResolver,"fan_speed"))
        val epoch=++fanEpoch;pendingFanOwner=caller
        fanPending?.let{r.handler.removeCallbacks(it)};fanQueue.clear()
        fanCompletion?.invoke(obj("status" to "superseded"),null);fanCompletion=done
        fan=desired.put("pending",true).put("error",JSONObject.NULL);publish("fan",fan)
        val command=obj("op" to "fan","enabled" to (mode!="原厂"),"points" to if(mode=="手动")JSONArray(List(5){manual})else points)
        val submit=Runnable {
            fanPending=null;lastFanSubmit=SystemClock.uptimeMillis()
            val write=Runnable {
                // Validate BEFORE writing, not just when accepting the response.
                if(epoch==fanEpoch){
                    var result:JSONObject?=null;var error:Exception?=null
                    try{result=shell(command)}catch(e:Exception){error=e}
                    r.handler.post {
                        if(epoch==fanEpoch){
                            val callback=fanCompletion;fanCompletion=null;pendingFanOwner=null
                            if(error==null && mode!="原厂" && result?.optBoolean("active")!=true)error=BridgeError("notApplied",result?.optString("error","风扇已交还原厂")?:"风扇未应用")
                            if(error==null && mode!="原厂" && (r.get(caller)?.enabled!=true||!interactive()))error=BridgeError("cancelled","控制方已失效")
                            if(error==null){
                                fan=JSONObject(desired.toString()).put("pending",false).put("active",result!!.optBoolean("active")).put("reported",result)
                                confirmedFan=JSONObject(fan.toString());fanOwner=if(mode=="原厂")null else caller;if(mode=="原厂")fanRestore=null
                                publish("fan",fan);callback?.invoke(obj("status" to "succeeded","reported" to result),null)
                            }else{
                                fan=JSONObject(confirmedFan.toString()).put("pending",false).put("error",error!!.message);publish("fan",fan)
                                callback?.invoke(null,error)
                            }
                        }
                    }
                }
            }
            if(mode=="原厂")fanQueue.offerFirst(write)else fanQueue.offerLast(write)
        }
        if(mode=="原厂"){fanOwner=null;submit.run()}else{
            fanPending=submit;r.handler.postDelayed(submit,(140-(SystemClock.uptimeMillis()-lastFanSubmit)).coerceAtLeast(0))
        }
    }
    fun flushFan(){fanPending?.let{r.handler.removeCallbacks(it);it.run()}}
    /** Primary lease covers UI loss; the independent shell guardian covers primary-helper loss. */
    fun releaseFan(reason:String){
        fanEpoch++;fanPending?.let{r.handler.removeCallbacks(it)};fanPending=null;fanQueue.clear();fanCompletion?.invoke(obj("status" to "superseded"),null);fanCompletion=null;pendingFanOwner=null;fanOwner=null
        if(fan.optString("mode")=="原厂"&&fanRestore==null)return
        fan=JSONObject(fan.toString()).put("mode","原厂").put("active",false).put("pending",false).put("reason",reason)
        confirmedFan=JSONObject(fan.toString())
        val recovery=fanRestore;fanRestore=null;val recoveryEpoch=fanEpoch
        publish("fan",fan,if(connected)"ready"else"unavailable")
        fanRecovery { error->
            if(error!=null && recovery!=null){
                fan.put("recovery","等待独立守护恢复原厂")
                publish("fan",fan,"unavailable")
                r.handler.postDelayed({
                    if(connected||fanEpoch!=recoveryEpoch)return@postDelayed
                    val mode=Settings.System.getString(context.contentResolver,"fan_mode")
                    val speed=Settings.System.getString(context.contentResolver,"fan_speed")
                    val expectedSpeed=recovery.optString("speed").takeUnless{it=="null"||it.isEmpty()}
                    val confirmed=mode==recovery.optString("mode")&&speed==expectedSpeed
                    fan.put("recovery",if(confirmed)"守护恢复已回读确认"else"恢复未确认，请重新激活 USB 辅助")
                    publish("fan",fan,"unavailable")
                },1600)

            }
        }
    }
    private fun fanRecovery(done:(Exception?)->Unit){fanQueue.offerFirst(Runnable{val error=runCatching{shell(obj("op" to "fan","enabled" to false))}.exceptionOrNull() as? Exception;r.handler.post{done(error)}})}
    private fun readFps(target:String){
        if(!connected)return
        val epoch=++fpsEpoch
        async({shell(obj("op" to "fps-status","package" to target))}){result,error->
            if(target!=app||epoch!=fpsEpoch)return@async
            if(error!=null){publish("fps",obj("package" to target,"status" to "unavailable"),"unavailable");return@async}
            val out=result as JSONObject;val config=out.optString("configuration");val modes=out.optString("modes")
            val configured=Regex("Fps:(\\d+)").find(config)?.groupValues?.get(1)?.toIntOrNull()
            val custom=modes.contains("current mode: custom")
            fps=if(custom)configured?:0 else 0
            publish("fps",obj("requested" to fps,"package" to target,"status" to "configurationReadback","configuration" to config,"modes" to modes,"customActive" to custom))
        }
    }
    private fun setFps(args:JSONObject,done:(Any?,Exception?)->Unit){
        val epoch=++fpsEpoch;val requested=args.getInt("value");require(requested in listOf(0,30,60,120))
        val target=args.optString("package",if(selection=="global")app else selection)
        val applied=if(selection=="global"&&!args.optBoolean("transient")&&target.isNotEmpty())saved(target).optInt("fps",requested)else requested
        fps=requested
        if(!args.optBoolean("transient"))rememberChange(selection,"fps",args)
        if(target.isEmpty()||!connected){publish("fps",obj("requested" to requested,"package" to target,"status" to "savedDefault"));done(obj("status" to "savedDefault"),null);return}
        async({shell(obj("op" to "fps","package" to target,"value" to applied))}){value,error->
            if(epoch==fpsEpoch){if(error!=null)publish("fps",obj("requested" to requested,"package" to target,"status" to "failed","error" to error.message),"unavailable")
            else{val out=value as JSONObject;publish("fps",obj("requested" to requested,"applied" to applied,"package" to target,"status" to "configurationReadback","configuration" to out.optString("configuration"),"modes" to out.optString("modes")))}}
            done(if(error==null)obj("status" to "succeeded","reported" to value)else null,error)
        }
    }
    private fun setHud(args:JSONObject){
        val next=JSONObject(hudConfig.toString());args.keys().forEach{if(it!="transient")next.put(it,args.get(it))}
        if(args.has("preset")&&!args.has("metrics")){val preset=args.getString("preset");val selected=when(preset){"极简"->listOf(0);"标准"->listOf(0,1,6,10);"详细"->(0 until HUD_METRICS).toList();else->null};if(selected!=null)next.put("metrics",JSONArray(selected))}
        require(next.getString("preset") in listOf("关闭","极简","标准","详细","自定义"));require(next.getString("position") in hudPositions);require(next.getString("layout") in listOf("横向条","纵向块"));require(next.getString("scale") in listOf("小","标准","大"));require(next.getInt("opacity") in 0..100)
        require(next.optString("color","彩色") in listOf("单色","彩色"))
        val metrics=next.getJSONArray("metrics");require(metrics.length()<=HUD_METRICS);for(i in 0 until metrics.length())require(metrics.getInt(i) in 0 until HUD_METRICS)
        hudConfig=next;renderHud();publishHud()
    }
    private fun visibleHud():JSONObject {
        val out=JSONObject(hudConfig.toString())
        val metrics=out.optJSONArray("metrics")
        if(metrics!=null && !r.engineEnabled("framegen")) {
            for(i in metrics.length()-1 downTo 0)if(metrics.optInt(i)>=12)metrics.remove(i)
        }
        return out
    }
    private fun publishHud(){val out=visibleHud().put("running",hud?.busVisible()==true);out.put("error",hudError?:JSONObject.NULL);publish("hud",out,if(service==null)"permissionRequired"else if(hudError!=null)"unavailable"else"ready")}
    private fun renderHud(){hudError=null;if(service==null||!interactive()||r.get("official.core")?.enabled!=true||hudConfig.optString("preset")=="关闭"){hud?.stopBus();return};try{hud?.showBus(visibleHud(),metricValues().toTypedArray(),snapshot("frames").optJSONObject("value")?.optJSONArray("intervalsMs")?:JSONArray())}catch(e:Exception){hud?.stopBus();hudError=e.message?:"HUD窗口未创建"}}
    fun metricValues():List<String>{
        fun n(id:String,unit:String,decimals:Int=0):String{val v=snapshot(id);if(v.optString("availability")!="ready"||v.isNull("value"))return "—";val x=v.optDouble("value",Double.NaN);return if(!x.isFinite())"—"else "% .${decimals}f".format(java.util.Locale.ROOT,x).trim()+unit}
        val frame=snapshot("frames").optJSONObject("value");fun frame(key:String,unit:String)=if(frame?.optBoolean("available")==true&&frame.optDouble(key,Double.NaN).isFinite())"%.1f".format(java.util.Locale.ROOT,frame.optDouble(key))+unit else "—"
        val fg=snapshot("framegen").optJSONObject("value")
        val fpsText=if(fg?.optBoolean("running")==true)if(fg.optBoolean("paused"))"补帧暂停"else{
            HudFrameRate.format(fg.optDouble("sourceFps",Double.NaN),fg.optDouble("outputFps",Double.NaN),true)
        }else frame("fps"," FPS")
        val latency=fg?.optDouble("latencyMs",Double.NaN)?.takeIf{it.isFinite()}
            ?.let{"%.1f ms".format(java.util.Locale.ROOT,it)}?:"—"
        val inference=fg?.optDouble("inferenceMs",Double.NaN)?.takeIf{it.isFinite()}?.let{"%.1f ms".format(java.util.Locale.ROOT,it)}?:"—"
        return listOf(fpsText,frame("frameMs"," ms"),n("cpuUsage","%"),n("cpuFrequency"," GHz",2),n("gpuUsage","%"),n("gpuFrequency"," MHz"),n("temperature","°C",1),"—",n("fanRpm"," RPM"),n("memory"," GB",1),n("battery","%"),"—",latency,inference)
    }
    fun enhancedSourceAvailable()=r.engineEnabled("framegen") &&
        ((FrameGeneration.running && !FrameGeneration.paused && FrameSession.snapshot().optBoolean("outputReady")) ||
            (UpscaleSession.enabled && !UpscaleSession.paused && UpscaleSession.phase=="running" && UpscaleSession.outputFps>0))

    private var requestedCompute="GPU"
    // Apply only configuration. Neither a projection, a driver activation nor a
    // restart can be replayed by a profile. Never interrupt a live pipeline.
    private fun restoreVisual(scope:String){
        if(!r.engineEnabled("framegen"))return
        val settings=effective(scope)
        if(!UpscaleSession.enabled && !UpscaleSession.cleaning){
            val up=obj("inputMode" to "auto","manualHeight" to 720,"algorithm" to "SGSR",
                "sharpen" to 35,"quality" to "均衡")
            UpscaleSession.configure(merge(up,settings.optJSONObject("upscale")?:obj()))
        }
        if(!FrameSession.enabled){
            val fg=settings.optJSONObject("framegen")?:obj()
            requestedCompute=fg.optString("compute","GPU")
            FrameCompute.prefer(requestedCompute)
            val mode=if(FrameCompute.available())requestedCompute else "GPU"
            val backend=fg.optString("backend","WFG")
            val multiplier=fg.optInt("multiplier",2)
            FrameSession.configure(backend,if(mode=="GPU")multiplier else 2,mode)
            if(mode!="GPU")FrameCompute.rememberMultiplier(multiplier)
        }
    }
    private fun saved(scope:String)=pendingProfiles[scope]?.let{JSONObject(it.toString())}?:runCatching{JSONObject(prefs.getString(scope,null)?:"{}")}.getOrDefault(JSONObject())
    fun selectedScope()=selection
    private fun merge(base:JSONObject,patch:JSONObject):JSONObject{val out=JSONObject(base.toString());patch.keys().forEach{key->val v=patch.get(key);out.put(key,if(v is JSONObject && out.opt(key) is JSONObject)merge(out.getJSONObject(key),v)else v)};return out}
    fun effective(scope:String):JSONObject=if(scope=="global")saved("global")else merge(saved("global"),saved(scope))
    /** Persist only command fields to the scope captured at invocation, never telemetry. */
    fun rememberChange(target:String,id:String,args:JSONObject){
        val value:Any=when(id){
                "brightness","volume","fps"->args.getInt("value")
            "wifi","bluetooth"->args.getBoolean("enabled")
            "framegen","upscale"->JSONObject().apply{
                val keys=if(id=="framegen")listOf("backend","compute","multiplier")
                    else listOf("algorithm","inputMode","quality","sharpen","manualHeight")
                for(k in keys)if(args.has(k) && !args.isNull(k) && !(k=="multiplier" && FrameCompute.mode!="GPU")){
                    when(k){
                        "multiplier","manualHeight","sharpen"->put(k,args.getInt(k))
                        else->put(k,args.getString(k))
                    }
                }
                if(id=="upscale" && args.has("lowResolution")&&!args.has("inputMode"))
                    put("inputMode",UpscaleSession.inputMode)
                if(length()==0)return
            }
            "fan"->JSONObject().apply{for(k in listOf("mode","manualPercent","points"))if(args.has(k))put(k,args.get(k))}
            "hud"->JSONObject().apply{for(k in listOf("preset","position","layout","opacity","scale","metrics"))if(args.has(k))put(k,args.get(k));if(args.has("preset")&&!args.has("metrics"))put("metrics",hudConfig.getJSONArray("metrics"))}
            else->return
        }
        val next=merge(saved(target),obj(id to value))
        // Keep a per-scope merge visible immediately; persist only after input settles.
        pendingProfiles[target]=next;r.handler.removeCallbacks(persistProfiles);r.handler.postDelayed(persistProfiles,250);publishScope()
    }
    private fun profileOperation(op:String,args:JSONObject,done:(Any?,Exception?)->Unit){
        flushProfiles()
        val target=args.optString("scope",selection);require(target=="global"||target.matches(Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")))
        when(op){
            "save"->{publishScope();done(obj("status" to "saved","scope" to target),null)}
            "restore"->{if(target!="global")prefs.edit().remove(target).apply();applySaved("global",done)}
            "apply"->applySaved(target,done)
            else->throw BridgeError("unsupported","不支持的配置操作")
        }
    }
    private fun applySaved(scope:String,done:(Any?,Exception?)->Unit={_,e->if(e!=null)r.notice=e.message?:"配置未全部应用"}){
        if(!interactive()||r.get("official.core")?.enabled!=true){done(null,BridgeError("unavailable","锁屏或核心未启用"));return}
        restoreVisual(scope)
        val saved=effective(scope);val epoch=++profileEpoch
        val actions=mutableListOf<Pair<String,JSONObject>>()
        for(key in listOf("brightness","volume"))if(saved.has(key))actions.add(key to obj("value" to saved.getInt(key)))
        if(saved.has("fan"))actions.add("fan" to saved.getJSONObject("fan"))
        if(saved.has("fps"))actions.add("fps" to obj("value" to saved.getInt("fps"),"package" to if(scope=="global")app else scope,"transient" to true))
        if(saved.has("hud")){
            val hud=saved.getJSONObject("hud")
            val ids=hud.optJSONArray("metrics")
            // Expand older full presets only. A custom selection keeps its saved indices.
            if (ids != null && hud.optString("preset")=="详细" && ids.length() in 12 until HUD_METRICS &&
                (0 until ids.length()).all { idx -> ids.optInt(idx,-1)==idx }) {
                hud.remove("metrics")
            }
            actions.add("hud" to hud)
        }
        for(key in listOf("wifi","bluetooth"))if(saved.has(key))actions.add(key to obj("enabled" to saved.getBoolean(key)))
        val failures=JSONArray()
        fun next(i:Int){if(epoch!=profileEpoch){done(obj("status" to "superseded"),null);return};if(i==actions.size){publishScope();done(obj("status" to if(failures.length()==0)"succeeded"else"partialFailure","failures" to failures),null);return};val (id,arg)=actions[i];r.dispatchAsync("official.core","bus.invoke",obj("capability" to "official.core/$id","operation" to "set","arguments" to JSONObject(arg.toString()).put("transient",true))){_,e->if(e!=null)failures.put(obj("capability" to id,"error" to e.message));next(i+1)}}
        next(0)
    }
    private fun configureFrames(args:JSONObject){
        val target=args.optString("compute",FrameCompute.mode)
        if(target!="GPU" && args.has("backend"))throw BridgeError("unsupported","WFG / LSFG 仅限 GPU 模式")
        FrameSession.configure(args.optString("backend",if(FrameGeneration.backend==0)"WFG"else"LSFG"),
            args.optInt("multiplier",if(target=="GPU")FrameCompute.preferredMultiplier() else 2),target)
        if(args.has("compute")){requestedCompute=target;FrameCompute.prefer(target)}
    }
    private fun publishGeneration(){
        if(r.engineEnabled("npu"))publish("npu",FrameCompute.snapshot())
        if(!r.engineEnabled("framegen"))return
        val value=FrameSession.snapshot().put("requestedCompute",requestedCompute)
            .put("computeFallback",FrameCompute.mode=="GPU" && requestedCompute!="GPU")
        val pair=presents?.takeIf {
            connected && FrameGeneration.running && !FrameGeneration.paused &&
                it.session==FrameGeneration.session && it.revision==FrameGeneration.rateRevision &&
                it.game==FrameGeneration.source && it.game==app
        }
        // FrameSampler.last is in CLOCK_MONOTONIC nanoseconds, not wall time or elapsedRealtime.
        val now=System.nanoTime()
        fun fresh(sample:JSONObject?)=sample?.takeIf {
            it.optBoolean("available") && now-it.optLong("last") in 0L..2_000_000_000L &&
                it.optDouble("fps",Double.NaN).let { fps -> fps.isFinite() && fps>=0 }
        }
        val source=fresh(pair?.source)
        val output=fresh(pair?.output)?.takeIf { value.optBoolean("outputReady") }
        val timing=pair?.latency?.takeIf{output!=null && now-it.optLong("lastNs") in 0L..2_000_000_000L}
        value.put("latencyMs",timing?.getDouble("medianMs")?:JSONObject.NULL)
            .put("latencyP95Ms",timing?.getDouble("p95Ms")?:JSONObject.NULL)
            .put("latencySamples",timing?.optInt("count")?:0)
            .put("latencyBasis","captured_original_to_output_actual_present_1s")
        value.put("sourceFps",source?.getDouble("fps")?:JSONObject.NULL)
            .put("outputFps",output?.getDouble("fps")?:JSONObject.NULL)
            .put("estimatedSourceFps",JSONObject.NULL)
            .put("fpsBasis","SurfaceFlinger_actual_present")
            .put("sourceFrames",source?:JSONObject.NULL)
            .put("outputFrames",output?:JSONObject.NULL)
        publish("framegen",value,if(android.os.Build.VERSION.SDK_INT<33)"unsupported"else"ready")
    }
    private fun poll(){
        if(sampleNumber%5==0 && r.engineEnabled("npu"))FrameCompute.refresh(context,false)
        if(busy)return
        if(r.get("official.core")?.enabled!=true){hud?.stopBus();return}
        if(sampleNumber%4==0)peripherals.sample();details.sample();publish("recorder",RecorderSession.snapshot());publishGeneration();publish("upscale",UpscaleSession.snapshot())
        val memory=ActivityManager.MemoryInfo();context.getSystemService(ActivityManager::class.java).getMemoryInfo(memory);publish("memory",(memory.totalMem-memory.availMem)/1e9);publish("power",null,"unavailable");publish("networkLatency",null,"unavailable")
        val fgSession=FrameGeneration.session
        busy=true;val fgRevision=FrameGeneration.rateRevision;val fgSource=FrameGeneration.source;val sampleOutput=FrameGeneration.running&&!FrameGeneration.paused &&
            SystemClock.elapsedRealtime()-FrameGeneration.rateChangedAt>=1000
        val target=app;val observedFanEpoch=fanEpoch;val observedRadioEpoch=radioEpoch.toMap();val shouldHeartbeat=fanOwner!=null&&interactive();val networking=sampleNumber++%4==0;val frames=target.isNotEmpty()&&interactive()
        async({
            if(shouldHeartbeat)shell(obj("op" to "heartbeat"))
            val data=shell(obj("op" to "telemetry"))
            if(networking){for((id,op) in listOf("wifi" to "networks","bluetooth" to "bluetooth"))data.put(id,runCatching{shell(obj("op" to op))}.getOrElse{obj("error" to it.message)})}
            if(frames)data.put("frames",runCatching{shell(obj("op" to "frames","package" to target))}.getOrElse{obj("available" to false,"error" to it.message)})
            if(sampleOutput){
                val output=runCatching{shell(obj("op" to "frames","package" to fgSource,"output" to true,"timing" to true))}
                    .getOrElse{obj("available" to false)}
                val pairs=output.remove("presentPairsNs") as? JSONArray
                data.put("outputFrames",output)
                data.put("latency",runCatching{FrameSession.latencySample(pairs)}.getOrNull())
            }
            data
        }){result,error->
            busy=false
            if(error!=null){if(UpscaleSession.enabled)UpscaleSession.fail(context,"USB 辅助失联");if(FrameSession.enabled)FrameSession.fail(context,"USB 辅助失联");val was=connected;connected=false;publish("channel",obj("connected" to false,"message" to "USB 辅助未连接","error" to error.message),"unavailable");for(key in listOf("temperature","fanRpm","cpuUsage","cpuFrequency","cpuClusters","gpuUsage","gpuFrequency","wifi","bluetooth","frames"))publish(key,null,"unavailable");if(was||fanOwner!=null)releaseFan("辅助通道失联");publish("fan",fan,"unavailable")}
            else {
                val firstConnection=!connected;connected=true;val data=result as JSONObject
                presents=if(sampleOutput && frames && fgSource==target)
                    PresentPair(fgSession,fgRevision,fgSource,data.optJSONObject("frames"),data.optJSONObject("outputFrames"),data.optJSONObject("latency"))
                else null
                publish("channel",obj("connected" to true,"protocol" to data.optInt("protocol"),"guardian" to data.optBoolean("guardian"),"message" to "USB 辅助已连接"))
                fun numeric(id:String,value:Double?,min:Double=0.0,max:Double=Double.MAX_VALUE){publish(id,value?.takeIf{it.isFinite()&&it in min..max},if(value!=null&&value.isFinite()&&value in min..max)"ready"else"unavailable")}
                numeric("temperature",data.optString("chipTemp").toDoubleOrNull()?.div(1000),0.0,150.0)
                publish("cpuClusters",obj("policy0MHz" to data.optString("cpu0").toDoubleOrNull()?.div(1000),"policy6MHz" to data.optString("cpu6").toDoubleOrNull()?.div(1000)));numeric("cpuFrequency",data.optString("cpu6").toDoubleOrNull()?.div(1e6));numeric("gpuFrequency",data.optString("gpuClock").toDoubleOrNull()?.div(1e6))
                val cpu=data.optString("cpu").trim().split(Regex("\\s+")).drop(1).take(8).mapNotNull{it.toLongOrNull()};if(cpu.size>=4){val total=cpu.sum();val idle=cpu[3]+cpu.getOrElse(4){0};numeric("cpuUsage",if(cpuTotal>0&&total>cpuTotal)(100.0*(1-(idle-cpuIdle).toDouble()/(total-cpuTotal))).coerceIn(0.0,100.0)else null);cpuTotal=total;cpuIdle=idle}else numeric("cpuUsage",null)
                val gpu=data.optString("gpu").trim().split(Regex("\\s+")).mapNotNull{it.toDoubleOrNull()};numeric("gpuUsage",if(gpu.size>=2&&gpu[1]>0)(100*gpu[0]/gpu[1]).coerceIn(0.0,100.0)else null)
                val status=data.optJSONObject("fan")?:JSONObject();numeric("fanRpm",status.optString("rpm").toDoubleOrNull());if(observedFanEpoch==fanEpoch&&!fan.optBoolean("pending"))fan=JSONObject(fan.toString()).put("reported",status).put("active",status.optBoolean("active"))
                if(observedFanEpoch==fanEpoch&&!fan.optBoolean("pending")&&!status.optBoolean("active")&&fanOwner!=null){fanOwner=null;fanRestore=null;fan.put("mode","原厂").put("reason",status.optString("error","租约结束或息屏恢复"))};publish("fan",fan,if(data.optBoolean("guardian"))"ready"else"unavailable")
                if(firstConnection&&app.isNotEmpty()){readFps(app);applySaved(app)}
                for(key in listOf("wifi","bluetooth")){data.optJSONObject(key)?.let{if(key !in radioPending && observedRadioEpoch[key]==radioEpoch[key])publish(key,it,if(it.has("error"))"unavailable"else"ready")}}
                if(target==app){data.optJSONObject("frames")?.let{publish("frames",it,if(it.optBoolean("available"))"ready"else"unavailable")}}
            }
            publishGeneration();renderHud();publishHud()
        }
    }
    companion object {
        fun defaultFan()=obj("mode" to "原厂","manualPercent" to 35,"points" to JSONArray(listOf(30,35,40,45,50)),"active" to false,"min" to 30,"max" to 50)
        const val HUD_METRICS=14
        val hudPositions=listOf("左上","顶部","右上","左下","底部","右下")
        fun defaultHud()=obj("color" to "彩色","preset" to "关闭","position" to "右下","layout" to "横向条","opacity" to 75,"scale" to "标准","metrics" to JSONArray(listOf(0,1,6,10)))
    }
}
